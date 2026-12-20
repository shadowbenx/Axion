import { sendVerificationEmail } from "./emailService.ts";

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAYSTACK_SECRET_KEY = Deno.env.get("PAYSTACK_SECRET_KEY")!;
const CODE_PEPPER = Deno.env.get("VERIFICATION_CODE_PEPPER")!;
const ADMIN_API_KEY = Deno.env.get("ADMIN_API_KEY")!;
const ALLOWED_ORIGINS = (Deno.env.get("ALLOWED_ORIGINS") ?? "").split(",").map(x => x.trim()).filter(Boolean);
const ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

function headers(req: Request) {
  const origin = req.headers.get("origin") ?? "";
  const ok = !origin || ALLOWED_ORIGINS.length === 0 || ALLOWED_ORIGINS.includes(origin);
  return {
    "Access-Control-Allow-Origin": ok ? (origin || "*") : "null",
    "Access-Control-Allow-Headers": "authorization, apikey, content-type, x-admin-api-key",
    "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
    "Vary": "Origin", "Content-Type": "application/json",
  };
}
function out(req: Request, status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: headers(req) });
}
function toHex(bytes: Uint8Array) { return [...bytes].map(x => x.toString(16).padStart(2, "0")).join(""); }
async function hash(value: string) {
  return toHex(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value))));
}
function makeCode(length = 10) {
  let value = "";
  const ceiling = 256 - (256 % ALPHABET.length);
  while (value.length < length) {
    const bytes = new Uint8Array(24); crypto.getRandomValues(bytes);
    for (const byte of bytes) {
      if (byte >= ceiling) continue;
      value += ALPHABET[byte % ALPHABET.length];
      if (value.length === length) break;
    }
  }
  return value;
}
function makeAccessToken() { return toHex(crypto.getRandomValues(new Uint8Array(32))); }
function validEmail(email: string) {
  return email.length <= 254 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email);
}
async function rpc(name: string, args: Record<string, unknown>) {
  const response = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: { apikey: SERVICE_KEY, Authorization: `Bearer ${SERVICE_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify(args),
  });
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    console.error("Database RPC failed", name, response.status, data);
    throw new Error("Database operation failed");
  }
  return data;
}
async function limited(req: Request, action: string, key: string, limit: number, windowSeconds: number) {
  const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  return await rpc("axion_consume_rate_limit", {
    p_action: action, p_key_hash: await hash(key + ":" + ip),
    p_limit: limit, p_window_seconds: windowSeconds,
  }) === true;
}
async function signature(raw: string, supplied: string) {
  if (!PAYSTACK_SECRET_KEY || !supplied) return false;
  const key = await crypto.subtle.importKey("raw", new TextEncoder().encode(PAYSTACK_SECRET_KEY),
    { name: "HMAC", hash: "SHA-512" }, false, ["sign"]);
  const digest = toHex(new Uint8Array(await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(raw))));
  if (digest.length !== supplied.length) return false;
  let difference = 0;
  for (let i = 0; i < digest.length; i++) difference |= digest.charCodeAt(i) ^ supplied.toLowerCase().charCodeAt(i);
  return difference === 0;
}
async function paystack(path: string, body: unknown) {
  const response = await fetch(`https://api.paystack.co${path}`, {
    method: "POST",
    headers: { Authorization: `Bearer ${PAYSTACK_SECRET_KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  const data = await response.json().catch(() => null);
  if (!response.ok || !data?.status) throw new Error(data?.message || "Paystack request failed");
  return data.data;
}

async function initialize(req: Request) {
  const body = await req.json().catch(() => ({}));
  const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const currency = body.currency;
  if (!validEmail(email)) return out(req, 400, { error: "Enter a valid email address." });
  if (!["NGN", "USD"].includes(currency)) return out(req, 400, { error: "Choose a valid currency." });
  if (!await limited(req, "adfree_initialize", email, 5, 3600))
    return out(req, 429, { error: "Too many payment attempts. Try again later." });

  const plan = "one_time";
  const ONE_TIME_PRICE = { NGN_KOBO: 10000, USD_CENTS: 210 } as const;
  const amount = currency === "NGN" ? ONE_TIME_PRICE.NGN_KOBO : ONE_TIME_PRICE.USD_CENTS;
  const reference = "axion_" + toHex(crypto.getRandomValues(new Uint8Array(16)));
  await rpc("axion_create_adfree_payment", {
    p_reference: reference, p_amount: amount, p_currency: currency, p_email: email, p_plan: plan,
  });
  const checkout = await paystack("/transaction/initialize", {
    email, amount, currency, reference,
    metadata: { app: "AXION", plan, product: "ad_free", currency },
  });
  return out(req, 200, { success: true, authorization_url: checkout.authorization_url, reference, amount, currency, plan });
}

async function webhook(req: Request) {
  const raw = await req.text();
  if (!await signature(raw, req.headers.get("x-paystack-signature") ?? ""))
    return out(req, 401, { error: "Invalid Paystack signature." });
  const event = JSON.parse(raw);

  if (event.event === "refund.processed") {
    const refund = event.data ?? {};
    const transactionReference = typeof refund.transaction_reference === "string" ? refund.transaction_reference.trim() : "";
    const refundReference = typeof refund.refund_reference === "string" ? refund.refund_reference.trim() : "";
    if (!transactionReference) return out(req, 400, { error: "Refund transaction reference is missing." });
    const eventKey = `refund.processed:${transactionReference}:${refundReference || String(refund.amount ?? "unknown")}`;
    await rpc("axion_process_paystack_refund", {
      p_transaction_reference: transactionReference,
      p_refund_reference: refundReference || null, p_event_key: eventKey,
    });
    return out(req, 200, { received: true, refund_processed: true });
  }

  if (event.event !== "charge.success" || typeof event.data?.reference !== "string")
    return out(req, 200, { received: true });

  const reference = event.data.reference;
  const response = await fetch(`https://api.paystack.co/transaction/verify/${encodeURIComponent(reference)}`, {
    headers: { Authorization: `Bearer ${PAYSTACK_SECRET_KEY}` },
  });
  const verification = await response.json().catch(() => null);
  const transaction = verification?.data;
  if (!response.ok || !verification?.status || transaction?.status !== "success" ||
      transaction?.reference !== reference || transaction?.amount !== event.data.amount ||
      transaction?.currency !== event.data.currency)
    return out(req, 400, { error: "Paystack transaction verification failed." });

  const email = String(transaction?.customer?.email ?? "").trim().toLowerCase();
  if (!validEmail(email)) return out(req, 400, { error: "Paystack customer email is invalid." });
  const code = makeCode(10);
  const codeHash = await hash(CODE_PEPPER + ":" + code);
  const shouldSend = await rpc("axion_process_adfree_payment", {
    p_reference: reference, p_amount: transaction.amount, p_currency: transaction.currency,
    p_email: email, p_code_hash: codeHash,
    p_expires_at: new Date(Date.now() + 15 * 60 * 1000).toISOString(),
    p_event_key: `charge.success:${reference}:${transaction.id ?? "unknown"}`,
    p_transaction_id: String(transaction.id ?? ""),
  });

  if (shouldSend === true) {
    try {
      await sendVerificationEmail({ to: email, code });
      await rpc("axion_mark_adfree_email_sent", { p_reference: reference });
    } catch (error) {
      await rpc("axion_release_adfree_email_claim", { p_reference: reference }).catch(() => false);
      throw error;
    }
  } else {
    // Preserve webhook compatibility for the pre-existing recovery-code purchase records.
    const legacyRows = await rpc("axion_get_purchase_v3", { p_reference: reference });
    const legacy = Array.isArray(legacyRows) ? legacyRows[0] : null;
    if (legacy && legacy.currency === transaction.currency && legacy.amount_kobo === transaction.amount &&
        String(legacy.customer_email ?? "").trim().toLowerCase() === email) {
      await rpc("axion_mark_purchase_paid_v3", { p_reference: reference });
      await rpc("axion_record_payment_event", {
        p_provider_event_id: `charge.success:${reference}:${transaction.id ?? "unknown"}`,
        p_reference: reference, p_event_type: "charge.success",
      });
    }
  }
  return out(req, 200, { received: true });
}

async function verifyCode(req: Request) {
  const body = await req.json().catch(() => ({}));
  const reference = typeof body.payment_reference === "string" ? body.payment_reference.trim() : "";
  const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const code = typeof body.code === "string" ? body.code.trim().toUpperCase() : "";
  if (!/^axion_[a-f0-9]{32}$/.test(reference) || !validEmail(email) || !/^[A-HJ-NP-Z2-9]{10}$/.test(code))
    return out(req, 400, { error: "Enter your payment reference, email and 10-character code." });
  if (!await limited(req, "adfree_verify_code", email, 5, 3600))
    return out(req, 429, { error: "Too many attempts. Try again later." });

  const accessToken = makeAccessToken();
  const redeemed = await rpc("axion_redeem_adfree_email_code", {
    p_reference: reference, p_email: email,
    p_code_hash: await hash(CODE_PEPPER + ":" + code),
    p_access_token_hash: await hash(accessToken),
  });
  if (redeemed !== true) return out(req, 400, { error: "Code invalid, expired, already used, or payment is not active for this email." });
  return out(req, 200, { success: true, ad_free_active: true, access_token: accessToken, email });
}

async function requestLegacyCode(req: Request) {
  const body = await req.json().catch(() => ({}));
  const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const recoveryCode = typeof body.recovery_code === "string" ? body.recovery_code.trim().toUpperCase() : "";
  if (!validEmail(email) || !/^[A-Z0-9-]{8,64}$/.test(recoveryCode))
    return out(req, 400, { error: "Enter a valid email address and legacy recovery code." });
  if (!await limited(req, "adfree_legacy_link", email, 5, 3600))
    return out(req, 429, { error: "Too many recovery attempts. Try again later." });
  const candidates = [...new Set([recoveryCode, recoveryCode.replace(/-/g, ""), recoveryCode.toLowerCase(), recoveryCode.replace(/-/g, "").toLowerCase()])];
  const code = makeCode(10);
  const codeHash = await hash(CODE_PEPPER + ":" + code);
  let issued = false;
  for (const candidate of candidates) {
    issued = await rpc("axion_issue_legacy_email_code", {
      p_recovery_hash: await hash(candidate), p_email: email, p_code_hash: codeHash,
      p_expires_at: new Date(Date.now() + 15 * 60 * 1000).toISOString(),
    }) === true;
    if (issued) break;
  }
  if (!issued) return out(req, 400, { error: "Recovery code invalid, expired, refunded, already linked, or email does not match the existing purchase." });
  await sendVerificationEmail({ to: email, code });
  return out(req, 200, { success: true, message: "A verification code was sent to your email." });
}

async function linkLegacy(req: Request) {
  const body = await req.json().catch(() => ({}));
  const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
  const recoveryCode = typeof body.recovery_code === "string" ? body.recovery_code.trim().toUpperCase() : "";
  const emailCode = typeof body.code === "string" ? body.code.trim().toUpperCase() : "";
  if (!validEmail(email) || !/^[A-Z0-9-]{8,64}$/.test(recoveryCode) || !/^[A-HJ-NP-Z2-9]{10}$/.test(emailCode))
    return out(req, 400, { error: "Enter your email, recovery code and 10-character email verification code." });
  if (!await limited(req, "adfree_legacy_verify", email, 5, 3600))
    return out(req, 429, { error: "Too many verification attempts. Try again later." });
  const accessToken = makeAccessToken();
  const candidates = [...new Set([recoveryCode, recoveryCode.replace(/-/g, ""), recoveryCode.toLowerCase(), recoveryCode.replace(/-/g, "").toLowerCase()])];
  let linked = false;
  for (const candidate of candidates) {
    linked = await rpc("axion_link_legacy_email_entitlement", {
      p_recovery_hash: await hash(candidate), p_email: email,
      p_code_hash: await hash(CODE_PEPPER + ":" + emailCode),
      p_access_token_hash: await hash(accessToken),
    }) === true;
    if (linked) break;
  }
  if (!linked) return out(req, 400, { error: "Recovery or email code invalid, expired, already used, or the legacy purchase is no longer active." });
  return out(req, 200, { success: true, ad_free_active: true, access_token: accessToken, email });
}

function bearer(req: Request) {
  return (req.headers.get("authorization") ?? "").match(/^Bearer\s+(.+)$/i)?.[1] ?? "";
}
async function status(req: Request) {
  const token = bearer(req);
  if (!/^[a-f0-9]{64}$/.test(token)) return out(req, 401, { ad_free_active: false, error: "Verify your email to check ad-free access." });
  if (!await limited(req, "adfree_status", token, 120, 3600)) return out(req, 429, { ad_free_active: false });
  const rows = await rpc("axion_email_entitlement_status", { p_access_token_hash: await hash(token) });
  const row = Array.isArray(rows) ? rows[0] : null;
  return out(req, 200, { ad_free_active: row?.ad_free_active === true, email: row?.email ?? null, payment_reference: row?.payment_reference ?? null });
}

async function revoke(req: Request) {
  const supplied = req.headers.get("x-admin-api-key") ?? "";
  if (!ADMIN_API_KEY || supplied.length !== ADMIN_API_KEY.length) return out(req, 401, { error: "Unauthorized." });
  let difference = 0;
  for (let i = 0; i < supplied.length; i++) difference |= supplied.charCodeAt(i) ^ ADMIN_API_KEY.charCodeAt(i);
  if (difference !== 0) return out(req, 401, { error: "Unauthorized." });
  const body = await req.json().catch(() => ({}));
  const reference = typeof body.payment_reference === "string" ? body.payment_reference.trim() : null;
  const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : null;
  const reason = typeof body.reason === "string" ? body.reason.slice(0, 500) : null;
  if ([reference, email].filter(Boolean).length !== 1) return out(req, 400, { error: "Supply exactly one of payment_reference or email." });
  const count = await rpc("axion_revoke_adfree", { p_reference: reference, p_email: email, p_discord_user_id: null, p_reason: reason });
  return out(req, 200, { success: true, revoked_records: count });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: headers(req) });
  const path = new URL(req.url).pathname;
  try {
    if (path.endsWith("/webhooks/paystack") && req.method === "POST") return await webhook(req);
    if (path.endsWith("/payments/initialize") && req.method === "POST") return await initialize(req);
    if (path.endsWith("/verify-code") && req.method === "POST") return await verifyCode(req);
    if (path.endsWith("/legacy/request-code") && req.method === "POST") return await requestLegacyCode(req);
    if (path.endsWith("/legacy/link") && req.method === "POST") return await linkLegacy(req);
    if (path.endsWith("/entitlement/status") && req.method === "GET") return await status(req);
    if (path.endsWith("/admin/revoke") && req.method === "POST") return await revoke(req);
    return out(req, 404, { error: "Endpoint not found." });
  } catch (error) {
    console.error("AXION ad-free API error", error);
    return out(req, 500, { error: error instanceof Error ? error.message : "The service could not complete this request." });
  }
});

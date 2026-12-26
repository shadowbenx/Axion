const URL0 = Deno.env.get("SUPABASE_URL")!;
const KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const BREVO_API_KEY = Deno.env.get("BREVO_API_KEY")!;
const FROM = Deno.env.get("EMAIL_FROM") || Deno.env.get("AXION_EMAIL_FROM") || "";
const FROM_NAME = Deno.env.get("EMAIL_FROM_NAME") ?? "AXION";
const PEPPER = Deno.env.get("AXION_OTP_PEPPER")!;
const PAY = Deno.env.get("PAYSTACK_SECRET_KEY")!;

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};
function out(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: cors });
}
async function hash(s: string) {
  const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, "0")).join("");
}

// Exactly 8 characters: 5 digits and 3 uppercase letters, shuffled securely.
function randomInt(max: number): number {
  const limit = Math.floor(256 / max) * max;
  const byte = new Uint8Array(1);
  do {
    crypto.getRandomValues(byte);
  } while (byte[0] >= limit);
  return byte[0] % max;
}
function randomCode() {
  const letters = "ABCDEFGHJKLMNPQRSTUVWXYZ";
  const chars = [
    ...Array.from({ length: 5 }, () => String(randomInt(10))),
    ...Array.from({ length: 3 }, () => letters[randomInt(letters.length)]),
  ];
  for (let i = chars.length - 1; i > 0; i--) {
    const j = randomInt(i + 1);
    [chars[i], chars[j]] = [chars[j], chars[i]];
  }
  return chars.join("");
}
function randomToken() {
  const b = new Uint8Array(32);
  crypto.getRandomValues(b);
  return [...b].map(x => x.toString(16).padStart(2, "0")).join("");
}
async function rpc(name: string, args: Record<string, unknown>) {
  const r = await fetch(`${URL0}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: { apikey: KEY, Authorization: `Bearer ${KEY}`, "Content-Type": "application/json" },
    body: JSON.stringify(args),
  });
  const d = await r.json().catch(() => null);
  if (!r.ok) {
    console.error("AXION database RPC failed", name, r.status, d);
    throw new Error(`Database request failed (HTTP ${r.status}).`);
  }
  return d;
}
async function limited(req: Request, key: string, action: string, limit: number, seconds: number) {
  const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  return await rpc("axion_consume_rate_limit", {
    p_action: action, p_key_hash: await hash(key + ":" + ip), p_limit: limit, p_window_seconds: seconds,
  }) === true;
}
async function getVerifiedPurchase(reference: string, email: string) {
  if (!/^axion_[a-f0-9]{32}$/.test(reference)) throw new Error("Enter a valid Paystack reference.");
  const rows = await rpc("axion_get_purchase_v3", { p_reference: reference });
  const p = Array.isArray(rows) ? rows[0] : null;
  console.info("AXION diagnostic: purchase lookup completed", {
    found: !!p,
    emailMatches: !!p && String(p.customer_email || "").toLowerCase() === email,
    recipientDomain: email.split("@")[1] || "unknown",
  });
  if (!p || String(p.customer_email || "").toLowerCase() !== email) {
    throw new Error("The reference does not match this email address.");
  }
  const r = await fetch(`https://api.paystack.co/transaction/verify/${encodeURIComponent(reference)}`, {
    headers: { Authorization: `Bearer ${PAY}` },
  });
  const j = await r.json().catch(() => null);
  const t = j?.data;
  if (!r.ok) {
    console.error("Paystack verification API rejected request", r.status, j);
    throw new Error(`Paystack verification failed (HTTP ${r.status}): ${j?.message || "Paystack API error"}`);
  }
  if (!j?.status || t?.status !== "success" || t?.reference !== reference ||
      t?.currency !== p.currency || t?.amount !== p.amount_kobo ||
      String(t?.customer?.email || "").trim().toLowerCase() !== email) {
    console.error("Paystack transaction is not a matching settled payment", {
      reference, apiStatus: j?.status, transactionStatus: t?.status,
      currencyMatches: t?.currency === p.currency, amountMatches: t?.amount === p.amount_kobo,
      emailMatches: String(t?.customer?.email || "").trim().toLowerCase() === email,
    });
    throw new Error("Paystack has not confirmed a successful, matching payment yet.");
  }
  console.info("AXION diagnostic: Paystack payment confirmed", {
    transactionStatus: t?.status,
    currencyMatches: t?.currency === p.currency,
    amountMatches: t?.amount === p.amount_kobo,
    emailMatches: String(t?.customer?.email || "").trim().toLowerCase() === email,
  });
  return p;
}
async function sendBrevoEmail(to: string, code: string) {
  console.info("AXION diagnostic: Brevo send called", {
    recipientDomain: to.split("@")[1] || "unknown",
    senderConfigured: !!FROM,
  });
  const response = await fetch("https://api.brevo.com/v3/smtp/email", {
    method: "POST",
    headers: { "api-key": BREVO_API_KEY, "content-type": "application/json", accept: "application/json" },
    body: JSON.stringify({
      sender: { email: FROM, name: FROM_NAME },
      to: [{ email: to }],
      subject: "Your AXION payment verification code",
      textContent: `Your AXION payment verification code is ${code}. It expires in 10 minutes and can only be used once. If you did not make this payment, ignore this email.`,
      htmlContent: `<div style="font-family:Arial,sans-serif;max-width:520px;margin:auto;padding:28px;background:#100d1a;color:#fff;border-radius:16px"><h1 style="color:#a78bfa">Confirm your AXION payment</h1><p>Enter this code in AXION to verify your Paystack payment:</p><div style="font-size:30px;font-weight:700;letter-spacing:6px;padding:18px;background:#211a32;border-radius:12px;text-align:center">${code}</div><p>This code expires in <b>10 minutes</b> and can only be used once.</p><p style="color:#aaa;font-size:12px">If you did not make this payment, ignore this email.</p></div>`,
    }),
  });
  console.info("AXION diagnostic: Brevo HTTP response received", {
    httpStatus: response.status,
    accepted: response.ok,
    recipientDomain: to.split("@")[1] || "unknown",
  });
  if (!response.ok) {
    const detail = (await response.text().catch(() => "")).slice(0, 500);
    console.error("Brevo rejected AXION verification email", response.status, detail);
    throw new Error(`Brevo email delivery failed (HTTP ${response.status}): ${detail || "No error details returned"}`);
  }
  const result = await response.json().catch(() => null);
  const messageId = typeof result?.messageId === "string" ? result.messageId : "";
  console.info("AXION OTP accepted by Brevo", {
    httpStatus: response.status,
    messageId: messageId || "not-returned",
    recipientDomain: to.split("@")[1] || "unknown",
  });
  return messageId;
}
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return out(405, { error: "Method not allowed" });
  try {
    console.info("AXION diagnostic: request received", {
      method: req.method,
      functionVersion: 14,
    });
    const required: Record<string, string | undefined> = {
      SUPABASE_URL: URL0, SUPABASE_SERVICE_ROLE_KEY: KEY, BREVO_API_KEY,
      EMAIL_FROM: FROM, AXION_OTP_PEPPER: PEPPER, PAYSTACK_SECRET_KEY: PAY,
    };
    const missing = Object.entries(required).filter(([, value]) => !value).map(([name]) => name);
    console.info("AXION diagnostic: secret presence", {
      SUPABASE_URL: !!URL0,
      SUPABASE_SERVICE_ROLE_KEY: !!KEY,
      BREVO_API_KEY: !!BREVO_API_KEY,
      EMAIL_FROM: !!FROM,
      AXION_OTP_PEPPER: !!PEPPER,
      PAYSTACK_SECRET_KEY: !!PAY,
    });
    if (missing.length) {
      console.error("AXION email verification missing secrets", missing);
      return out(503, { error: `Payment email verification is not configured. Missing: ${missing.join(", ")}.` });
    }
    const body = await req.json();
    const action = body.action;
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const reference = typeof body.reference === "string" ? body.reference.trim() : "";
    console.info("AXION diagnostic: request parsed", {
      action,
      emailPresent: !!email,
      recipientDomain: email.split("@")[1] || "unknown",
      referencePresent: !!reference,
    });
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
      return out(400, { error: "Enter a valid email address." });
    }
    if (action === "send_payment") {
      if (!await limited(req, email, "payment_code_send", 5, 3600)) {
        console.warn("AXION rate limit blocked request", { action: "payment_code_send", scope: "email_plus_ip", limit: 5, windowSeconds: 3600 });
        return out(429, { error: "Too many code requests. Try again later." });
      }
      const addressAllowed = await rpc("axion_consume_rate_limit", {
        p_action: "payment_code_send_email", p_key_hash: await hash(email), p_limit: 5, p_window_seconds: 3600,
      });
      if (addressAllowed !== true) {
        console.warn("AXION rate limit blocked request", { action: "payment_code_send_email", scope: "email_only", limit: 5, windowSeconds: 3600 });
        return out(429, { error: "This email has requested too many codes. Try again later." });
      }

      // Never send a code until Paystack confirms a successful transaction with matching
      // reference, amount, currency and receipt email.
      await getVerifiedPurchase(reference, email);
      await rpc("axion_cleanup_expired_email_verifications", {});
      const code = randomCode();
      console.info("AXION diagnostic: verification code generated", {
        codeGenerated: true,
        expiresInSeconds: 600,
      });
      const codeHash = await hash(`${PEPPER}:${email}:${reference}:${code}`);
      await rpc("axion_store_email_code", { p_email: email, p_code_hash: codeHash });
      console.info("AXION diagnostic: verification code stored", { stored: true });
      const providerMessageId = await sendBrevoEmail(email, code);
      return out(200, { success: true, expires_in_seconds: 600, provider_message_id: providerMessageId });
    }
    if (action === "verify_payment") {
      if (!await limited(req, email, "payment_code_verify", 10, 3600)) {
        return out(429, { error: "Too many verification attempts." });
      }
      await getVerifiedPurchase(reference, email);
      const code = typeof body.code === "string" ? body.code.trim().toUpperCase() : "";
      const digitCount = [...code].filter(char => char >= "0" && char <= "9").length;
      const letterCount = [...code].filter(char => char >= "A" && char <= "Z").length;
      if (!/^[A-Z0-9]{8}$/.test(code) || digitCount !== 5 || letterCount !== 3) {
        return out(400, { error: "Enter the 8-character code containing 5 digits and 3 letters." });
      }
      const token = randomToken();
      const ok = await rpc("axion_consume_email_code", {
        p_email: email, p_code_hash: await hash(`${PEPPER}:${email}:${reference}:${code}`), p_token_hash: await hash(token),
      });
      if (ok !== true) return out(400, { error: "That code is invalid, expired, or already used." });
      return out(200, { success: true, verification_token: token, expires_in_seconds: 900 });
    }
    return out(400, { error: "Invalid action." });
  } catch (e) {
    console.error("AXION payment email verification error", e);
    const message = e instanceof Error ? e.message : "Payment email verification failed.";
    const status = message.startsWith("Brevo email delivery failed") ? 502 :
      message.startsWith("Paystack verification failed") ? 502 : 400;
    return out(status, { error: message });
  }
});

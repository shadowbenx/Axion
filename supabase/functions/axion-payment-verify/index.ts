const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAYSTACK_SECRET_KEY = Deno.env.get("PAYSTACK_SECRET_KEY")!;
const RECOVERY_PEPPER = Deno.env.get("AXION_OTP_PEPPER") ?? Deno.env.get("VERIFICATION_CODE_PEPPER") ?? "";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};

function out(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: cors });
}

async function hash(value: string) {
  const bytes = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(bytes)].map(x => x.toString(16).padStart(2, "0")).join("");
}

function randomToken() {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return [...bytes].map(x => x.toString(16).padStart(2, "0")).join("");
}

/**
 * Derive the same high-entropy recovery code for the same verified reference.
 * This makes a verification retry safe if the first response is lost, without
 * storing the plaintext code in the database.
 */
async function recoveryCodeFor(reference: string) {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(RECOVERY_PEPPER),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "HMAC",
    key,
    new TextEncoder().encode("AXION-RECOVERY-V1:" + reference),
  );
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const chars = [...new Uint8Array(signature).slice(0, 12)]
    .map(value => alphabet[value & 31])
    .join("");
  return "AXN-" + chars.slice(0, 4) + "-" + chars.slice(4, 8) + "-" + chars.slice(8, 12);
}

async function rpc(name: string, args: Record<string, unknown>) {
  const response = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: SERVICE_ROLE_KEY,
      Authorization: `Bearer ${SERVICE_ROLE_KEY}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  const data = await response.json().catch(() => null);
  if (!response.ok) {
    console.error("Database RPC failed:", name, response.status);
    throw new Error("A secure payment database operation failed.");
  }
  return data;
}

async function allowed(req: Request) {
  const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  return await rpc("axion_consume_rate_limit", {
    p_action: "verify_payment",
    p_key_hash: await hash(ip),
    p_limit: 10,
    p_window_seconds: 3600,
  }) === true;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return out(405, { error: "Method not allowed." });

  try {
    if (![SUPABASE_URL, SERVICE_ROLE_KEY, PAYSTACK_SECRET_KEY, RECOVERY_PEPPER].every(Boolean)) {
      return out(503, { error: "Payment verification is not configured." });
    }
    if (!await allowed(req)) return out(429, { error: "Too many verification attempts. Try again later." });

    const body = await req.json().catch(() => ({}));
    const reference = typeof body.reference === "string" ? body.reference.trim() : "";
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    if (!/^axion_[a-f0-9]{32}$/.test(reference)) {
      return out(400, { error: "Enter the exact Paystack payment reference." });
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
      return out(400, { error: "Enter the email address used during Paystack checkout." });
    }

    const purchases = await rpc("axion_get_purchase_v3", { p_reference: reference });
    const purchase = Array.isArray(purchases) ? purchases[0] : null;
    if (!purchase) return out(404, { error: "That payment reference was not found." });
    if (String(purchase.customer_email ?? "").trim().toLowerCase() !== email) {
      return out(400, { error: "The email does not match the email saved for this payment." });
    }

    // Never trust the APK or the browser callback. Ask Paystack directly.
    const paystackResponse = await fetch(
      `https://api.paystack.co/transaction/verify/${encodeURIComponent(reference)}`,
      { headers: { Authorization: `Bearer ${PAYSTACK_SECRET_KEY}` } },
    );
    const paystackBody = await paystackResponse.json().catch(() => null);
    const transaction = paystackBody?.data;
    const transactionEmail = String(transaction?.customer?.email ?? "").trim().toLowerCase();

    if (!paystackResponse.ok ||
        !paystackBody?.status ||
        transaction?.status !== "success" ||
        transaction?.reference !== reference ||
        transaction?.amount !== purchase.amount_kobo ||
        transaction?.currency !== purchase.currency ||
        transactionEmail !== email) {
      return out(400, {
        error: "Paystack has not confirmed a successful payment matching this reference, amount, currency and email. If you were charged, retry shortly.",
      });
    }

    if (await rpc("axion_mark_purchase_paid_v3", { p_reference: reference }) !== true) {
      return out(409, { error: "This purchase could not be activated. Contact AXION support with your Paystack reference." });
    }
    if (await rpc("axion_create_entitlement_v4", { p_reference: reference }) !== true) {
      return out(500, { error: "Payment was confirmed, but ad-free access could not be created. Retry verification." });
    }

    const recoveryCode = await recoveryCodeFor(reference);
    const recoveryHash = await hash(`${RECOVERY_PEPPER}:${recoveryCode}`);
    const recoveryCodeAttached = await rpc("axion_attach_entitlement_recovery_hash", {
      p_reference: reference,
      p_recovery_hash: recoveryHash,
    }) === true;

    const accessToken = randomToken();
    if (await rpc("axion_issue_entitlement_access_token", {
      p_email: email,
      p_token_hash: await hash(accessToken),
    }) !== true) {
      return out(500, { error: "Payment was confirmed, but secure access could not be issued. Retry verification." });
    }

    return out(200, {
      success: true,
      ad_free: true,
      plan: purchase.plan,
      expires_at: null,
      access_token: accessToken,
      // Existing buyers keep their previously issued code; never overwrite it.
      recovery_code: recoveryCodeAttached ? recoveryCode : null,
      recovery_code_already_exists: !recoveryCodeAttached,
    });
  } catch (error) {
    console.error("payment verification error", error);
    return out(500, { error: "Payment could not be verified right now. You can retry with the same reference." });
  }
});

const URL0 = Deno.env.get("SUPABASE_URL")!;
const KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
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
function randomHex(n = 16) {
  const b = new Uint8Array(n);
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
    console.error("AXION payment database RPC failed", name, r.status, d);
    throw new Error(`Payment database request failed (HTTP ${r.status}).`);
  }
  return d;
}
async function paystack(body: unknown) {
  const r = await fetch("https://api.paystack.co/transaction/initialize", {
    method: "POST",
    headers: { Authorization: `Bearer ${PAY}`, "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  const d = await r.json().catch(() => null);
  if (!r.ok || !d?.status) {
    console.error("AXION Paystack initialization failed", r.status, d);
    throw new Error(d?.message || `Paystack could not initialize payment (HTTP ${r.status}).`);
  }
  return d.data;
}
async function limited(req: Request) {
  const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  return await rpc("axion_consume_rate_limit", {
    p_action: "initialize", p_key_hash: await hash(ip), p_limit: 5, p_window_seconds: 3600,
  }) === true;
}
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return out(405, { error: "Method not allowed" });
  try {
    if (![URL0, KEY, PAY].every(Boolean)) {
      return out(503, { error: "Payment service is not configured. Contact AXION support." });
    }
    if (!await limited(req)) return out(429, { error: "Too many payment attempts. Try again later." });

    const body = await req.json();
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const plan = typeof body.plan === "string" ? body.plan : "";
    const region = typeof body.price_region === "string" ? body.price_region.toLowerCase() : "ng";
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
      return out(400, { error: "Enter a valid receipt email address before continuing." });
    }
    if (plan !== "lifetime") return out(400, { error: "AXION currently offers one-time lifetime access only." });
    if (!["ng", "intl"].includes(region)) return out(400, { error: "Select a valid payment region." });

    // Values are in the currency's smallest unit: kobo for NGN, cents for USD.
    const currency = region === "ng" ? "NGN" : "USD";
    const amount = region === "ng" ? 10000 : 210;
    const reference = `axion_${randomHex(16)}`;

    await rpc("axion_create_pending_purchase_v4", {
      p_reference: reference,
      p_plan: "lifetime",
      p_amount_kobo: amount,
      p_email: email,
      p_price_region: region,
    });

    const checkout = await paystack({
      email,
      amount,
      currency,
      reference,
      metadata: {
        app: "AXION",
        plan: "lifetime",
        price_region: region,
        display_price: region === "ng" ? "NGN 100" : "USD 2.10",
        renewal: "none",
      },
      callback_url: "https://axion.site.je/payment-return",
    });
    return out(200, {
      success: true,
      authorization_url: checkout.authorization_url,
      reference,
      plan: "lifetime",
      amount_kobo: amount,
      currency,
      customer_email: email,
    });
  } catch (e) {
    console.error("AXION payment initialization error", e);
    return out(400, { error: e instanceof Error ? e.message : "Could not start Paystack checkout. Try again." });
  }
});

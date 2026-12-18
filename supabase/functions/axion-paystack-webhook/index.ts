const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;

/**
 * Backward-compatible Paystack webhook URL.
 * Keep the existing dashboard URL; delegate all processing to axion-adfree-api.
 */
Deno.serve(async (req: Request) => {
  if (req.method !== "POST") {
    return new Response(JSON.stringify({ error: "Method not allowed" }), {
      status: 405, headers: { "Content-Type": "application/json" },
    });
  }
  const signature = req.headers.get("x-paystack-signature") ?? req.headers.get("paystack-signature") ?? "";
  if (!signature || !SUPABASE_URL) {
    return new Response(JSON.stringify({ error: "Webhook is not configured" }), {
      status: 503, headers: { "Content-Type": "application/json" },
    });
  }
  const rawBody = await req.text();
  const response = await fetch(
    `${SUPABASE_URL}/functions/v1/axion-adfree-api/webhooks/paystack`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json", "x-paystack-signature": signature },
      body: rawBody,
    },
  );
  const body = await response.text();
  return new Response(body, {
    status: response.status,
    headers: { "Content-Type": response.headers.get("Content-Type") ?? "application/json" },
  });
});

const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};
function reply(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: cors });
}
async function sha256(value: string) {
  const bytes = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(bytes)].map(x => x.toString(16).padStart(2, "0")).join("");
}
async function rpc(name: string, args: Record<string, unknown>) {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: SERVICE_KEY,
      Authorization: `Bearer ${SERVICE_KEY}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  const data = await res.json().catch(() => null);
  if (!res.ok) throw new Error(`Database operation failed: ${name} (${res.status})`);
  return data;
}
async function limited(req: Request) {
  const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  return await rpc("axion_consume_rate_limit", {
    p_action: "refund_request",
    p_key_hash: await sha256(ip),
    p_limit: 3,
    p_window_seconds: 86400,
  }) === true;
}
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return reply(405, { error: "Method not allowed" });
  try {
    if (![SUPABASE_URL, SERVICE_KEY].every(Boolean)) {
      return reply(500, { error: "Server configuration incomplete" });
    }
    if (!await limited(req)) {
      return reply(429, { error: "Too many refund requests. Please try again later." });
    }
    const body = await req.json();
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const reference = typeof body.reference === "string" ? body.reference.trim() : "";
    const reason = typeof body.reason === "string" ? body.reason.trim() : "";
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) {
      return reply(400, { error: "Enter a valid purchase email address." });
    }
    if (reference && !/^axion_[a-f0-9]{32}$/.test(reference)) {
      return reply(400, { error: "Invalid payment reference." });
    }
    if (reason.length < 10 || reason.length > 2000) {
      return reply(400, { error: "Please provide a reason between 10 and 2000 characters." });
    }
    const requestId = await rpc("axion_submit_refund_request", {
      p_email: email,
      p_reference: reference || null,
      p_reason: reason,
    });
    return reply(200, {
      success: true,
      request_id: requestId,
      message: "Your refund request has been submitted for manual review. Submission does not guarantee approval.",
    });
  } catch (error) {
    console.error("refund request error", error);
    return reply(500, { error: "Could not submit your refund request. Please try again later." });
  }
});

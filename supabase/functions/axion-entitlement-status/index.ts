const URL0 = Deno.env.get("SUPABASE_URL")!;
const KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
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

async function rpc(name: string, args: Record<string, unknown>) {
  const response = await fetch(`${URL0}/rest/v1/rpc/${name}`, {
    method: "POST",
    headers: {
      apikey: KEY,
      Authorization: `Bearer ${KEY}`,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(args),
  });
  const data = await response.json().catch(() => null);
  if (!response.ok) throw new Error("Database operation failed");
  return data;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return out(405, { error: "Method not allowed" });

  try {
    const body = await req.json();
    const token = typeof body.access_token === "string" ? body.access_token : "";
    if (!/^[a-f0-9]{64}$/.test(token)) return out(200, { active: false });

    const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
    const allowed = await rpc("axion_consume_rate_limit", {
      p_action: "entitlement_status",
      p_key_hash: await hash(ip + ":" + token),
      p_limit: 60,
      p_window_seconds: 3600,
    });
    if (allowed !== true) return out(429, { active: null, error: "rate_limited" });

    const rows = await rpc("axion_check_entitlement_access_token", {
      p_token_hash: await hash(token),
    });
    const item = Array.isArray(rows) ? rows[0] : null;
    return out(200, {
      active: item?.active === true,
      plan: item?.plan ?? null,
      expires_at: item?.expires_at ?? null,
    });
  } catch (error) {
    console.error("entitlement status error", error);
    return out(503, { active: null, error: "status_unavailable" });
  }
});
const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_ROLE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const RECOVERY_PEPPERS = [Deno.env.get("AXION_OTP_PEPPER"), Deno.env.get("VERIFICATION_CODE_PEPPER")].filter((value): value is string => Boolean(value));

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
    throw new Error("A secure purchase-recovery operation failed.");
  }
  return data;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return out(405, { error: "Method not allowed." });

  try {
    if (![SUPABASE_URL, SERVICE_ROLE_KEY].every(Boolean) || RECOVERY_PEPPERS.length === 0) {
      return out(503, { error: "Purchase recovery is not configured." });
    }

    const body = await req.json().catch(() => ({}));
    const code = typeof body.recovery_code === "string" ? body.recovery_code.trim().toUpperCase() : "";
    if (!/^AXN-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$/.test(code)) {
      return out(400, { error: "Enter the recovery code issued after your completed purchase." });
    }

    const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
    if (await rpc("axion_consume_rate_limit", {
      p_action: "restore_recovery_ip",
      p_key_hash: await hash(ip),
      p_limit: 20,
      p_window_seconds: 3600,
    }) !== true) {
      return out(429, { error: "Too many recovery attempts from this connection. Try again later." });
    }

    const candidates = [...new Set([code, code.replace(/-/g, "")])];
    const submittedCodeHash = await hash(code);
    if (await rpc("axion_consume_rate_limit", {
      p_action: "restore_recovery_code",
      p_key_hash: await hash(ip + ":" + submittedCodeHash),
      p_limit: 5,
      p_window_seconds: 3600,
    }) !== true) {
      return out(429, { error: "Too many attempts with this recovery code. Try again later." });
    }

    let item: Record<string, unknown> | null = null;
    for (const pepper of RECOVERY_PEPPERS) {
      for (const candidate of candidates) {
        const recoveryHash = await hash(`${pepper}:${candidate}`);
        const rows = await rpc("axion_restore_entitlement_by_recovery_code", {
          p_recovery_hash: recoveryHash,
        });
        const found = Array.isArray(rows) ? rows[0] : null;
        if (found?.success === true) {
          item = found;
          break;
        }
      }
      if (item) break;
    }

    if (!item) {
      return out(404, { error: "No active purchase matched that recovery code. Check the code and try again." });
    }

    const email = String(item.customer_email ?? "").trim().toLowerCase();
    const accessToken = randomToken();
    if (!email || await rpc("axion_issue_entitlement_access_token", {
      p_email: email,
      p_token_hash: await hash(accessToken),
    }) !== true) {
      return out(500, { error: "The purchase was found, but secure access could not be restored. Try again." });
    }

    return out(200, {
      success: true,
      ad_free: true,
      plan: item.plan,
      expires_at: item.expires_at,
      access_token: accessToken,
    });
  } catch (error) {
    console.error("purchase restore error", error);
    return out(500, { error: "Could not restore the purchase right now. Please try again." });
  }
});

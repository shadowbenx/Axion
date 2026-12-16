
const SUPABASE_URL = Deno.env.get("SUPABASE_URL")!;
const SERVICE_KEY = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAYSTACK_KEY = Deno.env.get("PAYSTACK_SECRET_KEY")!;
const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-paystack-signature",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};
function reply(status: number, body: unknown) {
  return new Response(JSON.stringify(body), { status, headers: cors });
}
async function sha256(value: string) {
  const bytes = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return [...new Uint8Array(bytes)].map(x => x.toString(16).padStart(2,"0")).join("");
}
function randomHex(bytes = 32) {
  const a = new Uint8Array(bytes); crypto.getRandomValues(a);
  return [...a].map(x => x.toString(16).padStart(2,"0")).join("");
}
async function rpc(name: string, args: Record<string, unknown>) {
  const res = await fetch(`${SUPABASE_URL}/rest/v1/rpc/${name}`, {
    method:"POST", headers:{"apikey":SERVICE_KEY,"Authorization":`Bearer ${SERVICE_KEY}`,"Content-Type":"application/json"},
    body:JSON.stringify(args)
  });
  const data = await res.json().catch(()=>null);
  if (!res.ok) throw new Error(`Database operation failed: ${name} (${res.status})`);
  return data;
}
async function paystack(path: string, init?: RequestInit) {
  const res = await fetch(`https://api.paystack.co${path}`, {
    ...init, headers:{"Authorization":`Bearer ${PAYSTACK_KEY}`,"Content-Type":"application/json",...(init?.headers||{})}
  });
  const data = await res.json().catch(()=>null);
  if (!res.ok || !data?.status) throw new Error("Paystack request failed");
  return data.data;
}
async function limited(req: Request, action: string, limit: number, seconds: number) {
  const ip = req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
  return await rpc("axion_consume_rate_limit", {
    p_action:action, p_key_hash:await sha256(ip), p_limit:limit, p_window_seconds:seconds
  }) === true;
}
Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok",{headers:cors});
  if (req.method !== "POST") return reply(405,{error:"Method not allowed"});
  try {
    if (![SUPABASE_URL,SERVICE_KEY,PAYSTACK_KEY].every(Boolean)) throw new Error("Server configuration incomplete");
    if (!await limited(req,"initialize",5,3600)) return reply(429,{error:"Too many attempts. Try again later."});
    const body = await req.json();
    const email = typeof body.email === "string" ? body.email.trim().toLowerCase() : "";
    const plan = body.plan;
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) || email.length > 254) return reply(400,{error:"Enter a valid email address"});
    if (!["monthly","lifetime"].includes(plan)) return reply(400,{error:"Invalid plan"});
    const amount = plan === "monthly" ? 10000 : 305000;
    const reference = `axion_${randomHex(16)}`;
    const recoveryCode = randomHex(24).toUpperCase().match(/.{1,6}/g)!.join("-");
    const recoveryHash = await sha256(recoveryCode);
    await rpc("axion_create_pending_purchase", {
      p_reference:reference,p_plan:plan,p_amount_kobo:amount,p_recovery_hash:recoveryHash
    });
    const checkout = await paystack("/transaction/initialize", {
      method:"POST",
      body:JSON.stringify({email,amount,currency:"NGN",reference,metadata:{app:"AXION",plan},callback_url:"https://axion.site.je/payment-return"})
    });
    return reply(200,{authorization_url:checkout.authorization_url,reference,recovery_code:recoveryCode,plan,amount_kobo:amount,currency:"NGN"});
  } catch (e) {
    console.error("initialize error",e);
    return reply(500,{error:"Could not start payment. Please try again."});
  }
});

const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const PEPPER=Deno.env.get("AXION_OTP_PEPPER")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomToken(){const b=new Uint8Array(32);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
async function limited(req:Request){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:"verify",p_key_hash:await hash(ip),p_limit:20,p_window_seconds:3600})===true;}
async function activate(reference:string,code:string){
 const recoveryHash=await hash(`${PEPPER}:${code}`);
 if(await rpc("axion_verify_purchase_recovery",{p_reference:reference,p_recovery_hash:recoveryHash})!==true)throw new Error("Purchase reference or recovery code is invalid.");
 const rows=await rpc("axion_get_purchase_v3",{p_reference:reference});const p=Array.isArray(rows)?rows[0]:null;
 if(!p)throw new Error("Unknown payment reference");
 const r=await fetch(`https://api.paystack.co/transaction/verify/${encodeURIComponent(reference)}`,{headers:{Authorization:`Bearer ${PAY}`}});
 const j=await r.json().catch(()=>null);const t=j?.data;
 if(!r.ok||!j?.status||t?.status!=="success"||t?.reference!==reference||t?.currency!==p.currency||t?.amount!==p.amount_kobo||String(t?.customer?.email||"").trim().toLowerCase()!==p.customer_email)throw new Error("Payment is not confirmed yet. If you were charged, retry verification.");
 if(await rpc("axion_mark_purchase_paid_v3",{p_reference:reference})!==true)throw new Error("Purchase could not be confirmed.");
 if(await rpc("axion_create_entitlement_v3",{p_reference:reference})!==true)throw new Error("Payment confirmed but entitlement creation needs retry.");
 const entRows=await rpc("axion_restore_entitlement_by_recovery_code",{p_recovery_hash:recoveryHash});const ent=Array.isArray(entRows)?entRows[0]:null;
 if(!ent?.success||!ent.customer_email)throw new Error("Payment confirmed but entitlement could not be loaded.");
 const accessToken=randomToken();
 if(await rpc("axion_issue_entitlement_access_token",{p_email:ent.customer_email,p_token_hash:await hash(accessToken)})!==true)throw new Error("Could not create the ad-free access session.");
 return {plan:ent.plan,expires_at:ent.expires_at,accessToken};
}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PAY,PEPPER].every(Boolean))return out(503,{error:"Payment service is not configured."});
  if(!await limited(req))return out(429,{error:"Too many verification attempts."});
  const b=await req.json();const ref=typeof b.reference==="string"?b.reference:"";const code=typeof b.recovery_code==="string"?b.recovery_code.trim().toUpperCase():"";
  if(!/^axion_[a-f0-9]{32}$/.test(ref)||!/^AXN-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$/.test(code))return out(400,{error:"Enter a valid payment reference and recovery code."});
  const result=await activate(ref,code);
  return out(200,{success:true,plan:result.plan,expires_at:result.expires_at,ad_free:true,access_token:result.accessToken});
 }catch(e){console.error("payment verification error",e);return out(400,{error:e instanceof Error?e.message:"Payment could not be verified."});}
});

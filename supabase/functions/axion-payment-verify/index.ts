const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomToken(){const b=new Uint8Array(32);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
async function limited(req:Request){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:"verify_payment",p_key_hash:await hash(ip),p_limit:10,p_window_seconds:3600})===true;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PAY].every(Boolean))return out(503,{error:"Payment verification is not configured."});
  if(!await limited(req))return out(429,{error:"Too many verification attempts."});
  const b=await req.json();const ref=typeof b.reference==="string"?b.reference:"";const token=typeof b.verification_token==="string"?b.verification_token:"";
  if(!/^axion_[a-f0-9]{32}$/.test(ref)||!/^[a-f0-9]{64}$/.test(token))return out(400,{error:"Enter the payment reference and verification code."});
  const rows=await rpc("axion_get_purchase_v3",{p_reference:ref});const p=Array.isArray(rows)?rows[0]:null;
  if(!p)return out(404,{error:"Payment reference was not found."});
  const r=await fetch(`https://api.paystack.co/transaction/verify/${encodeURIComponent(ref)}`,{headers:{Authorization:`Bearer ${PAY}`}});
  const j=await r.json().catch(()=>null);const t=j?.data;
  if(!r.ok||!j?.status||t?.status!=="success"||t?.reference!==ref||t?.currency!==p.currency||t?.amount!==p.amount_kobo||String(t?.customer?.email||"").trim().toLowerCase()!==String(p.customer_email||"").toLowerCase())return out(400,{error:"Paystack has not confirmed this payment. If you were charged, retry shortly."});
  if(await rpc("axion_consume_payment_verification_token",{p_reference:ref,p_token_hash:await hash(token)})!==true)return out(400,{error:"The verification code is invalid, expired, already used, or belongs to another email."});
  if(await rpc("axion_mark_purchase_paid_v3",{p_reference:ref})!==true)return out(409,{error:"Payment could not be activated. Contact AXION support."});
  if(await rpc("axion_create_entitlement_v4",{p_reference:ref})!==true)return out(500,{error:"Payment confirmed but entitlement activation failed. Contact support with your Paystack reference."});
  const accessToken=randomToken();
  if(await rpc("axion_issue_entitlement_access_token",{p_email:p.customer_email,p_token_hash:await hash(accessToken)})!==true)return out(500,{error:"Payment confirmed but secure access could not be issued. Retry verification."});
  return out(200,{success:true,plan:p.plan,expires_at:p.plan==="monthly"?new Date(Date.now()+30*24*60*60*1000).toISOString():null,ad_free:true,access_token:accessToken});
 }catch(e){console.error("payment verification error",e);return out(500,{error:"Payment could not be verified. Please try again."});}
});
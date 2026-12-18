const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const BREVO=Deno.env.get("BREVO_API_KEY")!;
const FROM=Deno.env.get("EMAIL_FROM")??Deno.env.get("AXION_EMAIL_FROM")??"";
const FROM_NAME=Deno.env.get("EMAIL_FROM_NAME")??"AXION";
const PEPPER=Deno.env.get("AXION_OTP_PEPPER")!;
const PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomCode(){const alphabet="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";const b=new Uint8Array(12);crypto.getRandomValues(b);return [...b].map(x=>alphabet[x%alphabet.length]).join("");}
function randomToken(){const b=new Uint8Array(32);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
async function limited(req:Request,key:string,action:string,limit:number,seconds:number){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:action,p_key_hash:await hash(key+":"+ip),p_limit:limit,p_window_seconds:seconds})===true;}
async function getVerifiedPurchase(reference:string,email:string){
 if(!/^axion_[a-f0-9]{32}$/.test(reference))throw new Error("Enter a valid Paystack reference.");
 const rows=await rpc("axion_get_purchase_v3",{p_reference:reference});const p=Array.isArray(rows)?rows[0]:null;
 if(!p||String(p.customer_email||"").toLowerCase()!==email)throw new Error("The reference does not match this email address.");
 const r=await fetch(`https://api.paystack.co/transaction/verify/${encodeURIComponent(reference)}`,{headers:{Authorization:`Bearer ${PAY}`}});
 const j=await r.json().catch(()=>null);const t=j?.data;
 if(!r.ok||!j?.status||t?.status!=="success"||t?.reference!==reference||t?.currency!==p.currency||t?.amount!==p.amount_kobo||String(t?.customer?.email||"").trim().toLowerCase()!==email)throw new Error("Paystack has not confirmed this payment yet.");
 return p;
}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,BREVO,FROM,PEPPER,PAY].every(Boolean))return out(503,{error:"Payment email verification is not configured."});
  const body=await req.json();const action=body.action;
  const email=typeof body.email==="string"?body.email.trim().toLowerCase():"";
  const reference=typeof body.reference==="string"?body.reference.trim():"";
  if(!/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(email)||email.length>254)return out(400,{error:"Enter a valid email address."});
  if(action==="send_payment"){
   if(!await limited(req,email,"payment_code_send",3,3600))return out(429,{error:"Too many code requests. Try again later."});
   const addressAllowed=await rpc("axion_consume_rate_limit",{p_action:"payment_code_send_email",p_key_hash:await hash(email),p_limit:3,p_window_seconds:3600});
   if(addressAllowed!==true)return out(429,{error:"This email has requested too many codes. Try again later."});
   await getVerifiedPurchase(reference,email);
   await rpc("axion_cleanup_expired_email_verifications",{});
   const code=randomCode();const codeHash=await hash(PEPPER+":"+code);
   await rpc("axion_store_email_code",{p_email:email,p_code_hash:codeHash});
   const send=await fetch("https://api.brevo.com/v3/smtp/email",{method:"POST",headers:{"api-key":BREVO,"Content-Type":"application/json","accept":"application/json"},body:JSON.stringify({sender:{email:FROM,name:FROM_NAME},to:[{email}],subject:"Your AXION payment verification code",textContent:`Your AXION payment verification code is ${code}. It expires in 10 minutes and can only be used once. If you did not make this payment, ignore this email.`,htmlContent:`<div style="font-family:Arial,sans-serif;max-width:520px;margin:auto;padding:28px;background:#100d1a;color:#fff;border-radius:16px"><h1 style="color:#a78bfa">Confirm your AXION payment</h1><p>Enter this code in AXION to verify your Paystack payment:</p><div style="font-size:30px;font-weight:700;letter-spacing:6px;padding:18px;background:#211a32;border-radius:12px;text-align:center">${code}</div><p>This code expires in <b>10 minutes</b> and can only be used once.</p><p style="color:#aaa;font-size:12px">If you did not make this payment, ignore this email.</p></div>`})});
   if(!send.ok){console.error("Brevo rejected legacy email",send.status);return out(502,{error:"Could not send the verification email. Try again shortly."});}
   return out(200,{success:true,expires_in_seconds:600});
  }
  if(action==="verify_payment"){
   if(!await limited(req,email,"payment_code_verify",10,3600))return out(429,{error:"Too many verification attempts."});
   await getVerifiedPurchase(reference,email);
   const code=typeof body.code==="string"?body.code.trim().toUpperCase():"";
   if(!/^[A-HJ-NP-Z2-9]{12}$/.test(code))return out(400,{error:"Enter the 12-character code from your email."});
   const token=randomToken();
   const ok=await rpc("axion_consume_email_code",{p_email:email,p_code_hash:await hash(PEPPER+":"+code),p_token_hash:await hash(token)});
   if(ok!==true)return out(400,{error:"That code is invalid, expired, or already used."});
   return out(200,{success:true,verification_token:token,expires_in_seconds:900});
  }
  return out(400,{error:"Invalid action."});
 }catch(e){console.error("payment email verification error",e);return out(400,{error:e instanceof Error?e.message:"Payment email verification failed."});}
});
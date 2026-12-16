const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const RESEND=Deno.env.get("RESEND_API_KEY")!;
const FROM=Deno.env.get("AXION_EMAIL_FROM")!;
const PEPPER=Deno.env.get("AXION_OTP_PEPPER")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomCode(){const alphabet="ABCDEFGHJKLMNPQRSTUVWXYZ23456789";const b=new Uint8Array(12);crypto.getRandomValues(b);return [...b].map(x=>alphabet[x%alphabet.length]).join("");}
function randomToken(){const b=new Uint8Array(32);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error(`Database operation failed: ${name}`);return d;}
async function limited(req:Request,key:string,action:string,limit:number,seconds:number){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:action,p_key_hash:await hash(key+":"+ip),p_limit:limit,p_window_seconds:seconds})===true;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,RESEND,FROM,PEPPER].every(Boolean))return out(503,{error:"Email verification is not configured yet."});
  const body=await req.json();const action=body.action;
  const email=typeof body.email==="string"?body.email.trim().toLowerCase():"";
  if(!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)||email.length>254)return out(400,{error:"Enter a valid email address."});
  if(action==="send"){
   if(!await limited(req,email,"email_send",3,3600))return out(429,{error:"Too many code requests. Try again later."});
   const addressAllowed=await rpc("axion_consume_rate_limit",{p_action:"email_send_address",p_key_hash:await hash(email),p_limit:3,p_window_seconds:3600});
   if(addressAllowed!==true)return out(429,{error:"This email has requested too many codes. Try again later."});
   await rpc("axion_cleanup_expired_email_verifications",{});
   const code=randomCode();const codeHash=await hash(PEPPER+":"+code);
   await rpc("axion_store_email_code",{p_email:email,p_code_hash:codeHash});
   const send=await fetch("https://api.resend.com/emails",{method:"POST",headers:{Authorization:`Bearer ${RESEND}`,"Content-Type":"application/json"},body:JSON.stringify({from:FROM,to:[email],subject:"Your AXION verification code",text:`Your AXION verification code is ${code}. It expires in 10 minutes. If you did not request this, ignore this email.`,html:`<div style="font-family:Arial,sans-serif;max-width:520px;margin:auto;padding:28px;background:#100d1a;color:#fff;border-radius:16px"><h1 style="color:#a78bfa">Verify your email</h1><p>Use this code to continue with AXION:</p><div style="font-size:30px;font-weight:700;letter-spacing:6px;padding:18px;background:#211a32;border-radius:12px;text-align:center">${code}</div><p>This code expires in <b>10 minutes</b> and can only be used once.</p><p style="color:#aaa;font-size:12px">If you did not request this code, you can ignore this email.</p></div>`})});
   if(!send.ok){console.error("Resend rejected email",send.status);return out(502,{error:"Could not send the verification email. Try again shortly."});}
   return out(200,{success:true,expires_in_seconds:600});
  }
  if(action==="verify"){
   if(!await limited(req,email,"email_verify",10,3600))return out(429,{error:"Too many verification attempts."});
   const code=typeof body.code==="string"?body.code.trim().toUpperCase():"";
   if(!/^[A-HJ-NP-Z2-9]{12}$/.test(code))return out(400,{error:"Enter the 12-character code from your email."});
   const token=randomToken();
   const ok=await rpc("axion_consume_email_code",{p_email:email,p_code_hash:await hash(PEPPER+":"+code),p_token_hash:await hash(token)});
   if(ok!==true)return out(400,{error:"That code is invalid, expired, or already used."});
   return out(200,{success:true,verification_token:token,expires_in_seconds:900});
  }
  return out(400,{error:"Invalid action."});
 }catch(e){console.error("email verification error",e);return out(500,{error:"Email verification failed. Please try again."});}
});
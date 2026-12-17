const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PEPPER=Deno.env.get("AXION_OTP_PEPPER")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomToken(){const b=new Uint8Array(32);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
async function limited(req:Request,key:string,action:string,limit:number,seconds:number){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:action,p_key_hash:await hash(ip+":"+key),p_limit:limit,p_window_seconds:seconds})===true;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PEPPER].every(Boolean))return out(503,{error:"Purchase recovery is not configured."});
  const b=await req.json();
  const code=typeof b.recovery_code==="string"?b.recovery_code.trim().toUpperCase():"";
  const email=typeof b.email==="string"?b.email.trim().toLowerCase():"";
  const verificationToken=typeof b.verification_token==="string"?b.verification_token:"";
  let item:any=null;
  let entitlementEmail="";
  if(code){
   if(!/^AXN-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$/.test(code))return out(400,{error:"Enter a valid AXION recovery code."});
   if(!await limited(req,code,"restore",8,3600))return out(429,{error:"Too many recovery attempts. Try again later."});
   const recoveryHash=await hash(`${PEPPER}:${code}`);
   const rows=await rpc("axion_restore_entitlement_by_recovery_code",{p_recovery_hash:recoveryHash});
   item=Array.isArray(rows)?rows[0]:null;
   entitlementEmail=item?.customer_email||"";
  }else{
   if(!/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(email)||email.length>254||! /^[a-f0-9]{64}$/.test(verificationToken)){
    return out(400,{error:"Verify the purchase email before restoring access."});
   }
   if(!await limited(req,email,"restore_email",5,3600))return out(429,{error:"Too many email recovery attempts. Try again later."});
   const rows=await rpc("axion_restore_entitlement_by_email",{p_email:email,p_token_hash:await hash(verificationToken)});
   item=Array.isArray(rows)?rows[0]:null;
   entitlementEmail=email;
  }
  if(!item?.success||!entitlementEmail)return out(404,{error:"No active purchase was found for this email or recovery code."});
  const accessToken=randomToken();
  if(await rpc("axion_issue_entitlement_access_token",{p_email:entitlementEmail,p_token_hash:await hash(accessToken)})!==true)return out(500,{error:"Could not create a secure access session."});
  return out(200,{success:true,ad_free:true,plan:item.plan,expires_at:item.expires_at,access_token:accessToken});
 }catch(e){console.error("restore error",e);return out(500,{error:"Could not restore the purchase right now."});}
});

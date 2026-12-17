const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomToken(){const b=new Uint8Array(32);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(!URL0||!KEY)return out(503,{error:"Purchase restoration is not configured."});
  const b=await req.json();
  const email=typeof b.email==="string"?b.email.trim().toLowerCase():"";
  const token=typeof b.verification_token==="string"?b.verification_token:"";
  if(!/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(email)||email.length>254||!/^[a-f0-9]{64}$/.test(token))return out(400,{error:"Verify the purchase email before restoring access."});
  const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";
  const allowed=await rpc("axion_consume_rate_limit",{p_action:"restore_email",p_key_hash:await hash(ip+":"+email),p_limit:5,p_window_seconds:3600});
  if(allowed!==true)return out(429,{error:"Too many restoration attempts. Try again later."});
  const rows=await rpc("axion_restore_entitlement_by_email",{p_email:email,p_token_hash:await hash(token)});
  const item=Array.isArray(rows)?rows[0]:null;
  if(!item?.success)return out(404,{error:"No active purchase was found for this email."});
  const accessToken=randomToken();
  if(await rpc("axion_issue_entitlement_access_token",{p_email:email,p_token_hash:await hash(accessToken)})!==true)return out(500,{error:"Could not create a secure access session."});
  return out(200,{success:true,ad_free:true,plan:item.plan,expires_at:item.expires_at,access_token:accessToken});
 }catch(e){console.error("restore error",e);return out(500,{error:"Could not restore the purchase right now."});}
});
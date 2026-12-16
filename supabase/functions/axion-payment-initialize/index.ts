const URL0=Deno.env.get("SUPABASE_URL")!,KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!,PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomHex(n=16){const b=new Uint8Array(n);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error(typeof d?.message==="string"?d.message:`Database operation failed: ${name}`);return d;}
async function paystack(path:string,body:unknown){const r=await fetch(`https://api.paystack.co${path}`,{method:"POST",headers:{Authorization:`Bearer ${PAY}`,"Content-Type":"application/json"},body:JSON.stringify(body)});const d=await r.json().catch(()=>null);if(!r.ok||!d?.status)throw new Error("Paystack could not initialize payment");return d.data;}
async function limited(req:Request){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:"initialize",p_key_hash:await hash(ip),p_limit:5,p_window_seconds:3600})===true;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PAY].every(Boolean))return out(503,{error:"Payment service is not configured."});
  if(!await limited(req))return out(429,{error:"Too many payment attempts. Try again later."});
  const body=await req.json();const email=typeof body.email==="string"?body.email.trim().toLowerCase():"";const region=body.price_region;
  const token=typeof body.verification_token==="string"?body.verification_token:"";
  if(!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)||email.length>254)return out(400,{error:"Enter a valid email address."});
  if(!/^[a-f0-9]{64}$/.test(token))return out(400,{error:"Verify your email before paying."});
  if(!["ng","international"].includes(region))return out(400,{error:"Select a valid price region."});
  const amount=region==="ng"?10000:136700;
  const reference=`axion_${randomHex(16)}`;
  await rpc("axion_create_pending_purchase_v2",{p_reference:reference,p_amount_kobo:amount,p_email:email,p_price_region:region,p_token_hash:await hash(token)});
  const checkout=await paystack("/transaction/initialize",{email,amount,currency:"NGN",reference,metadata:{app:"AXION",plan:"lifetime",price_region:region,display_price:region==="ng"?"NGN 100":"USD 1.00 / NGN 1,367"},callback_url:"https://axion.site.je/payment-return"});
  return out(200,{success:true,authorization_url:checkout.authorization_url,reference,plan:"lifetime",amount_kobo:amount,currency:"NGN",price_region:region});
 }catch(e){console.error("payment initialize error",e);const message=e instanceof Error?e.message:"Could not start payment.";return out(400,{error:message.includes("already has a lifetime purchase")?message:"Could not start payment. Check your email verification and try again."});}
});
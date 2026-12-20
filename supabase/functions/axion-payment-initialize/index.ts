const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomHex(n=16){const b=new Uint8Array(n);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
async function limited(req:Request){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:"initialize",p_key_hash:await hash(ip),p_limit:5,p_window_seconds:3600})===true;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PAY].every(Boolean))return out(503,{error:"Payment service is not configured."});
  if(!await limited(req))return out(429,{error:"Too many payment attempts. Try again later."});
  const b=await req.json();
  const email=typeof b.email==="string"?b.email.trim().toLowerCase():"";
  const plan=typeof b.plan==="string"?b.plan:"";
  const priceRegion=typeof b.price_region==="string"?b.price_region:"";
  if(!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)||email.length>254)return out(400,{error:"Enter a valid email address."});
  if(plan!=="lifetime"||!["ng","intl"].includes(priceRegion))return out(400,{error:"Select a valid lifetime access option."});
  // Both regional options are permanent lifetime access. Only currency and one-time amount differ.
  const amount=priceRegion==="ng"?10000:210;
  const currency=priceRegion==="ng"?"NGN":"USD";
  const reference=`axion_${randomHex(16)}`;
  await rpc("axion_create_pending_purchase_v4",{p_reference:reference,p_plan:"lifetime",p_amount_kobo:amount,p_email:email,p_price_region:priceRegion});
  const response=await fetch("https://api.paystack.co/transaction/initialize",{method:"POST",headers:{Authorization:`Bearer ${PAY}`,"Content-Type":"application/json"},body:JSON.stringify({email,amount,currency,reference,metadata:{app:"AXION",plan:"lifetime",price_region:priceRegion,access_type:"lifetime",renewal:"none"},callback_url:"https://axion.site.je/payment-return"})});
  const result=await response.json().catch(()=>null);
  if(!response.ok||!result?.status)throw new Error("Paystack could not initialize payment");
  return out(200,{success:true,authorization_url:result.data.authorization_url,access_code:result.data.access_code,reference,plan:"lifetime",amount_minor:amount,currency,price_region:priceRegion,customer_email:email});
 }catch(e){console.error("payment initialize error",e);return out(400,{error:e instanceof Error?e.message:"Could not start payment. Try again."});}
});
const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const cors={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Headers":"authorization, x-client-info, apikey, content-type","Access-Control-Allow-Methods":"POST, OPTIONS","Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers:cors});}
async function hash(s:string){const b=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(s));return [...new Uint8Array(b)].map(x=>x.toString(16).padStart(2,"0")).join("");}
function randomHex(n=16){const b=new Uint8Array(n);crypto.getRandomValues(b);return [...b].map(x=>x.toString(16).padStart(2,"0")).join("");}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{apikey:KEY,Authorization:`Bearer ${KEY}`,"Content-Type":"application/json"},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database operation failed");return d;}
async function paystack(path:string,body:unknown){const r=await fetch(`https://api.paystack.co${path}`,{method:"POST",headers:{Authorization:`Bearer ${PAY}`,"Content-Type":"application/json"},body:JSON.stringify(body)});const d=await r.json().catch(()=>null);if(!r.ok||!d?.status)throw new Error("Paystack could not initialize payment");return d.data;}
async function limited(req:Request){const ip=req.headers.get("x-forwarded-for")?.split(",")[0]?.trim()||"unknown";return await rpc("axion_consume_rate_limit",{p_action:"initialize",p_key_hash:await hash(ip),p_limit:5,p_window_seconds:3600})===true;}
Deno.serve(async(req:Request)=>{
 if(req.method==="OPTIONS")return new Response("ok",{headers:cors});
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PAY].every(Boolean))return out(503,{error:"Payment service is not configured."});
  if(!await limited(req))return out(429,{error:"Too many payment attempts. Try again later."});
  const body=await req.json();
  const email=typeof body.email==="string"?body.email.trim().toLowerCase():"";
  const plan=typeof body.plan==="string"?body.plan:"";
  if(!/^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$/.test(email)||email.length>254)return out(400,{error:"Enter a valid email address."});
  if(!["monthly","lifetime"].includes(plan))return out(400,{error:"Select a valid plan."});
  const amount=plan==="monthly"?71000:305000;
  const reference=`axion_${randomHex(16)}`;
  await rpc("axion_create_pending_purchase_v4",{p_reference:reference,p_plan:plan,p_amount_kobo:amount,p_email:email,p_price_region:"ng"});
  const displayPrice=plan==="monthly"?"USD 0.51 / NGN 710":"USD 2.19 / NGN 3,050";
  const checkout=await paystack("/transaction/initialize",{email,amount,currency:"NGN",reference,metadata:{app:"AXION",plan,price_region:"ng",display_price:displayPrice,renewal:plan==="monthly"?"manual monthly":"none"},callback_url:"https://axion.site.je/payment-return"});
  return out(200,{success:true,authorization_url:checkout.authorization_url,reference,plan,amount_kobo:amount,currency:"NGN",customer_email:email});
 }catch(e){console.error("payment initialize error",e);return out(400,{error:e instanceof Error?e.message:"Could not start payment. Try again."});}
});
const URL0=Deno.env.get("SUPABASE_URL")!;
const KEY=Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
const PAY=Deno.env.get("PAYSTACK_SECRET_KEY")!;
const headers={"Content-Type":"application/json"};
function out(status:number,body:unknown){return new Response(JSON.stringify(body),{status,headers});}
async function rpc(name:string,args:Record<string,unknown>){const r=await fetch(`${URL0}/rest/v1/rpc/${name}`,{method:"POST",headers:{...headers,apikey:KEY,Authorization:`Bearer ${KEY}`},body:JSON.stringify(args)});const d=await r.json().catch(()=>null);if(!r.ok)throw new Error("Database RPC failed");return d;}
async function signature(raw:string,sig:string){const k=await crypto.subtle.importKey("raw",new TextEncoder().encode(PAY),{name:"HMAC",hash:"SHA-512"},false,["sign"]);const bytes=new Uint8Array(await crypto.subtle.sign("HMAC",k,new TextEncoder().encode(raw)));const hex=[...bytes].map(x=>x.toString(16).padStart(2,"0")).join("");if(hex.length!==sig.length)return false;let d=0;for(let i=0;i<hex.length;i++)d|=hex.charCodeAt(i)^sig.toLowerCase().charCodeAt(i);return d===0;}
async function activate(reference:string){
 const rows=await rpc("axion_get_purchase_v3",{p_reference:reference});const p=Array.isArray(rows)?rows[0]:null;if(!p)throw new Error("Unknown reference");
 const r=await fetch(`https://api.paystack.co/transaction/verify/${encodeURIComponent(reference)}`,{headers:{Authorization:`Bearer ${PAY}`}});
 const j=await r.json().catch(()=>null);const t=j?.data;
 if(!r.ok||!j?.status||t?.status!=="success"||t?.reference!==reference||t?.currency!==p.currency||t?.amount!==p.amount_kobo||String(t?.customer?.email||"").trim().toLowerCase()!==p.customer_email)throw new Error("Transaction verification failed");
 if(await rpc("axion_mark_purchase_paid_v3",{p_reference:reference})!==true)throw new Error("Purchase could not be marked paid");
 if(await rpc("axion_create_entitlement_v3",{p_reference:reference})!==true)throw new Error("Entitlement could not be created");
}
Deno.serve(async(req:Request)=>{
 if(req.method!=="POST")return out(405,{error:"Method not allowed"});
 try{
  if(![URL0,KEY,PAY].every(Boolean))return out(503,{error:"Webhook is not configured"});
  const raw=await req.text();const sig=req.headers.get("x-paystack-signature")||req.headers.get("paystack-signature")||"";
  if(!await signature(raw,sig))return out(401,{error:"Invalid signature"});
  const e=JSON.parse(raw);
  if(e.event==="charge.success"&&typeof e.data?.reference==="string"){
    const ref=e.data.reference;await activate(ref);
    await rpc("axion_record_payment_event",{p_provider_event_id:`charge.success:${ref}:${e.data.id??"unknown"}`,p_reference:ref,p_event_type:e.event});
  }
  if(e.event==="refund.processed"){
    const d=e.data||{};const ref=d.transaction?.reference||d.transaction_reference;
    if(typeof ref==="string"&&d.status==="processed"&&d.fully_deducted===true){
      await rpc("axion_revoke_refunded_purchase",{p_reference:ref,p_paystack_refund_id:String(d.id??"")});
      await rpc("axion_record_payment_event",{p_provider_event_id:`refund.processed:${d.id??ref}`,p_reference:ref,p_event_type:e.event});
    }
  }
  if(["refund.pending","refund.processing","refund.failed","refund.needs-attention"].includes(e.event)){
    const d=e.data||{};const ref=d.transaction?.reference||d.transaction_reference;
    if(typeof ref==="string")await rpc("axion_record_payment_event",{p_provider_event_id:`${e.event}:${d.id??ref}`,p_reference:ref,p_event_type:e.event});
  }
  return out(200,{received:true});
 }catch(err){console.error("webhook processing failed",err);return out(500,{error:"Webhook processing failed"});}
});

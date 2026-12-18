package com.my.kizzy.feature_settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import com.my.kizzy.preference.Prefs

/** Email-token client for AXION ad-free access; independent of Discord Gateway credentials. */
object AxionAdFreeApi {
 private const val BASE="https://bckornaslcedovpameyz.supabase.co/functions/v1/axion-adfree-api"
 private const val PUBLISHABLE_KEY="sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0"
 suspend fun initializePayment(email:String,currency:String)=request("POST","/payments/initialize",null,JSONObject().put("email",email).put("plan","one_time").put("currency",currency))
 suspend fun verifyCode(reference:String,email:String,code:String)=request("POST","/verify-code",null,JSONObject().put("payment_reference",reference).put("email",email).put("code",code))
 suspend fun requestLegacyCode(email:String,recoveryCode:String)=request("POST","/legacy/request-code",null,JSONObject().put("email",email).put("recovery_code",recoveryCode))
 suspend fun linkLegacyEntitlement(email:String,recoveryCode:String,code:String)=request("POST","/legacy/link",null,JSONObject().put("email",email).put("recovery_code",recoveryCode).put("code",code))
 suspend fun entitlementStatus(token:String)=request("GET","/entitlement/status",token,null)
 private suspend fun request(method:String,path:String,token:String?,body:JSONObject?):JSONObject=withContext(Dispatchers.IO){
  val c=(URL("$BASE$path").openConnection() as HttpURLConnection).apply{
   requestMethod=method;connectTimeout=20000;readTimeout=20000
   setRequestProperty("apikey",PUBLISHABLE_KEY);setRequestProperty("Accept","application/json")
   if(!token.isNullOrBlank())setRequestProperty("Authorization","Bearer $token")
   if(body!=null){doOutput=true;setRequestProperty("Content-Type","application/json")}
  }
  try{
   if(body!=null)c.outputStream.use{it.write(body.toString().toByteArray(Charsets.UTF_8))}
   val status=c.responseCode;val stream=if(status in 200..299)c.inputStream else c.errorStream
   val raw=stream?.bufferedReader()?.use{it.readText()}.orEmpty();val result=if(raw.isBlank())JSONObject() else JSONObject(raw)
   if(status !in 200..299)throw IllegalStateException(result.optString("error").ifBlank{"AXION ad-free service returned HTTP $status."})
   result
  }finally{c.disconnect()}
 }
}

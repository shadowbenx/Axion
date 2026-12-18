package com.my.kizzy.feature_settings
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.my.kizzy.preference.Prefs
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoveAdsScreen(onBackPressed:()->Unit){
 val context=LocalContext.current;val scope=rememberCoroutineScope()
 var email by remember{mutableStateOf(Prefs[Prefs.PAYMENT_EMAIL,""])}
 var currency by remember{mutableStateOf("NGN")}
 var reference by remember{mutableStateOf(Prefs[Prefs.PAYMENT_PENDING_REFERENCE,""])}
 var code by remember{mutableStateOf("")};var recoveryCode by remember{mutableStateOf("")};var legacyEmailCode by remember{mutableStateOf("")}
 var accessToken by remember{mutableStateOf(Prefs[Prefs.ACCESS_TOKEN,""])}
 var adFreeActive by remember{mutableStateOf(Prefs[Prefs.AD_FREE_SERVER_ACTIVE,false])}
 var loading by remember{mutableStateOf(false)};var message by remember{mutableStateOf("")};var success by remember{mutableStateOf(false)}
 fun refresh(){
  if(accessToken.isBlank()){adFreeActive=false;return}
  scope.launch{loading=true;try{
   val status=AxionAdFreeApi.entitlementStatus(accessToken);adFreeActive=status.optBoolean("ad_free_active",false)
   Prefs[Prefs.AD_FREE_SERVER_ACTIVE]=adFreeActive
   if(!adFreeActive){Prefs.remove(Prefs.ACCESS_TOKEN);accessToken=""}
  }catch(e:Exception){message=e.message?:"Could not refresh entitlement status."}finally{loading=false}}
 }
 LaunchedEffect(accessToken){refresh()}
 Scaffold(topBar={TopAppBar(title={Text("Remove Ads",fontWeight=FontWeight.Bold)},navigationIcon={IconButton(onClick=onBackPressed){Icon(Icons.AutoMirrored.Filled.ArrowBack,contentDescription="Back")}})}){padding->
  Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
   Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primaryContainer)){Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
    Row(verticalAlignment=Alignment.CenterVertically){Icon(Icons.Default.Verified,contentDescription=null);Text(" AXION Ad-free",fontWeight=FontWeight.Bold,style=MaterialTheme.typography.titleLarge)}
    Text("Purchases and ad-free access are verified by email. Discord Gateway login is not required.")
    Text(if(adFreeActive)"Ad-free access is active for $email." else "Ad-free access is not currently active.")
   }}
   if(adFreeActive){
    OutlinedButton(onClick={Prefs.remove(Prefs.ACCESS_TOKEN);Prefs[Prefs.AD_FREE_SERVER_ACTIVE]=false;accessToken="";adFreeActive=false;message="This device has been signed out of ad-free access."},modifier=Modifier.fillMaxWidth()){Text("Sign out this device")}
    OutlinedButton(onClick=::refresh,modifier=Modifier.fillMaxWidth(),enabled=!loading){Text("Refresh entitlement")}
   }else{
    Text("One-time ad-free purchase",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
    Text("One payment. No monthly or recurring charges. One active purchase per email.")
    OutlinedTextField(value=email,onValueChange={email=it.trim().take(254)},modifier=Modifier.fillMaxWidth(),label={Text("Email address")},singleLine=true)
    Card{Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
     Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected=currency=="NGN",onClick={currency="NGN"});Column(Modifier.weight(1f)){Text("Nigeria (NGN)",fontWeight=FontWeight.SemiBold);Text("₦100 • temporary test price")}}
     Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected=currency=="USD",onClick={currency="USD"});Column(Modifier.weight(1f)){Text("International (USD)",fontWeight=FontWeight.SemiBold);Text("\$2.00 • one-time")}}
    }}
    Button(onClick={scope.launch{loading=true;try{
     val normalized=email.trim().lowercase();val result=AxionAdFreeApi.initializePayment(normalized,currency)
     reference=result.optString("reference");val checkout=result.optString("authorization_url")
     if(reference.isBlank()||checkout.isBlank())error("Payment service returned incomplete checkout details.")
     Prefs[Prefs.PAYMENT_PENDING_REFERENCE]=reference;Prefs[Prefs.PAYMENT_EMAIL]=normalized
     context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(checkout)))
     message="Complete Paystack checkout. Brevo will email your 10-character code after payment is confirmed."
    }catch(e:Exception){message=e.message?:"Could not initialize Paystack checkout."}finally{loading=false}}},modifier=Modifier.fillMaxWidth(),enabled=!loading&&email.contains("@")&&email.contains(".")){Text(if(loading)"Please wait…" else "Continue to Paystack")}
    if(reference.isNotBlank()){
     Text("Verify your payment",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
     Text("Enter the code sent to your email after Paystack confirms payment.")
     OutlinedTextField(value=code,onValueChange={code=it.uppercase().filter(Char::isLetterOrDigit).take(10)},modifier=Modifier.fillMaxWidth(),label={Text("10-character Brevo code")},singleLine=true)
     Button(onClick={scope.launch{loading=true;try{
      val result=AxionAdFreeApi.verifyCode(reference,email.trim().lowercase(),code.trim());val token=result.optString("access_token")
      if(!result.optBoolean("success")||token.isBlank())error("The code is invalid, expired, or already used.")
      Prefs[Prefs.ACCESS_TOKEN]=token;Prefs[Prefs.PAYMENT_EMAIL]=email.trim().lowercase();Prefs[Prefs.AD_FREE_SERVER_ACTIVE]=true
      accessToken=token;adFreeActive=true;message="Email verified. Ad-free access is active on this device.";success=true
     }catch(e:Exception){message=e.message?:"Could not verify payment."}finally{loading=false}}},modifier=Modifier.fillMaxWidth(),enabled=!loading&&code.length==10){Text(if(loading)"Verifying…" else "Verify payment")}
    }
    Divider()
    Text("Restore a legacy purchase",style=MaterialTheme.typography.titleMedium,fontWeight=FontWeight.Bold)
    Text("Enter the original recovery code. AXION will send a separate verification code to the email above before linking the purchase.")
    OutlinedTextField(value=recoveryCode,onValueChange={recoveryCode=it.take(64)},modifier=Modifier.fillMaxWidth(),label={Text("Legacy recovery code")},singleLine=true)
    OutlinedButton(onClick={scope.launch{loading=true;try{
     val result=AxionAdFreeApi.requestLegacyCode(email.trim().lowercase(),recoveryCode.trim())
     if(!result.optBoolean("success"))error("Could not send the legacy verification code.")
     message="A 10-character verification code has been sent to your email."
    }catch(e:Exception){message=e.message?:"Could not send the legacy verification code."}finally{loading=false}}},modifier=Modifier.fillMaxWidth(),enabled=!loading&&email.contains("@")&&recoveryCode.trim().length>=8){Text("Send verification code")}
    OutlinedTextField(value=legacyEmailCode,onValueChange={legacyEmailCode=it.uppercase().filter(Char::isLetterOrDigit).take(10)},modifier=Modifier.fillMaxWidth(),label={Text("Legacy email verification code")},singleLine=true)
    OutlinedButton(onClick={scope.launch{loading=true;try{
     val result=AxionAdFreeApi.linkLegacyEntitlement(email.trim().lowercase(),recoveryCode.trim(),legacyEmailCode.trim());val token=result.optString("access_token")
     if(!result.optBoolean("success")||token.isBlank())error("Recovery or email verification code is invalid or expired.")
     Prefs[Prefs.ACCESS_TOKEN]=token;Prefs[Prefs.PAYMENT_EMAIL]=email.trim().lowercase();Prefs[Prefs.AD_FREE_SERVER_ACTIVE]=true
     accessToken=token;adFreeActive=true;message="Your legacy purchase has been restored to this verified email.";success=true
    }catch(e:Exception){message=e.message?:"Could not restore the legacy purchase."}finally{loading=false}}},modifier=Modifier.fillMaxWidth(),enabled=!loading&&legacyEmailCode.length==10&&recoveryCode.trim().length>=8){Text("Restore existing purchase")}
   }
   if(message.isNotBlank())Text(message,color=MaterialTheme.colorScheme.primary)
  }
 }
 if(success)AlertDialog(onDismissRequest={success=false},title={Text("Ad-free access confirmed")},text={Text("AXION has confirmed your email-linked entitlement with its backend.")},confirmButton={TextButton(onClick={success=false}){Text("Done")}})
}

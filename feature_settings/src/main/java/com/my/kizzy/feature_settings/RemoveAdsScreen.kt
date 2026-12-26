package com.my.kizzy.feature_settings

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.my.kizzy.preference.Prefs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoveAdsScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(Prefs[Prefs.PAYMENT_EMAIL, ""]) }
    var confirmed by remember { mutableStateOf(false) }
    var priceRegion by remember { mutableStateOf("ng") }
    var reference by remember { mutableStateOf(Prefs[Prefs.PAYMENT_PENDING_REFERENCE, ""]) }
    var checkoutUrl by remember { mutableStateOf(Prefs[Prefs.PAYMENT_CHECKOUT_URL, ""]) }
    var showCheckout by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var codeExpiresAt by remember { mutableLongStateOf(0L) }
    var secondsRemaining by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }
    var adFreeActive by remember { mutableStateOf(Prefs.isAdFree()) }

    LaunchedEffect(codeSent, codeExpiresAt) {
        if (codeSent && codeExpiresAt > 0L) {
            while (true) {
                val remaining = ((codeExpiresAt - System.currentTimeMillis() + 999L) / 1000L)
                    .coerceAtLeast(0L).toInt()
                secondsRemaining = remaining
                if (remaining == 0) break
                delay(1000L)
            }
        }
    }

    fun apply(result: org.json.JSONObject) {
        val accessToken = result.optString("access_token")
        require(Regex("^[a-f0-9]{64}$").matches(accessToken)) {
            "Payment was verified, but a secure access token was not returned. Contact AXION support."
        }
        Prefs[Prefs.ACCESS_TOKEN] = accessToken
        Prefs[Prefs.AD_FREE_LIFETIME] = true
        Prefs[Prefs.AD_FREE_UNTIL] = 0L
        adFreeActive = true
        Prefs.remove(Prefs.PAYMENT_PENDING_REFERENCE)
        Prefs.remove(Prefs.PAYMENT_CHECKOUT_URL)
        reference = ""
        checkoutUrl = ""
        code = ""
        token = ""
        codeSent = false
        codeExpiresAt = 0L
        secondsRemaining = 0
        success = true
    }

    fun sendCode() {
        if (loading) return
        if (!Regex("^axion_[a-f0-9]{32}$").matches(reference.trim())) {
            message = "Complete Paystack checkout first, or enter the exact reference from your receipt."
            return
        }
        if (email.isBlank()) {
            message = "Enter the email address used for your Paystack payment."
            return
        }
        scope.launch {
            loading = true
            try {
                val result = AxionPaymentApi.sendPaymentCode(email.trim().lowercase(), reference.trim())
                codeSent = result.optBoolean("success")
                if (!codeSent) error("Could not send the verification code.")
                codeExpiresAt = System.currentTimeMillis() + 600_000L
                secondsRemaining = 600
                code = ""
                Prefs[Prefs.PAYMENT_EMAIL] = email.trim().lowercase()
                message = "AXION submitted your code to the email provider. Check Inbox, Spam and Promotions. The code expires in 10 minutes."
            } catch (e: Exception) { message = e.message ?: "Could not send the verification code." }
            finally { loading = false }
        }
    }

    fun verifyPayment() {
        if (loading || code.length != 8) return
        if (!Regex("^axion_[a-f0-9]{32}$").matches(reference.trim())) {
            message = "Enter the exact Paystack reference for this payment."
            return
        }
        scope.launch {
            loading = true
            try {
                val codeResult = AxionPaymentApi.verifyPaymentCode(email.trim().lowercase(), reference.trim(), code.trim())
                token = codeResult.optString("verification_token")
                if (!codeResult.optBoolean("success") || token.isBlank()) error("That code is invalid, expired, or already used. Request a new one.")
                val result = AxionPaymentApi.verify(reference.trim(), token)
                if (!result.optBoolean("success")) error(result.optString("error", "Payment verification failed."))
                apply(result)
                message = "Payment verified. Ad-free access is active."
            } catch (e: Exception) { token = ""; message = e.message ?: "Could not verify payment." }
            finally { loading = false }
        }
    }

    fun restore() {
        if (loading || code.length != 8) return
        if (!Regex("^axion_[a-f0-9]{32}$").matches(reference.trim())) {
            message = "Enter the exact Paystack reference for the existing purchase."
            return
        }
        scope.launch {
            loading = true
            try {
                val codeResult = AxionPaymentApi.verifyPaymentCode(email.trim().lowercase(), reference.trim(), code.trim())
                val restoreToken = codeResult.optString("verification_token")
                if (!codeResult.optBoolean("success") || restoreToken.isBlank()) error("That code is invalid, expired, or already used. Request a new one.")
                val result = AxionPaymentApi.restore(email.trim().lowercase(), restoreToken)
                if (!result.optBoolean("success")) error("No active purchase was found for this email.")
                apply(result)
                message = "Your existing ad-free purchase has been restored."
            } catch (e: Exception) { message = e.message ?: "Could not restore access." }
            finally { loading = false }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text("Remove Ads", fontWeight = FontWeight.Bold) }, navigationIcon = {
            IconButton(onClick = onBackPressed) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        })
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Verified, contentDescription = null)
                        Text(" Ad-free AXION", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    }
                    Text("Paystack processes payments. AXION verifies each successful payment with Paystack and Supabase.")
                    if (adFreeActive) Text("Already paid successfully — ad-free access is active on this device.", fontWeight = FontWeight.SemiBold)
                }
            }
            if (adFreeActive) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Already paid successfully", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text("Your one-time purchase is active. Ads are disabled for this account on this device. You do not need to pay again.")
                    }
                }
            } else {
            Text("Choose your plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = priceRegion == "ng", onClick = { priceRegion = "ng" })
                    Column(Modifier.weight(1f)) {
                        Text("Lifetime access — Nigeria", fontWeight = FontWeight.SemiBold)
                        Text("One-time payment • permanent ad-free access • no renewal")
                    }
                    Text("₦100", fontWeight = FontWeight.Bold)
                }
            }
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = priceRegion == "intl", onClick = { priceRegion = "intl" })
                    Column(Modifier.weight(1f)) {
                        Text("Lifetime access — International", fontWeight = FontWeight.SemiBold)
                        Text("One-time payment • no renewal")
                    }
                    Text("$2.10", fontWeight = FontWeight.Bold)
                }
            }
            OutlinedTextField(value = email, onValueChange = {
                email = it
                confirmed = false
                codeSent = false
                codeExpiresAt = 0L
                secondsRemaining = 0
                code = ""
                token = ""
            }, modifier = Modifier.fillMaxWidth(), label = { Text("Email for your Paystack receipt") }, singleLine = true)
            OutlinedTextField(value = reference, onValueChange = {
                reference = it.trim()
                codeSent = false
                codeExpiresAt = 0L
                secondsRemaining = 0
                code = ""
                token = ""
            }, modifier = Modifier.fillMaxWidth(), label = { Text("Paystack payment reference") },
                supportingText = { Text("For an existing purchase, enter the reference from your Paystack receipt.") },
                singleLine = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                Text("I confirm this is the email address I will use at Paystack.")
            }
            Text("Double-check your email before continuing. The verification code goes to the email used for the Paystack payment.")
            Text("Both options are one-time payments for permanent ad-free access. There are no subscriptions, expiry dates, or automatic renewals. Completed payments are final except where a refund is required by applicable law.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = {
                scope.launch {
                    loading = true
                    try {
                        val result = AxionPaymentApi.initialize(email.trim().lowercase(), priceRegion)
                        val checkout = result.optString("authorization_url")
                        reference = result.optString("reference")
                        if (checkout.isBlank() || reference.isBlank()) error("Payment service returned incomplete checkout details.")
                        checkoutUrl = checkout
                        Prefs[Prefs.PAYMENT_PENDING_REFERENCE] = reference
                        Prefs[Prefs.PAYMENT_CHECKOUT_URL] = checkout
                        Prefs[Prefs.PAYMENT_EMAIL] = email.trim().lowercase()
                        codeSent = false
                        code = ""
                        token = ""
                        showCheckout = true
                    } catch (e: Exception) { message = e.message ?: "Could not start Paystack checkout." }
                    finally { loading = false }
                }
            }, modifier = Modifier.fillMaxWidth(), enabled = !loading && confirmed && email.contains("@") && email.contains(".")) {
                Text(if (loading) "Please wait…" else "Pay securely in AXION")
            }
            if (reference.isNotBlank()) {
                Text("Payment confirmation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("When checkout is complete, tap the confirmation button. AXION calls its Supabase Edge Function, which verifies the transaction amount, currency, reference and receipt email directly with Paystack before sending your one-time verification code.")
                OutlinedButton(onClick = ::sendCode, modifier = Modifier.fillMaxWidth(), enabled = !loading && Regex("^axion_[a-f0-9]{32}$").matches(reference.trim())) {
                    Text(if (codeSent) "Resend verification code" else "Check payment & send code")
                }
                if (codeSent) {
                    Text(
                        if (secondsRemaining > 0) {
                            "Code expires in ${secondsRemaining / 60}:${(secondsRemaining % 60).toString().padStart(2, "0")}"
                        } else {
                            "Code expired. Request a new verification code."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(value = code, onValueChange = {
                        code = it.uppercase().filter(Char::isLetterOrDigit).take(8)
                    }, modifier = Modifier.fillMaxWidth(), label = { Text("8-character code (5 digits, 3 letters)") }, singleLine = true)
                    Button(onClick = ::verifyPayment, modifier = Modifier.fillMaxWidth(), enabled = !loading && code.length == 8) {
                        Text(if (loading) "Verifying…" else "Verify payment")
                    }
                    OutlinedButton(onClick = ::restore, modifier = Modifier.fillMaxWidth(), enabled = !loading && code.length == 8) {
                        Text("Restore existing purchase")
                    }
                }
            }
            }
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Refund Policy & Payment Enquiries", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("AXION purchases are generally non-refundable. For payment, account or verification enquiries, contact support. Contacting support does not guarantee a refund. Any refund required by applicable law will be handled as required.")
                    OutlinedButton(onClick = {
                        context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:axionappcontact@gmail.com?subject=AXION%20Payment%20Enquiry&body=Hello%20AXION%20Support%2C%0A%0AI%20need%20help%20with%20a%20payment%20or%20account%20enquiry.%0A%0AEmail%20used%20for%20payment%3A%20%5Benter%20email%5D%0APaystack%20reference%3A%20%5Benter%20reference%5D%0ADetails%3A%20%5Bdescribe%20your%20enquiry%5D%0A%0AThank%20you.")))
                    }, modifier = Modifier.fillMaxWidth()) { Text("Contact us about a payment") }
                }
            }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        }
    }

    if (showCheckout && checkoutUrl.isNotBlank()) {
        Dialog(onDismissRequest = { showCheckout = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Secure Paystack checkout", modifier = Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showCheckout = false }) { Text("Close") }
                    }
                    key(checkoutUrl) {
                        val webView = remember(checkoutUrl) {
                            WebView(context).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val target = request?.url?.toString().orEmpty()
                                        if (target.startsWith("https://axion.site.je/payment-return")) {
                                            showCheckout = false
                                            message = "Returned from Paystack. Confirm the payment below to verify it securely."
                                            return true
                                        }
                                        if (target.startsWith("intent:")) {
                                            try {
                                                context.startActivity(Intent.parseUri(target, Intent.URI_INTENT_SCHEME))
                                            } catch (_: Exception) { }
                                            return true
                                        }
                                        return false
                                    }
                                }
                                loadUrl(checkoutUrl)
                            }
                        }
                        DisposableEffect(webView) {
                            onDispose {
                                webView.stopLoading()
                                webView.destroy()
                            }
                        }
                        AndroidView(factory = { webView }, modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
    }

    if (success) AlertDialog(
        onDismissRequest = { success = false },
        title = { Text("Ad-free access activated") },
        text = { Text("Your payment has been verified securely. AXION checks your entitlement with Supabase when it starts.") },
        confirmButton = { TextButton(onClick = { success = false }) { Text("Done") } }
    )
}

package com.my.kizzy.feature_settings

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoveAdsScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(Prefs[Prefs.PAYMENT_EMAIL, ""]) }
    var confirmed by remember { mutableStateOf(false) }
    var priceRegion by remember {
        mutableStateOf(if (Locale.getDefault().country.equals("NG", ignoreCase = true)) "ng" else "intl")
    }
    var reference by remember { mutableStateOf(Prefs[Prefs.PAYMENT_PENDING_REFERENCE, ""]) }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }
    var checkoutUrl by remember { mutableStateOf("") }
    var showCheckout by remember { mutableStateOf(false) }

    fun apply(result: org.json.JSONObject) {
        val selected = result.optString("plan", "lifetime")
        val expiry = try {
            result.optString("expires_at")
                .takeIf { it.isNotBlank() && it != "null" }
                ?.let { Instant.parse(it).toEpochMilli() } ?: 0L
        } catch (_: Exception) {
            0L
        }
        Prefs[Prefs.AD_FREE_LIFETIME] = selected == "lifetime"
        Prefs[Prefs.AD_FREE_UNTIL] = if (selected == "lifetime") 0L else expiry
        result.optString("access_token").takeIf { it.isNotBlank() }?.let {
            Prefs[Prefs.ACCESS_TOKEN] = it
        }
        Prefs.remove(Prefs.PAYMENT_PENDING_REFERENCE)
        Prefs.remove(Prefs.PAYMENT_CHECKOUT_URL)
        reference = ""
        code = ""
        token = ""
        codeSent = false
        success = true
    }

    fun sendCode() {
        if (loading || email.isBlank() || reference.isBlank()) return
        scope.launch {
            loading = true
            try {
                val result = AxionPaymentApi.sendPaymentCode(email.trim().lowercase(), reference.trim())
                codeSent = result.optBoolean("success")
                if (!codeSent) error("Could not send the verification code.")
                Prefs[Prefs.PAYMENT_EMAIL] = email.trim().lowercase()
                message = "Paystack confirmed the payment. Check your email for the 12-character code. It expires in 10 minutes."
            } catch (e: Exception) {
                message = e.message ?: "Could not send the verification code."
            } finally {
                loading = false
            }
        }
    }

    fun verifyPayment() {
        if (loading || code.length != 12 || reference.isBlank()) return
        scope.launch {
            loading = true
            try {
                val codeResult = AxionPaymentApi.verifyPaymentCode(email.trim().lowercase(), reference.trim(), code.trim())
                token = codeResult.optString("verification_token")
                if (!codeResult.optBoolean("success") || token.isBlank()) {
                    error("That code is invalid, expired, or already used. Request a new one.")
                }
                val result = AxionPaymentApi.verify(reference.trim(), token)
                if (!result.optBoolean("success")) error(result.optString("error", "Payment verification failed."))
                apply(result)
                message = "Payment verified. Permanent ad-free access is active."
            } catch (e: Exception) {
                token = ""
                message = e.message ?: "Could not verify payment."
            } finally {
                loading = false
            }
        }
    }

    fun restore() {
        if (loading || code.length != 12 || reference.isBlank()) return
        scope.launch {
            loading = true
            try {
                val codeResult = AxionPaymentApi.verifyPaymentCode(email.trim().lowercase(), reference.trim(), code.trim())
                val restoreToken = codeResult.optString("verification_token")
                if (!codeResult.optBoolean("success") || restoreToken.isBlank()) {
                    error("That code is invalid, expired, or already used. Request a new one.")
                }
                val result = AxionPaymentApi.restore(email.trim().lowercase(), restoreToken)
                if (!result.optBoolean("success")) error("No active purchase was found for this email.")
                apply(result)
                message = "Your existing ad-free purchase has been restored."
            } catch (e: Exception) {
                message = e.message ?: "Could not restore access."
            } finally {
                loading = false
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Remove Ads", fontWeight = FontWeight.Bold) },
            navigationIcon = {
                IconButton(onClick = onBackPressed) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Verified, contentDescription = null)
                        Text(" Ad-free AXION", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    }
                    Text("One payment gives permanent ad-free access. No monthly plan and no automatic renewal.")
                    Text("Paystack processes the payment. AXION verifies it with Paystack and Supabase before enabling access.")
                    if (Prefs.isAdFree()) Text("Ad-free access is active on this device.", fontWeight = FontWeight.SemiBold)
                }
            }

            Text("Choose your payment region", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = priceRegion == "ng", onClick = { priceRegion = "ng" })
                    Column(Modifier.weight(1f)) {
                        Text("Nigeria", fontWeight = FontWeight.SemiBold)
                        Text("One-time lifetime access")
                    }
                    Text("₦100", fontWeight = FontWeight.Bold)
                }
            }
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = priceRegion == "intl", onClick = { priceRegion = "intl" })
                    Column(Modifier.weight(1f)) {
                        Text("International", fontWeight = FontWeight.SemiBold)
                        Text("One-time lifetime access")
                    }
                    Text("\$2.10", fontWeight = FontWeight.Bold)
                }
            }

            OutlinedTextField(
                value = email,
                onValueChange = {
                    email = it
                    confirmed = false
                    codeSent = false
                    code = ""
                    token = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Email for your Paystack receipt") },
                singleLine = true
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                Text("I confirm this is the email address I will use at Paystack.")
            }
            Text(
                "Use the same email as your Paystack receipt. Keep your payment reference: it is needed to verify or restore access.",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = {
                    scope.launch {
                        loading = true
                        try {
                            val result = AxionPaymentApi.initialize(email.trim().lowercase(), priceRegion)
                            val checkout = result.optString("authorization_url")
                            val newReference = result.optString("reference")
                            val checkoutUri = Uri.parse(checkout)
                            if (checkout.isBlank() || newReference.isBlank() ||
                                checkoutUri.scheme != "https" || checkoutUri.host != "checkout.paystack.com"
                            ) {
                                error("Payment service returned invalid checkout details.")
                            }
                            reference = newReference
                            Prefs[Prefs.PAYMENT_PENDING_REFERENCE] = newReference
                            Prefs[Prefs.PAYMENT_CHECKOUT_URL] = checkout
                            Prefs[Prefs.PAYMENT_EMAIL] = email.trim().lowercase()
                            codeSent = false
                            code = ""
                            token = ""
                            checkoutUrl = checkout
                            showCheckout = true
                            message = ""
                        } catch (e: Exception) {
                            message = e.message ?: "Could not start Paystack checkout."
                        } finally {
                            loading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !loading && confirmed && email.contains("@") && email.contains(".")
            ) {
                Text(if (loading) "Please wait…" else "Pay securely in AXION")
            }

            if (reference.isNotBlank()) {
                Text("Payment verification", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(
                    value = reference,
                    onValueChange = {
                        reference = it.trim()
                        Prefs[Prefs.PAYMENT_PENDING_REFERENCE] = reference
                        codeSent = false
                        code = ""
                        token = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Paystack payment reference") },
                    singleLine = true
                )
                Text("After checkout, request a code. AXION checks the payment reference, amount, currency and receipt email directly with Paystack.")
                OutlinedButton(onClick = ::sendCode, modifier = Modifier.fillMaxWidth(), enabled = !loading) {
                    Text(if (codeSent) "Resend payment verification code" else "I've paid — send verification code")
                }
                if (codeSent) {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it.uppercase().filter(Char::isLetterOrDigit).take(12) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("12-character code from your email") },
                        singleLine = true
                    )
                    Button(onClick = ::verifyPayment, modifier = Modifier.fillMaxWidth(), enabled = !loading && code.length == 12) {
                        Text(if (loading) "Verifying…" else "Verify payment")
                    }
                    OutlinedButton(onClick = ::restore, modifier = Modifier.fillMaxWidth(), enabled = !loading && code.length == 12) {
                        Text("Restore existing purchase")
                    }
                }
            } else {
                OutlinedTextField(
                    value = reference,
                    onValueChange = { reference = it.trim() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Existing Paystack reference (for restoration)") },
                    singleLine = true
                )
                Text("To restore a purchase on a new device, enter the reference from your original Paystack receipt and use the same email.")
                if (reference.isNotBlank()) {
                    OutlinedButton(onClick = ::sendCode, modifier = Modifier.fillMaxWidth(), enabled = !loading && confirmed) {
                        Text("Send restoration verification code")
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Contact AXION", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("Need help with a payment or verification? Contact our support team.")
                    OutlinedButton(
                        onClick = {
                            context.startActivity(android.content.Intent(
                                android.content.Intent.ACTION_SENDTO,
                                Uri.parse("mailto:axionappcontact@gmail.com?subject=AXION%20Payment%20Support")
                            ))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Contact Us") }
                }
            }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        }
    }

    if (showCheckout && checkoutUrl.isNotBlank()) {
        Dialog(onDismissRequest = { showCheckout = false }) {
            Surface(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(0.94f),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Secure Paystack checkout", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { showCheckout = false }) { Text("Close") }
                    }
                    val webView = remember(checkoutUrl) {
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView,
                                    request: WebResourceRequest
                                ): Boolean {
                                    val target = Uri.parse(request.url.toString())
                                    if (target.host == "axion.site.je" && target.path == "/payment-return") {
                                        showCheckout = false
                                        message = "Checkout returned to AXION. Request the verification code to confirm the payment."
                                        return true
                                    }
                                    if (target.host == "standard.paystack.co" && target.path == "/close") {
                                        showCheckout = false
                                        message = "Checkout closed. If you completed payment, request the verification code."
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
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                }
            }
        }
    }

    if (success) {
        AlertDialog(
            onDismissRequest = { success = false },
            title = { Text("Ad-free access activated") },
            text = { Text("Your one-time payment has been verified. AXION checks your entitlement with Supabase when it starts.") },
            confirmButton = {
                TextButton(onClick = { success = false }) { Text("Done") }
            }
        )
    }
}

package com.my.kizzy.feature_settings

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.my.kizzy.preference.Prefs
import kotlinx.coroutines.launch

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoveAdsScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    var email by remember { mutableStateOf(Prefs[Prefs.PAYMENT_EMAIL, ""]) }
    var confirmed by remember { mutableStateOf(false) }
    var priceRegion by remember { mutableStateOf("ng") }
    var reference by remember { mutableStateOf(Prefs[Prefs.PAYMENT_PENDING_REFERENCE, ""]) }
    var checkoutUrl by remember { mutableStateOf(Prefs[Prefs.PAYMENT_CHECKOUT_URL, ""]) }
    var showCheckout by remember { mutableStateOf(false) }
    var recoveryCode by remember { mutableStateOf(Prefs[Prefs.PAYMENT_RECOVERY_CODE, ""]) }
    var recoveryCodeIssued by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }
    var adFreeActive by remember { mutableStateOf(Prefs.isAdFree()) }

    val referencePattern = Regex("^axion_[a-f0-9]{32}$")
    val recoveryPattern = Regex("^AXN-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$")

    fun copyCode(value: String) {
        if (value.isBlank()) return
        clipboard.setPrimaryClip(ClipData.newPlainText("AXION recovery code", value))
        message = "Recovery code copied. Keep it somewhere safe outside this phone too."
    }

    fun applyEntitlement(result: org.json.JSONObject, restoring: Boolean = false) {
        val accessToken = result.optString("access_token")
        require(Regex("^[a-f0-9]{64}$").matches(accessToken)) {
            "Your purchase was confirmed, but a secure access token was not returned. Contact AXION support."
        }
        Prefs[Prefs.ACCESS_TOKEN] = accessToken
        Prefs[Prefs.AD_FREE_LIFETIME] = true
        Prefs[Prefs.AD_FREE_UNTIL] = 0L
        adFreeActive = true

        val issuedCode = result.optString("recovery_code").takeIf { recoveryPattern.matches(it) }
        if (issuedCode != null) {
            Prefs[Prefs.PAYMENT_RECOVERY_CODE] = issuedCode
            recoveryCode = issuedCode
            recoveryCodeIssued = issuedCode
        } else {
            val previouslySaved = Prefs[Prefs.PAYMENT_RECOVERY_CODE, ""]
            if (previouslySaved.isNotBlank()) recoveryCode = previouslySaved
            recoveryCodeIssued = if (restoring) recoveryCode else ""
        }

        Prefs.remove(Prefs.PAYMENT_PENDING_REFERENCE)
        Prefs.remove(Prefs.PAYMENT_CHECKOUT_URL)
        reference = ""
        checkoutUrl = ""
        success = true
    }

    fun verifyPayment() {
        if (loading) return
        if (!referencePattern.matches(reference.trim())) {
            message = "Enter the exact Paystack reference from your successful payment."
            return
        }
        val normalizedEmail = email.trim().lowercase()
        if (!normalizedEmail.contains("@") || !normalizedEmail.substringAfter("@").contains(".")) {
            message = "Enter the same email address you used during Paystack checkout."
            return
        }
        scope.launch {
            loading = true
            try {
                val result = AxionPaymentApi.verify(reference.trim(), normalizedEmail)
                if (!result.optBoolean("success")) {
                    error(result.optString("error").ifBlank { "Paystack has not confirmed this payment yet." })
                }
                applyEntitlement(result)
                message = if (recoveryCodeIssued.isNotBlank()) {
                    "Payment verified. Ad-free access is active. Save your recovery code."
                } else {
                    "Payment verified. Ad-free access is active. This purchase already has a recovery code; keep using the one you saved previously."
                }
            } catch (e: Exception) {
                message = e.message ?: "Could not verify the payment. You can safely retry with the same reference."
            } finally {
                loading = false
            }
        }
    }

    fun restorePurchase() {
        if (loading) return
        val normalizedCode = recoveryCode.trim().uppercase()
        if (!recoveryPattern.matches(normalizedCode)) {
            message = "Enter the recovery code issued after your earlier purchase."
            return
        }
        scope.launch {
            loading = true
            try {
                val result = AxionPaymentApi.restore(normalizedCode)
                if (!result.optBoolean("success")) {
                    error(result.optString("error").ifBlank { "No active purchase matched that recovery code." })
                }
                Prefs[Prefs.PAYMENT_RECOVERY_CODE] = normalizedCode
                recoveryCode = normalizedCode
                applyEntitlement(result, restoring = true)
                message = "Your existing purchase has been restored. You have not been charged again."
            } catch (e: Exception) {
                message = e.message ?: "Could not restore your purchase. Check the code and try again."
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
                    Text("Make a one-time Paystack payment. AXION checks the transaction directly with Paystack before activating ad-free access.")
                    Text("Payment verification uses your Paystack reference and checkout email. A recovery code is issued only after a successful purchase.")
                }
            }

            if (adFreeActive) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Ad-free access is active", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text("Your one-time purchase is active on this device. You do not need to pay again.")
                        if (recoveryCode.isNotBlank()) {
                            Text("Your recovery code", fontWeight = FontWeight.SemiBold)
                            Text(recoveryCode, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(onClick = { copyCode(recoveryCode) }, modifier = Modifier.fillMaxWidth()) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Copy recovery code")
                            }
                            Text("Keep a copy somewhere safe outside this phone. Uninstalling AXION can erase locally saved app data.")
                        }
                    }
                }
            } else {
                Text("Choose your one-time purchase", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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

                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it; confirmed = false },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Email used for Paystack checkout") },
                    singleLine = true
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                    Text("I confirm this is the email address I will use at Paystack.")
                }
                Text(
                    "Double-check your email. Supabase compares it with the email on the verified Paystack transaction.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Both options are one-time payments for permanent ad-free access. There are no subscriptions or automatic renewals.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Button(
                    onClick = {
                        scope.launch {
                            loading = true
                            try {
                                val result = AxionPaymentApi.initialize(email.trim().lowercase(), priceRegion)
                                val checkout = result.optString("authorization_url")
                                val paymentReference = result.optString("reference")
                                if (checkout.isBlank() || !referencePattern.matches(paymentReference)) {
                                    error("Payment service returned incomplete checkout details.")
                                }
                                reference = paymentReference
                                checkoutUrl = checkout
                                Prefs[Prefs.PAYMENT_PENDING_REFERENCE] = paymentReference
                                Prefs[Prefs.PAYMENT_CHECKOUT_URL] = checkout
                                Prefs[Prefs.PAYMENT_EMAIL] = email.trim().lowercase()
                                showCheckout = true
                            } catch (e: Exception) {
                                message = e.message ?: "Could not start Paystack checkout."
                            } finally {
                                loading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading && confirmed && email.contains("@") && email.substringAfter("@").contains(".")
                ) {
                    Text(if (loading) "Please wait…" else "Pay securely with Paystack")
                }

                if (reference.isNotBlank()) {
                    Text("Verify your payment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = reference,
                        onValueChange = { reference = it.trim() },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Paystack payment reference") },
                        supportingText = { Text("This is filled in automatically after checkout. You can also paste the reference from your Paystack receipt.") },
                        singleLine = true
                    )
                    Button(
                        onClick = ::verifyPayment,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !loading && referencePattern.matches(reference.trim()) && email.contains("@")
                    ) {
                        Text(if (loading) "Verifying…" else "Verify payment")
                    }
                    Text(
                        "AXION checks the reference, amount, currency and customer email directly with Paystack. No email verification code is required.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Divider()

                Text("Already purchased? Recover access", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("This is only for a purchase you have already completed. Your recovery code does not make a new payment.")
                OutlinedTextField(
                    value = recoveryCode,
                    onValueChange = { recoveryCode = it.uppercase().filter { ch -> ch.isLetterOrDigit() || ch == '-' }.take(18) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Your recovery code") },
                    placeholder = { Text("AXN-XXXX-XXXX-XXXX") },
                    singleLine = true
                )
                Button(
                    onClick = ::restorePurchase,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading && recoveryPattern.matches(recoveryCode.trim())
                ) {
                    Text(if (loading) "Restoring…" else "Recover Purchase")
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Refund Policy & Payment Enquiries", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("AXION purchases are generally non-refundable. For payment, account or verification enquiries, contact support. Any refund required by applicable law will be handled as required.")
                    OutlinedButton(
                        onClick = {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_SENDTO,
                                    Uri.parse("mailto:axionappcontact@gmail.com?subject=AXION%20Payment%20Enquiry&body=Hello%20AXION%20Support%2C%0A%0AI%20need%20help%20with%20a%20payment%20or%20account%20enquiry.%0A%0AEmail%20used%20for%20payment%3A%20%5Benter%20email%5D%0APaystack%20reference%3A%20%5Benter%20reference%5D%0ADetails%3A%20%5Bdescribe%20your%20enquiry%5D%0A%0AThank%20you.")
                                )
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Contact us about a payment")
                    }
                }
            }
            if (message.isNotBlank()) {
                Text(message, color = MaterialTheme.colorScheme.primary)
            }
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
                                            message = "Returned from Paystack. Tap Verify payment to confirm the transaction."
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

    if (success) {
        AlertDialog(
            onDismissRequest = { success = false },
            title = { Text(if (recoveryCodeIssued.isNotBlank()) "Payment verified" else "Ad-free access activated") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Your one-time purchase is verified and ad-free access is active.")
                    if (recoveryCodeIssued.isNotBlank()) {
                        Text("Save this recovery code. It is for restoring this existing purchase, not for making another payment.")
                        Text(recoveryCodeIssued, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                        Text("Keep a copy somewhere safe outside this phone. AXION also saves it locally on this device.")
                    } else {
                        Text("This purchase already has a recovery code attached. Keep using the recovery code you saved previously.")
                    }
                }
            },
            confirmButton = {
                Row {
                    if (recoveryCodeIssued.isNotBlank()) {
                        TextButton(onClick = { copyCode(recoveryCodeIssued) }) { Text("Copy code") }
                    }
                    TextButton(onClick = { success = false }) { Text("Done") }
                }
            }
        )
    }
}

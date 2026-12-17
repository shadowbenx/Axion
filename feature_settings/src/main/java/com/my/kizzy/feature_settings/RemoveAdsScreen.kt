package com.my.kizzy.feature_settings

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.background
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.my.kizzy.preference.Prefs
import kotlinx.coroutines.launch
import java.time.Instant

private const val PAYMENT_RETURN_URL = "https://axion.site.je/payment-return"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoveAdsScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf(Prefs[Prefs.PAYMENT_EMAIL, ""]) }
    var verificationCode by remember { mutableStateOf("") }
    var verificationToken by remember { mutableStateOf("") }
    var verifiedEmail by remember { mutableStateOf("") }
    var emailCodeSent by remember { mutableStateOf(false) }
    var selectedPlan by remember { mutableStateOf("monthly") }
    var recoveryInput by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pendingCheckoutUrl by remember { mutableStateOf(Prefs[Prefs.PAYMENT_CHECKOUT_URL, ""]) }
    var newRecoveryCode by remember { mutableStateOf("") }
    var showRecoveryCode by remember { mutableStateOf(false) }
    var showCheckout by remember { mutableStateOf(false) }
    var pendingReference by remember { mutableStateOf(Prefs[Prefs.PAYMENT_PENDING_REFERENCE, ""]) }
    var autoVerifyInProgress by remember { mutableStateOf(false) }
    var refundReference by remember { mutableStateOf("") }
    var refundReason by remember { mutableStateOf("") }

    fun openCheckout() {
        if (pendingCheckoutUrl.isNotBlank()) showCheckout = true
    }

    fun applyEntitlement(plan: String, expiresAt: String?, accessToken: String) {
        val expiry = try {
            expiresAt?.let { Instant.parse(it).toEpochMilli() } ?: 0L
        } catch (_: Exception) { 0L }
        Prefs[Prefs.AD_FREE_LIFETIME] = plan == "lifetime"
        Prefs[Prefs.AD_FREE_UNTIL] = if (plan == "lifetime") 0L else expiry
        if (accessToken.isNotBlank()) Prefs[Prefs.ACCESS_TOKEN] = accessToken
        Prefs.remove(Prefs.PAYMENT_PENDING_REFERENCE)
        Prefs.remove(Prefs.PAYMENT_CHECKOUT_URL)
        pendingReference = ""
        pendingCheckoutUrl = ""
        message = if (plan == "lifetime") {
            "Lifetime ad-free access is active on this device."
        } else {
            if (plan == "monthly") "Monthly ad-free access is active. You can renew manually before it expires." else "Yearly ad-free access is active. You can renew manually before it expires."
        }
    }

    suspend fun verifyPendingPayment() {
        val reference = Prefs[Prefs.PAYMENT_PENDING_REFERENCE, ""]
        val recovery = Prefs[Prefs.PAYMENT_RECOVERY_CODE, ""]
        if (reference.isBlank() || recovery.isBlank() || loading) return
        loading = true
        try {
            val verified = AxionPaymentApi.verify(reference, recovery)
            if (verified.optBoolean("success")) {
                applyEntitlement(
                    verified.optString("plan", "monthly"),
                    verified.optString("expires_at").takeIf { it.isNotBlank() && it != "null" },
                    verified.optString("access_token")
                )
                newRecoveryCode = recovery
                showRecoveryCode = true
            } else {
                message = "Payment is not confirmed yet. If you were charged, try verification again."
            }
        } catch (error: Exception) {
            message = error.message ?: "Could not verify payment. Please try again."
        } finally {
            loading = false
        }
    }

    val owner = context as? LifecycleOwner
    DisposableEffect(owner, pendingReference) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && pendingReference.isNotBlank() && !autoVerifyInProgress) {
                autoVerifyInProgress = true
                scope.launch {
                    verifyPendingPayment()
                    autoVerifyInProgress = false
                }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Remove Ads", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBackPressed) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Verified, contentDescription = null)
                        Text(" Ad-free AXION", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    }
                    Text("Choose a monthly pass or a one-time lifetime purchase. Payments are processed securely by Paystack.")
                    Text("Prices are displayed in USD; checkout is charged in the NGN equivalent.")
                    Text("No AXION account, password, identity document, or Discord data is required.")
                    if (Prefs.isAdFree()) {
                        Text("Ad-free access is currently active on this device.", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            Text("Choose your plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selectedPlan == "monthly", onClick = { selectedPlan = "monthly" })
                    Column(Modifier.weight(1f)) {
                        Text("Monthly", fontWeight = FontWeight.SemiBold)
                        Text("Manual renewal • 1 month")
                    }
                    Text("$0.51 / ₦710", fontWeight = FontWeight.Bold)
                }
            }
            Card {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = selectedPlan == "lifetime", onClick = { selectedPlan = "lifetime" })
                    Column(Modifier.weight(1f)) {
                        Text("Lifetime", fontWeight = FontWeight.SemiBold)
                        Text("One payment • no renewal")
                    }
                    Text("$2.19 / ₦3,050", fontWeight = FontWeight.Bold)
                }
            }

            OutlinedTextField(
                value = email,
                onValueChange = {
                    email = it
                    Prefs[Prefs.PAYMENT_EMAIL] = it
                    verificationToken = ""
                    verifiedEmail = ""
                    emailCodeSent = false
                    verificationCode = ""
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Email for Paystack receipt") },
                singleLine = true
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        loading = true
                        message = ""
                        try {
                            verificationToken = ""
                            verifiedEmail = ""
                            val result = AxionPaymentApi.sendEmailCode(email.trim())
                            emailCodeSent = result.optBoolean("success")
                            message = if (emailCodeSent) "Verification code sent. Check your inbox." else "Could not send the verification code."
                        } catch (error: Exception) {
                            message = error.message ?: "Could not send verification code."
                        } finally {
                            loading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !loading && email.contains("@") && email.contains(".")
            ) { Text(if (loading) "Sending…" else if (emailCodeSent) "Resend verification code" else "Send email verification code") }
            if (!email.contains("@") || !email.contains(".")) {
                Text("Enter a valid email address to enable email verification.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (emailCodeSent) {
                OutlinedTextField(
                    value = verificationCode,
                    onValueChange = { verificationCode = it.uppercase().filter(Char::isLetterOrDigit).take(12) },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("12-character email code") },
                    singleLine = true
                )
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            loading = true
                            message = ""
                            try {
                                val result = AxionPaymentApi.verifyEmailCode(email.trim(), verificationCode.trim())
                                verificationToken = result.optString("verification_token")
                                verifiedEmail = if (result.optBoolean("success") && verificationToken.isNotBlank()) email.trim().lowercase() else ""
                                if (verifiedEmail.isBlank()) throw IllegalStateException("That code is invalid or expired. Request a new code.")
                                message = "Email verified. You can continue to Paystack."
                            } catch (error: Exception) {
                                message = error.message ?: "Could not verify email."
                            } finally {
                                loading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading && verificationCode.length == 12
                ) { Text(if (loading) "Verifying…" else "Verify email") }
                if (verificationCode.length != 12) {
                    Text("Enter the full 12-character code from your inbox to continue.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (verifiedEmail == email.trim().lowercase() && verificationToken.isNotBlank()) {
                Text("Email verified ✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            loading = true
                            message = ""
                            try {
                                val restored = AxionPaymentApi.restoreByEmail(email.trim(), verificationToken)
                                if (!restored.optBoolean("success")) {
                                    throw IllegalStateException(restored.optString("error", "No active purchase was found for this email."))
                                }
                                applyEntitlement(
                                    restored.optString("plan", "monthly"),
                                    restored.optString("expires_at").takeIf { it.isNotBlank() && it != "null" },
                                    restored.optString("access_token")
                                )
                                verificationToken = ""
                                verifiedEmail = ""
                                emailCodeSent = false
                                message = "Your purchase was restored using your verified email."
                            } catch (error: Exception) {
                                message = error.message ?: "Could not restore a purchase for this email."
                            } finally {
                                loading = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !loading
                ) { Text(if (loading) "Checking purchase…" else "Restore purchase using this email") }
            }

            Button(
                onClick = {
                    scope.launch {
                        loading = true
                        message = ""
                        try {
                            val result = AxionPaymentApi.initialize(email.trim(), selectedPlan, verificationToken)
                            pendingCheckoutUrl = result.optString("authorization_url")
                            pendingReference = result.optString("reference")
                            newRecoveryCode = result.optString("recovery_code")
                            if (pendingCheckoutUrl.isBlank() || pendingReference.isBlank() || newRecoveryCode.isBlank()) {
                                throw IllegalStateException("The payment service returned incomplete checkout details.")
                            }
                            Prefs[Prefs.PAYMENT_PENDING_REFERENCE] = pendingReference
                            Prefs[Prefs.PAYMENT_CHECKOUT_URL] = pendingCheckoutUrl
                            Prefs[Prefs.PAYMENT_RECOVERY_CODE] = newRecoveryCode
                            Prefs[Prefs.PAYMENT_EMAIL] = email.trim()
                            verificationToken = ""
                            verifiedEmail = ""
                            emailCodeSent = false
                            showRecoveryCode = false
                            showCheckout = true
                        } catch (error: Exception) {
                            message = error.message ?: "Could not start payment."
                        } finally {
                            loading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !loading && email.contains("@") && email.contains(".") && verifiedEmail == email.trim().lowercase() && verificationToken.isNotBlank()
            ) {
                Text(if (loading) "Please wait…" else "Continue to Paystack")
            }
            if (verifiedEmail != email.trim().lowercase() || verificationToken.isBlank()) {
                Text("Verify the email above before the Paystack button becomes available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (pendingCheckoutUrl.isNotBlank() && pendingReference.isNotBlank()) {
                OutlinedButton(onClick = ::openCheckout, modifier = Modifier.fillMaxWidth()) {
                    Text("Open pending Paystack checkout")
                }
                OutlinedButton(onClick = { scope.launch { verifyPendingPayment() } }, modifier = Modifier.fillMaxWidth(), enabled = !loading) {
                    Text(if (loading) "Verifying…" else "I've paid — verify purchase")
                }
            }

            Spacer(Modifier.height(4.dp))
            Text("Restore a purchase", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Enter the recovery code saved when you purchased. Keep it private; anyone with the code may be able to restore that purchase.")
            OutlinedTextField(
                value = recoveryInput,
                onValueChange = { recoveryInput = it.uppercase() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Recovery code") },
                singleLine = true
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        loading = true
                        message = ""
                        try {
                            val restored = AxionPaymentApi.restore(recoveryInput.trim())
                            if (!restored.optBoolean("success")) throw IllegalStateException(restored.optString("error", "Purchase not found."))
                            val plan = restored.optString("plan", "monthly")
                            Prefs[Prefs.PAYMENT_RECOVERY_CODE] = recoveryInput.trim()
                            applyEntitlement(
                                plan,
                                restored.optString("expires_at").takeIf { it.isNotBlank() && it != "null" },
                                restored.optString("access_token")
                            )
                        } catch (error: Exception) {
                            message = error.message ?: "Could not restore purchase."
                        } finally {
                            loading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !loading && recoveryInput.isNotBlank()
            ) { Text("Restore ad-free access") }
            if (recoveryInput.isBlank()) {
                Text("Enter the recovery code from your original purchase, or verify your email above to restore without that code.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Spacer(Modifier.height(8.dp))
            Text("Request a refund", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Submit a request for manual review. Sending a request does not guarantee approval or automatically issue a refund.")
            OutlinedTextField(
                value = refundReference,
                onValueChange = { refundReference = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Paystack reference (optional)") },
                singleLine = true
            )
            OutlinedTextField(
                value = refundReason,
                onValueChange = { refundReason = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Why are you requesting a refund?") },
                minLines = 3,
                maxLines = 5
            )
            OutlinedButton(
                onClick = {
                    scope.launch {
                        loading = true
                        message = ""
                        try {
                            val result = AxionPaymentApi.submitRefundRequest(
                                email.trim(),
                                refundReference.trim(),
                                refundReason.trim()
                            )
                            if (!result.optBoolean("success")) {
                                throw IllegalStateException(result.optString("error", "Could not submit refund request."))
                            }
                            refundReason = ""
                            message = "Refund request submitted for manual review. Request ID: ${result.optString("request_id")}"
                        } catch (error: Exception) {
                            message = error.message ?: "Could not submit refund request."
                        } finally {
                            loading = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !loading && email.contains("@") && email.contains(".") && refundReason.trim().length >= 10
            ) {
                Text(if (loading) "Submitting…" else "Submit refund request")
            }

            if (message.isNotBlank()) {
                Text(message, color = MaterialTheme.colorScheme.primary)
            }
            Text("Monthly access lasts one month and can be renewed manually. Your recovery code is stored in AXION's encrypted on-device preferences; save it somewhere safe after payment is confirmed.")
        }
    }

    if (showCheckout) {
        Dialog(
            onDismissRequest = { showCheckout = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Secure Paystack checkout",
                        modifier = Modifier.weight(1f),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    TextButton(onClick = { showCheckout = false }) {
                        Text("Close")
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        WebView(viewContext).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView,
                                    request: WebResourceRequest
                                ): Boolean {
                                    val destination = request.url.toString()
                                    if (destination.startsWith(PAYMENT_RETURN_URL)) {
                                        showCheckout = false
                                        scope.launch { verifyPendingPayment() }
                                        return true
                                    }
                                    // Keep secure checkout and HTTPS authentication
                                    // redirects inside AXION instead of opening Chrome.
                                    return !request.url.scheme.equals("https", ignoreCase = true)
                                }
                            }
                            loadUrl(pendingCheckoutUrl)
                        }
                    },
                    update = { webView ->
                        if (webView.url.isNullOrBlank() && pendingCheckoutUrl.isNotBlank()) {
                            webView.loadUrl(pendingCheckoutUrl)
                        }
                    }
                )
            }
        }
    }

    if (showRecoveryCode) {
        AlertDialog(
            onDismissRequest = { clipboard.setText(AnnotatedString(newRecoveryCode)); showRecoveryCode = false },
            title = { Text("Save your recovery code") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Keep this code safe. It is needed to restore your purchase if you change phones or reinstall AXION.")
                    Text(newRecoveryCode, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("AXION also stores it in its encrypted local preferences.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(newRecoveryCode))
                    showRecoveryCode = false
                }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null)
                    Text(" Copy code")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(newRecoveryCode))
                    showRecoveryCode = false
                }) {
                    Text("Copy code")
                }
            }
        )
    }
}

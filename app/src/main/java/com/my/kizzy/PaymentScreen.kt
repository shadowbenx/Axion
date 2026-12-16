package com.my.kizzy

import android.content.Context
import android.net.Uri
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private object AxionPaymentApi {
    private const val BASE_URL = "https://bckornaslcedovpameyz.supabase.co/functions/v1/"
    private const val PUBLIC_KEY = "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0I"

    suspend fun post(function: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val connection = (URL(BASE_URL + function).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("apikey", PUBLIC_KEY)
            setRequestProperty("Authorization", "Bearer $PUBLIC_KEY")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
            val json = JSONObject(response)
            if (status !in 200..299) {
                throw IllegalStateException(json.optString("error", "Request failed. Please try again."))
            }
            json
        } finally {
            connection.disconnect()
        }
    }
}

internal object AxionEntitlement {
    val adFree = MutableStateFlow<Boolean?>(null)
    private const val PREFS = "axion_entitlement"
    private const val TOKEN = "access_token"
    private const val VERIFIED_AT = "verified_at"
    private const val CACHE_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    fun loadCache(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val token = prefs.getString(TOKEN, null)
        val lastVerified = prefs.getLong(VERIFIED_AT, 0L)
        adFree.value = when {
            token.isNullOrBlank() -> false
            lastVerified > 0L && System.currentTimeMillis() - lastVerified <= CACHE_MAX_AGE_MS -> true
            else -> null
        }
    }

    fun saveActive(context: Context, accessToken: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(TOKEN, accessToken)
            .putLong(VERIFIED_AT, System.currentTimeMillis())
            .apply()
        adFree.value = true
    }

    suspend fun refresh(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val token = prefs.getString(TOKEN, null)
        if (token.isNullOrBlank()) {
            adFree.value = false
            return false
        }
        return try {
            val response = AxionPaymentApi.post(
                "axion-entitlement-status",
                JSONObject().put("access_token", token)
            )
            val active = response.optBoolean("active", false)
            if (active) {
                prefs.edit().putLong(VERIFIED_AT, System.currentTimeMillis()).apply()
                adFree.value = true
            } else {
                prefs.edit().clear().apply()
                adFree.value = false
            }
            active
        } catch (_: Exception) {
            val lastVerified = prefs.getLong(VERIFIED_AT, 0L)
            val cached = lastVerified > 0L &&
                System.currentTimeMillis() - lastVerified <= CACHE_MAX_AGE_MS
            adFree.value = cached
            cached
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PaymentScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var verificationToken by remember { mutableStateOf("") }
    var region by remember { mutableStateOf("ng") }
    var pendingReference by remember {
        mutableStateOf(context.getSharedPreferences("axion_payment", Context.MODE_PRIVATE)
            .getString("pending_reference", "").orEmpty())
    }
    var lastPaidReference by remember {
        mutableStateOf(context.getSharedPreferences("axion_payment", Context.MODE_PRIVATE)
            .getString("last_paid_reference", "").orEmpty())
    }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("AXION lifetime access is a one-time purchase. No subscription.") }
    val adFree by AxionEntitlement.adFree.collectAsState()

    fun runRequest(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                block()
            } catch (e: Exception) {
                message = e.message ?: "Something went wrong. Please try again."
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AXION Lifetime") },
                navigationIcon = {
                    IconButton(onClick = onBackPressed) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                "Go ad-free for life",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Text("One payment. Lifetime access. Verify your email so you can restore your purchase on another device.")
            if (adFree == true) {
                Text("Lifetime access is active on this device.", color = MaterialTheme.colorScheme.primary)
            }
            OutlinedTextField(
                value = email,
                onValueChange = { email = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Purchase email") },
                singleLine = true,
                enabled = !busy
            )
            Button(
                onClick = {
                    runRequest {
                        val result = AxionPaymentApi.post(
                            "axion-email-verification",
                            JSONObject().put("action", "send").put("email", email)
                        )
                        message = if (result.optBoolean("success")) {
                            "Verification code sent. Check your inbox; it expires in 10 minutes."
                        } else "Could not send the code."
                    }
                },
                enabled = !busy && email.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Send verification code") }

            OutlinedTextField(
                value = code,
                onValueChange = { code = it.uppercase().filter { character -> character.isLetterOrDigit() }.take(12) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("12-character email code") },
                singleLine = true,
                enabled = !busy
            )
            Button(
                onClick = {
                    runRequest {
                        val result = AxionPaymentApi.post(
                            "axion-email-verification",
                            JSONObject().put("action", "verify").put("email", email).put("code", code)
                        )
                        verificationToken = result.getString("verification_token")
                        message = "Email verified. Choose checkout or restore below."
                    }
                },
                enabled = !busy && email.isNotBlank() && code.length == 12,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Verify email") }

            Text("Choose your price", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterChip(
                    selected = region == "ng",
                    onClick = { region = "ng" },
                    label = { Text("Nigeria · ₦100 test price") },
                    enabled = !busy
                )
                FilterChip(
                    selected = region == "international",
                    onClick = { region = "international" },
                    label = { Text("International · \$1.00") },
                    enabled = !busy
                )
            }
            Text(
                if (region == "ng") "Temporary testing price: ₦100. Release price will be ₦1,000."
                else "\$1.00 is charged as its agreed NGN equivalent of ₦1,367."
            )
            Button(
                onClick = {
                    runRequest {
                        val result = AxionPaymentApi.post(
                            "axion-payment-initialize",
                            JSONObject()
                                .put("email", email)
                                .put("price_region", region)
                                .put("verification_token", verificationToken)
                        )
                        val reference = result.getString("reference")
                        context.getSharedPreferences("axion_payment", Context.MODE_PRIVATE)
                            .edit().putString("pending_reference", reference)
                            .putString("pending_email", email).apply()
                        pendingReference = reference
                        verificationToken = ""
                        uriHandler.openUri(result.getString("authorization_url"))
                        message = "Checkout opened. Complete payment, return here, then tap Verify payment."
                    }
                },
                enabled = !busy && email.isNotBlank() && verificationToken.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Continue to secure Paystack checkout") }

            if (pendingReference.isNotBlank()) {
                Button(
                    onClick = {
                        runRequest {
                            val result = AxionPaymentApi.post(
                                "axion-payment-verify",
                                JSONObject().put("reference", pendingReference)
                            )
                            val accessToken = result.getString("access_token")
                            AxionEntitlement.saveActive(context, accessToken)
                            context.getSharedPreferences("axion_payment", Context.MODE_PRIVATE)
                                .edit()
                                .putString("last_paid_reference", pendingReference)
                                .remove("pending_reference")
                                .remove("pending_email")
                                .apply()
                            lastPaidReference = pendingReference
                            pendingReference = ""
                            message = "Payment verified. Lifetime ad-free access is active."
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("I've paid — verify payment") }
            }

            Button(
                onClick = {
                    runRequest {
                        if (verificationToken.isBlank()) throw IllegalStateException("Verify your email first.")
                        val result = AxionPaymentApi.post(
                            "axion-payment-restore",
                            JSONObject().put("email", email).put("verification_token", verificationToken)
                        )
                        AxionEntitlement.saveActive(context, result.getString("access_token"))
                        verificationToken = ""
                        message = "Your lifetime purchase has been restored."
                    }
                },
                enabled = !busy && email.isNotBlank() && verificationToken.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Restore existing purchase") }

            if (busy) CircularProgressIndicator()
            Text(message, color = MaterialTheme.colorScheme.secondary)
            Spacer(Modifier.height(12.dp))
            TextButton(
                onClick = {
                    val body = Uri.encode(
                        "Purchase email: ${email}\nPaystack transaction reference: ${lastPaidReference}\nReason for refund request: "
                    )
                    val subject = Uri.encode("AXION refund request")
                    uriHandler.openUri("mailto:axionappcontact@gmail.com?subject=$subject&body=$body")
                }
            ) { Text("Need a refund? Contact AXION support") }
            Text(
                "Refund requests are reviewed manually; sending a request does not guarantee approval. Include your Paystack transaction reference and attach your receipt.",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Use an email address you can access. AXION never asks for your email password, Google password, card details, or Discord session token.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

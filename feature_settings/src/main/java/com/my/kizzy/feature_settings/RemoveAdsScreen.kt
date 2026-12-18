package com.my.kizzy.feature_settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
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
fun RemoveAdsScreen(onBackPressed: () -> Unit, onDiscordOAuthRequested: (ActivityResultLauncher<Intent>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var oauthToken by remember { mutableStateOf(Prefs[Prefs.DISCORD_OAUTH_ACCESS_TOKEN, ""]) }
    var email by remember { mutableStateOf(Prefs[Prefs.PAYMENT_EMAIL, ""]) }
    var currency by remember { mutableStateOf("NGN") }
    var reference by remember { mutableStateOf(Prefs[Prefs.PAYMENT_PENDING_REFERENCE, ""]) }
    var code by remember { mutableStateOf("") }
    var recoveryCode by remember { mutableStateOf("") }
    var adFreeActive by remember { mutableStateOf(Prefs[Prefs.AD_FREE_SERVER_ACTIVE, false]) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var success by remember { mutableStateOf(false) }

    val oauthLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        oauthToken = Prefs[Prefs.DISCORD_OAUTH_ACCESS_TOKEN, ""]
        if (oauthToken.isNotBlank()) scope.launch {
            loading = true
            try {
                val status = AxionAdFreeApi.entitlementStatus(oauthToken)
                adFreeActive = status.optBoolean("ad_free_active", false)
                Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = adFreeActive
                message = if (adFreeActive) "Your ad-free entitlement is active on this Discord account." else "Discord payment sign-in successful."
            } catch (e: Exception) { message = e.message ?: "Could not check your entitlement." }
            finally { loading = false }
        }
    }

    fun refreshEntitlement() {
        if (oauthToken.isBlank()) return
        scope.launch {
            loading = true
            try {
                val status = AxionAdFreeApi.entitlementStatus(oauthToken)
                adFreeActive = status.optBoolean("ad_free_active", false)
                Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = adFreeActive
            } catch (e: Exception) { message = e.message ?: "Could not refresh entitlement status." }
            finally { loading = false }
        }
    }
    LaunchedEffect(oauthToken) { refreshEntitlement() }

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
                        Text(" AXION Ad-free", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    }
                    Text("Payment identity and entitlement status are verified by AXION's backend using your Discord account.")
                    Text(if (adFreeActive) "Ad-free access is active for this Discord account." else "Ad-free access is not currently active.")
                }
            }
            if (oauthToken.isBlank()) {
                Text("Sign in with Discord", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("This separate OAuth sign-in is used only for payments and entitlements. Your existing Gateway login remains unchanged.")
                Button(onClick = { onDiscordOAuthRequested(oauthLauncher) }, modifier = Modifier.fillMaxWidth(), enabled = !loading) { Text("Continue with Discord") }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Discord payment account connected", modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        Prefs.remove(Prefs.DISCORD_OAUTH_ACCESS_TOKEN); Prefs.remove(Prefs.DISCORD_OAUTH_REFRESH_TOKEN)
                        Prefs.remove(Prefs.DISCORD_OAUTH_EXPIRES_AT); Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = false
                        oauthToken = ""; adFreeActive = false
                    }) { Text("Sign out") }
                }
                OutlinedButton(onClick = ::refreshEntitlement, modifier = Modifier.fillMaxWidth(), enabled = !loading) { Text("Refresh entitlement") }
            }

            if (oauthToken.isNotBlank() && !adFreeActive) {
                Text("One-time ad-free purchase", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("One payment. No monthly or lifetime plans, and no recurring charges.")
                Card { Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = currency == "NGN", onClick = { currency = "NGN" })
                        Column(Modifier.weight(1f)) { Text("Nigeria (NGN)", fontWeight = FontWeight.SemiBold); Text("₦100 • temporary test price") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = currency == "USD", onClick = { currency = "USD" })
                        Column(Modifier.weight(1f)) { Text("International (USD)", fontWeight = FontWeight.SemiBold); Text("\$2.00 • one-time") }
                    }
                } }
                OutlinedTextField(value = email, onValueChange = { email = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Email for your Paystack receipt") }, singleLine = true)
                Button(onClick = {
                    scope.launch {
                        loading = true
                        try {
                            val result = AxionAdFreeApi.initializePayment(oauthToken, email.trim().lowercase(), "one_time", currency)
                            reference = result.optString("reference")
                            val checkout = result.optString("authorization_url")
                            if (reference.isBlank() || checkout.isBlank()) error("Payment service returned incomplete checkout details.")
                            Prefs[Prefs.PAYMENT_PENDING_REFERENCE] = reference
                            Prefs[Prefs.PAYMENT_EMAIL] = email.trim().lowercase()
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkout)))
                            message = "Complete Paystack checkout. Brevo will email your verification code after Paystack confirms payment."
                        } catch (e: Exception) { message = e.message ?: "Could not initialize Paystack checkout." }
                        finally { loading = false }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !loading && email.contains("@") && email.contains(".")) {
                    Text(if (loading) "Please wait…" else "Continue to Paystack")
                }
                if (reference.isNotBlank()) {
                    Text("Verify your payment", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("After Paystack confirms the charge, AXION sends a 10-character verification code to your receipt email through Brevo.")
                    OutlinedTextField(value = code, onValueChange = { code = it.uppercase().filter(Char::isLetterOrDigit).take(10) }, modifier = Modifier.fillMaxWidth(), label = { Text("10-character Brevo code") }, singleLine = true)
                    Button(onClick = {
                        scope.launch {
                            loading = true
                            try {
                                val result = AxionAdFreeApi.verifyCode(oauthToken, reference, email.trim().lowercase(), code.trim())
                                if (!result.optBoolean("success")) error("The code is invalid, expired, or already used.")
                                Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = true; adFreeActive = true
                                message = "Payment verified. Ad-free access is linked to your Discord account."; success = true
                            } catch (e: Exception) { message = e.message ?: "Could not verify payment." }
                            finally { loading = false }
                        }
                    }, modifier = Modifier.fillMaxWidth(), enabled = !loading && code.length == 10 && reference.isNotBlank()) { Text(if (loading) "Verifying…" else "Verify payment") }
                }
                Divider()
                Text("Restore a legacy purchase", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Enter the original recovery code to link an existing purchase to this Discord account.")
                OutlinedTextField(value = recoveryCode, onValueChange = { recoveryCode = it.take(64) }, modifier = Modifier.fillMaxWidth(), label = { Text("Legacy recovery code") }, singleLine = true)
                OutlinedButton(onClick = {
                    scope.launch {
                        loading = true
                        try {
                            val result = AxionAdFreeApi.linkLegacyEntitlement(oauthToken, recoveryCode.trim())
                            if (!result.optBoolean("success")) error("That recovery code could not be linked. Check it and try again.")
                            Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = true; adFreeActive = true
                            message = "Your existing purchase has been linked to this Discord account."; success = true
                        } catch (e: Exception) { message = e.message ?: "Could not restore the legacy purchase." }
                        finally { loading = false }
                    }
                }, modifier = Modifier.fillMaxWidth(), enabled = !loading && recoveryCode.trim().length >= 8) { Text("Link existing purchase") }
            }
            if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
        }
    }
    if (success) AlertDialog(onDismissRequest = { success = false }, title = { Text("Ad-free access confirmed") }, text = { Text("AXION has confirmed your entitlement with its backend.") }, confirmButton = {
        TextButton(onClick = { success = false }) { Text("Done") }
    })
}

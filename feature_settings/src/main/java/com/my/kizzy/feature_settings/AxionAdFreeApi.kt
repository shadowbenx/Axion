package com.my.kizzy.feature_settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Uses the user's official Discord OAuth access token.
 * Never put Paystack, Brevo, Supabase service-role, or admin secrets in this APK.
 */
internal object AxionAdFreeApi {
    private const val BASE =
        "https://bckornaslcedovpameyz.supabase.co/functions/v1/axion-adfree-api"

    suspend fun entitlementActive(discordOAuthAccessToken: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val connection = (URL("$BASE/entitlement/status").openConnection() as HttpURLConnection)
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 10_000
                    connection.setRequestProperty("Authorization", "Bearer $discordOAuthAccessToken")
                    connection.setRequestProperty("Accept", "application/json")
                    if (connection.responseCode !in 200..299) return@withContext false
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    JSONObject(body).optBoolean("ad_free_active", false)
                } finally {
                    connection.disconnect()
                }
            } catch (_: Exception) {
                // Fail closed: a failed status check means ads remain visible.
                false
            }
        }

    suspend fun redeemCode(
        discordOAuthAccessToken: String,
        paymentReference: String,
        checkoutEmail: String,
        code: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val connection = (URL("$BASE/verify-code").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer $discordOAuthAccessToken")
            connection.setRequestProperty("Content-Type", "application/json")
            val payload = JSONObject()
                .put("payment_reference", paymentReference)
                .put("email", checkoutEmail)
                .put("code", code)
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) return@withContext false
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optBoolean("ad_free_active", false)
        } finally {
            connection.disconnect()
        }
    }
}

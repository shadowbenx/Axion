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
    private const val PUBLISHABLE_KEY = "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0I"


    suspend fun initializePayment(email: String, plan: String, currency: String): JSONObject =
        withContext(Dispatchers.IO) {
            val connection = (URL("$BASE/payments/initialize").openConnection() as HttpURLConnection)
            try {
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.doOutput = true
                connection.setRequestProperty("apikey", PUBLISHABLE_KEY)
                connection.setRequestProperty("Content-Type", "application/json")
                val payload = JSONObject().put("email", email).put("plan", plan).put("currency", currency)
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val result = if (body.isBlank()) JSONObject() else JSONObject(body)
                if (code !in 200..299) throw IllegalStateException(result.optString("error", "Payment initialization failed."))
                result
            } finally {
                connection.disconnect()
            }
        }

    suspend fun entitlementActive(discordOAuthAccessToken: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val connection = (URL("$BASE/entitlement/status").openConnection() as HttpURLConnection)
                try {
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 10_000
                    connection.readTimeout = 10_000
                    connection.setRequestProperty("apikey", PUBLISHABLE_KEY)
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
            connection.setRequestProperty("apikey", PUBLISHABLE_KEY)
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

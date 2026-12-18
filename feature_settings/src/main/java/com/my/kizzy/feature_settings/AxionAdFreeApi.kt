package com.my.kizzy.feature_settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Single client for AXION's Discord-bound ad-free API. Gateway credentials are never read here. */
internal object AxionAdFreeApi {
    private const val BASE = "https://bckornaslcedovpameyz.supabase.co/functions/v1/axion-adfree-api"
    private const val PUBLISHABLE_KEY = "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0"

    suspend fun initializePayment(token: String, email: String, plan: String, currency: String) =
        request("POST", "/payments/initialize", token,
            JSONObject().put("email", email).put("plan", plan).put("currency", currency))

    suspend fun verifyCode(token: String, reference: String, email: String, code: String) =
        request("POST", "/verify-code", token,
            JSONObject().put("payment_reference", reference).put("email", email).put("code", code))

    suspend fun linkLegacyEntitlement(token: String, recoveryCode: String) =
        request("POST", "/legacy/link", token, JSONObject().put("recovery_code", recoveryCode))

    suspend fun entitlementStatus(token: String) = request("GET", "/entitlement/status", token, null)

    private suspend fun request(method: String, path: String, token: String, body: JSONObject?): JSONObject =
        withContext(Dispatchers.IO) {
            require(token.isNotBlank()) { "Sign in with Discord to manage ad-free access." }
            val connection = (URL("$BASE$path").openConnection() as HttpURLConnection).apply {
                requestMethod = method; connectTimeout = 20_000; readTimeout = 20_000
                setRequestProperty("apikey", PUBLISHABLE_KEY)
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
                if (body != null) { doOutput = true; setRequestProperty("Content-Type", "application/json") }
            }
            try {
                if (body != null) connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val result = if (response.isBlank()) JSONObject() else JSONObject(response)
                if (status !in 200..299) throw IllegalStateException(result.optString("error").ifBlank { "AXION ad-free service returned HTTP $status." })
                result
            } finally { connection.disconnect() }
        }
}

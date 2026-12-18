package com.my.kizzy.feature_settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import com.my.kizzy.preference.Prefs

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

    private suspend fun ensureFreshToken(supplied: String): String = withContext(Dispatchers.IO) {
        val current = Prefs[Prefs.DISCORD_OAUTH_ACCESS_TOKEN, supplied]
        val expiry = Prefs[Prefs.DISCORD_OAUTH_EXPIRES_AT, 0L]
        if (current.isBlank()) throw IllegalStateException("Sign in with Discord to manage ad-free access.")
        if (expiry > System.currentTimeMillis() + 60_000L) return@withContext current
        val refresh = Prefs[Prefs.DISCORD_OAUTH_REFRESH_TOKEN, ""]
        val clientId = Prefs[Prefs.DISCORD_OAUTH_CLIENT_ID, ""]
        if (refresh.isBlank() || clientId.isBlank()) throw IllegalStateException("Your Discord payment session expired. Sign in again.")
        val form = listOf("client_id" to clientId, "grant_type" to "refresh_token", "refresh_token" to refresh)
            .joinToString("&") { (key, value) ->
                "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
            }
        val connection = (URL("https://discord.com/api/oauth2/token").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 15_000; readTimeout = 15_000; doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { it.write(form.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IllegalStateException("Discord session expired. Sign in again.")
            val result = JSONObject(text)
            val refreshed = result.optString("access_token")
            if (refreshed.isBlank()) throw IllegalStateException("Discord did not return a refreshed access token.")
            Prefs[Prefs.DISCORD_OAUTH_ACCESS_TOKEN] = refreshed
            Prefs[Prefs.DISCORD_OAUTH_REFRESH_TOKEN] = result.optString("refresh_token", refresh)
            Prefs[Prefs.DISCORD_OAUTH_EXPIRES_AT] = System.currentTimeMillis() + result.optLong("expires_in", 0L) * 1000L
            refreshed
        } finally { connection.disconnect() }
    }

    private suspend fun request(method: String, path: String, token: String, body: JSONObject?): JSONObject =
        withContext(Dispatchers.IO) {
            val activeToken = ensureFreshToken(token)
            val connection = (URL("$BASE$path").openConnection() as HttpURLConnection).apply {
                requestMethod = method; connectTimeout = 20_000; readTimeout = 20_000
                setRequestProperty("apikey", PUBLISHABLE_KEY)
                setRequestProperty("Authorization", "Bearer $activeToken")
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

package com.my.kizzy.feature_settings

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object AxionPaymentApi {
    private const val BASE_URL = "https://bckornaslcedovpameyz.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0I"
    private const val TAG = "AxionPaymentApi"

    // The deployed initializer currently accepts lifetime + a regional price selector.
    suspend fun initialize(email: String, priceRegion: String) =
        post(
            "axion-payment-initialize",
            JSONObject()
                .put("email", email)
                .put("plan", "lifetime")
                .put("price_region", priceRegion)
        )

    suspend fun sendPaymentCode(email: String, reference: String) =
        post("axion-email-verification", JSONObject().put("action", "send_payment").put("email", email).put("reference", reference))

    suspend fun verifyPaymentCode(email: String, reference: String, code: String) =
        post("axion-email-verification", JSONObject().put("action", "verify_payment").put("email", email).put("reference", reference).put("code", code))

    suspend fun verify(reference: String, verificationToken: String) =
        post("axion-payment-verify", JSONObject().put("reference", reference).put("verification_token", verificationToken))

    suspend fun restore(email: String, verificationToken: String) =
        post("axion-payment-restore", JSONObject().put("email", email).put("verification_token", verificationToken))

    private suspend fun post(function: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val connection = (URL("$BASE_URL/functions/v1/$function").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("apikey", PUBLISHABLE_KEY)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = if (response.isBlank()) JSONObject() else try { JSONObject(response) } catch (_: Exception) { JSONObject().put("message", response.take(500)) }
            if (status !in 200..299) {
                val detail = json.optString("error").ifBlank { json.optString("message") }.ifBlank { "No error details returned." }
                Log.e(TAG, "$function failed (HTTP $status): $detail")
                throw IllegalStateException("$function failed (HTTP $status): $detail")
            }
            json
        } catch (e: Exception) {
            if (e !is IllegalStateException) Log.e(TAG, "$function request failed", e)
            throw e
        } finally {
            connection.disconnect()
        }
    }
}

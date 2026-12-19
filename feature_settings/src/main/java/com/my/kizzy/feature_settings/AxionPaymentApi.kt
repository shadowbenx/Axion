package com.my.kizzy.feature_settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object AxionPaymentApi {
    private const val BASE_URL = "https://bckornaslcedovpameyz.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0I"

    suspend fun initialize(email: String, priceRegion: String) =
        post("axion-payment-initialize", JSONObject().put("email", email).put("plan", "lifetime").put("price_region", priceRegion))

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
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = if (response.isBlank()) JSONObject() else JSONObject(response)
            if (code !in 200..299) throw IllegalStateException(json.optString("error").ifBlank { "Payment service returned an error." })
            json
        } finally { connection.disconnect() }
    }
}

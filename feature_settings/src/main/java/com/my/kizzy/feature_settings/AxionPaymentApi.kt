package com.my.kizzy.feature_settings

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Public client for AXION's Paystack-backed one-time ad-free purchase flow.
 * All payment decisions and recovery-code checks are performed server-side.
 */
internal object AxionPaymentApi {
    private const val BASE_URL = "https://bckornaslcedovpameyz.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0I"
    private const val TAG = "AxionPaymentApi"

    suspend fun initialize(email: String, priceRegion: String) =
        post(
            "axion-payment-initialize",
            JSONObject()
                .put("email", email)
                .put("plan", "lifetime")
                .put("price_region", priceRegion)
        )

    /** Verifies a completed Paystack transaction using its reference and checkout email. */
    suspend fun verify(reference: String, email: String) =
        post(
            "axion-payment-verify",
            JSONObject()
                .put("reference", reference)
                .put("email", email)
        )

    /** Restores an already-purchased entitlement; this never creates or charges a payment. */
    suspend fun restore(recoveryCode: String) =
        post(
            "axion-payment-restore",
            JSONObject().put("recovery_code", recoveryCode)
        )

    private suspend fun post(function: String, body: JSONObject): JSONObject =
        withContext(Dispatchers.IO) {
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
                connection.outputStream.use {
                    it.write(body.toString().toByteArray(Charsets.UTF_8))
                }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = if (response.isBlank()) JSONObject() else try {
                    JSONObject(response)
                } catch (_: Exception) {
                    JSONObject().put("message", response.take(500))
                }
                if (status !in 200..299) {
                    val detail = json.optString("error")
                        .ifBlank { json.optString("message") }
                        .ifBlank { "No error details returned by the payment service." }
                    Log.e(TAG, "$function failed (HTTP $status): $detail")
                    throw IllegalStateException(detail)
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

package com.axionapp.mobile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import com.my.kizzy.preference.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom

/** Discord OAuth Authorization Code + PKCE for payment identity only. */
class DiscordOAuthActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_VIEW) handleCallback(intent.data) else beginAuthorization()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_VIEW) handleCallback(intent.data)
    }

    private fun beginAuthorization() {
        val clientId = BuildConfig.DISCORD_CLIENT_ID.trim()
        if (clientId.isEmpty() || clientId == "YOUR_DISCORD_CLIENT_ID") {
            Toast.makeText(this, "Discord OAuth Client ID is not configured yet.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val verifier = randomUrlSafe(32)
        val state = randomUrlSafe(24)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        Prefs[Prefs.DISCORD_OAUTH_CLIENT_ID] = clientId
        Prefs[Prefs.DISCORD_OAUTH_STATE] = state
        Prefs[Prefs.DISCORD_OAUTH_VERIFIER] = verifier
        val authorize = Uri.parse("https://discord.com/oauth2/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirectUri())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", "identify")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)
            .build()
        startActivity(Intent(Intent.ACTION_VIEW, authorize))
    }

    private fun handleCallback(uri: Uri?) {
        if (uri == null || uri.scheme != "discord-${BuildConfig.DISCORD_CLIENT_ID.trim()}" || !uri.host.isNullOrEmpty() || uri.path != "/authorize/callback") {
            finishWithError("Invalid Discord OAuth callback."); return
        }
        val expected = Prefs[Prefs.DISCORD_OAUTH_STATE, ""]
        val received = uri.getQueryParameter("state").orEmpty()
        val verifier = Prefs[Prefs.DISCORD_OAUTH_VERIFIER, ""]
        val code = uri.getQueryParameter("code").orEmpty()
        if (uri.getQueryParameter("error") != null) {
            finishWithError("Discord authorization was cancelled or denied."); return
        }
        if (expected.isBlank() || received != expected || verifier.isBlank() || code.isBlank()) {
            finishWithError("Discord OAuth state validation failed. Please try again."); return
        }
        Prefs.remove(Prefs.DISCORD_OAUTH_STATE)
        Prefs.remove(Prefs.DISCORD_OAUTH_VERIFIER)
        scope.launch(Dispatchers.IO) {
            try {
                val token = exchangeCode(code, verifier)
                Prefs[Prefs.DISCORD_OAUTH_ACCESS_TOKEN] = token.optString("access_token")
                Prefs[Prefs.DISCORD_OAUTH_REFRESH_TOKEN] = token.optString("refresh_token")
                Prefs[Prefs.DISCORD_OAUTH_EXPIRES_AT] = System.currentTimeMillis() + token.optLong("expires_in", 0L) * 1000L
                runOnUiThread {
                    setResult(RESULT_OK)
                    Toast.makeText(this@DiscordOAuthActivity, "Discord payment sign-in successful.", Toast.LENGTH_SHORT).show()
                    finish()
                }
            } catch (_: Exception) {
                runOnUiThread { finishWithError("Could not complete Discord sign-in. Please try again.") }
            }
        }
    }

    private fun exchangeCode(code: String, verifier: String): JSONObject {
        val form = listOf(
            "client_id" to BuildConfig.DISCORD_CLIENT_ID.trim(),
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirectUri(),
            "code_verifier" to verifier
        ).joinToString("&") { (key, value) ->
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
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw IllegalStateException("OAuth token exchange failed")
            return JSONObject(body).also {
                if (it.optString("token_type") != "Bearer" || it.optString("access_token").isBlank())
                    throw IllegalStateException("Discord returned an invalid OAuth token")
            }
        } finally { connection.disconnect() }
    }

    private fun finishWithError(message: String) {
        Prefs.remove(Prefs.DISCORD_OAUTH_STATE); Prefs.remove(Prefs.DISCORD_OAUTH_VERIFIER)
        runOnUiThread { setResult(RESULT_CANCELED); Toast.makeText(this, message, Toast.LENGTH_LONG).show(); finish() }
    }

    private fun randomUrlSafe(size: Int): String {
        val bytes = ByteArray(size); SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun redirectUri(): String = "discord-${BuildConfig.DISCORD_CLIENT_ID.trim()}:/authorize/callback"
}

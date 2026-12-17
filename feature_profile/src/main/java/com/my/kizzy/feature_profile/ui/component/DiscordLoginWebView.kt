/*
 *
 *  ******************************************************************
 *  *  * Copyright (C) 2022
 *  *  * DiscordLoginWebView.kt is part of Kizzy
 *  *  *  and can not be copied and/or distributed without the express
 *  *  *  permission of yzziK(Vaibhav)
 *  *  *****************************************************************
 *
 *
 */

package com.my.kizzy.feature_profile.ui.component

import android.annotation.SuppressLint
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.os.Build
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.viewinterop.AndroidView

private const val DISCORD_ORIGIN = "https://discord.com"
private const val TOKEN_PATTERN =
    "^(?:mfa\\.[A-Za-z0-9_-]{20,}|[A-Za-z0-9_-]{20,}\\.[A-Za-z0-9_-]{5,}\\.[A-Za-z0-9_-]{20,})$"

private const val EXTRACT_TOKEN_JS = """
    (function() {
        try {
            var raw = window.localStorage.getItem('token');
            if (!raw) return;
            var token;
            try { token = JSON.parse(raw); } catch (_) { token = raw; }
            if (typeof token === 'string') window.alert(token);
        } catch (_) {}
    })();
"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun DiscordLoginWebView(
    onLoginCompleted: (String) -> Unit,
) {
    val webViewState = remember { mutableStateOf<WebView?>(null) }

    AndroidView(
        factory = { context ->
            var tokenDelivered = false

            WebView(context).apply {
                webViewState.value = this
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                // Preserve the existing Motorola WebView compatibility workaround.
                if (Build.MANUFACTURER.equals("motorola", ignoreCase = true)) {
                    settings.userAgentString = MOTOROLA_COMPAT_USER_AGENT
                }

                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.setSupportMultipleWindows(false)
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    settings.safeBrowsingEnabled = true
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: android.webkit.WebResourceRequest
                    ): Boolean {
                        val url = request.url.toString()
                        if (!isTrustedDiscordUrl(url)) return true
                        requestTokenExtraction(view, url)
                        return false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        url: String
                    ): Boolean {
                        if (!isTrustedDiscordUrl(url)) return true
                        requestTokenExtraction(view, url)
                        return false
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        super.onPageFinished(view, url)
                        requestTokenExtraction(view, url)
                    }

                    override fun doUpdateVisitedHistory(
                        view: WebView,
                        url: String,
                        isReload: Boolean
                    ) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        requestTokenExtraction(view, url)
                    }

                    private fun requestTokenExtraction(view: WebView, url: String) {
                        val uri = Uri.parse(url)
                        if (!tokenDelivered &&
                            isTrustedDiscordUrl(url) &&
                            uri.path == "/app"
                        ) {
                            // The first callback may run before Discord finishes its SPA
                            // transition; retry on page/history updates until a token arrives.
                            view.evaluateJavascript(EXTRACT_TOKEN_JS, null)
                        }
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onJsAlert(
                        view: WebView,
                        url: String,
                        message: String,
                        result: JsResult
                    ): Boolean {
                        if (!isTrustedDiscordUrl(url)) {
                            result.cancel()
                            return true
                        }

                        val validToken = message.length in 30..512 &&
                            Regex(TOKEN_PATTERN).matches(message)
                        if (validToken && !tokenDelivered) {
                            tokenDelivered = true
                            visibility = View.GONE
                            result.confirm()
                            onLoginCompleted(message)
                        } else {
                            // Never show an unexpected alert from the login page; it could
                            // contain session material even when it fails token validation.
                            result.cancel()
                        }
                        return true
                    }
                }

                loadUrl(DISCORD_ORIGIN + "/login")
            }
        },
        update = { }
    )

    DisposableEffect(webViewState.value) {
        val webView = webViewState.value
        if (webView == null) {
            onDispose { }
        } else {
            onDispose {
                webView.apply {
                    stopLoading()
                    clearCache(true)
                    clearHistory()
                    removeAllViews()
                    destroy()
                }

                // The token has been handed to encrypted app storage; discard the temporary
                // Discord WebView session so its cookies/local storage are not left behind.
                CookieManager.getInstance().removeAllCookies {
                    CookieManager.getInstance().flush()
                }
                WebStorage.getInstance().deleteOrigin(DISCORD_ORIGIN)
            }
        }
    }
}

private const val MOTOROLA_COMPAT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; SM-S921U; Build/UP1A.231005.007) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.363"

private fun isTrustedDiscordUrl(value: String): Boolean {
    val uri = Uri.parse(value)
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.host.equals("discord.com", ignoreCase = true) &&
        uri.userInfo == null
}

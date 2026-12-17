package com.axionapp.mobile

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.my.kizzy.preference.Prefs
import com.unity3d.mediation.LevelPlay
import com.unity3d.mediation.LevelPlayAdError
import com.unity3d.mediation.LevelPlayAdInfo
import com.unity3d.mediation.LevelPlayConfiguration
import com.unity3d.mediation.LevelPlayInitError
import com.unity3d.mediation.LevelPlayInitListener
import com.unity3d.mediation.LevelPlayInitRequest
import com.unity3d.mediation.rewarded.LevelPlayReward
import com.unity3d.mediation.rewarded.LevelPlayRewardedAd
import com.unity3d.mediation.rewarded.LevelPlayRewardedAdListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/**
 * Rewarded-ad coordinator backed by LevelPlay mediation.
 *
 * Unity Ads is installed as the primary mediated network. AppLovin is also
 * included as a second adapter so it can be enabled as a fallback in the
 * LevelPlay dashboard. A reward is granted only from onAdRewarded.
 */
internal object RewardedAdsController {
    private const val TAG = "AXION-Ads"
    private const val LEVELPLAY_APP_KEY = "2aa408f5d"
    private const val REWARDED_AD_UNIT_ID = "ht1ig60km0vlb8lz"
    private const val REWARDED_PLACEMENT = "Settings"

    private data class RewardRequest(
        val activity: Activity,
        val onRewardEarned: () -> Unit,
        var rewardGranted: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var levelPlayInitialized = false
    @Volatile private var levelPlayInitializing = false
    @Volatile private var rewardedAdLoading = false
    @Volatile private var entitlementRefreshInProgress = false

    private var appContext: Context? = null
    private var rewardedAd: LevelPlayRewardedAd? = null
    private var activeRequest: RewardRequest? = null

    fun initialize(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext

        val savedAccessToken = Prefs[Prefs.ACCESS_TOKEN, ""]
        val recoveryCode = Prefs[Prefs.PAYMENT_RECOVERY_CODE, ""]

        if (savedAccessToken.isBlank() && recoveryCode.isBlank()) {
            // A local flag is only a cache, never proof of purchase.
            Prefs[Prefs.AD_FREE_LIFETIME] = false
            Prefs[Prefs.AD_FREE_UNTIL] = 0L
            initializeLevelPlay(applicationContext)
            return
        }

        if (entitlementRefreshInProgress) return
        entitlementRefreshInProgress = true

        // Reconcile saved purchases before deciding whether ads should load.
        Thread {
            var accessToken = savedAccessToken
            try {
                if (accessToken.isBlank() && recoveryCode.isNotBlank()) {
                    try {
                        val restored = postEntitlementFunction(
                            "axion-payment-restore",
                            JSONObject().put("recovery_code", recoveryCode)
                        )
                        if (restored.optBoolean("success")) {
                            accessToken = restored.optString("access_token")
                            if (accessToken.isNotBlank()) {
                                Prefs[Prefs.ACCESS_TOKEN] = accessToken
                            }
                            applyServerEntitlement(restored)
                        }
                    } catch (restoreError: Exception) {
                        if (restoreError.message?.contains("HTTP 404") == true) {
                            Prefs[Prefs.AD_FREE_LIFETIME] = false
                            Prefs[Prefs.AD_FREE_UNTIL] = 0L
                        } else {
                            throw restoreError
                        }
                    }
                }

                if (accessToken.isNotBlank()) {
                    val status = postEntitlementFunction(
                        "axion-entitlement-status",
                        JSONObject().put("access_token", accessToken)
                    )
                    if (status.optBoolean("active")) {
                        applyServerEntitlement(status)
                    } else {
                        // Only a positive server response may keep ad-free access enabled.
                        Prefs[Prefs.AD_FREE_LIFETIME] = false
                        Prefs[Prefs.AD_FREE_UNTIL] = 0L
                    }
                } else {
                    Prefs[Prefs.AD_FREE_LIFETIME] = false
                    Prefs[Prefs.AD_FREE_UNTIL] = 0L
                }
            } catch (error: Exception) {
                // Fail closed: a stale local preference must not grant a paid entitlement.
                Prefs[Prefs.AD_FREE_LIFETIME] = false
                Prefs[Prefs.AD_FREE_UNTIL] = 0L
                Log.w(TAG, "Could not confirm ad-free entitlement with the server; using ads", error)
            } finally {
                entitlementRefreshInProgress = false
                mainHandler.post {
                    if (!Prefs.isAdFree()) {
                        initializeLevelPlay(applicationContext)
                        loadRewardedIfNeeded()
                    }
                }
            }
        }.start()
    }

    private fun postEntitlementFunction(function: String, body: JSONObject): JSONObject {
        val connection = (URL("https://bckornaslcedovpameyz.supabase.co/functions/v1/$function")
            .openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8_000
            readTimeout = 8_000
            doOutput = true
            setRequestProperty("apikey", "sb_publishable_zBp3vus7q02G5TiXME3KVw_OLb0AI0")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use {
                it.write(body.toString().toByteArray(Charsets.UTF_8))
            }
            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (responseCode !in 200..299) {
                throw IllegalStateException("Entitlement service returned HTTP $responseCode")
            }
            return if (response.isBlank()) JSONObject() else JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun applyServerEntitlement(result: JSONObject) {
        if (result.optBoolean("success") || result.optBoolean("active")) {
            val plan = result.optString("plan")
            val expiresAt = result.optString("expires_at")
            val expiry = try {
                if (expiresAt.isNotBlank() && expiresAt != "null") {
                    Instant.parse(expiresAt).toEpochMilli()
                } else {
                    0L
                }
            } catch (_: Exception) {
                0L
            }
            Prefs[Prefs.AD_FREE_LIFETIME] = plan == "lifetime"
            Prefs[Prefs.AD_FREE_UNTIL] = if (plan == "lifetime") 0L else expiry
            return
        }

        if (result.has("active") && !result.isNull("active") && !result.optBoolean("active")) {
            Prefs[Prefs.AD_FREE_LIFETIME] = false
            Prefs[Prefs.AD_FREE_UNTIL] = 0L
        }
    }

    private fun initializeLevelPlay(context: Context) {
        if (Prefs.isAdFree()) return

        synchronized(this) {
            if (levelPlayInitialized) {
                loadRewardedIfNeeded()
                return
            }
            if (levelPlayInitializing) return
            levelPlayInitializing = true
        }

        try {
            if (BuildConfig.DEBUG) {
                LevelPlay.setMetaData("is_test_suite", "enable")
            }

            val request = LevelPlayInitRequest.Builder(LEVELPLAY_APP_KEY).build()
            LevelPlay.init(context.applicationContext, request, object : LevelPlayInitListener {
                override fun onInitSuccess(configuration: LevelPlayConfiguration) {
                    synchronized(this@RewardedAdsController) {
                        levelPlayInitializing = false
                        levelPlayInitialized = true
                    }
                    Log.i(TAG, "LevelPlay initialized successfully")
                    createRewardedAd()
                    loadRewardedIfNeeded()
                }

                override fun onInitFailed(error: LevelPlayInitError) {
                    synchronized(this@RewardedAdsController) {
                        levelPlayInitializing = false
                        levelPlayInitialized = false
                    }
                    Log.e(TAG, "LevelPlay initialization failed: $error")
                    activeRequest?.let {
                        showNoAdMessage(it, "Ads are temporarily unavailable. Please try again later.")
                    }
                }
            })
        } catch (error: Exception) {
            synchronized(this) { levelPlayInitializing = false }
            Log.e(TAG, "LevelPlay initialization threw an exception", error)
            activeRequest?.let {
                showNoAdMessage(it, "Ads are temporarily unavailable. Please try again later.")
            }
        }
    }

    private fun createRewardedAd() {
        if (rewardedAd != null) return

        val ad = LevelPlayRewardedAd(REWARDED_AD_UNIT_ID)
        ad.setListener(object : LevelPlayRewardedAdListener {
            override fun onAdLoaded(adInfo: LevelPlayAdInfo) {
                rewardedAdLoading = false
                Log.i(TAG, "LevelPlay rewarded ad loaded")
                activeRequest?.let { showLoadedAd(it, ad) }
            }

            override fun onAdLoadFailed(error: LevelPlayAdError) {
                rewardedAdLoading = false
                Log.w(TAG, "LevelPlay rewarded ad failed to load: $error")
                activeRequest?.let {
                    showNoAdMessage(it, "No rewarded ad is available right now. Please try again later.")
                }
            }

            override fun onAdDisplayed(adInfo: LevelPlayAdInfo) {
                Log.i(TAG, "LevelPlay rewarded ad displayed")
            }

            override fun onAdDisplayFailed(error: LevelPlayAdError, adInfo: LevelPlayAdInfo) {
                Log.w(TAG, "LevelPlay rewarded ad failed to display: $error")
                activeRequest?.let {
                    showNoAdMessage(it, "The ad could not be displayed. Please try again.")
                }
                loadRewardedIfNeeded()
            }

            override fun onAdClicked(adInfo: LevelPlayAdInfo) = Unit

            override fun onAdClosed(adInfo: LevelPlayAdInfo) {
                activeRequest?.let(::finishRequest)
                loadRewardedIfNeeded()
            }

            override fun onAdRewarded(reward: LevelPlayReward, adInfo: LevelPlayAdInfo) {
                activeRequest?.let(::grantReward)
            }

            override fun onAdInfoChanged(adInfo: LevelPlayAdInfo) = Unit
        })

        rewardedAd = ad
    }

    fun preloadRewarded(context: Context? = appContext) {
        if (context != null) appContext = context.applicationContext
        if (Prefs.isAdFree() || entitlementRefreshInProgress) return
        val currentContext = appContext ?: return
        initializeLevelPlay(currentContext)
        loadRewardedIfNeeded()
    }

    fun showRewarded(activity: Activity, onRewardEarned: () -> Unit) {
        if (entitlementRefreshInProgress) {
            Toast.makeText(activity, "Checking purchase status. Please try again in a moment.", Toast.LENGTH_SHORT).show()
            return
        }

        if (Prefs.isAdFree()) {
            onRewardEarned()
            return
        }

        val request = RewardRequest(activity, onRewardEarned)
        synchronized(this) {
            if (activeRequest != null) {
                Log.w(TAG, "Rewarded-ad request ignored because another request is active")
                return
            }
            activeRequest = request
        }

        appContext = activity.applicationContext
        if (!levelPlayInitialized) {
            initializeLevelPlay(activity.applicationContext)
        } else {
            if (rewardedAd == null) createRewardedAd()
            val ad = rewardedAd
            if (ad != null && ad.isAdReady()) {
                showLoadedAd(request, ad)
            } else {
                loadRewardedIfNeeded()
            }
        }
    }

    private fun loadRewardedIfNeeded() {
        if (entitlementRefreshInProgress || Prefs.isAdFree() || !levelPlayInitialized) return
        val ad = rewardedAd ?: return
        synchronized(this) {
            if (rewardedAdLoading || ad.isAdReady()) return
            rewardedAdLoading = true
        }
        try {
            ad.loadAd()
        } catch (error: Exception) {
            rewardedAdLoading = false
            Log.e(TAG, "LevelPlay rewarded ad load threw an exception", error)
            activeRequest?.let {
                showNoAdMessage(it, "Could not load an ad right now. Please try again.")
            }
        }
    }

    private fun showLoadedAd(request: RewardRequest, ad: LevelPlayRewardedAd) {
        if (!isActive(request)) return
        if (request.activity.isFinishing || request.activity.isDestroyed) {
            finishRequest(request)
            return
        }
        if (Prefs.isAdFree()) {
            grantReward(request)
            finishRequest(request)
            return
        }
        if (LevelPlayRewardedAd.isPlacementCapped(REWARDED_PLACEMENT)) {
            showNoAdMessage(request, "This rewarded-ad placement has reached its limit. Please try again later.")
            return
        }
        if (!ad.isAdReady()) {
            loadRewardedIfNeeded()
            return
        }
        try {
            ad.showAd(request.activity, REWARDED_PLACEMENT)
        } catch (error: Exception) {
            Log.e(TAG, "LevelPlay rewarded ad threw while showing", error)
            showNoAdMessage(request, "The ad could not be displayed. Please try again.")
        }
    }

    private fun grantReward(request: RewardRequest) {
        val shouldGrant = synchronized(this) {
            if (activeRequest !== request || request.rewardGranted) {
                false
            } else {
                request.rewardGranted = true
                true
            }
        }
        if (shouldGrant) {
            Log.i(TAG, "LevelPlay rewarded ad reward earned")
            request.activity.runOnUiThread { request.onRewardEarned() }
        }
    }

    private fun showNoAdMessage(request: RewardRequest, message: String) {
        val shouldFinish = synchronized(this) {
            if (activeRequest !== request) false
            else {
                activeRequest = null
                true
            }
        }
        if (shouldFinish && !request.activity.isFinishing) {
            request.activity.runOnUiThread {
                Toast.makeText(request.activity, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun finishRequest(request: RewardRequest) {
        synchronized(this) {
            if (activeRequest === request) activeRequest = null
        }
    }

    private fun isActive(request: RewardRequest): Boolean =
        synchronized(this) { activeRequest === request }
}

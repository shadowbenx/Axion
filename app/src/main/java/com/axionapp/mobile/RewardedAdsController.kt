package com.axionapp.mobile

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.my.kizzy.preference.Prefs
import com.my.kizzy.feature_settings.AxionAdFreeApi
import kotlinx.coroutines.runBlocking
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

        val accessToken = Prefs[Prefs.ACCESS_TOKEN, ""]
        if (accessToken.isBlank()) {
            // A local flag is only a cache, never proof of purchase.
            Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = false
            Prefs[Prefs.AD_FREE_LIFETIME] = false
            Prefs[Prefs.AD_FREE_UNTIL] = 0L
            initializeLevelPlay(applicationContext)
            return
        }

        if (entitlementRefreshInProgress) return
        entitlementRefreshInProgress = true

        // Reconcile the email-linked entitlement with the backend before deciding whether ads load.
        Thread {
            try {
                val status = runBlocking { AxionAdFreeApi.entitlementStatus(accessToken) }
                val active = status.optBoolean("ad_free_active", false)
                Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = active
                if (!active) {
                    Prefs.remove(Prefs.ACCESS_TOKEN)
                    Prefs[Prefs.AD_FREE_LIFETIME] = false
                    Prefs[Prefs.AD_FREE_UNTIL] = 0L
                }
            } catch (error: Exception) {
                // Fail closed: a stale local preference must not grant a paid entitlement.
                Prefs[Prefs.AD_FREE_SERVER_ACTIVE] = false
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

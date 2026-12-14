package com.my.kizzy

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import com.google.android.gms.ads.MobileAds
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlin.concurrent.thread
import android.app.Activity
import android.content.Context
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback

/**
 * Google AdMob integration for AXION.
 *
 * Debug builds use Google's official test ad units. Release builds use AXION's
 * production ad units. A feature is enabled only after AdMob reports a reward.
 */
internal object AdMobController {
    private const val TEST_BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/9214589741"
    private const val TEST_REWARDED_AD_UNIT_ID = "ca-app-pub-3940256099942544/5224354917"

    private const val LIVE_BANNER_AD_UNIT_ID = "ca-app-pub-3449812173238940/3367072232"
    private const val LIVE_REWARDED_AD_UNIT_ID = "ca-app-pub-3449812173238940/1503005421"

    val bannerAdUnitId: String
        get() = if (BuildConfig.DEBUG) TEST_BANNER_AD_UNIT_ID else LIVE_BANNER_AD_UNIT_ID

    private val rewardedAdUnitId: String
        get() = if (BuildConfig.DEBUG) TEST_REWARDED_AD_UNIT_ID else LIVE_REWARDED_AD_UNIT_ID

    /** True once consent allows ads and the SDK has finished initializing. */
    var adsReady by mutableStateOf(false)
        private set

    /** True where the user must be able to change their ad privacy choice. */
    var privacyOptionsRequired by mutableStateOf(false)
        private set

    private const val TAG = "AxionAds"
    private const val AD_LIFETIME_MS = 55 * 60 * 1000L

    private var sdkStarted = false
    private var consentError: String? = null
    private var loadError: String? = null
    private var rewardedAd: RewardedAd? = null
    private var loadedAt = 0L
    private var isLoadingRewarded = false
    private var isShowing = false
    private var pendingShow: ((RewardedAd?) -> Unit)? = null

    /** Asks for consent where required (Google UMP), then starts the ads SDK. */
    fun gatherConsent(activity: Activity) {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        consentError = null
        info.requestConsentInfoUpdate(
            activity,
            ConsentRequestParameters.Builder().build(),
            {
                UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { error ->
                    consentError = error?.let { "${it.errorCode}: ${it.message}" }
                    onConsentUpdated(activity.applicationContext)
                }
            },
            { error ->
                consentError = "${error.errorCode}: ${error.message}"
                Log.w(TAG, "Consent check failed: $consentError")
                onConsentUpdated(activity.applicationContext)
            }
        )
        // Consent from an earlier session lets ads start without waiting.
        onConsentUpdated(activity.applicationContext)
    }

    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            onConsentUpdated(activity.applicationContext)
        }
    }

    private fun onConsentUpdated(context: Context) {
        val info = UserMessagingPlatform.getConsentInformation(context)
        privacyOptionsRequired = info.privacyOptionsRequirementStatus ==
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        if (!info.canRequestAds() || sdkStarted) return
        sdkStarted = true
        thread {
            MobileAds.initialize(context) {
                Handler(Looper.getMainLooper()).post {
                    adsReady = true
                    preloadRewarded(context)
                }
            }
        }
    }

    private fun isOnline(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    fun preloadRewarded(context: Context) {
        if (!adsReady || isLoadingRewarded || rewardedAd != null) return
        isLoadingRewarded = true
        loadRewarded(context.applicationContext)
    }

    fun showRewarded(
        activity: ComponentActivity,
        onRewardEarned: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        if (isShowing || pendingShow != null) {
            onMessage("The ad is still loading.")
            return
        }
        if (!isOnline(activity)) {
            onMessage("You're offline. Connect to the internet and try again.")
            return
        }
        if (!adsReady) {
            val reason = consentError
            if (!sdkStarted) gatherConsent(activity)
            onMessage(
                if (reason != null) "Ads are blocked by the consent check ($reason)"
                else "Ads aren't ready yet. Please try again in a moment."
            )
            return
        }
        if (SystemClock.elapsedRealtime() - loadedAt > AD_LIFETIME_MS) rewardedAd = null

        val readyAd = rewardedAd
        if (readyAd != null) {
            rewardedAd = null
            showLoadedRewarded(activity, readyAd, onRewardEarned, onMessage)
            return
        }
        onMessage("Loading ad\u2026")
        pendingShow = { ad ->
            when {
                ad == null -> onMessage("The ad isn't available right now ($loadError)")
                // Never start an ad after the user has left the app; keep it for next time.
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> {
                    rewardedAd = ad
                    loadedAt = SystemClock.elapsedRealtime()
                }
                else -> showLoadedRewarded(activity, ad, onRewardEarned, onMessage)
            }
        }
        if (!isLoadingRewarded) {
            isLoadingRewarded = true
            loadRewarded(activity.applicationContext)
        }
    }

    private fun loadRewarded(context: Context) {
        RewardedAd.load(
            context,
            rewardedAdUnitId,
            AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    isLoadingRewarded = false
                    val waiting = pendingShow
                    pendingShow = null
                    if (waiting != null) {
                        waiting(ad)
                    } else {
                        rewardedAd = ad
                        loadedAt = SystemClock.elapsedRealtime()
                    }
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    isLoadingRewarded = false
                    loadError = "code ${error.code}: ${error.message}"
                    Log.w(TAG, "Rewarded ad failed to load, $loadError")
                    val waiting = pendingShow
                    pendingShow = null
                    waiting?.invoke(null)
                }
            }
        )
    }

    private fun showLoadedRewarded(
        activity: Activity,
        ad: RewardedAd,
        onRewardEarned: () -> Unit,
        onMessage: (String) -> Unit
    ) {
        var rewardEarned = false
        isShowing = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                isShowing = false
                if (!rewardEarned) onMessage("Ad closed early, so the feature stays off.")
                preloadRewarded(activity.applicationContext)
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                isShowing = false
                onMessage("The ad couldn't be shown. Please try again.")
                preloadRewarded(activity.applicationContext)
            }
        }

        ad.show(activity) {
            if (!rewardEarned) {
                rewardEarned = true
                onRewardEarned()
            }
        }
    }
}

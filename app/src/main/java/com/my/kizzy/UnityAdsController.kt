package com.my.kizzy

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.unity3d.ads.AdExpiredListener
import com.unity3d.ads.BannerAd
import com.unity3d.ads.BannerLoadConfiguration
import com.unity3d.ads.BannerLoadListener
import com.unity3d.ads.BannerShowListener
import com.unity3d.ads.BannerSize
import com.unity3d.ads.InitializationConfiguration
import com.unity3d.ads.InitializationListener
import com.unity3d.ads.InterstitialAd
import com.unity3d.ads.InterstitialLoadListener
import com.unity3d.ads.InterstitialShowListener
import com.unity3d.ads.LoadConfiguration
import com.unity3d.ads.RewardedAd
import com.unity3d.ads.RewardedLoadListener
import com.unity3d.ads.RewardedShowListener
import com.unity3d.ads.ShowConfiguration
import com.unity3d.ads.ShowFinishState
import com.unity3d.ads.UnityAds
import com.unity3d.ads.UnityAdsError
import com.unity3d.ads.UnityAdsExperimental

/**
 * Direct Unity Ads integration for AXION.
 * Debug builds use Unity test mode; release builds use the configured live placements.
 */
@OptIn(UnityAdsExperimental::class)
internal object UnityAdsController {
    private const val GAME_ID = "800529649"
    private const val BANNER_PLACEMENT_ID = "BP_Banner_Android"
    private const val INTERSTITIAL_PLACEMENT_ID = "BP_Interstitial_Android"
    private const val REWARDED_PLACEMENT_ID = "BP_Rewarded_Android"
    private const val INTERSTITIAL_COOLDOWN_MS = 120_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var initializationStarted = false
    @Volatile private var initialized = false

    private var bannerAd: BannerAd? = null
    private var isLoadingBanner = false
    private val pendingBannerCallbacks = mutableListOf<(View?) -> Unit>()

    private var interstitialAd: InterstitialAd? = null
    private var isLoadingInterstitial = false
    private var lastInterstitialShownAt = 0L

    private var rewardedAd: RewardedAd? = null
    private var isLoadingRewarded = false
    private var pendingRewardShow: PendingRewardShow? = null

    private data class PendingRewardShow(
        val activity: Activity,
        val onRewardEarned: () -> Unit,
        val onUnavailable: () -> Unit
    )

    fun initialize() {
        synchronized(this) {
            if (initializationStarted) return
            initializationStarted = true
        }

        // Use contextual ads until an explicit consent flow is added.
        UnityAds.nonBehavioral = true
        val configuration = InitializationConfiguration.Builder(GAME_ID)
            .withTestMode(BuildConfig.DEBUG)
            .build()

        UnityAds.initialize(configuration, InitializationListener { error ->
            if (error != null) {
                Log.e("AXION-UnityAds", "Initialization failed: ${error.message}")
                val pending = synchronized(this) {
                    initializationStarted = false
                    pendingRewardShow.also { pendingRewardShow = null }
                }
                pending?.onUnavailable()
                return@InitializationListener
            }

            initialized = true
            Log.i("AXION-UnityAds", "Unity Ads initialized")
            loadBannerIfNeeded()
            preloadInterstitial()
            preloadRewarded()
        })
    }

    fun loadBanner(onLoaded: (View?) -> Unit) {
        val existingView = synchronized(this) {
            bannerAd?.view
        }
        if (existingView != null) {
            mainHandler.post { onLoaded(existingView) }
            return
        }

        synchronized(this) {
            pendingBannerCallbacks += onLoaded
        }
        loadBannerIfNeeded()
    }

    private fun loadBannerIfNeeded() {
        if (!initialized) {
            initialize()
            return
        }
        synchronized(this) {
            if (!initialized || isLoadingBanner || bannerAd != null) return
            isLoadingBanner = true
        }

        val showListener = object : BannerShowListener {
            override fun onBannerShown(bannerAd: BannerAd) = Unit
            override fun onBannerClicked(bannerAd: BannerAd) = Unit
            override fun onBannerFailedToShow(bannerAd: BannerAd, error: UnityAdsError) {
                Log.e("AXION-UnityAds", "Banner failed to show: ${error.message}")
            }
        }
        val configuration = BannerLoadConfiguration.Builder(
            BANNER_PLACEMENT_ID,
            BannerSize(320, 50)
        ).withListener(showListener).build()

        BannerAd.load(configuration, BannerLoadListener { loadedAd, error ->
            val callbacks = synchronized(this) {
                isLoadingBanner = false
                if (loadedAd != null) bannerAd = loadedAd
                pendingBannerCallbacks.toList().also { pendingBannerCallbacks.clear() }
            }
            if (error != null) {
                Log.e("AXION-UnityAds", "Banner load failed: ${error.message}")
            }
            val view = loadedAd?.view
            callbacks.forEach { callback -> mainHandler.post { callback(view) } }
        })
    }

    fun preloadInterstitial() {
        if (!initialized) {
            initialize()
            return
        }
        synchronized(this) {
            if (!initialized || interstitialAd != null || isLoadingInterstitial) return
            isLoadingInterstitial = true
        }

        InterstitialAd.load(
            LoadConfiguration.Builder(INTERSTITIAL_PLACEMENT_ID).build(),
            InterstitialLoadListener { loadedAd, error ->
                synchronized(this) {
                    isLoadingInterstitial = false
                    interstitialAd = loadedAd
                }
                if (error != null) {
                    Log.w("AXION-UnityAds", "Interstitial load failed: ${error.message}")
                }
                loadedAd?.onAdExpired = AdExpiredListener {
                    synchronized(this) {
                        if (interstitialAd === it) interstitialAd = null
                    }
                    preloadInterstitial()
                }
            }
        )
    }

    /**
     * Shows an interstitial when one is ready. Navigation continues immediately when
     * an ad is unavailable, and a cooldown prevents repeated full-screen interruptions.
     */
    fun showInterstitial(activity: Activity, onFinished: () -> Unit) {
        val now = SystemClock.elapsedRealtime()
        val ad = synchronized(this) {
            if (now - lastInterstitialShownAt < INTERSTITIAL_COOLDOWN_MS) {
                null
            } else {
                interstitialAd.also { interstitialAd = null }
            }
        }

        if (ad == null || activity.isFinishing || activity.isDestroyed) {
            preloadInterstitial()
            onFinished()
            return
        }

        lastInterstitialShownAt = now
        var continued = false
        fun continueOnce() {
            if (!continued) {
                continued = true
                onFinished()
                preloadInterstitial()
            }
        }

        ad.show(
            activity,
            ShowConfiguration.Builder().build(),
            object : InterstitialShowListener {
                override fun onStarted(unityAd: InterstitialAd) = Unit
                override fun onClicked(unityAd: InterstitialAd) = Unit
                override fun onCompleted(unityAd: InterstitialAd, state: ShowFinishState) {
                    continueOnce()
                }
                override fun onFailed(unityAd: InterstitialAd, error: UnityAdsError) {
                    Log.e("AXION-UnityAds", "Interstitial show failed: ${error.message}")
                    continueOnce()
                }
            }
        )
    }

    fun preloadRewarded() {
        if (!initialized) {
            initialize()
            return
        }
        synchronized(this) {
            if (!initialized || rewardedAd != null || isLoadingRewarded) return
            isLoadingRewarded = true
        }

        RewardedAd.load(
            LoadConfiguration.Builder(REWARDED_PLACEMENT_ID).build(),
            RewardedLoadListener { loadedAd, error ->
                val pending = synchronized(this) {
                    isLoadingRewarded = false
                    if (loadedAd != null && pendingRewardShow == null) rewardedAd = loadedAd
                    pendingRewardShow.also { pendingRewardShow = null }
                }

                if (error != null) {
                    Log.w("AXION-UnityAds", "Rewarded load failed: ${error.message}")
                }

                loadedAd?.onAdExpired = AdExpiredListener {
                    synchronized(this) {
                        if (rewardedAd === it) rewardedAd = null
                    }
                    preloadRewarded()
                }

                if (pending != null) {
                    if (loadedAd == null) {
                        pending.onUnavailable()
                    } else {
                        showLoadedRewarded(
                            pending.activity,
                            loadedAd,
                            pending.onRewardEarned,
                            pending.onUnavailable
                        )
                    }
                }
            }
        )
    }

    fun showRewarded(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        val readyAd = synchronized(this) {
            rewardedAd.also { rewardedAd = null }
        }

        if (readyAd != null) {
            showLoadedRewarded(activity, readyAd, onRewardEarned, onUnavailable)
            return
        }

        val accepted = synchronized(this) {
            if (pendingRewardShow != null) {
                false
            } else {
                pendingRewardShow = PendingRewardShow(activity, onRewardEarned, onUnavailable)
                true
            }
        }

        if (!accepted) {
            onUnavailable()
        } else {
            preloadRewarded()
        }
    }

    private fun showLoadedRewarded(
        activity: Activity,
        ad: RewardedAd,
        onRewardEarned: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            onUnavailable()
            preloadRewarded()
            return
        }

        var rewardGranted = false
        var unavailableReported = false
        fun reportUnavailableOnce() {
            if (!rewardGranted && !unavailableReported) {
                unavailableReported = true
                onUnavailable()
            }
        }

        ad.show(
            activity,
            ShowConfiguration.Builder().build(),
            object : RewardedShowListener {
                override fun onStarted(unityAd: RewardedAd) = Unit
                override fun onClicked(unityAd: RewardedAd) = Unit
                override fun onRewarded(unityAd: RewardedAd) {
                    if (!rewardGranted) {
                        rewardGranted = true
                        onRewardEarned()
                    }
                }
                override fun onCompleted(unityAd: RewardedAd, state: ShowFinishState) {
                    reportUnavailableOnce()
                    preloadRewarded()
                }
                override fun onFailed(unityAd: RewardedAd, error: UnityAdsError) {
                    Log.e("AXION-UnityAds", "Rewarded show failed: ${error.message}")
                    reportUnavailableOnce()
                    preloadRewarded()
                }
            }
        )
    }
}

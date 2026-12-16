package com.my.kizzy

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.unity3d.services.banners.BannerErrorInfo
import com.unity3d.services.banners.BannerView
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.IUnityAdsLoadListener
import com.unity3d.ads.IUnityAdsShowListener
import com.unity3d.ads.UnityAds
import com.unity3d.ads.UnityAdsLoadOptions
import com.unity3d.ads.UnityAdsShowOptions
import com.unity3d.services.banners.UnityBannerSize

/**
 * Unity Ads integration for AXION using the stable 4.18 Android API.
 * Debug builds use Unity test mode; release builds use the configured live placements.
 */
internal object UnityAdsController {
    private const val GAME_ID = "800529649"
    private const val BANNER_PLACEMENT_ID = "BP_Banner_Android"
    private const val INTERSTITIAL_PLACEMENT_ID = "BP_Interstitial_Android"
    private const val REWARDED_PLACEMENT_ID = "BP_Rewarded_Android"
    private const val INTERSTITIAL_COOLDOWN_MS = 120_000L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var initializationStarted = false
    @Volatile private var initialized = false

    private var bannerView: BannerView? = null
    private var bannerActivity: Activity? = null
    private var bannerLoading = false
    private val pendingBannerCallbacks = mutableListOf<(View?) -> Unit>()

    private var interstitialLoaded = false
    private var interstitialLoading = false
    private var lastInterstitialShownAt = 0L

    private var rewardedLoaded = false
    private var rewardedLoading = false
    private var pendingRewardShow: PendingRewardShow? = null

    private data class PendingRewardShow(
        val activity: Activity,
        val onRewardEarned: () -> Unit,
        val onUnavailable: () -> Unit
    )

    fun initialize(context: Context) {
        synchronized(this) {
            appContext = context.applicationContext
            if (initializationStarted) return
            initializationStarted = true
        }

        UnityAds.initialize(
            context.applicationContext,
            GAME_ID,
            BuildConfig.DEBUG,
            object : IUnityAdsInitializationListener {
                override fun onInitializationComplete() {
                    initialized = true
                    Log.i("AXION-UnityAds", "Unity Ads initialized")
                    preloadInterstitial()
                    preloadRewarded()
                    bannerActivity?.let { loadBannerIfNeeded(it) }
                }

                override fun onInitializationFailed(
                    error: UnityAds.UnityAdsInitializationError,
                    message: String
                ) {
                    Log.e("AXION-UnityAds", "Initialization failed: $error - $message")
                    val callbacks = synchronized(this@UnityAdsController) {
                        initializationStarted = false
                        val pending = pendingRewardShow.also { pendingRewardShow = null }
                        val banners = pendingBannerCallbacks.toList().also {
                            pendingBannerCallbacks.clear()
                        }
                        pending to banners
                    }
                    callbacks.first?.onUnavailable?.invoke()
                    callbacks.second.forEach { callback ->
                        mainHandler.post { callback(null) }
                    }
                }
            }
        )
    }

    fun loadBanner(activity: Activity, onLoaded: (View?) -> Unit) {
        if (AxionEntitlement.adFree.value != false) {
            onLoaded(null)
            return
        }
        val existing = synchronized(this) { bannerView }
        if (existing != null) {
            mainHandler.post { onLoaded(existing) }
            return
        }

        synchronized(this) {
            bannerActivity = activity
            pendingBannerCallbacks += onLoaded
        }
        if (!initialized) {
            initialize(activity.applicationContext)
            return
        }
        loadBannerIfNeeded(activity)
    }

    private fun loadBannerIfNeeded(activity: Activity) {
        synchronized(this) {
            if (!initialized || bannerLoading || bannerView != null) return
            bannerLoading = true
            bannerActivity = activity
        }

        val banner = BannerView(
            activity,
            BANNER_PLACEMENT_ID,
            UnityBannerSize(320, 50)
        )
        banner.setListener(object : BannerView.IListener {
            override fun onBannerLoaded(bannerAdView: BannerView) {
                val callbacks = synchronized(this@UnityAdsController) {
                    bannerLoading = false
                    bannerView = bannerAdView
                    pendingBannerCallbacks.toList().also { pendingBannerCallbacks.clear() }
                }
                callbacks.forEach { callback ->
                    mainHandler.post { callback(bannerAdView) }
                }
            }

            override fun onBannerShown(bannerAdView: BannerView) = Unit
            override fun onBannerClick(bannerAdView: BannerView) = Unit

            override fun onBannerFailedToLoad(
                bannerAdView: BannerView,
                errorInfo: BannerErrorInfo
            ) {
                Log.w("AXION-UnityAds", "Banner load failed: $errorInfo")
                val callbacks = synchronized(this@UnityAdsController) {
                    bannerLoading = false
                    pendingBannerCallbacks.toList().also { pendingBannerCallbacks.clear() }
                }
                callbacks.forEach { callback -> mainHandler.post { callback(null) } }
                bannerAdView.destroy()
            }

            override fun onBannerLeftApplication(bannerView: BannerView) = Unit
        })
        banner.load()
    }

    fun destroyBanner() {
        val oldBanner = synchronized(this) {
            val current = bannerView
            bannerView = null
            bannerActivity = null
            current
        }
        oldBanner?.destroy()
    }

    fun preloadInterstitial() {
        if (AxionEntitlement.adFree.value != false) return
        if (!initialized) {
            appContext?.let { initialize(it) }
            return
        }
        synchronized(this) {
            if (interstitialLoaded || interstitialLoading) return
            interstitialLoading = true
        }

        UnityAds.load(
            INTERSTITIAL_PLACEMENT_ID,
            UnityAdsLoadOptions(),
            object : IUnityAdsLoadListener {
                override fun onUnityAdsAdLoaded(placementId: String) {
                    synchronized(this@UnityAdsController) {
                        interstitialLoading = false
                        interstitialLoaded = true
                    }
                }

                override fun onUnityAdsFailedToLoad(
                    placementId: String,
                    error: UnityAds.UnityAdsLoadError,
                    message: String
                ) {
                    synchronized(this@UnityAdsController) {
                        interstitialLoading = false
                        interstitialLoaded = false
                    }
                    Log.w("AXION-UnityAds", "Interstitial load failed: $error - $message")
                }
            }
        )
    }

    fun showInterstitial(activity: Activity, onFinished: () -> Unit) {
        if (AxionEntitlement.adFree.value != false) {
            onFinished()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val shouldShow = synchronized(this) {
            if (now - lastInterstitialShownAt < INTERSTITIAL_COOLDOWN_MS || !interstitialLoaded) {
                false
            } else {
                interstitialLoaded = false
                lastInterstitialShownAt = now
                true
            }
        }

        if (!shouldShow || activity.isFinishing || activity.isDestroyed) {
            preloadInterstitial()
            onFinished()
            return
        }

        var continued = false
        fun continueOnce() {
            if (!continued) {
                continued = true
                onFinished()
                preloadInterstitial()
            }
        }

        UnityAds.show(
            activity,
            INTERSTITIAL_PLACEMENT_ID,
            UnityAdsShowOptions(),
            object : IUnityAdsShowListener {
                override fun onUnityAdsShowFailure(
                    placementId: String,
                    error: UnityAds.UnityAdsShowError,
                    message: String
                ) {
                    Log.e("AXION-UnityAds", "Interstitial show failed: $error - $message")
                    continueOnce()
                }

                override fun onUnityAdsShowStart(placementId: String) = Unit
                override fun onUnityAdsShowClick(placementId: String) = Unit

                override fun onUnityAdsShowComplete(
                    placementId: String,
                    state: UnityAds.UnityAdsShowCompletionState
                ) {
                    continueOnce()
                }
            }
        )
    }

    fun preloadRewarded() {
        if (AxionEntitlement.adFree.value != false) return
        if (!initialized) {
            appContext?.let { initialize(it) }
            return
        }
        synchronized(this) {
            if (rewardedLoaded || rewardedLoading) return
            rewardedLoading = true
        }

        UnityAds.load(
            REWARDED_PLACEMENT_ID,
            UnityAdsLoadOptions(),
            object : IUnityAdsLoadListener {
                override fun onUnityAdsAdLoaded(placementId: String) {
                    val pending = synchronized(this@UnityAdsController) {
                        rewardedLoading = false
                        rewardedLoaded = true
                        pendingRewardShow.also { pendingRewardShow = null }
                    }
                    pending?.let {
                        showLoadedRewarded(
                            it.activity,
                            it.onRewardEarned,
                            it.onUnavailable
                        )
                    }
                }

                override fun onUnityAdsFailedToLoad(
                    placementId: String,
                    error: UnityAds.UnityAdsLoadError,
                    message: String
                ) {
                    val pending = synchronized(this@UnityAdsController) {
                        rewardedLoading = false
                        rewardedLoaded = false
                        pendingRewardShow.also { pendingRewardShow = null }
                    }
                    Log.w("AXION-UnityAds", "Rewarded load failed: $error - $message")
                    pending?.onUnavailable?.invoke()
                }
            }
        )
    }

    fun showRewarded(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        if (AxionEntitlement.adFree.value != false) {
            onRewardEarned()
            return
        }
        val ready = synchronized(this) {
            if (rewardedLoaded) {
                rewardedLoaded = false
                true
            } else if (pendingRewardShow == null) {
                pendingRewardShow = PendingRewardShow(activity, onRewardEarned, onUnavailable)
                false
            } else {
                null
            }
        }

        when (ready) {
            true -> showLoadedRewarded(activity, onRewardEarned, onUnavailable)
            false -> preloadRewarded()
            null -> onUnavailable()
        }
    }

    private fun showLoadedRewarded(
        activity: Activity,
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

        UnityAds.show(
            activity,
            REWARDED_PLACEMENT_ID,
            UnityAdsShowOptions(),
            object : IUnityAdsShowListener {
                override fun onUnityAdsShowFailure(
                    placementId: String,
                    error: UnityAds.UnityAdsShowError,
                    message: String
                ) {
                    Log.e("AXION-UnityAds", "Rewarded show failed: $error - $message")
                    reportUnavailableOnce()
                    preloadRewarded()
                }

                override fun onUnityAdsShowStart(placementId: String) = Unit
                override fun onUnityAdsShowClick(placementId: String) = Unit

                override fun onUnityAdsShowComplete(
                    placementId: String,
                    state: UnityAds.UnityAdsShowCompletionState
                ) {
                    if (state == UnityAds.UnityAdsShowCompletionState.COMPLETED && !rewardGranted) {
                        rewardGranted = true
                        onRewardEarned()
                    } else {
                        reportUnavailableOnce()
                    }
                    preloadRewarded()
                }
            }
        )
    }
}

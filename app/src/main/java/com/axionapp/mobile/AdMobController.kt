package com.axionapp.mobile

import android.app.Activity
import android.content.Context
import android.util.Log
import android.widget.Toast
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewarded.RewardedAd as GoogleRewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.my.kizzy.preference.Prefs
import com.unity3d.ads.AdExpiredListener
import com.unity3d.ads.InitializationConfiguration
import com.unity3d.ads.LoadConfiguration
import com.unity3d.ads.ShowConfiguration
import com.unity3d.ads.UnityAds
import com.unity3d.ads.rewarded.RewardedAd as UnityRewardedAd
import com.unity3d.ads.rewarded.RewardedShowListener
import com.unity3d.ads.ShowFinishState
import com.unity3d.ads.UnityAdsError
import com.unity3d.ads.UnityAdsExperimental

/**
 * Rewarded-ad coordinator.
 *
 * Unity Ads is attempted first. Google Mobile Ads is used only when Unity
 * cannot initialize, load, or show an ad. Rewards are granted only by the
 * provider's reward-earned callback.
 */
internal object AdMobController {
    private const val TAG = "AXION-Ads"
    private const val UNITY_GAME_ID = "800527408"
    private const val UNITY_REWARDED_AD_UNIT_ID = "BP_Rewarded_Android"

    private const val GOOGLE_LIVE_REWARDED_AD_UNIT_ID =
        "ca-app-pub-3449812173238940/1503005421"
    private const val GOOGLE_TEST_REWARDED_AD_UNIT_ID =
        "ca-app-pub-3940256099942544/5224354917"

    private data class RewardRequest(
        val activity: Activity,
        val onRewardEarned: () -> Unit,
        var rewardGranted: Boolean = false
    )

    @Volatile private var unityInitialized = false
    @Volatile private var unityInitializing = false
    @Volatile private var unityLoading = false
    @Volatile private var googleInitialized = false
    @Volatile private var googleInitializing = false
    @Volatile private var googleLoading = false

    private var appContext: Context? = null
    private var unityAd: UnityRewardedAd? = null
    private var googleAd: GoogleRewardedAd? = null
    private var activeRequest: RewardRequest? = null
    private var googleFallbackRequest: RewardRequest? = null

    private val googleRewardedAdUnitId: String
        get() = if (BuildConfig.DEBUG) GOOGLE_TEST_REWARDED_AD_UNIT_ID
        else GOOGLE_LIVE_REWARDED_AD_UNIT_ID

    fun initialize(context: Context) {
        appContext = context.applicationContext
        initializeGoogle(context.applicationContext)
        initializeUnity(context.applicationContext)
    }

    private fun initializeGoogle(context: Context) {
        synchronized(this) {
            if (googleInitialized || googleInitializing) return
            googleInitializing = true
        }
        MobileAds.initialize(context) {
            synchronized(this) {
                googleInitializing = false
                googleInitialized = true
            }
            Log.i(TAG, "Google Mobile Ads initialized")
            loadGoogleAdIfNeeded()
        }
    }

    @OptIn(UnityAdsExperimental::class)
    private fun initializeUnity(context: Context) {
        synchronized(this) {
            if (unityInitialized || unityInitializing) return
            unityInitializing = true
        }

        val configuration = InitializationConfiguration.Builder(UNITY_GAME_ID)
            .withContext(context)
            .withTestMode(BuildConfig.DEBUG)
            .build()

        UnityAds.initialize(configuration) { error ->
            synchronized(this) {
                unityInitializing = false
                unityInitialized = error == null
            }

            if (error == null) {
                Log.i(TAG, "Unity Ads initialized; testMode=${BuildConfig.DEBUG}")
                loadUnityAdIfNeeded()
            } else {
                Log.e(TAG, "Unity Ads initialization failed: ${error.message} (code=${error.code})")
                val request = synchronized(this) { activeRequest }
                if (request != null) attemptGoogle(request) else loadGoogleAdIfNeeded()
            }
        }
    }

    fun preloadRewarded(context: Context? = appContext) {
        if (context != null && appContext == null) appContext = context.applicationContext
        if (Prefs.isAdFree()) return
        loadUnityAdIfNeeded()
        loadGoogleAdIfNeeded()
    }

    fun showRewarded(activity: Activity, onRewardEarned: () -> Unit) {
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

        if (unityInitialized) {
            attemptUnity(request)
        } else if (!unityInitializing) {
            Log.w(TAG, "Unity Ads is not initialized; trying Google fallback")
            attemptGoogle(request)
        } else {
            Log.i(TAG, "Unity Ads is still initializing; Google fallback will be used if initialization fails")
        }
    }

    private fun loadUnityAdIfNeeded() {
        if (Prefs.isAdFree() || !unityInitialized) return
        synchronized(this) {
            if (unityLoading || unityAd != null) return
            unityLoading = true
        }

        val configuration = LoadConfiguration.Builder(UNITY_REWARDED_AD_UNIT_ID).build()
        UnityRewardedAd.load(configuration) { loadedAd, error ->
            val request: RewardRequest?
            synchronized(this) {
                unityLoading = false
                if (loadedAd != null) unityAd = loadedAd
                request = activeRequest
            }

            if (loadedAd != null) {
                Log.i(TAG, "Unity rewarded ad loaded")
                loadedAd.onAdExpired = AdExpiredListener {
                    synchronized(this) { if (unityAd === loadedAd) unityAd = null }
                    Log.w(TAG, "Unity rewarded ad expired; reloading")
                    loadUnityAdIfNeeded()
                }
                if (request != null) showUnityAd(request, loadedAd)
            } else {
                Log.w(TAG, "Unity rewarded ad load failed: ${error?.message} (code=${error?.code})")
                if (request != null) attemptGoogle(request)
            }
        }
    }

    private fun attemptUnity(request: RewardRequest) {
        if (!isActive(request)) return
        val cached = synchronized(this) { unityAd.also { unityAd = null } }
        if (cached != null) {
            showUnityAd(request, cached)
        } else {
            loadUnityAdIfNeeded()
        }
    }

    private fun showUnityAd(request: RewardRequest, ad: UnityRewardedAd) {
        synchronized(this) { if (unityAd === ad) unityAd = null }
        if (!isActive(request)) {
            synchronized(this) { if (unityAd == null) unityAd = ad }
            return
        }

        try {
            ad.show(
                request.activity,
                ShowConfiguration.Builder().build(),
                object : RewardedShowListener {
                    override fun onStarted(unityAd: UnityRewardedAd) {
                        Log.i(TAG, "Unity rewarded ad started")
                    }

                    override fun onClicked(unityAd: UnityRewardedAd) {
                        Log.i(TAG, "Unity rewarded ad clicked")
                    }

                    override fun onCompleted(unityAd: UnityRewardedAd, state: ShowFinishState) {
                        Log.i(TAG, "Unity rewarded ad finished: $state")
                        finishRequest(request)
                        loadUnityAdIfNeeded()
                    }

                    override fun onFailed(unityAd: UnityRewardedAd, error: UnityAdsError) {
                        Log.e(TAG, "Unity rewarded ad failed to show: ${error.message} (code=${error.code})")
                        attemptGoogle(request)
                    }

                    override fun onRewarded(unityAd: UnityRewardedAd) {
                        grantReward(request, "Unity")
                    }
                }
            )
        } catch (error: Exception) {
            Log.e(TAG, "Unity rewarded ad threw while showing", error)
            attemptGoogle(request)
        }
    }

    private fun loadGoogleAdIfNeeded() {
        val context = appContext ?: return
        if (Prefs.isAdFree()) return
        synchronized(this) {
            if (!googleInitialized || googleLoading || googleAd != null) return
            googleLoading = true
        }

        GoogleRewardedAd.load(
            context,
            googleRewardedAdUnitId,
            AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: GoogleRewardedAd) {
                    val request: RewardRequest?
                    synchronized(this@AdMobController) {
                        googleLoading = false
                        googleAd = ad
                        request = activeRequest
                    }
                    Log.i(TAG, "Google rewarded ad loaded (testMode=${BuildConfig.DEBUG})")
                    val fallbackRequest = synchronized(this@AdMobController) { googleFallbackRequest }
                    if (fallbackRequest != null && request === fallbackRequest) showGoogleAd(fallbackRequest, ad)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    val request: RewardRequest?
                    synchronized(this@AdMobController) {
                        googleLoading = false
                        googleAd = null
                        request = activeRequest
                    }
                    Log.e(
                        TAG,
                        "Google rewarded ad load failed: domain=${error.domain}, code=${error.code}, message=${error.message}, response=${error.responseInfo}"
                    )
                    val fallbackRequest = synchronized(this@AdMobController) { googleFallbackRequest }
                    if (fallbackRequest != null && request === fallbackRequest) showNoAdMessage(fallbackRequest)
                }
            }
        )
    }

    private fun attemptGoogle(request: RewardRequest) {
        if (!isActive(request)) return
        synchronized(this) { googleFallbackRequest = request }
        val cached = synchronized(this) { googleAd.also { googleAd = null } }
        if (cached != null) {
            showGoogleAd(request, cached)
            return
        }

        if (!googleInitialized) {
            initializeGoogle(appContext ?: request.activity.applicationContext)
            Log.i(TAG, "Waiting for Google Mobile Ads initialization before fallback load")
            return
        }

        loadGoogleForRequest(request)
    }

    private fun loadGoogleForRequest(request: RewardRequest) {
        if (!isActive(request)) return
        synchronized(this) {
            if (googleLoading) return
            googleLoading = true
        }

        GoogleRewardedAd.load(
            request.activity,
            googleRewardedAdUnitId,
            AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: GoogleRewardedAd) {
                    synchronized(this@AdMobController) { googleLoading = false }
                    Log.i(TAG, "Google fallback rewarded ad loaded")
                    showGoogleAd(request, ad)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    synchronized(this@AdMobController) { googleLoading = false }
                    Log.e(
                        TAG,
                        "Google fallback load failed: domain=${error.domain}, code=${error.code}, message=${error.message}, response=${error.responseInfo}"
                    )
                    showNoAdMessage(request)
                }
            }
        )
    }

    private fun showGoogleAd(request: RewardRequest, ad: GoogleRewardedAd) {
        synchronized(this) { if (googleAd === ad) googleAd = null }
        if (!isActive(request)) return
        try {
            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() {
                    Log.i(TAG, "Google rewarded ad dismissed")
                    finishRequest(request)
                    loadGoogleAdIfNeeded()
                    loadUnityAdIfNeeded()
                }

                override fun onAdFailedToShowFullScreenContent(error: AdError) {
                    Log.e(TAG, "Google rewarded ad failed to show: domain=${error.domain}, code=${error.code}, message=${error.message}")
                    showNoAdMessage(request)
                }
            }
            ad.show(request.activity) {
                grantReward(request, "Google")
            }
        } catch (error: Exception) {
            Log.e(TAG, "Google rewarded ad threw while showing", error)
            showNoAdMessage(request)
        }
    }

    private fun grantReward(request: RewardRequest, provider: String) {
        val shouldGrant = synchronized(this) {
            if (activeRequest !== request || request.rewardGranted) false
            else {
                request.rewardGranted = true
                true
            }
        }
        if (shouldGrant) {
            Log.i(TAG, "$provider rewarded ad reward earned")
            request.activity.runOnUiThread { request.onRewardEarned() }
        }
    }

    private fun showNoAdMessage(request: RewardRequest) {
        val shouldFinish = synchronized(this) {
            if (activeRequest !== request) false
            else {
                activeRequest = null
                if (googleFallbackRequest === request) googleFallbackRequest = null
                true
            }
        }
        if (shouldFinish && !request.activity.isFinishing) {
            request.activity.runOnUiThread {
                Toast.makeText(
                    request.activity,
                    "No rewarded ad is available right now. Please try again later.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun finishRequest(request: RewardRequest) {
        synchronized(this) {
            if (activeRequest === request) activeRequest = null
            if (googleFallbackRequest === request) googleFallbackRequest = null
        }
    }

    private fun isActive(request: RewardRequest): Boolean =
        synchronized(this) { activeRequest === request }
}

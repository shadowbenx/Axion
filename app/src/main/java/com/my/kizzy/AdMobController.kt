package com.my.kizzy

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback

/**
 * Centralized AdMob setup.
 *
 * Debug builds use Google's official test ad units. Release builds use the
 * publisher's supplied production ad units.
 */
internal object AdMobController {
    private const val FIRST_INTERSTITIAL_DELAY_MS = 5 * 60 * 1000L
    private const val REPEAT_INTERSTITIAL_DELAY_MS = 10 * 60 * 1000L

    internal val bannerAdUnitId: String
        get() = if (BuildConfig.DEBUG) {
            "ca-app-pub-3940256099942544/9214589741"
        } else {
            "ca-app-pub-3449812173238940/7536424136"
        }

    private val interstitialAdUnitId: String
        get() = if (BuildConfig.DEBUG) {
            "ca-app-pub-3940256099942544/1033173712"
        } else {
            "ca-app-pub-3449812173238940/5008664841"
        }

    private var interstitialAd: InterstitialAd? = null
    private var activeTimeBeforeResume = 0L
    private var resumedAtElapsedRealtime = 0L
    private var nextInterstitialEligibleAt = FIRST_INTERSTITIAL_DELAY_MS
    private var isLoadingInterstitial = false

    @Synchronized
    fun onAppResumed() {
        if (resumedAtElapsedRealtime == 0L) {
            resumedAtElapsedRealtime = SystemClock.elapsedRealtime()
        }
    }

    @Synchronized
    fun onAppPaused() {
        if (resumedAtElapsedRealtime != 0L) {
            activeTimeBeforeResume +=
                SystemClock.elapsedRealtime() - resumedAtElapsedRealtime
            resumedAtElapsedRealtime = 0L
        }
    }

    @Synchronized
    private fun activeTimeMs(): Long {
        val currentSession = if (resumedAtElapsedRealtime == 0L) {
            0L
        } else {
            SystemClock.elapsedRealtime() - resumedAtElapsedRealtime
        }
        return activeTimeBeforeResume + currentSession
    }

    fun loadInterstitial(context: Context) {
        synchronized(this) {
            if (isLoadingInterstitial || interstitialAd != null) return
            isLoadingInterstitial = true
        }

        InterstitialAd.load(
            context.applicationContext,
            interstitialAdUnitId,
            AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    synchronized(this@AdMobController) {
                        interstitialAd = ad
                        isLoadingInterstitial = false
                    }
                    ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                        override fun onAdDismissedFullScreenContent() {
                            synchronized(this@AdMobController) {
                                interstitialAd = null
                                nextInterstitialEligibleAt =
                                    activeTimeMs() + REPEAT_INTERSTITIAL_DELAY_MS
                            }
                            loadInterstitial(context.applicationContext)
                        }

                        override fun onAdFailedToShowFullScreenContent(error: com.google.android.gms.ads.AdError) {
                            synchronized(this@AdMobController) {
                                interstitialAd = null
                            }
                            loadInterstitial(context.applicationContext)
                        }
                    }
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    synchronized(this@AdMobController) {
                        isLoadingInterstitial = false
                        interstitialAd = null
                    }
                }
            }
        )
    }

    /**
     * Called only after a real navigation destination change (not on app launch).
     * If the timer is due but an ad is still loading, it waits for a later
     * navigation transition instead of interrupting the current screen.
     */
    fun showIfEligible(activity: Activity) {
        val adToShow = synchronized(this) {
            if (activeTimeMs() < nextInterstitialEligibleAt) return
            val ready = interstitialAd
            if (ready != null) interstitialAd = null
            ready
        }
        if (adToShow == null) {
            loadInterstitial(activity.applicationContext)
            return
        }
        adToShow.show(activity)
    }
}

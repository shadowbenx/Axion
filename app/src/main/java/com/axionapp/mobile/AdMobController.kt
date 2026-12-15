package com.axionapp.mobile

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.my.kizzy.preference.Prefs

internal object AdMobController {
    const val BANNER_AD_UNIT_ID = "ca-app-pub-3449812173238940/7536424136"
    private const val REWARDED_AD_UNIT_ID = "ca-app-pub-3449812173238940/4622324482"

    @Volatile private var rewardedAd: RewardedAd? = null
    @Volatile private var loadingRewarded = false
    @Volatile private var initialized = false
    private var appContext: Context? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        if (initialized) return
        MobileAds.initialize(context.applicationContext) {
            initialized = true
            preloadRewarded(context.applicationContext)
        }
    }

    fun preloadRewarded(context: Context? = appContext) {
        val app = context?.applicationContext ?: return
        if (Prefs.isAdFree()) return
        synchronized(this) {
            if (!initialized || loadingRewarded || rewardedAd != null) return
            loadingRewarded = true
        }
        RewardedAd.load(
            app,
            REWARDED_AD_UNIT_ID,
            AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    synchronized(this@AdMobController) {
                        loadingRewarded = false
                        rewardedAd = ad
                    }
                    Log.i("AXION-AdMob", "Rewarded ad loaded")
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    synchronized(this@AdMobController) {
                        loadingRewarded = false
                        rewardedAd = null
                    }
                    Log.w("AXION-AdMob", "Rewarded ad unavailable: $error")
                }
            }
        )
    }

    fun showRewarded(activity: Activity, onRewardEarned: () -> Unit, onUnavailable: () -> Unit) {
        if (Prefs.isAdFree()) {
            onRewardEarned()
            return
        }
        val ad = synchronized(this) { rewardedAd.also { rewardedAd = null } }
        if (ad == null) {
            onUnavailable()
            preloadRewarded(activity.applicationContext)
            return
        }
        var rewardEarned = false
        var unavailableReported = false
        fun reportUnavailableOnce() {
            if (!rewardEarned && !unavailableReported) {
                unavailableReported = true
                onUnavailable()
            }
        }
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                reportUnavailableOnce()
                preloadRewarded(activity.applicationContext)
            }
            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                Log.e("AXION-AdMob", "Rewarded ad failed to show: $error")
                reportUnavailableOnce()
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

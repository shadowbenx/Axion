package com.my.kizzy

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

    private const val LIVE_BANNER_AD_UNIT_ID = "ca-app-pub-3449812173238940/7536424136"
    private const val LIVE_REWARDED_AD_UNIT_ID = "ca-app-pub-3449812173238940/4622324482"

    val bannerAdUnitId: String
        get() = if (BuildConfig.DEBUG) TEST_BANNER_AD_UNIT_ID else LIVE_BANNER_AD_UNIT_ID

    private val rewardedAdUnitId: String
        get() = if (BuildConfig.DEBUG) TEST_REWARDED_AD_UNIT_ID else LIVE_REWARDED_AD_UNIT_ID

    private var rewardedAd: RewardedAd? = null
    private var isLoadingRewarded = false
    private var pendingShow: ((RewardedAd?) -> Unit)? = null

    fun preloadRewarded(context: Context) {
        val shouldLoad = synchronized(this) {
            if (rewardedAd != null || isLoadingRewarded) {
                false
            } else {
                isLoadingRewarded = true
                true
            }
        }
        if (shouldLoad) loadRewarded(context.applicationContext)
    }

    fun showRewarded(
        activity: Activity,
        onRewardEarned: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        val decision = synchronized(this) {
            val readyAd = rewardedAd
            if (readyAd != null) {
                rewardedAd = null
                Triple(readyAd, false, false)
            } else if (pendingShow != null) {
                Triple(null, false, false)
            } else {
                pendingShow = { loadedAd ->
                    if (loadedAd == null) {
                        onUnavailable()
                    } else {
                        showLoadedRewarded(activity, loadedAd, onRewardEarned, onUnavailable)
                    }
                }
                val shouldLoad = !isLoadingRewarded
                if (shouldLoad) isLoadingRewarded = true
                Triple(null, true, shouldLoad)
            }
        }

        val (readyAd, requestQueued, shouldLoad) = decision
        if (readyAd != null) {
            showLoadedRewarded(activity, readyAd, onRewardEarned, onUnavailable)
        } else if (!requestQueued) {
            onUnavailable()
        } else if (shouldLoad) {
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
                    val waitingRequest = synchronized(this@AdMobController) {
                        isLoadingRewarded = false
                        val waiting = pendingShow
                        if (waiting == null) rewardedAd = ad
                        pendingShow = null
                        waiting
                    }
                    waitingRequest?.invoke(ad)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    val waitingRequest = synchronized(this@AdMobController) {
                        isLoadingRewarded = false
                        pendingShow.also { pendingShow = null }
                    }
                    waitingRequest?.invoke(null)
                }
            }
        )
    }

    private fun showLoadedRewarded(
        activity: Activity,
        ad: RewardedAd,
        onRewardEarned: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            onUnavailable()
            preloadRewarded(activity.applicationContext)
            return
        }

        var rewardEarned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                if (!rewardEarned) onUnavailable()
                preloadRewarded(activity.applicationContext)
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                onUnavailable()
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

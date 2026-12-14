package com.my.kizzy.feature_rpc_base

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.my.kizzy.feature_rpc_base.services.AppDetectionService
import com.my.kizzy.feature_rpc_base.services.CustomRpcService
import com.my.kizzy.feature_rpc_base.services.ExperimentalRpc
import com.my.kizzy.feature_rpc_base.services.MediaRpcService

/** Features that need a rewarded ad each time the user turns them on. */
enum class RewardedFeature(val label: String) {
    APP_DETECTION("App Detection"),
    MEDIA_RPC("Media RPC"),
    CUSTOM_RPC("Custom RPC")
}

/**
 * Every place in the UI that turns on a rewarded feature goes through here.
 * The app shows the confirmation dialog and the ad for the pending request.
 */
object RewardGate {
    const val EXTRA_FEATURE = "com.axion.app.extra.ENABLE_FEATURE"

    data class Request(val feature: RewardedFeature, val onGranted: () -> Unit)

    var pending by mutableStateOf<Request?>(null)
        private set

    fun request(feature: RewardedFeature, onGranted: () -> Unit) {
        if (pending == null) pending = Request(feature, onGranted)
    }

    fun clear() {
        pending = null
    }

    /** For widgets, the tile and shortcuts, which cannot show an ad themselves. */
    fun openAppIntent(context: Context, feature: RewardedFeature): Intent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent()
        return intent
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_FEATURE, feature.name)
    }

    /** Handles a request that arrived from outside the app. */
    fun handleIntent(context: Context, intent: Intent?) {
        val name = intent?.getStringExtra(EXTRA_FEATURE) ?: return
        intent.removeExtra(EXTRA_FEATURE)
        val feature = RewardedFeature.values().firstOrNull { it.name == name } ?: return
        val service = when (feature) {
            RewardedFeature.APP_DETECTION -> AppDetectionService::class.java
            RewardedFeature.MEDIA_RPC -> MediaRpcService::class.java
            RewardedFeature.CUSTOM_RPC -> return
        }
        AppUtils.init(context)
        val running = if (feature == RewardedFeature.APP_DETECTION) AppUtils.appDetectionRunning()
        else AppUtils.mediaRpcRunning()
        if (running) return
        val appContext = context.applicationContext
        request(feature) {
            listOf(
                AppDetectionService::class.java,
                MediaRpcService::class.java,
                CustomRpcService::class.java,
                ExperimentalRpc::class.java
            ).forEach { appContext.stopService(Intent(appContext, it)) }
            appContext.startService(Intent(appContext, service))
        }
    }
}

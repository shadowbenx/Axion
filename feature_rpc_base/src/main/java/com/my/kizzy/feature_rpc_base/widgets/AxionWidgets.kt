package com.my.kizzy.feature_rpc_base.widgets

import com.my.kizzy.feature_rpc_base.RewardGate
import com.my.kizzy.feature_rpc_base.RewardedFeature
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.my.kizzy.feature_rpc_base.AppUtils
import com.my.kizzy.feature_rpc_base.R
import com.my.kizzy.feature_rpc_base.recap.UsageRecap
import com.my.kizzy.feature_rpc_base.services.AppDetectionService
import com.my.kizzy.feature_rpc_base.services.CustomRpcService
import com.my.kizzy.feature_rpc_base.services.ExperimentalRpc
import com.my.kizzy.feature_rpc_base.services.MediaRpcService

object AxionWidgets {
    const val ACTION_TOGGLE = "com.my.kizzy.action.AXION_WIDGET_TOGGLE"

    private val providers: List<Class<*>> = listOf(
        StatusWidgetProvider::class.java,
        ModeWidgetProvider::class.java,
        WeekTotalWidgetProvider::class.java,
        TopAppWidgetProvider::class.java,
        TodayWidgetProvider::class.java,
    )

    fun refreshAll(context: Context) {
        val mgr = AppWidgetManager.getInstance(context)
        providers.forEach { cls ->
            val ids = mgr.getAppWidgetIds(ComponentName(context, cls))
            if (ids.isNotEmpty()) {
                val i = Intent(context, cls)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                context.sendBroadcast(i)
            }
        }
    }

    fun openAppIntent(context: Context): PendingIntent {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?: Intent()
        return PendingIntent.getActivity(
            context, 0, launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun enableAppDetectionIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 2, RewardGate.openAppIntent(context, RewardedFeature.APP_DETECTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun activeMode(context: Context): String? {
        AppUtils.init(context)
        return when {
            AppUtils.appDetectionRunning() -> "App Detection"
            AppUtils.mediaRpcRunning() -> "Media RPC"
            AppUtils.customRpcRunning() -> "Custom RPC"
            AppUtils.experimentalRpcRunning() -> "Experimental RPC"
            else -> null
        }
    }

    fun stopAll(context: Context) {
        context.stopService(Intent(context, AppDetectionService::class.java))
        context.stopService(Intent(context, MediaRpcService::class.java))
        context.stopService(Intent(context, CustomRpcService::class.java))
        context.stopService(Intent(context, ExperimentalRpc::class.java))
    }

    fun cardViews(
        context: Context,
        title: String,
        value: String,
        subtitle: String,
    ): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_card)
        v.setTextViewText(R.id.widget_title, title)
        v.setTextViewText(R.id.widget_value, value)
        v.setTextViewText(R.id.widget_subtitle, subtitle)
        v.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
        return v
    }
}

abstract class AxionWidgetBase : AppWidgetProvider() {
    abstract fun buildViews(context: Context): RemoteViews

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val views = try {
            buildViews(context)
        } catch (e: Exception) {
            AxionWidgets.cardViews(context, "AXION", "--", "Tap to open")
        }
        appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views) }
    }
}

/** 1. Start / stop toggle */
class StatusWidgetProvider : AxionWidgetBase() {

    override fun buildViews(context: Context): RemoteViews = buildFor(
        context, AxionWidgets.activeMode(context) != null
    )

    private fun buildFor(context: Context, running: Boolean): RemoteViews {
        val v = RemoteViews(context.packageName, R.layout.widget_toggle)
        v.setTextViewText(R.id.widget_title, "AXION")
        v.setTextViewText(R.id.widget_value, if (running) "Running" else "Stopped")
        v.setTextViewText(R.id.widget_button, if (running) "Turn off" else "Turn on")
        v.setOnClickPendingIntent(R.id.widget_root, AxionWidgets.openAppIntent(context))
        val toggle = Intent(context, StatusWidgetProvider::class.java).setAction(AxionWidgets.ACTION_TOGGLE)
        v.setOnClickPendingIntent(
            R.id.widget_button,
            if (running) PendingIntent.getBroadcast(
                context, 1, toggle,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            ) else AxionWidgets.enableAppDetectionIntent(context)
        )
        return v
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AxionWidgets.ACTION_TOGGLE) {
            super.onReceive(context, intent)
            return
        }
        val wasRunning = AxionWidgets.activeMode(context) != null
        if (wasRunning) {
            AxionWidgets.stopAll(context)
        } else {
            // Turning on needs a rewarded ad, which only the app can show.
            try {
                AxionWidgets.enableAppDetectionIntent(context).send()
            } catch (_: Exception) {
            }
        }
        val mgr = AppWidgetManager.getInstance(context)
        val ids = mgr.getAppWidgetIds(ComponentName(context, StatusWidgetProvider::class.java))
        val views = buildFor(context, false)
        ids.forEach { mgr.updateAppWidget(it, views) }
        AxionWidgets.refreshAll(context)
    }
}

/** 2. Which mode is active */
class ModeWidgetProvider : AxionWidgetBase() {
    override fun buildViews(context: Context): RemoteViews {
        val mode = AxionWidgets.activeMode(context)
        return AxionWidgets.cardViews(
            context,
            "CURRENT MODE",
            mode ?: "Idle",
            if (mode != null) "Sharing your activity on Discord" else "Not sharing right now"
        )
    }
}

/** 3. Weekly total */
class WeekTotalWidgetProvider : AxionWidgetBase() {
    override fun buildViews(context: Context): RemoteViews {
        if (!UsageRecap.hasUsageAccess(context)) {
            return AxionWidgets.cardViews(context, "THIS WEEK", "Grant access", "Tap to open AXION")
        }
        val r = UsageRecap.weekly(context)
        return AxionWidgets.cardViews(
            context,
            "THIS WEEK",
            UsageRecap.formatDuration(r.totalMillis),
            "Avg ${UsageRecap.formatDuration(r.dailyAverageMillis)} per day"
        )
    }
}

/** 4. Top app of the week */
class TopAppWidgetProvider : AxionWidgetBase() {
    override fun buildViews(context: Context): RemoteViews {
        if (!UsageRecap.hasUsageAccess(context)) {
            return AxionWidgets.cardViews(context, "TOP APP", "Grant access", "Tap to open AXION")
        }
        val top = UsageRecap.weekly(context).topApps.firstOrNull()
        return if (top == null) {
            AxionWidgets.cardViews(context, "TOP APP", "No data yet", "Use your phone and check back")
        } else {
            AxionWidgets.cardViews(
                context, "TOP APP THIS WEEK", top.label,
                UsageRecap.formatDuration(top.millis) + " in total"
            )
        }
    }
}

/** 5. Today's screen time */
class TodayWidgetProvider : AxionWidgetBase() {
    override fun buildViews(context: Context): RemoteViews {
        if (!UsageRecap.hasUsageAccess(context)) {
            return AxionWidgets.cardViews(context, "TODAY", "Grant access", "Tap to open AXION")
        }
        val r = UsageRecap.weekly(context)
        return AxionWidgets.cardViews(
            context,
            "TODAY",
            UsageRecap.formatDuration(r.todayMillis),
            "Screen time so far today"
        )
    }
}

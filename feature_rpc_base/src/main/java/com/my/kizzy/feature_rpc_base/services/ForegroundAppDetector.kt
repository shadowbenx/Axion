package com.my.kizzy.feature_rpc_base.services

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import android.util.Log

/**
 * AXION's foreground-app detection engine.
 *
 * This class owns Android usage-event interpretation and foreground reconciliation.
 * It does not connect to Discord or mutate RPC state; AppDetectionService consumes
 * the selected package and decides how to publish its activity.
 */
internal class ForegroundAppDetector(
    context: Context,
    excludedPackages: Set<String>,
) {
    private val appContext = context.applicationContext
    private val usageStats =
        appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val powerManager =
        appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val keyguardManager =
        appContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    private val excluded = excludedPackages.toSet()

    private var queryFrom = 0L
    private var foregroundPackage = ""
    private var explicitlyIdle = false
    private var pendingBackgroundAt = 0L
    private var lastStatsReconciliation = 0L

    /** Start with a one-time history replay so a service started mid-session can recover. */
    fun start(now: Long = System.currentTimeMillis()) {
        queryFrom = now - STARTUP_HISTORY_MS
        foregroundPackage = ""
        explicitlyIdle = false
        pendingBackgroundAt = 0L
        lastStatsReconciliation = 0L
    }

    /**
     * Returns the currently selected, enabled foreground package, or an empty
     * string when the launcher, lock screen, an excluded app, or an unselected
     * app is foreground.
     */
    fun detect(
        enabledPackages: Set<String>,
        now: Long = System.currentTimeMillis(),
    ): String {
        if (!powerManager.isInteractive || keyguardManager.isKeyguardLocked) {
            foregroundPackage = ""
            explicitlyIdle = true
            pendingBackgroundAt = 0L
            queryFrom = now
            return foregroundPackage
        }

        readUsageEvents(enabledPackages, now)

        // A pause can be an ordinary activity-to-activity transition inside the
        // same app. Give the matching resume event a short window to arrive.
        if (
            pendingBackgroundAt > 0L &&
            now - pendingBackgroundAt >= ACTIVITY_TRANSITION_GRACE_MS
        ) {
            foregroundPackage = ""
            explicitlyIdle = true
            pendingBackgroundAt = 0L
        }

        if (foregroundPackage.isNotEmpty() && foregroundPackage !in enabledPackages) {
            foregroundPackage = ""
            explicitlyIdle = true
            pendingBackgroundAt = 0L
        }

        // UsageStats is deliberately a recovery signal, not the primary detector.
        // Never let an old "last used" record override an explicit launcher/lock/
        // unrelated-app event from UsageEvents.
        if (
            foregroundPackage.isEmpty() &&
            !explicitlyIdle &&
            now - lastStatsReconciliation >= STATS_RECONCILIATION_INTERVAL_MS
        ) {
            lastStatsReconciliation = now
            reconcileFromUsageStats(enabledPackages, now)?.let {
                foregroundPackage = it
            }
        }

        return foregroundPackage
    }

    private fun readUsageEvents(enabledPackages: Set<String>, now: Long) {
        try {
            val events = usageStats.queryEvents(queryFrom, now)
            val event = UsageEvents.Event()

            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val packageName = event.packageName.orEmpty()
                val eventType = event.eventType

                when {
                    isScreenUnavailable(eventType) -> {
                        foregroundPackage = ""
                        explicitlyIdle = true
                        pendingBackgroundAt = 0L
                    }

                    isForegroundEvent(eventType) -> {
                        val isTrackable = packageName.isNotBlank() &&
                            packageName !in excluded &&
                            packageName in enabledPackages

                        foregroundPackage = if (isTrackable) packageName else ""
                        explicitlyIdle = !isTrackable
                        pendingBackgroundAt = 0L
                    }

                    isBackgroundEvent(eventType) &&
                        packageName.isNotBlank() &&
                        packageName == foregroundPackage -> {
                        pendingBackgroundAt = event.timeStamp.takeIf { it > 0L } ?: now
                    }
                }
            }
            queryFrom = now
        } catch (error: Exception) {
            // Keep the old query cursor so a temporary UsageEvents failure does
            // not silently discard events that arrive during the failed poll.
            Log.w(TAG, "Unable to read Android foreground usage events", error)
        }
    }

    private fun reconcileFromUsageStats(
        enabledPackages: Set<String>,
        now: Long,
    ): String? {
        if (enabledPackages.isEmpty()) return null

        return try {
            usageStats.queryUsageStats(
                UsageStatsManager.INTERVAL_BEST,
                now - STATS_FALLBACK_WINDOW_MS,
                now,
            )
                .asSequence()
                .filter { it.packageName in enabledPackages }
                .filter { it.packageName !in excluded }
                .filter { it.lastTimeUsed in (now - STATS_FALLBACK_WINDOW_MS)..now }
                .maxByOrNull { it.lastTimeUsed }
                ?.packageName
        } catch (error: Exception) {
            Log.w(TAG, "Unable to reconcile foreground app from UsageStats", error)
            null
        }
    }

    private fun isForegroundEvent(type: Int): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            type == UsageEvents.Event.ACTIVITY_RESUMED
        } else {
            type == UsageEvents.Event.MOVE_TO_FOREGROUND
        }

    private fun isBackgroundEvent(type: Int): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            type == UsageEvents.Event.ACTIVITY_PAUSED ||
                type == UsageEvents.Event.ACTIVITY_STOPPED
        } else {
            type == UsageEvents.Event.MOVE_TO_BACKGROUND
        }

    private fun isScreenUnavailable(type: Int): Boolean =
        type == UsageEvents.Event.SCREEN_NON_INTERACTIVE ||
            type == UsageEvents.Event.KEYGUARD_SHOWN

    private companion object {
        const val TAG = "AXION-ForegroundDetector"
        const val STARTUP_HISTORY_MS = 24 * 60 * 60 * 1_000L
        const val STATS_FALLBACK_WINDOW_MS = 8_000L
        const val STATS_RECONCILIATION_INTERVAL_MS = 1_500L
        const val ACTIVITY_TRANSITION_GRACE_MS = 700L
    }
}

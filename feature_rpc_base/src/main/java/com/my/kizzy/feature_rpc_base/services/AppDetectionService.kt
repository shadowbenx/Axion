package com.my.kizzy.feature_rpc_base.services

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.blankj.utilcode.util.AppUtils
import com.my.kizzy.data.rpc.CommonRpc
import com.my.kizzy.data.rpc.KizzyRPC
import com.my.kizzy.data.rpc.RpcImage
import com.my.kizzy.domain.repository.KizzyRepository
import com.my.kizzy.domain.model.rpc.RpcButtons
import com.my.kizzy.feature_rpc_base.Constants
import com.my.kizzy.feature_rpc_base.setLargeIcon
import com.my.kizzy.preference.Prefs
import com.my.kizzy.resources.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import javax.inject.Inject

@AndroidEntryPoint
class AppDetectionService : Service() {

    @Inject lateinit var kizzyRPC: KizzyRPC
    @Inject lateinit var kizzyRepository: KizzyRepository
    @Inject lateinit var scope: CoroutineScope
    @Inject lateinit var notificationBuilder: Notification.Builder
    @Inject lateinit var notificationManager: NotificationManager

    private lateinit var pendingIntent: PendingIntent
    private lateinit var restartPendingIntent: PendingIntent

    private var runningPackage = ""
    @Volatile private var selectedPackage = ""
    private var lastFullReconciliationAt = 0L
    private var lastFallbackCheckAt = 0L
    private var lastRpcRecoveryAt = 0L
    private var detectionJob: Job? = null
    private var presenceJob: Job? = null
    private var iconUploadJob: Job? = null
    private var notificationIconJob: Job? = null
    private var iconUploadPackage = ""

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            Constants.ACTION_STOP_SERVICE -> stopSelf()
            Constants.ACTION_RESTART_SERVICE -> {
                stopSelf()
                startService(Intent(this, AppDetectionService::class.java))
            }
            else -> handleAppDetection()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        detectionJob?.cancel()
        presenceJob?.cancel()
        iconUploadJob?.cancel()
        notificationIconJob?.cancel()
        scope.cancel()
        kizzyRPC.closeRPC()
        super.onDestroy()
    }

    private fun handleAppDetection() {
        if (detectionJob?.isActive == true) return

        val stopIntent = Intent(this, AppDetectionService::class.java).apply {
            action = Constants.ACTION_STOP_SERVICE
        }
        pendingIntent = createPendingIntent(stopIntent)

        val restartIntent = Intent(this, AppDetectionService::class.java).apply {
            action = Constants.ACTION_RESTART_SERVICE
        }
        restartPendingIntent = PendingIntent.getService(
            this, 0, restartIntent, PendingIntent.FLAG_IMMUTABLE
        )

        notificationBuilder
            .setSmallIcon(R.drawable.ic_apps)
            .addAction(R.drawable.ic_apps, getString(R.string.restart), restartPendingIntent)
            .addAction(R.drawable.ic_apps, getString(R.string.exit), pendingIntent)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            startForeground(Constants.NOTIFICATION_ID, createDefaultNotification())
        } else {
            startForeground(
                Constants.NOTIFICATION_ID,
                createDefaultNotification(),
                FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        }

        val initialNow = System.currentTimeMillis()
        // Recover the most recent foreground app when the service starts mid-session.
        // UsageEvents are read locally and are never uploaded or persisted by AXION.
        lastFullReconciliationAt = 0L
        detectionJob = scope.launch {
            try {
                val startupNow = System.currentTimeMillis()
                val primaryFound = try {
                    collectForegroundEvents(startupNow, 24 * 60 * 60 * 1_000L)
                } catch (primaryError: Exception) {
                    Log.w(
                        "AXION-AppDetection",
                        "Initial UsageEvents detection failed; trying UsageStats fallback",
                        primaryError
                    )
                    false
                }
                if (!primaryFound) {
                    try {
                        collectForegroundStats(startupNow)
                    } catch (fallbackError: Exception) {
                        Log.w(
                            "AXION-AppDetection",
                            "Initial UsageStats fallback failed",
                            fallbackError
                        )
                    }
                }
                lastFullReconciliationAt = startupNow
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w("AXION-AppDetection", "Initial foreground reconciliation failed", exception)
            }

            while (isActive) {
                val now = System.currentTimeMillis()
                try {
                    // Normal pass reads recent UsageEvents with an overlap. Every five
                    // seconds, a wider replay reconciles events delayed by Android/OEM limits.
                    val recoveryPass = now - lastFullReconciliationAt >= 5_000L
                    val primaryFound = try {
                        collectForegroundEvents(
                            now,
                            if (recoveryPass) 30_000L else 2_000L
                        )
                    } catch (primaryError: Exception) {
                        Log.w(
                            "AXION-AppDetection",
                            "UsageEvents detection failed; trying UsageStats fallback",
                            primaryError
                        )
                        false
                    }
                    if (recoveryPass) lastFullReconciliationAt = now

                    // UsageEvents is the fast primary detector. If its recent event
                    // window has no foreground event, periodically reconcile using the
                    // independent UsageStats snapshot API instead of waiting for a new event.
                    if (!primaryFound && now - lastFallbackCheckAt >= 1_500L) {
                        lastFallbackCheckAt = now
                        try {
                            collectForegroundStats(now)
                        } catch (fallbackError: Exception) {
                            Log.w(
                                "AXION-AppDetection",
                                "UsageStats fallback failed",
                                fallbackError
                            )
                        }
                    }

                    val enabledPackages = getEnabledPackages()
                    if (selectedPackage.isNotEmpty() && selectedPackage !in enabledPackages) {
                        selectedPackage = ""
                    }

                    val currentPackage = selectedPackage
                    if (currentPackage != runningPackage) {
                        val previousPackage = runningPackage
                        runningPackage = currentPackage
                        presenceJob?.cancel()

                        if (currentPackage.isEmpty()) {
                            handleDisabledPackage()
                        } else {
                            // Keep the detection loop free of network/WebSocket work. A slow
                            // Discord response must not delay the next foreground-app event.
                            presenceJob = scope.launch {
                                try {
                                    if (selectedPackage == currentPackage) {
                                        handleEnabledPackage(
                                            currentPackage,
                                            getRpcButtons(),
                                            isNewPackage = previousPackage != currentPackage
                                        )
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (exception: Exception) {
                                    Log.e("AXION-AppDetection", "Presence update failed", exception)
                                }
                            }
                        }
                        lastRpcRecoveryAt = now
                    } else if (
                        currentPackage.isNotEmpty() &&
                        !kizzyRPC.isRpcRunning() &&
                        now - lastRpcRecoveryAt >= 1_500L
                    ) {
                        presenceJob?.cancel()
                        presenceJob = scope.launch {
                            try {
                                if (selectedPackage == currentPackage) {
                                    handleEnabledPackage(
                                        currentPackage,
                                        getRpcButtons(),
                                        isNewPackage = false
                                    )
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (exception: Exception) {
                                Log.e("AXION-AppDetection", "Discord reconnect failed", exception)
                            }
                        }
                        lastRpcRecoveryAt = now
                    }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    Log.e("AXION-AppDetection", "Detection cycle failed", exception)
                }
                delay(500L)
            }
        }
    }

    private fun collectForegroundEvents(now: Long, lookbackMillis: Long): Boolean {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager

        // Always honor the requested lookback. In particular, the 30-second recovery
        // pass must not be clamped to the normal polling cursor or it cannot recover
        // events that Android delivered late while the service was busy or suspended.
        val startTime = (now - lookbackMillis).coerceAtLeast(0L)
        val events = usageStatsManager.queryEvents(startTime, now)
        val event = UsageEvents.Event()
        val enabledPackages = getEnabledPackages()

        // UsageEvents are returned in timestamp order. Replaying the complete window
        // therefore leaves selectedPackage set to the most recent foreground app in
        // that window, including during startup and recovery scans.
        var latestEventTimestamp = Long.MIN_VALUE
        var foundForegroundEvent = false

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }
            if (!isForegroundEvent) continue

            val packageName = event.packageName ?: continue
            val eventTimestamp = event.timeStamp
            if (eventTimestamp < latestEventTimestamp) continue
            latestEventTimestamp = eventTimestamp
            foundForegroundEvent = true

            // Re-evaluate every event in the window, including events seen on an
            // earlier poll. This is intentional: a wider recovery pass must be able
            // to reconstruct the latest foreground app from the complete event window.
            // A switch to an unselected app or launcher must clear the old presence.
            selectedPackage = if (
                packageName !in EXCLUDED_APPS && packageName in enabledPackages
            ) packageName else ""
        }
        return foundForegroundEvent
    }

    /**
     * Secondary foreground detector based on UsageStats snapshots.
     *
     * This uses the same Usage Access permission as UsageEvents, but a separate Android
     * query API. It is a fallback for devices/ROMs that intermittently omit or delay
     * UsageEvents. It does not require Accessibility access or notification contents.
     */
    private fun collectForegroundStats(now: Long): Boolean {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val usageStats = usageStatsManager.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY,
            (now - 60_000L).coerceAtLeast(0L),
            now
        ) ?: return false

        val latestUsage = usageStats.maxByOrNull { it.lastTimeUsed } ?: return false
        if (latestUsage.lastTimeUsed <= 0L || latestUsage.packageName.isNullOrBlank()) {
            return false
        }

        val packageName = latestUsage.packageName
        val enabledPackages = getEnabledPackages()
        val detectedPackage = packageName.takeIf {
            it !in EXCLUDED_APPS && it in enabledPackages
        } ?: ""

        if (detectedPackage != selectedPackage) {
            Log.d(
                "AXION-AppDetection",
                "UsageStats fallback changed foreground selection to: " +
                    if (detectedPackage.isEmpty()) "<none>" else detectedPackage
            )
            selectedPackage = detectedPackage
        }
        return true
    }

    private fun getEnabledPackages(): Set<String> {
        val savedPackages = Prefs[Prefs.ENABLED_APPS, "[]"]
        return try {
            Json.decodeFromString<List<String>>(savedPackages).toSet()
        } catch (exception: Exception) {
            Log.w("AXION-AppDetection", "Saved app selection could not be read", exception)
            emptySet()
        }
    }

    private fun getRpcButtons(): RpcButtons {
        val savedButtons = Prefs[Prefs.RPC_BUTTONS_DATA, "{}"]
        return try {
            Json.decodeFromString<RpcButtons>(savedButtons)
        } catch (exception: Exception) {
            Log.w("AXION-AppDetection", "Saved Discord buttons could not be read", exception)
            RpcButtons()
        }
    }

    private suspend fun handleEnabledPackage(
        packageName: String,
        rpcButtons: RpcButtons,
        isNewPackage: Boolean
    ) {
        val appName = AppUtils.getAppName(packageName)
        val activityType = Prefs[Prefs.CUSTOM_ACTIVITY_TYPE, 0]
        val activityStatus = Prefs[Prefs.CUSTOM_ACTIVITY_STATUS, "dnd"]

        // Send the activity name first. Resolving an uncached app icon uploads it to Discord,
        // so that work must never block app detection or the initial presence update.
        kizzyRPC.apply {
            if (isNewPackage) {
                setStartTimestamps(System.currentTimeMillis())
                clearButtons()
                if (Prefs[Prefs.USE_RPC_BUTTONS, false]) {
                    with(rpcButtons) {
                        setButton1(button1.takeIf { it.isNotEmpty() })
                        setButton1URL(button1Url.takeIf { it.isNotEmpty() })
                        setButton2(button2.takeIf { it.isNotEmpty() })
                        setButton2URL(button2Url.takeIf { it.isNotEmpty() })
                    }
                }
            }
            setName(appName)
            setStatus(activityStatus)
            setLargeImage(null)

            if (isRpcRunning()) {
                updateRPC(CommonRpc(name = appName, type = activityType))
            } else {
                build()
            }
        }

        val appIcon = RpcImage.ApplicationIcon(packageName, this)

        // Keep a single icon upload for the currently selected app. If it completes, the
        // cached icon is applied without delaying the activity name.
        if (iconUploadPackage != packageName || iconUploadJob?.isActive != true) {
            iconUploadJob?.cancel()
            iconUploadPackage = packageName
            iconUploadJob = scope.launch {
                try {
                    val resolvedImage = appIcon.resolveImage(kizzyRepository)
                    if (resolvedImage != null && selectedPackage == packageName) {
                        kizzyRPC.updateRPC(
                            CommonRpc(
                                name = appName,
                                type = activityType,
                                largeImage = appIcon
                            )
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    Log.w("AXION-AppDetection", "App icon upload failed", exception)
                }
            }
        }

        // Update the notification text immediately; load its local icon separately.
        notificationManager.notify(
            Constants.NOTIFICATION_ID,
            createAppNotification(packageName).build()
        )
        notificationIconJob?.cancel()
        notificationIconJob = scope.launch {
            try {
                val notification = createAppNotification(packageName)
                    .setLargeIcon(rpcImage = appIcon, context = this@AppDetectionService)
                    .build()
                if (selectedPackage == packageName) {
                    notificationManager.notify(Constants.NOTIFICATION_ID, notification)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                Log.w("AXION-AppDetection", "Notification icon load failed", exception)
            }
        }
    }

    private fun handleDisabledPackage() {
        iconUploadJob?.cancel()
        notificationIconJob?.cancel()
        iconUploadPackage = ""
        kizzyRPC.closeRPC()
        notificationManager.notify(Constants.NOTIFICATION_ID, createDefaultNotification())
    }

    private fun createAppNotification(packageName: String): Notification.Builder {
        return Notification.Builder(this, Constants.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_apps)
            .setContentTitle(getString(R.string.service_enabled))
            .setContentText(AppUtils.getAppName(packageName))
            .addAction(R.drawable.ic_apps, getString(R.string.exit), pendingIntent)
            .addAction(R.drawable.ic_apps, getString(R.string.restart), restartPendingIntent)
    }

    private fun createDefaultNotification(): Notification {
        return Notification.Builder(this, Constants.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_apps)
            .setContentTitle(getString(R.string.service_enabled))
            .addAction(R.drawable.ic_apps, getString(R.string.exit), pendingIntent)
            .addAction(R.drawable.ic_apps, getString(R.string.restart), restartPendingIntent)
            .build()
    }

    private fun createPendingIntent(stopIntent: Intent): PendingIntent {
        return PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        val EXCLUDED_APPS = listOf("com.axionapp.mobile", "com.my.kizzy", "com.discord")
    }
}

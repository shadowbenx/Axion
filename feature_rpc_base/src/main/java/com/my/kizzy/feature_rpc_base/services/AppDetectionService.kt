package com.my.kizzy.feature_rpc_base.services

import android.app.ActivityManager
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
    private var selectedPackageMissingSince = 0L
    private var lastUsageEventTimestamp = 0L
    private var lastProcessCheckAt = 0L
    private var checkedPackage = ""
    private var selectedProcessIsAlive = false
    private var lastRpcRecoveryAt = 0L
    private var detectionJob: Job? = null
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

        lastUsageEventTimestamp = System.currentTimeMillis() - 15_000L
        detectionJob = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                try {
                    collectForegroundEvents(now)
                    val enabledPackages = getEnabledPackages()

                    if (selectedPackage.isNotEmpty() && selectedPackage !in enabledPackages) {
                        selectedPackage = ""
                        selectedPackageMissingSince = 0L
                        checkedPackage = ""
                        runningPackage = ""
                        lastRpcRecoveryAt = 0L
                        handleDisabledPackage()
                    }

                    if (selectedPackage.isNotEmpty()) {
                        if (selectedPackage != checkedPackage || now - lastProcessCheckAt >= 1_000L) {
                            selectedProcessIsAlive = isPackageProcessRunning(selectedPackage)
                            checkedPackage = selectedPackage
                            lastProcessCheckAt = now
                        }

                        if (selectedProcessIsAlive) {
                            selectedPackageMissingSince = 0L
                            if (selectedPackage != runningPackage) {
                                handleEnabledPackage(selectedPackage, getRpcButtons())
                                runningPackage = selectedPackage
                                lastRpcRecoveryAt = now
                            } else if (!kizzyRPC.isRpcRunning() && now - lastRpcRecoveryAt >= 1_000L) {
                                handleEnabledPackage(selectedPackage, getRpcButtons())
                                lastRpcRecoveryAt = now
                            }
                        } else {
                            if (selectedPackageMissingSince == 0L) {
                                selectedPackageMissingSince = now
                            // Keep the selected presence while Android temporarily hides a
                            // background process from ActivityManager. Only clear it after a
                            // sustained absence, so backgrounding an app does not drop RPC.
                            } else if (now - selectedPackageMissingSince >= 30_000L) {
                                selectedPackage = ""
                                selectedPackageMissingSince = 0L
                                checkedPackage = ""
                                selectedProcessIsAlive = false
                                runningPackage = ""
                                lastRpcRecoveryAt = 0L
                                handleDisabledPackage()
                            }
                        }
                    }
                } catch (exception: Exception) {
                    Log.e("AXION-AppDetection", "Detection cycle failed", exception)
                }
                delay(300L)
            }
        }
    }

    private fun collectForegroundEvents(now: Long) {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val events = usageStatsManager.queryEvents(lastUsageEventTimestamp, now)
        val event = UsageEvents.Event()
        val enabledPackages = getEnabledPackages()

        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isForegroundEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED
            } else {
                event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND
            }

            if (isForegroundEvent) {
                val packageName = event.packageName ?: continue
                if (packageName !in EXCLUDED_APPS && packageName in enabledPackages) {
                    selectedPackage = packageName
                    selectedPackageMissingSince = 0L
                    selectedProcessIsAlive = false
                    checkedPackage = ""
                }
            }
        }
        lastUsageEventTimestamp = now
    }

    private fun isPackageProcessRunning(packageName: String): Boolean {
        val activityManager = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        return activityManager.runningAppProcesses?.any { process ->
            process.processName == packageName || process.pkgList?.contains(packageName) == true
        } == true
    }

    private fun getEnabledPackages(): List<String> {
        return Json.decodeFromString(Prefs[Prefs.ENABLED_APPS, "[]"])
    }

    private fun getRpcButtons(): RpcButtons {
        return Json.decodeFromString(Prefs[Prefs.RPC_BUTTONS_DATA, "{}"])
    }

    private suspend fun handleEnabledPackage(packageName: String, rpcButtons: RpcButtons) {
        val appName = AppUtils.getAppName(packageName)
        val activityType = Prefs[Prefs.CUSTOM_ACTIVITY_TYPE, 0]
        val activityStatus = Prefs[Prefs.CUSTOM_ACTIVITY_STATUS, "dnd"]

        // Send the activity name first. Resolving an uncached app icon uploads it to Discord,
        // so that work must never block app detection or the initial presence update.
        val isNewPackage = packageName != runningPackage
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
                    Log.w("AXION-AppDetection", "App icon upload failed for $packageName", exception)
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
                Log.w("AXION-AppDetection", "Notification icon load failed for $packageName", exception)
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
            .setContentText(packageName)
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
        val EXCLUDED_APPS = listOf("com.axion.app", "com.my.kizzy", "com.discord")
    }
}

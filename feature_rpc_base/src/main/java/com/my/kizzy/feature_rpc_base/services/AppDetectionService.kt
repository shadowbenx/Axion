package com.my.kizzy.feature_rpc_base.services

import android.app.Notification
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
import android.os.Build
import android.os.IBinder
import android.os.Process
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
    private var lastRpcRecoveryAt = 0L
    private var foregroundDetector: ForegroundAppDetector? = null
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
        foregroundDetector = null
        scope.cancel()
        kizzyRPC.closeRPC()
        // Logout removes the persisted token before stopping services. Clear each service's
        // in-memory copies only in that case; ordinary service stops must remain restartable.
        if (Prefs[Prefs.TOKEN, ""].isEmpty()) kizzyRPC.clearCredentials()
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

        if (!hasUsageAccess()) {
            Log.e("AXION-AppDetection", "Usage Access permission is not granted; stopping detection.")
            stopSelf()
            return
        }

        val detector = ForegroundAppDetector(this, EXCLUDED_APPS.toSet()).also {
            it.start()
        }
        foregroundDetector = detector

        detectionJob = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                try {
                    val enabledPackages = getEnabledPackages().toSet()
                    selectedPackage = detector.detect(enabledPackages, now)

                    if (selectedPackage.isNotEmpty()) {
                        if (selectedPackage != runningPackage) {
                            handleEnabledPackage(selectedPackage, getRpcButtons())
                            runningPackage = selectedPackage
                            lastRpcRecoveryAt = now
                        } else if (!kizzyRPC.isRpcRunning() && now - lastRpcRecoveryAt >= 5_000L) {
                            handleEnabledPackage(selectedPackage, getRpcButtons())
                            lastRpcRecoveryAt = now
                        }
                    } else if (runningPackage.isNotEmpty()) {
                        runningPackage = ""
                        lastRpcRecoveryAt = 0L
                        handleDisabledPackage()
                    }
                } catch (exception: Exception) {
                    Log.e("AXION-AppDetection", "Detection cycle failed", exception)
                }
                delay(300L)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = getSystemService(APP_OPS_SERVICE) as AppOpsManager
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    private fun getEnabledPackages(): List<String> {
        return try { Json.decodeFromString(Prefs[Prefs.ENABLED_APPS, "[]"]) } catch (_: Exception) { emptyList() }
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
        private const val STATS_FALLBACK_WINDOW_MS = 6_000L
        val EXCLUDED_APPS = listOf("com.axionapp.mobile", "com.my.kizzy", "com.discord")
    }
}

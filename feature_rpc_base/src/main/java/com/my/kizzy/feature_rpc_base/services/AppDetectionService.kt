/*
 *
 *  ******************************************************************
 *  *  * Copyright (C) 2022
 *  *  * AppDetectionService.kt is part of Kizzy
 *  *  *  and can not be copied and/or distributed without the express
 *  *  * permission of yzziK(Vaibhav)
 *  *  *****************************************************************
 *
 *
 */

@file:Suppress("DEPRECATION")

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
import com.blankj.utilcode.util.AppUtils
import com.my.kizzy.data.rpc.CommonRpc
import com.my.kizzy.data.rpc.KizzyRPC
import com.my.kizzy.data.rpc.RpcImage
import com.my.kizzy.domain.model.rpc.RpcButtons
import com.my.kizzy.feature_rpc_base.Constants
import com.my.kizzy.feature_rpc_base.setLargeIcon
import com.my.kizzy.preference.Prefs
import com.my.kizzy.resources.R
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.SortedMap
import java.util.TreeMap
import javax.inject.Inject

@AndroidEntryPoint
class AppDetectionService : Service() {

    @Inject
    lateinit var kizzyRPC: KizzyRPC

    @Inject
    lateinit var scope: CoroutineScope

    @Inject
    lateinit var notificationBuilder: Notification.Builder

    @Inject
    lateinit var notificationManager: NotificationManager

    private lateinit var pendingIntent: PendingIntent

    private lateinit var restartPendingIntent: PendingIntent

    private var runningPackage = ""
    private var foregroundPackage: String? = null
    private var lastEventQueryTime = 0L
    private var idleSince = 0L
    override fun onBind(intent: Intent): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == Constants.ACTION_STOP_SERVICE) {
            stopSelf()
        } else if (intent?.action == Constants.ACTION_RESTART_SERVICE) {
            stopSelf()
            startService(Intent(this, AppDetectionService::class.java))
        } else {
            handleAppDetection()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        scope.cancel()
        kizzyRPC.closeRPC()
        super.onDestroy()
    }

    private fun handleAppDetection() {
        val enabledPackages = getEnabledPackages()

        val stopIntent = createStopIntent()
        pendingIntent = createPendingIntent(stopIntent)

        val restartIntent = createRestartIntent()
        restartPendingIntent = PendingIntent.getService(
            this,
            0, restartIntent, PendingIntent.FLAG_IMMUTABLE
        )
        // Adding action to notification builder here to avoid having multiple Exit buttons
        // https://github.com/dead8309/Kizzy/issues/197
        notificationBuilder
            .setSmallIcon(R.drawable.ic_apps)
            .addAction(R.drawable.ic_apps, getString(R.string.restart), restartPendingIntent)
            .addAction(R.drawable.ic_apps, getString(R.string.exit), pendingIntent)


        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            startForeground(Constants.NOTIFICATION_ID, createDefaultNotification())
        } else {
            startForeground(Constants.NOTIFICATION_ID, createDefaultNotification(), FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }

        val rpcButtons = getRpcButtons()

        scope.launch {
            while (isActive) {
                val packageName = getForegroundPackage()
                if (packageName != null && packageName !in EXCLUDED_APPS) {
                    handleValidPackage(packageName, enabledPackages, rpcButtons)
                }
                delay(1000)
            }
        }
    }

    private fun getEnabledPackages(): List<String> {
        val apps = Prefs[Prefs.ENABLED_APPS, "[]"]
        return Json.decodeFromString(apps)
    }

    private fun getRpcButtons(): RpcButtons {
        val rpcButtonsString = Prefs[Prefs.RPC_BUTTONS_DATA, "{}"]
        return Json.decodeFromString(rpcButtonsString)
    }

    /** The app most recently brought to the front, read from the system's usage event log. */
    private fun getForegroundPackage(): String? {
        val usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        val now = System.currentTimeMillis()
        // Overlap the previous query, since events can be recorded slightly late.
        val begin = if (lastEventQueryTime == 0L) now - 60 * 60 * 1000L else lastEventQueryTime - 5000L
        val events = usageStatsManager.queryEvents(begin, now) ?: return foregroundPackage
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            // MOVE_TO_FOREGROUND has the same value as ACTIVITY_RESUMED and exists on API 27.
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) {
                foregroundPackage = event.packageName
            }
        }
        lastEventQueryTime = now
        return foregroundPackage
    }

    private suspend fun handleValidPackage(
        packageName: String,
        enabledPackages: List<String>,
        rpcButtons: RpcButtons,
    ) {
        if (packageName in enabledPackages && (packageName != runningPackage || !kizzyRPC.isRpcRunning())) {
            handleEnabledPackage(packageName, rpcButtons)
            // Only mark as shown if Discord is connected, so a failure is retried.
            if (kizzyRPC.isRpcRunning()) runningPackage = packageName
            idleSince = 0L
        } else if (packageName !in enabledPackages) {
            handleDisabledPackage()
            runningPackage = ""
        }
    }

    private suspend fun handleEnabledPackage(packageName: String, rpcButtons: RpcButtons) {
        val appName = AppUtils.getAppName(packageName)
        val appIcon = RpcImage.ApplicationIcon(packageName, this@AppDetectionService)
        val activityType = Prefs[Prefs.CUSTOM_ACTIVITY_TYPE, 0]
        val activityStatus = Prefs[Prefs.CUSTOM_ACTIVITY_STATUS, "dnd"]

        kizzyRPC.apply {
            setStartTimestamps(System.currentTimeMillis())
            setStatus(activityStatus)
            setLargeImage(appIcon)
            clearButtons()

            if (Prefs[Prefs.USE_RPC_BUTTONS, false]) {
                with(rpcButtons) {
                    setButton1(button1.takeIf { it.isNotEmpty() })
                    setButton1URL(button1Url.takeIf { it.isNotEmpty() })
                    setButton2(button2.takeIf { it.isNotEmpty() })
                    setButton2URL(button2Url.takeIf { it.isNotEmpty() })
                }
            }

            if (isRpcRunning()) {
                // The Gateway is already READY: send the newly detected app immediately.
                updateRPC(
                    CommonRpc(
                        name = appName,
                        type = activityType,
                        largeImage = appIcon
                    )
                )
            } else {
                // Start the Gateway and wait for Discord's READY event before sending presence.
                setName(appName)
                build()
            }
        }

        notificationManager.notify(
            Constants.NOTIFICATION_ID, notificationBuilder
                .setContentText(packageName)
                .setLargeIcon(
                    rpcImage = RpcImage.ApplicationIcon(packageName, this@AppDetectionService),
                    context = this@AppDetectionService
                )
                .build()
        )
    }

    private suspend fun handleDisabledPackage() {
        val now = System.currentTimeMillis()
        if (idleSince == 0L) {
            idleSince = now
            if (kizzyRPC.isRpcRunning()) kizzyRPC.clearActivity()
            notificationManager.notify(Constants.NOTIFICATION_ID, createDefaultNotification())
        } else if (now - idleSince > IDLE_DISCONNECT_MS && kizzyRPC.isRpcRunning()) {
            kizzyRPC.closeRPC()
        }
    }

    private fun createDefaultNotification(): Notification {
        return Notification.Builder(this, Constants.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_apps)
            .setContentTitle(getString(R.string.service_enabled))
            .addAction(R.drawable.ic_apps, getString(R.string.exit), pendingIntent)
            .addAction(R.drawable.ic_apps, getString(R.string.restart), restartPendingIntent)
            .build()
    }

    private fun createStopIntent(): Intent {
        val stopIntent = Intent(this, AppDetectionService::class.java)
        stopIntent.action = Constants.ACTION_STOP_SERVICE
        return stopIntent
    }

    private fun createRestartIntent(): Intent {
        val restartIntent = Intent(this, AppDetectionService::class.java)
        restartIntent.action = Constants.ACTION_RESTART_SERVICE
        return restartIntent
    }

    private fun createPendingIntent(stopIntent: Intent): PendingIntent {
        return PendingIntent.getService(this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        private const val IDLE_DISCONNECT_MS = 5 * 60 * 1000L
        val EXCLUDED_APPS = listOf("com.my.kizzy", "com.discord")
    }
}

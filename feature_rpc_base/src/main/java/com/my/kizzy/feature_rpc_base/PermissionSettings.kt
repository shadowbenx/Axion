package com.my.kizzy.feature_rpc_base

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/**
 * Opens Android's special Usage Access screen with a safe OEM fallback.
 * Usage access is controlled by AppOps, not a runtime permission dialog.
 */
fun Context.openUsageAccessSettings() {
    try {
        startActivity(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
            }
        )
    } catch (_: Exception) {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            // The toast below gives the user the manual route.
        }
    }
    Toast.makeText(
        this,
        "Allow AXION under Settings > Apps > Special app access > Usage access. On TECNO, also check App Management > Special app access > Usage access.",
        Toast.LENGTH_LONG
    ).show()
}

/**
 * Opens notification-listener settings. Android 13+ may require the user to
 * explicitly allow restricted settings for sideloaded applications first.
 */
fun Context.openNotificationAccessSettings() {
    try {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    } catch (_: Exception) {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            // The toast below gives the user the manual route.
        }
    }
    Toast.makeText(
        this,
        "If Android blocks access: open AXION App info > ⋮ > Allow restricted settings, then go to Settings > Special app access > Notification access and enable AXION.",
        Toast.LENGTH_LONG
    ).show()
}

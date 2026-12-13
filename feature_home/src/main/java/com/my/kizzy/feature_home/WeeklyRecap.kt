package com.my.kizzy.feature_home

import android.app.AppOpsManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.my.kizzy.ui.components.BackButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale

private data class WeeklyAppUsage(val name: String, val durationMs: Long)
private data class WeeklyUsage(val totalMs: Long, val apps: List<WeeklyAppUsage>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeeklyRecapScreen(onBackPressed: () -> Unit) {
    val context = LocalContext.current
    var hasAccess by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var recap by remember { mutableStateOf<WeeklyUsage?>(null) }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            val allowed = hasUsageStatsAccess(context)
            allowed to if (allowed) loadWeeklyUsage(context) else null
        }
        hasAccess = result.first
        recap = result.second
        isLoading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Weekly Recap") },
                navigationIcon = { BackButton { onBackPressed() } }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Text(
                    "YOUR LAST 7 DAYS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
            }
            when {
                isLoading -> item {
                    Card {
                        Text("Putting your week together…", modifier = Modifier.padding(20.dp))
                    }
                }
                !hasAccess -> item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Usage access needed", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "AXION uses your phone's built-in usage statistics to calculate your weekly screen-time recap. Your usage data stays on this device.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Button(onClick = {
                                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                            }) { Text("Open usage access settings") }
                        }
                    }
                }
                recap == null || recap!!.apps.isEmpty() -> item {
                    Card {
                        Text(
                            "No usage history is available yet. Use your phone normally and check back after some activity has been recorded.",
                            modifier = Modifier.padding(20.dp),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                else -> {
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "TOTAL SCREEN TIME",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    formatWeeklyDuration(recap!!.totalMs),
                                    style = MaterialTheme.typography.headlineLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    "${recap!!.apps.size} most-used apps shown",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                    item {
                        Text("MOST USED APPS", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    items(recap!!.apps) { app ->
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(app.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                Spacer(Modifier.padding(horizontal = 4.dp))
                                Text(formatWeeklyDuration(app.durationMs), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box(
                                modifier = Modifier.fillMaxWidth().height(7.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth((app.durationMs.toFloat() / recap!!.apps.first().durationMs.toFloat()).coerceIn(0f, 1f))
                                        .height(7.dp)
                                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                )
                            }
                        }
                    }
                    item {
                        Text(
                            "This recap uses Android's on-device app usage history. It doesn't read your private Discord messages or server activity.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

private fun hasUsageStatsAccess(context: Context): Boolean {
    return try {
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, appInfo.uid, appInfo.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }
}

private fun loadWeeklyUsage(context: Context): WeeklyUsage {
    val now = System.currentTimeMillis()
    val calendar = Calendar.getInstance().apply {
        timeInMillis = now
        add(Calendar.DAY_OF_YEAR, -6)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val entries: List<UsageStats> = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, calendar.timeInMillis, now) ?: emptyList()
    val allTotals = entries
        .filter { it.totalTimeInForeground > 0L && it.packageName != context.packageName }
        .groupBy { it.packageName }
        .mapValues { (_, values) -> values.sumOf { it.totalTimeInForeground } }
        .toList()
        .sortedByDescending { it.second }
    val totals = allTotals.take(8)

    val apps = totals.mapNotNull { (packageName, duration) ->
        try {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            WeeklyAppUsage(context.packageManager.getApplicationLabel(info).toString(), duration)
        } catch (_: Exception) { null }
    }
    return WeeklyUsage(totalMs = allTotals.sumOf { it.second }, apps = apps)
}

private fun formatWeeklyDuration(durationMs: Long): String {
    val minutes = durationMs / 60_000L
    val hours = minutes / 60L
    val remainingMinutes = minutes % 60L
    return if (hours > 0L) String.format(Locale.getDefault(), "%dh %02dm", hours, remainingMinutes)
    else String.format(Locale.getDefault(), "%dm", remainingMinutes)
}

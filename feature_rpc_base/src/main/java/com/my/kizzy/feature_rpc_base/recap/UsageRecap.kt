package com.my.kizzy.feature_rpc_base.recap

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class AppUsage(val packageName: String, val label: String, val millis: Long)
data class DayUsage(val dayLabel: String, val millis: Long)

data class WeeklyRecap(
    val totalMillis: Long,
    val days: List<DayUsage>,
    val topApps: List<AppUsage>,
) {
    val dailyAverageMillis: Long get() = if (days.isEmpty()) 0L else totalMillis / days.size
    val todayMillis: Long get() = days.lastOrNull()?.millis ?: 0L
}

object UsageRecap {

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        return try {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    private fun startOfDay(daysAgo: Int): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_YEAR, -daysAgo)
        return c.timeInMillis
    }

    /** Last 7 days (oldest first, today last). Needs usage access. */
    fun weekly(context: Context): WeeklyRecap = forDays(context, 7)

    /** A daily or weekly recap. Apps below 30 minutes are intentionally hidden. */
    fun forDays(context: Context, dayCount: Int): WeeklyRecap {
        val safeDayCount = dayCount.coerceIn(1, 7)
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        val dayFormat = SimpleDateFormat("EEE", Locale.getDefault())
        val perApp = HashMap<String, Long>()
        val launchable = HashMap<String, Boolean>()
        val days = ArrayList<DayUsage>()

        for (daysAgo in (safeDayCount - 1) downTo 0) {
            val start = startOfDay(daysAgo)
            val end = if (daysAgo == 0) now else startOfDay(daysAgo - 1)
            var dayTotal = 0L
            val stats = try {
                usm.queryAndAggregateUsageStats(start, end)
            } catch (e: Exception) {
                emptyMap()
            }
            for ((pkg, s) in stats) {
                val t = s.totalTimeInForeground
                if (t <= 0L || pkg == context.packageName) continue
                val ok = launchable.getOrPut(pkg) {
                    try {
                        pm.getLaunchIntentForPackage(pkg) != null
                    } catch (e: Exception) {
                        false
                    }
                }
                if (!ok) continue
                dayTotal += t
                perApp[pkg] = (perApp[pkg] ?: 0L) + t
            }
            days.add(DayUsage(if (daysAgo == 0) "Today" else dayFormat.format(start), dayTotal))
        }

        val top = perApp.entries
            .filter { it.value >= 30L * 60L * 1000L }
            .sortedByDescending { it.value }
            .map { AppUsage(it.key, labelOf(context, it.key), it.value) }

        return WeeklyRecap(
            totalMillis = days.sumOf { it.millis },
            days = days,
            topApps = top,
        )
    }

    private fun labelOf(context: Context, pkg: String): String {
        return try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) {
            pkg
        }
    }

    fun formatDuration(millis: Long): String {
        val totalMinutes = millis / 60_000L
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun shareText(recap: WeeklyRecap): String {
        val sb = StringBuilder()
        sb.append(if (recap.days.size == 1) "My AXION daily recap\n" else "My AXION weekly recap\n")
        sb.append(if (recap.days.size == 1) "Today's screen time: " else "Total screen time: ").append(formatDuration(recap.totalMillis)).append('\n')
        sb.append("Daily average: ").append(formatDuration(recap.dailyAverageMillis)).append('\n')
        if (recap.topApps.isNotEmpty()) {
            sb.append("\nTop apps:\n")
            recap.topApps.forEachIndexed { i, a ->
                sb.append("${i + 1}. ${a.label} - ${formatDuration(a.millis)}\n")
            }
        }
        sb.append("\nMade with AXION: https://github.com/shadowbenx/Axion")
        return sb.toString()
    }
}

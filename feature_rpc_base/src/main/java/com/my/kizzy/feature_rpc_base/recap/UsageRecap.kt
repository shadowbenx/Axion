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
    fun weekly(context: Context): WeeklyRecap {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val pm = context.packageManager
        val now = System.currentTimeMillis()
        val dayFormat = SimpleDateFormat("EEE", Locale.getDefault())
        val perApp = LinkedHashMap<String, Long>()
        val launchable = HashMap<String, Boolean>()

        // Seed every user-launchable installed app so the recap can show apps with
        // zero recorded use as well as apps that were actively used this week.
        try {
            pm.getInstalledApplications(0).forEach { info ->
                val pkg = info.packageName
                if (pkg != context.packageName) {
                    val canLaunch = try {
                        pm.getLaunchIntentForPackage(pkg) != null
                    } catch (_: Exception) {
                        false
                    }
                    if (canLaunch) {
                        launchable[pkg] = true
                        perApp[pkg] = 0L
                    }
                }
            }
        } catch (_: Exception) {
            // Usage records below still populate the recap if package enumeration is restricted.
        }
        val days = ArrayList<DayUsage>()

        for (daysAgo in 6 downTo 0) {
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
            days.add(DayUsage(dayFormat.format(start), dayTotal))
        }

        val top = perApp.entries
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
        sb.append("My AXION weekly recap\n")
        sb.append("Total screen time: ").append(formatDuration(recap.totalMillis)).append('\n')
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

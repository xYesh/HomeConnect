package com.healthconnect.export.repository

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import com.healthconnect.export.data.AppUsage
import com.healthconnect.export.data.DailyHealthRecord
import com.healthconnect.export.data.UsageData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Reads the day's screen time (per-app foreground minutes + unlock count) from
 * Android's usage stats and adds it to the daily records as the `usage` section.
 *
 * Opt-in like SMS: needs the "Usage access" special permission, granted by the
 * user on the system settings screen (`Settings.ACTION_USAGE_ACCESS_SETTINGS`)
 * — there is no runtime dialog for it. Without the grant the records are
 * returned untouched: a missing permission must never fail an export.
 */
class UsageRepository(
    private val context: Context,
) {
    /** One app's raw usage for a day, before filtering and rounding. */
    data class RawApp(
        val packageName: String,
        val label: String,
        val foregroundMillis: Long,
        val launches: Int,
    )

    /** True when the "Usage access" special permission is granted to this app. */
    fun hasAccess(): Boolean =
        try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }

    /**
     * Returns [records] with the day's `usage` attached. Without [enabled] or
     * the Usage access grant the records are returned untouched.
     */
    suspend fun attach(
        records: List<DailyHealthRecord>,
        startDate: LocalDate,
        endDate: LocalDate,
        enabled: Boolean,
    ): List<DailyHealthRecord> {
        if (!enabled || !hasAccess()) return records
        val byDay = runCatching { readUsage(startDate, endDate) }.getOrDefault(emptyMap())
        if (byDay.isEmpty()) return records
        return records.map { record ->
            val usage = byDay[LocalDate.parse(record.date)]
            if (usage == null) record else record.copy(usage = usage)
        }
    }

    /** Per-day usage for [startDate]..[endDate] (inclusive). Days with no usage are absent. */
    suspend fun readUsage(
        startDate: LocalDate,
        endDate: LocalDate,
    ): Map<LocalDate, UsageData> =
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val excluded = excludedPackages()
            val byDay = mutableMapOf<LocalDate, UsageData>()
            var day = startDate
            while (!day.isAfter(endDate)) {
                val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                readDay(from, to, excluded)?.let { byDay[day] = it }
                day = day.plusDays(1)
            }
            byDay
        }

    private fun readDay(
        from: Long,
        to: Long,
        excluded: Set<String>,
    ): UsageData? {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return null
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from, to) ?: return null
        val (unlocks, opens) = readEvents(usm, from, to)
        val raw =
            stats.mapNotNull { stat ->
                val pkg = stat.packageName ?: return@mapNotNull null
                if (stat.totalTimeInForeground <= 0L) return@mapNotNull null
                RawApp(
                    packageName = pkg,
                    label = appLabel(pkg),
                    foregroundMillis = stat.totalTimeInForeground,
                    launches = opens[pkg] ?: 0,
                )
            }
        return buildUsage(raw, unlocks, excluded)
    }

    /**
     * Reads the window's usage events once: keyguard dismissals (unlocks) and
     * per-package app opens. An open is the first `ACTIVITY_RESUMED` of a
     * foreground stretch (the previous foreground app was a different one, or
     * the screen had gone off) — in-app activity changes and the notification
     * shade (`com.android.systemui`) do not count. UsageStats itself no longer
     * exposes an app launch counter.
     */
    private fun readEvents(
        usm: UsageStatsManager,
        from: Long,
        to: Long,
    ): Pair<Int, Map<String, Int>> {
        val events = usm.queryEvents(from, to) ?: return 0 to emptyMap()
        val event = UsageEvents.Event()
        var unlocks = 0
        val opens = mutableMapOf<String, Int>()
        var foreground: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.KEYGUARD_HIDDEN -> unlocks++
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> foreground = null
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    val pkg = event.packageName
                    if (!pkg.isNullOrBlank() && pkg != "com.android.systemui") {
                        if (foreground != pkg) opens[pkg] = (opens[pkg] ?: 0) + 1
                        foreground = pkg
                    }
                }
            }
        }
        return unlocks to opens
    }

    private fun appLabel(packageName: String): String =
        try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (_: Exception) {
            packageName
        }

    /** The launcher, System UI and this app itself are noise in a screen-time list. */
    private fun excludedPackages(): Set<String> {
        val out = mutableSetOf(context.packageName.orEmpty(), "android", "com.android.systemui")
        try {
            val pm = context.packageManager
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            pm.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName?.let { out.add(it) }
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(home, 0).forEach { out.add(it.activityInfo.packageName) }
        } catch (_: Exception) {
            // Launcher lookup is best-effort noise filtering only.
        }
        return out.filter { it.isNotBlank() }.toSet()
    }

    companion object {
        private const val MIN_FOREGROUND_MILLIS = 60_000L

        /**
         * Pure aggregation: [raw] apps for one day → the serializable [UsageData].
         *
         * Drops [excluded] packages, merges duplicate package rows, drops apps
         * under a minute of foreground time, rounds milliseconds to minutes and
         * sorts by minutes descending (name as tiebreak), summing the total.
         * Returns null when nothing is left and there are no unlocks.
         */
        fun buildUsage(
            raw: List<RawApp>,
            unlocks: Int,
            excluded: Set<String> = emptySet(),
        ): UsageData? {
            val merged = linkedMapOf<String, Triple<String, Long, Int>>()
            for (entry in raw) {
                if (entry.packageName.isBlank() || entry.packageName in excluded) continue
                val prev = merged[entry.packageName]
                merged[entry.packageName] =
                    Triple(
                        prev?.first ?: entry.label,
                        (prev?.second ?: 0L) + entry.foregroundMillis,
                        (prev?.third ?: 0) + entry.launches,
                    )
            }
            val apps =
                merged
                    .filterValues { it.second >= MIN_FOREGROUND_MILLIS }
                    .map { (pkg, v) ->
                        AppUsage(
                            packageName = pkg,
                            app = v.first,
                            minutes = (v.second / 60_000.0).roundToInt(),
                            launches = v.third,
                        )
                    }
                    .sortedWith(compareByDescending<AppUsage> { it.minutes }.thenBy { it.app })
            if (apps.isEmpty() && unlocks <= 0) return null
            return UsageData(totalMinutes = apps.sumOf { it.minutes }, unlocks = unlocks, apps = apps)
        }
    }
}

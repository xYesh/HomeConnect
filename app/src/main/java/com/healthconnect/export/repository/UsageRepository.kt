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
import java.lang.reflect.Method
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Reads the day's screen time (per-app foreground minutes, app opens and
 * unlock count) from Android's usage events and adds it to the daily records
 * as the `usage` section.
 *
 * Minutes come from `ACTIVITY_RESUMED` → `ACTIVITY_PAUSED` durations clipped to
 * the local day — not from `queryUsageStats(INTERVAL_DAILY)`, whose buckets do
 * not line up with the calendar day (today read 216 min against a true 23 min).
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

    /** One usage event reduced to what the day aggregation needs. */
    data class EventPoint(
        val type: Int,
        val packageName: String?,
        val timeStamp: Long,
        val className: String? = null,
    )

    /** Result of folding a day's usage events. */
    data class DayEvents(
        val unlocks: Int = 0,
        val opens: Map<String, Int> = emptyMap(),
        val foregroundMillis: Map<String, Long> = emptyMap(),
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
        val day = aggregateEvents(readEventPoints(usm, from, to), from, to)
        val raw =
            day.foregroundMillis.mapNotNull { (pkg, millis) ->
                if (millis <= 0L) null else RawApp(pkg, appLabel(pkg), millis, day.opens[pkg] ?: 0)
            }
        return buildUsage(raw, day.unlocks, excluded)
    }

    private fun readEventPoints(
        usm: UsageStatsManager,
        from: Long,
        to: Long,
    ): List<EventPoint> {
        val events = usm.queryEvents(from, to) ?: return emptyList()
        val event = UsageEvents.Event()
        val points = mutableListOf<EventPoint>()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val pkg =
                attributedPackage(
                    packageName = event.packageName,
                    className = event.className,
                    taskRootPackage = taskRootPackage(event),
                )
            points += EventPoint(event.eventType, pkg, event.timeStamp, event.className)
        }
        return points
    }

    /**
     * `getTaskRootPackageName()` is `@SystemApi` since API 29 — hidden from the SDK but callable
     * by normal apps. A missing method (or a reflection failure) just leaves web app time on the
     * browser, as before.
     */
    private fun taskRootPackage(event: UsageEvents.Event): String? =
        try {
            taskRootPackageGetter?.invoke(event) as? String
        } catch (_: ReflectiveOperationException) {
            null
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
        private const val SYSTEM_UI = "com.android.systemui"
        private const val WEBAPK_PACKAGE_PREFIX = "org.chromium.webapk."
        private const val CHROMIUM_WEBAPP_CLASS_PREFIX = "org.chromium.chrome.browser.webapps."

        private val taskRootPackageGetter: Method? by lazy {
            try {
                UsageEvents.Event::class.java.getMethod("getTaskRootPackageName")
            } catch (_: NoSuchMethodException) {
                null
            }
        }

        /**
         * The package an event's time belongs to.
         *
         * An installed PWA (WebAPK) runs inside Chrome's web app activity, so the event names
         * `com.android.chrome`; the task root is the web app's own `org.chromium.webapk.*`
         * package (also when returning through Recents), which is how Digital Wellbeing splits
         * PWAs out of Chrome. Attribute those to the web app — regular tabs and custom tabs
         * keep their own package.
         */
        internal fun attributedPackage(
            packageName: String?,
            className: String?,
            taskRootPackage: String?,
        ): String? {
            if (className == null || !className.startsWith(CHROMIUM_WEBAPP_CLASS_PREFIX)) return packageName
            return taskRootPackage?.takeIf { it.startsWith(WEBAPK_PACKAGE_PREFIX) } ?: packageName
        }

        /**
         * Pure aggregation of one day's usage events over [from]..[to] (epoch ms).
         *
         * Foreground time comes from `ACTIVITY_RESUMED` → `ACTIVITY_PAUSED` /
         * `ACTIVITY_STOPPED` pairs, clipped to the window (screen off closes the
         * open session; `KEYGUARD_HIDDEN` counts unlocks). Sessions are tracked by
         * the *resumed activity* (package + class): an in-app activity switch
         * pauses the old activity and resumes the new one without ending the
         * app's time, and the old activity's later STOPPED event must not close
         * the session — only the pause/stop of the currently resumed activity
         * does. `opens` counts entries into the foreground from another app or
         * after screen-off — re-resumes inside the same app do not count. An app
         * already in front when the window starts is credited from [from] when
         * its pause shows up, and a session still open at [to] is credited up to
         * [to]. `com.android.systemui` is ignored so the notification shade
         * neither opens an app nor ends one.
         */
        internal fun aggregateEvents(
            points: List<EventPoint>,
            from: Long,
            to: Long,
        ): DayEvents {
            var unlocks = 0
            val opens = mutableMapOf<String, Int>()
            val foreground = mutableMapOf<String, Long>()
            var current: String? = null
            var since = 0L
            var lastApp: String? = null
            var started = false
            var resumed: String? = null

            fun close(at: Long) {
                val pkg = current ?: return
                if (at > since) foreground[pkg] = (foreground[pkg] ?: 0L) + (at - since)
                current = null
                since = 0L
            }

            fun activityKey(pkg: String, className: String?): String = pkg + "|" + (className ?: "")

            fun isResumedActivity(
                pkg: String,
                className: String?,
            ): Boolean {
                val key = resumed ?: return false
                if (key == activityKey(pkg, className)) return true
                // A pause/stop without a class name: fall back to the package.
                return className.isNullOrBlank() && key.startsWith("$pkg|")
            }

            for (point in points) {
                val ts = point.timeStamp.coerceIn(from, to)
                val pkg = point.packageName
                when (point.type) {
                    UsageEvents.Event.KEYGUARD_HIDDEN -> unlocks++
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> {
                        close(ts)
                        lastApp = null
                        started = true
                        resumed = null
                    }
                    UsageEvents.Event.ACTIVITY_RESUMED ->
                        if (!pkg.isNullOrBlank() && pkg != SYSTEM_UI) {
                            started = true
                            resumed = activityKey(pkg, point.className)
                            if (lastApp != pkg) {
                                opens[pkg] = (opens[pkg] ?: 0) + 1
                                lastApp = pkg
                            }
                            if (current != pkg) {
                                close(ts)
                                current = pkg
                                since = ts
                            }
                        }
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> {
                        if (!pkg.isNullOrBlank() && pkg != SYSTEM_UI) {
                            if (isResumedActivity(pkg, point.className)) {
                                resumed = null
                                if (current == pkg) close(ts)
                            } else if (!started && point.type == UsageEvents.Event.ACTIVITY_PAUSED && ts > from) {
                                // Already in front when the window began: credit the slice inside the window.
                                foreground[pkg] = (foreground[pkg] ?: 0L) + (ts - from)
                                lastApp = pkg
                                started = true
                            }
                        }
                    }
                }
            }
            close(to)
            return DayEvents(unlocks, opens, foreground)
        }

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

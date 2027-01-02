package com.healthconnect.export.repository

import android.app.usage.UsageEvents
import android.content.Context
import com.healthconnect.export.data.AppUsage
import com.healthconnect.export.data.CsvMapper
import com.healthconnect.export.data.DailyHealthRecord
import com.healthconnect.export.data.ExportConfig
import com.healthconnect.export.data.ExportFrequency
import com.healthconnect.export.data.ExportMetadata
import com.healthconnect.export.data.HealthDataType
import com.healthconnect.export.data.UsageData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.junit.MockitoJUnitRunner
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import java.time.LocalDate

@RunWith(MockitoJUnitRunner.Silent::class)
class UsageRepositoryTest {
    @Mock
    private lateinit var context: Context

    private val metadata = ExportMetadata("1.23", "2026-01-01T23:00:00+05:30", "Asia/Kolkata", "test_device")

    private fun raw(
        pkg: String,
        label: String = pkg,
        millis: Long,
        launches: Int = 0,
    ) = UsageRepository.RawApp(pkg, label, millis, launches)

    // ── aggregateEvents (usage events → per-day minutes, opens, unlocks) ──

    private val dayStart = 1_700_000_000_000L
    private val minute = 60_000L

    private fun at(minuteOfDay: Int) = dayStart + minuteOfDay * minute

    private fun resumed(
        pkg: String,
        m: Int,
        cls: String = "Main",
    ) = UsageRepository.EventPoint(UsageEvents.Event.ACTIVITY_RESUMED, pkg, at(m), cls)

    private fun paused(
        pkg: String,
        m: Int,
        cls: String = "Main",
    ) = UsageRepository.EventPoint(UsageEvents.Event.ACTIVITY_PAUSED, pkg, at(m), cls)

    private fun stopped(
        pkg: String,
        m: Int,
        cls: String = "Main",
    ) = UsageRepository.EventPoint(UsageEvents.Event.ACTIVITY_STOPPED, pkg, at(m), cls)

    private fun screenOff(m: Int) = UsageRepository.EventPoint(UsageEvents.Event.SCREEN_NON_INTERACTIVE, null, at(m))

    private fun unlock(m: Int) = UsageRepository.EventPoint(UsageEvents.Event.KEYGUARD_HIDDEN, null, at(m))

    private fun aggregate(vararg points: UsageRepository.EventPoint) =
        UsageRepository.aggregateEvents(points.toList(), dayStart, dayStart + 1440 * minute)

    @Test
    fun `aggregateEvents sums resumed to paused time per app`() {
        val ev =
            aggregate(
                resumed("com.instagram.android", 10),
                paused("com.instagram.android", 30),
                resumed("com.android.chrome", 30),
                paused("com.android.chrome", 50),
            )
        assertEquals(20 * minute, ev.foregroundMillis["com.instagram.android"])
        assertEquals(20 * minute, ev.foregroundMillis["com.android.chrome"])
        assertEquals(mapOf("com.instagram.android" to 1, "com.android.chrome" to 1), ev.opens)
    }

    @Test
    fun `aggregateEvents does not count in-app resumes as a new open`() {
        val ev = aggregate(resumed("a", 10), paused("a", 20), resumed("a", 20), paused("a", 30))
        assertEquals(1, ev.opens["a"])
        assertEquals(20 * minute, ev.foregroundMillis["a"])
    }

    @Test
    fun `aggregateEvents counts an open per foreground change`() {
        val ev =
            aggregate(
                resumed("a", 10),
                paused("a", 20),
                resumed("b", 20),
                paused("b", 30),
                resumed("a", 30),
                paused("a", 40),
            )
        assertEquals(2, ev.opens["a"])
        assertEquals(1, ev.opens["b"])
    }

    @Test
    fun `aggregateEvents stops the session at screen off and resumes after unlock`() {
        val ev =
            aggregate(
                resumed("a", 10),
                screenOff(15),
                paused("a", 16),
                unlock(16),
                resumed("a", 17),
                paused("a", 20),
            )
        assertEquals(5 * minute + 3 * minute, ev.foregroundMillis["a"])
        assertEquals(2, ev.opens["a"])
        assertEquals(1, ev.unlocks)
    }

    @Test
    fun `aggregateEvents credits an app already open at window start`() {
        val ev = aggregate(paused("a", 5), resumed("b", 5), paused("b", 10))
        assertEquals(5 * minute, ev.foregroundMillis["a"])
        assertEquals(5 * minute, ev.foregroundMillis["b"])
        assertEquals(1, ev.opens["b"])
    }

    @Test
    fun `aggregateEvents closes an open session at window end`() {
        val ev = aggregate(resumed("a", 1430))
        assertEquals(10 * minute, ev.foregroundMillis["a"])
    }

    // ── attributedPackage (PWAs / WebAPKs) ────────────────────────────────

    @Test
    fun `attributedPackage attributes a chrome web app activity to its webapk`() {
        assertEquals(
            "org.chromium.webapk.abc_v2",
            UsageRepository.attributedPackage(
                "com.android.chrome",
                "org.chromium.chrome.browser.webapps.SameTaskWebApkActivity",
                "org.chromium.webapk.abc_v2",
            ),
        )
    }

    @Test
    fun `attributedPackage keeps chrome for regular and custom tabs`() {
        assertEquals(
            "com.android.chrome",
            UsageRepository.attributedPackage(
                "com.android.chrome",
                "org.chromium.chrome.browser.ChromeTabbedActivity",
                "org.chromium.webapk.abc_v2",
            ),
        )
        assertEquals(
            "com.android.chrome",
            UsageRepository.attributedPackage(
                "com.android.chrome",
                "org.chromium.chrome.browser.customtabs.CustomTabActivity",
                "org.chromium.webapk.abc_v2",
            ),
        )
    }

    @Test
    fun `attributedPackage falls back to the browser when the task root is not a webapk`() {
        assertEquals(
            "com.android.chrome",
            UsageRepository.attributedPackage(
                "com.android.chrome",
                "org.chromium.chrome.browser.webapps.SameTaskWebApkActivity",
                null,
            ),
        )
        assertEquals(
            "com.android.chrome",
            UsageRepository.attributedPackage(
                "com.android.chrome",
                "org.chromium.chrome.browser.webapps.SameTaskWebApkActivity",
                "com.android.chrome",
            ),
        )
    }

    @Test
    fun `attributedPackage leaves other apps alone`() {
        assertEquals(
            "com.instagram.android",
            UsageRepository.attributedPackage(
                "com.instagram.android",
                "com.instagram.android.activity.MainTabActivity",
                "org.chromium.webapk.abc_v2",
            ),
        )
        assertNull(UsageRepository.attributedPackage(null, null, null))
    }

    @Test
    fun `aggregateEvents keeps the session when an old activity stops after an in-app switch`() {
        val ev =
            aggregate(
                resumed("a", 10, "Main"),
                paused("a", 15, "Main"),
                resumed("a", 15, "Detail"),
                stopped("a", 16, "Main"),
                paused("a", 40, "Detail"),
            )
        assertEquals(30 * minute, ev.foregroundMillis["a"])
        assertEquals(1, ev.opens["a"])
    }

    @Test
    fun `aggregateEvents ignores stops of activities that are not the resumed one`() {
        val ev =
            aggregate(
                resumed("a", 10, "Main"),
                resumed("b", 20, "Main"),
                stopped("a", 25, "Main"),
                paused("b", 30, "Main"),
            )
        assertEquals(10 * minute, ev.foregroundMillis["a"])
        assertEquals(10 * minute, ev.foregroundMillis["b"])
    }

    @Test
    fun `aggregateEvents ignores system UI events`() {
        val ev =
            aggregate(
                resumed("a", 10),
                resumed("com.android.systemui", 12),
                paused("com.android.systemui", 13),
                paused("a", 20),
                resumed("com.android.systemui", 30),
                paused("com.android.systemui", 31),
                resumed("a", 32),
                paused("a", 40),
            )
        assertEquals(18 * minute, ev.foregroundMillis["a"])
        assertEquals(1, ev.opens["a"])
        assertNull(ev.opens["com.android.systemui"])
    }

    @Test
    fun `buildUsage rounds minutes, sorts by usage and sums the total`() {
        val usage =
            UsageRepository.buildUsage(
                listOf(
                    raw("com.android.chrome", "Chrome", 25 * 60_000L, launches = 5),
                    raw("com.instagram.android", "Instagram", 52 * 60_000L + 20_000L, launches = 14),
                    raw("com.google.android.youtube", "YouTube", 41 * 60_000L + 40_000L, launches = 3),
                ),
                unlocks = 87,
            )!!
        assertEquals(listOf("Instagram", "YouTube", "Chrome"), usage.apps.map { it.app })
        assertEquals(listOf(52, 42, 25), usage.apps.map { it.minutes })
        assertEquals(listOf(14, 3, 5), usage.apps.map { it.launches })
        assertEquals(119, usage.totalMinutes)
        assertEquals(87, usage.unlocks)
    }

    @Test
    fun `buildUsage merges duplicate package rows`() {
        val usage =
            UsageRepository.buildUsage(
                listOf(
                    raw("com.example.app", "App", 2 * 60_000L, launches = 1),
                    raw("com.example.app", "App", 3 * 60_000L, launches = 2),
                ),
                unlocks = 0,
            )!!
        assertEquals(1, usage.apps.size)
        assertEquals(5, usage.apps.single().minutes)
        assertEquals(3, usage.apps.single().launches)
        assertEquals(5, usage.totalMinutes)
    }

    @Test
    fun `buildUsage drops apps under a minute`() {
        val usage =
            UsageRepository.buildUsage(
                listOf(
                    raw("com.example.app", "App", 59_000L),
                    raw("com.example.other", "Other", 60_000L),
                ),
                unlocks = 0,
            )!!
        assertEquals(listOf("Other"), usage.apps.map { it.app })
    }

    @Test
    fun `buildUsage drops excluded packages`() {
        val usage =
            UsageRepository.buildUsage(
                listOf(
                    raw("com.android.systemui", "System UI", 30 * 60_000L),
                    raw("com.yesh.homeconnect", "HomeConnect", 10 * 60_000L),
                    raw("com.example.app", "App", 5 * 60_000L),
                ),
                unlocks = 2,
                excluded = setOf("com.android.systemui", "com.yesh.homeconnect"),
            )!!
        assertEquals(listOf("com.example.app"), usage.apps.map { it.packageName })
        assertEquals(5, usage.totalMinutes)
    }

    @Test
    fun `buildUsage keeps unlocks when no app qualifies`() {
        val usage = UsageRepository.buildUsage(listOf(raw("com.example.app", "App", 10_000L)), unlocks = 3)!!
        assertTrue(usage.apps.isEmpty())
        assertEquals(0, usage.totalMinutes)
        assertEquals(3, usage.unlocks)
    }

    @Test
    fun `buildUsage returns null when empty and no unlocks`() {
        assertNull(UsageRepository.buildUsage(emptyList(), unlocks = 0))
        assertNull(UsageRepository.buildUsage(listOf(raw("com.example.app", "App", 10_000L)), unlocks = 0))
    }

    @Test
    fun `usage section roundtrips through JSON`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            DailyHealthRecord(
                date = "2026-01-01",
                usage =
                    UsageData(
                        totalMinutes = 119,
                        unlocks = 87,
                        apps = listOf(AppUsage("com.instagram.android", "Instagram", 52, 14)),
                    ),
                metadata = metadata,
            )
        val encoded = json.encodeToString(record)
        assertTrue(encoded.contains("\"usage\""))
        assertTrue(encoded.contains("\"total_minutes\":119"))
        assertTrue(encoded.contains("\"apps\":["))
        val restored = json.decodeFromString<DailyHealthRecord>(encoded)
        assertEquals(record, restored)
        assertEquals("Instagram", restored.usage?.apps?.single()?.app)
    }

    @Test
    fun `a usage-only day counts as data`() {
        val record =
            DailyHealthRecord(
                date = "2026-01-01",
                usage = UsageData(totalMinutes = 12, unlocks = 1),
                metadata = metadata,
            )
        assertTrue(record.hasAnyData())
        assertFalse(DailyHealthRecord(date = "2026-01-01", metadata = metadata).hasAnyData())
    }

    @Test
    fun `attach leaves records untouched when usage export is off`() =
        runBlocking {
            val records = listOf(DailyHealthRecord(date = "2026-01-01", metadata = metadata))
            val result =
                UsageRepository(context).attach(records, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1), enabled = false)
            assertSame(records, result)
        }

    @Test
    fun `attach leaves records untouched without usage access`() =
        runBlocking {
            whenever(context.getSystemService(any())).thenReturn(null)
            val records = listOf(DailyHealthRecord(date = "2026-01-01", metadata = metadata))
            val result =
                UsageRepository(context).attach(records, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1), enabled = true)
            assertSame(records, result)
        }

    @Test
    fun `ExportConfig includeUsage defaults to false and roundtrips`() {
        val json = Json { ignoreUnknownKeys = true }
        val config =
            ExportConfig(
                enabledTypes = setOf(HealthDataType.STEPS),
                frequency = ExportFrequency.DAILY,
                includeUsage = true,
            )
        assertTrue(json.decodeFromString<ExportConfig>(json.encodeToString(config)).includeUsage)
        val minimal = json.decodeFromString<ExportConfig>("""{"enabledTypes": ["STEPS"], "frequency": "DAILY"}""")
        assertFalse(minimal.includeUsage)
    }

    @Test
    fun `CSV carries the daily screen time and unlocks`() {
        val record =
            DailyHealthRecord(
                date = "2026-01-01",
                usage = UsageData(totalMinutes = 119, unlocks = 87),
                metadata = metadata,
            )
        val header = CsvMapper.header().split(",")
        val row = CsvMapper.recordToCsv(record).split(",")
        assertEquals("119", row[header.indexOf("usage_total_minutes")])
        assertEquals("87", row[header.indexOf("usage_unlocks")])
    }
}

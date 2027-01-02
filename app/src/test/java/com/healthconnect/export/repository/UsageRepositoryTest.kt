package com.healthconnect.export.repository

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

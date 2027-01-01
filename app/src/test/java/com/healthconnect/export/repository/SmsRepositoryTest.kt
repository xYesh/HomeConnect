package com.healthconnect.export.repository

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import com.healthconnect.export.data.CsvMapper
import com.healthconnect.export.data.DailyHealthRecord
import com.healthconnect.export.data.ExportMetadata
import com.healthconnect.export.data.SmsData
import com.healthconnect.export.data.SmsMessage
import com.healthconnect.export.data.SmsOtpRules
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.junit.MockitoJUnitRunner
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import java.time.LocalDate
import java.time.ZoneId

@RunWith(MockitoJUnitRunner.Silent::class)
class SmsRepositoryTest {
    @Mock
    private lateinit var context: Context

    private val metadata = ExportMetadata("1.16", "2026-01-01T23:00:00+05:30", "Asia/Kolkata", "test_device")

    private val message =
        SmsMessage(
            time = "2026-01-01T09:15:22.000+05:30",
            sender = "VM-HDFCBK",
            body = "Rs.499 debited from A/c ...",
            type = "inbox",
        )

    @Test
    fun `typeName maps the Telephony message types`() {
        assertEquals("inbox", SmsRepository.typeName(Telephony.Sms.MESSAGE_TYPE_INBOX))
        assertEquals("sent", SmsRepository.typeName(Telephony.Sms.MESSAGE_TYPE_SENT))
        assertEquals("draft", SmsRepository.typeName(Telephony.Sms.MESSAGE_TYPE_DRAFT))
        assertEquals("outbox", SmsRepository.typeName(Telephony.Sms.MESSAGE_TYPE_OUTBOX))
        assertEquals("failed", SmsRepository.typeName(Telephony.Sms.MESSAGE_TYPE_FAILED))
        assertEquals("queued", SmsRepository.typeName(Telephony.Sms.MESSAGE_TYPE_QUEUED))
    }

    @Test
    fun `typeName falls back to unknown`() {
        assertEquals("unknown", SmsRepository.typeName(99))
    }

    @Test
    fun `isoTime keeps milliseconds and the local offset`() {
        val zone = ZoneId.of("Asia/Kolkata")
        val millis = java.time.LocalDateTime.parse("2026-01-01T09:15:22.123").atZone(zone).toInstant().toEpochMilli()
        assertEquals("2026-01-01T09:15:22.123+05:30", SmsRepository.isoTime(millis, zone))
    }

    @Test
    fun `dayOf buckets by the local date`() {
        val zone = ZoneId.of("Asia/Kolkata")
        // 00:10 IST is still the previous day in UTC — the message belongs to the IST day.
        val millis = java.time.LocalDateTime.parse("2026-01-01T00:10:00").atZone(zone).toInstant().toEpochMilli()
        assertEquals(LocalDate.of(2026, 1, 1), SmsRepository.dayOf(millis, zone))
        assertEquals(LocalDate.of(2025, 12, 31), SmsRepository.dayOf(millis, ZoneId.of("UTC")))
    }

    @Test
    fun `attach leaves records untouched when SMS export is off`() =
        runBlocking {
            val records = listOf(DailyHealthRecord(date = "2026-01-01", metadata = metadata))
            val result = SmsRepository(context).attach(records, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1), enabled = false)
            assertSame(records, result)
        }

    @Test
    fun `attach leaves records untouched without the SMS permission`() =
        runBlocking {
            whenever(context.checkPermission(any(), any(), any())).thenReturn(PackageManager.PERMISSION_DENIED)
            val records = listOf(DailyHealthRecord(date = "2026-01-01", metadata = metadata))
            val result = SmsRepository(context).attach(records, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 1), enabled = true)
            assertSame(records, result)
        }

    @Test
    fun `sms section roundtrips through JSON`() {
        val json = Json { ignoreUnknownKeys = true }
        val record =
            DailyHealthRecord(
                date = "2026-01-01",
                sms = SmsData(totalMessages = 1, messages = listOf(message)),
                metadata = metadata,
            )
        val encoded = json.encodeToString(record)
        assertTrue(encoded.contains("\"sms\""))
        val restored = json.decodeFromString<DailyHealthRecord>(encoded)
        assertEquals(record, restored)
        assertEquals("VM-HDFCBK", restored.sms?.messages?.single()?.sender)
    }

    @Test
    fun `an SMS-only day counts as data`() {
        val record =
            DailyHealthRecord(
                date = "2026-01-01",
                sms = SmsData(totalMessages = 1, messages = listOf(message)),
                metadata = metadata,
            )
        assertTrue(record.hasAnyData())
        assertFalse(DailyHealthRecord(date = "2026-01-01", metadata = metadata).hasAnyData())
    }

    @Test
    fun `built-in rules recognise the common OTP wordings`() {
        val matcher = SmsOtpMatcher()
        val otps =
            listOf(
                "482913 is your OTP for txn of Rs 499.00 on HDFC Bank Card XX1234. Never share OTP with anyone.",
                "OTP: 8472 for login to your account. Valid for 10 mins.",
                "G-482913 is your Google verification code.",
                "Use 574839 as One Time Password. Do not share.",
                "Your login code: 8842",
                "847293 is your 2FA code",
                "Your security code is 123456",
            )
        otps.forEach { assertTrue(it, matcher.isOtp("AD-SMS", it)) }
    }

    @Test
    fun `built-in rules ignore alerts and miss unusual wording`() {
        val matcher = SmsOtpMatcher()
        val notOtps =
            listOf(
                "Rs.499 debited from A/c ...1234 on 01-01-26. Avl Bal Rs 12,345.00",
                "Your OTP was sent to your registered mobile number.",
                "Get 20 percent off with code SAVE20 this week!",
                // Known limit: no OTP keyword in the body, so it is not detected.
                "Use 8472 to confirm your login",
            )
        notOtps.forEach { assertFalse(it, matcher.isOtp("AD-SMS", it)) }
    }

    @Test
    fun `mask hides every long digit group`() {
        val body = "482913 is your OTP for txn of Rs 499 on card XX1234. Ref 9001234567. Code 482913"
        assertEquals(
            "**** is your OTP for txn of Rs 499 on card XX****. Ref ****. Code ****",
            SmsOtpMatcher().mask(body),
        )
    }

    @Test
    fun `server rules replace the built-in heuristic`() {
        // A server set can classify by sender and mask only the 6-digit code.
        val rules = SmsOtpRules(version = 4, detect = listOf("(?i)^VM-HDFCBK\\b"), mask = listOf("\\d{6}"))
        val matcher = SmsOtpMatcher(rules)
        assertTrue(matcher.isOtp("VM-HDFCBK", "Rs.499 debited from A/c ...1234"))
        assertFalse(matcher.isOtp("AD-SMS", "Your OTP is 482913"))
        assertEquals("Your code **** is **** now", matcher.mask("Your code 123456 is 123456 now"))
    }

    @Test
    fun `invalid rule patterns are skipped`() {
        val rules = SmsOtpRules(detect = listOf("(", "(?i)\\botp\\b"), mask = listOf("[", "\\d{4,}"))
        val matcher = SmsOtpMatcher(rules)
        assertTrue(matcher.isOtp("", "Your OTP 123456"))
        assertEquals("****", matcher.mask("123456"))
    }

    @Test
    fun `rule set defaults fill the fields the server omits`() {
        val rules = Json { ignoreUnknownKeys = true }.decodeFromString<SmsOtpRules>("""{"version": 4, "detect": ["(?i)\\bcode\\b"]}""")
        assertEquals(4, rules.version)
        assertEquals(listOf("(?i)\\bcode\\b"), rules.detect)
        assertEquals(SmsOtpRules.DEFAULT_MASK, rules.mask)
    }

    @Test
    fun `CSV carries the daily SMS count`() {
        val record =
            DailyHealthRecord(
                date = "2026-01-01",
                sms = SmsData(totalMessages = 2, messages = listOf(message, message)),
                metadata = metadata,
            )
        val header = CsvMapper.header().split(",")
        val row = CsvMapper.recordToCsv(record).split(",")
        assertEquals("2", row[header.indexOf("sms_total_messages")])
    }
}

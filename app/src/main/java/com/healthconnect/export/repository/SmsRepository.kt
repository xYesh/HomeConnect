package com.healthconnect.export.repository

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.healthconnect.export.data.DailyHealthRecord
import com.healthconnect.export.data.SmsData
import com.healthconnect.export.data.SmsMessage
import com.healthconnect.export.data.SmsOtpMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Reads the device's SMS messages for a date range and adds them to the daily
 * records as the `sms` section, so SMS leaves the phone through the same paths
 * as the health data (local file, webhook).
 */
class SmsRepository(
    private val context: Context,
) {
    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /**
     * Returns [records] with the SMS of each day attached. Without [enabled] or
     * the permission the records are returned untouched: a missing SMS grant must
     * never fail an export.
     */
    suspend fun attach(
        records: List<DailyHealthRecord>,
        startDate: LocalDate,
        endDate: LocalDate,
        enabled: Boolean,
        otpMode: SmsOtpMode = SmsOtpMode.FULL,
    ): List<DailyHealthRecord> {
        if (!enabled || !hasPermission()) return records
        val byDay = readMessages(startDate, endDate, otpMode)
        if (byDay.isEmpty()) return records
        return records.map { record ->
            val messages = byDay[LocalDate.parse(record.date)].orEmpty()
            if (messages.isEmpty()) record else record.copy(sms = SmsData(messages.size, messages))
        }
    }

    suspend fun readMessages(
        startDate: LocalDate,
        endDate: LocalDate,
        otpMode: SmsOtpMode = SmsOtpMode.FULL,
    ): Map<LocalDate, List<SmsMessage>> =
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val from = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
            val to = endDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val byDay = mutableMapOf<LocalDate, MutableList<SmsMessage>>()
            val cursor =
                context.contentResolver.query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf(Telephony.Sms.DATE, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.TYPE),
                    "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.DATE} < ?",
                    arrayOf(from.toString(), to.toString()),
                    "${Telephony.Sms.DATE} ASC",
                )
            cursor?.use {
                val dateColumn = it.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val senderColumn = it.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyColumn = it.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val typeColumn = it.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                while (it.moveToNext()) {
                    val millis = it.getLong(dateColumn)
                    val body = it.getString(bodyColumn) ?: ""
                    val otp = isOtp(body)
                    if (otp && otpMode == SmsOtpMode.EXCLUDE) continue
                    val message =
                        SmsMessage(
                            time = isoTime(millis, zone),
                            sender = it.getString(senderColumn) ?: "",
                            body = if (otp && otpMode == SmsOtpMode.MASK) maskOtp(body) else body,
                            type = typeName(it.getInt(typeColumn)),
                        )
                    byDay.getOrPut(dayOf(millis, zone)) { mutableListOf() }.add(message)
                }
            }
            byDay
        }

    companion object {
        internal fun isoTime(
            millis: Long,
            zone: ZoneId,
        ): String = Instant.ofEpochMilli(millis).atZone(zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

        internal fun dayOf(
            millis: Long,
            zone: ZoneId,
        ): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

        // OTP wording; `\b` keeps "hotpots"/"codeless" out, the dash/space classes accept
        // "one-time password" and "one time password".
        private val OTP_KEYWORD =
            Regex(
                "\\b(otp|one[- ]?time password|verification code|verify code|login code|sign[- ]?in code|security code|authentication code|passcode|2fa)\\b",
                RegexOption.IGNORE_CASE,
            )

        // A code is a standalone 4-8 digit group: 6-digit bank codes, 4-digit PINs, 8-digit
        // codes. "Rs 499" or "1,000" contain no such run.
        private val OTP_CODE = Regex("\\b\\d{4,8}\\b")

        // Every 4+ digit group is hidden once a message is classified as OTP, so a second
        // copy of the code (or the card digits next to it) cannot slip through.
        private val DIGIT_GROUP = Regex("\\d{4,}")

        /**
         * Heuristic: a known OTP wording plus a standalone code. Unusual wording
         * ("use 8472 to confirm") is missed — that is why EXCLUDE is the safe mode.
         */
        internal fun isOtp(body: String): Boolean = OTP_KEYWORD.containsMatchIn(body) && OTP_CODE.containsMatchIn(body)

        internal fun maskOtp(body: String): String = body.replace(DIGIT_GROUP, "****")

        internal fun typeName(type: Int): String =
            when (type) {
                Telephony.Sms.MESSAGE_TYPE_INBOX -> "inbox"
                Telephony.Sms.MESSAGE_TYPE_SENT -> "sent"
                Telephony.Sms.MESSAGE_TYPE_DRAFT -> "draft"
                Telephony.Sms.MESSAGE_TYPE_OUTBOX -> "outbox"
                Telephony.Sms.MESSAGE_TYPE_FAILED -> "failed"
                Telephony.Sms.MESSAGE_TYPE_QUEUED -> "queued"
                else -> "unknown"
            }
    }
}

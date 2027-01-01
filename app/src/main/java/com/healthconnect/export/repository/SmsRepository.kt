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
import com.healthconnect.export.data.SmsOtpRules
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
        rules: SmsOtpRules = SmsOtpRules.DEFAULT,
    ): List<DailyHealthRecord> {
        if (!enabled || !hasPermission()) return records
        val byDay = readMessages(startDate, endDate, otpMode, rules)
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
        rules: SmsOtpRules = SmsOtpRules.DEFAULT,
    ): Map<LocalDate, List<SmsMessage>> =
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val matcher = SmsOtpMatcher(rules)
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
                    val sender = it.getString(senderColumn) ?: ""
                    val body = it.getString(bodyColumn) ?: ""
                    val otp = otpMode != SmsOtpMode.FULL && matcher.isOtp(sender, body)
                    if (otp && otpMode == SmsOtpMode.EXCLUDE) continue
                    val message =
                        SmsMessage(
                            time = isoTime(millis, zone),
                            sender = sender,
                            body = if (otp && otpMode == SmsOtpMode.MASK) matcher.mask(body) else body,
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

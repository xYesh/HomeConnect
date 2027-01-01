package com.healthconnect.export.repository

import android.content.Context
import android.util.Log
import com.healthconnect.export.data.ExportConfig
import com.healthconnect.export.data.SmsOtpMode
import com.healthconnect.export.data.SmsOtpRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

/**
 * OTP rules: the built-in defaults, or the rule set fetched from the URL set in
 * the app (GET, JSON [SmsOtpRules]) and cached from the last good fetch. A failed
 * fetch never breaks an export — the cached set, else the defaults, is used.
 */
class SmsRulesRepository(
    private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun cached(): SmsOtpRules {
        val raw = prefs().getString(KEY_SMS_RULES_JSON, null) ?: return SmsOtpRules.DEFAULT
        return runCatching { json.decodeFromString<SmsOtpRules>(raw) }.getOrDefault(SmsOtpRules.DEFAULT)
    }

    suspend fun resolve(
        url: String,
        token: String = "",
    ): SmsOtpRules {
        if (url.isBlank()) return SmsOtpRules.DEFAULT
        return withContext(Dispatchers.IO) {
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/json")
                if (token.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer $token")
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                try {
                    if (connection.responseCode !in 200..299) return@withContext cached()
                    val body = connection.inputStream.bufferedReader().use { readBounded(it) }
                    val rules = json.decodeFromString<SmsOtpRules>(body)
                    // An empty rule set would silently turn OTP handling off: treat it as a bad response.
                    if (rules.detect.isEmpty() && rules.mask.isEmpty()) return@withContext cached()
                    prefs().edit().putString(KEY_SMS_RULES_JSON, body).apply()
                    rules
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                Log.w(TAG, "OTP rules fetch failed: ${e.message}")
                cached()
            }
        }
    }

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun readBounded(reader: java.io.Reader): String {
        val buffer = CharArray(4096)
        val out = StringBuilder()
        var total = 0
        while (total < MAX_RESPONSE_BYTES) {
            val read = reader.read(buffer)
            if (read == -1) break
            val room = MAX_RESPONSE_BYTES - total
            out.append(buffer, 0, minOf(read, room))
            total += minOf(read, room)
        }
        return out.toString()
    }

    companion object {
        private const val TAG = "SmsRulesRepo"
        const val PREFS_NAME = "healthconnect_export_prefs"
        const val KEY_SMS_RULES_URL = "sms_rules_url"
        const val KEY_SMS_RULES_JSON = "sms_rules_json"
        private const val MAX_RESPONSE_BYTES = 65_536

        /**
         * Rules for an export: defaults unless SMS export is on and OTP handling
         * is MASK or EXCLUDE (with FULL the rules would not be used at all).
         */
        suspend fun rulesFor(
            context: Context,
            config: ExportConfig,
        ): SmsOtpRules =
            if (!config.includeSms || config.smsOtpMode == SmsOtpMode.FULL) {
                SmsOtpRules.DEFAULT
            } else {
                SmsRulesRepository(context).resolve(config.smsRulesUrl, config.webhookAuthToken)
            }
    }
}

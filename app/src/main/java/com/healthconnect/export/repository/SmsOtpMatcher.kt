package com.healthconnect.export.repository

import com.healthconnect.export.data.SmsOtpRules

/**
 * Applies an [SmsOtpRules] set: `detect` regexes see `sender + "\n" + body`,
 * `mask` regexes rewrite the body. Patterns that do not compile (or are absurdly
 * long) are skipped, so a bad rule set can never crash an export.
 */
class SmsOtpMatcher(
    rules: SmsOtpRules = SmsOtpRules.DEFAULT,
) {
    private val detect = compile(rules.detect)
    private val maskRules = compile(rules.mask)

    fun isOtp(
        sender: String,
        body: String,
    ): Boolean {
        val text = if (sender.isEmpty()) body else "$sender\n$body"
        return detect.any { it.containsMatchIn(text) }
    }

    /** Replaces every match of every `mask` rule in the body with `****`. */
    fun mask(body: String): String = maskRules.fold(body) { text, rule -> rule.replace(text, "****") }

    companion object {
        private const val MAX_RULES = 64
        private const val MAX_PATTERN_LENGTH = 512

        internal fun compile(patterns: List<String>): List<Regex> =
            patterns
                .take(MAX_RULES)
                .filter { it.isNotBlank() && it.length <= MAX_PATTERN_LENGTH }
                .mapNotNull { pattern -> runCatching { Regex(pattern) }.getOrNull() }
    }
}

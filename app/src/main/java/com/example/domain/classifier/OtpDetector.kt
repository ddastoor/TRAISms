package com.example.domain.classifier

/**
 * Layer 1B High-Precision OTP Fast-Path Detector & Code Extractor (All Countries).
 * Matches 4-to-8-character numeric/alphanumeric verification codes paired with strong OTP
 * context keywords while filtering out currency amounts, dates, and debit/credit ledger numbers.
 */
object OtpDetector {

    private val strongOtpContextRegex = Regex(
        pattern = "(?i)\\b(otp|one[\\s-]time[\\s-]password|verification\\s+code|security\\s+code|" +
            "login\\s+code|auth(?:entication)?\\s+code|passcode|2fa\\s+code|sign[\\s-]in\\s+code|" +
            "verify\\s+your|verification\\s+pin|secret\\s+code|confirm(?:ation)?\\s+code)\\b"
    )

    private val secrecyGuardRegex = Regex(
        pattern = "(?i)(do\\s+not\\s+share|never\\s+share|don't\\s+share)"
    )

    // "Never share OTP/PIN/CVV with anyone" safety footers on bank alerts mention "OTP" without being OTPs;
    // the keyword inside such a clause must not count as OTP context.
    private val secrecyClauseRegex = Regex(
        pattern = "(?i)(?:do\\s+not|never|don'?t)\\s+share[^.!\\n]*"
    )

    private val pureTransactionExclusionRegex = Regex(
        pattern = "(?i)\\b(debited|credited|spent|withdrawn|deposited|avl\\s*bal|available\\s+balance|statement\\s+for)\\b"
    )

    // Currency prefix directly before a number (e.g., INR 4500, Rs. 500, $1200, £400, €250)
    private val currencyPrefixedTokenRegex = Regex(
        pattern = "(?i)(?:inr|rs\\.?|usd|gbp|eur|cad|\\$|£|€|₹)\\s*[0-9,]+(?:\\.\\d{1,2})?"
    )

    private val durationTokenRegex = Regex(
        pattern = "(?i)\\b\\d{1,4}\\s*(?:mins?|minutes?|secs?|seconds?|hrs?|hours?|days?)\\b"
    )
    private val phoneNumberTokenRegex = Regex(
        // Includes Indian toll-free/premium numbers such as 1800-266-4332 or 1800 123 4567.
        pattern = "(?:\\+\\d[\\d\\s-]{6,}\\d|\\b1[89]00[\\s-]?\\d{3}[\\s-]?\\d{3,4}\\b|\\b\\d{4,5}-\\d{5,8}\\b|\\b\\d{9,15}\\b)"
    )

    // Candidate 4-to-8 digit numeric codes or hyphenated 3-3 codes or alphanumeric codes with digits
    private val numericCodeCandidateRegex = Regex("\\b(\\d{4,8}|\\d{3}-\\d{3})\\b")
    private val alphaNumCodeRegex = Regex("(?i)(?:code|otp|pin|passcode)\\s*(?:is|:|-)?\\s*([A-Z0-9]{4,8})\\b")

    // "Valid for 10 mins", "valid for next 15 minutes", "expires in 5 min", "Use 123456 within 30 seconds",
    // "validity 10 min" ("within" alone counts: the code itself sits between "use" and the duration)
    private val relativeValidityRegex = Regex(
        """(?i)\b(?:valid(?:ity)?|expires?|expiring|will\s+expire|use(?:\s+it)?|within)\b[^.\n\d]{0,25}?""" +
            """(\d{1,3})\s*(sec(?:ond)?s?|min(?:ute)?s?|hrs?|hours?)\b"""
    )

    // "valid till 10:45", "valid upto 10.45 PM"
    private val absoluteValidityRegex = Regex(
        """(?i)\bvalid\s+(?:till|until|upto|up\s+to)\s+(\d{1,2})[:.](\d{2})\s*([ap]\.?m\.?)?"""
    )

    private const val MIN_VALIDITY_MS = 10_000L
    private const val MAX_VALIDITY_MS = 24L * 60L * 60L * 1000L

    /**
     * When the OTP in [body] stops working, from its stated validity relative to [messageTimestampMillis];
     * null when the message gives none (or more than a day: long-lived delivery codes are not counted down).
     */
    fun expiresAtMillis(
        body: String,
        messageTimestampMillis: Long,
        timeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): Long? {
        relativeValidityRegex.find(body)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: return@let
            val unit = match.groupValues[2].lowercase(java.util.Locale.ROOT)
            val millis = when {
                unit.startsWith("s") -> amount * 1_000L
                unit.startsWith("m") -> amount * 60_000L
                else -> amount * 3_600_000L
            }
            return millis.takeIf { it in MIN_VALIDITY_MS..MAX_VALIDITY_MS }?.let { messageTimestampMillis + it }
        }
        absoluteValidityRegex.find(body)?.let { match ->
            var hour = match.groupValues[1].toIntOrNull() ?: return@let
            val minute = match.groupValues[2].toIntOrNull()?.takeIf { it in 0..59 } ?: return@let
            val meridiem = match.groupValues[3].lowercase(java.util.Locale.ROOT).replace(".", "")
            if (meridiem == "pm" && hour < 12) hour += 12
            if (meridiem == "am" && hour == 12) hour = 0
            if (hour !in 0..23) return@let
            val cal = java.util.Calendar.getInstance(timeZone).apply {
                timeInMillis = messageTimestampMillis
                set(java.util.Calendar.HOUR_OF_DAY, hour)
                set(java.util.Calendar.MINUTE, minute)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
                if (timeInMillis <= messageTimestampMillis) add(java.util.Calendar.DAY_OF_YEAR, 1)
            }
            return cal.timeInMillis.takeIf { it - messageTimestampMillis <= MAX_VALIDITY_MS }
        }
        return null
    }

    data class OtpDetectionResult(
        val isStrictOtpMessage: Boolean,
        val extractedCode: String?
    )

    fun analyze(body: String): OtpDetectionResult {
        if (body.isBlank()) return OtpDetectionResult(false, null)

        val hasStrongOtpKeyword = strongOtpContextRegex.containsMatchIn(secrecyClauseRegex.replace(body, " "))
        val hasSecrecyPhrase = secrecyGuardRegex.containsMatchIn(body)
        val hasPureTxnVerb = pureTransactionExclusionRegex.containsMatchIn(body)

        // If message is purely a debit/credit notification without an explicit OTP keyword, exclude it
        if (!hasStrongOtpKeyword && !(hasSecrecyPhrase && !hasPureTxnVerb)) {
            return OtpDetectionResult(false, null)
        }

        // Scrub currency amounts, durations, and phone numbers before extracting OTPs
        var scrubbedBody = currencyPrefixedTokenRegex.replace(body, " [AMOUNT] ")
        scrubbedBody = durationTokenRegex.replace(scrubbedBody, " [DURATION] ")
        scrubbedBody = phoneNumberTokenRegex.replace(scrubbedBody, " [PHONE] ")

        // 1. Check explicit "OTP is XXXX" / "code: XXXX" pattern first for highest precision
        for (directMatch in alphaNumCodeRegex.findAll(scrubbedBody)) {
            val candidate = directMatch.groupValues[1]
            // An explicit "OTP is 2045" is an OTP even when it looks like a year; only reject masked card tails.
            if (candidate.any { it.isDigit() } &&
                !isLikelyYearOrPhoneFragment(candidate, scrubbedBody, rejectYearLike = false)
            ) {
                return OtpDetectionResult(
                    isStrictOtpMessage = true,
                    extractedCode = candidate
                )
            }
        }

        // 2. Scan 4-to-8 digit numeric candidates in scrubbed body
        val candidates = numericCodeCandidateRegex.findAll(scrubbedBody)
            .map { it.groupValues[1].replace("-", "") }
            .filter { it.length in 4..8 && !isLikelyYearOrPhoneFragment(it, scrubbedBody) }
            .toList()

        if (candidates.isNotEmpty()) {
            // Prefer 6-digit codes when multiple numbers appear (e.g., "valid for 10 mins" vs "482910")
            val bestCode = candidates.firstOrNull { it.length == 6 }
                ?: candidates.firstOrNull { it.length in 4..8 }
            if (bestCode != null) {
                return OtpDetectionResult(
                    isStrictOtpMessage = true,
                    extractedCode = bestCode
                )
            }
        }

        return OtpDetectionResult(false, null)
    }

    private fun isLikelyYearOrPhoneFragment(
        token: String,
        context: String,
        rejectYearLike: Boolean = true
    ): Boolean {
        if (rejectYearLike && token.length == 4 && token.all { it.isDigit() }) {
            val yr = token.toIntOrNull()
            if (yr != null && yr in 1990..2099) return true
        }
        // Avoid treating "ending 1234", "ending in 1234", "ending with 1234", "XX1234", "Card 4521" or "A/c 1234"
        // account/card tails as OTP
        val maskedCardPattern = Regex(
            "(?i)(?:ending(?:\\s+(?:in|with))?|(?:card|a/c|acct|account)(?:\\s*no\\.?)?|xx+|\\*+)\\s*" +
                "${Regex.escape(token)}\\b"
        )
        if (maskedCardPattern.containsMatchIn(context)) return true
        return false
    }
}

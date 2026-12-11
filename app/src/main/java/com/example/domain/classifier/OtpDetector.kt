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

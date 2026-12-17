package com.example.domain.finance

import java.util.Locale

data class ParsedMoneyAmount(
    val currencyCode: String,
    val symbol: String,
    val amount: Double,
    val rawText: String
)

/**
 * Reads money out of SMS text for the Expense pack & split action on selected messages: the main amount and its
 * currency (skipping balances), the merchant, the account's last four digits and the reference number. Everything is
 * worked out on the phone.
 */
object MoneyTextParser {

    private val currencyAmountRegex = Regex(
        """(?i)(₹|rs\.?|inr|us\$|\$|usd|€|eur|£|gbp|aed|dhs|s\$|sgd|c\$|cad|a\$|aud)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    )

    private val balancePrefixGuardRegex = Regex(
        """(?i)(?:avl\.?\s*bal(?:ance)?|available\s*bal(?:ance)?|closing\s*bal(?:ance)?|total\s*bal(?:ance)?|curr(?:ent)?\s*bal(?:ance)?|bal(?:ance)?|credit\s*limit|avl\.?\s*limit|available\s*limit|min(?:imum)?\s*(?:amt|amount)?\s*due|reward\s*points?)\s*(?:is|:|-|of)?\s*$"""
    )

    private val accountLast4Regex = Regex(
        """(?i)(?:(?:a/c|acct|account|ac|card)\s*(?:no\.?\s*)?(?:ending\s*(?:with|in)?\s*)?(?:[x*]{1,4}|\.{2,}|#)?(\d{4})\b|\b(?:xx|x{2,4}|\*{2,4})(\d{4})\b)"""
    )

    private val refIdRegex = Regex(
        """(?i)\b(?:utr|ref(?:\s*no\.?|\s*id)?|rrn|txn(?:\s*id|\s*no\.?)?|upi\s*ref)\s*[:#-]?\s*([A-Z0-9]{6,24})\b"""
    )

    private val merchantPrepRegex = Regex(
        """(?i)\b(?:at|to|towards|for|via|on|from)\s+([A-Za-z0-9@._&'\- ]{2,42})"""
    )

    private val merchantStopRegex = Regex(
        """(?i)\b(?:on|ref|utr|rrn|avl|bal|available|not\s+you|if\s+not|call|sms|upi|via|using|dated|for\s+more|info|a/c|acct|card|ending|xx\d+|has\s+been|was\s+debited|is\s+debited|will\s+be|debited|credited|successfully)\b.*$"""
    )

    // A currency marker or a bare number ("Rs. 4999.75", "4,999.75 is ...") - not brands like "1mg" or "7-Eleven".
    private val amountLedMerchantRegex = Regex("""(?i)^(?:(?:rs\.?|inr|₹|usd|\$|eur|€|gbp|£)(?:\s|\d|$)|[\d,]+(?:\.\d+)?(?:\s|$))""")

    private val maskedMerchantRegex = Regex("""(?i)^(?:a/c|acct|account|card|xx\d+|\*+\d+|\d+)$""")

    private val vpaRegex = Regex("""\b[a-zA-Z0-9._-]{2,}@[a-zA-Z]{2,}\b""")

    /** The message's main amount: the first one that isn't a balance, limit or minimum due. */
    internal fun extractPrimaryAmount(body: String): ParsedMoneyAmount? {
        if (body.isBlank()) return null
        val matches = currencyAmountRegex.findAll(body).toList()
        if (matches.isEmpty()) return null

        for (match in matches) {
            val rawPrefix = body.substring(0, match.range.first)
            val lookback = rawPrefix.takeLast(36)
            val parsed = toParsedAmount(match) ?: continue
            if (!balancePrefixGuardRegex.containsMatchIn(lookback)) {
                return parsed
            }
        }
        return null
    }

    private fun toParsedAmount(match: MatchResult): ParsedMoneyAmount? {
        val rawToken = match.groupValues[1].trim().uppercase(Locale.ROOT)
        val numericStr = match.groupValues[2].replace(",", "").trim()
        val value = numericStr.toDoubleOrNull() ?: return null
        if (value <= 0.0 || value.isNaN() || value.isInfinite()) return null
        val (code, symbol) = normalizeCurrency(rawToken)
        return ParsedMoneyAmount(
            currencyCode = code,
            symbol = symbol,
            amount = value,
            rawText = match.value.trim()
        )
    }

    private fun normalizeCurrency(rawToken: String): Pair<String, String> = when {
        rawToken == "₹" || rawToken.startsWith("RS") || rawToken == "INR" -> "INR" to "₹"
        rawToken == "$" || rawToken == "USD" || rawToken == "US$" -> "USD" to "$"
        rawToken == "€" || rawToken == "EUR" -> "EUR" to "€"
        rawToken == "£" || rawToken == "GBP" -> "GBP" to "£"
        rawToken == "AED" || rawToken == "DHS" -> "AED" to "AED "
        rawToken == "SGD" || rawToken == "S$" -> "SGD" to "S$"
        rawToken == "CAD" || rawToken == "C$" -> "CAD" to "C$"
        rawToken == "AUD" || rawToken == "A$" -> "AUD" to "A$"
        else -> "INR" to "₹"
    }

    internal fun extractReferenceId(body: String): String =
        refIdRegex.find(body)?.groupValues?.get(1).orEmpty()

    internal fun extractAccountLast4(body: String): String {
        val m = accountLast4Regex.find(body) ?: return ""
        return m.groupValues[1].ifEmpty { m.groupValues[2] }
    }

    internal fun extractMerchant(body: String): String {
        var start = 0
        while (start < body.length) {
            val match = merchantPrepRegex.find(body, start) ?: break
            val raw = match.groupValues[1]
            val cleaned = merchantStopRegex.replace(raw, "")
                .trim()
                .trimEnd('.', ',', ';', ':', '-', ')')
                .trim()
            if (cleaned.length >= 2) {
                val firstTok = cleaned.lowercase(Locale.ROOT).split(Regex("\\s+")).firstOrNull().orEmpty()
                // "for Rs. 4999.75 is processed" names an amount, not a merchant.
                val isAmount = amountLedMerchantRegex.containsMatchIn(cleaned)
                if (!isAmount && !maskedMerchantRegex.matches(cleaned) && !maskedMerchantRegex.matches(firstTok)) {
                    return cleaned.take(40)
                }
            }
            start = match.range.first + 1
        }
        return vpaRegex.find(body)?.value?.trim().orEmpty()
    }
}

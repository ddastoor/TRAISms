package com.example.domain.finance

import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.SmsSemanticIntent
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class MoneyDirection {
    DEBIT,
    CREDIT,
    INFO
}

data class ParsedMoneyAmount(
    val currencyCode: String,
    val symbol: String,
    val amount: Double,
    val rawText: String
)

/**
 * Reads money out of SMS text: the main amount and its currency, whether money went out or came in, the merchant,
 * the account's last four digits and the reference number. Used by a conversation's Amounts tab and by the split
 * action when messages are selected. Everything is worked out on the phone.
 */
object MoneyTextParser {

    private val currencyAmountRegex = Regex(
        """(?i)(₹|rs\.?|inr|us\$|\$|usd|€|eur|£|gbp|aed|dhs|s\$|sgd|c\$|cad|a\$|aud)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    )

    private val balancePrefixGuardRegex = Regex(
        """(?i)(?:avl\.?\s*bal(?:ance)?|available\s*bal(?:ance)?|closing\s*bal(?:ance)?|total\s*bal(?:ance)?|curr(?:ent)?\s*bal(?:ance)?|bal(?:ance)?|credit\s*limit|avl\.?\s*limit|available\s*limit|min(?:imum)?\s*(?:amt|amount)?\s*due|reward\s*points?)\s*(?:is|:|-|of)?\s*$"""
    )

    private val debitSignalRegex = Regex(
        """(?i)\b(?:debited|debit\s+(?:inr|rs\.?|₹|usd|\$|eur|€|gbp|£)|(?:ach|nach|ecs|upi|neft|imps|rtgs)[-/]dr|spent|paid|withdrawn|purchase|charged|sent|transferred|auto-?debit(?:ed)?|txn\s+of|deducted)\b"""
    )

    private val futurePreDebitSignalRegex = Regex(
        """(?i)(?:\b(?:will|shall|would|is\s+scheduled\s+to|are\s+scheduled\s+to|scheduled\s+to|due\s+to|about\s+to|going\s+to|set\s+to|likely\s+to|to)\s+be\s+(?:auto[\s-]?)?(?:debited|deducted|charged|withdrawn|processed|collected|executed)\b|\b(?:pre[\s-]?debit|upcoming\s+(?:auto[\s-]?debit|debit|mandate|sip|emi|installment|instalment|payment)|auto[\s-]?debit\s+(?:alert|reminder|notice|scheduled|is\s+scheduled)|(?:pls|please|kindly)\s+(?:ensure|maintain|keep)\s+(?:sufficient|adequate)\s+(?:fund|funds|balance)|ensure\s+sufficient\s+(?:fund|funds|balance)|maintain\s+sufficient\s+(?:fund|funds|balance)|mandate\s+(?:execution|debit)\s+(?:scheduled|on|alert)|will\s+auto[\s-]?debit)\b)"""
    )

    private val explicitCompletedDebitRegex = Regex(
        """(?i)\b(?:has\s+been\s+(?:debited|deducted|charged|paid|withdrawn)|was\s+(?:debited|deducted|charged|paid|withdrawn)|successfully\s+(?:debited|paid|charged|transferred)|have\s+(?:spent|paid|transferred))\b"""
    )

    private val futurePreCreditSignalRegex = Regex(
        """(?i)\b(?:will|shall|is\s+scheduled\s+to|scheduled\s+to|to)\s+be\s+(?:credited|refunded|deposited|reversed)\b"""
    )

    private val explicitCompletedCreditRegex = Regex(
        """(?i)\b(?:has\s+been\s+(?:credited|refunded|deposited|reversed)|was\s+(?:credited|refunded|deposited|reversed)|successfully\s+(?:credited|refunded|deposited))\b"""
    )

    private val mandateSetupOnlyRegex = Regex(
        """(?i)\b(?:e[\s-]?mandate|upi\s+autopay|autopay\s+mandate|standing\s+instruction|si\s+mandate|nach\s+mandate)\b.*\b(?:created|registered|approved|activated|set\s+up|modified|updated|paused|revoked)\b"""
    )

    private val creditSignalRegex = Regex(
        """(?i)\b(?:credited|received|refund(?:ed)?|cashback|deposited|reversed|reversal|salary\s+credited)\b"""
    )

    private val paymentConfirmationRegex = Regex(
        """(?i)\b(?:payment\s+(?:of|received|successful|confirmed|processed)|thank\s+you\s+for\s+(?:your\s+)?pay(?:ment|ing)|bill\s+paid|paid\s+successfully|we\s+have\s+received\s+(?:your\s+)?payment)\b"""
    )

    // Biller acknowledgements ("we have received your payment of Rs 599") are the user's payments, not income.
    private val billerPaymentAckRegex = Regex(
        """(?i)\b(?:we\s+have\s+received\s+your\s+payment|thank\s+you\s+for\s+(?:your\s+)?pay(?:ment|ing)|payment\s+of\s+(?:rs\.?|inr|₹)\s*[0-9,.]+\s+(?:has\s+been\s+|was\s+)?received\b(?!\s+from))"""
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

    fun parsePrimaryAmount(body: String): ParsedMoneyAmount? {
        if (body.isBlank()) return null
        val matches = currencyAmountRegex.findAll(body).toList()
        if (matches.isEmpty()) return null

        var fallback: ParsedMoneyAmount? = null
        for (match in matches) {
            val rawPrefix = body.substring(0, match.range.first)
            val lookback = rawPrefix.takeLast(36)
            val parsed = toParsedAmount(match) ?: continue
            if (fallback == null) fallback = parsed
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

    fun formatMoney(amount: Double, currencyCode: String = "INR", symbol: String = "₹"): String {
        val negative = amount < 0.0
        val absVal = abs(amount)
        val scaledPaise = (absVal * 100.0).roundToLong()
        val whole = scaledPaise / 100L
        val frac = (scaledPaise % 100L).toInt()
        val formattedWhole = if (currencyCode == "INR") {
            formatIndianGrouping(whole)
        } else {
            String.format(Locale.US, "%,d", whole)
        }
        val sign = if (negative) "-" else ""
        return if (frac == 0) {
            "$sign$symbol$formattedWhole"
        } else {
            "$sign$symbol$formattedWhole.${String.format(Locale.US, "%02d", frac)}"
        }
    }

    private fun formatIndianGrouping(value: Long): String {
        val s = value.toString()
        if (s.length <= 3) return s
        val last3 = s.takeLast(3)
        val rest = s.dropLast(3)
        val sb = StringBuilder()
        var rem = rest.length % 2
        if (rem == 0) rem = 2
        sb.append(rest.substring(0, rem))
        var idx = rem
        while (idx < rest.length) {
            sb.append(',')
            sb.append(rest.substring(idx, idx + 2))
            idx += 2
        }
        sb.append(',')
        sb.append(last3)
        return sb.toString()
    }

    @Volatile
    private var attachedIntentClassifier: LiteRtSmsIntentClassifier? = null

    private const val LITERT_FUTURE_PREDEBIT_CONFIDENCE = 0.85f

    fun attachIntentClassifier(classifier: LiteRtSmsIntentClassifier?) {
        attachedIntentClassifier = classifier
    }

    internal fun extractPrimaryAmount(body: String): ParsedMoneyAmount? = parsePrimaryAmount(body)

    internal fun isFuturePreDebitNotice(body: String): Boolean {
        if (explicitCompletedDebitRegex.containsMatchIn(body)) return false
        if (futurePreDebitSignalRegex.containsMatchIn(body)) return true
        val pred = attachedIntentClassifier?.classify("", body) ?: return false
        // "Will be debited" and "bill due" both mean money still to go out.
        return pred.probabilityOf(SmsSemanticIntent.BILL) >= LITERT_FUTURE_PREDEBIT_CONFIDENCE
    }

    internal fun isFuturePreCreditNotice(body: String): Boolean {
        if (!futurePreCreditSignalRegex.containsMatchIn(body)) return false
        return !explicitCompletedCreditRegex.containsMatchIn(body)
    }

    internal fun isMandateSetupOnlyNotice(body: String): Boolean {
        if (!mandateSetupOnlyRegex.containsMatchIn(body)) return false
        return !explicitCompletedDebitRegex.containsMatchIn(body)
    }

    internal fun classifyDirection(body: String): MoneyDirection {
        if (isFuturePreDebitNotice(body) || isMandateSetupOnlyNotice(body)) {
            return MoneyDirection.INFO
        }
        val isFutureCredit = isFuturePreCreditNotice(body)
        val hasDebit = debitSignalRegex.containsMatchIn(body)
        val hasCredit = creditSignalRegex.containsMatchIn(body) && !isFutureCredit
        val isPaymentConfirm = paymentConfirmationRegex.containsMatchIn(body)
        return when {
            billerPaymentAckRegex.containsMatchIn(body) -> MoneyDirection.DEBIT
            hasDebit && !hasCredit -> MoneyDirection.DEBIT
            hasCredit && !hasDebit -> MoneyDirection.CREDIT
            hasDebit && hasCredit -> {
                val dIdx = debitSignalRegex.find(body)?.range?.first ?: Int.MAX_VALUE
                val cIdx = creditSignalRegex.find(body)?.range?.first ?: Int.MAX_VALUE
                if (dIdx <= cIdx) MoneyDirection.DEBIT else MoneyDirection.CREDIT
            }
            isPaymentConfirm -> MoneyDirection.DEBIT
            else -> MoneyDirection.INFO
        }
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

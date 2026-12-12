package com.example.domain.finance

import com.example.data.crypto.NotABillRule
import com.example.data.db.BillPaymentStateEntity
import com.example.data.db.BillPaymentStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.SenderDirectory
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.classifier.SmsSemanticIntent
import com.example.domain.security.ScamShieldDetector
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class MoneyPeriod(val label: String) {
    THIS_MONTH("This Month"),
    LAST_MONTH("Last Month"),
    LAST_90_DAYS("90 Days"),
    ALL("All")
}

enum class MoneyDirection {
    DEBIT,
    CREDIT,
    INFO
}

enum class BillRadarStatus {
    OVERDUE,
    UPCOMING,
    LIKELY_PAID,
    PAID
}

data class ParsedMoneyAmount(
    val currencyCode: String,
    val symbol: String,
    val amount: Double,
    val rawText: String
)

data class MoneyTransactionItem(
    val messageId: Long,
    val threadKey: String,
    val rawAddress: String,
    val senderDisplay: String,
    val merchant: String,
    val direction: MoneyDirection,
    val currencyCode: String,
    val currencySymbol: String,
    val amount: Double,
    val accountLast4: String,
    val referenceId: String,
    val timestampMillis: Long,
    val snippet: String,
    val isArchived: Boolean,
    val sourceMessage: SmsMessageEntity,
    /** "Was this you?": why this debit looks unusual (new merchant / much larger than usual), or null. */
    val unusualReason: String? = null,
    /** The bank's own helpline number, taken from that bank's SMS, for a one-tap call. */
    val bankHelpline: String? = null
)

data class CurrencyTotalSummary(
    val currencyCode: String,
    val symbol: String,
    val totalDebit: Double,
    val totalCredit: Double,
    val debitCount: Int,
    val creditCount: Int
) {
    val net: Double get() = totalCredit - totalDebit
}

data class MerchantSpendSummary(
    val merchant: String,
    val currencyCode: String,
    val symbol: String,
    val totalDebit: Double,
    val transactionCount: Int,
    val latestTimestampMillis: Long
)

data class AccountSpendSummary(
    val accountLast4: String,
    val currencyCode: String,
    val symbol: String,
    val totalDebit: Double,
    val totalCredit: Double,
    val transactionCount: Int
)

data class BillRadarItem(
    val messageId: Long,
    val threadKey: String,
    val rawAddress: String,
    val billerTitle: String,
    val currencyCode: String,
    val currencySymbol: String,
    val amount: Double?,
    val dueDateMillis: Long?,
    val billReceivedMillis: Long,
    val accountLast4: String,
    val upiPayUri: String?,
    val status: BillRadarStatus,
    val matchedPaymentMessageId: Long?,
    val matchedPaymentMillis: Long?,
    val snippet: String,
    val sourceMessage: SmsMessageEntity
)

data class RecurringSubscriptionSummary(
    val billerKey: String,
    val billerTitle: String,
    val currencyCode: String,
    val symbol: String,
    val typicalAmount: Double,
    val occurrenceCount: Int,
    val averageIntervalDays: Int,
    val lastSeenMillis: Long,
    val nextExpectedMillis: Long,
    val latestThreadKey: String,
    val latestMessageId: Long
)

data class MoneyStripSummary(
    val primaryCurrencyCode: String,
    val primaryCurrencySymbol: String,
    val thisMonthDebit: Double,
    val thisMonthDebitCount: Int,
    val unpaidBillCount: Int,
    val overdueBillCount: Int,
    val foreignCurrencyCount: Int
)

data class MoneyRadarSnapshot(
    val period: MoneyPeriod,
    val selectedAccountLast4: String?,
    val primaryCurrencySummary: CurrencyTotalSummary,
    val foreignCurrencySummaries: List<CurrencyTotalSummary>,
    val topMerchants: List<MerchantSpendSummary>,
    val accountBreakdowns: List<AccountSpendSummary>,
    val transactions: List<MoneyTransactionItem>,
    val bills: List<BillRadarItem>,
    val recurringSubscriptions: List<RecurringSubscriptionSummary>,
    val thisMonthStrip: MoneyStripSummary,
    val excludedTransactions: List<MoneyTransactionItem> = emptyList(),
    val accountBalances: List<AccountBalanceSnapshot> = emptyList(),
    /** Renewals & expiries, return windows and the gas cylinder (all-time, not period filtered). */
    val lifeAdmin: LifeAdminSnapshot = LifeAdminSnapshot(),
    /** This calendar month's spend per budget category (for Monthly budgets). */
    val thisMonthBudgetSpend: Map<BudgetCategory, Double> = emptyMap()
)

/** The latest "available balance" a bank (or wallet / FASTag) SMS reported for one account. */
data class AccountBalanceSnapshot(
    val bankLabel: String,
    val accountLast4: String,
    val currencyCode: String,
    val currencySymbol: String,
    val balance: Double,
    val asOfMillis: Long,
    val messageId: Long,
    val threadKey: String
)

/**
 * 100% offline financial & bill radar engine operating purely on local encrypted SMS records.
 * - Excludes Trashed, Hidden Reaction, and Promotional messages.
 * - Includes Archived messages so archiving read bank/bill SMS never breaks monthly spend/bills.
 * - Separates currencies cleanly (never sums USD/EUR/GBP into INR totals).
 * - Guards against counting Available Balance / Credit Limit / OTP figures as spend.
 */
object MoneyAndBillAnalyticsEngine {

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
    private val scheduledNumericDateRegex = Regex(
        """(?i)\b(?:on|by|date|due)\s*[:\-]?\s*(\d{1,2})[-/](\d{1,2})[-/](\d{2,4})\b"""
    )
    private val scheduledMonthNameDateRegex = Regex(
        """(?i)\b(?:on|by|date|due)\s*[:\-]?\s*(\d{1,2})[\s\-/]*(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*[\s,\-/]*(\d{4}|\d{2}(?![:.]\d))?\b"""
    )
    private val creditSignalRegex = Regex(
        """(?i)\b(?:credited|received|refund(?:ed)?|cashback|deposited|reversed|reversal|salary\s+credited)\b"""
    )
    private val paymentConfirmationRegex = Regex(
        """(?i)\b(?:payment\s+(?:of|received|successful|confirmed|processed)|thank\s+you\s+for\s+(?:your\s+)?pay(?:ment|ing)|bill\s+paid|paid\s+successfully|we\s+have\s+received\s+(?:your\s+)?payment)\b"""
    )
    // A processed instalment or investment ("SIP installment ... is processed @NAV ... units are allotted") is a
    // receipt for money already taken, not a bill to pay. "Will be processed" is future and stays a bill.
    private val completedProcessingRegex = Regex(
        """(?i)(?:\b(?:is|has\s+been|have\s+been|was|were)\s+(?:successfully\s+)?processed\b|\bprocessed\s+successfully\b|\bunits?\s+(?:(?:are|is|have\s+been|has\s+been|were|was)\s+)?allot+ed\b|\ballotment\s+of\s+units\b|@\s*nav\b|\bnav\s+of\b)"""
    )
    private val billDueSignalRegex = Regex(
        """(?i)\b(?:bill\s+(?:for|of|is|generated|due)|statement\s+(?:for|generated|ready)|due\s+(?:date|on|by)|total\s+(?:amt|amount)?\s*due|payable\s+(?:by|on)|emi\s+(?:of|due)|sip\s+(?:installment|instalment)|electricity\s+bill|broadband\s+bill|postpaid\s+bill|gas\s+bill|water\s+bill|credit\s+card\s+bill)\b"""
    )
    // OTP-bearing messages only count as money movement when they report money that actually moved; an OTP
    // *for* a purchase ("OTP for txn of INR 2500 at FLIPKART") is not spending and would double count the
    // real debit SMS. "OTP sent to your mobile" is not a payment either.
    private val settledMoneyVerbRegex = Regex(
        """(?i)\b(?:debited|credited|spent|withdrawn|deducted|refunded|reversed|paid|transferred|received\s+from|sent\s+to\s+(?!(?:your\s+)?(?:registered\s+)?(?:mobile|number|phone|e-?mail|device)))"""
    )

    // Biller acknowledgements ("we have received your payment of Rs 599") are the user's payments, not income.
    private val billerPaymentAckRegex = Regex(
        """(?i)\b(?:we\s+have\s+received\s+your\s+payment|thank\s+you\s+for\s+(?:your\s+)?pay(?:ment|ing)|payment\s+of\s+(?:rs\.?|inr|₹)\s*[0-9,.]+\s+(?:has\s+been\s+|was\s+)?received\b(?!\s+from))"""
    )

    // "Never share OTP/PIN with anyone" safety footers on statements and bills are not OTP messages.
    private val secrecyClauseRegex = Regex("""(?i)(?:do\s+not|never|don'?t)\s+share[^.!\n]*""")

    private val otpOnlyGuardRegex = Regex(
        """(?i)\b(?:otp|one[\s-]*time[\s-]*password|verification\s+code|do\s+not\s+share\s+(?:this\s+)?(?:otp|code)|valid\s+for\s+\d+\s*(?:min|sec))\b"""
    )
    // group1 = the balance phrase (for the exclusion window), group2 = currency, group3 = amount.
    private val availableBalanceRegex = Regex(
        """(?i)\b((?:(?:avl|avbl|avail|available|a/c|acct?|account|closing|clear|clr|current|curr|total|net|wallet)\.?\s*)?bal(?:ance)?\.?""" +
            """(?:\s+(?:in|of|for)\s+(?:your\s+)?(?:a/?c|acct?|account|card)\.?\s*(?:no\.?\s*)?[x*•.]*\d{0,6})?)""" +
            """\s*(?:is|was|:|-|=|of|now)?\s*(₹|rs\.?|inr)\s*(-?[0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    )
    // Only words directly in front of the balance phrase disqualify it: "minimum / average / outstanding / loan /
    // reward-points balance". A low-balance or declined-payment alert still reports a real balance.
    private val balanceExclusionRegex = Regex(
        """(?:\bmin(?:imum)?\.?|\bavg\.?|average|outstanding|\bo/s|\bloan(?:\s+a/?c)?|points|reward|required|maintain(?:ed)?)\s*(?:monthly\s+|quarterly\s+)?(?:avl\.?\s*|available\s+)?bal"""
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
    private val hardFailedTxnGuardRegex = Regex(
        """(?i)\b(?:declined|failed|unsuccessful|could\s+not\s+be\s+processed|insufficient\s+funds)\b"""
    )
    private val failedTxnGuardRegex = Regex(
        """(?i)\b(?:declined|failed|unsuccessful|could\s+not\s+be\s+processed|insufficient\s+funds|cancelled)\b"""
    )

    private const val DAY_MS = 24L * 60L * 60L * 1000L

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

    fun periodRangeMillis(period: MoneyPeriod, nowMillis: Long): Pair<Long, Long> {
        if (period == MoneyPeriod.ALL) return Long.MIN_VALUE to Long.MAX_VALUE
        if (period == MoneyPeriod.LAST_90_DAYS) {
            return (nowMillis - 90L * DAY_MS) to nowMillis
        }
        val startCal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return if (period == MoneyPeriod.THIS_MONTH) {
            startCal.timeInMillis to nowMillis
        } else {
            val endLastMonth = startCal.timeInMillis - 1L
            startCal.add(Calendar.MONTH, -1)
            startCal.timeInMillis to endLastMonth
        }
    }

    fun analyze(
        messages: List<SmsMessageEntity>,
        paymentStates: Map<Long, BillPaymentStateEntity>,
        nicknamesBySender: Map<String, String> = emptyMap(),
        period: MoneyPeriod = MoneyPeriod.THIS_MONTH,
        selectedAccountLast4: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        excludedMessageIds: Set<Long> = emptySet(),
        notABillRules: List<NotABillRule> = emptyList()
    ): MoneyRadarSnapshot {
        val notABill = NotABillMemory.Matcher(notABillRules)
        val eligible = messages.filter { msg ->
            !msg.isTrashed &&
                !msg.isHiddenReaction &&
                msg.category != SmsCategory.PROMOTIONAL &&
                msg.body.isNotBlank()
        }.sortedByDescending { it.timestampMillis }

        val allTransactions = ArrayList<MoneyTransactionItem>()
        val excludedTransactions = ArrayList<MoneyTransactionItem>()
        val paymentConfirmationByKey = ArrayList<Triple<String, ParsedMoneyAmount, SmsMessageEntity>>()

        for (msg in eligible) {
            val isFuturePreDebit = isFuturePreDebitNotice(msg.body)
            val isFuturePreCredit = isFuturePreCreditNotice(msg.body)
            val isMandateSetup = isMandateSetupOnlyNotice(msg.body)
            val hasCreditEarly = creditSignalRegex.containsMatchIn(msg.body) && !isFuturePreCredit
            val isHardFailed = hardFailedTxnGuardRegex.containsMatchIn(msg.body)
            if (isHardFailed || (failedTxnGuardRegex.containsMatchIn(msg.body) && !hasCreditEarly)) continue
            val parsedAmount = parsePrimaryAmount(msg.body) ?: continue
            // "Never share OTP" footers on real debit alerts don't make them OTP messages.
            val isOtpMsg = msg.category == SmsCategory.OTP ||
                otpOnlyGuardRegex.containsMatchIn(secrecyClauseRegex.replace(msg.body, " "))
            val hasDebit = debitSignalRegex.containsMatchIn(msg.body) && !isFuturePreDebit && !isMandateSetup
            val hasCredit = creditSignalRegex.containsMatchIn(msg.body) && !isFuturePreCredit
            val isPaymentConfirm = paymentConfirmationRegex.containsMatchIn(msg.body) && !isFuturePreDebit
            val isBillNotice = isFuturePreDebit || isMandateSetup ||
                (billDueSignalRegex.containsMatchIn(msg.body) && !hasDebit && !isPaymentConfirm)

            if (isOtpMsg && !settledMoneyVerbRegex.containsMatchIn(msg.body)) continue

            val senderDisplay = resolveDisplaySender(msg, nicknamesBySender)
            val normalizedBillerKey = canonicalBillerKey(senderDisplay, msg.threadKey)

            if (isPaymentConfirm) {
                paymentConfirmationByKey.add(Triple(normalizedBillerKey, parsedAmount, msg))
            }

            if (isBillNotice) continue

            val direction = when {
                billerPaymentAckRegex.containsMatchIn(msg.body) -> MoneyDirection.DEBIT
                hasDebit && !hasCredit -> MoneyDirection.DEBIT
                hasCredit && !hasDebit -> MoneyDirection.CREDIT
                hasDebit && hasCredit -> {
                    // Use whichever verb appears earlier in the SMS body
                    val dIdx = debitSignalRegex.find(msg.body)?.range?.first ?: Int.MAX_VALUE
                    val cIdx = creditSignalRegex.find(msg.body)?.range?.first ?: Int.MAX_VALUE
                    if (dIdx <= cIdx) MoneyDirection.DEBIT else MoneyDirection.CREDIT
                }
                isPaymentConfirm -> MoneyDirection.DEBIT
                else -> continue
            }

            val accountLast4 = extractAccountLast4(msg.body)
            val merchant = extractMerchant(msg.body).ifBlank { senderDisplay }
            val refId = refIdRegex.find(msg.body)?.groupValues?.get(1).orEmpty()
            val snippet = msg.body.replace(Regex("\\s+"), " ").trim().take(130)

            val txItem = MoneyTransactionItem(
                messageId = msg.id,
                threadKey = msg.threadKey,
                rawAddress = msg.rawAddress,
                senderDisplay = senderDisplay,
                merchant = merchant,
                direction = direction,
                currencyCode = parsedAmount.currencyCode,
                currencySymbol = parsedAmount.symbol,
                amount = parsedAmount.amount,
                accountLast4 = accountLast4,
                referenceId = refId,
                timestampMillis = msg.timestampMillis,
                snippet = snippet,
                isArchived = msg.isArchived,
                sourceMessage = msg
            )
            if (msg.id in excludedMessageIds) {
                excludedTransactions.add(txItem)
            } else {
                allTransactions.add(txItem)
            }
        }

        // Build Bills Radar across eligible messages
        val startOfToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val bills = ArrayList<BillRadarItem>()
        for (msg in eligible) {
            if (!msg.isIncoming) continue
            // The person said messages like this aren't bills ("Not a bill").
            if (notABill.matches(msg.rawAddress, msg.body) != null) continue
            val isFuturePreDebit = isFuturePreDebitNotice(msg.body)
            if (paymentConfirmationRegex.containsMatchIn(msg.body) && !isFuturePreDebit) continue
            if (completedProcessingRegex.containsMatchIn(msg.body) && !isFuturePreDebit) continue
            val isOtpMsg = msg.category == SmsCategory.OTP ||
                otpOnlyGuardRegex.containsMatchIn(secrecyClauseRegex.replace(msg.body, " "))
            if (isOtpMsg) continue

            val chips = SmartEntityExtractor.extract(
                rawAddress = msg.rawAddress,
                body = msg.body,
                category = msg.category,
                messageTimestampMillis = msg.timestampMillis
            )
            val billChip = chips.firstOrNull { it.kind == SmartEntityKind.BILL_DUE }
            val hasBillSignal = billChip != null || billDueSignalRegex.containsMatchIn(msg.body) || isFuturePreDebit
            if (!hasBillSignal) continue

            // Avoid treating plain completed debit notifications (without a due date) as unpaid bills
            val hasCompletedDebit = debitSignalRegex.containsMatchIn(msg.body) && !isFuturePreDebit
            if (hasCompletedDebit && billChip == null) continue

            val storedState = paymentStates[msg.id]
            // The rules see a bill; the on-device model overrules them when it is confident the message is a
            // receipt instead (payment done, money received, an investment, a mandate set-up or an ad). Never for
            // "will be debited" notices, nor for a bill the person marked paid or unpaid themselves.
            if (storedState == null && !isFuturePreDebit && modelSaysSettled(msg.body)) continue

            val parsedAmount = parsePrimaryAmount(msg.body)
            val senderDisplay = resolveDisplaySender(msg, nicknamesBySender)
            val accountLast4 = extractAccountLast4(msg.body)
            val upiChip = chips.firstOrNull { it.kind == SmartEntityKind.UPI_PAY }
            val dueMillis = billChip?.eventStartMillis ?: extractDueDateMillis(msg.body, msg.timestampMillis)
            val billerKey = canonicalBillerKey(senderDisplay, msg.threadKey)

            // Attempt automatic "Likely Paid" matching when user has not explicitly overridden
            val autoMatch = if (storedState == null && parsedAmount != null) {
                findMatchingPayment(
                    billMsg = msg,
                    billerKey = billerKey,
                    accountLast4 = accountLast4,
                    billAmount = parsedAmount,
                    allTransactions = allTransactions,
                    paymentConfirmations = paymentConfirmationByKey
                )
            } else {
                null
            }

            val resolvedStatus = when {
                storedState?.status == BillPaymentStatus.PAID -> BillRadarStatus.PAID
                storedState?.status == BillPaymentStatus.UNPAID -> {
                    if (dueMillis != null && dueMillis < startOfToday) BillRadarStatus.OVERDUE
                    else BillRadarStatus.UPCOMING
                }
                autoMatch != null -> BillRadarStatus.LIKELY_PAID
                dueMillis != null && dueMillis < startOfToday -> BillRadarStatus.OVERDUE
                else -> BillRadarStatus.UPCOMING
            }

            val billerTitle = senderDisplay.ifBlank {
                billChip?.calendarTitle
                    ?.removePrefix("Bill Due: ")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() && !it.equals("Bill Due", ignoreCase = true) }
                    ?: msg.rawAddress
            }

            bills.add(
                BillRadarItem(
                    messageId = msg.id,
                    threadKey = msg.threadKey,
                    rawAddress = msg.rawAddress,
                    billerTitle = billerTitle,
                    currencyCode = parsedAmount?.currencyCode ?: "INR",
                    currencySymbol = parsedAmount?.symbol ?: "₹",
                    amount = parsedAmount?.amount,
                    dueDateMillis = dueMillis,
                    billReceivedMillis = msg.timestampMillis,
                    accountLast4 = accountLast4,
                    upiPayUri = upiChip?.actionUri,
                    status = resolvedStatus,
                    matchedPaymentMessageId = autoMatch?.first,
                    matchedPaymentMillis = autoMatch?.second,
                    snippet = msg.body.replace(Regex("\\s+"), " ").trim().take(130),
                    sourceMessage = msg
                )
            )
        }

        val sortedBills = bills.sortedWith(
            compareBy<BillRadarItem> { statusSortOrder(it.status) }
                .thenBy { it.dueDateMillis ?: Long.MAX_VALUE }
                .thenByDescending { it.billReceivedMillis }
        )

        // "Was this you?": flag recent debits to a new merchant or far above the usual amount.
        val unusual = flagUnusualDebits(allTransactions, eligible, nowMillis)
        if (unusual.isNotEmpty()) {
            allTransactions.replaceAll { tx ->
                unusual[tx.messageId]?.let { (reason, helpline) -> tx.copy(unusualReason = reason, bankHelpline = helpline) } ?: tx
            }
        }

        // Period + Account filtering for Overview
        val (periodStart, periodEnd) = periodRangeMillis(period, nowMillis)
        val periodTransactions = allTransactions.filter { tx ->
            tx.timestampMillis in periodStart..periodEnd
        }

        val accountBreakdowns = buildAccountBreakdowns(periodTransactions)
        val filteredTransactions = if (selectedAccountLast4.isNullOrBlank()) {
            periodTransactions
        } else {
            periodTransactions.filter { it.accountLast4 == selectedAccountLast4 }
        }

        val (primarySummary, foreignSummaries) = buildCurrencySummaries(filteredTransactions)
        val topMerchants = buildTopMerchants(filteredTransactions)
        val recurringSubscriptions = detectRecurringSubscriptions(allTransactions, sortedBills)

        // Always compute "This Month" strip independently for the Txn tab banner
        val (thisMonthStart, thisMonthEnd) = periodRangeMillis(MoneyPeriod.THIS_MONTH, nowMillis)
        val thisMonthTxs = allTransactions.filter { it.timestampMillis in thisMonthStart..thisMonthEnd }
        val (thisMonthPrimary, thisMonthForeign) = buildCurrencySummaries(thisMonthTxs)
        val unpaidBills = sortedBills.filter { it.status == BillRadarStatus.UPCOMING || it.status == BillRadarStatus.OVERDUE }
        val overdueBills = sortedBills.count { it.status == BillRadarStatus.OVERDUE }

        val stripSummary = MoneyStripSummary(
            primaryCurrencyCode = thisMonthPrimary.currencyCode,
            primaryCurrencySymbol = thisMonthPrimary.symbol,
            thisMonthDebit = thisMonthPrimary.totalDebit,
            thisMonthDebitCount = thisMonthPrimary.debitCount,
            unpaidBillCount = unpaidBills.size,
            overdueBillCount = overdueBills,
            foreignCurrencyCount = thisMonthForeign.size
        )

        return MoneyRadarSnapshot(
            period = period,
            selectedAccountLast4 = selectedAccountLast4,
            primaryCurrencySummary = primarySummary,
            foreignCurrencySummaries = foreignSummaries,
            topMerchants = topMerchants,
            accountBreakdowns = accountBreakdowns,
            transactions = filteredTransactions,
            bills = sortedBills,
            recurringSubscriptions = recurringSubscriptions,
            thisMonthStrip = stripSummary,
            excludedTransactions = excludedTransactions,
            // All-time (not period / account filtered): a balance is "latest known", whatever the selected month.
            accountBalances = extractAccountBalances(eligible, nicknamesBySender, nowMillis),
            lifeAdmin = LifeAdminEngine.analyze(eligible, nicknamesBySender, nowMillis),
            thisMonthBudgetSpend = BudgetEngine.monthSpend(allTransactions, nowMillis)
        )
    }

    private val helplineRegex = Regex(
        """(?i)(?:call|helpline|customer\s*care|contact\s*(?:us)?|toll[\s-]*free|phone\s*banking)\D{0,25}(\+?\d[\d\s-]{6,15}\d)"""
    )
    private val tollFreeRegex = Regex("""\b(18[06]0[\s-]?\d{3}[\s-]?\d{3,4})\b""")

    /**
     * Recent INR debits (last [UNUSUAL_LOOKBACK_MS]) that are "unusual" against the user's own history: a large payment
     * (>= Rs 2,000 and 3x the usual) or a first payment of Rs 1,000+ to a merchant never paid in 180 days. Needs at
     * least 10 earlier debits, so a new install doesn't flag everything. Returns messageId -> (reason, helpline).
     */
    fun flagUnusualDebits(
        transactions: List<MoneyTransactionItem>,
        messages: List<SmsMessageEntity>,
        nowMillis: Long
    ): Map<Long, Pair<String, String?>> {
        val debits = transactions
            .filter { it.direction == MoneyDirection.DEBIT && it.currencyCode == "INR" }
            .sortedBy { it.timestampMillis }
        if (debits.size <= MIN_DEBIT_HISTORY) return emptyMap()
        val helplineByThread = HashMap<String, String?>()
        fun helplineFor(threadKey: String): String? = helplineByThread.getOrPut(threadKey) {
            // Only from a registered business header (e.g. AX-HDFCBK-T) and never from a message the scam check flags:
            // a fake "debited… not you? call 98xxxxxxxx" from a 10-digit number must not become a "Call bank" button.
            messages.asSequence()
                .filter { it.threadKey == threadKey && it.isIncoming }
                .filter { SenderDirectory.registeredSenderLabel(it.rawAddress) != null }
                .filterNot { ScamShieldDetector.assess(it.rawAddress, it.body, false, it.category).isSuspicious }
                .mapNotNull { msg ->
                    helplineRegex.find(msg.body)?.groupValues?.get(1) ?: tollFreeRegex.find(msg.body)?.groupValues?.get(1)
                }
                .map { it.trim() }
                .firstOrNull { number -> number.count { it.isDigit() } in 8..13 }
        }
        val result = HashMap<Long, Pair<String, String?>>()
        for ((index, tx) in debits.withIndex()) {
            if (tx.timestampMillis < nowMillis - UNUSUAL_LOOKBACK_MS) continue
            val history = debits.subList(0, index).filter { it.timestampMillis >= tx.timestampMillis - MERCHANT_MEMORY_MS }
            if (history.size < MIN_DEBIT_HISTORY) continue
            val amounts = history.map { it.amount }.sorted()
            val median = amounts[amounts.size / 2]
            val merchantKey = tx.merchant.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
            val isNewMerchant = merchantKey.length >= 3 && merchantKey != "unknown" &&
                history.none { it.merchant.lowercase(Locale.ROOT).filter { ch -> ch.isLetterOrDigit() } == merchantKey }
            val isLarge = tx.amount >= UNUSUAL_LARGE_MIN_INR && tx.amount >= UNUSUAL_LARGE_FACTOR * median
            val reason = when {
                isLarge && isNewMerchant -> "Large payment to a merchant you haven't paid before"
                isLarge -> "Much larger than your usual payments"
                isNewMerchant && tx.amount >= UNUSUAL_NEW_MERCHANT_MIN_INR -> "First payment to ${tx.merchant}"
                else -> null
            } ?: continue
            result[tx.messageId] = reason to helplineFor(tx.threadKey)
        }
        return result
    }

    /**
     * Latest balance per bank + account, newest first. Skips OTP messages and anything older than
     * [BALANCE_MAX_AGE_MS], so a closed account's months-old figure doesn't pose as current.
     */
    internal fun extractAccountBalances(
        newestFirst: List<SmsMessageEntity>,
        nicknamesBySender: Map<String, String>,
        nowMillis: Long
    ): List<AccountBalanceSnapshot> {
        val latestByAccount = LinkedHashMap<String, AccountBalanceSnapshot>()
        for (msg in newestFirst) {
            if (msg.category == SmsCategory.OTP || nowMillis - msg.timestampMillis > BALANCE_MAX_AGE_MS) continue
            val parsed = extractAvailableBalance(msg.body) ?: continue
            val bankLabel = resolveDisplaySender(msg, nicknamesBySender)
            val last4 = extractAccountLast4(msg.body)
            val key = "${canonicalBillerKey(bankLabel, msg.threadKey)}|$last4|${parsed.currencyCode}"
            if (key in latestByAccount) continue
            latestByAccount[key] = AccountBalanceSnapshot(
                bankLabel = bankLabel,
                accountLast4 = last4,
                currencyCode = parsed.currencyCode,
                currencySymbol = parsed.symbol,
                balance = parsed.amount,
                asOfMillis = msg.timestampMillis,
                messageId = msg.id,
                threadKey = msg.threadKey
            )
            if (latestByAccount.size >= MAX_BALANCE_ACCOUNTS) break
        }
        return latestByAccount.values.toList()
    }

    /**
     * "Avl Bal: INR 51,220.40", "Available balance in A/c XX1234 is Rs 5,000", "Clr Bal Rs.12,345.67",
     * "FASTag balance is Rs 120". Ignores minimum-balance notices, dues, outstanding amounts, loans and card limits.
     */
    internal fun extractAvailableBalance(body: String): ParsedMoneyAmount? {
        for (match in availableBalanceRegex.findAll(body)) {
            val contextStart = (match.range.first - BALANCE_CONTEXT_CHARS).coerceAtLeast(0)
            val context = body.substring(contextStart, match.range.first + match.groupValues[1].length)
                .lowercase(Locale.ROOT)
            if (balanceExclusionRegex.containsMatchIn(context)) continue
            val amountText = match.groupValues[3]
            if (amountText.startsWith("-")) continue
            val amount = amountText.replace(",", "").toDoubleOrNull() ?: continue
            val (code, symbol) = normalizeCurrency(match.groupValues[2])
            return ParsedMoneyAmount(currencyCode = code, symbol = symbol, amount = amount, rawText = match.value)
        }
        return null
    }

    private const val BALANCE_MAX_AGE_MS = 120L * 24L * 60L * 60L * 1000L
    private const val MAX_BALANCE_ACCOUNTS = 8
    private const val BALANCE_CONTEXT_CHARS = 20

    private fun statusSortOrder(status: BillRadarStatus): Int = when (status) {
        BillRadarStatus.OVERDUE -> 0
        BillRadarStatus.UPCOMING -> 1
        BillRadarStatus.LIKELY_PAID -> 2
        BillRadarStatus.PAID -> 3
    }

    private fun findMatchingPayment(
        billMsg: SmsMessageEntity,
        billerKey: String,
        accountLast4: String,
        billAmount: ParsedMoneyAmount,
        allTransactions: List<MoneyTransactionItem>,
        paymentConfirmations: List<Triple<String, ParsedMoneyAmount, SmsMessageEntity>>
    ): Pair<Long, Long>? {
        val windowEnd = billMsg.timestampMillis + 45L * DAY_MS
        val tolerance = maxOf(1.0, billAmount.amount * 0.01)

        // 1. Check explicit payment-confirmation SMS from same biller/thread
        for ((confirmKey, confirmAmt, confirmMsg) in paymentConfirmations) {
            if (confirmMsg.id == billMsg.id) continue
            if (confirmMsg.timestampMillis <= billMsg.timestampMillis || confirmMsg.timestampMillis > windowEnd) continue
            if (confirmAmt.currencyCode != billAmount.currencyCode) continue
            val sameBiller = confirmKey == billerKey || confirmMsg.threadKey == billMsg.threadKey
            if (sameBiller && abs(confirmAmt.amount - billAmount.amount) <= tolerance) {
                return confirmMsg.id to confirmMsg.timestampMillis
            }
        }

        // 2. Check subsequent Debit transactions with matching biller/merchant or card last-4 + matching amount
        for (tx in allTransactions) {
            if (tx.messageId == billMsg.id || tx.direction != MoneyDirection.DEBIT) continue
            if (tx.timestampMillis <= billMsg.timestampMillis || tx.timestampMillis > windowEnd) continue
            if (tx.currencyCode != billAmount.currencyCode) continue
            if (abs(tx.amount - billAmount.amount) > tolerance) continue

            val txBillerKey = canonicalBillerKey(tx.senderDisplay, tx.threadKey)
            val txMerchantKey = canonicalBillerKey(tx.merchant, tx.threadKey)
            val sameBiller = tx.threadKey == billMsg.threadKey ||
                txBillerKey == billerKey ||
                txMerchantKey == billerKey ||
                (billerKey.length >= 4 && txMerchantKey.length >= 4 &&
                    (txMerchantKey.contains(billerKey) || billerKey.contains(txMerchantKey)))
            val sameCard = accountLast4.isNotEmpty() && tx.accountLast4 == accountLast4
            if (sameBiller || sameCard) {
                return tx.messageId to tx.timestampMillis
            }
        }
        return null
    }

    private fun buildCurrencySummaries(
        transactions: List<MoneyTransactionItem>
    ): Pair<CurrencyTotalSummary, List<CurrencyTotalSummary>> {
        val grouped = LinkedHashMap<String, MutableList<MoneyTransactionItem>>()
        for (tx in transactions) {
            grouped.getOrPut(tx.currencyCode) { ArrayList() }.add(tx)
        }
        val summaries = grouped.map { (code, items) ->
            val symbol = items.first().currencySymbol
            var debit = 0.0
            var credit = 0.0
            var debitCount = 0
            var creditCount = 0
            for (item in items) {
                when (item.direction) {
                    MoneyDirection.DEBIT -> {
                        debit += item.amount
                        debitCount++
                    }
                    MoneyDirection.CREDIT -> {
                        credit += item.amount
                        creditCount++
                    }
                    MoneyDirection.INFO -> Unit
                }
            }
            CurrencyTotalSummary(code, symbol, debit, credit, debitCount, creditCount)
        }

        val inr = summaries.firstOrNull { it.currencyCode == "INR" }
            ?: CurrencyTotalSummary("INR", "₹", 0.0, 0.0, 0, 0)
        val foreign = summaries
            .filterNot { it.currencyCode == "INR" }
            .sortedByDescending { it.totalDebit + it.totalCredit }
        return inr to foreign
    }

    private fun buildTopMerchants(transactions: List<MoneyTransactionItem>): List<MerchantSpendSummary> {
        val debits = transactions.filter { it.direction == MoneyDirection.DEBIT && it.merchant.isNotBlank() }
        return debits
            .groupBy { "${it.merchant.lowercase(Locale.ROOT)}|${it.currencyCode}" }
            .values
            .map { group ->
                val rep = group.first()
                MerchantSpendSummary(
                    merchant = rep.merchant,
                    currencyCode = rep.currencyCode,
                    symbol = rep.currencySymbol,
                    totalDebit = group.sumOf { it.amount },
                    transactionCount = group.size,
                    latestTimestampMillis = group.maxOf { it.timestampMillis }
                )
            }
            .sortedWith(
                compareByDescending<MerchantSpendSummary> { it.currencyCode == "INR" }
                    .thenByDescending { it.totalDebit }
            )
            .take(8)
    }

    private fun buildAccountBreakdowns(transactions: List<MoneyTransactionItem>): List<AccountSpendSummary> {
        return transactions
            .filter { it.accountLast4.isNotBlank() }
            .groupBy { "${it.accountLast4}|${it.currencyCode}" }
            .values
            .map { group ->
                val rep = group.first()
                AccountSpendSummary(
                    accountLast4 = rep.accountLast4,
                    currencyCode = rep.currencyCode,
                    symbol = rep.currencySymbol,
                    totalDebit = group.filter { it.direction == MoneyDirection.DEBIT }.sumOf { it.amount },
                    totalCredit = group.filter { it.direction == MoneyDirection.CREDIT }.sumOf { it.amount },
                    transactionCount = group.size
                )
            }
            .sortedByDescending { it.totalDebit + it.totalCredit }
    }

    private fun detectRecurringSubscriptions(
        allTransactions: List<MoneyTransactionItem>,
        allBills: List<BillRadarItem>
    ): List<RecurringSubscriptionSummary> {
        data class Entry(
            val key: String,
            val title: String,
            val currencyCode: String,
            val symbol: String,
            val amount: Double,
            val timestampMillis: Long,
            val threadKey: String,
            val messageId: Long
        )

        val entries = ArrayList<Entry>()
        val seenIds = HashSet<Long>()
        for (bill in allBills) {
            val amt = bill.amount ?: continue
            if (seenIds.add(bill.messageId)) {
                entries.add(
                    Entry(
                        key = "${canonicalBillerKey(bill.billerTitle, bill.threadKey)}|${bill.currencyCode}",
                        title = bill.billerTitle,
                        currencyCode = bill.currencyCode,
                        symbol = bill.currencySymbol,
                        amount = amt,
                        timestampMillis = bill.billReceivedMillis,
                        threadKey = bill.threadKey,
                        messageId = bill.messageId
                    )
                )
            }
        }
        for (tx in allTransactions) {
            if (tx.direction != MoneyDirection.DEBIT) continue
            if (seenIds.add(tx.messageId)) {
                entries.add(
                    Entry(
                        key = "${canonicalBillerKey(tx.merchant, tx.threadKey)}|${tx.currencyCode}",
                        title = tx.merchant,
                        currencyCode = tx.currencyCode,
                        symbol = tx.currencySymbol,
                        amount = tx.amount,
                        timestampMillis = tx.timestampMillis,
                        threadKey = tx.threadKey,
                        messageId = tx.messageId
                    )
                )
            }
        }

        val result = ArrayList<RecurringSubscriptionSummary>()
        for ((key, group) in entries.groupBy { it.key }) {
            if (group.size < 2) continue
            val sorted = group.sortedBy { it.timestampMillis }
            val intervalsDays = ArrayList<Double>()
            for (i in 1 until sorted.size) {
                val deltaDays = (sorted[i].timestampMillis - sorted[i - 1].timestampMillis).toDouble() / DAY_MS.toDouble()
                if (deltaDays >= 18.0) {
                    intervalsDays.add(deltaDays)
                }
            }
            if (intervalsDays.isEmpty()) continue
            val avgInterval = intervalsDays.average().toInt().coerceIn(20, 366)
            if (avgInterval > 100) continue // Monthly / bi-monthly / quarterly recurring cadence

            val latest = sorted.last()
            val medianAmt = sorted.map { it.amount }.sorted()[sorted.size / 2]
            val consistentAmounts = sorted.count { abs(it.amount - medianAmt) <= maxOf(50.0, medianAmt * 0.25) }
            if (consistentAmounts < 2) continue

            result.add(
                RecurringSubscriptionSummary(
                    billerKey = key,
                    billerTitle = latest.title,
                    currencyCode = latest.currencyCode,
                    symbol = latest.symbol,
                    typicalAmount = latest.amount,
                    occurrenceCount = sorted.size,
                    averageIntervalDays = avgInterval,
                    lastSeenMillis = latest.timestampMillis,
                    nextExpectedMillis = latest.timestampMillis + avgInterval.toLong() * DAY_MS,
                    latestThreadKey = latest.threadKey,
                    latestMessageId = latest.messageId
                )
            )
        }
        return result.sortedByDescending { it.typicalAmount }
    }

    @Volatile
    private var attachedIntentClassifier: LiteRtSmsIntentClassifier? = null

    private const val LITERT_FUTURE_PREDEBIT_CONFIDENCE = 0.85f

    // scripts/train_sms_intent_litert.py refuses to export a model that gives a held-out real bill this much.
    internal const val MODEL_RECEIPT_OVERRULE_CONFIDENCE = 0.85f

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

    /** The on-device model is confident [body] is a receipt, credit, investment, mandate set-up or ad: not a bill. */
    internal fun modelSaysSettled(body: String): Boolean {
        val pred = attachedIntentClassifier?.classify("", body) ?: return false
        return pred.probabilityOf(SmsSemanticIntent.SETTLED) >= MODEL_RECEIPT_OVERRULE_CONFIDENCE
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

    internal fun extractDueDateMillis(body: String, referenceTimestampMillis: Long): Long? {
        val chips = SmartEntityExtractor.extract(
            rawAddress = "",
            body = body,
            category = SmsCategory.TRANSACTIONAL,
            messageTimestampMillis = referenceTimestampMillis
        )
        chips.firstOrNull { it.eventStartMillis != null }?.eventStartMillis?.let { return it }
        return extractScheduledDateMillis(body, referenceTimestampMillis)
    }

    private fun extractScheduledDateMillis(body: String, referenceTimestampMillis: Long): Long? {
        scheduledNumericDateRegex.find(body)?.let { m ->
            val p1 = m.groupValues[1].toIntOrNull() ?: return@let
            val p2 = m.groupValues[2].toIntOrNull() ?: return@let
            val rawYear = m.groupValues[3].toIntOrNull() ?: return@let
            val year = if (rawYear < 100) 2000 + rawYear else rawYear
            val (day, month) = if (p2 in 1..12 && p1 in 1..31) {
                p1 to p2
            } else if (p1 in 1..12 && p2 in 1..31) {
                p2 to p1
            } else {
                return@let
            }
            return buildMidnightMillis(year, month, day)
        }
        scheduledMonthNameDateRegex.find(body)?.let { m ->
            val day = m.groupValues[1].toIntOrNull()?.takeIf { it in 1..31 } ?: return@let
            val month = parseShortMonth(m.groupValues[2]) ?: return@let
            val refCal = Calendar.getInstance().apply { timeInMillis = referenceTimestampMillis }
            val rawYear = m.groupValues[3].toIntOrNull()
            val year = when {
                rawYear == null -> refCal.get(Calendar.YEAR)
                rawYear < 100 -> 2000 + rawYear
                else -> rawYear
            }
            val built = buildMidnightMillis(year, month, day) ?: return@let
            // "auto-debited on 02 Jan" sent on 28 Dec means next January, not 11 months ago (which would show
            // the bill as overdue and hide the upcoming AutoPay debit).
            val rolloverSlackMillis = 7L * DAY_MS
            return if (rawYear == null && built < referenceTimestampMillis - rolloverSlackMillis) {
                buildMidnightMillis(year + 1, month, day)
            } else {
                built
            }
        }
        return null
    }

    private fun parseShortMonth(token: String): Int? = when (token.lowercase(Locale.ROOT).take(3)) {
        "jan" -> 1
        "feb" -> 2
        "mar" -> 3
        "apr" -> 4
        "may" -> 5
        "jun" -> 6
        "jul" -> 7
        "aug" -> 8
        "sep" -> 9
        "oct" -> 10
        "nov" -> 11
        "dec" -> 12
        else -> null
    }

    private fun buildMidnightMillis(year: Int, month1Based: Int, day: Int): Long? {
        if (year !in 2000..2100 || month1Based !in 1..12 || day !in 1..31) return null
        return runCatching {
            Calendar.getInstance().apply {
                isLenient = false
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, month1Based - 1)
                set(Calendar.DAY_OF_MONTH, day)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }.getOrNull()
    }

    private fun resolveDisplaySender(
        msg: SmsMessageEntity,
        nicknamesBySender: Map<String, String>
    ): String {
        val nick = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
            ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)]
        return nick?.takeIf { it.isNotBlank() }
            ?: msg.contactName?.takeIf { it.isNotBlank() }
            ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
    }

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

    private fun canonicalBillerKey(label: String, fallbackThreadKey: String): String {
        val strippedTrai = label.trim()
            .replace(Regex("""^(?i)[a-z]{2}[-_]+"""), "")
            .replace(Regex("""(?i)[-_]+[stpg]$"""), "")
        val cleaned = strippedTrai
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
            .replace(Regex("\\b(?:bank|card|credit|debit|bill|due|limited|ltd|india|pvt)\\b"), "")
            .replace(Regex("\\s+"), "")
        return cleaned.ifBlank { PowerSearchMatcher.canonicalKey(fallbackThreadKey) }
    }
}

private const val MIN_DEBIT_HISTORY = 10
private const val UNUSUAL_LOOKBACK_MS = 60L * 24L * 60L * 60L * 1000L
private const val MERCHANT_MEMORY_MS = 180L * 24L * 60L * 60L * 1000L
private const val UNUSUAL_LARGE_MIN_INR = 2_000.0
private const val UNUSUAL_LARGE_FACTOR = 3.0
private const val UNUSUAL_NEW_MERCHANT_MIN_INR = 1_000.0

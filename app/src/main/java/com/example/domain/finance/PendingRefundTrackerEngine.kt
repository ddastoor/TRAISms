package com.example.domain.finance

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import java.util.Locale
import kotlin.math.abs

enum class PendingRefundStatus(val label: String) {
    PENDING("Pending"),
    OVERDUE("Overdue (>7d)"),
    CREDITED("Credited")
}

data class PendingRefundItem(
    val id: String,
    val sourceMessage: SmsMessageEntity,
    val merchantTitle: String,
    val amount: Double,
    val currencyCode: String,
    val currencySymbol: String,
    val orderRef: String?,
    val initiatedAtMillis: Long,
    val status: PendingRefundStatus,
    val daysElapsed: Int,
    val matchedCreditMessage: SmsMessageEntity? = null,
    val isManuallyMarkedCredited: Boolean = false
)

data class PendingRefundSnapshot(
    val items: List<PendingRefundItem>,
    val pendingCount: Int,
    val overdueCount: Int,
    val creditedCount: Int,
    val totalPendingInr: Double
) {
    val activeCount: Int get() = pendingCount + overdueCount
}

/**
 * 100% offline Pending Refund Tracker (Feature #10):
 * - Detects merchant/bank refund-initiated SMS (e.g., "Refund of Rs 1,499 initiated, will reflect in 5-7 days").
 * - Auto-matches subsequent bank/card credit SMS for the same currency & amount (±1% or ≤ ₹2 tolerance)
 *   within 14 days of initiation and marks the refund `CREDITED`.
 * - Flags unmatched refunds older than 7 calendar days as `OVERDUE`.
 */
object PendingRefundTrackerEngine {

    const val OVERDUE_DAYS_THRESHOLD = 7
    const val OVERDUE_MILLIS = OVERDUE_DAYS_THRESHOLD * 24L * 60L * 60L * 1000L
    const val CREDIT_MATCH_WINDOW_MILLIS = 14L * 24L * 60L * 60L * 1000L
    const val OVERRIDE_CREDITED = "CREDITED"
    const val OVERRIDE_DISMISSED = "DISMISSED"

    private val amountRegex = Regex(
        """(?i)(?:₹|rs\.?|inr|usd|\$|eur|€|gbp|£)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    )
    private val refundInitiatedRegex = Regex(
        """(?i)\b(?:refund(?:\s+of)?|return\s+refund|cancellation\s+refund|reversal)\b.{0,80}\b(?:initiated|processed|processing|approved|triggered|will\s+be\s+(?:credited|refunded|processed)|reflect\s+in|within\s+\d+\s*[-–to]*\s*\d*\s*(?:business|working)?\s*days)\b"""
    )
    private val reverseInitiatedRegex = Regex(
        """(?i)\b(?:initiated|processed|approved)\b.{0,45}\brefund\b"""
    )
    private val creditSignalRegex = Regex(
        """(?i)\b(?:credited|has\s+been\s+credited|received\s+in\s+(?:your\s+)?(?:a/c|acct|account)|refund\s+credited|reversed\s+to\s+(?:your\s+)?(?:a/c|card|account)|credited\s+back)\b"""
    )
    private val futureCreditPhraseRegex = Regex(
        """(?i)\b(?:will\s+be\s+credited|will\s+reflect|to\s+be\s+credited|expected\s+within|within\s+\d+\s*[-–to]*\s*\d*\s*(?:business|working)?\s*days)\b"""
    )
    private val orderRefRegex = Regex(
        """(?i)\b(?:order|ord|booking|ref|reference|txn|ticket)\s*(?:id|no\.?|number|#|:)?\s*[:#-]?\s*(?=[A-Z0-9-]*\d)([A-Z0-9-]{5,24})\b"""
    )

    private fun extractCurrencyAndAmount(body: String): Triple<Double, String, String>? {
        MoneyAndBillAnalyticsEngine.parsePrimaryAmount(body)?.let { parsed ->
            if (parsed.amount > 0.0) {
                return Triple(parsed.amount, parsed.currencyCode, parsed.symbol)
            }
        }
        val m = amountRegex.find(body) ?: return null
        val full = m.value.lowercase(Locale.ROOT)
        val rawNum = m.groupValues[1].replace(",", "")
        val amount = rawNum.toDoubleOrNull() ?: return null
        if (amount <= 0.0) return null
        val (code, symbol) = when {
            full.startsWith("usd") || full.startsWith("$") -> "USD" to "$"
            full.startsWith("eur") || full.startsWith("€") -> "EUR" to "€"
            full.startsWith("gbp") || full.startsWith("£") -> "GBP" to "£"
            else -> "INR" to "₹"
        }
        return Triple(amount, code, symbol)
    }

    private fun isRefundInitiatedMessage(body: String): Boolean {
        if (!body.contains("refund", ignoreCase = true) && !body.contains("reversal", ignoreCase = true)) {
            return false
        }
        if (isActualCreditConfirmation(body)) {
            return false
        }
        if (refundInitiatedRegex.containsMatchIn(body) || reverseInitiatedRegex.containsMatchIn(body)) {
            return true
        }
        return body.contains("refund", ignoreCase = true) && futureCreditPhraseRegex.containsMatchIn(body)
    }

    private fun isActualCreditConfirmation(body: String): Boolean {
        if (futureCreditPhraseRegex.containsMatchIn(body)) return false
        return creditSignalRegex.containsMatchIn(body)
    }

    private fun amountsMatch(expected: Double, candidate: Double): Boolean {
        val diff = abs(expected - candidate)
        val tolerance = maxOf(2.0, expected * 0.01)
        return diff <= tolerance
    }

    fun analyze(
        messages: List<SmsMessageEntity>,
        overridesByMessageId: Map<Long, String> = emptyMap(),
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): PendingRefundSnapshot {
        val eligible = messages.filter { msg ->
            !msg.isTrashed &&
                !msg.isHiddenReaction &&
                msg.isIncoming &&
                msg.category != SmsCategory.PROMOTIONAL &&
                msg.body.isNotBlank()
        }.sortedBy { it.timestampMillis }

        // Index actual credit confirmations for fast matching
        data class CreditCandidate(
            val message: SmsMessageEntity,
            val amount: Double,
            val currencyCode: String
        )

        val creditCandidates = eligible.mapNotNull { msg ->
            if (!isActualCreditConfirmation(msg.body)) return@mapNotNull null
            val parsed = extractCurrencyAndAmount(msg.body) ?: return@mapNotNull null
            CreditCandidate(msg, parsed.first, parsed.second)
        }
        val consumedCreditIds = HashSet<Long>()

        val items = mutableListOf<PendingRefundItem>()
        for (msg in eligible) {
            if (overridesByMessageId[msg.id] == OVERRIDE_DISMISSED) continue
            if (!isRefundInitiatedMessage(msg.body)) continue
            val parsed = extractCurrencyAndAmount(msg.body) ?: continue
            val (amount, currencyCode, currencySymbol) = parsed

            val manualCredited = overridesByMessageId[msg.id] == OVERRIDE_CREDITED
            val matchedCredit = if (manualCredited) {
                null
            } else {
                creditCandidates.firstOrNull { cand ->
                    cand.message.id != msg.id &&
                        cand.message.id !in consumedCreditIds &&
                        cand.currencyCode == currencyCode &&
                        cand.message.timestampMillis >= msg.timestampMillis &&
                        (cand.message.timestampMillis - msg.timestampMillis) <= CREDIT_MATCH_WINDOW_MILLIS &&
                        amountsMatch(amount, cand.amount)
                }
            }
            if (matchedCredit != null) {
                consumedCreditIds += matchedCredit.message.id
            }

            val elapsedMillis = (nowMillis - msg.timestampMillis).coerceAtLeast(0L)
            val daysElapsed = (elapsedMillis / (24L * 60L * 60L * 1000L)).toInt()
            val status = when {
                manualCredited || matchedCredit != null -> PendingRefundStatus.CREDITED
                elapsedMillis >= OVERDUE_MILLIS -> PendingRefundStatus.OVERDUE
                else -> PendingRefundStatus.PENDING
            }

            val merchant = nicknamesBySender[msg.threadKey]
                ?: msg.contactName?.takeIf { it.isNotBlank() }
                ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress)
            val orderRef = orderRefRegex.find(msg.body)?.groupValues?.getOrNull(1)

            items += PendingRefundItem(
                id = "refund_${msg.id}",
                sourceMessage = msg,
                merchantTitle = merchant,
                amount = amount,
                currencyCode = currencyCode,
                currencySymbol = currencySymbol,
                orderRef = orderRef,
                initiatedAtMillis = msg.timestampMillis,
                status = status,
                daysElapsed = daysElapsed,
                matchedCreditMessage = matchedCredit?.message,
                isManuallyMarkedCredited = manualCredited
            )
        }

        // Order: OVERDUE first, then PENDING, then CREDITED (newest first within each bucket)
        val sorted = items.sortedWith(
            compareBy<PendingRefundItem> {
                when (it.status) {
                    PendingRefundStatus.OVERDUE -> 0
                    PendingRefundStatus.PENDING -> 1
                    PendingRefundStatus.CREDITED -> 2
                }
            }.thenByDescending { it.initiatedAtMillis }
        )

        val pendingCount = sorted.count { it.status == PendingRefundStatus.PENDING }
        val overdueCount = sorted.count { it.status == PendingRefundStatus.OVERDUE }
        val creditedCount = sorted.count { it.status == PendingRefundStatus.CREDITED }
        val totalPendingInr = sorted
            .filter { it.status != PendingRefundStatus.CREDITED && it.currencyCode == "INR" }
            .sumOf { it.amount }

        return PendingRefundSnapshot(
            items = sorted,
            pendingCount = pendingCount,
            overdueCount = overdueCount,
            creditedCount = creditedCount,
            totalPendingInr = totalPendingInr
        )
    }
}

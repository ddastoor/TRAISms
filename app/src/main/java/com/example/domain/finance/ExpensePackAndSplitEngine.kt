package com.example.domain.finance

import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ExportableMessage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ExpensePackItem(
    val messageId: Long,
    val timestampMillis: Long,
    val merchant: String,
    val currencyCode: String,
    val symbol: String,
    val amount: Double,
    val accountLast4: String,
    val referenceId: String,
    val snippet: String,
    val sourceMessage: SmsMessageEntity
)

data class ExpensePackSummary(
    val title: String,
    val items: List<ExpensePackItem>,
    val primaryCurrencyCode: String,
    val primaryCurrencySymbol: String,
    val totalPrimaryAmount: Double,
    val splitWays: Int,
    val perPersonShare: Double
)

/**
 * 100% offline Expense / Trip Pack & Bill Split builder.
 * Works on transactions selected from Money & Bills OR arbitrary messages selected from a Thread.
 */
object ExpensePackAndSplitEngine {

    fun fromTransactions(
        transactions: List<MoneyTransactionItem>,
        title: String = "Expense Pack",
        splitWays: Int = 2
    ): ExpensePackSummary {
        val items = transactions
            .sortedBy { it.timestampMillis }
            .map { tx ->
                ExpensePackItem(
                    messageId = tx.messageId,
                    timestampMillis = tx.timestampMillis,
                    merchant = tx.merchant,
                    currencyCode = tx.currencyCode,
                    symbol = tx.currencySymbol,
                    amount = tx.amount,
                    accountLast4 = tx.accountLast4,
                    referenceId = tx.referenceId,
                    snippet = tx.snippet,
                    sourceMessage = tx.sourceMessage
                )
            }
        return buildSummary(items, title, splitWays)
    }

    fun fromMessages(
        messages: List<SmsMessageEntity>,
        title: String = "Expense Pack",
        splitWays: Int = 2
    ): ExpensePackSummary {
        val items = messages
            .sortedBy { it.timestampMillis }
            .mapNotNull { msg ->
                val parsed = MoneyAndBillAnalyticsEngine.extractPrimaryAmount(msg.body) ?: return@mapNotNull null
                if (parsed.amount <= 0.0) return@mapNotNull null
                ExpensePackItem(
                    messageId = msg.id,
                    timestampMillis = msg.timestampMillis,
                    merchant = MoneyAndBillAnalyticsEngine.extractMerchant(msg.body)
                        .ifBlank { msg.contactName?.takeIf { it.isNotBlank() } ?: msg.rawAddress },
                    currencyCode = parsed.currencyCode,
                    symbol = parsed.symbol,
                    amount = parsed.amount,
                    accountLast4 = MoneyAndBillAnalyticsEngine.extractAccountLast4(msg.body),
                    referenceId = MoneyAndBillAnalyticsEngine.extractReferenceId(msg.body),
                    snippet = msg.body.replace('\n', ' ').trim().take(120),
                    sourceMessage = msg
                )
            }
        return buildSummary(items, title, splitWays)
    }

    private fun buildSummary(
        items: List<ExpensePackItem>,
        title: String,
        splitWays: Int
    ): ExpensePackSummary {
        val safeSplit = splitWays.coerceIn(1, 50)
        val primaryCode = items
            .groupingBy { it.currencyCode }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?: "INR"
        val primarySymbol = items.firstOrNull { it.currencyCode == primaryCode }?.symbol ?: "₹"
        val total = items
            .filter { it.currencyCode == primaryCode }
            .sumOf { it.amount }
        val share = if (safeSplit > 0) total / safeSplit else total

        return ExpensePackSummary(
            title = title.trim().ifEmpty { "Expense Pack" },
            items = items,
            primaryCurrencyCode = primaryCode,
            primaryCurrencySymbol = primarySymbol,
            totalPrimaryAmount = total,
            splitWays = safeSplit,
            perPersonShare = share
        )
    }

    /**
     * Builds a clean, GSM-7-friendly SMS bill split breakdown ready to copy or share via SMS/Gmail.
     */
    fun formatSplitSmsText(summary: ExpensePackSummary): String {
        val dateFmt = SimpleDateFormat("dd MMM", Locale.US)
        val currencyLabel = if (summary.primaryCurrencyCode == "INR") "Rs." else "${summary.primaryCurrencyCode} "
        val sb = StringBuilder()
        val primaryCount = summary.items.count { it.currencyCode == summary.primaryCurrencyCode }
        val foreignCount = summary.items.size - primaryCount
        sb.append(summary.title).append(" - Expense Split\n")
        sb.append("Total: ").append(currencyLabel).append(formatPlainAmount(summary.totalPrimaryAmount))
        if (foreignCount == 0) {
            sb.append(" (").append(summary.items.size).append(" item")
            if (summary.items.size != 1) sb.append('s')
            sb.append(")\n")
        } else {
            sb.append(" (").append(primaryCount).append(' ').append(summary.primaryCurrencyCode).append(" item")
            if (primaryCount != 1) sb.append('s')
            sb.append("; ").append(foreignCount).append(" other-currency item")
            if (foreignCount != 1) sb.append('s')
            sb.append(" excluded from total)\n")
        }
        if (summary.splitWays > 1) {
            sb.append("Split ").append(summary.splitWays).append(" ways: ")
            sb.append(currencyLabel).append(formatPlainAmount(summary.perPersonShare)).append(" each\n")
        }
        if (summary.items.isNotEmpty()) {
            sb.append("---\n")
            summary.items.forEachIndexed { idx, item ->
                val itemCurr = if (item.currencyCode == "INR") "Rs." else "${item.currencyCode} "
                sb.append(idx + 1).append(". ")
                sb.append(dateFmt.format(Date(item.timestampMillis))).append(" - ")
                sb.append(item.merchant).append(": ")
                sb.append(itemCurr).append(formatPlainAmount(item.amount))
                if (idx < summary.items.lastIndex) sb.append('\n')
            }
        }
        return sb.toString()
    }

    fun toExportableMessages(summary: ExpensePackSummary): List<ExportableMessage> {
        return summary.items.map { item ->
            ExportableMessage(
                id = item.messageId,
                timestampMillis = item.timestampMillis,
                rawAddress = item.sourceMessage.rawAddress,
                contactName = item.merchant,
                nickname = null,
                category = item.sourceMessage.category,
                isIncoming = item.sourceMessage.isIncoming,
                extractedOtp = null,
                body = item.sourceMessage.body,
                mmsSubject = item.sourceMessage.mmsSubject
            )
        }
    }

    private fun formatPlainAmount(amount: Double): String {
        val rounded = kotlin.math.round(amount * 100.0) / 100.0
        return if (rounded % 1.0 == 0.0) {
            String.format(Locale.US, "%,.0f", rounded)
        } else {
            String.format(Locale.US, "%,.2f", rounded)
        }
    }
}

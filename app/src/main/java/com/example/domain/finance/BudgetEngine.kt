package com.example.domain.finance

import java.util.Calendar
import java.util.Locale

/** Spending categories the user can budget for (from merchants in their own bank SMS). */
enum class BudgetCategory(val label: String, private val keywords: List<String>) {
    FOOD_DELIVERY(
        "Food delivery",
        listOf("swiggy", "zomato", "eatsure", "dominos", "domino's", "pizza hut", "kfc", "mcdonald", "faasos", "box8", "eatfit")
    ),
    SHOPPING(
        "Shopping",
        listOf(
            "amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "tata cliq", "tatacliq", "snapdeal", "croma",
            "reliance digital", "decathlon", "ikea", "lenskart", "firstcry"
        )
    ),
    FUEL(
        "Fuel",
        listOf(
            "hpcl", "hp petrol", "bpcl", "bharat petroleum", "iocl", "indian oil", "indianoil", "shell", "nayara",
            "petrol", "diesel", "fuel", "filling station", "petroleum"
        )
    );

    fun matches(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        return keywords.any { lower.contains(it) }
    }
}

/** How far a month's spending has got against its budget. */
data class BudgetProgress(
    val category: BudgetCategory,
    val spent: Double,
    val limit: Double
) {
    val fraction: Float get() = if (limit <= 0.0) 0f else (spent / limit).toFloat()
}

object BudgetEngine {

    const val ALERT_AT_PERCENT = 80
    const val ALERT_FULL_PERCENT = 100

    /** Which budget a debit belongs to, from its merchant first, then the SMS text. */
    fun categorize(tx: MoneyTransactionItem): BudgetCategory? =
        BudgetCategory.entries.firstOrNull { it.matches(tx.merchant) }
            ?: BudgetCategory.entries.firstOrNull { it.matches(tx.snippet) }

    /** This calendar month's INR debits per budget category. */
    fun monthSpend(transactions: List<MoneyTransactionItem>, nowMillis: Long = System.currentTimeMillis()): Map<BudgetCategory, Double> {
        val monthStart = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val totals = HashMap<BudgetCategory, Double>()
        for (tx in transactions) {
            if (tx.direction != MoneyDirection.DEBIT || tx.currencyCode != "INR") continue
            if (tx.timestampMillis !in monthStart..nowMillis) continue
            val category = categorize(tx) ?: continue
            totals[category] = (totals[category] ?: 0.0) + tx.amount
        }
        return totals
    }

    /** The highest alert threshold reached (0, 80 or 100). */
    fun thresholdReached(spent: Double, limit: Double): Int = when {
        limit <= 0.0 -> 0
        spent >= limit -> ALERT_FULL_PERCENT
        spent >= limit * ALERT_AT_PERCENT / 100.0 -> ALERT_AT_PERCENT
        else -> 0
    }

    /** "2026-12" for the month containing [nowMillis] (keys "already alerted this month"). */
    fun monthKey(nowMillis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return String.format(Locale.US, "%04d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }
}

package com.example.domain.automation

import com.example.data.crypto.NotABillRule
import com.example.data.db.BillPaymentStateEntity
import com.example.data.db.ParcelDeliveryStateEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.domain.finance.BillRadarStatus
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyPeriod
import com.example.domain.travel.TripsAndParcelsEngine

data class DailyDigestSummary(
    val todayDebitInr: Double,
    val todayDebitCount: Int,
    val billsAttentionCount: Int,
    val overdueBillCount: Int,
    val activeParcelCount: Int,
    val outForDeliveryCount: Int,
    val upcomingTripCount: Int,
    val pendingReminderCount: Int,
    val unreadPersonalCount: Int
) {
    val hasHighlights: Boolean
        get() = todayDebitCount > 0 ||
            billsAttentionCount > 0 ||
            activeParcelCount > 0 ||
            upcomingTripCount > 0 ||
            pendingReminderCount > 0 ||
            unreadPersonalCount > 0
}

/**
 * 100% offline synthesizer that builds the Daily Evening Digest from on-device SQLCipher data
 * (spend over last 24h, unpaid/overdue bills, active parcels, upcoming trips, reminders, and unread Personal).
 */
object DailyDigestEngine {

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun buildDigest(
        messages: List<SmsMessageEntity>,
        billStates: Map<Long, BillPaymentStateEntity>,
        parcelStates: Map<Long, ParcelDeliveryStateEntity>,
        pendingReminders: List<SmsReminderEntity>,
        nowMillis: Long = System.currentTimeMillis(),
        notABillRules: List<NotABillRule> = emptyList()
    ): DailyDigestSummary {
        val nonTrashed = messages.filter { !it.isTrashed && !it.isHiddenReaction }
        val cutoff24h = nowMillis - DAY_MS

        val moneySnap = MoneyAndBillAnalyticsEngine.analyze(
            messages = nonTrashed,
            paymentStates = billStates,
            period = MoneyPeriod.LAST_90_DAYS,
            nowMillis = nowMillis,
            notABillRules = notABillRules
        )
        val last24hDebits = moneySnap.transactions.filter { tx ->
            tx.direction == MoneyDirection.DEBIT &&
                tx.currencyCode == "INR" &&
                tx.timestampMillis in cutoff24h..nowMillis
        }
        val todayDebitInr = last24hDebits.sumOf { it.amount }
        val overdueBills = moneySnap.bills.count { it.status == BillRadarStatus.OVERDUE }
        val unpaidBills = moneySnap.bills.count {
            it.status == BillRadarStatus.OVERDUE || it.status == BillRadarStatus.UPCOMING
        }

        val tripsSnap = TripsAndParcelsEngine.analyze(
            messages = nonTrashed,
            deliveryStates = parcelStates,
            nowMillis = nowMillis
        )

        val unreadPersonal = nonTrashed.count { msg ->
            !msg.isArchived &&
                msg.isIncoming &&
                !msg.isRead &&
                msg.category == SmsCategory.PERSONAL
        }

        return DailyDigestSummary(
            todayDebitInr = todayDebitInr,
            todayDebitCount = last24hDebits.size,
            billsAttentionCount = unpaidBills,
            overdueBillCount = overdueBills,
            activeParcelCount = tripsSnap.stripSummary.activeParcelCount,
            outForDeliveryCount = tripsSnap.stripSummary.outForDeliveryCount,
            upcomingTripCount = tripsSnap.stripSummary.upcomingTripCount,
            pendingReminderCount = pendingReminders.size,
            unreadPersonalCount = unreadPersonal
        )
    }

    fun formatNotificationContent(
        digest: DailyDigestSummary,
        redactForAppLock: Boolean
    ): Pair<String, String> {
        if (redactForAppLock) {
            return "MySms Daily Digest" to "Your offline daily summary is ready. Unlock MySms to view spend, bills, parcels, and reminders."
        }
        val lines = ArrayList<String>()
        if (digest.todayDebitCount > 0) {
            val formatted = MoneyAndBillAnalyticsEngine.formatMoney(digest.todayDebitInr, "INR", "₹")
            lines.add("Spend (24h): $formatted (${digest.todayDebitCount} debit${if (digest.todayDebitCount == 1) "" else "s"})")
        }
        if (digest.billsAttentionCount > 0) {
            val overdueSuffix = if (digest.overdueBillCount > 0) " (${digest.overdueBillCount} overdue)" else ""
            lines.add("Bills due: ${digest.billsAttentionCount}$overdueSuffix")
        }
        if (digest.activeParcelCount > 0) {
            val outSuffix = if (digest.outForDeliveryCount > 0) " (${digest.outForDeliveryCount} out today)" else ""
            lines.add("Active parcels: ${digest.activeParcelCount}$outSuffix")
        }
        if (digest.upcomingTripCount > 0) {
            lines.add("Upcoming trips: ${digest.upcomingTripCount}")
        }
        if (digest.pendingReminderCount > 0) {
            lines.add("Pending reminders: ${digest.pendingReminderCount}")
        }
        if (digest.unreadPersonalCount > 0) {
            lines.add("Unread Personal SMS: ${digest.unreadPersonalCount}")
        }
        val body = if (lines.isEmpty()) {
            "All caught up — no pending bills, parcels, or reminders today."
        } else {
            lines.joinToString("\n")
        }
        return "MySms Daily Digest" to body
    }
}

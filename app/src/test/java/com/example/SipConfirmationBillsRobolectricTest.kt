package com.example

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.finance.BillRadarStatus
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.domain.finance.SubscriptionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

/**
 * A processed SIP instalment ("... is processed @NAV ... units are allotted") is a receipt, not a bill: it showed as
 * an "Upcoming" bill notice on the owner's Bills tab the day after it was paid, and as a subscription named
 * "Rs. 4999.75 is processed @NAV of Rs. 159". SIP reminders that money *will* be taken stay bills.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SipConfirmationBillsRobolectricTest {

    private val now = 1_765_500_000_000L // 12 Dec 2025
    private val day = 24L * 60L * 60L * 1000L

    private fun sms(id: Long, body: String, at: Long, address: String = "VM-QNTAMC-S") = SmsMessageEntity(
        id = id,
        threadKey = address.replace('-', '_'),
        rawAddress = address,
        body = body,
        bodySha256 = "sip_$id",
        timestampMillis = at,
        isIncoming = true,
        isRead = true,
        category = SmsCategory.SERVICE
    )

    private fun processed(amount: String, nav: String, units: String) =
        "Dear Investor, Your SIP installment in Folio-XXXXXXX9784 under quant Multi Asset Allocation Fund - Regular " +
            "Plan for Rs. $amount is processed @NAV of Rs. $nav and $units units are allotted. Rgds,quant Mutual Fund."

    @Test
    fun processedSipInstalmentIsNotABill() {
        val msg = sms(1, processed("4999.75", "159.7725", "31.293"), now - day)
        val money = MoneyAndBillAnalyticsEngine.analyze(listOf(msg), emptyMap(), nowMillis = now)
        assertTrue("a processed SIP is not a bill: ${money.bills}", money.bills.isEmpty())
    }

    @Test
    fun processedSipsAreOneMonthlySipNamedAfterTheFund() {
        val messages = listOf(
            sms(1, processed("4999.75", "159.7725", "31.293"), now - day),
            sms(2, processed("4999.75", "152.4410", "32.798"), now - 31 * day)
        )
        val subs = SubscriptionAndAutoPayEngine.analyze(messages, nowMillis = now).subscriptions
        val sip = subs.single()
        assertEquals("quant Multi Asset Allocation Fund", sip.billerTitle)
        assertEquals(SubscriptionKind.EMI_OR_SIP, sip.kind)
        assertEquals(2, sip.occurrenceCount)
    }

    @Test
    fun sipReminderThatMoneyWillBeTakenStaysAnUpcomingBill() {
        val due = Calendar.getInstance().apply {
            timeInMillis = now + 2 * day
        }
        val date = "%02d-%02d-%04d".format(
            due.get(Calendar.DAY_OF_MONTH),
            due.get(Calendar.MONTH) + 1,
            due.get(Calendar.YEAR)
        )
        val reminder = sms(
            3,
            "SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on $date. Pls ensure sufficient " +
                "fund in Ac X2001.",
            now - day,
            address = "VM-BSESTR-S"
        )
        val dueNotice = sms(4, "Your SIP installment of Rs 5,000 for folio 1234 is due on $date.", now - day, "VM-AXISMF-S")
        val bills = MoneyAndBillAnalyticsEngine.analyze(listOf(reminder, dueNotice), emptyMap(), nowMillis = now).bills
        assertEquals(2, bills.size)
        assertTrue(bills.all { it.status == BillRadarStatus.UPCOMING })
        assertTrue(bills.all { it.dueDateMillis != null })
    }

    @Test
    fun amountsAreNeverMerchantsButNumberLedBrandsStillAre() {
        assertEquals("", MoneyAndBillAnalyticsEngine.extractMerchant(processed("4999.75", "159.7725", "31.293")))
        val oneMg = MoneyAndBillAnalyticsEngine.extractMerchant("Spent Rs 450 at 1MG on 10-Dec with card XX4812.")
        assertEquals("1MG", oneMg)
        val blinkit = MoneyAndBillAnalyticsEngine.extractMerchant("Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal")
        assertNotNull(blinkit)
        assertEquals("BLINKIT", blinkit)
    }
}

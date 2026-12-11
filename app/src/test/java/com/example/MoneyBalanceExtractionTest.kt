package com.example

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyBalanceExtractionTest {

    private fun balanceOf(body: String): Double? = MoneyAndBillAnalyticsEngine.extractAvailableBalance(body)?.amount

    @Test
    fun commonIndianBankFormats() {
        assertEquals(51220.40, balanceOf("Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal INR 51,220.40.")!!, 0.001)
        assertEquals(5000.0, balanceOf("Available balance in A/c XX1234 is Rs 5,000")!!, 0.001)
        assertEquals(12345.67, balanceOf("Rs.500 credited to a/c **9011. Clr Bal Rs.12,345.67")!!, 0.001)
        assertEquals(870.0, balanceOf("UPI txn of Rs 130 done. Avbl Bal: ₹870")!!, 0.001)
        assertEquals(120.0, balanceOf("Your FASTag balance is Rs 120. Recharge now to avoid penalty")!!, 0.001)
    }

    @Test
    fun alertsThatStillCarryARealBalance() {
        assertEquals(20.0, balanceOf("Txn declined due to insufficient balance. Avl Bal Rs 20")!!, 0.001)
        assertEquals(2000.0, balanceOf("A/c XX1234 debited Rs 500 towards bill due. Avl Bal Rs 2,000")!!, 0.001)
    }

    @Test
    fun minimumOutstandingLoanAndPointsBalancesAreIgnored() {
        assertNull(balanceOf("Maintain minimum balance of Rs 10,000 to avoid charges"))
        assertNull(balanceOf("Monthly average balance Rs 5,000 not maintained in your account"))
        assertNull(balanceOf("Outstanding balance Rs 18,450 on your credit card. Total due Rs 18,450"))
        assertNull(balanceOf("Your loan a/c balance is Rs 2,40,000"))
        assertNull(balanceOf("Reward points balance: 1,240"))
        assertNull(balanceOf("Your OTP is 482910. Do not share."))
    }

    private fun msg(id: Long, address: String, body: String, ts: Long, category: SmsCategory = SmsCategory.TRANSACTIONAL) =
        SmsMessageEntity(
            id = id,
            threadKey = address,
            rawAddress = address,
            body = body,
            bodySha256 = "sha$id",
            timestampMillis = ts,
            isIncoming = true,
            isRead = true,
            category = category
        )

    @Test
    fun latestBalancePerAccountNewestFirstAndStaleOnesDropped() {
        val now = 1_765_000_000_000L
        val day = 86_400_000L
        val newestFirst = listOf(
            msg(3, "VM-HDFCBK-S", "A/c XX4812 debited Rs 450. Avl Bal INR 50,770.40", now - 1 * day),
            msg(2, "VM-HDFCBK-S", "A/c XX4812 credited Rs 1,000. Avl Bal INR 51,220.40", now - 2 * day),
            msg(1, "AD-SBIINB-S", "A/c XX9011 debited Rs 99. Avl Bal Rs 8,100", now - 3 * day),
            msg(4, "VM-HDFCBK-S", "OTP 123456 for txn. Avl Bal INR 1.00", now - 1 * day, category = SmsCategory.OTP),
            msg(0, "AD-ICICIB-S", "A/c XX7777 Avl Bal Rs 999", now - 200 * day)
        )
        val balances = MoneyAndBillAnalyticsEngine.extractAccountBalances(newestFirst, emptyMap(), now)

        assertEquals(listOf("4812", "9011"), balances.map { it.accountLast4 })
        assertEquals(50770.40, balances.first().balance, 0.001)
        assertEquals(3L, balances.first().messageId)
        assertEquals("INR", balances.first().currencyCode)
    }
}

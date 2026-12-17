package com.example

import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyTextParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The amount, direction and merchant parser behind a conversation's Amounts tab and the multi-select bill split. It
 * used to live inside the removed Money & Bills engine; these cases come from that engine's tests.
 */
class MoneyTextParserTest {

    @After
    fun detachClassifier() {
        MoneyTextParser.attachIntentClassifier(null)
    }

    @Test
    fun tenseParserTellsCompletedDebitsFromFuturePreDebitsCreditsAndMandates() {
        val autoPay = "Your AutoPay of Rs. 2,500 will be debited from A/c XX1234 on 15-12-2026. Kindly maintain sufficient balance."
        val emi = "Pre-debit alert: EMI of Rs. 15,000 is scheduled to be debited on 12-12-2026."
        val refund = "Your refund of Rs. 899 will be credited within 5-7 working days."
        val mandate = "UPI AutoPay mandate for Spotify Rs. 119 created successfully on A/c XX1234."
        val spent = "Rs. 4,500.00 debited from A/c XX1234 at Amazon on 08-12-2026."
        val sipTaken = "Rs. 1,200 has been debited from A/c XX1234 for SIP. Next SIP will be debited on 10-01-2027."

        // Money still to move, and a mandate being set up, are information: not spent, not received.
        assertEquals(MoneyDirection.INFO, MoneyTextParser.classifyDirection(autoPay))
        assertEquals(MoneyDirection.INFO, MoneyTextParser.classifyDirection(emi))
        assertEquals(MoneyDirection.INFO, MoneyTextParser.classifyDirection(refund))
        assertEquals(MoneyDirection.INFO, MoneyTextParser.classifyDirection(mandate))
        assertTrue(MoneyTextParser.isFuturePreDebitNotice(autoPay))
        assertTrue(MoneyTextParser.isFuturePreCreditNotice(refund))
        assertTrue(MoneyTextParser.isMandateSetupOnlyNotice(mandate))

        // Money that has gone out is a debit, even when the SMS also mentions the next instalment.
        assertEquals(MoneyDirection.DEBIT, MoneyTextParser.classifyDirection(spent))
        assertEquals(MoneyDirection.DEBIT, MoneyTextParser.classifyDirection(sipTaken))
        assertFalse(MoneyTextParser.isFuturePreDebitNotice(sipTaken))
        assertEquals(
            MoneyDirection.CREDIT,
            MoneyTextParser.classifyDirection("Salary credited Rs. 85,000.00 to A/c XX4812. Available Balance Rs. 1,36,220.40.")
        )
    }

    @Test
    fun amountsSkipBalancesKeepCurrenciesApartAndUseIndianGrouping() {
        val debit = MoneyTextParser.extractPrimaryAmount("Acct XX4812 debited INR 2,450.50 at BLINKIT. Avl Bal INR 51,220.40.")
        assertNotNull(debit)
        assertEquals(2450.50, debit!!.amount, 0.001)
        assertEquals("INR", debit.currencyCode)
        assertEquals("₹", debit.symbol)

        // A balance on its own is not money moving.
        assertNull(MoneyTextParser.extractPrimaryAmount("Avl Bal INR 51,220.40 in A/c XX4812 as of today."))

        val usd = MoneyTextParser.extractPrimaryAmount("Your Card ending 9011 was charged USD 49.99 at OPENAI.")
        assertNotNull(usd)
        assertEquals("USD", usd!!.currencyCode)
        assertEquals(49.99, usd.amount, 0.001)

        assertEquals("4812", MoneyTextParser.extractAccountLast4("Acct XX4812 debited INR 2,450.50 at BLINKIT."))
        assertEquals("9011", MoneyTextParser.extractAccountLast4("Your Card ending 9011 was charged USD 49.99 at OPENAI."))
        assertEquals("₹1,36,220.40", MoneyTextParser.formatMoney(136220.40, "INR", "₹"))
        assertEquals("₹85,000", MoneyTextParser.formatMoney(85000.0, "INR", "₹"))
    }

    @Test
    fun amountsAreNeverMerchantsButNumberLedBrandsStillAre() {
        val processedSip = "Dear Investor, Your SIP installment in Folio-XXXXXXX9784 under quant Multi Asset Allocation " +
            "Fund - Regular Plan for Rs. 4999.75 is processed @NAV of Rs. 159.7725 and 31.293 units are allotted. " +
            "Rgds,quant Mutual Fund."
        assertEquals("", MoneyTextParser.extractMerchant(processedSip))
        assertEquals("1MG", MoneyTextParser.extractMerchant("Spent Rs 450 at 1MG on 10-Dec with card XX4812."))
        assertEquals("BLINKIT", MoneyTextParser.extractMerchant("Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal"))
    }
}

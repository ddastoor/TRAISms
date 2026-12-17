package com.example

import com.example.domain.finance.MoneyTextParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The amount, merchant, account and reference parser behind Expense pack & split on selected messages. These cases
 * come from the tests of the removed Money & Bills engine, where the parser started.
 */
class MoneyTextParserTest {

    @Test
    fun amountsSkipBalancesAndKeepTheirCurrency() {
        val debit = MoneyTextParser.extractPrimaryAmount("Acct XX4812 debited INR 2,450.50 at BLINKIT. Avl Bal INR 51,220.40.")
        assertNotNull(debit)
        assertEquals(2450.50, debit!!.amount, 0.001)
        assertEquals("INR", debit.currencyCode)
        assertEquals("₹", debit.symbol)

        // A balance on its own is not money moving.
        assertNull(MoneyTextParser.extractPrimaryAmount("Avl Bal INR 51,220.40 in A/c XX4812 as of today."))
        assertNull(MoneyTextParser.extractPrimaryAmount("Hi, are we meeting tomorrow?"))

        val usd = MoneyTextParser.extractPrimaryAmount("Your Card ending 9011 was charged USD 49.99 at OPENAI.")
        assertNotNull(usd)
        assertEquals("USD", usd!!.currencyCode)
        assertEquals(49.99, usd.amount, 0.001)
    }

    @Test
    fun accountsAndReferenceNumbers() {
        assertEquals("4812", MoneyTextParser.extractAccountLast4("Acct XX4812 debited INR 2,450.50 at BLINKIT."))
        assertEquals("9011", MoneyTextParser.extractAccountLast4("Your Card ending 9011 was charged USD 49.99 at OPENAI."))
        assertEquals("", MoneyTextParser.extractAccountLast4("Dinner was great, thanks!"))
        assertEquals(
            "412345678901",
            MoneyTextParser.extractReferenceId("Rs 500 sent to Asha via UPI. UPI Ref: 412345678901. Not you? Call 1800")
        )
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

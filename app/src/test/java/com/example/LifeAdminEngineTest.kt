package com.example

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.finance.GasBookingStage
import com.example.domain.finance.LifeAdminEngine
import com.example.domain.finance.RenewalKind
import com.example.widget.formatWidgetTodayLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Batch C (part 2): renewals & expiries, return windows, gas cylinder, Today widget line. */
class LifeAdminEngineTest {

    private val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 10, 10, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    private val day = 24L * 60L * 60L * 1000L

    private fun sms(id: Long, sender: String, body: String, ageDays: Long, category: SmsCategory = SmsCategory.SERVICE) =
        SmsMessageEntity(
            id = id,
            threadKey = sender,
            rawAddress = sender,
            contactName = null,
            body = body,
            bodySha256 = "la_$id",
            timestampMillis = now - ageDays * day,
            isIncoming = true,
            isRead = true,
            category = category
        )

    private fun dayOf(millis: Long) = Calendar.getInstance().apply { timeInMillis = millis }.let {
        Triple(it.get(Calendar.DAY_OF_MONTH), it.get(Calendar.MONTH), it.get(Calendar.YEAR))
    }

    @Test
    fun datesAreParsedWithoutMistakingTimesForYears() {
        assertEquals(Triple(18, Calendar.DECEMBER, 2026), dayOf(LifeAdminEngine.parseFirstDate("expires on 18 Dec 2026", now)!!))
        assertEquals(Triple(18, Calendar.DECEMBER, 2026), dayOf(LifeAdminEngine.parseFirstDate("valid till 18-12-26", now)!!))
        assertEquals(Triple(18, Calendar.DECEMBER, 2026), dayOf(LifeAdminEngine.parseFirstDate("ends 18 Dec 10:30 AM", now)!!))
        // No year and already past this year -> next year.
        assertEquals(Triple(5, Calendar.JANUARY, 2027), dayOf(LifeAdminEngine.parseFirstDate("due on 5th Jan", now)!!))
        assertNull(LifeAdminEngine.parseFirstDate("no date here", now))
    }

    @Test
    fun renewalsAndExpiries() {
        val messages = listOf(
            sms(1, "JX-JIOPAY-S", "Your Jio plan validity ends on 14 Dec 2026. Recharge now to continue.", 2),
            sms(2, "VM-FASTAG-T", "Your FASTag balance is low (Rs 85). Please recharge to avoid penalty.", 1),
            sms(3, "VM-HDFCLI-S", "Your policy 12345 is due for renewal on 20-12-2026. Pay premium online.", 5),
            sms(4, "VM-TATAPL-S", "Tata Play balance low. Recharge before 12 Dec to keep watching.", 3),
            // Already renewed after the alert -> not listed.
            sms(5, "AX-AIRTEL-S", "Your Airtel pack expires on 11 Dec.", 6),
            sms(6, "AX-AIRTEL-S", "Recharge successful! Your Airtel pack is active till 10 Jan.", 1),
            sms(7, "+919811001100", "Plan for the trip expires soon?", 1, SmsCategory.PERSONAL)
        )
        val renewals = LifeAdminEngine.detectRenewals(messages, nowMillis = now)
        assertEquals(
            listOf(RenewalKind.DTH, RenewalKind.MOBILE_PLAN, RenewalKind.INSURANCE, RenewalKind.FASTAG),
            renewals.map { it.kind }
        )
        assertEquals("Due 14 Dec", renewals[1].detail)
        assertEquals("Low balance", renewals.last().detail)
        assertNull(renewals.last().dueMillis)
    }

    @Test
    fun returnWindowsAfterDelivery() {
        val messages = listOf(
            sms(1, "VM-AMAZON-S", "Your Amazon order has been delivered. Hope you like it!", 2),
            sms(2, "VM-FLPKRT-S", "Your Flipkart order was delivered. Returnable within 10 days.", 3),
            sms(3, "VM-MYNTRA-S", "Your Myntra order is delivered. Return window open till 30 Dec 2026.", 1),
            sms(4, "VM-AMAZON-S", "Your Amazon order has been delivered.", 20) // window closed
        )
        val windows = LifeAdminEngine.detectReturnWindows(messages, now)
        assertEquals(listOf("Amazon", "Flipkart", "Myntra"), windows.map { it.merchant })
        assertTrue(windows[0].isEstimated)
        assertEquals(Triple(15, Calendar.DECEMBER, 2026), dayOf(windows[0].closesMillis))
        assertFalse(windows[1].isEstimated)
        assertEquals(Triple(17, Calendar.DECEMBER, 2026), dayOf(windows[1].closesMillis))
        assertEquals(Triple(30, Calendar.DECEMBER, 2026), dayOf(windows[2].closesMillis))
    }

    @Test
    fun gasCylinderTracksBookingDeliveryAndRhythm() {
        val messages = listOf(
            sms(1, "VM-INDANE-S", "Your Indane LPG refill has been delivered. Cash memo 556677.", 95),
            sms(2, "VM-INDANE-S", "Your Indane LPG refill has been delivered. Cash memo 556699.", 50),
            sms(3, "VM-INDANE-S", "Indane refill booking confirmed. Booking no. 778899001. Delivery in 2 days.", 1)
        )
        val gas = LifeAdminEngine.analyzeGasCylinder(messages, now)
        assertNotNull(gas)
        assertEquals("Indane", gas!!.provider)
        assertEquals(GasBookingStage.BOOKED, gas.stage)
        assertEquals("778899001", gas.bookingNumber)
        // Refills 45 days apart -> next one about 45 days after the last delivery.
        assertEquals(now - 50 * day + 45 * day, gas.nextRebookMillis)
        assertNull(LifeAdminEngine.analyzeGasCylinder(listOf(sms(9, "+919811001100", "Hi there", 1)), now))
    }

    @Test
    fun todayWidgetLine() {
        assertEquals("Today • Nothing due", formatWidgetTodayLine(0, 0))
        assertEquals("Today • 1 parcel arriving • 2 bills due", formatWidgetTodayLine(1, 2))
        assertEquals("Today • 3 parcels arriving", formatWidgetTodayLine(3, 0))
    }
}

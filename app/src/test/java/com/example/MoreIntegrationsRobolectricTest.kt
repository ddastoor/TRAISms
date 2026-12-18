package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.provider.ContactsContract
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.SystemBlockList
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.ui.common.CHAKSHU_REPORT_URL
import com.example.ui.common.CYBER_FRAUD_HELPLINE
import com.example.ui.common.QrContent
import com.example.ui.common.buildFraudReportDetails
import com.example.ui.common.renderQrBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Batch J: report fraud, alarm/timer chips, add to existing contact, system block list, QR. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MoreIntegrationsRobolectricTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun msg(body: String, category: SmsCategory = SmsCategory.SERVICE) = SmsMessageEntity(
        id = 1L,
        threadKey = "VM-HDFCBK-T",
        rawAddress = "VM-HDFCBK-T",
        contactName = null,
        body = body,
        bodySha256 = "mi_${body.hashCode()}",
        timestampMillis = 1_740_002_000_000L,
        isIncoming = true,
        isRead = true,
        category = category
    )

    @Test
    fun fraudReportGoesToChakshuAnd1930() {
        assertEquals("https://sancharsaathi.gov.in/sfc/", CHAKSHU_REPORT_URL)
        assertEquals("1930", CYBER_FRAUD_HELPLINE)
        val details = buildFraudReportDetails("+919876543210", 1_740_002_000_000L, "Your KYC is blocked, click link")
        assertTrue(details.startsWith("Sender: +919876543210\nReceived: "))
        assertTrue(details.endsWith("Message: Your KYC is blocked, click link"))
    }

    @Test
    fun alarmBeforeTravelAndTimerForArrivals() {
        val timer = SmartEntityExtractor.extract("VM-SWIGGY-S", "Your order is on the way and will arrive in 25 mins.", SmsCategory.SERVICE)
            .single { it.kind == SmartEntityKind.SET_TIMER }
        assertEquals("Set 25-min timer", timer.label)
        assertEquals(25, timer.reminderMinutes)

        val otp = SmartEntityExtractor.extract("VM-HDFCBK-T", "123456 is your OTP. Valid for 10 mins.", SmsCategory.OTP)
        assertTrue(otp.none { it.kind == SmartEntityKind.SET_TIMER })

        val train = SmartEntityExtractor.extract(
            "VM-IRCTCI",
            "IRCTC Train 12951 PNR: 2456789012 from Mumbai to Delhi departing 25 Dec 2099 at 16:40",
            SmsCategory.TRANSACTIONAL
        )
        val alarm = train.single { it.kind == SmartEntityKind.SET_ALARM }
        val trainStart = train.first { it.kind == SmartEntityKind.TRAIN_IRCTC && it.eventStartMillis != null }.eventStartMillis!!
        assertEquals(trainStart - 3_600_000L, alarm.alarmAtMillis)
        assertNull(alarm.eventStartMillis)
    }

    @Test
    fun addToExistingContactOpensThePicker() {
        assertTrue(AppIntegrationHelper.launchAddToExistingContact(context, "+919811001100"))
        val started = Shadows.shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_INSERT_OR_EDIT, started.action)
        assertEquals(ContactsContract.Contacts.CONTENT_ITEM_TYPE, started.type)
        assertEquals("+919811001100", started.getStringExtra(ContactsContract.Intents.Insert.PHONE))
    }

    @Test
    fun businessHeadersNeverGoOnThePhoneBlockList() {
        assertFalse(SystemBlockList.block(context, "VM-HDFCBK-T"))
        assertFalse(SystemBlockList.unblock(context, "AD-OFFERS-P"))
    }

    @Test
    fun qrCodesForNumbersAndText() {
        val bitmap = renderQrBitmap("tel:+919876543210")
        assertNotNull(bitmap)
        assertEquals(640, bitmap!!.width)

        // The UPI payment QR went with the Pay chip in v1.0.106: a message naming a UPI ID is shown as text.
        val upi = QrContent.forMessage("Pay Rs 500 to rohan@okicici for dinner", msg("Pay Rs 500 to rohan@okicici for dinner"))
        assertEquals("Pay Rs 500 to rohan@okicici for dinner", upi.payload)

        val phone = QrContent.forMessage("Call our helpline 1800 202 6161", msg("Call our helpline 1800 202 6161"))
        assertTrue(phone.payload, phone.payload.startsWith("tel:"))

        val text = QrContent.forMessage("Gate code is 4521", msg("Gate code is 4521", SmsCategory.PERSONAL))
        assertEquals("Gate code is 4521", text.payload)
        assertNull(renderQrBitmap("x".repeat(5000)))
    }
}

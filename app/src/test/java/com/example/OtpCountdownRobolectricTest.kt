package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmsCategory
import com.example.data.sms.SmsNotificationHelper
import com.example.domain.classifier.OtpDetector
import com.example.ui.common.otpRemainingMillis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

/** OTP validity parsing, the in-app countdown maths, and notifications that count down and expire. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OtpCountdownRobolectricTest {

    private lateinit var context: Context
    private val ist: TimeZone = TimeZone.getTimeZone("Asia/Kolkata")
    private val sent = 1_765_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun expiry(body: String) = OtpDetector.expiresAtMillis(body, sent, ist)

    @Test
    fun relativeValidityPhrases() {
        assertEquals(sent + 10 * 60_000L, expiry("482910 is your Zomato login OTP. Valid for 10 mins."))
        assertEquals(sent + 15 * 60_000L, expiry("OTP 4829 valid for next 15 minutes. Do not share."))
        assertEquals(sent + 5 * 60_000L, expiry("Code 991234 expires in 5 min"))
        assertEquals(sent + 30_000L, expiry("Use 123456 within 30 seconds"))
        assertEquals(sent + 3 * 3_600_000L, expiry("OTP 5555 validity 3 hrs"))
    }

    @Test
    fun absoluteValidityTime() {
        val at = { hour: Int, minute: Int ->
            Calendar.getInstance(ist).apply {
                timeInMillis = sent
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= sent) add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
        }
        assertEquals(at(22, 45), expiry("OTP 482910 valid till 10:45 PM"))
        assertEquals(at(9, 5), expiry("OTP 482910 valid upto 09.05"))
    }

    @Test
    fun noStatedValidityOrLongLivedCodesAreNotCountedDown() {
        assertNull(expiry("Your OTP is 482910. Do not share it with anyone."))
        assertNull(expiry("Delivery OTP 4821, valid for 3 days"))
        assertNull(expiry("Use OTP 482910 to log in"))
    }

    @Test
    fun countdownShowsLiveTimeThenExpiredForAnHourThenNothing() {
        val expiresAt = sent + 600_000L
        assertEquals(600_000L, otpRemainingMillis(expiresAt, sent))
        assertEquals(0L, otpRemainingMillis(expiresAt, expiresAt + 59 * 60_000L))
        assertNull(otpRemainingMillis(expiresAt, expiresAt + 61 * 60_000L))
        assertNull(otpRemainingMillis(null, sent))
    }

    @Test
    fun otpNotificationCountsDownAndTimesOutAtExpiry() {
        val helper = SmsNotificationHelper(context)
        val now = System.currentTimeMillis()
        helper.postIncomingSmsNotification(
            messageId = 501L,
            threadKey = "AX-ZOMATO-T",
            rawAddress = "AX-ZOMATO-T",
            senderTitle = "Zomato",
            body = "482910 is your Zomato login OTP. Valid for 10 mins.",
            category = SmsCategory.OTP,
            extractedOtp = "482910",
            redactPreviewForAppLock = false,
            timestampMillis = now
        )
        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).getNotification(SmsNotificationHelper.notificationIdForMessage(501L))
        assertNotNull(posted)
        assertTrue("times out around expiry", posted.timeoutAfter in 590_000L..600_000L)
        assertTrue(posted.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(posted.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(now + 600_000L, posted.`when`)

        // A plain OTP with no stated validity keeps the normal notification.
        helper.postIncomingSmsNotification(
            messageId = 502L,
            threadKey = "AX-BANK-T",
            rawAddress = "AX-BANK-T",
            senderTitle = "Bank",
            body = "Your OTP is 777123. Do not share.",
            category = SmsCategory.OTP,
            extractedOtp = "777123",
            redactPreviewForAppLock = false,
            timestampMillis = now
        )
        val plain = Shadows.shadowOf(nm).getNotification(SmsNotificationHelper.notificationIdForMessage(502L))
        assertEquals(0L, plain.timeoutAfter)
        assertTrue(!plain.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
    }
}

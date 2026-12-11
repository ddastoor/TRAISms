package com.example

import com.example.domain.classifier.OptOutInstruction
import com.example.domain.classifier.PromoOptOutDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PromoOptOutDetectorTest {

    private fun detect(body: String, sender: String = "AD-MYNTRA-P") = PromoOptOutDetector.detect(body, sender)

    @Test
    fun replyStopToShortCode() {
        assertEquals(
            OptOutInstruction("STOP", "56161"),
            detect("Flat 50% off on sneakers today! T&C. Reply STOP to 56161 to opt out.")
        )
    }

    @Test
    fun smsStopWithCodeToMobileNumberWithSpaces() {
        assertEquals(
            OptOutInstruction("STOP 25", "7065012345"),
            detect("New 2BHK launch near metro. To unsubscribe, SMS STOP 25 to 70650 12345")
        )
    }

    @Test
    fun quotedKeywordAndPlusCountryCode() {
        assertEquals(
            OptOutInstruction("UNSUB", "+919876543210"),
            detect("Mega sale ends tonight. Send 'UNSUB' to +91 98765 43210 to stop offers")
        )
    }

    @Test
    fun alphanumericCodeAfterStop() {
        // 7-digit numbers are neither short codes nor mobiles: no button rather than a wrong recipient.
        assertNull(detect("Pre-approved card offer. To stop, sms STOP HDFC to 5676766"))
        assertEquals(
            OptOutInstruction("STOP HDFC", "56767"),
            detect("Pre-approved card offer. To stop, sms STOP HDFC to 56767")
        )
    }

    @Test
    fun bareReplyStopGoesBackToANumericSender() {
        assertEquals(
            OptOutInstruction("STOP", "56789"),
            detect("Exclusive VIP offer: claim your voucher! Reply STOP to opt out.", sender = "56789")
        )
    }

    @Test
    fun bareReplyStopFromAnAlphanumericHeaderCannotBeAnswered() {
        assertNull(detect("Exclusive VIP offer! Reply STOP to opt out.", sender = "VK-NYKAA-P"))
    }

    @Test
    fun linkAndMissedCallOptOutsAreIgnored() {
        assertNull(detect("To unsubscribe click https://x.co/u/abc"))
        assertNull(detect("Give a missed call on 08061234567 to stop these messages"))
    }

    @Test
    fun trai1909AndEmergencyNumbersAreNeverTargets() {
        assertNull(detect("To block all promotions SMS START 0 to 1909"))
        assertNull(detect("Reply STOP to 1909"))
        assertNull(detect("SMS STOP to 112"))
    }

    @Test
    fun plainConversationIsNotAnOptOut() {
        assertNull(detect("Please stop by the office at 5 tomorrow", sender = "+919811122233"))
        assertNull(detect("", sender = "56161"))
    }
}

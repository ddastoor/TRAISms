package com.example

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.security.ScamShieldDetector
import com.example.ui.common.ThreadRowItem
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ScamAndSmartActionsRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `scam shield detects smishing lures apk raw ip and avoids false positives`() {
        val electricityScam = ScamShieldDetector.assess(
            rawAddress = "+919811001100",
            body = "Dear customer your electricity power will be disconnected tonight 9:30 PM. Update bill at bit.ly/pay-now",
            isSavedContact = false,
            category = SmsCategory.UNKNOWN
        )
        assertTrue(electricityScam.isSuspicious)
        assertTrue(electricityScam.hasShortenerUrl)

        val kycScam = ScamShieldDetector.assess(
            rawAddress = "+919822002200",
            body = "URGENT: Your SBI YONO PAN KYC is suspended today. Download http://192.168.1.10/kyc-update.apk immediately",
            isSavedContact = false,
            category = SmsCategory.UNKNOWN
        )
        assertTrue(kycScam.isSuspicious)
        assertTrue(kycScam.hasApkLink)
        assertTrue(kycScam.hasRawIpUrl)

        val customsScam = ScamShieldDetector.assess(
            rawAddress = "+919833003300",
            body = "FedEx parcel seized by Mumbai Customs due to illegal items. Pay clearance fee or arrest warrant issued.",
            isSavedContact = false,
            category = SmsCategory.UNKNOWN
        )
        assertTrue(customsScam.isSuspicious)

        val legitBankDlt = ScamShieldDetector.assess(
            rawAddress = "VM-HDFCBK-T",
            body = "Your A/c XX1234 debited Rs. 500.00 on 15-Nov-26 via UPI. Info: Coffee Shop.",
            isSavedContact = false,
            category = SmsCategory.TRANSACTIONAL
        )
        assertFalse(legitBankDlt.isSuspicious)

        val savedFriend = ScamShieldDetector.assess(
            rawAddress = "+919876543210",
            body = "Hey, check out this article on electricity tariffs today!",
            isSavedContact = true,
            category = SmsCategory.PERSONAL
        )
        assertFalse(savedFriend.isSuspicious)
    }

    @Test
    fun `smart entity extractor parses flights irctc and awb, offers no bill chip, and suppresses scams or promo`() {
        val billChips = SmartEntityExtractor.extract(
            rawAddress = "VM-BESCOM-S",
            body = "Electricity bill of Rs. 2,450.00 is due on 25 Dec 2026. Pay before due date.",
            category = SmsCategory.SERVICE
        )
        // The "Remind Bill Due" chip was removed in v1.0.105 with the rest of Money & Bills.
        assertTrue("a bill offers no calendar chip: $billChips", billChips.none { it.eventStartMillis != null })
        assertTrue(billChips.none { it.label.contains("Bill", ignoreCase = true) })

        val flightChips = SmartEntityExtractor.extract(
            rawAddress = "AD-INDIGO-S",
            body = "IndiGo Flight 6E-204 confirmed. PNR: AB12CD. Departure on 28 Dec 2026 at 14:30.",
            category = SmsCategory.SERVICE
        )
        assertTrue(flightChips.any { it.kind == SmartEntityKind.FLIGHT_TRAVEL && it.copyValue == "AB12CD" })
        assertTrue(flightChips.any { it.kind == SmartEntityKind.FLIGHT_TRAVEL && it.eventStartMillis != null })

        val irctcChips = SmartEntityExtractor.extract(
            rawAddress = "JD-IRCTCi-S",
            body = "IRCTC Train 12951 PNR: 2456789012 CNF B2/45 DOJ 29-12-2026.",
            category = SmsCategory.SERVICE
        )
        assertTrue(irctcChips.any { it.kind == SmartEntityKind.TRAIN_IRCTC && it.copyValue == "2456789012" })
        assertTrue(irctcChips.any { it.kind == SmartEntityKind.TRAIN_IRCTC && it.eventStartMillis != null })

        val awbChips = SmartEntityExtractor.extract(
            rawAddress = "AD-BLUDRT-S",
            body = "Your BlueDart parcel with AWB: BD99887766IN is out for delivery arriving 30 Dec 2026.",
            category = SmsCategory.SERVICE
        )
        assertTrue(awbChips.any { it.kind == SmartEntityKind.DELIVERY_AWB && it.copyValue == "BD99887766IN" })

        val suppressedScam = SmartEntityExtractor.extract(
            rawAddress = "+919900112233",
            body = "Bill Rs. 500 due on 25 Dec 2026",
            category = SmsCategory.UNKNOWN,
            isSuspiciousScam = true
        )
        assertTrue(suppressedScam.isEmpty())

        val suppressedPromo = SmartEntityExtractor.extract(
            rawAddress = "AX-SHOPPY-P",
            body = "Sale! Save Rs. 500 on 25 Dec 2026",
            category = SmsCategory.PROMOTIONAL
        )
        assertTrue(suppressedPromo.isEmpty())
    }

    @Test
    fun `thread row and detail render scam warning link dialog and smart calendar copy chips`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scamThread = ThreadSummary(
            latestMessageId = 1L,
            threadKey = "NUM_9911223344",
            rawAddress = "+919911223344",
            contactName = null,
            latestBody = "Your PAN KYC is suspended! Verify now at https://bit.ly/fake-kyc",
            latestTimestampMillis = 1700000000000L,
            category = SmsCategory.UNKNOWN,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "UNSAVED_NUMBER"
        )
        val smartMessage = SmsMessageEntity(
            id = 20L,
            threadKey = "AD-INDIGO-S",
            rawAddress = "AD-INDIGO-S",
            contactName = null,
            body = "IndiGo Flight 6E-204 PNR: XY78ZQ departing 28 Dec 2026 at 09:30.",
            bodySha256 = "h2",
            timestampMillis = 1700000001000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.SERVICE
        )
        val scamMessage = SmsMessageEntity(
            id = 10L,
            threadKey = "NUM_9911223344",
            rawAddress = "+919911223344",
            contactName = null,
            body = "Your PAN KYC is suspended! Verify now at https://bit.ly/fake-kyc",
            bodySha256 = "h1",
            timestampMillis = 1700000000000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.UNKNOWN
        )

        var showDetail by mutableStateOf(false)
        var detailMessages by mutableStateOf(listOf(scamMessage))

        composeTestRule.setContent {
            TraiSmsTheme {
                Column(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                    if (!showDetail) {
                        ThreadRowItem(
                            thread = scamThread,
                            isArchiveScreen = false,
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            showCategoryPill = false,
                            onClick = { showDetail = true },
                            onCopyOtp = {},
                            onSwipeLeftAction = {}
                        )
                    } else {
                        ThreadDetailScreen(
                            threadKey = detailMessages.first().threadKey,
                            messages = detailMessages,
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("scam_warning_badge_NUM_9911223344", useUnmergedTree = true).assertIsDisplayed()

        composeTestRule.runOnUiThread { showDetail = true }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("scam_shield_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scam_link_chip_10_0").performClick()
        composeTestRule.onNodeWithTag("scam_link_confirm_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("scam_link_cancel_button").performClick()

        composeTestRule.runOnUiThread { detailMessages = listOf(smartMessage) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("smart_copy_chip_20_0").performClick()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("XY78ZQ", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        composeTestRule.onNodeWithTag("smart_calendar_chip_20_1").performClick()
        val nextIntent = Shadows.shadowOf(context as android.app.Application).nextStartedActivity
        assertNotNull(nextIntent)
        assertEquals(Intent.ACTION_INSERT, nextIntent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, nextIntent.data)
    }
}

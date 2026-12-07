package com.example

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.LockedThreadEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.NotificationCooldownAndDeduper
import com.example.data.sms.OtpClipboardHelper
import com.example.data.sms.SmsNotificationHelper
import com.example.domain.automation.DailyDigestEngine
import com.example.domain.automation.InboxAutomationEngine
import com.example.domain.classifier.BrandThreadMerger
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.PendingRefundStatus
import com.example.domain.finance.PendingRefundTrackerEngine
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.domain.finance.SubscriptionCadence
import com.example.domain.travel.ParcelRadarStatus
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.tile.QuickSettingsTileController
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ComprehensiveBugHuntSweepRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        NotificationCooldownAndDeduper.resetForTesting()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun msg(
        id: Long,
        threadKey: String = "HDR_HDFCBK",
        rawAddress: String = "AD-HDFCBK",
        body: String,
        timestampMillis: Long = 1_736_000_000_000L,
        isIncoming: Boolean = true,
        isRead: Boolean = false,
        category: SmsCategory = SmsCategory.TRANSACTIONAL
    ): SmsMessageEntity = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = null,
        body = body,
        bodySha256 = "sha_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = isRead,
        isArchived = false,
        category = category,
        confidenceScore = 0.95f,
        classificationSource = "TEST"
    )

    // 1. P0: Auto-delete must NEVER destroy messages inside Locked Vault
    @Test
    fun bugFix1_autoDeleteQueryExcludesLockedVaultThreads() = runBlocking {
        val oldTs = 1_700_000_000_000L
        val cutoff = 1_730_000_000_000L
        val lockedId = db.smsDao().insertMessage(
            msg(0L, threadKey = "NUM_LOCKED", rawAddress = "+919800000001", body = "Secret vault SMS", timestampMillis = oldTs, category = SmsCategory.PROMOTIONAL)
        )
        val unlockedId = db.smsDao().insertMessage(
            msg(0L, threadKey = "HDR_PROMO", rawAddress = "AD-PROMO", body = "Old promo SMS", timestampMillis = oldTs, category = SmsCategory.PROMOTIONAL)
        )
        db.lockedThreadDao().lockThread(LockedThreadEntity("NUM_LOCKED", System.currentTimeMillis()))

        val expiredIds = db.smsDao().getExpiredActiveUnstarredIdsByCategory(SmsCategory.PROMOTIONAL, cutoff)
        assertFalse("Locked Vault message must never be auto-deleted", lockedId in expiredIds)
        assertTrue("Unlocked expired promo message should still be eligible", unlockedId in expiredIds)
    }

    // 2. PendingRefundTrackerEngine fixes: already-credited guard, orderRef digit check, balance guard, manual override credit stealing
    @Test
    fun bugFix2_pendingRefundTracker_rejectsAlreadyCredited_ignoresEnglishOrderWords_guardsBalance_andPreservesCredits() {
        val now = 1_736_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        // Already-credited refund must NOT appear as PENDING or OVERDUE
        val alreadyCredited = msg(
            id = 1L,
            body = "Your refund of Rs. 1,499 has been processed and credited to your account XX1234.",
            timestampMillis = now - 10L * dayMs
        )
        // Refund with no real order ref ("order refund") must NOT capture "refund" as orderRef
        val noRealRef = msg(
            id = 2L,
            body = "Your order refund of Rs. 1,200 has been initiated and will reflect in 5-7 days.",
            timestampMillis = now - 2L * dayMs
        )
        // Balance prefix guard: must parse 1,499, NOT Avl Bal 45,000
        val withBalance = msg(
            id = 3L,
            body = "Avl Bal Rs. 45,000.00. Refund of Rs. 1,499 initiated for Order ID ORD88219, will reflect in 5 days.",
            timestampMillis = now - 3L * dayMs
        )
        // Second refund of same amount (Rs. 1,499) + 1 bank credit: if #3 is manually marked credited, #4 should match the bank credit!
        val secondRefund = msg(
            id = 4L,
            body = "Refund of Rs. 1,499 initiated for ticket TKT99123, will be credited within 5 working days.",
            timestampMillis = now - 2L * dayMs
        )
        val bankCredit = msg(
            id = 5L,
            body = "Your A/c XX4321 has been credited with Rs. 1,499.00.",
            timestampMillis = now - 1L * dayMs
        )

        val snap = PendingRefundTrackerEngine.analyze(
            messages = listOf(alreadyCredited, noRealRef, withBalance, secondRefund, bankCredit),
            overridesByMessageId = mapOf(3L to PendingRefundTrackerEngine.OVERRIDE_CREDITED),
            nowMillis = now
        )

        assertTrue("Already-credited refund SMS must not be tracked as pending/overdue", snap.items.none { it.sourceMessage.id == 1L })
        val item2 = snap.items.first { it.sourceMessage.id == 2L }
        assertNull("English word 'refund' must not be captured as orderRef", item2.orderRef)
        val item3 = snap.items.first { it.sourceMessage.id == 3L }
        assertEquals(1499.0, item3.amount, 0.01)
        assertEquals("ORD88219", item3.orderRef)
        assertEquals(PendingRefundStatus.CREDITED, item3.status)
        assertNull("Manually marked credited refund should not steal bank credit", item3.matchedCreditMessage)
        val item4 = snap.items.first { it.sourceMessage.id == 4L }
        assertEquals(PendingRefundStatus.CREDITED, item4.status)
        assertEquals(5L, item4.matchedCreditMessage?.id)
    }

    // 3. MoneyAndBillAnalyticsEngine: clean billerTitle (no baked-in Rs.) + cancelled-order refund credit kept
    @Test
    fun bugFix3_moneyRadar_keepsCancelledOrderRefundCredit_andCleanRecurringBillerTitle() {
        val now = 1_736_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        val refundCredit = msg(
            id = 10L,
            body = "Rs. 1,499.00 credited to your A/c XX1234 for cancelled order #99881.",
            timestampMillis = now - 2L * dayMs
        )
        val bill1 = msg(
            id = 11L,
            threadKey = "HDR_AIRTEL",
            rawAddress = "AD-AIRTEL-S",
            body = "Your Airtel Postpaid bill of Rs. 1,499.00 is due on 15 Jan 2025.",
            timestampMillis = now - 35L * dayMs,
            category = SmsCategory.SERVICE
        )
        val bill2 = msg(
            id = 12L,
            threadKey = "HDR_AIRTEL",
            rawAddress = "AD-AIRTEL-S",
            body = "Your Airtel Postpaid bill of Rs. 1,520.00 is due on 15 Feb 2025.",
            timestampMillis = now - 5L * dayMs,
            category = SmsCategory.SERVICE
        )

        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(refundCredit, bill1, bill2),
            paymentStates = emptyMap(),
            period = MoneyPeriod.LAST_90_DAYS,
            nowMillis = now
        )

        assertTrue(
            "Refund credit for cancelled order must be recorded as CREDIT",
            snap.transactions.any { it.messageId == 10L && it.direction == MoneyDirection.CREDIT && it.amount == 1499.0 }
        )
        val airtelBills = snap.bills.filter { it.threadKey == "HDR_AIRTEL" }
        assertEquals(2, airtelBills.size)
        assertFalse("Biller title must not bake amount into title", airtelBills.first().billerTitle.contains("1,499"))
        assertTrue("Varying-amount recurring bills from same biller must group", snap.recurringSubscriptions.isNotEmpty())
    }

    // 4. TripsAndParcelsEngine: single delivered SMS must not mark a second AWB parcel delivered
    @Test
    fun bugFix4_tripsAndParcels_singleDeliveredNoticeDoesNotMarkDifferentAwbDelivered() {
        val now = 1_736_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        val parcel1 = msg(
            id = 21L,
            threadKey = "HDR_DELHIVERY",
            rawAddress = "AD-DELHIVERY",
            body = "Your Delhivery shipment AWB DLV11111111 is out for delivery today.",
            timestampMillis = now - 3L * dayMs,
            category = SmsCategory.SERVICE
        )
        val parcel2 = msg(
            id = 22L,
            threadKey = "HDR_DELHIVERY",
            rawAddress = "AD-DELHIVERY",
            body = "Your Delhivery shipment AWB DLV22222222 has been shipped and is in transit.",
            timestampMillis = now - 2L * dayMs,
            category = SmsCategory.SERVICE
        )
        val delivered1 = msg(
            id = 23L,
            threadKey = "HDR_DELHIVERY",
            rawAddress = "AD-DELHIVERY",
            body = "Your Delhivery shipment AWB DLV11111111 has been delivered successfully.",
            timestampMillis = now - 1L * dayMs,
            category = SmsCategory.SERVICE
        )

        val snap = TripsAndParcelsEngine.analyze(
            messages = listOf(parcel1, parcel2, delivered1),
            deliveryStates = emptyMap(),
            nowMillis = now
        )
        val p1 = snap.parcels.first { it.messageId == 21L }
        val p2 = snap.parcels.first { it.messageId == 22L }
        assertEquals(ParcelRadarStatus.LIKELY_DELIVERED, p1.status)
        assertEquals("Unrelated in-transit parcel with different AWB must remain IN_TRANSIT", ParcelRadarStatus.IN_TRANSIT, p2.status)
    }

    // 5. SubscriptionAndAutoPayEngine, DailyDigestEngine, InboxAutomationEngine fixes
    @Test
    fun bugFix5_subscriptionsDigestAndAutomationEngines() {
        val now = 1_736_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        // Failed AutoPay mandate must be ignored; ONE_TIME_MANDATE multiplier must be 0.0
        assertEquals(0.0, SubscriptionCadence.ONE_TIME_MANDATE.monthlyMultiplier, 0.0001)
        val failedMandate = msg(
            id = 31L,
            body = "Your UPI AutoPay mandate of Rs. 649 for Netflix FAILED due to insufficient funds.",
            timestampMillis = now - dayMs
        )
        val subSnap = SubscriptionAndAutoPayEngine.analyze(listOf(failedMandate), nowMillis = now)
        assertTrue("Failed AutoPay mandate must not be tracked as active subscription", subSnap.subscriptions.isEmpty())

        // DailyDigest on the 1st of the month at 08:00 must still count previous-evening debit (within 24h)
        val firstOfMonth8Am = Calendar.getInstance().apply {
            set(2025, Calendar.MARCH, 1, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val feb28Evening = firstOfMonth8Am - 12L * 60L * 60L * 1000L
        val yesterdayDebit = msg(
            id = 32L,
            body = "Acct XX4321 debited with Rs. 2,500.00 at SWIGGY on 28-Feb.",
            timestampMillis = feb28Evening
        )
        val digest = DailyDigestEngine.buildDigest(
            messages = listOf(yesterdayDebit),
            billStates = emptyMap(),
            parcelStates = emptyMap(),
            pendingReminders = emptyList(),
            nowMillis = firstOfMonth8Am
        )
        assertEquals(1, digest.todayDebitCount)
        assertEquals(2500.0, digest.todayDebitInr, 0.01)

        // InboxAutomationEngine must NOT trigger minAmountInr=5000 on balance alert
        val balSms = msg(id = 33L, body = "Your A/c XX4321 Avl Bal is Rs. 45,000.00.")
        val highValueRule = AutomationRuleEntity(
            id = 1L,
            name = "Star >= 5000",
            enabled = true,
            categoryFilter = null,
            senderContains = "",
            bodyContains = "",
            minAmountInr = 5000.0,
            actionType = AutomationRuleAction.STAR,
            createdAtMillis = now
        )
        assertTrue(
            "Balance alert must not trigger high-value spend automation rule",
            InboxAutomationEngine.evaluate(balSms, listOf(highValueRule)).isEmpty()
        )
    }

    // 6. ThreadDetailScreen: focusMessageId must NOT snap back to bottom after consumed; Select All uses visible rows; schedule disabled on blank text
    @Test
    fun bugFix6_threadDetail_focusStickiness_duplicateSelectAll_mergedTitle_andScheduleButton() {
        val t0 = 1_736_000_000_000L
        val m1 = msg(101L, "NUM_9876543210", "+919876543210", "First old message", t0, category = SmsCategory.PERSONAL)
        val m2 = msg(102L, "NUM_9876543210", "+919876543210", "Duplicate ping", t0 + 10_000L, category = SmsCategory.PERSONAL)
        val m3 = msg(103L, "NUM_9876543210", "+919876543210", "Duplicate ping", t0 + 25_000L, category = SmsCategory.PERSONAL)
        var focusId by mutableLongStateOf(101L)

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9876543210",
                    messages = listOf(m1, m2, m3),
                    duplicateSmsCollapseEnabled = true,
                    focusMessageId = focusId.takeIf { it > 0L },
                    onFocusMessageConsumed = { focusId = -1L },
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        // Focus callback consumed
        assertEquals(-1L, focusId)
        composeRule.onNodeWithTag("thread_message_bubble_101").assertIsDisplayed()

        // Schedule button is disabled when replyText is blank
        composeRule.onNodeWithTag("schedule_sms_button").assertIsNotEnabled()

        // Multi-Select -> Select All selects ONLY the 2 visible bubbles (101, 102), NOT hidden duplicate 103
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_multi_select_action").performClick()
        composeRule.onNodeWithTag("thread_multi_select_all").performClick()
        composeRule.onNodeWithTag("thread_multi_select_count").assertTextContains("2 selected")
    }

    @Test
    fun bugFix7_mergedBrandThread_showsCleanBrandTitleInsteadOfRawSyntheticKey() {
        val mergedKey = BrandThreadMerger.buildMergedBrandThreadKey(SmsCategory.TRANSACTIONAL, "HDFCBK")
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = mergedKey,
                    messages = emptyList(),
                    isMergedBrandThread = true,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("HDFCBK").assertIsDisplayed()
    }

    // 8. Platform fixes: Reminder notifications excluded from thread cancel; global WhatsApp calling code; 1-tap Quiet Mode off
    @Test
    fun bugFix8_platformFixes_reminderNotifIsolation_globalWhatsAppCode_quietTileOneTap_andOtpBgClear() {
        // Reminder notification must NOT be returned by findActiveNotificationIdsForThread/Message
        val nm = context.getSystemService(NotificationManager::class.java)
        val reminderId = 42L
        val reminderNotifId = SmsNotificationHelper.reminderNotificationId(reminderId)
        val remNotif = Notification.Builder(context, SmsNotificationHelper.CHANNEL_REMINDERS)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Reminder")
            .setExtras(
                Bundle().apply {
                    putString(SmsNotificationHelper.EXTRA_THREAD_KEY, "NUM_9999999999")
                    putLong(SmsNotificationHelper.EXTRA_MESSAGE_ID, 777L)
                    putLong(SmsNotificationHelper.EXTRA_REMINDER_ID, reminderId)
                }
            )
            .build()
        nm.notify(reminderNotifId, remNotif)

        assertFalse(
            "Reminder notification must be excluded from thread notification cancellation",
            reminderNotifId in SmsNotificationHelper.findActiveNotificationIdsForThread(context, "NUM_9999999999")
        )
        assertFalse(
            "Reminder notification must be excluded from message notification cancellation",
            reminderNotifId in SmsNotificationHelper.findActiveNotificationIdsForMessage(context, 777L)
        )
        nm.cancel(reminderNotifId)

        // Global country code resolution for WhatsApp
        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("1", AppIntegrationHelper.resolveDefaultCountryCallingCode(context))
            assertEquals("14155552671", AppIntegrationHelper.normalizeWhatsAppPhoneDigits("415-555-2671", "1"))
            Locale.setDefault(Locale.UK)
            assertEquals("44", AppIntegrationHelper.resolveDefaultCountryCallingCode(context))
            assertEquals("447700900123", AppIntegrationHelper.normalizeWhatsAppPhoneDigits("07700900123", "44"))
        } finally {
            Locale.setDefault(prevLocale)
        }

        // Quick Settings Quiet Mode tile turns off BOTH manual and active scheduled Quiet Hours in 1 tap
        val noonMillis = Calendar.getInstance().apply {
            set(2025, Calendar.MARCH, 10, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val bothActive = AppSettings(
            manualQuietModeEnabled = true,
            quietHoursEnabled = true,
            quietHoursStartHour = 9,
            quietHoursStartMinute = 0,
            quietHoursEndHour = 18,
            quietHoursEndMinute = 0
        )
        val afterOneTap = QuickSettingsTileController.computeNextQuietModeSettings(bothActive, noonMillis)
        assertFalse(afterOneTap.manualQuietModeEnabled)
        assertFalse(afterOneTap.quietHoursEnabled)

        // OtpClipboardHelper handles background null primaryClip safely
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val cleared = OtpClipboardHelper.clearClipboardIfMatches(
                context = context,
                expectedOtp = "123456",
                allowBackgroundClearWhenUnchanged = true
            )
            assertTrue("Background clear with unchanged clip should succeed without crashing", cleared)
        }
    }
}

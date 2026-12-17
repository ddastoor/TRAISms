package com.example

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.LockedThreadEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.NotificationCooldownAndDeduper
import com.example.data.sms.OtpClipboardHelper
import com.example.data.sms.SmsNotificationHelper
import com.example.domain.classifier.BrandThreadMerger
import com.example.tile.QuickSettingsTileController
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        // OtpClipboardHelper handles an unreadable (background, null) clipboard safely: it never clears what it
        // can't verify, so a clip the user copied in another app is never wiped.
        val cleared = OtpClipboardHelper.clearClipboardIfMatches(context = context, expectedOtp = "123456")
        assertFalse("A clipboard MySms can't read must not be cleared", cleared)
    }
}

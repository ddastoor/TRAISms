package com.example

import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.NotificationCooldownAndDeduper
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.ThreadSnoozePreset
import com.example.data.sms.ThreadSnoozeScheduler
import com.example.domain.classifier.BrandThreadMerger
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.PendingRefundStatus
import com.example.domain.finance.PendingRefundTrackerEngine
import com.example.ui.common.SnoozedThreadEntry
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class QoLTenFeaturesPackRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var systemSmsHelper: SystemSmsHelper

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        systemSmsHelper = SystemSmsHelper(context)
        NotificationCooldownAndDeduper.resetForTesting()
    }

    private fun sampleMessage(
        id: Long,
        threadKey: String = "NUM_9876543210",
        rawAddress: String = "+919876543210",
        contactName: String? = null,
        body: String = "Hello there!",
        timestampMillis: Long = 1_735_000_000_000L,
        isIncoming: Boolean = true,
        isRead: Boolean = false,
        category: SmsCategory = SmsCategory.PERSONAL,
        extractedOtp: String? = null
    ): SmsMessageEntity = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = contactName,
        body = body,
        bodySha256 = "sha_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = isRead,
        isArchived = false,
        category = category,
        extractedOtp = extractedOtp,
        confidenceScore = 0.95f,
        classificationSource = "TEST"
    )

    private fun sampleSummary(
        threadKey: String,
        rawAddress: String,
        category: SmsCategory,
        body: String = "Update",
        timestamp: Long = 1_735_000_000_000L,
        unread: Int = 1,
        count: Int = 1,
        contactName: String? = null
    ): ThreadSummary = ThreadSummary(
        latestMessageId = timestamp,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = contactName,
        latestBody = body,
        latestTimestampMillis = timestamp,
        category = category,
        extractedOtp = null,
        isArchived = false,
        unreadCount = unread,
        messageCount = count,
        classificationSource = "TEST"
    )

    // --- Feature #1: Unified Brand View (strictly within category, opt-in OFF by default) ---

    @Test
    fun feature1_brandMerger_isOffByDefault_mergesWithinCategoryOnly_andNeverCrossesCategoriesOrPhones() {
        assertFalse("Unified Brand View must be OFF by default", AppSettings().mergeBrandThreadsEnabled)

        val hdfcTxn1 = sampleSummary("HDR_AD-HDFCBK-T", "AD-HDFCBK-T", SmsCategory.TRANSACTIONAL, "Rs 500 debited", 2000L, unread = 1, count = 2)
        val hdfcTxn2 = sampleSummary("HDR_VM-HDFCBK", "VM-HDFCBK", SmsCategory.TRANSACTIONAL, "Rs 200 credited", 3000L, unread = 2, count = 3)
        val hdfcPromo = sampleSummary("HDR_JX-HDFCBK-P", "JX-HDFCBK-P", SmsCategory.PROMOTIONAL, "Pre-approved loan!", 4000L, unread = 1, count = 1)
        val personalNum1 = sampleSummary("NUM_9876543210", "+919876543210", SmsCategory.PERSONAL, "Hi", 5000L)
        val personalNum2 = sampleSummary("NUM_9123456789", "+919123456789", SmsCategory.PERSONAL, "Hey", 6000L, contactName = "Aarav")

        val all = listOf(hdfcTxn1, hdfcTxn2, hdfcPromo, personalNum1, personalNum2)

        // When OFF, nothing merges
        val unmerged = BrandThreadMerger.mergeThreadsWithinCategory(all, enabled = false)
        assertEquals(5, unmerged.size)

        // When ON, ONLY hdfcTxn1 + hdfcTxn2 merge (same brand + same category); hdfcPromo stays separate!
        val merged = BrandThreadMerger.mergeThreadsWithinCategory(all, enabled = true)
        assertEquals(4, merged.size)
        val mergedHdfcTxn = merged.firstOrNull { BrandThreadMerger.isMergedBrandThreadKey(it.threadKey) }
        assertNotNull(mergedHdfcTxn)
        assertEquals(SmsCategory.TRANSACTIONAL, mergedHdfcTxn!!.category)
        assertEquals(3, mergedHdfcTxn.unreadCount)
        assertEquals(5, mergedHdfcTxn.messageCount)
        assertTrue(merged.any { it.threadKey == "HDR_JX-HDFCBK-P" && it.category == SmsCategory.PROMOTIONAL })
        assertTrue(merged.any { it.threadKey == "NUM_9876543210" })
        assertTrue(merged.any { it.threadKey == "NUM_9123456789" })

        // Merged thread message filtering strictly respects category
        val msgs = listOf(
            sampleMessage(1L, "HDR_AD-HDFCBK-T", "AD-HDFCBK-T", body = "Txn 1", timestampMillis = 1000L, category = SmsCategory.TRANSACTIONAL),
            sampleMessage(2L, "HDR_VM-HDFCBK", "VM-HDFCBK", body = "Txn 2", timestampMillis = 2000L, category = SmsCategory.TRANSACTIONAL),
            sampleMessage(3L, "HDR_JX-HDFCBK-P", "JX-HDFCBK-P", body = "Loan Promo", timestampMillis = 3000L, category = SmsCategory.PROMOTIONAL)
        )
        val filtered = BrandThreadMerger.filterMessagesForMergedBrand(msgs, mergedHdfcTxn.threadKey)
        assertEquals(listOf(1L, 2L), filtered.map { it.id })
    }

    @Test
    fun feature1_mergedBrandThread_showsRawSenderTagOnBubbles() {
        val m1 = sampleMessage(11L, "HDR_AD-HDFCBK-T", "AD-HDFCBK-T", body = "Debited Rs 400", category = SmsCategory.TRANSACTIONAL)
        val m2 = sampleMessage(12L, "HDR_VM-HDFCBK", "VM-HDFCBK", body = "Credited Rs 1200", timestampMillis = 1_735_000_050_000L, category = SmsCategory.TRANSACTIONAL)
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = BrandThreadMerger.buildMergedBrandThreadKey(SmsCategory.TRANSACTIONAL, "HDFCBK"),
                    messages = listOf(m1, m2),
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
        composeRule.onNodeWithTag("merged_sender_tag_11", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("merged_sender_tag_12", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithTag("thread_header_call_button").assertCountEquals(0)
        composeRule.onAllNodesWithTag("thread_header_whatsapp_button").assertCountEquals(0)
    }

    // --- Feature #2: Per-Sender Rapid-Fire Buzz Cooldown (OTP & Gov Exempt) ---

    @Test
    fun feature2_buzzCooldown_silencesRapidFollowups_butAlwaysExemptsOtpAndGovernment() {
        val t0 = 1_735_000_000_000L
        // First message from sender chimes
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "NUM_9999999999",
                body = "Hey are you free?",
                category = SmsCategory.PERSONAL,
                nowMillis = t0
            )
        )
        // Second distinct message 30s later is silenced (within 2 min cooldown)
        assertTrue(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "NUM_9999999999",
                body = "Let's grab coffee",
                category = SmsCategory.PERSONAL,
                nowMillis = t0 + 30_000L
            )
        )
        // After 2 minutes, chimes again
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "NUM_9999999999",
                body = "Still coming?",
                category = SmsCategory.PERSONAL,
                nowMillis = t0 + 125_000L
            )
        )

        // OTP category is ALWAYS exempt from rapid-fire buzz cooldown (second distinct OTP 5s later chimes!)
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "HDR_HDFCBK",
                body = "Your OTP is 111222",
                category = SmsCategory.OTP,
                nowMillis = t0
            )
        )
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "HDR_HDFCBK",
                body = "Your OTP is 333444",
                category = SmsCategory.OTP,
                nowMillis = t0 + 5_000L
            )
        )

        // GOVERNMENT category is ALWAYS exempt
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "HDR_GOVIND",
                body = "Weather alert 1",
                category = SmsCategory.GOVERNMENT,
                nowMillis = t0
            )
        )
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "HDR_GOVIND",
                body = "Weather alert 2",
                category = SmsCategory.GOVERNMENT,
                nowMillis = t0 + 10_000L
            )
        )
    }

    // --- Feature #3: Thread Snooze + Early Unsnooze ---

    @Test
    fun feature3_snoozePresetsAndInboxEarlyUnsnoozeFlow() {
        val now = 1_735_000_000_000L
        ThreadSnoozePreset.entries.forEach { preset ->
            val wake = ThreadSnoozeScheduler.computePresetWakeUpMillis(preset, now)
            assertTrue("Preset ${preset.name} must be in the future", wake > now)
        }

        val unsnoozedKeys = mutableListOf<String>()
        val snoozedEntry = SnoozedThreadEntry(
            threadKey = "NUM_8888888888",
            displayTitle = "Priya Sharma",
            previewSnippet = "Send the invoice tomorrow morning",
            wakeUpMillis = System.currentTimeMillis() + 3L * 60L * 60L * 1000L
        )

        composeRule.setContent {
            TraiSmsTheme {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = emptyList(),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 1,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.SNOOZE,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = systemSmsHelper,
                    onSelectCategory = {},
                    onSearchQueryChange = {},
                    onOpenThread = {},
                    onOpenCompose = {},
                    onOpenOnboardingGuide = {},
                    onDismissSetupBanner = {},
                    onArchiveThread = { _, _ -> },
                    onDeleteThread = {},
                    onAssignSenderCategory = { _, _, _, _ -> },
                    onDeleteAllInCurrentTab = { _, _ -> },
                    onRequestCountInCurrentTab = { 0 },
                    onDeleteAllInApp = {},
                    onTriggerDeviceSync = {},
                    onSeedDemoInbox = {},
                    snoozedThreadEntries = listOf(snoozedEntry),
                    onUnsnoozeThread = { key -> unsnoozedKeys += key }
                )
            }
        }

        composeRule.onNodeWithTag("inbox_snoozed_banner").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("snoozed_threads_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("unsnooze_thread_NUM_8888888888").assertIsDisplayed().performClick()
        assertEquals(listOf("NUM_8888888888"), unsnoozedKeys)
    }

    // --- Feature #4: Duplicate SMS Auto-Collapse (60s) ---

    @Test
    fun feature4_duplicateSmsAutoCollapse_silencesAlertAndCollapsesWithExpandableBadge() {
        val t0 = 1_735_000_000_000L
        // Notification dedup silences identical copy within 60s
        assertFalse(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "HDR_AIRTEL",
                body = "Your recharge of Rs 299 is successful.",
                category = SmsCategory.SERVICE,
                nowMillis = t0
            )
        )
        assertTrue(
            NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                senderKey = "HDR_AIRTEL",
                body = "Your  recharge of Rs 299 is successful.",
                category = SmsCategory.SERVICE,
                nowMillis = t0 + 15_000L
            )
        )

        val dup1 = sampleMessage(101L, "HDR_AIRTEL", "AD-AIRTEL", body = "Your recharge of Rs 299 is successful.", timestampMillis = t0, category = SmsCategory.SERVICE)
        val dup2 = sampleMessage(102L, "HDR_AIRTEL", "AD-AIRTEL", body = "Your recharge of Rs 299 is successful.", timestampMillis = t0 + 25_000L, category = SmsCategory.SERVICE)
        val laterCopy = sampleMessage(103L, "HDR_AIRTEL", "AD-AIRTEL", body = "Your recharge of Rs 299 is successful.", timestampMillis = t0 + 180_000L, category = SmsCategory.SERVICE)

        val collapsed = NotificationCooldownAndDeduper.collapseDuplicateMessages(
            messages = listOf(dup1, dup2, laterCopy),
            enabled = true
        )
        assertEquals(2, collapsed.size)
        assertEquals(2, collapsed[0].totalCount)
        assertEquals(1, collapsed[1].totalCount)

        // UI renders badge ×2 identical and expands duplicate bubble on click
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "HDR_AIRTEL",
                    messages = listOf(dup1, dup2),
                    duplicateSmsCollapseEnabled = true,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.onNodeWithTag("thread_message_bubble_101").assertIsDisplayed()
        composeRule.onAllNodesWithTag("thread_message_bubble_102").assertCountEquals(0)
        composeRule.onNodeWithTag("duplicate_collapse_badge_101").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("thread_message_bubble_102").assertIsDisplayed()
    }

    // --- Features #5 & #6: Selectable Partial Text Sheet & Big Screen Show Mode ---

    @Test
    fun features5and6_longPressMessageActions_openPartialTextSelectAndBigScreenShowMode() {
        val msg = sampleMessage(
            id = 201L,
            threadKey = "HDR_INDIGO",
            rawAddress = "AD-INDIGO",
            body = "IndiGo PNR AB12CD confirmed. Boarding gate code 849201.",
            category = SmsCategory.SERVICE,
            extractedOtp = "849201"
        )
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "HDR_INDIGO",
                    messages = listOf(msg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }

        // #5: Partial text selection dialog
        composeRule.onNodeWithTag("thread_message_bubble_201").performTouchInput { longClick() }
        composeRule.onNodeWithTag("message_action_select_text").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("partial_text_select_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("partial_select_text_container").assertIsDisplayed()
        composeRule.onNodeWithTag("partial_select_done_button").performClick()

        // #6: Big Screen / Show Mode dialog
        composeRule.onNodeWithTag("thread_message_bubble_201").performTouchInput { longClick() }
        composeRule.onNodeWithTag("message_action_show_large").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("big_screen_show_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("big_screen_highlighted_code").assertIsDisplayed()
        composeRule.onNodeWithTag("big_screen_font_larger").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("big_screen_close_button").performClick()
    }

    // --- Feature #7: Direct WhatsApp Chat & Call Buttons (Numeric Threads Only, Standard Intents) ---

    @Test
    fun feature7_directCallAndWhatsApp_onlyForNumericThreads_usesStandardIntents() {
        assertTrue(AppIntegrationHelper.isNumericPhoneAddress("+91 98765 43210", "NUM_9876543210"))
        assertFalse(AppIntegrationHelper.isNumericPhoneAddress("AD-HDFCBK", "HDR_AD-HDFCBK"))
        assertFalse(AppIntegrationHelper.isNumericPhoneAddress("bot@rbm.goog", "RBM_BOT"))
        assertEquals("919876543210", AppIntegrationHelper.normalizeWhatsAppPhoneDigits("+91 98765-43210"))

        val numericMsg = sampleMessage(301L, "NUM_9876543210", "+919876543210", body = "Hi, is the parcel here?")
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9876543210",
                    messages = listOf(numericMsg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }

        // Both Call and WhatsApp buttons are displayed for numeric threads
        composeRule.onNodeWithTag("thread_header_call_button").assertIsDisplayed().performClick()
        val dialIntent = Shadows.shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull(dialIntent)
        assertEquals(Intent.ACTION_DIAL, dialIntent.action)
        assertTrue(dialIntent.dataString!!.startsWith("tel:"))

        composeRule.onNodeWithTag("thread_header_whatsapp_button").assertIsDisplayed().performClick()
        val waIntent = Shadows.shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull(waIntent)
        assertEquals(Intent.ACTION_VIEW, waIntent.action)
        assertEquals("https://wa.me/919876543210", waIntent.dataString)
    }

    @Test
    fun feature7_directCallAndWhatsApp_hiddenForAlphanumericBankHeader() {
        val bankMsg = sampleMessage(302L, "HDR_AD-HDFCBK", "AD-HDFCBK", body = "Stmt ready", category = SmsCategory.TRANSACTIONAL)
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "HDR_AD-HDFCBK",
                    messages = listOf(bankMsg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.onAllNodesWithTag("thread_header_call_button").assertCountEquals(0)
        composeRule.onAllNodesWithTag("thread_header_whatsapp_button").assertCountEquals(0)
    }

    // --- Feature #8: Pin Message Inside Any Conversation ---

    @Test
    fun feature8_pinMessageBanner_displaysPinnedMessageAndUnpins() {
        val m1 = sampleMessage(401L, "NUM_9876543210", "+919876543210", body = "Gate code is 4488#")
        val m2 = sampleMessage(402L, "NUM_9876543210", "+919876543210", body = "See you at 7pm", timestampMillis = 1_735_000_050_000L)
        val toggledPins = mutableListOf<Long>()

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9876543210",
                    messages = listOf(m1, m2),
                    pinnedMessageIds = listOf(401L),
                    onTogglePinMessage = { toggledPins += it },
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
        composeRule.onNodeWithTag("thread_pinned_messages_banner", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("pinned_banner_item_401", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("pinned_banner_unpin_401", useUnmergedTree = true).performClick()
        assertEquals(listOf(401L), toggledPins)
    }

    // --- Feature #9: Swipe-to-Quote-Reply (Partial/Full ONLY) + Unchanged Reply Arrow + Double-Tap Star ---

    @Test
    fun feature9_swipeOpensPartialOrFullQuoteOnly_replyArrowKeepsAll3Options_doubleTapStars() {
        val msg = sampleMessage(
            id = 501L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            body = "Are we still meeting at the coffee shop near MG Road at 6 PM today?"
        )
        val starredToggles = mutableListOf<Long>()

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9876543210",
                    messages = listOf(msg),
                    defaultReplyQuoteMode = ReplyQuoteMode.NONE,
                    onToggleStarMessage = { starredToggles += it },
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
        // 1. Swipe right on bubble -> opens ReplyQuoteModeDialog WITHOUT the "Don't quote" option
        composeRule.onNodeWithTag("thread_message_bubble_501").performTouchInput {
            val deltaPx = with(this) { 96.dp.toPx() }
            swipeRight(startX = left + 8f, endX = left + 8f + deltaPx, durationMillis = 200L)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithTag("reply_quote_option_NONE", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("reply_quote_option_FULL", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_PARTIAL", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_cancel_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        // 2. Existing little reply arrow button keeps ALL 3 options (including NONE) untouched!
        composeRule.onNodeWithTag("reply_msg_button_501", useUnmergedTree = true).assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_NONE", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_FULL", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_PARTIAL", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_cancel_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        // 3. Double-tap on bubble toggles Star!
        composeRule.onNodeWithTag("thread_message_bubble_501").performTouchInput {
            doubleClick(Offset(centerX, centerY))
        }
        composeRule.waitForIdle()
        assertEquals(listOf(501L), starredToggles)
    }

    // --- Feature #10: Pending Refund Tracker Inside Money & Bills ---

    @Test
    fun feature10_pendingRefundTracker_detectsAutoMatchesFlagsOverdue_andRendersRefundsTab() {
        val now = 1_736_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        // 1. Pending refund initiated 2 days ago (not yet credited)
        val pendingRefundSms = sampleMessage(
            id = 601L,
            threadKey = "HDR_AMAZON",
            rawAddress = "AD-AMAZON",
            body = "Refund of Rs 1,499.00 for Order ID ORD987654 has been initiated and will reflect in 5-7 business days.",
            timestampMillis = now - 2L * dayMs,
            category = SmsCategory.TRANSACTIONAL
        )
        // 2. Overdue refund initiated 10 days ago (still no credit)
        val overdueRefundSms = sampleMessage(
            id = 602L,
            threadKey = "HDR_FLIPKT",
            rawAddress = "VM-FLIPKT",
            body = "Your refund of Rs 2,500 initiated for return. It will be credited within 5 working days.",
            timestampMillis = now - 10L * dayMs,
            category = SmsCategory.TRANSACTIONAL
        )
        // 3. Refund initiated 5 days ago + matching bank credit 2 days later -> AUTO-CREDITED!
        val matchedRefundSms = sampleMessage(
            id = 603L,
            threadKey = "HDR_MYNTRA",
            rawAddress = "JX-MYNTRA",
            body = "Refund of Rs 899 initiated for your cancelled order. Will reflect in 5-7 days.",
            timestampMillis = now - 5L * dayMs,
            category = SmsCategory.TRANSACTIONAL
        )
        val creditSms = sampleMessage(
            id = 604L,
            threadKey = "HDR_HDFCBK",
            rawAddress = "AD-HDFCBK",
            body = "Your A/c XX4321 has been credited with Rs 899.00 towards Myntra refund.",
            timestampMillis = now - 3L * dayMs,
            category = SmsCategory.TRANSACTIONAL
        )

        val refundSnapshot = PendingRefundTrackerEngine.analyze(
            messages = listOf(pendingRefundSms, overdueRefundSms, matchedRefundSms, creditSms),
            nowMillis = now
        )
        assertEquals(3, refundSnapshot.items.size)
        assertEquals(1, refundSnapshot.pendingCount)
        assertEquals(1, refundSnapshot.overdueCount)
        assertEquals(1, refundSnapshot.creditedCount)
        assertEquals(PendingRefundStatus.OVERDUE, refundSnapshot.items.first { it.sourceMessage.id == 602L }.status)
        assertEquals(PendingRefundStatus.PENDING, refundSnapshot.items.first { it.sourceMessage.id == 601L }.status)
        val creditedItem = refundSnapshot.items.first { it.sourceMessage.id == 603L }
        assertEquals(PendingRefundStatus.CREDITED, creditedItem.status)
        assertEquals(604L, creditedItem.matchedCreditMessage?.id)

        // Manual overrides work cleanly
        val afterDismiss = PendingRefundTrackerEngine.analyze(
            messages = listOf(pendingRefundSms, overdueRefundSms),
            overridesByMessageId = mapOf(
                601L to PendingRefundTrackerEngine.OVERRIDE_CREDITED,
                602L to PendingRefundTrackerEngine.OVERRIDE_DISMISSED
            ),
            nowMillis = now
        )
        assertEquals(1, afterDismiss.items.size)
        assertEquals(PendingRefundStatus.CREDITED, afterDismiss.items.first().status)

        // UI: MoneyAndBillsScreen shows Overview summary pill and 4th Refunds tab with cards + actions
        val markedCreditedIds = mutableListOf<Long>()
        val dismissedIds = mutableListOf<Long>()
        val moneySnapshot = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(pendingRefundSms, overdueRefundSms, matchedRefundSms, creditSms),
            paymentStates = emptyMap(),
            nowMillis = now
        )

        composeRule.setContent {
            TraiSmsTheme {
                MoneyAndBillsScreen(
                    snapshot = moneySnapshot,
                    refundSnapshot = refundSnapshot,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {},
                    onMarkRefundCredited = { markedCreditedIds += it },
                    onDismissRefund = { dismissedIds += it }
                )
            }
        }

        // Overview shows clickable pending/overdue refunds summary pill -> switches straight to Refunds tab
        composeRule.onNodeWithTag("overview_refunds_summary_pill").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("money_refunds_list").assertIsDisplayed()
        composeRule.onNodeWithTag("refund_card_602").assertIsDisplayed()
        composeRule.onNodeWithTag("refund_mark_credited_602").performClick()
        assertEquals(listOf(602L), markedCreditedIds)
        composeRule.onNodeWithTag("refund_dismiss_602").performClick()
        assertEquals(listOf(602L), dismissedIds)
    }
}

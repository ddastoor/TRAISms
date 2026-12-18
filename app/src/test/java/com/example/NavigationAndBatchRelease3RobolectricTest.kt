package com.example

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.ThreadInsightsAndSearchEngine
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class NavigationAndBatchRelease3RobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val dayMs = 24L * 60L * 60L * 1000L
    private val fixedNow = 1_750_000_000_000L

    private fun sampleMessage(
        id: Long,
        body: String,
        timestampMillis: Long,
        isIncoming: Boolean = true,
        extractedOtp: String? = null,
        mmsSubject: String? = null
    ) = SmsMessageEntity(
        id = id,
        threadKey = "NUM_9892046247",
        rawAddress = "+919892046247",
        contactName = "Khushnaz",
        body = body,
        bodySha256 = "sha_r3_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = true,
        isArchived = false,
        category = SmsCategory.PERSONAL,
        extractedOtp = extractedOtp,
        mmsSubject = mmsSubject,
        confidenceScore = 1.0f,
        classificationSource = "CONTACT"
    )

    @Test
    fun threadInsightsEngine_searchesCaseInsensitively_buildsDateBuckets_andExtractsMediaLinksAmountsOtps() {
        val messages = listOf(
            sampleMessage(
                id = 1L,
                body = "Booked Goa flight for Rs. 6,400.00. Itinerary: https://airline.example.com/pnr/AB12CD.",
                timestampMillis = fixedNow - 3L * dayMs
            ),
            sampleMessage(
                id = 2L,
                body = "482910 is your login OTP for Goa resort portal.",
                timestampMillis = fixedNow - 1L * dayMs,
                extractedOtp = "482910"
            ),
            sampleMessage(
                id = 3L,
                body = "Paid Rs. 2,200.00 at Sunset Cafe today!",
                timestampMillis = fixedNow - 1_800_000L,
                isIncoming = false
            )
        )
        val attachments = mapOf(
            1L to listOf(
                MmsAttachmentEntity(
                    id = 90L,
                    messageId = 1L,
                    partIndex = 0,
                    contentType = "image/jpeg",
                    fileName = "boarding_pass.jpg",
                    localFilePath = "/tmp/boarding_pass.jpg",
                    sizeBytes = 12_345L
                )
            )
        )

        val goaMatches = ThreadInsightsAndSearchEngine.searchInThread(messages, "goa")
        assertEquals(listOf(0, 1), goaMatches)

        val otpMatches = ThreadInsightsAndSearchEngine.searchInThread(messages, "482910")
        assertEquals(listOf(1), otpMatches)

        val buckets = ThreadInsightsAndSearchEngine.buildDateBuckets(messages, nowMillis = fixedNow)
        assertEquals(3, buckets.size)
        assertEquals("Today", buckets[0].dateLabel)
        assertEquals(2, buckets[0].firstMessageIndex)
        assertEquals("Yesterday", buckets[1].dateLabel)
        assertEquals(1, buckets[1].firstMessageIndex)

        val insights = ThreadInsightsAndSearchEngine.extractThreadInsights(messages, attachments)
        assertEquals(3, insights.totalMessages)
        assertEquals(2, insights.incomingCount)
        assertEquals(1, insights.outgoingCount)
        assertEquals(1, insights.mediaItems.size)
        assertEquals("boarding_pass.jpg", insights.mediaItems.first().attachment.fileName)
        assertEquals(1, insights.links.size)
        assertEquals("https://airline.example.com/pnr/AB12CD", insights.links.first().url)
        assertEquals(1, insights.otps.size)
        assertEquals("482910", insights.otps.first().otpCode)

        val shared = ThreadInsightsAndSearchEngine.formatSelectedMessagesForShare(
            selectedMessages = listOf(messages[2], messages[0]),
            senderDisplay = "Khushnaz"
        )
        assertTrue(shared.indexOf("Khushnaz:") < shared.indexOf("You:"))
    }

    @Test
    fun threadDetailScreen_inThreadSearch_navigatesMatchesPrevNext_andCloses() {
        val messages = listOf(
            sampleMessage(id = 10L, body = "Flight ticket confirmed for Mumbai", timestampMillis = fixedNow - 3L * dayMs),
            sampleMessage(id = 11L, body = "Let us meet at gate 4", timestampMillis = fixedNow - 2L * dayMs),
            sampleMessage(id = 12L, body = "Here is the Mumbai cab receipt", timestampMillis = fixedNow - 1L * dayMs)
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = messages,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_search_action").performClick()
        composeRule.onNodeWithTag("thread_in_search_bar").assertIsDisplayed()

        composeRule.onNodeWithTag("thread_in_search_input").performTextInput("Mumbai")
        composeRule.onNodeWithTag("thread_in_search_count").assertTextContains("2/2")
        composeRule.onNodeWithTag("thread_search_active_match_12").assertIsDisplayed()

        composeRule.onNodeWithTag("thread_in_search_prev").performClick()
        composeRule.onNodeWithTag("thread_in_search_count").assertTextContains("1/2")
        composeRule.onNodeWithTag("thread_search_active_match_10").assertIsDisplayed()

        composeRule.onNodeWithTag("thread_in_search_close").performClick()
        composeRule.onNodeWithTag("thread_in_search_bar").assertDoesNotExist()
    }

    @Test
    fun threadDetailScreen_jumpToDateAndInfoDrawer_displayBucketsMediaLinksAmountsOtps() {
        val messages = listOf(
            sampleMessage(
                id = 20L,
                body = "Paid Rs. 1,500.00 via https://pay.example.com/tx1",
                timestampMillis = fixedNow - 2L * dayMs
            ),
            sampleMessage(
                id = 21L,
                body = "901234 is your verification OTP.",
                timestampMillis = fixedNow - 60_000L,
                extractedOtp = "901234"
            )
        )
        val attachments = mapOf(
            20L to listOf(
                MmsAttachmentEntity(
                    id = 55L,
                    messageId = 20L,
                    partIndex = 0,
                    contentType = "image/png",
                    fileName = "receipt.png",
                    localFilePath = null,
                    sizeBytes = 2048L
                )
            )
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = messages,
                    attachmentsByMessageId = attachments,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }

        // Open Jump to Date
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_jump_date_action").performClick()
        composeRule.onNodeWithTag("thread_jump_date_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("jump_date_close_button").performClick()

        // Open Thread Info & Media drawer and cycle all 3 tabs (the Money tab was removed in v1.0.105)
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_info_drawer_action").performClick()
        composeRule.onNodeWithTag("thread_info_drawer_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("info_media_item_55").assertIsDisplayed()

        composeRule.onNodeWithTag("info_tab_links").performClick()
        composeRule.onNodeWithTag("info_link_item_20_0").assertIsDisplayed()

        composeRule.onAllNodesWithTag("info_tab_amounts").assertCountEquals(0)

        composeRule.onNodeWithTag("info_tab_otps").performClick()
        composeRule.onNodeWithTag("info_otp_item_21").assertIsDisplayed()
        composeRule.onNodeWithTag("info_otp_item_21").performClick()
        composeRule.onNodeWithTag("thread_info_drawer_dialog").assertDoesNotExist()
    }

    @Test
    fun threadDetailScreen_multiSelect_supportsBatchForwardStarAndDelete_andPreservesLongPressMenu() {
        val messages = listOf(
            sampleMessage(id = 30L, body = "Rs. 2,000.00 debited at Resort", timestampMillis = fixedNow - 120_000L),
            sampleMessage(id = 31L, body = "Rs. 1,000.00 debited at Cafe", timestampMillis = fixedNow - 60_000L)
        )
        var forwardedText: String? = null
        var starredIds: List<Long> = emptyList()
        var deletedIds: List<Long> = emptyList()

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = messages,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    onForwardMessage = { forwardedText = it },
                    onStarMultipleMessages = { starredIds = it },
                    onDeleteMultipleMessages = { deletedIds = it }
                )
            }
        }

        // Long-press preserves existing strictly Copy & Forward message action sheet untouched
        composeRule.onNodeWithTag("thread_message_bubble_30").performTouchInput { longClick() }
        composeRule.onNodeWithTag("message_actions_prompt").assertIsDisplayed()
        composeRule.onNodeWithTag("message_action_copy").assertIsDisplayed()
        composeRule.onNodeWithTag("message_action_forward").assertIsDisplayed()
        composeRule.onNodeWithTag("message_action_copy").performClick()

        // Enter multi-select via overflow menu (⋮ -> Select messages) and tap both messages
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_multi_select_action").performClick()
        composeRule.onNodeWithTag("thread_multi_select_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("thread_message_bubble_30").performClick()
        composeRule.onNodeWithTag("thread_multi_select_count").assertTextContains("1 selected")
        composeRule.onNodeWithTag("thread_message_bubble_31").performClick()
        composeRule.onNodeWithTag("thread_multi_select_count").assertTextContains("2 selected")

        // Expense pack & split was removed in v1.0.106: no split button, even when the messages have amounts
        composeRule.onAllNodesWithTag("thread_batch_pack_split").assertCountEquals(0)
        composeRule.onNodeWithTag("thread_batch_forward").assertIsDisplayed().performClick()
        assertNotNull(forwardedText)
        assertTrue(forwardedText!!.contains("Rs. 2,000.00 debited at Resort"))
        assertTrue(forwardedText!!.contains("Rs. 1,000.00 debited at Cafe"))

        // Re-enter via overflow menu, Select All, and batch Star
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_multi_select_action").performClick()
        composeRule.onNodeWithTag("thread_multi_select_all").performClick()
        composeRule.onNodeWithTag("thread_batch_star").performClick()
        assertEquals(listOf(30L, 31L), starredIds)

        // Re-enter, Select All, and batch Delete
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.onNodeWithTag("thread_multi_select_action").performClick()
        composeRule.onNodeWithTag("thread_multi_select_all").performClick()
        composeRule.onNodeWithTag("thread_batch_delete").performClick()
        assertEquals(listOf(30L, 31L), deletedIds)
    }

    @Test
    fun messagesScreen_avatarTapMultiSelect_batchesReadArchiveCategoryAndDelete() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val helper = SystemSmsHelper(context)
        val threads = listOf(
            ThreadSummary(
                latestMessageId = 41L,
                threadKey = "NUM_9892046247",
                rawAddress = "+919892046247",
                contactName = "Khushnaz",
                latestBody = "See you at 7 PM",
                latestTimestampMillis = fixedNow - 60_000L,
                category = SmsCategory.PERSONAL,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 2,
                messageCount = 4,
                classificationSource = "CONTACT"
            ),
            ThreadSummary(
                latestMessageId = 42L,
                threadKey = "NUM_9811122233",
                rawAddress = "+919811122233",
                contactName = "Rohan",
                latestBody = "Ticket sent",
                latestTimestampMillis = fixedNow - 120_000L,
                category = SmsCategory.PERSONAL,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 1,
                messageCount = 2,
                classificationSource = "CONTACT"
            )
        )
        var markedReadKeys: List<String> = emptyList()
        var archivedKeys: List<String> = emptyList()
        var deletedKeys: List<String> = emptyList()
        var movedCategory: Pair<List<String>, SmsCategory>? = null

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = threads,
                    categoryCounts = emptyMap(),
                    totalMessageCount = 6,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = helper,
                    onSelectCategory = {},
                    onSearchQueryChange = {},
                    onOpenThread = {},
                    onOpenCompose = {},
                    onOpenOnboardingGuide = {},
                    onDismissSetupBanner = {},
                    onArchiveThread = { _, _ -> },
                    onDeleteThread = {},
                    onAssignSenderCategory = { _, _, _, _ -> },
                    onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                    onRequestCountInCurrentTab = { 2 },
                    onDeleteAllInApp = {},
                    onTriggerDeviceSync = {},
                    onSeedDemoInbox = {},
                    onBatchMarkThreadsRead = { markedReadKeys = it },
                    onBatchArchiveThreads = { keys, _ -> archivedKeys = keys },
                    onBatchDeleteThreads = { deletedKeys = it },
                    onBatchAssignCategory = { targets, cat, _ -> movedCategory = targets.map { it.first } to cat }
                )
            }
        }

        // Tap first avatar -> enters multi-select with 1 selected; tap second row -> 2 selected
        composeRule.onNodeWithTag("thread_avatar_NUM_9892046247").performClick()
        composeRule.onNodeWithTag("inbox_multi_select_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inbox_multi_select_count").assertTextContains("1 selected")
        composeRule.onNodeWithTag("thread_row_NUM_9811122233").performClick()
        composeRule.onNodeWithTag("inbox_multi_select_count").assertTextContains("2 selected")

        // Batch Mark Read
        composeRule.onNodeWithTag("inbox_batch_mark_read").performClick()
        assertEquals(setOf("NUM_9892046247", "NUM_9811122233"), markedReadKeys.toSet())

        // Re-enter via overflow menu -> Select All -> Batch Archive
        composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
        composeRule.onNodeWithTag("menu_inbox_multi_select").performClick()
        composeRule.onNodeWithTag("inbox_multi_select_all").performClick()
        composeRule.onNodeWithTag("inbox_batch_archive").performClick()
        assertEquals(setOf("NUM_9892046247", "NUM_9811122233"), archivedKeys.toSet())

        // Re-enter via avatar -> Move Category -> TRANSACTIONAL
        composeRule.onNodeWithTag("thread_avatar_NUM_9892046247").performClick()
        composeRule.onNodeWithTag("inbox_batch_move_category").performClick()
        composeRule.onNodeWithTag("inbox_batch_category_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_category_option_TRANSACTIONAL").performClick()
        assertEquals(listOf("NUM_9892046247") to SmsCategory.TRANSACTIONAL, movedCategory)

        // Re-enter via avatar -> Batch Delete
        composeRule.onNodeWithTag("thread_avatar_NUM_9811122233").performClick()
        composeRule.onNodeWithTag("inbox_batch_delete").performClick()
        assertEquals(listOf("NUM_9811122233"), deletedKeys)
    }

    private fun createComposeSnapshotSyncRule(): TestRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                flushMainLooperAndSnapshots()
                val pendingApply = AtomicBoolean(false)
                val observerHandle: ObserverHandle = Snapshot.registerGlobalWriteObserver {
                    if (pendingApply.compareAndSet(false, true)) {
                        Handler(Looper.getMainLooper()).post {
                            pendingApply.set(false)
                            Snapshot.sendApplyNotifications()
                        }
                    }
                }
                try {
                    base.evaluate()
                } finally {
                    observerHandle.dispose()
                    runCatching { flushMainLooperAndSnapshots() }
                }
            }
        }
    }

    private fun flushMainLooperAndSnapshots() {
        runCatching {
            val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]
            if (dispatcher != null) {
                val callbackField = dispatcher.javaClass.getDeclaredField("dispatchCallback").apply {
                    isAccessible = true
                }
                (callbackField.get(dispatcher) as? Runnable)?.run()
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Snapshot.sendApplyNotifications()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}

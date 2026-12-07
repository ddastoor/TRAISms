package com.example

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.OfflineSmsTtsSpeaker
import com.example.data.sms.SyncProgressState
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MarkUnreadAndTtsStopRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: TraiSmsApp
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        runBlocking {
            app.container.database.smsDao().deleteAllMessages()
            app.container.settingsStore.updateSettings {
                AppSettings(onboardingDismissed = true)
            }
        }
    }

    private fun sms(
        id: Long,
        threadKey: String,
        rawAddress: String = "+919811122233",
        body: String = "Hello message $id",
        timestampMillis: Long = 1_765_000_000_000L + id * 10_000L,
        isIncoming: Boolean = true,
        isRead: Boolean = true,
        isArchived: Boolean = false,
        category: SmsCategory = SmsCategory.PERSONAL
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        body = body,
        bodySha256 = "h_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = isRead,
        isArchived = isArchived,
        category = category
    )

    @Test
    fun `01 individual SMS mark unread flips only target incoming message and ignores outgoing`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        dao.insertMessage(sms(1L, "T1", isIncoming = true, isRead = true))
        dao.insertMessage(sms(2L, "T1", isIncoming = true, isRead = true))
        dao.insertMessage(sms(3L, "T1", isIncoming = false, isRead = true))

        assertTrue(repo.markMessageAsUnread(1L).getOrDefault(false))
        assertFalse(dao.getMessageById(1L)!!.isRead)
        assertTrue(dao.getMessageById(2L)!!.isRead)

        // Outgoing message cannot be marked unread
        assertFalse(repo.markMessageAsUnread(3L).getOrDefault(true))
        assertTrue(dao.getMessageById(3L)!!.isRead)
    }

    @Test
    fun `02 whole conversation mark unread marks strictly latest incoming message so badge is 1`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        dao.insertMessage(sms(10L, "T_MULTI", timestampMillis = 1_000L, isIncoming = true, isRead = true))
        dao.insertMessage(sms(11L, "T_MULTI", timestampMillis = 2_000L, isIncoming = true, isRead = true))
        dao.insertMessage(sms(12L, "T_MULTI", timestampMillis = 3_000L, isIncoming = false, isRead = true))
        dao.insertMessage(sms(13L, "T_OUT_ONLY", timestampMillis = 4_000L, isIncoming = false, isRead = true))

        assertTrue(repo.markThreadAsUnread("T_MULTI"))
        assertTrue("Older incoming msg stays read", dao.getMessageById(10L)!!.isRead)
        assertFalse("Latest incoming msg becomes unread", dao.getMessageById(11L)!!.isRead)
        assertEquals(1, dao.countUnreadInCategory(SmsCategory.PERSONAL))

        // Outgoing-only thread returns false cleanly
        assertFalse(repo.markThreadAsUnread("T_OUT_ONLY"))
    }

    @Test
    fun `03 category mark all unread affects strictly active conversations in target category`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        // Active Personal thread A (2 incoming messages -> only newest flips)
        dao.insertMessage(sms(20L, "P_A", timestampMillis = 1_000L, category = SmsCategory.PERSONAL, isRead = true))
        dao.insertMessage(sms(21L, "P_A", timestampMillis = 2_000L, category = SmsCategory.PERSONAL, isRead = true))
        // Active Personal thread B (1 incoming message)
        dao.insertMessage(sms(22L, "P_B", timestampMillis = 3_000L, category = SmsCategory.PERSONAL, isRead = true))
        // Archived Personal thread (must NOT be touched)
        dao.insertMessage(sms(23L, "P_ARCH", timestampMillis = 4_000L, category = SmsCategory.PERSONAL, isArchived = true, isRead = true))
        // Active Transactional thread (other category -> must NOT be touched)
        dao.insertMessage(sms(24L, "TXN_A", timestampMillis = 5_000L, category = SmsCategory.TRANSACTIONAL, isRead = true))

        val markedCount = repo.markAllActiveInCategoryAsUnread(SmsCategory.PERSONAL)
        assertEquals(2, markedCount)
        assertTrue(dao.getMessageById(20L)!!.isRead)
        assertFalse(dao.getMessageById(21L)!!.isRead)
        assertFalse(dao.getMessageById(22L)!!.isRead)
        assertTrue("Archived Personal thread must stay read", dao.getMessageById(23L)!!.isRead)
        assertTrue("Transactional thread must stay read", dao.getMessageById(24L)!!.isRead)
        assertEquals(2, dao.countUnreadInCategory(SmsCategory.PERSONAL))
        assertEquals(0, dao.countUnreadInCategory(SmsCategory.TRANSACTIONAL))
    }

    @Test
    fun `04 LeftSwipeAction MARK_UNREAD persists cleanly in encrypted settings store`() = runBlocking {
        app.container.settingsStore.updateSettings {
            it.copy(
                leftSwipeAction = LeftSwipeAction.MARK_UNREAD,
                rightSwipeAction = LeftSwipeAction.ARCHIVE
            )
        }
        val restored = app.container.settingsStore.getSettingsSnapshot()
        assertEquals(LeftSwipeAction.MARK_UNREAD, restored.leftSwipeAction)
        assertEquals(LeftSwipeAction.ARCHIVE, restored.rightSwipeAction)
    }

    @Test
    fun `05 thread detail individual mark unread stays in thread and suppresses auto-read while thread mark unread returns back`() {
        var markReadCalls = 0
        var backCalled = false
        var threadMarkedUnreadKey: String? = null
        var messagesState by mutableStateOf(
            listOf(
                sms(101L, "NUM_9811122233", body = "First incoming SMS", isIncoming = true, isRead = true)
            )
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9811122233",
                    messages = messagesState,
                    onBack = { backCalled = true },
                    onMarkThreadRead = { markReadCalls++ },
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    onMarkMessageUnread = { id, cb ->
                        messagesState = messagesState.map { if (it.id == id) it.copy(isRead = false) else it }
                        cb(true)
                    },
                    onMarkThreadUnread = { key, cb ->
                        threadMarkedUnreadKey = key
                        cb(true)
                    }
                )
            }
        }
        composeRule.waitForIdle()
        val initialReadCalls = markReadCalls

        // Long-press bubble -> Mark as unread
        composeRule.onNodeWithTag("thread_message_text_101", useUnmergedTree = true).performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("message_action_mark_unread").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Must stay in thread, show visible Unread badge, and NOT trigger auto mark-read again
        assertFalse(backCalled)
        assertEquals(initialReadCalls, markReadCalls)
        composeRule.onNodeWithTag("thread_message_unread_badge_101").assertIsDisplayed()

        // Overflow -> Mark conversation as unread -> calls callback & returns back to Inbox
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_mark_unread_action").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals("NUM_9811122233", threadMarkedUnreadKey)
        assertTrue("Marking whole conversation unread should return to Inbox", backCalled)
    }

    @Test
    fun `06 TTS read aloud shows pinned bar with speed cycling and stops cleanly from both bar and bubble chip`() {
        val sampleMsgs = listOf(
            sms(201L, "NUM_9811122233", body = "Your courier package arrives at 4 PM today.", isIncoming = true, isRead = true)
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9811122233",
                    messages = sampleMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        // Open Send To -> tap Read aloud
        composeRule.onNodeWithTag("send_to_action_201").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("send_to_read_aloud_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Pinned TTS audio bar + inline Stop chip are visible and interactive
        composeRule.onNodeWithTag("tts_reading_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("tts_stop_button").assertIsDisplayed()
        composeRule.onNodeWithTag("bubble_stop_tts_201").assertIsDisplayed()
        composeRule.onNodeWithText("1.0x").assertIsDisplayed()

        // Cycle playback speed 1.0x -> 1.25x -> 1.5x -> 1.0x
        composeRule.onNodeWithTag("tts_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1.25x").assertIsDisplayed()

        composeRule.onNodeWithTag("tts_speed_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1.5x").assertIsDisplayed()

        // Stop midway via pinned Stop button
        composeRule.onNodeWithTag("tts_stop_button").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("tts_reading_banner").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("bubble_stop_tts_201").fetchSemanticsNodes().size)

        // Start again and verify inline bubble Stop chip also stops cleanly
        composeRule.onNodeWithTag("send_to_action_201").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("send_to_read_aloud_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bubble_stop_tts_201").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("tts_reading_banner").fetchSemanticsNodes().size)

        // Pure helper unit assertions for speed cycle
        assertEquals(1.25f, OfflineSmsTtsSpeaker.nextSpeechRate(1.0f), 0.001f)
        assertEquals(1.5f, OfflineSmsTtsSpeaker.nextSpeechRate(1.25f), 0.001f)
        assertEquals(1.0f, OfflineSmsTtsSpeaker.nextSpeechRate(1.5f), 0.001f)
    }

    @Test
    fun `07 inbox overflow mark all unread requires confirmation and batch mark unread triggers callback`() {
        var confirmedUnreadCategory: SmsCategory? = null
        var batchUnreadKeys: List<String> = emptyList()
        val readThread = ThreadSummary(
            latestMessageId = 301L,
            threadKey = "NUM_9811122233",
            rawAddress = "+919811122233",
            contactName = "Aarav",
            latestBody = "See you tomorrow!",
            latestTimestampMillis = 1_765_000_000_000L,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 0,
            messageCount = 2,
            classificationSource = "CONTACT"
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = listOf(readThread),
                    categoryCounts = mapOf(
                        SmsCategory.PERSONAL to CategoryUnreadCount(
                            category = SmsCategory.PERSONAL,
                            unreadCount = 0,
                            totalCount = 2
                        )
                    ),
                    totalMessageCount = 2,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.MARK_UNREAD,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = app.container.systemSmsHelper,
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
                    showUnreadOnly = false,
                    onBatchMarkThreadsUnread = { keys, cb ->
                        batchUnreadKeys = keys
                        cb(keys.size)
                    },
                    onMarkAllUnreadInCurrentTab = { cat, cb ->
                        confirmedUnreadCategory = cat
                        cb(1)
                    }
                )
            }
        }
        composeRule.waitForIdle()

        // Overflow -> Mark all as unread in Personal -> confirmation dialog -> Confirm
        composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_mark_all_unread_in_tab").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("confirm_mark_all_unread_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("confirm_mark_all_unread_button").performClick()
        composeRule.waitForIdle()
        assertEquals(SmsCategory.PERSONAL, confirmedUnreadCategory)

        // Multi-select via avatar tap -> batch mark unread
        composeRule.onNodeWithTag("thread_avatar_NUM_9811122233").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inbox_batch_mark_unread").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("NUM_9811122233"), batchUnreadKeys)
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
        runCatching { Snapshot.sendApplyNotifications() }
        runCatching { Shadows.shadowOf(Looper.getMainLooper()).idle() }
    }
}

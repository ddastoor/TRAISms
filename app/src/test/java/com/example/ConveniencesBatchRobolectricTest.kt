package com.example

import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ReplyQuoteFormatter
import com.example.data.sms.SmsNotificationActionReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.db.ThreadSummary
import com.example.ui.common.swipeToCall
import com.example.ui.common.timedMuteOptions
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar

/** Batch A conveniences: emoji cost, timed mute, swipe-away = read, Call swipe, edit & resend. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ConveniencesBatchRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings { AppSettings(initialSyncCompleted = true, onboardingDismissed = true) }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    @Test
    fun emojiDetectionAndRemovalKeepsOtherScripts() {
        assertTrue(ReplyQuoteFormatter.containsEmoji("On my way 🚗"))
        assertTrue(ReplyQuoteFormatter.containsEmoji("Thanks 👍🏽"))
        assertFalse(ReplyQuoteFormatter.containsEmoji("नमस्ते, on my way"))
        assertFalse(ReplyQuoteFormatter.containsEmoji("Plain text 123"))
        assertEquals("On my way", ReplyQuoteFormatter.stripEmoji("On my way 🚗"))
        assertEquals("Love it", ReplyQuoteFormatter.stripEmoji("Love ❤️ it"))
        assertEquals("Family", ReplyQuoteFormatter.stripEmoji("Family 👨‍👩‍👧"))
        assertEquals("नमस्ते", ReplyQuoteFormatter.stripEmoji("नमस्ते 🙏"))
        // Removing the emoji brings a short message back to the cheaper GSM-7 encoding.
        assertTrue(ReplyQuoteFormatter.calculateSmsSegments("Running late 🙏").isUnicode)
        assertFalse(ReplyQuoteFormatter.calculateSmsSegments(ReplyQuoteFormatter.stripEmoji("Running late 🙏")).isUnicode)
    }

    @Test
    fun timedMuteOptionsEndAtTheRightTimes() {
        val evening = Calendar.getInstance().apply { set(2026, Calendar.JUNE, 15, 21, 30, 0); set(Calendar.MILLISECOND, 0) }
        val options = timedMuteOptions(evening.timeInMillis)
        assertEquals(listOf("For 1 hour", "For 8 hours", "Until 8 AM tomorrow"), options.map { it.label })
        assertEquals(evening.timeInMillis + 3_600_000L, options[0].untilMillis)
        val nextMorning = Calendar.getInstance().apply { timeInMillis = options[2].untilMillis }
        assertEquals(16, nextMorning.get(Calendar.DAY_OF_MONTH))
        assertEquals(8, nextMorning.get(Calendar.HOUR_OF_DAY))

        val earlyMorning = Calendar.getInstance().apply { set(2026, Calendar.JUNE, 15, 6, 0, 0); set(Calendar.MILLISECOND, 0) }
        val early = timedMuteOptions(earlyMorning.timeInMillis)
        assertEquals("Until 8 AM", early[2].label)
        assertEquals(earlyMorning.timeInMillis + 2 * 3_600_000L, early[2].untilMillis)
    }

    @Test
    fun timedMuteLiftsItselfWhenTimeIsUp(): Unit = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.mutedThreadDao()
        val past = System.currentTimeMillis() - 1_000L
        val future = System.currentTimeMillis() + 3_600_000L

        repo.muteThreadsUntil(listOf("NUM_9811001100"), past)
        repo.muteThreadsUntil(listOf("NUM_9811002200"), future)
        assertTrue(dao.getMutedThread("NUM_9811001100") != null)

        assertEquals(1, repo.expireTimedMutes())
        assertNull(dao.getMutedThread("NUM_9811001100"))
        assertTrue(dao.getMutedThread("NUM_9811002200") != null)
        assertEquals(setOf("NUM_9811002200"), app.container.settingsStore.getSettingsSnapshot().timedMuteUntil.keys)

        // Unmuting by hand forgets the pending timer.
        repo.setThreadMuted("NUM_9811002200", muted = false)
        assertTrue(app.container.settingsStore.getSettingsSnapshot().timedMuteUntil.isEmpty())
    }

    @Test
    fun swipingANotificationAwayMarksReadOnlyWhenTurnedOn(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val id = dao.insertMessage(message(id = 0L, body = "See you at 8", isIncoming = true, isRead = false))

        fun dismiss() {
            SmsNotificationActionReceiver().onReceive(
                context,
                Intent(context, SmsNotificationActionReceiver::class.java).apply {
                    action = SmsNotificationHelper.ACTION_DISMISSED
                    putExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, id)
                    putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, "NUM_9811001100")
                }
            )
        }

        dismiss()
        Thread.sleep(300)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dao.getMessageById(id)!!.isRead)

        app.container.settingsStore.updateSettings { it.copy(notificationSwipeMarksRead = true) }
        dismiss()
        waitFor { dao.getMessageById(id)!!.isRead }
    }

    @Test
    fun callSwipeDialsPeopleAndExplainsForBusinesses() {
        val messages = mutableListOf<String>()
        swipeToCall(context, thread(rawAddress = "+919811001100", threadKey = "NUM_9811001100")) { messages += it }
        val started = Shadows.shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, started.action)
        assertTrue(started.dataString!!.contains("9811001100"))
        assertTrue(messages.isEmpty())

        swipeToCall(context, thread(rawAddress = "VM-HDFCBK-T", threadKey = "VM-HDFCBK-T")) { messages += it }
        assertEquals(listOf("Only phone numbers can be called"), messages)
    }

    @Test
    fun failedMessageCanBeEditedAndEmojiRemoved() {
        val failed = message(id = 42L, body = "Reached the gate 🚪", isIncoming = false, isRead = true)
            .copy(deliveryStatus = "FAILED")
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = failed.threadKey,
                    messages = listOf(failed),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.onNodeWithTag("edit_failed_msg_42", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_reply_input").assertTextContains("Reached the gate 🚪")
        composeRule.onNodeWithTag("thread_sms_segment_counter", useUnmergedTree = true)
            .assertTextContains("Unicode", substring = true)
        composeRule.onNodeWithTag("thread_remove_emoji_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_reply_input").assertTextContains("Reached the gate")
        composeRule.onNodeWithTag("thread_reply_input").performTextReplacement("Plain words")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_remove_emoji_button").assertDoesNotExist()
    }

    private fun message(id: Long, body: String, isIncoming: Boolean, isRead: Boolean) = SmsMessageEntity(
        id = id,
        threadKey = "NUM_9811001100",
        rawAddress = "+919811001100",
        contactName = null,
        body = body,
        bodySha256 = "conv_${body.hashCode()}",
        timestampMillis = 1_740_002_000_000L,
        isIncoming = isIncoming,
        isRead = isRead,
        category = SmsCategory.PERSONAL
    )

    private fun thread(rawAddress: String, threadKey: String) = ThreadSummary(
        latestMessageId = 1L,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = null,
        latestBody = "Hello",
        latestTimestampMillis = 1_740_002_000_000L,
        category = SmsCategory.PERSONAL,
        extractedOtp = null,
        isArchived = false,
        unreadCount = 0,
        messageCount = 1,
        classificationSource = "TEST"
    )

    private suspend fun waitFor(timeoutMillis: Long = 10_000L, predicate: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        assertTrue("Condition not met in ${timeoutMillis}ms", predicate())
    }
}

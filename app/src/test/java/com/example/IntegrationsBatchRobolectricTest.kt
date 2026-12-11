package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.BirthdayWishes
import com.example.data.sms.ConversationShortcuts
import com.example.data.sms.IncomingShareHandler
import com.example.data.sms.SystemSmsHelper
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar

/** Batch E (part 1): direct share, image search, birthday wishes, running late. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class IntegrationsBatchRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun birthdaysMatchAllContactDateFormats() {
        assertTrue(BirthdayWishes.isBirthdayOn("1990-12-11", Calendar.DECEMBER, 11))
        assertTrue(BirthdayWishes.isBirthdayOn("--12-11", Calendar.DECEMBER, 11))
        assertTrue(BirthdayWishes.isBirthdayOn("12-11", Calendar.DECEMBER, 11))
        assertFalse(BirthdayWishes.isBirthdayOn("1990-12-12", Calendar.DECEMBER, 11))
        assertFalse(BirthdayWishes.isBirthdayOn("garbage", Calendar.DECEMBER, 11))
        assertEquals("Happy birthday Asha! Wishing you a wonderful year ahead.", BirthdayWishes.wishText("Asha"))
    }

    @Test
    fun directShareOpensTheComposerForThatPerson() {
        assertEquals("convo:+919811001100", ConversationShortcuts.shortcutIdFor("+919811001100"))
        assertEquals("+919811001100", ConversationShortcuts.recipientFromShortcutId("convo:+919811001100"))
        assertNull(ConversationShortcuts.recipientFromShortcutId("shortcut_new_sms"))
        assertNull(ConversationShortcuts.recipientFromShortcutId(null))

        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Look at this")
            putExtra(Intent.EXTRA_SHORTCUT_ID, "convo:+919811001100")
        }
        val result = IncomingShareHandler.consumeIncomingShareIntent(share, SystemSmsHelper(context))
        assertNotNull(result)
        assertEquals("+919811001100", result!!.recipient)
        assertEquals("Look at this", result.body)

        val plainShare = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Hello")
        }
        assertEquals("", IncomingShareHandler.consumeIncomingShareIntent(plainShare, SystemSmsHelper(context))!!.recipient)
    }

    @Test
    fun imageSearchPrefersLens() {
        val uri = Uri.parse("content://com.traisms.app.mmsfileprovider/mms_share/photo.jpg")
        assertTrue(AppIntegrationHelper.launchImageSearch(context, uri, "image/jpeg"))
        val started = Shadows.shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals(Intent.ACTION_SEND, started.action)
        assertEquals("com.google.ar.lens", started.`package`)
        assertTrue(started.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun runningLateFillsTheMessageBox() {
        val msg = SmsMessageEntity(
            id = 9L,
            threadKey = "NUM_9811001100",
            rawAddress = "+919811001100",
            contactName = "Asha",
            body = "See you at 7",
            bodySha256 = "late_1",
            timestampMillis = 1_740_002_000_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.PERSONAL
        )
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = msg.threadKey,
                    messages = listOf(msg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    quickReplyTemplates = listOf("On my way!")
                )
            }
        }
        composeRule.onNodeWithTag("running_late_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("running_late_10").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_reply_input").assertTextContains("Running about 10 minutes late, sorry!")
    }
}

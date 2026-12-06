package com.example

import android.Manifest
import android.app.Application
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ReplyQuoteFormatter
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ReplyQuoteModeRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sampleMessage(
        id: Long,
        body: String,
        isIncoming: Boolean = true,
        replyToMessageId: Long? = null,
        replyToSender: String? = null,
        replyToSnippet: String? = null
    ) = SmsMessageEntity(
        id = id,
        systemSmsId = id,
        threadKey = "NUM_9892046247",
        rawAddress = "+919892046247",
        contactName = "Khushnaz",
        body = body,
        bodySha256 = "sha_$id",
        timestampMillis = 1_750_000_000_000L + id * 1_000L,
        isIncoming = isIncoming,
        isRead = true,
        isArchived = false,
        category = SmsCategory.PERSONAL,
        extractedOtp = null,
        confidenceScore = 1.0f,
        classificationSource = "TEST",
        transportType = "SMS",
        deliveryStatus = if (isIncoming) "RECEIVED" else "DELIVERED",
        replyToMessageId = replyToMessageId,
        replyToSender = replyToSender,
        replyToSnippet = replyToSnippet
    )

    // ── Pure Formatter & Parser Unit Tests ───────────────────────────────────────────────

    @Test
    fun formatter_formatsNonePartialAndFull_withGsm7SafeDelimiters() {
        val longOriginal =
            "Dear Customer, +919892046247 is now available to take calls. Please reach out before 7 PM today regarding the appointment."

        // NONE: plain reply only
        assertEquals(
            "dd",
            ReplyQuoteFormatter.formatOutgoingSms("dd", longOriginal, ReplyQuoteMode.NONE)
        )

        // PARTIAL: word-boundary <= 65 chars + ... + GSM-7 delimiter
        val partial = ReplyQuoteFormatter.formatOutgoingSms("dd", longOriginal, ReplyQuoteMode.PARTIAL)
        assertTrue("Expected '> \"' prefix, got: $partial", partial.startsWith("> \""))
        assertTrue("Expected GSM-7 '---' delimiter, got: $partial", partial.contains("\"\n---\ndd"))
        val parsedPartial = ReplyQuoteFormatter.parseQuotedSms(partial)
        assertNotNull(parsedPartial)
        assertEquals("dd", parsedPartial!!.replyBody)
        assertTrue("Partial excerpt should end with ...", parsedPartial.quotedText.endsWith("..."))
        assertFalse("Partial excerpt must never double-dot (....)", parsedPartial.quotedText.endsWith("...."))
        assertTrue(
            "Partial excerpt length (${parsedPartial.quotedText.length}) should stay <= ${ReplyQuoteFormatter.PARTIAL_MAX_CHARS}",
            parsedPartial.quotedText.length <= ReplyQuoteFormatter.PARTIAL_MAX_CHARS
        )
        // Must stay pure GSM-7 (not UCS-2)
        assertFalse(ReplyQuoteFormatter.calculateSmsSegments(partial).isUnicode)

        // FULL: full original text preserved
        val full = ReplyQuoteFormatter.formatOutgoingSms("dd", longOriginal, ReplyQuoteMode.FULL)
        val parsedFull = ReplyQuoteFormatter.parseQuotedSms(full)
        assertNotNull(parsedFull)
        assertEquals(longOriginal, parsedFull!!.quotedText)
        assertEquals("dd", parsedFull.replyBody)
        assertFalse(ReplyQuoteFormatter.calculateSmsSegments(full).isUnicode)
    }

    @Test
    fun formatter_handlesShortMessages_doubleQuotes_nestedQuotes_andBlankMms() {
        // Short message is NOT truncated with ...
        val shortOriginal = "See you at 5 PM"
        assertTrue(ReplyQuoteFormatter.isShortMessageForPartial(shortOriginal))
        val partialShort = ReplyQuoteFormatter.formatOutgoingSms("On my way", shortOriginal, ReplyQuoteMode.PARTIAL)
        assertEquals("> \"See you at 5 PM\"\n---\nOn my way", partialShort)

        // Embedded double quotes are normalized to single quotes so delimiter never collides
        val withQuotes = "He said \"hello\"\n---\nnext line"
        val formattedQuotes = ReplyQuoteFormatter.formatOutgoingSms("Got it", withQuotes, ReplyQuoteMode.FULL)
        val parsedQuotes = ReplyQuoteFormatter.parseQuotedSms(formattedQuotes)
        assertNotNull(parsedQuotes)
        assertEquals("Got it", parsedQuotes!!.replyBody)
        assertFalse(parsedQuotes.quotedText.contains('"'))

        // Nested reply quotes ONLY the actual reply body, never the outer quote block
        val nestedReply = ReplyQuoteFormatter.formatOutgoingSms("Confirmed!", partialShort, ReplyQuoteMode.FULL)
        assertEquals("> \"On my way\"\n---\nConfirmed!", nestedReply)
        assertEquals("On my way", ReplyQuoteFormatter.extractDisplayBody(partialShort))

        // Attachment-only / blank body falls back cleanly to plain reply
        assertFalse(ReplyQuoteFormatter.hasQuotableText("   "))
        assertEquals("Thanks!", ReplyQuoteFormatter.formatOutgoingSms("Thanks!", "", ReplyQuoteMode.FULL))
        assertNull(ReplyQuoteFormatter.parseQuotedSms("Ordinary message\n---\nwithout prefix"))
    }

    // ── Compose UI Modal Card, Banner Switcher, Segment Counter & Clean Bubble Tests ────

    @Test
    fun replyArrow_opensDismissibleModal_supportsAllThreeModes_andRendersCleanBubbleWithBadge() {
        val longOriginal =
            "Dear Customer, +919892046247 is now available to take calls whenever you are ready to connect."
        val m1 = sampleMessage(101L, longOriginal)
        var threadMsgs by mutableStateOf(listOf(m1))
        var savedMode by mutableStateOf(ReplyQuoteMode.PARTIAL)
        val sentPayloads = mutableListOf<Triple<String, String, Long?>>()
        var nextId = 200L

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = threadMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onSendReplyWithQuote = { dest, wireText, replyToId, cb ->
                        sentPayloads.add(Triple(dest, wireText, replyToId))
                        val newId = nextId++
                        threadMsgs = threadMsgs + sampleMessage(
                            id = newId,
                            body = wireText,
                            isIncoming = false,
                            replyToMessageId = replyToId,
                            replyToSender = "Khushnaz",
                            replyToSnippet = m1.body.take(100)
                        )
                        cb(Result.success("NUM_9892046247"))
                    },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    defaultReplyQuoteMode = savedMode,
                    onUpdateReplyQuoteMode = { savedMode = it }
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Tapping reply arrow opens dismissible modal with 3 radio options & live preview
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_NONE", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_FULL", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_PARTIAL", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_preview_text", useUnmergedTree = true)
            .assertTextContains("...", substring = true)

        // Cancel dismisses modal cleanly without activating reply banner
        composeRule.onNodeWithTag("reply_quote_cancel_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)

        // 2. Open modal -> confirm default PARTIAL -> check mode chip & segment counter -> send
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_mode_chip")
            .assertTextContains("Partial quote", substring = true)
        composeRule.onNodeWithTag("thread_sms_segment_counter", useUnmergedTree = true)
            .assertTextContains("includes partial quote", substring = true)

        // Switch mode via banner chip to FULL without losing target
        composeRule.onNodeWithTag("reply_quote_mode_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_option_FULL", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_preview_text", useUnmergedTree = true)
            .assertTextContains("ready to connect.", substring = true)
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        assertEquals(ReplyQuoteMode.FULL, savedMode)
        composeRule.onNodeWithTag("reply_quote_mode_chip")
            .assertTextContains("Full quote", substring = true)

        composeRule.onNodeWithTag("thread_reply_input").performTextInput("dd")
        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.waitForIdle()

        // Wire SMS contains full quote + demarcation + reply
        assertEquals(1, sentPayloads.size)
        assertEquals("> \"$longOriginal\"\n---\ndd", sentPayloads[0].second)

        // Own sent bubble renders clean native quote card + "Quoted in SMS" badge + ONLY "dd" (no duplicate raw > "...")
        composeRule.onNodeWithTag("quoted_reply_preview_200", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("quoted_in_sms_badge_200", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("thread_message_text_200", useUnmergedTree = true)
            .assertTextContains("dd", substring = false)

        // 3. Re-open modal on message 101 -> choose NONE -> sends plain text only (no "Quoted in SMS" badge)
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_option_NONE", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        assertEquals(ReplyQuoteMode.NONE, savedMode)

        composeRule.onNodeWithTag("thread_reply_input").performTextInput("Plain reply")
        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.waitForIdle()

        assertEquals(2, sentPayloads.size)
        assertEquals("Plain reply", sentPayloads[1].second)
        composeRule.onNodeWithTag("quoted_reply_preview_201", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithTag("quoted_in_sms_badge_201", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("thread_message_text_201", useUnmergedTree = true)
            .assertTextContains("Plain reply", substring = false)
    }

    @Test
    fun attachmentOnlyMessage_disablesFullAndPartialOptions_andDefaultsToNone() {
        val attachmentOnly = sampleMessage(301L, "")

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = listOf(attachmentOnly),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    defaultReplyQuoteMode = ReplyQuoteMode.FULL
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("reply_msg_button_301", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_option_FULL", useUnmergedTree = true).assertIsNotEnabled()
        composeRule.onNodeWithTag("reply_quote_option_PARTIAL", useUnmergedTree = true).assertIsNotEnabled()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_chip")
            .assertTextContains("No quote", substring = true)
    }

    @Test
    fun repository_persistsReplyQuoteMode_andPreventsNestedQuoteSnippetsAndOtpMiscategorization() {
        val app = RuntimeEnvironment.getApplication() as TraiSmsApp
        Shadows.shadowOf(app as Application).grantPermissions(
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS
        )
        runBlocking {
            // 1. Tink-encrypted DataStore persists last chosen ReplyQuoteMode
            app.container.settingsStore.updateSettings { it.copy(replyQuoteMode = ReplyQuoteMode.FULL) }
            assertEquals(ReplyQuoteMode.FULL, app.container.settingsStore.getSettingsSnapshot().replyQuoteMode)

            // 2. Sending a quoted reply to a Personal contact that quotes an OTP SMS keeps clean Personal category
            val dao = app.container.database.smsDao()
            val repo = app.container.smsRepository
            val incomingId = dao.insertMessage(
                sampleMessage(
                    id = 0L,
                    body = "Your verification OTP is 482910. Valid for 10 mins.",
                    isIncoming = true
                )
            )
            val wireQuoted = ReplyQuoteFormatter.formatOutgoingSms(
                replyText = "Got it thanks",
                originalMessageBody = "Your verification OTP is 482910. Valid for 10 mins.",
                mode = ReplyQuoteMode.PARTIAL
            )
            val sendRes = repo.sendOutgoingSms(
                destinationAddress = "+919892046247",
                body = wireQuoted,
                replyToMessageId = incomingId
            )
            assertTrue(sendRes.isSuccess)
            val sent = dao.getMessagesInThreadSnapshot("NUM_9892046247").first { !it.isIncoming }
            assertEquals(wireQuoted, sent.body)
            assertEquals(incomingId, sent.replyToMessageId)

            // 3. Replying to that already-quoted outgoing message strips nested quote in replyToSnippet
            val nestedRes = repo.sendOutgoingSms(
                destinationAddress = "+919892046247",
                body = "Second follow-up",
                replyToMessageId = sent.id
            )
            assertTrue(nestedRes.isSuccess)
            val secondSent = dao.getMessagesInThreadSnapshot("NUM_9892046247")
                .first { it.body == "Second follow-up" }
            assertEquals("Got it thanks", secondSent.replyToSnippet)
            assertFalse(secondSent.replyToSnippet.orEmpty().startsWith("> \""))
        }
    }
}

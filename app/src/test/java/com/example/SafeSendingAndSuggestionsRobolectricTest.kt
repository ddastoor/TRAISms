package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.ReplySuggestionEngine
import com.example.domain.classifier.SenderDirectory
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.security.ScamShieldDetector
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
import org.robolectric.annotation.Config

/** Batch C (part 1): Undo Send, OTP-sharing warning, sender badges / fake bank, reply suggestions, copy buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class SafeSendingAndSuggestionsRobolectricTest {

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
    fun replySuggestionsFitTheMessage() {
        assertEquals(listOf("On my way", "Reached", "Call you in 5"), ReplySuggestionEngine.suggest("Where are you?"))
        assertEquals("Calling you now", ReplySuggestionEngine.suggest("Please call me when free").first())
        assertEquals(listOf("Yes", "No", "Will call you"), ReplySuggestionEngine.suggest("Did you get the tickets?"))
        assertEquals("Good morning!", ReplySuggestionEngine.suggest("Good morning beta").first())
        assertEquals("Welcome!", ReplySuggestionEngine.suggest("Thanks a lot").first())
        assertTrue(ReplySuggestionEngine.suggest("   ").isEmpty())
        // Suggestions never contain emoji, so they never make the SMS a costlier Unicode message.
        listOf("Where are you?", "Thanks", "hi", "ok done", "Random note").flatMap(ReplySuggestionEngine::suggest).forEach {
            assertTrue(it, it.all { ch -> ch.code < 0x7F })
        }
    }

    @Test
    fun moreCopyButtons() {
        val upi = SmartEntityExtractor.extract(
            "VM-HDFCBK-T",
            "Rs 500 paid to rohan@okicici. UPI Ref No 512345678901.",
            SmsCategory.TRANSACTIONAL
        ).filter { it.kind == SmartEntityKind.COPY_TEXT }
        assertEquals(listOf("Copy UPI ID", "Copy UTR"), upi.map { it.label })
        assertEquals(listOf("rohan@okicici", "512345678901"), upi.map { it.copyValue })

        val order = SmartEntityExtractor.extractCopyChips("Your order ID OD12345678901 is confirmed")
        assertEquals("Copy order ID", order.single().label)
        assertEquals("OD12345678901", order.single().copyValue)

        val ticket = SmartEntityExtractor.extractCopyChips("Complaint no. 2045678 registered. We will resolve in 48 hrs")
        assertEquals("Copy ticket no.", ticket.single().label)

        // E-mail addresses and plain words are not copy targets.
        assertTrue(SmartEntityExtractor.extractCopyChips("Write to care@sbi.co.in for help").isEmpty())
        assertTrue(SmartEntityExtractor.extractCopyChips("Reference number pending").isEmpty())
    }

    @Test
    fun registeredSenderBadgeAndFakeBankWarning() {
        assertEquals("Registered business • Transactional", SenderDirectory.registeredSenderLabel("VM-HDFCBK-T"))
        assertEquals("Registered government sender", SenderDirectory.registeredSenderLabel("JD-UIDAI-G"))
        assertEquals("Registered business", SenderDirectory.registeredSenderLabel("AX-AIRTEL"))
        assertNull(SenderDirectory.registeredSenderLabel("+919876543210"))

        val fake = ScamShieldDetector.assess(
            rawAddress = "+919876543210",
            body = "Dear SBI customer, your YONO account will be blocked today. Verify now at sbi-yono.in",
            isSavedContact = false,
            category = SmsCategory.UNKNOWN
        )
        assertTrue(fake.isSuspicious)
        assertTrue(fake.reasons.toString(), fake.reasons.contains("Banks never send alerts from an ordinary 10-digit mobile number"))

        val friend = ScamShieldDetector.assess(
            rawAddress = "+919876543210",
            body = "I'll go to the bank tomorrow and update you",
            isSavedContact = false,
            category = SmsCategory.PERSONAL
        )
        assertFalse(friend.isSuspicious)

        val realBank = ScamShieldDetector.assess(
            rawAddress = "VM-SBIINB-T",
            body = "Dear SBI customer, your YONO account will be blocked today. Verify now",
            isSavedContact = false,
            category = SmsCategory.TRANSACTIONAL
        )
        assertFalse(realBank.reasons.contains("Banks never send alerts from an ordinary 10-digit mobile number"))
    }

    @Test
    fun recentOtpIsFoundInOutgoingText(): Unit = runBlocking {
        app.container.database.smsDao().insertMessage(
            SmsMessageEntity(
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                contactName = null,
                body = "482910 is your OTP for login",
                bodySha256 = "otp_recent",
                timestampMillis = System.currentTimeMillis() - 60_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.OTP,
                extractedOtp = "482910"
            )
        )
        val repo = app.container.smsRepository
        assertEquals("HDFC Bank", repo.findRecentlyReceivedOtpSource("the code is 482910"))
        assertNull(repo.findRecentlyReceivedOtpSource("call me at 9876543210"))
        assertNull(repo.findRecentlyReceivedOtpSource("482910", nowMillis = System.currentTimeMillis() + 30 * 60_000L))
    }

    @Test
    fun undoSendHoldsTheMessageAndOtpWarningAsksFirst() {
        val sent = mutableListOf<String>()
        val incoming = SmsMessageEntity(
            id = 7L,
            threadKey = "NUM_9811001100",
            rawAddress = "+919811001100",
            contactName = "Asha",
            body = "Where are you?",
            bodySha256 = "undo_1",
            timestampMillis = 1_740_002_000_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.PERSONAL
        )
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = incoming.threadKey,
                    messages = listOf(incoming),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, body, _ -> sent += body },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    undoSendEnabled = true,
                    findSharedOtpSource = { text -> if (text.contains("482910")) "HDFC Bank" else null }
                )
            }
        }
        // Reply suggestions fill the box (the user still taps Send).
        composeRule.onNodeWithTag("reply_suggestion_chip_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_reply_input").assertTextContains("On my way")

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.mainClock.advanceTimeBy(500)
        composeRule.onNodeWithTag("undo_send_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("undo_send_button").performClick()
        composeRule.mainClock.advanceTimeBy(6_000)
        assertTrue(sent.isEmpty())
        composeRule.onNodeWithTag("thread_reply_input").assertTextContains("On my way")

        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.mainClock.advanceTimeBy(5_500)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(listOf("On my way"), sent)

        // OTP-sharing warning: "Don't send" puts the text back.
        composeRule.onNodeWithTag("thread_reply_input").performTextInput("Code 482910")
        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("otp_share_warning_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("otp_share_dont_send").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("thread_reply_input").assertTextContains("Code 482910")
        assertEquals(1, sent.size)
    }
}

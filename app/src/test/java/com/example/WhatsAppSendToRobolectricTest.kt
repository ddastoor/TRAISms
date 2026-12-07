package com.example

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppThemeMode
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.SendToDestination
import com.example.ui.common.SendMessageToDialog
import com.example.ui.common.WhatsAppFormatChoiceDialog
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TraiSmsApp::class)
class WhatsAppSendToRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    private class RecordingStartActivityContext(
        base: Context,
        private val rejectPackages: Set<String> = emptySet()
    ) : ContextWrapper(base) {
        val startedIntents = mutableListOf<Intent>()

        override fun startActivity(intent: Intent) {
            val pkg = intent.`package`
            if (pkg != null && pkg in rejectPackages) {
                throw ActivityNotFoundException("Simulated missing package: $pkg")
            }
            startedIntents.add(intent)
        }
    }

    private fun sampleSms(
        id: Long = 101L,
        body: String = "Dinner at 8 PM at Indiranagar?",
        sender: String = "+919876543210",
        contactName: String? = "Aarav Sharma"
    ): SmsMessageEntity = SmsMessageEntity(
        id = id,
        threadKey = "NUM_9876543210",
        rawAddress = sender,
        contactName = contactName,
        body = body,
        bodySha256 = "hash_$id",
        timestampMillis = 1_760_000_000_000L,
        isIncoming = true,
        isRead = true,
        isArchived = false,
        category = SmsCategory.PERSONAL,
        confidenceScore = 1.0f,
        classificationSource = "CONTACT"
    )

    @Test
    fun `01 buildWhatsAppShareText formats clean body vs sender-header body accurately`() {
        val msg = sampleSms()

        val textOnly = AppIntegrationHelper.buildWhatsAppShareText(
            msg = msg,
            senderDisplay = "Aarav Sharma",
            includeSenderHeader = false
        )
        assertEquals("Dinner at 8 PM at Indiranagar?", textOnly)
        assertFalse(textOnly.contains("From:"))

        val withSender = AppIntegrationHelper.buildWhatsAppShareText(
            msg = msg,
            senderDisplay = "Aarav Sharma",
            includeSenderHeader = true
        )
        assertEquals("From: Aarav Sharma\nDinner at 8 PM at Indiranagar?", withSender)
    }

    @Test
    fun `02 launchWhatsAppSend targets WhatsApp then falls back to WhatsApp Business then system chooser`() {
        // 1. Primary: WhatsApp installed
        val waCtx = RecordingStartActivityContext(context)
        assertTrue(AppIntegrationHelper.launchWhatsAppSend(waCtx, "Hello via WhatsApp"))
        assertEquals(1, waCtx.startedIntents.size)
        val primary = waCtx.startedIntents.single()
        assertEquals(Intent.ACTION_SEND, primary.action)
        assertEquals(AppIntegrationHelper.PACKAGE_WHATSAPP, primary.`package`)
        assertEquals("text/plain", primary.type)
        assertEquals("Hello via WhatsApp", primary.getStringExtra(Intent.EXTRA_TEXT))

        // 2. Fallback 1: WhatsApp missing -> WhatsApp Business
        val bizCtx = RecordingStartActivityContext(
            context,
            rejectPackages = setOf(AppIntegrationHelper.PACKAGE_WHATSAPP)
        )
        assertTrue(AppIntegrationHelper.launchWhatsAppSend(bizCtx, "Hello via WA Business"))
        assertEquals(1, bizCtx.startedIntents.size)
        val bizIntent = bizCtx.startedIntents.single()
        assertEquals(AppIntegrationHelper.PACKAGE_WHATSAPP_BUSINESS, bizIntent.`package`)
        assertEquals("Hello via WA Business", bizIntent.getStringExtra(Intent.EXTRA_TEXT))

        // 3. Fallback 2: Both WhatsApp variants missing -> Android share chooser
        val chooserCtx = RecordingStartActivityContext(
            context,
            rejectPackages = setOf(
                AppIntegrationHelper.PACKAGE_WHATSAPP,
                AppIntegrationHelper.PACKAGE_WHATSAPP_BUSINESS
            )
        )
        assertTrue(AppIntegrationHelper.launchWhatsAppSend(chooserCtx, "Hello via chooser"))
        assertEquals(1, chooserCtx.startedIntents.size)
        assertEquals(Intent.ACTION_CHOOSER, chooserCtx.startedIntents.single().action)
    }

    @Test
    fun `03 buildWhatsAppSendIntent attaches MMS media URI with read permission and caption`() {
        val uri = Uri.parse("content://com.traisms.app.mmsfileprovider/mms_media/photo.jpg")
        val intent = AppIntegrationHelper.buildWhatsAppSendIntent(
            context = context,
            bodyText = "Receipt attached",
            attachmentUri = uri,
            attachmentMimeType = "image/jpeg"
        )
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals(AppIntegrationHelper.PACKAGE_WHATSAPP, intent.`package`)
        assertEquals("image/jpeg", intent.type)
        assertEquals("Receipt attached", intent.getStringExtra(Intent.EXTRA_TEXT))
        @Suppress("DEPRECATION")
        assertEquals(uri, intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun `04 SendMessageToDialog and WhatsAppFormatChoiceDialog expose WhatsApp and both format choices`() {
        var chosenDestination: SendToDestination? = null
        var chosenIncludeSender: Boolean? = null

        composeRule.setContent {
            var activeDestination by remember { mutableStateOf<SendToDestination?>(null) }
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                if (activeDestination == SendToDestination.WHATSAPP) {
                    WhatsAppFormatChoiceDialog(
                        textOnlyPreview = "Dinner at 8 PM?",
                        withSenderPreview = "From: Aarav Sharma\nDinner at 8 PM?",
                        onDismiss = { activeDestination = null },
                        onSelectFormat = { chosenIncludeSender = it }
                    )
                } else {
                    SendMessageToDialog(
                        messagePreview = "Dinner at 8 PM?",
                        onDismiss = {},
                        onSelectDestination = {
                            chosenDestination = it
                            activeDestination = it
                        },
                        onReadAloud = {}
                    )
                }
            }
        }

        composeRule.onNodeWithTag("send_to_option_whatsapp").assertIsDisplayed().performClick()
        assertEquals(SendToDestination.WHATSAPP, chosenDestination)

        composeRule.onNodeWithTag("whatsapp_format_choice_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("whatsapp_option_text_only").assertIsDisplayed()
        composeRule.onNodeWithTag("whatsapp_option_with_sender").assertIsDisplayed()

        composeRule.onNodeWithTag("whatsapp_option_with_sender").performClick()
        assertEquals(true, chosenIncludeSender)
    }

    @Test
    fun `05 ThreadDetailScreen asks WhatsApp format choice every single time from Send To pill`() {
        val msg = sampleSms(id = 777L)
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = msg.threadKey,
                    messages = listOf(msg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success(msg.threadKey)) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }

        // First tap: Send to -> WhatsApp -> choice dialog opens
        composeRule.onNodeWithTag("send_to_action_777").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("send_to_option_whatsapp").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("whatsapp_format_choice_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("whatsapp_option_text_only").assertIsDisplayed().performClick()

        // Second tap: Send to -> WhatsApp -> choice dialog MUST appear again (never skipped)
        composeRule.onNodeWithTag("send_to_action_777").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("send_to_option_whatsapp").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("whatsapp_format_choice_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("whatsapp_option_with_sender").assertIsDisplayed().performClick()
    }
}

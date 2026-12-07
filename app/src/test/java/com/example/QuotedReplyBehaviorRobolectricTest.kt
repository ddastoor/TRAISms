package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Process
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.OfflineSmsMlClassifier
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.RegionProfile
import com.example.domain.classifier.SmsCategorizationPipeline
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowRoleManager
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Exhaustive logic, gesture, BackHandler, focus, quick-reply quote, and concurrent sync
 * regression tests for Quoted Reply ("Replying to") behavior in ThreadDetailScreen & SmsRepository.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class QuotedReplyBehaviorRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    private class LocalFakeSmsProvider : ContentProvider() {
        private val nextId = AtomicLong(1000L)
        private val rows = CopyOnWriteArrayList<Map<String, Any?>>()

        override fun onCreate(): Boolean = true

        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId.incrementAndGet()
            val row = mutableMapOf<String, Any?>(
                Telephony.Sms._ID to id,
                Telephony.Sms.ADDRESS to (values?.getAsString(Telephony.Sms.ADDRESS) ?: ""),
                Telephony.Sms.BODY to (values?.getAsString(Telephony.Sms.BODY) ?: ""),
                Telephony.Sms.DATE to (values?.getAsLong(Telephony.Sms.DATE) ?: System.currentTimeMillis()),
                Telephony.Sms.TYPE to (values?.getAsInteger(Telephony.Sms.TYPE) ?: Telephony.Sms.MESSAGE_TYPE_SENT),
                Telephony.Sms.READ to (values?.getAsInteger(Telephony.Sms.READ) ?: 1)
            )
            rows.add(row)
            return ContentUris.withAppendedId(uri, id)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ
            )
            val cursor = MatrixCursor(cols)
            for (r in rows) {
                cursor.addRow(cols.map { c -> r[c] }.toTypedArray())
            }
            return cursor
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun getType(uri: Uri): String? = null
        fun clear() = rows.clear()
    }

    private lateinit var fakeSmsProvider: LocalFakeSmsProvider

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        fakeSmsProvider = LocalFakeSmsProvider().apply {
            attachInfo(context, ProviderInfo().apply { authority = "sms" })
        }
        ShadowContentResolver.registerProviderInternal("sms", fakeSmsProvider)

        Shadows.shadowOf(app as Application).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.RECEIVE_MMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        ShadowRoleManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        Shadows.shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
        context.getSystemService(NotificationManager::class.java).cancelAll()

        runBlocking {
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @After
    fun tearDown() {
        ShadowRoleManager.reset()
        fakeSmsProvider.clear()
        runBlocking {
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    private fun sampleMessage(
        id: Long,
        body: String,
        isIncoming: Boolean = true,
        timestampMillis: Long = 1_740_000_000_000L + id * 1000L,
        replyToMessageId: Long? = null,
        replyToSender: String? = null,
        replyToSnippet: String? = null
    ) = SmsMessageEntity(
        id = id,
        threadKey = "NUM_9892046247",
        rawAddress = "+919892046247",
        contactName = "Khushnaz",
        body = body,
        bodySha256 = BackupCryptoEngine.sha256Hex(body),
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = true,
        category = SmsCategory.PERSONAL,
        classificationSource = if (isIncoming) "SAVED_CONTACT" else "SENT",
        deliveryStatus = if (isIncoming) "NONE" else "DELIVERED",
        replyToMessageId = replyToMessageId,
        replyToSender = replyToSender,
        replyToSnippet = replyToSnippet
    )

    @Test
    fun replyArrow_togglesBannerOnAndOff_switchesTargets_andFocusesReplyInput() {
        val m1 = sampleMessage(101L, "Dear Customer, +919892046247 is now available to take calls.")
        val m2 = sampleMessage(102L, "Call me back when free!")

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = listOf(m1, m2),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        // First click opens quote-mode modal -> confirming activates banner and focuses reply composer input
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("thread_reply_input").assertIsFocused()

        // Clicking the same reply arrow a second time toggles the banner off cleanly
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)

        // Switching to a second message keeps the banner open with the new snippet
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_msg_button_102", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText("Call me back when free!", substring = true)))

        // Cancel X button clears the banner
        composeRule.onNodeWithTag("cancel_reply_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun backGesture_dismissesReplyBannerFirst_beforeNavigatingOutOfThread() {
        val m1 = sampleMessage(101L, "Pick up groceries on the way home")
        var backExitCount by mutableIntStateOf(0)

        composeRule.setContent {
            TraiSmsTheme {
                // Outer BackHandler mirrors NavController pop backstack
                BackHandler(onBack = { backExitCount++ })
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = listOf(m1),
                    onBack = { backExitCount++ },
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()

        // First Back dismisses only the active reply banner
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)
        assertEquals(0, backExitCount)

        // Second Back navigates out of the thread normally
        composeRule.runOnUiThread {
            composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, backExitCount)
    }

    @Test
    fun casualScrollWiggleAndLeftSwipe_neverTriggerReplyBanner_intentionalRightSwipeDoes() {
        val m1 = sampleMessage(101L, "See you at 6 PM near Marine Drive")

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = listOf(m1),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        // Small 30.dp right wiggle (used to exceed raw 56f px at 3x density!) must NOT trigger
        composeRule.onNodeWithTag("thread_message_bubble_101").performTouchInput {
            val deltaPx = with(this) { 30.dp.toPx() }
            swipeRight(startX = centerX, endX = centerX + deltaPx, durationMillis = 120L)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)

        // Leftward drag must NOT trigger reply mode
        composeRule.onNodeWithTag("thread_message_bubble_101").performTouchInput {
            val deltaPx = with(this) { 100.dp.toPx() }
            swipeLeft(startX = centerX, endX = centerX - deltaPx, durationMillis = 150L)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)

        // Intentional >= 72.dp right swipe on the bubble opens the quote-mode popup (Partial/Full only, no NONE option)
        composeRule.onNodeWithTag("thread_message_bubble_101").performTouchInput {
            val deltaPx = with(this) { 96.dp.toPx() }
            swipeRight(startX = left + 8f, endX = left + 8f + deltaPx, durationMillis = 200L)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_mode_dialog", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onAllNodesWithTag("reply_quote_option_NONE", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun deletingTargetMessage_andSendingQuickReply_clearBannerAndAttachQuotePreview() {
        val m1 = sampleMessage(101L, "Did you reach safely?")
        var threadMsgs by mutableStateOf(listOf(m1))
        val capturedQuotes = mutableListOf<Triple<String, String, Long?>>()

        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = threadMsgs,
                    quickReplyTemplates = listOf("In a meeting, will call back"),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onSendReplyWithQuote = { dest, text, replyToId, cb ->
                        capturedQuotes.add(Triple(dest, text, replyToId))
                        threadMsgs = threadMsgs + sampleMessage(
                            id = 202L,
                            body = text,
                            isIncoming = false,
                            replyToMessageId = replyToId,
                            replyToSender = "Khushnaz",
                            replyToSnippet = m1.body
                        )
                        cb(Result.success("NUM_9892046247"))
                    },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()

        // Tap reply -> confirm modal -> delete target message -> stale banner automatically disappears
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()

        threadMsgs = emptyList()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)

        // Restore message, tap reply arrow -> confirm modal (default Partial quote), tap Quick-Reply send -> quote attaches & banner clears
        threadMsgs = listOf(m1)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("quick_reply_send_0", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(Triple("+919892046247", "> \"Did you reach safely?\"\n---\nIn a meeting, will call back", 101L)),
            capturedQuotes
        )
        composeRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).assertCountEquals(0)
        composeRule.onNodeWithTag("quoted_reply_preview_202", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun repositorySendOutgoingSmsWithQuote_survivesConcurrentSync_andQuotesAttachmentOnlyMms() {
        runBlocking {
            val dao = app.container.database.smsDao()
            val repo = app.container.smsRepository

            val incomingId = dao.insertMessage(
                sampleMessage(
                    id = 0L,
                    body = "Reaching home by 7 PM",
                    isIncoming = true
                )
            )
            val blankAttachmentMmsId = dao.insertMessage(
                sampleMessage(
                    id = 0L,
                    body = "",
                    isIncoming = true
                )
            )
            dao.insertAttachments(
                listOf(
                    MmsAttachmentEntity(
                        messageId = blankAttachmentMmsId,
                        partIndex = 0,
                        contentType = "image/jpeg",
                        fileName = "receipt.jpg",
                        sizeBytes = 1024L
                    )
                )
            )

            // Concurrent sendOutgoingSms with quote + ContentObserver syncDeviceSmsInChunks
            val sendJob = async {
                repo.sendOutgoingSms(
                    destinationAddress = "+919892046247",
                    body = "Noted, see you then!",
                    replyToMessageId = incomingId
                )
            }
            val syncJob = async {
                repo.syncDeviceSmsInChunks()
            }
            val sendRes = sendJob.await()
            syncJob.await()
            assertTrue(sendRes.isSuccess)
            // Run another sync immediately after send to confirm provider row never duplicates/clobbers quote
            repo.syncDeviceSmsInChunks()

            val sentMessages = dao.getMessagesInThreadSnapshot("NUM_9892046247")
                .filter { !it.isIncoming && it.body == "Noted, see you then!" }
            assertEquals(1, sentMessages.size)
            val sent = sentMessages.first()
            assertEquals(incomingId, sent.replyToMessageId)
            assertEquals("Khushnaz", sent.replyToSender)
            assertEquals("Reaching home by 7 PM", sent.replyToSnippet)
            assertNotNull(sent.systemSmsId)

            // Quoting an attachment-only MMS uses "Attachment" fallback instead of null
            val attachmentQuoteRes = repo.sendOutgoingSms(
                destinationAddress = "+919892046247",
                body = "Got your photo",
                replyToMessageId = blankAttachmentMmsId
            )
            assertTrue(attachmentQuoteRes.isSuccess)
            val attQuote = dao.getMessagesInThreadSnapshot("NUM_9892046247")
                .first { !it.isIncoming && it.body == "Got your photo" }
            assertEquals(blankAttachmentMmsId, attQuote.replyToMessageId)
            assertEquals("Khushnaz", attQuote.replyToSender)
            assertEquals("Attachment", attQuote.replyToSnippet)
        }
    }

    @Test
    fun gsm7MisencodedSectionSignTraiHeaders_repairToUnderscore_andCategorizeCleanly() {
        val pipeline = SmsCategorizationPipeline(OfflineSmsMlClassifier(context))

        val cases = listOf(
            Triple("VM§HDFCBK§T", "Acct XX4812 debited INR 2,450.00 at BLINKIT.", SmsCategory.TRANSACTIONAL to "VM_HDFCBK_T"),
            Triple("AD§AIRTEL§S", "Your Airtel broadband order #BLR9821 is scheduled.", SmsCategory.SERVICE to "AD_AIRTEL_S"),
            Triple("JD§MYNTRA§P", "End of Season Sale: Flat 60% off on sneakers today!", SmsCategory.PROMOTIONAL to "JD_MYNTRA_P"),
            Triple("AX§NDMAEW§G", "NDMA Weather Advisory: Heavy rainfall alert.", SmsCategory.GOVERNMENT to "AX_NDMAEW_G"),
            Triple("JD§ZOMATO§P", "Your Zomato login OTP is 482910. Valid for 10 mins.", SmsCategory.OTP to "JD_ZOMATO_P")
        )

        for ((raw, body, expected) in cases) {
            val (expectedCat, expectedKey) = expected
            assertEquals(expectedKey, PhoneAndSenderNormalizer.repairGsm7AlphanumericAddress(raw))
            assertEquals(expectedKey, PhoneAndSenderNormalizer.normalizeThreadKey(raw))
            val outcome = pipeline.categorize(
                rawAddress = raw,
                body = body,
                isSavedContact = false,
                customRuleCategory = null,
                activeRegion = RegionProfile.IN
            )
            assertEquals("Failed category for $raw", expectedCat, outcome.category)
        }

        // Preserve @rbm.goog and numeric phone numbers untouched
        assertEquals("brand§name@rbm.goog", PhoneAndSenderNormalizer.repairGsm7AlphanumericAddress("brand§name@rbm.goog"))
        assertEquals("+919892046247", PhoneAndSenderNormalizer.repairGsm7AlphanumericAddress("+919892046247"))
    }
}

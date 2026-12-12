package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.MmsPart
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.SimulatedTransport
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SmsRepository
import com.example.data.sms.TraiMessageSimulator
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.RegionProfile
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowRoleManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class TraiSuffixSimulationAndFlowsRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempDirs = mutableListOf<File>()

    @Before
    fun setUp() {
        runBlocking {
            resetFileProviderCache()
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp

            smsProvider = FakeSmsContentProvider()
            smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
            ShadowContentResolver.registerProviderInternal("sms", smsProvider)

            mmsProvider = FakeMmsContentProvider(createTempDir("mms_sim_blobs"))
            mmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms" })
            ShadowContentResolver.registerProviderInternal("mms", mmsProvider)

            contactsProvider = FakeContactsContentProvider()
            contactsProvider.attachInfo(
                context,
                ProviderInfo().apply { authority = ContactsContract.AUTHORITY }
            )
            ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contactsProvider)

            Shadows.shadowOf(app as Application).grantPermissions(
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.RECEIVE_MMS,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.POST_NOTIFICATIONS
            )

            ShadowRoleManager.reset()
            ShadowBiometricManager.reset()
            ShadowDialog.reset()
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
            context.getSystemService(NotificationManager::class.java).cancelAll()
            context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()

            resetDbAndSettings()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            ShadowDialog.reset()
            ShadowRoleManager.reset()
            ShadowBiometricManager.reset()
            resetFileProviderCache()
            context.getSystemService(NotificationManager::class.java).cancelAll()
            context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()
            smsProvider.clear()
            mmsProvider.clear()
            contactsProvider.setContacts(emptyList())
            resetDbAndSettings()
            tempDirs.forEach { it.deleteRecursively() }
            tempDirs.clear()
        }
    }

    private suspend fun resetDbAndSettings() {
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.database.senderRuleDao().getAllRules().forEach {
            app.container.database.senderRuleDao().deleteRule(it.normalizedSender)
        }
        app.container.contactCache.warmCache(forceRefresh = true)
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                regionOverride = "IN",
                rcsChatsEnabled = true,
                autoDownloadMms = false,
                sendReadReceipts = true
            )
        }
    }

    @Test
    fun `TraiMessageSimulator runs all TRAI underscore, phone-only, OTP, RCS, and MMS scenarios accurately`() {
        // MySms only downloads an incoming MMS itself as the default SMS app (otherwise it imports the default app's
        // copy), so the MMS scenarios run with the role held.
        grantDefaultSmsRole()
        runBlocking {
            val repo = app.container.smsRepository
            val dao = app.container.database.smsDao()

            val results = TraiMessageSimulator.runAllScenarios(repo, dao)
            assertTrue("Expected at least 20 scenarios", results.size >= 20)
            val failures = results.filterNot { it.passed }
            assertEquals("All simulator scenarios must pass: $failures", emptyList<String>(), failures.map { "${it.scenarioId}: ${it.detail}" })

            // Verify phone-only saved contact variants & blank-subject MMS from saved contact
            contactsProvider.setContacts(listOf("Alice Sharma" to "+91 98765 43210"))
            app.container.contactCache.warmCache(forceRefresh = true)

            val savedContactTests = listOf(
                "+91 98765 43210" to "See you at 7pm",
                "09876543210" to "Running 5 mins late",
                "tel:+919876543210" to "Reached home safely"
            )
            savedContactTests.forEachIndexed { idx, (addr, body) ->
                repo.handleIncomingSms(addr, body, 1_732_600_000_000L + idx)
            }
            val contactMmsPdu = TraiMessageSimulator.buildRetrieveConfPdu(
                transactionId = "tx_contact_blank_mms",
                fromAddress = "+919876543210",
                toAddresses = listOf("+919811112222"),
                subject = null,
                parts = listOf(
                    MmsPart(
                        contentType = "image/png",
                        contentId = "<img0>",
                        contentLocation = "photo.png",
                        fileName = "photo.png",
                        data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
                    )
                )
            )
            repo.handleIncomingMmsWapPush(contactMmsPdu, timestampMillis = 1_732_600_010_000L)

            val aliceMessages = dao.getMessagesInThreadSnapshot("NUM_9876543210")
            assertEquals(4, aliceMessages.size)
            assertTrue(aliceMessages.all { it.category == SmsCategory.PERSONAL })

            // Verify 127xxx consent codes and RBM TRAI handles even in GLOBAL_EN / US region
            val pipeline = app.container.pipeline
            assertEquals(
                SmsCategory.SERVICE,
                pipeline.categorize("AD_127001", "Consent check", false, null, RegionProfile.US).category
            )
            assertEquals(
                SmsCategory.SERVICE,
                pipeline.categorize("127001", "Consent check", false, null, RegionProfile.GLOBAL_EN).category
            )
            assertEquals(
                SmsCategory.PROMOTIONAL,
                pipeline.categorize("AD_ZOMATO_P@rbm.goog", "Flat 50% off on dinner!", false, null, RegionProfile.GLOBAL_EN).category
            )
            assertEquals(
                SmsCategory.OTP,
                pipeline.categorize("tel:+919988776655", "Your login code is 551920. Do not share.", false, null, RegionProfile.IN).category
            )
            assertEquals(
                SmsCategory.SERVICE,
                pipeline.categorize("1909", "Your DND service request #102 is confirmed and scheduled.", false, null, RegionProfile.IN).category
            )
            assertEquals(
                SmsCategory.OTHER,
                pipeline.categorize("1909", "Reference log updated.", false, null, RegionProfile.IN).category
            )
            assertEquals(
                SmsCategory.SERVICE,
                pipeline.categorize("57575", "Your flight booking PNR K9M2Q is confirmed.", false, null, RegionProfile.IN).category
            )
        }
    }

    @Test
    fun `search by underscore header and phone, Move Category Always vs MANUAL_MOVE reply consistency, Archive, and Mark Read`() {
        runBlocking {
            val repo = app.container.smsRepository
            val dao = app.container.database.smsDao()

            repo.handleIncomingSms("VM_HDFCBK_T", "Acct XX1234 debited INR 500.00", 1_732_700_000_000L)
            repo.handleIncomingSms("VM-HDFCBK-T", "Hyphen sender message", 1_732_700_001_000L)
            repo.handleIncomingSms("+919988776655", "Call me at gate 2", 1_732_700_002_000L)

            // Literal '_' search must NOT match VM-HDFCBK-T
            val underscoreSearch = repo.searchActiveThreads("VM_HDFC").first()
            assertEquals(listOf("VM_HDFCBK_T"), underscoreSearch.map { it.threadKey })

            val phoneSearch = repo.searchActiveThreads("9988776655").first()
            assertEquals(listOf("NUM_9988776655"), phoneSearch.map { it.threadKey })

            // Always apply rule moves existing and future messages from VM_HDFCBK_T
            repo.assignSenderCategory("VM_HDFCBK_T", "VM_HDFCBK_T", SmsCategory.SERVICE, savePermanentRule = true)
            repo.handleIncomingSms("VM_HDFCBK_T", "Another debit alert INR 200.00", 1_732_700_003_000L)
            val hdfcMsgs = dao.getMessagesInThreadSnapshot("VM_HDFCBK_T")
            assertEquals(2, hdfcMsgs.size)
            assertTrue(hdfcMsgs.all { it.category == SmsCategory.SERVICE })

            // MANUAL_MOVE (savePermanentRule = false) preserves category on SMS & MMS replies
            repo.assignSenderCategory("NUM_9988776655", "+919988776655", SmsCategory.SERVICE, savePermanentRule = false)
            val smsReplyRes = repo.sendOutgoingSms("tel:+919988776655", "On my way!", replyToMessageId = null)
            assertTrue(smsReplyRes.isSuccess)
            val mmsReplyRes = repo.sendOutgoingMms(
                recipients = listOf("sip:+919988776655@ims.example.com"),
                body = "",
                subject = "Receipt",
                attachments = emptyList(),
                replyToMessageId = null
            )
            assertTrue(mmsReplyRes.isSuccess)
            val manualThreadMsgs = dao.getMessagesInThreadSnapshot("NUM_9988776655")
            assertEquals(3, manualThreadMsgs.size)
            assertTrue(
                "Replies to MANUAL_MOVE thread must stay in SERVICE",
                manualThreadMsgs.all { it.category == SmsCategory.SERVICE }
            )

            // Archive + Undo + Mark Read + Mark All Read
            repo.setThreadArchived("VM_HDFCBK_T", true)
            assertEquals(1, repo.observeArchivedThreads().first().size)
            repo.setThreadArchived("VM_HDFCBK_T", false)
            assertEquals(0, repo.observeArchivedThreads().first().size)

            val markedCount = repo.markAllActiveInCategoryAsRead(SmsCategory.SERVICE)
            assertTrue(markedCount >= 1)
            val remainingUnread = dao.getUnreadThreadKeysInActiveCategory(SmsCategory.SERVICE)
            assertEquals(emptyList<String>(), remainingUnread)
        }
    }

    @Test
    fun `RCS silent reaction folding suppresses notification and single, last, tab, and app-wide deletes clean orphans and notifications`() {
        runBlocking {
            val repo = app.container.smsRepository
            val dao = app.container.database.smsDao()
            val notifManager = context.getSystemService(NotificationManager::class.java)
            val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)

            // 1. Incoming SMS posts notification; incoming RCS reaction folds silently without posting notification
            repo.handleIncomingSms("sip:+919876500001@ims.example.com", "Dinner at 8?", 1_732_800_000_000L)
            val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919876500001")
            val initialMsgId = dao.getMessagesInThreadSnapshot(threadKey).single().id
            val notifId = SmsNotificationHelper.notificationIdForMessage(initialMsgId)
            assertNotNull("Initial message should post notification", shadowNotif.getNotification(notifId))

            notifManager.cancelAll()
            repo.handleIncomingSms("sip:+919876500001@ims.example.com", "Liked “Dinner at 8?”", 1_732_800_001_000L)
            assertEquals("Folded RCS reaction must NOT post notification", 0, shadowNotif.allNotifications.size)

            val allRowsBefore = dao.getAllMessagesSnapshot().filter { it.threadKey == threadKey }
            assertEquals(2, allRowsBefore.size)
            val visibleMsg = allRowsBefore.first { !it.isHiddenReaction }
            assertEquals("RCS", visibleMsg.transportType)
            assertTrue(visibleMsg.reactionsJson.orEmpty().contains("👍"))

            // Deleting last visible message cleans up orphan isHiddenReaction row and cancels notification
            repo.handleIncomingSms("+919876500001", "Follow-up SMS", 1_732_800_002_000L)
            val followUpId = dao.getMessagesInThreadSnapshot(threadKey).first { it.body == "Follow-up SMS" }.id
            val followUpNotifId = SmsNotificationHelper.notificationIdForMessage(followUpId)
            assertNotNull(shadowNotif.getNotification(followUpNotifId))
            repo.deleteSingleMessage(followUpId)
            assertNull("Deleted message notification must be cancelled", shadowNotif.getNotification(followUpNotifId))
            assertEquals(1, dao.countVisibleMessagesInThread(threadKey))

            repo.deleteSingleMessage(visibleMsg.id)
            assertEquals(0, dao.countVisibleMessagesInThread(threadKey))
            assertEquals(
                "Orphan hidden reaction rows must be deleted when last visible message is deleted",
                0,
                dao.getAllMessagesSnapshot().count { it.threadKey == threadKey }
            )
            assertNull("Notification must be cancelled after last visible message deleted", shadowNotif.getNotification(notifId))

            // 2. Per-tab delete and app-wide delete cancel notifications & remove mms_media files
            repo.handleIncomingSms("VM_HDFCBK_T", "Txn 1 INR 100", 1_732_800_003_000L)
            repo.handleIncomingSms("AD_AIRTEL_S", "Service 1 ticket", 1_732_800_004_000L)
            val txnMsgId = dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").single().id
            val svcMsgId = dao.getMessagesInThreadSnapshot("AD_AIRTEL_S").single().id
            val txnNotifId = SmsNotificationHelper.notificationIdForMessage(txnMsgId)
            val svcNotifId = SmsNotificationHelper.notificationIdForMessage(svcMsgId)
            assertNotNull(shadowNotif.getNotification(txnNotifId))
            assertNotNull(shadowNotif.getNotification(svcNotifId))

            repo.deleteAllActiveInCategory(SmsCategory.TRANSACTIONAL)
            assertNull(shadowNotif.getNotification(txnNotifId))
            assertNotNull(shadowNotif.getNotification(svcNotifId))

            val mmsRetPdu = TraiMessageSimulator.buildRetrieveConfPdu(
                transactionId = "tx_media_wipe",
                fromAddress = "+919900112233",
                toAddresses = listOf("+919800000000"),
                subject = "Media",
                parts = listOf(
                    MmsPart(
                        contentType = "image/png",
                        contentId = "<p0>",
                        contentLocation = "pic.png",
                        fileName = "pic.png",
                        data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
                    )
                )
            )
            repo.handleIncomingMmsWapPush(mmsRetPdu, timestampMillis = 1_732_800_005_000L)
            val mediaFilesBefore = app.container.systemSmsHelper.getMmsMediaDir().listFiles().orEmpty()
            assertTrue("Expected staged mms_media file", mediaFilesBefore.isNotEmpty())

            repo.deleteAllMessagesInApp()
            assertEquals(0, dao.getTotalMessageCount())
            assertEquals(0, shadowNotif.size())
            assertFalse(app.container.systemSmsHelper.getMmsMediaDir().exists() && app.container.systemSmsHelper.getMmsMediaDir().listFiles()?.isNotEmpty() == true)
        }
    }

    @Test
    fun `ThreadDetailScreen auto-invokes onBack once when last message is removed externally`() {
        var messagesState by mutableStateOf(
            listOf(
                SmsMessageEntity(
                    id = 501L,
                    threadKey = "NUM_9811112222",
                    rawAddress = "+919811112222",
                    contactName = "Bob",
                    body = "Last remaining message",
                    bodySha256 = "sha_501",
                    timestampMillis = 1_732_800_000_000L,
                    isIncoming = true,
                    isRead = true,
                    isArchived = false,
                    category = SmsCategory.PERSONAL,
                    extractedOtp = null,
                    confidenceScore = 1.0f,
                    classificationSource = "SAVED_CONTACT"
                )
            )
        )
        val backInvocations = AtomicInteger(0)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 890.dp)) {
                            ThreadDetailScreen(
                                threadKey = "NUM_9811112222",
                                messages = messagesState,
                                onBack = { backInvocations.incrementAndGet() },
                                onMarkThreadRead = {},
                                onSendReply = { _, _, _ -> },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> }
                            )
                        }
                    }
                }
            }
            composeTestRule.onNodeWithText("Last remaining message").assertIsDisplayed()
            flushMainLooperAndSnapshots()
            composeTestRule.runOnIdle {
                messagesState = emptyList()
            }
            flushMainLooperAndSnapshots()
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                backInvocations.get() == 1
            }
            assertEquals(1, backInvocations.get())
        }
    }

    @Test
    fun `forwarding blank-body MMS recovers subject or fallback and special chars survive ComposeSmsRoute round-trip`() {
        val specialBody = "Save 50% on /path/to/deal #1? Use code \"VIP&GO\"\nLine2 🎉"
        val blankBodyWithSubject = SmsMessageEntity(
            id = 701L,
            threadKey = "NUM_9811112222",
            rawAddress = "+919811112222",
            body = "",
            bodySha256 = "sha_701",
            timestampMillis = 1_732_800_000_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            confidenceScore = 1.0f,
            classificationSource = "SAVED_CONTACT",
            transportType = "MMS",
            mmsSubject = "Quarterly Tax Statement"
        )
        val specialSms = SmsMessageEntity(
            id = 702L,
            threadKey = "NUM_9811112222",
            rawAddress = "+919811112222",
            body = specialBody,
            bodySha256 = "sha_702",
            timestampMillis = 1_732_800_001_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            confidenceScore = 1.0f,
            classificationSource = "SAVED_CONTACT"
        )

        var sentRecipient: String? = null
        var sentBody: String? = null

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    TraiSmsTheme {
                        val navController = rememberNavController()
                        Box(modifier = Modifier.size(411.dp, 890.dp)) {
                            NavHost(navController = navController, startDestination = ThreadDetailRoute("NUM_9811112222")) {
                                composable<ThreadDetailRoute> {
                                    ThreadDetailScreen(
                                        threadKey = "NUM_9811112222",
                                        messages = listOf(blankBodyWithSubject, specialSms),
                                        onBack = {},
                                        onMarkThreadRead = {},
                                        onSendReply = { _, _, _ -> },
                                        onDeleteSingleMessage = {},
                                        onToggleArchive = { _, _ -> },
                                        onAssignCategory = { _, _, _, _ -> },
                                        onForwardMessage = { forwarded ->
                                            navController.navigate(ComposeSmsRoute(initialBody = forwarded))
                                        }
                                    )
                                }
                                composable<ComposeSmsRoute> { entry ->
                                    val route = entry.toRoute<ComposeSmsRoute>()
                                    ComposeSmsScreen(
                                        initialRecipient = route.initialRecipient,
                                        initialBody = route.initialBody,
                                        contactCache = app.container.contactCache,
                                        onBack = { navController.popBackStack() },
                                        onSendSms = { dest, body, onResult ->
                                            sentRecipient = dest
                                            sentBody = body
                                            onResult(Result.success(dest))
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1. Long-press blank-body MMS -> Forward recovers subject text
            composeTestRule.onNodeWithTag("thread_message_bubble_701")
                .assertIsDisplayed()
                .performTouchInput { longClick() }
            composeTestRule.waitUntil(15_000) {
                composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("message_action_forward").performClick()
            composeTestRule.waitUntil(15_000) {
                composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                "Quarterly Tax Statement",
                composeTestRule.onNodeWithTag("compose_body_input")
                    .fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.EditableText)?.text
            )

            // Go back and forward special-char SMS through ComposeSmsRoute
            composeTestRule.onNodeWithTag("compose_back_button").performClick()
            composeTestRule.waitUntil(15_000) {
                composeTestRule.onAllNodesWithTag("thread_message_bubble_702").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("thread_message_bubble_702").performTouchInput { longClick() }
            composeTestRule.waitUntil(15_000) {
                composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("message_action_forward").performClick()
            composeTestRule.waitUntil(15_000) {
                composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                specialBody,
                composeTestRule.onNodeWithTag("compose_body_input")
                    .fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.EditableText)?.text
            )
            composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("+919988776655")
            composeTestRule.onNodeWithTag("compose_send_button").assertIsEnabled().performClick()
            assertEquals("+919988776655", sentRecipient)
            assertEquals(specialBody, sentBody)
        }
    }

    @Test
    fun `MMS WAP Push download, quoted reply to blank-body MMS, reaction toggle, and trai backup restore round-trip`() {
        grantDefaultSmsRole()
        runBlocking {
            val repo = app.container.smsRepository
            val dao = app.container.database.smsDao()

            // 1. Simulate MMS WAP Push -> PENDING_DOWNLOAD, then retrieve PDU -> RETRIEVE_CONF
            val pushScenario = TraiMessageSimulator.buildDefaultScenarios()
                .first { it.id == "mms_wap_push_pending" }
            val pushRes = TraiMessageSimulator.simulateScenario(repo, dao, pushScenario, 1_732_900_000_000L)
            assertTrue(pushRes.passed)
            val pendingMsg = dao.getMessageById(pushRes.messageId!!)!!
            assertEquals("PENDING_DOWNLOAD", pendingMsg.deliveryStatus)

            val retrievedPdu = TraiMessageSimulator.buildRetrieveConfPdu(
                transactionId = pendingMsg.mmsTransactionId!!,
                fromAddress = pendingMsg.rawAddress,
                toAddresses = listOf("+919800000000"),
                subject = "Blank Body Subject Quote",
                parts = listOf(
                    MmsPart(
                        contentType = "image/png",
                        contentId = "<p0>",
                        contentLocation = "stmt.png",
                        fileName = "stmt.png",
                        data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
                    )
                )
            )
            val pduFile = File(createTempDir("pdu_dl"), "dl.pdu").apply { writeBytes(retrievedPdu) }
            repo.handleDownloadedMmsPdu(pendingMsg.id, pduFile.absolutePath, android.app.Activity.RESULT_OK)
            val updatedMms = dao.getMessageById(pendingMsg.id)!!
            assertEquals("NONE", updatedMms.deliveryStatus)

            // 2. Quoted reply to blank-body MMS quotes its mmsSubject, and reaction toggle works
            val quoteSource = dao.insertMessage(
                SmsMessageEntity(
                    threadKey = "NUM_9822223333",
                    rawAddress = "+919822223333",
                    body = "",
                    bodySha256 = "sha_blank_subj",
                    timestampMillis = 1_732_900_001_000L,
                    isIncoming = true,
                    isRead = true,
                    isArchived = false,
                    category = SmsCategory.PERSONAL,
                    extractedOtp = null,
                    confidenceScore = 1.0f,
                    classificationSource = "SAVED_CONTACT",
                    transportType = "MMS",
                    mmsSubject = "Passport Scan"
                )
            )
            repo.sendOutgoingSms("tel:+919822223333", "Got the scan!", replyToMessageId = quoteSource)
            val replyMsg = dao.getMessagesInThreadSnapshot("NUM_9822223333").first { !it.isIncoming }
            assertEquals("Passport Scan", replyMsg.replyToSnippet)

            repo.sendReaction(quoteSource, "👍")
            assertTrue(dao.getMessageById(quoteSource)!!.reactionsJson.orEmpty().contains("👍"))

            // 3. Export & Restore .trai encrypted backup
            repo.handleIncomingSms("VM_HDFCBK_T", "Backup test INR 100", 1_732_900_002_000L)
            repo.assignSenderCategory("VM_HDFCBK_T", "VM_HDFCBK_T", SmsCategory.TRANSACTIONAL, savePermanentRule = true)
            val backupFile = File(createTempDir("backup_test"), "vault.trai")
            val backupUri = Uri.fromFile(backupFile)
            val exportRes = repo.exportEncryptedBackupToUri(backupUri, "StrongPassphrase!99")
            assertTrue(exportRes.isSuccess)
            val exportedCount = exportRes.getOrThrow()
            assertTrue(exportedCount >= 3)

            repo.deleteAllMessagesInApp()
            dao.deleteAllMessages()
            assertEquals(0, dao.getTotalMessageCount())

            val restoreRes = repo.restoreEncryptedBackupFromUri(backupUri, "StrongPassphrase!99")
            assertTrue(restoreRes.isSuccess)
            val summary = restoreRes.getOrThrow()
            assertEquals(exportedCount, summary.insertedCount)
            assertEquals(1, summary.restoredRulesCount)
            assertEquals("Passport Scan", dao.getMessagesInThreadSnapshot("NUM_9822223333").first { !it.isIncoming }.replyToSnippet)
        }
    }

    private fun createTempDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempDirs.add(dir)
        return dir
    }

    private fun resetFileProviderCache() {
        runCatching {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            (cacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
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

    private class FakeSmsContentProvider : ContentProvider() {
        data class Row(val id: Long, val address: String, val body: String, val dateMillis: Long, val type: Int, var read: Int)
        private val nextId = AtomicLong(1000L)
        private val rows = ConcurrentHashMap<Long, Row>()

        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ))
            rows.values.sortedByDescending { it.dateMillis }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.address, it.body, it.dateMillis, it.type, it.read))
            }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val id = nextId.incrementAndGet()
            val v = values ?: ContentValues()
            rows[id] = Row(
                id,
                v.getAsString(Telephony.Sms.ADDRESS).orEmpty(),
                v.getAsString(Telephony.Sms.BODY).orEmpty(),
                v.getAsLong(Telephony.Sms.DATE) ?: 0L,
                v.getAsInteger(Telephony.Sms.TYPE) ?: Telephony.Sms.MESSAGE_TYPE_INBOX,
                v.getAsInteger(Telephony.Sms.READ) ?: 0
            )
            return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
        }
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        data class MmsRow(val id: Long, val dateSec: Long, val box: Int, val read: Int, val subject: String?)
        private val nextMmsId = AtomicLong(2000L)
        private val nextPartId = AtomicLong(3000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()

        override fun onCreate(): Boolean = true
        fun clear() = mmsRows.clear()
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            return MatrixCursor(arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ, Telephony.Mms.SUBJECT, Telephony.Mms.CREATOR))
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[1] == "addr") return uri
            if (segs.size == 2 && segs[1] == "part") {
                val pId = nextPartId.incrementAndGet()
                File(blobDir, "part_$pId.bin").apply { createNewFile() }
                return Uri.parse("content://mms/part/$pId")
            }
            val id = nextMmsId.incrementAndGet()
            val v = values ?: ContentValues()
            mmsRows[id] = MmsRow(
                id,
                v.getAsLong(Telephony.Mms.DATE) ?: 0L,
                v.getAsInteger(Telephony.Mms.MESSAGE_BOX) ?: Telephony.Mms.MESSAGE_BOX_INBOX,
                v.getAsInteger(Telephony.Mms.READ) ?: 0,
                v.getAsString(Telephony.Mms.SUBJECT)
            )
            return ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
        }
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) { list = items }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER))
            list.forEach { (n, p) -> c.addRow(arrayOf(n, p)) }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun grantDefaultSmsRole() {
        org.robolectric.shadows.ShadowRoleManager.addRoleHolder(
            android.app.role.RoleManager.ROLE_SMS,
            context.packageName,
            android.os.Process.myUserHandle()
        )
    }
}

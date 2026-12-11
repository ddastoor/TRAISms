package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.MmsPart
import com.example.data.sms.MmsWapPushReceiver
import com.example.data.sms.SimulatedAttachmentSpec
import com.example.data.sms.SimulatedScenario
import com.example.data.sms.SimulatedTransport
import com.example.data.sms.SmsDeliverReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.TraiMessageSimulator
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.RegionProfile
import com.example.ui.MainViewModel
import com.example.ui.theme.TraiSmsTheme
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowRoleManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class TraiSimulationAndFullFeaturesRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private lateinit var safDriveProvider: FakeSafDriveProvider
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

            mmsProvider = FakeMmsContentProvider(createTempDir("full_mms_blobs"))
            mmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms" })
            ShadowContentResolver.registerProviderInternal("mms", mmsProvider)

            contactsProvider = FakeContactsContentProvider()
            contactsProvider.attachInfo(
                context,
                ProviderInfo().apply { authority = ContactsContract.AUTHORITY }
            )
            ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contactsProvider)

            val safFile = File(createTempDir("full_saf_drive"), "traisms_test_vault.trai")
            safDriveProvider = FakeSafDriveProvider(safFile)
            safDriveProvider.attachInfo(
                context,
                ProviderInfo().apply { authority = SAF_TEST_AUTHORITY }
            )
            ShadowContentResolver.registerProviderInternal(SAF_TEST_AUTHORITY, safDriveProvider)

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
            runCatching { app.container.systemSmsHelper.getMmsMediaDir().deleteRecursively() }
            runCatching { app.container.systemSmsHelper.getMmsPduCacheDir().deleteRecursively() }
            runCatching { app.container.systemSmsHelper.getMmsShareDir().deleteRecursively() }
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
                sendReadReceipts = true,
                unarchiveOnNewSms = true,
                // These flows assert the send itself; Undo Send's 5-second hold is covered in SafeSendingAndSuggestions.
                undoSendEnabled = false
            )
        }
    }

    @Test
    fun `test_01_all_trai_suffixes_rcs_mms_pdu_and_phone_only_categorization`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()
        val pipeline = app.container.pipeline
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)

        // 1. Run entire TraiMessageSimulator scenario suite
        val results = TraiMessageSimulator.runAllScenarios(repo, dao)
        assertTrue("Expected >= 20 scenarios", results.size >= 20)
        val failures = results.filterNot { it.passed }
        assertEquals(emptyList<String>(), failures.map { "${it.scenarioId}: ${it.detail}" })

        // 2. Hyphen TRAI suffixes and 127xxx consent codes across IN / US / GLOBAL_EN regions
        assertEquals(SmsCategory.TRANSACTIONAL, pipeline.categorize("VM-HDFCBK-T", "Debited INR 500", false, null, RegionProfile.IN).category)
        assertEquals(SmsCategory.SERVICE, pipeline.categorize("AX-AIRTEL-S", "Ticket #12 scheduled", false, null, RegionProfile.IN).category)
        assertEquals(SmsCategory.PROMOTIONAL, pipeline.categorize("JD-MYNTRA-P", "Flat 50% off", false, null, RegionProfile.IN).category)
        assertEquals(SmsCategory.GOVERNMENT, pipeline.categorize("AX-GOVIND-G", "Civic weather alert", false, null, RegionProfile.IN).category)
        assertEquals(SmsCategory.SERVICE, pipeline.categorize("JX-127002", "Consent check", false, null, RegionProfile.US).category)
        assertEquals(SmsCategory.SERVICE, pipeline.categorize("AD_127001", "Consent check", false, null, RegionProfile.GLOBAL_EN).category)

        // 3. Real 3GPP TS 23.040 SMS-DELIVER PDU reception via SmsDeliverReceiver with GSM-7 '_' (0x11) TP-OA
        val pduBytes = buildAlphanumericGsm7UnderscorePdu(
            sender = "VM_HDFCBK_T",
            body = "PDU Debited INR 1,250.00 🎉"
        )
        SmsDeliverReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(pduBytes) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition {
            dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").any { it.body == "PDU Debited INR 1,250.00 🎉" }
        }
        val pduMsg = dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").first { it.body == "PDU Debited INR 1,250.00 🎉" }
        assertEquals(SmsCategory.TRANSACTIONAL, pduMsg.category)
        assertEquals("VM_HDFCBK_T", pduMsg.rawAddress)
        assertFalse(pduMsg.isRead)

        // 4. Phone-only messages (no message title) - saved contact vs unsaved vs OTP vs shortcode OTHER
        contactsProvider.setContacts(listOf("Alice Sharma" to "+91 98765 43210"))
        app.container.contactCache.warmCache(forceRefresh = true)

        val savedVariants = listOf(
            "+91 98765 43210" to "Hey, dinner at 8?",
            "09876543210" to "On my way",
            "tel:+919876543210" to "Reached home",
            "sip:+919876543210@ims.example.com" to "See you tomorrow"
        )
        savedVariants.forEachIndexed { idx, (addr, body) ->
            repo.handleIncomingSms(addr, body, 1_733_000_000_000L + idx)
        }
        val contactBlankMms = TraiMessageSimulator.buildRetrieveConfPdu(
            transactionId = "tx_saved_blank_mms",
            fromAddress = "+919876543210",
            toAddresses = listOf("+919800000000"),
            subject = null,
            parts = listOf(MmsPart(contentType = "image/png", contentId = "<p0>", contentLocation = "pic.png", fileName = "pic.png", data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        )
        MmsWapPushReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", contactBlankMms)
            }
        )
        waitForCondition { dao.getMessagesInThreadSnapshot("NUM_9876543210").size == 5 }
        val aliceMsgs = dao.getMessagesInThreadSnapshot("NUM_9876543210")
        assertTrue(aliceMsgs.all { it.category == SmsCategory.PERSONAL })
        assertTrue(aliceMsgs.all { !it.isRead })

        // Unsaved 10-digit, E.164, 00-prefixed, and blank MMS -> UNKNOWN; strict OTP -> OTP (unread)
        repo.handleIncomingSms("9988776655", "Plain 10-digit unsaved hello", 1_733_000_010_000L)
        repo.handleIncomingSms("tel:+919988776655", "482910 is your login OTP. Do not share.", 1_733_000_011_000L)
        repo.handleIncomingSms("00447911123456", "International unsaved note", 1_733_000_012_000L)
        val unsavedMmsPdu = TraiMessageSimulator.buildRetrieveConfPdu(
            transactionId = "tx_unsaved_blank_mms",
            fromAddress = "+919955443322",
            toAddresses = listOf("+919800000000"),
            subject = null,
            parts = listOf(MmsPart(contentType = "image/png", contentId = "<p0>", contentLocation = "u.png", fileName = "u.png", data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        )
        repo.handleIncomingMmsWapPush(unsavedMmsPdu, timestampMillis = 1_733_000_013_000L)

        val unsavedThread = dao.getMessagesInThreadSnapshot("NUM_9988776655")
        val unsavedPlain = unsavedThread.first { it.body == "Plain 10-digit unsaved hello" }
        val unsavedOtp = unsavedThread.first { it.extractedOtp == "482910" }
        assertEquals(SmsCategory.UNKNOWN, unsavedPlain.category)
        assertFalse(unsavedPlain.isRead)
        assertEquals(SmsCategory.OTP, unsavedOtp.category)
        assertFalse(unsavedOtp.isRead)
        assertEquals(SmsCategory.UNKNOWN, dao.getMessagesInThreadSnapshot("NUM_7911123456").first { it.body == "International unsaved note" }.category)
        assertEquals(SmsCategory.UNKNOWN, dao.getMessagesInThreadSnapshot("NUM_9955443322").single().category)

        // Uncategorizable shortcode -> OTHER; promotional auto-read isolation
        repo.handleIncomingSms("1909", "Reference log updated.", 1_733_000_014_000L)
        val shortcodeMsg = dao.getMessagesInThreadSnapshot("1909").single()
        assertEquals(SmsCategory.OTHER, shortcodeMsg.category)
        assertFalse(shortcodeMsg.isRead)

        // Verify ONLY PROMOTIONAL incoming messages are auto-read across all stored rows
        val allAfter = dao.getAllMessagesSnapshot().filter { !it.isHiddenReaction }
        assertTrue(allAfter.filter { it.category == SmsCategory.PROMOTIONAL }.all { it.isRead })
        assertTrue(allAfter.none { it.category != SmsCategory.PROMOTIONAL && it.isRead })

        // 5. RCS group chat, .rcs. handle, PENDING_DOWNLOAD -> retrieved MMS re-categorization, & silent reaction folding
        val groupScenario = SimulatedScenario(
            id = "rcs_group_chat",
            label = "Group RCS/MMS",
            rawAddress = "bot@company.rcs.example.com",
            body = "Project sync at 4 PM",
            toAddresses = listOf("+919811112222", "+919833334444"),
            attachments = listOf(SimulatedAttachmentSpec("text/x-vcard", "card.vcf", "BEGIN:VCARD\nVERSION:3.0\nFN:Team\nTEL:+919811112222\nEND:VCARD".toByteArray())),
            transport = SimulatedTransport.MMS_RETRIEVED,
            expectedCategory = SmsCategory.PERSONAL,
            expectedTransport = "RCS"
        )
        val grpRes = TraiMessageSimulator.simulateScenario(repo, dao, groupScenario, 1_733_000_020_000L)
        assertTrue("Group RCS failed: ${grpRes.detail}", grpRes.passed)
        assertTrue(grpRes.threadKey.startsWith("GRP_"))
        val grpMsg = dao.getMessageById(grpRes.messageId!!)!!
        assertFalse(grpMsg.groupRecipientsJson.isNullOrBlank())
        assertEquals(1, dao.getAttachmentsForMessage(grpMsg.id).size)

        // PENDING_DOWNLOAD -> RETRIEVE_CONF download re-categorization
        val pendingNotif = TraiMessageSimulator.buildNotificationIndPdu(
            transactionId = "tx_recat_dl",
            fromAddress = "AD_ZOMATO_P@rbm.goog",
            contentLocation = "http://localhost/mms/tx_recat_dl",
            subject = "Special note"
        )
        repo.handleIncomingMmsWapPush(pendingNotif, timestampMillis = 1_733_000_030_000L)
        val pendingRow = dao.getMessageByTransactionId("tx_recat_dl")!!
        assertEquals("PENDING_DOWNLOAD", pendingRow.deliveryStatus)
        assertEquals(SmsCategory.PROMOTIONAL, pendingRow.category)

        val dlPdu = TraiMessageSimulator.buildRetrieveConfPdu(
            transactionId = "tx_recat_dl",
            fromAddress = "AD_ZOMATO_P@rbm.goog",
            toAddresses = listOf("+919800000000"),
            subject = "Security Login",
            parts = listOf(
                MmsPart(contentType = "text/plain", contentId = "<t0>", contentLocation = "t0.txt", fileName = "t0.txt", data = "Your Zomato OTP is 819203. Do not share.".toByteArray()),
                MmsPart(contentType = "image/png", contentId = "<p0>", contentLocation = "logo.png", fileName = "logo.png", data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47))
            )
        )
        val dlFile = File(createTempDir("dl_pdu"), "dl.pdu").apply { writeBytes(dlPdu) }
        repo.handleDownloadedMmsPdu(pendingRow.id, dlFile.absolutePath, Activity.RESULT_OK)
        val downloadedRow = dao.getMessageById(pendingRow.id)!!
        assertEquals("NONE", downloadedRow.deliveryStatus)
        assertEquals(SmsCategory.OTP, downloadedRow.category)
        assertEquals("819203", downloadedRow.extractedOtp)
        assertEquals("RCS", downloadedRow.transportType)
        assertEquals(1, dao.getAttachmentsForMessage(downloadedRow.id).size)

        // Silent RCS reaction folding (add, generic emoji, media, and removal) suppresses notifications
        notifManager.cancelAll()
        val rcsSender = "sip:+919876511111@ims.example.com"
        val rcsKey = PhoneAndSenderNormalizer.normalizeThreadKey(rcsSender)
        repo.handleIncomingSms(rcsSender, "Meet at cafe?", 1_733_000_040_000L)
        val rcsMsg = dao.getMessagesInThreadSnapshot(rcsKey).single()
        val rcsNotifId = SmsNotificationHelper.notificationIdForMessage(rcsMsg.id)
        assertNotNull(shadowNotif.getNotification(rcsNotifId))
        notifManager.cancelAll()

        repo.handleIncomingSms(rcsSender, "Reacted ❤️ to “Meet at cafe?”", 1_733_000_041_000L)
        assertEquals("Folded reaction must not post notification", 0, shadowNotif.allNotifications.size)
        val targetBubble = dao.getMessagesInThreadSnapshot(rcsKey).single()
        assertTrue(targetBubble.reactionsJson.orEmpty().contains("❤️"))

        repo.handleIncomingSms(rcsSender, "Removed ❤️ from “Meet at cafe?”", 1_733_000_042_000L)
        assertEquals("Folded reaction removal must not post notification", 0, shadowNotif.allNotifications.size)
        assertNull(dao.getMessageById(targetBubble.id)!!.reactionsJson)
    }

    @Test
    fun `test_02_ui_tabs_search_copy_otp_archive_undo_move_category_and_rerun`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        contactsProvider.setContacts(listOf("Alice Sharma" to "+91 98765 43210"))
        app.container.contactCache.warmCache(forceRefresh = true)

        repo.handleIncomingSms("VM_HDFCBK_T", "Acct XX4812 debited INR 2,450.00", 1_733_100_000_000L)
        repo.handleIncomingSms("VM-HDFCBK-T", "Hyphen sender message", 1_733_100_001_000L)
        repo.handleIncomingSms("JD_MYNTRA_P", "Flat 60% off on sneakers today!", 1_733_100_002_000L)
        repo.handleIncomingSms("JD_ZOMATO_P", "Your Zomato OTP is 482910. Valid for 10 mins. Do not share.", 1_733_100_003_000L)
        repo.handleIncomingSms("+919988776655", "Call me back when free", 1_733_100_004_000L)
        repo.handleIncomingSms("AX_NDMAEW_G", "NDMA Weather Alert: heavy rain", 1_733_100_005_000L)
        repo.handleIncomingSms("VM_BRAND_X", "Internal note alpha-42", 1_733_100_006_000L)
        repo.handleIncomingSms("+919977665544", "Remember to bring the keys", 1_733_100_007_000L)

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            TraiSmsPrimaryApp(
                                activity = host,
                                viewModel = viewModel,
                                pendingExternalAction = null,
                                onConsumeExternalAction = {},
                                onRequestDefaultSmsPopup = {}
                            )
                        }
                    }
                }

                // Wait for inbox to render
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }

                // 1. Verify Category tabs including Promotional (auto-read -> toggle Show unread off)
                composeTestRule.onNodeWithTag("tab_transactional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_HDFCBK_T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_VM-HDFCBK-T").assertIsDisplayed()

                composeTestRule.onNodeWithTag("tab_promotional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("empty_unread_show_all_button").performScrollTo().performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_JD_MYNTRA_P").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("tab_unknown").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9988776655").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("tab_other").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_BRAND_X").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("tab_government").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_AX_NDMAEW_G").fetchSemanticsNodes().isNotEmpty()
                }

                // 2. Search by literal '_' TRAI header, phone number, and OTP copy
                composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("inbox_search_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("inbox_search_input").performTextInput("VM_HDFC")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_HDFCBK_T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("thread_row_VM-HDFCBK-T").assertCountEquals(0)

                composeTestRule.onNodeWithTag("inbox_search_input").performTextClearance()
                composeTestRule.onNodeWithTag("inbox_search_input").performTextInput("9988776655")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9988776655").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("inbox_search_input").performTextClearance()
                composeTestRule.onNodeWithTag("inbox_search_input").performTextInput("Zomato")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("copy_otp_chip_JD_ZOMATO_P", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("copy_otp_chip_JD_ZOMATO_P", useUnmergedTree = true).performClick()
                composeTestRule.waitForIdle()
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val clip = clipboard.primaryClip
                assertNotNull(clip)
                assertEquals("482910", clip!!.getItemAt(0).text.toString())
                assertTrue(clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true)

                // Collapse search
                composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }

                // 3. Archive + Undo via swipeLeft on TRANSACTIONAL tab
                composeTestRule.onNodeWithTag("tab_transactional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_HDFCBK_T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_VM_HDFCBK_T").performTouchInput { swipeLeft() }
                waitForCondition { dao.isThreadCurrentlyArchived("VM_HDFCBK_T") }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Undo").performClick()
                waitForCondition { !dao.isThreadCurrentlyArchived("VM_HDFCBK_T") }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_HDFCBK_T").fetchSemanticsNodes().isNotEmpty()
                }

                // 4. Move Category via swipeRight with Always Apply rule ON
                composeTestRule.onNodeWithTag("thread_row_VM_HDFCBK_T").performTouchInput { swipeRight() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("move_category_bottom_sheet").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("sheet_option_service").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("always_move_sender_switch").performScrollTo().assertIsOn()
                composeTestRule.onNodeWithTag("confirm_move_category_button").performScrollTo().performClick()
                waitForCondition {
                    app.container.database.senderRuleDao().getRuleForSender("VM_HDFCBK_T")?.category == SmsCategory.SERVICE
                }
                repo.handleIncomingSms("VM_HDFCBK_T", "Future alert from HDFC", 1_733_100_010_000L)
                assertTrue(dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").all { it.category == SmsCategory.SERVICE })

                // 5. Move Category with Always Apply OFF (MANUAL_MOVE) -> reply stays in moved category
                composeTestRule.onNodeWithTag("tab_unknown").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9988776655").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9988776655").performTouchInput { swipeRight() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("move_category_bottom_sheet").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("sheet_option_service").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("always_move_sender_switch").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("always_move_sender_switch").assertIsOff()
                composeTestRule.onNodeWithTag("confirm_move_category_button").performScrollTo().performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9988776655").all {
                        it.category == SmsCategory.SERVICE && it.classificationSource == "MANUAL_MOVE"
                    }
                }
                assertNull(app.container.database.senderRuleDao().getRuleForSender("NUM_9988776655"))

                // Open moved thread and send UI reply -> reply preserves SERVICE
                composeTestRule.onNodeWithTag("tab_service").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9988776655").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9988776655").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_reply_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_reply_input").performTextInput("Confirmed!")
                composeTestRule.onNodeWithTag("thread_send_button").performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9988776655").size == 2
                }
                assertTrue(dao.getMessagesInThreadSnapshot("NUM_9988776655").all { it.category == SmsCategory.SERVICE })

                composeTestRule.onNodeWithTag("thread_back_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("bottom_nav_settings").fetchSemanticsNodes().isNotEmpty()
                }

                // 6. Add contact for earlier unsaved +919977665544 -> Re-run Categorization in Settings
                assertEquals(SmsCategory.UNKNOWN, dao.getMessagesInThreadSnapshot("NUM_9977665544").single().category)
                contactsProvider.setContacts(
                    listOf(
                        "Alice Sharma" to "+91 98765 43210",
                        "Ravi Kumar" to "+91 99776 65544"
                    )
                )
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("settings_screen").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("rerun_categorization_button").performScrollTo().performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9977665544").single().category == SmsCategory.PERSONAL
                }
                assertEquals("SAVED_CONTACT", dao.getMessagesInThreadSnapshot("NUM_9977665544").single().classificationSource)
                assertTrue(dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").all { it.category == SmsCategory.SERVICE })
            } finally {
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    fun `test_03_ui_forwarding_trai_special_chars_blank_mms_reply_and_reactions`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        contactsProvider.setContacts(listOf("Alice Sharma" to "+91 98765 43210"))
        app.container.contactCache.warmCache(forceRefresh = true)

        val traiBody = "Acct XX4812 debited INR 2,450.00 at BLINKIT."
        val specialUrlBody = "https://shop.test/p?a=50%&b=2#deal\n\"VIP\" 🎉"
        repo.handleIncomingSms("VM_HDFCBK_T", traiBody, 1_733_200_000_000L)
        repo.handleIncomingSms("+919876543210", specialUrlBody, 1_733_200_001_000L)

        // Blank-body MMS with subject AND blank-body MMS without subject
        val subjectMmsId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9822223333",
                rawAddress = "+919822223333",
                body = "",
                bodySha256 = "sha_blank_subj_fwd",
                timestampMillis = 1_733_200_002_000L,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.UNKNOWN,
                extractedOtp = null,
                confidenceScore = 1.0f,
                classificationSource = "UNSAVED_NUMBER",
                transportType = "MMS",
                mmsSubject = "Passport PDF"
            )
        )
        val noSubjectMmsId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9822223333",
                rawAddress = "+919822223333",
                body = "",
                bodySha256 = "sha_blank_nosubj_fwd",
                timestampMillis = 1_733_200_003_000L,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.UNKNOWN,
                extractedOtp = null,
                confidenceScore = 1.0f,
                classificationSource = "UNSAVED_NUMBER",
                transportType = "MMS",
                mmsSubject = null
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            TraiSmsPrimaryApp(
                                activity = host,
                                viewModel = viewModel,
                                pendingExternalAction = null,
                                onConsumeExternalAction = {},
                                onRequestDefaultSmsPopup = {}
                            )
                        }
                    }
                }

                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }

                // 1. Open TRAI _T thread -> Copy -> Forward -> pick contact "Alice Sharma" -> sends & opens destination thread
                composeTestRule.onNodeWithTag("tab_transactional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_HDFCBK_T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_VM_HDFCBK_T").performClick()
                val traiMsgId = dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").single().id
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$traiMsgId").fetchSemanticsNodes().isNotEmpty()
                }

                // Copy via long-press prompt
                composeTestRule.onNodeWithTag("thread_message_bubble_$traiMsgId").performTouchInput { longClick() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("message_action_copy").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isEmpty()
                }
                assertEquals(
                    traiBody,
                    context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
                )

                // Forward TRAI _T message to Alice Sharma
                composeTestRule.onNodeWithTag("thread_message_bubble_$traiMsgId").performTouchInput { longClick() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("message_action_forward").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(
                    traiBody,
                    composeTestRule.onNodeWithTag("compose_body_input").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.EditableText)?.text
                )
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Alice Sharma").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Alice Sharma").performClick()
                composeTestRule.onNodeWithTag("compose_send_button").assertIsEnabled().performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9876543210").any { !it.isIncoming && it.body == traiBody }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_messages_list").fetchSemanticsNodes().isNotEmpty()
                }

                // 2. Now inside Alice's thread (NUM_9876543210), forward URL/special-char SMS to manual number +919911223344
                val specialMsgId = dao.getMessagesInThreadSnapshot("NUM_9876543210").first { it.body == specialUrlBody }.id
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$specialMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_message_bubble_$specialMsgId").performTouchInput { longClick() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("message_action_forward").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(
                    specialUrlBody,
                    composeTestRule.onNodeWithTag("compose_body_input").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.EditableText)?.text
                )
                composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("+919911223344")
                composeTestRule.onNodeWithTag("compose_send_button").assertIsEnabled().performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9911223344").any { !it.isIncoming && it.body == specialUrlBody }
                }

                // Navigate back to inbox -> Unknown tab -> NUM_9822223333 (MMS thread)
                var backSteps = 0
                while (composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isEmpty() && backSteps < 5) {
                    composeTestRule.waitUntil(15_000) {
                        composeTestRule.onAllNodesWithTag("thread_back_button").fetchSemanticsNodes().isNotEmpty() ||
                            composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                    }
                    if (composeTestRule.onAllNodesWithTag("thread_back_button").fetchSemanticsNodes().isNotEmpty()) {
                        composeTestRule.onNodeWithTag("thread_back_button").performClick()
                        composeTestRule.waitForIdle()
                    }
                    backSteps++
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("tab_unknown").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("tab_unknown").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9822223333").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9822223333").performClick()

                // 3. Forward blank-body MMS with subject -> recovers "Passport PDF"; blank-body without subject -> "Forwarded MMS message"
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$subjectMmsId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_message_bubble_$subjectMmsId").performTouchInput { longClick() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("message_action_forward").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(
                    "Passport PDF",
                    composeTestRule.onNodeWithTag("compose_body_input").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.EditableText)?.text
                )
                composeTestRule.onNodeWithTag("compose_back_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$noSubjectMmsId").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("thread_message_bubble_$noSubjectMmsId").performTouchInput { longClick() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("message_action_forward").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty()
                }
                assertEquals(
                    "Forwarded MMS message",
                    composeTestRule.onNodeWithTag("compose_body_input").fetchSemanticsNode()
                        .config.getOrNull(SemanticsProperties.EditableText)?.text
                )
                composeTestRule.onNodeWithTag("compose_back_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$subjectMmsId").fetchSemanticsNodes().isNotEmpty()
                }

                // 4. Emoji tapback reaction toggle & quoted reply to blank-body subjected MMS
                composeTestRule.onNodeWithTag("react_msg_button_$subjectMmsId", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("emoji_reaction_bar_$subjectMmsId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("reaction_emoji_${subjectMmsId}_0", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                waitForCondition {
                    dao.getMessageById(subjectMmsId)?.reactionsJson?.contains("👍") == true
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("reaction_pill_${subjectMmsId}_👍", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                // Toggle reaction off by clicking reaction pill
                composeTestRule.onNodeWithTag("reaction_pill_${subjectMmsId}_👍", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                waitForCondition {
                    dao.getMessageById(subjectMmsId)?.reactionsJson == null
                }

                // Quoted reply to blank-body subjected MMS (modal opens & confirms cleanly with unquoted mode)
                composeTestRule.onNodeWithTag("reply_msg_button_$subjectMmsId", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("reply_quote_confirm_button", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("reply_context_banner", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_reply_input").performTextInput("Thanks for the PDF!")
                composeTestRule.onNodeWithTag("thread_send_button").performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9822223333").any { !it.isIncoming && it.replyToMessageId == subjectMmsId }
                }
                val replyEntity = dao.getMessagesInThreadSnapshot("NUM_9822223333").first { !it.isIncoming }
                assertEquals("Passport PDF", replyEntity.replyToSnippet)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("quoted_reply_preview_${replyEntity.id}", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
            } finally {
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    fun `test_04_ui_all_deletion_flows_single_last_external_swipe_mms_archive_tab_and_global`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)

        // Seed 2 visible messages + 1 hidden reaction in PERSONAL thread NUM_9811112222
        contactsProvider.setContacts(listOf("Bob" to "+919811112222"))
        app.container.contactCache.warmCache(forceRefresh = true)
        repo.handleIncomingSms("+919811112222", "First personal msg", 1_733_300_000_000L)
        repo.handleIncomingSms("+919811112222", "Second personal msg", 1_733_300_001_000L)
        repo.handleIncomingSms("+919811112222", "Liked “First personal msg”", 1_733_300_002_000L)

        // Seed 1-message PERSONAL thread for external async last-message deletion check
        repo.handleIncomingSms("+919811112222".replace("2222", "3333"), "External delete target", 1_733_300_003_000L)

        // Seed TRANSACTIONAL active threads + archived TRANSACTIONAL thread + SERVICE thread
        repo.handleIncomingSms("VM_HDFCBK_T", "Active txn 1 INR 100", 1_733_300_004_000L)
        repo.handleIncomingSms("AX_ICICI_T", "Archived txn INR 200", 1_733_300_005_000L)
        repo.setThreadArchived("AX_ICICI_T", true)
        repo.handleIncomingSms("AD_AIRTEL_S", "Active service ticket", 1_733_300_006_000L)

        // Seed retrieved MMS with PNG attachment in UNKNOWN for swipe-delete MMS + file cleanup
        val mmsPdu = TraiMessageSimulator.buildRetrieveConfPdu(
            transactionId = "tx_swipe_del_mms",
            fromAddress = "+919900112233",
            toAddresses = listOf("+919800000000"),
            subject = "Photo to swipe delete",
            parts = listOf(MmsPart(contentType = "image/png", contentId = "<p0>", contentLocation = "del.png", fileName = "del.png", data = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)))
        )
        repo.handleIncomingMmsWapPush(mmsPdu, timestampMillis = 1_733_300_007_000L)
        val mmsMsg = dao.getMessagesInThreadSnapshot("NUM_9900112233").single()
        val mmsAttPath = dao.getAttachmentsForMessage(mmsMsg.id).single().localFilePath!!
        assertTrue(File(mmsAttPath).exists())
        assertTrue(mmsProvider.rowCount() >= 1)

        val bobMsgs = dao.getMessagesInThreadSnapshot("NUM_9811112222").sortedBy { it.timestampMillis }
        assertEquals(2, bobMsgs.size)
        val bobNotifIds = bobMsgs.map { SmsNotificationHelper.notificationIdForMessage(it.id) }
        // Re-post notification since markThreadRead hasn't run yet
        bobNotifIds.forEach { assertNotNull(shadowNotif.getNotification(it)) }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            TraiSmsPrimaryApp(
                                activity = host,
                                viewModel = viewModel,
                                pendingExternalAction = null,
                                onConsumeExternalAction = {},
                                onRequestDefaultSmsPopup = {}
                            )
                        }
                    }
                }

                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9811112222").fetchSemanticsNodes().isNotEmpty()
                }

                // 1. Open Bob's thread -> delete first message immediately moves it to Trash without confirmation dialog
                composeTestRule.onNodeWithTag("thread_row_NUM_9811112222").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("delete_single_msg_${bobMsgs[0].id}", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("delete_single_msg_${bobMsgs[0].id}", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                waitForCondition { dao.countVisibleMessagesInThread("NUM_9811112222") == 1 }
                assertNull("Ordinary message delete must not show confirmation dialog", ShadowDialog.getLatestDialog())
                assertTrue(dao.getMessageById(bobMsgs[0].id)?.isTrashed == true)
                assertEquals(false, dao.getMessageById(bobMsgs[1].id)?.isTrashed)

                // Delete last remaining visible message via UI -> moves to Trash & auto-backs to inbox
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("delete_single_msg_${bobMsgs[1].id}", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                waitForCondition {
                    dao.countVisibleMessagesInThread("NUM_9811112222") == 0
                }
                assertNull("Ordinary message delete must not show confirmation dialog", ShadowDialog.getLatestDialog())
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }
                bobNotifIds.forEach { assertNull(shadowNotif.getNotification(it)) }

                // 2. External async last-message delete while ThreadDetailScreen is open -> auto-backs cleanly
                composeTestRule.onNodeWithTag("tab_unknown").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9811113333").fetchSemanticsNodes().isNotEmpty()
                }
                val extMsgId = dao.getMessagesInThreadSnapshot("NUM_9811113333").single().id
                composeTestRule.onNodeWithTag("thread_row_NUM_9811113333").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$extMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                repo.deleteSingleMessage(extMsgId)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }

                // 3. Single-thread swipe delete on MMS thread -> moves immediately to Trash without confirmation, cancels notification, preserves attachment until Empty Trash
                app.container.settingsStore.updateSettings { it.copy(leftSwipeAction = LeftSwipeAction.DELETE) }
                waitForCondition {
                    viewModel.settings.value.leftSwipeAction == LeftSwipeAction.DELETE
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9900112233").fetchSemanticsNodes().isNotEmpty()
                }
                val mmsNotifId = SmsNotificationHelper.notificationIdForMessage(mmsMsg.id)
                assertNotNull(shadowNotif.getNotification(mmsNotifId))
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9900112233").performTouchInput { swipeLeft() }
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9900112233").isEmpty() &&
                        shadowNotif.getNotification(mmsNotifId) == null
                }
                assertNull("Ordinary swipe delete must not open confirmation dialog", ShadowDialog.getLatestDialog())
                assertTrue("MMS media file must be preserved while in Trash", File(mmsAttPath).exists())
                assertTrue("MMS message must be preserved in Trash", dao.getMessageById(mmsMsg.id)?.isTrashed == true)
                assertNull(shadowNotif.getNotification(mmsNotifId))

                // 4. Per-tab "Delete all in Transactional" moves active Txn to Trash without dialog, leaving archived txn & SERVICE untouched
                composeTestRule.onNodeWithTag("tab_transactional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM_HDFCBK_T").fetchSemanticsNodes().isNotEmpty()
                }
                val txnMsgId = dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").single().id
                val txnNotifId = SmsNotificationHelper.notificationIdForMessage(txnMsgId)
                assertNotNull(shadowNotif.getNotification(txnNotifId))
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("menu_delete_all_in_tab").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("menu_delete_all_in_tab").performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").isEmpty()
                }
                assertNull(shadowNotif.getNotification(txnNotifId))
                assertTrue(dao.getMessageById(txnMsgId)?.isTrashed == true)
                assertEquals(1, dao.getMessagesInThreadSnapshot("AX_ICICI_T").size)
                assertEquals(1, dao.getMessagesInThreadSnapshot("AD_AIRTEL_S").size)

                // 5. Archive batch delete
                composeTestRule.onNodeWithTag("bottom_nav_archive").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_AX_ICICI_T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_AX_ICICI_T").onChild()
                    .performSemanticsAction(SemanticsActions.OnLongClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("archive_batch_delete_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("archive_batch_delete_button").performClick()
                waitForCondition { dao.getMessagesInThreadSnapshot("AX_ICICI_T").isEmpty() }

                // 6. Global "Delete All Messages in App" ("DELETE") via SettingsScreen Danger Zone
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("settings_screen").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("danger_zone_delete_all_button").performScrollTo().performClick()
                val globalDlg = awaitLatestShadowDialog()
                val wipeBtn = findDialogNodeByTag(globalDlg, "global_delete_confirm_button")
                assertNotNull(wipeBtn)
                assertTrue(SemanticsProperties.Disabled in wipeBtn!!.config)

                setDialogTextByTag(host, globalDlg, "global_delete_confirm_input", "DELETE")
                clickDialogNodeByTag(host, globalDlg, "global_delete_confirm_button")
                awaitDialogDismissed(globalDlg)

                waitForCondition { dao.getTotalMessageCount() == 0 }
                assertEquals(0, smsProvider.rowCount())
                assertEquals(0, mmsProvider.rowCount())
                assertEquals(0, shadowNotif.size())
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    fun `test_05_backup_and_restore_ui_and_trai_roundtrip`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        repo.handleIncomingSms("VM_HDFCBK_T", "Backed up TRAI txn INR 900", 1_733_400_000_000L)
        repo.handleIncomingSms("JD_MYNTRA_P", "Backed up promo 40% off", 1_733_400_001_000L)
        repo.handleIncomingSms("+919844445555", "Meet at 5?", 1_733_400_002_000L)
        val chatId = dao.getMessagesInThreadSnapshot("NUM_9844445555").single().id
        repo.sendReaction(chatId, "👍")
        repo.sendOutgoingSms("+919844445555", "Yes!", replyToMessageId = chatId)
        repo.assignSenderCategory("VM_HDFCBK_T", "VM_HDFCBK_T", SmsCategory.SERVICE, savePermanentRule = true)
        repo.setThreadArchived("JD_MYNTRA_P", true)

        val safUri = Uri.parse("content://$SAF_TEST_AUTHORITY/traisms_test_vault.trai")
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            TraiSmsPrimaryApp(
                                activity = host,
                                viewModel = viewModel,
                                pendingExternalAction = null,
                                onConsumeExternalAction = {},
                                onRequestDefaultSmsPopup = {}
                            )
                        }
                    }
                }

                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("bottom_nav_backup").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("bottom_nav_backup").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("backup_screen").fetchSemanticsNodes().isNotEmpty()
                }

                // 1. Pick SAF destination via CreateDocument launcher
                composeTestRule.onNodeWithTag("choose_drive_backup_file_button").performScrollTo().performClick()
                composeTestRule.waitUntil(15_000) {
                    Shadows.shadowOf(host).peekNextStartedActivityForResult() != null
                }
                val createReq = Shadows.shadowOf(host).nextStartedActivityForResult
                host.activityResultRegistry.dispatchResult(
                    createReq.requestCode,
                    Activity.RESULT_OK,
                    Intent().setData(safUri)
                )

                // 2. Save passphrase & run encrypted backup via UI
                composeTestRule.onNodeWithTag("backup_passphrase_input").performScrollTo().performTextInput("VaultPass!2026")
                composeTestRule.onNodeWithTag("save_backup_passphrase_button").performScrollTo().performClick()
                waitForCondition {
                    viewModel.settings.value.persistedDriveUri.isNotBlank() &&
                        viewModel.settings.value.backupPassphrase == "VaultPass!2026"
                }
                composeTestRule.waitForIdle()
                // The "Linked backup file" / "passphrase saved" snackbars slide in over the bottom of the screen,
                // where performScrollTo() leaves the Backup button; let them clear so the tap reaches the button.
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodes(
                        hasText("passphrase saved", substring = true) or hasText("Linked backup file", substring = true)
                    ).fetchSemanticsNodes().isEmpty()
                }
                composeTestRule.onNodeWithTag("backup_now_button").performScrollTo().assertIsEnabled().performClick()
                waitForCondition(timeoutMillis = 15_000) {
                    safDriveProvider.backingFile.length() > 0L &&
                        viewModel.settings.value.lastBackupStatus.contains("Success") &&
                        !viewModel.isBackupInProgress.value
                }
                composeTestRule.waitForIdle()

                // 3. Wipe DB & rules, then restore from backup via Restore Passphrase AlertDialog
                repo.deleteAllMessagesInApp()
                app.container.database.senderRuleDao().getAllRules().forEach {
                    app.container.database.senderRuleDao().deleteRule(it.normalizedSender)
                }
                assertEquals(0, dao.getTotalMessageCount())

                composeTestRule.mainClock.advanceTimeBy(5_000)
                composeTestRule.waitForIdle()
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("restore_from_backup_button")
                    .performScrollTo()
                    .assertIsEnabled()
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    Shadows.shadowOf(host).peekNextStartedActivityForResult() != null
                }
                val openReq = Shadows.shadowOf(host).nextStartedActivityForResult
                host.activityResultRegistry.dispatchResult(
                    openReq.requestCode,
                    Activity.RESULT_OK,
                    Intent().setData(safUri)
                )

                val restoreDlg = awaitLatestShadowDialog()
                setDialogTextByTag(host, restoreDlg, "restore_passphrase_dialog_input", "VaultPass!2026")
                clickDialogNodeByTag(host, restoreDlg, "confirm_restore_button")
                awaitDialogDismissed(restoreDlg)

                waitForCondition(timeoutMillis = 15_000) { dao.getTotalMessageCount() == 4 }
                assertEquals(SmsCategory.SERVICE, dao.getMessagesInThreadSnapshot("VM_HDFCBK_T").single().category)
                assertEquals(SmsCategory.SERVICE, app.container.database.senderRuleDao().getRuleForSender("VM_HDFCBK_T")?.category)
                assertTrue(dao.isThreadCurrentlyArchived("JD_MYNTRA_P"))
                val restoredChat = dao.getMessagesInThreadSnapshot("NUM_9844445555")
                assertTrue(restoredChat.first { it.isIncoming }.reactionsJson.orEmpty().contains("👍"))
                assertEquals("Meet at 5?", restoredChat.first { !it.isIncoming }.replyToSnippet)
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    private suspend fun awaitLatestShadowDialog(timeoutMillis: Long = 15_000L): Dialog {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            composeTestRule.mainClock.advanceTimeByFrame()
            flushMainLooperAndSnapshots()
            val dlg = ShadowDialog.getLatestDialog()
            if (dlg != null && dlg.isShowing) return dlg
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for ShadowDialog.getLatestDialog()")
    }

    private suspend fun awaitDialogDismissed(dialog: Dialog, timeoutMillis: Long = 15_000L) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            composeTestRule.mainClock.advanceTimeByFrame()
            flushMainLooperAndSnapshots()
            if (!dialog.isShowing) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for dialog dismissal")
    }

    private fun findViewRoots(view: View): List<ViewRootForTest> {
        val roots = mutableListOf<ViewRootForTest>()
        if (view is ViewRootForTest) roots.add(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                roots.addAll(findViewRoots(view.getChildAt(i)))
            }
        }
        return roots
    }

    private fun collectSemanticsNodes(node: SemanticsNode, out: MutableList<SemanticsNode>) {
        out.add(node)
        node.children.forEach { collectSemanticsNodes(it, out) }
    }

    private fun findDialogNodeByTag(dialog: Dialog, tag: String): SemanticsNode? {
        val decor = dialog.window?.decorView ?: return null
        for (root in findViewRoots(decor)) {
            val all = mutableListOf<SemanticsNode>()
            collectSemanticsNodes(root.semanticsOwner.rootSemanticsNode, all)
            collectSemanticsNodes(root.semanticsOwner.unmergedRootSemanticsNode, all)
            val hit = all.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            if (hit != null) return hit
        }
        return null
    }

    private fun findDialogClickableByText(dialog: Dialog, text: String): SemanticsNode? {
        val decor = dialog.window?.decorView ?: return null
        for (root in findViewRoots(decor)) {
            val all = mutableListOf<SemanticsNode>()
            collectSemanticsNodes(root.semanticsOwner.rootSemanticsNode, all)
            val hit = all.firstOrNull { node ->
                SemanticsActions.OnClick in node.config &&
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
            }
            if (hit != null) return hit
        }
        return null
    }

    private fun clickDialogNodeByTag(host: ComponentActivity, dialog: Dialog, tag: String) {
        val node = findDialogNodeByTag(dialog, tag)
            ?: throw AssertionError("Dialog node with tag '$tag' not found")
        val action = node.config.getOrNull(SemanticsActions.OnClick)?.action
            ?: throw AssertionError("Dialog node '$tag' has no OnClick action")
        host.runOnUiThread { action.invoke() }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
    }

    private fun clickDialogNodeByText(host: ComponentActivity, dialog: Dialog, text: String) {
        val node = findDialogClickableByText(dialog, text)
            ?: throw AssertionError("Dialog clickable node with text '$text' not found")
        val action = node.config.getOrNull(SemanticsActions.OnClick)?.action
            ?: throw AssertionError("Dialog text '$text' has no OnClick action")
        host.runOnUiThread { action.invoke() }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
    }

    private fun setDialogTextByTag(host: ComponentActivity, dialog: Dialog, tag: String, text: String) {
        val node = findDialogNodeByTag(dialog, tag)
            ?: throw AssertionError("Dialog input node with tag '$tag' not found")
        val action = node.config.getOrNull(SemanticsActions.SetText)?.action
            ?: throw AssertionError("Dialog input node '$tag' has no SetText action")
        host.runOnUiThread { action.invoke(AnnotatedString(text)) }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
    }

    private suspend fun withHostActivitySuspend(block: suspend (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            block(host)
        }
    }

    private fun buildAlphanumericGsm7UnderscorePdu(sender: String, body: String): ByteArray {
        val gsmBasic = mapOf(
            '_' to 0x11, '-' to 0x2D, ' ' to 0x20
        )
        val septets = sender.map { ch ->
            when {
                ch in '0'..'9' -> ch.code
                ch in 'A'..'Z' -> ch.code
                ch in 'a'..'z' -> ch.code
                ch in gsmBasic -> gsmBasic.getValue(ch)
                else -> throw IllegalArgumentException("Unsupported char $ch")
            }
        }
        val packedSender = ByteArrayOutputStream()
        var carryBits = 0
        var carryVal = 0
        for (s in septets) {
            val combined = carryVal or ((s and 0x7F) shl carryBits)
            carryBits += 7
            var tmp = combined
            while (carryBits >= 8) {
                packedSender.write(tmp and 0xFF)
                tmp = tmp ushr 8
                carryBits -= 8
            }
            carryVal = tmp
        }
        if (carryBits > 0) {
            packedSender.write(carryVal and 0xFF)
        }
        val oaBytes = packedSender.toByteArray()
        val semiOctets = ((septets.size * 7) + 3) / 4

        val out = ByteArrayOutputStream()
        out.write(0x00) // SMSC len
        out.write(0x04) // SMS-DELIVER
        out.write(semiOctets and 0xFF)
        out.write(0xD0) // Alphanumeric GSM-7
        out.write(oaBytes)
        out.write(0x00) // TP-PID
        out.write(0x08) // TP-DCS UCS-2
        out.write(byteArrayOf(0x42, 0x11, 0x82.toByte(), 0x21, 0x00, 0x00, 0x00)) // TP-SCTS
        val utf16 = body.toByteArray(Charsets.UTF_16BE)
        out.write(utf16.size and 0xFF)
        out.write(utf16)
        return out.toByteArray()
    }

    private suspend fun waitForCondition(
        timeoutMillis: Long = 15_000L,
        predicate: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            flushMainLooperAndSnapshots()
            if (predicate()) return
            Thread.sleep(25)
        }
        flushMainLooperAndSnapshots()
        assertTrue("Condition was not satisfied within ${timeoutMillis}ms", predicate())
    }

    private fun createTempDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempDirs.add(dir)
        return dir
    }

    private fun resetFileProviderCache() {
        runCatching {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            val cache = cacheField.get(null) as? MutableMap<*, *>
            if (cache != null) {
                synchronized(cache) {
                    cache.clear()
                }
            }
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

    private class FakeSafDriveProvider(val backingFile: File) : ContentProvider() {
        override fun onCreate(): Boolean = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (!backingFile.exists()) {
                backingFile.parentFile?.mkdirs()
                backingFile.createNewFile()
            }
            val pfdMode = if (mode.contains("w")) {
                ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.MODE_READ_ONLY
            }
            return ParcelFileDescriptor.open(backingFile, pfdMode)
        }
    }

    private class FakeSmsContentProvider : ContentProvider() {
        data class Row(val id: Long, val address: String, val body: String, val dateMillis: Long, val type: Int, var read: Int)
        private val nextId = AtomicLong(1000L)
        private val rows = ConcurrentHashMap<Long, Row>()

        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()
        fun rowCount(): Int = rows.size
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ))
            rows.values.sortedByDescending { it.dateMillis }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.address, it.body, it.dateMillis, it.type, it.read))
            }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri {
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
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = rows.size
                rows.clear()
                return n
            }
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    if (rows.remove(id) != null) count++
                }
            }
            return count
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val readVal = values?.getAsInteger(Telephony.Sms.READ) ?: return 0
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    rows[id]?.let {
                        it.read = readVal
                        count++
                    }
                }
            }
            return count
        }
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        data class MmsRow(val id: Long, val threadId: Long, val dateSec: Long, val box: Int, var read: Int, val subject: String?, val creator: String)
        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(val partId: Long, val mmsId: Long, val ct: String, val name: String?, val text: String?, val blobFile: File?)

        private val nextMmsId = AtomicLong(2000L)
        private val nextPartId = AtomicLong(3000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()
        private val addrRows = CopyOnWriteArrayList<AddrRow>()
        private val partRows = ConcurrentHashMap<Long, PartRow>()

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
        }
        fun rowCount(): Int = mmsRows.size

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[1] == "addr") {
                val mmsId = segs[0].toLongOrNull() ?: -1L
                val c = MatrixCursor(arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE))
                addrRows.filter { it.mmsId == mmsId }.forEach { c.addRow(arrayOf<Any?>(it.address, it.type)) }
                return c
            }
            if (segs.size == 1 && segs[0] == "part") {
                val mmsId = selectionArgs?.firstOrNull()?.toLongOrNull() ?: -1L
                val c = MatrixCursor(arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME, Telephony.Mms.Part.CONTENT_LOCATION, Telephony.Mms.Part.CONTENT_ID, Telephony.Mms.Part.TEXT))
                partRows.values.filter { it.mmsId == mmsId }.forEach {
                    c.addRow(arrayOf<Any?>(it.partId, it.ct, it.name, it.name, null, it.text))
                }
                return c
            }
            val c = MatrixCursor(arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ, Telephony.Mms.SUBJECT, Telephony.Mms.CREATOR))
            mmsRows.values.sortedByDescending { it.dateSec }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.threadId, it.dateSec, it.box, it.read, it.subject, it.creator))
            }
            return c
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[0] == "part") {
                val pId = segs[1].toLongOrNull() ?: return null
                val file = partRows[pId]?.blobFile ?: File(blobDir, "part_$pId.bin").also {
                    if (!it.exists()) it.createNewFile()
                }
                val pfdMode = if (mode.contains("w")) ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE else ParcelFileDescriptor.MODE_READ_ONLY
                return ParcelFileDescriptor.open(file, pfdMode)
            }
            return null
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val segs = uri.pathSegments
            val v = values ?: ContentValues()
            if (segs.size == 2 && segs[1] == "addr") {
                val mmsId = segs[0].toLongOrNull() ?: return null
                addrRows.add(AddrRow(mmsId, v.getAsString(Telephony.Mms.Addr.ADDRESS).orEmpty(), v.getAsInteger(Telephony.Mms.Addr.TYPE) ?: 151))
                return uri
            }
            if (segs.size == 2 && segs[1] == "part") {
                val mmsId = segs[0].toLongOrNull() ?: return null
                val pId = nextPartId.incrementAndGet()
                val f = File(blobDir, "part_$pId.bin").apply { createNewFile() }
                partRows[pId] = PartRow(pId, mmsId, v.getAsString(Telephony.Mms.Part.CONTENT_TYPE).orEmpty(), v.getAsString(Telephony.Mms.Part.NAME), v.getAsString(Telephony.Mms.Part.TEXT), f)
                return Uri.parse("content://mms/part/$pId")
            }
            val id = nextMmsId.incrementAndGet()
            mmsRows[id] = MmsRow(
                id,
                0L,
                v.getAsLong(Telephony.Mms.DATE) ?: 0L,
                v.getAsInteger(Telephony.Mms.MESSAGE_BOX) ?: Telephony.Mms.MESSAGE_BOX_INBOX,
                v.getAsInteger(Telephony.Mms.READ) ?: 0,
                v.getAsString(Telephony.Mms.SUBJECT),
                "com.traisms.app"
            )
            return ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = mmsRows.size
                mmsRows.clear()
                return n
            }
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    if (mmsRows.remove(id) != null) count++
                }
            }
            return count
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val readVal = values?.getAsInteger(Telephony.Mms.READ) ?: return 0
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    mmsRows[id]?.let {
                        it.read = readVal
                        count++
                    }
                }
            }
            return count
        }
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) { list = items }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            if (uri.toString().contains("phone_lookup")) {
                val lookupKey = PhoneAndSenderNormalizer.contactMatchKey(Uri.decode(uri.lastPathSegment.orEmpty()))
                val c = MatrixCursor(arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME))
                list.forEach { (n, p) ->
                    if (lookupKey != null && PhoneAndSenderNormalizer.contactMatchKey(p) == lookupKey) {
                        c.addRow(arrayOf(n))
                    }
                }
                return c
            }
            val c = MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER))
            list.forEach { (n, p) -> c.addRow(arrayOf(n, p)) }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    companion object {
        private const val SAF_TEST_AUTHORITY = "com.example.test.traisafdrive"
    }
}

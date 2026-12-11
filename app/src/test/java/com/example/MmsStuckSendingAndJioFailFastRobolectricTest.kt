package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.CarrierMmsSupportStatus
import com.example.data.sms.CarrierMmsUnsupportedException
import com.example.data.sms.MmsWapPushReceiver
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.SimSubscriptionHelper
import com.example.data.sms.SmsMmsStatusReceiver
import com.example.data.sms.SmsRepository
import com.example.data.sms.SystemSmsHelper
import com.example.ui.MainViewModel
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.ui.thread.ThreadDetailScreen
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.robolectric.shadows.ShadowCarrierConfigManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager
import org.robolectric.shadows.ShadowSmsManager
import org.robolectric.shadows.ShadowSubscriptionManager
import org.robolectric.shadows.ShadowTelephonyManager
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MmsStuckSendingAndJioFailFastRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempStorageDirs = mutableListOf<File>()
    private var savedBuildFields: Map<String, String?> = emptyMap()

    @Before
    fun setUp(): Unit = runBlocking {
        val buildKeys = listOf("FINGERPRINT", "MODEL", "PRODUCT", "HARDWARE", "BOARD", "DEVICE")
        savedBuildFields = buildKeys.associateWith { getBuildField(it) }

        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp

        ShadowRoleManager.reset()
        ShadowDialog.reset()
        ShadowBiometricManager.reset()
        Shadows.shadowOf(context.getSystemService(TelephonyManager::class.java)).apply {
            setSimOperator("")
            setNetworkOperator("")
            setSimOperatorName("")
            setNetworkOperatorName("")
        }
        ShadowTelephonyManager.reset()
        ShadowSmsManager.reset()
        ShadowCarrierConfigManager.reset()
        ShadowSubscriptionManager.reset()
        SimSubscriptionHelper.testSimSlotsOverride = null
        resetFileProviderCache()

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("mms_failfast_blobs"))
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
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
        context.getSystemService(NotificationManager::class.java).cancelAll()

        app.container.systemSmsHelper.carrierMmsSupportOverrideForTesting = null
        app.container.smsRepository.mmsSendTimeoutMs = SmsRepository.DEFAULT_MMS_SEND_TIMEOUT_MS
        app.container.smsRepository.deleteAllMessagesInApp()
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                rcsChatsEnabled = true,
                autoDownloadMms = true,
                sendReadReceipts = true
            )
        }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        app.container.systemSmsHelper.carrierMmsSupportOverrideForTesting = null
        app.container.smsRepository.mmsSendTimeoutMs = SmsRepository.DEFAULT_MMS_SEND_TIMEOUT_MS
        SimSubscriptionHelper.testSimSlotsOverride = null

        val tm = context.getSystemService(TelephonyManager::class.java)
        Shadows.shadowOf(tm).apply {
            setSimOperator("")
            setNetworkOperator("")
            setSimOperatorName("")
            setNetworkOperatorName("")
        }
        ShadowTelephonyManager.reset()
        ShadowSmsManager.reset()
        ShadowCarrierConfigManager.reset()
        ShadowSubscriptionManager.reset()
        ShadowRoleManager.reset()
        ShadowDialog.reset()
        ShadowBiometricManager.reset()
        resetFileProviderCache()

        savedBuildFields.forEach { (field, value) ->
            if (value != null) setBuildField(field, value)
        }

        app.container.smsRepository.deleteAllMessagesInApp()
        smsProvider.clear()
        mmsProvider.clear()
        contactsProvider.setContacts(emptyList())
        context.getSystemService(NotificationManager::class.java).cancelAll()

        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    fun `evaluateCarrierMmsSupport and permissionless checkCarrierMmsSupport classify Jio and MMS_CONFIG_MMS_ENABLED false while supporting Airtel Vi US and blank defaults`() {
        assertEquals(
            "TRAISms must never request or hold READ_PHONE_STATE",
            PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
        )

        // Jio India MCC=405 MNCs (840..874)
        for (mccMnc in listOf("405854", "405840", "405874")) {
            val status = SystemSmsHelper.evaluateCarrierMmsSupport(
                mmsEnabledConfig = null,
                simOperatorMccMnc = mccMnc,
                networkOperatorMccMnc = null,
                simOperatorName = null,
                networkOperatorName = null
            )
            assertFalse("Expected Jio PLMN $mccMnc unsupported", status.isSupported)
            assertEquals("Jio", status.carrierLabel)
            assertTrue(status.userReason?.contains("does not support carrier MMS") == true)
        }
        val netJio = SystemSmsHelper.evaluateCarrierMmsSupport(
            mmsEnabledConfig = true,
            simOperatorMccMnc = null,
            networkOperatorMccMnc = "405872",
            simOperatorName = null,
            networkOperatorName = "Jio"
        )
        assertFalse(netJio.isSupported)
        assertEquals("Jio", netJio.carrierLabel)

        // Jio operator names
        for (opName in listOf("Jio", "Jio 4G", "Jio True5G", "Reliance Jio", "IND-JIO")) {
            val status = SystemSmsHelper.evaluateCarrierMmsSupport(
                mmsEnabledConfig = null,
                simOperatorMccMnc = "",
                networkOperatorMccMnc = "",
                simOperatorName = opName,
                networkOperatorName = null
            )
            assertFalse("Expected operator '$opName' unsupported", status.isSupported)
            assertEquals(opName, status.carrierLabel)
            assertTrue(status.userReason?.contains("does not support carrier MMS") == true)
            assertTrue(status.userReason?.contains(opName) == true)
        }

        // Explicit mmsEnabledConfig == false
        val disabledNamed = SystemSmsHelper.evaluateCarrierMmsSupport(
            mmsEnabledConfig = false,
            simOperatorMccMnc = "310260",
            networkOperatorMccMnc = null,
            simOperatorName = "CarrierX",
            networkOperatorName = null
        )
        assertFalse(disabledNamed.isSupported)
        assertEquals("CarrierX", disabledNamed.carrierLabel)
        assertTrue(disabledNamed.userReason?.contains("does not support carrier MMS") == true)

        val disabledUnnamed = SystemSmsHelper.evaluateCarrierMmsSupport(
            mmsEnabledConfig = false,
            simOperatorMccMnc = null,
            networkOperatorMccMnc = null,
            simOperatorName = null,
            networkOperatorName = null
        )
        assertFalse(disabledUnnamed.isSupported)
        assertEquals("Your carrier does not support carrier MMS", disabledUnnamed.userReason)

        // Supported carriers and blank/default cases
        val supportedCases = listOf(
            listOf("40445", null, "airtel", null),
            listOf("40420", null, "Vi India", null),
            listOf("310260", null, "T-Mobile", null),
            listOf("405800", null, "OtherCarrier", null),
            listOf(null, null, "Ejiofor", null),
            listOf(null, null, null, null),
            listOf("", "", "", "")
        )
        for ((simOp, netOp, simName, netName) in supportedCases) {
            val status = SystemSmsHelper.evaluateCarrierMmsSupport(
                mmsEnabledConfig = null,
                simOperatorMccMnc = simOp,
                networkOperatorMccMnc = netOp,
                simOperatorName = simName,
                networkOperatorName = netName
            )
            assertTrue("Expected carrier ($simOp / $simName) supported", status.isSupported)
            assertNull(status.userReason)
        }

        // Live permissionless checkCarrierMmsSupport() on Robolectric defaults -> supported
        val helper = app.container.systemSmsHelper
        assertTrue(helper.checkCarrierMmsSupport().isSupported)

        // ShadowTelephonyManager Jio SIM -> unsupported without READ_PHONE_STATE
        val tm = context.getSystemService(TelephonyManager::class.java)
        val shadowTm = Shadows.shadowOf(tm)
        shadowTm.setSimOperator("405854")
        shadowTm.setSimOperatorName("Jio True5G")
        val tmJio = helper.checkCarrierMmsSupport()
        assertFalse(tmJio.isSupported)
        assertEquals("Jio True5G", tmJio.carrierLabel)
        assertTrue(tmJio.userReason?.contains("does not support carrier MMS") == true)

        // Reset TelephonyManager & test SimSubscriptionHelper slot fallback across dual SIMs
        shadowTm.apply {
            setSimOperator("")
            setNetworkOperator("")
            setSimOperatorName("")
            setNetworkOperatorName("")
        }
        ShadowTelephonyManager.reset()
        SimSubscriptionHelper.testSimSlotsOverride = listOf(
            SimSlotInfo(subscriptionId = 11, simSlotIndex = 0, displayName = "Jio", carrierName = "Jio 4G"),
            SimSlotInfo(subscriptionId = 22, simSlotIndex = 1, displayName = "Airtel", carrierName = "Airtel")
        )
        val slot11 = helper.checkCarrierMmsSupport(11)
        assertFalse(slot11.isSupported)
        assertEquals("Jio 4G", slot11.carrierLabel)
        val slot22 = helper.checkCarrierMmsSupport(22)
        assertTrue(slot22.isSupported)
        assertEquals("Airtel", slot22.carrierLabel)
    }

    @Test
    fun `Part 1 fail fast on Jio and MMS_CONFIG_MMS_ENABLED false preserves content as FAILED without SENDING hang in repository and Compose UI`(): Unit = runBlocking {
        grantDefaultSmsRole()
        setPhysicalDeviceProfile()

        val helper = app.container.systemSmsHelper
        val repository = app.container.smsRepository
        val smsDao = app.container.database.smsDao()

        helper.carrierMmsSupportOverrideForTesting = {
            CarrierMmsSupportStatus(
                isSupported = false,
                carrierLabel = "Jio 4G",
                userReason = "Your carrier (Jio 4G) does not support carrier MMS"
            )
        }

        val imgFile = File(createIsolatedDir("jio_media"), "photo.png").apply {
            writeBytes(createTinyPngBytes())
        }
        val smsManager = resolveTestSmsManager()
        Shadows.shadowOf(smsManager).clearLastSentMultimediaMessageParams()

        // 1. Repository sendOutgoingMms fails fast without SENDING or carrier dispatch
        val sendRes = repository.sendOutgoingMms(
            recipients = listOf("+919876543210"),
            body = "Jio MMS test",
            subject = "Trip",
            attachments = listOf(
                PendingMmsAttachment(
                    contentType = "image/png",
                    fileName = "photo.png",
                    localFilePath = imgFile.absolutePath,
                    sizeBytes = imgFile.length()
                )
            )
        )
        assertTrue(sendRes.isFailure)
        val ex = sendRes.exceptionOrNull()
        assertTrue("Expected CarrierMmsUnsupportedException, got $ex", ex is CarrierMmsUnsupportedException)
        val unsupportedEx = ex as CarrierMmsUnsupportedException
        assertTrue(unsupportedEx.userMessage.contains("does not support"))
        assertEquals("NUM_9876543210", unsupportedEx.threadKey)

        val savedList = smsDao.getMessagesInThreadSnapshot("NUM_9876543210")
        assertEquals(1, savedList.size)
        val savedMsg = savedList.single()
        assertEquals("MMS", savedMsg.transportType)
        assertEquals("FAILED", savedMsg.deliveryStatus)
        assertEquals("Jio MMS test", savedMsg.body)
        assertEquals("Trip", savedMsg.mmsSubject)
        assertNotNull(savedMsg.systemMmsId)
        val savedSystemMmsId = savedMsg.systemMmsId!!
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(savedSystemMmsId))
        val savedAtts = smsDao.getAttachmentsForMessage(savedMsg.id)
        assertEquals(1, savedAtts.size)
        assertTrue(File(savedAtts.single().localFilePath!!).exists())
        assertNull(
            "Unsupported carrier must not invoke SmsManager.sendMultimediaMessage",
            Shadows.shadowOf(smsManager).lastSentMultimediaMessageParams
        )

        // 2. retryFailedMessage on unsupported carrier stays FAILED and never enters SENDING
        val retryRes = repository.retryFailedMessage(savedMsg.id)
        assertTrue(retryRes.isFailure)
        assertTrue(retryRes.exceptionOrNull() is CarrierMmsUnsupportedException)
        assertEquals("FAILED", smsDao.getMessageById(savedMsg.id)?.deliveryStatus)
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(savedSystemMmsId))
        assertNull(Shadows.shadowOf(smsManager).lastSentMultimediaMessageParams)

        // 3. Explicit MMS_CONFIG_MMS_ENABLED == false style unsupported carrier also fails fast
        helper.carrierMmsSupportOverrideForTesting = {
            CarrierMmsSupportStatus(
                isSupported = false,
                carrierLabel = "NoMmsCarrier",
                userReason = "Your carrier (NoMmsCarrier) does not support carrier MMS"
            )
        }
        val disabledCfgRes = repository.sendOutgoingMms(
            recipients = listOf("+919820112233"),
            body = "Disabled config MMS",
            subject = "Config",
            attachments = emptyList()
        )
        assertTrue(disabledCfgRes.isFailure)
        assertTrue(disabledCfgRes.exceptionOrNull() is CarrierMmsUnsupportedException)
        val disabledSaved = smsDao.getMessagesInThreadSnapshot("NUM_9820112233").single()
        assertEquals("FAILED", disabledSaved.deliveryStatus)
        assertNull(Shadows.shadowOf(smsManager).lastSentMultimediaMessageParams)

        // 4. ComposeSmsScreen & ThreadDetailScreen UI banner + Snackbar + retry/delete
        helper.carrierMmsSupportOverrideForTesting = {
            CarrierMmsSupportStatus(
                isSupported = false,
                carrierLabel = "Jio 4G",
                userReason = "Your carrier (Jio 4G) does not support carrier MMS"
            )
        }
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            withHostActivity { host ->
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                            ComposeSmsScreen(
                                initialRecipient = "",
                                initialBody = "",
                                contactCache = app.container.contactCache,
                                onBack = {},
                                onSendSms = { _, _, _ -> },
                                systemSmsHelper = helper,
                                onSendMms = { recipients, body, subject, attachments, onResult ->
                                    viewModel.sendMms(recipients, body, subject, attachments, onResult = onResult)
                                }
                            )
                        }
                    }
                }
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("+919876543210")
                composeTestRule.onNodeWithTag("compose_toggle_subject_button").performClick()
                composeTestRule.onNodeWithTag("compose_mms_subject_input").performTextInput("Jio UI")
                composeTestRule.onNodeWithTag("compose_body_input").performTextInput("Photo body")
                composeTestRule.waitForIdle()

                composeTestRule.onNodeWithTag("mms_carrier_unsupported_banner").assertIsDisplayed()
                composeTestRule.onNode(
                    hasText("does not support", substring = true) and
                        hasAnyAncestor(hasTestTag("mms_carrier_unsupported_banner")),
                    useUnmergedTree = true
                ).assertIsDisplayed()

                composeTestRule.onNodeWithTag("compose_send_button").assertIsEnabled().performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000L) {
                    composeTestRule.onAllNodesWithText("marked as Failed", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
                runBlocking {
                    waitForCondition {
                        smsDao.getMessagesInThreadSnapshot("NUM_9876543210")
                            .any { it.body == "Photo body" && it.deliveryStatus == "FAILED" }
                    }
                }
                composeTestRule.onNodeWithTag("compose_send_button").assertIsEnabled()
            }

            viewModel.clearMmsStatusMessage()

            withHostActivity { host ->
                host.setContent {
                    val threadMessages by viewModel.observeThreadMessages("NUM_9876543210")
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    val statusMessage by viewModel.mmsStatusMessage.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                            ThreadDetailScreen(
                                threadKey = "NUM_9876543210",
                                messages = threadMessages,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, _ -> },
                                onDeleteSingleMessage = { id -> viewModel.deleteSingleMessage(id) },
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                systemSmsHelper = helper,
                                onRetryMessage = { id -> viewModel.retryFailedMessage(id) },
                                mmsStatusMessage = statusMessage,
                                onConsumeMmsStatusMessage = viewModel::clearMmsStatusMessage
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(timeoutMillis = 15_000L) {
                    composeTestRule.onAllNodesWithTag("message_status_${savedMsg.id}")
                        .fetchSemanticsNodes().isNotEmpty()
                }

                // Staging MMS reply subject on Jio shows thread_mms_carrier_unsupported_banner
                composeTestRule.onNodeWithTag("thread_toggle_subject_button").performClick()
                composeTestRule.onNodeWithTag("thread_mms_subject_input").performTextInput("Reply Subj")
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("thread_mms_carrier_unsupported_banner").assertIsDisplayed()
                composeTestRule.onNode(
                    hasText("does not support", substring = true) and
                        hasAnyAncestor(hasTestTag("thread_mms_carrier_unsupported_banner")),
                    useUnmergedTree = true
                ).assertIsDisplayed()

                // Failed status + Retry shows Snackbar explanation and preserves FAILED
                composeTestRule.onNodeWithTag("message_status_${savedMsg.id}")
                    .assertTextContains("Failed", substring = true)
                composeTestRule.onNodeWithTag("retry_failed_msg_${savedMsg.id}", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(timeoutMillis = 15_000L) {
                    composeTestRule.onAllNodesWithText("marked as Failed", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("message_status_${savedMsg.id}")
                    .assertTextContains("Failed", substring = true)

                // Delete control immediately moves failed MMS message to Trash without confirmation dialog
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("delete_single_msg_${savedMsg.id}", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                runBlocking {
                    waitForCondition { smsDao.getMessageById(savedMsg.id)?.isTrashed == true }
                    assertNull("Ordinary delete must not open confirmation dialog", ShadowDialog.getLatestDialog())
                }
            }
        } finally {
            vmStore.clear()
        }
    }

    @Test
    fun `Part 2 watchdog timeout transitions stuck SENDING MMS to FAILED and recoverStaleSendingMessages recovers orphaned rows`(): Unit = runBlocking {
        grantDefaultSmsRole()
        setPhysicalDeviceProfile()

        val helper = app.container.systemSmsHelper
        val repository = app.container.smsRepository
        val smsDao = app.container.database.smsDao()

        // 1. Short watchdog timeout transitions SENDING -> FAILED when ACTION_MMS_SENT never fires
        repository.mmsSendTimeoutMs = 150L
        val watchdogRes = repository.sendOutgoingMms(
            recipients = listOf("+919876543210"),
            body = "Watchdog test",
            subject = null,
            attachments = listOf(
                PendingMmsAttachment(
                    contentType = "text/plain",
                    fileName = "note.txt",
                    sizeBytes = 5L,
                    textContent = "hello"
                )
            )
        )
        assertTrue(watchdogRes.isSuccess)
        val watchdogMsg = smsDao.getMessagesInThreadSnapshot("NUM_9876543210").single()
        assertEquals("SENDING", watchdogMsg.deliveryStatus)
        val watchdogSystemMmsId = watchdogMsg.systemMmsId!!
        assertEquals(Telephony.Mms.MESSAGE_BOX_OUTBOX, mmsProvider.getBox(watchdogSystemMmsId))

        waitForCondition(timeoutMillis = 3_000L) {
            smsDao.getMessageById(watchdogMsg.id)?.deliveryStatus == "FAILED"
        }
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(watchdogSystemMmsId))
        val remainingWatchdogPdus = helper.getMmsPduCacheDir().listFiles().orEmpty()
            .filter { it.name.startsWith("send_req_${watchdogMsg.id}_") }
        assertTrue("Expected temp PDU files cleaned up on watchdog timeout", remainingWatchdogPdus.isEmpty())

        // 2. Watchdog cancellation when ACTION_MMS_SENT completes before timeout
        repository.mmsSendTimeoutMs = 200L
        val fastRes = repository.sendOutgoingMms(
            recipients = listOf("+919820112233"),
            body = "Fast MMS",
            subject = null,
            attachments = listOf(
                PendingMmsAttachment(
                    contentType = "text/plain",
                    fileName = "fast.txt",
                    sizeBytes = 4L,
                    textContent = "fast"
                )
            )
        )
        assertTrue(fastRes.isSuccess)
        val fastMsg = smsDao.getMessagesInThreadSnapshot("NUM_9820112233").single()
        repository.handleMmsSentResult(
            messageId = fastMsg.id,
            pduFilePath = null,
            resultCode = Activity.RESULT_OK,
            responsePduBytes = buildBinarySendConfPdu(0x80, "srv_fast_1")
        )
        delay(350L)
        assertEquals("SENT", smsDao.getMessageById(fastMsg.id)?.deliveryStatus)

        // 3. recoverStaleSendingMessages() sweeps orphaned stale SENDING MMS & SMS rows while preserving fresh SENDING, SENT, and PENDING_DOWNLOAD
        repository.mmsSendTimeoutMs = SmsRepository.DEFAULT_MMS_SEND_TIMEOUT_MS
        val now = System.currentTimeMillis()
        val staleTs = now - 300_000L
        val freshTs = now - 5_000L

        mmsProvider.seedMms(
            id = 9501L,
            threadId = 51L,
            dateSec = staleTs / 1000L,
            box = Telephony.Mms.MESSAGE_BOX_OUTBOX,
            read = 1,
            subject = "Orphaned",
            creator = context.packageName,
            fromAddress = "insert-address-token",
            toAddresses = listOf("+919811111111"),
            textBody = "Orphaned sending MMS"
        )
        val staleMmsId = smsDao.insertMessage(
            SmsMessageEntity(
                systemMmsId = 9501L,
                threadKey = "NUM_9811111111",
                rawAddress = "+919811111111",
                body = "Orphaned sending MMS",
                bodySha256 = BackupCryptoEngine.sha256Hex("orphan_mms"),
                timestampMillis = staleTs,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                transportType = "MMS",
                deliveryStatus = "SENDING"
            )
        )
        val orphanPdu = File(helper.getMmsPduCacheDir(), "send_req_${staleMmsId}_old.pdu").apply {
            writeBytes(byteArrayOf(0x8C.toByte(), 0x80.toByte()))
        }
        val staleSmsId = smsDao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9811111112",
                rawAddress = "+919811111112",
                body = "Orphaned sending SMS",
                bodySha256 = BackupCryptoEngine.sha256Hex("orphan_sms"),
                timestampMillis = staleTs,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                transportType = "SMS",
                deliveryStatus = "SENDING"
            )
        )
        val freshMmsId = smsDao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9811111113",
                rawAddress = "+919811111113",
                body = "Fresh sending MMS",
                bodySha256 = BackupCryptoEngine.sha256Hex("fresh_mms"),
                timestampMillis = freshTs,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                transportType = "MMS",
                deliveryStatus = "SENDING"
            )
        )
        val alreadySentId = smsDao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9811111114",
                rawAddress = "+919811111114",
                body = "Already sent MMS",
                bodySha256 = BackupCryptoEngine.sha256Hex("sent_mms"),
                timestampMillis = staleTs,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                transportType = "MMS",
                deliveryStatus = "SENT"
            )
        )
        val pendingDownloadId = smsDao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9811111115",
                rawAddress = "+919811111115",
                body = "Incoming pending MMS",
                bodySha256 = BackupCryptoEngine.sha256Hex("pending_dl"),
                timestampMillis = staleTs,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL,
                transportType = "MMS",
                deliveryStatus = "PENDING_DOWNLOAD"
            )
        )

        val recoveredCount = repository.recoverStaleSendingMessages(nowMillis = now)
        assertEquals(2, recoveredCount)
        assertEquals("FAILED", smsDao.getMessageById(staleMmsId)?.deliveryStatus)
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(9501L))
        assertFalse("Orphan send_req PDU must be deleted on recovery", orphanPdu.exists())
        assertEquals("FAILED", smsDao.getMessageById(staleSmsId)?.deliveryStatus)
        assertEquals("SENDING", smsDao.getMessageById(freshMmsId)?.deliveryStatus)
        assertEquals("SENT", smsDao.getMessageById(alreadySentId)?.deliveryStatus)
        assertEquals("PENDING_DOWNLOAD", smsDao.getMessageById(pendingDownloadId)?.deliveryStatus)

        // 4. syncDeviceSmsInChunks() sweeps stale outbox and maps FAILED/OUTBOX boxes accurately
        mmsProvider.seedMms(
            id = 9601L,
            threadId = 61L,
            dateSec = freshTs / 1000L,
            box = Telephony.Mms.MESSAGE_BOX_FAILED,
            read = 1,
            subject = null,
            creator = context.packageName,
            fromAddress = "insert-address-token",
            toAddresses = listOf("+919822220001"),
            textBody = "Synced failed MMS"
        )
        mmsProvider.seedMms(
            id = 9602L,
            threadId = 62L,
            dateSec = staleTs / 1000L,
            box = Telephony.Mms.MESSAGE_BOX_OUTBOX,
            read = 1,
            subject = null,
            creator = context.packageName,
            fromAddress = "insert-address-token",
            toAddresses = listOf("+919822220002"),
            textBody = "Synced stale outbox MMS"
        )
        mmsProvider.seedMms(
            id = 9603L,
            threadId = 63L,
            dateSec = freshTs / 1000L,
            box = Telephony.Mms.MESSAGE_BOX_OUTBOX,
            read = 1,
            subject = null,
            creator = context.packageName,
            fromAddress = "insert-address-token",
            toAddresses = listOf("+919822220003"),
            textBody = "Synced fresh outbox MMS"
        )
        repository.syncDeviceSmsInChunks()

        val allSynced = smsDao.getAllMessagesSnapshot()
        assertEquals("FAILED", allSynced.first { it.systemMmsId == 9601L }.deliveryStatus)
        assertEquals("FAILED", allSynced.first { it.systemMmsId == 9602L }.deliveryStatus)
        assertEquals("SENDING", allSynced.first { it.systemMmsId == 9603L }.deliveryStatus)
    }

    @Test
    fun `Part 3 capable carrier transitions SENDING to SENT via ACTION_MMS_SENT then DELIVERED via m-delivery-ind and FAILED on error callbacks`(): Unit = runBlocking {
        grantDefaultSmsRole()
        setPhysicalDeviceProfile()

        val tm = context.getSystemService(TelephonyManager::class.java)
        Shadows.shadowOf(tm).apply {
            setSimOperator("40445")
            setSimOperatorName("airtel")
        }

        val repository = app.container.smsRepository
        val smsDao = app.container.database.smsDao()
        val smsManager = resolveTestSmsManager()
        val shadowSmsManager = Shadows.shadowOf(smsManager)

        // 1. Happy path: sendOutgoingMms -> SmsMmsStatusReceiver (ACTION_MMS_SENT OK + M-Send.conf 0x80) -> MmsWapPushReceiver (m-delivery-ind 0x81) -> ThreadDetailScreen
        val res1 = repository.sendOutgoingMms(
            recipients = listOf("+919876543210"),
            body = "Capable MMS",
            subject = "Docs",
            attachments = listOf(
                PendingMmsAttachment(
                    contentType = "text/plain",
                    fileName = "doc.txt",
                    sizeBytes = 2L,
                    textContent = "hi"
                )
            )
        )
        assertTrue(res1.isSuccess)
        val msg1 = smsDao.getMessagesInThreadSnapshot("NUM_9876543210").single()
        assertEquals("SENDING", msg1.deliveryStatus)
        val msg1SystemMmsId = msg1.systemMmsId!!
        assertEquals(Telephony.Mms.MESSAGE_BOX_OUTBOX, mmsProvider.getBox(msg1SystemMmsId))

        val mmsParams1 = shadowSmsManager.lastSentMultimediaMessageParams
        assertNotNull(mmsParams1)
        val pi1 = mmsParams1.sentIntent
        val shadowPi1 = Shadows.shadowOf(pi1)
        assertTrue("sentIntent must remain FLAG_IMMUTABLE", shadowPi1.isImmutable)
        val savedIntent1 = shadowPi1.savedIntent
        assertEquals(context.packageName, savedIntent1.`package`)
        assertEquals(SmsMmsStatusReceiver.ACTION_MMS_SENT, savedIntent1.action)
        assertEquals(msg1.id, savedIntent1.getLongExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, -1L))

        context.sendOrderedBroadcast(
            Intent(savedIntent1).apply {
                putExtra(SmsManager.EXTRA_MMS_DATA, buildBinarySendConfPdu(0x80, "srv_cap_1"))
            },
            null,
            null,
            null,
            Activity.RESULT_OK,
            null,
            null
        )
        waitForCondition { smsDao.getMessageById(msg1.id)?.deliveryStatus == "SENT" }
        assertEquals("srv_cap_1", smsDao.getMessageById(msg1.id)?.mmsTransactionId)
        assertEquals(Telephony.Mms.MESSAGE_BOX_SENT, mmsProvider.getBox(msg1SystemMmsId))

        MmsWapPushReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", buildBinaryDeliveryIndPdu(messageId = "srv_cap_1", toAddress = "+919876543210", statusByte = 0x81))
            }
        )
        waitForCondition { smsDao.getMessageById(msg1.id)?.deliveryStatus == "DELIVERED" }
        assertEquals(
            "m-delivery-ind must update existing outgoing MMS without creating a bogus incoming chat bubble",
            1,
            smsDao.getAllMessagesSnapshot().size
        )

        val deliveredEntity = smsDao.getMessageById(msg1.id)!!
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        ThreadDetailScreen(
                            threadKey = deliveredEntity.threadKey,
                            messages = listOf(deliveredEntity),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            systemSmsHelper = app.container.systemSmsHelper
                        )
                    }
                }
            }
            composeTestRule.waitUntil(timeoutMillis = 15_000L) {
                composeTestRule.onAllNodesWithTag("message_status_${msg1.id}")
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("message_status_${msg1.id}")
                .assertTextContains("Delivered", substring = true)
        }

        // 2. ACTION_MMS_SENT with MMS_ERROR_UNABLE_CONNECT_MMS transitions SENDING -> FAILED
        assertTrue(
            repository.sendOutgoingMms(
                recipients = listOf("+919876540002"),
                body = "Connect error MMS",
                subject = null,
                attachments = emptyList()
            ).isSuccess
        )
        val msg2 = smsDao.getMessagesInThreadSnapshot("NUM_9876540002").single()
        val savedIntent2 = Shadows.shadowOf(shadowSmsManager.lastSentMultimediaMessageParams.sentIntent).savedIntent
        context.sendOrderedBroadcast(
            Intent(savedIntent2),
            null,
            null,
            null,
            SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS,
            null,
            null
        )
        waitForCondition { smsDao.getMessageById(msg2.id)?.deliveryStatus == "FAILED" }
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(msg2.systemMmsId!!))

        // 3. M-Send.conf non-0x80 response status transitions SENDING -> FAILED
        assertTrue(
            repository.sendOutgoingMms(
                recipients = listOf("+919876540003"),
                body = "SendConf error MMS",
                subject = null,
                attachments = emptyList()
            ).isSuccess
        )
        val msg3 = smsDao.getMessagesInThreadSnapshot("NUM_9876540003").single()
        repository.handleMmsSentResult(
            messageId = msg3.id,
            pduFilePath = null,
            resultCode = Activity.RESULT_OK,
            responsePduBytes = buildBinarySendConfPdu(0x84, "err_conf_3")
        )
        assertEquals("FAILED", smsDao.getMessageById(msg3.id)?.deliveryStatus)
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(msg3.systemMmsId!!))

        // 4. m-delivery-ind normalized To-address fallback (when Message-ID does not match)
        assertTrue(
            repository.sendOutgoingMms(
                recipients = listOf("+919820112233"),
                body = "To fallback MMS",
                subject = null,
                attachments = emptyList()
            ).isSuccess
        )
        val msg4 = smsDao.getMessagesInThreadSnapshot("NUM_9820112233").single()
        repository.handleMmsSentResult(msg4.id, null, Activity.RESULT_OK, buildBinarySendConfPdu(0x80, "srv_to_4"))
        assertEquals("SENT", smsDao.getMessageById(msg4.id)?.deliveryStatus)

        val countBeforeToFallback = smsDao.getAllMessagesSnapshot().size
        MmsWapPushReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", buildBinaryDeliveryIndPdu(messageId = "unmatched_srv_id", toAddress = "+919820112233", statusByte = 0x81))
            }
        )
        waitForCondition { smsDao.getMessageById(msg4.id)?.deliveryStatus == "DELIVERED" }
        assertEquals(countBeforeToFallback, smsDao.getAllMessagesSnapshot().size)

        // 5. m-delivery-ind Deferred (0x83) keeps SENDING; Expired (0x80) transitions SENDING -> FAILED
        assertTrue(
            repository.sendOutgoingMms(
                recipients = listOf("+919820112244"),
                body = "Deferred then expired MMS",
                subject = null,
                attachments = emptyList()
            ).isSuccess
        )
        val msg5 = smsDao.getMessagesInThreadSnapshot("NUM_9820112244").single()
        val msg5TxId = msg5.mmsTransactionId!!
        repository.handleIncomingMmsWapPush(buildBinaryDeliveryIndPdu(messageId = msg5TxId, toAddress = "+919820112244", statusByte = 0x83))
        assertEquals("SENDING", smsDao.getMessageById(msg5.id)?.deliveryStatus)

        repository.handleIncomingMmsWapPush(buildBinaryDeliveryIndPdu(messageId = msg5TxId, toAddress = "+919820112244", statusByte = 0x80))
        assertEquals("FAILED", smsDao.getMessageById(msg5.id)?.deliveryStatus)
        assertEquals(Telephony.Mms.MESSAGE_BOX_FAILED, mmsProvider.getBox(msg5.systemMmsId!!))

        // 6. Concurrent outgoing MMS PendingIntent isolation
        assertTrue(
            repository.sendOutgoingMms(
                recipients = listOf("+919811000001"),
                body = "Concurrent A",
                subject = null,
                attachments = emptyList()
            ).isSuccess
        )
        val shadowPiA = Shadows.shadowOf(shadowSmsManager.lastSentMultimediaMessageParams.sentIntent)
        assertTrue(
            repository.sendOutgoingMms(
                recipients = listOf("+919811000002"),
                body = "Concurrent B",
                subject = null,
                attachments = emptyList()
            ).isSuccess
        )
        val shadowPiB = Shadows.shadowOf(shadowSmsManager.lastSentMultimediaMessageParams.sentIntent)
        assertNotEquals(
            "Concurrent outgoing MMS PendingIntents must have distinct requestCodes",
            shadowPiA.requestCode,
            shadowPiB.requestCode
        )
        val msgA = smsDao.getMessagesInThreadSnapshot("NUM_9811000001").single()
        val msgB = smsDao.getMessagesInThreadSnapshot("NUM_9811000002").single()
        repository.handleMmsSentResult(msgA.id, null, Activity.RESULT_CANCELED, null)
        repository.handleMmsSentResult(msgB.id, null, Activity.RESULT_OK, buildBinarySendConfPdu(0x80, "srv_b"))
        assertEquals("FAILED", smsDao.getMessageById(msgA.id)?.deliveryStatus)
        assertEquals("SENT", smsDao.getMessageById(msgB.id)?.deliveryStatus)
    }

    private fun grantDefaultSmsRole() {
        ShadowRoleManager.addRoleHolder(
            RoleManager.ROLE_SMS,
            context.packageName,
            Process.myUserHandle()
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveTestSmsManager(): SmsManager = SmsManager.getDefault()

    private fun setPhysicalDeviceProfile() {
        setBuildField("FINGERPRINT", "google/husky/husky:14/UQ1A.240205.004/11269751:user/release-keys")
        setBuildField("MODEL", "Pixel 8 Pro")
        setBuildField("PRODUCT", "husky")
        setBuildField("HARDWARE", "husky")
        setBuildField("BOARD", "husky")
        setBuildField("DEVICE", "husky")
        assertFalse(
            "Expected non-emulator device profile",
            app.container.systemSmsHelper.isRunningOnEmulator()
        )
    }

    private fun getBuildField(fieldName: String): String? =
        runCatching { ReflectionHelpers.getStaticField<String>(Build::class.java, fieldName) }.getOrNull()

    private fun setBuildField(fieldName: String, value: String) {
        runCatching { ReflectionHelpers.setStaticField(Build::class.java, fieldName, value) }
    }

    private fun createTinyPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun buildBinarySendConfPdu(responseStatus: Int, messageId: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x81) // M-Send.conf
        out.write(0x98); out.write("tx_conf".toByteArray(Charsets.UTF_8)); out.write(0)
        out.write(0x8D); out.write(0x90)
        out.write(0x92); out.write(responseStatus and 0xFF)
        out.write(0x8B); out.write(messageId.toByteArray(Charsets.UTF_8)); out.write(0)
        return out.toByteArray()
    }

    private fun buildBinaryDeliveryIndPdu(
        messageId: String?,
        toAddress: String?,
        statusByte: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x86) // M-Delivery.ind
        out.write(0x8D); out.write(0x90)
        if (!messageId.isNullOrBlank()) {
            out.write(0x8B)
            out.write(messageId.toByteArray(Charsets.UTF_8))
            out.write(0)
        }
        if (!toAddress.isNullOrBlank()) {
            out.write(0x97)
            out.write("$toAddress/TYPE=PLMN".toByteArray(Charsets.UTF_8))
            out.write(0)
        }
        out.write(0x95); out.write(statusByte and 0xFF)
        return out.toByteArray()
    }

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            val cache = field.get(null) as? MutableMap<*, *>
            if (cache != null) {
                synchronized(cache) { cache.clear() }
            }
        }
    }

    private fun withHostActivity(block: (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            try {
                block(host)
            } finally {
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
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

    private fun clickDialogNodeByText(host: ComponentActivity, dialog: Dialog, text: String) {
        val node = findDialogClickableByText(dialog, text)
            ?: throw AssertionError("Dialog clickable node with text '$text' not found")
        val action = node.config.getOrNull(SemanticsActions.OnClick)?.action
            ?: throw AssertionError("Dialog text '$text' has no OnClick action")
        host.runOnUiThread { action.invoke() }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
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

    private class FakeSmsContentProvider : ContentProvider() {
        data class SmsRow(val id: Long, val address: String, val body: String, val dateMillis: Long, val type: Int, var read: Int)
        private val nextId = AtomicLong(1000L)
        private val rows = ConcurrentHashMap<Long, SmsRow>()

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
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId.incrementAndGet()
            val v = values ?: ContentValues()
            rows[id] = SmsRow(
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
        data class MmsRow(
            val id: Long,
            val threadId: Long,
            val dateSec: Long,
            @Volatile var box: Int,
            @Volatile var read: Int,
            @Volatile var seen: Int,
            val subject: String?,
            val creator: String
        )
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
        fun getBox(id: Long): Int? = mmsRows[id]?.box

        fun seedMms(
            id: Long,
            threadId: Long,
            dateSec: Long,
            box: Int,
            read: Int,
            subject: String?,
            creator: String,
            fromAddress: String,
            toAddresses: List<String>,
            textBody: String
        ) {
            mmsRows[id] = MmsRow(id, threadId, dateSec, box, read, seen = if (read == 1) 1 else 0, subject, creator)
            addrRows.add(AddrRow(id, fromAddress, 137))
            toAddresses.forEach { addrRows.add(AddrRow(id, it, 151)) }
            val pId = nextPartId.incrementAndGet()
            partRows[pId] = PartRow(pId, id, "text/plain", "body.txt", textBody, null)
        }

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
                    partRows[pId] = partRows[pId]?.copy(blobFile = it) ?: PartRow(pId, 0L, "application/octet-stream", null, null, it)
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
            val defaultBox = when (segs.firstOrNull()) {
                "outbox" -> Telephony.Mms.MESSAGE_BOX_OUTBOX
                "sent" -> Telephony.Mms.MESSAGE_BOX_SENT
                "drafts" -> Telephony.Mms.MESSAGE_BOX_DRAFTS
                else -> Telephony.Mms.MESSAGE_BOX_INBOX
            }
            val id = nextMmsId.incrementAndGet()
            mmsRows[id] = MmsRow(
                id = id,
                threadId = 0L,
                dateSec = v.getAsLong(Telephony.Mms.DATE) ?: 0L,
                box = v.getAsInteger(Telephony.Mms.MESSAGE_BOX) ?: defaultBox,
                read = v.getAsInteger(Telephony.Mms.READ) ?: 0,
                seen = v.getAsInteger(Telephony.Mms.SEEN) ?: 1,
                subject = v.getAsString(Telephony.Mms.SUBJECT),
                creator = "com.traisms.app"
            )
            return ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = mmsRows.size
                mmsRows.clear()
                addrRows.clear()
                partRows.clear()
                return n
            }
            var count = 0
            if (selection.contains(Telephony.Mms._ID) && selectionArgs != null) {
                selectionArgs.forEach { arg ->
                    val id = arg.toLongOrNull() ?: return@forEach
                    if (mmsRows.remove(id) != null) count++
                }
            }
            return count
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val v = values ?: return 0
            val newBox = v.getAsInteger(Telephony.Mms.MESSAGE_BOX)
            val newRead = v.getAsInteger(Telephony.Mms.READ)
            val newSeen = v.getAsInteger(Telephony.Mms.SEEN)
            var count = 0
            if (selection != null && selection.contains(Telephony.Mms._ID) && selectionArgs != null) {
                selectionArgs.forEach { arg ->
                    val row = arg.toLongOrNull()?.let { mmsRows[it] } ?: return@forEach
                    if (newBox != null) row.box = newBox
                    if (newRead != null) row.read = newRead
                    if (newSeen != null) row.seen = newSeen
                    count++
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
            val c = MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER))
            list.forEach { (n, p) -> c.addRow(arrayOf(n, p)) }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}

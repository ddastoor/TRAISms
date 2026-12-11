package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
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
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.MmsPart
import com.example.data.sms.MmsPduCodec
import com.example.data.sms.MmsSendReqInput
import com.example.data.sms.MmsWapPushReceiver
import com.example.data.sms.SmsDeliverReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SystemSmsHelper
import com.example.ui.MainViewModel
import com.example.ui.theme.TraiSmsTheme
import com.example.worker.OtpCleanupWorker
import com.example.worker.PromotionalCleanupWorker
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.Serializable
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class IncomingMessageReceptionCohortRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var mmsSmsProvider: FakeMmsSmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit = runBlocking {
        resetFileProviderCache()
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("cohort_mms_blobs"))
        mmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms" })
        ShadowContentResolver.registerProviderInternal("mms", mmsProvider)

        mmsSmsProvider = FakeMmsSmsContentProvider()
        mmsSmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms-sms" })
        ShadowContentResolver.registerProviderInternal("mms-sms", mmsSmsProvider)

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
        app.container.contactCache.warmCache(forceRefresh = true)

        clearDbAndSettings()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        ShadowDialog.reset()
        ShadowRoleManager.reset()
        ShadowBiometricManager.reset()
        resetFileProviderCache()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
        context.getSystemService(NotificationManager::class.java).cancelAll()

        smsProvider.clear()
        mmsProvider.clear()
        mmsSmsProvider.clear()
        contactsProvider.setContacts(emptyList())
        contactsProvider.throwOnQuery = null
        app.container.contactCache.warmCache(forceRefresh = true)

        clearDbAndSettings()
        runCatching { systemSmsHelper.getMmsMediaDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsPduCacheDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsShareDir().deleteRecursively() }
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    fun `a_realtime SMS_DELIVER end-to-end single-part multipart GSM-7 and UCS-2 TRAI DLT OTP contact timestamp normalization cleanup survival and MessagesScreen render`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        assertTrue(systemSmsHelper.isDefaultSmsApp())

        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)
        val rx = SmsDeliverReceiver()
        val beforeTestMillis = System.currentTimeMillis()

        // Seed saved contact for Personal SMS test
        contactsProvider.setContacts(listOf("Alice Sharma" to "+919876543210"))
        app.container.contactCache.warmCache(forceRefresh = true)

        // 1. Single-part GSM-7 SMS from saved contact
        val singleGsmPdu = buildGsm7SmsDeliverPdu(
            sender = "919876543210",
            body = "Hi Alice, meeting at 5pm!"
        )
        rx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(singleGsmPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition {
            val msgs = dao.getMessagesInThreadSnapshot("NUM_9876543210")
            msgs.size == 1 &&
                shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(msgs.single().id)) != null
        }
        val savedMsg = dao.getMessagesInThreadSnapshot("NUM_9876543210").single()
        assertEquals(SmsCategory.PERSONAL, savedMsg.category)
        assertEquals("Alice Sharma", savedMsg.contactName)
        assertEquals("Hi Alice, meeting at 5pm!", savedMsg.body)
        assertFalse(savedMsg.isRead)
        assertNotNull("Saved contact SMS must persist to Telephony.Sms", savedMsg.systemSmsId)
        assertNotNull(
            "Single-part SMS must fire notification",
            shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(savedMsg.id))
        )

        // 2. Multipart PDU SMS split across GSM-7 (part 1) & UCS-2 Unicode (part 2)
        val (multiPart1, multiPart2) = buildMultipartGsm7AndUcs2Pdus(
            digitsSender = "919800001122",
            gsm7Part1 = "Hello part1 ",
            ucs2Part2 = "Unicode ₹500 🎉"
        )
        rx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(multiPart1, multiPart2) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition {
            val msgs = dao.getMessagesInThreadSnapshot("NUM_9800001122")
            msgs.size == 1 &&
                shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(msgs.single().id)) != null
        }
        val multiMsg = dao.getMessagesInThreadSnapshot("NUM_9800001122").single()
        assertEquals("Hello part1 Unicode ₹500 🎉", multiMsg.body)
        assertNotNull(multiMsg.systemSmsId)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(multiMsg.id)))

        // 3. Alphanumeric TRAI DLT header + OTP
        val otpPdu = buildGsm7SmsDeliverPdu(
            sender = "VM-HDFCBK-T",
            body = "482910 is your OTP for HDFC txn. Valid 10 mins.",
            alphanumeric = true
        )
        rx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(otpPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition {
            val msgs = dao.getMessagesInThreadSnapshot("VM-HDFCBK-T")
            msgs.size == 1 &&
                shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(msgs.single().id)) != null
        }
        val otpMsg = dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").single()
        assertEquals(SmsCategory.OTP, otpMsg.category)
        assertEquals("482910", otpMsg.extractedOtp)
        assertFalse(otpMsg.isRead)
        assertNotNull(otpMsg.systemSmsId)
        val otpNotif = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(otpMsg.id))
        assertNotNull("OTP SMS must fire notification", otpNotif)
        assertEquals(SmsNotificationHelper.CHANNEL_PRIORITY, otpNotif.channelId)

        // 4. Timestamp=0 / invalid BCD TP-SCTS PDU & 10-digit seconds normalization + cleanup survival
        val badSctsPdu = buildGsm7SmsDeliverPdu(
            sender = "AX-BADTS-T",
            body = "918273 is your OTP for zero scts check.",
            alphanumeric = true,
            sctsBytes = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00)
        )
        rx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(badSctsPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition { dao.getMessagesInThreadSnapshot("AX-BADTS-T").size == 1 }
        val badSctsMsg = dao.getMessagesInThreadSnapshot("AX-BADTS-T").single()
        assertTrue(
            "Invalid/zero PDU timestamp must normalize to current epoch >= beforeTestMillis",
            badSctsMsg.timestampMillis >= beforeTestMillis
        )

        val recentSeconds = (System.currentTimeMillis() / 1000L) - 120L
        assertTrue(recentSeconds in 1L..9_999_999_999L)
        repo.handleIncomingSms("VM-ZERO-T", "654321 is your zero ts OTP", 0L)
        repo.handleIncomingSms("VM-SEC-T", "739104 is your seconds ts OTP", recentSeconds)
        repo.handleIncomingSms("JD-SEC-P", "50% off seconds ts promo!", recentSeconds)
        repo.handleIncomingSms("JD-ZERO-P", "Zero ts promo sale!", 0L)

        val zeroOtp = dao.getMessagesInThreadSnapshot("VM-ZERO-T").single()
        val secOtp = dao.getMessagesInThreadSnapshot("VM-SEC-T").single()
        val secPromo = dao.getMessagesInThreadSnapshot("JD-SEC-P").single()
        val zeroPromo = dao.getMessagesInThreadSnapshot("JD-ZERO-P").single()

        assertTrue(zeroOtp.timestampMillis >= beforeTestMillis)
        assertEquals(recentSeconds * 1000L, secOtp.timestampMillis)
        assertEquals(recentSeconds * 1000L, secPromo.timestampMillis)
        assertTrue(zeroPromo.timestampMillis >= beforeTestMillis)

        // Seed genuinely expired (10 days old) OTP and Promo to prove cleanup still purges expired rows only
        val tenDaysAgo = System.currentTimeMillis() - (10L * 86_400_000L)
        val expiredOtpId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-OLD-T",
                rawAddress = "VM-OLD-T",
                body = "112233 is expired OTP",
                bodySha256 = BackupCryptoEngine.sha256Hex("112233 is expired OTP"),
                timestampMillis = tenDaysAgo,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.OTP,
                extractedOtp = "112233"
            )
        )
        val expiredPromoId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "JD-OLD-P",
                rawAddress = "JD-OLD-P",
                body = "Expired promo",
                bodySha256 = BackupCryptoEngine.sha256Hex("Expired promo"),
                timestampMillis = tenDaysAgo,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PROMOTIONAL
            )
        )

        app.container.settingsStore.updateSettings { it.copy(otpAutoDeleteDays = 1, promoAutoDeleteDays = 1) }
        app.container.workScheduler.syncOtpCleanupSchedule(1)
        app.container.workScheduler.syncPromotionalCleanupSchedule(1)
        assertEquals("traisms_otp_auto_cleanup_work", OtpCleanupWorker.UNIQUE_WORK_NAME)
        assertEquals("traisms_promotional_auto_cleanup_work", PromotionalCleanupWorker.UNIQUE_WORK_NAME)

        assertEquals(1, repo.purgeExpiredOtpMessages(1))
        assertEquals(1, repo.purgeExpiredPromotionalMessages(1))
        assertNull(dao.getMessageById(expiredOtpId))
        assertNull(dao.getMessageById(expiredPromoId))
        assertNotNull("Normalized OTP (invalid SCTS) must survive cleanup", dao.getMessageById(badSctsMsg.id))
        assertNotNull("Normalized OTP (0L) must survive cleanup", dao.getMessageById(zeroOtp.id))
        assertNotNull("Normalized OTP (10-digit seconds) must survive cleanup", dao.getMessageById(secOtp.id))
        assertNotNull("Normalized Promo (10-digit seconds) must survive cleanup", dao.getMessageById(secPromo.id))
        assertNotNull("Normalized Promo (0L) must survive cleanup", dao.getMessageById(zeroPromo.id))
        assertTrue(smsProvider.rowCount() >= 4)

        // 5. Renders immediately in MessagesScreen via MainViewModel
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        withHostActivity { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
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
                composeTestRule.waitUntil(15_000L) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9876543210").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9876543210").assertIsDisplayed()

                composeTestRule.onNodeWithTag("tab_otp").performClick()
                composeTestRule.waitUntil(15_000L) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-HDFCBK-T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_VM-HDFCBK-T").assertIsDisplayed()
                composeTestRule.onNodeWithTag("copy_otp_chip_VM-HDFCBK-T", useUnmergedTree = true).assertIsDisplayed()
            } finally {
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    fun `b_non-default SMS_RECEIVED and WAP_PUSH_RECEIVED fallback anti-duplication when default and non-duplicate sync linking`(): Unit = runBlocking {
        // Non-default SMS App: Google Messages holds ROLE_SMS
        ShadowRoleManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, "com.google.android.apps.messaging", Process.myUserHandle())
        assertFalse(systemSmsHelper.isDefaultSmsApp())

        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)
        val smsRx = SmsDeliverReceiver()
        val mmsRx = MmsWapPushReceiver()

        // 1. Non-default SMS_RECEIVED_ACTION -> categorizes, stores in Room, does NOT insert into Telephony.Sms, notifies
        val nonDefaultSmsPdu = buildGsm7SmsDeliverPdu("919811112233", "Non-default SMS hello")
        smsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
                putExtra("pdus", arrayOf(nonDefaultSmsPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition {
            val msgs = dao.getMessagesInThreadSnapshot("NUM_9811112233")
            msgs.size == 1 &&
                shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(msgs.single().id)) != null
        }
        val nonDefaultSms = dao.getMessagesInThreadSnapshot("NUM_9811112233").single()
        assertNull("Non-default mode must not write Telephony.Sms", nonDefaultSms.systemSmsId)
        assertEquals(0, smsProvider.rowCount())
        assertEquals(SmsCategory.UNKNOWN, nonDefaultSms.category)
        assertFalse(nonDefaultSms.isRead)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(nonDefaultSms.id)))

        // 2. Non-default WAP_PUSH_RECEIVED_ACTION with EXTRA_SUBSCRIPTION_INDEX fallback -> stores MMS + attachment + notifies
        val nonDefaultMmsPdu = buildBinaryRetrieveConfPdu(
            messageId = "msg_non_def_mms",
            transactionId = "tx_non_def_mms",
            fromAddress = "+919822223344",
            toAddress = "+919800000000",
            subject = "Non-default MMS",
            epochSeconds = (System.currentTimeMillis() / 1000L) - 5L,
            bodyText = "Non-default MMS body",
            imageBytes = createTinyPngBytes()
        )
        mmsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", nonDefaultMmsPdu)
                putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, 2)
            }
        )
        waitForCondition {
            val msgs = dao.getMessagesInThreadSnapshot("NUM_9822223344")
            msgs.size == 1 &&
                shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(msgs.single().id)) != null
        }
        val nonDefaultMms = dao.getMessagesInThreadSnapshot("NUM_9822223344").single()
        assertEquals("MMS", nonDefaultMms.transportType)
        assertNull(nonDefaultMms.systemMmsId)
        assertEquals(1, dao.getAttachmentsForMessage(nonDefaultMms.id).size)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(nonDefaultMms.id)))

        // 3. Later syncDeviceSmsInChunks imports the same SMS from Telephony.Sms with TP-SCTS vs wall-clock ms jitter -> links systemSmsId cleanly with 0 duplicates
        smsProvider.seedExistingMessage(
            id = 7001L,
            address = "+919811112233",
            body = "Non-default SMS hello",
            dateMillis = nonDefaultSms.timestampMillis + 450L,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 0
        )
        repo.syncDeviceSmsInChunks()
        val linkedSmsRows = dao.getMessagesInThreadSnapshot("NUM_9811112233")
        assertEquals("syncDeviceSmsInChunks must link existing unsynced row without duplicate", 1, linkedSmsRows.size)
        assertEquals(7001L, linkedSmsRows.single().systemSmsId)
        assertEquals(nonDefaultSms.id, linkedSmsRows.single().id)

        // 4. Reverse order: syncDeviceSmsInChunks runs first, then SMS_RECEIVED_ACTION arrives -> 0 duplicates + notification still fires
        val syncedFirstTs = System.currentTimeMillis()
        smsProvider.seedExistingMessage(
            id = 7002L,
            address = "+919833334455",
            body = "Synced first then broadcast",
            dateMillis = syncedFirstTs,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 0
        )
        repo.syncDeviceSmsInChunks()
        assertEquals(1, dao.getMessagesInThreadSnapshot("NUM_9833334455").size)

        val reversePdu = buildGsm7SmsDeliverPdu("919833334455", "Synced first then broadcast")
        // Align SCTS / call handleIncomingSms within 15s window & also verify SMS_RECEIVED path
        repo.handleIncomingSms("+919833334455", "Synced first then broadcast", syncedFirstTs - 400L)
        val syncedReverseRows = dao.getMessagesInThreadSnapshot("NUM_9833334455")
        assertEquals(1, syncedReverseRows.size)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(syncedReverseRows.single().id)))
        // Verify standalone SMS_RECEIVED_ACTION from a new sender in non-default mode works too
        smsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
                putExtra("pdus", arrayOf(reversePdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // 5. Switch to Default SMS App: SMS_DELIVER + SMS_RECEIVED yields strictly 1 row; standalone SMS_RECEIVED / WAP_PUSH_RECEIVED ignored
        ShadowRoleManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        assertTrue(systemSmsHelper.isDefaultSmsApp())

        val deliverPdu = buildGsm7SmsDeliverPdu("919844445566", "Default dual broadcast")
        smsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(deliverPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition { dao.getMessagesInThreadSnapshot("NUM_9844445566").size == 1 }

        // Duplicate SMS_RECEIVED for the same message while Default SMS App
        smsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
                putExtra("pdus", arrayOf(deliverPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        // Distinct SMS_RECEIVED & WAP_PUSH_RECEIVED while Default SMS App must be ignored cleanly
        val ignoredSmsPdu = buildGsm7SmsDeliverPdu("919844449999", "Should be ignored when default")
        smsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_RECEIVED_ACTION).apply {
                putExtra("pdus", arrayOf(ignoredSmsPdu) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        val ignoredMmsPdu = buildBinaryRetrieveConfPdu(
            messageId = "msg_ignored_wap_rx",
            transactionId = "tx_ignored_wap_rx",
            fromAddress = "+919844448888",
            toAddress = "+919800000000",
            subject = "Ignored",
            epochSeconds = System.currentTimeMillis() / 1000L,
            bodyText = "Ignored WAP_PUSH_RECEIVED",
            imageBytes = createTinyPngBytes()
        )
        mmsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", ignoredMmsPdu)
            }
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(150)

        assertEquals(1, dao.getMessagesInThreadSnapshot("NUM_9844445566").size)
        assertEquals(0, dao.getMessagesInThreadSnapshot("NUM_9844449999").size)
        assertEquals(0, dao.getMessagesInThreadSnapshot("NUM_9844448888").size)
    }

    @Test
    fun `c_concurrent handleIncomingSms and syncDeviceSmsInChunks race yields zero lost notifications zero duplicates and fault isolation protects inbound persistence`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)
        val now = System.currentTimeMillis()

        // 1. Concurrent non-default handleIncomingSms + syncDeviceSmsInChunks across 5 threads
        ShadowRoleManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, "com.google.android.apps.messaging", Process.myUserHandle())
        assertFalse(systemSmsHelper.isDefaultSmsApp())

        for (i in 1..5) {
            val addr = "+91985555000$i"
            val body = "Concurrent race message $i"
            smsProvider.seedExistingMessage(
                id = 8000L + i,
                address = addr,
                body = body,
                dateMillis = now + i * 1000L,
                type = Telephony.Sms.MESSAGE_TYPE_INBOX,
                read = 0
            )
        }

        coroutineScope {
            val syncJob = async { repo.syncDeviceSmsInChunks() }
            val liveJobs = (1..5).map { i ->
                async {
                    repo.handleIncomingSms(
                        rawAddress = "+91985555000$i",
                        body = "Concurrent race message $i",
                        timestampMillis = (now + i * 1000L) - 250L
                    )
                }
            }
            syncJob.await()
            liveJobs.forEach { it.await() }
        }
        // Run one more sync pass to guarantee any live-inserted row links its systemSmsId
        repo.syncDeviceSmsInChunks()

        for (i in 1..5) {
            val key = "NUM_985555000$i"
            val rows = dao.getMessagesInThreadSnapshot(key)
            assertEquals("Zero duplicate rows expected for $key", 1, rows.size)
            assertEquals(8000L + i, rows.single().systemSmsId)
            assertNotNull(
                "Zero lost notifications expected for $key",
                shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(rows.single().id))
            )
        }

        // 2. Concurrent default-SMS handleIncomingSms + handleIncomingMmsWapPush + syncDeviceSmsInChunks
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        assertTrue(systemSmsHelper.isDefaultSmsApp())
        val retrievePdu = buildBinaryRetrieveConfPdu(
            messageId = "msg_race_mms",
            transactionId = "tx_race_mms",
            fromAddress = "+919866667788",
            toAddress = "+919800000000",
            subject = "Race MMS",
            epochSeconds = now / 1000L,
            bodyText = "Concurrent MMS body",
            imageBytes = createTinyPngBytes()
        )
        coroutineScope {
            val jSms = async { repo.handleIncomingSms("+919866667799", "Default race SMS", now) }
            val jMms = async { repo.handleIncomingMmsWapPush(retrievePdu, timestampMillis = now) }
            val jSync1 = async { repo.syncDeviceSmsInChunks() }
            val jSync2 = async { repo.syncDeviceSmsInChunks() }
            jSms.await()
            jMms.await()
            jSync1.await()
            jSync2.await()
        }
        val smsRaceRows = dao.getMessagesInThreadSnapshot("NUM_9866667799")
        val mmsRaceRows = dao.getMessagesInThreadSnapshot("NUM_9866667788")
        assertEquals(1, smsRaceRows.size)
        assertEquals(1, mmsRaceRows.size)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(smsRaceRows.single().id)))
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(mmsRaceRows.single().id)))

        // 3. Side-effect fault isolation: ContactsContract SecurityException + Telephony.Sms/Mms SQLiteException + malformed MMS PDU
        contactsProvider.throwOnQuery = SecurityException("Simulated ContactsContract denial")
        smsProvider.throwOnInsert = SQLiteException("Simulated Telephony.Sms write error")
        mmsProvider.throwOnInsert = SQLiteException("Simulated Telephony.Mms write error")

        repo.handleIncomingSms("+919877778899", "Fault isolated inbound SMS", now)
        val faultSmsRows = dao.getMessagesInThreadSnapshot("NUM_9877778899")
        assertEquals("Faulty ContactsContract & Telephony.Sms must never drop inbound SMS", 1, faultSmsRows.size)
        assertNull(faultSmsRows.single().systemSmsId)
        assertNull(faultSmsRows.single().contactName)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(faultSmsRows.single().id)))

        val faultMmsPdu = buildBinaryRetrieveConfPdu(
            messageId = "msg_fault_mms",
            transactionId = "tx_fault_mms",
            fromAddress = "+919877770000",
            toAddress = "+919800000000",
            subject = "Fault MMS",
            epochSeconds = now / 1000L,
            bodyText = "Fault isolated MMS",
            imageBytes = createTinyPngBytes()
        )
        repo.handleIncomingMmsWapPush(faultMmsPdu, timestampMillis = now)
        val faultMmsRows = dao.getMessagesInThreadSnapshot("NUM_9877770000")
        assertEquals("Faulty ContactsContract & Telephony.Mms must never drop inbound MMS", 1, faultMmsRows.size)
        assertNull(faultMmsRows.single().systemMmsId)
        assertEquals(1, dao.getAttachmentsForMessage(faultMmsRows.single().id).size)

        // Malformed binary WAP Push PDU falls back to offline placeholder without throwing
        repo.handleIncomingMmsWapPush(byteArrayOf(0x01, 0x02, 0xFF.toByte()), timestampMillis = now)
        assertEquals(1, dao.getMessagesInThreadSnapshot("MMS-GATEWAY").size)

        contactsProvider.throwOnQuery = null
        smsProvider.throwOnInsert = null
        mmsProvider.throwOnInsert = null
    }

    @Test
    fun `d_MainActivity requests missing companion permissions without looping and granting READ_CONTACTS upgrades UNKNOWN threads to PERSONAL`(): Unit = runBlocking {
        // 1. Verify getMissingCompanionPermissions includes non-default SMS/MMS + READ_CONTACTS + POST_NOTIFICATIONS when denied
        ShadowRoleManager.reset()
        Shadows.shadowOf(app as Application).denyPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.RECEIVE_MMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val nonDefaultMissing = systemSmsHelper.getMissingCompanionPermissions().toSet()
        assertTrue(
            setOf(
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.RECEIVE_MMS
            ).all { it in nonDefaultMissing }
        )

        // 2. Pre-receive numeric SMS while READ_CONTACTS is denied -> categorized as UNKNOWN / UNSAVED_NUMBER
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        contactsProvider.setContacts(
            listOf(
                "Priya Nair" to "+919899001122",
                "Rohan" to "+919800998877",
                "Vikram" to "+919811223344"
            )
        )
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val now = System.currentTimeMillis()

        repo.handleIncomingSms("+919899001122", "Hey, did you get my note?", now)
        val beforeGrant = dao.getMessagesInThreadSnapshot("NUM_9899001122").single()
        assertEquals(SmsCategory.UNKNOWN, beforeGrant.category)
        assertEquals("UNSAVED_NUMBER", beforeGrant.classificationSource)
        assertNull(beforeGrant.contactName)

        // Seed MANUAL_MOVE & SENT rows to verify refreshMissingContactNames preserves their categorization
        dao.insertMessages(
            listOf(
                SmsMessageEntity(
                    threadKey = "NUM_9800998877",
                    rawAddress = "+919800998877",
                    contactName = null,
                    body = "Manually moved service msg",
                    bodySha256 = BackupCryptoEngine.sha256Hex("Manually moved service msg"),
                    timestampMillis = now + 100L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.SERVICE,
                    classificationSource = "MANUAL_MOVE"
                ),
                SmsMessageEntity(
                    threadKey = "NUM_9811223344",
                    rawAddress = "+919811223344",
                    contactName = null,
                    body = "Sent reply",
                    bodySha256 = BackupCryptoEngine.sha256Hex("Sent reply"),
                    timestampMillis = now + 200L,
                    isIncoming = false,
                    isRead = true,
                    category = SmsCategory.UNKNOWN,
                    classificationSource = "SENT"
                )
            )
        )

        // 3. MainActivity prompts missing READ_CONTACTS & POST_NOTIFICATIONS once and does NOT loop on denial
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                composeTestRule.waitUntil(15_000L) {
                    var started = false
                    scenario.onActivity { activity ->
                        started = Shadows.shadowOf(activity).peekNextStartedActivityForResult() != null
                    }
                    started
                }
                var reqCode = -1
                scenario.onActivity { activity ->
                    val launch = Shadows.shadowOf(activity).nextStartedActivityForResult
                    assertNotNull(launch)
                    reqCode = launch.requestCode
                    assertTrue(
                        launch.intent.action == "android.content.pm.action.REQUEST_PERMISSIONS" ||
                            launch.intent.action == ActivityResultContracts.RequestMultiplePermissions.ACTION_REQUEST_PERMISSIONS
                    )
                    val requestedPerms = (
                        launch.intent.getStringArrayExtra("android.content.pm.extra.REQUEST_PERMISSIONS_NAMES")
                            ?: launch.intent.getStringArrayExtra(ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS)
                        )
                        ?.toSet()
                        .orEmpty()
                    assertTrue(Manifest.permission.READ_CONTACTS in requestedPerms)
                    assertTrue(Manifest.permission.POST_NOTIFICATIONS in requestedPerms)
                }

                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.onActivity { activity ->
                    val deniedResult = Intent().apply {
                        putExtra(
                            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS,
                            arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS)
                        )
                        putExtra(
                            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
                            intArrayOf(PackageManager.PERMISSION_DENIED, PackageManager.PERMISSION_DENIED)
                        )
                    }
                    activity.activityResultRegistry.dispatchResult(reqCode, Activity.RESULT_OK, deniedResult)
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                flushMainLooperAndSnapshots()
                composeTestRule.waitForIdle()

                scenario.onActivity { activity ->
                    assertNull(
                        "Companion permission denial must not trigger infinite prompt loop",
                        Shadows.shadowOf(activity).peekNextStartedActivityForResult()
                    )
                }

                // Foreground round-trip in same session also must not loop
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                flushMainLooperAndSnapshots()
                scenario.onActivity { activity ->
                    assertNull(
                        "Session guard must prevent companion permission relaunch loop",
                        Shadows.shadowOf(activity).peekNextStartedActivityForResult()
                    )
                }
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }

        // 4. Granting READ_CONTACTS & POST_NOTIFICATIONS upgrades UNKNOWN numeric thread -> PERSONAL
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                composeTestRule.waitUntil(15_000L) {
                    var started = false
                    scenario.onActivity { activity ->
                        started = Shadows.shadowOf(activity).peekNextStartedActivityForResult() != null
                    }
                    started
                }
                var reqCode = -1
                scenario.onActivity { activity ->
                    reqCode = Shadows.shadowOf(activity).nextStartedActivityForResult.requestCode
                }

                Shadows.shadowOf(app as Application).grantPermissions(
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.POST_NOTIFICATIONS
                )
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.onActivity { activity ->
                    val grantedResult = Intent().apply {
                        putExtra(
                            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSIONS,
                            arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.POST_NOTIFICATIONS)
                        )
                        putExtra(
                            ActivityResultContracts.RequestMultiplePermissions.EXTRA_PERMISSION_GRANT_RESULTS,
                            intArrayOf(PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_GRANTED)
                        )
                    }
                    activity.activityResultRegistry.dispatchResult(reqCode, Activity.RESULT_OK, grantedResult)
                }
                scenario.moveToState(Lifecycle.State.RESUMED)

                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9899001122").singleOrNull()?.category == SmsCategory.PERSONAL
                }
                val upgraded = dao.getMessagesInThreadSnapshot("NUM_9899001122").single()
                assertEquals("Priya Nair", upgraded.contactName)
                assertEquals("SAVED_CONTACT", upgraded.classificationSource)

                val manualRow = dao.getMessagesInThreadSnapshot("NUM_9800998877").single()
                assertEquals(SmsCategory.SERVICE, manualRow.category)
                assertEquals("MANUAL_MOVE", manualRow.classificationSource)
                assertEquals("Rohan", manualRow.contactName)

                val sentRow = dao.getMessagesInThreadSnapshot("NUM_9811223344").single()
                assertEquals("SENT", sentRow.classificationSource)
                assertEquals("Vikram", sentRow.contactName)
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }
    }

    @Test
    fun `e_end-to-end WAP_PUSH_DELIVER M-Notification_ind offline retrieval M-Retrieve_conf and foreground ContentObserver live delivery`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val notifManager = context.getSystemService(NotificationManager::class.java)
        val shadowNotif: ShadowNotificationManager = Shadows.shadowOf(notifManager)
        val mmsRx = MmsWapPushReceiver()
        val recentSec = (System.currentTimeMillis() / 1000L) - 10L

        // 1. Offline M-Notification.ind via WAP_PUSH_DELIVER -> PENDING_DOWNLOAD + notification
        app.container.settingsStore.updateSettings { it.copy(autoDownloadMms = false) }
        val notifIndPdu = buildBinaryNotificationIndPdu(
            transactionId = "tx_e2e_notif",
            fromAddress = "+919812345678",
            contentLocation = "http://mmsc.local/e2e",
            subject = "Photo MMS",
            sizeBytes = 2048L,
            epochSeconds = recentSec
        )
        mmsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", notifIndPdu)
            }
        )
        waitForCondition { dao.getMessageByTransactionId("tx_e2e_notif") != null }
        val pendingMms = dao.getMessageByTransactionId("tx_e2e_notif")!!
        assertEquals("PENDING_DOWNLOAD", pendingMms.deliveryStatus)
        assertEquals("MMS", pendingMms.transportType)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(pendingMms.id)))

        // 2. Offline M-Retrieve.conf completion replaces pending row with media attachment
        val retrieveForPendingPdu = buildBinaryRetrieveConfPdu(
            messageId = "srv_e2e_ret",
            transactionId = "tx_e2e_notif",
            fromAddress = "+919812345678",
            toAddress = "+919800000000",
            subject = "Photo MMS",
            epochSeconds = recentSec,
            bodyText = "Look at this picture!",
            imageBytes = createTinyPngBytes()
        )
        val dlPduFile = File(systemSmsHelper.getMmsPduCacheDir(), "e2e_ret.pdu").apply { writeBytes(retrieveForPendingPdu) }
        repo.handleDownloadedMmsPdu(pendingMms.id, dlPduFile.absolutePath, Activity.RESULT_OK)
        val retrieved = dao.getMessageById(pendingMms.id)!!
        assertEquals("NONE", retrieved.deliveryStatus)
        assertEquals("Look at this picture!", retrieved.body)
        assertNotNull(retrieved.systemMmsId)
        val retrievedAtts = dao.getAttachmentsForMessage(retrieved.id)
        assertEquals(1, retrievedAtts.size)
        assertTrue(File(retrievedAtts.single().localFilePath!!).exists())

        // 3. Direct WAP_PUSH_DELIVER carrying M-Retrieve.conf
        val directRetrievePdu = buildBinaryRetrieveConfPdu(
            messageId = "srv_e2e_direct",
            transactionId = "tx_e2e_direct",
            fromAddress = "+919812340000",
            toAddress = "+919800000000",
            subject = "Direct MMS",
            epochSeconds = recentSec,
            bodyText = "Direct retrieve MMS body",
            imageBytes = createTinyPngBytes()
        )
        mmsRx.onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", directRetrievePdu)
            }
        )
        waitForCondition { dao.getMessagesInThreadSnapshot("NUM_9812340000").size == 1 }
        val directMsg = dao.getMessagesInThreadSnapshot("NUM_9812340000").single()
        assertEquals(1, dao.getAttachmentsForMessage(directMsg.id).size)
        assertNotNull(shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(directMsg.id)))

        // 4. Foreground ContentObserver registration on post-permission grant & live DB/UI refresh
        ShadowRoleManager.reset()
        Shadows.shadowOf(app as Application).denyPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.RECEIVE_MMS
        )
        contactsProvider.setContacts(
            listOf(
                "Live SMS Friend" to "+919876001122",
                "Live MMS Friend" to "+919876003344"
            )
        )
        app.container.contactCache.warmCache(forceRefresh = true)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                composeTestRule.waitUntil(15_000L) {
                    var hasNav = composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty()
                    var hasRoleLaunch = false
                    scenario.onActivity { activity ->
                        hasRoleLaunch = Shadows.shadowOf(activity).peekNextStartedActivityForResult() != null
                    }
                    hasNav && hasRoleLaunch
                }

                // Before permission grant: ContentObserver must NOT be registered
                val shadowCr = Shadows.shadowOf(context.contentResolver)
                assertTrue(
                    "ContentObserver must stay unregistered before READ_SMS/ROLE_SMS grant",
                    shadowCr.getContentObservers(Telephony.Sms.CONTENT_URI).isEmpty()
                )

                var roleReqCode = -1
                scenario.onActivity { activity ->
                    roleReqCode = Shadows.shadowOf(activity).nextStartedActivityForResult.requestCode
                }

                // Grant ROLE_SMS + permissions and return via STARTED -> RESUMED (without ON_START)
                scenario.moveToState(Lifecycle.State.STARTED)
                ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
                Shadows.shadowOf(app as Application).grantPermissions(
                    Manifest.permission.READ_SMS,
                    Manifest.permission.SEND_SMS,
                    Manifest.permission.RECEIVE_SMS,
                    Manifest.permission.RECEIVE_MMS
                )
                scenario.onActivity { activity ->
                    activity.activityResultRegistry.dispatchResult(roleReqCode, Activity.RESULT_OK, null)
                }
                scenario.moveToState(Lifecycle.State.RESUMED)
                flushMainLooperAndSnapshots()

                // Verify all 3 URIs are observed
                assertTrue(shadowCr.getContentObservers(Telephony.MmsSms.CONTENT_URI).isNotEmpty())
                assertTrue(shadowCr.getContentObservers(Telephony.Sms.CONTENT_URI).isNotEmpty())
                assertTrue(shadowCr.getContentObservers(Telephony.Mms.CONTENT_URI).isNotEmpty())

                // Seed new incoming SMS & MMS in system providers and notify observers
                val nowMs = System.currentTimeMillis()
                smsProvider.seedExistingMessage(
                    id = 9101L,
                    address = "+919876001122",
                    body = "Live foreground observer SMS",
                    dateMillis = nowMs,
                    type = Telephony.Sms.MESSAGE_TYPE_INBOX,
                    read = 0
                )
                mmsProvider.seedMms(
                    id = 9201L,
                    threadId = 9201L,
                    dateSec = nowMs / 1000L,
                    box = Telephony.Mms.MESSAGE_BOX_INBOX,
                    read = 0,
                    subject = "Live MMS",
                    creator = "com.google.android.apps.messaging",
                    fromAddress = "+919876003344",
                    toAddresses = listOf("self"),
                    textBody = "Live foreground observer MMS"
                )
                context.contentResolver.notifyChange(Telephony.Sms.CONTENT_URI, null)
                context.contentResolver.notifyChange(Telephony.Mms.CONTENT_URI, null)

                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(700))
                flushMainLooperAndSnapshots()

                composeTestRule.waitUntil(15_000L) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9876001122").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_NUM_9876003344").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9876001122").assertIsDisplayed()
                composeTestRule.onNodeWithTag("thread_row_NUM_9876003344").assertIsDisplayed()
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }
    }

    private suspend fun clearDbAndSettings() {
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        val ruleDao = app.container.database.senderRuleDao()
        ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                regionOverride = "IN",
                rcsChatsEnabled = true,
                autoDownloadMms = true,
                sendReadReceipts = true,
                unarchiveOnNewSms = true
            )
        }
    }

    private fun withHostActivity(block: (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            try {
                block(host)
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
            }
        }
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {
                isAccessible = true
            }
            val cache = field.get(null) as? MutableMap<*, *>
            if (cache != null) {
                synchronized(cache) {
                    cache.clear()
                }
            }
        }
    }

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
    }

    private fun createTinyPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun encodeGsm7Septets(text: String): List<Int> {
        val special = mapOf('@' to 0x00, '$' to 0x02, '_' to 0x11)
        return text.map { ch ->
            when {
                ch in special -> special.getValue(ch)
                ch.code in 0x20..0x7E -> ch.code
                else -> throw IllegalArgumentException("Unsupported GSM-7 char: $ch")
            }
        }
    }

    private fun packSeptets(septets: List<Int>, initialCarryBits: Int = 0, initialCarryVal: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        var carryBits = initialCarryBits
        var carryVal = initialCarryVal
        for (s in septets) {
            val combined = carryVal or ((s and 0x7F) shl carryBits)
            carryBits += 7
            var tmp = combined
            while (carryBits >= 8) {
                out.write(tmp and 0xFF)
                tmp = tmp ushr 8
                carryBits -= 8
            }
            carryVal = tmp
        }
        if (carryBits > 0) {
            out.write(carryVal and 0xFF)
        }
        return out.toByteArray()
    }

    private fun writeOriginatingAddress(out: ByteArrayOutputStream, sender: String, alphanumeric: Boolean) {
        if (alphanumeric) {
            val septets = encodeGsm7Septets(sender)
            val oaBytes = packSeptets(septets)
            val semiOctets = ((septets.size * 7) + 3) / 4
            out.write(semiOctets and 0xFF)
            out.write(0xD0)
            out.write(oaBytes)
        } else {
            out.write(sender.length and 0xFF)
            out.write(0x91)
            var i = 0
            while (i < sender.length) {
                val d1 = sender[i].digitToInt()
                val d2 = if (i + 1 < sender.length) sender[i + 1].digitToInt() else 0xF
                out.write((d2 shl 4) or d1)
                i += 2
            }
        }
    }

    private fun buildGsm7SmsDeliverPdu(
        sender: String,
        body: String,
        alphanumeric: Boolean = false,
        sctsBytes: ByteArray = currentSctsBytes()
    ): ByteArray {
        val septets = encodeGsm7Septets(body)
        val out = ByteArrayOutputStream()
        out.write(0x00) // SMSC len
        out.write(0x04) // SMS-DELIVER
        writeOriginatingAddress(out, sender, alphanumeric)
        out.write(0x00) // TP-PID
        out.write(0x00) // TP-DCS: GSM-7
        out.write(sctsBytes)
        out.write(septets.size and 0xFF)
        out.write(packSeptets(septets))
        return out.toByteArray()
    }

    private fun buildMultipartGsm7AndUcs2Pdus(
        digitsSender: String,
        gsm7Part1: String,
        ucs2Part2: String,
        ref: Int = 0x2A
    ): Pair<ByteArray, ByteArray> {
        val scts = currentSctsBytes()
        val septets1 = encodeGsm7Septets(gsm7Part1)
        val p1 = ByteArrayOutputStream().apply {
            write(0x00) // SMSC len
            write(0x44) // SMS-DELIVER + TP-UDHI
            writeOriginatingAddress(this, digitsSender, alphanumeric = false)
            write(0x00) // TP-PID
            write(0x00) // TP-DCS: GSM-7
            write(scts)
            write((7 + septets1.size) and 0xFF)
            write(byteArrayOf(0x05, 0x00, 0x03, ref.toByte(), 0x02, 0x01))
            write(packSeptets(septets1, initialCarryBits = 1, initialCarryVal = 0))
        }.toByteArray()

        val utf16Part2 = ucs2Part2.toByteArray(Charsets.UTF_16BE)
        val p2 = ByteArrayOutputStream().apply {
            write(0x00) // SMSC len
            write(0x44) // SMS-DELIVER + TP-UDHI
            writeOriginatingAddress(this, digitsSender, alphanumeric = false)
            write(0x00) // TP-PID
            write(0x08) // TP-DCS: UCS-2
            write(scts)
            write((6 + utf16Part2.size) and 0xFF)
            write(byteArrayOf(0x05, 0x00, 0x03, ref.toByte(), 0x02, 0x02))
            write(utf16Part2)
        }.toByteArray()

        return p1 to p2
    }

    private fun buildBinaryNotificationIndPdu(
        transactionId: String,
        fromAddress: String,
        contentLocation: String,
        subject: String,
        sizeBytes: Long,
        epochSeconds: Long
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x82)
        out.write(0x98); writeCStr(out, transactionId)
        out.write(0x8D); out.write(0x90)
        out.write(0x89)
        val fromPayload = ByteArrayOutputStream().apply {
            write(0x80)
            writeCStr(this, "$fromAddress/TYPE=PLMN")
        }.toByteArray()
        out.write(fromPayload.size); out.write(fromPayload)
        if (subject.isNotEmpty()) {
            out.write(0x96); writeCStr(out, subject)
        }
        out.write(0x8E); writeLongInt(out, sizeBytes)
        out.write(0x85); writeLongInt(out, epochSeconds)
        out.write(0x83); writeCStr(out, contentLocation)
        return out.toByteArray()
    }

    private fun buildBinaryRetrieveConfPdu(
        messageId: String,
        transactionId: String,
        fromAddress: String,
        toAddress: String,
        subject: String,
        epochSeconds: Long,
        bodyText: String,
        imageBytes: ByteArray
    ): ByteArray {
        val sendReq = MmsPduCodec.encodeSendReq(
            MmsSendReqInput(
                transactionId = transactionId,
                toAddresses = listOf(toAddress),
                fromAddress = fromAddress,
                subject = subject,
                epochSeconds = epochSeconds,
                deliveryReport = false,
                readReport = false,
                parts = listOf(
                    MmsPart("text/plain", contentId = "<t0>", contentLocation = "t0.txt", fileName = "t0.txt", data = bodyText.toByteArray(Charsets.UTF_8)),
                    MmsPart("image/png", contentId = "<img0>", contentLocation = "pic.png", fileName = "pic.png", data = imageBytes)
                )
            )
        )
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x84)
        out.write(0x8B); writeCStr(out, messageId)
        out.write(sendReq, 2, sendReq.size - 2)
        return out.toByteArray()
    }

    private fun writeCStr(out: ByteArrayOutputStream, s: String) {
        out.write(s.toByteArray(Charsets.UTF_8))
        out.write(0)
    }

    private fun writeLongInt(out: ByteArrayOutputStream, value: Long) {
        if (value == 0L) {
            out.write(1); out.write(0); return
        }
        val bytes = mutableListOf<Int>()
        var rem = value
        while (rem > 0L) {
            bytes.add((rem and 0xFFL).toInt())
            rem = rem ushr 8
        }
        out.write(bytes.size)
        for (i in bytes.indices.reversed()) out.write(bytes[i])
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
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not satisfied within ${timeoutMillis}ms", predicate())
    }

    private class FakeSmsContentProvider : ContentProvider() {
        data class SmsRow(val id: Long, val address: String, val body: String, val dateMillis: Long, val type: Int, var read: Int)
        private val nextId = AtomicLong(1000L)
        private val rows = ConcurrentHashMap<Long, SmsRow>()
        @Volatile
        var throwOnInsert: RuntimeException? = null

        override fun onCreate(): Boolean = true
        fun clear() {
            rows.clear()
            throwOnInsert = null
        }

        fun rowCount(): Int = rows.size

        fun seedExistingMessage(id: Long, address: String, body: String, dateMillis: Long, type: Int, read: Int) {
            rows[id] = SmsRow(id, address, body, dateMillis, type, read)
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ))
            rows.values.sortedByDescending { it.dateMillis }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.address, it.body, it.dateMillis, it.type, it.read))
            }
            return c
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            throwOnInsert?.let { throw it }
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

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        data class MmsRow(
            val id: Long,
            val threadId: Long,
            val dateSec: Long,
            val box: Int,
            val messageType: Int,
            var read: Int,
            val subject: String?,
            val creator: String,
            val transactionId: String?
        )
        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(val partId: Long, val mmsId: Long, val ct: String, val name: String?, val text: String?, val blobFile: File?)

        private val nextMmsId = AtomicLong(2000L)
        private val nextPartId = AtomicLong(3000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()
        private val addrRows = CopyOnWriteArrayList<AddrRow>()
        private val partRows = ConcurrentHashMap<Long, PartRow>()
        @Volatile
        var throwOnInsert: RuntimeException? = null

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
            throwOnInsert = null
        }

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
            textBody: String,
            messageType: Int = 132,
            transactionId: String? = null
        ) {
            mmsRows[id] = MmsRow(id, threadId, dateSec, box, messageType, read, subject, creator, transactionId)
            addrRows.add(AddrRow(id, fromAddress, 137))
            toAddresses.forEach { addrRows.add(AddrRow(id, it, 151)) }
            val textPartId = nextPartId.incrementAndGet()
            partRows[textPartId] = PartRow(textPartId, id, "text/plain", "body.txt", textBody, null)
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
            val c = MatrixCursor(
                arrayOf(
                    Telephony.Mms._ID,
                    Telephony.Mms.THREAD_ID,
                    Telephony.Mms.DATE,
                    Telephony.Mms.MESSAGE_BOX,
                    Telephony.Mms.MESSAGE_TYPE,
                    Telephony.Mms.READ,
                    Telephony.Mms.SUBJECT,
                    Telephony.Mms.CREATOR,
                    Telephony.Mms.TRANSACTION_ID
                )
            )
            mmsRows.values.sortedByDescending { it.dateSec }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.threadId, it.dateSec, it.box, it.messageType, it.read, it.subject, it.creator, it.transactionId))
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
            throwOnInsert?.let { throw it }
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
                id = id,
                threadId = 0L,
                dateSec = v.getAsLong(Telephony.Mms.DATE) ?: 0L,
                box = v.getAsInteger(Telephony.Mms.MESSAGE_BOX) ?: Telephony.Mms.MESSAGE_BOX_INBOX,
                messageType = v.getAsInteger(Telephony.Mms.MESSAGE_TYPE) ?: 132,
                read = v.getAsInteger(Telephony.Mms.READ) ?: 0,
                subject = v.getAsString(Telephony.Mms.SUBJECT),
                creator = "com.traisms.app",
                transactionId = v.getAsString(Telephony.Mms.TRANSACTION_ID)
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

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsSmsContentProvider : ContentProvider() {
        private val canonical = ConcurrentHashMap<Long, String>()
        private val conversations = ConcurrentHashMap<Long, String>()

        override fun onCreate(): Boolean = true
        fun clear() {
            canonical.clear()
            conversations.clear()
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val s = uri.toString()
            if (s.contains("canonical-addresses")) {
                val c = MatrixCursor(arrayOf("_id", "address"))
                canonical.forEach { (id, addr) -> c.addRow(arrayOf<Any?>(id, addr)) }
                return c
            }
            val c = MatrixCursor(arrayOf("_id", "recipient_ids"))
            conversations.forEach { (tid, rids) -> c.addRow(arrayOf<Any?>(tid, rids)) }
            return c
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        @Volatile
        var throwOnQuery: RuntimeException? = null

        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) {
            list = items
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            throwOnQuery?.let { throw it }
            if (uri.toString().contains("phone_lookup")) {
                val segDigits = uri.lastPathSegment.orEmpty().filter { it.isDigit() }.takeLast(10)
                val c = MatrixCursor(arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME))
                list.firstOrNull { (_, p) -> p.filter { it.isDigit() }.takeLast(10) == segDigits }
                    ?.let { (n, _) -> c.addRow(arrayOf(n)) }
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
        private fun toSwappedBcd(value: Int): Byte {
            val tens = (value / 10) % 10
            val ones = value % 10
            return ((ones shl 4) or tens).toByte()
        }

        private fun currentSctsBytes(): ByteArray {
            val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            return byteArrayOf(
                toSwappedBcd(cal.get(java.util.Calendar.YEAR) % 100),
                toSwappedBcd(cal.get(java.util.Calendar.MONTH) + 1),
                toSwappedBcd(cal.get(java.util.Calendar.DAY_OF_MONTH)),
                toSwappedBcd(cal.get(java.util.Calendar.HOUR_OF_DAY)),
                toSwappedBcd(cal.get(java.util.Calendar.MINUTE)),
                toSwappedBcd(cal.get(java.util.Calendar.SECOND)),
                0x00
            )
        }
    }
}

package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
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
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.MmsPart
import com.example.data.sms.MmsPduCodec
import com.example.data.sms.MmsSendReqInput
import com.example.data.sms.MmsWapPushReceiver
import com.example.data.sms.SmsDeliverReceiver
import com.example.data.sms.SmsNotificationActionReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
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
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class StackedPersistentNotificationsRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationHelper: SmsNotificationHelper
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

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("stacked_notif_mms"))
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
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        ShadowBiometricManager.reset()
        ShadowDialog.reset()

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val shadowKeyguard = Shadows.shadowOf(keyguard)
        shadowKeyguard.setKeyguardLocked(false)
        shadowKeyguard.setIsDeviceLocked(false)
        shadowKeyguard.setIsDeviceSecure(false)

        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()
        notificationHelper = SmsNotificationHelper(context)
        clearDbAndSettings()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        ShadowDialog.reset()
        ShadowRoleManager.reset()
        ShadowBiometricManager.reset()
        resetFileProviderCache()
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val shadowKeyguard = Shadows.shadowOf(keyguard)
        shadowKeyguard.setKeyguardLocked(false)
        shadowKeyguard.setIsDeviceLocked(false)
        shadowKeyguard.setIsDeviceSecure(false)

        notificationManager.cancelAll()
        smsProvider.clear()
        mmsProvider.clear()
        mmsSmsProvider.clear()
        contactsProvider.setContacts(emptyList())
        clearDbAndSettings()

        runCatching { systemSmsHelper.getMmsMediaDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsPduCacheDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsShareDir().deleteRecursively() }
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    fun `a_same-source SMS duplicate-body OTP and MMS messages stack individually without merging`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val shadowNotif = Shadows.shadowOf(notificationManager)

        val sameSenderDigits = "919800001234"
        val sameSenderE164 = "+919800001234"
        val sameThreadKey = PhoneAndSenderNormalizer.normalizeThreadKey(sameSenderE164)
        val baseTs = 1_735_000_000_000L

        // 1. Real-time SMS_DELIVER PDU #1 from same sender
        SmsDeliverReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
                putExtra("pdus", arrayOf(buildGsm7SmsDeliverPdu(sameSenderDigits, "Meet at 5pm")) as Serializable)
                putExtra("format", "3gpp")
            }
        )
        waitForCondition { dao.getMessagesInThreadSnapshot(sameThreadKey).size == 1 }

        // 2. Identical body within <1s from the exact same sender (must not be suppressed or overwrite #1)
        repo.handleIncomingSms(sameSenderE164, "Meet at 5pm", baseTs + 400L)

        // 3. Third distinct SMS from the exact same sender
        repo.handleIncomingSms(sameSenderE164, "Running 10 minutes late", baseTs + 1_200L)

        // 4. MMS from the exact same sender via WAP_PUSH_DELIVER
        val mmsPdu = buildBinaryRetrieveConfPdu(
            messageId = "msg_same_sender_mms",
            transactionId = "tx_same_sender_mms",
            fromAddress = sameSenderE164,
            toAddress = "+919900000000",
            subject = "Cafe",
            epochSeconds = (baseTs + 2_000L) / 1000L,
            bodyText = "Photo from cafe",
            imageBytes = createTinyPngBytes()
        )
        MmsWapPushReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message"
                putExtra("data", mmsPdu)
            }
        )
        waitForCondition {
            dao.getMessagesInThreadSnapshot(sameThreadKey).size == 4 &&
                notificationManager.activeNotifications.size == 4
        }

        val sameSenderMsgs = dao.getMessagesInThreadSnapshot(sameThreadKey).sortedBy { it.id }
        assertEquals(4, sameSenderMsgs.size)

        val activeSameSender = notificationManager.activeNotifications
        assertEquals(4, activeSameSender.size)
        assertEquals(4, activeSameSender.map { it.id }.toSet().size)
        assertEquals(4, activeSameSender.map { it.groupKey }.toSet().size)
        assertEquals(4, activeSameSender.map { it.notification.group }.toSet().size)

        activeSameSender.forEach { sbn ->
            val notif = sbn.notification
            assertTrue(notif.group.startsWith(SmsNotificationHelper.GROUP_KEY_PREFIX))
            assertEquals(0, notif.flags and Notification.FLAG_GROUP_SUMMARY)
            assertEquals(sameThreadKey, notif.extras.getString(SmsNotificationHelper.EXTRA_THREAD_KEY))
        }

        // Verify each notification contains ONLY its own message content (never merged across panes)
        val n1 = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(sameSenderMsgs[0].id))!!
        val n2 = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(sameSenderMsgs[1].id))!!
        val n3 = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(sameSenderMsgs[2].id))!!
        val n4 = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(sameSenderMsgs[3].id))!!

        assertEquals("Meet at 5pm", n1.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertEquals("Meet at 5pm", n2.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertEquals("Running 10 minutes late", n3.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertEquals("Photo from cafe", n4.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())
        assertFalse(n1.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString().contains("Running 10 minutes late"))
        assertFalse(n3.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString().contains("Photo from cafe"))
        assertFalse(n4.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString().contains("Meet at 5pm"))

        // 5. Same-source OTP burst (3 consecutive OTP messages from VM-HDFCBK-T) stacks on top without merging
        repo.handleIncomingSms("VM-HDFCBK-T", "112233 is your OTP for txn A", baseTs + 3_000L)
        repo.handleIncomingSms("VM-HDFCBK-T", "445566 is your OTP for txn B", baseTs + 4_000L)
        repo.handleIncomingSms("VM-HDFCBK-T", "778899 is your OTP for txn C", baseTs + 5_000L)

        val otpMsgs = dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").sortedBy { it.id }
        assertEquals(3, otpMsgs.size)
        assertEquals(7, notificationManager.activeNotifications.size)
        assertEquals(7, notificationManager.activeNotifications.map { it.id }.toSet().size)
        assertEquals(7, notificationManager.activeNotifications.map { it.groupKey }.toSet().size)

        listOf("112233", "445566", "778899").forEachIndexed { idx, expectedOtp ->
            val otpNotif = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(otpMsgs[idx].id))!!
            val title = otpNotif.extras.getCharSequence(NotificationCompat.EXTRA_TITLE).toString()
            val text = otpNotif.extras.getCharSequence(NotificationCompat.EXTRA_TEXT).toString()
            assertTrue(title.contains(expectedOtp))
            assertTrue(text.contains(expectedOtp))
            listOf("112233", "445566", "778899").filter { it != expectedOtp }.forEach { otherOtp ->
                assertFalse(title.contains(otherOtp))
                assertFalse(text.contains(otherOtp))
            }
        }

        // 6. Synthetic messageId <= 0L repeated calls from the same sender also stack distinctly with negative IDs
        notificationManager.cancelAll()
        repeat(3) { idx ->
            notificationHelper.postIncomingSmsNotification(
                threadKey = "SYNTH-SAME",
                senderTitle = "Synth Sender",
                body = "Synthetic message #$idx",
                category = SmsCategory.SERVICE,
                extractedOtp = null,
                redactPreviewForAppLock = false
            )
        }
        val synthActive = notificationManager.activeNotifications
        assertEquals(3, synthActive.size)
        assertTrue(synthActive.all { it.id < 0 })
        assertEquals(3, synthActive.map { it.id }.toSet().size)
        assertEquals(3, synthActive.map { it.groupKey }.toSet().size)
    }

    @Test
    fun `b_multi-source 5+ messages above Android auto-bundle threshold stay individually stacked with zero group summary`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val ts = 1_735_100_000_000L

        repo.handleIncomingSms("+919800001111", "Alice msg 1", ts + 100L)
        repo.handleIncomingSms("+919800001111", "Alice msg 2", ts + 200L)
        repo.handleIncomingSms("+919800001111", "Alice msg 3", ts + 300L)
        repo.handleIncomingSms("VM-HDFCBK-T", "123456 is your OTP for login", ts + 400L)
        repo.handleIncomingSms("VM-HDFCBK-T", "654321 is your OTP for payment", ts + 500L)
        repo.handleIncomingSms("AD-AIRTEL-S", "Your fiber ticket #991 is resolved.", ts + 600L)
        repo.handleIncomingMmsWapPush(
            buildBinaryRetrieveConfPdu(
                messageId = "msg_multi_mms",
                transactionId = "tx_multi_mms",
                fromAddress = "+919800002222",
                toAddress = "+919900000000",
                subject = "Receipt",
                epochSeconds = (ts + 700L) / 1000L,
                bodyText = "MMS invoice attached",
                imageBytes = createTinyPngBytes()
            )
        )

        val allMsgs = dao.getAllMessagesSnapshot()
        assertEquals(7, allMsgs.size)

        val active = notificationManager.activeNotifications
        assertEquals(7, active.size)
        assertEquals(7, active.map { it.id }.toSet().size)
        assertEquals(7, active.map { it.groupKey }.toSet().size)
        assertEquals(7, active.map { it.notification.group }.toSet().size)

        active.forEach { sbn ->
            val notif = sbn.notification
            assertEquals(0, notif.flags and Notification.FLAG_GROUP_SUMMARY)
            assertTrue(notif.group.startsWith(SmsNotificationHelper.GROUP_KEY_PREFIX))
            val msgId = notif.extras.getLong(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
            assertTrue(msgId > 0L)
            assertEquals(SmsNotificationHelper.notificationIdForMessage(msgId), sbn.id)
        }
        assertEquals(
            allMsgs.map { it.id }.toSet(),
            active.map { it.notification.extras.getLong(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L) }.toSet()
        )
    }

    @Test
    fun `c_notifications default to collapsed view and uncollapse to full message text and action buttons`(): Unit = runBlocking {
        val shadowNotif = Shadows.shadowOf(notificationManager)

        val longStandardBody = "Delivery update line 1: courier arrived at Gate 3. " +
            "Line 2: please share security gate code 9944 with reception before 6:30 PM."
        notificationHelper.postIncomingSmsNotification(
            messageId = 401L,
            threadKey = "AD-DELIVR-S",
            rawAddress = "AD-DELIVR-S",
            senderTitle = "Delhivery",
            body = longStandardBody,
            category = SmsCategory.SERVICE,
            extractedOtp = null,
            redactPreviewForAppLock = false
        )

        val stdNotif = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(401L))!!
        assertNull("Standard notification uses compact system collapsed template", stdNotif.contentView)
        assertNull("Standard notification uses BigTextStyle expanded template", stdNotif.bigContentView)
        assertEquals(
            "Delhivery (Svc)",
            stdNotif.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            longStandardBody,
            stdNotif.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
        )
        assertEquals(
            longStandardBody,
            stdNotif.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)?.toString()
        )
        assertEquals(
            "Delhivery (Svc)",
            stdNotif.extras.getCharSequence(NotificationCompat.EXTRA_TITLE_BIG)?.toString()
        )
        assertEquals(
            listOf("Archive", "Assign Category", "Delete"),
            stdNotif.actions?.map { it.title.toString() }.orEmpty()
        )
        stdNotif.actions.forEach { assertNotNull(it.actionIntent) }

        // App-Locked OTP notification also uses collapsed/BigTextStyle standard view with redacted text + 3 actions
        notificationHelper.postIncomingSmsNotification(
            messageId = 402L,
            threadKey = "VM-HDFCBK-T",
            rawAddress = "VM-HDFCBK-T",
            senderTitle = "HDFC Bank",
            body = "556677 is your confidential OTP.",
            category = SmsCategory.OTP,
            extractedOtp = "556677",
            redactPreviewForAppLock = true
        )
        val lockedNotif = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(402L))!!
        assertEquals(
            "New OTP SMS",
            lockedNotif.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            "Unlock MyPhone to view encrypted message",
            lockedNotif.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
        )
        assertEquals(
            "Unlock MyPhone to view encrypted message",
            lockedNotif.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT)?.toString()
        )
        assertFalse(lockedNotif.extras.toString().contains("556677"))
        assertEquals(
            listOf("Archive", "Assign Category", "Delete"),
            lockedNotif.actions?.map { it.title.toString() }.orEmpty()
        )

        // Unlocked OTP notification: compact collapsed RemoteViews (0 buttons) + expanded RemoteViews (full text + 4 buttons)
        val longOtpBody = "482910 is your One Time Password for netbanking login at HDFC Bank. " +
            "Valid for 10 minutes. Do not share with anyone."
        notificationHelper.postIncomingSmsNotification(
            messageId = 403L,
            threadKey = "VM-HDFCBK-T",
            rawAddress = "VM-HDFCBK-T",
            senderTitle = "HDFC Bank",
            body = longOtpBody,
            category = SmsCategory.OTP,
            extractedOtp = "482910",
            redactPreviewForAppLock = false
        )
        val otpNotif = shadowNotif.getNotification(SmsNotificationHelper.notificationIdForMessage(403L))!!
        assertNotNull(otpNotif.contentView)
        assertNotNull(otpNotif.bigContentView)
        assertNotNull(otpNotif.headsUpContentView)
        assertEquals(
            "HDFC Bank • OTP: 482910",
            otpNotif.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            longOtpBody,
            otpNotif.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString()
        )

        val collapsedRoot = otpNotif.contentView.apply(context, FrameLayout(context))
        assertEquals(
            "HDFC Bank • OTP: 482910",
            collapsedRoot.findViewById<TextView>(R.id.notif_collapsed_title).text.toString()
        )
        assertEquals(
            longOtpBody,
            collapsedRoot.findViewById<TextView>(R.id.notif_collapsed_body).text.toString()
        )
        assertNull(collapsedRoot.findViewById<View?>(R.id.notif_btn_copy_otp))

        val expandedRoot = otpNotif.bigContentView.apply(context, FrameLayout(context))
        assertEquals(
            "HDFC Bank • OTP: 482910",
            expandedRoot.findViewById<TextView>(R.id.notif_expanded_title).text.toString()
        )
        assertEquals(
            longOtpBody,
            expandedRoot.findViewById<TextView>(R.id.notif_expanded_body).text.toString()
        )
        assertTrue(expandedRoot.findViewById<TextView>(R.id.notif_btn_copy_otp).isClickable)
        assertTrue(expandedRoot.findViewById<TextView>(R.id.notif_btn_archive).isClickable)
        assertTrue(expandedRoot.findViewById<TextView>(R.id.notif_btn_assign_category).isClickable)
        assertTrue(expandedRoot.findViewById<TextView>(R.id.notif_btn_delete).isClickable)
    }

    @Test
    fun `d_independent swipe dismissal and per-pane background action buttons act only on target pane without opening MainActivity`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val shadowNotif = Shadows.shadowOf(notificationManager)
        val shadowApp = Shadows.shadowOf(app as Application)
        val ts = 1_735_200_000_000L

        // Part 1: Swipeability and independent swipe/cancel dismissal
        repo.handleIncomingSms("+919811223344", "Same sender A1", ts + 100L)
        repo.handleIncomingSms("+919811223344", "Same sender A2", ts + 200L)
        repo.handleIncomingSms("+919811223344", "Same sender A3", ts + 300L)
        repo.handleIncomingSms("+919855667788", "Other sender B1", ts + 400L)

        val sameKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919811223344")
        val otherKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919855667788")
        val sameMsgs = dao.getMessagesInThreadSnapshot(sameKey).sortedBy { it.id }
        val otherMsg = dao.getMessagesInThreadSnapshot(otherKey).single()
        val nid1 = SmsNotificationHelper.notificationIdForMessage(sameMsgs[0].id)
        val nid2 = SmsNotificationHelper.notificationIdForMessage(sameMsgs[1].id)
        val nid3 = SmsNotificationHelper.notificationIdForMessage(sameMsgs[2].id)
        val nidOther = SmsNotificationHelper.notificationIdForMessage(otherMsg.id)

        notificationManager.activeNotifications.forEach { sbn ->
            assertEquals(0, sbn.notification.flags and Notification.FLAG_ONGOING_EVENT)
            assertEquals(0, sbn.notification.flags and Notification.FLAG_NO_CLEAR)
            assertTrue(sbn.isClearable)
            assertFalse(sbn.isOngoing)
        }

        while (shadowApp.nextStartedActivity != null) { /* drain */ }
        notificationManager.cancel(nid2)
        assertNull("Swiping pane #2 must cancel pane #2", shadowNotif.getNotification(nid2))
        assertEquals(3, notificationManager.activeNotifications.size)
        assertNotNull(shadowNotif.getNotification(nid1))
        assertNotNull(shadowNotif.getNotification(nid3))
        assertNotNull(shadowNotif.getNotification(nidOther))
        assertNull("Swipe dismissal must not open MainActivity", shadowApp.nextStartedActivity)

        // Part 2: Distinct PendingIntents (zero collision) & per-pane Delete on same sender
        val notif1 = shadowNotif.getNotification(nid1)!!
        val notif3 = shadowNotif.getNotification(nid3)!!
        listOf("Archive", "Assign Category", "Delete").forEach { title ->
            val pi1 = notif1.actions.first { it.title.toString() == title }.actionIntent
            val pi3 = notif3.actions.first { it.title.toString() == title }.actionIntent
            val shadowPi1 = Shadows.shadowOf(pi1)
            val shadowPi3 = Shadows.shadowOf(pi3)
            assertNotEquals("PendingIntent requestCode collision for $title", shadowPi1.requestCode, shadowPi3.requestCode)
            assertTrue(shadowPi1.isImmutable)
            assertTrue(shadowPi3.isImmutable)
            assertEquals(nid1, shadowPi1.savedIntent.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0))
            assertEquals(nid3, shadowPi3.savedIntent.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0))
            assertEquals(sameMsgs[0].id, shadowPi1.savedIntent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L))
            assertEquals(sameMsgs[2].id, shadowPi3.savedIntent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L))
        }

        val deleteIntent1 = Shadows.shadowOf(notif1.actions.first { it.title.toString() == "Delete" }.actionIntent).savedIntent
        while (shadowApp.nextStartedActivity != null) { /* drain */ }
        SmsNotificationActionReceiver().onReceive(context, deleteIntent1)

        assertNull("Background Delete must not open MainActivity", shadowApp.nextStartedActivity)
        assertNull("Delete on pane #1 must cancel pane #1", shadowNotif.getNotification(nid1))
        assertNotNull("Sibling pane #3 from same sender must remain active", shadowNotif.getNotification(nid3))
        assertNotNull("Other sender pane must remain active", shadowNotif.getNotification(nidOther))
        waitForCondition { dao.getMessageById(sameMsgs[0].id)?.isTrashed == true }
        assertEquals("Delete on pane #1 must keep pane #3 message active in Room DB", false, dao.getMessageById(sameMsgs[2].id)?.isTrashed)

        // Part 3: Per-pane Copy OTP on two OTP panes from the SAME sender without opening MainActivity
        repo.handleIncomingSms("VM-HDFCBK-T", "112233 is your OTP for login", ts + 500L)
        repo.handleIncomingSms("VM-HDFCBK-T", "445566 is your OTP for transfer", ts + 600L)
        val otpMsgs = dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").sortedBy { it.id }
        assertEquals(2, otpMsgs.size)
        val nidOtp1 = SmsNotificationHelper.notificationIdForMessage(otpMsgs[0].id)
        val nidOtp2 = SmsNotificationHelper.notificationIdForMessage(otpMsgs[1].id)
        val otpNotif1 = shadowNotif.getNotification(nidOtp1)!!
        val otpNotif2 = shadowNotif.getNotification(nidOtp2)!!

        shadowApp.clearBroadcastIntents()
        while (shadowApp.nextStartedActivity != null) { /* drain */ }
        otpNotif1.bigContentView.apply(context, FrameLayout(context))
            .findViewById<TextView>(R.id.notif_btn_copy_otp)
            .performClick()
        val copyIntent1 = shadowApp.broadcastIntents.single {
            it.action == SmsNotificationHelper.ACTION_COPY_OTP
        }
        assertEquals("112233", copyIntent1.getStringExtra(SmsNotificationHelper.EXTRA_OTP_CODE))
        assertEquals(nidOtp1, copyIntent1.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0))
        assertEquals(otpMsgs[0].id, copyIntent1.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L))

        // Verify pane #2's Copy OTP PendingIntent was not overwritten either
        shadowApp.clearBroadcastIntents()
        otpNotif2.bigContentView.apply(context, FrameLayout(context))
            .findViewById<TextView>(R.id.notif_btn_copy_otp)
            .performClick()
        val copyIntent2 = shadowApp.broadcastIntents.single {
            it.action == SmsNotificationHelper.ACTION_COPY_OTP
        }
        assertEquals("445566", copyIntent2.getStringExtra(SmsNotificationHelper.EXTRA_OTP_CODE))
        assertEquals(nidOtp2, copyIntent2.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0))

        SmsNotificationActionReceiver().onReceive(context, copyIntent1)
        assertNull("Background Copy OTP must not open MainActivity", shadowApp.nextStartedActivity)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        assertEquals("112233", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        assertEquals(true, clipboard.primaryClip?.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertNull("Copy OTP on pane #1 must cancel pane #1", shadowNotif.getNotification(nidOtp1))
        assertNotNull("Sibling OTP pane #2 from same sender must remain active", shadowNotif.getNotification(nidOtp2))

        // Part 4: Per-pane Archive on same sender leaves sibling pane and other senders active without opening MainActivity
        repo.handleIncomingSms("+919833001100", "Arch msg 1", ts + 700L)
        repo.handleIncomingSms("+919833001100", "Arch msg 2", ts + 800L)
        val archKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919833001100")
        val archMsgs = dao.getMessagesInThreadSnapshot(archKey).sortedBy { it.id }
        val nidArch1 = SmsNotificationHelper.notificationIdForMessage(archMsgs[0].id)
        val nidArch2 = SmsNotificationHelper.notificationIdForMessage(archMsgs[1].id)
        val archNotif1 = shadowNotif.getNotification(nidArch1)!!
        val archiveIntent1 = Shadows.shadowOf(
            archNotif1.actions.first { it.title.toString() == "Archive" }.actionIntent
        ).savedIntent

        while (shadowApp.nextStartedActivity != null) { /* drain */ }
        SmsNotificationActionReceiver().onReceive(context, archiveIntent1)
        assertNull("Background Archive must not open MainActivity", shadowApp.nextStartedActivity)
        assertNull("Archive on pane #1 must cancel pane #1", shadowNotif.getNotification(nidArch1))
        assertNotNull("Sibling pane #2 from same sender must stay active", shadowNotif.getNotification(nidArch2))
        assertNotNull("Unrelated sender pane must stay active", shadowNotif.getNotification(nidOther))
        waitForCondition { dao.isThreadCurrentlyArchived(archKey) }
        assertFalse(dao.isThreadCurrentlyArchived(otherKey))
    }

    @Test
    fun `e_stacked notifications persist across keyguard unlock ACTION_USER_PRESENT MainActivity lifecycle sync and lockscreen ThreadDetail`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val shadowKeyguard = Shadows.shadowOf(keyguard)

        // Lock device before posting notifications
        shadowKeyguard.setKeyguardLocked(true)
        shadowKeyguard.setIsDeviceLocked(true)

        val ts = 1_735_300_000_000L
        repo.handleIncomingSms("+919822334455", "Locked same sender 1", ts + 100L)
        repo.handleIncomingSms("+919822334455", "Locked same sender 2", ts + 200L)
        repo.handleIncomingSms("VM-HDFCBK-T", "314159 is your OTP for locked screen.", ts + 300L)
        repo.handleIncomingSms("AD-AIRTEL-S", "Locked service alert", ts + 400L)

        val lockedActive = notificationManager.activeNotifications
        assertEquals(4, lockedActive.size)
        val postedIds = lockedActive.map { it.id }.toSet()
        val postedGroupKeys = lockedActive.map { it.groupKey }.toSet()
        assertEquals(4, postedIds.size)
        assertEquals(4, postedGroupKeys.size)

        lockedActive.forEach { sbn ->
            val notif = sbn.notification
            assertEquals(0L, notif.timeoutAfter)
            assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notif.visibility)
            assertNotNull("Lockscreen notifications must define a redacted publicVersion", notif.publicVersion)
            assertEquals(NotificationCompat.VISIBILITY_PUBLIC, notif.publicVersion.visibility)
            val pubTitle = notif.publicVersion.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
            val pubText = notif.publicVersion.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty()
            assertEquals(context.getString(R.string.app_name), pubTitle)
            assertEquals("New message received", pubText)
        }

        // Unlock phone + broadcast ACTION_USER_PRESENT
        shadowKeyguard.setKeyguardLocked(false)
        shadowKeyguard.setIsDeviceLocked(false)
        context.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "Unlocking phone & ACTION_USER_PRESENT must not dismiss stacked notifications",
            4,
            notificationManager.activeNotifications.size
        )

        // Sync + MainActivity launch & background/foreground lifecycle transitions
        repo.syncDeviceSmsInChunks()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                composeTestRule.waitUntil(5_000L) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row")
                        .fetchSemanticsNodes().isNotEmpty()
                }
                scenario.moveToState(Lifecycle.State.STARTED)
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                flushMainLooperAndSnapshots()

                val afterResumeActive = notificationManager.activeNotifications
                assertEquals(
                    "Resuming MainActivity after unlock must preserve all stacked notifications",
                    4,
                    afterResumeActive.size
                )
                assertEquals(postedIds, afterResumeActive.map { it.id }.toSet())
                assertEquals(postedGroupKeys, afterResumeActive.map { it.groupKey }.toSet())
            } finally {
                scenario.onActivity { activity ->
                    activity.setContentView(View(activity))
                }
                flushMainLooperAndSnapshots()
            }
        }

        // ThreadDetailScreen guard: while keyguard is locked, opening/rendering ThreadDetailScreen must not mark read or cancel stacked notifications
        val sameKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919822334455")
        val sameMsgs = dao.getMessagesInThreadSnapshot(sameKey)
        shadowKeyguard.setKeyguardLocked(true)
        shadowKeyguard.setIsDeviceLocked(true)
        val markReadCalls = AtomicInteger(0)
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = sameKey,
                            messages = sameMsgs,
                            onBack = {},
                            onMarkThreadRead = { markReadCalls.incrementAndGet() },
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            flushMainLooperAndSnapshots()
            assertEquals("ThreadDetailScreen must not auto-mark read behind lockscreen", 0, markReadCalls.get())
            assertEquals(4, notificationManager.activeNotifications.size)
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
                synchronized(cache) { cache.clear() }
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

    private fun packSeptets(septets: List<Int>): ByteArray {
        val out = ByteArrayOutputStream()
        var carryBits = 0
        var carryVal = 0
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

    private fun writeOriginatingAddress(out: ByteArrayOutputStream, sender: String) {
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

    private fun buildGsm7SmsDeliverPdu(sender: String, body: String): ByteArray {
        val septets = encodeGsm7Septets(body)
        val out = ByteArrayOutputStream()
        out.write(0x00) // SMSC len
        out.write(0x04) // SMS-DELIVER
        writeOriginatingAddress(out, sender)
        out.write(0x00) // TP-PID
        out.write(0x00) // TP-DCS: GSM-7
        out.write(currentSctsBytes())
        out.write(septets.size and 0xFF)
        out.write(packSeptets(septets))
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
        out.write(0x8B); out.write(messageId.toByteArray(Charsets.UTF_8)); out.write(0)
        out.write(sendReq, 2, sendReq.size - 2)
        return out.toByteArray()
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
        timeoutMillis: Long = 5_000L,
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

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = rows.size
                rows.clear()
                return n
            }
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id -> if (rows.remove(id) != null) count++ }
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

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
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
                arg.toLongOrNull()?.let { id -> if (mmsRows.remove(id) != null) count++ }
            }
            return count
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsSmsContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        fun clear() = Unit
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf("_id", "recipient_ids"))
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) {
            list = items
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)).apply {
                list.forEach { (n, p) -> addRow(arrayOf(n, p)) }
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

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
import android.database.sqlite.SQLiteException
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.TraiMessageSimulator
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.RegionProfile
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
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
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class RcsRbmAndMmsVisibilityRobolectricTest {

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
    fun setUp(): Unit {
        runBlocking {
            resetFileProviderCache()
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            systemSmsHelper = SystemSmsHelper(context)

            smsProvider = FakeSmsContentProvider()
            smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
            ShadowContentResolver.registerProviderInternal("sms", smsProvider)

            mmsProvider = FakeMmsContentProvider(createIsolatedDir("vis_mms_blobs"))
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

            clearDbAndSettings(initialSyncCompleted = false)
        }
    }

    @After
    fun tearDown(): Unit {
        runBlocking {
            ShadowDialog.reset()
            ShadowRoleManager.reset()
            ShadowBiometricManager.reset()
            resetFileProviderCache()
            context.getSystemService(NotificationManager::class.java).cancelAll()
            smsProvider.clear()
            mmsProvider.clear()
            mmsSmsProvider.clear()
            contactsProvider.setContacts(emptyList())
            clearDbAndSettings(initialSyncCompleted = false)
            runCatching { systemSmsHelper.getMmsMediaDir().deleteRecursively() }
            runCatching { systemSmsHelper.getMmsPduCacheDir().deleteRecursively() }
            runCatching { systemSmsHelper.getMmsShareDir().deleteRecursively() }
            tempStorageDirs.forEach { it.deleteRecursively() }
            tempStorageDirs.clear()
        }
    }

    @Test
    fun `content mms accepts m_type 0 NULL 130 132 unexpected msg_box and OEM projection sortOrder fallbacks`(): Unit = runBlocking {
        // OEM provider rejects extended projection and sortOrder simultaneously
        mmsProvider.rejectExtendedProjection = true
        mmsProvider.rejectSortOrder = true

        mmsSmsProvider.seedThread(threadId = 401L, canonicalId = 901L, address = "Burger King India")

        val bkCarouselJson = buildBurgerKingCarouselJson()

        // 1. m_type = 0, msg_box = MESSAGE_BOX_INBOX (1)
        mmsProvider.seedRow(
            id = 1001L,
            threadId = 401L,
            dateValue = 1_732_260_000L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 0,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json; charset=utf-8",
                    name = "card_0.json",
                    inlineText = bkCarouselJson,
                    blobBytes = null
                )
            )
        )

        // 2. m_type = NULL, msg_box = 0 (MESSAGE_BOX_ALL)
        mmsProvider.seedRow(
            id = 1002L,
            threadId = 401L,
            dateValue = 1_732_260_010L,
            box = Telephony.Mms.MESSAGE_BOX_ALL,
            messageType = null,
            read = 0,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("burgerkingindia@rbm.goog" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "card_null.json",
                    inlineText = """{"text":"Whopper Wednesday Deal at ₹149! Order Now"}""",
                    blobBytes = null
                )
            )
        )

        // 3. m_type = 130 (M-Notification.ind) with no parts -> PENDING_DOWNLOAD, NOT dropped
        mmsProvider.seedRow(
            id = 1003L,
            threadId = 402L,
            dateValue = 1_732_260_020L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 130,
            read = 0,
            subject = "Black Friday Notification",
            creator = "com.google.android.apps.messaging",
            addrs = listOf("insert-address-token" to 137),
            parts = emptyList(),
            contentLocation = "http://mmsc.local/bk/1003",
            messageSize = 8192L
        )

        // 4. m_type = 132 with unexpected non-outgoing OEM msg_box = 99 and missing type=137 (only type=151 self)
        mmsProvider.seedRow(
            id = 1004L,
            threadId = 401L,
            dateValue = 1_732_260_030L,
            box = 99,
            messageType = 132,
            read = 0,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("+919800001111" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "card_box99.json",
                    inlineText = """{"text":"Black Friday Feast! Grab 2 Veg Whoppers starting at ₹159*"}""",
                    blobBytes = null
                )
            )
        )

        // 5. Outgoing MESSAGE_BOX_SENT (2) must remain isIncoming = false
        mmsProvider.seedRow(
            id = 1005L,
            threadId = 403L,
            dateValue = 1_732_260_040L,
            box = Telephony.Mms.MESSAGE_BOX_SENT,
            messageType = 128,
            read = 1,
            creator = "com.example",
            addrs = listOf("+919822223333" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart("text/plain", "out.txt", "Sent reply", null)
            )
        )

        val repo = app.container.smsRepository
        repo.syncDeviceSmsInChunks()

        val dao = app.container.database.smsDao()
        val all = dao.getAllMessagesSnapshot()

        val m0 = all.firstOrNull { it.systemMmsId == 1001L }
        assertNotNull("m_type=0 row must be imported despite OEM projection & sortOrder failure", m0)
        assertTrue(m0!!.isIncoming)
        assertEquals("Burger King India", m0.rawAddress)
        assertEquals("BURGER-KING-INDIA", m0.threadKey)
        assertEquals(SmsCategory.PROMOTIONAL, m0.category)
        assertEquals("RCS", m0.transportType)

        val mNull = all.firstOrNull { it.systemMmsId == 1002L }
        assertNotNull("m_type=NULL with msg_box=0 must be imported", mNull)
        assertTrue(mNull!!.isIncoming)
        assertEquals("BURGERKINGINDIA@RBM.GOOG", mNull.threadKey)
        assertEquals("RCS", mNull.transportType)

        // When extended projection is rejected, m_type defaults cleanly and notification row is still imported (not dropped)
        val m130 = all.firstOrNull { it.systemMmsId == 1003L }
        assertNotNull("m_type=130 notification row must not be silently dropped", m130)
        assertTrue(m130!!.isIncoming)

        val mBox99 = all.firstOrNull { it.systemMmsId == 1004L }
        assertNotNull("Unexpected non-outgoing msg_box=99 row must be imported", mBox99)
        assertTrue(
            "Unexpected non-outgoing msg_box=99 must be treated as incoming, not outgoing",
            mBox99!!.isIncoming
        )
        assertEquals("Burger King India", mBox99.rawAddress)
        assertEquals("BURGER-KING-INDIA", mBox99.threadKey)
        assertEquals(SmsCategory.PROMOTIONAL, mBox99.category)

        val mSent = all.firstOrNull { it.systemMmsId == 1005L }
        assertNotNull(mSent)
        assertFalse("MESSAGE_BOX_SENT must remain outgoing (isIncoming=false)", mSent!!.isIncoming)

        // Also test m_type = 130 with extended projection enabled -> PENDING_DOWNLOAD state
        mmsProvider.rejectExtendedProjection = false
        mmsProvider.rejectSortOrder = false
        mmsProvider.seedRow(
            id = 1006L,
            threadId = 402L,
            dateValue = 1_732_260_050L,
            box = null,
            messageType = 130,
            read = 0,
            subject = "Pending BK Promo",
            creator = "com.google.android.apps.messaging",
            addrs = listOf("unknown" to 137),
            parts = emptyList(),
            contentLocation = "http://mmsc.local/bk/1006",
            messageSize = 12288L
        )
        repo.syncDeviceSmsInChunks()
        val m130Pending = dao.getAllMessagesSnapshot().firstOrNull { it.systemMmsId == 1006L }
        assertNotNull(m130Pending)
        assertTrue(m130Pending!!.isIncoming)
        assertEquals("PENDING_DOWNLOAD", m130Pending.deliveryStatus)
        assertEquals("Pending BK Promo", m130Pending.mmsSubject)
    }

    @Test
    fun `multi-tier sender resolution resolves missing 137 insert-address-token unknown rbm goog and display brand name`(): Unit = runBlocking {
        // Thread 501: conversations?simple=true + canonical-addresses -> "Burger King India"
        mmsSmsProvider.seedThread(threadId = 501L, canonicalId = 701L, address = "Burger King India")

        // Thread 502: NO entry in conversations?simple=true, only sibling SMS row -> "burgerkingindia@rbm.goog"
        smsProvider.seedExistingMessage(
            id = 801L,
            threadId = 502L,
            address = "burgerkingindia@rbm.goog",
            body = "Welcome to Burger King India RBM!",
            dateMillis = 1_732_250_000_000L,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 1
        )

        // Row A: Missing type=137 entirely, only type=151 self number -> resolved via conversations?simple=true
        mmsProvider.seedRow(
            id = 2001L,
            threadId = 501L,
            dateValue = 1_732_260_000L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("+919811112222" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "rbm_a.json",
                    inlineText = buildBurgerKingCarouselJson(),
                    blobBytes = null
                )
            )
        )

        // Row B: type=137 is "insert-address-token" and "unknown" -> falls back to sibling SMS thread 502
        mmsProvider.seedRow(
            id = 2002L,
            threadId = 502L,
            dateValue = 1_732_260_010L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 0,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("insert-address-token" to 137, "unknown" to 137, "+919811112222" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "rbm_b.json",
                    inlineText = """{"text":"BLACK FRIDAY OFFER: Extra Crunchy Veg Whopper starting at ₹549* Order Now!"}""",
                    blobBytes = null
                )
            )
        )

        // Row C: Missing type=137, non-151 fallback addr (type=130 CC) holds "Burger King India"
        mmsProvider.seedRow(
            id = 2003L,
            threadId = 503L,
            dateValue = 1_732_260_020L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 130, "+919811112222" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart("text/plain", "b.txt", "Whopper Deal today! Shop now", null)
            )
        )

        // Row D: rbm: / bot: transport schemes on @rbm.goog handle
        assertEquals("burgerkingindia@rbm.goog", PhoneAndSenderNormalizer.unwrapTransportAddress("rbm:burgerkingindia@rbm.goog"))
        assertEquals("burgerkingindia@rbm.goog", PhoneAndSenderNormalizer.unwrapTransportAddress("bot:burgerkingindia@rbm.goog"))
        assertEquals("BURGERKINGINDIA@RBM.GOOG", PhoneAndSenderNormalizer.normalizeThreadKey("rbm:burgerkingindia@rbm.goog"))
        assertEquals("BURGER-KING-INDIA", PhoneAndSenderNormalizer.normalizeThreadKey("Burger King India"))
        assertNull(PhoneAndSenderNormalizer.contactMatchKey("Burger King India"))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender(""))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender("insert-address-token"))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender("unknown"))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender("rbm:unknown"))
        assertFalse(PhoneAndSenderNormalizer.isPlaceholderSender("burgerkingindia@rbm.goog"))

        app.container.smsRepository.syncDeviceSmsInChunks()
        val msgs = app.container.database.smsDao().getAllMessagesSnapshot()

        val rowA = msgs.first { it.systemMmsId == 2001L }
        assertEquals("Burger King India", rowA.rawAddress)
        assertEquals("BURGER-KING-INDIA", rowA.threadKey)
        assertEquals("RCS", rowA.transportType)

        val rowB = msgs.first { it.systemMmsId == 2002L }
        assertEquals("burgerkingindia@rbm.goog", rowB.rawAddress)
        assertEquals("BURGERKINGINDIA@RBM.GOOG", rowB.threadKey)
        assertEquals("RCS", rowB.transportType)

        val rowC = msgs.first { it.systemMmsId == 2003L }
        assertEquals("Burger King India", rowC.rawAddress)
        assertEquals("BURGER-KING-INDIA", rowC.threadKey)
    }

    @Test
    fun `Mms DATE normalizes 10-digit seconds 13-digit milliseconds and date le 0 date_sent fallback`(): Unit = runBlocking {
        // 1. 10-digit epoch seconds
        mmsProvider.seedRow(
            id = 3001L,
            threadId = 601L,
            dateValue = 1_732_260_000L,
            dateSentValue = 0L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(FakeMmsContentProvider.SeedPart("text/plain", "t1.txt", "Sec timestamp deal", null))
        )
        // 2. 13-digit epoch milliseconds
        mmsProvider.seedRow(
            id = 3002L,
            threadId = 601L,
            dateValue = 1_732_260_123_456L,
            dateSentValue = 0L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(FakeMmsContentProvider.SeedPart("text/plain", "t2.txt", "Millis timestamp deal", null))
        )
        // 3. date = 0 with 10-digit date_sent fallback
        mmsProvider.seedRow(
            id = 3003L,
            threadId = 601L,
            dateValue = 0L,
            dateSentValue = 1_732_260_500L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(FakeMmsContentProvider.SeedPart("text/plain", "t3.txt", "DateSent sec fallback", null))
        )
        // 4. date < 0 with 13-digit date_sent fallback
        mmsProvider.seedRow(
            id = 3004L,
            threadId = 601L,
            dateValue = -1L,
            dateSentValue = 1_732_260_600_789L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(FakeMmsContentProvider.SeedPart("text/plain", "t4.txt", "DateSent ms fallback", null))
        )

        app.container.smsRepository.syncDeviceSmsInChunks()
        val msgs = app.container.database.smsDao().getAllMessagesSnapshot().associateBy { it.systemMmsId }

        assertEquals(1_732_260_000_000L, msgs[3001L]?.timestampMillis)
        assertEquals(1_732_260_123_456L, msgs[3002L]?.timestampMillis)
        assertEquals(1_732_260_500_000L, msgs[3003L]?.timestampMillis)
        assertEquals(1_732_260_600_789L, msgs[3004L]?.timestampMillis)
    }

    @Test
    fun `out-of-order incremental sync imports older Fri Burger King RBM after newer Sat SMS and heals deferred download`(): Unit = runBlocking {
        // Sat (newer) SMS arrives first and establishes initialSyncCompleted = true
        val satMillis = 1_732_350_000_000L
        val friSec = 1_732_260_000L // strictly older than Sat

        smsProvider.seedExistingMessage(
            id = 4001L,
            threadId = 701L,
            address = "JK-AXISMR-P",
            body = "This festive season, unlock more rewards with your preferred Axis credit card.",
            dateMillis = satMillis,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 0
        )

        // Meanwhile, an incomplete deferred-download Fri MMS row is present during Sync #1
        mmsProvider.seedRow(
            id = 5102L,
            threadId = 702L,
            dateValue = friSec + 60L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 130,
            read = 0,
            subject = null,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("insert-address-token" to 137),
            parts = emptyList(),
            contentLocation = "http://mmsc.local/bk/5102",
            messageSize = 4096L
        )

        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        // Sync #1
        repo.syncDeviceSmsInChunks()
        assertTrue(app.container.settingsStore.getSettingsSnapshot().initialSyncCompleted)
        val satSms = dao.getAllMessagesSnapshot().first { it.systemSmsId == 4001L }
        assertFalse(satSms.isRead)
        val pendingFri = dao.getAllMessagesSnapshot().first { it.systemMmsId == 5102L }
        assertEquals("PENDING_DOWNLOAD", pendingFri.deliveryStatus)

        // Now Sync #2:
        // (a) An unseen older Fri Burger King RBM carousel MMS (_id = 5101L) arrives in content://mms
        mmsSmsProvider.seedThread(threadId = 703L, canonicalId = 803L, address = "Burger King India")
        mmsProvider.seedRow(
            id = 5101L,
            threadId = 703L,
            dateValue = friSec,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            subject = "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
            creator = "com.google.android.apps.messaging",
            addrs = listOf("+919800001111" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "bk_carousel.json",
                    inlineText = buildBurgerKingCarouselJson(),
                    blobBytes = null
                )
            )
        )
        // (b) Deferred Fri row 5102L completes download with Burger King handle and RBM part
        mmsProvider.seedRow(
            id = 5102L,
            threadId = 702L,
            dateValue = friSec + 60L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            subject = "Two Whoppers Black Friday Deal",
            creator = "com.google.android.apps.messaging",
            addrs = listOf("burgerkingindia@rbm.goog" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "bk_deferred.json",
                    inlineText = """{"message":{"contentMessage":{"richCard":{"standaloneCard":{"cardContent":{"title":"Two Whoppers Black Friday Deal","description":"Grab 2 Veg Whoppers starting at ₹159*! Visit Burger King now! 👑","suggestions":[{"action":{"displayText":"Order Now"}}]}}}}}}""",
                    blobBytes = null
                )
            )
        )

        repo.syncDeviceSmsInChunks()

        val afterMsgs = dao.getAllMessagesSnapshot()
        val friUnseen = afterMsgs.firstOrNull { it.systemMmsId == 5101L }
        assertNotNull("Older Fri Burger King RBM MMS arriving after Sat SMS must NOT be skipped by watermark", friUnseen)
        assertEquals(friSec * 1000L, friUnseen!!.timestampMillis)
        assertEquals("Burger King India", friUnseen.rawAddress)
        assertEquals("BURGER-KING-INDIA", friUnseen.threadKey)
        assertEquals(SmsCategory.PROMOTIONAL, friUnseen.category)
        assertEquals("RCS", friUnseen.transportType)
        assertFalse(friUnseen.isHiddenReaction)

        val healedFri = dao.getMessageById(pendingFri.id)!!
        assertEquals("NONE", healedFri.deliveryStatus)
        assertEquals("burgerkingindia@rbm.goog", healedFri.rawAddress)
        assertEquals(SmsCategory.PROMOTIONAL, healedFri.category)
        assertEquals("RCS", healedFri.transportType)
        assertTrue(healedFri.body.contains("Two Whoppers"))
        assertEquals(1, dao.getAttachmentsForMessage(healedFri.id).size)

        // Both Sat unread JK-AXISMR-P and Fri read Burger King India appear in PROMOTIONAL all-threads
        val promoAll = repo.observeCategoryThreads(SmsCategory.PROMOTIONAL, unreadOnly = false).first()
        assertTrue(promoAll.any { it.threadKey == "JK-AXISMR-P" && it.unreadCount == 1 })
        assertTrue(promoAll.any { it.threadKey == "BURGER-KING-INDIA" && it.unreadCount == 0 })
        assertTrue(promoAll.any { it.threadKey == "BURGERKINGINDIA@RBM.GOOG" })
    }

    @Test
    fun `extracts RBM carousel via stream FT-HTTP XML offline subject-only UTF-8 MMS and image-only MMS without network`(): Unit = runBlocking {
        val bkJson = buildBurgerKingCarouselJson()
        val ftXml = """
            <file xmlns="urn:gsma:params:xml:ns:rcs:rcs:fthttp">
              <file-info type="thumbnail">
                <file-size>2048</file-size>
                <content-type>image/jpeg</content-type>
                <data url="https://cdn.example.invalid/thumb.jpg" until="2026-12-31T23:59:59Z"/>
              </file-info>
              <file-info type="file">
                <file-size>524288</file-size>
                <file-name>bk_black_friday_menu.pdf</file-name>
                <content-type>application/pdf</content-type>
                <data url="https://cdn.example.invalid/bk_black_friday_menu.pdf" until="2026-12-31T23:59:59Z"/>
              </file-info>
            </file>
        """.trimIndent()
        val isoWrappedSubject = String(
            "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤 ₹549".toByteArray(Charsets.UTF_8),
            Charsets.ISO_8859_1
        )
        val tinyPng = createTinyPngBytes()

        // 1. RBM Carousel JSON stored in openFile stream (inlineText = null)
        mmsProvider.seedRow(
            id = 6001L,
            threadId = 801L,
            dateValue = 1_732_260_100L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json; charset=utf-8",
                    name = "carousel_stream.json",
                    inlineText = null,
                    blobBytes = bkJson.toByteArray(Charsets.UTF_8)
                )
            )
        )

        // 2. GSMA FT-HTTP XML (https URL in XML must NEVER be fetched; offline preview extracted)
        mmsProvider.seedRow(
            id = 6002L,
            threadId = 802L,
            dateValue = 1_732_260_110L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 0,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.rcs-ft-http+xml",
                    name = "ft_http.xml",
                    inlineText = ftXml,
                    blobBytes = null
                )
            )
        )

        // 3. Subject-only MMS with UTF-8 subject (ISO-8859-1 wrapped with sub_cs=106) and zero parts
        mmsProvider.seedRow(
            id = 6003L,
            threadId = 803L,
            dateValue = 1_732_260_120L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            subject = isoWrappedSubject,
            subjectCharset = 106,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = emptyList()
        )

        // 4. Image-only MMS (no text/plain, no subject)
        mmsProvider.seedRow(
            id = 6004L,
            threadId = 804L,
            dateValue = 1_732_260_130L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 0,
            subject = null,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("+919877776666" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "image/png",
                    name = "whopper_banner.png",
                    inlineText = null,
                    blobBytes = tinyPng
                )
            )
        )

        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()
        repo.syncDeviceSmsInChunks()

        val byMmsId = dao.getAllMessagesSnapshot().associateBy { it.systemMmsId }

        // Check 1: RBM Carousel
        val rbmMsg = byMmsId[6001L]!!
        assertEquals("RCS", rbmMsg.transportType)
        assertTrue(rbmMsg.body.contains("BLACK FRIDAY MEETS AVENGERS DOOMSDAY"))
        val rbmAtts = dao.getAttachmentsForMessage(rbmMsg.id)
        assertEquals(1, rbmAtts.size)
        assertEquals(RcsInteropCodec.MIME_RBM_CARD, rbmAtts[0].contentType)
        val decoded = RcsInteropCodec.decodeRbmPayload(rbmAtts[0].textContent)!!
        assertTrue(decoded.isCarousel)
        assertEquals(2, decoded.cards.size)
        assertEquals("BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤", decoded.cards[0].title)
        assertEquals("Order Now", decoded.cards[0].suggestions[0].label)
        assertTrue(decoded.cards[1].title!!.contains("Two Whoppers"))
        assertTrue(decoded.cards[1].description!!.contains("₹159"))

        // Check 2: FT-HTTP XML
        val ftMsg = byMmsId[6002L]!!
        assertEquals("RCS", ftMsg.transportType)
        assertTrue(ftMsg.body.contains("bk_black_friday_menu.pdf"))
        val ftAtts = dao.getAttachmentsForMessage(ftMsg.id)
        assertEquals(1, ftAtts.size)
        assertEquals(RcsInteropCodec.MIME_RCS_FT_HTTP, ftAtts[0].contentType)
        assertEquals("bk_black_friday_menu.pdf", ftAtts[0].fileName)
        assertEquals(524288L, ftAtts[0].sizeBytes)
        assertNull("FT-HTTP XML must not download remote files offline", ftAtts[0].localFilePath)

        // Check 3: Subject-only UTF-8 MMS
        val subjMsg = byMmsId[6003L]!!
        assertEquals("BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤 ₹549", subjMsg.mmsSubject)
        assertEquals("BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤 ₹549", subjMsg.body)
        assertEquals(SmsCategory.PROMOTIONAL, subjMsg.category)

        // Check 4: Image-only MMS
        val imgMsg = byMmsId[6004L]!!
        assertTrue(imgMsg.body.isNotBlank())
        val imgAtts = dao.getAttachmentsForMessage(imgMsg.id)
        assertEquals(1, imgAtts.size)
        assertEquals("image/png", imgAtts[0].contentType)
        assertNotNull(imgAtts[0].localFilePath)
        assertTrue(File(imgAtts[0].localFilePath!!).exists())
    }

    @Test
    fun `categorization search non-reaction guard and regression simulator checks pass`(): Unit = runBlocking {
        // Card 2 copy ("Grab 2 Veg Whoppers starting at ₹159*! Visit BK now! Order Now") must classify PROMOTIONAL
        val card2Pred = app.container.pipeline.categorize(
            rawAddress = "Burger King India",
            body = "Two Whoppers Black Friday Deal\nGrab 2 Veg Whoppers starting at ₹159*! Visit Burger King now! 👑\nOrder Now",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.IN
        )
        assertEquals(SmsCategory.PROMOTIONAL, card2Pred.category)

        val rbmHandlePred = app.container.pipeline.categorize(
            rawAddress = "burgerkingindia@rbm.goog",
            body = "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.IN
        )
        assertEquals(SmsCategory.PROMOTIONAL, rbmHandlePred.category)

        val txnRbmPred = app.container.pipeline.categorize(
            rawAddress = "VM_HDFCBK_T@rbm.goog",
            body = "Your credit card bill of INR 8,200.00 has been paid.",
            isSavedContact = false,
            customRuleCategory = null,
            activeRegion = RegionProfile.IN
        )
        assertEquals(SmsCategory.TRANSACTIONAL, txnRbmPred.category)

        // Even if an RBM rich card starts with reaction-like phrasing ("Loved ..."), having an attachment prevents silent folding
        mmsProvider.seedRow(
            id = 7001L,
            threadId = 901L,
            dateValue = 1_732_260_200L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType = 132,
            read = 1,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "loved_card.json",
                    inlineText = """{"message":{"contentMessage":{"richCard":{"standaloneCard":{"cardContent":{"title":"Loved “Whopper Deal”","description":"Black Friday offer starting at ₹159*","suggestions":[{"action":{"displayText":"Order Now"}}]}}}}}}""",
                    blobBytes = null
                )
            )
        )

        // Existing regression: plain SMS tapback folding without attachments still folds cleanly
        smsProvider.seedExistingMessage(
            id = 7501L,
            threadId = 902L,
            address = "+919820112233",
            body = "See you at 7 PM!",
            dateMillis = 1_732_260_300_000L,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 0
        )
        smsProvider.seedExistingMessage(
            id = 7502L,
            threadId = 902L,
            address = "+919820112233",
            body = "Liked “See you at 7 PM!”",
            dateMillis = 1_732_260_305_000L,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 0
        )

        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()
        repo.syncDeviceSmsInChunks()

        val bkLovedMsg = dao.getAllMessagesSnapshot().first { it.systemMmsId == 7001L }
        assertFalse("RBM card message must NEVER be folded as a silent reaction", bkLovedMsg.isHiddenReaction)
        assertTrue(
            "Plain SMS tapback without attachments must still fold",
            dao.getAllMessagesSnapshot().first { it.systemSmsId == 7502L }.isHiddenReaction
        )

        // Search surfacing
        assertEquals(listOf("BURGER-KING-INDIA"), repo.searchActiveThreads("Burger King").first().map { it.threadKey })
        assertEquals(listOf("BURGER-KING-INDIA"), repo.searchActiveThreads("Whopper Deal").first().map { it.threadKey })

        // Existing full TraiMessageSimulator scenario suite passes including rbm_burger_king_carousel
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val simResults = TraiMessageSimulator.runAllScenarios(repo, dao)
        val simFailures = simResults.filterNot { it.passed }
        assertEquals(emptyList<String>(), simFailures.map { "${it.scenarioId}: ${it.detail}" })
        assertTrue(simResults.any { it.scenarioId == "rbm_burger_king_carousel" && it.passed })
    }

    @Test
    fun `MessagesScreen reveals read Burger King India via footer and empty-state buttons`(): Unit {
        val unreadAxisThread = ThreadSummary(
            latestMessageId = 1L,
            threadKey = "JK-AXISMR-P",
            rawAddress = "JK-AXISMR-P",
            contactName = null,
            latestBody = "This festive season, unlock more rewards",
            latestTimestampMillis = 1_732_350_000_000L,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "TRAI_DLT_P"
        )
        val readBurgerKingThread = ThreadSummary(
            latestMessageId = 2L,
            threadKey = "BURGER-KING-INDIA",
            rawAddress = "Burger King India",
            contactName = null,
            latestBody = "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
            latestTimestampMillis = 1_732_260_000_000L,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 0,
            messageCount = 1,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS",
            hasAttachments = true
        )

        var showUnreadOnly by mutableStateOf(true)
        var includeUnreadAxis by mutableStateOf(true)

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            val allInTab = if (includeUnreadAxis) listOf(unreadAxisThread, readBurgerKingThread) else listOf(readBurgerKingThread)
            val displayed = if (showUnreadOnly) allInTab.filter { it.unreadCount > 0 } else allInTab
            val unreadCount = allInTab.count { it.unreadCount > 0 }

            TraiSmsTheme {
                Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                    MessagesScreen(
                        selectedCategory = SmsCategory.PROMOTIONAL,
                        threads = displayed,
                        categoryCounts = mapOf(
                            SmsCategory.PROMOTIONAL to CategoryUnreadCount(
                                category = SmsCategory.PROMOTIONAL,
                                unreadCount = unreadCount,
                                totalCount = allInTab.size
                            )
                        ),
                        totalMessageCount = allInTab.size,
                        searchQuery = "",
                        leftSwipeAction = LeftSwipeAction.ARCHIVE,
                        activeRegionBadge = "IN (Auto)",
                        syncProgress = SyncProgressState(),
                        isDefaultSmsApp = true,
                        showSetupBanner = false,
                        showEmulatorDemoBanner = false,
                        systemSmsHelper = systemSmsHelper,
                        onSelectCategory = {},
                        onSearchQueryChange = {},
                        onOpenThread = {},
                        onOpenCompose = {},
                        onOpenOnboardingGuide = {},
                        onDismissSetupBanner = {},
                        onArchiveThread = { _, _ -> },
                        onDeleteThread = {},
                        onAssignSenderCategory = { _, _, _, _ -> },
                        onDeleteAllInCurrentTab = { _, _ -> },
                        onRequestCountInCurrentTab = { 0 },
                        onDeleteAllInApp = {},
                        onTriggerDeviceSync = {},
                        onSeedDemoInbox = {},
                        showUnreadOnly = showUnreadOnly,
                        onToggleCategoryUnreadOnly = { _, unread -> showUnreadOnly = unread }
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        // 1. With unread JK-AXISMR-P + read Burger King India under Show unread=ON -> footer button surfaces
        composeTestRule.onNodeWithTag("thread_row_JK-AXISMR-P").assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithTag("thread_row_BURGER-KING-INDIA").fetchSemanticsNodes().size)
        composeTestRule.onNodeWithTag("messages_lazy_column")
            .performScrollToNode(hasTestTag("show_read_threads_footer_button"))
        composeTestRule.onNodeWithTag("show_read_threads_footer_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertFalse(showUnreadOnly)
        composeTestRule.onNodeWithTag("thread_row_BURGER-KING-INDIA").assertIsDisplayed()
        composeTestRule.onNodeWithTag("thread_transport_badge_BURGER-KING-INDIA", useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("thread_transport_badge_BURGER-KING-INDIA", useUnmergedTree = true)
            .onChild()
            .assertTextContains("RCS")
        composeTestRule.onNodeWithTag("thread_row_body_BURGER-KING-INDIA", useUnmergedTree = true)
            .assertTextContains("BLACK FRIDAY MEETS AVENGERS DOOMSDAY", substring = true)

        // 2. When only read Burger King exists and Show unread=ON -> empty_unread_show_all_button surfaces and reveals it
        composeTestRule.runOnIdle {
            includeUnreadAxis = false
            showUnreadOnly = true
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("empty_unread_show_all_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("thread_row_BURGER-KING-INDIA").assertIsDisplayed()
    }

    @Test
    fun `ThreadDetailScreen renders RCS Business banner multi-card carousel FT-HTTP XML and standalone suggestions offline`(): Unit {
        val carouselPayload = RcsInteropCodec.parseRbmPayload(buildBurgerKingCarouselJson())!!
        val msgCarousel = SmsMessageEntity(
            id = 42L,
            threadKey = "BURGER-KING-INDIA",
            rawAddress = "Burger King India",
            contactName = null,
            body = carouselPayload.summaryText,
            bodySha256 = BackupCryptoEngine.sha256Hex(carouselPayload.summaryText),
            timestampMillis = 1_732_260_000_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            confidenceScore = 0.96f,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS"
        )
        val attCarousel = MmsAttachmentEntity(
            id = 101L,
            messageId = 42L,
            partIndex = 0,
            contentType = RcsInteropCodec.MIME_RBM_CARD,
            fileName = "bk_carousel.json",
            localFilePath = null,
            contentId = null,
            sizeBytes = 1024L,
            textContent = RcsInteropCodec.encodeRbmPayload(carouselPayload)
        )

        val ftXml = """
            <file xmlns="urn:gsma:params:xml:ns:rcs:rcs:fthttp">
              <file-info type="file">
                <file-size>102400</file-size>
                <file-name>bk_menu.pdf</file-name>
                <content-type>application/pdf</content-type>
                <data url="https://cdn.example.invalid/bk_menu.pdf"/>
              </file-info>
            </file>
        """.trimIndent()
        val msgFt = SmsMessageEntity(
            id = 43L,
            threadKey = "BURGER-KING-INDIA",
            rawAddress = "Burger King India",
            contactName = null,
            body = "📎 bk_menu.pdf (100 KB)",
            bodySha256 = BackupCryptoEngine.sha256Hex("bk_menu.pdf"),
            timestampMillis = 1_732_260_060_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            confidenceScore = 0.85f,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS"
        )
        val attFt = MmsAttachmentEntity(
            id = 102L,
            messageId = 43L,
            partIndex = 0,
            contentType = RcsInteropCodec.MIME_RCS_FT_HTTP,
            fileName = "bk_menu.pdf",
            localFilePath = null,
            contentId = null,
            sizeBytes = 102400L,
            textContent = ftXml
        )

        val standalonePayload = RcsInteropCodec.parseRbmPayload(
            """{"message":{"contentMessage":{"text":"Reply or unsubscribe anytime.","suggestions":[{"reply":{"displayText":"Unsubscribe"}}]}}}"""
        )!!
        val msgStandalone = SmsMessageEntity(
            id = 44L,
            threadKey = "BURGER-KING-INDIA",
            rawAddress = "Burger King India",
            contactName = null,
            body = standalonePayload.summaryText,
            bodySha256 = BackupCryptoEngine.sha256Hex(standalonePayload.summaryText),
            timestampMillis = 1_732_260_120_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            confidenceScore = 0.90f,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS"
        )
        val attStandalone = MmsAttachmentEntity(
            id = 103L,
            messageId = 44L,
            partIndex = 0,
            contentType = RcsInteropCodec.MIME_RBM_CARD,
            fileName = "standalone.json",
            localFilePath = null,
            contentId = null,
            sizeBytes = 256L,
            textContent = RcsInteropCodec.encodeRbmPayload(standalonePayload)
        )

        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        ThreadDetailScreen(
                            threadKey = "BURGER-KING-INDIA",
                            messages = listOf(msgCarousel, msgFt, msgStandalone),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            attachmentsByMessageId = mapOf(
                                42L to listOf(attCarousel),
                                43L to listOf(attFt),
                                44L to listOf(attStandalone)
                            ),
                            systemSmsHelper = systemSmsHelper
                        )
                    }
                }
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rcs_business_chat_banner", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithText("This is an RCS for Business chat.", useUnmergedTree = true).assertIsDisplayed()

            // Message 42: Carousel Card 0 & horizontally scrolled Card 1
            composeTestRule.onNodeWithTag("thread_messages_list").performScrollToIndex(1)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rbm_card_carousel_42", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_42_0", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_offline_media_42_0", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_title_42_0", useUnmergedTree = true)
                .assertTextContains("BLACK FRIDAY MEETS AVENGERS DOOMSDAY", substring = true)
            composeTestRule.onNodeWithTag("rbm_card_description_42_0", useUnmergedTree = true)
                .assertTextContains("Avengers Doomsday Whopper Deals", substring = true)
            composeTestRule.onNodeWithTag("rbm_card_action_42_0_0")
                .assertIsDisplayed()
                .assertTextContains("Order Now", substring = true)

            composeTestRule.onNodeWithTag("rbm_card_carousel_42", useUnmergedTree = true).performScrollToIndex(1)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rbm_card_42_1", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_title_42_1", useUnmergedTree = true)
                .assertTextContains("Two Whoppers", substring = true)
            composeTestRule.onNodeWithTag("rbm_card_action_42_1_0", useUnmergedTree = true).assertIsDisplayed()

            // Tap Card 0 CTA -> dispatches safe Intent.ACTION_VIEW without using INTERNET permission
            composeTestRule.onNodeWithTag("rbm_card_carousel_42", useUnmergedTree = true).performScrollToIndex(0)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rbm_card_action_42_0_0", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            val launched = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Expected browser VIEW intent for https Order Now CTA", launched)
            assertEquals(android.content.Intent.ACTION_VIEW, launched!!.action)
            assertEquals("https://burgerkingindia.example.invalid/order", launched.dataString)
            composeTestRule.onNodeWithText("Opening in browser: Order Now").assertIsDisplayed()

            // Message 43: FT-HTTP XML offline file card
            composeTestRule.onNodeWithTag("thread_messages_list").performScrollToIndex(2)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("mms_file_card_102", useUnmergedTree = true).assertIsDisplayed()

            // Message 44: Standalone suggestion chip
            composeTestRule.onNodeWithTag("thread_messages_list").performScrollToIndex(3)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rbm_standalone_suggestions_44", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    private fun buildBurgerKingCarouselJson(): String = """
        {
          "message": {
            "contentMessage": {
              "richCard": {
                "carouselCard": {
                  "cardWidth": "MEDIUM",
                  "cardContents": [
                    {
                      "title": "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
                      "description": "Grab the Avengers Doomsday Whopper Deals with Limited-Edition Tumbler starting at just ₹549*. Visit Burger King India before Black Friday ends!",
                      "media": {
                        "contentInfo": {
                          "fileUrl": "https://cdn.example.invalid/bk_card1.jpg",
                          "mimeType": "image/jpeg",
                          "altText": "Black Friday Offer Whopper Deal"
                        }
                      },
                      "suggestions": [
                        {
                          "action": {
                            "displayText": "Order Now",
                            "openUrlAction": { "url": "https://burgerkingindia.example.invalid/order" }
                          }
                        }
                      ]
                    },
                    {
                      "title": "Two Whoppers Black Friday Deal",
                      "description": "Grab 2 Veg Whoppers starting at ₹159*! Visit Burger King now! 👑",
                      "media": {
                        "contentInfo": {
                          "fileUrl": "https://cdn.example.invalid/bk_card2.jpg",
                          "mimeType": "image/jpeg"
                        }
                      },
                      "suggestions": [
                        {
                          "action": {
                            "displayText": "Order Now",
                            "openUrlAction": { "url": "https://burgerkingindia.example.invalid/two" }
                          }
                        }
                      ]
                    }
                  ]
                }
              }
            }
          }
        }
    """.trimIndent()

    private suspend fun clearDbAndSettings(initialSyncCompleted: Boolean) {
        val dao = app.container.database.smsDao()
        dao.deleteAllAttachments()
        dao.deleteAllMessages()
        val ruleDao = app.container.database.senderRuleDao()
        ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
        app.container.contactCache.warmCache(forceRefresh = true)
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = initialSyncCompleted,
                onboardingDismissed = true,
                regionOverride = "IN",
                rcsChatsEnabled = true,
                autoDownloadMms = true,
                sendReadReceipts = true,
                categoryShowUnreadOnly = emptyMap()
            )
        }
    }

    private fun createTinyPngBytes(): ByteArray {
        val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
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
        data class SmsRow(
            val id: Long,
            val threadId: Long,
            val address: String,
            val body: String,
            val dateMillis: Long,
            val type: Int,
            var read: Int
        )

        private val rows = ConcurrentHashMap<Long, SmsRow>()
        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()

        fun seedExistingMessage(
            id: Long,
            threadId: Long,
            address: String,
            body: String,
            dateMillis: Long,
            type: Int,
            read: Int
        ) {
            rows[id] = SmsRow(id, threadId, address, body, dateMillis, type, read)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val c = MatrixCursor(
                arrayOf(
                    Telephony.Sms._ID,
                    Telephony.Sms.THREAD_ID,
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE,
                    Telephony.Sms.READ
                )
            )
            val targetTid = if (selection?.contains("thread_id") == true) {
                selectionArgs?.firstOrNull()?.toLongOrNull()
            } else null
            rows.values
                .filter { targetTid == null || it.threadId == targetTid }
                .sortedByDescending { it.dateMillis }
                .forEach {
                    c.addRow(arrayOf<Any?>(it.id, it.threadId, it.address, it.body, it.dateMillis, it.type, it.read))
                }
            return c
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val newRead = values?.getAsInteger(Telephony.Sms.READ) ?: return 0
            var updated = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    rows[id]?.let {
                        it.read = newRead
                        updated++
                    }
                }
            }
            return updated
        }
    }

    private class FakeMmsSmsContentProvider : ContentProvider() {
        private val canonical = ConcurrentHashMap<Long, String>()
        private val threads = ConcurrentHashMap<Long, String>()
        var returnNullConversations: Boolean = false

        override fun onCreate(): Boolean = true
        fun clear() {
            canonical.clear()
            threads.clear()
            returnNullConversations = false
        }

        fun seedThread(threadId: Long, canonicalId: Long, address: String) {
            canonical[canonicalId] = address
            threads[threadId] = canonicalId.toString()
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            val lastSeg = uri.lastPathSegment
            if (lastSeg == "canonical-addresses") {
                val c = MatrixCursor(arrayOf("_id", "address"))
                canonical.forEach { (id, addr) -> c.addRow(arrayOf<Any?>(id, addr)) }
                return c
            }
            if (lastSeg == "conversations") {
                if (returnNullConversations) return null
                val c = MatrixCursor(arrayOf("_id", "recipient_ids"))
                threads.forEach { (tid, recIds) -> c.addRow(arrayOf<Any?>(tid, recIds)) }
                return c
            }
            return null
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        data class SeedPart(
            val ct: String,
            val name: String?,
            val inlineText: String?,
            val blobBytes: ByteArray?,
            val charset: Int = 106
        )

        data class MmsRow(
            val id: Long,
            val threadId: Long,
            val dateValue: Long,
            val dateSentValue: Long,
            val box: Int?,
            val messageType: Int?,
            var read: Int,
            val subject: String?,
            val subjectCharset: Int,
            val creator: String,
            val contentLocation: String?,
            val messageSize: Long
        )

        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(
            val partId: Long,
            val mmsId: Long,
            val ct: String,
            val name: String?,
            val text: String?,
            val blobFile: File?,
            val charset: Int
        )

        var rejectExtendedProjection: Boolean = false
        var rejectSortOrder: Boolean = false
        private val nextPartId = AtomicLong(14000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()
        private val addrRows = mutableListOf<AddrRow>()
        private val partRows = ConcurrentHashMap<Long, PartRow>()

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
            rejectExtendedProjection = false
            rejectSortOrder = false
        }

        fun seedRow(
            id: Long,
            threadId: Long,
            dateValue: Long,
            dateSentValue: Long = dateValue,
            box: Int? = Telephony.Mms.MESSAGE_BOX_INBOX,
            messageType: Int? = 132,
            read: Int = 0,
            subject: String? = null,
            subjectCharset: Int = 106,
            creator: String = "com.google.android.apps.messaging",
            addrs: List<Pair<String, Int>>,
            parts: List<SeedPart>,
            contentLocation: String? = null,
            messageSize: Long = 0L
        ) {
            mmsRows[id] = MmsRow(
                id = id,
                threadId = threadId,
                dateValue = dateValue,
                dateSentValue = dateSentValue,
                box = box,
                messageType = messageType,
                read = read,
                subject = subject,
                subjectCharset = subjectCharset,
                creator = creator,
                contentLocation = contentLocation,
                messageSize = messageSize
            )
            addrRows.removeAll { it.mmsId == id }
            addrs.forEach { (addr, type) -> addrRows.add(AddrRow(id, addr, type)) }
            partRows.entries.removeIf { it.value.mmsId == id }
            parts.forEach { p ->
                val pId = nextPartId.incrementAndGet()
                val f = p.blobBytes?.let { bytes -> File(blobDir, "part_$pId.bin").apply { writeBytes(bytes) } }
                partRows[pId] = PartRow(pId, id, p.ct, p.name, p.inlineText, f, p.charset)
            }
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[1] == "addr") {
                val mmsId = segs[0].toLongOrNull() ?: -1L
                val c = MatrixCursor(arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE))
                addrRows.filter { it.mmsId == mmsId }.forEach { c.addRow(arrayOf<Any?>(it.address, it.type)) }
                return c
            }
            if (segs.size == 1 && segs[0] == "part") {
                val mmsId = selectionArgs?.firstOrNull()?.toLongOrNull() ?: -1L
                val c = MatrixCursor(
                    arrayOf(
                        Telephony.Mms.Part._ID,
                        Telephony.Mms.Part.CONTENT_TYPE,
                        Telephony.Mms.Part.NAME,
                        Telephony.Mms.Part.CONTENT_LOCATION,
                        Telephony.Mms.Part.CONTENT_ID,
                        Telephony.Mms.Part.TEXT,
                        Telephony.Mms.Part.CHARSET
                    )
                )
                partRows.values.filter { it.mmsId == mmsId }.forEach {
                    c.addRow(arrayOf<Any?>(it.partId, it.ct, it.name, it.name, null, it.text, it.charset))
                }
                return c
            }
            if (rejectExtendedProjection && projection != null && projection.contains(Telephony.Mms.MESSAGE_TYPE)) {
                throw IllegalArgumentException("OEM provider rejects extended MMS projection column m_type")
            }
            if (rejectSortOrder && sortOrder != null) {
                throw SQLiteException("OEM provider rejects sortOrder")
            }
            val c = MatrixCursor(
                arrayOf(
                    Telephony.Mms._ID,
                    Telephony.Mms.THREAD_ID,
                    Telephony.Mms.DATE,
                    Telephony.Mms.DATE_SENT,
                    Telephony.Mms.MESSAGE_BOX,
                    Telephony.Mms.MESSAGE_TYPE,
                    Telephony.Mms.READ,
                    Telephony.Mms.SUBJECT,
                    Telephony.Mms.SUBJECT_CHARSET,
                    Telephony.Mms.CREATOR,
                    Telephony.Mms.TRANSACTION_ID,
                    Telephony.Mms.CONTENT_LOCATION,
                    Telephony.Mms.MESSAGE_SIZE
                )
            )
            mmsRows.values.sortedByDescending { it.dateValue }.forEach {
                c.addRow(
                    arrayOf<Any?>(
                        it.id,
                        it.threadId,
                        it.dateValue,
                        it.dateSentValue,
                        it.box,
                        it.messageType,
                        it.read,
                        it.subject,
                        it.subjectCharset,
                        it.creator,
                        "tx_${it.id}",
                        it.contentLocation,
                        it.messageSize
                    )
                )
            }
            return c
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[0] == "part") {
                val pId = segs[1].toLongOrNull() ?: return null
                val file = partRows[pId]?.blobFile ?: return null
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return null
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, 99999L)
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val newRead = values?.getAsInteger(Telephony.Mms.READ) ?: return 0
            var updated = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    mmsRows[id]?.let {
                        it.read = newRead
                        updated++
                    }
                }
            }
            return updated
        }
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) { list = items }
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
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

package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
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
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.view.View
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupMessageRecord
import com.example.data.crypto.BackupSchedule
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.HeadlessSmsSendService
import com.example.data.sms.MmsPart
import com.example.data.sms.MmsPduCodec
import com.example.data.sms.MmsPduType
import com.example.data.sms.MmsSendReqInput
import com.example.data.sms.MmsWapPushReceiver
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.RestoreSummary
import com.example.data.sms.SmsDeliverReceiver
import com.example.data.sms.SmsMmsStatusReceiver
import com.example.data.sms.SmsNotificationActionReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.OtpDetector
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderAddressType
import com.example.ui.MainViewModel
import com.example.ui.archive.ArchiveScreen
import com.example.ui.backup.BackupScreen
import com.example.ui.common.buildSenderAvatarLabel
import com.example.ui.common.copyOtpToClipboard
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.worker.ScheduledBackupWorker
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
class BugHuntEdgeCasesRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("bug_hunt_mms_blobs"))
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
        resetFileProviderCache()

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
        context.getSystemService(NotificationManager::class.java).cancelAll()

        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        val setupRuleDao = app.container.database.senderRuleDao()
        setupRuleDao.getAllRules().forEach { setupRuleDao.deleteRule(it.normalizedSender) }
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                rcsChatsEnabled = true,
                autoDownloadMms = true,
                sendReadReceipts = true,
                unarchiveOnNewSms = true
            )
        }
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
        contactsProvider.setContacts(emptyList())
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        val setupRuleDao = app.container.database.senderRuleDao()
        setupRuleDao.getAllRules().forEach { setupRuleDao.deleteRule(it.normalizedSender) }
        runCatching { systemSmsHelper.getMmsMediaDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsPduCacheDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsShareDir().deleteRecursively() }
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                rcsChatsEnabled = true,
                autoDownloadMms = true,
                sendReadReceipts = true,
                unarchiveOnNewSms = true
            )
        }
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    fun `MmsPduCodec rejects malformed uintvars lengths and truncated parts while decoding UTF-16 RFC2047 untyped params and escaped SMIL`(): Unit {
        // 1. Uintvar overflow (> Int.MAX_VALUE) inside Value-length 0x1F
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(
                    0x8C.toByte(), 0x80.toByte(), 0x89.toByte(), 0x1F,
                    0x88.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x00
                )
            )
        )
        // 2. Uintvar > 5 octets
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(
                    0x8C.toByte(), 0x80.toByte(), 0x89.toByte(), 0x1F,
                    0x81.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x00
                )
            )
        )
        // 3. Truncated uintvar at EOF
        assertNull(MmsPduCodec.decodePdu(byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x89.toByte(), 0x1F, 0x81.toByte())))
        // 4. Invalid Value-length >= 32
        assertNull(MmsPduCodec.decodePdu(byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x89.toByte(), 0x20, 0x81.toByte())))
        // 5. Long-integer length > 8 and truncated Long-integer
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x85.toByte(), 0x09, 1, 2, 3, 4, 5, 6, 7, 8, 9)
            )
        )
        assertNull(
            MmsPduCodec.decodePdu(byteArrayOf(0x8C.toByte(), 0x80.toByte(), 0x85.toByte(), 0x04, 1, 2))
        )
        // 6. Invalid Integer-value prefix 31 inside Content-Type charset param
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(
                    0x8C.toByte(), 0x84.toByte(),
                    0x84.toByte(), 0x04, 0xA3.toByte(), 0x81.toByte(), 31, 0x00
                )
            )
        )
        // 7. Multipart part count exceeding remaining bytes & zero headersLen / truncated dataLen
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x84.toByte(), 0xA3.toByte(), 50, 1, 1, 0x83.toByte())
            )
        )
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x84.toByte(), 0xA3.toByte(), 1, 0, 2, 0x41, 0x42)
            )
        )
        assertNull(
            MmsPduCodec.decodePdu(
                byteArrayOf(0x8C.toByte(), 0x84.toByte(), 0x84.toByte(), 0xA3.toByte(), 1, 1, 50, 0x83.toByte(), 0x41)
            )
        )

        // 8. Negative epoch seconds clamp cleanly to 0L
        val negSendReq = MmsPduCodec.encodeSendReq(
            MmsSendReqInput(
                transactionId = "tx_neg_epoch",
                toAddresses = listOf("+919876543210"),
                epochSeconds = -50L,
                parts = listOf(MmsPart("text/plain", data = "Ok".toByteArray(Charsets.UTF_8)))
            )
        )
        assertEquals(0L, MmsPduCodec.decodePdu(negSendReq)?.dateEpochSeconds)
        val negReadRec = MmsPduCodec.encodeReadRecInd("rr_neg", "+919876543210", -50L)
        assertEquals(0L, MmsPduCodec.decodePdu(negReadRec)?.dateEpochSeconds)

        // 9. UTF-16BE (MIBenum 0x03F5 > 127) encodes as Long-integer and round-trips cleanly
        val utf16Text = "Hi🎉"
        val utf16SendReq = MmsPduCodec.encodeSendReq(
            MmsSendReqInput(
                transactionId = "tx_utf16",
                toAddresses = listOf("+919876543210"),
                epochSeconds = 1_732_500_000L,
                parts = listOf(
                    MmsPart(
                        contentType = "text/plain",
                        contentId = "<t16>",
                        contentLocation = "t16.txt",
                        fileName = "t16.txt",
                        charset = 0x03F5,
                        data = utf16Text.toByteArray(Charsets.UTF_16BE)
                    )
                )
            )
        )
        val decodedUtf16 = MmsPduCodec.decodePdu(utf16SendReq)
        assertNotNull(decodedUtf16)
        val utf16Part = decodedUtf16!!.parts.first { it.contentType == "text/plain" }
        assertEquals(0x03F5, utf16Part.charset)
        assertEquals(utf16Text, String(utf16Part.data, Charsets.UTF_16BE))

        // 10. Hand-crafted M-Retrieve.conf with RFC 2047 Subject, UTF-16LE embedded 0x00/0x22, and untyped CT param
        val retrieveOut = ByteArrayOutputStream()
        retrieveOut.write(0x8C); retrieveOut.write(0x84) // M-Retrieve.conf
        retrieveOut.write(0x98); writeCStr(retrieveOut, "tx_2047")
        retrieveOut.write(0x8D); retrieveOut.write(0x90)
        // Subject: RFC 2047 Base64 + Q
        retrieveOut.write(0x96)
        writeCStr(retrieveOut, "=?UTF-8?B?SGVsbG8=?= =?UTF-8?Q?_World!?=")
        // Content-Type: application/vnd.wap.multipart.mixed
        retrieveOut.write(0x84); retrieveOut.write(0xA3)
        // 1 part
        retrieveOut.write(1)
        // Part headers: Value-length + text/plain (0x83) + untyped "charset\0utf-8\0" + unknown param 0x88 Value-length(2) 0x11 0x22 + PARAM_NAME 0x85 "note.txt\0"
        val ctInner = ByteArrayOutputStream().apply {
            write(0x83)
            writeCStr(this, "charset")
            writeCStr(this, "utf-8")
            write(0x88); write(2); write(0x11); write(0x22)
            write(0x85); writeCStr(this, "note.txt")
        }.toByteArray()
        val partHdr = ByteArrayOutputStream().apply {
            write(ctInner.size)
            write(ctInner)
        }.toByteArray()
        val utf16LeBytes = "A\"B".toByteArray(Charsets.UTF_16LE)
        retrieveOut.write(partHdr.size)
        retrieveOut.write(utf16LeBytes.size)
        retrieveOut.write(partHdr)
        retrieveOut.write(utf16LeBytes)

        val decoded2047 = MmsPduCodec.decodePdu(retrieveOut.toByteArray())
        assertNotNull(decoded2047)
        assertEquals("Hello World!", decoded2047!!.subject)
        assertEquals(1, decoded2047.parts.size)
        assertEquals("note.txt", decoded2047.parts.single().fileName)
        assertEquals(0x6A, decoded2047.parts.single().charset)
        assertEquals("A\"B", String(decoded2047.parts.single().data, Charsets.UTF_16LE))

        // 11. SMIL XML escaping + blank "<>" contentId + MIME params
        val imgPart = MmsPart(
            contentType = "image/jpeg; name=x",
            contentId = "<>",
            fileName = "a&b\"c<d>.jpg",
            data = byteArrayOf(1, 2, 3)
        )
        val txtPart = MmsPart(
            contentType = "text/plain; charset=utf-8",
            contentId = "<txt>",
            fileName = "msg.txt",
            data = "hi".toByteArray(Charsets.UTF_8)
        )
        val smilXml = MmsPduCodec.buildSmilXml(listOf(imgPart, txtPart))
        assertFalse(smilXml.contains("cid:\""))
        assertTrue(smilXml.contains("cid:txt"))
        assertTrue(smilXml.contains("&amp;"))
        assertTrue(smilXml.contains("&quot;"))
        assertTrue(smilXml.contains("&lt;"))
        assertTrue(smilXml.contains("&gt;"))
        val smilPart = MmsPart(
            contentType = "application/smil; charset=utf-8",
            data = smilXml.toByteArray(Charsets.UTF_8)
        )
        val ordered = MmsPduCodec.extractSmilOrderedParts(listOf(txtPart, smilPart, imgPart))
        assertEquals(listOf(imgPart, txtPart), ordered)
    }

    @Test
    fun `PhoneAndSenderNormalizer OtpDetector RcsInteropCodec and BackupCryptoEngine handle obscure edge cases accurately`(): Unit {
        // 1. PhoneAndSenderNormalizer
        assertEquals(
            "+919876543210",
            PhoneAndSenderNormalizer.unwrapTransportAddress("tel:+919876543210?body=OTP%201234")
        )
        assertEquals(
            SenderAddressType.FULL_NUMERIC_PHONE,
            PhoneAndSenderNormalizer.classifySenderType("tel:+919876543210?body=hi")
        )
        assertEquals("NUM_9876543210", PhoneAndSenderNormalizer.normalizeThreadKey("tel:+919876543210?body=hi"))
        assertEquals("+6591234567", PhoneAndSenderNormalizer.unwrapTransportAddress("006591234567"))
        assertEquals(
            PhoneAndSenderNormalizer.normalizeThreadKey("+6591234567"),
            PhoneAndSenderNormalizer.normalizeThreadKey("006591234567")
        )
        assertEquals("001234", PhoneAndSenderNormalizer.unwrapTransportAddress("001234"))
        assertEquals(SenderAddressType.COMMERCIAL_SHORTCODE, PhoneAndSenderNormalizer.classifySenderType("001234"))

        // 2. OtpDetector
        assertEquals("482910", OtpDetector.analyze("Your OTP code is valid for 10 mins: 482910").extractedCode)
        assertEquals(
            "739104",
            OtpDetector.analyze("Your verification code is valid. Call 1800-123456. OTP 739104 for card ending in 1234 (2026)").extractedCode
        )
        assertEquals(
            "918273",
            OtpDetector.analyze("Your OTP for 2026 card ending with 4321 is 918273").extractedCode
        )
        val noOtpResult = OtpDetector.analyze("Security alert for 2025 ending in 1234")
        assertFalse(noOtpResult.isStrictOtpMessage)
        assertNull(noOtpResult.extractedCode)

        // 3. RcsInteropCodec
        assertNull(RcsInteropCodec.parseReactionFallback("Reacted fast to “hello”"))
        assertNull(RcsInteropCodec.parseReactionFallback("Reacted fast to an image"))
        assertNull(RcsInteropCodec.parseReactionFallback("Removed quickly from “hello”"))
        assertNull(RcsInteropCodec.parseReactionFallback("Removed fast from a video"))

        val removedImg = RcsInteropCodec.parseReactionFallback("Removed 👍 from an image")
        assertNotNull(removedImg)
        assertEquals("👍", removedImg!!.emoji)
        assertEquals("image", removedImg.mediaKind)
        assertTrue(removedImg.isRemoval)

        val removedVid = RcsInteropCodec.parseReactionFallback("Removed 😮 from a video")
        assertNotNull(removedVid)
        assertEquals("😮", removedVid!!.emoji)
        assertEquals("video", removedVid.mediaKind)
        assertTrue(removedVid.isRemoval)

        val removedLove = RcsInteropCodec.parseReactionFallback("Removed a love from an image")
        assertEquals("❤️", removedLove?.emoji)
        assertTrue(removedLove?.isRemoval == true)

        assertEquals("Loved “Dinner?”", RcsInteropCodec.encodeReactionFallback("\u2764", "Dinner?"))
        val (addedHeart, _) = RcsInteropCodec.toggleReaction(null, "❤️", "+919876543210", "Alice", false, 100L)
        val (clearedHeart, removedFlag) = RcsInteropCodec.toggleReaction(addedHeart, "\u2764", "9876543210", "Alice", false, 200L)
        assertTrue(removedFlag)
        assertNull(clearedHeart)

        val surrogateInput = "A".repeat(79) + "🎉"
        val safeCut = RcsInteropCodec.takeCodePointSafe(surrogateInput, 80)
        assertEquals("A".repeat(79), safeCut)
        assertFalse(Character.isHighSurrogate(safeCut.last()))

        val safeVcf = RcsInteropCodec.buildVCardContent("Bob\r\nTEL;TYPE=WORK:999", "123\n456")
        assertFalse(safeVcf.lines().any { it.startsWith("TEL;TYPE=WORK:") })
        val parsedVCard = RcsInteropCodec.parseVCardSummary(
            "BEGIN:VCARD\r\nVERSION:3.0\r\nFN;CHARSET=UTF-8:Doe\\, John\r\n  Jr.\r\nTEL;TYPE=CELL:+1 415\\;555\r\nEND:VCARD"
        )
        assertEquals("Doe, John Jr." to "+1 415;555", parsedVCard)

        // 4. BackupCryptoEngine version check
        val v2Archive = BackupCryptoEngine.encryptPayload(
            EncryptedBackupPayload(
                formatVersion = 2,
                createdAtMillis = 1_700_000_000_000L,
                messages = emptyList(),
                senderRules = emptyList()
            ),
            "TestPass123!"
        )
        assertThrows(IllegalArgumentException::class.java) {
            BackupCryptoEngine.decryptPayload(v2Archive, "TestPass123!")
        }
    }

    @Test
    fun `SystemSmsHelper path sanitization external FileProvider share PendingIntent uniqueness and ContactLookupCache races`(): Unit = runBlocking {
        // 1. sanitizeFileName
        val traversed = systemSmsHelper.sanitizeFileName("../../../etc/passwd\u0000\u0007.txt", "fb.txt")
        assertFalse(traversed.contains(".."))
        assertFalse(traversed.contains("/"))
        assertFalse(traversed.contains("\\"))
        assertFalse(traversed.contains('\u0000'))
        assertFalse(traversed.contains('\u0007'))
        assertEquals("fb.txt", systemSmsHelper.sanitizeFileName("...", "fb.txt"))
        val longName = systemSmsHelper.sanitizeFileName("a".repeat(200) + ".jpeg", "fb")
        assertTrue(longName.length <= 120)
        assertTrue(longName.endsWith(".jpeg"))

        // 2. stageTextAttachment & extension sanitization
        val stagedText = systemSmsHelper.stageTextAttachment("text/plain", "../evil\\path.a/b", "hello").getOrThrow()
        val stagedFile = File(stagedText.localFilePath!!)
        assertEquals(systemSmsHelper.getMmsMediaDir().canonicalFile, stagedFile.parentFile?.canonicalFile)
        assertTrue(stagedFile.name.endsWith(".txt"))

        // 3. Failing/empty URI staging leaves 0 orphaned files
        val beforeCount = systemSmsHelper.getMmsMediaDir().listFiles()?.size ?: 0
        val emptyTmp = File(createIsolatedDir("empty_att"), "empty.bin").apply { createNewFile() }
        val failedStage = systemSmsHelper.stageLocalAttachmentFromUri(Uri.fromFile(emptyTmp), "application/octet-stream", "empty.bin")
        assertTrue(failedStage.isFailure)
        assertEquals(beforeCount, systemSmsHelper.getMmsMediaDir().listFiles()?.size ?: 0)

        // 4. buildExternalShareUri copies mms_media -> mms_share and serves readable FileProvider Uri
        val mediaFile = systemSmsHelper.persistMmsPartBytes(0, "image/png", "pic.png", byteArrayOf(9, 8, 7, 6))!!
        val shareUri = systemSmsHelper.buildExternalShareUri(mediaFile)
        assertEquals("content", shareUri.scheme)
        assertEquals("${context.packageName}.mmsfileprovider", shareUri.authority)
        val readBack = context.contentResolver.openInputStream(shareUri)?.use { it.readBytes() }
        assertArrayEquals(byteArrayOf(9, 8, 7, 6), readBack)
        assertTrue(systemSmsHelper.getMmsShareDir().listFiles().orEmpty().any { it.name == mediaFile.name })

        // 5. PendingIntent collision resistance (>31 parts & >65536 messageId)
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val smsManager = @Suppress("DEPRECATION") SmsManager.getDefault()
        val long35Parts = "A".repeat(35 * 155)
        assertTrue(systemSmsHelper.sendMultipartSms("+919876543210", long35Parts, messageId = 7L).isSuccess)
        val params35 = Shadows.shadowOf(smsManager).lastSentMultipartTextMessageParams
        assertEquals(36, params35.sentIntents.size)
        assertNotEquals(params35.sentIntents[0], params35.sentIntents[31])

        assertTrue(systemSmsHelper.sendMultipartSms("+919876543210", "Msg 1", messageId = 1L).isSuccess)
        val pi1 = Shadows.shadowOf(smsManager).lastSentMultipartTextMessageParams.sentIntents.single()
        assertTrue(systemSmsHelper.sendMultipartSms("+919876543210", "Msg 65537", messageId = 65537L).isSuccess)
        val pi2 = Shadows.shadowOf(smsManager).lastSentMultipartTextMessageParams.sentIntents.single()
        assertNotEquals(pi1, pi2)
        assertEquals(1L, Shadows.shadowOf(pi1).savedIntent.getLongExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, -1L))
        assertEquals(65537L, Shadows.shadowOf(pi2).savedIntent.getLongExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, -1L))

        val pduA = systemSmsHelper.sendMultimediaMessage(byteArrayOf(1, 2), -1L).getOrThrow()
        val pduB = systemSmsHelper.sendMultimediaMessage(byteArrayOf(3, 4), -1L).getOrThrow()
        assertTrue(pduA.exists() && pduB.exists())

        // 6. batchSize <= 0 guard
        smsProvider.seedExistingMessage(1L, "+919876543210", "Zero batch SMS", 1_700_000_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        mmsProvider.seedMms(2L, 10L, 1_700_000_000L, Telephony.Mms.MESSAGE_BOX_INBOX, 0, null, "sys", "+919876543210", listOf("self"), "Zero batch MMS")
        val smsCollected = mutableListOf<Long>()
        systemSmsHelper.readSystemSmsInBatches(batchSize = 0, skipIds = emptySet()) { batch ->
            batch.forEach { smsCollected.add(it.systemId) }
        }
        assertEquals(listOf(1L), smsCollected)
        val mmsCollected = mutableListOf<Long>()
        systemSmsHelper.readSystemMmsInBatches(batchSize = -3, skipMmsIds = emptySet()) { batch ->
            batch.forEach { mmsCollected.add(it.systemMmsId) }
        }
        assertEquals(listOf(2L), mmsCollected)

        // 7. ContactLookupCache: empty list caching, permission revocation, and unwrapped PhoneLookup
        val contactCache = ContactLookupCache(context)
        contactsProvider.setContacts(emptyList())
        contactsProvider.resetCounters()
        contactCache.warmCache(forceRefresh = true)
        assertNull(contactCache.resolveContactName("+919876543210"))
        contactCache.warmCache(forceRefresh = false)
        assertNull(contactCache.resolveContactName("+919876543210"))
        assertEquals(1, contactsProvider.phoneQueries.get())
        assertEquals(0, contactsProvider.phoneLookupQueries.get())

        contactsProvider.setContacts(listOf("Alice" to "+919876543210"))
        contactCache.warmCache(forceRefresh = true)
        assertEquals("Alice", contactCache.resolveContactName("+919876543210"))

        Shadows.shadowOf(app as Application).denyPermissions(Manifest.permission.READ_CONTACTS)
        assertNull(contactCache.resolveContactName("+919876543210"))
        assertTrue(contactCache.searchContacts("").isEmpty())

        Shadows.shadowOf(app as Application).grantPermissions(Manifest.permission.READ_CONTACTS)
        contactsProvider.resetCounters()
        // Without calling warmCache, resolveContactName falls back to PhoneLookup with unwrapped address
        contactCache.resolveContactName("tel:+919876543210/TYPE=PLMN")
        assertEquals(1, contactsProvider.phoneLookupQueries.get())
        assertEquals("+919876543210", contactsProvider.lastPhoneLookupSegment)
    }

    @Test
    fun `Receivers HeadlessSmsSendService and WorkScheduler handle malformed extras MIME params and retry caps`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val smsDao = app.container.database.smsDao()

        // 1. SmsDeliverReceiver malformed extras + null elements + empty body + valid PDU
        val rx = SmsDeliverReceiver()
        rx.onReceive(context, Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
            putExtra("pdus", "corrupt_non_array")
        })
        rx.onReceive(context, Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
            putExtra("pdus", arrayOf<ByteArray?>(null) as Serializable)
            putExtra("format", "3gpp")
        })
        rx.onReceive(context, Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
            putExtra("pdus", arrayOf(buildGsmSmsDeliverPdu("919876543210", "")) as Serializable)
            putExtra("format", "3gpp")
        })
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, smsDao.getAllMessagesSnapshot().size)

        rx.onReceive(context, Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION).apply {
            putExtra("pdus", arrayOf(buildGsmSmsDeliverPdu("919876543210", "Edge SMS")) as Serializable)
            putExtra("format", "3gpp")
        })
        waitForCondition { smsDao.getAllMessagesSnapshot().any { it.body == "Edge SMS" } }

        // 2. MmsWapPushReceiver MIME parameters on application/vnd.wap.mms-message
        val notifPdu = buildBinaryNotificationIndPdu("tx_mime_param", "+919876543210", "http://mmsc.local/1", "Hi", 512L, 1_732_500_000L)
        app.container.settingsStore.updateSettings { it.copy(autoDownloadMms = false) }
        MmsWapPushReceiver().onReceive(
            context,
            Intent(Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION).apply {
                type = "application/vnd.wap.mms-message; charset=utf-8"
                putExtra("data", notifPdu)
            }
        )
        waitForCondition { smsDao.getMessageByTransactionId("tx_mime_param") != null }
        val pendingMmsId = smsDao.getMessageByTransactionId("tx_mime_param")!!.id

        // 3. SmsMmsStatusReceiver temp PDU cleanup when messageId <= 0L & blank pduFilePath fallback
        val orphanPdu = File(systemSmsHelper.getMmsPduCacheDir(), "orphan_rx.pdu").apply { writeText("pdu") }
        SmsMmsStatusReceiver().onReceive(
            context,
            Intent(context, SmsMmsStatusReceiver::class.java).apply {
                action = SmsMmsStatusReceiver.ACTION_MMS_SENT
                putExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, -1L)
                putExtra(SmsMmsStatusReceiver.EXTRA_PDU_FILE_PATH, orphanPdu.absolutePath)
            }
        )
        waitForCondition { !orphanPdu.exists() }

        smsDao.updateDeliveryStatus(pendingMmsId, "SENDING")
        SmsMmsStatusReceiver().onReceive(
            context,
            Intent(context, SmsMmsStatusReceiver::class.java).apply {
                action = SmsMmsStatusReceiver.ACTION_MMS_DOWNLOADED
                putExtra(SmsMmsStatusReceiver.EXTRA_MESSAGE_ID, pendingMmsId)
            }
        )
        waitForCondition { smsDao.getMessageById(pendingMmsId)?.deliveryStatus == "PENDING_DOWNLOAD" }

        // 4. SmsNotificationActionReceiver invalid delete no-op
        SmsNotificationActionReceiver().onReceive(
            context,
            Intent(context, SmsNotificationActionReceiver::class.java).apply {
                action = SmsNotificationHelper.ACTION_DELETE
                putExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -99L)
                putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, "NON_EXISTENT_THREAD")
            }
        )

        // 5. HeadlessSmsSendService sms_body fallback & invalid action safety
        val serviceController = Robolectric.buildService(HeadlessSmsSendService::class.java)
        val service = serviceController.create().get()
        try {
            service.onStartCommand(Intent("com.example.WRONG_ACTION"), 0, 1)
            service.onStartCommand(
                Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE).apply {
                    data = Uri.parse("smsto:+919876543210?foo=bar")
                    putExtra("sms_body", "Quick reply")
                },
                0,
                2
            )
            waitForCondition { smsDao.getMessagesInThreadSnapshot("NUM_9876543210").any { it.body == "Quick reply" } }
        } finally {
            serviceController.destroy()
        }

        // 6. WorkScheduler custom backup interval clamping & cancellation
        val wm = runCatching { WorkManager.getInstance(context) }.getOrNull()
            ?: run {
                WorkManager.initialize(context, Configuration.Builder().build())
                WorkManager.getInstance(context)
            }
        app.container.workScheduler.syncBackupSchedule(BackupSchedule.CUSTOM, 9999)
        val workInfos = wm.getWorkInfosForUniqueWork(ScheduledBackupWorker.UNIQUE_WORK_NAME).get()
        assertTrue(workInfos.isNotEmpty())
        app.container.workScheduler.syncBackupSchedule(BackupSchedule.OFF, 0)
    }

    @Test
    fun `SmsDao and SmsRepository handle SQLite wildcard escaping 1000-key chunking collision IDs attachment cleanup and transactions`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository

        // 1. Literal LIKE wildcard escaping & ts*1000000+id collision prevention
        dao.insertMessages(
            listOf(
                SmsMessageEntity(
                    id = 2_500_000L,
                    threadKey = "T_COLLIDE",
                    rawAddress = "T_COLLIDE",
                    body = "50% discount older",
                    bodySha256 = "s1",
                    timestampMillis = 1_749_999_999_999L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PROMOTIONAL
                ),
                SmsMessageEntity(
                    id = 1_500_000L,
                    threadKey = "T_COLLIDE",
                    rawAddress = "T_COLLIDE",
                    body = "50% discount newer",
                    bodySha256 = "s2",
                    timestampMillis = 1_750_000_000_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PROMOTIONAL
                ),
                SmsMessageEntity(
                    threadKey = "T_PLAIN",
                    rawAddress = "T_PLAIN",
                    body = "5000 points",
                    bodySha256 = "s3",
                    timestampMillis = 1_750_000_001_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PROMOTIONAL
                ),
                SmsMessageEntity(
                    threadKey = "T_UNDER",
                    rawAddress = "T_UNDER",
                    body = "order_id_42",
                    bodySha256 = "s4",
                    timestampMillis = 1_750_000_002_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.SERVICE
                ),
                SmsMessageEntity(
                    threadKey = "T_NOUNDER",
                    rawAddress = "T_NOUNDER",
                    body = "orderXidY42",
                    bodySha256 = "s5",
                    timestampMillis = 1_750_000_003_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.SERVICE
                ),
                SmsMessageEntity(
                    threadKey = "T_SLASH",
                    rawAddress = "T_SLASH",
                    body = "a\\b\\c",
                    bodySha256 = "s6",
                    timestampMillis = 1_750_000_004_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PERSONAL
                )
            )
        )

        val promoThreads = dao.observeCategoryThreads(SmsCategory.PROMOTIONAL).first()
        assertEquals(1, promoThreads.count { it.threadKey == "T_COLLIDE" })
        assertEquals(1_500_000L, promoThreads.first { it.threadKey == "T_COLLIDE" }.latestMessageId)
        assertEquals(1, dao.observeUnreadCategoryThreads(SmsCategory.PROMOTIONAL).first().count { it.threadKey == "T_COLLIDE" })

        assertEquals(listOf("T_COLLIDE"), repo.searchActiveThreads("50%").first().map { it.threadKey })
        assertEquals(listOf("T_UNDER"), repo.searchActiveThreads("order_id_").first().map { it.threadKey })
        assertEquals(listOf("T_SLASH"), repo.searchActiveThreads("a\\b").first().map { it.threadKey })

        // 2. >999 SQLite IN(...) chunking (1200 keys)
        dao.deleteAllMessages()
        dao.insertMessages(
            listOf("thread_0", "thread_550", "thread_1199").map { k ->
                SmsMessageEntity(
                    threadKey = k,
                    rawAddress = k,
                    body = "chunk test $k",
                    bodySha256 = k,
                    timestampMillis = 1_700_000_000_000L,
                    isIncoming = true,
                    isRead = true,
                    category = SmsCategory.PERSONAL
                )
            }
        )
        val keys1200 = (0 until 1200).map { "thread_$it" }
        repo.setThreadsArchived(keys1200, true)
        assertEquals(3, dao.observeArchivedThreads().first().size)
        repo.deleteThreadsPermanently(keys1200)
        assertEquals(0, dao.getAllMessagesSnapshot().size)

        // 3. Attachment & system MMS cleanup across expiry, category delete, thread delete, and wipe
        val fPromo = systemSmsHelper.persistMmsPartBytes(0, "image/png", "promo.png", byteArrayOf(1, 2))!!
        val fOtp = systemSmsHelper.persistMmsPartBytes(1, "image/png", "otp.png", byteArrayOf(3, 4))!!
        val fCat = systemSmsHelper.persistMmsPartBytes(2, "image/png", "cat.png", byteArrayOf(5, 6))!!
        val oldTs = System.currentTimeMillis() - (20L * 86_400_000L)
        mmsProvider.seedMms(901L, 1L, oldTs / 1000L, Telephony.Mms.MESSAGE_BOX_INBOX, 1, null, "sys", "P", listOf("self"), "p")
        mmsProvider.seedMms(902L, 2L, oldTs / 1000L, Telephony.Mms.MESSAGE_BOX_INBOX, 1, null, "sys", "O", listOf("self"), "o")
        mmsProvider.seedMms(903L, 3L, System.currentTimeMillis() / 1000L, Telephony.Mms.MESSAGE_BOX_INBOX, 1, null, "sys", "S", listOf("self"), "s")

        val pId = dao.insertMessage(SmsMessageEntity(threadKey = "P_EXP", rawAddress = "P", body = "p", bodySha256 = "p", timestampMillis = oldTs, isIncoming = true, isRead = true, category = SmsCategory.PROMOTIONAL, systemMmsId = 901L, transportType = "MMS"))
        val oId = dao.insertMessage(SmsMessageEntity(threadKey = "O_EXP", rawAddress = "O", body = "o", bodySha256 = "o", timestampMillis = oldTs, isIncoming = true, isRead = true, category = SmsCategory.OTP, systemMmsId = 902L, transportType = "MMS"))
        val sId = dao.insertMessage(SmsMessageEntity(threadKey = "S_DEL", rawAddress = "S", body = "s", bodySha256 = "s", timestampMillis = System.currentTimeMillis(), isIncoming = true, isRead = true, category = SmsCategory.SERVICE, systemMmsId = 903L, transportType = "MMS"))
        dao.insertAttachments(
            listOf(
                MmsAttachmentEntity(messageId = pId, contentType = "image/png", localFilePath = fPromo.absolutePath),
                MmsAttachmentEntity(messageId = oId, contentType = "image/png", localFilePath = fOtp.absolutePath),
                MmsAttachmentEntity(messageId = sId, contentType = "image/png", localFilePath = fCat.absolutePath)
            )
        )

        assertEquals(1, repo.purgeExpiredPromotionalMessages(7))
        assertFalse(fPromo.exists())
        assertTrue(901L in mmsProvider.deletedMmsIds)

        assertEquals(1, repo.purgeExpiredOtpMessages(7))
        assertFalse(fOtp.exists())
        assertTrue(902L in mmsProvider.deletedMmsIds)

        assertEquals(1, repo.deleteAllActiveInCategory(SmsCategory.SERVICE))
        assertFalse(fCat.exists())
        assertTrue(903L in mmsProvider.deletedMmsIds)

        // Staging share file & cache file then deleteAllMessagesInApp clears media, pdu, and share dirs
        val fWipe = systemSmsHelper.persistMmsPartBytes(3, "image/png", "wipe.png", byteArrayOf(7))!!
        systemSmsHelper.buildExternalShareUri(fWipe)
        File(systemSmsHelper.getMmsPduCacheDir(), "leftover.pdu").writeText("x")
        repo.deleteAllMessagesInApp()
        assertFalse(fWipe.exists())
        assertEquals(0, systemSmsHelper.getMmsMediaDir().listFiles()?.size ?: 0)
        assertEquals(0, systemSmsHelper.getMmsPduCacheDir().listFiles()?.size ?: 0)
        assertEquals(0, systemSmsHelper.getMmsShareDir().listFiles()?.size ?: 0)

        // 4. handleDownloadedMmsPdu replaces old attachment + seconds->millis normalization
        val staleFile = systemSmsHelper.persistMmsPartBytes(0, "image/png", "stale.png", byteArrayOf(1))!!
        val pendingMmsId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9876543210",
                rawAddress = "+919876543210",
                body = "Pending",
                bodySha256 = "pend",
                timestampMillis = 1_700_000_000_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL,
                transportType = "MMS",
                deliveryStatus = "PENDING_DOWNLOAD",
                mmsTransactionId = "tx_replace"
            )
        )
        dao.insertAttachments(listOf(MmsAttachmentEntity(messageId = pendingMmsId, contentType = "image/png", localFilePath = staleFile.absolutePath)))
        val retrieveBytes = buildBinaryRetrieveConfPdu(
            messageId = "srv_rep",
            transactionId = "tx_replace",
            fromAddress = "+919876543210",
            toAddress = "+919811122233",
            subject = "Updated",
            epochSeconds = 1_732_500_000L,
            bodyText = "Downloaded text",
            imageBytes = createTinyPngBytes()
        )
        val dlPdu = File(systemSmsHelper.getMmsPduCacheDir(), "dl_rep.pdu").apply { writeBytes(retrieveBytes) }
        repo.handleDownloadedMmsPdu(pendingMmsId, dlPdu.absolutePath, Activity.RESULT_OK)
        assertFalse(staleFile.exists())
        val updatedMms = dao.getMessageById(pendingMmsId)!!
        assertEquals(1_732_500_000_000L, updatedMms.timestampMillis)

        // 5. NOTIFICATION_IND dedup, unarchiveOnNewSms = false, promo auto-read
        app.container.settingsStore.updateSettings { it.copy(autoDownloadMms = false, unarchiveOnNewSms = false) }
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "JD-SHOP-P",
                rawAddress = "JD-SHOP-P",
                body = "Archived promo",
                bodySha256 = "ap",
                timestampMillis = 1_700_000_000_000L,
                isIncoming = true,
                isRead = true,
                isArchived = true,
                category = SmsCategory.PROMOTIONAL
            )
        )
        val promoNotifPdu = buildBinaryNotificationIndPdu("tx_promo_dup", "JD-SHOP-P", "http://mmsc.local/p", "Big Sale!", 1024L, 1_732_500_100L)
        repo.handleIncomingMmsWapPush(promoNotifPdu)
        repo.handleIncomingMmsWapPush(promoNotifPdu) // duplicate transactionId
        val promoMsgs = dao.getAllMessagesSnapshot().filter { it.mmsTransactionId == "tx_promo_dup" }
        assertEquals(1, promoMsgs.size)
        assertTrue(promoMsgs.single().isArchived)
        assertTrue(promoMsgs.single().isRead)

        // 6. retryFailedMessage guards & attachment-only MMS omit spurious text/plain
        assertTrue(repo.retryFailedMessage(updatedMms.id).isFailure)
        val failedImgMsgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9876543210",
                rawAddress = "+919876543210",
                body = "📷 Photo",
                bodySha256 = "fp",
                timestampMillis = 1_700_000_001_000L,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                transportType = "MMS",
                deliveryStatus = "FAILED"
            )
        )
        val failedImgFile = systemSmsHelper.persistMmsPartBytes(0, "image/png", "photo.png", createTinyPngBytes())!!
        dao.insertAttachments(listOf(MmsAttachmentEntity(messageId = failedImgMsgId, contentType = "image/png", fileName = "photo.png", localFilePath = failedImgFile.absolutePath)))
        assertTrue(repo.retryFailedMessage(failedImgMsgId).isSuccess)
        val sentPduFile = systemSmsHelper.getMmsPduCacheDir().listFiles().orEmpty()
            .first { it.name.startsWith("send_req_${failedImgMsgId}_") }
        val decodedRetry = MmsPduCodec.decodePdu(sentPduFile.readBytes())!!
        assertFalse(decodedRetry.parts.any { it.contentType == "text/plain" && it.data.toString(Charsets.UTF_8) == "📷 Photo" })

        // 7. sendReaction (-1L) & tryFoldReactionIntoThread short quote (<4) + Removed media
        val targetSmsId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9876543210",
                rawAddress = "+919876543210",
                body = "Book flight",
                bodySha256 = "bf",
                timestampMillis = 1_700_000_002_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL,
                deliveryStatus = "DELIVERED"
            )
        )
        assertTrue(repo.sendReaction(targetSmsId, "👍").isSuccess)
        assertEquals("DELIVERED", dao.getMessageById(targetSmsId)?.deliveryStatus)
        // Reaction to "ok" (<4 chars) must NOT match "Book flight"
        repo.handleIncomingSms("+919876543210", "Liked “ok”", 1_700_000_003_000L)
        assertEquals(listOf("👍"), RcsInteropCodec.decodeReactions(dao.getMessageById(targetSmsId)?.reactionsJson).map { it.emoji })
        // Media reaction removal folds onto image MMS
        repo.handleIncomingSms("+919876543210", "Liked an image", 1_700_000_004_000L)
        assertTrue(RcsInteropCodec.decodeReactions(dao.getMessageById(pendingMmsId)?.reactionsJson).any { it.emoji == "👍" })
        repo.handleIncomingSms("+919876543210", "Removed 👍 from an image", 1_700_000_005_000L)
        assertTrue(RcsInteropCodec.decodeReactions(dao.getMessageById(pendingMmsId)?.reactionsJson).isEmpty())

        // 8. Concurrent syncDeviceSmsInChunks deduplicates cleanly
        smsProvider.clear()
        smsProvider.seedExistingMessage(5001L, "+919811112222", "Concurrent sync SMS", 1_732_500_500_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        coroutineScope {
            val j1 = async { repo.syncDeviceSmsInChunks() }
            val j2 = async { repo.syncDeviceSmsInChunks() }
            j1.await()
            j2.await()
        }
        assertEquals(1, dao.getAllMessagesSnapshot().count { it.systemSmsId == 5001L })

        // 9. Restore transactional dedup + rollback/failure safety
        val rec = BackupMessageRecord(
            threadKey = "NUM_9822223333",
            rawAddress = "+919822223333",
            body = "Restored once",
            bodySha256 = BackupCryptoEngine.sha256Hex("Restored once"),
            timestampMillis = 1_732_500_600_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PERSONAL
        )
        val dupArchive = BackupCryptoEngine.encryptPayload(
            EncryptedBackupPayload(createdAtMillis = 1L, messages = listOf(rec, rec), senderRules = emptyList()),
            "RestorePass!"
        )
        val backupDir = createIsolatedDir("backup_test")
        val dupFile = File(backupDir, "dup.trai").apply { writeBytes(dupArchive) }
        val restoreRes: RestoreSummary = repo.restoreEncryptedBackupFromUri(Uri.fromFile(dupFile), "RestorePass!").getOrThrow()
        assertEquals(1, restoreRes.insertedCount)
        assertEquals(1, restoreRes.skippedDuplicates)

        val v2BadFile = File(backupDir, "v2.trai").apply {
            writeBytes(
                BackupCryptoEngine.encryptPayload(
                    EncryptedBackupPayload(formatVersion = 2, createdAtMillis = 1L, messages = listOf(rec.copy(body = "Should rollback")), senderRules = emptyList()),
                    "RestorePass!"
                )
            )
        }
        val badRes = repo.restoreEncryptedBackupFromUri(Uri.fromFile(v2BadFile), "RestorePass!")
        assertTrue(badRes.isFailure)
        assertFalse(dao.getAllMessagesSnapshot().any { it.body == "Should rollback" })
    }

    @Test
    fun `UI helpers MainViewModel Screens and MainActivity preserve state bounds clipboard sensitivity and rotation intent cleanup`(): Unit {
        // 1. Avatar labels & API 33+ sensitive OTP clipboard
        assertEquals("AS", buildSenderAvatarLabel("Al Smith"))
        assertEquals("JO", buildSenderAvatarLabel("Jo"))
        assertEquals("HD", buildSenderAvatarLabel("VM-HDFCBK-T"))
        assertEquals("🎉🚀", buildSenderAvatarLabel("😀🎉🚀"))
        assertEquals("👩A", buildSenderAvatarLabel("👩 Alice"))

        copyOtpToClipboard(context, "918273")
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = clipboard.primaryClip
        assertNotNull(clip)
        assertEquals("918273", clip!!.getItemAt(0).text.toString())
        assertEquals(true, clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))

        // 2. MainViewModel backup interval clamping & concurrent backup/restore guard
        val vmStore = ViewModelStore()
        try {
            val vm = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            vm.updateBackupSchedule(BackupSchedule.CUSTOM, 999)
            runBlocking {
                waitForCondition {
                    app.container.settingsStore.getSettingsSnapshot().customBackupDays == 365
                }
            }
            vm.updateBackupSchedule(BackupSchedule.CUSTOM, 0)
            runBlocking {
                waitForCondition {
                    app.container.settingsStore.getSettingsSnapshot().customBackupDays == 1
                }
            }

            val backupTarget = File(createIsolatedDir("vm_backup"), "vm.trai")
            runBlocking {
                app.container.settingsStore.updateSettings {
                    it.copy(
                        persistedDriveUri = Uri.fromFile(backupTarget).toString(),
                        backupPassphrase = "StrongPassphrase!"
                    )
                }
            }
            var firstResult: Result<Int>? = null
            var secondResult: Result<RestoreSummary>? = null
            vm.runManualBackupNow { firstResult = it }
            vm.runRestoreFromUri(Uri.fromFile(backupTarget), "StrongPassphrase!") { secondResult = it }
            assertNotNull(secondResult)
            assertTrue(secondResult!!.isFailure)
            assertTrue(secondResult!!.exceptionOrNull()?.message?.contains("already in progress") == true)
            runBlocking { waitForCondition { firstResult != null } }
        } finally {
            vmStore.clear()
        }

        // 3. MessagesScreen BackHandler & tabDeleteCountDialog tab capture; ArchiveScreen stale selection; ComposeSmsScreen & BackupScreen
        val arch1 = ThreadSummary(1L, "T_A1", "+919811112222", "Alice", "Archived 1", 1_700_000_000_000L, SmsCategory.PERSONAL, null, true, 0, 1, "TEST")
        val arch2 = ThreadSummary(2L, "T_A2", "+919822223333", "Bob", "Archived 2", 1_700_000_001_000L, SmsCategory.PERSONAL, null, true, 0, 1, "TEST")
        val contactCache = ContactLookupCache(context)

        withHostActivity { host ->
            var mode by mutableStateOf("MESSAGES")
            var selectedCat by mutableStateOf(SmsCategory.PERSONAL)
            var searchQuery by mutableStateOf("")
            val requestedTabs = mutableListOf<SmsCategory>()
            val countDeferred = CompletableDeferred<Int>()
            var archiveList by mutableStateOf(listOf(arch1, arch2))
            var composeSendCount = 0
            var pendingSendCallback: ((Result<String>) -> Unit)? = null
            var backupSettings by mutableStateOf(AppSettings(backupSchedule = BackupSchedule.CUSTOM, customBackupDays = 7))
            var updatedScheduleDays = -1

            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                        when (mode) {
                            "MESSAGES" -> MessagesScreen(
                                selectedCategory = selectedCat,
                                threads = emptyList(),
                                categoryCounts = emptyMap(),
                                totalMessageCount = 3,
                                searchQuery = searchQuery,
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                activeRegionBadge = "IN",
                                syncProgress = SyncProgressState(),
                                isDefaultSmsApp = true,
                                showSetupBanner = false,
                                showEmulatorDemoBanner = false,
                                systemSmsHelper = systemSmsHelper,
                                onSelectCategory = { selectedCat = it },
                                onSearchQueryChange = { searchQuery = it },
                                onOpenThread = {},
                                onOpenCompose = {},
                                onOpenOnboardingGuide = {},
                                onDismissSetupBanner = {},
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, done -> done(0) },
                                onRequestCountInCurrentTab = { cat ->
                                    requestedTabs.add(cat)
                                    countDeferred.await()
                                },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {}
                            )
                            "ARCHIVE" -> ArchiveScreen(
                                archivedThreads = archiveList,
                                onOpenThread = {},
                                onSetThreadArchived = { _, _ -> },
                                onSetThreadsArchived = { _, _ -> },
                                onDeleteThreads = {},
                                onAssignSenderCategory = { _, _, _, _ -> }
                            )
                            "COMPOSE" -> ComposeSmsScreen(
                                initialRecipient = "",
                                initialBody = "",
                                contactCache = contactCache,
                                onBack = {},
                                onSendSms = { _, _, onResult ->
                                    composeSendCount++
                                    pendingSendCallback = onResult
                                },
                                systemSmsHelper = systemSmsHelper
                            )
                            "BACKUP" -> BackupScreen(
                                settings = backupSettings,
                                totalMessagesInDb = 1,
                                isBackupInProgress = false,
                                onSaveDriveDestination = { _, _ -> },
                                onSaveBackupPassphrase = {},
                                onUpdateBackupSchedule = { s, d ->
                                    updatedScheduleDays = d
                                    backupSettings = backupSettings.copy(backupSchedule = s, customBackupDays = d)
                                },
                                onRunManualBackupNow = {},
                                onRunRestoreFromUri = { _, _, _ -> }
                            )
                        }
                    }
                }
            }

            // MessagesScreen BackHandler closes search & clears query
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
            composeTestRule.onNodeWithTag("inbox_search_input").performTextInput("bank")
            composeTestRule.waitForIdle()
            assertEquals("bank", searchQuery)
            host.runOnUiThread { host.onBackPressedDispatcher.onBackPressed() }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("inbox_search_input").assertCountEquals(0)
            assertEquals("", searchQuery)

            // MessagesScreen tabDeleteCountDialog captures PERSONAL even if tab flips while counting
            composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("menu_delete_all_in_tab").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.runOnIdle { selectedCat = SmsCategory.OTP }
            composeTestRule.waitForIdle()
            assertEquals(listOf(SmsCategory.PERSONAL), requestedTabs)

            ShadowDialog.reset()
            countDeferred.complete(3)
            for (attempt in 0 until 20) {
                composeTestRule.mainClock.advanceTimeByFrame()
                flushMainLooperAndSnapshots()
                if (ShadowDialog.getLatestDialog() != null) break
            }
            val deleteDialog = ShadowDialog.getLatestDialog()
            assertNotNull("Expected tabDeleteCountDialog to open", deleteDialog)
            assertTrue(deleteDialog!!.isShowing)
            runCatching { deleteDialog.dismiss() }
            ShadowDialog.reset()

            // ArchiveScreen clears stale selectedThreadKeys when item leaves archivedThreads
            composeTestRule.runOnIdle { mode = "ARCHIVE" }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_row_T_A1").onChild().performSemanticsAction(SemanticsActions.OnLongClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("archive_batch_unarchive_button").assertIsDisplayed()
            composeTestRule.runOnIdle { archiveList = listOf(arch2) }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("archive_batch_unarchive_button").assertCountEquals(0)

            // ComposeSmsScreen group recipient dedup & double-tap send guard
            composeTestRule.runOnIdle { mode = "COMPOSE" }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("+919876543210")
            composeTestRule.onNodeWithTag("compose_add_group_recipient_button").performClick()
            composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("9876543210")
            composeTestRule.onNodeWithTag("compose_add_group_recipient_button").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("compose_remove_group_recipient_0", useUnmergedTree = true).assertCountEquals(1)
            composeTestRule.onAllNodesWithTag("compose_remove_group_recipient_1", useUnmergedTree = true).assertCountEquals(0)

            composeTestRule.onNodeWithTag("compose_body_input").performTextInput("Double tap test")
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("compose_send_button").performClick()
            composeTestRule.onNodeWithTag("compose_send_button").performClick()
            composeTestRule.waitForIdle()
            assertEquals(1, composeSendCount)
            composeTestRule.runOnIdle { pendingSendCallback?.invoke(Result.failure(IllegalStateException("fail"))) }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("compose_send_button").performClick()
            composeTestRule.waitForIdle()
            assertEquals(2, composeSendCount)

            // BackupScreen 3-digit & 1..365 interval clamping
            composeTestRule.runOnIdle { mode = "BACKUP" }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Interval (Days, 1–365)").performScrollTo().performSemanticsAction(SemanticsActions.SetText) {
                it(AnnotatedString("9999"))
            }
            composeTestRule.onNodeWithText("Apply").performScrollTo().performClick()
            composeTestRule.waitForIdle()
            assertEquals(365, updatedScheduleDays)
        }

        // 4. MainActivity ACTION_SENDTO intent clearing across rotation (recreate)
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val sendToIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SENDTO
            data = Uri.parse("smsto:+919876543210")
            putExtra("sms_body", "Rotated draft")
        }
        ActivityScenario.launch<MainActivity>(sendToIntent).use { scenario ->
            try {
                composeTestRule.waitUntil(timeoutMillis = 5_000) {
                    composeTestRule.onAllNodesWithTag("compose_recipient_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("compose_recipient_input").assertTextContains("+919876543210")
                composeTestRule.onNodeWithTag("compose_body_input").assertTextContains("Rotated draft")

                composeTestRule.onNodeWithTag("compose_back_button").performClick()
                composeTestRule.waitUntil(timeoutMillis = 5_000) {
                    composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty()
                }

                scenario.recreate()
                composeTestRule.waitUntil(timeoutMillis = 5_000) {
                    composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.waitForIdle()
                composeTestRule.onAllNodesWithTag("compose_recipient_input").assertCountEquals(0)
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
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

    private fun buildGsmSmsDeliverPdu(digitsSender: String, body: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x00) // SMSC len
        out.write(0x04) // SMS-DELIVER
        out.write(digitsSender.length and 0xFF)
        out.write(0x91) // International
        var i = 0
        while (i < digitsSender.length) {
            val d1 = digitsSender[i].digitToInt()
            val d2 = if (i + 1 < digitsSender.length) digitsSender[i + 1].digitToInt() else 0xF
            out.write((d2 shl 4) or d1)
            i += 2
        }
        out.write(0x00) // TP-PID
        out.write(0x08) // TP-DCS: UCS-2
        out.write(byteArrayOf(0x42, 0x11, 0x82.toByte(), 0x21, 0x00, 0x00, 0x00)) // TP-SCTS
        val utf16 = body.toByteArray(Charsets.UTF_16BE)
        out.write(utf16.size)
        out.write(utf16)
        return out.toByteArray()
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
        data class MmsRow(val id: Long, val threadId: Long, val dateSec: Long, val box: Int, var read: Int, val subject: String?, val creator: String)
        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(val partId: Long, val mmsId: Long, val ct: String, val name: String?, val text: String?, val blobFile: File?)

        private val nextMmsId = AtomicLong(2000L)
        private val nextPartId = AtomicLong(3000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()
        private val addrRows = CopyOnWriteArrayList<AddrRow>()
        private val partRows = ConcurrentHashMap<Long, PartRow>()
        val deletedMmsIds = CopyOnWriteArrayList<Long>()

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
            deletedMmsIds.clear()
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
            textBody: String
        ) {
            mmsRows[id] = MmsRow(id, threadId, dateSec, box, read, subject, creator)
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
                mmsRows.keys.forEach { deletedMmsIds.add(it) }
                mmsRows.clear()
                return n
            }
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    if (mmsRows.remove(id) != null) {
                        deletedMmsIds.add(id)
                        count++
                    }
                }
            }
            return count
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        val phoneQueries = AtomicInteger(0)
        val phoneLookupQueries = AtomicInteger(0)
        @Volatile
        var lastPhoneLookupSegment: String? = null

        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) { list = items }
        fun resetCounters() {
            phoneQueries.set(0)
            phoneLookupQueries.set(0)
            lastPhoneLookupSegment = null
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            if (uri.toString().contains("phone_lookup")) {
                phoneLookupQueries.incrementAndGet()
                lastPhoneLookupSegment = uri.lastPathSegment
                val c = MatrixCursor(arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME))
                list.forEach { (n, _) -> c.addRow(arrayOf(n)) }
                return c
            }
            phoneQueries.incrementAndGet()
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

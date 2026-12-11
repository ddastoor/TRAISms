package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.drawable.VectorDrawable
import android.hardware.biometrics.BiometricManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.SmsFontSize
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.MmsPart
import com.example.data.sms.MmsPduCodec
import com.example.data.sms.MmsSendReqInput
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SystemSmsHelper
import com.example.ui.archive.ArchiveScreen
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class AndroidToolsBugHuntRobolectricTest {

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
    private lateinit var safDriveProvider: FakeSafDriveProvider
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("at_mms_blobs"))
        mmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms" })
        ShadowContentResolver.registerProviderInternal("mms", mmsProvider)

        contactsProvider = FakeContactsContentProvider()
        contactsProvider.attachInfo(
            context,
            ProviderInfo().apply { authority = ContactsContract.AUTHORITY }
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contactsProvider)

        val safFile = File(createIsolatedDir("at_saf"), "drive_backup.trai")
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
        resetFileProviderCache()

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
        context.getSystemService(NotificationManager::class.java).cancelAll()

        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        val ruleDao = app.container.database.senderRuleDao()
        ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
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
        val ruleDao = app.container.database.senderRuleDao()
        ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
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
    fun `syncDeviceSmsInChunks folds reactions in chronological ASC order across DESC batches and exportEncryptedBackupToUri falls back when SAF wt mode throws`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository

        // Pre-insert target SMS in Room so DESC batch import reads removal BEFORE add on the same sync
        val preTargetId = dao.insertMessage(
            SmsMessageEntity(
                systemSmsId = 800L,
                threadKey = "NUM_9811112222",
                rawAddress = "+919811112222",
                body = "Dinner at 8?",
                bodySha256 = BackupCryptoEngine.sha256Hex("Dinner at 8?"),
                timestampMillis = 4_000_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )

        // FakeSmsContentProvider yields rows in ORDER BY dateMillis DESC:
        // 805 (ts=6M, remove) arrives BEFORE 804 (ts=5M, add); 803 arrives BEFORE 802 BEFORE 801
        smsProvider.seedExistingMessage(801L, "+919811112222", "Lunch at noon?", 1_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 1)
        smsProvider.seedExistingMessage(802L, "+919811112222", "Liked “Lunch at noon?”", 2_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        smsProvider.seedExistingMessage(803L, "+919811112222", "Removed 👍 from “Lunch at noon?”", 3_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        smsProvider.seedExistingMessage(804L, "+919811112222", "Liked “Dinner at 8?”", 5_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        smsProvider.seedExistingMessage(805L, "+919811112222", "Removed 👍 from “Dinner at 8?”", 6_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)

        // Reverse-chronological MMS + image reaction add & removal
        mmsProvider.seedMmsWithParts(
            id = 811L,
            threadId = 90L,
            dateSec = 1_000L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 1,
            subject = null,
            creator = "com.android.mms",
            fromAddress = "+919822223333",
            toAddresses = listOf("+919800000000"),
            customParts = listOf(Triple("image/png", "photo.png", null))
        )
        smsProvider.seedExistingMessage(812L, "+919822223333", "Loved an image", 2_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        smsProvider.seedExistingMessage(813L, "+919822223333", "Removed ❤️ from an image", 3_000_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)

        repo.syncDeviceSmsInChunks()

        val all = dao.getAllMessagesSnapshot()
        val dinner = dao.getMessageById(preTargetId)!!
        val lunch = all.first { it.systemSmsId == 801L }
        val mmsImg = all.first { it.systemMmsId == 811L }

        assertTrue(RcsInteropCodec.decodeReactions(dinner.reactionsJson).isEmpty())
        assertTrue(RcsInteropCodec.decodeReactions(lunch.reactionsJson).isEmpty())
        assertTrue(RcsInteropCodec.decodeReactions(mmsImg.reactionsJson).isEmpty())

        for (rxSysId in listOf(802L, 803L, 804L, 805L, 812L, 813L)) {
            val row = all.first { it.systemSmsId == rxSysId }
            assertTrue("Reaction $rxSysId should be hidden", row.isHiddenReaction)
            assertTrue("Reaction $rxSysId should be read", row.isRead)
        }

        // SAF openOutputStream(uri, "wt") throws -> fallback to openOutputStream(uri) succeeds
        val safUri = Uri.parse("content://$SAF_TEST_AUTHORITY/drive_backup.trai")
        val exportResult = repo.exportEncryptedBackupToUri(safUri, "SafFallbackPass123!")
        assertTrue("Expected SAF backup fallback to succeed, got ${exportResult.exceptionOrNull()}", exportResult.isSuccess)
        assertTrue(safDriveProvider.sawWtFailure)
        assertTrue(safDriveProvider.backingFile.length() > 0L)
        val decrypted = BackupCryptoEngine.decryptPayload(safDriveProvider.backingFile.readBytes(), "SafFallbackPass123!")
        assertEquals(exportResult.getOrNull(), decrypted.messages.size)
    }

    @Test
    fun `SystemSmsHelper and MmsPduCodec normalize parameterized MIME headers and splitSmsFallback respects 153 67 UDH and UTF-16 surrogate bounds`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())

        // 1. Parameterized MIME headers in SystemSmsHelper.readMmsParts & sync
        mmsProvider.seedMmsWithParts(
            id = 901L,
            threadId = 45L,
            dateSec = 1_732_500_000L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 0,
            subject = "MIME Params",
            creator = "com.android.mms",
            fromAddress = "+919844445555",
            toAddresses = listOf("+919800000000"),
            customParts = listOf(
                Triple("application/smil; charset=utf-8", "smil.xml", "<smil><body/></smil>"),
                Triple("text/plain; charset=utf-8; name=body.txt", "body.txt", "Parameterized body text"),
                Triple("image/png; name=pic.png", "pic.png", null)
            )
        )
        app.container.smsRepository.syncDeviceSmsInChunks()

        val dao = app.container.database.smsDao()
        val importedMms = dao.getAllMessagesSnapshot().first { it.systemMmsId == 901L }
        assertEquals("Parameterized body text", importedMms.body)
        val atts = dao.getAttachmentsForMessage(importedMms.id)
        assertEquals(1, atts.size)
        assertTrue(atts.single().contentType.startsWith("image/png"))

        // 2. Parameterized MIME skip in SystemSmsHelper.insertMmsIntoSystemProvider
        val insertedMmsId = systemSmsHelper.insertMmsIntoSystemProvider(
            fromAddress = "insert-address-token",
            toAddresses = listOf("+919844445555"),
            body = "Outgoing body",
            subject = "Out",
            parts = listOf(
                MmsPart("application/smil; charset=utf-8", contentLocation = "smil.xml", data = "<smil/>".toByteArray()),
                MmsPart("text/plain; charset=utf-8", contentLocation = "body.txt", data = "Outgoing body".toByteArray()),
                MmsPart("image/png", contentLocation = "img.png", fileName = "img.png", data = createTinyPngBytes())
            ),
            isIncoming = false,
            isRead = true,
            timestampMillis = 1_732_500_100_000L
        )
        assertNotNull(insertedMmsId)
        val storedParts = mmsProvider.partsForMms(insertedMmsId!!)
        assertEquals(1, storedParts.count { it.ct.substringBefore(';').trim().equals("text/plain", ignoreCase = true) })
        assertEquals(0, storedParts.count { it.ct.substringBefore(';').trim().equals("application/smil", ignoreCase = true) })
        assertEquals(1, storedParts.count { it.ct.startsWith("image/png") })

        // 3. Parameterized application/smil in MmsPduCodec
        val customSmil = MmsPart(
            contentType = "application/smil; charset=utf-8",
            contentId = "<smil>",
            contentLocation = "smil.xml",
            data = """<smil><body><par dur="5000ms"><img src="cid:img1"/><text src="cid:txt1"/></par></body></smil>""".toByteArray()
        )
        val imgPart = MmsPart("image/png", contentId = "<img1>", contentLocation = "pic.png", fileName = "pic.png", data = createTinyPngBytes())
        val txtPart = MmsPart("text/plain", contentId = "<txt1>", contentLocation = "t.txt", fileName = "t.txt", data = "Second".toByteArray())

        val smilXml = MmsPduCodec.buildSmilXml(listOf(customSmil, imgPart, txtPart))
        assertFalse(smilXml.contains("smil.xml"))
        val ordered = MmsPduCodec.extractSmilOrderedParts(listOf(txtPart, customSmil, imgPart))
        assertEquals(listOf("pic.png", "t.txt"), ordered.map { it.fileName })

        val pduBytes = MmsPduCodec.encodeSendReq(
            MmsSendReqInput(
                transactionId = "tx_smil_param",
                toAddresses = listOf("+919844445555"),
                fromAddress = "insert-address-token",
                subject = "SMIL",
                epochSeconds = 1_732_500_200L,
                deliveryReport = false,
                readReport = false,
                parts = listOf(customSmil, imgPart, txtPart)
            )
        )
        val decoded = MmsPduCodec.decodePdu(pduBytes)!!
        assertEquals(
            1,
            decoded.parts.count { it.contentType.substringBefore(';').trim().equals("application/smil", ignoreCase = true) }
        )

        // 4. splitSmsFallback concatenated bounds (153/67) & UTF-16 surrogate boundary protection
        val splitMethod = SystemSmsHelper::class.java.getDeclaredMethod("splitSmsFallback", String::class.java).apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        fun callSplit(input: String): List<String> = splitMethod.invoke(systemSmsHelper, input) as ArrayList<String>

        assertEquals(listOf(160), callSplit("A".repeat(160)).map { it.length })
        assertEquals(listOf(153, 8), callSplit("A".repeat(161)).map { it.length })
        assertEquals(listOf(70), callSplit("अ".repeat(70)).map { it.length })
        assertEquals(listOf(67, 4), callSplit("अ".repeat(71)).map { it.length })

        val surrogateSample = "अ".repeat(66) + "🎉" + "अ".repeat(5)
        val surrogateChunks = callSplit(surrogateSample)
        assertEquals(2, surrogateChunks.size)
        assertEquals(66, surrogateChunks[0].length)
        assertFalse(Character.isHighSurrogate(surrogateChunks[0].last()))
        assertTrue(surrogateChunks[1].startsWith("🎉"))
        assertEquals(surrogateSample, surrogateChunks.joinToString(""))

        assertTrue(systemSmsHelper.sendMultipartSms("+919844445555", surrogateSample, messageId = 42L).isSuccess)
        val smsManager = @Suppress("DEPRECATION") SmsManager.getDefault()
        val sentParams = Shadows.shadowOf(smsManager).lastSentMultipartTextMessageParams
        assertEquals(sentParams.parts.size, sentParams.sentIntents.size)
        assertEquals(surrogateSample, sentParams.parts.joinToString(""))
    }

    @Test
    fun `SmsNotificationHelper renders monochrome ic_stat_traisms vector icon with FLAG_IMMUTABLE actions and RemoteViews`(): Unit {
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        val helper = SmsNotificationHelper(context)

        val drawable = context.resources.getDrawable(R.drawable.ic_stat_traisms, context.theme)
        assertTrue("Expected VectorDrawable for ic_stat_traisms", drawable is VectorDrawable)
        assertTrue(drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0)

        val otpThread = "AX-HDFCBK-T"
        helper.postIncomingSmsNotification(
            messageId = 101L,
            threadKey = otpThread,
            rawAddress = otpThread,
            senderTitle = "HDFC Bank",
            body = "Your OTP is 492817.",
            category = SmsCategory.OTP,
            extractedOtp = "492817",
            redactPreviewForAppLock = false
        )
        val otpNotif = Shadows.shadowOf(notificationManager).getNotification(SmsNotificationHelper.notificationIdForMessage(101L))
        assertNotNull(otpNotif)
        assertEquals(R.drawable.ic_stat_traisms, otpNotif.smallIcon.resId)
        assertNotNull(otpNotif.bigContentView)
        val contentPiShadow = Shadows.shadowOf(otpNotif.contentIntent)
        assertTrue((contentPiShadow.flags and PendingIntent.FLAG_IMMUTABLE) != 0)
        assertEquals(0, contentPiShadow.flags and PendingIntent.FLAG_MUTABLE)

        val promoThread = "JD-SHOP-P"
        helper.postIncomingSmsNotification(
            messageId = 102L,
            threadKey = promoThread,
            rawAddress = promoThread,
            senderTitle = promoThread,
            body = "Weekend sale starts now.",
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            redactPreviewForAppLock = false
        )
        val stdNotif = Shadows.shadowOf(notificationManager).getNotification(SmsNotificationHelper.notificationIdForMessage(102L))
        assertNotNull(stdNotif)
        assertEquals(R.drawable.ic_stat_traisms, stdNotif.smallIcon.resId)
        assertEquals(listOf("Archive", "Assign Category", "Delete"), stdNotif.actions.map { it.title.toString() })
        stdNotif.actions.forEach { action ->
            val actionPiShadow = Shadows.shadowOf(action.actionIntent)
            assertTrue((actionPiShadow.flags and PendingIntent.FLAG_IMMUTABLE) != 0)
            assertEquals(0, actionPiShadow.flags and PendingIntent.FLAG_MUTABLE)
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h914dp-xxhdpi")
    fun `MessagesScreen and ArchiveScreen preserve search across activity recreation and clear stranded search when archive empties`(): Unit {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        runBlocking {
            app.container.database.smsDao().insertMessage(
                SmsMessageEntity(
                    systemSmsId = 1201L,
                    threadKey = "+919876543210",
                    rawAddress = "+919876543210",
                    contactName = "HDFC Bank",
                    body = "HDFC alert: account statement ready",
                    bodySha256 = BackupCryptoEngine.sha256Hex("HDFC alert: account statement ready"),
                    timestampMillis = 1_732_500_000_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PERSONAL
                )
            )
        }

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("inbox_search_toggle").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
                composeTestRule.onNodeWithTag("inbox_search_input").performTextInput("HDFC")
                composeTestRule.waitForIdle()
                composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").assertCountEquals(0)

                scenario.recreate()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("inbox_search_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("inbox_search_input").assertIsDisplayed().assertTextContains("HDFC")
                composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").assertCountEquals(0)

                scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                composeTestRule.waitForIdle()
                composeTestRule.onAllNodesWithTag("inbox_search_input").assertCountEquals(0)
                composeTestRule.onNodeWithTag("category_scrollable_tab_row").assertIsDisplayed()
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }

        // ArchiveScreen clears searchQuery when archivedThreads becomes empty
        val arch1 = ThreadSummary(1L, "+919811112222", "+919811112222", "Alice", "Archived 1", 1_700_000_000_000L, SmsCategory.PERSONAL, null, true, 0, 1, "TEST")
        val arch2 = ThreadSummary(2L, "+919822223333", "+919822223333", "Bob", "Archived 2", 1_700_000_001_000L, SmsCategory.PERSONAL, null, true, 0, 1, "TEST")

        withHostActivity { host ->
            var archiveList by mutableStateOf(listOf(arch1))
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ArchiveScreen(
                            archivedThreads = archiveList,
                            onOpenThread = {},
                            onSetThreadArchived = { _, _ -> },
                            onSetThreadsArchived = { _, _ -> },
                            onDeleteThreads = {},
                            onAssignSenderCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("archive_search_input").performTextInput("NONEXISTENT_QUERY")
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("archive_search_input").assertIsDisplayed()
            composeTestRule.onNodeWithText("No matching archived conversations").assertIsDisplayed()

            composeTestRule.onNodeWithTag("archive_search_input").performSemanticsAction(SemanticsActions.SetText) {
                it(androidx.compose.ui.text.AnnotatedString(""))
            }
            composeTestRule.onNodeWithTag("archive_search_input").performTextInput("9811")
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_row_+919811112222").assertIsDisplayed()

            // Emptying archive clears searchQuery so new archived threads are never hidden by stranded filter
            composeTestRule.runOnIdle { archiveList = emptyList() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Archive is clean").assertIsDisplayed()
            composeTestRule.onAllNodesWithTag("archive_search_input").assertCountEquals(0)

            composeTestRule.runOnIdle { archiveList = listOf(arch2) }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_row_+919822223333").assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h914dp-xxhdpi")
    fun `ThreadDetailScreen ComposeSmsScreen BackupScreen and SettingsScreen guard bounds suppress transient one-way footers persist drafts and layout cleanly across 360dp 411dp 526dp and 840dp`(): Unit {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val sampleFile = File(createIsolatedDir("at_att"), "doc.pdf").apply { writeText("pdf-data") }

        val alphaMsg = SmsMessageEntity(
            id = 501L,
            threadKey = "VM-HDFCBK-T",
            rawAddress = "VM-HDFCBK-T",
            body = "Account alert",
            bodySha256 = "sha_alpha",
            timestampMillis = 1_732_500_000_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.TRANSACTIONAL
        )
        val numMsg = SmsMessageEntity(
            id = 502L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            body = "Hello there",
            bodySha256 = "sha_num",
            timestampMillis = 1_732_500_001_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.PERSONAL
        )

        withHostActivity { host ->
            var mode by mutableStateOf("DETAIL")
            var detailKey by mutableStateOf("NUM_9876543210")
            var detailMsgs by mutableStateOf<List<SmsMessageEntity>>(emptyList())
            var vpWidth by mutableStateOf(360.dp)
            var vpHeight by mutableStateOf(740.dp)

            host.setContent {
                TraiSmsTheme(smsFontSize = SmsFontSize.LARGER, smsFontBold = true) {
                    Box(modifier = Modifier.size(vpWidth, vpHeight)) {
                        when (mode) {
                            "DETAIL" -> ThreadDetailScreen(
                                threadKey = detailKey,
                                messages = detailMsgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, _ -> },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                systemSmsHelper = systemSmsHelper
                            )
                            "COMPOSE" -> ComposeSmsScreen(
                                initialRecipient = "",
                                initialBody = "",
                                contactCache = app.container.contactCache,
                                onBack = {},
                                onSendSms = { _, _, _ -> },
                                systemSmsHelper = systemSmsHelper
                            )
                        }
                    }
                }
            }

            // 1. Suppress transient one-way header banner on NUM_, GRP_, and empty alphanumeric messages
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_reply_input").assertIsDisplayed()
            composeTestRule.onAllNodesWithText("One-way alphanumeric sender header", substring = true).assertCountEquals(0)

            composeTestRule.runOnIdle { detailKey = "GRP_ABC"; detailMsgs = emptyList() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_reply_input").assertIsDisplayed()
            composeTestRule.onAllNodesWithText("One-way alphanumeric sender header", substring = true).assertCountEquals(0)

            composeTestRule.runOnIdle { detailKey = "VM-HDFCBK-T"; detailMsgs = emptyList() }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithText("One-way alphanumeric sender header", substring = true).assertCountEquals(0)

            composeTestRule.runOnIdle { detailMsgs = listOf(alphaMsg) }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("One-way alphanumeric sender header (VM-HDFCBK-T)", substring = true).assertIsDisplayed()
            composeTestRule.onAllNodesWithTag("thread_reply_input").assertCountEquals(0)

            // 2. ThreadDetailScreen multi-viewport (360dp, 411dp, 526dp, 840dp) + double-tap attachment remove guard
            composeTestRule.runOnIdle { detailKey = "NUM_9876543210"; detailMsgs = listOf(numMsg) }
            composeTestRule.waitForIdle()
            val viewports = listOf(
                360.dp to 740.dp,
                411.dp to 526.dp,
                526.dp to 740.dp,
                840.dp to 900.dp
            )
            for ((w, h) in viewports) {
                composeTestRule.runOnIdle { vpWidth = w; vpHeight = h }
                composeTestRule.waitForIdle()
                assertWithinViewport("thread_back_button", w, h)
                assertWithinViewport("thread_reply_input", w, h)
                val sendBounds = assertWithinViewport("thread_send_button", w, h)
                assertTrue("Expected >= 48dp touch height on thread_send_button, got ${sendBounds.heightDp}", sendBounds.heightDp >= 47.5.dp)
                assertHorizontallyOrdered("thread_reply_input", "thread_send_button")
                val backDesc = composeTestRule.onNodeWithTag("thread_back_button").fetchSemanticsNode()
                    .config.getOrNull(SemanticsProperties.ContentDescription)
                assertTrue(!backDesc.isNullOrEmpty())
            }

            // Stage pending attachment in ThreadDetailScreen and fire OnClick twice before recomposition
            composeTestRule.onNodeWithTag("thread_attach_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithTag("attach_option_file").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("attach_option_file").performClick()
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                Shadows.shadowOf(host).peekNextStartedActivityForResult() != null
            }
            val detailPick = Shadows.shadowOf(host).nextStartedActivityForResult
            host.activityResultRegistry.dispatchResult(
                detailPick.requestCode,
                Activity.RESULT_OK,
                Intent().setData(Uri.fromFile(sampleFile))
            )
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithTag("remove_pending_attachment_0").fetchSemanticsNodes().isNotEmpty()
            }
            val detailRemoveNode = composeTestRule.onNodeWithTag("remove_pending_attachment_0").fetchSemanticsNode()
            val detailRemoveAction = detailRemoveNode.config[SemanticsActions.OnClick].action
            host.runOnUiThread {
                detailRemoveAction?.invoke()
                detailRemoveAction?.invoke()
            }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("thread_pending_attachments_strip").assertCountEquals(0)

            // 3. ComposeSmsScreen double-tap removeAt guards + multi-viewport checks
            composeTestRule.runOnIdle { mode = "COMPOSE"; vpWidth = 360.dp; vpHeight = 740.dp }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("+919811112222")
            composeTestRule.onNodeWithTag("compose_add_group_recipient_button").performClick()
            composeTestRule.onNodeWithTag("compose_recipient_input").performTextInput("+919822223333")
            composeTestRule.onNodeWithTag("compose_add_group_recipient_button").performClick()
            composeTestRule.waitForIdle()

            val chipNode = composeTestRule.onNodeWithTag("compose_remove_group_recipient_1", useUnmergedTree = true)
                .fetchSemanticsNode().parent!!
            val chipClick = chipNode.config[SemanticsActions.OnClick].action
            host.runOnUiThread {
                chipClick?.invoke()
                chipClick?.invoke()
            }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("compose_remove_group_recipient_0", useUnmergedTree = true).assertCountEquals(1)
            composeTestRule.onAllNodesWithTag("compose_remove_group_recipient_1", useUnmergedTree = true).assertCountEquals(0)

            composeTestRule.onNodeWithTag("compose_attach_button").performClick()
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithTag("attach_option_file").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("attach_option_file").performClick()
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                Shadows.shadowOf(host).peekNextStartedActivityForResult() != null
            }
            val composePick = Shadows.shadowOf(host).nextStartedActivityForResult
            host.activityResultRegistry.dispatchResult(
                composePick.requestCode,
                Activity.RESULT_OK,
                Intent().setData(Uri.fromFile(sampleFile))
            )
            composeTestRule.waitUntil(timeoutMillis = 15_000) {
                composeTestRule.onAllNodesWithTag("remove_pending_attachment_0").fetchSemanticsNodes().isNotEmpty()
            }
            val composeAttRemove = composeTestRule.onNodeWithTag("remove_pending_attachment_0")
                .fetchSemanticsNode().config[SemanticsActions.OnClick].action
            host.runOnUiThread {
                composeAttRemove?.invoke()
                composeAttRemove?.invoke()
            }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("compose_pending_attachments_strip").assertCountEquals(0)

            for ((w, h) in viewports) {
                composeTestRule.runOnIdle { vpWidth = w; vpHeight = h }
                composeTestRule.waitForIdle()
                assertWithinViewport("compose_back_button", w, h)
                assertWithinViewport("compose_recipient_input", w, h)
                assertWithinViewport("compose_body_input", w, h)
                assertWithinViewport("compose_char_counter", w, h, useUnmergedTree = true)
                assertWithinViewport("compose_send_button", w, h)
                assertHorizontallyOrdered("compose_char_counter", "compose_send_button", useUnmergedTree = true)
                assertVerticallyOrdered("compose_body_input", "compose_send_button")
            }
        }

        // 4. rememberSaveable draft persistence across MainActivity recreation (ThreadDetail, Backup, Settings)
        runBlocking {
            app.container.database.smsDao().insertMessage(
                SmsMessageEntity(
                    systemSmsId = 1501L,
                    threadKey = "+919877778888",
                    rawAddress = "+919877778888",
                    body = "Draft test thread",
                    bodySha256 = "sha_draft_thread",
                    timestampMillis = 1_732_500_000_000L,
                    isIncoming = true,
                    isRead = true,
                    category = SmsCategory.PERSONAL
                )
            )
        }
        val threadIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, "+919877778888")
        }
        ActivityScenario.launch<MainActivity>(threadIntent).use { scenario ->
            try {
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("thread_reply_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_reply_input").performTextInput("Unsent reply draft")
                composeTestRule.onNodeWithTag("thread_toggle_subject_button").performClick()
                composeTestRule.onNodeWithTag("thread_mms_subject_input").performTextInput("Draft subject")
                composeTestRule.waitForIdle()

                scenario.recreate()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("thread_reply_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_reply_input").assertTextContains("Unsent reply draft")
                composeTestRule.onNodeWithTag("thread_mms_subject_input").assertTextContains("Draft subject")

                // Navigate back to top-level tabs -> BackupScreen rememberSaveable drafts
                composeTestRule.onNodeWithTag("thread_back_button").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("bottom_nav_backup").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("bottom_nav_backup").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("backup_screen").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("backup_passphrase_input").performScrollTo().performTextInput("UnsavedPass")
                composeTestRule.onNodeWithTag("backup_schedule_custom").performScrollTo().performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithText("Interval (Days, 1–365)").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Interval (Days, 1–365)").performScrollTo().performSemanticsAction(SemanticsActions.SetText) {
                    it(androidx.compose.ui.text.AnnotatedString("45"))
                }
                composeTestRule.waitForIdle()

                scenario.recreate()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("backup_screen").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("backup_passphrase_input").performScrollTo()
                composeTestRule.onNodeWithContentDescription("Toggle password visibility").performClick()
                composeTestRule.onNodeWithTag("backup_passphrase_input").assertTextContains("UnsavedPass")
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithText("Interval (Days, 1–365)").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Interval (Days, 1–365)").performScrollTo().assertTextContains("45")

                // SettingsScreen rememberSaveable customBackupDaysDraft
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("settings_screen").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithText("Every N Days (1–365)").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Every N Days (1–365)").performScrollTo().performSemanticsAction(SemanticsActions.SetText) {
                    it(androidx.compose.ui.text.AnnotatedString("90"))
                }
                composeTestRule.waitForIdle()

                scenario.recreate()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("settings_screen").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithText("Every N Days (1–365)").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Every N Days (1–365)").performScrollTo().assertTextContains("90")
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }
    }

    @Test
    fun `MainActivity defers cold-start deep links until AppLock unlocks and handles launchSingleTop single-step back navigation`(): Unit {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        runBlocking {
            app.container.database.smsDao().insertMessage(
                SmsMessageEntity(
                    systemSmsId = 1601L,
                    threadKey = "+919855551111",
                    rawAddress = "+919855551111",
                    body = "Locked deep-link thread",
                    bodySha256 = "sha_locked_dl",
                    timestampMillis = 1_732_500_000_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PERSONAL
                )
            )
            app.container.settingsStore.updateSettings {
                it.copy(appLockEnabled = true, initialSyncCompleted = true, onboardingDismissed = true)
            }
        }

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setIsDeviceSecure(true)
        val biometricManager = context.getSystemService(BiometricManager::class.java)
        val shadowBiometric = Shadow.extract<ShadowBiometricManager>(biometricManager)
        shadowBiometric.setCanAuthenticate(true)
        shadowBiometric.setAuthenticatorType(BiometricManager.Authenticators.BIOMETRIC_STRONG)

        val deepLinkIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, "+919855551111")
        }

        ActivityScenario.launch<MainActivity>(deepLinkIntent).use { scenario ->
            try {
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("app_lock_gate_screen").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("app_lock_gate_screen").assertIsDisplayed()
                composeTestRule.onAllNodesWithTag("thread_reply_input").assertCountEquals(0)

                // Unlock device and verify deferred deep link executes once settings & session are unlocked
                Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
                composeTestRule.onNodeWithTag("unlock_biometric_button").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("thread_reply_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_reply_input").assertIsDisplayed()
                composeTestRule.onNodeWithText("Locked deep-link thread").assertIsDisplayed()

                // Single back step returns cleanly to MessagesScreen
                composeTestRule.onNodeWithTag("thread_back_button").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("inbox_search_toggle").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("thread_reply_input").assertCountEquals(0)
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

    @Suppress("unused")
    private suspend fun withHostActivitySuspend(block: suspend (ComponentActivity) -> Unit) {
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

    private val DpRect.widthDp: Dp
        get() = right - left

    private val DpRect.heightDp: Dp
        get() = bottom - top

    private fun assertWithinViewport(
        tag: String,
        maxWidth: Dp,
        maxHeight: Dp,
        useUnmergedTree: Boolean = false
    ): DpRect {
        val node = composeTestRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$tag width <= 0 (${bounds.widthDp})", bounds.widthDp > 0.dp)
        assertTrue("$tag height <= 0 (${bounds.heightDp})", bounds.heightDp > 0.dp)
        assertTrue("$tag left clipped (${bounds.left})", bounds.left >= (-1).dp)
        assertTrue("$tag right clipped (${bounds.right} > $maxWidth)", bounds.right <= maxWidth + 1.dp)
        assertTrue("$tag top clipped (${bounds.top})", bounds.top >= (-1).dp)
        assertTrue("$tag bottom clipped (${bounds.bottom} > $maxHeight)", bounds.bottom <= maxHeight + 1.dp)
        return bounds
    }

    private fun assertHorizontallyOrdered(
        leftTag: String,
        rightTag: String,
        useUnmergedTree: Boolean = false
    ) {
        val leftBounds = composeTestRule.onNodeWithTag(leftTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        val rightBounds = composeTestRule.onNodeWithTag(rightTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        assertTrue(
            "$leftTag (right=${leftBounds.right}) overlaps $rightTag (left=${rightBounds.left})",
            leftBounds.right <= rightBounds.left + 1.dp
        )
    }

    private fun assertVerticallyOrdered(
        topTag: String,
        bottomTag: String,
        useUnmergedTree: Boolean = false
    ) {
        val topBounds = composeTestRule.onNodeWithTag(topTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        val bottomBounds = composeTestRule.onNodeWithTag(bottomTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        assertTrue(
            "$topTag (bottom=${topBounds.bottom}) overlaps $bottomTag (top=${bottomBounds.top})",
            topBounds.bottom <= bottomBounds.top + 1.dp
        )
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
        @Volatile
        var sawWtFailure = false

        override fun onCreate(): Boolean = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
        override fun getType(uri: Uri): String? = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            if (mode == "wt") {
                sawWtFailure = true
                throw UnsupportedOperationException("Truncate mode wt is not supported by SAF provider")
            }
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

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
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

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
        }

        fun partsForMms(mmsId: Long): List<PartRow> = partRows.values.filter { it.mmsId == mmsId }

        fun seedMmsWithParts(
            id: Long,
            threadId: Long,
            dateSec: Long,
            box: Int,
            read: Int,
            subject: String?,
            creator: String,
            fromAddress: String,
            toAddresses: List<String>,
            customParts: List<Triple<String, String?, String?>>
        ) {
            mmsRows[id] = MmsRow(id, threadId, dateSec, box, read, subject, creator)
            addrRows.add(AddrRow(id, fromAddress, 137))
            toAddresses.forEach { addrRows.add(AddrRow(id, it, 151)) }
            customParts.forEach { (ct, name, text) ->
                val partId = nextPartId.incrementAndGet()
                val blob = if (text == null && !ct.substringBefore(';').trim().equals("text/plain", ignoreCase = true)) {
                    File(blobDir, "seed_$partId.bin").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
                } else null
                partRows[partId] = PartRow(partId, id, ct, name, text, blob)
            }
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

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) { list = items }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            if (uri.toString().contains("phone_lookup")) {
                val c = MatrixCursor(arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME))
                list.forEach { (n, _) -> c.addRow(arrayOf(n)) }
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
        private const val SAF_TEST_AUTHORITY = "com.example.test.safdrive"
    }
}

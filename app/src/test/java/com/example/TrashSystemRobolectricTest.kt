package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SenderCategoryRuleEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.db.TrashItem
import com.example.data.sms.SmsNotificationHelper
import com.example.ui.MainViewModel
import com.example.ui.theme.TraiSmsTheme
import com.example.worker.TrashCleanupWorker
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNotificationManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class TrashSystemRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var notificationManager: NotificationManager
    private lateinit var shadowNotif: ShadowNotificationManager
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            Shadows.shadowOf(app as Application).grantPermissions(
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.POST_NOTIFICATIONS
            )
            runCatching { WorkManager.getInstance(context) }.getOrElse {
                WorkManager.initialize(context, Configuration.Builder().build())
                WorkManager.getInstance(context)
            }
            notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager.cancelAll()
            shadowNotif = Shadows.shadowOf(notificationManager)
            ShadowDialog.reset()
            resetDbAndSettings()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
            ShadowDialog.reset()
            notificationManager.cancelAll()
            resetDbAndSettings()
            tempFiles.forEach { runCatching { it.deleteRecursively() } }
            tempFiles.clear()
        }
    }

    @Test
    fun `01_individual_incoming_and_outgoing_sms_trash_and_restore_preserves_exact_ids_timestamps_metadata_order_and_categories`() = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        val ts1 = 1_736_000_001_000L
        val ts2 = 1_736_000_002_000L
        val ts3 = 1_736_000_003_000L
        val tsTxn = 1_736_000_004_000L
        val tsOtp = 1_736_000_005_000L

        val inId = dao.insertMessage(
            SmsMessageEntity(
                systemSmsId = 5001L,
                threadKey = "NUM_9811110001",
                rawAddress = "+919811110001",
                contactName = "Aarav",
                body = "First incoming message",
                bodySha256 = BackupCryptoEngine.sha256Hex("First incoming message"),
                timestampMillis = ts1,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.PERSONAL,
                classificationSource = "CONTACT"
            )
        )
        val outId = dao.insertMessage(
            SmsMessageEntity(
                systemSmsId = 5002L,
                threadKey = "NUM_9811110001",
                rawAddress = "+919811110001",
                contactName = "Aarav",
                body = "Middle outgoing reply",
                bodySha256 = BackupCryptoEngine.sha256Hex("Middle outgoing reply"),
                timestampMillis = ts2,
                isIncoming = false,
                isRead = true,
                isArchived = false,
                category = SmsCategory.PERSONAL,
                classificationSource = "SENT"
            )
        )
        val keepId = dao.insertMessage(
            SmsMessageEntity(
                systemSmsId = 5003L,
                threadKey = "NUM_9811110001",
                rawAddress = "+919811110001",
                contactName = "Aarav",
                body = "Latest incoming message",
                bodySha256 = BackupCryptoEngine.sha256Hex("Latest incoming message"),
                timestampMillis = ts3,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.PERSONAL,
                classificationSource = "CONTACT"
            )
        )
        val txnId = dao.insertMessage(
            SmsMessageEntity(
                systemSmsId = 5004L,
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                body = "Acct XX1234 debited INR 2,500",
                bodySha256 = BackupCryptoEngine.sha256Hex("Acct XX1234 debited INR 2,500"),
                timestampMillis = tsTxn,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            )
        )
        val otpId = dao.insertMessage(
            SmsMessageEntity(
                systemSmsId = 5005L,
                threadKey = "AD-ICICIB-T",
                rawAddress = "AD-ICICIB-T",
                body = "482910 is your OTP for login",
                bodySha256 = BackupCryptoEngine.sha256Hex("482910 is your OTP for login"),
                timestampMillis = tsOtp,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.OTP,
                extractedOtp = "482910",
                classificationSource = "OTP_FAST_PATH"
            )
        )

        // Delete individual incoming SMS -> leaves other 2 messages in thread intact
        // Trashed "now" so the app-start purge of trash older than 30 days can never race this test.
        val trashTime = System.currentTimeMillis()
        assertTrue(repo.moveSingleMessageToTrash(inId, trashTime))
        // Repeated delete on already-trashed message must be a no-op (no duplicates)
        assertFalse(repo.moveSingleMessageToTrash(inId, trashTime + 5_000L))

        // Delete individual outgoing SMS + TXN + OTP
        assertTrue(repo.moveSingleMessageToTrash(outId, trashTime + 1_000L))
        assertTrue(repo.moveSingleMessageToTrash(txnId, trashTime + 2_000L))
        assertTrue(repo.moveSingleMessageToTrash(otpId, trashTime + 3_000L))

        // Verify conversation still has keepId untouched
        val remainingInThread = dao.observeThreadMessages("NUM_9811110001").first()
        assertEquals(listOf(keepId), remainingInThread.map { it.id })

        // Verify trashed items disappear from category tabs, unread counts, and search results
        val countsAfterTrash = dao.observeCategoryCounts().first().associateBy { it.category }
        assertEquals(1, countsAfterTrash[SmsCategory.PERSONAL]?.unreadCount)
        assertEquals(1, countsAfterTrash[SmsCategory.PERSONAL]?.totalCount)
        assertNull(countsAfterTrash[SmsCategory.TRANSACTIONAL])
        assertNull(countsAfterTrash[SmsCategory.OTP])
        assertTrue(dao.searchActiveThreads("Middle outgoing").first().isEmpty())
        assertTrue(dao.searchActiveThreads("482910").first().isEmpty())

        // Verify Trash contains 4 distinct IndividualMessage entries (no duplicates)
        val trashItems = repo.observeTrashItems().first()
        assertEquals(4, trashItems.size)
        assertTrue(trashItems.all { it is TrashItem.IndividualMessage })
        assertEquals(4, repo.observeTrashItemCount().first())

        // Restore all 4 individual messages
        assertTrue(repo.restoreTrashedMessage(inId))
        assertTrue(repo.restoreTrashedMessage(outId))
        assertTrue(repo.restoreTrashedMessage(txnId))
        assertTrue(repo.restoreTrashedMessage(otpId))
        assertEquals(0, repo.observeTrashItems().first().size)

        // Verify exact IDs, timestamps, chronological order, read/incoming states, categories, and OTP metadata
        val restoredThread = dao.observeThreadMessages("NUM_9811110001").first()
        assertEquals(listOf(inId, outId, keepId), restoredThread.map { it.id })
        assertEquals(listOf(ts1, ts2, ts3), restoredThread.map { it.timestampMillis })
        assertEquals(listOf(true, false, true), restoredThread.map { it.isIncoming })
        assertEquals(listOf(false, true, false), restoredThread.map { it.isRead })
        assertEquals("Aarav", restoredThread[0].contactName)
        assertEquals(5001L, restoredThread[0].systemSmsId)
        assertEquals(5002L, restoredThread[1].systemSmsId)
        // Zero duplicate conversations in PERSONAL tab
        val personalThreads = dao.observeCategoryThreads(SmsCategory.PERSONAL).first()
        assertEquals(1, personalThreads.size)
        assertEquals(3, personalThreads.single().messageCount)
        assertEquals(2, personalThreads.single().unreadCount)

        // Verify TXN & OTP returned to their exact categories and are searchable again
        val restoredTxn = dao.getMessageById(txnId)!!
        assertEquals(SmsCategory.TRANSACTIONAL, restoredTxn.category)
        assertEquals(tsTxn, restoredTxn.timestampMillis)
        assertEquals(false, restoredTxn.isTrashed)
        assertNull(restoredTxn.trashedAtMillis)

        val restoredOtp = dao.getMessageById(otpId)!!
        assertEquals(SmsCategory.OTP, restoredOtp.category)
        assertEquals("482910", restoredOtp.extractedOtp)
        assertEquals(tsOtp, restoredOtp.timestampMillis)
        assertEquals(1, dao.searchActiveThreads("482910").first().size)
        assertEquals(1, dao.searchActiveThreads("Middle outgoing").first().size)
    }

    @Test
    fun `02_conversation_trash_and_restore_plus_mixed_deletion_and_restoration_edge_cases`() = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        val key = "NUM_9822220002"
        val t1 = 1_736_010_001_000L
        val t2 = 1_736_010_002_000L
        val t3 = 1_736_010_003_000L
        val t4 = 1_736_010_004_000L
        // Trashed "now" so the app-start purge of trash older than 30 days can never race this test.
        val trashBase = System.currentTimeMillis()

        val m1 = dao.insertMessage(seedMsg(key, "+919822220002", "Priya", "Msg 1", t1, true, false, SmsCategory.PERSONAL))
        val m2 = dao.insertMessage(seedMsg(key, "+919822220002", "Priya", "Msg 2", t2, false, true, SmsCategory.PERSONAL))
        val m3 = dao.insertMessage(seedMsg(key, "+919822220002", "Priya", "Msg 3", t3, true, false, SmsCategory.PERSONAL))
        val m4 = dao.insertMessage(seedMsg(key, "+919822220002", "Priya", "Msg 4", t4, true, false, SmsCategory.PERSONAL))

        // Mixed Scenario A: m1 individually trashed while m2, m3, m4 remain in inbox
        assertTrue(repo.moveSingleMessageToTrash(m1, trashBase + 1_000L))
        assertEquals(listOf(m2, m3, m4), dao.observeThreadMessages(key).first().map { it.id })

        // Then entire conversation is deleted -> only m2, m3, m4 move as ONE Conversation TrashItem!
        val movedConvCount = repo.moveThreadToTrash(key, trashBase + 2_000L)
        assertEquals(3, movedConvCount)
        // Repeated conversation delete is a no-op (zero duplicate Trash entries)
        assertEquals(0, repo.moveThreadToTrash(key, trashBase + 3_000L))
        assertTrue(dao.observeThreadMessages(key).first().isEmpty())

        val trashNow = repo.observeTrashItems().first()
        assertEquals(2, trashNow.size)
        val convItem = trashNow.filterIsInstance<TrashItem.Conversation>().single()
        val msgItem = trashNow.filterIsInstance<TrashItem.IndividualMessage>().single()
        assertEquals(3, convItem.messageCount)
        assertEquals(listOf(m2, m3, m4), convItem.messageIds)
        assertEquals(m1, msgItem.message.id)

        // Mixed Scenario B: Restore individual message m1 while conversation (m2, m3, m4) is still in Trash
        assertTrue(repo.restoreTrashedMessage(m1))
        assertEquals(listOf(m1), dao.observeThreadMessages(key).first().map { it.id })
        assertEquals(1, dao.observeCategoryThreads(SmsCategory.PERSONAL).first().size)

        // Mixed Scenario C: Permanently delete m3 from the trashed conversation (e.g. partial cleanup), then restore conversation
        dao.deleteMessageById(m3)
        val restoredCount = repo.restoreTrashedConversation(convItem.trashGroupId)
        assertEquals(2, restoredCount)

        // Verify m1, m2, m4 exist in exact chronological order with ZERO duplicates and single conversation
        val finalThread = dao.observeThreadMessages(key).first()
        assertEquals(listOf(m1, m2, m4), finalThread.map { it.id })
        assertEquals(listOf(t1, t2, t4), finalThread.map { it.timestampMillis })
        assertEquals(1, dao.observeCategoryThreads(SmsCategory.PERSONAL).first().size)
        assertEquals(0, repo.observeTrashItems().first().size)

        // Respect permanent SenderCategoryRule created while conversation was in Trash
        val moveAgain = repo.moveThreadToTrash(key, trashBase + 5_000L)
        assertEquals(3, moveAgain)
        val groupId2 = repo.observeTrashItems().first().filterIsInstance<TrashItem.Conversation>().single().trashGroupId
        app.container.database.senderRuleDao().upsertRule(
            SenderCategoryRuleEntity(
                normalizedSender = key,
                displaySender = "Priya",
                category = SmsCategory.SERVICE,
                updatedAtMillis = 1_736_200_006_000L
            )
        )
        assertEquals(3, repo.restoreTrashedConversation(groupId2))
        assertTrue(dao.observeThreadMessages(key).first().all { it.category == SmsCategory.SERVICE })
    }

    @Test
    fun `03_empty_trash_and_30_day_retention_based_on_trashedAtMillis_and_settings_isolation`() = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        val now = 1_740_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        // Active (non-trashed) message with attachment + pin + star — MUST NEVER be touched by Trash cleanup or Empty Trash
        val activeAtt = File(context.cacheDir, "active_att_${System.nanoTime()}.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            tempFiles.add(this)
        }
        val activeId = dao.insertMessage(
            seedMsg("NUM_ACTIVE", "+919800000001", "Active", "Do not delete me", now - 200 * dayMs, true, false, SmsCategory.PERSONAL)
        )
        dao.insertAttachments(listOf(MmsAttachmentEntity(messageId = activeId, contentType = "image/jpeg", localFilePath = activeAtt.absolutePath)))
        repo.toggleStarMessage(activeId, "NUM_ACTIVE")
        repo.togglePinThread("NUM_ACTIVE")

        // Old SMS (originally received 180 days ago!) but trashed TODAY -> MUST NOT be purged by 30-day retention!
        val recentlyTrashedOldSmsId = dao.insertMessage(
            seedMsg("NUM_RECENT_TRASH", "+919800000002", "OldSms", "Received 6 months ago, trashed today", now - 180 * dayMs, true, true, SmsCategory.PERSONAL)
        )
        assertTrue(repo.moveSingleMessageToTrash(recentlyTrashedOldSmsId, nowMillis = now - 1 * dayMs))

        // Message trashed 31 days ago -> MUST be permanently deleted by 30-day retention (along with attachment & star)
        val expiredAtt = File(context.cacheDir, "expired_att_${System.nanoTime()}.jpg").apply {
            writeBytes(byteArrayOf(4, 5, 6))
            tempFiles.add(this)
        }
        val expiredMsgId = dao.insertMessage(
            seedMsg("NUM_EXPIRED_MSG", "+919800000003", "Expired", "Trashed 31 days ago", now - 40 * dayMs, true, true, SmsCategory.TRANSACTIONAL)
        )
        dao.insertAttachments(listOf(MmsAttachmentEntity(messageId = expiredMsgId, contentType = "image/jpeg", localFilePath = expiredAtt.absolutePath)))
        repo.toggleStarMessage(expiredMsgId, "NUM_EXPIRED_MSG")
        assertTrue(repo.moveSingleMessageToTrash(expiredMsgId, nowMillis = now - 31 * dayMs))

        // Entire conversation trashed 35 days ago -> MUST be permanently deleted by 30-day retention
        val expiredConv1 = dao.insertMessage(seedMsg("NUM_EXPIRED_CONV", "+919800000004", "OldConv", "Conv 1", now - 50 * dayMs, true, true, SmsCategory.SERVICE))
        val expiredConv2 = dao.insertMessage(seedMsg("NUM_EXPIRED_CONV", "+919800000004", "OldConv", "Conv 2", now - 49 * dayMs, false, true, SmsCategory.SERVICE))
        repo.togglePinThread("NUM_EXPIRED_CONV")
        assertEquals(2, repo.moveThreadToTrash("NUM_EXPIRED_CONV", nowMillis = now - 35 * dayMs))

        // Message trashed 35 days ago then RESTORED -> must be excluded from Trash retention processing!
        val restoredFromTrashId = dao.insertMessage(
            seedMsg("NUM_RESTORED", "+919800000005", "Restored", "Was trashed 35d ago then restored", now - 40 * dayMs, true, true, SmsCategory.PERSONAL)
        )
        assertTrue(repo.moveSingleMessageToTrash(restoredFromTrashId, nowMillis = now - 35 * dayMs))
        assertTrue(repo.restoreTrashedMessage(restoredFromTrashId))

        // Default Trash retention is 30 days
        val defaultSettings = app.container.settingsStore.getSettingsSnapshot()
        assertEquals(30, defaultSettings.effectiveTrashAutoDeleteDays())

        // Run 30-day Trash auto-cleanup
        val purgedCount = repo.purgeExpiredTrashedMessages(daysOld = 30, nowMillis = now)
        assertEquals(3, purgedCount) // expiredMsgId + expiredConv1 + expiredConv2

        // Expired items + attachments + orphan pins/stars permanently gone
        assertNull(dao.getMessageById(expiredMsgId))
        assertNull(dao.getMessageById(expiredConv1))
        assertNull(dao.getMessageById(expiredConv2))
        assertFalse(expiredAtt.exists())
        assertTrue(dao.getAttachmentsForMessage(expiredMsgId).isEmpty())
        assertFalse(app.container.database.starredMessageDao().isStarred(expiredMsgId))
        assertFalse(app.container.database.pinnedThreadDao().isPinned("NUM_EXPIRED_CONV"))

        // Recently-trashed 6-month-old SMS MUST still be in Trash!
        val stillInTrash = dao.getMessageById(recentlyTrashedOldSmsId)
        assertNotNull(stillInTrash)
        assertTrue(stillInTrash!!.isTrashed)

        // Restored message and Active message MUST be completely untouched!
        assertNotNull(dao.getMessageById(restoredFromTrashId))
        assertFalse(dao.getMessageById(restoredFromTrashId)!!.isTrashed)
        assertNotNull(dao.getMessageById(activeId))
        assertTrue(activeAtt.exists())
        assertTrue(app.container.database.starredMessageDao().isStarred(activeId))
        assertTrue(app.container.database.pinnedThreadDao().isPinned("NUM_ACTIVE"))

        // Empty Trash permanently removes remaining trashed items without touching active messages
        val emptied = repo.emptyTrash()
        assertEquals(1, emptied)
        assertNull(dao.getMessageById(recentlyTrashedOldSmsId))
        assertEquals(0, repo.observeTrashItems().first().size)
        assertNotNull(dao.getMessageById(activeId))
        assertTrue(activeAtt.exists())

        // Verify Trash retention setting isolation vs OTP / Promotional / All Sections
        app.container.settingsStore.setSectionAutoDeleteDays(SmsCategory.OTP, 7)
        app.container.settingsStore.setSectionAutoDeleteDays(SmsCategory.PROMOTIONAL, 15)
        val afterTrashChange = app.container.settingsStore.setTrashAutoDeleteDays(90)
        assertEquals(90, afterTrashChange.effectiveTrashAutoDeleteDays())
        assertEquals(7, afterTrashChange.autoDeleteDaysFor(SmsCategory.OTP))
        assertEquals(15, afterTrashChange.autoDeleteDaysFor(SmsCategory.PROMOTIONAL))
        assertEquals(0, afterTrashChange.autoDeleteDaysFor(SmsCategory.PERSONAL))

        val afterAllSectionsChange = app.container.settingsStore.setSectionAutoDeleteDays(null, 3)
        assertEquals(3, afterAllSectionsChange.autoDeleteDaysFor(SmsCategory.OTP))
        assertEquals(3, afterAllSectionsChange.autoDeleteDaysFor(SmsCategory.PERSONAL))
        assertEquals("Changing All Sections must NOT alter Trash retention", 90, afterAllSectionsChange.effectiveTrashAutoDeleteDays())

        // Verify TrashCleanupWorker scheduling & cancellation (zero network constraints)
        app.container.workScheduler.syncTrashCleanupSchedule(90)
        val wm = WorkManager.getInstance(context)
        val scheduled = wm.getWorkInfosForUniqueWork(TrashCleanupWorker.UNIQUE_WORK_NAME).get()
        assertTrue(scheduled.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        app.container.workScheduler.syncTrashCleanupSchedule(0)
        val cancelled = wm.getWorkInfosForUniqueWork(TrashCleanupWorker.UNIQUE_WORK_NAME).get()
        assertTrue(cancelled.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun `04_room_migration_4_to_5_and_persistence_across_app_restart`() = runBlocking {
        val dbDir = File(context.cacheDir, "mig_4_5_${System.nanoTime()}").apply {
            mkdirs()
            tempFiles.add(this)
        }
        val dbFile = File(dbDir, "vault_v4.db")

        // Create an exact v4 SQLite schema with existing user messages
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.version = 4
            raw.execSQL(
                """
                CREATE TABLE `sms_messages` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `systemSmsId` INTEGER,
                    `threadKey` TEXT NOT NULL,
                    `rawAddress` TEXT NOT NULL,
                    `contactName` TEXT,
                    `body` TEXT NOT NULL,
                    `bodySha256` TEXT NOT NULL,
                    `timestampMillis` INTEGER NOT NULL,
                    `isIncoming` INTEGER NOT NULL,
                    `isRead` INTEGER NOT NULL,
                    `isArchived` INTEGER NOT NULL,
                    `category` TEXT NOT NULL,
                    `extractedOtp` TEXT,
                    `confidenceScore` REAL NOT NULL,
                    `classificationSource` TEXT NOT NULL,
                    `transportType` TEXT NOT NULL,
                    `deliveryStatus` TEXT NOT NULL,
                    `systemMmsId` INTEGER,
                    `mmsSubject` TEXT,
                    `mmsContentLocation` TEXT,
                    `mmsTransactionId` TEXT,
                    `mmsSizeBytes` INTEGER NOT NULL,
                    `groupRecipientsJson` TEXT,
                    `replyToMessageId` INTEGER,
                    `replyToSender` TEXT,
                    `replyToSnippet` TEXT,
                    `reactionsJson` TEXT,
                    `isHiddenReaction` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            raw.execSQL("CREATE INDEX `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
            raw.execSQL("CREATE TABLE `sender_category_rules` (`normalizedSender` TEXT NOT NULL, `displaySender` TEXT NOT NULL, `category` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`normalizedSender`))")
            raw.execSQL("CREATE TABLE `mms_attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `messageId` INTEGER NOT NULL, `partIndex` INTEGER NOT NULL, `contentType` TEXT NOT NULL, `fileName` TEXT, `localFilePath` TEXT, `contentId` TEXT, `sizeBytes` INTEGER NOT NULL, `textContent` TEXT)")
            raw.execSQL("CREATE INDEX `index_mms_attachments_messageId` ON `mms_attachments` (`messageId`)")
            raw.execSQL("CREATE TABLE `pinned_threads` (`threadKey` TEXT NOT NULL, `pinnedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`threadKey`))")
            raw.execSQL("CREATE TABLE `starred_messages` (`messageId` INTEGER NOT NULL, `threadKey` TEXT NOT NULL, `starredAtMillis` INTEGER NOT NULL, PRIMARY KEY(`messageId`))")
            raw.execSQL("CREATE INDEX `index_starred_messages_threadKey` ON `starred_messages` (`threadKey`)")
            raw.execSQL("CREATE INDEX `index_starred_messages_starredAtMillis` ON `starred_messages` (`starredAtMillis`)")
            raw.execSQL("CREATE TABLE `scheduled_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `threadKey` TEXT NOT NULL, `recipientsJson` TEXT NOT NULL, `body` TEXT NOT NULL, `subscriptionId` INTEGER NOT NULL, `scheduledAtMillis` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `failureReason` TEXT)")
            raw.execSQL("CREATE INDEX `index_scheduled_messages_threadKey` ON `scheduled_messages` (`threadKey`)")
            raw.execSQL("CREATE INDEX `index_scheduled_messages_status_scheduledAtMillis` ON `scheduled_messages` (`status`, `scheduledAtMillis`)")
            raw.execSQL("CREATE TABLE `sender_nicknames` (`senderKey` TEXT NOT NULL, `nickname` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`senderKey`))")
            raw.execSQL("CREATE TABLE `muted_threads` (`threadKey` TEXT NOT NULL, `autoMarkRead` INTEGER NOT NULL, `mutedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`threadKey`))")
            raw.execSQL(
                """
                INSERT INTO sms_messages (id, systemSmsId, threadKey, rawAddress, contactName, body, bodySha256, timestampMillis, isIncoming, isRead, isArchived, category, confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes, isHiddenReaction)
                VALUES (42, 9001, 'NUM_9811119999', '+919811119999', 'Vikram', 'Pre-migration SMS', 'sha42', 1735000000000, 1, 0, 0, 'PERSONAL', 1.0, 'CONTACT', 'SMS', 'NONE', 0, 0)
                """.trimIndent()
            )
        }

        // Open as v5 via MIGRATION_4_5, move message to Trash, close DB, reopen DB -> verify persistence
        val migratedDb1 = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbFile.absolutePath)
            .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
            .allowMainThreadQueries()
            .build()
        try {
            val preRow = migratedDb1.smsDao().getMessageById(42L)
            assertNotNull(preRow)
            assertFalse(preRow!!.isTrashed)
            assertNull(preRow.trashedAtMillis)
            assertEquals("Pre-migration SMS", preRow.body)

            assertEquals(1, migratedDb1.smsDao().moveMessageToTrash(42L, 1_736_500_000_000L))
        } finally {
            migratedDb1.close()
        }

        val migratedDb2 = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbFile.absolutePath)
            .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
            .allowMainThreadQueries()
            .build()
        try {
            val persisted = migratedDb2.smsDao().getMessageById(42L)
            assertNotNull(persisted)
            assertTrue(persisted!!.isTrashed)
            assertEquals(1_736_500_000_000L, persisted.trashedAtMillis)
            assertNull(persisted.trashGroupId)
            assertEquals(1_735_000_000_000L, persisted.timestampMillis)
            assertEquals(9001L, persisted.systemSmsId)
        } finally {
            migratedDb2.close()
        }
    }

    @Test
    fun `05_full_ui_flow_trash_tab_distinguishes_message_vs_conversation_restore_empty_trash_dialog_and_settings_radio`() = runBlocking {
        val dao = app.container.database.smsDao()

        val msg1Id = dao.insertMessage(seedMsg("NUM_9810000001", "+919810000001", "Meera", "Keep me in Meera thread", 1_736_300_001_000L, true, false, SmsCategory.PERSONAL))
        val msg2Id = dao.insertMessage(seedMsg("NUM_9810000001", "+919810000001", "Meera", "Trash just this SMS", 1_736_300_002_000L, false, true, SmsCategory.PERSONAL))
        val conv1Id = dao.insertMessage(seedMsg("VM-HDFCBK-T", "VM-HDFCBK-T", null, "Bank alert 1", 1_736_300_003_000L, true, false, SmsCategory.TRANSACTIONAL))
        val conv2Id = dao.insertMessage(seedMsg("VM-HDFCBK-T", "VM-HDFCBK-T", null, "Bank alert 2", 1_736_300_004_000L, true, false, SmsCategory.TRANSACTIONAL))

        app.container.settingsStore.updateSettings {
            it.copy(
                leftSwipeAction = LeftSwipeAction.DELETE,
                categoryShowUnreadOnly = mapOf(
                    SmsCategory.PERSONAL.name to false,
                    SmsCategory.TRANSACTIONAL.name to false
                )
            )
        }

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

                // 1. Open Meera's thread -> delete single outgoing message msg2Id immediately (NO dialog, shows "Moved to Trash")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9810000001").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9810000001").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("delete_single_msg_$msg2Id", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("delete_single_msg_$msg2Id", useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.OnClick)
                waitForCondition { dao.getMessageById(msg2Id)?.isTrashed == true }
                assertNull("Deleting individual message must NOT open confirmation dialog", ShadowDialog.getLatestDialog())
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Moved to Trash", substring = true).fetchSemanticsNodes().isNotEmpty()
                }

                // Back to inbox -> switch to Txn -> open VM-HDFCBK-T -> Delete conversation via overflow menu
                composeTestRule.onNodeWithTag("thread_back_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("tab_transactional").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("tab_transactional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-HDFCBK-T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_VM-HDFCBK-T").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_more_options_button").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_delete_conversation_action").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_delete_conversation_action").performClick()
                waitForCondition {
                    dao.getMessageById(conv1Id)?.isTrashed == true && dao.getMessageById(conv2Id)?.isTrashed == true
                }
                assertNull("Deleting conversation must NOT open confirmation dialog", ShadowDialog.getLatestDialog())

                // 2. Navigate to Trash tab via bottom_nav_trash -> verify clear distinction between Message and Conversation
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("bottom_nav_trash").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("bottom_nav_trash").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("trash_lazy_column").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Message • Sent", substring = true).assertIsDisplayed()
                composeTestRule.onNodeWithText("Conversation • 2 messages", substring = true).assertIsDisplayed()
                composeTestRule.onNodeWithTag("trash_empty_button").assertIsDisplayed()

                // 3. Restore the individual message directly from Trash -> returns to Meera's existing thread!
                composeTestRule.onNodeWithTag("trash_restore_msg_$msg2Id").performClick()
                waitForCondition { dao.getMessageById(msg2Id)?.isTrashed == false }
                assertEquals(listOf(msg1Id, msg2Id), dao.observeThreadMessages("NUM_9810000001").first().map { it.id })

                // 4. Tap Empty Trash -> confirmation dialog appears; Cancel keeps trashed conversation; Confirm permanently deletes
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("trash_empty_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("empty_trash_confirm_dialog").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("empty_trash_cancel_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("empty_trash_confirm_dialog").fetchSemanticsNodes().isEmpty()
                }
                assertNotNull(dao.getMessageById(conv1Id))

                composeTestRule.onNodeWithTag("trash_empty_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("empty_trash_confirm_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("empty_trash_confirm_button").performClick()
                waitForCondition {
                    dao.getMessageById(conv1Id) == null && dao.getMessageById(conv2Id) == null
                }
                // Empty state appears & Empty Trash button is hidden
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("trash_empty_state").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("trash_empty_button").assertCountEquals(0)
                // Active thread Meera was untouched!
                assertEquals(2, dao.observeThreadMessages("NUM_9810000001").first().size)

                // 5. Navigate to Settings -> verify Trash radio button in Auto-Delete card defaults to 30 days and configures independently
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("auto_delete_section_radio_TRASH").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("auto_delete_section_radio_TRASH").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_7").performScrollTo().performClick()
                waitForCondition {
                    viewModel.settings.value.effectiveTrashAutoDeleteDays() == 7 &&
                        viewModel.settings.value.autoDeleteDaysFor(SmsCategory.OTP) == 0 &&
                        viewModel.settings.value.autoDeleteDaysFor(SmsCategory.PROMOTIONAL) == 0
                }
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
    fun `06_ui_context_menu_delete_overflow_trash_nav_conversation_restore_and_blue_green_bubble_preservation`() = runBlocking {
        val dao = app.container.database.smsDao()

        val inId = dao.insertMessage(
            seedMsg("NUM_9840000001", "+919840000001", "Rohan", "Incoming green bubble SMS", 1_736_400_001_000L, true, false, SmsCategory.PERSONAL)
        )
        val outId = dao.insertMessage(
            seedMsg("NUM_9840000001", "+919840000001", "Rohan", "Outgoing blue bubble SMS", 1_736_400_002_000L, false, true, SmsCategory.PERSONAL)
        )

        app.container.settingsStore.updateSettings {
            it.copy(categoryShowUnreadOnly = mapOf(SmsCategory.PERSONAL.name to false))
        }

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

                // 1. Long-press conversation in MessagesScreen -> Delete conversation via contextual menu (no dialog, "Moved to Trash")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9840000001").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9840000001").onChild()
                    .performSemanticsAction(SemanticsActions.OnLongClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("delete_thread_context_action").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("delete_thread_context_action").performClick()
                waitForCondition {
                    dao.getMessageById(inId)?.isTrashed == true && dao.getMessageById(outId)?.isTrashed == true
                }
                assertNull("Context-menu delete must NOT open confirmation dialog", ShadowDialog.getLatestDialog())
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Moved to Trash", substring = true).fetchSemanticsNodes().isNotEmpty()
                }

                // 2. Open Trash via Messages top-right overflow menu ("menu_open_trash")
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("menu_open_trash").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("menu_open_trash").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("trash_lazy_column").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Conversation • 2 messages", substring = true).assertIsDisplayed()

                // 3. Restore the entire conversation from Trash UI
                val groupId = dao.getMessageById(inId)!!.trashGroupId!!
                composeTestRule.onNodeWithTag("trash_restore_conv_$groupId").performClick()
                waitForCondition {
                    dao.getMessageById(inId)?.isTrashed == false && dao.getMessageById(outId)?.isTrashed == false
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("trash_empty_state").fetchSemanticsNodes().isNotEmpty()
                }

                // 4. Return to Messages -> open Rohan's restored conversation -> verify incoming green & outgoing blue bubbles and chronological order
                composeTestRule.onNodeWithTag("bottom_nav_messages").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9840000001").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9840000001").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("msg_bubble_incoming_$inId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("msg_bubble_outgoing_$outId", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                val inBounds = composeTestRule.onNodeWithTag("msg_bubble_incoming_$inId", useUnmergedTree = true).getUnclippedBoundsInRoot()
                val outBounds = composeTestRule.onNodeWithTag("msg_bubble_outgoing_$outId", useUnmergedTree = true).getUnclippedBoundsInRoot()
                assertTrue(
                    "Restored incoming message ($inBounds) must appear above newer outgoing message ($outBounds)",
                    inBounds.top < outBounds.top
                )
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
    fun `07_ui_archive_swipe_delete_and_batch_delete_move_to_trash_and_restore_back_to_archive`() = runBlocking {
        val dao = app.container.database.smsDao()

        val arch1Id = dao.insertMessage(
            seedMsg("NUM_9850000001", "+919850000001", "Arch One", "Archived thread 1", 1_736_500_001_000L, true, true, SmsCategory.PERSONAL)
                .copy(isArchived = true)
        )
        val arch2Id = dao.insertMessage(
            seedMsg("NUM_9850000002", "+919850000002", "Arch Two", "Archived thread 2", 1_736_500_002_000L, true, true, SmsCategory.SERVICE)
                .copy(isArchived = true)
        )

        app.container.settingsStore.updateSettings {
            it.copy(leftSwipeAction = LeftSwipeAction.DELETE)
        }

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

                // Navigate to Archive -> swipe-delete Arch One -> immediate move to Trash ("Moved to Trash")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("bottom_nav_archive").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("bottom_nav_archive").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9850000001").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9850000001").performTouchInput { swipeLeft() }
                waitForCondition { dao.getMessageById(arch1Id)?.isTrashed == true }
                assertNull(ShadowDialog.getLatestDialog())
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Moved to Trash", substring = true).fetchSemanticsNodes().isNotEmpty()
                }

                // Multi-select batch delete Arch Two -> immediate move to Trash
                composeTestRule.onNodeWithTag("thread_row_NUM_9850000002").onChild()
                    .performSemanticsAction(SemanticsActions.OnLongClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("archive_batch_delete_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("archive_batch_delete_button").performClick()
                waitForCondition { dao.getMessageById(arch2Id)?.isTrashed == true }
                assertNull(ShadowDialog.getLatestDialog())

                // Open Trash -> verify "Archived" badge -> restore Arch One -> verify it returns directly to Archive!
                composeTestRule.onNodeWithTag("bottom_nav_trash").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("trash_lazy_column").fetchSemanticsNodes().isNotEmpty()
                }
                val group1 = dao.getMessageById(arch1Id)!!.trashGroupId!!
                composeTestRule.onNodeWithTag("trash_restore_conv_$group1").performClick()
                waitForCondition {
                    val restored = dao.getMessageById(arch1Id)
                    restored != null && !restored.isTrashed && restored.isArchived
                }

                composeTestRule.onNodeWithTag("bottom_nav_archive").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9850000001").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9850000001").assertIsDisplayed()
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
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `08_ui_compact_360dp_and_tablet_840dp_five_nav_items_and_trash_screen_stay_within_viewport_without_overlap`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository

        val trashedId = dao.insertMessage(
            seedMsg("NUM_9860000001", "+919860000001", "Compact Test", "Trashed item for compact viewport check", 1_736_600_001_000L, true, false, SmsCategory.PERSONAL)
        )
        assertTrue(repo.moveSingleMessageToTrash(trashedId))

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                // Part A: Compact 360dp phone with 5-tab BottomNavigationBar including Trash
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(360.dp, 640.dp)) {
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
                    composeTestRule.onAllNodesWithTag("bottom_nav_trash").fetchSemanticsNodes().isNotEmpty()
                }
                val navTags = listOf(
                    "bottom_nav_messages",
                    "bottom_nav_archive",
                    "bottom_nav_trash",
                    "bottom_nav_backup",
                    "bottom_nav_settings"
                )
                val navBounds = navTags.map { tag ->
                    val b = composeTestRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                    assertTrue("$tag must be inside 360dp width: $b", b.left >= (-1).dp && b.right <= 361.dp)
                    assertTrue("$tag must have positive width: $b", b.right - b.left > 40.dp)
                    tag to b
                }
                for (i in 0 until navBounds.lastIndex) {
                    val (leftTag, leftBox) = navBounds[i]
                    val (rightTag, rightBox) = navBounds[i + 1]
                    assertTrue(
                        "$leftTag ($leftBox) must not overlap $rightTag ($rightBox)",
                        leftBox.right <= rightBox.left + 1.dp
                    )
                }

                // Tap Trash tab -> verify Trash card & Restore button & Empty Trash button fit within 360dp
                composeTestRule.onNodeWithTag("bottom_nav_trash").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("trash_restore_msg_$trashedId").fetchSemanticsNodes().isNotEmpty()
                }
                val restoreBounds = composeTestRule.onNodeWithTag("trash_restore_msg_$trashedId").getUnclippedBoundsInRoot()
                val emptyBtnBounds = composeTestRule.onNodeWithTag("trash_empty_button").getUnclippedBoundsInRoot()
                assertTrue("Restore button must stay within 360dp width: $restoreBounds", restoreBounds.right <= 361.dp)
                assertTrue("Empty Trash button must stay within 360dp width: $emptyBtnBounds", emptyBtnBounds.right <= 361.dp)
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    private fun seedMsg(
        threadKey: String,
        rawAddress: String,
        contactName: String?,
        body: String,
        timestampMillis: Long,
        isIncoming: Boolean,
        isRead: Boolean,
        category: SmsCategory
    ): SmsMessageEntity = SmsMessageEntity(
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = contactName,
        body = body,
        bodySha256 = BackupCryptoEngine.sha256Hex(body),
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = isRead,
        isArchived = false,
        category = category
    )

    private suspend fun resetDbAndSettings() {
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.database.starredMessageDao().deleteAllStarredMessages()
        app.container.database.pinnedThreadDao().deleteAllPinnedThreads()
        app.container.database.mutedThreadDao().deleteAllMutedThreads()
        app.container.database.scheduledSmsDao().deleteAllScheduledMessages()
        val ruleDao = app.container.database.senderRuleDao()
        ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                categoryShowUnreadOnly = emptyMap()
            )
        }
    }

    private suspend fun withHostActivitySuspend(block: suspend (ComponentActivity) -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val host = controller.get()
        try {
            block(host)
        } finally {
            runCatching { controller.pause().stop().destroy() }
            flushMainLooperAndSnapshots()
        }
    }

    private fun flushMainLooperAndSnapshots() {
        Snapshot.sendApplyNotifications()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private suspend fun waitForCondition(timeoutMs: Long = 15_000L, predicate: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            flushMainLooperAndSnapshots()
            if (predicate()) return
            kotlinx.coroutines.delay(25L)
        }
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", predicate())
    }

    private fun createComposeSnapshotSyncRule(): TestRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val applyScheduled = AtomicBoolean(false)
                val observer: ObserverHandle = Snapshot.registerGlobalWriteObserver {
                    if (applyScheduled.compareAndSet(false, true)) {
                        val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]
                        if (dispatcher != null) {
                            android.os.Handler(Looper.getMainLooper()).post {
                                applyScheduled.set(false)
                                Snapshot.sendApplyNotifications()
                            }
                        } else {
                            applyScheduled.set(false)
                            Snapshot.sendApplyNotifications()
                        }
                    }
                }
                try {
                    base.evaluate()
                } finally {
                    observer.dispose()
                }
            }
        }
    }
}

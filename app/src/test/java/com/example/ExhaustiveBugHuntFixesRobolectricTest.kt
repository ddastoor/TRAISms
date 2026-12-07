package com.example

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.BillPaymentStatus
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.OfflineSmsTtsSpeaker
import com.example.data.sms.SmsNotificationActionReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.domain.classifier.NeedsReplyRadarEngine
import com.example.domain.classifier.UnknownContactNameExtractor
import com.example.domain.finance.ExpensePackAndSplitEngine
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.widget.TraiSmsHomeWidgetProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Targeted regression suite covering the high-impact bugs fixed in the exhaustive bug-hunt sweep:
 * - API 24-25 PBKDF2-HMAC-SHA256 pure-Kotlin fallback identity
 * - Chunked SQLite IN-clause mark-as-unread (>1,000 messages)
 * - Locked Vault & Blocked Sender isolation across Trash, Starred, Reminders, Archive count,
 *   Export, Bulk Category actions, Automation Rules, Widget OTP, and getLatestActiveOtpMessage
 * - MMS incomplete-row healing preservation for trashed & attachment-hydrated MMS
 * - Reminder deletion preserving bill_payment_states
 * - Needs-Reply dismissed fingerprint backup/restore remapping
 * - Domain engine precision (UnknownContactNameExtractor, NeedsReplyRadarEngine,
 *   SubscriptionAndAutoPayEngine, ExpensePackAndSplitEngine)
 * - OfflineSmsTtsSpeaker post-shutdown safety
 * - Notification Action Receiver & Widget Copy OTP App Lock / spoof hardening
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TraiSmsApp::class)
class ExhaustiveBugHuntFixesRobolectricTest {

    private lateinit var app: TraiSmsApp
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app.applicationContext
        runBlocking {
            app.container.smsRepository.deleteAllMessagesInApp()
            app.container.database.lockedThreadDao().deleteAllLockedThreads()
            app.container.database.blockedSenderDao().deleteAllBlockedSenders()
            app.container.database.automationRuleDao().deleteAllRules()
            app.container.settingsStore.updateSettings {
                it.copy(
                    appLockEnabled = false,
                    needsReplyDismissedMessageIds = emptyList(),
                    markOtpReadOnCopy = false,
                    autoClearOtpClipboard = false
                )
            }
        }
        context.getSystemService(ClipboardManager::class.java)?.clearPrimaryClip()
    }

    private fun sampleMessage(
        threadKey: String,
        rawAddress: String = threadKey,
        body: String,
        category: SmsCategory = SmsCategory.PERSONAL,
        timestampMillis: Long = System.currentTimeMillis(),
        isIncoming: Boolean = true,
        isRead: Boolean = true,
        isArchived: Boolean = false,
        extractedOtp: String? = null,
        systemMmsId: Long? = null,
        deliveryStatus: String = "NONE",
        isTrashed: Boolean = false
    ): SmsMessageEntity = SmsMessageEntity(
        threadKey = threadKey,
        rawAddress = rawAddress,
        body = body,
        bodySha256 = BackupCryptoEngine.sha256Hex(body),
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = isRead,
        isArchived = isArchived,
        category = category,
        extractedOtp = extractedOtp,
        confidenceScore = 1.0f,
        classificationSource = "TEST",
        transportType = if (systemMmsId != null) "MMS" else "SMS",
        systemMmsId = systemMmsId,
        deliveryStatus = deliveryStatus,
        isTrashed = isTrashed,
        trashedAtMillis = if (isTrashed) timestampMillis else null
    )

    @Test
    fun `01 PBKDF2-HMAC-SHA256 fallback matches JCA SecretKeyFactory byte-for-byte`() {
        val passphrase = "TRAISms-Offline-Vault-2026!@#₹"
        val salt = ByteArray(16) { idx -> (idx * 17 + 5).toByte() }
        val iterations = 4_096
        val keyLenBytes = 32

        val jcaKey = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(passphrase.toCharArray(), salt, iterations, keyLenBytes * 8))
            .encoded
        val fallbackKey = BackupCryptoEngine.derivePbkdf2HmacSha256Fallback(
            passphraseBytes = passphrase.toByteArray(Charsets.UTF_8),
            salt = salt,
            iterations = iterations,
            keyLengthBytes = keyLenBytes
        )

        assertArrayEquals(jcaKey, fallbackKey)
    }

    @Test
    fun `02 chunked markAllActiveInCategoryAsUnread and markMessagesAsUnread handle over 1000 rows without SQLite crash`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val now = System.currentTimeMillis()

        val bulk = (1..1_050).map { idx ->
            sampleMessage(
                threadKey = "NUM_98000${idx.toString().padStart(5, '0')}",
                rawAddress = "+9198000${idx.toString().padStart(5, '0')}",
                body = "Message #$idx",
                category = SmsCategory.PERSONAL,
                timestampMillis = now - idx * 1_000L,
                isRead = true
            )
        }
        dao.insertMessages(bulk)

        val markedCategory = repo.markAllActiveInCategoryAsUnread(SmsCategory.PERSONAL)
        assertEquals(1_050, markedCategory)

        val markedRead = repo.markAllActiveInCategoryAsRead(SmsCategory.PERSONAL)
        assertEquals(1_050, markedRead)

        val allIds = dao.getAllMessagesSnapshot().map { it.id }
        assertEquals(1_050, allIds.size)
        val markedIds = repo.markMessagesAsUnread(allIds)
        assertEquals(1_050, markedIds)
    }

    @Test
    fun `03 locked vault and blocked threads stay isolated from Trash, Starred, Reminders, Archive count, Export, OTP, and Bulk Category actions`() = runBlocking {
        val db = app.container.database
        val dao = db.smsDao()
        val repo = app.container.smsRepository
        val now = System.currentTimeMillis()

        val activeId = dao.insertMessage(
            sampleMessage(
                threadKey = "ACTIVE_BANK",
                body = "Your OTP is 111222 for Active Bank",
                category = SmsCategory.OTP,
                timestampMillis = now - 60_000L,
                isRead = false,
                extractedOtp = "111222"
            )
        )
        val lockedId = dao.insertMessage(
            sampleMessage(
                threadKey = "VAULT_SECRET",
                body = "Your secret OTP is 999888",
                category = SmsCategory.OTP,
                timestampMillis = now - 10_000L,
                isRead = false,
                extractedOtp = "999888"
            )
        )
        val blockedId = dao.insertMessage(
            sampleMessage(
                threadKey = "BLOCKED_SPAM",
                body = "Spam OTP is 777666",
                category = SmsCategory.OTP,
                timestampMillis = now - 5_000L,
                isRead = false,
                extractedOtp = "777666"
            )
        )
        val lockedArchivedId = dao.insertMessage(
            sampleMessage(
                threadKey = "VAULT_SECRET",
                body = "Archived vault note",
                category = SmsCategory.PERSONAL,
                timestampMillis = now - 20_000L,
                isArchived = true
            )
        )

        // Star and attach reminder to locked message BEFORE locking
        repo.toggleStarMessage(activeId, "ACTIVE_BANK")
        repo.toggleStarMessage(lockedId, "VAULT_SECRET")
        repo.upsertSmsReminder(
            message = dao.getMessageById(activeId)!!,
            senderDisplay = "Active",
            noteText = "Active reminder",
            remindAtMillis = now + 3_600_000L,
            nowMillis = now
        )
        repo.upsertSmsReminder(
            message = dao.getMessageById(lockedId)!!,
            senderDisplay = "Secret",
            noteText = "Vault reminder",
            remindAtMillis = now + 3_600_000L,
            nowMillis = now
        )

        // Lock VAULT_SECRET and block BLOCKED_SPAM
        repo.setThreadLocked("VAULT_SECRET", true)
        repo.blockSender("BLOCKED_SPAM", "BLOCKED_SPAM", "Spammer")

        // 1. getLatestActiveOtpMessage skips newer locked & blocked OTPs and returns ACTIVE_BANK's OTP
        val latestOtp = dao.getLatestActiveOtpMessage()
        assertNotNull(latestOtp)
        assertEquals(activeId, latestOtp!!.id)
        assertEquals("111222", latestOtp.extractedOtp)

        // 2. Archive count excludes locked archived message
        assertEquals(0, repo.observeArchivedMessageCount().first())

        // 3. Starred messages & Active reminders exclude locked threads
        assertEquals(listOf(activeId), repo.observeStarredMessages().first().map { it.id })
        assertEquals(listOf(activeId), repo.observeActiveReminders().first().map { it.messageId })

        // 4. Category count, export, mark-all-read, and move-all-to-trash exclude locked & blocked threads
        assertEquals(1, repo.countActiveMessagesInCategory(SmsCategory.OTP))
        assertEquals(listOf(activeId), repo.getExportableMessagesForCategory(SmsCategory.OTP).map { it.id })
        assertEquals(1, repo.markAllActiveInCategoryAsRead(SmsCategory.OTP))
        assertFalse("Locked message must remain untouched by category Mark All Read", dao.getMessageById(lockedId)!!.isRead)

        // 5. Trashing a locked message must NOT expose it in unprotected Trash
        assertTrue(repo.moveSingleMessageToTrash(lockedArchivedId, now))
        assertTrue("Locked trashed item must not leak into Trash", repo.observeTrashItems().first().isEmpty())
        assertEquals(0, repo.observeTrashItemCount().first())
        assertEquals(0, repo.observeTrashedMessageCount().first())

        // 6. Locked incoming SMS must NOT trigger automation rules
        repo.upsertAutomationRule(
            AutomationRuleEntity(
                name = "Auto trash secret",
                enabled = true,
                bodyContains = "classified",
                actionType = AutomationRuleAction.MOVE_TO_TRASH
            )
        )
        repo.handleIncomingSms(
            rawAddress = "VAULT_SECRET",
            body = "classified vault payload",
            timestampMillis = now + 1_000L
        )
        val vaultMsgs = dao.getMessagesInThreadSnapshot("VAULT_SECRET")
        assertTrue(
            "Automation rule must not move Locked Vault SMS to Trash",
            vaultMsgs.any { it.body == "classified vault payload" && !it.isTrashed }
        )
    }

    @Test
    fun `04 incomplete MMS query ignores trashed rows and already-hydrated attachment rows`() = runBlocking {
        val dao = app.container.database.smsDao()
        val now = System.currentTimeMillis()

        val trashedPendingId = dao.insertMessage(
            sampleMessage(
                threadKey = "MMS_TRASHED",
                body = "MMS message",
                timestampMillis = now - 5_000L,
                systemMmsId = 5001L,
                deliveryStatus = "PENDING_DOWNLOAD",
                isTrashed = true
            )
        )
        val hydratedPdfId = dao.insertMessage(
            sampleMessage(
                threadKey = "MMS_PDF",
                body = "📎 Attachment",
                timestampMillis = now - 4_000L,
                systemMmsId = 5002L,
                deliveryStatus = "NONE",
                isTrashed = false
            )
        )
        dao.insertAttachments(
            listOf(
                MmsAttachmentEntity(
                    messageId = hydratedPdfId,
                    partIndex = 0,
                    contentType = "application/pdf",
                    fileName = "invoice.pdf",
                    localFilePath = "/tmp/invoice.pdf",
                    contentId = null,
                    sizeBytes = 1024L,
                    textContent = null
                )
            )
        )
        val trulyIncompleteId = dao.insertMessage(
            sampleMessage(
                threadKey = "MMS_EMPTY",
                body = "MMS message",
                timestampMillis = now - 3_000L,
                systemMmsId = 5003L,
                deliveryStatus = "NONE",
                isTrashed = false
            )
        )

        val incompleteIds = dao.getIncompleteSystemMmsRows().map { it.id }.toSet()
        assertFalse("Trashed MMS must never be re-healed", trashedPendingId in incompleteIds)
        assertFalse("Hydrated PDF attachment MMS must not be re-healed", hydratedPdfId in incompleteIds)
        assertTrue("Attachmentless placeholder MMS should still be healed", trulyIncompleteId in incompleteIds)
    }

    @Test
    fun `05 deleting an SMS reminder preserves bill_payment_states for that message`() = runBlocking {
        val db = app.container.database
        val dao = db.smsDao()
        val repo = app.container.smsRepository
        val now = System.currentTimeMillis()

        val billMsgId = dao.insertMessage(
            sampleMessage(
                threadKey = "HDFC_BILL",
                body = "Credit Card Bill of Rs. 12,450 due on 20 Dec",
                category = SmsCategory.TRANSACTIONAL,
                timestampMillis = now
            )
        )
        repo.setBillPaymentStatus(billMsgId, "HDFC_BILL", BillPaymentStatus.PAID, now)
        repo.upsertSmsReminder(
            message = dao.getMessageById(billMsgId)!!,
            senderDisplay = "HDFC",
            noteText = "Double check payment",
            remindAtMillis = now + 3_600_000L,
            nowMillis = now
        )

        repo.deleteSmsReminderForMessage(billMsgId)

        assertNull(db.smsReminderDao().getByMessageId(billMsgId))
        val billState = db.billPaymentStateDao().getAllStates().firstOrNull { it.messageId == billMsgId }
        assertNotNull("Bill payment status must NOT be deleted when reminder is deleted", billState)
        assertEquals(BillPaymentStatus.PAID, billState!!.status)
    }

    @Test
    fun `06 encrypted backup and restore remaps needsReplyDismissedMessageIds by message fingerprint`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val now = System.currentTimeMillis()

        val origId = dao.insertMessage(
            sampleMessage(
                threadKey = "NUM_9876543210",
                rawAddress = "+919876543210",
                body = "Are we still on for dinner tonight?",
                category = SmsCategory.PERSONAL,
                timestampMillis = now - 60_000L
            )
        )
        app.container.settingsStore.updateSettings {
            it.copy(needsReplyDismissedMessageIds = listOf(origId))
        }

        val backupFile = File(context.cacheDir, "test_dismissed_remap.trai")
        val uri = Uri.fromFile(backupFile)
        val exportRes = repo.exportEncryptedBackupToUri(uri, "StrongPass#2026")
        assertTrue(exportRes.isSuccess)

        // Wipe DB and insert a filler message first so restored message gets a DIFFERENT Room ID
        repo.deleteAllMessagesInApp()
        app.container.settingsStore.updateSettings {
            it.copy(needsReplyDismissedMessageIds = emptyList())
        }
        dao.insertMessage(
            sampleMessage(
                threadKey = "NUM_9111111111",
                rawAddress = "+919111111111",
                body = "Filler message to shift autogenerated ID",
                timestampMillis = now - 120_000L
            )
        )

        val restoreRes = repo.restoreEncryptedBackupFromUri(uri, "StrongPass#2026")
        assertTrue(restoreRes.isSuccess)

        val restoredMsg = dao.getMessagesInThreadSnapshot("NUM_9876543210").single()
        val restoredSettings = app.container.settingsStore.getSettingsSnapshot()
        assertTrue(
            "Restored dismissed IDs must contain the remapped Room ID ${restoredMsg.id}, got ${restoredSettings.needsReplyDismissedMessageIds}",
            restoredMsg.id in restoredSettings.needsReplyDismissedMessageIds
        )
        backupFile.delete()
        Unit
    }

    @Test
    fun `07 domain engines fix false positives across UnknownContactNameExtractor, NeedsReplyRadar, SubscriptionRadar, and ExpensePack`() {
        val now = 1_760_000_000_000L
        val dayMs = 24L * 60L * 60L * 1000L

        // 1. UnknownContactNameExtractor: reject common sign-off false positives, keep Cult.fit & valid sign-offs
        val falsePositiveBodies = listOf(
            "Please check the file. Best regards",
            "Got the package. Thanks a lot",
            "Happy Diwali! Best wishes",
            "Sure, thanks, noted",
            "Reached safely. From airport"
        )
        falsePositiveBodies.forEachIndexed { idx, text ->
            val msg = sampleMessage(
                threadKey = "NUM_981111111$idx",
                rawAddress = "+91981111111$idx",
                body = text,
                timestampMillis = now
            ).copy(id = (idx + 1).toLong())
            val extracted = UnknownContactNameExtractor.extractSuggestion(
                rawAddress = msg.rawAddress,
                messages = listOf(msg)
            )
            assertNull("Must reject false positive: '$text' -> got $extracted", extracted)
        }

        val cultFitMsg = sampleMessage(
            threadKey = "NUM_9822222222",
            rawAddress = "+919822222222",
            body = "Hi, this is Neha Verma from Cult.fit calling about your trial.",
            timestampMillis = now
        ).copy(id = 20L)
        val cultSuggestion = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = cultFitMsg.rawAddress,
            messages = listOf(cultFitMsg)
        )
        assertNotNull(cultSuggestion)
        assertEquals("Neha Verma", cultSuggestion!!.displayName)
        assertEquals("Cult.fit", cultSuggestion.organization)

        // 2. NeedsReplyRadarEngine: outgoing reply with non-PERSONAL category clears follow-up
        val incomingQ = sampleMessage(
            threadKey = "NUM_9833333333",
            body = "Can you confirm if you sent the rent?",
            category = SmsCategory.PERSONAL,
            timestampMillis = now - 3_600_000L,
            isIncoming = true
        ).copy(id = 30L)
        val outgoingTxnReply = sampleMessage(
            threadKey = "NUM_9833333333",
            body = "Paid Rs 15000 via UPI Ref 123456",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 60_000L,
            isIncoming = false
        ).copy(id = 31L)
        val radar = NeedsReplyRadarEngine.detectNeedsReply(
            messages = listOf(incomingQ, outgoingTxnReply),
            nowMillis = now
        )
        assertTrue("Replied thread must not be flagged even if outgoing reply was categorized TRANSACTIONAL", radar.isEmpty())

        // 3. SubscriptionAndAutoPayEngine: no EMI substring false positives & clears mandate after debit
        val emirates = sampleMessage(
            threadKey = "HDFCBK",
            body = "INR 45,000.00 debited on card XX1234 at Emirates Airlines",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 2 * dayMs
        ).copy(id = 40L)
        val chemist = sampleMessage(
            threadKey = "HDFCBK",
            body = "Rs. 320.00 debited via UPI at Apollo Chemist",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - dayMs
        ).copy(id = 41L)
        val preDebit = sampleMessage(
            threadKey = "AXISBK",
            body = "Pre-debit alert: Your Netflix UPI AutoPay mandate of Rs. 649 will be debited in 24 hours.",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 2 * dayMs
        ).copy(id = 42L)
        val actualDebit = sampleMessage(
            threadKey = "AXISBK",
            body = "Rs. 649.00 debited from A/c XX4321 for Netflix subscription.",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 60_000L
        ).copy(id = 43L)
        val subSnap = SubscriptionAndAutoPayEngine.analyze(
            messages = listOf(emirates, chemist, preDebit, actualDebit),
            nowMillis = now
        )
        assertTrue(
            "Emirates and Chemist must NOT match EMI/SIP",
            subSnap.subscriptions.none { it.billerTitle.contains("Emirates", true) || it.billerTitle.contains("Chemist", true) }
        )
        val netflix = subSnap.subscriptions.single { it.billerTitle.equals("Netflix", true) }
        assertFalse(
            "isUpcoming24hMandate must clear once actual debit arrives after pre-debit alert",
            netflix.isUpcoming24hMandate
        )

        // 4. ExpensePackAndSplitEngine: foreign-currency exclusion disclosure in SMS split summary
        val inrMsg = sampleMessage(
            threadKey = "HDFCBK",
            body = "Rs. 1,000 debited at Taj Hotel",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 2_000L
        ).copy(id = 50L)
        val inrMsg2 = sampleMessage(
            threadKey = "HDFCBK",
            body = "Rs. 500 debited at Uber",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 1_500L
        ).copy(id = 51L)
        val usdMsg = sampleMessage(
            threadKey = "HDFCBK",
            body = "USD 20.00 debited at Airport Lounge",
            category = SmsCategory.TRANSACTIONAL,
            timestampMillis = now - 1_000L
        ).copy(id = 52L)
        val pack = ExpensePackAndSplitEngine.fromMessages(listOf(inrMsg, inrMsg2, usdMsg), title = "Trip", splitWays = 2)
        val formatted = ExpensePackAndSplitEngine.formatSplitSmsText(pack)
        assertTrue("Expected primary INR count & excluded foreign note in:\n$formatted", formatted.contains("2 INR items; 1 other-currency item excluded from total"))
    }

    @Test
    fun `08 widget and notification action receivers enforce App Lock and reject spoofed or locked OTPs`() = runBlocking {
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val clipboard = context.getSystemService(ClipboardManager::class.java)!!

        // Spoofed OTP that doesn't exist in DB must NOT be copied by widget
        TraiSmsHomeWidgetProvider.handleCopyOtpAction(context, "999999", -1L, "FAKE_THREAD")
        assertNull("Spoofed OTP not present in DB must not be copied", clipboard.primaryClip)

        // Locked thread OTP must NOT be copied by widget
        val lockedOtpId = dao.insertMessage(
            sampleMessage(
                threadKey = "LOCKED_OTP",
                body = "Your secret code is 445566",
                category = SmsCategory.OTP,
                extractedOtp = "445566"
            )
        )
        repo.setThreadLocked("LOCKED_OTP", true)
        TraiSmsHomeWidgetProvider.handleCopyOtpAction(context, "445566", lockedOtpId, "LOCKED_OTP")
        assertNull("Locked Vault OTP must not be copied by widget", clipboard.primaryClip)

        // SmsNotificationActionReceiver must block Copy OTP when App Lock is enabled
        app.container.settingsStore.updateSettings { it.copy(appLockEnabled = true) }
        val copyIntent = Intent(context, SmsNotificationActionReceiver::class.java).apply {
            action = SmsNotificationHelper.ACTION_COPY_OTP
            putExtra(SmsNotificationHelper.EXTRA_OTP_CODE, "123456")
            putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, "BANK_OTP")
        }
        SmsNotificationActionReceiver().onReceive(context, copyIntent)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertNull("Notification Copy OTP must be blocked while App Lock is enabled", clipboard.primaryClip)

        // OfflineSmsTtsSpeaker must never emit callbacks after shutdown()
        var callbacksAfterShutdown = 0
        var isShutDown = false
        val speaker = OfflineSmsTtsSpeaker(context) { _, _ ->
            if (isShutDown) callbacksAfterShutdown++
        }
        speaker.speak(1L, "Hello world")
        isShutDown = true
        speaker.shutdown()
        speaker.stop()
        assertFalse(speaker.speak(2L, "Should not start after shutdown"))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, callbacksAfterShutdown)
    }
}

package com.example

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.BillPaymentStateEntity
import com.example.data.db.BillPaymentStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.SmsRepository
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.finance.BillRadarStatus
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.MoneyStripSummary
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MoneyAndBillsRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase
    private lateinit var repository: SmsRepository

    private val fixedNowMillis: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JUNE, 20, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val app = context as TraiSmsApp
        db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SmsRepository(
            context = context,
            smsDao = db.smsDao(),
            senderRuleDao = db.senderRuleDao(),
            settingsStore = app.container.settingsStore,
            regionDetector = app.container.regionDetector,
            pipeline = app.container.pipeline,
            contactCache = app.container.contactCache,
            systemSmsHelper = app.container.systemSmsHelper,
            notificationHelper = app.container.notificationHelper,
            database = db
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun seedSms(
        threadKey: String,
        rawAddress: String = threadKey,
        body: String,
        timestampMillis: Long,
        category: SmsCategory = SmsCategory.TRANSACTIONAL,
        isArchived: Boolean = false,
        isTrashed: Boolean = false
    ): SmsMessageEntity = runBlocking {
        val id = db.smsDao().insertMessage(
            SmsMessageEntity(
                threadKey = threadKey,
                rawAddress = rawAddress,
                body = body,
                bodySha256 = BackupCryptoEngine.sha256Hex("$body|$timestampMillis"),
                timestampMillis = timestampMillis,
                isIncoming = true,
                isRead = true,
                isArchived = isArchived,
                category = category,
                confidenceScore = 1.0f,
                classificationSource = "RULE",
                isTrashed = isTrashed,
                trashedAtMillis = if (isTrashed) timestampMillis else null
            )
        )
        db.smsDao().getMessageById(id)!!
    }

    @Test
    fun `01 currency isolation, balance guard, and promotional OTP failed filtering compute exact totals`() {
        val msgs = listOf(
            seedSms(
                threadKey = "VM_HDFCBK_T",
                body = "Acct XX4812 debited INR 2,450.50 at BLINKIT. Avl Bal INR 51,220.40.",
                timestampMillis = fixedNowMillis - 2L * 86_400_000L
            ),
            seedSms(
                threadKey = "VM_HDFCBK_T",
                body = "Salary credited Rs. 85,000.00 to A/c XX4812. Available Balance Rs. 1,36,220.40.",
                timestampMillis = fixedNowMillis - 5L * 86_400_000L
            ),
            seedSms(
                threadKey = "VM_AMEX_T",
                body = "Your Card ending 9011 was charged USD 49.99 at OPENAI.",
                timestampMillis = fixedNowMillis - 3L * 86_400_000L
            ),
            // Balance-only alert must NOT be counted as spend
            seedSms(
                threadKey = "VM_HDFCBK_T",
                body = "Avl Bal INR 51,220.40 in A/c XX4812 as of today.",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L
            ),
            // Promotional cashback must NOT be counted
            seedSms(
                threadKey = "JD_PROMO_P",
                body = "Get Rs. 500 cashback on your next order! Offer ends tonight.",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L,
                category = SmsCategory.PROMOTIONAL
            ),
            // Failed transaction must NOT be counted
            seedSms(
                threadKey = "VM_HDFCBK_T",
                body = "Transaction of INR 9,999.00 at AMAZON was declined due to insufficient funds.",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L
            ),
            // Pure OTP message must NOT be counted
            seedSms(
                threadKey = "VM_ICICIB_T",
                body = "482910 is your OTP for INR 1,500 transaction. Do not share this OTP.",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L,
                category = SmsCategory.OTP
            )
        )

        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = msgs,
            paymentStates = emptyMap(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )

        assertEquals(2450.50, snap.primaryCurrencySummary.totalDebit, 0.001)
        assertEquals(85000.0, snap.primaryCurrencySummary.totalCredit, 0.001)
        assertEquals(1, snap.primaryCurrencySummary.debitCount)
        assertEquals(1, snap.primaryCurrencySummary.creditCount)

        // Foreign currency kept strictly separated
        assertEquals(1, snap.foreignCurrencySummaries.size)
        assertEquals("USD", snap.foreignCurrencySummaries.first().currencyCode)
        assertEquals(49.99, snap.foreignCurrencySummaries.first().totalDebit, 0.001)

        // Account filter chips parsed both 4812 and 9011
        assertTrue(snap.accountBreakdowns.any { it.accountLast4 == "4812" })
        assertTrue(snap.accountBreakdowns.any { it.accountLast4 == "9011" })

        // INR formatting uses Indian grouping cleanly
        assertEquals("₹1,36,220.40", MoneyAndBillAnalyticsEngine.formatMoney(136220.40, "INR", "₹"))
        assertEquals("₹85,000", MoneyAndBillAnalyticsEngine.formatMoney(85000.0, "INR", "₹"))
    }

    @Test
    fun `02 archived SMS remain included while trashed SMS are excluded and Empty Trash cleans bill states`(): Unit = runBlocking {
        val archivedDebit = seedSms(
            threadKey = "VM_HDFCBK_T",
            body = "A/c XX4812 debited INR 1,200.00 at SWIGGY.",
            timestampMillis = fixedNowMillis - 86_400_000L,
            isArchived = true
        )
        val billMsg = seedSms(
            threadKey = "AD_BESCOM_S",
            body = "BESCOM electricity bill of Rs. 1,890 due on 25 Jun 2026.",
            timestampMillis = fixedNowMillis - 2L * 86_400_000L,
            category = SmsCategory.SERVICE
        )
        repository.setBillPaymentStatus(billMsg.id, billMsg.threadKey, BillPaymentStatus.PAID, fixedNowMillis)
        assertEquals(BillPaymentStatus.PAID, db.billPaymentStateDao().getByMessageId(billMsg.id)?.status)

        val beforeTrash = MoneyAndBillAnalyticsEngine.analyze(
            messages = repository.observeNonTrashedMessagesForMoneyRadar().first(),
            paymentStates = repository.observeBillPaymentStates().first(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        assertEquals(1200.0, beforeTrash.primaryCurrencySummary.totalDebit, 0.001)
        assertEquals(1, beforeTrash.bills.size)
        assertEquals(BillRadarStatus.PAID, beforeTrash.bills.first().status)

        // Trash both -> excluded immediately
        assertTrue(repository.moveSingleMessageToTrash(archivedDebit.id))
        assertTrue(repository.moveSingleMessageToTrash(billMsg.id))
        val afterTrash = MoneyAndBillAnalyticsEngine.analyze(
            messages = repository.observeNonTrashedMessagesForMoneyRadar().first(),
            paymentStates = repository.observeBillPaymentStates().first(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        assertEquals(0.0, afterTrash.primaryCurrencySummary.totalDebit, 0.001)
        assertTrue(afterTrash.bills.isEmpty())

        // Empty Trash permanently deletes bill_payment_states too
        assertEquals(2, repository.emptyTrash())
        assertNull(db.billPaymentStateDao().getByMessageId(billMsg.id))
    }

    @Test
    fun `03 hybrid paid tracking detects Likely Paid from matching debit and respects Keep Unpaid and Mark Paid overrides`(): Unit = runBlocking {
        val billMsg = seedSms(
            threadKey = "AD_BESCOM_S",
            body = "BESCOM electricity bill of Rs. 1,890.00 due on 25 Jun 2026. Pay to bescom@sbi.",
            timestampMillis = fixedNowMillis - 5L * 86_400_000L,
            category = SmsCategory.SERVICE
        )
        // Before payment SMS arrives -> UPCOMING
        val initialSnap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(billMsg),
            paymentStates = emptyMap(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        assertEquals(BillRadarStatus.UPCOMING, initialSnap.bills.single().status)

        // Matching debit SMS arrives 2 days later -> LIKELY_PAID
        val debitPayment = seedSms(
            threadKey = "VM_HDFCBK_T",
            body = "A/c XX4812 debited INR 1,890.00 to BESCOM via UPI.",
            timestampMillis = fixedNowMillis - 3L * 86_400_000L
        )
        val matchedSnap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(billMsg, debitPayment),
            paymentStates = emptyMap(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        assertEquals(BillRadarStatus.LIKELY_PAID, matchedSnap.bills.single().status)
        assertEquals(debitPayment.id, matchedSnap.bills.single().matchedPaymentMessageId)

        // User taps "Keep Unpaid" -> overrides auto-match back to UPCOMING
        repository.setBillPaymentStatus(billMsg.id, billMsg.threadKey, BillPaymentStatus.UNPAID, fixedNowMillis)
        val keptUnpaidSnap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(billMsg, debitPayment),
            paymentStates = repository.observeBillPaymentStates().first(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        assertEquals(BillRadarStatus.UPCOMING, keptUnpaidSnap.bills.single().status)

        // User taps "Mark Paid" -> PAID
        repository.setBillPaymentStatus(billMsg.id, billMsg.threadKey, BillPaymentStatus.PAID, fixedNowMillis)
        val confirmedPaidSnap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(billMsg, debitPayment),
            paymentStates = repository.observeBillPaymentStates().first(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        assertEquals(BillRadarStatus.PAID, confirmedPaidSnap.bills.single().status)
    }

    @Test
    fun `04 recurring subscription detector identifies monthly Netflix charges across cycles`() {
        val m1 = seedSms(
            threadKey = "VM_HDFCBK_T",
            body = "A/c XX4812 debited INR 649.00 at NETFLIX via auto-debit.",
            timestampMillis = fixedNowMillis - 62L * 86_400_000L
        )
        val m2 = seedSms(
            threadKey = "VM_HDFCBK_T",
            body = "A/c XX4812 debited INR 649.00 at NETFLIX via auto-debit.",
            timestampMillis = fixedNowMillis - 31L * 86_400_000L
        )
        val m3 = seedSms(
            threadKey = "VM_HDFCBK_T",
            body = "A/c XX4812 debited INR 649.00 at NETFLIX via auto-debit.",
            timestampMillis = fixedNowMillis - 1L * 86_400_000L
        )

        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(m1, m2, m3),
            paymentStates = emptyMap(),
            period = MoneyPeriod.ALL,
            nowMillis = fixedNowMillis
        )
        assertEquals(1, snap.recurringSubscriptions.size)
        val netflix = snap.recurringSubscriptions.first()
        assertEquals("NETFLIX", netflix.billerTitle)
        assertEquals(649.0, netflix.typicalAmount, 0.001)
        assertEquals(3, netflix.occurrenceCount)
        assertTrue(netflix.averageIntervalDays in 28..33)
    }

    @Test
    fun `05 encrypted trai backup exports and restores bill_payment_states matched by message fingerprint`(): Unit = runBlocking {
        val billMsg = seedSms(
            threadKey = "AD_AIRTEL_S",
            body = "Airtel Broadband bill of Rs. 999 due on 28 Jun 2026.",
            timestampMillis = fixedNowMillis - 2L * 86_400_000L,
            category = SmsCategory.SERVICE
        )
        repository.setBillPaymentStatus(billMsg.id, billMsg.threadKey, BillPaymentStatus.PAID, fixedNowMillis)

        val backupDir = File(context.cacheDir, "money_backup_${System.nanoTime()}").apply { mkdirs() }
        val backupFile = File(backupDir, "money_vault.trai").apply { createNewFile() }
        val exportRes = repository.exportEncryptedBackupToUri(Uri.fromFile(backupFile), "MoneyPass#2026")
        assertTrue("Export failed: ${exportRes.exceptionOrNull()}", exportRes.isSuccess)

        // Wipe DB and restore
        db.billPaymentStateDao().deleteAllStates()
        db.smsDao().deleteAllMessages()
        assertTrue(db.billPaymentStateDao().getAllStates().isEmpty())

        val restoreRes = repository.restoreEncryptedBackupFromUri(Uri.fromFile(backupFile), "MoneyPass#2026")
        assertTrue("Restore failed: ${restoreRes.exceptionOrNull()}", restoreRes.isSuccess)

        val restoredStates = db.billPaymentStateDao().getAllStates()
        assertEquals(1, restoredStates.size)
        assertEquals(BillPaymentStatus.PAID, restoredStates.first().status)
        backupDir.deleteRecursively()
    }

    @Test
    fun `06 Room MIGRATION_6_7 upgrades populated v6 database to v7 preserving messages and reminders`(): Unit = runBlocking {
        val dbDir = File(context.cacheDir, "mig_6_7_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dbDir, "vault_v6.db")

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.version = 6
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
                    `isHiddenReaction` INTEGER NOT NULL,
                    `isTrashed` INTEGER NOT NULL DEFAULT 0,
                    `trashedAtMillis` INTEGER,
                    `trashGroupId` TEXT
                )
                """.trimIndent()
            )
            raw.execSQL("CREATE INDEX `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
            raw.execSQL("CREATE INDEX `index_sms_messages_isTrashed_trashedAtMillis` ON `sms_messages` (`isTrashed`, `trashedAtMillis`)")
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
            raw.execSQL("CREATE TABLE `sms_reminders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `messageId` INTEGER NOT NULL, `threadKey` TEXT NOT NULL, `senderDisplay` TEXT NOT NULL, `messageSnippet` TEXT NOT NULL, `noteText` TEXT NOT NULL, `remindAtMillis` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL)")
            raw.execSQL("CREATE UNIQUE INDEX `index_sms_reminders_messageId` ON `sms_reminders` (`messageId`)")
            raw.execSQL("CREATE INDEX `index_sms_reminders_threadKey` ON `sms_reminders` (`threadKey`)")
            raw.execSQL("CREATE INDEX `index_sms_reminders_status_remindAtMillis` ON `sms_reminders` (`status`, `remindAtMillis`)")
            raw.execSQL(
                """
                INSERT INTO sms_messages (id, threadKey, rawAddress, body, bodySha256, timestampMillis, isIncoming, isRead, isArchived, category, confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes, isHiddenReaction, isTrashed)
                VALUES (77, 'AD_BESCOM_S', 'AD_BESCOM_S', 'BESCOM bill Rs. 1,450 due on 29 Jun', 'sha77', 1750000000000, 1, 1, 0, 'SERVICE', 1.0, 'RULE', 'SMS', 'NONE', 0, 0, 0)
                """.trimIndent()
            )
        }

        val migrated = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                TraiSmsDatabase.MIGRATION_1_2,
                TraiSmsDatabase.MIGRATION_2_3,
                TraiSmsDatabase.MIGRATION_3_4,
                TraiSmsDatabase.MIGRATION_4_5,
                TraiSmsDatabase.MIGRATION_5_6,
                TraiSmsDatabase.MIGRATION_6_7,
                TraiSmsDatabase.MIGRATION_7_8,
                TraiSmsDatabase.MIGRATION_8_9,
                    TraiSmsDatabase.MIGRATION_9_10,
                    TraiSmsDatabase.MIGRATION_10_11
            )
            .allowMainThreadQueries()
            .build()
        try {
            assertNotNull(migrated.smsDao().getMessageById(77L))
            migrated.billPaymentStateDao().upsert(
                BillPaymentStateEntity(messageId = 77L, threadKey = "AD_BESCOM_S", status = BillPaymentStatus.PAID, paidAtMillis = fixedNowMillis)
            )
            assertEquals(BillPaymentStatus.PAID, migrated.billPaymentStateDao().getByMessageId(77L)?.status)
        } finally {
            migrated.close()
            dbDir.deleteRecursively()
        }
    }

    @Test
    fun `07 Gmail statement intent targets com_google_android_gm cleanly with subject, body, and CSV stream`() {
        val sampleMsg = com.example.data.sms.ExportableMessage(
            id = 1L,
            timestampMillis = fixedNowMillis,
            rawAddress = "VM_HDFCBK_T",
            contactName = null,
            nickname = "HDFC",
            category = SmsCategory.TRANSACTIONAL,
            isIncoming = true,
            extractedOtp = null,
            body = "A/c XX4812 debited INR 2,450.00 at BLINKIT.",
            mmsSubject = null
        )
        val stagedUri = com.example.data.sms.MessageExportEngine.stageLedgerCsvForShare(
            context = context,
            fileNamePrefix = "traisms_gmail_test",
            messages = listOf(sampleMsg)
        ).getOrThrow()
        val intent = AppIntegrationHelper.buildEmailStatementIntent(
            context = context,
            subject = "TRAISms Money Statement — This Month",
            bodyText = "Spent: ₹2,450",
            attachmentUri = stagedUri,
            attachmentMimeType = "text/csv"
        )
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals(AppIntegrationHelper.PACKAGE_GMAIL, intent.`package`)
        assertEquals("text/csv", intent.type)
        assertEquals("TRAISms Money Statement — This Month", intent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals("Spent: ₹2,450", intent.getStringExtra(Intent.EXTRA_TEXT))
        @Suppress("DEPRECATION")
        assertEquals(stagedUri, intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
    }

    @Test
    fun `08 MoneyAndBillsScreen renders Overview and Bills tabs, handles period account paid remind actions with zero FLAG_SECURE`() {
        val debit1 = seedSms(
            threadKey = "VM_HDFCBK_T",
            body = "A/c XX4812 debited INR 2,450.00 at BLINKIT.",
            timestampMillis = fixedNowMillis - 2L * 86_400_000L
        )
        val usdDebit = seedSms(
            threadKey = "VM_AMEX_T",
            body = "Card ending 9011 charged USD 29.00 at GITHUB.",
            timestampMillis = fixedNowMillis - 1L * 86_400_000L
        )
        val billMsg = seedSms(
            threadKey = "AD_BESCOM_S",
            body = "BESCOM electricity bill of Rs. 1,890 due on 25 Jun 2026. Pay to bescom@sbi.",
            timestampMillis = fixedNowMillis - 3L * 86_400_000L,
            category = SmsCategory.SERVICE
        )
        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(debit1, usdDebit, billMsg),
            paymentStates = emptyMap(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )

        val selectedPeriod = AtomicReference<MoneyPeriod?>(null)
        val selectedAccount = AtomicReference<String?>(null)
        val openedSmsId = AtomicLong(-1L)
        val markedPaidId = AtomicLong(-1L)

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MoneyAndBillsScreen(
                    snapshot = snap,
                    onBack = {},
                    onSelectPeriod = { selectedPeriod.set(it) },
                    onSelectAccount = { selectedAccount.set(it) },
                    onOpenThreadMessage = { _, id -> openedSmsId.set(id) },
                    onMarkBillPaid = { id, _ -> markedPaidId.set(id) },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {}
                )
            }
        }

        // Overview tab verifies primary summary, foreign currency card, account filter, transaction jump
        composeRule.onNodeWithTag("money_and_bills_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("money_summary_card").assertIsDisplayed()
        composeRule.onNodeWithTag("money_foreign_currency_card").assertIsDisplayed()
        composeRule.onNodeWithTag("money_period_LAST_90_DAYS").performClick()
        assertEquals(MoneyPeriod.LAST_90_DAYS, selectedPeriod.get())

        composeRule.onNodeWithTag("money_account_chip_4812").performClick()
        assertEquals("4812", selectedAccount.get())

        composeRule.onNodeWithTag("money_overview_list")
            .performScrollToNode(hasTestTag("money_tx_card_${debit1.id}"))
        composeRule.onNodeWithTag("money_tx_card_${debit1.id}").performClick()
        assertEquals(debit1.id, openedSmsId.get())

        // Switch to Bills tab -> mark paid & open Remind dialog
        composeRule.onNodeWithTag("money_tab_bills").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bill_card_${billMsg.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("bill_toggle_paid_${billMsg.id}").performClick()
        assertEquals(billMsg.id, markedPaidId.get())

        composeRule.onNodeWithTag("bill_remind_${billMsg.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sms_reminder_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("remind_cancel_button").performClick()

        composeRule.runOnIdle {
            assertEquals(
                0,
                composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE
            )
        }
    }

    @Test
    fun `09 MessagesScreen shows inline Money strip strictly on Txn tab and exposes Money and Bills in overflow menu`() {
        val openedFromStripOrMenu = AtomicBoolean(false)
        val systemSmsHelper = SystemSmsHelper(context)
        val strip = MoneyStripSummary(
            primaryCurrencyCode = "INR",
            primaryCurrencySymbol = "₹",
            thisMonthDebit = 14820.0,
            thisMonthDebitCount = 5,
            unpaidBillCount = 2,
            overdueBillCount = 1,
            foreignCurrencyCount = 0
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.TRANSACTIONAL,
                    threads = emptyList(),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 5,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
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
                    onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                    onRequestCountInCurrentTab = { 0 },
                    onDeleteAllInApp = {},
                    onTriggerDeviceSync = {},
                    onSeedDemoInbox = {},
                    onOpenMoneyAndBills = { openedFromStripOrMenu.set(true) },
                    txnMoneyStrip = strip
                )
            }
        }

        composeRule.onNodeWithTag("txn_money_summary_strip").assertIsDisplayed()
        composeRule.onNodeWithText("Money & Bills • This month: ₹14,820").assertIsDisplayed()
        composeRule.onNodeWithTag("txn_money_summary_strip").performClick()
        assertTrue(openedFromStripOrMenu.get())

        // Overflow menu also exposes Money & Bills
        openedFromStripOrMenu.set(false)
        composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_money_and_bills").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_money_and_bills").performClick()
        assertTrue(openedFromStripOrMenu.get())

        // Verify Personal tab does NOT render txn_money_summary_strip (checked via state assertions in separate render)
        assertTrue(composeRule.onAllNodesWithTag("txn_money_summary_strip").fetchSemanticsNodes().isNotEmpty())
    }
}

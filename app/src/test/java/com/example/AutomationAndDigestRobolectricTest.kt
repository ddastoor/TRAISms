package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.db.SmsReminderStatus
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.SmsRepository
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.automation.DailyDigestEngine
import com.example.domain.automation.DailyDigestSummary
import com.example.domain.automation.InboxAutomationEngine
import com.example.ui.automation.AutomationAndDigestScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.worker.WorkScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class AutomationAndDigestRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase
    private lateinit var repository: SmsRepository

    private val fixedNowMillis: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JUNE, 20, 18, 0, 0)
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

    private fun sms(
        id: Long,
        threadKey: String,
        body: String,
        category: SmsCategory = SmsCategory.TRANSACTIONAL,
        timestampMillis: Long = fixedNowMillis - 60_000L,
        isRead: Boolean = false
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = threadKey,
        body = body,
        bodySha256 = "sha_$id",
        timestampMillis = timestampMillis,
        isIncoming = true,
        isRead = isRead,
        category = category
    )

    @Test
    fun `01 InboxAutomationEngine evaluates conditions enforces empty guard and protects OTP from accidental Trash`() {
        val starBigSpend = AutomationRuleEntity(
            id = 1L,
            name = "Star Big Receipts",
            categoryFilter = SmsCategory.TRANSACTIONAL.name,
            minAmountInr = 5000.0,
            actionType = AutomationRuleAction.STAR
        )
        val trashLoanSpam = AutomationRuleEntity(
            id = 2L,
            name = "Trash Loan Spam",
            bodyContains = "instant loan, rummy",
            actionType = AutomationRuleAction.MOVE_TO_TRASH
        )
        val emptyRule = AutomationRuleEntity(
            id = 3L,
            name = "Empty Unsafe Rule",
            actionType = AutomationRuleAction.MOVE_TO_TRASH
        )
        val disabledRule = AutomationRuleEntity(
            id = 4L,
            name = "Disabled",
            enabled = false,
            bodyContains = "debited",
            actionType = AutomationRuleAction.ARCHIVE
        )

        val rules = listOf(starBigSpend, trashLoanSpam, emptyRule, disabledRule)

        // Matches minAmountInr >= 5000
        val bigReceipt = sms(1L, "VM_HDFCBK_T", "A/c XX4812 debited INR 12,500.00 at APPLE STORE.")
        val bigMatches = InboxAutomationEngine.evaluate(bigReceipt, rules)
        assertEquals(listOf(1L), bigMatches.map { it.id })

        // Below threshold does NOT match
        val smallReceipt = sms(2L, "VM_HDFCBK_T", "A/c XX4812 debited INR 250.00 at CHAI POINT.")
        assertTrue(InboxAutomationEngine.evaluate(smallReceipt, rules).isEmpty())

        // OTP message containing "instant loan" MUST NOT be trashed by a generic non-OTP trash rule
        val otpMsg = sms(
            id = 3L,
            threadKey = "AD_BANK_S",
            body = "OTP 482910 to verify your instant loan application.",
            category = SmsCategory.OTP
        )
        assertTrue(
            "OTP guardrail must prevent generic Trash rule from matching OTP category",
            InboxAutomationEngine.evaluate(otpMsg, rules).isEmpty()
        )

        // Promotional spam matches Trash rule cleanly
        val promoSpam = sms(
            id = 4L,
            threadKey = "AD_RUMMY_P",
            body = "Play rummy now and win Rs. 10,000 bonus!",
            category = SmsCategory.PROMOTIONAL
        )
        assertEquals(listOf(2L), InboxAutomationEngine.evaluate(promoSpam, rules).map { it.id })
    }

    @Test
    fun `02 handleIncomingSms executes STAR CREATE_REMINDER and MOVE_TO_TRASH automation rules end-to-end`(): Unit = runBlocking {
        val starRuleId = repository.upsertAutomationRule(
            AutomationRuleEntity(
                name = "Star Big Receipts",
                categoryFilter = SmsCategory.TRANSACTIONAL.name,
                minAmountInr = 5000.0,
                actionType = AutomationRuleAction.STAR
            )
        )
        val remindRuleId = repository.upsertAutomationRule(
            AutomationRuleEntity(
                name = "Remind Credit Card Bills",
                bodyContains = "credit card, bill due",
                actionType = AutomationRuleAction.CREATE_REMINDER,
                reminderDelayHours = 4
            )
        )
        val trashRuleId = repository.upsertAutomationRule(
            AutomationRuleEntity(
                name = "Trash Rummy Spam",
                categoryFilter = SmsCategory.PROMOTIONAL.name,
                bodyContains = "rummy, teen patti",
                actionType = AutomationRuleAction.MOVE_TO_TRASH
            )
        )

        // 1. High-value credit card bill -> triggers BOTH Star + Create Reminder
        repository.handleIncomingSms(
            rawAddress = "VM-HDFCBK-T",
            body = "HDFC Bank Credit Card bill due of Rs. 14,500 on 28 Jun. Pay on time.",
            timestampMillis = fixedNowMillis
        )
        val allMsgs = db.smsDao().getAllMessagesSnapshot()
        assertEquals(1, allMsgs.size)
        val billMsg = allMsgs.first()
        assertFalse(billMsg.isTrashed)
        assertTrue("High-value bill should be auto-starred", db.starredMessageDao().isStarred(billMsg.id))
        val reminder = db.smsReminderDao().getByMessageId(billMsg.id)
        assertNotNull("Credit card bill rule should auto-create an offline reminder", reminder)
        assertTrue(reminder!!.noteText.contains("Remind Credit Card Bills"))

        // 2. Promotional rummy spam -> automatically moved to Trash
        repository.handleIncomingSms(
            rawAddress = "AD-RUMMYC-P",
            body = "Play online rummy cash tournament today and win big!",
            timestampMillis = fixedNowMillis + 1000L
        )
        val trashed = db.smsDao().getTrashedVisibleMessagesSnapshot()
        assertEquals(1, trashed.size)
        assertTrue(trashed.first().body.contains("rummy", ignoreCase = true))

        // Verify match counts incremented
        val updatedRules = db.automationRuleDao().getAllRules().associateBy { it.id }
        assertEquals(1, updatedRules[starRuleId]?.matchCount)
        assertEquals(1, updatedRules[remindRuleId]?.matchCount)
        assertEquals(1, updatedRules[trashRuleId]?.matchCount)
    }

    @Test
    fun `03 DailyDigestEngine calculates 24h spend bills parcels reminders unread Personal and redacts under App Lock`() {
        val msgs = listOf(
            sms(
                id = 11L,
                threadKey = "VM_HDFCBK_T",
                body = "A/c XX4812 debited INR 2,400.00 at SWIGGY via UPI.",
                category = SmsCategory.TRANSACTIONAL,
                timestampMillis = fixedNowMillis - 2L * 3_600_000L
            ),
            sms(
                id = 12L,
                threadKey = "AD_BESCOM_S",
                body = "BESCOM electricity bill of Rs. 1,890 due on 10 Jun 2026.",
                category = SmsCategory.SERVICE,
                timestampMillis = fixedNowMillis - 12L * 86_400_000L
            ),
            sms(
                id = 13L,
                threadKey = "AD_BLUDRT_S",
                body = "BlueDart shipment AWB 78945612301 is out for delivery today. Delivery OTP: 4829.",
                category = SmsCategory.SERVICE,
                timestampMillis = fixedNowMillis - 3L * 3_600_000L
            ),
            sms(
                id = 14L,
                threadKey = "NUM_9811112222",
                body = "Call me when free",
                category = SmsCategory.PERSONAL,
                timestampMillis = fixedNowMillis - 1_800_000L,
                isRead = false
            )
        )
        val reminders = listOf(
            SmsReminderEntity(
                id = 1L,
                messageId = 12L,
                threadKey = "AD_BESCOM_S",
                senderDisplay = "BESCOM",
                messageSnippet = "BESCOM bill",
                remindAtMillis = fixedNowMillis + 3_600_000L,
                status = SmsReminderStatus.PENDING
            )
        )

        val digest = DailyDigestEngine.buildDigest(
            messages = msgs,
            billStates = emptyMap(),
            parcelStates = emptyMap(),
            pendingReminders = reminders,
            nowMillis = fixedNowMillis
        )
        assertEquals(2400.0, digest.todayDebitInr, 0.01)
        assertEquals(1, digest.todayDebitCount)
        assertEquals(1, digest.billsAttentionCount)
        assertEquals(1, digest.overdueBillCount)
        assertEquals(1, digest.activeParcelCount)
        assertEquals(1, digest.outForDeliveryCount)
        assertEquals(1, digest.pendingReminderCount)
        assertEquals(1, digest.unreadPersonalCount)

        val (_, unlockedBody) = DailyDigestEngine.formatNotificationContent(digest, redactForAppLock = false)
        assertTrue(unlockedBody.contains("2,400"))
        assertTrue(unlockedBody.contains("Bills due: 1"))
        assertTrue(unlockedBody.contains("Active parcels: 1"))

        val (_, lockedBody) = DailyDigestEngine.formatNotificationContent(digest, redactForAppLock = true)
        assertFalse("Locked digest must never reveal rupee amounts", lockedBody.contains("2,400"))
        assertTrue(lockedBody.contains("Unlock MySms"))
    }

    @Test
    fun `04 WorkScheduler computeDailyDigestInitialDelayMillis aligns to next evening occurrence`() {
        // fixedNowMillis is 18:00 -> 20:00 today is 2 hours away
        val delay20 = WorkScheduler.computeDailyDigestInitialDelayMillis(20, 0, fixedNowMillis)
        assertEquals(2L * 3_600_000L, delay20)

        // 17:00 is already past at 18:00 -> tomorrow at 17:00 is 23 hours away
        val delay17 = WorkScheduler.computeDailyDigestInitialDelayMillis(17, 0, fixedNowMillis)
        assertEquals(23L * 3_600_000L, delay17)
    }

    @Test
    fun `05 encrypted trai backup preserves automation rules and Daily Digest schedule across restore`(): Unit = runBlocking {
        val app = context as TraiSmsApp
        app.container.settingsStore.updateSettings {
            it.copy(dailyDigestEnabled = true, dailyDigestHour = 21, dailyDigestMinute = 15)
        }
        repository.upsertAutomationRule(
            AutomationRuleEntity(
                name = "Star Big Bank Alerts",
                categoryFilter = SmsCategory.TRANSACTIONAL.name,
                minAmountInr = 7500.0,
                actionType = AutomationRuleAction.STAR
            )
        )

        val backupFile = File(context.cacheDir, "automation_backup_test.trai")
        if (backupFile.exists()) backupFile.delete()
        try {
            val exportRes = repository.exportEncryptedBackupToUri(Uri.fromFile(backupFile), "AutoPass!2026")
            assertTrue("Backup export should succeed", exportRes.isSuccess)

            // Clear local rules & reset digest settings
            db.automationRuleDao().deleteAllRules()
            app.container.settingsStore.updateSettings {
                it.copy(dailyDigestEnabled = false, dailyDigestHour = 20, dailyDigestMinute = 0)
            }
            assertTrue(db.automationRuleDao().getAllRules().isEmpty())

            val restoreRes = repository.restoreEncryptedBackupFromUri(Uri.fromFile(backupFile), "AutoPass!2026")
            assertTrue("Backup restore should succeed", restoreRes.isSuccess)

            val restoredRules = db.automationRuleDao().getAllRules()
            assertEquals(1, restoredRules.size)
            assertEquals("Star Big Bank Alerts", restoredRules.first().name)
            assertEquals(7500.0, restoredRules.first().minAmountInr!!, 0.01)

            val restoredSettings = app.container.settingsStore.getSettingsSnapshot()
            assertTrue(restoredSettings.dailyDigestEnabled)
            assertEquals(21, restoredSettings.dailyDigestHour)
            assertEquals(15, restoredSettings.dailyDigestMinute)
        } finally {
            backupFile.delete()
            app.container.settingsStore.updateSettings {
                it.copy(dailyDigestEnabled = false, dailyDigestHour = 20, dailyDigestMinute = 0)
            }
        }
    }

    @Test
    fun `06 Room MIGRATION_8_9 upgrades populated v8 database to v9 preserving parcels bills and messages`(): Unit = runBlocking {
        val dbFile = File(context.cacheDir, "migration_v8_to_v9_test.db")
        if (dbFile.exists()) dbFile.delete()
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
                sqlite.version = 8
                sqlite.execSQL(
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
                sqlite.execSQL("CREATE INDEX `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
                sqlite.execSQL("CREATE INDEX `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
                sqlite.execSQL("CREATE INDEX `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
                sqlite.execSQL("CREATE INDEX `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
                sqlite.execSQL("CREATE INDEX `index_sms_messages_isTrashed_trashedAtMillis` ON `sms_messages` (`isTrashed`, `trashedAtMillis`)")
                sqlite.execSQL("CREATE TABLE `sender_category_rules` (`normalizedSender` TEXT NOT NULL, `displaySender` TEXT NOT NULL, `category` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`normalizedSender`))")
                sqlite.execSQL("CREATE TABLE `mms_attachments` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `messageId` INTEGER NOT NULL, `partIndex` INTEGER NOT NULL, `contentType` TEXT NOT NULL, `fileName` TEXT, `localFilePath` TEXT, `contentId` TEXT, `sizeBytes` INTEGER NOT NULL, `textContent` TEXT)")
                sqlite.execSQL("CREATE INDEX `index_mms_attachments_messageId` ON `mms_attachments` (`messageId`)")
                sqlite.execSQL("CREATE TABLE `pinned_threads` (`threadKey` TEXT NOT NULL, `pinnedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`threadKey`))")
                sqlite.execSQL("CREATE TABLE `starred_messages` (`messageId` INTEGER NOT NULL, `threadKey` TEXT NOT NULL, `starredAtMillis` INTEGER NOT NULL, PRIMARY KEY(`messageId`))")
                sqlite.execSQL("CREATE INDEX `index_starred_messages_threadKey` ON `starred_messages` (`threadKey`)")
                sqlite.execSQL("CREATE INDEX `index_starred_messages_starredAtMillis` ON `starred_messages` (`starredAtMillis`)")
                sqlite.execSQL("CREATE TABLE `scheduled_messages` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `threadKey` TEXT NOT NULL, `recipientsJson` TEXT NOT NULL, `body` TEXT NOT NULL, `subscriptionId` INTEGER NOT NULL, `scheduledAtMillis` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `failureReason` TEXT)")
                sqlite.execSQL("CREATE INDEX `index_scheduled_messages_threadKey` ON `scheduled_messages` (`threadKey`)")
                sqlite.execSQL("CREATE INDEX `index_scheduled_messages_status_scheduledAtMillis` ON `scheduled_messages` (`status`, `scheduledAtMillis`)")
                sqlite.execSQL("CREATE TABLE `sender_nicknames` (`senderKey` TEXT NOT NULL, `nickname` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`senderKey`))")
                sqlite.execSQL("CREATE TABLE `muted_threads` (`threadKey` TEXT NOT NULL, `autoMarkRead` INTEGER NOT NULL, `mutedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`threadKey`))")
                sqlite.execSQL("CREATE TABLE `sms_reminders` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `messageId` INTEGER NOT NULL, `threadKey` TEXT NOT NULL, `senderDisplay` TEXT NOT NULL, `messageSnippet` TEXT NOT NULL, `noteText` TEXT NOT NULL, `remindAtMillis` INTEGER NOT NULL, `status` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL)")
                sqlite.execSQL("CREATE UNIQUE INDEX `index_sms_reminders_messageId` ON `sms_reminders` (`messageId`)")
                sqlite.execSQL("CREATE INDEX `index_sms_reminders_threadKey` ON `sms_reminders` (`threadKey`)")
                sqlite.execSQL("CREATE INDEX `index_sms_reminders_status_remindAtMillis` ON `sms_reminders` (`status`, `remindAtMillis`)")
                sqlite.execSQL("CREATE TABLE `bill_payment_states` (`messageId` INTEGER NOT NULL, `threadKey` TEXT NOT NULL, `status` TEXT NOT NULL, `paidAtMillis` INTEGER, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`messageId`))")
                sqlite.execSQL("CREATE INDEX `index_bill_payment_states_threadKey` ON `bill_payment_states` (`threadKey`)")
                sqlite.execSQL("CREATE INDEX `index_bill_payment_states_updatedAtMillis` ON `bill_payment_states` (`updatedAtMillis`)")
                sqlite.execSQL("CREATE TABLE `parcel_delivery_states` (`messageId` INTEGER NOT NULL, `threadKey` TEXT NOT NULL, `status` TEXT NOT NULL, `deliveredAtMillis` INTEGER, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`messageId`))")
                sqlite.execSQL("CREATE INDEX `index_parcel_delivery_states_threadKey` ON `parcel_delivery_states` (`threadKey`)")
                sqlite.execSQL("CREATE INDEX `index_parcel_delivery_states_updatedAtMillis` ON `parcel_delivery_states` (`updatedAtMillis`)")
                sqlite.execSQL(
                    """
                    INSERT INTO sms_messages (id, threadKey, rawAddress, body, bodySha256, timestampMillis, isIncoming, isRead, isArchived, category, confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes, isHiddenReaction, isTrashed)
                    VALUES (99, 'AD_BLUDRT_S', 'AD_BLUDRT_S', 'BlueDart parcel delivered', 'sha99', 1750000000000, 1, 1, 0, 'SERVICE', 1.0, 'RULE', 'SMS', 'NONE', 0, 0, 0)
                    """.trimIndent()
                )
                sqlite.execSQL(
                    """
                    INSERT INTO parcel_delivery_states (messageId, threadKey, status, deliveredAtMillis, updatedAtMillis)
                    VALUES (99, 'AD_BLUDRT_S', 'DELIVERED', 1750000000000, 1750000000000)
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
                assertNotNull(migrated.smsDao().getMessageById(99L))
                assertNotNull(migrated.parcelDeliveryStateDao().getByMessageId(99L))
                val insertedId = migrated.automationRuleDao().upsert(
                    AutomationRuleEntity(
                        name = "Migrated Rule",
                        bodyContains = "invoice",
                        actionType = AutomationRuleAction.STAR
                    )
                )
                assertTrue(insertedId > 0L)
                assertEquals(1, migrated.automationRuleDao().getAllRules().size)
            } finally {
                migrated.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `07 AutomationAndDigestScreen UI adds starter template creates custom rule and configures Daily Digest`() {
        val savedRules = ArrayList<AutomationRuleEntity>()
        var digestEnabledOut = false
        var digestHourOut = 20

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                AutomationAndDigestScreen(
                    rules = listOf(
                        AutomationRuleEntity(
                            id = 1L,
                            name = "Star Receipts ≥ ₹5,000",
                            categoryFilter = SmsCategory.TRANSACTIONAL.name,
                            minAmountInr = 5000.0,
                            actionType = AutomationRuleAction.STAR,
                            matchCount = 3
                        )
                    ),
                    digestSummary = DailyDigestSummary(
                        todayDebitInr = 3250.0,
                        todayDebitCount = 2,
                        billsAttentionCount = 1,
                        overdueBillCount = 0,
                        activeParcelCount = 1,
                        outForDeliveryCount = 1,
                        upcomingTripCount = 1,
                        pendingReminderCount = 2,
                        unreadPersonalCount = 3
                    ),
                    dailyDigestEnabled = false,
                    dailyDigestHour = 20,
                    onBack = {},
                    onUpsertRule = { savedRules.add(it) },
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUpdateDailyDigest = { en, hr, _ ->
                        digestEnabledOut = en
                        digestHourOut = hr
                    }
                )
            }
        }

        composeRule.onNodeWithTag("automation_rule_card_1").assertIsDisplayed()
        composeRule.onNodeWithTag("automation_add_template_remind_cc_bills").performClick()
        assertEquals(1, savedRules.size)
        assertEquals(AutomationRuleAction.CREATE_REMINDER, savedRules.first().actionType)

        // Open custom rule editor, enter name + keyword, save
        composeRule.onNodeWithTag("automation_add_rule_button").performClick()
        composeRule.onNodeWithTag("automation_rule_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("rule_editor_name_input").performTextInput("Archive Utility Alerts")
        composeRule.onNodeWithTag("rule_editor_body_input").performTextInput("power outage")
        composeRule.onNodeWithTag("rule_editor_action_ARCHIVE").performClick()
        composeRule.onNodeWithTag("automation_rule_save_button").performClick()
        assertEquals(2, savedRules.size)
        assertEquals(AutomationRuleAction.ARCHIVE, savedRules.last().actionType)

        // Switch to Daily Digest tab and select 9:00 PM
        composeRule.onNodeWithTag("automation_tab_digest").performClick()
        composeRule.onNodeWithTag("digest_preview_card").assertIsDisplayed()
        composeRule.onNodeWithTag("digest_time_21").performClick()
        assertTrue(digestEnabledOut)
        assertEquals(21, digestHourOut)
    }

    @Test
    fun `08 MessagesScreen overflow menu opens Automation and Digest screen`() {
        var opened = false
        val helper = SystemSmsHelper(context)

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = emptyList(),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 0,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = helper,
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
                    onOpenAutomationAndDigest = { opened = true }
                )
            }
        }

        composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
        composeRule.onNodeWithTag("menu_automation_rules").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_automation_rules").performClick()
        assertTrue(opened)
    }
}

package com.example

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupMessageRecord
import com.example.data.crypto.BackupSenderRuleRecord
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.SmsFontSize
import com.example.data.crypto.TinkAppSettingsSerializer
import com.example.data.crypto.TinkKeyManager
import com.example.data.crypto.BackupSchedule
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SenderCategoryRuleEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SystemSmsHelper
import java.io.ByteArrayInputStream
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ApkUpgradeAndMigrationRobolectricTest {

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private val tempStorageDirs = mutableListOf<File>()
    private val stagedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        resetFileProviderCache()
    }

    @After
    fun tearDown() {
        resetFileProviderCache()
        stagedFiles.forEach { runCatching { it.delete() } }
        stagedFiles.clear()
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    fun `manifest package id FileProvider authority upgrade invariants and zero network permissions`() {
        assertEquals("com.traisms.app", context.packageName)
        assertEquals("com.traisms.app", BuildConfig.APPLICATION_ID)
        assertTrue(
            "VERSION_CODE must be monotonically >= 11 for upgrades",
            BuildConfig.VERSION_CODE >= 11
        )
        assertTrue(
            "VERSION_NAME must be semantic version",
            Regex("^\\d+\\.\\d+\\.\\d+(-[A-Za-z0-9.]+)?$").matches(BuildConfig.VERSION_NAME)
        )

        @Suppress("DEPRECATION")
        val flags = PackageManager.GET_PROVIDERS or
            PackageManager.GET_PERMISSIONS or
            PackageManager.GET_RECEIVERS or
            PackageManager.GET_SERVICES
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(context.packageName, flags)

        @Suppress("DEPRECATION")
        assertNull(
            "Manifest must not declare sharedUserId which breaks in-place upgrades",
            pkgInfo.sharedUserId
        )

        val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(permissions.contains("android.permission.INTERNET"))
        assertFalse(permissions.contains("android.permission.ACCESS_NETWORK_STATE"))

        val fileProviderInfo = pkgInfo.providers.orEmpty().firstOrNull {
            it.name == FileProvider::class.java.name
        }
        assertNotNull("FileProvider must be registered in merged manifest", fileProviderInfo)
        fileProviderInfo!!
        assertEquals("com.traisms.app.mmsfileprovider", fileProviderInfo.authority)
        assertFalse("FileProvider must remain non-exported", fileProviderInfo.exported)
        assertTrue("FileProvider must grant temporary URI permissions", fileProviderInfo.grantUriPermissions)

        val receiversByName = pkgInfo.receivers.orEmpty().associateBy { it.name }
        assertTrue(receiversByName["com.example.data.sms.SmsDeliverReceiver"]?.exported == true)
        assertTrue(receiversByName["com.example.data.sms.MmsWapPushReceiver"]?.exported == true)
        assertFalse(receiversByName["com.example.data.sms.SmsNotificationActionReceiver"]?.exported ?: true)
        assertFalse(receiversByName["com.example.data.sms.SmsMmsStatusReceiver"]?.exported ?: true)

        val smsHelper = SystemSmsHelper(context)
        val pduFile = File(smsHelper.getMmsPduCacheDir(), "upgrade_check_${System.nanoTime()}.pdu").apply {
            writeBytes(byteArrayOf(0x8C.toByte(), 0x80.toByte()))
            stagedFiles.add(this)
        }
        val pduUri = smsHelper.buildFileProviderUri(pduFile)
        assertEquals("content", pduUri.scheme)
        assertEquals("com.traisms.app.mmsfileprovider", pduUri.authority)

        val mediaFile = File(smsHelper.getMmsMediaDir(), "upgrade_share_${System.nanoTime()}.txt").apply {
            writeText("attachment payload")
            stagedFiles.add(this)
        }
        val shareUri = smsHelper.buildExternalShareUri(mediaFile)
        assertEquals("content", shareUri.scheme)
        assertEquals("com.traisms.app.mmsfileprovider", shareUri.authority)
        val sharedCopy = File(smsHelper.getMmsShareDir(), mediaFile.name)
        stagedFiles.add(sharedCopy)
        assertTrue("Shared attachment copy must exist in mms_share", sharedCopy.exists())
    }

    @Test
    fun `TraiSmsDatabase MIGRATION_1_2 preserves all categories rules and unread states across app upgrade`() {
        runBlocking {
            val dbDir = createIsolatedDir("room_upgrade_mig")
            val dbPath = File(dbDir, "traisms_upgrade_v1_to_v2.db").absolutePath

            // 1. Create and populate an exact v1 schema database before upgrade
            val v1Helper = createV1OpenHelper(dbPath)
            v1Helper.writableDatabase.use { db ->
                val v1Messages = listOf(
                    V1SeedMessage(1L, 101L, "NUM_9820112233", "+919820112233", "Alice", "See you at 7pm", 1_700_000_001_000L, 1, 0, 0, "PERSONAL", null, "CONTACT"),
                    V1SeedMessage(2L, 102L, "VM-HDFCBK-T", "VM-HDFCBK-T", null, "Acct XX1234 debited INR 2500", 1_700_000_002_000L, 1, 0, 0, "TRANSACTIONAL", null, "TRAI_HEADER"),
                    V1SeedMessage(3L, 103L, "AX-AIRTEL-S", "AX-AIRTEL-S", null, "Your plan renews tomorrow", 1_700_000_003_000L, 1, 1, 0, "SERVICE", null, "TRAI_HEADER"),
                    V1SeedMessage(4L, 104L, "VM-ICICIB-T", "VM-ICICIB-T", null, "482910 is your OTP", 1_700_000_004_000L, 1, 0, 0, "OTP", "482910", "OTP_DETECTOR"),
                    V1SeedMessage(5L, 105L, "JD-MYNTRA-P", "JD-MYNTRA-P", null, "Flat 50% off weekend sale", 1_700_000_005_000L, 1, 1, 0, "PROMOTIONAL", null, "TRAI_HEADER"),
                    V1SeedMessage(6L, 106L, "AX-NDMAEW-G", "AX-NDMAEW-G", null, "Weather advisory issued", 1_700_000_006_000L, 1, 0, 0, "GOVERNMENT", null, "TRAI_HEADER"),
                    V1SeedMessage(7L, 107L, "NUM_9899001122", "+919899001122", null, "Call back when free", 1_700_000_007_000L, 1, 0, 0, "UNKNOWN", null, "PIPELINE"),
                    V1SeedMessage(8L, 108L, "SHORT_54321", "54321", null, "Ref code A9X2", 1_700_000_008_000L, 1, 1, 1, "OTHER", null, "USER_RULE")
                )
                for (m in v1Messages) {
                    val bodySha = BackupCryptoEngine.sha256Hex(m.body)
                    db.execSQL(
                        """
                        INSERT INTO sms_messages (
                            id, systemSmsId, threadKey, rawAddress, contactName, body, bodySha256,
                            timestampMillis, isIncoming, isRead, isArchived, category, extractedOtp,
                            confidenceScore, classificationSource
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """.trimIndent(),
                        arrayOf<Any?>(
                            m.id, m.systemSmsId, m.threadKey, m.rawAddress, m.contactName, m.body, bodySha,
                            m.timestampMillis, m.isIncoming, m.isRead, m.isArchived, m.category,
                            m.extractedOtp, 0.98f, m.classificationSource
                        )
                    )
                }

                db.execSQL(
                    """
                    INSERT INTO sender_category_rules (normalizedSender, displaySender, category, updatedAtMillis)
                    VALUES ('SHORT_54321', '54321', 'OTHER', 1700000008000),
                           ('NUM_9820112233', 'Alice', 'PERSONAL', 1700000001000)
                    """.trimIndent()
                )
            }
            v1Helper.close()

            // 2. Open with Room v3 + MIGRATION_1_2, MIGRATION_2_3 (validates full entity & index schema)
            val v2Db = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbPath)
                .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
                .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
                .allowMainThreadQueries()
                .build()
            try {
                val allMsgs = v2Db.smsDao().getAllMessagesSnapshot()
                assertEquals(8, allMsgs.size)
                assertEquals(SmsCategory.entries.toSet(), allMsgs.map { it.category }.toSet())

                val otpMsg = allMsgs.first { it.category == SmsCategory.OTP }
                assertEquals("482910", otpMsg.extractedOtp)
                assertFalse(otpMsg.isRead)
                assertFalse(otpMsg.isArchived)
                assertEquals("SMS", otpMsg.transportType)
                assertEquals("NONE", otpMsg.deliveryStatus)
                assertEquals(0L, otpMsg.mmsSizeBytes)
                assertFalse(otpMsg.isHiddenReaction)

                val archivedMsg = allMsgs.first { it.category == SmsCategory.OTHER }
                assertTrue(archivedMsg.isArchived)
                assertEquals("USER_RULE", archivedMsg.classificationSource)

                assertEquals(1, v2Db.smsDao().observeArchivedMessageCount().first())
                val catCounts = v2Db.smsDao().observeCategoryCounts().first().associateBy { it.category }
                assertEquals(1, catCounts[SmsCategory.PERSONAL]?.unreadCount)
                assertEquals(1, catCounts[SmsCategory.TRANSACTIONAL]?.unreadCount)
                assertEquals(0, catCounts[SmsCategory.SERVICE]?.unreadCount)
                assertEquals(1, catCounts[SmsCategory.OTP]?.unreadCount)
                assertEquals(0, catCounts[SmsCategory.PROMOTIONAL]?.unreadCount)
                assertEquals(1, catCounts[SmsCategory.GOVERNMENT]?.unreadCount)
                assertEquals(1, catCounts[SmsCategory.UNKNOWN]?.unreadCount)

                val rules = v2Db.senderRuleDao().getAllRules().associateBy { it.normalizedSender }
                assertEquals(2, rules.size)
                assertEquals(SmsCategory.PERSONAL, rules["NUM_9820112233"]?.category)
                assertEquals(SmsCategory.OTHER, rules["SHORT_54321"]?.category)

                // 3. Verify v2 writes (MMS attachments + reactions) work cleanly after migration
                val (reactionJson, _) = RcsInteropCodec.toggleReaction(null, "👍", "SELF", "You", true, 1700000009000L)
                v2Db.smsDao().updateReactionsJson(1L, reactionJson)
                v2Db.smsDao().insertAttachments(
                    listOf(
                        MmsAttachmentEntity(
                            messageId = 1L,
                            partIndex = 0,
                            contentType = "image/jpeg",
                            fileName = "ticket.jpg",
                            sizeBytes = 2048L
                        )
                    )
                )
            } finally {
                v2Db.close()
            }

            // 4. Reopen a second time simulating subsequent app upgrade / restart
            val reopenedDb = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbPath)
                .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
                .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
                .allowMainThreadQueries()
                .build()
            try {
                assertEquals(8, reopenedDb.smsDao().getTotalMessageCount())
                val threadWithAtts = reopenedDb.smsDao().observeThreadMessagesWithAttachments("NUM_9820112233").first()
                assertEquals(1, threadWithAtts.size)
                assertEquals(
                    listOf("👍"),
                    RcsInteropCodec.decodeReactions(threadWithAtts.single().message.reactionsJson).map { it.emoji }
                )
                assertEquals("ticket.jpg", threadWithAtts.single().attachments.single().fileName)
            } finally {
                reopenedDb.close()
            }
        }
    }

    @Test
    fun `Room MIGRATION_2_3 upgrades populated v2 vault to v3 with zero data loss and working v3 DAOs`() {
        runBlocking {
            val dbDir = createIsolatedDir("trai_v2_to_v3_db")
            val dbPath = File(dbDir, "v2_upgrade.db").absolutePath

            val v2Helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(dbPath)
                    .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `sms_messages` (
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
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `sender_category_rules` (
                                    `normalizedSender` TEXT NOT NULL,
                                    `displaySender` TEXT NOT NULL,
                                    `category` TEXT NOT NULL,
                                    `updatedAtMillis` INTEGER NOT NULL,
                                    PRIMARY KEY(`normalizedSender`)
                                )
                                """.trimIndent()
                            )
                            db.execSQL(
                                """
                                CREATE TABLE IF NOT EXISTS `mms_attachments` (
                                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                    `messageId` INTEGER NOT NULL,
                                    `partIndex` INTEGER NOT NULL,
                                    `contentType` TEXT NOT NULL,
                                    `fileName` TEXT,
                                    `localFilePath` TEXT,
                                    `contentId` TEXT,
                                    `sizeBytes` INTEGER NOT NULL,
                                    `textContent` TEXT
                                )
                                """.trimIndent()
                            )
                            db.execSQL("CREATE INDEX IF NOT EXISTS `index_mms_attachments_messageId` ON `mms_attachments` (`messageId`)")
                        }

                        override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                    })
                    .build()
            )
            v2Helper.writableDatabase.use { db ->
                db.execSQL(
                    """
                    INSERT INTO sms_messages (
                        id, systemSmsId, threadKey, rawAddress, contactName, body, bodySha256,
                        timestampMillis, isIncoming, isRead, isArchived, category, extractedOtp,
                        confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes, isHiddenReaction
                    ) VALUES (
                        55, 500, 'NUM_9820112233', '+919820112233', 'Alice', 'Keep me safe', 'hash55',
                        1700000010000, 1, 1, 0, 'PERSONAL', NULL, 1.0, 'SAVED_CONTACT', 'SMS', 'NONE', 0, 0
                    )
                    """.trimIndent()
                )
            }
            v2Helper.close()

            val v3Db = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbPath)
                .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
                .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
                .allowMainThreadQueries()
                .build()
            try {
                val msgs = v3Db.smsDao().getAllMessagesSnapshot()
                assertEquals(1, msgs.size)
                assertEquals("Keep me safe", msgs.single().body)

                v3Db.pinnedThreadDao().pinThread(com.example.data.db.PinnedThreadEntity("NUM_9820112233", 1700000020000L))
                assertTrue(v3Db.pinnedThreadDao().isPinned("NUM_9820112233"))

                v3Db.starredMessageDao().starMessage(com.example.data.db.StarredMessageEntity(55L, "NUM_9820112233", 1700000020000L))
                assertTrue(v3Db.starredMessageDao().isStarred(55L))

                val schId = v3Db.scheduledSmsDao().insert(
                    com.example.data.db.ScheduledSmsEntity(
                        threadKey = "NUM_9820112233",
                        recipientsJson = "[\"+919820112233\"]",
                        body = "Later",
                        scheduledAtMillis = 1800000000000L
                    )
                )
                assertTrue(schId > 0L)
                assertEquals(1, v3Db.scheduledSmsDao().getAllPending().size)
            } finally {
                v3Db.close()
            }
        }
    }

    @Test
    fun `EncryptedSettingsStore and TinkAppSettingsSerializer preserve settings across legacy and future schema upgrades`() {
        runBlocking {
            val tinkKeyManager = app.container.tinkKeyManager
            val associatedData = "traisms_encrypted_datastore_v1".toByteArray(Charsets.UTF_8)

            // 1. Legacy v1.0.4-era JSON payload (contains removed keys and omits newer MMS/RCS/swipe/font fields)
            val legacyJson = """
                {
                    "promoAutoDeleteDays": 15,
                    "appLockEnabled": true,
                    "leftSwipeAction": "DELETE",
                    "regionOverride": "IN",
                    "persistedDriveUri": "content://com.android.externalstorage.documents/tree/primary%3ABackups",
                    "driveFileName": "traisms_vault.trai",
                    "backupPassphrase": "LegacyUpgradeSecret!99",
                    "lastBackupEpochMillis": 1700000010000,
                    "lastBackupStatus": "Success (AES-256-GCM verified)",
                    "lastBackupCount": 42,
                    "initialSyncCompleted": true,
                    "onboardingDismissed": true,
                    "blockScreenshots": true,
                    "userForcedFlagSecureInStream": true,
                    "deprecatedLegacyField": "ignored"
                }
            """.trimIndent().encodeToByteArray()
            val legacyCiphertext = tinkKeyManager.getAead().encrypt(legacyJson, associatedData)

            val legacyDir = createIsolatedDir("settings_legacy_upgrade")
            File(legacyDir, "traisms_secure_settings.pb").writeBytes(legacyCiphertext)
            val upgradedStore = EncryptedSettingsStore(
                context = buildIsolatedStoreContext(context, legacyDir),
                tinkKeyManager = tinkKeyManager
            )
            val upgradedSnapshot = upgradedStore.getSettingsSnapshot()
            assertEquals(15, upgradedSnapshot.promoAutoDeleteDays)
            assertTrue(upgradedSnapshot.appLockEnabled)
            assertEquals(LeftSwipeAction.DELETE, upgradedSnapshot.leftSwipeAction)
            assertEquals("IN", upgradedSnapshot.regionOverride)
            assertEquals("traisms_vault.trai", upgradedSnapshot.driveFileName)
            assertEquals("LegacyUpgradeSecret!99", upgradedSnapshot.backupPassphrase)
            assertEquals(42, upgradedSnapshot.lastBackupCount)
            assertTrue(upgradedSnapshot.initialSyncCompleted)
            assertTrue(upgradedSnapshot.onboardingDismissed)
            // Newly introduced fields fall back to safe defaults
            assertEquals(0, upgradedSnapshot.otpAutoDeleteDays)
            assertEquals(LeftSwipeAction.ASSIGN_CATEGORY, upgradedSnapshot.rightSwipeAction)
            assertEquals(SmsFontSize.DEFAULT, upgradedSnapshot.smsFontSize)
            assertFalse(upgradedSnapshot.smsFontBold)
            assertTrue(upgradedSnapshot.rcsChatsEnabled)
            assertTrue(upgradedSnapshot.autoDownloadMms)
            // v1.0.79: a payload from before the field existed gets the new default (read reports off).
            assertFalse(upgradedSnapshot.sendReadReceipts)
            assertTrue(upgradedSnapshot.isCategoryUnreadOnly(SmsCategory.PERSONAL))

            // 2. Forward compatibility: future-version payload with unknown keys deserializes cleanly
            val futureJson = """
                {
                    "promoAutoDeleteDays": 30,
                    "otpAutoDeleteDays": 3,
                    "leftSwipeAction": "ASSIGN_CATEGORY",
                    "rightSwipeAction": "ARCHIVE",
                    "smsFontSize": "LARGER",
                    "smsFontBold": true,
                    "categoryShowUnreadOnly": {"PERSONAL": false, "OTP": true},
                    "rcsChatsEnabled": false,
                    "autoDownloadMms": false,
                    "sendReadReceipts": false,
                    "futureAiClassifierFlag": true,
                    "futureSchemaRevision": 99
                }
            """.trimIndent().encodeToByteArray()
            val futureCiphertext = tinkKeyManager.getAead().encrypt(futureJson, associatedData)
            val futureDecoded = TinkAppSettingsSerializer(tinkKeyManager)
                .readFrom(ByteArrayInputStream(futureCiphertext))
            assertEquals(30, futureDecoded.promoAutoDeleteDays)
            assertEquals(3, futureDecoded.otpAutoDeleteDays)
            assertEquals(LeftSwipeAction.ASSIGN_CATEGORY, futureDecoded.leftSwipeAction)
            assertEquals(LeftSwipeAction.ARCHIVE, futureDecoded.rightSwipeAction)
            assertEquals(SmsFontSize.LARGER, futureDecoded.smsFontSize)
            assertTrue(futureDecoded.smsFontBold)
            assertFalse(futureDecoded.isCategoryUnreadOnly(SmsCategory.PERSONAL))
            assertTrue(futureDecoded.isCategoryUnreadOnly(SmsCategory.OTP))
            assertFalse(futureDecoded.rcsChatsEnabled)
            assertFalse(futureDecoded.autoDownloadMms)
            assertFalse(futureDecoded.sendReadReceipts)

            // 3. Cold-boot persistence across simulated APK replacement
            val writerDir = createIsolatedDir("settings_writer")
            val writerStore = EncryptedSettingsStore(
                context = buildIsolatedStoreContext(context, writerDir),
                tinkKeyManager = tinkKeyManager
            )
            writerStore.updateSettings {
                AppSettings(
                    promoAutoDeleteDays = 30,
                    otpAutoDeleteDays = 7,
                    leftSwipeAction = LeftSwipeAction.DELETE,
                    rightSwipeAction = LeftSwipeAction.ARCHIVE,
                    unarchiveOnNewSms = false,
                    regionOverride = "GB",
                    backupSchedule = BackupSchedule.WEEKLY,
                    customBackupDays = 14,
                    persistedDriveUri = "content://drive/doc/77",
                    driveFileName = "traisms_backup.trai",
                    backupPassphrase = "ColdBootPassphrase#2026",
                    lastBackupEpochMillis = 1_750_000_000_000L,
                    lastBackupStatus = "Success (AES-256-GCM verified)",
                    lastBackupCount = 128,
                    appLockEnabled = true,
                    initialSyncCompleted = true,
                    onboardingDismissed = true,
                    smsFontSize = SmsFontSize.LARGE,
                    smsFontBold = true,
                    categoryShowUnreadOnly = mapOf("PERSONAL" to false, "PROMOTIONAL" to false),
                    rcsChatsEnabled = false,
                    autoDownloadMms = false,
                    sendReadReceipts = true
                )
            }
            val persistedPb = File(writerDir, "traisms_secure_settings.pb")
            assertTrue(persistedPb.exists())
            assertFalse(
                "Encrypted settings file must not contain plaintext passphrase",
                persistedPb.readBytes().decodeToString().contains("ColdBootPassphrase#2026")
            )

            val readerDir = createIsolatedDir("settings_reader_after_upgrade")
            persistedPb.copyTo(File(readerDir, "traisms_secure_settings.pb"), overwrite = true)
            val coldRestored = EncryptedSettingsStore(
                context = buildIsolatedStoreContext(context, readerDir),
                tinkKeyManager = tinkKeyManager
            ).getSettingsSnapshot()
            assertEquals(30, coldRestored.promoAutoDeleteDays)
            assertEquals(7, coldRestored.otpAutoDeleteDays)
            assertEquals(LeftSwipeAction.DELETE, coldRestored.leftSwipeAction)
            assertEquals(LeftSwipeAction.ARCHIVE, coldRestored.rightSwipeAction)
            assertFalse(coldRestored.unarchiveOnNewSms)
            assertEquals("GB", coldRestored.regionOverride)
            assertEquals(BackupSchedule.WEEKLY, coldRestored.backupSchedule)
            assertEquals("ColdBootPassphrase#2026", coldRestored.backupPassphrase)
            assertTrue(coldRestored.appLockEnabled)
            assertEquals(SmsFontSize.LARGE, coldRestored.smsFontSize)
            assertTrue(coldRestored.smsFontBold)
            assertFalse(coldRestored.isCategoryUnreadOnly(SmsCategory.PERSONAL))
            assertTrue(coldRestored.isCategoryUnreadOnly(SmsCategory.TRANSACTIONAL))
            assertFalse(coldRestored.rcsChatsEnabled)
            assertFalse(coldRestored.autoDownloadMms)
            assertTrue(coldRestored.sendReadReceipts)

            // 4. Corrupted ciphertext falls back safely to defaults without crashing
            val corruptDir = createIsolatedDir("settings_corrupt")
            File(corruptDir, "traisms_secure_settings.pb").writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            val corruptFallback = EncryptedSettingsStore(
                context = buildIsolatedStoreContext(context, corruptDir),
                tinkKeyManager = tinkKeyManager
            ).getSettingsSnapshot()
            assertEquals(AppSettings(), corruptFallback)

            // 5. TinkKeyManager persists SQLCipher passphrase deterministically in noBackupFilesDir
            val dbKeyDir = createIsolatedDir("tink_db_passphrase")
            val isolatedTink = TinkKeyManager(buildIsolatedStoreContext(context, dbKeyDir))
            val firstPassphrase = isolatedTink.getOrCreateDatabasePassphrase()
            val secondPassphrase = isolatedTink.getOrCreateDatabasePassphrase()
            assertEquals(32, firstPassphrase.size)
            assertArrayEquals(firstPassphrase, secondPassphrase)
            firstPassphrase.fill(0)
            secondPassphrase.fill(0)
        }
    }

    @Test
    fun `BackupCryptoEngine encrypted trai archive preserves messages categories and rules across one time migration`() {
        runBlocking {
            val payload = EncryptedBackupPayload(
                formatVersion = 1,
                createdAtMillis = 1_750_000_000_000L,
                messages = listOf(
                    BackupMessageRecord(
                        threadKey = "NUM_9820112233",
                        rawAddress = "+919820112233",
                        contactName = "Alice",
                        body = "Dinner confirmed!",
                        bodySha256 = BackupCryptoEngine.sha256Hex("Dinner confirmed!"),
                        timestampMillis = 1_750_000_000_000L,
                        isIncoming = true,
                        isRead = true,
                        isArchived = false,
                        category = SmsCategory.PERSONAL,
                        transportType = "RCS",
                        reactionsJson = RcsInteropCodec.toggleReaction(null, "❤️", "SELF", "You", true, 1L).first
                    ),
                    BackupMessageRecord(
                        threadKey = "AX-NDMAEW-G",
                        rawAddress = "AX-NDMAEW-G",
                        body = "Heavy rain alert",
                        bodySha256 = BackupCryptoEngine.sha256Hex("Heavy rain alert"),
                        timestampMillis = 1_750_000_001_000L,
                        isIncoming = true,
                        isRead = false,
                        isArchived = true,
                        category = SmsCategory.GOVERNMENT
                    )
                ),
                senderRules = listOf(
                    BackupSenderRuleRecord(
                        normalizedSender = "NUM_9820112233",
                        displaySender = "Alice",
                        category = SmsCategory.PERSONAL,
                        updatedAtMillis = 1_750_000_000_000L
                    )
                )
            )

            val passphrase = "OneTimeMigrationPassphrase!2026"
            val archiveBytes = BackupCryptoEngine.encryptPayload(payload, passphrase)
            assertThrows(SecurityException::class.java) {
                BackupCryptoEngine.decryptPayload(archiveBytes, "WrongPassphrase")
            }

            val restoredPayload = BackupCryptoEngine.decryptPayload(archiveBytes, passphrase)
            assertEquals(2, restoredPayload.messages.size)
            assertEquals(1, restoredPayload.senderRules.size)

            val dbDir = createIsolatedDir("trai_restore_db")
            val dbPath = File(dbDir, "restored.db").absolutePath
            val db = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbPath)
                .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
                .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
                .allowMainThreadQueries()
                .build()
            try {
                db.senderRuleDao().upsertRules(
                    restoredPayload.senderRules.map {
                        SenderCategoryRuleEntity(it.normalizedSender, it.displaySender, it.category, it.updatedAtMillis)
                    }
                )
                db.smsDao().insertMessages(
                    restoredPayload.messages.map {
                        SmsMessageEntity(
                            threadKey = it.threadKey,
                            rawAddress = it.rawAddress,
                            contactName = it.contactName,
                            body = it.body,
                            bodySha256 = it.bodySha256,
                            timestampMillis = it.timestampMillis,
                            isIncoming = it.isIncoming,
                            isRead = it.isRead,
                            isArchived = it.isArchived,
                            category = it.category,
                            extractedOtp = it.extractedOtp,
                            confidenceScore = it.confidenceScore,
                            classificationSource = it.classificationSource,
                            transportType = it.transportType,
                            mmsSubject = it.mmsSubject,
                            replyToSender = it.replyToSender,
                            replyToSnippet = it.replyToSnippet,
                            reactionsJson = it.reactionsJson,
                            groupRecipientsJson = it.groupRecipientsJson
                        )
                    }
                )
                val msgs = db.smsDao().getAllMessagesSnapshot()
                assertEquals(2, msgs.size)
                assertEquals("RCS", msgs[0].transportType)
                assertEquals(listOf("❤️"), RcsInteropCodec.decodeReactions(msgs[0].reactionsJson).map { it.emoji })
                assertTrue(msgs[1].isArchived)
                assertEquals(SmsCategory.GOVERNMENT, msgs[1].category)
                assertEquals(SmsCategory.PERSONAL, db.senderRuleDao().getRuleForSender("NUM_9820112233")?.category)
            } finally {
                db.close()
            }
        }
    }

    private data class V1SeedMessage(
        val id: Long,
        val systemSmsId: Long,
        val threadKey: String,
        val rawAddress: String,
        val contactName: String?,
        val body: String,
        val timestampMillis: Long,
        val isIncoming: Int,
        val isRead: Int,
        val isArchived: Int,
        val category: String,
        val extractedOtp: String?,
        val classificationSource: String
    )

    private fun createV1OpenHelper(dbPath: String): SupportSQLiteOpenHelper {
        return FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbPath)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `sms_messages` (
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
                                `classificationSource` TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `sender_category_rules` (
                                `normalizedSender` TEXT NOT NULL,
                                `displaySender` TEXT NOT NULL,
                                `category` TEXT NOT NULL,
                                `updatedAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`normalizedSender`)
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
    }

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
    }

    private fun buildIsolatedStoreContext(base: Context, storageDir: File): Context {
        return object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = storageDir
        }
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache").apply {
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
}

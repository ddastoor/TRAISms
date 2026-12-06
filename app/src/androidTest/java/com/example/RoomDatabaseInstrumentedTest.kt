package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.data.db.MutedThreadEntity
import com.example.data.db.PinnedThreadEntity
import com.example.data.db.ScheduledSmsEntity
import com.example.data.db.ScheduledSmsStatus
import com.example.data.db.SenderCategoryRuleEntity
import com.example.data.db.SenderNicknameEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.db.SmsReminderStatus
import com.example.data.db.StarredMessageEntity
import com.example.data.db.TraiSmsDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * On-device instrumented Room database & migration verification suite running against the
 * device's native SQLite engine (`androidx.room.Room.inMemoryDatabaseBuilder` + real migration chain).
 */
@RunWith(AndroidJUnit4::class)
class RoomDatabaseInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun allDaosPersistQueryTrashAndExcludeTrashedRemindersOnDeviceSqlite() = runBlocking {
        val msgId = db.smsDao().insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9870600486",
                rawAddress = "+919870600486",
                contactName = "Raju Car Wash",
                body = "Car wash tomorrow at 7:30 AM",
                bodySha256 = "device_sha_1",
                timestampMillis = 1_740_000_000_000L,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.PERSONAL,
                confidenceScore = 1.0f,
                classificationSource = "SAVED_CONTACT"
            )
        )
        assertTrue(msgId > 0L)

        // Rules, pins, stars, scheduled, nicknames, muted threads
        db.senderRuleDao().upsertRule(
            SenderCategoryRuleEntity("NUM_9870600486", "Raju", SmsCategory.PERSONAL, 1_740_000_000_000L)
        )
        assertEquals(SmsCategory.PERSONAL, db.senderRuleDao().getRuleForSender("NUM_9870600486")?.category)

        db.pinnedThreadDao().pinThread(PinnedThreadEntity("NUM_9870600486", 1_740_000_000_000L))
        assertTrue(db.pinnedThreadDao().isPinned("NUM_9870600486"))

        db.starredMessageDao().starMessage(StarredMessageEntity(msgId, "NUM_9870600486", 1_740_000_000_000L))
        assertTrue(db.starredMessageDao().isStarred(msgId))

        val schedId = db.scheduledSmsDao().insert(
            ScheduledSmsEntity(
                threadKey = "NUM_9870600486",
                recipientsJson = """["+919870600486"]""",
                body = "Gate code is 4455",
                scheduledAtMillis = 1_900_000_000_000L,
                status = ScheduledSmsStatus.PENDING
            )
        )
        assertTrue(schedId > 0L)
        assertEquals(1, db.scheduledSmsDao().getAllPending().size)

        db.senderNicknameDao().upsertNickname(SenderNicknameEntity("NUM_9870600486", "Raju Wash"))
        assertEquals("Raju Wash", db.senderNicknameDao().getNickname("NUM_9870600486")?.nickname)

        db.mutedThreadDao().muteThread(MutedThreadEntity("NUM_9870600486", autoMarkRead = true))
        assertTrue(db.mutedThreadDao().isMuted("NUM_9870600486"))

        // SMS Reminders + Trash exclusion SQL
        val remId = db.smsReminderDao().upsert(
            SmsReminderEntity(
                messageId = msgId,
                threadKey = "NUM_9870600486",
                senderDisplay = "Raju Wash",
                messageSnippet = "Car wash tomorrow at 7:30 AM",
                noteText = "Send gate code",
                remindAtMillis = 1_900_000_000_000L,
                status = SmsReminderStatus.PENDING
            )
        )
        assertTrue(remId > 0L)
        assertEquals(1, db.smsReminderDao().observeActivePendingReminders().first().size)

        // Move SMS to Trash -> active reminder SQL hides it while preserving row
        assertEquals(1, db.smsDao().moveMessageToTrash(msgId, 1_740_000_100_000L))
        assertTrue(db.smsReminderDao().observeActivePendingReminders().first().isEmpty())
        assertNotNull(db.smsReminderDao().getById(remId))

        // Restore from Trash -> active reminder reappears
        assertEquals(1, db.smsDao().restoreTrashedMessageById(msgId))
        assertEquals(1, db.smsReminderDao().observeActivePendingReminders().first().size)
    }

    @Test
    fun fullMigrationChainV1ToV6PreservesLegacyMessagesOnDeviceSqlite() = runBlocking {
        val dbFile = File(context.cacheDir, "instrumented_mig_v1_to_v6_${System.nanoTime()}.db")
        dbFile.delete()
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
                raw.version = 1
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
                        `classificationSource` TEXT NOT NULL
                    )
                    """.trimIndent()
                )
                raw.execSQL("CREATE INDEX `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
                raw.execSQL("CREATE INDEX `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
                raw.execSQL("CREATE INDEX `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
                raw.execSQL("CREATE INDEX `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
                raw.execSQL("CREATE TABLE `sender_category_rules` (`normalizedSender` TEXT NOT NULL, `displaySender` TEXT NOT NULL, `category` TEXT NOT NULL, `updatedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`normalizedSender`))")
                raw.execSQL(
                    """
                    INSERT INTO sms_messages (id, threadKey, rawAddress, contactName, body, bodySha256, timestampMillis, isIncoming, isRead, isArchived, category, confidenceScore, classificationSource)
                    VALUES (7, 'NUM_9811112222', '+919811112222', 'Asha', 'Legacy v1 message', 'v1_sha', 1730000000000, 1, 1, 0, 'PERSONAL', 1.0, 'CONTACT')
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
                    TraiSmsDatabase.MIGRATION_9_10
                )
                .allowMainThreadQueries()
                .build()
            try {
                val row = migrated.smsDao().getMessageById(7L)
                assertNotNull(row)
                assertEquals("Legacy v1 message", row!!.body)
                assertFalse(row.isTrashed)
                assertEquals("SMS", row.transportType)

                val remId = migrated.smsReminderDao().upsert(
                    SmsReminderEntity(
                        messageId = 7L,
                        threadKey = "NUM_9811112222",
                        senderDisplay = "Asha",
                        messageSnippet = "Legacy v1 message",
                        remindAtMillis = 1_900_000_000_000L
                    )
                )
                assertTrue(remId > 0L)

                migrated.lockedThreadDao().lockThread(com.example.data.db.LockedThreadEntity("NUM_9811112222", 1_900_000_000_000L))
                assertTrue(migrated.lockedThreadDao().isThreadLocked("NUM_9811112222"))
                migrated.blockedSenderDao().blockSender(com.example.data.db.BlockedSenderEntity("JD_SPAM_P", "JD-SPAM-P", "Spam", null, 1_900_000_000_000L))
                assertTrue(migrated.blockedSenderDao().isSenderBlocked("JD_SPAM_P"))
                migrated.vipSenderDao().upsertVip(com.example.data.db.VipSenderEntity("NUM_9811112222", "Asha", 1_900_000_000_000L))
                assertTrue(migrated.vipSenderDao().isVipSender("NUM_9811112222"))
            } finally {
                migrated.close()
            }
        } finally {
            dbFile.delete()
            File("${dbFile.absolutePath}-wal").delete()
            File("${dbFile.absolutePath}-shm").delete()
        }
    }
}

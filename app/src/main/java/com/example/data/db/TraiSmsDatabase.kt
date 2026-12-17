package com.example.data.db

import android.content.Context
import android.os.Build
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.example.data.crypto.TinkKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        SmsMessageEntity::class,
        SenderCategoryRuleEntity::class,
        MmsAttachmentEntity::class,
        PinnedThreadEntity::class,
        StarredMessageEntity::class,
        ScheduledSmsEntity::class,
        SenderNicknameEntity::class,
        MutedThreadEntity::class,
        SmsReminderEntity::class,
        LockedThreadEntity::class,
        BlockedSenderEntity::class,
        VipSenderEntity::class
    ],
    version = 12,
    exportSchema = true
)
@TypeConverters(SmsTypeConverters::class)
abstract class TraiSmsDatabase : RoomDatabase() {

    abstract fun smsDao(): SmsDao
    abstract fun senderRuleDao(): SenderRuleDao
    abstract fun pinnedThreadDao(): PinnedThreadDao
    abstract fun starredMessageDao(): StarredMessageDao
    abstract fun scheduledSmsDao(): ScheduledSmsDao
    abstract fun senderNicknameDao(): SenderNicknameDao
    abstract fun mutedThreadDao(): MutedThreadDao
    abstract fun smsReminderDao(): SmsReminderDao
    abstract fun lockedThreadDao(): LockedThreadDao
    abstract fun blockedSenderDao(): BlockedSenderDao
    abstract fun vipSenderDao(): VipSenderDao

    /**
     * Defers Keystore passphrase derivation and native `libsqlcipher.so` loading until Room
     * opens the database on a background IO thread, keeping MainActivity first-frame startup instant.
     */
    private class LazySqlCipherOpenHelperFactory(
        private val tinkKeyManager: TinkKeyManager
    ) : SupportSQLiteOpenHelper.Factory {

        @Volatile
        private var delegate: SupportSQLiteOpenHelper.Factory? = null

        override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
            val activeFactory = delegate ?: synchronized(this) {
                delegate ?: createUnderlyingFactory().also { delegate = it }
            }
            return activeFactory.create(configuration)
        }

        private fun createUnderlyingFactory(): SupportSQLiteOpenHelper.Factory {
            val passphrase = tinkKeyManager.getOrCreateDatabasePassphrase()
            return try {
                System.loadLibrary("sqlcipher")
                SupportOpenHelperFactory(passphrase.copyOf())
            } catch (t: Throwable) {
                // Plain SQLite is only acceptable under Robolectric (no native libs on the JVM). On a device,
                // silently falling back would store every SMS unencrypted, and a later build that does load
                // SQLCipher could then never open that plaintext file. Fail closed instead.
                if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
                    FrameworkSQLiteOpenHelperFactory()
                } else {
                    throw IllegalStateException(
                        "SQLCipher native library unavailable; refusing to open an unencrypted database",
                        t
                    )
                }
            } finally {
                passphrase.fill(0)
            }
        }
    }

    companion object {
        private const val DB_NAME = "traisms_encrypted_vault.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN transportType TEXT NOT NULL DEFAULT 'SMS'")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN deliveryStatus TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN systemMmsId INTEGER")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN mmsSubject TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN mmsContentLocation TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN mmsTransactionId TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN mmsSizeBytes INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN groupRecipientsJson TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN replyToMessageId INTEGER")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN replyToSender TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN replyToSnippet TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN reactionsJson TEXT")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN isHiddenReaction INTEGER NOT NULL DEFAULT 0")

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
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_mms_attachments_messageId` ON `mms_attachments` (`messageId`)"
                )
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `pinned_threads` (
                        `threadKey` TEXT NOT NULL,
                        `pinnedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`threadKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `starred_messages` (
                        `messageId` INTEGER NOT NULL,
                        `threadKey` TEXT NOT NULL,
                        `starredAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`messageId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_starred_messages_threadKey` ON `starred_messages` (`threadKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_starred_messages_starredAtMillis` ON `starred_messages` (`starredAtMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `scheduled_messages` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `threadKey` TEXT NOT NULL,
                        `recipientsJson` TEXT NOT NULL,
                        `body` TEXT NOT NULL,
                        `subscriptionId` INTEGER NOT NULL,
                        `scheduledAtMillis` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `failureReason` TEXT
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_scheduled_messages_threadKey` ON `scheduled_messages` (`threadKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_scheduled_messages_status_scheduledAtMillis` ON `scheduled_messages` (`status`, `scheduledAtMillis`)"
                )
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sender_nicknames` (
                        `senderKey` TEXT NOT NULL,
                        `nickname` TEXT NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`senderKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `muted_threads` (
                        `threadKey` TEXT NOT NULL,
                        `autoMarkRead` INTEGER NOT NULL,
                        `mutedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`threadKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN isTrashed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN trashedAtMillis INTEGER")
                db.execSQL("ALTER TABLE sms_messages ADD COLUMN trashGroupId TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sms_messages_isTrashed_trashedAtMillis` ON `sms_messages` (`isTrashed`, `trashedAtMillis`)"
                )
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sms_reminders` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `messageId` INTEGER NOT NULL,
                        `threadKey` TEXT NOT NULL,
                        `senderDisplay` TEXT NOT NULL,
                        `messageSnippet` TEXT NOT NULL,
                        `noteText` TEXT NOT NULL,
                        `remindAtMillis` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_sms_reminders_messageId` ON `sms_reminders` (`messageId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sms_reminders_threadKey` ON `sms_reminders` (`threadKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_sms_reminders_status_remindAtMillis` ON `sms_reminders` (`status`, `remindAtMillis`)"
                )
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `bill_payment_states` (
                        `messageId` INTEGER NOT NULL,
                        `threadKey` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `paidAtMillis` INTEGER,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`messageId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bill_payment_states_threadKey` ON `bill_payment_states` (`threadKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_bill_payment_states_updatedAtMillis` ON `bill_payment_states` (`updatedAtMillis`)"
                )
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `parcel_delivery_states` (
                        `messageId` INTEGER NOT NULL,
                        `threadKey` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `deliveredAtMillis` INTEGER,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`messageId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcel_delivery_states_threadKey` ON `parcel_delivery_states` (`threadKey`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_parcel_delivery_states_updatedAtMillis` ON `parcel_delivery_states` (`updatedAtMillis`)"
                )
            }
        }

        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_rules` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `enabled` INTEGER NOT NULL,
                        `senderContains` TEXT NOT NULL,
                        `bodyContains` TEXT NOT NULL,
                        `categoryFilter` TEXT,
                        `minAmountInr` REAL,
                        `actionType` TEXT NOT NULL,
                        `targetCategory` TEXT,
                        `reminderDelayHours` INTEGER NOT NULL,
                        `matchCount` INTEGER NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_automation_rules_enabled` ON `automation_rules` (`enabled`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_automation_rules_updatedAtMillis` ON `automation_rules` (`updatedAtMillis`)"
                )
            }
        }

        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `locked_threads` (
                        `threadKey` TEXT NOT NULL,
                        `lockedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`threadKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_locked_threads_lockedAtMillis` ON `locked_threads` (`lockedAtMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `blocked_senders` (
                        `threadKey` TEXT NOT NULL,
                        `rawAddress` TEXT NOT NULL,
                        `displayName` TEXT,
                        `reason` TEXT,
                        `blockedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`threadKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_blocked_senders_blockedAtMillis` ON `blocked_senders` (`blockedAtMillis`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `vip_senders` (
                        `threadKey` TEXT NOT NULL,
                        `displayName` TEXT,
                        `addedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`threadKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_vip_senders_addedAtMillis` ON `vip_senders` (`addedAtMillis`)"
                )
            }
        }

        /** v11: repeating scheduled SMS (weekly / monthly) and the SIM each message used (dual-SIM replies). */
        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `scheduled_messages` ADD COLUMN `repeatRule` TEXT NOT NULL DEFAULT 'NONE'"
                )
                db.execSQL(
                    "ALTER TABLE `sms_messages` ADD COLUMN `subscriptionId` INTEGER NOT NULL DEFAULT -1"
                )
            }
        }

        /**
         * v12: Money & Bills, Trips & Parcels and Automation & Digest were removed, so their tables (bill paid /
         * unpaid marks, parcel delivered marks and inbox rules) go too. Messages and everything else are untouched.
         */
        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `bill_payment_states`")
                db.execSQL("DROP TABLE IF EXISTS `parcel_delivery_states`")
                db.execSQL("DROP TABLE IF EXISTS `automation_rules`")
            }
        }

        /** Every migration, oldest first. The app and the upgrade tests build the database with this same chain. */
        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
            MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12
        )

        @Volatile
        private var instance: TraiSmsDatabase? = null

        fun getInstance(context: Context, tinkKeyManager: TinkKeyManager): TraiSmsDatabase {
            instance?.let { return it }
            return synchronized(this) {
                instance?.let { return it }
                val appContext = context.applicationContext
                Room.databaseBuilder(
                    appContext,
                    TraiSmsDatabase::class.java,
                    DB_NAME
                )
                    .openHelperFactory(LazySqlCipherOpenHelperFactory(tinkKeyManager))
                    .addMigrations(*ALL_MIGRATIONS)
                    .build()
                    .also { instance = it }
            }
        }
    }
}

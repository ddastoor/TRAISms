package com.example

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.TinkAppSettingsSerializer
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.SmsNotificationHelper
import com.example.worker.OtpCleanupWorker
import com.example.worker.WorkScheduler
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * v1.0.104 removed Money & Bills, Automation & Digest and Trips & Parcels. A phone updating from v1.0.103 still has
 * their tables, settings, backups, scheduled jobs and notification channels; none of that may break the update.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RemovedFeaturesUpgradeRobolectricTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val app: TraiSmsApp get() = context as TraiSmsApp

    private val billBody = "Your HDFC Credit Card bill of Rs 12,450 is due on 20-Dec. Pay at hdfc.bank/pay"
    private val billTimestamp = 1_765_000_000_000L
    private val payloadJson = Json { encodeDefaults = true }

    /**
     * Every app instance runs the same clean-up on a background thread at start-up, and under Robolectric an earlier
     * test's instance can still be running it. On a slow machine it cancelled this test's stand-in jobs before the
     * test could, so wait until all of it has finished.
     */
    @Before
    fun waitForAppStartup() {
        runBlocking { withTimeout(60_000) { TraiSmsApp.awaitStartupHousekeeping() } }
    }

    @Test
    fun v11DatabaseWithBillsParcelsAndRulesUpgradesToV12KeepingMessagesAndReminders() {
        val name = "upgrade_v11_${System.nanoTime()}.db"
        createV11Database(name)

        val database = Room.databaseBuilder(context, TraiSmsDatabase::class.java, name)
            .addMigrations(*TraiSmsDatabase.ALL_MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            // Opening runs MIGRATION_11_12 and Room's check that the result is exactly the v12 schema.
            val sqlite = database.openHelper.writableDatabase
            assertEquals(12, sqlite.version)
            val tables = sqlite.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            listOf("bill_payment_states", "parcel_delivery_states", "automation_rules").forEach {
                assertFalse("$it should be dropped", it in tables)
            }
            assertTrue("sms_messages" in tables && "sms_reminders" in tables)

            runBlocking {
                val message = database.smsDao().getMessageById(7L)
                assertNotNull(message)
                assertEquals(billBody, message!!.body)
                assertEquals(SmsCategory.TRANSACTIONAL, message.category)
                val reminder = database.smsReminderDao().getByMessageId(7L)
                assertNotNull("a reminder set before the update survives it", reminder)
                assertEquals("Pay the card bill", reminder!!.noteText)
            }
        } finally {
            database.close()
            context.deleteDatabase(name)
        }
    }

    @Test
    fun settingsSavedByV103WithRemovedFeaturesStillLoad(): Unit = runBlocking {
        val tinkKeyManager = app.container.tinkKeyManager
        val saved = """
            {
                "appLockEnabled": true,
                "conversationNotes": {"VM_HDFCBK_S": "Card bill note"},
                "birthdayWishesEnabled": false,
                "moneyBillsLockEnabled": false,
                "deliveryDayCardEnabled": true,
                "travelDayCardEnabled": false,
                "confirmedUnusualDebitIds": [11, 12],
                "monthlyBudgets": {"FUEL": 2000.0, "FOOD": 9000.0},
                "budgetAlertsSent": {"2026-12|FUEL": 80},
                "dailyDigestEnabled": true,
                "dailyDigestHour": 21,
                "dailyDigestMinute": 30,
                "refundStatusOverrides": {"7": "CREDITED"},
                "excludedMoneyMessageIds": [7],
                "notABillRules": [{"senderKey": "VM_QNTAMC_S", "wording": "sip installment rs #", "senderLabel": "quant MF"}],
                "brandLockRulesMigratedV2": true
            }
        """.trimIndent().encodeToByteArray()
        val ciphertext = tinkKeyManager.getAead().encrypt(saved, "traisms_encrypted_datastore_v1".toByteArray(Charsets.UTF_8))

        val loaded = TinkAppSettingsSerializer(tinkKeyManager).readFrom(ByteArrayInputStream(ciphertext))
        assertTrue(loaded.appLockEnabled)
        assertEquals(mapOf("VM_HDFCBK_S" to "Card bill note"), loaded.conversationNotes)
        assertFalse(loaded.birthdayWishesEnabled)
        assertTrue(loaded.brandLockRulesMigratedV2)
    }

    @Test
    fun backupMadeByV103WithBillsParcelsRulesAndBudgetsRestores(): Unit = runBlocking {
        val repo = app.container.smsRepository
        val store = app.container.settingsStore
        repo.deleteAllMessagesInApp()
        store.updateSettings { AppSettings(initialSyncCompleted = true, onboardingDismissed = true) }
        val dao = app.container.database.smsDao()
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM_HDFCBK_S",
                rawAddress = "VM-HDFCBK-S",
                body = billBody,
                bodySha256 = BackupCryptoEngine.sha256Hex(billBody),
                timestampMillis = billTimestamp,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            )
        )
        store.updateSettings { it.copy(conversationNotes = mapOf("VM_HDFCBK_S" to "Card bill note")) }

        // A backup as v1.0.103 wrote it: today's sections plus the three removed features' data.
        val passphrase = "Upgrade#104"
        val current = File(context.cacheDir, "current_${System.nanoTime()}.trai")
        assertTrue(repo.exportEncryptedBackupToUri(Uri.fromFile(current), passphrase).isSuccess)
        val payload = BackupCryptoEngine.decryptPayload(current.readBytes(), passphrase)
        current.delete()
        val legacyJson = withRemovedFeatureSections(
            JSONObject(payloadJson.encodeToString(EncryptedBackupPayload.serializer(), payload))
        )
        val legacy = File(context.cacheDir, "v103_${System.nanoTime()}.trai")
        legacy.writeBytes(encryptLikeV103(legacyJson.toString(), passphrase))

        repo.deleteAllMessagesInApp()
        store.updateSettings { it.copy(conversationNotes = emptyMap()) }
        assertTrue(dao.getAllMessagesSnapshot().isEmpty())

        val summary = repo.restoreEncryptedBackupFromUri(Uri.fromFile(legacy), passphrase)
        legacy.delete()
        assertTrue("restore failed: ${summary.exceptionOrNull()}", summary.isSuccess)
        assertEquals(listOf(billBody), dao.getAllMessagesSnapshot().map { it.body })
        assertEquals(mapOf("VM_HDFCBK_S" to "Card bill note"), store.getSettingsSnapshot().conversationNotes)
    }

    @Test
    fun startupCleanupCancelsLeftoverJobsAndDeletesOldChannels() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        )
        val workManager = WorkManager.getInstance(context)
        // What v1.0.103 left scheduled. Its worker classes are gone, so stand-ins carry the same unique name and tags.
        workManager.enqueueUniquePeriodicWork(
            "traisms_daily_digest_work",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<OtpCleanupWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(1, TimeUnit.HOURS)
                .addTag("com.example.worker.DailyDigestWorker")
                .build()
        ).result.get()
        workManager.enqueue(
            OneTimeWorkRequestBuilder<OtpCleanupWorker>()
                .setInitialDelay(1, TimeUnit.DAYS)
                .addTag("com.example.worker.TravelDayCardWorker")
                .build()
        ).result.get()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val oldChannels = listOf("traisms_daily_digest_v1", "traisms_budgets_v1", "traisms_day_cards_v1")
        oldChannels.forEach {
            notifications.createNotificationChannel(NotificationChannel(it, it, NotificationManager.IMPORTANCE_LOW))
        }
        assertFalse(workManager.getWorkInfosForUniqueWork("traisms_daily_digest_work").get().single().state.isFinished)
        assertFalse(workManager.getWorkInfosByTag("com.example.worker.TravelDayCardWorker").get().single().state.isFinished)
        oldChannels.forEach { assertNotNull(notifications.getNotificationChannel(it)) }

        WorkScheduler.cancelRemovedFeatureWork(context)
        SmsNotificationHelper.deleteRemovedFeatureChannels(context)

        assertTrue(workManager.getWorkInfosForUniqueWork("traisms_daily_digest_work").get().single().state.isFinished)
        assertTrue(workManager.getWorkInfosByTag("com.example.worker.TravelDayCardWorker").get().single().state.isFinished)
        oldChannels.forEach { assertNull("$it should be deleted", notifications.getNotificationChannel(it)) }
    }

    /** The real v11 schema, from the schema file Room exported when v11 was built, with a row in every removed table. */
    private fun createV11Database(name: String) {
        val schemaFile = listOf(
            File("schemas/com.example.data.db.TraiSmsDatabase/11.json"),
            File("app/schemas/com.example.data.db.TraiSmsDatabase/11.json")
        ).first { it.exists() }
        val schema = JSONObject(schemaFile.readText()).getJSONObject("database")
        assertEquals(11, schema.getInt("version"))
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(11) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        val entities = schema.getJSONArray("entities")
                        for (i in 0 until entities.length()) {
                            val entity = entities.getJSONObject(i)
                            val table = entity.getString("tableName")
                            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                            val indices = entity.optJSONArray("indices") ?: JSONArray()
                            for (j in 0 until indices.length()) {
                                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                            }
                        }
                        val setup = schema.getJSONArray("setupQueries")
                        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val db = helper.writableDatabase
        db.execSQL(
            """
            INSERT INTO sms_messages (id, threadKey, rawAddress, body, bodySha256, timestampMillis, isIncoming, isRead,
                isArchived, category, confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes,
                isHiddenReaction, isTrashed)
            VALUES (7, 'VM_HDFCBK_S', 'VM-HDFCBK-S', ?, 'v11_sha', $billTimestamp, 1, 0, 0, 'TRANSACTIONAL', 1.0,
                'TRAI_HEADER', 'SMS', 'NONE', 0, 0, 0)
            """.trimIndent(),
            arrayOf(billBody)
        )
        db.execSQL(
            """
            INSERT INTO sms_reminders (messageId, threadKey, senderDisplay, messageSnippet, noteText, remindAtMillis,
                status, createdAtMillis, updatedAtMillis)
            VALUES (7, 'VM_HDFCBK_S', 'HDFC', 'Card bill due', 'Pay the card bill', 1900000000000, 'PENDING', 1, 1)
            """.trimIndent()
        )
        db.execSQL("INSERT INTO bill_payment_states VALUES (7, 'VM_HDFCBK_S', 'PAID', $billTimestamp, $billTimestamp)")
        db.execSQL("INSERT INTO parcel_delivery_states VALUES (8, 'AX_BLUDRT_S', 'DELIVERED', $billTimestamp, $billTimestamp)")
        db.execSQL(
            """
            INSERT INTO automation_rules (name, enabled, senderContains, bodyContains, categoryFilter, minAmountInr,
                actionType, targetCategory, reminderDelayHours, matchCount, createdAtMillis, updatedAtMillis)
            VALUES ('Trash promos', 1, 'OFFERS', '', 'PROMOTIONAL', NULL, 'MOVE_TO_TRASH', NULL, 4, 3, 1, 1)
            """.trimIndent()
        )
        helper.close()
    }

    private fun withRemovedFeatureSections(backup: JSONObject): JSONObject {
        val bill = JSONObject()
            .put("threadKey", "VM_HDFCBK_S")
            .put("messageTimestampMillis", billTimestamp)
            .put("messageBodyHash", BackupCryptoEngine.sha256Hex(billBody))
            .put("status", "PAID")
            .put("paidAtMillis", billTimestamp)
            .put("updatedAtMillis", billTimestamp)
        val parcel = JSONObject()
            .put("threadKey", "AX_BLUDRT_S")
            .put("messageTimestampMillis", billTimestamp)
            .put("messageBodyHash", "parcel_hash")
            .put("status", "DELIVERED")
            .put("updatedAtMillis", billTimestamp)
        val rule = JSONObject()
            .put("name", "Trash promos")
            .put("senderContains", "OFFERS")
            .put("actionType", "MOVE_TO_TRASH")
            .put("matchCount", 3)
        backup.put("billPaymentStates", JSONArray().put(bill))
        backup.put("parcelDeliveryStates", JSONArray().put(parcel))
        backup.put("automationRules", JSONArray().put(rule))
        val settings = backup.optJSONObject("settingsSnapshot") ?: JSONObject()
        settings.put("deliveryDayCardEnabled", true)
            .put("travelDayCardEnabled", false)
            .put("monthlyBudgets", JSONObject().put("FUEL", 2000.0))
            .put("dailyDigestEnabled", true)
            .put("dailyDigestHour", 21)
            .put("dailyDigestMinute", 30)
            .put("moneyBillsLockEnabled", true)
            .put("refundStatusOverrides", JSONObject().put("7", "CREDITED"))
            .put("refundStatusOverrideFingerprints", JSONObject().put("fp", "CREDITED"))
            .put("excludedMoneyMessageIds", JSONArray().put(7))
            .put("excludedMoneyMessageFingerprints", JSONArray().put("fp"))
            .put(
                "notABillRules",
                JSONArray().put(JSONObject().put("senderKey", "VM_QNTAMC_S").put("wording", "sip installment rs #"))
            )
        backup.put("settingsSnapshot", settings)
        return backup
    }

    /** Writes a .trai archive the way v1.0.103 did: "TRAI" + 1, salt, IV, then AES-256-GCM over the gzipped JSON. */
    private fun encryptLikeV103(json: String, passphrase: String): ByteArray {
        val header = byteArrayOf('T'.code.toByte(), 'R'.code.toByte(), 'A'.code.toByte(), 'I'.code.toByte(), 1)
        val gzipped = ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.toByteArray()
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(passphrase.toCharArray(), salt, 600_000, 256))
            .encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        return header + salt + iv + cipher.doFinal(gzipped)
    }
}

package com.example

import android.content.ClipboardManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.ParcelDeliveryStateEntity
import com.example.data.db.ParcelDeliveryStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.SmsRepository
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.travel.ParcelRadarStatus
import com.example.domain.travel.TripOrTicketKind
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.domain.travel.TripsParcelsStripSummary
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.travel.TripsAndParcelsScreen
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class TripsAndParcelsRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase
    private lateinit var repository: SmsRepository

    private val fixedNowMillis: Long = Calendar.getInstance().apply {
        clear()
        set(2025, Calendar.JUNE, 20, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val appContainer = (context as TraiSmsApp).container
        repository = SmsRepository(
            context = context,
            smsDao = db.smsDao(),
            senderRuleDao = db.senderRuleDao(),
            settingsStore = appContainer.settingsStore,
            regionDetector = appContainer.regionDetector,
            pipeline = appContainer.pipeline,
            contactCache = appContainer.contactCache,
            systemSmsHelper = appContainer.systemSmsHelper,
            notificationHelper = appContainer.notificationHelper,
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
        category: SmsCategory = SmsCategory.SERVICE,
        timestampMillis: Long = fixedNowMillis - 60_000L,
        rawAddress: String = threadKey,
        isIncoming: Boolean = true,
        isArchived: Boolean = false,
        isTrashed: Boolean = false
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        body = body,
        bodySha256 = "sha_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = true,
        isArchived = isArchived,
        isTrashed = isTrashed,
        category = category
    )

    @Test
    fun `01 parcel extraction captures AWB delivery OTP agent phone Scam-Shield URL and excludes promos and plain bank debits`() {
        val msgs = listOf(
            sms(
                id = 1L,
                threadKey = "AD_BLUDRT_S",
                body = "Your BlueDart shipment AWB 78945612301 is out for delivery today. Share delivery OTP 4829 with agent Ramesh on +919876543210. Track at https://bluedart.com/track/78945612301"
            ),
            sms(
                id = 2L,
                threadKey = "AD_SHADY_S",
                body = "URGENT: Your courier parcel AWB SHD998877 is held at customs! Click https://bit.ly/pay-customs-kyc immediately to avoid suspension."
            ),
            sms(
                id = 3L,
                threadKey = "AD_MYNTRA_P",
                body = "FLASH SALE! Free delivery on orders above Rs. 499. Track latest deals today!",
                category = SmsCategory.PROMOTIONAL
            ),
            sms(
                id = 4L,
                threadKey = "VM_HDFCBK_T",
                body = "A/c XX4812 debited INR 1,250.00 at AMAZON via UPI Ref 517283910.",
                category = SmsCategory.TRANSACTIONAL
            )
        )

        val snapshot = TripsAndParcelsEngine.analyze(msgs, emptyMap(), nowMillis = fixedNowMillis)
        assertEquals(2, snapshot.parcels.size)

        val blueDart = snapshot.parcels.first { it.messageId == 1L }
        assertEquals(ParcelRadarStatus.OUT_FOR_DELIVERY, blueDart.status)
        assertEquals("78945612301", blueDart.awbCode)
        assertEquals("4829", blueDart.deliveryOtp)
        assertEquals("+919876543210", blueDart.agentPhone)
        assertEquals("https://bluedart.com/track/78945612301", blueDart.trackingUrl)
        assertFalse("Trusted courier link should not trigger scam warning", blueDart.requiresScamConfirmation)

        val suspicious = snapshot.parcels.first { it.messageId == 2L }
        assertEquals("SHD998877", suspicious.awbCode)
        assertEquals("https://bit.ly/pay-customs-kyc", suspicious.trackingUrl)
        assertTrue("Shortened urgent customs link must require Scam-Shield confirmation", suspicious.requiresScamConfirmation)

        assertEquals(2, snapshot.stripSummary.activeParcelCount)
        assertEquals(1, snapshot.stripSummary.outForDeliveryCount)
    }

    @Test
    fun `02 parcel AWB deduplication merges shipped and out for delivery updates and matches likely delivered`() {
        val shipped = sms(
            id = 10L,
            threadKey = "AD_DELHIV_S",
            body = "Delhivery: Your shipment AWB DLHV98234109 has been dispatched and is in transit.",
            timestampMillis = fixedNowMillis - 2L * 86_400_000L
        )
        val outToday = sms(
            id = 11L,
            threadKey = "AD_DELHIV_S",
            body = "Delhivery: Package AWB DLHV98234109 is out for delivery today. Delivery OTP: 6512. Call 9811223344.",
            timestampMillis = fixedNowMillis - 6L * 3_600_000L
        )
        val delivered = sms(
            id = 12L,
            threadKey = "AD_DELHIV_S",
            body = "Delhivery: Your package AWB DLHV98234109 has been delivered successfully.",
            timestampMillis = fixedNowMillis - 1L * 3_600_000L
        )

        val snapBeforeDelivered = TripsAndParcelsEngine.analyze(listOf(shipped, outToday), emptyMap(), nowMillis = fixedNowMillis)
        assertEquals("Same AWB should consolidate into 1 parcel card", 1, snapBeforeDelivered.parcels.size)
        assertEquals(11L, snapBeforeDelivered.parcels.first().messageId)
        assertEquals(ParcelRadarStatus.OUT_FOR_DELIVERY, snapBeforeDelivered.parcels.first().status)
        assertEquals("6512", snapBeforeDelivered.parcels.first().deliveryOtp)

        val snapWithDelivered = TripsAndParcelsEngine.analyze(listOf(shipped, outToday, delivered), emptyMap(), nowMillis = fixedNowMillis)
        assertEquals(1, snapWithDelivered.parcels.size)
        assertEquals(ParcelRadarStatus.LIKELY_DELIVERED, snapWithDelivered.parcels.first().status)
        assertEquals(12L, snapWithDelivered.parcels.first().matchedDeliveredMessageId)

        // Manual override: Keep Active
        val keptActive = TripsAndParcelsEngine.analyze(
            messages = listOf(shipped, outToday, delivered),
            deliveryStates = mapOf(
                11L to ParcelDeliveryStateEntity(11L, "AD_DELHIV_S", ParcelDeliveryStatus.ACTIVE)
            ),
            nowMillis = fixedNowMillis
        )
        assertEquals(ParcelRadarStatus.OUT_FOR_DELIVERY, keptActive.parcels.first().status)

        // Manual override: Confirm Delivered
        val confirmedDelivered = TripsAndParcelsEngine.analyze(
            messages = listOf(shipped, outToday, delivered),
            deliveryStates = mapOf(
                11L to ParcelDeliveryStateEntity(11L, "AD_DELHIV_S", ParcelDeliveryStatus.DELIVERED, deliveredAtMillis = fixedNowMillis)
            ),
            nowMillis = fixedNowMillis
        )
        assertEquals(ParcelRadarStatus.DELIVERED, confirmedDelivered.parcels.first().status)
        assertEquals(0, confirmedDelivered.stripSummary.activeParcelCount)
    }

    @Test
    fun `03 trips and tickets parser detects flights IRCTC trains hotels movies appointments and geo URI`() {
        val msgs = listOf(
            sms(
                id = 21L,
                threadKey = "AD_INDIGO_S",
                body = "IndiGo Flight 6E 2145 from BLR to DEL on 28 Jun 2025 at 07:15 AM confirmed. PNR: AB12CD. Gate 14.",
                timestampMillis = fixedNowMillis - 2L * 86_400_000L
            ),
            sms(
                id = 22L,
                threadKey = "AD_IRCTC_S",
                body = "IRCTC Train 12951 Rajdhani Express on 02 Jul 2025 at 16:30. PNR: 4521897630 Coach B2 Berth 24 Confirmed.",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L
            ),
            sms(
                id = 23L,
                threadKey = "AD_TAJHTL_S",
                body = "Taj West End Hotel booking confirmed! Check-in on 25 Jun 2025 at 2:00 PM. Booking ID: TAJ88412.",
                timestampMillis = fixedNowMillis - 3L * 86_400_000L
            ),
            sms(
                id = 24L,
                threadKey = "AD_BMSHOW_S",
                body = "BookMyShow: Movie ticket confirmed for Dune at PVR Orion Mall on 10 May 2025 at 7:00 PM. Booking ID: BMS77321.",
                timestampMillis = fixedNowMillis - 45L * 86_400_000L
            ),
            sms(
                id = 25L,
                threadKey = "AD_APOLLO_S",
                body = "Apollo Clinic: Your doctor appointment with Dr. Mehta is scheduled on 24 Jun 2025 at 10:30 AM.",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L
            )
        )

        val snapshot = TripsAndParcelsEngine.analyze(msgs, emptyMap(), nowMillis = fixedNowMillis)
        assertEquals(5, snapshot.tripsAndTickets.size)

        val byId = snapshot.tripsAndTickets.associateBy { it.messageId }
        assertEquals(TripOrTicketKind.FLIGHT, byId[21L]?.kind)
        assertEquals("AB12CD", byId[21L]?.pnrOrCode)
        assertTrue(byId[21L]!!.isUpcoming)

        assertEquals(TripOrTicketKind.TRAIN, byId[22L]?.kind)
        assertEquals("4521897630", byId[22L]?.pnrOrCode)
        assertTrue(byId[22L]!!.isUpcoming)

        assertEquals(TripOrTicketKind.HOTEL, byId[23L]?.kind)
        assertEquals("TAJ88412", byId[23L]?.pnrOrCode)
        assertTrue(byId[23L]!!.isUpcoming)

        assertEquals(TripOrTicketKind.EVENT_TICKET, byId[24L]?.kind)
        assertFalse("Past movie booking should not be marked upcoming", byId[24L]!!.isUpcoming)

        assertEquals(TripOrTicketKind.APPOINTMENT, byId[25L]?.kind)
        assertTrue(byId[25L]!!.isUpcoming)

        // Upcoming trips must sort before past trips
        assertTrue(snapshot.tripsAndTickets.first().isUpcoming)
        assertFalse(snapshot.tripsAndTickets.last().isUpcoming)
        assertEquals(4, snapshot.stripSummary.upcomingTripCount)

        // Maps geo URI helper
        val geo = TripsAndParcelsEngine.buildGeoMapsUri("BLR -> DEL")
        assertEquals("geo:0,0?q=DEL", geo)
    }

    @Test
    fun `04 archived parcels stay visible trashed excluded and Empty Trash cleans parcel states`(): Unit = runBlocking {
        val archivedParcel = sms(
            id = 31L,
            threadKey = "AD_EKART_S",
            body = "Ekart parcel AWB EKRT11223344 is out for delivery today. Delivery OTP 9087.",
            isArchived = true,
            isTrashed = false
        )
        val trashedParcel = sms(
            id = 32L,
            threadKey = "AD_DTDC_S",
            body = "DTDC shipment AWB DTDC55667788 is in transit.",
            isArchived = false,
            isTrashed = true
        )
        db.smsDao().insertMessages(listOf(archivedParcel, trashedParcel))
        repository.setParcelDeliveryStatus(31L, "AD_EKART_S", ParcelDeliveryStatus.DELIVERED, fixedNowMillis)
        repository.setParcelDeliveryStatus(32L, "AD_DTDC_S", ParcelDeliveryStatus.DELIVERED, fixedNowMillis)

        val snap = TripsAndParcelsEngine.analyze(
            messages = listOf(archivedParcel, trashedParcel),
            deliveryStates = db.parcelDeliveryStateDao().getAllStates().associateBy { it.messageId },
            nowMillis = fixedNowMillis
        )
        assertEquals(1, snap.parcels.size)
        assertEquals(31L, snap.parcels.first().messageId)

        // Empty Trash permanently deletes trashed message and cleans up its parcel_delivery_states row
        val deleted = repository.emptyTrash()
        assertEquals(1, deleted)
        assertNull(db.parcelDeliveryStateDao().getByMessageId(32L))
        assertNotNull(db.parcelDeliveryStateDao().getByMessageId(31L))
    }

    @Test
    fun `05 encrypted trai backup preserves parcel delivery states across restore`(): Unit = runBlocking {
        val parcelMsg = sms(
            id = 41L,
            threadKey = "AD_BLUDRT_S",
            body = "BlueDart shipment AWB BD99887766 is out for delivery today. Delivery OTP 1357.",
            timestampMillis = fixedNowMillis - 120_000L
        )
        db.smsDao().insertMessages(listOf(parcelMsg))
        repository.setParcelDeliveryStatus(41L, "AD_BLUDRT_S", ParcelDeliveryStatus.DELIVERED, fixedNowMillis)

        val backupFile = File(context.cacheDir, "trips_parcels_backup_test.trai")
        if (backupFile.exists()) backupFile.delete()
        try {
            val exportRes = repository.exportEncryptedBackupToUri(Uri.fromFile(backupFile), "StrongPass!2025")
            assertTrue("Backup export should succeed", exportRes.isSuccess)

            // Wipe local DB cleanly
            repository.deleteAllMessagesInApp()
            assertTrue(db.parcelDeliveryStateDao().getAllStates().isEmpty())

            // Restore from encrypted .trai backup
            val restoreRes = repository.restoreEncryptedBackupFromUri(Uri.fromFile(backupFile), "StrongPass!2025")
            assertTrue("Backup restore should succeed", restoreRes.isSuccess)

            val restoredStates = db.parcelDeliveryStateDao().getAllStates()
            assertEquals(1, restoredStates.size)
            assertEquals(ParcelDeliveryStatus.DELIVERED, restoredStates.first().status)
            assertEquals(fixedNowMillis, restoredStates.first().deliveredAtMillis)
        } finally {
            backupFile.delete()
        }
    }

    @Test
    fun `06 Room MIGRATION_7_8 upgrades populated v7 database to v8 preserving bills reminders and messages`(): Unit = runBlocking {
        val dbFile = File(context.cacheDir, "migration_v7_to_v8_test.db")
        if (dbFile.exists()) dbFile.delete()
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
                sqlite.version = 7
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
                sqlite.execSQL(
                    """
                    INSERT INTO sms_messages (id, threadKey, rawAddress, body, bodySha256, timestampMillis, isIncoming, isRead, isArchived, category, confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes, isHiddenReaction, isTrashed)
                    VALUES (88, 'AD_BLUDRT_S', 'AD_BLUDRT_S', 'BlueDart AWB 11223344 out for delivery', 'sha88', 1750000000000, 1, 1, 0, 'SERVICE', 1.0, 'RULE', 'SMS', 'NONE', 0, 0, 0)
                    """.trimIndent()
                )
                sqlite.execSQL(
                    """
                    INSERT INTO bill_payment_states (messageId, threadKey, status, paidAtMillis, updatedAtMillis)
                    VALUES (88, 'AD_BLUDRT_S', 'PAID', 1750000000000, 1750000000000)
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
                assertNotNull(migrated.smsDao().getMessageById(88L))
                assertNotNull(migrated.billPaymentStateDao().getByMessageId(88L))
                migrated.parcelDeliveryStateDao().upsert(
                    ParcelDeliveryStateEntity(
                        messageId = 88L,
                        threadKey = "AD_BLUDRT_S",
                        status = ParcelDeliveryStatus.DELIVERED,
                        deliveredAtMillis = fixedNowMillis
                    )
                )
                assertEquals(
                    ParcelDeliveryStatus.DELIVERED,
                    migrated.parcelDeliveryStateDao().getByMessageId(88L)?.status
                )
            } finally {
                migrated.close()
            }
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `07 TripsAndParcelsScreen UI copies OTP AWB switches to Trips tab confirms delivered and opens Remind dialog`() {
        val msgs = listOf(
            sms(
                id = 51L,
                threadKey = "AD_BLUDRT_S",
                body = "BlueDart AWB 78945612301 out for delivery today. Delivery OTP: 4829. Call 9876543210. Track https://bluedart.com/t/1",
                timestampMillis = fixedNowMillis - 7_200_000L
            ),
            sms(
                id = 52L,
                threadKey = "AD_DELHIV_S",
                body = "Delhivery AWB DLH554433 is out for delivery today.",
                timestampMillis = fixedNowMillis - 10_800_000L
            ),
            sms(
                id = 53L,
                threadKey = "AD_DELHIV_S",
                body = "Delhivery AWB DLH554433 has been delivered successfully.",
                timestampMillis = fixedNowMillis - 1_800_000L
            ),
            sms(
                id = 54L,
                threadKey = "AD_INDIGO_S",
                body = "IndiGo Flight 6E 2145 from BLR to DEL on 28 Jun 2025 at 07:15 AM confirmed. PNR: AB12CD.",
                timestampMillis = fixedNowMillis - 86_400_000L
            )
        )
        val snap = TripsAndParcelsEngine.analyze(msgs, emptyMap(), nowMillis = fixedNowMillis)
        var confirmedDeliveredId: Long? = null
        var openedSmsId: Long? = null

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                TripsAndParcelsScreen(
                    snapshot = snap,
                    onBack = {},
                    onOpenThreadMessage = { _, id -> openedSmsId = id },
                    onMarkParcelDelivered = { id, _ -> confirmedDeliveredId = id },
                    onMarkParcelActive = { _, _ -> },
                    onClearParcelOverride = {}
                )
            }
        }

        composeRule.onNodeWithTag("parcel_card_51").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_copy_otp_51").performClick()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("4829", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        composeRule.onNodeWithTag("parcel_copy_awb_51").performClick()
        assertEquals("78945612301", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // Confirm Likely Delivered card
        composeRule.onNodeWithTag("parcel_confirm_delivered_52").performClick()
        assertEquals(52L, confirmedDeliveredId)

        // Open Remind dialog from parcel card
        composeRule.onNodeWithTag("parcel_remind_51").performClick()
        composeRule.onNodeWithTag("sms_reminder_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("remind_cancel_button").performClick()

        // Switch to Trips & Tickets tab
        composeRule.onNodeWithTag("trips_tab_trips").performClick()
        composeRule.onNodeWithTag("trip_card_54").assertIsDisplayed()
        composeRule.onNodeWithTag("trip_copy_code_54").performClick()
        assertEquals("AB12CD", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        composeRule.onNodeWithTag("trip_open_sms_54").performClick()
        assertEquals(54L, openedSmsId)
    }

    @Test
    fun `08 MessagesScreen renders svc_trips_parcels_strip on Svc tab and menu_trips_and_parcels in overflow`() {
        var openedCount = 0
        val helper = SystemSmsHelper(context)

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.SERVICE,
                    threads = emptyList(),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 3,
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
                    onOpenTripsAndParcels = { openedCount++ },
                    svcHubStrip = TripsParcelsStripSummary(
                        activeParcelCount = 2,
                        outForDeliveryCount = 1,
                        upcomingTripCount = 3
                    )
                )
            }
        }

        composeRule.onNodeWithTag("svc_trips_parcels_strip").assertIsDisplayed()
        composeRule.onNodeWithText("Trips & Parcels • 2 active parcels", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("svc_trips_parcels_strip").performClick()
        assertEquals(1, openedCount)

        composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
        composeRule.onNodeWithTag("menu_trips_and_parcels").assertIsDisplayed()
        composeRule.onNodeWithTag("menu_trips_and_parcels").performClick()
        assertEquals(2, openedCount)
    }
}

package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.crypto.AppSettings
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.DayCardNotifier
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.formatStorageSize
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import com.example.worker.TravelDayCardWorker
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar

/** Batch B: dual-SIM defaults, delivery/travel day cards and storage cleanup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class DualSimDayCardsStorageRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(app as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setMinimumLoggingLevel(Log.DEBUG).setExecutor(SynchronousExecutor()).build()
        )
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings { AppSettings(initialSyncCompleted = true, onboardingDismissed = true) }
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    @Test
    fun incomingSmsRemembersItsSimAndTheChatRepliesFromIt(): Unit = runBlocking {
        app.container.smsRepository.handleIncomingSms(
            rawAddress = "+919811001100",
            body = "Are you coming tonight?",
            timestampMillis = 1_740_002_000_000L,
            subscriptionId = 2
        )
        val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919811001100")
        val stored = app.container.database.smsDao().getLatestMessageForThread(threadKey)
        assertNotNull(stored)
        assertEquals(2, stored!!.subscriptionId)

        var selected = 1
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = threadKey,
                    messages = listOf(stored),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    activeSimSlots = listOf(
                        SimSlotInfo(subscriptionId = 1, simSlotIndex = 0, displayName = "Jio", carrierName = "Jio"),
                        SimSlotInfo(subscriptionId = 2, simSlotIndex = 1, displayName = "Airtel", carrierName = "Airtel")
                    ),
                    selectedSubscriptionId = selected,
                    onSelectSubscriptionId = { selected = it }
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(2, selected)
    }

    @Test
    fun outForDeliveryPostsACardAndDeliveredRemovesIt() {
        val outForDelivery = sms(
            id = 501L,
            threadKey = "VM-BLUDRT-S",
            body = "Your BlueDart shipment AWB 9988776655 is out for delivery today. Delivery OTP: 4455. Agent 9876543210."
        )
        DayCardNotifier.onIncomingMessage(context, outForDelivery, AppSettings())
        val manager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        val cardId = DayCardNotifier.deliveryNotificationId("VM-BLUDRT-S")
        val card = manager.getNotification(cardId)
        assertNotNull(card)
        val text = card!!.extras.getCharSequence("android.bigText").toString()
        assertTrue(text, text.contains("Delivery OTP: 4455"))
        assertTrue(text, text.contains("9988776655"))
        assertEquals("Call agent", card.actions.first().title.toString())

        val delivered = sms(id = 502L, threadKey = "VM-BLUDRT-S", body = "Your BlueDart shipment AWB 9988776655 has been delivered.")
        DayCardNotifier.onIncomingMessage(context, delivered, AppSettings())
        assertNull(manager.getNotification(cardId))

        // Off in Settings -> nothing posted.
        DayCardNotifier.onIncomingMessage(context, outForDelivery, AppSettings(deliveryDayCardEnabled = false))
        assertNull(manager.getNotification(cardId))
    }

    @Test
    fun travelCardIsScheduledForTheMorningOfTheTrip() {
        val departure = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 25, 16, 40, 0); set(Calendar.MILLISECOND, 0) }
        val booked = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 20, 10, 0, 0) }.timeInMillis
        val showAt = Calendar.getInstance().apply { timeInMillis = DayCardNotifier.travelCardShowAtMillis(departure.timeInMillis, booked) }
        assertEquals(25, showAt.get(Calendar.DAY_OF_MONTH))
        assertEquals(6, showAt.get(Calendar.HOUR_OF_DAY))
        // Early departure: 3 hours before wins over 6 AM.
        val early = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 25, 7, 30, 0); set(Calendar.MILLISECOND, 0) }
        assertEquals(early.timeInMillis - 3 * 3_600_000L, DayCardNotifier.travelCardShowAtMillis(early.timeInMillis, booked))

        val ticket = sms(
            id = 601L,
            threadKey = "VM-IRCTCI",
            body = "IRCTC Train 12951 PNR: 2456789012 from Mumbai to Delhi departing 25 Dec 2099 at 16:40"
        )
        DayCardNotifier.onIncomingMessage(context, ticket, AppSettings())
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(TravelDayCardWorker.uniqueWorkName(601L)).get()
        assertTrue(infos.any { it.state == WorkInfo.State.ENQUEUED })
    }

    @Test
    fun storageCleanupFindsOldPromosOtpsAndHeavyChats(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        val day = 24L * 60L * 60L * 1000L
        val now = System.currentTimeMillis()
        dao.insertMessage(sms(0L, "AD-OFFERS-P", "Big sale!", SmsCategory.PROMOTIONAL, now - 40 * day))
        dao.insertMessage(sms(0L, "AD-OFFERS-P", "Bigger sale!", SmsCategory.PROMOTIONAL, now - 35 * day))
        dao.insertMessage(sms(0L, "AD-OFFERS-P", "New sale", SmsCategory.PROMOTIONAL, now - 2 * day))
        dao.insertMessage(sms(0L, "VM-HDFCBK-T", "123456 is your OTP", SmsCategory.OTP, now - 9 * day))
        val photoMsg = dao.insertMessage(sms(0L, "NUM_9811001100", "Photos", SmsCategory.PERSONAL, now - day))
        dao.insertAttachments(
            listOf(MmsAttachmentEntity(messageId = photoMsg, contentType = "image/jpeg", fileName = "a.jpg", sizeBytes = 3_000_000L))
        )

        val summary = app.container.smsRepository.buildStorageCleanupSummary(now)
        assertEquals(2, summary.oldPromotionalCount)
        assertEquals(1, summary.oldOtpCount)
        assertEquals("NUM_9811001100", summary.heavyConversations.first().threadKey)
        assertEquals("2.9 MB", formatStorageSize(summary.heavyConversations.first().attachmentBytes))

        assertEquals(2, app.container.smsRepository.trashOldPromotions(now))
        assertEquals(1, app.container.smsRepository.trashOldOtps(now))
        val after = app.container.smsRepository.buildStorageCleanupSummary(now)
        assertEquals(0, after.oldPromotionalCount)
        assertEquals(0, after.oldOtpCount)
    }

    private fun sms(
        id: Long,
        threadKey: String,
        body: String,
        category: SmsCategory = SmsCategory.SERVICE,
        timestampMillis: Long = System.currentTimeMillis()
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = threadKey.removePrefix("NUM_"),
        contactName = null,
        body = body,
        bodySha256 = "b_${body.hashCode()}_$timestampMillis",
        timestampMillis = timestampMillis,
        isIncoming = true,
        isRead = true,
        category = category
    )
}

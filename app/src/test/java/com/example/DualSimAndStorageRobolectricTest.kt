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
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.crypto.AppSettings
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.formatStorageSize
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Batch B: dual-SIM defaults and storage cleanup. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class DualSimAndStorageRobolectricTest {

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

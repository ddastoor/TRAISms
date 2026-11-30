package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.data.db.ScheduledSmsEntity
import com.example.data.db.ScheduledSmsStatus
import com.example.data.db.SmsCategory
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.SimSubscriptionHelper
import com.example.data.sms.SmsNotificationActionReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.worker.ScheduledSmsWorker
import kotlinx.coroutines.flow.first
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class InlineReplyAndDualSimScheduledRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationHelper: SmsNotificationHelper

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            Shadows.shadowOf(app as Application).grantPermissions(
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.READ_SMS
            )
            notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager.cancelAll()
            notificationHelper = SmsNotificationHelper(context)
            app.container.database.smsDao().deleteAllMessages()
            app.container.database.scheduledSmsDao().deleteAllScheduledMessages()
            SimSubscriptionHelper.testSimSlotsOverride = null
        }
    }

    @After
    fun tearDown() {
        SimSubscriptionHelper.testSimSlotsOverride = null
    }

    @Test
    fun `inline reply action is attached only to eligible personal numeric notifications and handles reply safely`() {
        notificationHelper.postIncomingSmsNotification(
            messageId = 101L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            senderTitle = "Alice",
            body = "Are we still on for lunch?",
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            redactPreviewForAppLock = false
        )
        notificationHelper.postIncomingSmsNotification(
            messageId = 102L,
            threadKey = "VM-HDFCBK-T",
            rawAddress = "VM-HDFCBK-T",
            senderTitle = "HDFC Bank",
            body = "Debited Rs. 100",
            category = SmsCategory.TRANSACTIONAL,
            extractedOtp = null,
            redactPreviewForAppLock = false
        )

        val shadowNm = Shadows.shadowOf(notificationManager)
        val personalNotif = shadowNm.getNotification(SmsNotificationHelper.notificationIdForMessage(101L))
        val txnNotif = shadowNm.getNotification(SmsNotificationHelper.notificationIdForMessage(102L))
        assertNotNull(personalNotif)
        assertNotNull(txnNotif)

        val personalTitles = personalNotif.actions.map { it.title.toString() }
        assertTrue(personalTitles.contains("Reply"))
        val replyAction = personalNotif.actions.first { it.title.toString() == "Reply" }
        assertFalse(replyAction.remoteInputs.isNullOrEmpty())
        assertEquals(SmsNotificationHelper.KEY_TEXT_REPLY, replyAction.remoteInputs[0].resultKey)

        val txnTitles = txnNotif.actions.map { it.title.toString() }
        assertEquals(listOf("Archive", "Assign Category", "Delete"), txnTitles)

        // Blank inline reply should not cancel notification or send
        val blankReplyIntent = Intent(SmsNotificationHelper.ACTION_INLINE_REPLY).apply {
            putExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, SmsNotificationHelper.notificationIdForMessage(101L))
            putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, "NUM_9876543210")
            putExtra(SmsNotificationHelper.EXTRA_RAW_ADDRESS, "+919876543210")
            putExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, 101L)
        }
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(SmsNotificationHelper.KEY_TEXT_REPLY).build()),
            blankReplyIntent,
            Bundle().apply { putCharSequence(SmsNotificationHelper.KEY_TEXT_REPLY, "   ") }
        )
        val receiver = SmsNotificationActionReceiver()
        receiver.onReceive(context, blankReplyIntent)
        assertNotNull(shadowNm.getNotification(SmsNotificationHelper.notificationIdForMessage(101L)))

        // Valid reply sent through PendingIntent fillIn dispatches and cancels ONLY that pane
        val fillInIntent = Intent()
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(SmsNotificationHelper.KEY_TEXT_REPLY).build()),
            fillInIntent,
            Bundle().apply { putCharSequence(SmsNotificationHelper.KEY_TEXT_REPLY, "Yes, see you at 1!") }
        )
        replyAction.actionIntent.send(context, 0, fillInIntent)

        var replyPersisted = false
        for (attempt in 0 until 60) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val msgs = runBlocking {
                app.container.database.smsDao().getMessagesInThreadSnapshot("NUM_9876543210")
            }
            if (msgs.any { !it.isIncoming && it.body == "Yes, see you at 1!" } &&
                shadowNm.getNotification(SmsNotificationHelper.notificationIdForMessage(101L)) == null
            ) {
                replyPersisted = true
                break
            }
            Thread.sleep(50L)
        }
        assertTrue("Expected RemoteInput PendingIntent fillIn reply to persist and dismiss pane 101", replyPersisted)
        assertNull(shadowNm.getNotification(SmsNotificationHelper.notificationIdForMessage(101L)))
        assertNotNull(shadowNm.getNotification(SmsNotificationHelper.notificationIdForMessage(102L)))
    }

    @Test
    fun `dual sim pill toggles subscription and scheduled sms worker sends due pending messages`() = runBlocking {
        val slots = listOf(
            SimSlotInfo(subscriptionId = 11, simSlotIndex = 0, displayName = "Jio", carrierName = "Jio 4G"),
            SimSlotInfo(subscriptionId = 22, simSlotIndex = 1, displayName = "Airtel", carrierName = "Airtel")
        )
        var selectedSub by mutableIntStateOf(11)

        composeTestRule.setContent {
            TraiSmsTheme {
                ComposeSmsScreen(
                    initialRecipient = "+919876543210",
                    initialBody = "",
                    contactCache = app.container.contactCache,
                    onBack = {},
                    onSendSms = { _, _, cb -> cb(Result.success("NUM_9876543210")) },
                    activeSimSlots = slots,
                    selectedSubscriptionId = selectedSub,
                    onSelectSubscriptionId = { selectedSub = it },
                    onScheduleSms = { _, _, _, cb -> cb(Result.success(Unit)) }
                )
            }
        }

        composeTestRule.onNodeWithTag("sim_selector_pill").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sim_selector_pill").performClick()
        composeTestRule.waitForIdle()
        assertEquals(22, selectedSub)

        composeTestRule.onNodeWithTag("compose_body_input").performTextInput("Scheduled check")
        composeTestRule.onNodeWithTag("schedule_sms_button").performClick()
        composeTestRule.onNodeWithTag("schedule_sms_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("schedule_preset_15m").performClick()
        composeTestRule.onNodeWithTag("schedule_confirm_button").performClick()

        val dao = app.container.database.scheduledSmsDao()
        val dueId = dao.insert(
            ScheduledSmsEntity(
                threadKey = "NUM_9876543210",
                recipientsJson = "[\"+919876543210\"]",
                body = "Due scheduled ping",
                subscriptionId = 22,
                scheduledAtMillis = System.currentTimeMillis() - 1000L,
                status = ScheduledSmsStatus.PENDING
            )
        )

        val wm = runCatching { WorkManager.getInstance(context) }.getOrNull()
            ?: run {
                WorkManager.initialize(context, Configuration.Builder().build())
                WorkManager.getInstance(context)
            }
        val futureId = dao.insert(
            ScheduledSmsEntity(
                threadKey = "NUM_9876543210",
                recipientsJson = "[\"+919876543210\"]",
                body = "Future scheduled ping",
                subscriptionId = 22,
                scheduledAtMillis = System.currentTimeMillis() + 120_000L,
                status = ScheduledSmsStatus.PENDING
            )
        )
        wm.cancelUniqueWork(ScheduledSmsWorker.UNIQUE_WORK_NAME).result.get()
        app.container.smsRepository.syncPendingScheduledSmsWork()
        val workInfos = wm.getWorkInfosForUniqueWork(ScheduledSmsWorker.UNIQUE_WORK_NAME).get()
        assertTrue(workInfos.any { !it.state.isFinished })

        val sentCount = ScheduledSmsWorker.dispatchDueMessages(app)
        assertEquals(1, sentCount)

        val remainingPending = dao.getAllPending()
        assertTrue(remainingPending.none { it.id == dueId })
        assertTrue(remainingPending.any { it.id == futureId })
        val sentMessages = app.container.database.smsDao().getMessagesInThreadSnapshot("NUM_9876543210")
        assertTrue(sentMessages.any { it.body == "Due scheduled ping" })
    }
}

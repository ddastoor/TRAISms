package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupSettingsSnapshot
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.ReminderDestination
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.sms.SystemSmsHelper
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.ui.common.SmsReminderDialog
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.reminders.RemindersScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.travel.TripsAndParcelsScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Comprehensive regression suite for the "Default Calendar App instead of In-App Reminder" feature:
 * 1. Persisted `ReminderDestination` preference & `.trai` encrypted backup round-trip.
 * 2. Settings UI mirror for default reminder destination.
 * 3. `SmsReminderDialog` top mode switcher (In-App vs Calendar), Clock alarm hiding, remembered preference,
 *    prefilled contextual notes, edit-mode "Move to Calendar" deduplication, and fail-safe error handling.
 * 4. Money & Bills (Bills), Trips & Parcels, and Reminders Center card one-tap Calendar handoff.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class CalendarReminderDestinationRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(context as Application).clearNextStartedActivities()
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(
                    onboardingDismissed = true,
                    appLockEnabled = false,
                    reminderDestination = ReminderDestination.IN_APP
                )
            }
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @Test
    fun `01 reminderDestination defaults to IN_APP and round-trips through encrypted backup`() {
        assertEquals(ReminderDestination.IN_APP, AppSettings().reminderDestination)
        assertEquals(ReminderDestination.IN_APP, BackupSettingsSnapshot().reminderDestination)

        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(reminderDestination = ReminderDestination.CALENDAR)
            }
            assertEquals(
                ReminderDestination.CALENDAR,
                app.container.settingsStore.getSettingsSnapshot().reminderDestination
            )

            val backupFile = File(context.cacheDir, "reminder_destination_backup.trai")
            backupFile.delete()
            val backupUri = Uri.fromFile(backupFile)
            val exportRes = app.container.smsRepository.exportEncryptedBackupToUri(
                targetUri = backupUri,
                passphrase = "Calendar-Passphrase-2026!"
            )
            assertTrue("Backup export must succeed", exportRes.isSuccess)

            app.container.settingsStore.updateSettings {
                it.copy(reminderDestination = ReminderDestination.IN_APP)
            }
            val restoreRes = app.container.smsRepository.restoreEncryptedBackupFromUri(
                sourceUri = backupUri,
                passphrase = "Calendar-Passphrase-2026!"
            )
            assertTrue("Backup restore must succeed", restoreRes.isSuccess)
            assertEquals(
                ReminderDestination.CALENDAR,
                app.container.settingsStore.getSettingsSnapshot().reminderDestination
            )
            backupFile.delete()
        }

        // Legacy payload default remains IN_APP
        val payload = EncryptedBackupPayload(
            formatVersion = 1,
            createdAtMillis = 1_700_000_000_000L,
            messages = emptyList(),
            senderRules = emptyList(),
            settingsSnapshot = BackupSettingsSnapshot()
        )
        val encrypted = BackupCryptoEngine.encryptPayload(payload, "Calendar-Passphrase-2026!")
        val decrypted = BackupCryptoEngine.decryptPayload(encrypted, "Calendar-Passphrase-2026!")
        assertEquals(ReminderDestination.IN_APP, decrypted.settingsSnapshot?.reminderDestination)
    }

    @Test
    fun `02 SettingsScreen exposes Default Reminder Destination card and invokes update callback`() {
        val systemSmsHelper = SystemSmsHelper(context)
        val updated = AtomicReference<ReminderDestination?>(null)

        composeRule.setContent {
            TraiSmsTheme {
                SettingsScreen(
                    settings = AppSettings(reminderDestination = ReminderDestination.IN_APP),
                    isDefaultSmsApp = true,
                    detectedRegionLabel = "India",
                    totalMessageCount = 5,
                    systemSmsHelper = systemSmsHelper,
                    onRefreshRoleStatus = {},
                    onUpdatePromoAutoDelete = {},
                    onUpdateLeftSwipeAction = {},
                    onUpdateUnarchiveOnNewSms = {},
                    onUpdateRegionOverride = {},
                    onUpdateBackupSchedule = { _, _ -> },
                    onNavigateToBackupTab = {},
                    onToggleAppLock = {},
                    onUpdateReminderDestination = { updated.set(it) },
                    onRerunCategorization = { it(0) },
                    onDeleteAllMessagesInApp = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_reminder_dest_in_app")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_reminder_dest_calendar")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        assertEquals(ReminderDestination.CALENDAR, updated.get())
    }

    @Test
    fun `03 SmsReminderDialog switches between In-App and Calendar modes cleanly and launches calendar intent`() {
        val inAppConfirmed = AtomicBoolean(false)
        val rememberedDest = AtomicReference<ReminderDestination?>(null)
        val dismissed = AtomicBoolean(false)

        composeRule.setContent {
            TraiSmsTheme {
                SmsReminderDialog(
                    senderDisplay = "HDFC Bank",
                    messagePreview = "Credit Card bill of Rs 4,200 due on 15 Jun.",
                    defaultNote = "Pay HDFC Bank bill (₹4,200)",
                    initialDestination = ReminderDestination.IN_APP,
                    onDestinationChanged = { rememberedDest.set(it) },
                    onDismiss = { dismissed.set(true) },
                    onConfirm = { _, _, _ -> inAppConfirmed.set(true) }
                )
            }
        }

        // Starts in In-App mode: Clock alarm switch visible, confirm button says "Set reminder"
        composeRule.onNodeWithTag("remind_destination_in_app").assertIsSelected()
        composeRule.onNodeWithTag("remind_clock_alarm_switch").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("remind_confirm_button").assertTextEquals("Set reminder")

        // Switch to Calendar mode: Clock alarm switch hidden, Calendar hint shown, confirm button says "Add to Calendar"
        composeRule.onNodeWithTag("remind_destination_calendar").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("remind_destination_calendar").assertIsSelected()
        assertTrue(
            "Clock alarm switch must be hidden in Calendar mode",
            composeRule.onAllNodesWithTag("remind_clock_alarm_switch").fetchSemanticsNodes().isEmpty()
        )
        composeRule.onNodeWithTag("remind_calendar_mode_hint").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("remind_confirm_button").assertTextEquals("Add to Calendar")

        // Confirming launches ACTION_INSERT Calendar intent with prefilled note & does NOT save in-app reminder
        composeRule.onNodeWithTag("remind_confirm_button").performClick()
        composeRule.waitForIdle()

        assertFalse("In-app onConfirm must NOT be called when Calendar mode is chosen", inAppConfirmed.get())
        assertEquals(ReminderDestination.CALENDAR, rememberedDest.get())
        assertTrue("Dialog must dismiss after launching Calendar", dismissed.get())

        val startedIntent = Shadows.shadowOf(context as Application).nextStartedActivity
        assertNotNull("Calendar INSERT intent must be launched", startedIntent)
        assertEquals(Intent.ACTION_INSERT, startedIntent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, startedIntent.data)
        val title = startedIntent.getStringExtra(CalendarContract.Events.TITLE).orEmpty()
        val desc = startedIntent.getStringExtra(CalendarContract.Events.DESCRIPTION).orEmpty()
        assertTrue("Calendar title should contain prefilled note: $title", title.contains("Pay HDFC Bank bill"))
        assertTrue("Calendar description should contain sender: $desc", desc.contains("HDFC Bank"))
        assertEquals(1, startedIntent.getIntExtra(CalendarContract.Events.HAS_ALARM, 0))
    }

    @Test
    fun `04 SmsReminderDialog respects remembered CALENDAR preference for new reminders`() {
        composeRule.setContent {
            TraiSmsTheme {
                SmsReminderDialog(
                    senderDisplay = "BlueDart",
                    messagePreview = "Package arriving today between 2 PM and 5 PM.",
                    initialDestination = ReminderDestination.CALENDAR,
                    onDismiss = {},
                    onConfirm = { _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithTag("remind_destination_calendar").assertIsSelected()
        composeRule.onNodeWithTag("remind_confirm_button").assertTextEquals("Add to Calendar")
        assertTrue(
            composeRule.onAllNodesWithTag("remind_clock_alarm_switch").fetchSemanticsNodes().isEmpty()
        )
    }

    @Test
    fun `05 editing existing in-app reminder preserves it on Calendar failure and removes it on Calendar success`() {
        val existing = SmsReminderEntity(
            id = 77L,
            messageId = 505L,
            threadKey = "NUM_9999999999",
            senderDisplay = "Dr. Sharma Clinic",
            messageSnippet = "Appointment confirmed for tomorrow 10 AM.",
            noteText = "Carry old reports",
            remindAtMillis = System.currentTimeMillis() + 3_600_000L
        )
        val shouldSucceed = AtomicBoolean(false)
        val removed = AtomicBoolean(false)
        val calendarCalled = AtomicBoolean(false)

        composeRule.setContent {
            TraiSmsTheme {
                SmsReminderDialog(
                    senderDisplay = existing.senderDisplay,
                    messagePreview = existing.messageSnippet,
                    existingReminder = existing,
                    initialDestination = ReminderDestination.CALENDAR,
                    onDismiss = {},
                    onConfirm = { _, _, _ -> },
                    onRemove = { removed.set(true) },
                    onAddToCalendar = { _, _ ->
                        calendarCalled.set(true)
                        if (shouldSucceed.get()) {
                            removed.set(true)
                            true
                        } else {
                            false
                        }
                    }
                )
            }
        }

        // Editing existing reminder always starts on In-App mode safely
        composeRule.onNodeWithTag("remind_destination_in_app").assertIsSelected()
        composeRule.onNodeWithTag("remind_confirm_button").assertTextEquals("Update reminder")

        // Flip to Calendar -> button says "Move to Calendar"
        composeRule.onNodeWithTag("remind_destination_calendar").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("remind_confirm_button").assertTextEquals("Move to Calendar")

        // Failure case: no calendar app -> error shown, existing in-app reminder NOT removed
        composeRule.onNodeWithTag("remind_confirm_button").performClick()
        composeRule.waitForIdle()
        assertTrue(calendarCalled.get())
        assertFalse("Existing reminder must NOT be deleted when Calendar fails to launch", removed.get())
        composeRule.onNodeWithTag("remind_validation_error").performScrollTo().assertIsDisplayed()

        // Success case: Calendar launches -> existing in-app reminder is removed to prevent duplicates
        shouldSucceed.set(true)
        composeRule.onNodeWithTag("remind_confirm_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Existing reminder must be removed once moved to Calendar", removed.get())
    }

    @Test
    fun `06 RemindersScreen card Calendar button launches Calendar intent and removes in-app reminder`() {
        val deletedId = AtomicLong(-1L)
        val overdue = SmsReminderEntity(
            id = 88L,
            messageId = 808L,
            threadKey = "AD-HDFCBK",
            senderDisplay = "HDFC Bank",
            messageSnippet = "Electricity bill due today",
            noteText = "Pay BESCOM bill",
            remindAtMillis = System.currentTimeMillis() - 600_000L // overdue
        )

        composeRule.setContent {
            TraiSmsTheme {
                RemindersScreen(
                    reminders = listOf(overdue),
                    onBack = {},
                    onOpenThreadMessage = { _, _ -> },
                    onSnooze15m = {},
                    onMarkDone = {},
                    onRescheduleReminder = { _, _, _ -> },
                    onDeleteReminder = { deletedId.set(it) }
                )
            }
        }

        val beforeClick = System.currentTimeMillis()
        composeRule.onNodeWithTag("reminder_calendar_88").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(88L, deletedId.get())
        val startedIntent = Shadows.shadowOf(context as Application).nextStartedActivity
        assertNotNull("Calendar intent must launch from Reminders card", startedIntent)
        assertEquals(Intent.ACTION_INSERT, startedIntent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, startedIntent.data)
        val startMillis = startedIntent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0L)
        assertTrue(
            "Overdue reminder moved to Calendar should be scheduled in the future",
            startMillis > beforeClick
        )
        val title = startedIntent.getStringExtra(CalendarContract.Events.TITLE).orEmpty()
        assertTrue("Calendar title should preserve reminder note: $title", title.contains("Pay BESCOM bill"))
    }

    @Test
    fun `07 MoneyAndBillsScreen and TripsAndParcelsScreen forward Calendar preference and contextual notes`() {
        val now = System.currentTimeMillis()
        val billMsg = SmsMessageEntity(
            id = 301L,
            threadKey = "AD-HDFCBK",
            rawAddress = "AD-HDFCBK",
            contactName = null,
            body = "Your HDFC Credit Card bill of Rs 4,200.00 is due on 20 Dec 2026. Pay now to avoid late fee.",
            bodySha256 = "bill301",
            timestampMillis = now - 3_600_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.TRANSACTIONAL
        )
        val moneySnapshot = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(billMsg),
            paymentStates = emptyMap(),
            nowMillis = now
        )
        val inAppSaved = AtomicBoolean(false)
        val destUpdated = AtomicReference<ReminderDestination?>(null)

        composeRule.setContent {
            TraiSmsTheme {
                MoneyAndBillsScreen(
                    snapshot = moneySnapshot,
                    subscriptionSnapshot = SubscriptionAndAutoPayEngine.analyze(emptyList()),
                    initialTabIndex = 1, // Bills tab
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {},
                    onSetSmsReminder = { _, _, _, _, cb ->
                        inAppSaved.set(true)
                        cb(Result.failure(IllegalStateException("Should not save in-app")))
                    },
                    reminderDestination = ReminderDestination.CALENDAR,
                    onUpdateReminderDestination = { destUpdated.set(it) }
                )
            }
        }

        // Open Remind dialog from Bill card
        composeRule.onNodeWithTag("bill_remind_301").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Should pre-select Calendar from remembered setting AND pre-fill bill note
        composeRule.onNodeWithTag("remind_destination_calendar").assertIsSelected()
        composeRule.onNodeWithTag("remind_confirm_button").assertTextEquals("Add to Calendar")
        composeRule.onNodeWithTag("remind_confirm_button").performClick()
        composeRule.waitForIdle()

        assertFalse("Must not save in-app reminder when adding bill reminder to Calendar", inAppSaved.get())
        assertEquals(ReminderDestination.CALENDAR, destUpdated.get())

        val startedIntent = Shadows.shadowOf(context as Application).nextStartedActivity
        assertNotNull("Bill Calendar intent must be launched", startedIntent)
        assertEquals(Intent.ACTION_INSERT, startedIntent.action)
        val billTitle = startedIntent.getStringExtra(CalendarContract.Events.TITLE).orEmpty()
        assertTrue("Bill Calendar title should include prefilled bill note: $billTitle", billTitle.contains("bill", ignoreCase = true))
    }

    @Test
    fun `08 TripsAndParcelsScreen parcel reminder opens with remembered Calendar mode and prefilled note`() {
        val now = System.currentTimeMillis()
        val parcelMsg = SmsMessageEntity(
            id = 401L,
            threadKey = "AD-BLUDRT",
            rawAddress = "AD-BLUDRT",
            contactName = null,
            body = "Your BlueDart shipment AWB 9988776655 is out for delivery today. Share OTP 4455 with agent.",
            bodySha256 = "parcel401",
            timestampMillis = now - 1_800_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.SERVICE
        )
        val tripsSnapshot = TripsAndParcelsEngine.analyze(
            messages = listOf(parcelMsg),
            deliveryStates = emptyMap(),
            nowMillis = now
        )
        val inAppSaved = AtomicBoolean(false)

        composeRule.setContent {
            TraiSmsTheme {
                TripsAndParcelsScreen(
                    snapshot = tripsSnapshot,
                    initialTabIndex = 0, // Parcels tab
                    onBack = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkParcelDelivered = { _, _ -> },
                    onMarkParcelActive = { _, _ -> },
                    onClearParcelOverride = {},
                    onSetSmsReminder = { _, _, _, _, cb ->
                        inAppSaved.set(true)
                        cb(Result.failure(IllegalStateException("Should not save in-app")))
                    },
                    reminderDestination = ReminderDestination.CALENDAR
                )
            }
        }

        composeRule.onNodeWithTag("parcel_remind_401").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("remind_destination_calendar").assertIsSelected()
        composeRule.onNodeWithTag("remind_note_input").performScrollTo().performTextInput(" (keep gate open)")
        composeRule.onNodeWithTag("remind_confirm_button").performClick()
        composeRule.waitForIdle()

        assertFalse(inAppSaved.get())
        val startedIntent = Shadows.shadowOf(context as Application).nextStartedActivity
        assertNotNull("Parcel Calendar intent must be launched", startedIntent)
        assertEquals(Intent.ACTION_INSERT, startedIntent.action)
        val desc = startedIntent.getStringExtra(CalendarContract.Events.DESCRIPTION).orEmpty()
        assertTrue("Calendar description should include edited note: $desc", desc.contains("keep gate open"))
    }
}

private fun createSnapshotSyncRule(): TestRule = TestRule { base, _ ->
    object : Statement() {
        override fun evaluate() {
            runCatching { Snapshot.sendApplyNotifications() }
            runCatching { Shadows.shadowOf(Looper.getMainLooper()).idle() }
            val pendingApply = AtomicBoolean(false)
            val observerHandle: ObserverHandle = Snapshot.registerGlobalWriteObserver {
                if (pendingApply.compareAndSet(false, true)) {
                    Handler(Looper.getMainLooper()).post {
                        pendingApply.set(false)
                        Snapshot.sendApplyNotifications()
                    }
                }
            }
            try {
                base.evaluate()
            } finally {
                observerHandle.dispose()
                runCatching { Snapshot.sendApplyNotifications() }
                runCatching { Shadows.shadowOf(Looper.getMainLooper()).idle() }
            }
        }
    }
}

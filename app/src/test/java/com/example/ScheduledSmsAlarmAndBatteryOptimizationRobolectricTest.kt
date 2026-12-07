package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.db.ScheduledSmsEntity
import com.example.data.db.ScheduledSmsStatus
import com.example.data.sms.BatteryOptimizationHelper
import com.example.data.sms.BatteryOptimizationStatus
import com.example.data.sms.ScheduledSmsAlarmReceiver
import com.example.data.sms.ScheduledSmsAlarmScheduler
import com.example.data.sms.SmsReminderBootReceiver
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.worker.ScheduledSmsWorker
import com.example.worker.WorkScheduler
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TraiSmsApp::class)
class ScheduledSmsAlarmAndBatteryOptimizationRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TraiSmsApp
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app.applicationContext
        Shadows.shadowOf(app as Application).grantPermissions(
            Manifest.permission.SEND_SMS,
            Manifest.permission.READ_SMS
        )
        runCatching { WorkManager.getInstance(context) }.getOrNull() ?: run {
            runCatching {
                WorkManager.initialize(context, Configuration.Builder().build())
            }
        }
        runBlocking {
            app.container.smsRepository.deleteAllMessagesInApp()
            app.container.database.scheduledSmsDao().deleteAllScheduledMessages()
        }
        ScheduledSmsAlarmScheduler.cancelScheduledAlarm(context)
    }

    @Test
    fun `01 WorkScheduler schedules both Doze-aware AlarmManager exact wake-up and WorkManager safety net`() {
        val alarmManager = context.getSystemService(AlarmManager::class.java)!!
        val shadowAlarm = Shadows.shadowOf(alarmManager)
        val triggerAt = System.currentTimeMillis() + 600_000L

        WorkScheduler.scheduleScheduledSms(context, triggerAt)

        val scheduled = shadowAlarm.scheduledAlarms.firstOrNull { alarm ->
            Shadows.shadowOf(alarm.operation).savedIntent.action == ScheduledSmsAlarmScheduler.ACTION_SCHEDULED_SMS_TRIGGER
        }
        assertNotNull("Expected AlarmManager wake-up for Scheduled SMS", scheduled)
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled!!.type)
        assertTrue(scheduled.allowWhileIdle)

        val workInfos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(ScheduledSmsWorker.UNIQUE_WORK_NAME)
            .get()
        assertTrue(workInfos.any { it.state == WorkInfo.State.ENQUEUED })

        WorkScheduler.cancelScheduledSms(context)

        val remaining = shadowAlarm.scheduledAlarms.firstOrNull { alarm ->
            Shadows.shadowOf(alarm.operation).savedIntent.action == ScheduledSmsAlarmScheduler.ACTION_SCHEDULED_SMS_TRIGGER
        }
        assertNull("Expected AlarmManager wake-up to be cancelled", remaining)
    }

    @Test
    fun `02 ScheduledSmsAlarmReceiver dispatches due scheduled SMS and mutex prevents duplicate sends`() = runBlocking {
        val dao = app.container.database.scheduledSmsDao()
        val now = System.currentTimeMillis()
        val id = dao.insert(
            ScheduledSmsEntity(
                threadKey = "NUM_9876501234",
                recipientsJson = """["+919876501234"]""",
                body = "Happy Birthday! Sent on time even in Doze.",
                subscriptionId = -1,
                scheduledAtMillis = now - 5_000L,
                status = ScheduledSmsStatus.PENDING,
                createdAtMillis = now - 60_000L
            )
        )

        val results = listOf(
            async { ScheduledSmsWorker.dispatchDueMessages(app) },
            async { ScheduledSmsWorker.dispatchDueMessages(app) }
        ).awaitAll()
        assertEquals("Only one concurrent dispatcher may send the due message", 1, results.sum())

        val updated = dao.getAllPending()
        assertTrue("Due scheduled SMS must no longer be PENDING", updated.none { it.id == id })

        val persisted = app.container.database.smsDao().getMessagesInThreadSnapshot("NUM_9876501234")
        assertEquals(1, persisted.count { it.body == "Happy Birthday! Sent on time even in Doze." })

        // Verify receiver entry point handles trigger broadcast cleanly
        val id2 = dao.insert(
            ScheduledSmsEntity(
                threadKey = "NUM_9876505678",
                recipientsJson = """["+919876505678"]""",
                body = "Receiver triggered scheduled SMS",
                subscriptionId = -1,
                scheduledAtMillis = now - 2_000L,
                status = ScheduledSmsStatus.PENDING,
                createdAtMillis = now - 30_000L
            )
        )
        val triggerIntent = Intent(context, ScheduledSmsAlarmReceiver::class.java).apply {
            action = ScheduledSmsAlarmScheduler.ACTION_SCHEDULED_SMS_TRIGGER
        }
        ScheduledSmsAlarmReceiver().onReceive(context, triggerIntent)

        var dispatched = false
        for (attempt in 0 until 50) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (dao.getAllPending().none { it.id == id2 }) {
                dispatched = true
                break
            }
            Thread.sleep(30)
        }
        assertTrue("ScheduledSmsAlarmReceiver must dispatch due scheduled SMS", dispatched)
    }

    @Test
    fun `03 SmsReminderBootReceiver reschedules pending Scheduled SMS alarms after BOOT_COMPLETED`() = runBlocking {
        val dao = app.container.database.scheduledSmsDao()
        val futureTime = System.currentTimeMillis() + 3_600_000L
        dao.insert(
            ScheduledSmsEntity(
                threadKey = "NUM_9812345678",
                recipientsJson = """["+919812345678"]""",
                body = "Survives reboot",
                subscriptionId = -1,
                scheduledAtMillis = futureTime,
                status = ScheduledSmsStatus.PENDING,
                createdAtMillis = System.currentTimeMillis()
            )
        )
        ScheduledSmsAlarmScheduler.cancelScheduledAlarm(context)

        SmsReminderBootReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        val alarmManager = context.getSystemService(AlarmManager::class.java)!!
        val shadowAlarm = Shadows.shadowOf(alarmManager)
        var rearmed = false
        for (attempt in 0 until 50) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (shadowAlarm.scheduledAlarms.any {
                    Shadows.shadowOf(it.operation).savedIntent.action == ScheduledSmsAlarmScheduler.ACTION_SCHEDULED_SMS_TRIGGER
                }
            ) {
                rearmed = true
                break
            }
            Thread.sleep(30)
        }
        assertTrue("BOOT_COMPLETED must re-arm pending Scheduled SMS AlarmManager wake-up", rearmed)
    }

    @Test
    fun `04 BatteryOptimizationHelper reports Unrestricted vs Optimized status and builds safe OEM intents`() {
        val pm = context.getSystemService(PowerManager::class.java)!!
        val shadowPm = Shadows.shadowOf(pm)

        shadowPm.setIgnoringBatteryOptimizations(context.packageName, false)
        assertEquals(
            BatteryOptimizationStatus.OPTIMIZED_OR_RESTRICTED,
            BatteryOptimizationHelper.getStatus(context)
        )

        shadowPm.setIgnoringBatteryOptimizations(context.packageName, true)
        assertEquals(
            BatteryOptimizationStatus.UNRESTRICTED,
            BatteryOptimizationHelper.getStatus(context)
        )

        val primaryIntent = BatteryOptimizationHelper.buildBatteryOptimizationListIntent(context)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, primaryIntent.action)

        val fallbackIntent = BatteryOptimizationHelper.buildAppDetailsFallbackIntent(context)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, fallbackIntent.action)
        assertEquals("package:${context.packageName}", fallbackIntent.data.toString())
    }

    @Test
    fun `05 SettingsScreen displays Battery Optimization status card with accurate badge`() {
        val pm = context.getSystemService(PowerManager::class.java)!!
        Shadows.shadowOf(pm).setIgnoringBatteryOptimizations(context.packageName, false)

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                SettingsScreen(
                    settings = AppSettings(),
                    isDefaultSmsApp = true,
                    detectedRegionLabel = "IN",
                    totalMessageCount = 12,
                    systemSmsHelper = app.container.systemSmsHelper,
                    onRefreshRoleStatus = {},
                    onUpdatePromoAutoDelete = {},
                    onUpdateLeftSwipeAction = {},
                    onUpdateUnarchiveOnNewSms = {},
                    onUpdateRegionOverride = {},
                    onUpdateBackupSchedule = { _, _ -> },
                    onNavigateToBackupTab = {},
                    onToggleAppLock = {},
                    onRerunCategorization = { it(0) },
                    onDeleteAllMessagesInApp = {}
                )
            }
        }

        composeRule.onNodeWithTag("settings_battery_optimization_card").performScrollTo()
        composeRule.onNodeWithTag("settings_battery_optimization_status_badge")
            .assertTextContains("Optimized / Restricted")
        composeRule.onNodeWithTag("settings_open_battery_optimization_button")
            .assertTextContains("Open Battery Settings")
    }
}

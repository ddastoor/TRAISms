package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.sms.BatteryOptimizationHelper
import com.example.data.sms.BatteryOptimizationStatus
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.worker.TrashCleanupWorker
import com.example.worker.WorkScheduler
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
        WorkScheduler.cancelLegacyScheduledSms(context)
    }

    @Test
    fun `01 v1_0_79 clears the scheduled-SMS alarm and WorkManager job an older version left behind`() {
        val packageName = context.packageName
        val legacyIntent = Intent("com.traisms.app.action.SCHEDULED_SMS_TRIGGER")
            .setComponent(ComponentName(packageName, "com.example.data.sms.ScheduledSmsAlarmReceiver"))
            .setPackage(packageName)
        val legacyPending = PendingIntent.getBroadcast(
            context,
            760_000_001,
            legacyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 60_000L, legacyPending)
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.any { it.operation == legacyPending })

        val wm = WorkManager.getInstance(context)
        wm.enqueueUniqueWork(
            "trai_scheduled_sms_dispatch",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<TrashCleanupWorker>().setInitialDelay(1, TimeUnit.HOURS).build()
        ).result.get()

        WorkScheduler.cancelLegacyScheduledSms(context)

        assertTrue(
            "Legacy scheduled-SMS alarm must be cancelled",
            Shadows.shadowOf(alarmManager).scheduledAlarms.none { it.operation == legacyPending }
        )
        assertTrue(
            "Legacy scheduled-SMS work must be cancelled",
            wm.getWorkInfosForUniqueWork("trai_scheduled_sms_dispatch").get().all { it.state.isFinished }
        )
        // Safe to call when nothing is left.
        WorkScheduler.cancelLegacyScheduledSms(context)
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

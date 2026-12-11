package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Re-schedules active (non-trashed) SMS reminders after device boot, app updates,
 * clock/timezone adjustments, or exact-alarm permission changes.
 */
class SmsReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ACCEPTED_ACTIONS) return

        val app = context.applicationContext as? TraiSmsApp ?: return
        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    app.container.smsRepository.syncPendingReminders()
                    app.container.smsRepository.syncPendingSnoozedThreads()
                    val settings = runCatching { app.container.settingsStore.getSettingsSnapshot() }.getOrNull()
                    if (settings != null) {
                        app.container.workScheduler.syncDailyDigestSchedule(
                            enabled = settings.dailyDigestEnabled,
                            hourOfDay = settings.dailyDigestHour,
                            minute = settings.dailyDigestMinute,
                            // Wall-clock/time-zone changes and app updates must re-anchor the digest time;
                            // a plain reboot keeps the existing WorkManager schedule.
                            realign = action != Intent.ACTION_BOOT_COMPLETED
                        )
                    }
                    com.example.widget.TraiSmsWidgetUpdater.requestUpdate(app.container.appContext)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep boot receiver resilient.
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    companion object {
        private const val ACTION_SCHEDULE_EXACT_ALARM_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

        private val ACCEPTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_SCHEDULE_EXACT_ALARM_CHANGED,
            // Fast-boot builds on some MediaTek / Xiaomi / HTC phones send these instead of BOOT_COMPLETED.
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}

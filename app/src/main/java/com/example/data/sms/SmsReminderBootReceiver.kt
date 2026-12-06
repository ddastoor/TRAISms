package com.example.data.sms

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.TraiSmsApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Re-schedules active (non-trashed) SMS reminders after device boot, app updates,
 * clock/timezone adjustments, or exact-alarm permission changes.
 */
class SmsReminderBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ACCEPTED_ACTIONS) return

        val app = context.applicationContext as? TraiSmsApp ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.container.smsRepository.syncPendingReminders()
                val settings = runCatching { app.container.settingsStore.getSettingsSnapshot() }.getOrNull()
                if (settings != null) {
                    app.container.workScheduler.syncDailyDigestSchedule(
                        enabled = settings.dailyDigestEnabled,
                        hourOfDay = settings.dailyDigestHour,
                        minute = settings.dailyDigestMinute
                    )
                }
                com.example.widget.TraiSmsWidgetUpdater.requestUpdate(app.container.appContext)
            } catch (_: Throwable) {
                // Keep boot receiver resilient.
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private val ACCEPTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}

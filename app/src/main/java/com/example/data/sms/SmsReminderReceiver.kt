package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.TraiSmsApp
import com.example.data.db.SmsReminderStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles AlarmManager reminder triggers and notification actions (`Snooze 15m`, `Done`).
 * Non-exported internal receiver; strictly verifies Trash status before alerting.
 */
class SmsReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val reminderId = intent.getLongExtra(SmsNotificationHelper.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        val app = context.applicationContext as? TraiSmsApp ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val container = app.container
                val repo = container.smsRepository
                when (action) {
                    SmsNotificationHelper.ACTION_REMINDER_TRIGGER -> {
                        val reminder = container.database.smsReminderDao().getById(reminderId)
                            ?: return@launch
                        if (reminder.status != SmsReminderStatus.PENDING) return@launch
                        val msg = container.database.smsDao().getMessageById(reminder.messageId)
                        if (msg == null || msg.isTrashed) {
                            SmsReminderScheduler.cancelReminder(context, reminderId)
                            return@launch
                        }
                        val settings = container.settingsStore.getSettingsSnapshot()
                        SmsReminderScheduler.fireReminderAlert(
                            context = context,
                            reminder = reminder,
                            redactPreviewForAppLock = settings.appLockEnabled,
                            notificationHelper = container.notificationHelper
                        )
                    }
                    SmsNotificationHelper.ACTION_REMINDER_SNOOZE -> {
                        repo.snoozeSmsReminder(reminderId, minutes = 15)
                    }
                    SmsNotificationHelper.ACTION_REMINDER_DONE -> {
                        repo.completeSmsReminder(reminderId)
                    }
                }
            } catch (_: Throwable) {
                // Keep receiver resilient against transient DB/storage errors.
            } finally {
                pendingResult.finish()
            }
        }
    }
}

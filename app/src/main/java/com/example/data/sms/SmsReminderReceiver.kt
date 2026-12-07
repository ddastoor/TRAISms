package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.TraiSmsApp
import com.example.data.db.SmsReminderStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Handles AlarmManager reminder triggers and notification actions (`Snooze 15m`, `Done`).
 * Non-exported internal receiver; strictly verifies Trash, Blocked, Locked, and App Lock state.
 */
class SmsReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val isSnoozeWakeup = action == SmsNotificationHelper.ACTION_THREAD_SNOOZE_WAKEUP
        val reminderId = intent.getLongExtra(SmsNotificationHelper.EXTRA_REMINDER_ID, -1L)
        if (!isSnoozeWakeup && reminderId <= 0L) return

        val app = context.applicationContext as? TraiSmsApp ?: return
        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    val container = app.container
                    val repo = container.smsRepository
                    if (isSnoozeWakeup) {
                        val triggeredKey = intent.getStringExtra(SmsNotificationHelper.EXTRA_THREAD_KEY)?.trim()
                        repo.wakeUpDueSnoozedThreads(
                            nowMillis = System.currentTimeMillis() + 2_000L,
                            triggeredThreadKey = triggeredKey
                        )
                        repo.syncPendingSnoozedThreads()
                        return@withTimeout
                    }
                    val appLockEnabled = runCatching {
                        container.settingsStore.getSettingsSnapshot().appLockEnabled
                    }.getOrDefault(true)
                    when (action) {
                        SmsNotificationHelper.ACTION_REMINDER_TRIGGER -> {
                            val reminder = container.database.smsReminderDao().getById(reminderId)
                                ?: return@withTimeout
                            if (reminder.status != SmsReminderStatus.PENDING) return@withTimeout
                            val msg = container.database.smsDao().getMessageById(reminder.messageId)
                            val isBlocked = container.database.blockedSenderDao().isSenderBlocked(reminder.threadKey)
                            if (msg == null || msg.isTrashed || isBlocked) {
                                SmsReminderScheduler.cancelReminder(context, reminderId)
                                return@withTimeout
                            }
                            val isLocked = container.database.lockedThreadDao().isThreadLocked(reminder.threadKey)
                            SmsReminderScheduler.fireReminderAlert(
                                context = context,
                                reminder = reminder,
                                redactPreviewForAppLock = appLockEnabled || isLocked,
                                notificationHelper = container.notificationHelper
                            )
                        }
                        SmsNotificationHelper.ACTION_REMINDER_SNOOZE -> {
                            if (appLockEnabled) return@withTimeout
                            repo.snoozeSmsReminder(reminderId, minutes = 15)
                        }
                        SmsNotificationHelper.ACTION_REMINDER_DONE -> {
                            if (appLockEnabled) return@withTimeout
                            repo.completeSmsReminder(reminderId)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep receiver resilient against transient DB/storage errors.
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }
}

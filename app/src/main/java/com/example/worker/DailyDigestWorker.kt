package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import com.example.domain.automation.DailyDigestEngine

/**
 * 100% offline periodic worker that summarizes the day's spend, bills, active parcels,
 * and pending reminders into a single evening notification (respecting App Lock redaction).
 */
class DailyDigestWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        return try {
            val settings = app.container.settingsStore.getSettingsSnapshot()
            if (!settings.dailyDigestEnabled) {
                return Result.success()
            }
            val db = app.container.database
            val messages = db.smsDao().getAllMessagesSnapshot()
            val billStates = db.billPaymentStateDao().getAllStates().associateBy { it.messageId }
            val parcelStates = db.parcelDeliveryStateDao().getAllStates().associateBy { it.messageId }
            val pendingReminders = db.smsReminderDao().getActivePendingReminders()

            val digest = DailyDigestEngine.buildDigest(
                messages = messages,
                billStates = billStates,
                parcelStates = parcelStates,
                pendingReminders = pendingReminders
            )
            if (digest.hasHighlights || settings.appLockEnabled) {
                val (title, body) = DailyDigestEngine.formatNotificationContent(
                    digest = digest,
                    redactForAppLock = settings.appLockEnabled
                )
                app.container.notificationHelper.postDailyDigestNotification(
                    title = title,
                    body = body
                )
            }
            Result.success()
        } catch (_: Throwable) {
            Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_daily_digest_work"
    }
}

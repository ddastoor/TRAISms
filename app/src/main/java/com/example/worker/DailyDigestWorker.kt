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
            val hiddenKeys = (
                db.lockedThreadDao().getAllLockedThreads().map { it.threadKey } +
                    db.blockedSenderDao().getAllBlockedSenders().map { it.threadKey }
                ).toHashSet()
            // Last ~6 months, without Trash: enough for bills and trips booked well ahead, and it keeps a phone with
            // a huge inbox from running out of memory (or time) every morning.
            val since = System.currentTimeMillis() - DIGEST_WINDOW_MILLIS
            val messages = db.smsDao().getNonTrashedMessagesSince(since)
                .filterNot { it.threadKey in hiddenKeys }
            val billStates = db.billPaymentStateDao().getAllStates().associateBy { it.messageId }
            val parcelStates = db.parcelDeliveryStateDao().getAllStates().associateBy { it.messageId }
            val pendingReminders = db.smsReminderDao().getActivePendingReminders()
                .filterNot { it.threadKey in hiddenKeys }

            val digest = DailyDigestEngine.buildDigest(
                messages = messages,
                billStates = billStates,
                parcelStates = parcelStates,
                pendingReminders = pendingReminders,
                notABillRules = settings.notABillRules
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
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_daily_digest_work"
    }
}

private const val DIGEST_WINDOW_MILLIS = 180L * 24L * 60L * 60L * 1000L

package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import com.example.data.db.SmsCategory
import kotlinx.coroutines.CancellationException

/**
 * Periodic WorkManager task (runs every 12 hours, zero network constraints).
 * Strictly deletes ONLY unarchived `Promotional` messages older than the user's selected
 * retention preset from BOTH SQLCipher Room and Android's `Telephony.Sms` ContentProvider.
 */
class PromotionalCleanupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        return runOnce(app, runAttemptCount)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_promotional_auto_cleanup_work"

        internal suspend fun runOnce(app: TraiSmsApp, runAttemptCount: Int = 0): Result {
            val settings = app.container.settingsStore.getSettingsSnapshot()
            val days = settings.autoDeleteDaysFor(SmsCategory.PROMOTIONAL)
            if (days <= 0) {
                return Result.success()
            }

            return try {
                app.container.smsRepository.purgeExpiredPromotionalMessages(days)
                Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (runAttemptCount >= 3) Result.failure() else Result.retry()
            }
        }
    }
}

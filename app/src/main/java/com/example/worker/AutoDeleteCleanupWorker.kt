package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import com.example.data.db.SmsCategory
import kotlinx.coroutines.CancellationException

/**
 * Periodic WorkManager task (runs every 12 hours, zero network constraints).
 * Strictly deletes ONLY unarchived, unstarred messages older than each section's
 * configured retention preset across all 8 SMS categories.
 */
class AutoDeleteCleanupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        val settings = app.container.settingsStore.getSettingsSnapshot()
        val anyEnabled = SmsCategory.entries.any { settings.autoDeleteDaysFor(it) > 0 }
        if (!anyEnabled) {
            return Result.success()
        }

        return try {
            app.container.smsRepository.purgeAllConfiguredExpiredMessages(settings)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_consolidated_auto_cleanup_work"
    }
}

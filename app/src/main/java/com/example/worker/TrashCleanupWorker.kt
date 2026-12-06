package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException

/**
 * Periodic offline WorkManager task (runs every 12 hours, zero network constraints).
 * Permanently deletes ONLY trashed messages and conversations whose `trashedAtMillis`
 * is older than the configured Trash retention period (default: 30 days).
 * Never touches active, archived, or non-trashed messages.
 */
class TrashCleanupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        val settings = app.container.settingsStore.getSettingsSnapshot()
        val retentionDays = settings.effectiveTrashAutoDeleteDays()
        if (retentionDays <= 0) {
            return Result.success()
        }

        return try {
            app.container.smsRepository.purgeExpiredTrashedMessages(retentionDays)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_trash_auto_cleanup_work"
    }
}

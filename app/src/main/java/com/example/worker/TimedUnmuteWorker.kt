package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException

/**
 * One-off task for "Mute for a while": when the chosen time is up, lifts every timed mute that has run out so the
 * conversation notifies again. Local only (no network constraint) and it never sends anything.
 */
class TimedUnmuteWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        return try {
            app.container.smsRepository.expireTimedMutes()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_timed_unmute_work"
    }
}

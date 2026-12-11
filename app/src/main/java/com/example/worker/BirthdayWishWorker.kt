package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import com.example.data.sms.BirthdayWishes
import kotlinx.coroutines.CancellationException

/**
 * Daily (around 9 AM): a notification for each saved contact whose birthday is today, with a prepared wish the user
 * can review and send. It never sends anything itself.
 */
class BirthdayWishWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        return try {
            val settings = app.container.settingsStore.getSettingsSnapshot()
            if (!settings.birthdayWishesEnabled) return Result.success()
            BirthdayWishes.findTodaysBirthdays(applicationContext).forEach {
                BirthdayWishes.postWishNotification(applicationContext, it)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.success()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "traisms_birthday_wishes_daily"
    }
}

package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import com.example.data.sms.DayCardNotifier
import com.example.domain.travel.TripsAndParcelsEngine
import kotlinx.coroutines.CancellationException

/**
 * Posts the travel-day card at the scheduled time. It re-reads the ticket SMS, so nothing is shown if the user has
 * deleted it, the card setting is off, or the conversation is in the locked vault. Never sends anything.
 */
class TravelDayCardWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        val messageId = inputData.getLong(KEY_MESSAGE_ID, -1L)
        if (messageId <= 0L) return Result.success()
        return try {
            val settings = app.container.settingsStore.getSettingsSnapshot()
            if (!settings.travelDayCardEnabled) return Result.success()
            val message = app.container.database.smsDao().getMessageById(messageId) ?: return Result.success()
            if (message.isTrashed) return Result.success()
            val locked = app.container.database.lockedThreadDao().isThreadLocked(message.threadKey)
            if (locked) return Result.success()
            val trip = TripsAndParcelsEngine.analyze(listOf(message), emptyMap()).tripsAndTickets
                .firstOrNull { it.messageId == messageId }
                ?: return Result.success()
            DayCardNotifier.postTravelCard(applicationContext, trip)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount >= 2) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val KEY_MESSAGE_ID = "message_id"
        fun uniqueWorkName(messageId: Long): String = "traisms_travel_day_card_$messageId"
    }
}

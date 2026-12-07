package com.example.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.TraiSmsApp
import com.example.data.db.ScheduledSmsStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Offline WorkManager task (zero network constraints) that dispatches due pending
 * scheduled SMS/MMS messages via [com.example.data.sms.SmsRepository] and schedules
 * the next pending wake-up if more scheduled messages remain in the encrypted DB.
 */
class ScheduledSmsWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        return try {
            dispatchDueMessages(app, fromWorker = true)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            if (runAttemptCount >= 3) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "trai_scheduled_sms_dispatch"
        private val workerJson = Json { ignoreUnknownKeys = true }
        private val dispatchMutex = Mutex()

        internal suspend fun dispatchDueMessages(
            app: TraiSmsApp,
            fromWorker: Boolean = false
        ): Int = dispatchMutex.withLock {
            val scheduledDao = app.container.database.scheduledSmsDao()
            val repository = app.container.smsRepository
            val nowMillis = System.currentTimeMillis()
            val dueMessages = scheduledDao.getDuePendingMessages(nowMillis)
            var sentCount = 0

            for (entity in dueMessages) {
                val recipients = runCatching {
                    workerJson.decodeFromString(ListSerializer(String.serializer()), entity.recipientsJson)
                }.getOrDefault(emptyList())
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()

                if (recipients.isEmpty()) {
                    scheduledDao.updateStatus(
                        id = entity.id,
                        status = ScheduledSmsStatus.FAILED,
                        failureReason = "No valid recipients"
                    )
                    continue
                }

                val sendResult = if (recipients.size == 1) {
                    repository.sendOutgoingSms(
                        destinationAddress = recipients.first(),
                        body = entity.body,
                        subscriptionId = entity.subscriptionId
                    )
                } else {
                    repository.sendOutgoingMms(
                        recipients = recipients,
                        body = entity.body,
                        subject = null,
                        attachments = emptyList(),
                        subscriptionId = entity.subscriptionId
                    )
                }

                if (sendResult.isSuccess) {
                    scheduledDao.updateStatus(
                        id = entity.id,
                        status = ScheduledSmsStatus.SENT,
                        failureReason = null
                    )
                    sentCount++
                } else {
                    scheduledDao.updateStatus(
                        id = entity.id,
                        status = ScheduledSmsStatus.FAILED,
                        failureReason = sendResult.exceptionOrNull()?.message ?: "Send failed"
                    )
                }
            }

            val nextScheduledAt = scheduledDao.getNextPendingScheduledAtMillis()
            if (nextScheduledAt != null) {
                app.container.workScheduler.scheduleScheduledSms(nextScheduledAt)
            } else if (fromWorker) {
                com.example.data.sms.ScheduledSmsAlarmScheduler.cancelScheduledAlarm(app)
            } else {
                app.container.workScheduler.cancelScheduledSms()
            }
            sentCount
        }
    }
}

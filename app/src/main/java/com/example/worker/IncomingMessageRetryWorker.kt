package com.example.worker

import android.content.Context
import android.util.Base64
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException

/**
 * Finishes an incoming SMS or MMS notice whose broadcast receiver ran out of time (Android allows ~10 s; a backup
 * restore or a big sync can hold the database longer). Without this, an MMS notice was lost for good and an SMS was
 * saved silently with no notification. Safe to repeat: the handler recognises a message that is already saved.
 * Never sends anything.
 */
class IncomingMessageRetryWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? TraiSmsApp ?: return Result.success()
        return try {
            val repository = app.container.smsRepository
            val subscriptionId = inputData.getInt(KEY_SUBSCRIPTION_ID, -1)
            val timestamp = inputData.getLong(KEY_TIMESTAMP, System.currentTimeMillis())
            when (inputData.getString(KEY_KIND)) {
                KIND_SMS -> {
                    val address = inputData.getString(KEY_ADDRESS) ?: return Result.success()
                    val body = inputData.getString(KEY_BODY) ?: return Result.success()
                    val sent = inputData.getLong(KEY_SENT_TIMESTAMP, 0L).takeIf { it > 0L }
                    repository.handleIncomingSms(
                        rawAddress = address,
                        body = body,
                        timestampMillis = timestamp,
                        subscriptionId = subscriptionId,
                        sentTimestampMillis = sent,
                        isRetry = inputData.getBoolean(KEY_IS_RETRY, true)
                    )
                }
                KIND_MMS_PUSH -> {
                    val encoded = inputData.getString(KEY_PDU) ?: return Result.success()
                    val pdu = Base64.decode(encoded, Base64.NO_WRAP)
                    repository.handleIncomingMmsWapPush(pdu, subscriptionId, timestamp)
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount >= MAX_ATTEMPTS) Result.failure() else Result.retry()
        }
    }

    companion object {
        private const val KEY_KIND = "kind"
        private const val KEY_ADDRESS = "address"
        private const val KEY_BODY = "body"
        private const val KEY_TIMESTAMP = "timestamp"
        private const val KEY_SENT_TIMESTAMP = "sent_timestamp"
        private const val KEY_SUBSCRIPTION_ID = "subscription_id"
        private const val KEY_PDU = "pdu"
        private const val KEY_IS_RETRY = "is_retry"
        private const val KIND_SMS = "sms"
        private const val KIND_MMS_PUSH = "mms_push"
        private const val MAX_ATTEMPTS = 5

        // WorkManager input is capped at 10 KB; an SMS body is far smaller, and so is an MMS notification PDU.
        private const val MAX_INPUT_CHARS = 8_000

        fun enqueueSms(
            context: Context,
            address: String,
            body: String,
            timestampMillis: Long,
            subscriptionId: Int,
            sentTimestampMillis: Long?,
            isRetry: Boolean
        ) {
            if (address.length + body.length > MAX_INPUT_CHARS) return
            val data = workDataOf(
                KEY_KIND to KIND_SMS,
                KEY_ADDRESS to address,
                KEY_BODY to body,
                KEY_TIMESTAMP to timestampMillis,
                KEY_SUBSCRIPTION_ID to subscriptionId,
                KEY_SENT_TIMESTAMP to (sentTimestampMillis ?: 0L),
                KEY_IS_RETRY to isRetry
            )
            enqueue(context, data)
        }

        fun enqueueMmsPush(context: Context, pdu: ByteArray, subscriptionId: Int, timestampMillis: Long) {
            val encoded = Base64.encodeToString(pdu, Base64.NO_WRAP)
            if (encoded.length > MAX_INPUT_CHARS) return
            val data = workDataOf(
                KEY_KIND to KIND_MMS_PUSH,
                KEY_PDU to encoded,
                KEY_TIMESTAMP to timestampMillis,
                KEY_SUBSCRIPTION_ID to subscriptionId
            )
            enqueue(context, data)
        }

        private fun enqueue(context: Context, data: androidx.work.Data) {
            runCatching {
                WorkManager.getInstance(context.applicationContext).enqueue(
                    OneTimeWorkRequestBuilder<IncomingMessageRetryWorker>().setInputData(data).build()
                )
            }
        }
    }
}

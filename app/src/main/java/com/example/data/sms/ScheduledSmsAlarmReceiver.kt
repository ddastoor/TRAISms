package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.TraiSmsApp
import com.example.worker.ScheduledSmsWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Non-exported internal BroadcastReceiver triggered by [ScheduledSmsAlarmScheduler]
 * to dispatch due Scheduled SMS/MMS messages on time even during Android Doze.
 */
class ScheduledSmsAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ScheduledSmsAlarmScheduler.ACTION_SCHEDULED_SMS_TRIGGER) return
        val app = context.applicationContext as? TraiSmsApp ?: return

        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    ScheduledSmsWorker.dispatchDueMessages(app)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep receiver resilient; WorkManager safety net will retry if needed.
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }
}

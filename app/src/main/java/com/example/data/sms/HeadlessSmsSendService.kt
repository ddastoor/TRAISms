package com.example.data.sms

import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.telephony.TelephonyManager
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Default SMS Headless Quick-Response Service (`android.intent.action.RESPOND_VIA_MESSAGE`)
 * protected by `android.permission.SEND_RESPOND_VIA_MESSAGE`.
 * Enables system incoming-call quick-reply SMS dispatch.
 */
class HeadlessSmsSendService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeRequests = AtomicInteger(0)
    @Volatile
    private var latestStartId: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        if (intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            if (activeRequests.get() == 0) stopSelf(latestStartId)
            return START_NOT_STICKY
        }

        val dataUri = intent.data
        val recipient = dataUri?.schemeSpecificPart
            ?.substringBefore('?')
            ?.trim()
            .orEmpty()
        val messageText = (intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra("sms_body"))
            ?.trim()
            .orEmpty()

        val app = applicationContext as? TraiSmsApp
        if (recipient.isEmpty() || messageText.isEmpty() || app == null) {
            if (activeRequests.get() == 0) stopSelf(latestStartId)
            return START_NOT_STICKY
        }

        activeRequests.incrementAndGet()
        serviceScope.launch {
            try {
                app.container.smsRepository.sendOutgoingSms(
                    destinationAddress = recipient,
                    body = messageText
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            } finally {
                if (activeRequests.decrementAndGet() <= 0) {
                    stopSelf(latestStartId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

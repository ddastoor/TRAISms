package com.example.data.sms

import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.example.TraiSmsApp
import com.example.domain.classifier.PhoneAndSenderNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Default SMS Headless Quick-Response Service (`android.intent.action.RESPOND_VIA_MESSAGE`)
 * protected by `android.permission.SEND_RESPOND_VIA_MESSAGE`.
 * Enables system incoming-call quick-reply SMS dispatch.
 */
class HeadlessSmsSendService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private var activeRequests = 0
    private var latestStartId: Int = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        synchronized(stateLock) {
            latestStartId = startId
        }
        if (intent?.action != TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            synchronized(stateLock) {
                if (activeRequests == 0) stopSelfResult(latestStartId)
            }
            return START_NOT_STICKY
        }

        val (uriRecipient, uriBody) = PhoneAndSenderNormalizer.parseMessagingUri(intent.data)
        val recipients = uriRecipient
            .split(',', ';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val messageText = (intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getStringExtra("sms_body")
            ?: uriBody)
            ?.trim()
            .orEmpty()
        val subscriptionId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            intent.getIntExtra(
                SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,
                intent.getIntExtra("subscription", -1)
            )
        } else {
            intent.getIntExtra("subscription", -1)
        }

        val app = applicationContext as? TraiSmsApp
        if (recipients.isEmpty() || messageText.isEmpty() || app == null) {
            synchronized(stateLock) {
                if (activeRequests == 0) stopSelfResult(latestStartId)
            }
            return START_NOT_STICKY
        }

        synchronized(stateLock) {
            activeRequests++
        }
        serviceScope.launch {
            try {
                for (recipient in recipients) {
                    app.container.smsRepository.sendOutgoingSms(
                        destinationAddress = recipient,
                        body = messageText,
                        subscriptionId = subscriptionId
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            } finally {
                synchronized(stateLock) {
                    activeRequests = (activeRequests - 1).coerceAtLeast(0)
                    if (activeRequests == 0) {
                        stopSelfResult(latestStartId)
                    }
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

package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionManager
import com.example.TraiSmsApp
import com.example.worker.IncomingMessageRetryWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.Locale

/**
 * MMS WAP Push BroadcastReceiver (`android.provider.Telephony.WAP_PUSH_DELIVER` and non-default
 * fallback `android.provider.Telephony.WAP_PUSH_RECEIVED`) required by Android RoleManager (`ROLE_SMS`)
 * and fallback non-default reception.
 * Protected by `android.permission.BROADCAST_WAP_PUSH` in AndroidManifest.xml.
 * Operates strictly via OS-brokered carrier MMS service in 100% Offline Mode
 * with zero direct app network permissions or HTTP clients.
 */
class MmsWapPushReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        val isDeliverAction = action == Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION
        val isFallbackReceivedAction = action == Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION
        if (!isDeliverAction && !isFallbackReceivedAction) return

        val baseMime = intent.type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (baseMime != "application/vnd.wap.mms-message") return

        val app = context.applicationContext as? TraiSmsApp
        if (isFallbackReceivedAction && app?.container?.systemSmsHelper?.isDefaultSmsApp() == true) {
            return
        }

        val pendingResult: PendingResult? = goAsync()
        if (app == null) {
            runCatching { pendingResult?.finish() }
            return
        }

        val pduBytes = intent.getByteArrayExtra("data")
        val subscriptionId = intent.getIntExtra("subscription", -1).takeIf { it >= 0 }
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)
            } else {
                -1
            }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    if (pduBytes != null && pduBytes.isNotEmpty()) {
                        app.container.smsRepository.handleIncomingMmsWapPush(
                            pduBytes = pduBytes,
                            subscriptionId = subscriptionId,
                            timestampMillis = System.currentTimeMillis()
                        )
                    } else {
                        app.container.smsRepository.handleIncomingSms(
                            rawAddress = "MMS-GATEWAY",
                            body = "[Incoming Multimedia Message (MMS) notification received. Carrier data fetch is disabled in 100% Offline Mode.]",
                            timestampMillis = System.currentTimeMillis(),
                            subscriptionId = subscriptionId,
                            writeToSystemProvider = false
                        )
                    }
                }
            } catch (_: TimeoutCancellationException) {
                // Out of time (a restore or big sync is holding the database): finish in the background, or the
                // MMS notice is gone for good. Safe to repeat: an already-saved notice is recognised.
                if (pduBytes != null && pduBytes.isNotEmpty()) {
                    IncomingMessageRetryWorker.enqueueMmsPush(app, pduBytes, subscriptionId, System.currentTimeMillis())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // E.g. MySms' database can't be opened right now: try again in the background rather than drop it.
                if (pduBytes != null && pduBytes.isNotEmpty()) {
                    IncomingMessageRetryWorker.enqueueMmsPush(app, pduBytes, subscriptionId, System.currentTimeMillis())
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }
}

package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Telephony
import android.telephony.SubscriptionManager
import com.example.TraiSmsApp
import com.example.domain.classifier.PhoneAndSenderNormalizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * SMS BroadcastReceiver (`android.provider.Telephony.SMS_DELIVER` and non-default fallback
 * `android.provider.Telephony.SMS_RECEIVED`).
 * Protected by `android.permission.BROADCAST_SMS` in AndroidManifest.xml.
 * Parses incoming PDUs, reassembles multipart messages per sender, inserts into
 * `Telephony.Sms.Inbox` (when Default SMS) + SQLCipher Room, runs categorization, and posts notification.
 */
class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        val isDeliverAction = action == Telephony.Sms.Intents.SMS_DELIVER_ACTION
        val isFallbackReceivedAction = action == Telephony.Sms.Intents.SMS_RECEIVED_ACTION
        if (!isDeliverAction && !isFallbackReceivedAction) return

        val app = context.applicationContext as? TraiSmsApp
        if (isFallbackReceivedAction && app?.container?.systemSmsHelper?.isDefaultSmsApp() == true) {
            return
        }

        val messages = runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }.getOrNull()
        if (messages.isNullOrEmpty()) return

        val subscriptionId = intent.getIntExtra("subscription", -1).takeIf { it >= 0 }
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)
            } else {
                -1
            }

        // Group multipart PDU fragments by originating address
        val groupedBodies = LinkedHashMap<String, StringBuilder>()
        val groupedTimestamps = HashMap<String, Long>()
        val fallbackNow = System.currentTimeMillis()

        for (pduMsg in messages) {
            if (pduMsg == null) continue
            val sender = (pduMsg.displayOriginatingAddress ?: pduMsg.originatingAddress)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "UNKNOWN"
            val fragment = pduMsg.displayMessageBody ?: pduMsg.messageBody.orEmpty()
            groupedBodies.getOrPut(sender) { StringBuilder() }.append(fragment)
            if (sender !in groupedTimestamps) {
                // The PDU carries the service centre's send time. It is kept as DATE_SENT only: messages queued
                // while the phone was off (or an SMSC with a skewed clock) were otherwise filed hours in the past,
                // and in non-default mode never matched the default app's receive-time copy (duplicates).
                groupedTimestamps[sender] = PhoneAndSenderNormalizer.normalizeEpochMillis(
                    rawTimestamp = pduMsg.timestampMillis,
                    fallbackMillis = fallbackNow
                )
            }
        }

        if (groupedBodies.values.none { it.isNotEmpty() }) return

        val pendingResult: PendingResult? = goAsync()
        if (app == null) {
            runCatching { pendingResult?.finish() }
            return
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    for ((sender, bodyBuilder) in groupedBodies) {
                        val fullBody = bodyBuilder.toString()
                        if (fullBody.isNotEmpty()) {
                            app.container.smsRepository.handleIncomingSms(
                                rawAddress = sender,
                                body = fullBody,
                                timestampMillis = fallbackNow,
                                subscriptionId = subscriptionId,
                                sentTimestampMillis = groupedTimestamps[sender]
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }
}

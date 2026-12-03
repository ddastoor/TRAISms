package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.app.RemoteInput
import com.example.R
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles background SMS notification actions (`Copy OTP`, `Archive`, `Delete`).
 * Registered with `android:exported="false"` in `AndroidManifest.xml`.
 *
 * Note: `Assign Category` uses `PendingIntent.getActivity` directly to `MainActivity`
 * to comply with Android 12+ (`targetSdk 36`) Notification Trampoline restrictions.
 */
class SmsNotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (
            action != SmsNotificationHelper.ACTION_COPY_OTP &&
            action != SmsNotificationHelper.ACTION_ARCHIVE &&
            action != SmsNotificationHelper.ACTION_DELETE &&
            action != SmsNotificationHelper.ACTION_INLINE_REPLY
        ) {
            return
        }

        val threadKey = intent.getStringExtra(SmsNotificationHelper.EXTRA_THREAD_KEY)?.trim()
        val hasNotificationId = intent.hasExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID)
        val notificationId = if (hasNotificationId) {
            intent.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0)
        } else if (!threadKey.isNullOrEmpty()) {
            SmsNotificationHelper.notificationIdForThread(threadKey)
        } else {
            0
        }

        if (action == SmsNotificationHelper.ACTION_INLINE_REPLY) {
            val replyText = RemoteInput.getResultsFromIntent(intent)
                ?.getCharSequence(SmsNotificationHelper.KEY_TEXT_REPLY)
                ?.toString()
                ?.trim()
            if (replyText.isNullOrEmpty()) {
                return
            }
            val rawAddress = intent.getStringExtra(SmsNotificationHelper.EXTRA_RAW_ADDRESS)
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: threadKey
                ?: return
            val app = context.applicationContext as? TraiSmsApp ?: return
            val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
            val subscriptionId = intent.getIntExtra(SmsNotificationHelper.EXTRA_SUBSCRIPTION_ID, -1)
            val pendingResult: PendingResult? = goAsync()

            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val sendResult = app.container.smsRepository.sendOutgoingSms(
                        destinationAddress = rawAddress,
                        body = replyText,
                        replyToMessageId = messageId.takeIf { it > 0L },
                        subscriptionId = subscriptionId
                    )
                    if (sendResult.isSuccess) {
                        val resolvedThreadKey = sendResult.getOrNull() ?: threadKey
                        if (!resolvedThreadKey.isNullOrEmpty()) {
                            app.container.smsRepository.markThreadAsRead(resolvedThreadKey)
                        }
                        if (hasNotificationId || !threadKey.isNullOrEmpty()) {
                            SmsNotificationHelper.cancelNotification(context, notificationId)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                } finally {
                    runCatching { pendingResult?.finish() }
                }
            }
            return
        }

        if (hasNotificationId || !threadKey.isNullOrEmpty()) {
            SmsNotificationHelper.cancelNotification(context, notificationId)
        }

        if (action == SmsNotificationHelper.ACTION_COPY_OTP) {
            val otp = intent.getStringExtra(SmsNotificationHelper.EXTRA_OTP_CODE)?.trim()
            if (!otp.isNullOrEmpty()) {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                val clip = ClipData.newPlainText("OTP", otp)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                }
                clipboard?.setPrimaryClip(clip)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    runCatching {
                        Toast.makeText(
                            context.applicationContext,
                            context.getString(R.string.otp_copied_toast, otp),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                val app = context.applicationContext as? TraiSmsApp
                if (app != null) {
                    val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
                    val pendingResult: PendingResult? = goAsync()
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        try {
                            val settings = runCatching {
                                app.container.settingsStore.getSettingsSnapshot()
                            }.getOrNull()
                            if (settings?.autoClearOtpClipboard == true) {
                                OtpClipboardHelper.scheduleAutoClear(context.applicationContext, otp)
                            }
                            if (settings?.markOtpReadOnCopy != false) {
                                if (messageId > 0L) {
                                    app.container.smsRepository.markMessageAsRead(messageId)
                                } else if (!threadKey.isNullOrEmpty()) {
                                    app.container.smsRepository.markThreadAsRead(threadKey)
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
            return
        }

        val app = context.applicationContext as? TraiSmsApp ?: return
        val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
        val pendingResult: PendingResult? = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                when (action) {
                    SmsNotificationHelper.ACTION_ARCHIVE -> {
                        app.container.smsRepository.archiveNotificationMessage(
                            messageId = messageId,
                            fallbackThreadKey = threadKey
                        )
                    }
                    SmsNotificationHelper.ACTION_DELETE -> {
                        app.container.smsRepository.deleteNotificationMessage(
                            messageId = messageId,
                            fallbackThreadKey = threadKey
                        )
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

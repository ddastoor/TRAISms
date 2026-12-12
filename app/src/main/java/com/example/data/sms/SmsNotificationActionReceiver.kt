package com.example.data.sms

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.widget.Toast
import androidx.core.app.RemoteInput
import com.example.R
import com.example.TraiSmsApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Handles background SMS notification actions (`Copy OTP`, `Archive`, `Delete`, `Inline Reply`).
 * Registered with `android:exported="false"` in `AndroidManifest.xml`.
 *
 * Note: `Assign Category` uses `PendingIntent.getActivity` directly to `MainActivity`
 * to comply with Android 12+ (`targetSdk 36`) Notification Trampoline restrictions.
 */
class SmsNotificationActionReceiver : BroadcastReceiver() {

    private fun copyOtpToClipboard(context: Context, otp: String) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val clip = ClipData.newPlainText("OTP", otp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard?.setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    Toast.makeText(
                        context.applicationContext,
                        context.getString(R.string.otp_copied_toast, otp),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun postToastOnMain(context: Context, message: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching {
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * The user swiped a message notification away. Only when they turned on "Swiping a notification away marks it
     * read" does this mark that message (or, without an id, the thread) read; marking read reveals nothing, so it
     * also works while App Lock is on.
     */
    private fun handleNotificationDismissed(context: Context, intent: Intent) {
        val app = context.applicationContext as? TraiSmsApp ?: return
        val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
        val threadKey = intent.getStringExtra(SmsNotificationHelper.EXTRA_THREAD_KEY)?.trim()
        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    val enabled = runCatching {
                        app.container.settingsStore.getSettingsSnapshot().notificationSwipeMarksRead
                    }.getOrDefault(false)
                    if (!enabled) return@withTimeout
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

    /** Android Auto / Wear OS "Mark as read": marks the message read and clears its notification. */
    private fun handleMarkRead(context: Context, intent: Intent) {
        val app = context.applicationContext as? TraiSmsApp ?: return
        val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
        val threadKey = intent.getStringExtra(SmsNotificationHelper.EXTRA_THREAD_KEY)?.trim()
        if (intent.hasExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID)) {
            SmsNotificationHelper.cancelNotification(context, intent.getIntExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID, 0))
        }
        val pendingResult: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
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

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (
            action != SmsNotificationHelper.ACTION_COPY_OTP &&
            action != SmsNotificationHelper.ACTION_ARCHIVE &&
            action != SmsNotificationHelper.ACTION_DELETE &&
            action != SmsNotificationHelper.ACTION_INLINE_REPLY &&
            action != SmsNotificationHelper.ACTION_DISMISSED &&
            action != SmsNotificationHelper.ACTION_MARK_READ
        ) {
            return
        }

        if (action == SmsNotificationHelper.ACTION_DISMISSED) {
            handleNotificationDismissed(context, intent)
            return
        }
        if (action == SmsNotificationHelper.ACTION_MARK_READ) {
            handleMarkRead(context, intent)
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
                ?: run {
                    if (hasNotificationId) SmsNotificationHelper.cancelNotification(context, notificationId)
                    return
                }
            val app = context.applicationContext as? TraiSmsApp ?: return
            val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
            val subscriptionId = intent.getIntExtra(SmsNotificationHelper.EXTRA_SUBSCRIPTION_ID, -1)
            val pendingResult: PendingResult? = goAsync()

            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    withTimeout(8_500L) {
                        val appLockEnabled = runCatching {
                            app.container.settingsStore.getSettingsSnapshot().appLockEnabled
                        }.getOrDefault(true)
                        if (appLockEnabled) {
                            if (hasNotificationId || !threadKey.isNullOrEmpty()) {
                                SmsNotificationHelper.cancelNotification(context, notificationId)
                            }
                            postToastOnMain(context, "Unlock MySms to reply")
                            return@withTimeout
                        }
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
                        } else {
                            if (hasNotificationId || !threadKey.isNullOrEmpty()) {
                                SmsNotificationHelper.cancelNotification(context, notificationId)
                            }
                            postToastOnMain(context, "Reply failed — open MySms to retry")
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    // MySms was busy (a restore or big sync): don't leave the reply spinning in the shade, where a
                    // second reply could send it twice. The chat shows whether it went.
                    if (hasNotificationId || !threadKey.isNullOrEmpty()) {
                        SmsNotificationHelper.cancelNotification(context, notificationId)
                    }
                    postToastOnMain(context, "Reply may not have been sent — open MySms to check")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    if (hasNotificationId || !threadKey.isNullOrEmpty()) {
                        SmsNotificationHelper.cancelNotification(context, notificationId)
                    }
                    postToastOnMain(context, "Reply failed — open MySms to retry")
                } finally {
                    runCatching { pendingResult?.finish() }
                }
            }
            return
        }

        // Archive/Delete are refused while App Lock is on ("Unlock MySms to ..."), so don't dismiss the alert
        // first: that lost the notification while the action itself never ran.
        val isLockGuardedAction = action == SmsNotificationHelper.ACTION_ARCHIVE ||
            action == SmsNotificationHelper.ACTION_DELETE
        val keepForAppLock = isLockGuardedAction && isAppLockEnabledForAction(context)
        if ((hasNotificationId || !threadKey.isNullOrEmpty()) && !keepForAppLock) {
            SmsNotificationHelper.cancelNotification(context, notificationId)
        }

        if (action == SmsNotificationHelper.ACTION_COPY_OTP) {
            val otp = intent.getStringExtra(SmsNotificationHelper.EXTRA_OTP_CODE)?.trim()
            if (!otp.isNullOrEmpty()) {
                val app = context.applicationContext as? TraiSmsApp
                val cachedLocked = app?.container?.settingsStore?.cachedAppLockEnabledOrNull()
                if (cachedLocked == true) {
                    return
                }
                val copiedSynchronously = cachedLocked == false || app == null
                if (copiedSynchronously) {
                    copyOtpToClipboard(context, otp)
                }
                if (app != null) {
                    val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
                    val pendingResult: PendingResult? = goAsync()
                    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                        try {
                            withTimeout(8_500L) {
                                val settings = runCatching {
                                    app.container.settingsStore.getSettingsSnapshot()
                                }.getOrNull()
                                if (settings == null || settings.appLockEnabled) {
                                    return@withTimeout
                                }
                                if (!copiedSynchronously) {
                                    copyOtpToClipboard(context, otp)
                                }
                                if (settings.autoClearOtpClipboard) {
                                    OtpClipboardHelper.scheduleAutoClear(context.applicationContext, otp)
                                }
                                if (settings.markOtpReadOnCopy) {
                                    if (messageId > 0L) {
                                        app.container.smsRepository.markMessageAsRead(messageId)
                                    } else if (!threadKey.isNullOrEmpty()) {
                                        app.container.smsRepository.markThreadAsRead(threadKey)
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
            return
        }

        val app = context.applicationContext as? TraiSmsApp ?: return
        val messageId = intent.getLongExtra(SmsNotificationHelper.EXTRA_MESSAGE_ID, -1L)
        val pendingResult: PendingResult? = goAsync()

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                withTimeout(8_500L) {
                    val appLockEnabled = runCatching {
                        app.container.settingsStore.getSettingsSnapshot().appLockEnabled
                    }.getOrDefault(true)
                    if (appLockEnabled) {
                        val verb = when (action) {
                            SmsNotificationHelper.ACTION_ARCHIVE -> "archive"
                            SmsNotificationHelper.ACTION_DELETE -> "delete"
                            else -> "continue"
                        }
                        postToastOnMain(context, "Unlock MySms to $verb")
                        return@withTimeout
                    }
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
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    /**
     * App Lock state for Archive/Delete. In a cold process the settings cache is empty, so read the (encrypted)
     * settings with a short bound instead of guessing; when it can't be read, fail safe and keep the notification.
     */
    private fun isAppLockEnabledForAction(context: Context): Boolean {
        val store = (context.applicationContext as? TraiSmsApp)?.container?.settingsStore ?: return false
        store.cachedAppLockEnabledOrNull()?.let { return it }
        return runBlocking {
            withTimeoutOrNull(APP_LOCK_READ_TIMEOUT_MS) { runCatching { store.getSettingsSnapshot().appLockEnabled }.getOrNull() }
        } ?: true
    }

    private companion object {
        const val APP_LOCK_READ_TIMEOUT_MS = 1_500L
    }
}

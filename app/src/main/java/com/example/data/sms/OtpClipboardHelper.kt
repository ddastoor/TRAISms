package com.example.data.sms

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline OTP clipboard helper providing Android 13+ sensitive clip masking
 * and an optional cancellable auto-clear timer (60 seconds by default) that
 * also clears reliably in the background on Android 10-16 when no other clip
 * replaced the OTP.
 */
object OtpClipboardHelper {

    const val DEFAULT_AUTO_CLEAR_DELAY_MS: Long = 60_000L

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val jobLock = Any()

    @Volatile
    private var pendingClearJob: Job? = null

    fun copyOtpToClipboard(
        context: Context,
        otpCode: String,
        autoClear: Boolean = false,
        clearDelayMs: Long = DEFAULT_AUTO_CLEAR_DELAY_MS,
        scopeOverride: CoroutineScope? = null
    ) {
        val trimmedOtp = otpCode.trim()
        if (trimmedOtp.isEmpty()) return

        val appContext = context.applicationContext ?: context
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText("OTP", trimmedOtp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        runCatching { clipboard.setPrimaryClip(clip) }

        synchronized(jobLock) {
            pendingClearJob?.cancel()
            pendingClearJob = null
        }

        if (autoClear) {
            scheduleAutoClear(
                context = appContext,
                copiedOtp = trimmedOtp,
                delayMs = clearDelayMs,
                scopeOverride = scopeOverride
            )
        }
    }

    fun scheduleAutoClear(
        context: Context,
        copiedOtp: String,
        delayMs: Long = DEFAULT_AUTO_CLEAR_DELAY_MS,
        scopeOverride: CoroutineScope? = null
    ): Job {
        val appContext = context.applicationContext ?: context
        val trimmedOtp = copiedOtp.trim()
        val targetScope = scopeOverride ?: defaultScope
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipReplacedAfterSchedule = AtomicBoolean(false)
        val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
            // The change event for our own setPrimaryClip() can arrive after this listener is registered (while an
            // earlier OTP's listener keeps the service listener alive). Only a clip that is no longer this OTP
            // means the user replaced it; otherwise the background auto-clear would be skipped and the OTP kept.
            val current = runCatching {
                clipboard?.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString()?.trim()
            }.getOrNull()
            if (current != null && current != trimmedOtp) {
                clipReplacedAfterSchedule.set(true)
            }
        }
        if (clipboard != null) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                runCatching { clipboard.addPrimaryClipChangedListener(clipListener) }
            } else {
                mainHandler.post { runCatching { clipboard.addPrimaryClipChangedListener(clipListener) } }
            }
        }
        val job = targetScope.launch {
            try {
                delay(delayMs.coerceAtLeast(0L))
                clearClipboardIfMatches(
                    context = appContext,
                    expectedOtp = trimmedOtp,
                    allowBackgroundClearWhenUnchanged = !clipReplacedAfterSchedule.get()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Keep clipboard auto-clear resilient across OEM clipboard restrictions
            } finally {
                if (clipboard != null) {
                    if (Looper.myLooper() == Looper.getMainLooper()) {
                        runCatching { clipboard.removePrimaryClipChangedListener(clipListener) }
                    } else {
                        mainHandler.post { runCatching { clipboard.removePrimaryClipChangedListener(clipListener) } }
                    }
                }
            }
        }
        synchronized(jobLock) {
            pendingClearJob?.cancel()
            pendingClearJob = job
        }
        return job
    }

    internal fun clearClipboardIfMatches(
        context: Context,
        expectedOtp: String,
        allowBackgroundClearWhenUnchanged: Boolean = false
    ): Boolean {
        val expected = expectedOtp.trim()
        if (expected.isEmpty()) return false

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val primary = runCatching { clipboard.primaryClip }.getOrNull()
        if (primary == null) {
            // Android 10+ returns null primaryClip while app lacks focus; clear if our OTP was not overwritten
            if (allowBackgroundClearWhenUnchanged && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return runCatching {
                    clipboard.clearPrimaryClip()
                    true
                }.getOrDefault(false)
            }
            return false
        }
        if (primary.itemCount <= 0) return false
        val currentText = runCatching {
            primary.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        }.getOrNull()
        if (currentText != expected) return false

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                clipboard.clearPrimaryClip()
                true
            }.getOrElse {
                runCatching {
                    clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                    true
                }.getOrDefault(false)
            }
        } else {
            runCatching {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
                true
            }.getOrDefault(false)
        }
    }
}

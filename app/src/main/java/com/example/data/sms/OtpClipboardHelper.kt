package com.example.data.sms

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Offline OTP clipboard helper providing Android 13+ sensitive clip masking
 * and an optional cancellable auto-clear timer (60 seconds by default).
 */
object OtpClipboardHelper {

    const val DEFAULT_AUTO_CLEAR_DELAY_MS: Long = 60_000L

    private val defaultScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        clipboard.setPrimaryClip(clip)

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
        val job = targetScope.launch {
            delay(delayMs.coerceAtLeast(0L))
            clearClipboardIfMatches(appContext, trimmedOtp)
        }
        synchronized(jobLock) {
            pendingClearJob?.cancel()
            pendingClearJob = job
        }
        return job
    }

    internal fun clearClipboardIfMatches(context: Context, expectedOtp: String): Boolean {
        val expected = expectedOtp.trim()
        if (expected.isEmpty()) return false

        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        val primary = clipboard.primaryClip ?: return false
        if (primary.itemCount <= 0) return false
        val currentText = primary.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        if (currentText != expected) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { clipboard.clearPrimaryClip() }
                .onFailure { clipboard.setPrimaryClip(ClipData.newPlainText("", "")) }
        } else {
            clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
        return true
    }
}

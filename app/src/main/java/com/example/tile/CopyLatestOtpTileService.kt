package com.example.tile

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.TraiSmsApp
import com.example.data.crypto.AppSettings
import com.example.data.sms.OtpClipboardHelper
import com.example.widget.TraiSmsWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 100% offline Android Quick Settings Tile for 1-tap copying of the latest active OTP.
 *
 * Security guarantees:
 * - Redacts OTP digits whenever device lockscreen is locked (`isLocked`) OR Biometric App Lock
 *   is enabled (`settings.appLockEnabled`).
 * - Excludes Locked Vault conversations and Blocked Senders.
 * - Uses `OtpClipboardHelper` (Android 13+ `EXTRA_IS_SENSITIVE` masking + optional auto-clear).
 */
class CopyLatestOtpTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var isListening = false

    override fun onStartListening() {
        super.onStartListening()
        isListening = true
        // SystemUI shows the last cached tile state until the async refresh below finishes; on the lock screen
        // that must never be the previous plaintext OTP.
        if (runCatching { isLocked }.getOrDefault(true)) applyRedactedNow()
        refreshTile()
    }

    override fun onStopListening() {
        isListening = false
        // Leave a redacted tile in SystemUI's cache so the next pull-down (possibly on the lock screen) can't show
        // the last OTP.
        applyRedactedNow()
        super.onStopListening()
    }

    private fun applyRedactedNow() {
        val tile = qsTile ?: return
        tile.state = android.service.quicksettings.Tile.STATE_INACTIVE
        tile.label = "Copy OTP"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = "Unlock to copy"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = "Unlock to copy"
        }
        runCatching { tile.updateTile() }
    }

    override fun onClick() {
        super.onClick()
        val locked = runCatching { isLocked }.getOrDefault(true)
        if (locked) {
            runCatching { unlockAndRun { performCopyLatestOtp() } }
        } else {
            performCopyLatestOtp()
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun performCopyLatestOtp() {
        val app = applicationContext as? TraiSmsApp ?: return
        tileScope.launch {
            runCatching {
                val settings = app.container.settingsStore.getSettingsSnapshot()
                if (settings.appLockEnabled) {
                    applyTileState(
                        QuickSettingsTileController.loadCopyOtpTileState(
                            database = app.container.database,
                            settings = settings,
                            isDeviceLocked = false
                        )
                    )
                    showToast("Unlock MySms to copy OTP")
                    return@launch
                }

                val uiState = QuickSettingsTileController.loadCopyOtpTileState(
                    database = app.container.database,
                    settings = settings,
                    isDeviceLocked = false
                )
                val otpCode = uiState.otpCode
                if (otpCode.isNullOrBlank()) {
                    applyTileState(uiState)
                    showToast("No recent OTP to copy")
                    return@launch
                }

                OtpClipboardHelper.copyOtpToClipboard(
                    context = app,
                    otpCode = otpCode,
                    autoClear = settings.autoClearOtpClipboard
                )
                if (settings.markOtpReadOnCopy) {
                    runCatching {
                        val msgId = uiState.messageId
                        val threadKey = uiState.threadKey
                        if (msgId != null && msgId > 0L) {
                            app.container.smsRepository.markMessageAsRead(msgId)
                        } else if (!threadKey.isNullOrBlank()) {
                            app.container.smsRepository.markThreadAsRead(threadKey)
                        }
                    }
                }
                TraiSmsWidgetUpdater.requestUpdate(app)
                applyTileState(uiState)
                val toastText = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    "OTP copied"
                } else {
                    "OTP $otpCode copied"
                }
                showToast(toastText)
            }
        }
    }

    private fun refreshTile() {
        val app = applicationContext as? TraiSmsApp ?: return
        val deviceLocked = runCatching { isLocked }.getOrDefault(true)
        tileScope.launch {
            runCatching {
                val settings = app.container.settingsStore.getSettingsSnapshot()
                val uiState = QuickSettingsTileController.loadCopyOtpTileState(
                    database = app.container.database,
                    settings = settings,
                    isDeviceLocked = deviceLocked
                )
                applyTileState(uiState)
            }.onFailure {
                // Fail closed on settings/DB errors so plaintext OTPs are never exposed
                applyTileState(
                    CopyOtpTileUiState(
                        tileState = android.service.quicksettings.Tile.STATE_INACTIVE,
                        label = "Copy OTP",
                        subtitle = "Unlock to copy",
                        isRedacted = true
                    )
                )
            }
        }
    }

    private fun applyTileState(uiState: CopyOtpTileUiState) {
        Handler(Looper.getMainLooper()).post {
            // A refresh finishing after the panel closed must not re-cache a plaintext OTP.
            if (!isListening && !uiState.isRedacted) return@post
            val tile = qsTile ?: return@post
            tile.state = uiState.tileState
            tile.label = uiState.label
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = uiState.subtitle
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tile.stateDescription = uiState.subtitle
            }
            runCatching { tile.updateTile() }
        }
    }

    private fun showToast(text: String) {
        Handler(Looper.getMainLooper()).post {
            runCatching {
                Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
            }
        }
    }
}

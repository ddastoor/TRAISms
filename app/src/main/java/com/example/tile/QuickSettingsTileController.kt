package com.example.tile

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.crypto.AppSettings
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.db.TraiSmsDatabase
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.security.PrivacyAndFocusPolicy

data class QuietModeTileUiState(
    val tileState: Int,
    val label: String,
    val subtitle: String,
    val isActive: Boolean
)

data class CopyOtpTileUiState(
    val tileState: Int,
    val label: String,
    val subtitle: String,
    val otpCode: String? = null,
    val messageId: Long? = null,
    val threadKey: String? = null,
    val isRedacted: Boolean = false
)

enum class AddTileRequestOutcome {
    ADDED,
    ALREADY_ADDED,
    DENIED_OR_CANCELLED,
    UNSUPPORTED_API
}

/**
 * 100% offline deterministic controller backing TRAISms Android Quick Settings Tiles:
 * - Quiet Mode toggle tile (manual & scheduled Quiet Hours aware)
 * - Copy Latest OTP tile (strictly respects Biometric App Lock, lockscreen state,
 *   Locked Vault isolation, and Blocked Senders)
 */
object QuickSettingsTileController {

    fun computeQuietModeState(
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): QuietModeTileUiState {
        val active = PrivacyAndFocusPolicy.isQuietModeActive(settings, nowMillis)
        val subtitle = when {
            settings.manualQuietModeEnabled -> "Manual ON"
            active -> "Scheduled ON"
            settings.quietHoursEnabled -> PrivacyAndFocusPolicy.formatQuietWindowLabel(
                settings.quietHoursStartHour,
                settings.quietHoursStartMinute,
                settings.quietHoursEndHour,
                settings.quietHoursEndMinute
            )
            else -> "Off"
        }
        return QuietModeTileUiState(
            tileState = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
            label = "TRAI Quiet",
            subtitle = subtitle,
            isActive = active
        )
    }

    /**
     * Toggles Quiet Mode deterministically:
     * - If Manual Quiet Mode is ON -> turns it OFF.
     * - Else if Scheduled Quiet Hours are currently active -> pauses Quiet Hours so tapping
     *   an active tile always silences Quiet Mode cleanly.
     * - Else -> turns Manual Quiet Mode ON.
     */
    suspend fun toggleQuietMode(
        settingsStore: EncryptedSettingsStore,
        nowMillis: Long = System.currentTimeMillis()
    ): AppSettings {
        var updated = settingsStore.getSettingsSnapshot()
        settingsStore.updateSettings { current ->
            val next = computeNextQuietModeSettings(current, nowMillis)
            updated = next
            next
        }
        return updated
    }

    internal fun computeNextQuietModeSettings(
        current: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): AppSettings {
        val scheduledActiveNow = PrivacyAndFocusPolicy.isQuietModeActive(
            current.copy(manualQuietModeEnabled = false),
            nowMillis
        )
        return when {
            current.manualQuietModeEnabled && scheduledActiveNow ->
                current.copy(manualQuietModeEnabled = false, quietHoursEnabled = false)
            current.manualQuietModeEnabled ->
                current.copy(manualQuietModeEnabled = false)
            scheduledActiveNow ->
                current.copy(quietHoursEnabled = false, manualQuietModeEnabled = false)
            else ->
                current.copy(manualQuietModeEnabled = true)
        }
    }

    suspend fun loadCopyOtpTileState(
        database: TraiSmsDatabase,
        settings: AppSettings,
        isDeviceLocked: Boolean
    ): CopyOtpTileUiState {
        if (settings.appLockEnabled || isDeviceLocked) {
            val subtitle = if (settings.appLockEnabled) "App Lock ON" else "Unlock to copy"
            return CopyOtpTileUiState(
                tileState = Tile.STATE_INACTIVE,
                label = "Copy OTP",
                subtitle = subtitle,
                isRedacted = true
            )
        }

        val hiddenKeysResult = runCatching {
            val locked = database.lockedThreadDao().getAllLockedThreads().map { it.threadKey }
            val blocked = database.blockedSenderDao().getAllBlockedSenders().map { it.threadKey }
            (locked + blocked).toHashSet()
        }
        if (hiddenKeysResult.isFailure) {
            return CopyOtpTileUiState(
                tileState = Tile.STATE_INACTIVE,
                label = "Copy OTP",
                subtitle = "Unlock to copy",
                isRedacted = true
            )
        }
        val hiddenKeys = hiddenKeysResult.getOrDefault(emptySet())

        val latestOtp = runCatching {
            database.smsDao().getLatestActiveOtpMessage()
                ?.takeUnless { it.threadKey in hiddenKeys }
        }.getOrNull()

        val code = latestOtp?.extractedOtp?.trim()?.takeIf { it.isNotEmpty() }
        if (latestOtp == null || code == null) {
            return CopyOtpTileUiState(
                tileState = Tile.STATE_INACTIVE,
                label = "Copy OTP",
                subtitle = "No recent OTP"
            )
        }

        val sender = latestOtp.contactName?.takeIf { it.isNotBlank() }
            ?: PhoneAndSenderNormalizer.formatDisplaySender(latestOtp.rawAddress)
        val compactSender = sender.take(12).trim()
        val subtitle = if (compactSender.isNotEmpty()) "$compactSender • $code" else "OTP $code"

        return CopyOtpTileUiState(
            tileState = Tile.STATE_ACTIVE,
            label = "Copy OTP",
            subtitle = subtitle,
            otpCode = code,
            messageId = latestOtp.id,
            threadKey = latestOtp.threadKey,
            isRedacted = false
        )
    }
}

/**
 * Lightweight, OEM-safe helper for refreshing Quick Settings tiles and invoking Android 13+
 * `StatusBarManager.requestAddTileService` directly from Settings.
 */
object QuickSettingsTileUpdater {

    fun requestQuietModeTileUpdate(context: Context) {
        val appContext = context.applicationContext ?: context
        runCatching {
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext, QuietModeTileService::class.java)
            )
        }
    }

    fun requestCopyOtpTileUpdate(context: Context) {
        val appContext = context.applicationContext ?: context
        runCatching {
            TileService.requestListeningState(
                appContext,
                ComponentName(appContext, CopyLatestOtpTileService::class.java)
            )
        }
    }

    fun requestAllTilesUpdate(context: Context) {
        requestQuietModeTileUpdate(context)
        requestCopyOtpTileUpdate(context)
    }

    fun requestAddQuietModeTile(
        context: Context,
        onResult: (AddTileRequestOutcome) -> Unit
    ) {
        requestAddTileInternal(
            context = context,
            tileClass = QuietModeTileService::class.java,
            label = context.getString(R.string.qs_tile_quiet_mode_label),
            iconResId = R.drawable.ic_qs_quiet_mode,
            onResult = onResult
        )
    }

    fun requestAddCopyOtpTile(
        context: Context,
        onResult: (AddTileRequestOutcome) -> Unit
    ) {
        requestAddTileInternal(
            context = context,
            tileClass = CopyLatestOtpTileService::class.java,
            label = context.getString(R.string.qs_tile_copy_otp_label),
            iconResId = R.drawable.ic_qs_copy_otp,
            onResult = onResult
        )
    }

    private fun requestAddTileInternal(
        context: Context,
        tileClass: Class<out TileService>,
        label: String,
        iconResId: Int,
        onResult: (AddTileRequestOutcome) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            onResult(AddTileRequestOutcome.UNSUPPORTED_API)
            return
        }
        val statusBarManager = context.getSystemService(StatusBarManager::class.java)
        if (statusBarManager == null) {
            onResult(AddTileRequestOutcome.UNSUPPORTED_API)
            return
        }
        runCatching {
            statusBarManager.requestAddTileService(
                ComponentName(context, tileClass),
                label,
                Icon.createWithResource(context, iconResId),
                ContextCompat.getMainExecutor(context)
            ) { code ->
                val outcome = when (code) {
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> AddTileRequestOutcome.ADDED
                    StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> AddTileRequestOutcome.ALREADY_ADDED
                    else -> AddTileRequestOutcome.DENIED_OR_CANCELLED
                }
                onResult(outcome)
            }
        }.onFailure {
            onResult(AddTileRequestOutcome.UNSUPPORTED_API)
        }
    }
}

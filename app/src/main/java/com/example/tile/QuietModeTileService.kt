package com.example.tile

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.widget.Toast
import com.example.TraiSmsApp
import com.example.data.crypto.AppSettings
import com.example.domain.security.PrivacyAndFocusPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 100% offline Android Quick Settings Tile that toggles TRAISms Quiet Mode
 * (silencing non-VIP alerts while VIP, Government alerts, and optional OTPs break through).
 */
class QuietModeTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val locked = runCatching { isLocked }.getOrDefault(true)
        if (locked) {
            runCatching { unlockAndRun { performToggleQuietMode() } }
        } else {
            performToggleQuietMode()
        }
    }

    private fun performToggleQuietMode() {
        val app = applicationContext as? TraiSmsApp ?: return
        tileScope.launch {
            runCatching {
                val updated = QuickSettingsTileController.toggleQuietMode(app.container.settingsStore)
                val uiState = QuickSettingsTileController.computeQuietModeState(updated)
                applyTileState(uiState)
                val toastText = if (PrivacyAndFocusPolicy.isQuietModeActive(updated)) {
                    "TRAISms Quiet Mode ON (VIP & Gov bypass)"
                } else {
                    "TRAISms Quiet Mode OFF"
                }
                showToast(toastText)
            }
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun refreshTile() {
        val app = applicationContext as? TraiSmsApp ?: return
        tileScope.launch {
            runCatching {
                val settings = app.container.settingsStore.getSettingsSnapshot()
                applyTileState(QuickSettingsTileController.computeQuietModeState(settings))
            }.onFailure {
                applyTileState(QuickSettingsTileController.computeQuietModeState(AppSettings()))
            }
        }
    }

    private fun applyTileState(uiState: QuietModeTileUiState) {
        Handler(Looper.getMainLooper()).post {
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

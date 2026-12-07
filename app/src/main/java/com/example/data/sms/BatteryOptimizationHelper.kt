package com.example.data.sms

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

enum class BatteryOptimizationStatus {
    UNRESTRICTED,
    OPTIMIZED_OR_RESTRICTED,
    UNKNOWN
}

/**
 * 100% offline, zero-extra-permission helper to inspect TRAISms's Android battery optimization
 * state (`PowerManager.isIgnoringBatteryOptimizations`) and open the OS battery optimization
 * settings with multi-OEM App Info fallback (Pixel, Samsung One UI, Xiaomi HyperOS, OnePlus, Vivo).
 */
object BatteryOptimizationHelper {

    fun getStatus(context: Context): BatteryOptimizationStatus {
        val powerManager = runCatching {
            context.getSystemService(PowerManager::class.java)
        }.getOrNull() ?: return BatteryOptimizationStatus.UNKNOWN

        val ignoring = runCatching {
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrNull() ?: return BatteryOptimizationStatus.UNKNOWN

        return if (ignoring) {
            BatteryOptimizationStatus.UNRESTRICTED
        } else {
            BatteryOptimizationStatus.OPTIMIZED_OR_RESTRICTED
        }
    }

    fun buildBatteryOptimizationListIntent(context: Context): Intent {
        return Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun buildAppDetailsFallbackIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun openBatteryOptimizationSettings(context: Context): Boolean {
        val primary = buildBatteryOptimizationListIntent(context)
        if (runCatching { context.startActivity(primary); true }.getOrDefault(false)) {
            return true
        }
        val fallback = buildAppDetailsFallbackIntent(context)
        return runCatching { context.startActivity(fallback); true }.getOrDefault(false)
    }
}

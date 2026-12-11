package com.example.data.sms

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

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

    // Makers whose battery managers keep sideloaded apps from starting in the background (after a reboot or swipe-away)
    // until "Autostart" / "Allow background activity" is switched on; Android's battery-optimization flag alone isn't
    // enough there.
    private val autostartManufacturers = setOf(
        "xiaomi", "redmi", "poco", "oppo", "realme", "oneplus", "vivo", "iqoo", "huawei", "honor", "samsung", "asus",
        "tecno", "infinix", "itel", "meizu"
    )

    private val autostartScreens = listOf(
        ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
        ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
        ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
        ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
        ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
        ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
        ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")
    )

    fun hasOemAutostartSetting(manufacturer: String = Build.MANUFACTURER): Boolean =
        manufacturer.trim().lowercase(Locale.ROOT) in autostartManufacturers

    /**
     * Opens the maker's Autostart / background-start screen, trying each known one in turn (no package queries: a
     * missing screen just throws and the next is tried), then falls back to App info.
     */
    fun openOemAutostartSettings(context: Context): Boolean {
        for (component in autostartScreens) {
            val intent = Intent().setComponent(component).apply {
                if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return runCatching { context.startActivity(buildAppDetailsFallbackIntent(context)); true }.getOrDefault(false)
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

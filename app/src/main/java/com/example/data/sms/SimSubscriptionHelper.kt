package com.example.data.sms

import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.annotation.VisibleForTesting

data class SimSlotInfo(
    val subscriptionId: Int,
    val simSlotIndex: Int,
    val displayName: String,
    val carrierName: String
) {
    val shortLabel: String get() = "SIM ${simSlotIndex + 1}"
    val pillLabel: String
        get() {
            val label = carrierName.ifBlank { displayName }.trim()
            return if (label.isNotEmpty()) "$shortLabel · $label" else shortLabel
        }
}

/**
 * Safely queries active SIM subscriptions without requiring `READ_PHONE_STATE`: the full
 * [SubscriptionManager] list when the platform allows it, otherwise (Android 10+) the permission-free
 * per-slot subscription ids, falling back cleanly to an empty list on single-SIM / emulator setups.
 */
object SimSubscriptionHelper {

    @VisibleForTesting
    internal var testSimSlotsOverride: List<SimSlotInfo>? = null

    fun getActiveSimSlots(context: Context): List<SimSlotInfo> {
        testSimSlotsOverride?.let { return it }
        val fullList = queryWithSubscriptionInfo(context)
        // Without READ_PHONE_STATE (MySms does not ask for it) the full list is empty; Android 10+ can still tell
        // which SIM slots hold a ready SIM and their subscription ids without any permission.
        return fullList.ifEmpty { queryPermissionFree(context) }
    }

    private fun queryPermissionFree(context: Context): List<SimSlotInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        return try {
            val appContext = context.applicationContext
            val telephony = appContext.getSystemService(TelephonyManager::class.java) ?: return emptyList()
            val subManager = appContext.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
            val slotCount = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                telephony.activeModemCount
            } else {
                @Suppress("DEPRECATION")
                telephony.phoneCount
            }
            (0 until slotCount).mapNotNull { slot ->
                if (telephony.getSimState(slot) != TelephonyManager.SIM_STATE_READY) return@mapNotNull null
                val subId = subscriptionIdForSlot(subManager, slot)
                if (subId == null || subId == SubscriptionManager.INVALID_SUBSCRIPTION_ID) return@mapNotNull null
                val carrier = runCatching {
                    telephony.createForSubscriptionId(subId).simOperatorName
                }.getOrNull().orEmpty().trim()
                SimSlotInfo(
                    subscriptionId = subId,
                    simSlotIndex = slot,
                    displayName = carrier,
                    carrierName = carrier
                )
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun subscriptionIdForSlot(subManager: SubscriptionManager, slot: Int): Int? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            SubscriptionManager.getSubscriptionId(slot)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            subManager.getSubscriptionIds(slot)?.firstOrNull()
        } else {
            null
        }

    private fun queryWithSubscriptionInfo(context: Context): List<SimSlotInfo> {
        return try {
            val subManager = context.applicationContext.getSystemService(SubscriptionManager::class.java)
                ?: return emptyList()
            @Suppress("MissingPermission")
            val activeList = subManager.activeSubscriptionInfoList ?: return emptyList()
            activeList
                .sortedBy { it.simSlotIndex }
                .map { info ->
                    SimSlotInfo(
                        subscriptionId = info.subscriptionId,
                        simSlotIndex = info.simSlotIndex.coerceAtLeast(0),
                        displayName = info.displayName?.toString().orEmpty().trim(),
                        carrierName = info.carrierName?.toString().orEmpty().trim()
                    )
                }
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}

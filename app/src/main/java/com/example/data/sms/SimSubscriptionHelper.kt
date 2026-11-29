package com.example.data.sms

import android.content.Context
import android.telephony.SubscriptionManager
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
 * Safely queries active SIM subscriptions via [SubscriptionManager] without requiring
 * `READ_PHONE_STATE` in `AndroidManifest.xml`, falling back cleanly on `SecurityException`
 * or single-SIM / emulator setups.
 */
object SimSubscriptionHelper {

    @VisibleForTesting
    internal var testSimSlotsOverride: List<SimSlotInfo>? = null

    fun getActiveSimSlots(context: Context): List<SimSlotInfo> {
        testSimSlotsOverride?.let { return it }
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

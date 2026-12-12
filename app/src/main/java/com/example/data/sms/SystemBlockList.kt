package com.example.data.sms

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.BlockedNumberContract
import android.telecom.TelecomManager
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderAddressType

/**
 * Android's own block list (the one the Phone app uses), which the default SMS app may edit. Adding a number blocks
 * its calls as well as its texts. Only real phone numbers are added — business headers can't call.
 */
object SystemBlockList {

    private fun isPhoneNumber(rawAddress: String): Boolean =
        PhoneAndSenderNormalizer.classifySenderType(rawAddress.trim()) == SenderAddressType.FULL_NUMERIC_PHONE

    fun canEdit(context: Context): Boolean =
        runCatching { BlockedNumberContract.canCurrentUserBlockNumbers(context) }.getOrDefault(false)

    /** Adds a phone number. True only if MySms added it now; false if it was already on the list or can't be added. */
    fun block(context: Context, rawAddress: String): Boolean {
        if (!isPhoneNumber(rawAddress) || !canEdit(context)) return false
        return runCatching {
            if (BlockedNumberContract.isBlocked(context, rawAddress.trim())) return@runCatching false
            val values = ContentValues().apply {
                put(BlockedNumberContract.BlockedNumbers.COLUMN_ORIGINAL_NUMBER, rawAddress.trim())
            }
            context.contentResolver.insert(BlockedNumberContract.BlockedNumbers.CONTENT_URI, values) != null
        }.getOrDefault(false)
    }

    /** True if this phone number is on Android's block list. */
    fun isOnList(context: Context, rawAddress: String): Boolean {
        if (!isPhoneNumber(rawAddress) || !canEdit(context)) return false
        return runCatching { BlockedNumberContract.isBlocked(context, rawAddress.trim()) }.getOrDefault(false)
    }

    fun unblock(context: Context, rawAddress: String): Boolean {
        if (!isPhoneNumber(rawAddress) || !canEdit(context)) return false
        return runCatching { BlockedNumberContract.unblock(context, rawAddress.trim()) > 0 }.getOrDefault(false)
    }

    /** Opens the phone's own blocked-numbers screen (where call blocks are managed). */
    fun openSystemBlockedNumbers(context: Context): Boolean {
        val telecom = context.getSystemService(TelecomManager::class.java) ?: return false
        return runCatching {
            val intent = telecom.createManageBlockedNumbersIntent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.isSuccess
    }
}

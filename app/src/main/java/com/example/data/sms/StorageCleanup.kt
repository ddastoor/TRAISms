package com.example.data.sms

/** Promotions older than this many days are offered for cleanup. */
const val STORAGE_PROMO_AGE_DAYS = 30L

/** OTPs older than this many days are offered for cleanup. */
const val STORAGE_OTP_AGE_DAYS = 7L

data class StorageHeavyConversation(
    val threadKey: String,
    val title: String,
    val attachmentBytes: Long,
    val attachmentCount: Int
)

data class StorageCleanupSummary(
    val oldPromotionalCount: Int,
    val oldOtpCount: Int,
    val heavyConversations: List<StorageHeavyConversation>
) {
    val isEmpty: Boolean get() = oldPromotionalCount == 0 && oldOtpCount == 0 && heavyConversations.isEmpty()
}

/** "1.4 MB", "820 KB", "12 bytes". */
fun formatStorageSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes bytes"
}

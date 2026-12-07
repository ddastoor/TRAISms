package com.example.data.sms

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 100% offline notification throttling & duplicate-SMS collapse helpers:
 * - Feature #2: Per-sender 2-minute rapid-fire buzz cooldown (first alert chimes, follow-ups
 *   within 2 minutes stack silently; OTP & Government categories are always exempt).
 * - Feature #4: Identical back-to-back SMS within 60 seconds from the same sender are silenced
 *   for notifications and collapsed in the conversation timeline with an expandable `×N identical` badge.
 */
object NotificationCooldownAndDeduper {

    const val BUZZ_COOLDOWN_MILLIS = 120_000L // 2 minutes
    const val DUPLICATE_WINDOW_MILLIS = 60_000L // 60 seconds

    private const val MAX_TRACKED_SENDERS = 256
    private val whitespaceRegex = Regex("\\s+")

    private val lastAudibleAlertBySender = ConcurrentHashMap<String, Long>()
    private data class RecentNotificationFingerprint(val bodySha256: String, val timestampMillis: Long)
    private val lastNotifiedBodyBySender = ConcurrentHashMap<String, RecentNotificationFingerprint>()

    data class CollapsedMessageItem(
        val primary: SmsMessageEntity,
        val duplicateMessages: List<SmsMessageEntity> = emptyList()
    ) {
        val totalCount: Int get() = 1 + duplicateMessages.size
        val hasDuplicates: Boolean get() = duplicateMessages.isNotEmpty()
    }

    fun normalizeBodyForDedup(body: String): String =
        whitespaceRegex.replace(body.trim(), " ").lowercase(Locale.ROOT)

    private fun pruneStaleCaches(nowMillis: Long) {
        if (lastAudibleAlertBySender.size > MAX_TRACKED_SENDERS) {
            val cutoff = nowMillis - BUZZ_COOLDOWN_MILLIS
            lastAudibleAlertBySender.entries.removeIf { it.value < cutoff }
        }
        if (lastNotifiedBodyBySender.size > MAX_TRACKED_SENDERS) {
            val cutoff = nowMillis - DUPLICATE_WINDOW_MILLIS
            lastNotifiedBodyBySender.entries.removeIf { it.value.timestampMillis < cutoff }
        }
    }

    /**
     * Evaluates whether an incoming notification should be silenced due to either:
     * 1. Identical body received from the same sender within 60s (when [duplicateCollapseEnabled]), OR
     * 2. Per-sender rapid-fire 2-minute buzz cooldown (when [buzzCooldownEnabled] and category is not OTP/GOVERNMENT).
     *
     * Records only SHA-256 digests and timestamps in memory (never retains plaintext SMS/OTP bodies).
     */
    fun shouldSilenceIncomingAlert(
        senderKey: String,
        body: String,
        category: SmsCategory,
        nowMillis: Long = System.currentTimeMillis(),
        buzzCooldownEnabled: Boolean = true,
        duplicateCollapseEnabled: Boolean = true
    ): Boolean {
        pruneStaleCaches(nowMillis)
        val cleanKey = senderKey.trim().uppercase(Locale.ROOT).ifEmpty { "UNKNOWN" }
        val normBody = normalizeBodyForDedup(body)
        val isExemptFromCooldown = category == SmsCategory.OTP || category == SmsCategory.GOVERNMENT

        // 1. Duplicate body suppression within 60s (hashed, never storing plaintext body)
        if (duplicateCollapseEnabled && normBody.isNotEmpty()) {
            val bodyDigest = com.example.data.crypto.BackupCryptoEngine.sha256Hex(normBody)
            val prev = lastNotifiedBodyBySender[cleanKey]
            lastNotifiedBodyBySender[cleanKey] = RecentNotificationFingerprint(bodyDigest, nowMillis)
            if (prev != null &&
                prev.bodySha256 == bodyDigest &&
                nowMillis >= prev.timestampMillis &&
                (nowMillis - prev.timestampMillis) <= DUPLICATE_WINDOW_MILLIS
            ) {
                return true
            }
        }

        // 2. Per-sender rapid-fire 2-minute buzz cooldown (OTP & Government always exempt)
        if (buzzCooldownEnabled && !isExemptFromCooldown) {
            val prevAudible = lastAudibleAlertBySender[cleanKey]
            if (prevAudible != null &&
                nowMillis >= prevAudible &&
                (nowMillis - prevAudible) < BUZZ_COOLDOWN_MILLIS
            ) {
                return true
            }
        }

        lastAudibleAlertBySender[cleanKey] = nowMillis
        return false
    }

    /**
     * Collapses consecutive identical messages from the same direction & sender arriving within
     * [DUPLICATE_WINDOW_MILLIS] (60s) into a single [CollapsedMessageItem] with expandable duplicates.
     * Never collapses messages with MMS attachments or different text bodies.
     */
    fun collapseDuplicateMessages(
        messages: List<SmsMessageEntity>,
        enabled: Boolean,
        attachmentMessageIds: Set<Long> = emptySet()
    ): List<CollapsedMessageItem> {
        if (!enabled || messages.size <= 1) {
            return messages.map { CollapsedMessageItem(it) }
        }
        val result = ArrayList<CollapsedMessageItem>(messages.size)
        var currentPrimary: SmsMessageEntity? = null
        var currentDuplicates = mutableListOf<SmsMessageEntity>()
        var currentNormBody = ""

        fun flushCurrent() {
            currentPrimary?.let { primary ->
                result += CollapsedMessageItem(primary, currentDuplicates.toList())
            }
            currentPrimary = null
            currentDuplicates = mutableListOf()
            currentNormBody = ""
        }

        for (msg in messages) {
            val norm = normalizeBodyForDedup(msg.body)
            val prev = currentPrimary
            val canMerge = prev != null &&
                norm.isNotEmpty() &&
                norm == currentNormBody &&
                msg.isIncoming == prev.isIncoming &&
                msg.threadKey == prev.threadKey &&
                msg.id !in attachmentMessageIds &&
                prev.id !in attachmentMessageIds &&
                kotlin.math.abs(msg.timestampMillis - prev.timestampMillis) <= DUPLICATE_WINDOW_MILLIS

            if (canMerge) {
                currentDuplicates += msg
            } else {
                flushCurrent()
                currentPrimary = msg
                currentNormBody = norm
            }
        }
        flushCurrent()
        return result
    }

    fun resetForTesting() {
        lastAudibleAlertBySender.clear()
        lastNotifiedBodyBySender.clear()
    }
}

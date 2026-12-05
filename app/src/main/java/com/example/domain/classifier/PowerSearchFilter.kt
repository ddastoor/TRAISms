package com.example.domain.classifier

import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import kotlinx.serialization.Serializable
import java.util.Calendar
import java.util.Locale

@Serializable
enum class SearchDateRange(val label: String) {
    ALL("All Time"),
    TODAY("Today"),
    LAST_7_DAYS("Last 7 Days"),
    THIS_MONTH("This Month")
}

@Serializable
data class PowerSearchFilter(
    val unreadOnly: Boolean = false,
    val hasOtp: Boolean = false,
    val hasAmount: Boolean = false,
    val hasLink: Boolean = false,
    val hasAttachments: Boolean = false,
    val starredOnly: Boolean = false,
    val dateRange: SearchDateRange = SearchDateRange.ALL
) {
    fun hasActiveFilters(): Boolean =
        unreadOnly ||
            hasOtp ||
            hasAmount ||
            hasLink ||
            hasAttachments ||
            starredOnly ||
            dateRange != SearchDateRange.ALL
}

object PowerSearchMatcher {

    fun canonicalKey(threadKeyOrAddress: String): String {
        val trimmed = threadKeyOrAddress.trim()
        if (trimmed.isEmpty()) return "UNKNOWN_SENDER"
        if (trimmed.startsWith("NUM_") || trimmed.startsWith("GRP_") || trimmed == "UNKNOWN_SENDER") {
            return trimmed
        }
        return PhoneAndSenderNormalizer.normalizeThreadKey(trimmed)
    }

    fun dateRangeStartMillis(
        dateRange: SearchDateRange,
        nowMillis: Long = System.currentTimeMillis()
    ): Long? = when (dateRange) {
        SearchDateRange.ALL -> null
        SearchDateRange.TODAY -> {
            Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
        SearchDateRange.LAST_7_DAYS -> nowMillis - 7L * 24L * 60L * 60L * 1000L
        SearchDateRange.THIS_MONTH -> {
            Calendar.getInstance().apply {
                timeInMillis = nowMillis
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }

    fun filterActiveThreads(
        allActiveMessages: List<SmsMessageEntity>,
        attachmentMessageIds: Set<Long>,
        starredMessageIds: Set<Long>,
        nicknamesByKey: Map<String, String>,
        pinnedKeys: Set<String>,
        mutedKeys: Set<String>,
        query: String,
        filter: PowerSearchFilter,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ThreadSummary> {
        val activeOnly = allActiveMessages.filter { !it.isArchived && !it.isHiddenReaction }
        if (activeOnly.isEmpty()) return emptyList()

        val q = query.trim().lowercase(Locale.ROOT)
        val minTimestamp = dateRangeStartMillis(filter.dateRange, nowMillis)

        val grouped = activeOnly.groupBy { it.threadKey }
        val results = ArrayList<ThreadSummary>(grouped.size)

        for ((threadKey, rawMsgs) in grouped) {
            val msgs = rawMsgs.sortedWith(
                compareByDescending<SmsMessageEntity> { it.timestampMillis }
                    .thenByDescending { it.id }
            )
            val latestMsg = msgs.first()
            val unreadCount = msgs.count { !it.isRead && it.isIncoming }
            if (filter.unreadOnly && unreadCount <= 0) continue

            val nickname = nicknamesByKey[canonicalKey(threadKey)]
            val senderMatchesQuery = q.isEmpty() ||
                (nickname?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                msgs.any { m ->
                    m.rawAddress.lowercase(Locale.ROOT).contains(q) ||
                        m.rawAddress.replace('_', ' ').replace('-', ' ').lowercase(Locale.ROOT).contains(q) ||
                        PhoneAndSenderNormalizer.formatDisplaySender(m.rawAddress).lowercase(Locale.ROOT).contains(q) ||
                        (m.contactName?.lowercase(Locale.ROOT)?.contains(q) == true)
                }

            val qualifyingMsgs = msgs.filter { m ->
                (!filter.unreadOnly || (!m.isRead && m.isIncoming)) &&
                    (!filter.hasOtp || !m.extractedOtp.isNullOrBlank()) &&
                    (!filter.hasAmount || SmartEntityExtractor.containsAmount(m.body)) &&
                    (!filter.hasLink || SmartEntityExtractor.containsWebLink(m.body)) &&
                    (!filter.hasAttachments || m.id in attachmentMessageIds) &&
                    (!filter.starredOnly || m.id in starredMessageIds) &&
                    (minTimestamp == null || m.timestampMillis >= minTimestamp)
            }
            if (qualifyingMsgs.isEmpty()) continue

            val matchedMsgs = if (q.isNotEmpty() && !senderMatchesQuery) {
                qualifyingMsgs.filter { m ->
                    m.body.lowercase(Locale.ROOT).contains(q) ||
                        (m.mmsSubject?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                        (m.extractedOtp?.lowercase(Locale.ROOT)?.contains(q) == true)
                }
            } else {
                qualifyingMsgs
            }
            if (matchedMsgs.isEmpty()) continue

            val displayMsg = matchedMsgs.first()
            results.add(
                ThreadSummary(
                    latestMessageId = displayMsg.id,
                    threadKey = threadKey,
                    rawAddress = latestMsg.rawAddress,
                    contactName = latestMsg.contactName,
                    latestBody = displayMsg.body,
                    latestTimestampMillis = displayMsg.timestampMillis,
                    category = latestMsg.category,
                    extractedOtp = displayMsg.extractedOtp,
                    isArchived = false,
                    unreadCount = unreadCount,
                    messageCount = msgs.size,
                    classificationSource = displayMsg.classificationSource,
                    transportType = displayMsg.transportType,
                    deliveryStatus = displayMsg.deliveryStatus,
                    hasAttachments = displayMsg.id in attachmentMessageIds,
                    mmsSubject = displayMsg.mmsSubject,
                    groupRecipientsJson = latestMsg.groupRecipientsJson,
                    isPinned = threadKey in pinnedKeys,
                    customNickname = nickname,
                    isMuted = threadKey in mutedKeys
                )
            )
        }

        return results.sortedWith(
            compareByDescending<ThreadSummary> { it.isPinned }
                .thenByDescending { it.latestTimestampMillis }
                .thenByDescending { it.latestMessageId }
        )
    }

    fun filterSummaryListFallback(
        threads: List<ThreadSummary>,
        query: String,
        filter: PowerSearchFilter,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ThreadSummary> {
        val q = query.trim().lowercase(Locale.ROOT)
        val minTimestamp = dateRangeStartMillis(filter.dateRange, nowMillis)
        return threads.filter { thread ->
            val matchesQuery = q.isEmpty() ||
                thread.rawAddress.lowercase(Locale.ROOT).contains(q) ||
                thread.rawAddress.replace('_', ' ').replace('-', ' ').lowercase(Locale.ROOT).contains(q) ||
                PhoneAndSenderNormalizer.formatDisplaySender(thread.rawAddress).lowercase(Locale.ROOT).contains(q) ||
                (thread.contactName?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                (thread.customNickname?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                thread.latestBody.lowercase(Locale.ROOT).contains(q) ||
                (thread.mmsSubject?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                (thread.extractedOtp?.lowercase(Locale.ROOT)?.contains(q) == true)

            matchesQuery &&
                (!filter.unreadOnly || thread.unreadCount > 0) &&
                (!filter.hasOtp || !thread.extractedOtp.isNullOrBlank()) &&
                (!filter.hasAmount || SmartEntityExtractor.containsAmount(thread.latestBody)) &&
                (!filter.hasLink || SmartEntityExtractor.containsWebLink(thread.latestBody)) &&
                (!filter.hasAttachments || thread.hasAttachments) &&
                (minTimestamp == null || thread.latestTimestampMillis >= minTimestamp)
        }
    }
}

package com.example.domain.classifier

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import java.util.Locale

/**
 * 100% offline engine that optionally groups fragmented commercial/bank alphanumeric sender headers
 * (e.g., `AD-HDFCBK-T`, `VM-HDFCBK`, `JX-HDFCBK-T`, `BZ_HDFCBK`) into a single brand thread
 * strictly within the same [SmsCategory] tab — NEVER crossing categories and NEVER merging
 * numeric phone numbers or saved personal contacts.
 */
object BrandThreadMerger {

    const val MERGED_THREAD_PREFIX = "MERGED_BRAND|"

    private val traiPrefixRegex = Regex("^[A-Z]{2}[-_\\s]?")
    private val traiSuffixRegex = Regex("[-_\\s]?[TSPG]$")
    private val nonAlnumRegex = Regex("[^A-Z0-9]")

    data class MergedBrandSpec(
        val category: SmsCategory,
        val brandToken: String
    )

    fun isMergedBrandThreadKey(threadKey: String): Boolean =
        threadKey.startsWith(MERGED_THREAD_PREFIX)

    fun buildMergedBrandThreadKey(category: SmsCategory, brandToken: String): String =
        "$MERGED_THREAD_PREFIX${category.name}|$brandToken"

    fun parseMergedBrandThreadKey(threadKey: String): MergedBrandSpec? {
        if (!threadKey.startsWith(MERGED_THREAD_PREFIX)) return null
        val parts = threadKey.split('|')
        if (parts.size != 3) return null
        val category = runCatching { SmsCategory.valueOf(parts[1]) }.getOrNull() ?: return null
        val token = parts[2].trim().uppercase(Locale.ROOT)
        if (token.length < 3) return null
        return MergedBrandSpec(category = category, brandToken = token)
    }

    /**
     * Extracts a canonical brand token ONLY for alphanumeric commercial/brand sender headers.
     * Returns `null` for saved contacts, numeric phone numbers, group threads, or short codes
     * so personal conversations are never merged.
     */
    fun extractBrandToken(
        rawAddress: String,
        threadKey: String,
        contactName: String? = null
    ): String? {
        if (!contactName.isNullOrBlank()) return null
        if (threadKey.startsWith("NUM_") || threadKey.startsWith("GRP_") || threadKey.startsWith(MERGED_THREAD_PREFIX)) {
            return null
        }
        val trimmed = rawAddress.trim().uppercase(Locale.ROOT)
        if (trimmed.isEmpty()) return null
        // Must contain at least two letters (exclude raw phone numbers / numeric shortcodes)
        val letterCount = trimmed.count { it in 'A'..'Z' }
        if (letterCount < 2) return null

        var core = trimmed
        // Strip standard 2-letter TRAI carrier/circle prefix (AD-, VM-, JX-, BZ-, etc.)
        if (traiPrefixRegex.containsMatchIn(core)) {
            val stripped = traiPrefixRegex.replaceFirst(core, "")
            if (stripped.count { it in 'A'..'Z' } >= 2) {
                core = stripped
            }
        }
        // Strip trailing TRAI DLT suffix (-T, -S, -P, -G)
        if (traiSuffixRegex.containsMatchIn(core)) {
            val stripped = traiSuffixRegex.replace(core, "")
            if (stripped.count { it in 'A'..'Z' } >= 2) {
                core = stripped
            }
        }
        // Remove separators and trailing single-digit variant suffixes (e.g. HDFCBK1 -> HDFCBK)
        var normalized = nonAlnumRegex.replace(core, "")
        if (normalized.length >= 5 && normalized.last().isDigit()) {
            val withoutTrailingDigits = normalized.trimEnd { it.isDigit() }
            if (withoutTrailingDigits.length >= 4 && withoutTrailingDigits.count { it in 'A'..'Z' } >= 3) {
                normalized = withoutTrailingDigits
            }
        }
        if (normalized.length < 3 || normalized.count { it in 'A'..'Z' } < 2) return null
        return normalized
    }

    /**
     * Merges [threads] that share the same `(category, brandToken)` when 2+ distinct sender
     * threads exist in that category. Threads with only 1 sender keep their original `threadKey`.
     * Never merges across different [SmsCategory] tabs.
     */
    fun mergeThreadsWithinCategory(
        threads: List<ThreadSummary>,
        enabled: Boolean
    ): List<ThreadSummary> {
        if (!enabled || threads.size <= 1) return threads

        data class GroupKey(val category: SmsCategory, val brandToken: String)

        val grouped = LinkedHashMap<GroupKey, MutableList<ThreadSummary>>()
        val passThrough = mutableListOf<ThreadSummary>()

        for (thread in threads) {
            val brand = extractBrandToken(thread.rawAddress, thread.threadKey, thread.contactName)
            if (brand == null) {
                passThrough += thread
            } else {
                grouped.getOrPut(GroupKey(thread.category, brand)) { mutableListOf() }.add(thread)
            }
        }

        val result = ArrayList<ThreadSummary>(threads.size)
        result.addAll(passThrough)

        for ((key, members) in grouped) {
            if (members.size == 1) {
                result += members.first()
                continue
            }
            val sortedMembers = members.sortedByDescending { it.latestTimestampMillis }
            val leader = sortedMembers.first()
            val mergedKey = buildMergedBrandThreadKey(key.category, key.brandToken)
            val totalUnread = members.sumOf { it.unreadCount }
            val totalCount = members.sumOf { it.messageCount }
            val anyPinned = members.any { it.isPinned }
            val allMuted = members.all { it.isMuted }
            val latestOtp = sortedMembers.firstNotNullOfOrNull { it.extractedOtp }
            val preferredNickname = sortedMembers.firstNotNullOfOrNull { it.customNickname }
                ?: "${key.brandToken} (${members.size} IDs)"

            result += leader.copy(
                threadKey = mergedKey,
                customNickname = preferredNickname,
                unreadCount = totalUnread,
                messageCount = totalCount,
                extractedOtp = latestOtp,
                isPinned = anyPinned,
                isMuted = allMuted
            )
        }

        return result.sortedWith(
            compareByDescending<ThreadSummary> { it.isPinned }
                .thenByDescending { it.latestTimestampMillis }
        )
    }

    /**
     * Resolves all [SmsMessageEntity] rows belonging to a merged brand thread key, strictly
     * constrained to that key's [SmsCategory] and [brandToken].
     */
    fun filterMessagesForMergedBrand(
        allMessages: List<SmsMessageEntity>,
        mergedThreadKey: String
    ): List<SmsMessageEntity> {
        val spec = parseMergedBrandThreadKey(mergedThreadKey) ?: return emptyList()
        return allMessages
            .filter { msg ->
                !msg.isTrashed &&
                    !msg.isArchived &&
                    msg.category == spec.category &&
                    extractBrandToken(msg.rawAddress, msg.threadKey, msg.contactName) == spec.brandToken
            }
            .sortedBy { it.timestampMillis }
    }

    /**
     * Resolves the underlying member `threadKey`s for a merged brand thread key so batch
     * actions (mark read/unread, archive, snooze, mute) apply cleanly to every member thread.
     */
    fun resolveMemberThreadKeys(
        allThreads: List<ThreadSummary>,
        mergedThreadKey: String
    ): List<String> {
        val spec = parseMergedBrandThreadKey(mergedThreadKey) ?: return listOf(mergedThreadKey)
        return allThreads
            .filter { t ->
                t.category == spec.category &&
                    extractBrandToken(t.rawAddress, t.threadKey, t.contactName) == spec.brandToken
            }
            .map { it.threadKey }
            .distinct()
            .ifEmpty { listOf(mergedThreadKey) }
    }
}

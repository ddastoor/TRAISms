package com.example.domain.classifier

import com.example.data.crypto.ChatLockMode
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

    // Separators are required: without them "HDFCBK" lost "HD" and "VM-FLPKRT" lost its final "T", so the
    // same brand produced different tokens and never merged.
    private val traiPrefixRegex = Regex("^[A-Z]{2}[-_\\s]")
    private val traiSuffixRegex = Regex("[-_\\s][TSPG]$")
    private val nonAlnumRegex = Regex("[^A-Z0-9]")
    private val legacyPrefixRegex = Regex("^[A-Z]{2}[-_\\s]?")
    private val legacySuffixRegex = Regex("[-_\\s]?[TSPG]$")

    data class MergedBrandSpec(
        val category: SmsCategory,
        val brandToken: String
    )

    fun isMergedBrandThreadKey(threadKey: String): Boolean =
        threadKey.startsWith(MERGED_THREAD_PREFIX)

    fun buildMergedBrandThreadKey(category: SmsCategory, brandToken: String): String =
        "$MERGED_THREAD_PREFIX${category.name}|$brandToken"

    fun brandRuleKey(category: SmsCategory, brandToken: String): String =
        "${category.name}|${brandToken.trim().uppercase(Locale.ROOT)}"

    fun parseBrandRuleKey(ruleKey: String): MergedBrandSpec? {
        val parts = ruleKey.split('|')
        if (parts.size != 2) return null
        val category = runCatching { SmsCategory.valueOf(parts[0]) }.getOrNull() ?: return null
        val token = parts[1].trim().uppercase(Locale.ROOT)
        if (token.length < 3) return null
        return MergedBrandSpec(category = category, brandToken = token)
    }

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
    ): String? = extractBrandTokenWith(rawAddress, threadKey, contactName, traiPrefixRegex, traiSuffixRegex)

    /**
     * Token produced by v1.0.75 and earlier (optional separators). Only used to migrate brand-lock rules saved under
     * the old token, e.g. "FLPKR" for VM-FLPKRT, which is now "FLPKRT".
     */
    fun extractLegacyBrandToken(
        rawAddress: String,
        threadKey: String,
        contactName: String? = null
    ): String? = extractBrandTokenWith(rawAddress, threadKey, contactName, legacyPrefixRegex, legacySuffixRegex)

    private fun extractBrandTokenWith(
        rawAddress: String,
        threadKey: String,
        contactName: String?,
        prefixRegex: Regex,
        suffixRegex: Regex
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
        if (prefixRegex.containsMatchIn(core)) {
            val stripped = prefixRegex.replaceFirst(core, "")
            if (stripped.count { it in 'A'..'Z' } >= 2) {
                core = stripped
            }
        }
        // Strip trailing TRAI DLT suffix (-T, -S, -P, -G)
        if (suffixRegex.containsMatchIn(core)) {
            val stripped = suffixRegex.replace(core, "")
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
     *
     * Lock isolation rules:
     * - Individually locked threads (`isLockedInInbox == true` with NO matching category-strict
     *   [lockedBrandRules] entry) are NEVER merged into an unlocked brand group.
     * - Threads whose `(category, brandToken)` has an `IN_INBOX` entry in [lockedBrandRules]
     *   merge together into a single locked brand row (`isLockedInInbox = true`, OTP redacted).
     */
    fun mergeThreadsWithinCategory(
        threads: List<ThreadSummary>,
        enabled: Boolean,
        lockedBrandRules: Map<String, ChatLockMode> = emptyMap()
    ): List<ThreadSummary> {
        if (!enabled || threads.size <= 1) return threads

        data class GroupKey(val category: SmsCategory, val brandToken: String, val isLockedGroup: Boolean)

        val grouped = LinkedHashMap<GroupKey, MutableList<ThreadSummary>>()
        val passThrough = mutableListOf<ThreadSummary>()

        for (thread in threads) {
            val brand = extractBrandToken(thread.rawAddress, thread.threadKey, thread.contactName)
            if (brand == null) {
                passThrough += thread
            } else if (thread.isLockedInInbox) {
                val hasBrandInInboxLock =
                    lockedBrandRules[brandRuleKey(thread.category, brand)] == ChatLockMode.IN_INBOX
                if (hasBrandInInboxLock) {
                    grouped.getOrPut(GroupKey(thread.category, brand, isLockedGroup = true)) { mutableListOf() }
                        .add(thread)
                } else {
                    // Strict isolation: individually locked sender never leaks into an unlocked brand group
                    passThrough += thread
                }
            } else {
                grouped.getOrPut(GroupKey(thread.category, brand, isLockedGroup = false)) { mutableListOf() }
                    .add(thread)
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
            val latestOtp = if (key.isLockedGroup) null else sortedMembers.firstNotNullOfOrNull { it.extractedOtp }
            val preferredNickname = sortedMembers.firstNotNullOfOrNull { it.customNickname }
                ?: "${key.brandToken} (${members.size} IDs)"

            result += leader.copy(
                threadKey = mergedKey,
                customNickname = preferredNickname,
                unreadCount = totalUnread,
                messageCount = totalCount,
                extractedOtp = latestOtp,
                isPinned = anyPinned,
                isMuted = allMuted,
                isLockedInInbox = key.isLockedGroup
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
        mergedThreadKey: String,
        excludedThreadKeys: Set<String> = emptySet()
    ): List<SmsMessageEntity> {
        val spec = parseMergedBrandThreadKey(mergedThreadKey) ?: return emptyList()
        return allMessages
            .filter { msg ->
                !msg.isTrashed &&
                    !msg.isArchived &&
                    msg.threadKey !in excludedThreadKeys &&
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

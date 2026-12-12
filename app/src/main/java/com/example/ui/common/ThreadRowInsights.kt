package com.example.ui.common

import android.util.LruCache
import com.example.data.db.ThreadSummary
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.security.ScamAssessment
import com.example.domain.security.ScamShieldDetector

/**
 * What an inbox row shows beyond its text: the scam check and up to two smart chips. Both run dozens of regexes
 * (and the on-device classifier), which is too slow to repeat on the UI thread every time a row scrolls back into
 * view, so results are kept in a small cache that the thread list fills in the background ([warm]) whenever it
 * changes. A row only computes for itself on a cache miss.
 */
object ThreadRowInsights {

    data class Insights(val scam: ScamAssessment, val chips: List<SmartActionChip>)

    private const val CACHE_SIZE = 600
    private const val WARM_LIMIT = 250

    private val cache = LruCache<String, Insights>(CACHE_SIZE)

    private fun keyFor(thread: ThreadSummary): String =
        "${thread.rawAddress}|${thread.contactName != null}|${thread.category}|${thread.latestTimestampMillis}|" +
            "${thread.latestBody.length}|${thread.latestBody.hashCode()}"

    /** Cached insights for this row, computing (and caching) them if needed. */
    fun get(thread: ThreadSummary): Insights {
        val key = keyFor(thread)
        cache.get(key)?.let { return it }
        return compute(thread).also { cache.put(key, it) }
    }

    /** Fills the cache for the first rows of a list. Call off the UI thread. */
    fun warm(threads: List<ThreadSummary>) {
        for (thread in threads.take(WARM_LIMIT)) {
            val key = keyFor(thread)
            if (cache.get(key) == null) {
                runCatching { compute(thread) }.getOrNull()?.let { cache.put(key, it) }
            }
        }
    }

    private fun compute(thread: ThreadSummary): Insights {
        val scam = ScamShieldDetector.assess(
            rawAddress = thread.rawAddress,
            body = thread.latestBody,
            isSavedContact = thread.contactName != null,
            category = thread.category
        )
        val chips = SmartEntityExtractor.extract(
            rawAddress = thread.rawAddress,
            body = thread.latestBody,
            category = thread.category,
            messageTimestampMillis = thread.latestTimestampMillis,
            isSuspiciousScam = scam.isSuspicious,
            allowGatedExternalChipsOnScam = true
        ).take(2)
        return Insights(scam, chips)
    }
}

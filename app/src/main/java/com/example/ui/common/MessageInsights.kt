package com.example.ui.common

import android.util.LruCache
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.security.ScamAssessment
import com.example.domain.security.ScamShieldDetector

/**
 * Per-message scam check and smart chips for the conversation screen. Opening a chat (and every new message in it)
 * used to run the scam check for every message plus the chip extractor per bubble on the UI thread; the
 * conversation's data stream now fills this cache in the background ([warm]) before the screen reads it.
 */
object MessageInsights {

    private const val CACHE_SIZE = 3_000
    private const val WARM_LIMIT = 1_500

    private val scamCache = LruCache<String, ScamAssessment>(CACHE_SIZE)
    private val chipCache = LruCache<String, List<SmartActionChip>>(CACHE_SIZE)

    private fun keyFor(msg: SmsMessageEntity): String =
        "${msg.id}|${msg.isIncoming}|${msg.contactName != null}|${msg.category}|${msg.body.length}|${msg.body.hashCode()}"

    fun scam(msg: SmsMessageEntity): ScamAssessment {
        val key = keyFor(msg)
        scamCache.get(key)?.let { return it }
        return computeScam(msg).also { scamCache.put(key, it) }
    }

    fun chips(msg: SmsMessageEntity, isSuspicious: Boolean): List<SmartActionChip> {
        val key = "${keyFor(msg)}|${msg.timestampMillis}|$isSuspicious"
        chipCache.get(key)?.let { return it }
        return computeChips(msg, isSuspicious).also { chipCache.put(key, it) }
    }

    /** Fills both caches for the newest messages of a conversation. Call off the UI thread. */
    fun warm(messages: List<SmsMessageEntity>) {
        for (msg in messages.takeLast(WARM_LIMIT)) {
            runCatching {
                val assessment = scam(msg)
                chips(msg, assessment.isSuspicious)
            }
        }
    }

    private fun computeScam(msg: SmsMessageEntity): ScamAssessment =
        if (msg.isIncoming) {
            ScamShieldDetector.assess(
                rawAddress = msg.rawAddress,
                body = msg.body,
                isSavedContact = msg.contactName != null,
                category = msg.category
            )
        } else {
            ScamShieldDetector.assess(rawAddress = msg.rawAddress, body = "", isSavedContact = true, category = msg.category)
        }

    private fun computeChips(msg: SmsMessageEntity, isSuspicious: Boolean): List<SmartActionChip> =
        SmartEntityExtractor.extract(
            rawAddress = msg.rawAddress,
            body = msg.body,
            category = msg.category,
            messageTimestampMillis = msg.timestampMillis,
            isSuspiciousScam = isSuspicious,
            allowGatedExternalChipsOnScam = true
        )
}

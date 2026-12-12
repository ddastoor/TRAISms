package com.example.domain.finance

import com.example.data.crypto.NotABillRule
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import java.util.Locale

/**
 * What MySms learns when someone taps "Not a bill": the sender and the shape of the message. Later messages from that
 * sender with the same or very similar wording (at least [MIN_SIMILARITY] of their words shared) are skipped by the
 * Bills tab, the bill counts and the daily digest. Everything stays in the encrypted settings on the phone.
 */
object NotABillMemory {
    const val MAX_RULES = 100
    const val MIN_SIMILARITY = 0.8
    private const val MAX_WORDS = 48
    private const val MIN_WORDS_FOR_SIMILARITY = 4
    private const val SAMPLE_CHARS = 140
    private const val MASK = "#"

    private val wordRegex = Regex("""[\p{L}\p{N}]+""")
    private val maskedRunRegex = Regex("""^x{2,}[0-9]*$""")
    private val dltHeaderRegex = Regex("""^[A-Za-z]{2}-([A-Za-z0-9]{3,9})(?:-[A-Za-z])?$""")
    private val letterRegex = Regex("""\p{L}""")

    /**
     * The sender, ignoring what changes between messages from the same business: the operator prefix and the
     * category suffix of an Indian DLT header ("VM-QNTAMC-S" and "AD-QNTAMC" are both "QNTAMC"), or a phone
     * number's country code.
     */
    fun senderKey(rawAddress: String): String {
        val unwrapped = PhoneAndSenderNormalizer.unwrapTransportAddress(rawAddress).trim()
        if (unwrapped.isEmpty()) return ""
        dltHeaderRegex.matchEntire(unwrapped)?.let { return it.groupValues[1].uppercase(Locale.ROOT) }
        if (letterRegex.containsMatchIn(unwrapped)) {
            return unwrapped.uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        }
        val digits = unwrapped.filter { it.isDigit() }
        return if (digits.length >= 10) "NUM_${digits.takeLast(10)}" else "NUM_$digits"
    }

    /** The message's words, lower case, with numbers and masked account numbers ("XXXX9784") as `#`. */
    fun wordingOf(body: String): String {
        val words = ArrayList<String>()
        for (match in wordRegex.findAll(body.lowercase(Locale.ROOT))) {
            val word = match.value
            val token = if (word.any { it.isDigit() } || maskedRunRegex.matches(word)) MASK else word
            if (token == MASK && words.lastOrNull() == MASK) continue
            words.add(token)
            if (words.size >= MAX_WORDS) break
        }
        return words.joinToString(" ")
    }

    fun ruleFor(message: SmsMessageEntity, senderLabel: String, nowMillis: Long): NotABillRule = NotABillRule(
        senderKey = senderKey(message.rawAddress),
        wording = wordingOf(message.body),
        senderLabel = senderLabel.ifBlank { message.rawAddress },
        sample = message.body.replace(Regex("""\s+"""), " ").trim().take(SAMPLE_CHARS),
        createdAtMillis = nowMillis
    )

    /** Adds [rule], replacing an earlier one for the same sender and wording, and keeps the newest [MAX_RULES]. */
    fun add(rules: List<NotABillRule>, rule: NotABillRule): List<NotABillRule> =
        (rules.filterNot { it.sameAs(rule) } + rule).takeLast(MAX_RULES)

    fun remove(rules: List<NotABillRule>, rule: NotABillRule): List<NotABillRule> = rules.filterNot { it.sameAs(rule) }

    /** Restoring a backup: the phone's own choices win, the backup's are added, newest [MAX_RULES] kept. */
    fun merge(current: List<NotABillRule>, restored: List<NotABillRule>): List<NotABillRule> {
        val fromBackup = restored.filter { r -> r.senderKey.isNotBlank() && current.none { it.sameAs(r) } }
        return (fromBackup + current).sortedBy { it.createdAtMillis }.takeLast(MAX_RULES)
    }

    private fun NotABillRule.sameAs(other: NotABillRule): Boolean =
        senderKey == other.senderKey && wording == other.wording

    /** Built once per analysis; [matches] is cheap for senders with no rules. */
    class Matcher(rules: List<NotABillRule>) {
        private val bySender: Map<String, List<Pair<NotABillRule, Set<String>>>> = rules
            .filter { it.senderKey.isNotBlank() && it.wording.isNotBlank() }
            .groupBy { it.senderKey }
            .mapValues { (_, list) -> list.map { it to contentWords(it.wording) } }

        val isEmpty: Boolean get() = bySender.isEmpty()

        fun matches(rawAddress: String, body: String): NotABillRule? {
            if (bySender.isEmpty()) return null
            val candidates = bySender[senderKey(rawAddress)] ?: return null
            val wording = wordingOf(body)
            val words = contentWords(wording)
            for ((rule, ruleWords) in candidates) {
                if (rule.wording == wording) return rule
                if (ruleWords.size >= MIN_WORDS_FOR_SIMILARITY &&
                    words.size >= MIN_WORDS_FOR_SIMILARITY &&
                    similarity(ruleWords, words) >= MIN_SIMILARITY
                ) {
                    return rule
                }
            }
            return null
        }
    }

    internal fun contentWords(wording: String): Set<String> =
        wording.split(' ').filter { it.isNotEmpty() && it != MASK }.toHashSet()

    /** Share of words in common (Jaccard). */
    internal fun similarity(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val common = a.count { it in b }
        return common.toDouble() / (a.size + b.size - common)
    }
}

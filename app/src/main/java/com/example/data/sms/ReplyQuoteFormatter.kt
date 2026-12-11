package com.example.data.sms

import android.telephony.SmsMessage
import com.example.data.crypto.ReplyQuoteMode

/**
 * Pure GSM-7-safe formatter and parser for quoted SMS replies.
 *
 * Wire format when quoting (strictly 1-byte GSM-7 delimiters so standard SMS stays 160 chars/part):
 * ```
 * > "<excerpt>"
 * ---
 * <replyBody>
 * ```
 * Internal double quotes inside the original message are normalized to single quotes (`'`)
 * so the closing `"\n---\n` delimiter is 100% unambiguous during parsing and never leaks nested quotes.
 */
object ReplyQuoteFormatter {

    const val PARTIAL_MAX_CHARS = 65
    const val QUOTE_PREFIX = "> \""
    const val QUOTE_DELIMITER = "\"\n---\n"
    const val SAMPLE_PREVIEW_REPLY = "Your reply appears here"

    private val whitespaceCollapseRegex = Regex("\\s+")
    private val lineBreakNormalizeRegex = Regex("\\r\\n|\\r")

    data class ParsedQuotedSms(
        val quotedText: String,
        val replyBody: String
    )

    data class SmsSegmentMetrics(
        val charCount: Int,
        val segmentCount: Int,
        val isUnicode: Boolean
    )

    /**
     * Parses a TRAISms quoted-reply wire payload (`> "<quoted>"\n---\n<reply>`).
     * Returns `null` for plain SMS messages or malformed input.
     */
    fun parseQuotedSms(rawBody: String?): ParsedQuotedSms? {
        if (rawBody.isNullOrEmpty() || !rawBody.startsWith(QUOTE_PREFIX)) return null
        val normalized = lineBreakNormalizeRegex.replace(rawBody, "\n")
        val delimIdx = normalized.indexOf(QUOTE_DELIMITER, startIndex = QUOTE_PREFIX.length)
        if (delimIdx < 0) return null
        val quotedText = normalized.substring(QUOTE_PREFIX.length, delimIdx).trim()
        val replyBody = normalized.substring(delimIdx + QUOTE_DELIMITER.length)
        if (quotedText.isEmpty() || replyBody.isBlank()) return null
        return ParsedQuotedSms(
            quotedText = quotedText,
            replyBody = replyBody
        )
    }

    /**
     * Returns only the user's actual reply body when [rawBody] is a TRAISms quoted SMS,
     * otherwise returns [rawBody] unchanged.
     */
    fun extractDisplayBody(rawBody: String): String {
        return parseQuotedSms(rawBody)?.replyBody ?: rawBody
    }

    /**
     * Extracts clean quotable text from an original message, stripping any prior nested quote block.
     */
    fun extractQuotableSource(originalMessageBody: String?): String {
        if (originalMessageBody.isNullOrBlank()) return ""
        val stripped = extractDisplayBody(originalMessageBody)
        return lineBreakNormalizeRegex.replace(stripped, "\n").trim()
    }

    fun hasQuotableText(originalMessageBody: String?): Boolean {
        return extractQuotableSource(originalMessageBody).isNotEmpty()
    }

    /**
     * True when the original message has quotable text that already fits within [PARTIAL_MAX_CHARS]
     * (so Partial produces the same excerpt as Full, single-line normalized).
     */
    fun isShortMessageForPartial(originalMessageBody: String?): Boolean {
        val source = extractQuotableSource(originalMessageBody)
        if (source.isEmpty()) return false
        val collapsed = sanitizeQuotedContent(whitespaceCollapseRegex.replace(source, " ").trim())
        return collapsed.length <= PARTIAL_MAX_CHARS
    }

    /**
     * Builds a WhatsApp-style ~65-character word-boundary excerpt (collapsing line breaks).
     * Appends `...` only when truncation actually occurred.
     */
    fun buildPartialExcerpt(
        originalMessageBody: String?,
        maxChars: Int = PARTIAL_MAX_CHARS
    ): String {
        val source = extractQuotableSource(originalMessageBody)
        if (source.isEmpty()) return ""
        val collapsed = sanitizeQuotedContent(whitespaceCollapseRegex.replace(source, " ").trim())
        if (collapsed.length <= maxChars) return collapsed

        val budget = (maxChars - 3).coerceAtLeast(1)
        val rawSlice = takeCodePointSafePrefix(collapsed, budget)
        val lastSpace = rawSlice.lastIndexOf(' ')
        val cut = if (lastSpace >= (budget * 55) / 100) {
            rawSlice.substring(0, lastSpace)
        } else {
            rawSlice
        }.trimEnd(' ', '.', ',', ';', ':', '-', '/')
            .ifEmpty { rawSlice.trimEnd() }

        return "$cut..."
    }

    /**
     * Builds the full sanitized quoted text (preserving intentional line breaks, stripping nested quotes).
     */
    fun buildFullExcerpt(originalMessageBody: String?): String {
        val source = extractQuotableSource(originalMessageBody)
        if (source.isEmpty()) return ""
        return sanitizeQuotedContent(source)
    }

    /**
     * Returns just the `> "<excerpt>"\n---\n` prefix for live SMS char/segment counting
     * even before the user begins typing their reply, or `""` when unquoted / no quotable text.
     */
    fun buildQuotePrefix(
        originalMessageBody: String?,
        mode: ReplyQuoteMode
    ): String {
        if (mode == ReplyQuoteMode.NONE) return ""
        val excerpt = when (mode) {
            ReplyQuoteMode.NONE -> ""
            ReplyQuoteMode.PARTIAL -> buildPartialExcerpt(originalMessageBody)
            ReplyQuoteMode.FULL -> buildFullExcerpt(originalMessageBody)
        }
        if (excerpt.isEmpty()) return ""
        return "$QUOTE_PREFIX$excerpt$QUOTE_DELIMITER"
    }

    /**
     * Formats the exact outgoing SMS/MMS wire text for the recipient's phone.
     * Falls back cleanly to [replyText] when [mode] is [ReplyQuoteMode.NONE] or when the original
     * message has no quotable text (e.g., attachment-only MMS).
     */
    fun formatOutgoingSms(
        replyText: String,
        originalMessageBody: String?,
        mode: ReplyQuoteMode
    ): String {
        val cleanReply = replyText.trim()
        if (cleanReply.isEmpty() || mode == ReplyQuoteMode.NONE) return cleanReply
        // Never double-wrap an already-formatted payload
        if (parseQuotedSms(cleanReply) != null) return cleanReply

        val prefix = buildQuotePrefix(originalMessageBody, mode)
        if (prefix.isEmpty()) return cleanReply
        return "$prefix$cleanReply"
    }

    /**
     * Builds the live text-only recipient preview displayed inside the Reply Quote Modal Card.
     */
    fun buildRecipientPreview(
        originalMessageBody: String?,
        mode: ReplyQuoteMode,
        sampleReply: String = SAMPLE_PREVIEW_REPLY
    ): String {
        val effectiveReply = sampleReply.trim().ifEmpty { SAMPLE_PREVIEW_REPLY }
        return formatOutgoingSms(
            replyText = effectiveReply,
            originalMessageBody = originalMessageBody,
            mode = mode
        )
    }

    /**
     * Calculates accurate SMS character and segment count for [text] using Android's
     * [SmsMessage.calculateLength] with a pure-Kotlin GSM-7/UCS-2 fallback for non-Android JVMs.
     */
    fun calculateSmsSegments(text: String): SmsSegmentMetrics {
        if (text.isEmpty()) {
            return SmsSegmentMetrics(charCount = 0, segmentCount = 0, isUnicode = false)
        }
        val platformResult = runCatching {
            val stats = SmsMessage.calculateLength(text, false)
            if (stats != null && stats.size >= 4 && stats[0] > 0) {
                SmsSegmentMetrics(
                    charCount = stats[1],
                    segmentCount = stats[0],
                    isUnicode = stats[3] == SmsMessage.ENCODING_16BIT
                )
            } else {
                null
            }
        }.getOrNull()
        if (platformResult != null) return platformResult

        // Pure fallback matching standard GSM-7 (160/153) vs UCS-2 (70/67) thresholds
        val isUnicode = text.any { ch -> ch.code > 0x7E && ch !in GSM7_EXTRA_NON_ASCII }
        val singleLimit = if (isUnicode) 70 else 160
        val multiLimit = if (isUnicode) 67 else 153
        val count = text.length
        val segments = if (count <= singleLimit) 1 else ((count + multiLimit - 1) / multiLimit)
        return SmsSegmentMetrics(charCount = count, segmentCount = segments, isUnicode = isUnicode)
    }

    /** True when [text] has at least one emoji (pictographs, flags, keycaps), which forces 70-character SMS parts. */
    fun containsEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmojiCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /**
     * Removes emoji (and their joiners, skin tones and variation selectors) so a message can go back to the cheaper
     * GSM-7 encoding (160 characters per SMS instead of 70). Other text, including Indian scripts, is left alone.
     */
    fun stripEmoji(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!isEmojiCodePoint(cp) && !isEmojiModifierCodePoint(cp)) out.appendCodePoint(cp)
            i += Character.charCount(cp)
        }
        return out.toString().replace(Regex(" {2,}"), " ").trim()
    }

    private fun isEmojiCodePoint(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || // pictographs, emoticons, transport, flags (regional indicators), extended-A
            cp in 0x2600..0x27BF || // misc symbols and dingbats
            cp in 0x2B00..0x2BFF || // arrows and stars used as emoji (e.g. U+2B50)
            cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 || cp == 0x2122 || cp == 0x2139 ||
            cp in 0x2190..0x21FF || cp in 0x2300..0x23FF || cp in 0x25A0..0x25FF || cp == 0x3030 || cp == 0x303D

    private fun isEmojiModifierCodePoint(cp: Int): Boolean =
        cp == 0x200D || cp == 0x20E3 || cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F

    private fun sanitizeQuotedContent(text: String): String {
        return text.replace('"', '\'')
    }

    private fun takeCodePointSafePrefix(input: String, maxCodeUnits: Int): String {
        if (input.length <= maxCodeUnits) return input
        var end = maxCodeUnits
        if (end > 0 && Character.isHighSurrogate(input[end - 1])) {
            end -= 1
        }
        return input.substring(0, end.coerceAtLeast(0))
    }

    private val GSM7_EXTRA_NON_ASCII = setOf(
        '£', '¥', 'è', 'é', 'ù', 'ì', 'ò', 'Ç', 'Ø', 'ø', 'Å', 'å',
        'Δ', 'Φ', 'Γ', 'Λ', 'Ω', 'Π', 'Ψ', 'Σ', 'Θ', 'Ξ', 'Æ', 'æ',
        'ß', 'É', '¤', '¡', 'Ä', 'Ö', 'Ñ', 'Ü', '§', '¿', 'ä', 'ö',
        'ñ', 'ü', 'à', '€'
    )
}

package com.example.data.sms

import com.example.domain.classifier.PhoneAndSenderNormalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class MessageReaction(
    val emoji: String,
    val senderAddress: String,
    val senderDisplay: String,
    val timestampMillis: Long,
    val isFromSelf: Boolean = false
)

data class ParsedReactionFallback(
    val emoji: String,
    val quotedText: String?,
    val mediaKind: String?,
    val isRemoval: Boolean = false
)

/**
 * Google Messages-style RCS / SMS/MMS reaction fallback interoperability codec,
 * delivery label formatter, and offline vCard builder/parser.
 */
object RcsInteropCodec {

    val QUICK_TAPBACK_EMOJIS: List<String> = listOf("👍", "❤️", "😂", "😮", "😢", "😡")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val VERB_TO_EMOJI = mapOf(
        "liked" to "👍",
        "loved" to "❤️",
        "laughed at" to "😂",
        "disliked" to "👎",
        "surprised by" to "😮",
        "cried at" to "😢",
        "emphasized" to "‼️",
        "questioned" to "❓"
    )

    private val REMOVAL_NOUN_TO_EMOJI = mapOf(
        "like" to "👍",
        "love" to "❤️",
        "laugh" to "😂",
        "dislike" to "👎",
        "reaction" to "👍"
    )

    // Matches: Liked “Hello world”, Loved "Hello", Reacted 😮 to “Hello”, Laughed at “...”
    private val QUOTED_REACTION_REGEX = Regex(
        """^(Loved|Liked|Laughed at|Disliked|Surprised by|Cried at|Emphasized|Questioned)\s+[“"]([\s\S]+)[”"]\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_REACTED_QUOTED_REGEX = Regex(
        """^Reacted\s+(\S+)\s+to\s+[“"]([\s\S]+)[”"]\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val MEDIA_REACTION_REGEX = Regex(
        """^(Loved|Liked|Laughed at|Disliked|Surprised by|Cried at|Emphasized|Questioned)\s+(?:an|a)\s+(image|photo|video|audio message|file|contact|message)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_MEDIA_REACTED_REGEX = Regex(
        """^Reacted\s+(\S+)\s+to\s+(?:an|a)\s+(image|photo|video|audio message|file|contact|message)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val REMOVED_QUOTED_REGEX = Regex(
        """^Removed\s+(?:a|an)\s+(like|love|laugh|dislike|reaction)\s+from\s+[“"]([\s\S]+)[”"]\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val REMOVED_EMOJI_REGEX = Regex(
        """^Removed\s+(\S+)\s+(?:reaction\s+)?from\s+[“"]([\s\S]+)[”"]\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val REMOVED_MEDIA_REGEX = Regex(
        """^Removed\s+(?:(a|an)\s+(like|love|laugh|dislike|reaction)|(\S+))\s+from\s+(?:an|a)\s+(image|photo|video|audio message|file|contact|message)\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun normalizeEmojiKey(emoji: String): String = emoji.trim().replace("\uFE0F", "")

    fun takeCodePointSafe(text: String, maxChars: Int): String {
        if (maxChars <= 0 || text.isEmpty()) return ""
        if (text.length <= maxChars) return text
        var cut = maxChars
        if (Character.isHighSurrogate(text[cut - 1]) && cut < text.length && Character.isLowSurrogate(text[cut])) {
            cut -= 1
        }
        return text.substring(0, cut)
    }

    private fun looksLikeEmoji(token: String): Boolean {
        val trimmed = token.trim()
        if (trimmed.isEmpty() || trimmed.length > 16) return false
        var i = 0
        var hasEmojiOrSymbol = false
        while (i < trimmed.length) {
            val cp = trimmed.codePointAt(i)
            val charCount = Character.charCount(cp)
            if (cp in 0x20..0x7E && Character.isLetterOrDigit(cp)) {
                return false
            }
            val type = Character.getType(cp)
            if (cp >= 0x1F000 ||
                cp in 0x2600..0x27BF ||
                cp in 0x2300..0x23FF ||
                cp in 0x2B00..0x2BFF ||
                cp == 0x203C ||
                cp == 0x2049 ||
                cp == 0x00A9 ||
                cp == 0x00AE ||
                cp == 0x2122 ||
                type == Character.OTHER_SYMBOL.toInt()
            ) {
                hasEmojiOrSymbol = true
            }
            i += charCount
        }
        return hasEmojiOrSymbol
    }

    private fun normalizeSenderKey(senderAddress: String): String {
        val trimmed = senderAddress.trim()
        if (trimmed.equals("SELF", ignoreCase = true)) return "SELF"
        return PhoneAndSenderNormalizer.normalizeThreadKey(trimmed)
    }

    fun encodeReactionFallback(
        emoji: String,
        targetBody: String,
        primaryAttachmentMime: String? = null,
        isRemoval: Boolean = false
    ): String {
        val cleanBody = targetBody.trim()
        val mediaNoun = when {
            primaryAttachmentMime == null -> null
            primaryAttachmentMime.startsWith("image/", ignoreCase = true) -> "an image"
            primaryAttachmentMime.startsWith("video/", ignoreCase = true) -> "a video"
            primaryAttachmentMime.startsWith("audio/", ignoreCase = true) -> "an audio message"
            else -> "a file"
        }

        val snippet = takeCodePointSafe(cleanBody, 80)
        val normalizedEmoji = normalizeEmojiKey(emoji)
        if (isRemoval) {
            val noun = when (normalizedEmoji) {
                "👍" -> "like"
                "\u2764" -> "love"
                "😂" -> "laugh"
                "👎" -> "dislike"
                else -> emoji
            }
            return if (cleanBody.isNotEmpty()) {
                if (noun == emoji) "Removed $emoji from “$snippet”"
                else "Removed a $noun from “$snippet”"
            } else {
                "Removed $emoji from ${mediaNoun ?: "a message"}"
            }
        }

        val verb = when (normalizedEmoji) {
            "👍" -> "Liked"
            "\u2764" -> "Loved"
            "😂" -> "Laughed at"
            "👎" -> "Disliked"
            else -> null
        }

        return if (cleanBody.isNotEmpty()) {
            if (verb != null) "$verb “$snippet”" else "Reacted $emoji to “$snippet”"
        } else {
            val targetMedia = mediaNoun ?: "a message"
            if (verb != null) "$verb $targetMedia" else "Reacted $emoji to $targetMedia"
        }
    }

    fun parseReactionFallback(body: String): ParsedReactionFallback? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null

        REMOVED_QUOTED_REGEX.matchEntire(trimmed)?.let { m ->
            val noun = m.groupValues[1].lowercase(Locale.ROOT)
            val emoji = REMOVAL_NOUN_TO_EMOJI[noun] ?: "👍"
            return ParsedReactionFallback(
                emoji = emoji,
                quotedText = m.groupValues[2],
                mediaKind = null,
                isRemoval = true
            )
        }

        REMOVED_EMOJI_REGEX.matchEntire(trimmed)?.let { m ->
            val token = m.groupValues[1]
            if (looksLikeEmoji(token)) {
                return ParsedReactionFallback(
                    emoji = token,
                    quotedText = m.groupValues[2],
                    mediaKind = null,
                    isRemoval = true
                )
            }
        }

        REMOVED_MEDIA_REGEX.matchEntire(trimmed)?.let { m ->
            val noun = m.groupValues[2].lowercase(Locale.ROOT)
            val emoji = if (noun.isNotEmpty()) {
                REMOVAL_NOUN_TO_EMOJI[noun] ?: "👍"
            } else {
                val token = m.groupValues[3]
                if (!looksLikeEmoji(token)) return@let
                token
            }
            return ParsedReactionFallback(
                emoji = emoji,
                quotedText = null,
                mediaKind = m.groupValues[4].lowercase(Locale.ROOT),
                isRemoval = true
            )
        }

        QUOTED_REACTION_REGEX.matchEntire(trimmed)?.let { m ->
            val verb = m.groupValues[1].lowercase(Locale.ROOT)
            val emoji = VERB_TO_EMOJI[verb] ?: return null
            return ParsedReactionFallback(
                emoji = emoji,
                quotedText = m.groupValues[2],
                mediaKind = null,
                isRemoval = false
            )
        }

        GENERIC_REACTED_QUOTED_REGEX.matchEntire(trimmed)?.let { m ->
            val token = m.groupValues[1]
            if (looksLikeEmoji(token)) {
                return ParsedReactionFallback(
                    emoji = token,
                    quotedText = m.groupValues[2],
                    mediaKind = null,
                    isRemoval = false
                )
            }
        }

        MEDIA_REACTION_REGEX.matchEntire(trimmed)?.let { m ->
            val verb = m.groupValues[1].lowercase(Locale.ROOT)
            val emoji = VERB_TO_EMOJI[verb] ?: return null
            return ParsedReactionFallback(
                emoji = emoji,
                quotedText = null,
                mediaKind = m.groupValues[2].lowercase(Locale.ROOT),
                isRemoval = false
            )
        }

        GENERIC_MEDIA_REACTED_REGEX.matchEntire(trimmed)?.let { m ->
            val token = m.groupValues[1]
            if (looksLikeEmoji(token)) {
                return ParsedReactionFallback(
                    emoji = token,
                    quotedText = null,
                    mediaKind = m.groupValues[2].lowercase(Locale.ROOT),
                    isRemoval = false
                )
            }
        }

        return null
    }

    fun decodeReactions(reactionsJson: String?): List<MessageReaction> {
        if (reactionsJson.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(MessageReaction.serializer()), reactionsJson)
        }.getOrDefault(emptyList())
    }

    fun encodeReactions(reactions: List<MessageReaction>): String? {
        if (reactions.isEmpty()) return null
        return json.encodeToString(ListSerializer(MessageReaction.serializer()), reactions)
    }

    /**
     * Toggles a reaction from [senderAddress] with [emoji].
     * Returns Pair(updatedJsonOrNull, wasRemoved).
     */
    fun toggleReaction(
        existingJson: String?,
        emoji: String,
        senderAddress: String,
        senderDisplay: String,
        isFromSelf: Boolean,
        timestampMillis: Long
    ): Pair<String?, Boolean> {
        val current = decodeReactions(existingJson).toMutableList()
        val targetSenderKey = normalizeSenderKey(senderAddress)
        val targetEmojiKey = normalizeEmojiKey(emoji)
        val existingIdx = current.indexOfFirst {
            normalizeSenderKey(it.senderAddress) == targetSenderKey &&
                normalizeEmojiKey(it.emoji) == targetEmojiKey
        }
        if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            return encodeReactions(current) to true
        }
        // Replace any prior reaction from this sender so each participant holds 1 active tapback
        current.removeAll { normalizeSenderKey(it.senderAddress) == targetSenderKey }
        current.add(
            MessageReaction(
                emoji = emoji,
                senderAddress = senderAddress,
                senderDisplay = senderDisplay,
                timestampMillis = timestampMillis,
                isFromSelf = isFromSelf
            )
        )
        return encodeReactions(current) to false
    }

    fun formatDeliveryStatusLabel(status: String): String = when (status.uppercase(Locale.ROOT)) {
        "SENDING" -> "Sending…"
        "SENT" -> "Sent"
        "DELIVERED" -> "Delivered"
        "READ" -> "Read"
        "FAILED" -> "Failed"
        "PENDING_DOWNLOAD" -> "Tap to download MMS"
        else -> ""
    }

    private fun sanitizeVCardValue(value: String): String =
        value.replace(Regex("[\r\n]+"), " ").trim()

    private fun unescapeVCardValue(value: String): String {
        val sb = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '\\' && i + 1 < value.length) {
                when (val next = value[i + 1]) {
                    '\\', ',', ';' -> {
                        sb.append(next)
                        i += 2
                        continue
                    }
                    'n', 'N' -> {
                        sb.append(' ')
                        i += 2
                        continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString().trim()
    }

    fun buildVCardContent(displayName: String, phoneNumber: String): String {
        val safePhone = sanitizeVCardValue(phoneNumber)
        val safeName = sanitizeVCardValue(displayName).ifEmpty { safePhone }
        return buildString {
            appendLine("BEGIN:VCARD")
            appendLine("VERSION:3.0")
            appendLine("FN:$safeName")
            appendLine("TEL;TYPE=CELL:$safePhone")
            append("END:VCARD")
        }
    }

    fun parseVCardSummary(vCardText: String): Pair<String, String>? {
        if (vCardText.isBlank()) return null
        val unfolded = vCardText.replace(Regex("\r?\n[ \t]"), "")
        var name: String? = null
        var phone: String? = null
        for (rawLine in unfolded.lines()) {
            val line = rawLine.trim()
            if (line.startsWith("FN:", ignoreCase = true) || line.startsWith("FN;", ignoreCase = true)) {
                val rawVal = line.substringAfter(':', "")
                val unescaped = unescapeVCardValue(rawVal)
                if (unescaped.isNotBlank()) name = unescaped
            } else if ((line.startsWith("N:", ignoreCase = true) || line.startsWith("N;", ignoreCase = true)) && name.isNullOrBlank()) {
                val nVal = line.substringAfter(':', "")
                    .split(';')
                    .map { unescapeVCardValue(it) }
                    .filter { it.isNotBlank() }
                    .reversed()
                    .joinToString(" ")
                if (nVal.isNotBlank()) name = nVal
            } else if ((line.startsWith("TEL:", ignoreCase = true) || line.startsWith("TEL;", ignoreCase = true)) && line.contains(':')) {
                if (phone.isNullOrBlank()) {
                    phone = unescapeVCardValue(line.substringAfter(':', ""))
                }
            }
        }
        val finalName = name?.takeIf { it.isNotBlank() } ?: phone?.takeIf { it.isNotBlank() } ?: return null
        return finalName to (phone ?: "")
    }
}

package com.example.data.sms

import com.example.domain.classifier.PhoneAndSenderNormalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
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

@Serializable
data class RbmSuggestionAction(
    val label: String,
    val kind: String = "ACTION",
    val url: String? = null,
    val phoneNumber: String? = null
)

@Serializable
data class RbmRichCard(
    val title: String? = null,
    val description: String? = null,
    val mediaAltText: String? = null,
    val mediaMimeType: String? = null,
    val suggestions: List<RbmSuggestionAction> = emptyList()
)

@Serializable
data class ParsedRbmPayload(
    val isCarousel: Boolean = false,
    val cards: List<RbmRichCard> = emptyList(),
    val text: String? = null,
    val suggestions: List<RbmSuggestionAction> = emptyList(),
    val senderName: String? = null,
    val summaryText: String = ""
)

data class GsmaFtHttpInfo(
    val fileName: String?,
    val contentType: String?,
    val fileSizeBytes: Long,
    val summaryText: String
)

/**
 * Google Messages-style RCS / SMS/MMS reaction fallback interoperability codec,
 * delivery label formatter, and offline vCard builder/parser.
 */
object RcsInteropCodec {

    val QUICK_TAPBACK_EMOJIS: List<String> = listOf("👍", "❤️", "😂", "😮", "😢", "😡")

    const val MIME_RBM_BOT_MESSAGE_PREFIX = "application/vnd.gsma.botmessage"
    const val MIME_RBM_SUGGESTION_PREFIX = "application/vnd.gsma.botsuggestion"
    const val MIME_RCS_FT_HTTP = "application/vnd.gsma.rcs-ft-http+xml"
    const val MIME_RBM_CARD = "application/vnd.traisms.rbm-card+json"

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

    fun isRbmJsonContentType(contentType: String): Boolean {
        val base = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return base.startsWith(MIME_RBM_BOT_MESSAGE_PREFIX) ||
            base.startsWith(MIME_RBM_SUGGESTION_PREFIX) ||
            base == "application/json" ||
            base == "text/json" ||
            base == MIME_RBM_CARD
    }

    fun isGsmaFtHttpContentType(contentType: String): Boolean {
        val base = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return base == MIME_RCS_FT_HTTP || base == "application/vnd.gsma.rcs-ft-http"
    }

    fun isRbmDisplayAttachmentMime(contentType: String): Boolean {
        val base = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        return base == MIME_RBM_CARD ||
            base.startsWith(MIME_RBM_BOT_MESSAGE_PREFIX) ||
            base.startsWith(MIME_RBM_SUGGESTION_PREFIX)
    }

    fun encodeRbmPayload(payload: ParsedRbmPayload): String =
        json.encodeToString(ParsedRbmPayload.serializer(), payload)

    fun decodeRbmPayload(encodedJson: String?): ParsedRbmPayload? {
        if (encodedJson.isNullOrBlank()) return null
        val direct = runCatching {
            json.decodeFromString(ParsedRbmPayload.serializer(), encodedJson)
        }.getOrNull()?.takeIf {
            it.cards.isNotEmpty() || !it.text.isNullOrBlank() || it.suggestions.isNotEmpty()
        }
        return direct ?: parseRbmPayload(encodedJson)
    }

    fun parseRbmPayload(rawJson: String): ParsedRbmPayload? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{")) return null

        val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null

        // Handle already-normalized ParsedRbmPayload JSON if passed to parseRbmPayload
        if ("cards" in root || "isCarousel" in root || "summaryText" in root) {
            val decoded = runCatching {
                json.decodeFromString(ParsedRbmPayload.serializer(), trimmed)
            }.getOrNull()
            if (decoded != null && (decoded.cards.isNotEmpty() || !decoded.text.isNullOrBlank() || decoded.suggestions.isNotEmpty())) {
                val fixedSummary = decoded.summaryText.ifBlank { buildRbmSummaryText(decoded.cards, decoded.text, decoded.suggestions) }
                return decoded.copy(summaryText = fixedSummary)
            }
        }

        val messageObj = root.objOrNull("message") ?: root
        val contentObj = messageObj.objOrNull("contentMessage") ?: messageObj
        val senderName = listOfNotNull(
            root.strOrNull("senderName"),
            root.strOrNull("botName"),
            root.strOrNull("businessName"),
            messageObj.strOrNull("senderName"),
            messageObj.strOrNull("botName"),
            contentObj.strOrNull("senderName"),
            contentObj.objOrNull("sender")?.strOrNull("name"),
            messageObj.objOrNull("sender")?.strOrNull("name")
        ).firstOrNull { it.isNotBlank() }

        val cards = mutableListOf<RbmRichCard>()
        var isCarousel = false

        val richCardObj = contentObj.objOrNull("richCard")
        if (richCardObj != null) {
            richCardObj.objOrNull("standaloneCard")?.let { standalone ->
                val cardContent = standalone.objOrNull("cardContent") ?: standalone
                parseRbmCardContent(cardContent)?.let { cards.add(it) }
            }
            richCardObj.objOrNull("carouselCard")?.let { carousel ->
                isCarousel = true
                val contents = (carousel["cardContents"] ?: carousel["content"]) as? JsonArray
                contents?.forEach { elem ->
                    (elem as? JsonObject)?.let { cardObj ->
                        parseRbmCardContent(cardObj)?.let { cards.add(it) }
                    }
                }
            }
        }

        // GSMA UP 2.0 / RCC.07 wire formats: generalPurposeCardCarousel & generalPurposeCard
        val gpCarouselObj = contentObj.objOrNull("generalPurposeCardCarousel")
            ?: messageObj.objOrNull("generalPurposeCardCarousel")
            ?: root.objOrNull("generalPurposeCardCarousel")
        if (gpCarouselObj != null) {
            isCarousel = true
            val contents = (gpCarouselObj["content"] ?: gpCarouselObj["cardContents"]) as? JsonArray
            contents?.forEach { elem ->
                (elem as? JsonObject)?.let { cardObj ->
                    val inner = cardObj.objOrNull("cardContent") ?: cardObj
                    parseRbmCardContent(inner)?.let { cards.add(it) }
                }
            }
        }

        val gpCardObj = contentObj.objOrNull("generalPurposeCard")
            ?: messageObj.objOrNull("generalPurposeCard")
            ?: root.objOrNull("generalPurposeCard")
        if (gpCardObj != null) {
            val cardContent = gpCardObj.objOrNull("content") ?: gpCardObj.objOrNull("cardContent") ?: gpCardObj
            parseRbmCardContent(cardContent)?.let { cards.add(it) }
        }

        val plainText = (contentObj.strOrNull("text") ?: messageObj.strOrNull("text"))
            ?.trim()?.takeIf { it.isNotEmpty() }
        val topSuggestions = parseRbmSuggestions(
            contentObj["suggestions"] ?: messageObj["suggestions"] ?: root["suggestions"]
        )

        if (cards.isEmpty() && plainText == null && topSuggestions.isEmpty()) {
            return null
        }

        val summary = buildRbmSummaryText(cards, plainText, topSuggestions)
        return ParsedRbmPayload(
            isCarousel = isCarousel || cards.size > 1,
            cards = cards,
            text = plainText,
            suggestions = topSuggestions,
            senderName = senderName,
            summaryText = summary
        )
    }

    /**
     * Synthesizes a horizontal carousel layout offline when a bridged RCS-to-MMS row stores
     * multiple promotional banner images in `content://mms/part` alongside flat paragraph text.
     */
    fun synthesizeBridgedMultiImageCarousel(bodyText: String, imageCount: Int): ParsedRbmPayload? {
        if (imageCount < 2) return null
        val trimmedBody = bodyText.trim()
        val urlRegex = Regex("""https?://[^\s<>()]+""", RegexOption.IGNORE_CASE)
        val paragraphs = if (trimmedBody.isNotEmpty()) {
            trimmedBody.split(Regex("\\n\\s*\\n+")).map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }

        fun extractParagraphCard(paragraph: String): RbmRichCard {
            val lines = paragraph.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val matchedUrl = urlRegex.find(paragraph)?.value?.trimEnd('.', ',', ';', ')')
            val cleanLines = lines.map { line ->
                if (matchedUrl != null) line.replace(matchedUrl, "").trim() else line
            }.filter { it.isNotEmpty() }
            val title = cleanLines.firstOrNull()
            val desc = cleanLines.drop(1).joinToString("\n").takeIf { it.isNotBlank() }
            val suggestions = if (!matchedUrl.isNullOrBlank()) {
                listOf(RbmSuggestionAction(label = "Order Now", kind = "OPEN_URL", url = matchedUrl))
            } else {
                emptyList()
            }
            return RbmRichCard(
                title = title,
                description = desc,
                mediaMimeType = "image/*",
                suggestions = suggestions
            )
        }

        return if (paragraphs.size == imageCount) {
            val cards = paragraphs.map { extractParagraphCard(it) }
            ParsedRbmPayload(
                isCarousel = true,
                cards = cards,
                text = null,
                senderName = null,
                summaryText = buildRbmSummaryText(cards, trimmedBody.takeIf { it.isNotEmpty() }, emptyList())
            )
        } else {
            val cards = List(imageCount) { RbmRichCard(mediaMimeType = "image/*") }
            val sharedUrl = urlRegex.find(trimmedBody)?.value?.trimEnd('.', ',', ';', ')')
            val sharedActions = if (!sharedUrl.isNullOrBlank()) {
                listOf(RbmSuggestionAction(label = "Open Link", kind = "OPEN_URL", url = sharedUrl))
            } else {
                emptyList()
            }
            ParsedRbmPayload(
                isCarousel = true,
                cards = cards,
                text = trimmedBody.takeIf { it.isNotEmpty() },
                suggestions = sharedActions,
                senderName = null,
                summaryText = trimmedBody
            )
        }
    }

    private fun parseRbmCardContent(cardObj: JsonObject): RbmRichCard? {
        val title = cardObj.strOrNull("title")?.trim()?.takeIf { it.isNotEmpty() }
        val description = cardObj.strOrNull("description")?.trim()?.takeIf { it.isNotEmpty() }
        val mediaObj = cardObj.objOrNull("media")
        val contentInfo = mediaObj?.objOrNull("contentInfo")
        val mediaAltText = (
            contentInfo?.strOrNull("altText")
                ?: mediaObj?.strOrNull("contentDescription")
                ?: mediaObj?.strOrNull("altText")
            )?.trim()?.takeIf { it.isNotEmpty() }
        val hasRemoteMediaUrl = !contentInfo?.strOrNull("fileUrl").isNullOrBlank() ||
            !mediaObj?.strOrNull("mediaUrl").isNullOrBlank() ||
            !mediaObj?.strOrNull("thumbnailUrl").isNullOrBlank()
        val mediaMimeType = (
            contentInfo?.strOrNull("mimeType")
                ?: mediaObj?.strOrNull("mediaContentType")
                ?: mediaObj?.strOrNull("thumbnailContentType")
                ?: mediaObj?.strOrNull("mimeType")
            )?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (hasRemoteMediaUrl) "image/*" else null
        val suggestions = parseRbmSuggestions(cardObj["suggestions"])
        if (title == null && description == null && mediaAltText == null && mediaMimeType == null && suggestions.isEmpty()) {
            return null
        }
        return RbmRichCard(
            title = title,
            description = description,
            mediaAltText = mediaAltText,
            mediaMimeType = mediaMimeType,
            suggestions = suggestions
        )
    }

    private fun parseRbmSuggestions(elem: JsonElement?): List<RbmSuggestionAction> {
        val arr = elem as? JsonArray ?: return emptyList()
        val result = mutableListOf<RbmSuggestionAction>()
        for (item in arr) {
            val obj = item as? JsonObject ?: continue
            val replyObj = obj.objOrNull("reply")
            if (replyObj != null) {
                val label = replyObj.strOrNull("displayText")?.trim()
                if (!label.isNullOrEmpty()) {
                    result.add(RbmSuggestionAction(label = label, kind = "REPLY"))
                }
                continue
            }
            val actionObj = obj.objOrNull("action")
            if (actionObj != null) {
                val label = actionObj.strOrNull("displayText")?.trim()
                if (!label.isNullOrEmpty()) {
                    val url = (
                        actionObj.objOrNull("openUrlAction")?.strOrNull("url")
                            ?: actionObj.objOrNull("urlAction")?.objOrNull("openUrl")?.strOrNull("url")
                            ?: actionObj.objOrNull("openUrl")?.strOrNull("url")
                        )?.trim()
                    val dialerObj = actionObj.objOrNull("dialerAction")
                    val phone = (
                        dialerObj?.strOrNull("phoneNumber")
                            ?: dialerObj?.objOrNull("dialPhoneNumber")?.strOrNull("phoneNumber")
                            ?: dialerObj?.objOrNull("dialEnrichedCall")?.strOrNull("phoneNumber")
                        )?.trim()
                    val mapShowLoc = actionObj.objOrNull("mapAction")?.objOrNull("showLocation")
                    val locObj = mapShowLoc?.objOrNull("location")
                    val geoUri = if (locObj != null) {
                        val lat = locObj.strOrNull("latitude")?.trim()
                        val lng = locObj.strOrNull("longitude")?.trim()
                        val locLabel = locObj.strOrNull("label")?.trim()
                        if (!lat.isNullOrEmpty() && !lng.isNullOrEmpty()) {
                            if (!locLabel.isNullOrEmpty()) {
                                "geo:$lat,$lng?q=$lat,$lng(${java.net.URLEncoder.encode(locLabel, "UTF-8")})"
                            } else {
                                "geo:$lat,$lng"
                            }
                        } else null
                    } else null
                    val mapFallbackUrl = mapShowLoc?.strOrNull("fallbackUrl")?.trim()
                    val resolvedUrl = url ?: geoUri ?: mapFallbackUrl
                    val kind = when {
                        !url.isNullOrEmpty() -> "OPEN_URL"
                        !geoUri.isNullOrEmpty() -> "OPEN_MAP"
                        !mapFallbackUrl.isNullOrEmpty() -> "OPEN_URL"
                        !phone.isNullOrEmpty() -> "DIAL"
                        else -> "ACTION"
                    }
                    result.add(
                        RbmSuggestionAction(
                            label = label,
                            kind = kind,
                            url = resolvedUrl,
                            phoneNumber = phone
                        )
                    )
                }
                continue
            }
            val directLabel = (obj.strOrNull("displayText") ?: obj.strOrNull("label"))?.trim()
            if (!directLabel.isNullOrEmpty()) {
                val url = obj.strOrNull("url")?.trim()
                val phone = obj.strOrNull("phoneNumber")?.trim()
                val kind = obj.strOrNull("kind")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (!url.isNullOrEmpty()) "OPEN_URL" else if (!phone.isNullOrEmpty()) "DIAL" else "ACTION"
                result.add(RbmSuggestionAction(label = directLabel, kind = kind, url = url, phoneNumber = phone))
            }
        }
        return result
    }

    private fun buildRbmSummaryText(
        cards: List<RbmRichCard>,
        plainText: String?,
        suggestions: List<RbmSuggestionAction>
    ): String {
        val firstCard = cards.firstOrNull()
        val cardSummary = firstCard?.let { card ->
            listOfNotNull(
                card.title?.takeIf { it.isNotBlank() },
                card.description?.takeIf { it.isNotBlank() }
            ).joinToString("\n").takeIf { it.isNotBlank() }
        }
        return cardSummary
            ?: plainText?.takeIf { it.isNotBlank() }
            ?: suggestions.joinToString(" • ") { it.label }.takeIf { it.isNotBlank() }
            ?: firstCard?.mediaAltText?.takeIf { it.isNotBlank() }
            ?: ""
    }

    private fun JsonObject.objOrNull(key: String): JsonObject? =
        (this[key] as? JsonObject)

    private fun JsonObject.strOrNull(key: String): String? =
        runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

    fun parseGsmaFtHttpXml(rawXml: String): GsmaFtHttpInfo? {
        if (rawXml.isBlank() || !rawXml.contains("<")) return null
        return runCatching {
            val factory = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = false
            }
            val parser = factory.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(rawXml))

            var fileName: String? = null
            var contentType: String? = null
            var fileSizeBytes = 0L

            var thumbName: String? = null
            var thumbType: String? = null
            var thumbSize = 0L

            var inThumbnail = false
            var currentTag: String? = null

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name?.substringAfter(':')?.lowercase(Locale.ROOT)
                        currentTag = name
                        if (name == "file-info") {
                            val typeAttr = parser.getAttributeValue(null, "type")?.lowercase(Locale.ROOT)
                            inThumbnail = typeAttr == "thumbnail"
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val text = parser.text?.trim().orEmpty()
                        if (text.isNotEmpty()) {
                            when (currentTag) {
                                "file-name" -> if (inThumbnail) {
                                    if (thumbName == null) thumbName = text
                                } else {
                                    fileName = text
                                }
                                "content-type" -> if (inThumbnail) {
                                    if (thumbType == null) thumbType = text
                                } else {
                                    contentType = text
                                }
                                "file-size" -> {
                                    val sz = text.toLongOrNull() ?: 0L
                                    if (inThumbnail) {
                                        if (thumbSize <= 0L) thumbSize = sz
                                    } else if (sz > 0L) {
                                        fileSizeBytes = sz
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name?.substringAfter(':')?.lowercase(Locale.ROOT)
                        if (name == "file-info") {
                            inThumbnail = false
                        }
                        currentTag = null
                    }
                }
                eventType = parser.next()
            }

            val finalName = fileName ?: thumbName
            val finalType = contentType ?: thumbType
            val finalSize = if (fileSizeBytes > 0L) fileSizeBytes else thumbSize
            if (finalName.isNullOrBlank() && finalType.isNullOrBlank() && finalSize <= 0L) {
                return null
            }
            val sizePart = when {
                finalSize <= 0L -> null
                finalSize < 1024L -> "$finalSize B"
                finalSize < 1024L * 1024L -> "${finalSize / 1024L} KB"
                else -> String.format(Locale.US, "%.1f MB", finalSize / (1024.0 * 1024.0))
            }
            val label = finalName ?: finalType ?: "RCS attachment"
            val summary = if (sizePart != null) "📎 $label ($sizePart)" else "📎 $label"
            GsmaFtHttpInfo(
                fileName = finalName,
                contentType = finalType,
                fileSizeBytes = finalSize,
                summaryText = summary
            )
        }.getOrNull()
    }

    fun stripHtmlOffline(rawHtml: String): String {
        if (rawHtml.isBlank()) return ""
        var text = rawHtml
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(?:p|div|li|tr|h[1-6])>"), "\n")
            .replace(Regex("<[^>]+>"), " ")
        text = text
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        text = Regex("&#(\\d+);").replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
        text = Regex("&#x([0-9a-fA-F]+);").replace(text) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && cp in 1..0x10FFFF) String(Character.toChars(cp)) else m.value
        }
        return text
            .lines()
            .map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }
}

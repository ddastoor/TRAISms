package com.example.domain.classifier

import com.example.data.db.SmsMessageEntity
import java.util.Locale

data class ExtractedContactSuggestion(
    val displayName: String,
    val organization: String? = null,
    val sourceMessageId: Long,
    val sourceExcerpt: String,
    val confidenceLabel: String
)

/**
 * 100% offline deterministic extractor that inspects incoming messages from an unsaved numeric
 * phone number to suggest a contact name (and optional company/organization) for 1-tap Save to
 * Contacts or in-app Nickname.
 *
 * Strictly skips:
 * - Already saved contacts (`contactName != null`)
 * - Alphanumeric TRAI / commercial headers and short codes (< 7 digits)
 * - OTP, banking transaction, URL/phishing, and promotional messages
 */
object UnknownContactNameExtractor {

    private const val MIN_PHONE_DIGITS = 7
    private const val MAX_MESSAGES_TO_SCAN = 20
    private const val MAX_NAME_LENGTH = 40
    private const val MAX_ORG_LENGTH = 36

    // Hard disqualifiers so OTPs, financial alerts, and link spam never produce bogus names
    private val disqualifiedMessageRegex = Regex(
        pattern = "(?:\\b(?:otp|one[-\\s]?time\\s+password|verification\\s+code|passcode|cvv|pin\\s+is|" +
            "debited|credited|a/c|acct|upi\\s+ref|utr|avl\\s+bal|available\\s+balance|click\\s+here|" +
            "unsubscribe|stop\\s+to\\s+opt\\s*out|missed\\s+call\\s+alert)\\b|https?://|www\\.)",
        option = RegexOption.IGNORE_CASE
    )

    // Leading self-introduction patterns:
    // "Hi, this is Rahul Sharma from Urban Company", "Hello I'm Priya Patel", "My name is Dr. R. Mehta"
    private val selfIntroWithOrgRegex = Regex(
        pattern = "(?:^|[.!?;,\\n]\\s*)(?:(?:hi|hello|hey|dear|good\\s+(?:morning|afternoon|evening)|namaste|greetings)[,!.:\\s-]+)?" +
            "(?:this\\s+is|i\\s*['’]?m|i\\s+am|my\\s+name\\s+is|myself)\\s+" +
            "([A-Za-z][A-Za-z.'\\-]+(?:\\s+[A-Za-z][A-Za-z.'\\-]+){0,2}?)\\s+" +
            "(?:from|at|with|representing)\\s+" +
            "([A-Za-z0-9][A-Za-z0-9&'.\\-]*(?:\\s+[A-Za-z0-9][A-Za-z0-9&'.\\-]*){0,2}?)" +
            "(?=$|[.!?,;\\n]|\\s+(?:calling|texting|messaging|regarding|about|here|to|for|and|your|is|has|will|arriving|reached|reaching)\\b)",
        option = RegexOption.IGNORE_CASE
    )

    private val selfIntroNameOnlyRegex = Regex(
        pattern = "(?:^|[.!?;,\\n]\\s*)(?:(?:hi|hello|hey|dear|good\\s+(?:morning|afternoon|evening)|namaste|greetings)[,!.:\\s-]+)?" +
            "(?:this\\s+is|i\\s*['’]?m|i\\s+am|my\\s+name\\s+is|myself)\\s+" +
            "([A-Za-z][A-Za-z.'\\-]+(?:\\s+[A-Za-z][A-Za-z.'\\-]+){0,2}?)" +
            "(?=$|[.!?,;\\n]|\\s+(?:here|calling|texting|messaging|sending|from|at|regarding|about|and|just|wanted|please|can|will|your|reaching|contacting)\\b)",
        option = RegexOption.IGNORE_CASE
    )

    // "<Name> here" or "<Name> from <Org>":
    // "Vikram Joshi here, reached the gate", "Sneha from BlueDart"
    private val nameHereWithOrgRegex = Regex(
        pattern = "(?:^|[.!?;,\\n]\\s*)(?:(?:hi|hello|hey|namaste)[,!.:\\s-]+)?" +
            "([A-Z][a-zA-Z.'\\-]+(?:\\s+[A-Z][a-zA-Z.'\\-]+){0,2})\\s+" +
            "(?:here\\s+)?(?:from|at)\\s+" +
            "([A-Z][A-Za-z0-9&.'\\-]+(?:\\s+[A-Za-z0-9&.'\\-]+){0,2})" +
            "(?=$|[.!?,;\\n]|\\s+(?:here|calling|regarding|about|delivery|order|parcel)\\b)"
    )

    private val nameHereRegex = Regex(
        pattern = "(?:^|[.!?;,\\n]\\s*)(?:(?:hi|hello|hey|namaste)[,!.:\\s-]+)?" +
            "([A-Z][a-zA-Z.'\\-]+(?:\\s+[A-Z][a-zA-Z.'\\-]+){0,2})\\s+here" +
            "(?=$|[.!?,;\\n]|\\s+(?:from|calling|at|regarding|about|reached|outside|waiting|just|please)\\b)"
    )

    // Delivery / courier / technician / service partner patterns:
    // "Your Swiggy delivery partner Arjun Kumar is arriving", "Delivery executive Ravi Verma"
    private val brandedPartnerRegex = Regex(
        pattern = "\\b[Yy]our\\s+([A-Z][A-Za-z0-9&.'\\-]+(?:\\s+[A-Z][A-Za-z0-9&.'\\-]+)?)\\s+" +
            "(?:delivery\\s+(?:partner|executive|agent|boy)|service\\s+(?:engineer|technician|partner)|technician|driver|valet|captain|rider)\\s+" +
            "([A-Z][a-zA-Z.'\\-]+(?:\\s+[A-Z][a-zA-Z.'\\-]+){0,2})" +
            "(?=$|[.!?,;\\n]|\\s+(?:is|has|will|arriving|reached|assigned|on\\s+the\\s+way)\\b)"
    )

    private val roleNameRegex = Regex(
        pattern = "\\b(?:delivery\\s+(?:partner|executive|agent)|service\\s+(?:engineer|technician)|technician|driver|valet|plumber|electrician|carpenter|courier)\\s*(?:[:\\-]\\s*|name\\s*(?:is|:)\\s*|\\s+)" +
            "([A-Z][a-zA-Z.'\\-]+(?:\\s+[A-Z][a-zA-Z.'\\-]+){0,2})" +
            "(?=$|[.!?,;\\n]|\\s+(?:is|has|will|from|calling|arriving|reached|assigned)\\b)"
    )

    // Sign-off / signature patterns at end of SMS:
    // "Thanks,\nAnanya Rao", "Regards, K. Subramanian", "- Rohan"
    // Case-insensitive ONLY on the sign-off keyword so the captured name must be properly capitalized.
    private val signOffRegex = Regex(
        pattern = "(?:^|[.!?;\\n]\\s*)(?i:regards|best\\s+regards|warm\\s+regards|thanks\\s*&\\s*regards|thanks|thank\\s+you|best|sincerely|cheers|from)[,:\\-\\s\\n]+" +
            "([A-Z][a-zA-Z.'\\-]+(?:\\s+[A-Z][a-zA-Z.'\\-]+){0,2})\\s*$"
    )

    private val dashSignatureRegex = Regex(
        pattern = "(?:\\n|[.!?;]\\s*)[\\-–—]\\s*([A-Z][a-zA-Z.'\\-]+(?:\\s+[A-Z][a-zA-Z.'\\-]+){0,2})\\s*$"
    )

    private val titlePrefixes = setOf("dr", "dr.", "mr", "mr.", "mrs", "mrs.", "ms", "ms.", "prof", "prof.")

    private val stopwordTokens = setOf(
        "hi", "hello", "hey", "dear", "sir", "madam", "mam", "bro", "dude", "friend",
        "team", "support", "customer", "care", "service", "services", "helpdesk", "admin",
        "user", "member", "client", "guest", "visitor", "owner", "manager", "office",
        "available", "unavailable", "busy", "free", "fine", "good", "great", "ok", "okay",
        "yes", "no", "not", "sorry", "thanks", "thank", "please", "pls", "plz", "kindly",
        "here", "there", "now", "today", "tomorrow", "yesterday", "tonight", "later", "soon",
        "late", "early", "ready", "done", "coming", "reaching", "reached", "outside", "waiting",
        "home", "house", "flat", "floor", "gate", "road", "street", "building", "tower",
        "urgent", "important", "update", "alert", "notice", "reminder", "message", "sms", "text",
        "call", "calling", "called", "phone", "mobile", "number", "contact", "reply", "send",
        "delivery", "order", "package", "parcel", "shipment", "courier", "booking", "ticket",
        "account", "bank", "card", "loan", "credit", "debit", "payment", "bill", "invoice",
        "offer", "discount", "sale", "deal", "promo", "new", "old", "the", "this", "that",
        "your", "my", "our", "their", "his", "her", "its", "from", "with", "about", "regarding",
        "just", "only", "very", "really", "actually", "currently", "still", "already", "almost",
        "stuck", "trying", "going", "looking", "getting", "having", "doing", "making", "taking",
        "driving", "walking", "working", "sleeping", "eating", "meeting", "sick", "tired", "happy",
        "sad", "angry", "confused", "lost", "safe", "back", "away", "out", "in", "on", "off", "up",
        "down", "inside", "downstairs", "upstairs", "nearby", "around", "near", "at", "by", "for",
        "to", "of", "and", "or", "but", "if", "so", "as", "is", "am", "are", "was", "were", "be",
        "been", "being", "will", "would", "can", "could", "should", "may", "might", "must",
        "someone", "anyone", "everyone", "nobody", "nothing", "something", "everything",
        "driver", "partner", "executive", "agent", "technician", "engineer", "valet", "rider",
        "captain", "plumber", "electrician", "carpenter", "guard", "security", "reception",
        "regards", "wishes", "again", "lot", "noted", "got", "it", "airport", "station",
        "hotel", "mall", "hospital", "clinic", "school", "college"
    )

    private val invalidOrgTokens = setOf(
        "the", "my", "your", "our", "a", "an", "here", "there", "home", "office", "phone",
        "mobile", "number", "outside", "gate", "downstairs", "nearby", "yesterday", "today"
    )

    /**
     * Checks whether [rawAddress] qualifies as an unknown personal/service phone number
     * eligible for automatic contact name suggestion.
     */
    fun isEligibleUnknownNumber(
        rawAddress: String,
        resolvedContactName: String?,
        customNickname: String?,
        isGroupThread: Boolean = false,
        isBlockedSender: Boolean = false
    ): Boolean {
        if (isGroupThread || isBlockedSender) return false
        if (!resolvedContactName.isNullOrBlank()) return false
        if (!customNickname.isNullOrBlank()) return false
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("NUM_") || trimmed.startsWith("GRP_")) return false
        if (PhoneAndSenderNormalizer.classifySenderType(trimmed) != SenderAddressType.FULL_NUMERIC_PHONE) return false
        val digitCount = trimmed.count { it.isDigit() }
        return digitCount >= MIN_PHONE_DIGITS
    }

    /**
     * Scans incoming messages (newest first, up to [MAX_MESSAGES_TO_SCAN]) and returns the
     * highest-confidence contact suggestion, or `null` if no trustworthy name introduction is found.
     */
    fun extractSuggestion(
        rawAddress: String,
        messages: List<SmsMessageEntity>,
        resolvedContactName: String? = null,
        customNickname: String? = null,
        isGroupThread: Boolean = false,
        isBlockedSender: Boolean = false
    ): ExtractedContactSuggestion? {
        if (!isEligibleUnknownNumber(
                rawAddress = rawAddress,
                resolvedContactName = resolvedContactName,
                customNickname = customNickname,
                isGroupThread = isGroupThread,
                isBlockedSender = isBlockedSender
            )
        ) {
            return null
        }

        val candidates = messages
            .asSequence()
            .filter { it.isIncoming && !it.isHiddenReaction && it.body.isNotBlank() && it.contactName.isNullOrBlank() }
            .sortedByDescending { it.timestampMillis }
            .take(MAX_MESSAGES_TO_SCAN)

        for (msg in candidates) {
            val suggestion = extractFromSingleMessage(msg.id, msg.body)
            if (suggestion != null) return suggestion
        }
        return null
    }

    internal fun extractFromSingleMessage(
        messageId: Long,
        rawBody: String
    ): ExtractedContactSuggestion? {
        val body = rawBody.trim()
        if (body.length < 5 || body.length > 1000) return null
        if (disqualifiedMessageRegex.containsMatchIn(body)) return null

        // 1. Self-introduction with company/organization ("Hi this is Rahul Sharma from Urban Company")
        selfIntroWithOrgRegex.find(body)?.let { match ->
            val rawName = match.groupValues[1]
            val rawOrg = match.groupValues[2]
            val cleanName = sanitizeAndValidatePersonName(rawName)
            val cleanOrg = sanitizeAndValidateOrganization(rawOrg)
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = cleanOrg,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Self-introduction"
                )
            }
        }

        // 2. Branded delivery / service partner ("Your Swiggy delivery partner Arjun Kumar")
        brandedPartnerRegex.find(body)?.let { match ->
            val rawOrg = match.groupValues[1]
            val rawName = match.groupValues[2]
            val cleanName = sanitizeAndValidatePersonName(rawName)
            val cleanOrg = sanitizeAndValidateOrganization(rawOrg)
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = cleanOrg,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Service partner"
                )
            }
        }

        // 3. Self-introduction name only ("Hi, I'm Priya Patel", "My name is Dr. R. Mehta")
        selfIntroNameOnlyRegex.find(body)?.let { match ->
            val cleanName = sanitizeAndValidatePersonName(match.groupValues[1])
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = null,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Self-introduction"
                )
            }
        }

        // 4. "<Name> from <Org>" / "<Name> here from <Org>"
        nameHereWithOrgRegex.find(body)?.let { match ->
            val cleanName = sanitizeAndValidatePersonName(match.groupValues[1])
            val cleanOrg = sanitizeAndValidateOrganization(match.groupValues[2])
            if (cleanName != null && cleanOrg != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = cleanOrg,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Sender intro"
                )
            }
        }

        // 5. "<Name> here"
        nameHereRegex.find(body)?.let { match ->
            val cleanName = sanitizeAndValidatePersonName(match.groupValues[1])
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = null,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Sender intro"
                )
            }
        }

        // 6. Role-prefixed name ("Delivery executive Ravi Verma", "Technician: Suresh Nair")
        roleNameRegex.find(body)?.let { match ->
            val cleanName = sanitizeAndValidatePersonName(match.groupValues[1])
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = null,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Service partner"
                )
            }
        }

        // 7. Sign-off ("Regards, Ananya Rao", "Thanks,\nKaran Mehta")
        signOffRegex.find(body)?.let { match ->
            val cleanName = sanitizeAndValidatePersonName(match.groupValues[1])
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = null,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Message sign-off"
                )
            }
        }

        // 8. Dash signature at end of message ("- Rohan Kapoor")
        dashSignatureRegex.find(body)?.let { match ->
            val cleanName = sanitizeAndValidatePersonName(match.groupValues[1])
            if (cleanName != null) {
                return ExtractedContactSuggestion(
                    displayName = cleanName,
                    organization = null,
                    sourceMessageId = messageId,
                    sourceExcerpt = buildExcerpt(match.value),
                    confidenceLabel = "Message sign-off"
                )
            }
        }

        return null
    }

    internal fun sanitizeAndValidatePersonName(raw: String): String? {
        val trimmed = raw.trim().trimEnd('.', ',', ';', ':', '-', '!', '?')
        if (trimmed.isEmpty() || trimmed.length > MAX_NAME_LENGTH) return null
        if (trimmed.any { it.isDigit() }) return null

        val rawTokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (rawTokens.isEmpty() || rawTokens.size > 3) return null

        // Drop trailing stopword if regex captured one (e.g., "Rahul calling" -> "Rahul")
        val prunedTokens = rawTokens.toMutableList()
        while (prunedTokens.size > 1 && prunedTokens.last().lowercase(Locale.ROOT) in stopwordTokens) {
            prunedTokens.removeAt(prunedTokens.lastIndex)
        }
        if (prunedTokens.isEmpty()) return null

        // Count substantive (non-title, non-initial) name words
        var substantiveCount = 0
        val formattedTokens = ArrayList<String>(prunedTokens.size)
        for ((index, token) in prunedTokens.withIndex()) {
            val lower = token.lowercase(Locale.ROOT)
            val bareLower = lower.trimEnd('.')
            if (index == 0 && lower in titlePrefixes) {
                formattedTokens.add(formatTitleToken(bareLower))
                continue
            }
            if (bareLower in stopwordTokens) return null
            val isSingleInitial = token.length <= 2 && token[0].isLetter() && (token.length == 1 || token[1] == '.')
            if (isSingleInitial) {
                // Allow initials only as part of a multi-token name (e.g., "A. Verma" or "Dr. R. Mehta")
                if (prunedTokens.size == 1) return null
                formattedTokens.add("${token[0].uppercaseChar()}.")
                continue
            }
            if (token.length < 2 || token.length > 24) return null
            if (!token.all { it.isLetter() || it == '\'' || it == '’' || it == '-' || it == '.' }) return null
            substantiveCount++
            formattedTokens.add(formatNameWord(token))
        }

        if (substantiveCount == 0) return null
        val result = formattedTokens.joinToString(" ")
        return result.takeIf { it.length in 2..MAX_NAME_LENGTH }
    }

    private fun sanitizeAndValidateOrganization(raw: String): String? {
        val trimmed = raw.trim().trimEnd('.', ',', ';', ':', '-', '!', '?')
        if (trimmed.length < 2 || trimmed.length > MAX_ORG_LENGTH) return null
        val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        while (tokens.size > 1 && tokens.last().trimEnd('.', ',', ';', ':').lowercase(Locale.ROOT) in stopwordTokens) {
            tokens.removeAt(tokens.lastIndex)
        }
        if (tokens.isEmpty() || tokens.size > 3) return null
        tokens[tokens.lastIndex] = tokens.last().trimEnd('.', ',', ';', ':', '-', '!', '?')
        if (tokens.last().isEmpty()) tokens.removeAt(tokens.lastIndex)
        if (tokens.isEmpty()) return null
        if (tokens.all { it.lowercase(Locale.ROOT) in invalidOrgTokens || it.lowercase(Locale.ROOT) in stopwordTokens }) {
            return null
        }
        if (tokens.first().lowercase(Locale.ROOT) in invalidOrgTokens) return null
        return tokens.joinToString(" ") { word ->
            if (word.any { it.isUpperCase() }) word else formatNameWord(word)
        }
    }

    private fun formatTitleToken(bareLower: String): String =
        bareLower.replaceFirstChar { it.titlecase(Locale.ROOT) } + "."

    private fun formatNameWord(word: String): String {
        // Preserve intentional internal capitals like McDonald / O'Connor / DeSouza
        val hasMixedCase = word.any { it.isUpperCase() } && word.any { it.isLowerCase() }
        if (hasMixedCase && word[0].isUpperCase()) return word
        return word.split("-").joinToString("-") { part ->
            part.split("'").joinToString("'") { sub ->
                sub.lowercase(Locale.ROOT).replaceFirstChar { ch -> ch.titlecase(Locale.ROOT) }
            }
        }
    }

    private fun buildExcerpt(matchedText: String): String {
        val compact = matchedText
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimStart('.', ',', ';', ':', '-', '!', '?')
            .trim()
        return if (compact.length <= 58) compact else compact.take(55).trimEnd() + "…"
    }
}

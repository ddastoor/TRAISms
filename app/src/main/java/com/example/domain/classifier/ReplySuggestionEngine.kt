package com.example.domain.classifier

import java.util.Locale

/**
 * Short reply suggestions for a received personal message, worked out on the phone with simple rules (no network, no
 * model download). Android's own notification "smart replies" mostly appear only on Pixels; these give every phone
 * one-tap replies in the chat and in the notification. Suggestions are plain GSM-7 text (no emoji), so they never turn
 * a reply into a more expensive Unicode SMS.
 */
object ReplySuggestionEngine {

    private val whereOrWhenRegex = Regex(
        """(?i)\b(?:where\s+are\s+(?:you|u)|where\s+r\s+u|when\s+(?:will|are|r)\s+(?:you|u)|what\s+time|eta|reached|how\s+(?:far|long)|coming\??|on\s+the\s+way|leaving)\b"""
    )
    private val callRequestRegex = Regex(
        """(?i)\b(?:call\s+me|give\s+(?:me\s+)?a\s+call|can\s+(?:you|u)\s+call|call\s+back|pls\s+call|please\s+call|ring\s+me)\b"""
    )
    private val thanksRegex = Regex("""(?i)\b(?:thanks|thank\s+you|thx|thnx|ty)\b""")
    private val greetingRegex = Regex("""(?i)^\s*(?:hi|hello|hey|hii+|good\s+(?:morning|afternoon|evening|night))\b""")
    private val freeRegex = Regex(
        """(?i)\b(?:are\s+(?:you|u)\s+free|free\s+(?:now|today|tonight|tomorrow)|can\s+we\s+meet|shall\s+we|let'?s\s+meet|available)\b"""
    )
    private val okRegex = Regex("""(?i)\b(?:ok(?:ay)?|done|sure|noted|fine)\b""")

    /** Up to three suggestions for [incomingBody]; empty for blank text. */
    fun suggest(incomingBody: String): List<String> {
        val body = incomingBody.trim()
        if (body.isEmpty()) return emptyList()
        val lower = body.lowercase(Locale.ROOT)
        val suggestions = when {
            callRequestRegex.containsMatchIn(body) -> listOf("Calling you now", "Call you in 5", "Can't talk now, will call back")
            whereOrWhenRegex.containsMatchIn(body) -> listOf("On my way", "Reached", "Call you in 5")
            freeRegex.containsMatchIn(body) -> listOf("Yes, I'm free", "Not today", "Will let you know")
            thanksRegex.containsMatchIn(body) -> listOf("Welcome!", "Anytime", "No problem")
            greetingRegex.containsMatchIn(body) -> {
                val greeting = when {
                    lower.contains("good morning") -> "Good morning!"
                    lower.contains("good night") -> "Good night!"
                    lower.contains("good evening") -> "Good evening!"
                    else -> "Hi!"
                }
                listOf(greeting, "How are you?", "Call you in 5")
            }
            body.endsWith("?") -> listOf("Yes", "No", "Will call you")
            okRegex.containsMatchIn(body) -> listOf("Great, thanks", "OK", "Talk later")
            else -> listOf("OK", "Thanks", "Call you in 5")
        }
        return suggestions.take(3)
    }
}

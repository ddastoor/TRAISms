package com.example.domain.classifier

import java.util.Locale

/** An SMS opt-out the sender asked for: text [keyword] to [destination] (a short code or mobile number). */
data class OptOutInstruction(
    val keyword: String,
    val destination: String
)

/**
 * Finds SMS opt-out instructions in promotional messages, fully offline:
 * "Reply STOP to 56161", "To unsubscribe, SMS STOP 25 to 70650 12345", "Send UNSUB to 56767",
 * or a bare "Reply STOP" from a numeric sender (the reply goes back to that number).
 *
 * Only SMS opt-outs are returned: link / missed-call opt-outs, alphanumeric (DLT header) destinations that cannot
 * receive SMS, emergency numbers and TRAI's 1909 (handled separately as DND registration) are ignored.
 */
object PromoOptOutDetector {

    private const val KEYWORD = """stop\s?all|stop|unsubscribe|unsub|opt[\s-]?out|end"""

    // "<verb> STOP [code] to <number>" - the code is at most two short tokens ("STOP 25", "STOP HDFC").
    private val explicitInstruction = Regex(
        """(?i)\b(?:reply|sms|send|text|msg|message|type)\s+["'“‘]?($KEYWORD)((?:\s+[a-z0-9]{1,12}){0,2}?)["'”’]?""" +
            """\s+(?:to|on)\s+(\+?\d[\d\s-]{3,15}\d)"""
    )

    // "Reply STOP to opt out" with no number: the reply goes to the sender itself.
    private val bareReply = Regex("""(?i)\breply\s+["'“‘]?($KEYWORD)\b(?!\s+(?:to|on)\s+\+?\d)""")

    private val blockedDestinations = setOf("1909", "100", "101", "102", "108", "112", "1930")

    fun detect(body: String, senderAddress: String): OptOutInstruction? {
        if (body.isBlank()) return null
        explicitInstruction.find(body)?.let { match ->
            val destination = normalizeDestination(match.groupValues[3]) ?: return@let
            val keyword = buildKeyword(match.groupValues[1], match.groupValues[2]) ?: return@let
            return OptOutInstruction(keyword = keyword, destination = destination)
        }
        bareReply.find(body)?.let { match ->
            val destination = normalizeDestination(senderAddress) ?: return null
            val keyword = buildKeyword(match.groupValues[1], "") ?: return null
            return OptOutInstruction(keyword = keyword, destination = destination)
        }
        return null
    }

    private fun buildKeyword(verb: String, code: String): String? {
        val base = verb.uppercase(Locale.ROOT).replace(Regex("""[\s-]+"""), "")
        val tokens = code.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            // "Reply STOP to ..." must not swallow the word "to"; codes are short alphanumerics only.
            .takeWhile { it.lowercase(Locale.ROOT) !in setOf("to", "on", "for", "and") }
        val keyword = (listOf(base) + tokens.map { it.uppercase(Locale.ROOT) }).joinToString(" ")
        return keyword.takeIf { it.length in 3..24 }
    }

    /** Digits-only short code (5-6 digits) or mobile number; null for anything that cannot receive an opt-out SMS. */
    private fun normalizeDestination(raw: String): String? {
        val unwrapped = PhoneAndSenderNormalizer.unwrapTransportAddress(raw).trim()
        if (unwrapped.any { it.isLetter() }) return null
        val digits = unwrapped.filter { it.isDigit() }
        if (digits in blockedDestinations) return null
        return when {
            digits.length in 5..6 -> digits
            digits.length in 10..13 -> if (unwrapped.startsWith("+")) "+$digits" else digits
            else -> null
        }
    }
}

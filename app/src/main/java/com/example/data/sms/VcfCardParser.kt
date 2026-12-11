package com.example.data.sms

import java.io.ByteArrayOutputStream
import java.util.Locale

data class ParsedVcfCard(
    val fullName: String,
    val phone: String? = null,
    val email: String? = null,
    val organization: String? = null
)

/**
 * Pure-Kotlin vCard 2.1 / 3.0 / 4.0 parser extracting display name, phone, email,
 * and organization 100% offline.
 */
object VcfCardParser {

    private val groupPrefixRegex = Regex("^item\\d+\\.", RegexOption.IGNORE_CASE)
    private val unfoldRegex = Regex("\\r?\\n[ \\t]")
    private val lineBreakRegex = Regex("\\r?\\n")

    /**
     * Joins quoted-printable soft line breaks ("=" at end of line) only inside properties that declare
     * QUOTED-PRINTABLE. A blanket replace also merged base64 PHOTO lines ending in "=" padding (or any value ending
     * in "=") with the next property, so e.g. the TEL line after a photo was lost.
     */
    private fun joinQuotedPrintableSoftBreaks(text: String): String {
        val out = StringBuilder(text.length)
        var inQuotedPrintable = false
        for (line in text.split(lineBreakRegex)) {
            if (!inQuotedPrintable) {
                inQuotedPrintable = line.substringBefore(':').contains("QUOTED-PRINTABLE", ignoreCase = true)
            }
            if (inQuotedPrintable && line.endsWith("=")) {
                out.append(line, 0, line.length - 1)
            } else {
                out.append(line).append('\n')
                inQuotedPrintable = false
            }
        }
        return out.toString()
    }

    fun parse(vCardText: String): ParsedVcfCard? {
        if (vCardText.isBlank()) return null

        val normalizedBreaks = joinQuotedPrintableSoftBreaks(vCardText)
        val unfolded = unfoldRegex.replace(normalizedBreaks, "")

        var fnName: String? = null
        var structuredName: String? = null
        var phone: String? = null
        var email: String? = null
        var organization: String? = null

        for (rawLine in unfolded.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val colonIdx = line.indexOf(':')
            if (colonIdx <= 0) continue

            val headerPart = line.substring(0, colonIdx)
            val rawValue = line.substring(colonIdx + 1)
            val headerTokens = headerPart.split(';')
            val propName = groupPrefixRegex.replace(headerTokens.first().trim(), "")
                .uppercase(Locale.ROOT)
            val isQuotedPrintable = headerTokens.drop(1).any { token ->
                token.contains("QUOTED-PRINTABLE", ignoreCase = true)
            }
            val decodedValue = if (isQuotedPrintable) decodeQuotedPrintable(rawValue) else rawValue

            when (propName) {
                "FN" -> {
                    val clean = unescapeVCardValue(decodedValue)
                    if (clean.isNotBlank() && fnName == null) {
                        fnName = clean
                    }
                }
                "N" -> {
                    if (structuredName == null) {
                        // N:Family;Given;Additional;Prefix;Suffix
                        val parts = decodedValue.split(';').map { unescapeVCardValue(it) }
                        val ordered = listOfNotNull(
                            parts.getOrNull(3)?.takeIf { it.isNotBlank() },
                            parts.getOrNull(1)?.takeIf { it.isNotBlank() },
                            parts.getOrNull(2)?.takeIf { it.isNotBlank() },
                            parts.getOrNull(0)?.takeIf { it.isNotBlank() },
                            parts.getOrNull(4)?.takeIf { it.isNotBlank() }
                        ).joinToString(" ")
                        if (ordered.isNotBlank()) {
                            structuredName = ordered
                        }
                    }
                }
                "TEL" -> {
                    if (phone == null) {
                        val clean = unescapeVCardValue(decodedValue)
                            .removePrefix("tel:")
                            .removePrefix("TEL:")
                            .trim()
                        if (clean.isNotBlank()) {
                            phone = clean
                        }
                    }
                }
                "EMAIL" -> {
                    if (email == null) {
                        val clean = unescapeVCardValue(decodedValue)
                            .removePrefix("mailto:")
                            .removePrefix("MAILTO:")
                            .trim()
                        if (clean.isNotBlank()) {
                            email = clean
                        }
                    }
                }
                "ORG" -> {
                    if (organization == null) {
                        val orgJoined = decodedValue.split(';')
                            .map { unescapeVCardValue(it) }
                            .filter { it.isNotBlank() }
                            .joinToString(", ")
                        if (orgJoined.isNotBlank()) {
                            organization = orgJoined
                        }
                    }
                }
            }
        }

        val resolvedName = fnName
            ?: structuredName
            ?: phone
            ?: email
            ?: return null

        return ParsedVcfCard(
            fullName = resolvedName,
            phone = phone,
            email = email,
            organization = organization
        )
    }

    private fun decodeQuotedPrintable(input: String): String {
        val bytes = ByteArrayOutputStream()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            if (ch == '=' && i + 2 < input.length) {
                val hex = input.substring(i + 1, i + 3)
                val parsed = hex.toIntOrNull(16)
                if (parsed != null) {
                    bytes.write(parsed)
                    i += 3
                    continue
                }
            }
            bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    private fun unescapeVCardValue(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if (ch == '\\' && i + 1 < raw.length) {
                when (raw[i + 1]) {
                    'n', 'N' -> {
                        sb.append(' ')
                        i += 2
                        continue
                    }
                    ',', ';', '\\', ':' -> {
                        sb.append(raw[i + 1])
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
}

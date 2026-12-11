package com.example.domain.classifier

import android.telephony.PhoneNumberUtils
import java.util.Locale

enum class SenderAddressType {
    ALPHANUMERIC_HEADER,
    COMMERCIAL_SHORTCODE,
    FULL_NUMERIC_PHONE
}

object PhoneAndSenderNormalizer {

    private val letterRegex = Regex("[A-Za-z]")
    private val digitsOnlyRegex = Regex("[^0-9]")
    private val whitespaceCollapseRegex = Regex("\\s+")
    private val schemePrefixRegex = Regex("^(?i)(?:tel|sips?|smsto|sms|mmsto|mms|rbm|bot):")
    private val mmsTypeSuffixRegex = Regex("(?i)/TYPE=(?:PLMN|IPv4|IPv6).*$")
    private val iddDoubleZeroRegex = Regex("^00([1-9]\\d{6,})$")
    private val rbmAgentPrefixRegex = Regex("^(?i)(?:rbm|bot):")
    private val rbmAgentDomainRegex = Regex("(?i)(?:@rbm\\.|@botplatform\\.|\\.rbm\\.goog$)")
    private val rbmAgentSuffixRegex = Regex("(?i)[_.-]+(?:agent|bot)$")
    private val rbmTokenSplitRegex = Regex("[_.-]+")
    private val upperInitialismTokens = setOf(
        "sbi", "hdfc", "icici", "idfc", "idbi", "hsbc", "pnb", "rbl",
        "lic", "irctc", "bsnl", "mtnl", "uidai", "epfo", "npci", "rbi",
        "trai", "pvr", "kfc", "bmw", "tvs", "upi", "emi", "otp", "kyc",
        "gst", "uk", "usa", "uae", "ai"
    )
    private val commonEightCharWords = setOf(
        "official", "services", "airlines", "payments", "delivery",
        "pharmacy", "hospital", "wellness", "shopping", "clothing",
        "footwear", "builders", "ventures", "holidays", "bookings",
        "mobility", "recharge", "security", "advisors", "partners",
        "exchange", "holdings", "networks", "wireless", "software",
        "products", "national", "regional", "customer", "business",
        "commerce", "platform", "verified", "messages"
    )
    private val placeholderSenders = setOf(
        "insert-address-token",
        "unknown",
        "unknown_sender",
        "anonymous"
    )

    fun isRbmAgentAddress(rawAddress: String): Boolean {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty()) return false
        return rbmAgentPrefixRegex.containsMatchIn(trimmed) ||
            rbmAgentDomainRegex.containsMatchIn(trimmed)
    }

    /**
     * The title to show for a sender that is not a saved contact: a known DLT header becomes its business name
     * ("VM-HDFCBK-T" -> "HDFC Bank", via [SenderDirectory]); everything else goes through [formatDisplaySender].
     */
    fun formatSenderTitle(rawAddress: String): String =
        SenderDirectory.readableName(rawAddress) ?: formatDisplaySender(rawAddress)

    /**
     * Converts machine-generated RBM bot handles (for example `burger_king_india_ixyeuooe_agent@rbm.goog`)
     * into readable brand titles (`Burger King India`) 100% offline while leaving TRAI headers,
     * shortcodes, phone numbers, and plain display names untouched.
     */
    fun formatDisplaySender(rawAddress: String): String {
        val trimmed = rawAddress.trim()
        if (trimmed.isEmpty() || !isRbmAgentAddress(trimmed)) return rawAddress

        val withoutScheme = schemePrefixRegex.replace(trimmed, "").trim()
        val localPart = withoutScheme.substringBefore('@').trim()
        if (localPart.isEmpty()) return trimmed

        val hadAgentSuffix = rbmAgentSuffixRegex.containsMatchIn(localPart)
        val strippedSuffix = if (hadAgentSuffix) {
            rbmAgentSuffixRegex.replace(localPart, "").trim()
        } else {
            localPart
        }

        val rawTokens = rbmTokenSplitRegex.split(strippedSuffix).filter { it.isNotBlank() }
        if (rawTokens.isEmpty()) return trimmed

        val cleanTokens = if (rawTokens.size >= 2) {
            val lastLower = rawTokens.last().lowercase(Locale.ROOT)
            val isOpaqueAlnumHash = lastLower.any { it.isDigit() } &&
                lastLower.length >= 4 &&
                lastLower.all { it.isLetterOrDigit() } &&
                lastLower !in setOf("24x7", "360")
            val isConsole8CharId = hadAgentSuffix &&
                lastLower.length == 8 &&
                lastLower.all { it in 'a'..'z' || it in '0'..'9' } &&
                lastLower !in commonEightCharWords
            if (isOpaqueAlnumHash || isConsole8CharId) {
                rawTokens.dropLast(1)
            } else {
                rawTokens
            }
        } else {
            rawTokens
        }

        if (cleanTokens.isEmpty()) return trimmed
        return cleanTokens.joinToString(" ") { token ->
            val lower = token.lowercase(Locale.ROOT)
            when {
                lower in upperInitialismTokens -> lower.uppercase(Locale.ROOT)
                token.all { it.isUpperCase() } && token.length in 2..4 -> token
                else -> lower.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                }
            }
        }
    }

    fun isPlaceholderSender(rawAddress: String): Boolean {
        val unwrapped = unwrapTransportAddress(rawAddress).lowercase(Locale.ROOT)
        return unwrapped.isEmpty() || unwrapped in placeholderSenders
    }

    fun normalizeEpochMillis(rawTimestamp: Long, fallbackMillis: Long): Long = when {
        rawTimestamp <= 0L -> fallbackMillis
        rawTimestamp < 10_000_000_000L -> rawTimestamp * 1000L
        else -> rawTimestamp
    }

    /**
     * Repairs GSM 03.38 7-bit decoding artifacts where ASCII `_` (`0x5F`) transmitted directly
     * in an alphanumeric sender header decodes as `§` (`0x5F` in GSM-7 default alphabet),
     * restoring canonical TRAI DLT headers such as `VM§HDFCBK§T` -> `VM_HDFCBK_T`.
     */
    fun repairGsm7AlphanumericAddress(rawAddress: String): String {
        if ('§' !in rawAddress || '@' in rawAddress) return rawAddress
        return if (letterRegex.containsMatchIn(rawAddress)) {
            rawAddress.replace('§', '_')
        } else {
            rawAddress
        }
    }

    /**
     * Strips transport-level URI schemes (`tel:`, `sip:`, `sips:`, `smsto:`),
     * OMA MMS `/TYPE=PLMN` suffixes, URI parameters, and `@ims...` domains on numeric handles.
     */
    fun unwrapTransportAddress(rawAddress: String): String {
        var cleaned = rawAddress.trim()
        if (cleaned.isEmpty()) return ""
        cleaned = schemePrefixRegex.replace(cleaned, "").trim()
        cleaned = cleaned.trimStart('/').trim()
        cleaned = mmsTypeSuffixRegex.replace(cleaned, "").trim()
        cleaned = cleaned.substringBefore('?').trim()
        cleaned = cleaned.substringBefore(';').trim()
        if ('@' in cleaned) {
            val localPart = cleaned.substringBefore('@').trim()
            val localDigits = digitsOnlyRegex.replace(localPart, "")
            if (!letterRegex.containsMatchIn(localPart) && localDigits.length >= 7) {
                cleaned = localPart
            }
        }
        cleaned = repairGsm7AlphanumericAddress(cleaned)
        return iddDoubleZeroRegex.replace(cleaned, "+$1")
    }

    /**
     * Parses RFC 5724 / Android `sms:` / `smsto:` / `mms:` / `mmsto:` URIs safely,
     * preserving percent-encoded parameters (`?body=A%26B`), stripping leading hierarchical `//`,
     * and normalizing semicolon/comma multi-recipient lists.
     */
    fun parseMessagingUri(uri: android.net.Uri?): Pair<String, String?> {
        if (uri == null) return "" to null
        val rawSsp = uri.encodedSchemeSpecificPart
            ?: uri.schemeSpecificPart
            ?: return "" to null
        val rawAddressPart = rawSsp.substringBefore('?')
        val rawQuery = rawSsp.substringAfter('?', "")
        val decodedAddress = android.net.Uri.decode(rawAddressPart)
            .trim()
            .trimStart('/')
            .trim()
        val cleanRecipient = decodedAddress
            .split(';', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(", ")

        var queryBody: String? = null
        if (rawQuery.isNotEmpty()) {
            for (param in rawQuery.split('&')) {
                val eqIdx = param.indexOf('=')
                if (eqIdx <= 0) continue
                val key = android.net.Uri.decode(param.substring(0, eqIdx)).trim().lowercase(Locale.ROOT)
                if (key == "body" || key == "sms_body") {
                    val rawVal = param.substring(eqIdx + 1)
                    queryBody = android.net.Uri.decode(rawVal.replace("+", "%20"))
                    break
                }
            }
        }
        return cleanRecipient to queryBody
    }

    /**
     * Classifies raw SMS originating address into:
     * 1) ALPHANUMERIC_HEADER (e.g., VM-HDFCBK-T, NHS, AMAZON, GOVUK)
     * 2) COMMERCIAL_SHORTCODE (3 to 6 digits, e.g., 56767, 127001, 22395, 7726)
     * 3) FULL_NUMERIC_PHONE (7 to 15+ digits, e.g., +919876543210, +14155552671)
     */
    fun classifySenderType(rawAddress: String): SenderAddressType {
        val unwrapped = unwrapTransportAddress(rawAddress)
        if (unwrapped.isEmpty()) return SenderAddressType.ALPHANUMERIC_HEADER

        if (letterRegex.containsMatchIn(unwrapped)) {
            return SenderAddressType.ALPHANUMERIC_HEADER
        }

        val digits = digitsOnlyRegex.replace(unwrapped, "")
        return when {
            digits.length in 3..6 -> SenderAddressType.COMMERCIAL_SHORTCODE
            digits.length >= 7 -> SenderAddressType.FULL_NUMERIC_PHONE
            else -> SenderAddressType.COMMERCIAL_SHORTCODE
        }
    }

    /**
     * Produces a canonical thread/sender key so messages from the same phone number
     * or same TRAI DLT core header group cleanly.
     */
    fun normalizeThreadKey(rawAddress: String): String {
        val unwrapped = unwrapTransportAddress(rawAddress)
        if (unwrapped.isEmpty()) return "UNKNOWN_SENDER"

        return when (classifySenderType(unwrapped)) {
            SenderAddressType.ALPHANUMERIC_HEADER -> {
                unwrapped.uppercase(Locale.ROOT).replace(whitespaceCollapseRegex, "-")
            }
            SenderAddressType.COMMERCIAL_SHORTCODE -> {
                digitsOnlyRegex.replace(unwrapped, "")
            }
            SenderAddressType.FULL_NUMERIC_PHONE -> {
                val normalized = runCatching { PhoneNumberUtils.normalizeNumber(unwrapped) }
                    .getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?: unwrapped
                val digits = digitsOnlyRegex.replace(normalized, "")
                // Match last 10 digits for consistent domestic/+country-code grouping when >= 10 digits
                if (digits.length >= 10) {
                    "NUM_${digits.takeLast(10)}"
                } else {
                    "NUM_$digits"
                }
            }
        }
    }

    /**
     * Extracts normalized lookup key for fast O(1) Contact phone matching.
     */
    fun contactMatchKey(phone: String): String? {
        val unwrapped = unwrapTransportAddress(phone)
        if (unwrapped.isEmpty() || letterRegex.containsMatchIn(unwrapped)) return null
        val digits = digitsOnlyRegex.replace(unwrapped, "")
        if (digits.length < 7) return null
        return if (digits.length >= 10) digits.takeLast(10) else digits
    }
}

package com.example.domain.security

import android.net.Uri
import com.example.data.db.SmsCategory
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderAddressType
import java.util.Locale

data class ScamAssessment(
    val isSuspicious: Boolean,
    val riskScore: Int,
    val reasons: List<String>,
    val detectedUrls: List<String>,
    val hasApkLink: Boolean,
    val hasRawIpUrl: Boolean,
    val hasShortenerUrl: Boolean,
    val isVerifiedDltHeader: Boolean
)

/**
 * 100% offline smishing, fake-KYC, `.apk` sideloading, raw-IP, and shortened-URL analyzer.
 * Uses pure Kotlin Regex and `android.net.Uri` with zero network I/O.
 */
object ScamShieldDetector {

    private val traiDltHeaderRegex = Regex(
        "(?i)^(?:[A-Z0-9]{2,3}[-\\s_])?[A-Z0-9]{2,18}(?:[-\\s_][A-Z0-9]{1,12})*[-\\s_]([PSTG])$"
    )
    private val httpUrlRegex = Regex(
        """(?i)\bhttps?://[^\s<>"'\)\]]+"""
    )
    private val bareShortenerRegex = Regex(
        """(?i)\b(?:bit\.ly|tinyurl\.com|cutt\.ly|rb\.gy|shorturl\.at|is\.gd|t\.co|ow\.ly|tiny\.cc|goo\.gl)/[^\s<>"'\)\]]+"""
    )
    private val rawIpUrlRegex = Regex(
        """(?i)^https?://(?:\d{1,3}\.){3}\d{1,3}(?::\d+)?(?:[/?#].*)?$"""
    )
    private val apkUrlRegex = Regex("""(?i)\.apk(?:[?#].*)?$""")
    private val trailingPunctuationRegex = Regex("""[.,;:!?)\]]+$""")

    private val shortenerHosts = setOf(
        "bit.ly",
        "tinyurl.com",
        "cutt.ly",
        "rb.gy",
        "shorturl.at",
        "is.gd",
        "t.co",
        "ow.ly",
        "tiny.cc",
        "goo.gl"
    )

    private val utilityEntityRegex = Regex(
        """(?i)\b(?:electricity|power|bijli|bescom|msedcl|tata\s*power|adani\s*electricity|water\s*bill|gas\s*bill|meter)\b"""
    )
    private val utilityDisconnectRegex = Regex(
        """(?i)\b(?:disconnect(?:ed|ion)?|cut\s*off|tonight|9\s*pm|9:30\s*pm|10\s*pm|update\s*bill|electricity\s*officer|bill\s*not\s*updated)\b"""
    )

    // "Fake bank": a named bank + an account/card + a threat or reward lure + a link, from an ordinary 10-digit mobile
    // number. Real Indian banks send alerts from registered headers (VM-HDFCBK-T), never from a personal mobile number.
    // Generic words ("bank", "update", "link") alone never trigger it, so "send it to my bank account" from a friend
    // isn't flagged.
    private val bankNameRegex = Regex(
        """(?i)\b(?:sbi|hdfc|icici|axis|kotak|pnb|bank\s+of\s+baroda|canara|union\s+bank|indusind|yes\s*bank|idfc)\b"""
    )
    private val bankAccountNounRegex = Regex(
        """(?i)\b(?:a/c|account|credit\s*card|debit\s*card|net\s*banking|netbanking|yono|reward\s*points?|kyc)\b"""
    )
    private val bankLureRegex = Regex(
        """(?i)\b(?:redeem|verify|blocked|block|suspend(?:ed)?|expir(?:e|es|ed|ing)|cashback|refund|apk|reward\s*points?)\b"""
    )
    // "Call 98xxxxxxxx to unblock": a phone number to call back is the other way these lures work.
    private val callBackLureRegex = Regex("""(?i)\b(?:call|contact|whatsapp)\b\D{0,20}\+?\d[\d\s-]{8,14}\d""")
    private val kycEntityRegex = Regex(
        """(?i)\b(?:kyc|pan\s*card|pan|aadhaar|aadhar|upi|yono|bank\s*account|netbanking|atm|debit\s*card|credit\s*card|sim\s*card|sim)\b"""
    )
    private val kycSuspendRegex = Regex(
        """(?i)\b(?:blocked|suspend(?:ed)?|freez(?:e|ed)|frozen|deactivat(?:e|ed)|expir(?:e|ed|ing)|verify\s*(?:now|immediately)|update\s*(?:now|immediately|kyc|pan))\b"""
    )

    private val customsEntityRegex = Regex(
        """(?i)\b(?:customs|fedex|dhl|bluedart|parcel|courier|consignment|trai|narcotics|enforcement)\b"""
    )
    private val customsArrestRegex = Regex(
        """(?i)\b(?:seized|held\s*(?:at|by)|illegal|arrest|police|cbi|ncb|warrant|penalty|clearance\s*fee|money\s*laundering)\b"""
    )

    // Lures that accompany brand impersonation ("verify your KYC", "redeem points", "refund pending").
    private val brandLureRegex = Regex(
        """(?i)\b(?:verify|update|kyc|log\s*in|login|sign\s*in|blocked|suspend(?:ed)?|expir(?:e|ed|ing|es)|reward|points|redeem|refund|cashback|claim|prize|click|immediately|urgent|pending|penalty)\b"""
    )

    private val urgencyVerbRegex = Regex(
        """(?i)\b(?:verify|click|update|blocked|urgent|today|tonight|download|claim|prize|lottery|loan|immediately|suspend(?:ed)?|expire[ds]?)\b"""
    )

    fun assess(
        rawAddress: String,
        body: String,
        isSavedContact: Boolean,
        category: SmsCategory,
        senderType: SenderAddressType = PhoneAndSenderNormalizer.classifySenderType(rawAddress)
    ): ScamAssessment {
        val trimmedBody = body.trim()
        if (trimmedBody.isEmpty()) {
            return ScamAssessment(
                isSuspicious = false,
                riskScore = 0,
                reasons = emptyList(),
                detectedUrls = emptyList(),
                hasApkLink = false,
                hasRawIpUrl = false,
                hasShortenerUrl = false,
                isVerifiedDltHeader = isVerifiedDltOrRbm(rawAddress, senderType)
            )
        }

        val isVerifiedHeader = isVerifiedDltOrRbm(rawAddress, senderType)
        val urls = extractUrls(trimmedBody)

        var hasApk = false
        var hasRawIp = false
        var hasShortener = false

        for (url in urls) {
            if (apkUrlRegex.containsMatchIn(url)) {
                hasApk = true
            }
            if (rawIpUrlRegex.containsMatchIn(url)) {
                hasRawIp = true
            }
            val host = extractHost(url)
            if (host != null && (host in shortenerHosts || shortenerHosts.any { host.endsWith(".$it") })) {
                hasShortener = true
            }
        }

        val reasons = LinkedHashSet<String>()
        var score = 0

        // Unconditional high-severity flags even on contacts or headers
        if (hasApk) {
            score += 80
            reasons.add("Contains suspicious Android .apk download link")
        }
        if (hasRawIp) {
            score += 75
            reasons.add("Links directly to an unverified raw IP address")
        }

        val isUnverifiedSender = !isSavedContact && !isVerifiedHeader
        val extraUrls = ArrayList<String>()
        if (isUnverifiedSender) {
            // Brand impersonation: names SBI / HDFC / Amazon / IRCTC... with a lure, but links somewhere else. Registered
            // (DLT) senders are exempt: TRAI requires their links to be whitelisted in the message template.
            if (brandLureRegex.containsMatchIn(trimmedBody)) {
                for (link in LinkDomainInspector.findLinks(trimmedBody)) {
                    val brand = LinkDomainInspector.impersonatedBrand(trimmedBody, link.registrableDomain) ?: continue
                    score += 70
                    reasons.add("Mentions $brand, but the link goes to ${link.registrableDomain}")
                    if (urls.none { it.contains(link.host, ignoreCase = true) }) extraUrls.add(link.url)
                    break
                }
            }
            if (utilityEntityRegex.containsMatchIn(trimmedBody) && utilityDisconnectRegex.containsMatchIn(trimmedBody)) {
                score += 65
                reasons.add("Unverified sender threatening utility disconnection")
            }
            if (senderType == SenderAddressType.FULL_NUMERIC_PHONE &&
                bankNameRegex.containsMatchIn(trimmedBody) &&
                bankAccountNounRegex.containsMatchIn(trimmedBody) &&
                bankLureRegex.containsMatchIn(trimmedBody) &&
                (urls.isNotEmpty() || LinkDomainInspector.findLinks(trimmedBody).isNotEmpty() ||
                    callBackLureRegex.containsMatchIn(trimmedBody))
            ) {
                score += 55
                reasons.add("Banks never send alerts from an ordinary 10-digit mobile number")
            }
            if (kycEntityRegex.containsMatchIn(trimmedBody) && kycSuspendRegex.containsMatchIn(trimmedBody)) {
                score += 65
                reasons.add("Unverified sender claiming KYC/PAN/bank suspension")
            }
            if (customsEntityRegex.containsMatchIn(trimmedBody) && customsArrestRegex.containsMatchIn(trimmedBody)) {
                score += 70
                reasons.add("Unverified sender claiming parcel seizure or legal action")
            }
            if (hasShortener && urgencyVerbRegex.containsMatchIn(trimmedBody)) {
                score += 55
                reasons.add("Shortened URL paired with urgent action lure from unverified sender")
            }
            // Extra signal if promotional/unknown unverified sender asks for immediate verification with any URL
            if (urls.isNotEmpty() &&
                (category == SmsCategory.UNKNOWN || category == SmsCategory.OTHER) &&
                urgencyVerbRegex.containsMatchIn(trimmedBody) &&
                score in 1..49
            ) {
                score += 20
            }
        }

        val clampedScore = score.coerceIn(0, 100)
        val suspicious = hasApk || hasRawIp || (isUnverifiedSender && clampedScore >= 50)

        return ScamAssessment(
            isSuspicious = suspicious,
            riskScore = clampedScore,
            reasons = reasons.toList(),
            detectedUrls = urls + extraUrls,
            hasApkLink = hasApk,
            hasRawIpUrl = hasRawIp,
            hasShortenerUrl = hasShortener,
            isVerifiedDltHeader = isVerifiedHeader
        )
    }

    private fun isVerifiedDltOrRbm(rawAddress: String, senderType: SenderAddressType): Boolean {
        if (PhoneAndSenderNormalizer.isRbmAgentAddress(rawAddress)) return true
        if (senderType != SenderAddressType.ALPHANUMERIC_HEADER) return false
        val unwrapped = PhoneAndSenderNormalizer.unwrapTransportAddress(rawAddress)
        val coreHeader = unwrapped.substringBefore('@').trim()
        return traiDltHeaderRegex.matches(coreHeader)
    }

    private fun extractUrls(text: String): List<String> {
        val found = LinkedHashSet<String>()
        httpUrlRegex.findAll(text).forEach { match ->
            val cleaned = trailingPunctuationRegex.replace(match.value.trim(), "")
            if (cleaned.isNotEmpty()) {
                found.add(cleaned)
            }
        }
        bareShortenerRegex.findAll(text).forEach { match ->
            val cleaned = trailingPunctuationRegex.replace(match.value.trim(), "")
            val normalized = "https://$cleaned"
            val alreadyPresent = found.any { it.equals(normalized, ignoreCase = true) || it.endsWith(cleaned, ignoreCase = true) }
            if (cleaned.isNotEmpty() && !alreadyPresent) {
                found.add(normalized)
            }
        }
        return found.toList()
    }

    private fun extractHost(url: String): String? {
        return runCatching {
            Uri.parse(url).host?.lowercase(Locale.ROOT)?.removePrefix("www.")
        }.getOrNull()
    }
}

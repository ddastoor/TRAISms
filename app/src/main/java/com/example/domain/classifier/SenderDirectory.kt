package com.example.domain.classifier

import java.util.Locale

/**
 * Offline directory of common Indian DLT sender headers ("VM-HDFCBK-T", "AD_BESCOM_S") -> readable business names
 * ("HDFC Bank", "BESCOM").
 *
 * Only addresses in the TRAI header shape (two-letter operator/circle prefix, a 3-8 character header, an optional
 * -T/-S/-P/-G suffix) are looked up, so a phone number, a short code or a foreign alphanumeric sender that merely
 * spells "HDFCBK" never gets a bank's name. Unknown headers stay as they are; callers keep showing the raw header as
 * a subtitle so the user can always see exactly who sent the message.
 */
object SenderDirectory {

    private val dltHeaderShape = Regex("^[A-Za-z]{2}[-_][A-Za-z0-9]{3,8}(?:[-_][TSPGtspg])?$")

    /** Keys are [BrandThreadMerger.extractBrandToken] tokens: upper case, no separators, no trailing variant digit. */
    private val namesByHeader: Map<String, String> = buildMap {
        // Banks
        put("HDFCBK", "HDFC Bank")
        put("HDFCBN", "HDFC Bank")
        put("ICICIB", "ICICI Bank")
        put("ICICIT", "ICICI Bank")
        put("SBIINB", "SBI")
        put("SBIBNK", "SBI")
        put("SBIUPI", "SBI")
        put("SBIPSG", "SBI")
        put("CBSSBI", "SBI")
        put("ATMSBI", "SBI")
        put("SBICRD", "SBI Card")
        put("AXISBK", "Axis Bank")
        put("AXISMR", "Axis Bank")
        put("KOTAKB", "Kotak Bank")
        put("YESBNK", "Yes Bank")
        put("IDFCFB", "IDFC FIRST Bank")
        put("INDUSB", "IndusInd Bank")
        put("PNBSMS", "PNB")
        put("BOBTXN", "Bank of Baroda")
        put("BOBSMS", "Bank of Baroda")
        put("CANBNK", "Canara Bank")
        put("UNIONB", "Union Bank of India")
        put("IOBCHN", "Indian Overseas Bank")
        put("CENTBK", "Central Bank of India")
        put("BOIIND", "Bank of India")
        put("IDBIBK", "IDBI Bank")
        put("FEDBNK", "Federal Bank")
        put("RBLBNK", "RBL Bank")
        put("AUBANK", "AU Small Finance Bank")
        put("HSBCIN", "HSBC")
        put("CITIBK", "Citibank")
        put("DBSBNK", "DBS Bank")
        put("SIBSMS", "South Indian Bank")
        put("KVBANK", "Karur Vysya Bank")
        put("AMEXIN", "American Express")
        put("ONECRD", "OneCard")
        // Wallets and payments
        put("PAYTMB", "Paytm")
        put("IPAYTM", "Paytm")
        put("PHONPE", "PhonePe")
        put("MOBIKW", "MobiKwik")
        put("AMZPAY", "Amazon Pay")
        // Telecom
        put("JIOPAY", "Jio")
        put("JIONET", "Jio")
        put("JIOSVC", "Jio")
        put("AIRTEL", "Airtel")
        put("VICARE", "Vi")
        put("VIINFO", "Vi")
        // Shopping, food and quick commerce
        put("AMAZON", "Amazon")
        put("AMAZIN", "Amazon")
        put("FLPKRT", "Flipkart")
        put("MYNTRA", "Myntra")
        put("SWIGGY", "Swiggy")
        put("ZOMATO", "Zomato")
        put("BLNKIT", "Blinkit")
        put("BIGBKT", "BigBasket")
        put("MEESHO", "Meesho")
        put("NYKAA", "Nykaa")
        // Couriers
        put("DELHVY", "Delhivery")
        put("BLUDRT", "Blue Dart")
        put("INDPST", "India Post")
        // Travel and rides
        put("IRCTC", "IRCTC")
        put("IRCTCI", "IRCTC")
        put("INDIGO", "IndiGo")
        put("AIRIND", "Air India")
        put("MMTRIP", "MakeMyTrip")
        put("GOIBIB", "Goibibo")
        put("CLRTRP", "Cleartrip")
        put("REDBUS", "redBus")
        put("OLACAB", "Ola")
        put("RAPIDO", "Rapido")
        // Utilities and gas
        put("BESCOM", "BESCOM")
        put("TATAPW", "Tata Power")
        put("MSEDCL", "MSEDCL")
        put("INDANE", "Indane Gas")
        // Government
        put("UIDAI", "UIDAI (Aadhaar)")
        put("EPFOHO", "EPFO")
        put("ITDEPT", "Income Tax Dept")
        // Insurance and investing
        put("LICIND", "LIC")
        put("ZERODH", "Zerodha")
    }

    /** Readable business name for a DLT header, or null when the address is not a known header. */
    fun readableName(rawAddress: String): String? {
        val trimmed = rawAddress.trim()
        if (!dltHeaderShape.matches(trimmed)) return null
        val token = BrandThreadMerger.extractBrandToken(trimmed, threadKey = "") ?: return null
        return namesByHeader[token.uppercase(Locale.ROOT)]
    }

    /**
     * For a registered (TRAI DLT) business header, what its suffix says it is: "-S" service, "-T" transactional,
     * "-P" promotional, "-G" government; headers without a suffix are just "Registered business". Null for anything
     * that is not a DLT header (phone numbers, short codes, RCS agents).
     */
    fun registeredSenderLabel(rawAddress: String): String? {
        val trimmed = rawAddress.trim()
        if (!dltHeaderShape.matches(trimmed)) return null
        val suffix = trimmed.takeLast(2)
        val type = if (suffix.length == 2 && (suffix[0] == '-' || suffix[0] == '_')) suffix[1].uppercaseChar() else null
        return when (type) {
            'S' -> "Registered business • Service"
            'T' -> "Registered business • Transactional"
            'P' -> "Registered business • Promotional"
            'G' -> "Registered government sender"
            else -> "Registered business"
        }
    }

    /** Number of headers in the directory (for tests and diagnostics). */
    val size: Int get() = namesByHeader.size
}

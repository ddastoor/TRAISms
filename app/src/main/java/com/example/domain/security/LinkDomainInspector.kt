package com.example.domain.security

import java.util.Locale

/**
 * Finds the real website behind links in an SMS, fully offline.
 *
 * Scam links hide their destination at the start ("sbi.co.in.verify-kyc.top/login"); what decides where a link goes
 * is its registrable domain at the end ("verify-kyc.top"). The UI bolds that part, and [impersonatedBrand] flags a
 * message that names a bank or brand while linking somewhere that isn't that brand's site.
 */
object LinkDomainInspector {

    /** A link in [text]: [range] covers the whole link, [domainRange] the registrable domain inside it. */
    data class FoundLink(
        val range: IntRange,
        val url: String,
        val host: String,
        val registrableDomain: String,
        val domainRange: IntRange
    )

    private val linkRegex = Regex(
        """(?i)\b(https?://)?((?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+([a-z]{2,24}))(?::\d{2,5})?(?:[/?#][^\s<>"']*)?"""
    )
    private val trailingPunctuation = Regex("""[.,;:!?)\]'"]+$""")

    // Bare "something.tld" without http:// only counts for these TLDs, so "Sr.No" or "e.g." are never links.
    private val bareLinkTlds = setOf(
        "com", "in", "org", "net", "info", "biz", "io", "co", "me", "app", "dev", "top", "xyz", "online", "site",
        "website", "link", "live", "shop", "store", "club", "vip", "icu", "cyou", "buzz", "click", "tk", "ml", "ga",
        "cf", "gq", "cc", "ly", "to", "gl", "gd", "at", "sbi", "bank", "pro", "page", "space", "fun", "work", "rest",
        "today", "tech", "asia", "uk", "us"
    )

    // Second-level suffixes under which the registrable domain has three labels (sbi.co.in, x.bank.in).
    private val twoPartSuffixes = setOf(
        "co.in", "net.in", "org.in", "gov.in", "nic.in", "ac.in", "edu.in", "res.in", "firm.in", "gen.in", "ind.in",
        "bank.in", "fin.in", "co.uk", "org.uk", "gov.uk", "ac.uk", "com.au", "net.au", "co.jp", "com.sg", "co.nz"
    )

    // Registrable domains under these suffixes belong to Indian government bodies or RBI-registered banks / NBFCs.
    private val trustedSuffixes = listOf(".gov.in", ".nic.in", ".bank.in", ".fin.in")

    private data class Brand(val name: String, val mention: Regex, val officialDomains: Set<String>, val officialTld: String? = null)

    private fun brand(name: String, mention: String, vararg domains: String, officialTld: String? = null) =
        Brand(name, Regex("(?i)\\b(?:$mention)\\b"), domains.toSet(), officialTld)

    private val brands = listOf(
        brand("SBI", "sbi|state\\s+bank", "sbi.co.in", "onlinesbi.com", "sbicard.com", officialTld = "sbi"),
        brand("HDFC Bank", "hdfc", "hdfcbank.com", "hdfc.com", "hdfcsec.com", "hdfclife.com", "hdfcergo.com"),
        brand("ICICI Bank", "icici", "icicibank.com", "icicidirect.com", "iciciprulife.com", "icicilombard.com"),
        brand("Axis Bank", "axis\\s+bank", "axisbank.com"),
        brand("Kotak", "kotak", "kotak.com"),
        brand("PNB", "pnb|punjab\\s+national", "pnbindia.in", "netpnb.com"),
        brand("Bank of Baroda", "bank\\s+of\\s+baroda|bob\\s+(?:bank|card|world)", "bankofbaroda.in", "bankofbaroda.com"),
        brand("Canara Bank", "canara", "canarabank.com", "canarabank.in"),
        brand("Union Bank", "union\\s+bank", "unionbankofindia.co.in"),
        brand("IndusInd Bank", "indusind", "indusind.com"),
        brand("Yes Bank", "yes\\s+bank", "yesbank.in"),
        brand("IDFC First", "idfc", "idfcfirstbank.com"),
        brand("Paytm", "paytm", "paytm.com", "paytmbank.com", "paytm.me"),
        brand("PhonePe", "phonepe", "phonepe.com"),
        brand("Amazon", "amazon", "amazon.in", "amazon.com", "amzn.in", "amzn.to", "amazonpay.in"),
        brand("Flipkart", "flipkart", "flipkart.com", "fkrt.it", "fkrt.cc"),
        brand("IRCTC", "irctc", "irctc.co.in"),
        brand("Income Tax Department", "income\\s+tax|itr\\s+refund"),
        brand("EPFO", "epfo"),
        brand("UIDAI", "aadhaar|aadhar|uidai"),
        brand("India Post", "india\\s+post|speed\\s+post")
    )

    fun findLinks(text: String): List<FoundLink> {
        val found = ArrayList<FoundLink>()
        for (match in linkRegex.findAll(text)) {
            if (match.range.first > 0 && text[match.range.first - 1] == '@') continue // e-mail address
            val hasScheme = match.groupValues[1].isNotEmpty()
            val tld = match.groupValues[3].lowercase(Locale.ROOT)
            if (!hasScheme && tld !in bareLinkTlds) continue
            val raw = trailingPunctuation.replace(match.value, "")
            val host = match.groupValues[2].lowercase(Locale.ROOT)
            val registrable = registrableDomain(host)
            val hostStart = match.range.first + match.groupValues[1].length
            val domainStart = hostStart + host.length - registrable.length
            found += FoundLink(
                range = match.range.first until match.range.first + raw.length,
                url = if (hasScheme) raw else "https://$raw",
                host = host,
                registrableDomain = registrable,
                domainRange = domainStart until domainStart + registrable.length
            )
        }
        return found
    }

    /** "netbanking.hdfcbank.com" -> "hdfcbank.com", "sbi.co.in.verify-kyc.top" -> "verify-kyc.top", "x.sbi.co.in" -> "sbi.co.in". */
    fun registrableDomain(host: String): String {
        val labels = host.lowercase(Locale.ROOT).trimEnd('.').split('.').filter { it.isNotEmpty() }
        if (labels.size <= 2) return labels.joinToString(".")
        val lastTwo = labels.takeLast(2).joinToString(".")
        return if (lastTwo in twoPartSuffixes) labels.takeLast(3).joinToString(".") else lastTwo
    }

    /**
     * The brand a message claims to be from when its link goes somewhere else, e.g. "SBI" for an SBI KYC message
     * linking to verify-kyc.top. Government (.gov.in, .nic.in) and RBI bank / NBFC (.bank.in, .fin.in) domains are
     * always accepted.
     */
    fun impersonatedBrand(body: String, registrableDomain: String): String? {
        val domain = registrableDomain.lowercase(Locale.ROOT)
        if (trustedSuffixes.any { domain.endsWith(it) }) return null
        return brands.firstOrNull { brand ->
            brand.mention.containsMatchIn(body) &&
                domain !in brand.officialDomains &&
                (brand.officialTld == null || !domain.endsWith(".${brand.officialTld}"))
        }?.name
    }
}

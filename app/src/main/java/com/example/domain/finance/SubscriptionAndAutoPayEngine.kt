package com.example.domain.finance

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchMatcher
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class SubscriptionKind(val label: String) {
    UPI_AUTOPAY_MANDATE("UPI AutoPay / Mandate"),
    EMI_OR_SIP("EMI / SIP"),
    RECURRING_SUBSCRIPTION("Subscription")
}

enum class SubscriptionCadence(val label: String, val monthlyMultiplier: Double) {
    MONTHLY("Monthly", 1.0),
    QUARTERLY("Quarterly", 1.0 / 3.0),
    ANNUAL("Annual", 1.0 / 12.0),
    ONE_TIME_MANDATE("Scheduled Mandate", 0.0)
}

data class DetectedSubscriptionItem(
    val billerKey: String,
    val billerTitle: String,
    val kind: SubscriptionKind,
    val cadence: SubscriptionCadence,
    val currencyCode: String,
    val symbol: String,
    val latestAmount: Double,
    val previousAmount: Double?,
    val priceHikeDelta: Double?,
    val priceHikePercent: Int?,
    val occurrenceCount: Int,
    val averageIntervalDays: Int,
    val lastSeenMillis: Long,
    val nextExpectedMillis: Long?,
    val isUpcoming24hMandate: Boolean,
    val latestMessageId: Long,
    val latestThreadKey: String,
    val snippet: String,
    val sourceMessage: SmsMessageEntity
) {
    val hasPriceHike: Boolean
        get() = priceHikeDelta != null && priceHikeDelta > 0.0
}

data class SubscriptionRadarSnapshot(
    val primaryCurrencyCode: String,
    val primaryCurrencySymbol: String,
    val estimatedMonthlyBurn: Double,
    val estimatedAnnualBurn: Double,
    val upcomingMandates: List<DetectedSubscriptionItem>,
    val subscriptions: List<DetectedSubscriptionItem>,
    val priceHikeCount: Int
) {
    val totalTrackedCount: Int
        get() = subscriptions.size
}

/**
 * 100% offline detector for recurring subscriptions, EMIs/SIPs, RBI 24-hour UPI AutoPay /
 * e-Mandate pre-debit alerts, monthly/annualized burn, and silent price hikes.
 */
object SubscriptionAndAutoPayEngine {

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    private val autopayKeywords = listOf(
        "upi autopay",
        "auto-pay",
        "autopay",
        "e-mandate",
        "emandate",
        "pre-debit",
        "pre debit",
        "standing instruction",
        "si mandate",
        "mandate will be",
        "will be auto-debited",
        "will be debited automatically",
        "nach debit",
        "auto debit",
        "auto-debit"
    )

    private val emiSipWordBoundaryRegex = Regex("\\b(?:emi|emis|sip|sips)\\b")

    private val emiSipKeywords = listOf(
        "installment",
        "instalment",
        "systematic investment",
        "mutual fund",
        "insurance premium",
        "policy renewal",
        "loan repayment"
    )

    private val knownSubscriptionBrands = listOf(
        "netflix",
        "spotify",
        "youtube",
        "google one",
        "google play",
        "apple.com",
        "apple services",
        "icloud",
        "amazon prime",
        "prime video",
        "hotstar",
        "disney",
        "jiocinema",
        "sonyliv",
        "zee5",
        "chatgpt",
        "openai",
        "claude",
        "anthropic",
        "adobe",
        "microsoft 365",
        "dropbox",
        "swiggy one",
        "zomato gold",
        "jiofiber",
        "airtel black",
        "airtel xstream",
        "act fibernet",
        "tataplay",
        "tata play",
        "cult.fit",
        "audible",
        "linkedin premium",
        "times prime"
    )

    private val mandateUpcomingDateHintKeywords = listOf(
        "upcoming",
        "will be debited",
        "to be debited",
        "scheduled",
        "pre-debit",
        "pre debit",
        "due on",
        "on or after",
        "in 24 hours",
        "within 24",
        "ensure sufficient",
        "maintain sufficient"
    )

    private val merchantNormalizeRegex = Regex("[^a-z0-9]+")
    private val fundNameRegex = Regex("""(?i)\b(?:under|in)\s+((?:[A-Za-z0-9&'.]+\s+){0,7}?(?:fund|scheme))\b""")
    private val failedMandateGuardRegex = Regex(
        """(?i)\b(?:declined|failed|unsuccessful|insufficient\s+funds|cancelled|revoked|could\s+not\s+be\s+processed)\b"""
    )

    fun analyze(
        messages: List<SmsMessageEntity>,
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): SubscriptionRadarSnapshot {
        val eligible = messages.filter { msg ->
            !msg.isTrashed &&
                !msg.isHiddenReaction &&
                msg.isIncoming &&
                msg.category in setOf(SmsCategory.TRANSACTIONAL, SmsCategory.SERVICE, SmsCategory.OTHER)
        }

        val candidatesByBiller = linkedMapOf<String, MutableList<CandidateDebit>>()

        for (msg in eligible) {
            val body = msg.body.trim()
            if (body.isEmpty()) continue
            if (failedMandateGuardRegex.containsMatchIn(body)) continue
            val lower = body.lowercase(Locale.ROOT)
            val parsedAmount = MoneyAndBillAnalyticsEngine.extractPrimaryAmount(body) ?: continue
            if (parsedAmount.amount <= 0.0) continue

            val isAutopay = autopayKeywords.any { it in lower }
            val isEmiSip = emiSipWordBoundaryRegex.containsMatchIn(lower) || emiSipKeywords.any { it in lower }
            val matchedBrand = knownSubscriptionBrands.firstOrNull { it in lower }
            val direction = MoneyAndBillAnalyticsEngine.classifyDirection(body)

            // Include actual debits OR pre-debit mandate notifications (even if phrasing says "will be debited")
            if (direction == MoneyDirection.CREDIT && !isAutopay) continue
            if (direction == MoneyDirection.INFO && !isAutopay && !isEmiSip && matchedBrand == null) continue

            val extractedMerchant = MoneyAndBillAnalyticsEngine.extractMerchant(body)
            val nickname = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
            // A SIP is named after its fund ("... under quant Multi Asset Allocation Fund - Regular Plan"), so each
            // month's instalment groups as one recurring item whatever the amount and NAV were.
            val fundName = if (isEmiSip) fundNameRegex.find(body)?.groupValues?.get(1)?.trim() else null
            val displayBiller = when {
                matchedBrand != null -> formatBrandTitle(matchedBrand)
                !fundName.isNullOrBlank() -> fundName
                extractedMerchant.isNotBlank() -> extractedMerchant
                !nickname.isNullOrBlank() -> nickname
                !msg.contactName.isNullOrBlank() -> msg.contactName
                else -> PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
            }.trim().ifEmpty { "Subscription" }

            val billerKey = merchantNormalizeRegex.replace(displayBiller.lowercase(Locale.ROOT), "_")
                .trim('_')
                .ifEmpty { msg.threadKey }
            val currencyBillerKey = "${billerKey}_${parsedAmount.currencyCode.lowercase(Locale.ROOT)}"

            val dueMillis = MoneyAndBillAnalyticsEngine.extractDueDateMillis(body, msg.timestampMillis)
            val isFuturePreDebit = MoneyAndBillAnalyticsEngine.isFuturePreDebitNotice(body)
            val isWithinMandateWindow = if (dueMillis != null) {
                dueMillis >= nowMillis - DAY_MS && dueMillis <= nowMillis + 14L * DAY_MS
            } else {
                nowMillis - msg.timestampMillis in 0L..(3L * DAY_MS)
            }
            val isUpcomingMandate = (isAutopay || isEmiSip || isFuturePreDebit) &&
                (isFuturePreDebit || mandateUpcomingDateHintKeywords.any { it in lower }) &&
                isWithinMandateWindow

            candidatesByBiller.getOrPut(currencyBillerKey) { mutableListOf() }.add(
                CandidateDebit(
                    billerKey = billerKey,
                    billerTitle = displayBiller,
                    currencyCode = parsedAmount.currencyCode,
                    symbol = parsedAmount.symbol,
                    amount = parsedAmount.amount,
                    timestampMillis = msg.timestampMillis,
                    dueDateMillis = dueMillis,
                    isAutopay = isAutopay,
                    isEmiSip = isEmiSip,
                    isKnownBrand = matchedBrand != null,
                    isUpcomingMandate = isUpcomingMandate,
                    message = msg
                )
            )
        }

        val detected = mutableListOf<DetectedSubscriptionItem>()
        val currencyCountByBaseBiller = candidatesByBiller.values
            .groupingBy { it.first().billerKey }
            .eachCount()

        for ((currencyBillerKey, rawList) in candidatesByBiller) {
            val sorted = rawList.sortedBy { it.timestampMillis }
            val latest = sorted.last()

            // Compute inter-charge intervals (ignoring duplicate SMS on the same day, e.g. pre-debit + actual debit)
            val distinctCycleEvents = mutableListOf<CandidateDebit>()
            for (item in sorted) {
                val prev = distinctCycleEvents.lastOrNull()
                if (prev == null || (item.timestampMillis - prev.timestampMillis) >= 5L * DAY_MS) {
                    distinctCycleEvents.add(item)
                } else {
                    // Keep the actual debit or latest event within the same 5-day billing window
                    distinctCycleEvents[distinctCycleEvents.lastIndex] = item
                }
            }

            val intervalsDays = distinctCycleEvents.zipWithNext { a, b ->
                ((b.timestampMillis - a.timestampMillis) / DAY_MS).toInt().coerceAtLeast(1)
            }
            val avgInterval = if (intervalsDays.isNotEmpty()) {
                intervalsDays.average().roundToInt()
            } else {
                30
            }

            val hasAutopay = sorted.any { it.isAutopay }
            val hasEmiSip = sorted.any { it.isEmiSip }
            val hasKnownBrand = sorted.any { it.isKnownBrand }
            val isRecurringByCadence = distinctCycleEvents.size >= 2 &&
                (avgInterval in 20..42 || avgInterval in 75..105 || avgInterval in 340..390)

            // Filter out one-off grocery/restaurant debits unless they are recurring or explicit mandate/EMI/brand
            if (!isRecurringByCadence && !hasAutopay && !hasEmiSip && !hasKnownBrand) {
                continue
            }

            val kind = when {
                hasAutopay -> SubscriptionKind.UPI_AUTOPAY_MANDATE
                hasEmiSip -> SubscriptionKind.EMI_OR_SIP
                else -> SubscriptionKind.RECURRING_SUBSCRIPTION
            }

            val cadence = when {
                distinctCycleEvents.size >= 2 && avgInterval in 340..390 -> SubscriptionCadence.ANNUAL
                distinctCycleEvents.size >= 2 && avgInterval in 75..105 -> SubscriptionCadence.QUARTERLY
                distinctCycleEvents.size >= 2 -> SubscriptionCadence.MONTHLY
                hasAutopay && !hasKnownBrand && !hasEmiSip -> SubscriptionCadence.ONE_TIME_MANDATE
                else -> SubscriptionCadence.MONTHLY
            }

            // Detect silent price hike comparing the last two distinct cycles (same currency)
            val prevCycle = if (distinctCycleEvents.size >= 2) {
                distinctCycleEvents[distinctCycleEvents.lastIndex - 1]
                    .takeIf { it.currencyCode == latest.currencyCode }
            } else {
                null
            }
            val hikeDelta = if (prevCycle != null && prevCycle.amount > 0.0) {
                val delta = latest.amount - prevCycle.amount
                val pct = (delta / prevCycle.amount) * 100.0
                if (delta >= 1.0 && pct >= 2.0) delta else null
            } else {
                null
            }
            val hikePct = if (hikeDelta != null && prevCycle != null && prevCycle.amount > 0.0) {
                ((hikeDelta / prevCycle.amount) * 100.0).roundToInt().coerceAtLeast(1)
            } else {
                null
            }

            val nextExpected = when {
                latest.isUpcomingMandate && latest.dueDateMillis != null -> latest.dueDateMillis
                latest.isUpcomingMandate -> latest.timestampMillis + DAY_MS
                cadence == SubscriptionCadence.ANNUAL -> latest.timestampMillis + 365L * DAY_MS
                cadence == SubscriptionCadence.QUARTERLY -> latest.timestampMillis + 90L * DAY_MS
                else -> latest.timestampMillis + avgInterval.coerceIn(25, 35).toLong() * DAY_MS
            }

            val itemBillerKey = if ((currencyCountByBaseBiller[latest.billerKey] ?: 1) > 1) {
                currencyBillerKey
            } else {
                latest.billerKey
            }

            detected.add(
                DetectedSubscriptionItem(
                    billerKey = itemBillerKey,
                    billerTitle = latest.billerTitle,
                    kind = kind,
                    cadence = cadence,
                    currencyCode = latest.currencyCode,
                    symbol = latest.symbol,
                    latestAmount = latest.amount,
                    previousAmount = prevCycle?.amount,
                    priceHikeDelta = hikeDelta,
                    priceHikePercent = hikePct,
                    occurrenceCount = distinctCycleEvents.size,
                    averageIntervalDays = avgInterval,
                    lastSeenMillis = latest.timestampMillis,
                    nextExpectedMillis = nextExpected,
                    isUpcoming24hMandate = latest.isUpcomingMandate,
                    latestMessageId = latest.message.id,
                    latestThreadKey = latest.message.threadKey,
                    snippet = latest.message.body.replace('\n', ' ').trim().take(120),
                    sourceMessage = latest.message
                )
            )
        }

        val ordered = detected.sortedWith(
            compareByDescending<DetectedSubscriptionItem> { it.isUpcoming24hMandate }
                .thenByDescending { it.hasPriceHike }
                .thenByDescending { it.latestAmount * it.cadence.monthlyMultiplier }
                .thenByDescending { it.lastSeenMillis }
        )

        val primaryCode = ordered
            .groupingBy { it.currencyCode }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            ?: "INR"
        val primarySymbol = ordered.firstOrNull { it.currencyCode == primaryCode }?.symbol ?: "₹"

        val monthlyBurn = ordered
            .filter { it.currencyCode == primaryCode }
            .sumOf { it.latestAmount * it.cadence.monthlyMultiplier }

        return SubscriptionRadarSnapshot(
            primaryCurrencyCode = primaryCode,
            primaryCurrencySymbol = primarySymbol,
            estimatedMonthlyBurn = monthlyBurn,
            estimatedAnnualBurn = monthlyBurn * 12.0,
            upcomingMandates = ordered.filter { it.isUpcoming24hMandate },
            subscriptions = ordered,
            priceHikeCount = ordered.count { it.hasPriceHike }
        )
    }

    private fun formatBrandTitle(raw: String): String = when (raw.lowercase(Locale.ROOT)) {
        "netflix" -> "Netflix"
        "spotify" -> "Spotify"
        "youtube" -> "YouTube Premium"
        "google one" -> "Google One"
        "google play" -> "Google Play"
        "apple.com", "apple services" -> "Apple Services"
        "icloud" -> "iCloud+"
        "amazon prime", "prime video" -> "Amazon Prime"
        "hotstar", "disney" -> "Disney+ Hotstar"
        "jiocinema" -> "JioCinema"
        "sonyliv" -> "SonyLIV"
        "zee5" -> "ZEE5"
        "chatgpt", "openai" -> "ChatGPT"
        "claude", "anthropic" -> "Claude"
        "adobe" -> "Adobe"
        "microsoft 365" -> "Microsoft 365"
        "dropbox" -> "Dropbox"
        "swiggy one" -> "Swiggy One"
        "zomato gold" -> "Zomato Gold"
        "jiofiber" -> "JioFiber"
        "airtel black" -> "Airtel Black"
        "airtel xstream" -> "Airtel Xstream"
        "act fibernet" -> "ACT Fibernet"
        "tataplay", "tata play" -> "Tata Play"
        "cult.fit" -> "Cult.fit"
        "audible" -> "Audible"
        "linkedin premium" -> "LinkedIn Premium"
        "times prime" -> "Times Prime"
        else -> raw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }

    private data class CandidateDebit(
        val billerKey: String,
        val billerTitle: String,
        val currencyCode: String,
        val symbol: String,
        val amount: Double,
        val timestampMillis: Long,
        val dueDateMillis: Long?,
        val isAutopay: Boolean,
        val isEmiSip: Boolean,
        val isKnownBrand: Boolean,
        val isUpcomingMandate: Boolean,
        val message: SmsMessageEntity
    )
}

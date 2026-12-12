package com.example.domain.finance

import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import java.util.Calendar
import java.util.Locale

/** What kind of thing needs renewing. */
enum class RenewalKind(val label: String) {
    MOBILE_PLAN("Mobile plan"),
    DTH("DTH"),
    FASTAG("FASTag"),
    INSURANCE("Insurance")
}

/** A plan, recharge or policy that expires or runs low, from the user's own SMS. */
data class RenewalItem(
    val kind: RenewalKind,
    val senderTitle: String,
    /** When it expires / is due, if the SMS said; null for "low balance" alerts. */
    val dueMillis: Long?,
    val detail: String,
    val sourceMessage: SmsMessageEntity
)

/** An online order that was delivered and can still be returned. */
data class ReturnWindowItem(
    val merchant: String,
    val deliveredMillis: Long,
    val closesMillis: Long,
    /** True when the SMS gave no return date and the usual 7 days was assumed. */
    val isEstimated: Boolean,
    val sourceMessage: SmsMessageEntity
)

enum class GasBookingStage { BOOKED, DELIVERED }

/** LPG cylinder: latest booking / delivery and when the user usually rebooks. */
data class GasCylinderStatus(
    val provider: String,
    val stage: GasBookingStage,
    val bookingNumber: String?,
    val lastEventMillis: Long,
    val lastDeliveredMillis: Long?,
    /** Estimated next rebook date from the user's own refill rhythm (needs 2+ past deliveries). */
    val nextRebookMillis: Long?,
    val sourceMessage: SmsMessageEntity
)

/** A complaint / ticket / service request a bank, telecom or utility acknowledged by SMS. */
data class ComplaintTicket(
    val number: String,
    val senderTitle: String,
    val openedMillis: Long,
    val lastUpdateMillis: Long,
    val isResolved: Boolean,
    val latestMessage: SmsMessageEntity
) {
    /** Open with no news for 7+ days: worth a follow-up. */
    fun needsFollowUp(nowMillis: Long): Boolean = !isResolved && nowMillis - lastUpdateMillis >= 7L * 24L * 60L * 60L * 1000L
}

data class LifeAdminSnapshot(
    val renewals: List<RenewalItem> = emptyList(),
    val returnWindows: List<ReturnWindowItem> = emptyList(),
    val gasCylinder: GasCylinderStatus? = null,
    val complaints: List<ComplaintTicket> = emptyList()
) {
    val isEmpty: Boolean get() = renewals.isEmpty() && returnWindows.isEmpty() && gasCylinder == null && complaints.isEmpty()
}

/**
 * Renewals & expiries, return windows and the gas cylinder, read 100% offline from the user's SMS. Nothing here
 * sends or schedules anything; the screen offers a reminder the user can set.
 */
object LifeAdminEngine {

    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
    private const val RENEWAL_LOOKBACK_DAYS = 45L
    private const val RETURN_LOOKBACK_DAYS = 30L
    private const val DEFAULT_RETURN_DAYS = 7
    private const val GAS_LOOKBACK_DAYS = 400L

    private val expiryRegex = Regex(
        """(?i)\b(?:expir(?:e|es|ed|ing|y)|valid(?:ity)?\s+(?:till|until|upto|up\s+to|ends?)|will\s+end|ends\s+on|recharge\s+(?:before|by)|due\s+(?:on|date|for\s+renewal)|renewal\s+(?:due|date))\b"""
    )
    private val lowBalanceRegex = Regex(
        """(?i)\b(?:low\s+balance|balance\s+(?:is\s+)?low|minimum\s+balance|insufficient\s+balance|running\s+low)\b"""
    )
    private val mobilePlanRegex = Regex("""(?i)\b(?:plan|pack|validity|prepaid|postpaid|data\s+pack|unlimited)\b""")
    private val telecomRegex = Regex("""(?i)\b(?:jio|airtel|vi|vodafone|idea|bsnl|mtnl)\b""")
    private val dthRegex = Regex("""(?i)\b(?:dth|tata\s*play|tata\s*sky|dish\s*tv|d2h|sun\s*direct|airtel\s*(?:digital\s*tv|xstream))\b""")
    private val fastagRegex = Regex("""(?i)\bfastag\b""")
    private val insuranceRegex = Regex("""(?i)\b(?:policy|insurance|premium)\b""")
    private val alreadyRenewedRegex = Regex(
        """(?i)\b(?:successfully\s+(?:renewed|recharged)|has\s+been\s+(?:renewed|recharged)|premium\s+(?:paid|received)|recharge\s+(?:successful|done)|thank\s+you\s+for\s+(?:recharging|renewing))\b"""
    )

    private val deliveredRegex = Regex(
        """(?i)\b(?:has\s+been\s+delivered|was\s+delivered|delivered\s+(?:to|at|on|successfully)|order\s+delivered|is\s+delivered)\b"""
    )
    private val shopRegex = Regex("""(?i)\b(amazon|flipkart|myntra|meesho|ajio|nykaa|tata\s*cliq|snapdeal|jiomart|firstcry)\b""")
    private val returnByDateRegex = Regex(
        """(?i)\breturn(?:\s+(?:window|period|policy))?(?:\s+is)?(?:\s+(?:open|available|valid))?\s+(?:till|until|by|upto|up\s+to|before|closes\s+on|ends\s+on)\s+(.{3,20})"""
    )
    private val returnWithinDaysRegex = Regex("""(?i)\breturn(?:able)?\s+within\s+(\d{1,2})\s+days\b""")

    private val gasRegex = Regex("""(?i)\b(?:lpg|cylinder|refill|indane|hp\s*gas|bharat\s*gas|bharatgas)\b""")
    private val gasBookedRegex = Regex("""(?i)\b(?:booked|booking\s+(?:is\s+)?(?:confirmed|successful|accepted|registered)|refill\s+booking)\b""")
    // Past tense only: a booking SMS saying "will be delivered" or "cash memo generated" is not a delivery.
    private val gasDeliveredRegex = Regex(
        """(?i)\b(?:has\s+been\s+delivered|was\s+delivered|is\s+delivered|(?<!be\s)delivered\s+(?:on|to|at|successfully|today)|delivery\s+(?:done|completed|successful))\b"""
    )
    private val gasBookingNoRegex = Regex(
        """(?i)\b(?:booking|order|ref(?:erence)?)\s*(?:no\.?|number|id)?\s*(?:is)?\s*[:#.-]?\s*([A-Z0-9]{5,20})\b"""
    )

    private val months = mapOf(
        "jan" to Calendar.JANUARY, "feb" to Calendar.FEBRUARY, "mar" to Calendar.MARCH, "apr" to Calendar.APRIL,
        "may" to Calendar.MAY, "jun" to Calendar.JUNE, "jul" to Calendar.JULY, "aug" to Calendar.AUGUST,
        "sep" to Calendar.SEPTEMBER, "oct" to Calendar.OCTOBER, "nov" to Calendar.NOVEMBER, "dec" to Calendar.DECEMBER
    )
    // "18 Dec", "18th December 2026", "18-Dec-26" (a following "10:30" is a time, not a year).
    private val dayMonthNameRegex = Regex("""(?i)\b(\d{1,2})(?:st|nd|rd|th)?[\s-]*([a-z]{3})[a-z]*(?:[\s,'-]*(\d{4}|\d{2})(?![\d:]))?""")
    private val numericDateRegex = Regex("""\b(\d{1,2})[/.-](\d{1,2})[/.-](\d{2,4})\b""")

    fun analyze(
        messages: List<SmsMessageEntity>,
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): LifeAdminSnapshot {
        val incoming = messages.filter { it.isIncoming && !it.isTrashed && !it.isHiddenReaction && it.body.isNotBlank() }
        return LifeAdminSnapshot(
            renewals = detectRenewals(incoming, nicknamesBySender, nowMillis),
            returnWindows = detectReturnWindows(incoming, nowMillis),
            gasCylinder = analyzeGasCylinder(incoming, nowMillis),
            complaints = detectComplaints(incoming, nicknamesBySender, nowMillis)
        )
    }

    private val complaintNumberRegex = Regex(
        // The number must contain a digit, so "complaint ticket no 123…" doesn't take "ticket" as the number.
        """(?i)\b(?:complaint|ticket|service\s+request|grievance|docket|sr|case)\s*(?:no\.?|number|id|ref(?:erence)?)?\s*(?:is)?\s*[:#.-]?\s*((?=[A-Z0-9-]*\d)[A-Z0-9][A-Z0-9-]{4,19})\b"""
    )
    // A ticket number alone isn't a complaint: train, flight, bus and movie tickets have them too.
    private val complaintContextRegex = Regex(
        """(?i)\b(?:complaint|grievance|service\s+request|docket|registered|raised|lodged|logged|issue|problem)\b"""
    )
    private val tripTicketRegex = Regex(
        """(?i)\b(?:pnr|train|flight|bus|coach|berth|boarding|departure|journey|movie|showtime|show\s+time|bookmyshow|redbus|irctc|e-?ticket)\b"""
    )
    private val complaintResolvedRegex = Regex(
        """(?i)\b(?:resolved|closed|has\s+been\s+(?:addressed|completed)|completed\s+successfully|issue\s+fixed)\b"""
    )

    /**
     * Complaint / ticket / service-request numbers from business senders over the last 90 days, newest activity
     * first; resolved ones drop off after 7 days.
     */
    fun detectComplaints(
        messages: List<SmsMessageEntity>,
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): List<ComplaintTicket> {
        val since = nowMillis - 90L * DAY_MILLIS
        val byNumber = LinkedHashMap<String, MutableList<SmsMessageEntity>>()
        for (msg in messages.sortedBy { it.timestampMillis }) {
            if (msg.timestampMillis < since || msg.contactName != null) continue
            if (PhoneAndSenderNormalizer.classifySenderType(msg.rawAddress) ==
                com.example.domain.classifier.SenderAddressType.FULL_NUMERIC_PHONE
            ) {
                continue
            }
            val number = complaintNumberRegex.findAll(msg.body)
                .map { it.groupValues[1].trimEnd('-') }
                .firstOrNull { value -> value.count { it.isDigit() } >= 4 }
                ?.uppercase(Locale.ROOT)
                ?: continue
            // Only a new number needs complaint wording (and mustn't be a trip ticket); later messages about a known
            // number ("your ticket no 23456789 has been closed") always attach to it.
            val isKnown = byNumber.containsKey(number)
            if (!isKnown && (tripTicketRegex.containsMatchIn(msg.body) || !complaintContextRegex.containsMatchIn(msg.body))) continue
            byNumber.getOrPut(number) { ArrayList() }.add(msg)
        }
        return byNumber.map { (number, msgs) ->
            val latest = msgs.last()
            ComplaintTicket(
                number = number,
                senderTitle = senderTitle(latest, nicknamesBySender),
                openedMillis = msgs.first().timestampMillis,
                lastUpdateMillis = latest.timestampMillis,
                isResolved = msgs.any { complaintResolvedRegex.containsMatchIn(it.body) },
                latestMessage = latest
            )
        }
            .filterNot { it.isResolved && nowMillis - it.lastUpdateMillis > 7L * DAY_MILLIS }
            .sortedByDescending { it.lastUpdateMillis }
            .take(6)
    }

    fun detectRenewals(
        messages: List<SmsMessageEntity>,
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): List<RenewalItem> {
        val since = nowMillis - RENEWAL_LOOKBACK_DAYS * DAY_MILLIS
        val latestByKey = LinkedHashMap<String, RenewalItem>()
        // A "renewed / recharged" confirmation after the alert closes it.
        val renewedAt = HashMap<String, Long>()
        for (msg in messages.sortedByDescending { it.timestampMillis }) {
            if (msg.timestampMillis < since) continue
            val body = msg.body
            if (alreadyRenewedRegex.containsMatchIn(body)) {
                renewedAt.putIfAbsent(msg.threadKey, msg.timestampMillis)
                continue
            }
            val kind = when {
                fastagRegex.containsMatchIn(body) && (lowBalanceRegex.containsMatchIn(body) || expiryRegex.containsMatchIn(body)) ->
                    RenewalKind.FASTAG
                dthRegex.containsMatchIn(body) && (lowBalanceRegex.containsMatchIn(body) || expiryRegex.containsMatchIn(body)) ->
                    RenewalKind.DTH
                insuranceRegex.containsMatchIn(body) && expiryRegex.containsMatchIn(body) -> RenewalKind.INSURANCE
                mobilePlanRegex.containsMatchIn(body) && expiryRegex.containsMatchIn(body) &&
                    (telecomRegex.containsMatchIn(body) || telecomRegex.containsMatchIn(senderTitle(msg, nicknamesBySender))) ->
                    RenewalKind.MOBILE_PLAN
                else -> null
            } ?: continue
            val key = "${kind.name}|${msg.threadKey}"
            if (latestByKey.containsKey(key)) continue
            val renewed = renewedAt[msg.threadKey]
            if (renewed != null && renewed > msg.timestampMillis) continue
            val due = parseFirstDate(body, msg.timestampMillis)
            if (due != null && due < nowMillis - DAY_MILLIS) continue
            val detail = when {
                due != null -> "Due ${formatShortDate(due)}"
                lowBalanceRegex.containsMatchIn(body) -> "Low balance"
                else -> "Expiring soon"
            }
            latestByKey[key] = RenewalItem(kind, senderTitle(msg, nicknamesBySender), due, detail, msg)
        }
        return latestByKey.values.sortedWith(compareBy(nullsLast()) { it.dueMillis })
    }

    fun detectReturnWindows(messages: List<SmsMessageEntity>, nowMillis: Long = System.currentTimeMillis()): List<ReturnWindowItem> {
        val since = nowMillis - RETURN_LOOKBACK_DAYS * DAY_MILLIS
        val result = ArrayList<ReturnWindowItem>()
        for (msg in messages.sortedByDescending { it.timestampMillis }) {
            if (msg.timestampMillis < since) continue
            val body = msg.body
            if (!deliveredRegex.containsMatchIn(body)) continue
            val shop = shopRegex.find(body)?.groupValues?.get(1)
                ?: shopRegex.find(senderTitle(msg, emptyMap()))?.groupValues?.get(1)
                ?: continue
            val explicitDate = returnByDateRegex.find(body)?.groupValues?.get(1)?.let { parseFirstDate(it, msg.timestampMillis) }
            val withinDays = returnWithinDaysRegex.find(body)?.groupValues?.get(1)?.toIntOrNull()
            val closes = explicitDate
                ?: endOfDay(msg.timestampMillis + (withinDays ?: DEFAULT_RETURN_DAYS) * DAY_MILLIS)
            if (closes < nowMillis) continue
            result.add(
                ReturnWindowItem(
                    merchant = shop.replaceFirstChar { it.titlecase(Locale.ROOT) },
                    deliveredMillis = msg.timestampMillis,
                    closesMillis = closes,
                    isEstimated = explicitDate == null && withinDays == null,
                    sourceMessage = msg
                )
            )
            if (result.size >= 5) break
        }
        return result.sortedBy { it.closesMillis }
    }

    fun analyzeGasCylinder(messages: List<SmsMessageEntity>, nowMillis: Long = System.currentTimeMillis()): GasCylinderStatus? {
        val since = nowMillis - GAS_LOOKBACK_DAYS * DAY_MILLIS
        val gasMessages = messages
            .filter { it.timestampMillis >= since && gasRegex.containsMatchIn(it.body) }
            .sortedBy { it.timestampMillis }
        if (gasMessages.isEmpty()) return null
        val deliveries = gasMessages.filter { gasDeliveredRegex.containsMatchIn(it.body) }
        val bookings = gasMessages.filter { gasBookedRegex.containsMatchIn(it.body) && !gasDeliveredRegex.containsMatchIn(it.body) }
        val latest = (deliveries + bookings).maxByOrNull { it.timestampMillis } ?: return null
        val stage = if (latest in deliveries) GasBookingStage.DELIVERED else GasBookingStage.BOOKED
        // Distinct refills: deliveries at least 5 days apart (one refill can send several "delivered" SMS).
        val refillDays = ArrayList<Long>()
        for (d in deliveries) {
            if (refillDays.isEmpty() || d.timestampMillis - refillDays.last() > 5 * DAY_MILLIS) refillDays.add(d.timestampMillis)
        }
        val nextRebook = if (refillDays.size >= 2) {
            val gaps = refillDays.zipWithNext { a, b -> b - a }
            refillDays.last() + gaps.average().toLong()
        } else {
            null
        }
        val bookingNumber = (bookings.lastOrNull() ?: latest).let { msg ->
            gasBookingNoRegex.findAll(msg.body)
                .map { it.groupValues[1] }
                .firstOrNull { value -> value.count { it.isDigit() } >= 3 }
        }
        return GasCylinderStatus(
            provider = gasProvider(latest),
            stage = stage,
            bookingNumber = bookingNumber,
            lastEventMillis = latest.timestampMillis,
            lastDeliveredMillis = refillDays.lastOrNull(),
            nextRebookMillis = nextRebook,
            sourceMessage = latest
        )
    }

    private fun gasProvider(msg: SmsMessageEntity): String {
        val text = "${msg.rawAddress} ${msg.body}".lowercase(Locale.ROOT)
        return when {
            "indane" in text -> "Indane"
            "hp gas" in text || "hpgas" in text || "hpcl" in text -> "HP Gas"
            "bharat" in text -> "Bharat Gas"
            else -> "LPG"
        }
    }

    // A business header MySms has no name for shows as its brand part ("VM-HDFCLI-S" -> "HDFCLI"), which reads
    // better in a short card row than the full header.
    private fun senderTitle(msg: SmsMessageEntity, nicknames: Map<String, String>): String =
        nicknames[msg.threadKey] ?: msg.contactName
            ?: com.example.domain.classifier.SenderDirectory.readableName(msg.rawAddress)
            ?: com.example.domain.classifier.BrandThreadMerger.extractBrandToken(msg.rawAddress, msg.threadKey)
                ?.uppercase(Locale.ROOT)
            ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)

    /** First date in [text] ("18 Dec 2026", "18-Dec", "18/12/26"); a date without a year is the next such day. */
    fun parseFirstDate(text: String, referenceMillis: Long): Long? {
        val named = dayMonthNameRegex.findAll(text).firstOrNull { months.containsKey(it.groupValues[2].lowercase(Locale.ROOT)) }
        val cal = Calendar.getInstance().apply { timeInMillis = referenceMillis }
        val (day, month, yearText) = when {
            named != null -> Triple(
                named.groupValues[1].toInt(),
                months.getValue(named.groupValues[2].lowercase(Locale.ROOT)),
                named.groupValues[3]
            )
            else -> {
                val numeric = numericDateRegex.find(text) ?: return null
                Triple(numeric.groupValues[1].toInt(), numeric.groupValues[2].toInt() - 1, numeric.groupValues[3])
            }
        }
        if (day !in 1..31 || month !in 0..11) return null
        val explicitYear = yearText.takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it }
        val result = Calendar.getInstance().apply {
            clear()
            set(explicitYear ?: cal.get(Calendar.YEAR), month, day, 23, 59, 0)
        }
        if (explicitYear == null && result.timeInMillis < referenceMillis - DAY_MILLIS) result.add(Calendar.YEAR, 1)
        return result.timeInMillis
    }

    private fun endOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun formatShortDate(millis: Long): String =
        java.text.SimpleDateFormat("d MMM", Locale.getDefault()).format(java.util.Date(millis))
}

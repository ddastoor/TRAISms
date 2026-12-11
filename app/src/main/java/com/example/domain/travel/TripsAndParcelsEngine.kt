package com.example.domain.travel

import android.net.Uri
import com.example.data.db.ParcelDeliveryStateEntity
import com.example.data.db.ParcelDeliveryStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.security.ScamShieldDetector
import java.util.Calendar
import java.util.Locale

enum class ParcelRadarStatus {
    OUT_FOR_DELIVERY,
    IN_TRANSIT,
    LIKELY_DELIVERED,
    DELIVERED
}

enum class TripOrTicketKind(val label: String) {
    FLIGHT("Flight"),
    TRAIN("Train"),
    HOTEL("Hotel"),
    EVENT_TICKET("Event / Movie"),
    APPOINTMENT("Appointment")
}

data class ParcelRadarItem(
    val messageId: Long,
    val threadKey: String,
    val rawAddress: String,
    val courierTitle: String,
    val awbCode: String?,
    val deliveryOtp: String?,
    val agentPhone: String?,
    val trackingUrl: String?,
    val requiresScamConfirmation: Boolean,
    val expectedDateMillis: Long?,
    val timestampMillis: Long,
    val status: ParcelRadarStatus,
    val matchedDeliveredMessageId: Long?,
    val snippet: String,
    val sourceMessage: SmsMessageEntity
)

data class TripOrTicketItem(
    val messageId: Long,
    val threadKey: String,
    val rawAddress: String,
    val kind: TripOrTicketKind,
    val title: String,
    val subtitle: String,
    val pnrOrCode: String?,
    val locationQuery: String?,
    val eventStartMillis: Long?,
    val eventEndMillis: Long?,
    val reminderMinutes: Int?,
    val isUpcoming: Boolean,
    val timestampMillis: Long,
    val snippet: String,
    val sourceMessage: SmsMessageEntity
)

data class TripsParcelsStripSummary(
    val activeParcelCount: Int,
    val outForDeliveryCount: Int,
    val upcomingTripCount: Int
)

data class TripsAndParcelsSnapshot(
    val parcels: List<ParcelRadarItem>,
    val tripsAndTickets: List<TripOrTicketItem>,
    val stripSummary: TripsParcelsStripSummary
)

/**
 * 100% offline parser unifying courier parcels (delivery OTPs, AWBs, agent phone numbers,
 * Scam-Shield-checked tracking links, hybrid delivered detection) and travel/event bookings
 * (flights, IRCTC trains, hotels, movies, appointments) across all non-trashed messages.
 */
object TripsAndParcelsEngine {

    private val parcelSignalRegex = Regex(
        """(?i)\b(?:out\s+for\s+delivery|arriving\s+today|will\s+(?:be\s+)?deliver(?:ed)?|delivery\s+(?:agent|partner|executive|otp|code|pin)|awb|waybill|tracking\s*(?:id|no\.?|number)|track\s*(?:id|your\s+(?:order|parcel|package|shipment))|parcel|shipment|package|courier|dispatched|shipped|handed\s+over|bluedart|blue\s*dart|delhivery|ekart|ecom\s*express|dtdc|xpressbees|shadowfax|fedex|dhl|india\s*post)\b"""
    )
    private val outForDeliveryRegex = Regex(
        """(?i)\b(?:out\s+for\s+delivery|arriving\s+today|delivery\s+(?:agent|partner|executive)|deliver(?:ing)?\s+today|share\s+(?:delivery\s+)?(?:otp|code|pin))\b"""
    )
    private val deliveredConfirmationRegex = Regex(
        """(?i)\b(?:has\s+been\s+delivered|was\s+delivered|successfully\s+delivered|order\s+delivered|package\s+delivered|parcel\s+delivered|shipment\s+delivered|delivered\s+(?:to|at|on|successfully)|handed\s+over\s+to)\b"""
    )
    private val awbFallbackRegex = Regex(
        """(?i)\b(?:awb|waybill|tracking(?:\s*id|\s*no\.?|\s*number)?|track(?:\s*id)?|shipment(?:\s*id|\s*no\.?)?)\s*(?:no\.?|number|id|is)?\s*[:#-]?\s*([A-Z0-9]{6,22})\b"""
    )
    private val deliveryOtpRegex = Regex(
        """(?i)(?:delivery\s+(?:otp|code|pin)|share\s+(?:the\s+)?(?:otp|code|pin)|(?:otp|code|pin)\s+(?:for\s+delivery|to\s+receive|with\s+agent|is))\s*(?:is|:|-)?\s*(\d{4,6})\b"""
    )
    private val agentPhoneRegex = Regex(
        """(?<![A-Za-z0-9+])((?:\+91[\s-]?)?[6-9]\d{9})(?![A-Za-z0-9])"""
    )
    private val httpsUrlRegex = Regex(
        """(?i)\bhttps://[^\s<>"')]+"""
    )
    private val bookingCodeRegex = Regex(
        """(?i)\b(?:booking\s*(?:id|ref|no\.?|code)|confirmation\s*(?:code|no\.?|id)|pnr|ticket\s*(?:id|no\.?|code))\s*[:#-]?\s*(?=[A-Z0-9]*\d)([A-Z0-9]{5,14})\b"""
    )

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    fun analyze(
        messages: List<SmsMessageEntity>,
        deliveryStates: Map<Long, ParcelDeliveryStateEntity>,
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): TripsAndParcelsSnapshot {
        val eligible = messages.filter { msg ->
            !msg.isTrashed &&
                !msg.isHiddenReaction &&
                msg.isIncoming &&
                msg.category != SmsCategory.PROMOTIONAL &&
                msg.body.isNotBlank()
        }.sortedByDescending { it.timestampMillis }

        val startOfToday = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val parcels = parseParcels(eligible, deliveryStates, nicknamesBySender)
        val trips = parseTripsAndTickets(eligible, nicknamesBySender, nowMillis, startOfToday)

        val activeParcels = parcels.filter {
            it.status == ParcelRadarStatus.OUT_FOR_DELIVERY || it.status == ParcelRadarStatus.IN_TRANSIT
        }
        // "Out today": an out-for-delivery parcel with no later "delivered" SMS keeps that status forever,
        // so only count the ones whose out-for-delivery update arrived today.
        val outForDeliveryCount = parcels.count {
            it.status == ParcelRadarStatus.OUT_FOR_DELIVERY && it.timestampMillis >= startOfToday
        }
        val upcomingTripsCount = trips.count { it.isUpcoming }

        return TripsAndParcelsSnapshot(
            parcels = parcels,
            tripsAndTickets = trips,
            stripSummary = TripsParcelsStripSummary(
                activeParcelCount = activeParcels.size,
                outForDeliveryCount = outForDeliveryCount,
                upcomingTripCount = upcomingTripsCount
            )
        )
    }

    private fun parseParcels(
        eligible: List<SmsMessageEntity>,
        deliveryStates: Map<Long, ParcelDeliveryStateEntity>,
        nicknamesBySender: Map<String, String>
    ): List<ParcelRadarItem> {
        data class RawParcel(
            val msg: SmsMessageEntity,
            val courierTitle: String,
            val courierKey: String,
            val awb: String?,
            val deliveryOtp: String?,
            val agentPhone: String?,
            val trackingUrl: String?,
            val scamFlagged: Boolean,
            val expectedDateMillis: Long?,
            val isOutForDelivery: Boolean,
            val isDeliveredNotice: Boolean
        )

        val rawList = ArrayList<RawParcel>()
        for (msg in eligible) {
            if (!parcelSignalRegex.containsMatchIn(msg.body)) continue
            val chips = SmartEntityExtractor.extract(
                rawAddress = msg.rawAddress,
                body = msg.body,
                category = msg.category,
                messageTimestampMillis = msg.timestampMillis
            )
            val awbChip = chips.firstOrNull { it.kind == SmartEntityKind.DELIVERY_AWB && !it.copyValue.isNullOrBlank() }
            val awb = awbChip?.copyValue
                ?: awbFallbackRegex.find(msg.body)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
                    ?.takeIf { code -> code.any { it.isDigit() } }
            val deliveryCalChip = chips.firstOrNull { it.kind == SmartEntityKind.DELIVERY_AWB && it.eventStartMillis != null }

            val deliveryOtp = deliveryOtpRegex.find(msg.body)?.groupValues?.get(1)
                ?: msg.extractedOtp?.takeIf { outForDeliveryRegex.containsMatchIn(msg.body) || msg.body.contains("deliver", ignoreCase = true) }

            val rawPhone = agentPhoneRegex.findAll(msg.body)
                .map { m -> m.groupValues[1].replace(Regex("[^0-9+]"), "") }
                .firstOrNull { phone ->
                    phone.length >= 10 && (awb == null || !awb.contains(phone.takeLast(10)))
                }

            val trackingUrl = httpsUrlRegex.find(msg.body)?.value?.trimEnd('.', ',', ';', ')')
            val scamFlagged = if (trackingUrl != null) {
                val assessment = ScamShieldDetector.assess(
                    rawAddress = msg.rawAddress,
                    body = msg.body,
                    isSavedContact = msg.contactName != null,
                    category = msg.category
                )
                assessment.isSuspicious || assessment.hasApkLink || assessment.hasRawIpUrl || assessment.hasShortenerUrl
            } else {
                false
            }

            val courierTitle = resolveDisplaySender(msg, nicknamesBySender)
            val courierKey = canonicalSenderKey(courierTitle, msg.threadKey)
            val isDeliveredNotice = deliveredConfirmationRegex.containsMatchIn(msg.body)
            val isOutForDelivery = !isDeliveredNotice && outForDeliveryRegex.containsMatchIn(msg.body)

            rawList.add(
                RawParcel(
                    msg = msg,
                    courierTitle = courierTitle,
                    courierKey = courierKey,
                    awb = awb,
                    deliveryOtp = deliveryOtp,
                    agentPhone = rawPhone,
                    trackingUrl = trackingUrl,
                    scamFlagged = scamFlagged,
                    expectedDateMillis = deliveryCalChip?.eventStartMillis,
                    isOutForDelivery = isOutForDelivery,
                    isDeliveredNotice = isDeliveredNotice
                )
            )
        }

        // Collect delivered notices for hybrid matching against earlier active parcel SMS
        val deliveredNotices = rawList.filter { it.isDeliveredNotice }
        val consumedDeliveredIds = HashSet<Long>()

        // Deduplicate multiple active SMS sharing the same AWB (keep latest active, merge OTP/phone/URL)
        val nonDelivered = rawList.filterNot { it.isDeliveredNotice }
        val consolidatedActive = ArrayList<RawParcel>()
        val seenAwbs = HashMap<String, Int>()
        for (item in nonDelivered) {
            val awbKey = item.awb?.uppercase(Locale.ROOT)
            if (awbKey != null && awbKey in seenAwbs) {
                val idx = seenAwbs[awbKey]!!
                val existing = consolidatedActive[idx]
                consolidatedActive[idx] = existing.copy(
                    deliveryOtp = existing.deliveryOtp ?: item.deliveryOtp,
                    agentPhone = existing.agentPhone ?: item.agentPhone,
                    trackingUrl = existing.trackingUrl ?: item.trackingUrl,
                    expectedDateMillis = existing.expectedDateMillis ?: item.expectedDateMillis,
                    isOutForDelivery = existing.isOutForDelivery || item.isOutForDelivery
                )
            } else {
                if (awbKey != null) seenAwbs[awbKey] = consolidatedActive.size
                consolidatedActive.add(item)
            }
        }

        val items = ArrayList<ParcelRadarItem>()
        for (active in consolidatedActive) {
            val stored = deliveryStates[active.msg.id]
            val matchedDelivered = if (stored == null) {
                deliveredNotices.firstOrNull { del ->
                    del.msg.id !in consumedDeliveredIds &&
                        del.msg.timestampMillis > active.msg.timestampMillis &&
                        del.msg.timestampMillis <= active.msg.timestampMillis + 10L * DAY_MS &&
                        if (active.awb != null && del.awb != null) {
                            active.awb.equals(del.awb, ignoreCase = true)
                        } else {
                            del.msg.threadKey == active.msg.threadKey ||
                                del.courierKey == active.courierKey
                        }
                }
            } else {
                null
            }
            if (matchedDelivered != null) {
                consumedDeliveredIds.add(matchedDelivered.msg.id)
            }

            val status = when {
                stored?.status == ParcelDeliveryStatus.DELIVERED -> ParcelRadarStatus.DELIVERED
                stored?.status == ParcelDeliveryStatus.ACTIVE -> {
                    if (active.isOutForDelivery) ParcelRadarStatus.OUT_FOR_DELIVERY
                    else ParcelRadarStatus.IN_TRANSIT
                }
                matchedDelivered != null -> ParcelRadarStatus.LIKELY_DELIVERED
                active.isOutForDelivery -> ParcelRadarStatus.OUT_FOR_DELIVERY
                else -> ParcelRadarStatus.IN_TRANSIT
            }

            items.add(
                ParcelRadarItem(
                    messageId = active.msg.id,
                    threadKey = active.msg.threadKey,
                    rawAddress = active.msg.rawAddress,
                    courierTitle = active.courierTitle,
                    awbCode = active.awb,
                    deliveryOtp = active.deliveryOtp,
                    agentPhone = active.agentPhone,
                    trackingUrl = active.trackingUrl,
                    requiresScamConfirmation = active.scamFlagged,
                    expectedDateMillis = active.expectedDateMillis,
                    timestampMillis = active.msg.timestampMillis,
                    status = status,
                    matchedDeliveredMessageId = matchedDelivered?.msg?.id,
                    snippet = active.msg.body.replace(Regex("\\s+"), " ").trim().take(130),
                    sourceMessage = active.msg
                )
            )
        }

        // Include standalone delivered notices not already paired to an active parcel
        for (del in deliveredNotices) {
            if (del.msg.id in consumedDeliveredIds) continue
            val stored = deliveryStates[del.msg.id]
            val status = if (stored?.status == ParcelDeliveryStatus.ACTIVE) {
                ParcelRadarStatus.IN_TRANSIT
            } else {
                ParcelRadarStatus.DELIVERED
            }
            items.add(
                ParcelRadarItem(
                    messageId = del.msg.id,
                    threadKey = del.msg.threadKey,
                    rawAddress = del.msg.rawAddress,
                    courierTitle = del.courierTitle,
                    awbCode = del.awb,
                    deliveryOtp = del.deliveryOtp,
                    agentPhone = del.agentPhone,
                    trackingUrl = del.trackingUrl,
                    requiresScamConfirmation = del.scamFlagged,
                    expectedDateMillis = del.expectedDateMillis,
                    timestampMillis = del.msg.timestampMillis,
                    status = status,
                    matchedDeliveredMessageId = null,
                    snippet = del.msg.body.replace(Regex("\\s+"), " ").trim().take(130),
                    sourceMessage = del.msg
                )
            )
        }

        return items.sortedWith(
            compareBy<ParcelRadarItem> { parcelStatusRank(it.status) }
                .thenByDescending { it.timestampMillis }
        )
    }

    private fun parcelStatusRank(status: ParcelRadarStatus): Int = when (status) {
        ParcelRadarStatus.OUT_FOR_DELIVERY -> 0
        ParcelRadarStatus.IN_TRANSIT -> 1
        ParcelRadarStatus.LIKELY_DELIVERED -> 2
        ParcelRadarStatus.DELIVERED -> 3
    }

    private fun parseTripsAndTickets(
        eligible: List<SmsMessageEntity>,
        nicknamesBySender: Map<String, String>,
        nowMillis: Long,
        startOfToday: Long
    ): List<TripOrTicketItem> {
        val results = ArrayList<TripOrTicketItem>()
        for (msg in eligible) {
            val chips = SmartEntityExtractor.extract(
                rawAddress = msg.rawAddress,
                body = msg.body,
                category = msg.category,
                messageTimestampMillis = msg.timestampMillis
            )
            val travelChips = chips.filter {
                it.kind in setOf(
                    SmartEntityKind.FLIGHT_TRAVEL,
                    SmartEntityKind.TRAIN_IRCTC,
                    SmartEntityKind.HOTEL_BOOKING,
                    SmartEntityKind.MOVIE_EVENT,
                    SmartEntityKind.APPOINTMENT
                )
            }
            if (travelChips.isEmpty()) continue

            val primaryCal = travelChips.firstOrNull { it.eventStartMillis != null } ?: travelChips.first()
            val copyChip = travelChips.firstOrNull { !it.copyValue.isNullOrBlank() }
            val mapsChip = chips.firstOrNull { it.kind == SmartEntityKind.OPEN_MAPS }

            val kind = when (primaryCal.kind) {
                SmartEntityKind.FLIGHT_TRAVEL -> TripOrTicketKind.FLIGHT
                SmartEntityKind.TRAIN_IRCTC -> TripOrTicketKind.TRAIN
                SmartEntityKind.HOTEL_BOOKING -> TripOrTicketKind.HOTEL
                SmartEntityKind.MOVIE_EVENT -> TripOrTicketKind.EVENT_TICKET
                SmartEntityKind.APPOINTMENT -> TripOrTicketKind.APPOINTMENT
                else -> continue
            }

            val senderDisplay = resolveDisplaySender(msg, nicknamesBySender)
            val title = primaryCal.calendarTitle?.trim()?.takeIf { it.isNotEmpty() } ?: "${kind.label} • $senderDisplay"
            val pnrOrCode = copyChip?.copyValue
                ?: bookingCodeRegex.find(msg.body)?.groupValues?.get(1)?.uppercase(Locale.ROOT)
            val locationQuery = primaryCal.eventLocation?.trim()?.takeIf { it.isNotEmpty() }
                ?: mapsChip?.label?.removePrefix("Maps: ")?.trim()?.takeIf { it.isNotEmpty() }

            val eventStart = primaryCal.eventStartMillis
            val hasExplicitClockTime = SmartEntityExtractor.hasExplicitTime(msg.body)
            val isUpcoming = when {
                eventStart == null -> msg.timestampMillis >= nowMillis - 3L * DAY_MS
                hasExplicitClockTime -> eventStart >= nowMillis
                else -> eventStart >= startOfToday
            }
            val subtitle = buildString {
                append(senderDisplay)
                if (!pnrOrCode.isNullOrBlank()) append(" • Ref: $pnrOrCode")
                if (!locationQuery.isNullOrBlank()) append(" • $locationQuery")
            }

            results.add(
                TripOrTicketItem(
                    messageId = msg.id,
                    threadKey = msg.threadKey,
                    rawAddress = msg.rawAddress,
                    kind = kind,
                    title = title,
                    subtitle = subtitle,
                    pnrOrCode = pnrOrCode,
                    locationQuery = locationQuery,
                    eventStartMillis = eventStart,
                    eventEndMillis = primaryCal.eventEndMillis,
                    reminderMinutes = primaryCal.reminderMinutes,
                    isUpcoming = isUpcoming,
                    timestampMillis = msg.timestampMillis,
                    snippet = msg.body.replace(Regex("\\s+"), " ").trim().take(130),
                    sourceMessage = msg
                )
            )
        }

        return results.sortedWith(
            compareByDescending<TripOrTicketItem> { it.isUpcoming }
                .thenBy { if (it.isUpcoming) (it.eventStartMillis ?: Long.MAX_VALUE) else Long.MAX_VALUE }
                .thenByDescending { it.timestampMillis }
        )
    }

    fun buildGeoMapsUri(locationQuery: String): String {
        val clean = locationQuery.trim()
        // If route format like "BLR -> DEL" or "Bengaluru to Mumbai", navigate to destination/airport or full query
        val destination = clean.substringAfterLast("->").substringAfterLast(" to ").trim().ifBlank { clean }
        return "geo:0,0?q=${Uri.encode(destination)}"
    }

    private fun resolveDisplaySender(
        msg: SmsMessageEntity,
        nicknamesBySender: Map<String, String>
    ): String {
        val nick = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
            ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)]
        return nick?.takeIf { it.isNotBlank() }
            ?: msg.contactName?.takeIf { it.isNotBlank() }
            ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress)
    }

    private fun canonicalSenderKey(label: String, fallbackThreadKey: String): String {
        val stripped = label.trim()
            .replace(Regex("""^(?i)[a-z]{2}[-_]+"""), "")
            .replace(Regex("""(?i)[-_]+[stpg]$"""), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "")
        return stripped.ifBlank { PowerSearchMatcher.canonicalKey(fallbackThreadKey) }
    }
}

package com.example.domain.classifier

import com.example.data.db.SmsCategory
import java.util.Calendar
import java.util.Locale

enum class SmartEntityKind {
    BILL_DUE,
    FLIGHT_TRAVEL,
    TRAIN_IRCTC,
    DELIVERY_AWB
}

data class SmartActionChip(
    val kind: SmartEntityKind,
    val label: String,
    val copyValue: String? = null,
    val calendarTitle: String? = null,
    val calendarDescription: String? = null,
    val eventStartMillis: Long? = null,
    val eventEndMillis: Long? = null,
    val allDay: Boolean = false
)

/**
 * 100% offline parser extracting actionable bill reminders, flight bookings,
 * IRCTC train PNRs, and courier AWB tracking IDs for 1-tap copy & local Calendar reminders.
 */
object SmartEntityExtractor {

    private val amountRegex = Regex(
        """(?i)(?:₹|rs\.?|inr)\s*([0-9][0-9,]*(?:\.[0-9]{1,2})?)"""
    )
    private val webLinkRegex = Regex(
        """(?i)\bhttps?://[^\s<>"']+|\bwww\.[^\s<>"']+"""
    )
    private val billContextRegex = Regex(
        """(?i)\b(?:bill|due(?:\s*date|\s*on|\s*by)?|statement|electricity|postpaid|broadband|emi|installment|minimum\s*due|total\s*due|payable)\b"""
    )

    private val flightCodeRegex = Regex(
        """(?i)\b(6E|AI|UK|QP|SG|IX|I5|G8|EK|QR|SQ|LH|BA|AF)[-\s]?(\d{2,4})\b"""
    )
    private val flightContextRegex = Regex(
        """(?i)\b(?:flight|boarding|depart(?:s|ure|ing)?|pnr|terminal|gate|indigo|air\s*india|vistara|akasa|spicejet|check-?in)\b"""
    )
    private val alphaNumPnrRegex = Regex(
        """(?i)\bPNR\b(?:\s*(?:no\.?|number|code|is))?\s*[:#-]?\s*([A-Z0-9]{5,8})\b"""
    )

    private val irctcContextRegex = Regex(
        """(?i)\b(?:irctc|train|coach|berth|sleeper|wl|rac|cnf|doj|boarding\s*(?:at|pt)|indian\s*railways)\b"""
    )
    private val trainTenDigitPnrRegex = Regex(
        """(?i)\bPNR\b(?:\s*(?:no\.?|number|is))?\s*[:#-]?\s*(\d{10})\b"""
    )
    private val trainNumberRegex = Regex(
        """(?i)\b(?:train(?:\s*no\.?|\s*#)?)[:\s-]*(\d{5})\b"""
    )
    private val coachBerthRegex = Regex(
        """(?i)\b([ABHSE]\d{1,2}|SL|GN|CC|EC)\s*[/,-]\s*(\d{1,3})\b"""
    )

    private val deliveryContextRegex = Regex(
        """(?i)\b(?:awb|waybill|tracking(?:\s*id|\s*no\.?|\s*number)?|track(?:\s*id)?|bluedart|delhivery|ekart|ecom|dtdc|xpressbees|shadowfax|fedex|dhl|india\s*post|parcel|shipment|package|courier|out\s*for\s*delivery)\b"""
    )
    private val awbCodeRegex = Regex(
        """(?i)\b(?:awb|waybill|tracking(?:\s*id|\s*no\.?|\s*number)?|track(?:\s*id)?)\s*(?:no\.?|number|id|is)?\s*[:#-]?\s*([A-Z0-9]{8,22})\b"""
    )
    private val deliveryDateContextRegex = Regex(
        """(?i)\b(?:arriving|expected|deliver(?:y|ed)?|by|on)\b"""
    )

    private val dateMonthNameRegex = Regex(
        """(?i)\b(\d{1,2})[-/\s](jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?:[-/\s,]+(\d{2,4}))?\b"""
    )
    private val dateNumericRegex = Regex(
        """\b(\d{1,2})[-/](\d{1,2})(?:[-/](\d{2,4}))?\b"""
    )
    private val timeRegex = Regex(
        """(?i)\b(\d{1,2}):(\d{2})(?:\s*(am|pm))?\b"""
    )

    private val monthMap = mapOf(
        "jan" to Calendar.JANUARY, "january" to Calendar.JANUARY,
        "feb" to Calendar.FEBRUARY, "february" to Calendar.FEBRUARY,
        "mar" to Calendar.MARCH, "march" to Calendar.MARCH,
        "apr" to Calendar.APRIL, "april" to Calendar.APRIL,
        "may" to Calendar.MAY,
        "jun" to Calendar.JUNE, "june" to Calendar.JUNE,
        "jul" to Calendar.JULY, "july" to Calendar.JULY,
        "aug" to Calendar.AUGUST, "august" to Calendar.AUGUST,
        "sep" to Calendar.SEPTEMBER, "sept" to Calendar.SEPTEMBER, "september" to Calendar.SEPTEMBER,
        "oct" to Calendar.OCTOBER, "october" to Calendar.OCTOBER,
        "nov" to Calendar.NOVEMBER, "november" to Calendar.NOVEMBER,
        "dec" to Calendar.DECEMBER, "december" to Calendar.DECEMBER
    )

    fun extractPrimaryAmount(text: String): String? =
        amountRegex.find(text)?.value?.trim()?.takeIf { it.isNotEmpty() }

    fun containsAmount(text: String): Boolean = amountRegex.containsMatchIn(text)

    fun containsWebLink(text: String): Boolean = webLinkRegex.containsMatchIn(text)

    fun extract(
        rawAddress: String,
        body: String,
        category: SmsCategory,
        messageTimestampMillis: Long = System.currentTimeMillis(),
        isSuspiciousScam: Boolean = false
    ): List<SmartActionChip> {
        if (isSuspiciousScam || category == SmsCategory.PROMOTIONAL) {
            return emptyList()
        }
        val trimmedBody = body.trim()
        if (trimmedBody.isEmpty()) return emptyList()

        val senderDisplay = PhoneAndSenderNormalizer.formatDisplaySender(rawAddress)
        val chips = ArrayList<SmartActionChip>()

        // 1. IRCTC / Train check (specific 10-digit PNR before generic flight/bill)
        val trainPnrMatch = trainTenDigitPnrRegex.find(trimmedBody)
        val hasIrctcContext = irctcContextRegex.containsMatchIn(trimmedBody)
        if (hasIrctcContext && trainPnrMatch != null) {
            val pnr = trainPnrMatch.groupValues[1]
            chips.add(
                SmartActionChip(
                    kind = SmartEntityKind.TRAIN_IRCTC,
                    label = "Copy PNR: $pnr",
                    copyValue = pnr
                )
            )
            val trainNo = trainNumberRegex.find(trimmedBody)?.groupValues?.get(1)
            val coachMatch = coachBerthRegex.find(trimmedBody)
            val coachInfo = coachMatch?.let { "${it.groupValues[1].uppercase(Locale.ROOT)}/${it.groupValues[2]}" }
            val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 8)
            val titleParts = listOfNotNull(
                trainNo?.let { "Train $it" } ?: "Train Journey",
                coachInfo?.let { "($it)" }
            )
            chips.add(
                SmartActionChip(
                    kind = SmartEntityKind.TRAIN_IRCTC,
                    label = "Add Train to Calendar",
                    calendarTitle = titleParts.joinToString(" "),
                    calendarDescription = "PNR: $pnr${coachInfo?.let { " • Coach/Berth: $it" }.orEmpty()}\n$trimmedBody",
                    eventStartMillis = dateRange.first,
                    eventEndMillis = dateRange.second
                )
            )
        }

        // 2. Flight Travel check
        val flightMatch = flightCodeRegex.find(trimmedBody)
        val hasFlightContext = flightContextRegex.containsMatchIn(trimmedBody)
        if (flightMatch != null && hasFlightContext) {
            val flightCode = "${flightMatch.groupValues[1].uppercase(Locale.ROOT)}-${flightMatch.groupValues[2]}"
            val pnrMatch = alphaNumPnrRegex.find(trimmedBody)
            val pnr = pnrMatch?.groupValues?.get(1)?.uppercase(Locale.ROOT)
                ?.takeIf { it.length in 5..8 && !it.all { ch -> ch.isDigit() } || (it.length == 6) }
            if (pnr != null && pnr.length != 10) {
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.FLIGHT_TRAVEL,
                        label = "Copy PNR: $pnr",
                        copyValue = pnr
                    )
                )
            }
            val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 9)
            chips.add(
                SmartActionChip(
                    kind = SmartEntityKind.FLIGHT_TRAVEL,
                    label = "Add Flight to Calendar",
                    calendarTitle = "Flight $flightCode",
                    calendarDescription = "${pnr?.let { "PNR: $it • " }.orEmpty()}$trimmedBody",
                    eventStartMillis = dateRange.first,
                    eventEndMillis = dateRange.second
                )
            )
        }

        // 3. Courier / Delivery AWB tracking
        if (deliveryContextRegex.containsMatchIn(trimmedBody)) {
            val awbMatch = awbCodeRegex.find(trimmedBody)
            val awb = awbMatch?.groupValues?.get(1)?.uppercase(Locale.ROOT)
                ?.takeIf { code -> code.length in 8..22 && code.any { it.isDigit() } }
            if (awb != null) {
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.DELIVERY_AWB,
                        label = "Copy AWB: $awb",
                        copyValue = awb
                    )
                )
                if (deliveryDateContextRegex.containsMatchIn(trimmedBody) &&
                    hasExplicitDate(trimmedBody)
                ) {
                    val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 10)
                    chips.add(
                        SmartActionChip(
                            kind = SmartEntityKind.DELIVERY_AWB,
                            label = "Add Delivery to Calendar",
                            calendarTitle = "Package Delivery ($awb)",
                            calendarDescription = trimmedBody,
                            eventStartMillis = dateRange.first,
                            eventEndMillis = dateRange.second
                        )
                    )
                }
            }
        }

        // 4. Bill Due Reminder
        val amountMatch = amountRegex.find(trimmedBody)
        if (amountMatch != null && billContextRegex.containsMatchIn(trimmedBody) && hasExplicitDate(trimmedBody)) {
            val amountStr = amountMatch.groupValues[1]
            val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 9)
            val formattedLabelDate = formatDayLabel(dateRange.first)
            chips.add(
                SmartActionChip(
                    kind = SmartEntityKind.BILL_DUE,
                    label = "Remind Bill Due ($formattedLabelDate)",
                    calendarTitle = "Bill Due: Rs. $amountStr ($senderDisplay)",
                    calendarDescription = trimmedBody,
                    eventStartMillis = dateRange.first,
                    eventEndMillis = dateRange.second
                )
            )
        }

        return chips
    }

    private fun hasExplicitDate(text: String): Boolean {
        return dateMonthNameRegex.containsMatchIn(text) || dateNumericRegex.containsMatchIn(text)
    }

    private fun resolveEventWindow(
        text: String,
        referenceMillis: Long,
        defaultHour: Int
    ): Pair<Long, Long> {
        val cal = Calendar.getInstance().apply {
            timeInMillis = referenceMillis
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val refYear = cal.get(Calendar.YEAR)

        var parsedDay: Int? = null
        var parsedMonth: Int? = null
        var parsedYear: Int? = null

        val namedMatch = dateMonthNameRegex.find(text)
        if (namedMatch != null) {
            val day = namedMatch.groupValues[1].toIntOrNull()
            val month = monthMap[namedMatch.groupValues[2].lowercase(Locale.ROOT)]
            val rawYear = namedMatch.groupValues[3].toIntOrNull()
            if (day != null && day in 1..31 && month != null) {
                parsedDay = day
                parsedMonth = month
                parsedYear = rawYear?.let { if (it < 100) 2000 + it else it }
            }
        } else {
            val numMatch = dateNumericRegex.find(text)
            if (numMatch != null) {
                val day = numMatch.groupValues[1].toIntOrNull()
                val monthNum = numMatch.groupValues[2].toIntOrNull()
                val rawYear = numMatch.groupValues[3].toIntOrNull()
                if (day != null && day in 1..31 && monthNum != null && monthNum in 1..12) {
                    parsedDay = day
                    parsedMonth = monthNum - 1
                    parsedYear = rawYear?.let { if (it < 100) 2000 + it else it }
                }
            }
        }

        if (parsedDay != null && parsedMonth != null) {
            val targetYear = parsedYear ?: refYear
            cal.set(Calendar.YEAR, targetYear)
            cal.set(Calendar.MONTH, parsedMonth)
            val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            cal.set(Calendar.DAY_OF_MONTH, parsedDay.coerceAtMost(maxDay))
            if (parsedYear == null && cal.timeInMillis < referenceMillis - 7L * 24L * 60L * 60L * 1000L) {
                cal.add(Calendar.YEAR, 1)
            }
        }

        val tMatch = timeRegex.find(text)
        if (tMatch != null) {
            var hour = tMatch.groupValues[1].toIntOrNull() ?: defaultHour
            val minute = tMatch.groupValues[2].toIntOrNull() ?: 0
            val amPm = tMatch.groupValues[3].lowercase(Locale.ROOT)
            if (amPm == "pm" && hour in 1..11) hour += 12
            if (amPm == "am" && hour == 12) hour = 0
            cal.set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            cal.set(Calendar.MINUTE, minute.coerceIn(0, 59))
        } else {
            cal.set(Calendar.HOUR_OF_DAY, defaultHour)
            cal.set(Calendar.MINUTE, 0)
        }

        val startMillis = cal.timeInMillis
        val endMillis = startMillis + 60L * 60L * 1000L
        return startMillis to endMillis
    }

    private fun formatDayLabel(epochMillis: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = epochMillis }
        val day = cal.get(Calendar.DAY_OF_MONTH)
        val monthShort = when (cal.get(Calendar.MONTH)) {
            Calendar.JANUARY -> "Jan"
            Calendar.FEBRUARY -> "Feb"
            Calendar.MARCH -> "Mar"
            Calendar.APRIL -> "Apr"
            Calendar.MAY -> "May"
            Calendar.JUNE -> "Jun"
            Calendar.JULY -> "Jul"
            Calendar.AUGUST -> "Aug"
            Calendar.SEPTEMBER -> "Sep"
            Calendar.OCTOBER -> "Oct"
            Calendar.NOVEMBER -> "Nov"
            else -> "Dec"
        }
        return "$day $monthShort"
    }
}

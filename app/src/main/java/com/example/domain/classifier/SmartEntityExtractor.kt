package com.example.domain.classifier

import android.net.Uri
import com.example.data.db.SmsCategory
import java.util.Calendar
import java.util.Locale

enum class SmartEntityKind {
    BILL_DUE,
    FLIGHT_TRAVEL,
    TRAIN_IRCTC,
    DELIVERY_AWB,
    MOVIE_EVENT,
    APPOINTMENT,
    HOTEL_BOOKING,
    MEET_JOIN,
    DIAL_NUMBER,
    UPI_PAY,
    OPEN_MAPS,
    /** One-tap copy of an identifier the user often has to paste elsewhere (UPI ID, UTR / reference, order, ticket). */
    COPY_TEXT,
    /** Clock app alarm 1 hour before a departure / show (eventStartMillis holds the alarm time). */
    SET_ALARM,
    /** Clock app countdown timer for "arriving in 25 mins" (reminderMinutes holds the length). */
    SET_TIMER
}

data class SmartActionChip(
    val kind: SmartEntityKind,
    val label: String,
    val copyValue: String? = null,
    val calendarTitle: String? = null,
    val calendarDescription: String? = null,
    val eventStartMillis: Long? = null,
    val eventEndMillis: Long? = null,
    val allDay: Boolean = false,
    val actionUri: String? = null,
    val requiresScamConfirmation: Boolean = false,
    val eventLocation: String? = null,
    val reminderMinutes: Int? = null,
    /** SET_ALARM only: when the Clock alarm should ring (kept apart from eventStartMillis, which means a calendar event). */
    val alarmAtMillis: Long? = null
)

/**
 * 100% offline parser extracting actionable bill reminders, flight bookings,
 * IRCTC train PNRs, courier AWB tracking IDs, movie/clinic/hotel events,
 * Google Meet/Zoom/Teams calls, phone numbers, UPI VPAs, and Maps/PIN locations.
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
        """(?i)\b(?:flight|boarding|depart(?:s|ure|ing)?|pnr|terminal|gate|indigo|air\s*india|vistara|akasa|spicejet|web\s+check-?in)\b"""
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

    // Item 5: Route & Venue parsing (case-sensitive proper noun / IATA groups)
    private val routeFromToRegex = Regex(
        """\b(?:(?i:from)\s+)?([A-Z]{3}|(?:[A-Z][a-z]{1,18})(?:\s+(?!(?i:to|terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr)\b)[A-Z][a-z]{1,18})?)\s+(?i:to|->|–)\s+([A-Z]{3}|(?!(?i:terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr)\b)(?:[A-Z][a-z]{1,18})(?:\s+(?!(?i:terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr)\b)[A-Z][a-z]{1,18})?)(?=\s*(?:,|\.|;|\n|\b(?i:terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr|flight|train)\b|$))"""
    )
    private val atLocationRegex = Regex(
        """\b(?i:at)\s+(?!\d{1,2}(?::\d{2})?\s*(?i:am|pm)?\b)([A-Z][A-Za-z0-9'&-]+(?:\s+[A-Za-z0-9'&-]+){0,4})(?=\s*(?:,|\.|;|\n|\b(?i:(?:on|at)\s+\d)|(?i:\b(?:screen|audi|seat|terminal|check-?in|check-?out|pnr|booking|depart(?:s|ure|ing)?)\b)|$))"""
    )
    private val keywordVenueRegex = Regex(
        """\b([A-Z][A-Za-z0-9'&.-]*(?:\s+(?!(?i:at|with|for|from|to|on|by|in)\b)[A-Za-z0-9'&.-]+){0,3}\s+(?i:cinemas?|theat(?:er|re)s?|multiplex|hotels?|resorts?|clinics?|hospitals?|salons?|spas?|auditoriums?|stadiums?))(?=\s*(?:[,\.\n;:]|\s+(?i:on|at|screen|seat|room|check)\b|$))"""
    )
    private val movieEventContextRegex = Regex(
        """(?i)\b(?:bookmyshow|paytm\s*insider|ticket(?:s)?|movie|cinema|multiplex|screen\s*\d+|audi\s*\d+|showtime|concert|match|event\s*pass|seat(?:s)?)\b"""
    )
    @Volatile
    private var attachedIntentClassifier: LiteRtSmsIntentClassifier? = null

    private const val LITERT_VETO_CONFIDENCE = 0.65f

    fun attachIntentClassifier(classifier: LiteRtSmsIntentClassifier?) {
        attachedIntentClassifier = classifier
    }

    private val appointmentContextRegex = Regex(
        """(?i)\b(?:appointment|appt|doctor|clinic|hospital|dentist|dental|salon|spa|consultation|checkup|lab\s*visit|diagnostic|physiotherapy|opd)\b"""
    )
    private val doctorNameRegex = Regex(
        """(?<![-/])\bDr\.?\s+(?!(?:Rs|Inr|Usd|Eur|Gbp|From|To|Bal|Ac|Acct|Account|Upi|Ach|Ecs|Nach|Neft|Imps|Rtgs|Txn|Ref|Card|Amt|Amount|Bank|Tp|Cr|Dr)\b)([A-Z][a-z]{1,18}(?:\s+[A-Z][a-z]{1,18})?)"""
    )
    private val bankTransactionAlertRegex = Regex(
        """(?i)\b(?:debited|credited|debit\s+(?:inr|rs\.?|usd|alert)|credit\s+(?:inr|rs\.?|usd|alert)|spent\s+(?:inr|rs\.?|usd)|withdrawn|ach[-/\s]*dr|nach[-/\s]*dr|ecs[-/\s]*dr|upi[-/\s]*dr|neft[-/\s]*dr|imps[-/\s]*dr|avl\.?\s*bal|available\s+bal(?:ance)?|whatsapp\s+bal|a/c\s*(?:no\.?|xx|\*+\d)|acct\s*(?:xx|\*+\d))\b"""
    )
    private val explicitAppointmentBookingRegex = Regex(
        """(?i)\b(?:appointment|appt|booked|scheduled|confirmed|slot|rescheduled|token\s*(?:no\.?|#)|visit\s+on|consultation\s+(?:on|at|with|booked|scheduled|confirmed))\b"""
    )
    private val explicitHotelBookingRegex = Regex(
        """(?i)\b(?:hotel\s+booking|room\s+booking|stay\s+booking|booking\s+(?:id|ref|confirmed)|check-?in|check-?out|reservation\s+confirmed)\b"""
    )
    private val hotelContextRegex = Regex(
        """(?i)\b(?:hotel|resort|check-?in|check-?out|stay\s*booking|room\s*booking|oyo|airbnb|makemytrip\s*hotel|goibibo\s*hotel|taj|marriott|hyatt|hilton)\b"""
    )

    // Item 4: Google Meet / Zoom / Teams URLs
    private val googleMeetRegex = Regex(
        """(?i)\b(?:https?://)?meet\.google\.com/[a-z]{3}-[a-z]{4}-[a-z]{3}(?:[?#][^\s<>"']*)?"""
    )
    private val zoomUrlRegex = Regex(
        """(?i)\bhttps?://(?:[a-z0-9-]+\.)?zoom\.us/[jw]/\d{9,11}(?:\?[^\s<>"']*)?"""
    )
    private val teamsUrlRegex = Regex(
        """(?i)\bhttps?://teams\.(?:microsoft\.com|live\.com)/l/meetup-join/[^\s<>"']+"""
    )

    // Item 6: In-body Phone Numbers
    private val phoneCandidateRegex = Regex(
        """(?<![A-Za-z0-9])(\+\d{1,3}[\s-]?(?:\d[\s-]?){7,13}\d|1800[\s-]?\d{3,4}[\s-]?\d{3,4}|0\d{2,4}[-\s]\d{6,8}|0?[6-9]\d{4}[\s-]?\d{5})(?![A-Za-z0-9])"""
    )
    private val nonPhonePrefixRegex = Regex(
        """(?i)\b(?:pnr|utr|ref(?:erence)?|rrn|txn|a/c|acct|account|card|awb|track(?:ing)?|order|invoice|otp|code|policy|loan|meter|consumer)\s*(?:no\.?|number|id|#|:|-)?\s*$"""
    )
    private val explicitCallPrefixRegex = Regex(
        """(?i)\b(?:call|dial|helpline|mob(?:ile)?|phone|tel|support|care|contact)\s*(?:on|at|us|:|-)?\s*$"""
    )

    // Item 7: UPI Pay URI & Indian UPI VPAs
    private val upiUriRegex = Regex("""(?i)\bupi://pay\?[^\s<>"']+""")
    // A trailing "." may end the sentence ("Pay to bescom@sbi."); a dot followed by more letters is an e-mail domain.
    private val upiVpaRegex = Regex("""(?<![A-Za-z0-9._-])([A-Za-z0-9._-]{2,64}@([A-Za-z]{2,32}))(?![A-Za-z0-9_-])(?!\.[A-Za-z0-9])""")
    private val knownUpiHandles = setOf(
        "okicici", "okaxis", "oksbi", "okhdfcbank", "ybl", "ibl", "axl",
        "paytm", "ptsbi", "ptyes", "ptaxis", "pthdfcbank", "sbi", "icici",
        "hdfcbank", "axisbank", "kotak", "indus", "federal", "barodampay",
        "upi", "apl", "rapl", "airtel", "jio", "pingpay", "slice",
        "waicici", "waaxis", "wasbi", "wahdfcbank", "fbl", "hsbc", "citi",
        "scb", "dbs", "idfcbank", "rbl", "yesbank", "bandhan", "pnb", "boi",
        "bob", "cnrb", "unionbank", "indianbank", "aubank", "equitas",
        "jupiteraxis", "naviaxis", "fam", "superyes", "groww", "cred",
        "freecharge", "mobikwik", "ikwik", "amazonpay", "timecosmos",
        "kmbl", "kbl", "sib", "tmb", "kvb", "cub", "dcb", "jkb", "ucobank",
        "centralbank", "mahb", "postbank", "airtelpaymentsbank", "payzapp",
        "allbank", "abfspay", "hdfcbankjd", "myicici", "icicipru", "pz"
    )

    // Item 8: Google Maps URLs, Coordinates, and contextual Indian 6-digit PINs
    private val mapsUrlRegex = Regex(
        """(?i)\bhttps?://(?:maps\.app\.goo\.gl/[^\s<>"']+|goo\.gl/maps/[^\s<>"']+|(?:www\.)?google\.com/maps[^\s<>"']*|maps\.google\.com[^\s<>"']*)"""
    )
    private val latLngRegex = Regex(
        """(?<![\d.])(-?\d{1,2}\.\d{3,8})\s*,\s*(-?\d{1,3}\.\d{3,8})(?![\d.])"""
    )
    private val pinCodeRegex = Regex("""\b([1-9]\d{5})\b""")
    private val locationContextRegex = Regex(
        """(?i)\b(?:pin(?:\s*code)?|pincode|address|deliver(?:y|ing)?\s+(?:at|to)|landmark|street|road|rd\.?|lane|sector|block|phase|layout|nagar|colony|enclave|avenue|marg|plaza|mall|tower|flat|floor|apartment|apt|city|hub|warehouse|branch|pickup|drop)\b"""
    )
    private val otpOrCodePrefixRegex = Regex(
        """(?i)\b(?:otp|code|pin\s*is|mpin|tpin|cvv|pnr|awb|ref|order|txn)\s*(?:is|:|#|-)?\s*$"""
    )
    private val otpOrCodeSuffixRegex = Regex(
        """(?i)^\s*(?:is\s+(?:the\s+|your\s+)?(?:otp|verification\s+code|passcode|mpin|tpin|code|cvv|pin\b)|(?:otp|verification\s+code|passcode)\b)"""
    )

    // The optional year must not swallow the hour of a following time ("15 Dec, 10:30 AM" is not 2010).
    private val dateMonthNameRegex = Regex(
        """(?i)\b(\d{1,2})[-/\s](jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)(?:[-/\s,]+(\d{4}|\d{2}(?![:.]\d)))?\b"""
    )
    // Not a date: ranges such as "3-5 days" / "2-3 working days" and the "24/7" helpline idiom.
    private val dateNumericRegex = Regex(
        """\b(?!24/7\b)(\d{1,2})[-/](\d{1,2})(?:[-/](\d{2,4}))?\b(?!\s*(?:days?|working|business|hrs?|hours?|weeks?|months?|mins?|minutes?)\b)"""
    )
    // A full d-m-y date wins over an earlier year-less fragment ("EMI 3/12 ... due on 05-01-2027").
    private val dateNumericWithYearRegex = Regex(
        """\b(\d{1,2})[-/](\d{1,2})[-/](\d{2,4})\b"""
    )
    // "10:30", "10:30 AM", and the common Indian "6.30 PM" / "7 PM" forms.
    private val timeRegex = Regex(
        """(?i)\b(\d{1,2})(?:[:.](\d{2}))?\s*(am|pm)\b|\b(\d{1,2}):(\d{2})\b"""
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
        isSuspiciousScam: Boolean = false,
        allowGatedExternalChipsOnScam: Boolean = false
    ): List<SmartActionChip> {
        if (category == SmsCategory.PROMOTIONAL) {
            return emptyList()
        }
        if (isSuspiciousScam && !allowGatedExternalChipsOnScam) {
            return emptyList()
        }
        val trimmedBody = body.trim()
        if (trimmedBody.isEmpty()) return emptyList()

        val senderDisplay = PhoneAndSenderNormalizer.formatSenderTitle(rawAddress)
        val chips = ArrayList<SmartActionChip>()

        if (!isSuspiciousScam) {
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
                val routeLocation = extractRouteLocation(trimmedBody)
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
                        eventEndMillis = dateRange.second,
                        eventLocation = routeLocation,
                        reminderMinutes = 60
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
                val routeLocation = extractRouteLocation(trimmedBody)
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.FLIGHT_TRAVEL,
                        label = "Add Flight to Calendar",
                        calendarTitle = "Flight $flightCode",
                        calendarDescription = "${pnr?.let { "PNR: $it • " }.orEmpty()}$trimmedBody",
                        eventStartMillis = dateRange.first,
                        eventEndMillis = dateRange.second,
                        eventLocation = routeLocation,
                        reminderMinutes = 120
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
                                eventEndMillis = dateRange.second,
                                reminderMinutes = 30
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
                        eventEndMillis = dateRange.second,
                        reminderMinutes = 60
                    )
                )
            }

            val isBankReceipt = bankTransactionAlertRegex.containsMatchIn(trimmedBody)
            val liteRtPrediction = attachedIntentClassifier?.classify(rawAddress, trimmedBody)
            val liteRtSaysFinancial = liteRtPrediction != null &&
                (liteRtPrediction.intent == SmsSemanticIntent.BANK_TRANSACTION_ALERT ||
                    liteRtPrediction.intent == SmsSemanticIntent.FUTURE_PRE_DEBIT_NOTICE) &&
                liteRtPrediction.confidence >= LITERT_VETO_CONFIDENCE

            // 5. Movie / Concert / Event Ticket
            if (movieEventContextRegex.containsMatchIn(trimmedBody) &&
                !hasIrctcContext &&
                !hasFlightContext &&
                hasExplicitDate(trimmedBody) &&
                (!liteRtSaysFinancial || trimmedBody.contains("ticket", ignoreCase = true))
            ) {
                val venue = extractVenue(trimmedBody)
                val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 19, durationMinutes = 150)
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.MOVIE_EVENT,
                        label = "Add Show to Calendar",
                        calendarTitle = venue?.let { "Show at $it" } ?: "Event / Show Ticket",
                        calendarDescription = trimmedBody,
                        eventStartMillis = dateRange.first,
                        eventEndMillis = dateRange.second,
                        eventLocation = venue,
                        reminderMinutes = 60
                    )
                )
            }

            // 6. Doctor / Clinic / Salon Appointment (LiteRT + deterministic bank-receipt guard)
            val doctorMatch = doctorNameRegex.find(trimmedBody)
            val hasAppointmentSignal = appointmentContextRegex.containsMatchIn(trimmedBody) || doctorMatch != null
            val hasExplicitBooking = explicitAppointmentBookingRegex.containsMatchIn(trimmedBody)
            val vetoAppointmentAsFinancial = (isBankReceipt || liteRtSaysFinancial) && !hasExplicitBooking
            if (hasAppointmentSignal && !vetoAppointmentAsFinancial && hasExplicitDate(trimmedBody)) {
                val venue = extractVenue(trimmedBody)
                val doctor = doctorMatch?.groupValues?.get(1)?.let { "Dr. $it" }
                val location = venue ?: doctor
                val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 10, durationMinutes = 60)
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.APPOINTMENT,
                        label = "Add Appointment to Calendar",
                        calendarTitle = doctor?.let { "Appointment with $it" }
                            ?: venue?.let { "Appointment at $it" }
                            ?: "Appointment ($senderDisplay)",
                        calendarDescription = trimmedBody,
                        eventStartMillis = dateRange.first,
                        eventEndMillis = dateRange.second,
                        eventLocation = location,
                        reminderMinutes = 30
                    )
                )
            }

            // 7. Hotel / Stay Booking (LiteRT + deterministic bank-receipt guard)
            val hasExplicitHotelBooking = explicitHotelBookingRegex.containsMatchIn(trimmedBody)
            val vetoHotelAsFinancial = (isBankReceipt || liteRtSaysFinancial) && !hasExplicitHotelBooking
            if (hotelContextRegex.containsMatchIn(trimmedBody) &&
                !hasFlightContext &&
                !vetoHotelAsFinancial &&
                hasExplicitDate(trimmedBody)
            ) {
                val venue = extractVenue(trimmedBody)
                val dateRange = resolveEventWindow(trimmedBody, messageTimestampMillis, defaultHour = 14, durationMinutes = 120)
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.HOTEL_BOOKING,
                        label = "Add Hotel Stay to Calendar",
                        calendarTitle = venue?.let { "Hotel Stay: $it" } ?: "Hotel Booking ($senderDisplay)",
                        calendarDescription = trimmedBody,
                        eventStartMillis = dateRange.first,
                        eventEndMillis = dateRange.second,
                        eventLocation = venue,
                        reminderMinutes = 120
                    )
                )
            }
        }

        // 8. Google Meet / Zoom / Teams Join Link (Scam-gated when isSuspiciousScam)
        extractMeetingChip(trimmedBody, isSuspiciousScam)?.let { chips.add(it) }

        // 9. UPI Payment Link / Indian UPI VPA (Scam-gated when isSuspiciousScam)
        extractUpiChip(trimmedBody, isSuspiciousScam)?.let { chips.add(it) }

        // 10. Google Maps URL / Coordinates / Contextual PIN (Scam-gated when isSuspiciousScam)
        extractMapsChip(trimmedBody, isSuspiciousScam)?.let { chips.add(it) }

        // 11. In-Body Phone / Helpline Number (only on non-scam messages)
        if (!isSuspiciousScam) {
            extractDialChips(trimmedBody).forEach { chips.add(it) }
        }

        // 12. Alarm before a departure / show, timer for "arriving in N mins" (Clock app; only on non-scam messages)
        if (!isSuspiciousScam) {
            chips.firstOrNull {
                (it.kind == SmartEntityKind.FLIGHT_TRAVEL || it.kind == SmartEntityKind.TRAIN_IRCTC ||
                    it.kind == SmartEntityKind.MOVIE_EVENT) &&
                    (it.eventStartMillis ?: 0L) - ALARM_LEAD_MILLIS > System.currentTimeMillis()
            }?.let { travel ->
                chips.add(
                    SmartActionChip(
                        kind = SmartEntityKind.SET_ALARM,
                        label = "Set alarm 1 h before",
                        alarmAtMillis = travel.eventStartMillis!! - ALARM_LEAD_MILLIS,
                        calendarTitle = travel.calendarTitle ?: travel.label
                    )
                )
            }
            if (category != SmsCategory.OTP) {
                countdownTimerRegex.find(trimmedBody)?.groupValues?.get(1)?.toIntOrNull()
                    ?.takeIf { it in 1..180 }
                    ?.let { minutes ->
                        chips.add(
                            SmartActionChip(
                                kind = SmartEntityKind.SET_TIMER,
                                label = "Set $minutes-min timer",
                                reminderMinutes = minutes,
                                calendarTitle = senderDisplay
                            )
                        )
                    }
            }
        }

        // 13. More copy buttons: UPI ID, UTR / reference / order / ticket / tracking numbers (only on non-scam messages)
        if (!isSuspiciousScam && category != SmsCategory.OTP) {
            val alreadyCopyable = chips.mapNotNull { it.copyValue }.toMutableSet()
            extractCopyChips(trimmedBody).forEach { chip ->
                if (chip.copyValue != null && alreadyCopyable.add(chip.copyValue)) chips.add(chip)
            }
        }

        return chips
    }

    private const val ALARM_LEAD_MILLIS = 60L * 60L * 1000L

    // "arriving in 25 mins", "will reach in 10 minutes", "be there within 15 min" (not OTP validity: OTPs are skipped
    // and "valid for N min" is not matched).
    private val countdownTimerRegex = Regex(
        """(?i)\b(?:arriv(?:e|es|ing)|reach(?:es|ing)?|deliver(?:ed|y)?|ready|there|pick\s*up|leaving|start(?:s|ing)?)\b[^.!?]{0,30}?\b(?:in|within)\s+(\d{1,3})\s*(?:mins?|minutes?)\b"""
    )

    private val referenceNumberRegex = Regex(
        """(?i)\b(upi\s*ref(?:erence)?(?:\s*no\.?)?|utr(?:\s*no\.?)?|ref(?:erence)?\s*(?:no\.?|number|id)|txn\s*(?:id|no\.?)|transaction\s*(?:id|no\.?)|order\s*(?:id|no\.?|number)|booking\s*(?:id|no\.?|ref)|complaint\s*(?:no\.?|number|id)|ticket\s*(?:no\.?|number|id)|request\s*(?:no\.?|id)|sr\s*no\.?|tracking\s*(?:id|no\.?|number)|consignment\s*(?:no\.?|number))\s*(?:is)?\s*[:#.-]?\s*([A-Z0-9][A-Z0-9-]{5,24})\b"""
    )

    /** "Copy UPI ID" and "Copy ref / order / ticket …" chips (at most one of each). */
    fun extractCopyChips(text: String): List<SmartActionChip> {
        val result = ArrayList<SmartActionChip>(2)
        for (match in upiVpaRegex.findAll(text)) {
            val vpa = match.groupValues[1]
            if (match.groupValues[2].lowercase(Locale.ROOT) !in knownUpiHandles) continue
            val afterIdx = match.range.last + 1
            if (afterIdx + 1 < text.length && text[afterIdx] == '.' && text[afterIdx + 1].isLetterOrDigit()) continue
            result.add(SmartActionChip(kind = SmartEntityKind.COPY_TEXT, label = "Copy UPI ID", copyValue = vpa))
            break
        }
        for (match in referenceNumberRegex.findAll(text)) {
            val value = match.groupValues[2].trimEnd('-')
            if (value.count { it.isDigit() } < 4) continue
            val what = match.groupValues[1].lowercase(Locale.ROOT)
            val label = when {
                what.startsWith("utr") || what.startsWith("upi") -> "Copy UTR"
                what.startsWith("order") -> "Copy order ID"
                what.startsWith("ticket") || what.startsWith("complaint") || what.startsWith("request") ||
                    what.startsWith("sr") -> "Copy ticket no."
                what.startsWith("tracking") || what.startsWith("consignment") -> "Copy tracking no."
                what.startsWith("booking") -> "Copy booking ID"
                else -> "Copy ref no."
            }
            result.add(SmartActionChip(kind = SmartEntityKind.COPY_TEXT, label = label, copyValue = value))
            break
        }
        return result
    }

    private fun extractMeetingChip(text: String, isSuspiciousScam: Boolean): SmartActionChip? {
        val meetMatch = googleMeetRegex.find(text)?.value
        if (meetMatch != null) {
            val clean = stripTrailingUrlPunctuation(meetMatch)
            val url = if (clean.startsWith("http", ignoreCase = true)) clean else "https://$clean"
            return SmartActionChip(
                kind = SmartEntityKind.MEET_JOIN,
                label = "Join Meet",
                actionUri = url,
                requiresScamConfirmation = isSuspiciousScam
            )
        }
        val zoomMatch = zoomUrlRegex.find(text)?.value
        if (zoomMatch != null) {
            return SmartActionChip(
                kind = SmartEntityKind.MEET_JOIN,
                label = "Join Zoom",
                actionUri = stripTrailingUrlPunctuation(zoomMatch),
                requiresScamConfirmation = isSuspiciousScam
            )
        }
        val teamsMatch = teamsUrlRegex.find(text)?.value
        if (teamsMatch != null) {
            return SmartActionChip(
                kind = SmartEntityKind.MEET_JOIN,
                label = "Join Teams",
                actionUri = stripTrailingUrlPunctuation(teamsMatch),
                requiresScamConfirmation = isSuspiciousScam
            )
        }
        return null
    }

    private fun extractUpiChip(text: String, isSuspiciousScam: Boolean): SmartActionChip? {
        val rawAmount = amountRegex.find(text)?.groupValues?.get(1)
        val cleanAmount = rawAmount?.replace(",", "")?.takeIf { it.isNotBlank() }
        val amountLabel = rawAmount?.let { "Rs. $it" }

        val uriMatch = upiUriRegex.find(text)?.value
        if (uriMatch != null) {
            val cleanUri = stripTrailingUrlPunctuation(uriMatch)
            val parsed = runCatching { Uri.parse(cleanUri) }.getOrNull()
            val pa = parsed?.getQueryParameter("pa")?.trim()
            if (!pa.isNullOrBlank() && '@' in pa) {
                val amParam = parsed.getQueryParameter("am")?.trim()?.takeIf { it.isNotEmpty() } ?: cleanAmount
                val label = if (amParam != null) "Pay Rs. $amParam via UPI" else "Pay $pa"
                return SmartActionChip(
                    kind = SmartEntityKind.UPI_PAY,
                    label = label,
                    actionUri = cleanUri,
                    requiresScamConfirmation = isSuspiciousScam
                )
            }
        }

        for (match in upiVpaRegex.findAll(text)) {
            val vpa = match.groupValues[1]
            val handle = match.groupValues[2].lowercase(Locale.ROOT)
            if (handle !in knownUpiHandles) continue
            val afterIdx = match.range.last + 1
            // "name@sbi.co.in" is an e-mail domain, but "Pay to bescom@sbi." just ends a sentence.
            if (afterIdx + 1 < text.length && text[afterIdx] == '.' && text[afterIdx + 1].isLetterOrDigit()) {
                continue
            }
            val upiUri = buildString {
                append("upi://pay?pa=")
                append(Uri.encode(vpa, "@"))
                if (cleanAmount != null) {
                    append("&am=")
                    append(cleanAmount)
                }
                append("&cu=INR")
            }
            val label = if (amountLabel != null) "Pay $amountLabel via UPI" else "Pay $vpa"
            return SmartActionChip(
                kind = SmartEntityKind.UPI_PAY,
                label = label,
                actionUri = upiUri,
                requiresScamConfirmation = isSuspiciousScam
            )
        }
        return null
    }

    private fun extractMapsChip(
        text: String,
        isSuspiciousScam: Boolean,
        otpCode: String? = null
    ): SmartActionChip? {
        val urlMatch = mapsUrlRegex.find(text)?.value
        if (urlMatch != null) {
            return SmartActionChip(
                kind = SmartEntityKind.OPEN_MAPS,
                label = "Open in Maps",
                actionUri = stripTrailingUrlPunctuation(urlMatch),
                requiresScamConfirmation = isSuspiciousScam
            )
        }

        for (coordMatch in latLngRegex.findAll(text)) {
            val lat = coordMatch.groupValues[1].toDoubleOrNull() ?: continue
            val lng = coordMatch.groupValues[2].toDoubleOrNull() ?: continue
            if (lat in -90.0..90.0 && lng in -180.0..180.0) {
                return SmartActionChip(
                    kind = SmartEntityKind.OPEN_MAPS,
                    label = "Open in Maps",
                    actionUri = "geo:$lat,$lng?q=$lat,$lng",
                    requiresScamConfirmation = isSuspiciousScam
                )
            }
        }

        if (locationContextRegex.containsMatchIn(text)) {
            for (pinMatch in pinCodeRegex.findAll(text)) {
                val pin = pinMatch.groupValues[1]
                if (!otpCode.isNullOrBlank() && pin == otpCode) continue
                val prefix = text.substring((pinMatch.range.first - 24).coerceAtLeast(0), pinMatch.range.first)
                if (otpOrCodePrefixRegex.containsMatchIn(prefix)) continue
                val suffix = text.substring(pinMatch.range.last + 1, (pinMatch.range.last + 36).coerceAtMost(text.length))
                if (otpOrCodeSuffixRegex.containsMatchIn(suffix)) continue
                val venue = extractVenue(text)
                val query = if (venue != null) "$venue $pin" else pin
                return SmartActionChip(
                    kind = SmartEntityKind.OPEN_MAPS,
                    label = "Maps: $pin",
                    actionUri = "geo:0,0?q=${Uri.encode(query)}",
                    requiresScamConfirmation = isSuspiciousScam
                )
            }
        }
        return null
    }

    private fun extractDialChips(text: String): List<SmartActionChip> {
        val seenDigits = LinkedHashSet<String>()
        val results = ArrayList<SmartActionChip>()
        for (match in phoneCandidateRegex.findAll(text)) {
            val rawCandidate = match.groupValues[1].trim()
            val prefixStart = (match.range.first - 32).coerceAtLeast(0)
            val prefix = text.substring(prefixStart, match.range.first)
            if (nonPhonePrefixRegex.containsMatchIn(prefix) &&
                !explicitCallPrefixRegex.containsMatchIn(prefix)
            ) {
                continue
            }
            val cleaned = buildString {
                if (rawCandidate.startsWith('+')) append('+')
                for (ch in rawCandidate) {
                    if (ch.isDigit()) append(ch)
                }
            }
            val digitsOnly = cleaned.filter { it.isDigit() }
            if (digitsOnly.length < 7 || digitsOnly.length > 15) continue
            if (!seenDigits.add(digitsOnly)) continue
            results.add(
                SmartActionChip(
                    kind = SmartEntityKind.DIAL_NUMBER,
                    label = "Call $rawCandidate",
                    actionUri = cleaned
                )
            )
            if (results.size >= 2) break
        }
        return results
    }

    private fun extractRouteLocation(text: String): String? {
        val m = routeFromToRegex.find(text) ?: return null
        val from = m.groupValues[1].trim()
        val to = m.groupValues[2].trim()
        if (from.isEmpty() || to.isEmpty()) return null
        return "$from to $to"
    }

    private fun extractVenue(text: String): String? {
        val atMatch = atLocationRegex.find(text)?.groupValues?.get(1)?.trim()
            ?.trimEnd('.', ',', ';', ':')
            ?.takeIf { it.isNotBlank() }
        if (atMatch != null) return atMatch
        return keywordVenueRegex.find(text)?.groupValues?.get(1)?.trim()
            ?.trimEnd('.', ',', ';', ':')
            ?.takeIf { it.isNotBlank() }
    }

    private fun stripTrailingUrlPunctuation(url: String): String {
        return url.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
    }

    fun hasExplicitTime(text: String): Boolean = timeRegex.containsMatchIn(text)

    private fun hasExplicitDate(text: String): Boolean {
        return dateMonthNameRegex.containsMatchIn(text) || dateNumericRegex.containsMatchIn(text)
    }

    private fun resolveEventWindow(
        text: String,
        referenceMillis: Long,
        defaultHour: Int,
        durationMinutes: Int = 60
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
            val numMatch = dateNumericWithYearRegex.findAll(text).firstOrNull { m ->
                m.groupValues[1].toIntOrNull() in 1..31 && m.groupValues[2].toIntOrNull() in 1..12
            } ?: dateNumericRegex.find(text)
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
            // Groups 1-3: "6.30 PM" / "7 PM" / "10:30 am"; groups 4-5: 24-hour "18:30".
            val has12h = tMatch.groupValues[3].isNotEmpty()
            var hour = (if (has12h) tMatch.groupValues[1] else tMatch.groupValues[4]).toIntOrNull() ?: defaultHour
            val minute = (if (has12h) tMatch.groupValues[2] else tMatch.groupValues[5]).toIntOrNull() ?: 0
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
        val endMillis = startMillis + durationMinutes.coerceAtLeast(15) * 60L * 1000L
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

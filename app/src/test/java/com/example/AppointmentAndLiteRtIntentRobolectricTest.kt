package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.SmsCategory
import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.classifier.SmsSemanticIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppointmentAndLiteRtIntentRobolectricTest {

    private lateinit var context: Context
    private lateinit var classifier: LiteRtSmsIntentClassifier

    private val dec10At0748Am: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.DECEMBER, 10, 7, 48, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        classifier = LiteRtSmsIntentClassifier(context)
        SmartEntityExtractor.attachIntentClassifier(classifier)
    }

    @Test
    fun test1_bundledLiteRtModelAsset_existsWithValidTfl3HeaderAndCompactSize() {
        val bytes = context.assets.open("models/sms_intent_classifier.tflite").use { it.readBytes() }
        assertTrue("Expected a compact TFLite model", bytes.size in 10_000..400_000)
        val magic = String(bytes, 4, 4, Charsets.US_ASCII)
        assertEquals("Expected TFL3 FlatBuffer identifier", "TFL3", magic)
    }

    @Test
    fun test2_axisBankAchDrDebitSms_isNotAnAppointmentAndNotUpcoming() {
        val axisBody = """
            Debit INR 5000.00
            Axis Bank A/c XX6174
            10-12-26 07:14:58
            ACH-DR-TP ACH INDIANCLEARI
            WhatsApp BAL to 917036165000
            Not You? SMS BLOCKALL CustID to 919951860002
        """.trimIndent()

        // LiteRT neural classifier identifies this as a BANK_TRANSACTION_ALERT
        val pred = classifier.classify("VM-AXISBK-S", axisBody)
        assertEquals(SmsSemanticIntent.BANK_TRANSACTION_ALERT, pred.intent)
        assertTrue("Expected confident bank alert prediction, got ${pred.confidence}", pred.confidence >= 0.85f)

        // SmartEntityExtractor must NOT produce any Appointment / Calendar chip
        val chips = SmartEntityExtractor.extract(
            rawAddress = "VM-AXISBK-S",
            body = axisBody,
            category = SmsCategory.SERVICE,
            messageTimestampMillis = dec10At0748Am
        )
        assertTrue(
            "Bank ACH-DR debit must NEVER emit APPOINTMENT chip, got: $chips",
            chips.none { it.kind == SmartEntityKind.APPOINTMENT }
        )

    }

    @Test
    fun test3_bankSpendReceiptsAtHospitalSalonHotelPathLab_neverTriggerFalseCalendarBookings() {
        val bankReceipts = listOf(
            "VM-HDFCBK-T" to "Rs. 1,500.00 debited from HDFC Bank A/c XX1234 at APOLLO HOSPITAL on 10-12-26 09:15:00. Avl Bal Rs. 50,000.00.",
            "VM-ICICIB-T" to "Spent Rs. 3,200.00 on ICICI Bank Card XX9911 at TAJ HOTEL on 10-12-26. Avl Limit Rs. 1,20,000.",
            "VM-SBIINB-T" to "INR 850 debited from SBI A/c X4321 at LAKME SALON on 10-12-26 10:20:00. UPI Ref 512345678901. Avl Bal Rs. 22,100.",
            "VM-ICICIB-T" to "ICICI Bank Acct XX2001 debited for Rs 1800.00 on 10-12-26; UPI/DR/9988776655 DR LAL PATHLABS. Avl Bal Rs 88000."
        )

        bankReceipts.forEachIndexed { idx, (sender, body) ->
            val pred = classifier.classify(sender, body)
            assertEquals("Receipt #$idx should classify as BANK_TRANSACTION_ALERT", SmsSemanticIntent.BANK_TRANSACTION_ALERT, pred.intent)

            val chips = SmartEntityExtractor.extract(
                rawAddress = sender,
                body = body,
                category = SmsCategory.TRANSACTIONAL,
                messageTimestampMillis = dec10At0748Am
            )
            assertTrue(
                "Receipt #$idx must not emit APPOINTMENT or HOTEL_BOOKING chip: $chips",
                chips.none { it.kind == SmartEntityKind.APPOINTMENT || it.kind == SmartEntityKind.HOTEL_BOOKING }
            )
        }
    }

    @Test
    fun test4_liteRtClassifiesFutureSipPreDebitAndGenuineBookingsAccurately() {
        val sipPred = classifier.classify(
            "VM-HDFCMF-S",
            "SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on 10-12-2026. Pls ensure sufficient fund in Ac X2001."
        )
        assertEquals(SmsSemanticIntent.FUTURE_PRE_DEBIT_NOTICE, sipPred.intent)

        val apptPred = classifier.classify(
            "AD-APOLLO-S",
            "Apollo Clinic: Your doctor appointment with Dr. Mehta is scheduled on 10-12-2026 at 04:00 PM."
        )
        assertEquals(SmsSemanticIntent.APPOINTMENT_BOOKING, apptPred.intent)

        val flightPred = classifier.classify(
            "AD-INDIGO-S",
            "IndiGo Flight 6E 2145 from BLR to DEL on 15-12-2026 at 07:15 AM confirmed. PNR: AB12CD."
        )
        assertEquals(SmsSemanticIntent.TRAVEL_OR_STAY_BOOKING, flightPred.intent)

        val moviePred = classifier.classify(
            "AD-BMSHOW-S",
            "BookMyShow: Movie ticket confirmed for Dune at PVR Orion Mall on 15-12-2026 at 7:00 PM."
        )
        assertEquals(SmsSemanticIntent.EVENT_OR_MOVIE_TICKET, moviePred.intent)
    }
}

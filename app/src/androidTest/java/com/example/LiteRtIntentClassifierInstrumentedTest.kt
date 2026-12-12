package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.SmsSemanticIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * On-device Android instrumentation test verifying that `assets/models/sms_intent_classifier.tflite`
 * loads and executes natively inside `com.google.ai.edge.litert` (`org.tensorflow.lite.Interpreter`)
 * with zero FlatBuffer schema errors and accurate semantic predictions.
 */
@RunWith(AndroidJUnit4::class)
class LiteRtIntentClassifierInstrumentedTest {

    @Test
    fun nativeLiteRtInterpreter_loadsBundledTfl3ModelAndClassifiesBankDebitVsAppointment() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val classifier = LiteRtSmsIntentClassifier(context)

        assertTrue(
            "Expected native LiteRT Interpreter to load assets/models/sms_intent_classifier.tflite",
            classifier.isLiteRtNativeActive()
        )

        val axisDebit = classifier.classify(
            "VM-AXISBK-S",
            "Debit INR 5000.00 Axis Bank A/c XX6174 10-12-26 07:14:58 ACH-DR-TP ACH INDIANCLEARI WhatsApp BAL to 917036165000 Not You? SMS BLOCKALL CustID to 919951860002"
        )
        assertEquals(LiteRtSmsIntentClassifier.ENGINE_LITERT_NATIVE, axisDebit.engineUsed)
        assertEquals(SmsSemanticIntent.BANK_TRANSACTION_ALERT, axisDebit.intent)
        assertTrue(axisDebit.confidence >= 0.85f)

        val doctorAppt = classifier.classify(
            "AD-APOLLO-S",
            "Apollo Clinic: Your doctor appointment with Dr. Mehta is scheduled on 24 Jun 2025 at 10:30 AM."
        )
        assertEquals(LiteRtSmsIntentClassifier.ENGINE_LITERT_NATIVE, doctorAppt.engineUsed)
        assertEquals(SmsSemanticIntent.APPOINTMENT_BOOKING, doctorAppt.intent)
        assertTrue(doctorAppt.confidence >= 0.85f)

        val futureSip = classifier.classify(
            "VM-HDFCMF-S",
            "SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on 10-12-2026. Pls ensure sufficient fund in Ac X2001."
        )
        assertEquals(LiteRtSmsIntentClassifier.ENGINE_LITERT_NATIVE, futureSip.engineUsed)
        assertEquals(SmsSemanticIntent.FUTURE_PRE_DEBIT_NOTICE, futureSip.intent)
        assertTrue(futureSip.confidence >= 0.85f)
    }

    /**
     * The phone runs the model in LiteRT; JVM tests run the Kotlin copy of the same weights (and the parity fixture
     * ties that copy to the training script). Here both run on the device and must agree.
     */
    @Test
    fun liteRtAndTheKotlinCopyOfTheModelAgreeOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val classifier = LiteRtSmsIntentClassifier(context)
        assertTrue(classifier.isLiteRtNativeActive())
        val messages = listOf(
            "VM-QNTAMC-S" to "Dear Investor, Your SIP installment in Folio-XXXXXXX9784 under quant Multi Asset Allocation " +
                "Fund - Regular Plan for Rs. 4999.75 is processed @NAV of Rs. 159.7725 and 31.293 units are allotted. " +
                "Rgds,quant Mutual Fund.",
            "VM-AIRTEL-S" to "Your Airtel bill of Rs 1,178.82 for 98XXXXXX21 is generated. Last date to pay 21-Dec.",
            "AD-HDFCBK-S" to "Pre-Debit Intimation: Rs.1,499.00 will be debited from HDFC Bank A/c XX2231 on 15-Dec-25.",
            "VM-HDFCBK-S" to "Money Received! INR 25,000.00 in HDFC Bank A/c XX2231 on 01-12-25 from VIKRAM via IMPS.",
            "VM-NPCIUP-S" to "You have created a UPI AutoPay for Spotify for up to Rs 179 monthly using SBI A/c XX0457.",
            "VM-HDFCBK-P" to "Need funds? Get a Personal Loan up to Rs 40 Lakh. Instant disbursal. Apply: hdfc.bank.in/pl",
            "VM-HDFCBK-T" to "OTP is 448901 for txn of INR 2,599.00 at FLIPKART. Do not share OTP for security reasons.",
            "+919845012345" to "\u20B9500 debited \u2014 caf\u00E9 \uD83D\uDE00 A/c XX12\tON 01-02-25",
            "" to ""
        )
        for ((address, body) in messages) {
            val native = classifier.classify(address, body)
            val kotlin = classifier.classifyWithKotlinFallback(address, body)
            assertNotNull(kotlin)
            assertEquals(LiteRtSmsIntentClassifier.ENGINE_LITERT_NATIVE, native.engineUsed)
            assertEquals(body, kotlin!!.intent, native.intent)
            SmsSemanticIntent.entries.forEach { intent ->
                val difference = abs(native.probabilities.getValue(intent) - kotlin.probabilities.getValue(intent))
                assertTrue("$intent for \"$body\" differs by $difference", difference < 1e-4f)
            }
        }
        assertEquals(SmsSemanticIntent.INVESTMENT_CONFIRMATION, classifier.classify(messages[0].first, messages[0].second).intent)
    }
}

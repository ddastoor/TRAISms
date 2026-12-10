package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.SmsSemanticIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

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
}

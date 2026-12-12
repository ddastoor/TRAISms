package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.domain.classifier.LiteRtSmsIntentClassifier
import com.example.domain.classifier.SmsSemanticIntent
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The model is trained in Python (scripts/train_sms_intent_litert.py) and run in Kotlin, so the Kotlin feature code
 * must produce exactly the training script's features, and the Kotlin network its probabilities. The script writes
 * sms_intent_parity_fixture.json with both for held-out, training and awkward (non-ASCII, empty) messages.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiteRtSmsIntentParityRobolectricTest {

    private lateinit var context: Context
    private lateinit var classifier: LiteRtSmsIntentClassifier
    private lateinit var vocab: Map<String, Int>
    private lateinit var fixture: JSONObject

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        classifier = LiteRtSmsIntentClassifier(context)
        vocab = context.assets.open("models/sms_intent_vocab.txt").bufferedReader().readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .withIndex()
            .associate { it.value to it.index }
        val raw = requireNotNull(javaClass.classLoader?.getResource("sms_intent_parity_fixture.json")).readText()
        fixture = JSONObject(raw)
    }

    private data class Case(
        val address: String,
        val body: String,
        val expected: SmsSemanticIntent,
        val split: String,
        val features: IntArray,
        val probs: FloatArray
    )

    private fun cases(): List<Case> {
        val arr = fixture.getJSONArray("cases")
        return (0 until arr.length()).map { i ->
            val c = arr.getJSONObject(i)
            val f = c.getJSONArray("features")
            val p = c.getJSONArray("probs")
            Case(
                address = c.getString("address"),
                body = c.getString("body"),
                expected = SmsSemanticIntent.valueOf(c.getString("expected")),
                split = c.getString("split"),
                features = IntArray(f.length()) { f.getInt(it) },
                probs = FloatArray(p.length()) { p.getDouble(it).toFloat() }
            )
        }
    }

    @Test
    fun labelsAndVocabularyMatchTheModel() {
        val labels = fixture.getJSONArray("labels")
        assertEquals(SmsSemanticIntent.entries.map { it.name }, (0 until labels.length()).map { labels.getString(it) })
        assertEquals(fixture.getInt("num_features"), vocab.size)
        val settled = fixture.getJSONArray("settled_labels")
        assertEquals(
            SmsSemanticIntent.SETTLED.map { it.name }.toSet(),
            (0 until settled.length()).map { settled.getString(it) }.toSet()
        )
        assertEquals(
            fixture.getDouble("bill_overrule_min_settled").toFloat(),
            MoneyAndBillAnalyticsEngine.MODEL_RECEIPT_OVERRULE_CONFIDENCE,
            1e-6f
        )
    }

    @Test
    fun kotlinFeaturesMatchTheTrainingScript() {
        val all = cases()
        assertTrue(all.size > 200)
        for (c in all) {
            val text = LiteRtSmsIntentClassifier.classifyText(c.address, c.body)
            assertArrayEquals("features for: ${c.body}", c.features, LiteRtSmsIntentClassifier.extractFeatureIndices(text, vocab))
        }
    }

    @Test
    fun kotlinProbabilitiesMatchTheTrainingScript() {
        for (c in cases()) {
            val prediction = classifier.classify(c.address, c.body)
            assertEquals(LiteRtSmsIntentClassifier.ENGINE_KOTLIN_FALLBACK, prediction.engineUsed)
            SmsSemanticIntent.entries.forEach { intent ->
                val actual = prediction.probabilities.getValue(intent)
                assertTrue(
                    "${intent.name} for \"${c.body}\": script ${c.probs[intent.ordinal]}, Kotlin $actual",
                    abs(actual - c.probs[intent.ordinal]) < 2e-4f
                )
            }
        }
    }

    @Test
    fun heldOutMessagesAreMostlyRightAndNoRealBillLooksSettled() {
        for (split in listOf("eval", "test")) {
            val held = cases().filter { it.split == split }
            assertTrue(held.size >= 60)
            val correct = held.count { classifier.classify(it.address, it.body).intent == it.expected }
            assertTrue("$split accuracy $correct/${held.size}", correct >= held.size * 0.9)
            held.filter { it.expected in SmsSemanticIntent.BILL }.forEach { bill ->
                val settled = classifier.classify(bill.address, bill.body).probabilityOf(SmsSemanticIntent.SETTLED)
                assertTrue(
                    "a real bill must never look settled ($settled): ${bill.body}",
                    settled < MoneyAndBillAnalyticsEngine.MODEL_RECEIPT_OVERRULE_CONFIDENCE
                )
            }
        }
    }

    @Test
    fun ownersSipConfirmationIsAnInvestmentNotABill() {
        val prediction = classifier.classify(
            "VM-QNTAMC-S",
            "Dear Investor, Your SIP installment in Folio-XXXXXXX9784 under quant Multi Asset Allocation Fund - Regular " +
                "Plan for Rs. 4999.75 is processed @NAV of Rs. 159.7725 and 31.293 units are allotted. Rgds,quant Mutual Fund."
        )
        assertEquals(SmsSemanticIntent.INVESTMENT_CONFIRMATION, prediction.intent)
        assertTrue(prediction.probabilityOf(SmsSemanticIntent.BILL) < 0.1f)
    }

    @Test
    fun repeatedClassificationIsCachedAndIdentical() {
        val body = "Your Airtel bill of Rs 1,178.82 for 98XXXXXX21 is generated. Last date to pay 21-Dec."
        val first = classifier.classify("VM-AIRTEL-S", body)
        val second = classifier.classify("VM-AIRTEL-S", body)
        assertEquals(first, second)
        assertEquals(SmsSemanticIntent.BILL_DUE_REMINDER, first.intent)
    }
}

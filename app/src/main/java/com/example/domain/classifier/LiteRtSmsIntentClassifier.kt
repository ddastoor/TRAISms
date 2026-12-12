package com.example.domain.classifier

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.EnumMap
import java.util.Locale
import kotlin.math.exp

/**
 * What an SMS is about, as the bundled LiteRT classifier sees it. The order is the model's output order
 * (`INTENT_LABELS` in scripts/sms_intent_training_data.py; test_sms_intent_classifier_spec.py checks they match).
 */
enum class SmsSemanticIntent {
    /** Payment done: money left the account or a payment completed (bank, card and UPI debits, biller receipts). */
    BANK_TRANSACTION_ALERT,

    /** Money will be taken automatically on a date: autopay, NACH, SIP, EMI or a renewal. */
    FUTURE_PRE_DEBIT_NOTICE,
    APPOINTMENT_BOOKING,
    TRAVEL_OR_STAY_BOOKING,
    EVENT_OR_MOVIE_TICKET,

    /** OTPs, deliveries, balance or account information, failed payments, service notices, chats. */
    GENERAL_OR_OTHER,

    /** A bill, statement, premium or dues still to be paid, including overdue notices. */
    BILL_DUE_REMINDER,

    /** Money came in: credits, refunds, cashback, salary, interest. */
    MONEY_RECEIVED,

    /** An investment went through: SIP or lumpsum processed, units allotted, FD booked, shares or gold bought. */
    INVESTMENT_CONFIRMATION,

    /** An autopay, mandate or SIP registration was created, changed, paused or cancelled. No money moved. */
    MANDATE_SETUP,

    /** Marketing: loans, cards, sales, NFOs, plan upgrades, even when it mentions EMIs or bills. */
    PROMOTIONAL_OFFER;

    companion object {
        /** About the person's money (used to keep bank SMS from becoming appointment, hotel or event chips). */
        val FINANCIAL: Set<SmsSemanticIntent> = setOf(
            BANK_TRANSACTION_ALERT, FUTURE_PRE_DEBIT_NOTICE, BILL_DUE_REMINDER, MONEY_RECEIVED,
            INVESTMENT_CONFIRMATION, MANDATE_SETUP
        )

        /** Something still to pay: a bill due, or money that will be debited. */
        val BILL: Set<SmsSemanticIntent> = setOf(FUTURE_PRE_DEBIT_NOTICE, BILL_DUE_REMINDER)

        /** Nothing left to pay: a receipt, money received, an investment, a mandate set-up or an ad. */
        val SETTLED: Set<SmsSemanticIntent> = setOf(
            BANK_TRANSACTION_ALERT,
            MONEY_RECEIVED,
            INVESTMENT_CONFIRMATION,
            MANDATE_SETUP,
            PROMOTIONAL_OFFER
        )
    }
}

data class SemanticIntentPrediction(
    val intent: SmsSemanticIntent,
    val confidence: Float,
    val probabilities: Map<SmsSemanticIntent, Float>,
    val engineUsed: String
) {
    /** The model's total probability for any of [intents]. */
    fun probabilityOf(intents: Set<SmsSemanticIntent>): Float =
        intents.sumOf { (probabilities[it] ?: 0f).toDouble() }.toFloat()
}

/**
 * MySms's offline SMS intent classifier: a 2-layer neural network trained by scripts/train_sms_intent_litert.py.
 *
 * - On a phone, `assets/models/sms_intent_classifier.tflite` runs in LiteRT (`org.tensorflow.lite.Interpreter`).
 * - Where LiteRT's native library can't load (JVM unit tests), the same float32 weights from
 *   `assets/models/sms_intent_weights.bin` run here in Kotlin. sms_intent_parity_fixture.json (written by the
 *   training script) checks the features and probabilities match the script's.
 *
 * Predictions are cached by message text, so re-analysing an unchanged inbox doesn't run the model again.
 */
class LiteRtSmsIntentClassifier(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    private var initialized = false
    private var tfliteInterpreter: Interpreter? = null
    private var tokenToIndex: Map<String, Int> = emptyMap()

    @Volatile
    private var fallbackWeights: FallbackMlpWeights? = null
    private val labelOrder = SmsSemanticIntent.entries

    // Text hash -> probabilities (compact: a FloatArray per message). Access-ordered for LRU eviction.
    private val cache = object : LinkedHashMap<Long, FloatArray>(CACHE_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, FloatArray>?): Boolean =
            size > CACHE_CAPACITY
    }

    /** Weights in a sparse-friendly layout: w1ByFeature[i] holds feature i's weights into every hidden unit. */
    private class FallbackMlpWeights(
        val numFeatures: Int,
        val hiddenDim: Int,
        val w1ByFeature: Array<FloatArray>,
        val b1: FloatArray,
        val w2: Array<FloatArray>,
        val b2: FloatArray
    )

    fun isLiteRtNativeActive(): Boolean {
        ensureInitialized()
        return tfliteInterpreter != null
    }

    fun classify(rawAddress: String, body: String): SemanticIntentPrediction {
        ensureInitialized()
        val key = textKey(rawAddress, body)
        synchronized(cache) { cache[key] }?.let { return buildPrediction(it, engineName()) }
        val probs = runModel(classifyText(rawAddress, body)) ?: return buildPrediction(uninitializedProbs(), ENGINE_UNINITIALIZED)
        synchronized(cache) { cache[key] = probs }
        return buildPrediction(probs, engineName())
    }

    /** The Kotlin copy of the network, whatever engine [classify] uses (for tests comparing the two on a device). */
    internal fun classifyWithKotlinFallback(rawAddress: String, body: String): SemanticIntentPrediction? {
        ensureInitialized()
        val weights = loadFallbackWeightsIfNeeded() ?: return null
        val active = extractFeatureIndices(classifyText(rawAddress, body), tokenToIndex)
        return buildPrediction(runKotlinFallbackInference(weights, active), ENGINE_KOTLIN_FALLBACK)
    }

    private fun engineName(): String = if (tfliteInterpreter != null) ENGINE_LITERT_NATIVE else ENGINE_KOTLIN_FALLBACK

    private fun uninitializedProbs(): FloatArray = FloatArray(labelOrder.size).also {
        it[SmsSemanticIntent.GENERAL_OR_OTHER.ordinal] = 1f
    }

    private fun runModel(text: String): FloatArray? {
        if (tokenToIndex.isEmpty()) return null
        val active = extractFeatureIndices(text, tokenToIndex)
        tfliteInterpreter?.let { interpreter ->
            val dense = FloatArray(tokenToIndex.size)
            for (i in active) dense[i] = 1f
            runLiteRtInference(interpreter, dense)?.let { return it }
        }
        val weights = loadFallbackWeightsIfNeeded() ?: return null
        return runKotlinFallbackInference(weights, active)
    }

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            try {
                tokenToIndex = loadVocab()
                if (tokenToIndex.isNotEmpty()) {
                    val modelBytes = appContext.assets.open("$MODELS_DIR/$TFLITE_MODEL_FILENAME").use { it.readBytes() }
                    val directBuffer = ByteBuffer.allocateDirect(modelBytes.size).order(ByteOrder.nativeOrder())
                    directBuffer.put(modelBytes)
                    directBuffer.rewind()
                    tfliteInterpreter = Interpreter(directBuffer, Interpreter.Options().apply { setNumThreads(1) })
                }
            } catch (_: Throwable) {
                tfliteInterpreter = null
            } finally {
                initialized = true
            }
        }
    }

    private fun loadFallbackWeightsIfNeeded(): FallbackMlpWeights? {
        fallbackWeights?.let { return it }
        synchronized(lock) {
            fallbackWeights?.let { return it }
            val loaded = runCatching { readWeights() }.getOrNull()
                ?.takeIf { it.numFeatures == tokenToIndex.size && it.b2.size == labelOrder.size }
            fallbackWeights = loaded
            return loaded
        }
    }

    private fun runLiteRtInference(interpreter: Interpreter, features: FloatArray): FloatArray? {
        return try {
            val outputBatch = Array(1) { FloatArray(labelOrder.size) }
            synchronized(lock) {
                interpreter.run(arrayOf(features), outputBatch)
            }
            outputBatch[0]
        } catch (_: Throwable) {
            null
        }
    }

    private fun runKotlinFallbackInference(weights: FallbackMlpWeights, active: IntArray): FloatArray {
        val hidden = weights.b1.copyOf()
        for (i in active) {
            val row = weights.w1ByFeature[i]
            for (j in 0 until weights.hiddenDim) hidden[j] += row[j]
        }
        for (j in hidden.indices) if (hidden[j] < 0f) hidden[j] = 0f
        val logits = FloatArray(labelOrder.size)
        var maxLogit = Float.NEGATIVE_INFINITY
        for (c in labelOrder.indices) {
            var acc = weights.b2[c]
            val row = weights.w2[c]
            for (j in 0 until weights.hiddenDim) acc += row[j] * hidden[j]
            logits[c] = acc
            if (acc > maxLogit) maxLogit = acc
        }
        var sumExp = 0.0
        val exps = DoubleArray(labelOrder.size)
        for (c in labelOrder.indices) {
            val e = exp((logits[c] - maxLogit).toDouble())
            exps[c] = e
            sumExp += e
        }
        return FloatArray(labelOrder.size) { c -> if (sumExp > 0.0) (exps[c] / sumExp).toFloat() else 0f }
    }

    private fun buildPrediction(probs: FloatArray, engine: String): SemanticIntentPrediction {
        var bestIdx = SmsSemanticIntent.GENERAL_OR_OTHER.ordinal
        var bestProb = -1f
        val probMap = EnumMap<SmsSemanticIntent, Float>(SmsSemanticIntent::class.java)
        for (i in labelOrder.indices) {
            val p = probs.getOrElse(i) { 0f }
            probMap[labelOrder[i]] = p
            if (p > bestProb) {
                bestProb = p
                bestIdx = i
            }
        }
        return SemanticIntentPrediction(
            intent = labelOrder[bestIdx],
            confidence = bestProb.coerceIn(0f, 1f),
            probabilities = probMap,
            engineUsed = engine
        )
    }

    private fun loadVocab(): Map<String, Int> = runCatching<Map<String, Int>> {
        val map = HashMap<String, Int>(2048)
        appContext.assets.open("$MODELS_DIR/$VOCAB_FILENAME").bufferedReader().useLines { lines ->
            var idx = 0
            lines.forEach { raw ->
                val tok = raw.trim()
                if (tok.isNotEmpty()) map[tok] = idx++
            }
        }
        map
    }.getOrDefault(emptyMap())

    /** sms_intent_weights.bin: "MSIW", version, features, hidden, classes, then float32 w1[H][F], b1, w2[C][H], b2. */
    private fun readWeights(): FallbackMlpWeights {
        val bytes = appContext.assets.open("$MODELS_DIR/$WEIGHTS_FILENAME").use { it.readBytes() }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = ByteArray(4).also { buf.get(it) }
        require(String(magic, Charsets.US_ASCII) == WEIGHTS_MAGIC) { "Not an MSIW weights file" }
        require(buf.int == WEIGHTS_VERSION) { "Unsupported weights version" }
        val numFeatures = buf.int
        val hiddenDim = buf.int
        val numClasses = buf.int
        val w1ByFeature = Array(numFeatures) { FloatArray(hiddenDim) }
        for (j in 0 until hiddenDim) {
            for (i in 0 until numFeatures) w1ByFeature[i][j] = buf.float
        }
        val b1 = FloatArray(hiddenDim) { buf.float }
        val w2 = Array(numClasses) { FloatArray(hiddenDim) { buf.float } }
        val b2 = FloatArray(numClasses) { buf.float }
        return FallbackMlpWeights(numFeatures, hiddenDim, w1ByFeature, b1, w2, b2)
    }

    companion object {
        private const val MODELS_DIR = "models"
        private const val TFLITE_MODEL_FILENAME = "sms_intent_classifier.tflite"
        private const val VOCAB_FILENAME = "sms_intent_vocab.txt"
        private const val WEIGHTS_FILENAME = "sms_intent_weights.bin"
        private const val WEIGHTS_MAGIC = "MSIW"
        private const val WEIGHTS_VERSION = 1
        private const val CACHE_CAPACITY = 8192
        const val ENGINE_LITERT_NATIVE = "LITERT_TFL3"
        const val ENGINE_KOTLIN_FALLBACK = "LITERT_KOTLIN_FALLBACK"
        const val ENGINE_UNINITIALIZED = "UNINITIALIZED"

        // Everything below mirrors scripts/train_sms_intent_litert.py exactly; the parity fixture test checks it.
        private val NON_PRINTABLE_ASCII = Regex("""[^\x20-\x7e]""")
        private val WORD_SPLIT_REGEX = Regex("""[^a-z0-9/+-]+""")
        private val SUBTOKEN_SPLIT_REGEX = Regex("""[-/]+""")
        private val RE_BANK_DEBIT_CODE = Regex("""(?i)\b(?:ach|nach|ecs|upi|neft|imps|rtgs)[-/]dr\b|\bdr[-/]tp\b""")
        private val RE_AVL_BAL = Regex("""(?i)\b(?:avl\.?\s*bal|available\s+bal(?:ance)?|whatsapp\s+bal)\b""")
        private val RE_MASKED_ACCOUNT = Regex("""(?i)\b(?:a/c|acct|account)\s*(?:no\.?\s*)?(?:xx+|x+\d|\*+\d|\d{2,4}x+)""")
        private val RE_FUTURE_DEBIT = Regex("""(?i)\b(?:will\s+be\s+(?:auto[- ]?)?(?:debited|deducted|charged)|to\s+be\s+(?:auto[- ]?)?debited|pre[- ]?debit|upcoming\s+(?:sip|emi|autopay|mandate))\b""")
        private val RE_ENSURE_FUNDS = Regex("""(?i)\b(?:ensure\s+sufficient|maintain\s+sufficient|keep\s+sufficient)\b""")
        private val RE_DOCTOR_NAME = Regex("""(?<![-/])\bDr\.?\s+(?!(?:Rs|Inr|Usd|Eur|Gbp|From|To|Bal|Ac|Acct|Account|Upi|Ach|Ecs|Nach|Neft|Imps|Rtgs|Txn|Ref|Card|Amt|Amount|Bank|Tp|Cr|Dr)\b)[A-Z][a-z]{1,18}""")
        private val RE_FLIGHT_CODE = Regex("""\b(?:6E|AI|UK|SG|QP|IX|EK|LH|BA|QR|SQ)[-\s]?\d{2,4}\b""")
        private val RE_TEN_DIGIT_PNR = Regex("""(?i)\bpnr\s*(?:no\.?|number|:|#|-)?\s*\d{10}\b""")
        private val RE_HOTEL_STAY = Regex("""(?i)\b(?:check[- ]?in|check[- ]?out|hotel\s+booking|room\s+booking|stay\s+booking|stay\s+confirmed)\b""")
        private val RE_MOVIE_TICKET = Regex("""(?i)\b(?:movie\s+ticket|bookmyshow|pvr|inox|cinepolis|showtime|audi\s*\d|screen\s*\d|concert\s+ticket)\b""")
        private val RE_COMPLETED_PROCESSING = Regex("""(?i)\b(?:is|has\s+been|have\s+been|was|were)\s+(?:successfully\s+)?processed\b|\bprocessed\s+successfully\b|\bunits?\s+(?:(?:are|is|have\s+been|has\s+been|were|was)\s+)?allot+ed\b|\ballotment\b|@\s*nav\b|\bnav\s+(?:of|rs)\b""")
        private val RE_PAYMENT_ACK = Regex("""(?i)\bthank\s+you\s+for\s+(?:your\s+)?pay|\breceived\s+with\s+thanks\b|\bpayment\s+(?:has\s+been\s+|is\s+|was\s+)?(?:received|successful|completed)\b|\bsuccessfully\s+(?:paid|received|completed)\b|\bpaid\s+successfully\b""")
        private val RE_DUE_DATE = Regex("""(?i)\bdue\s+(?:date|on|by|in)\b|\b(?:pay|payable)\s+(?:by|before)\b|\blast\s+(?:date|day)\s+to\s+pay\b|\boverdue\b|\bfalls\s+due\b""")
        private val RE_FUTURE_CREDIT = Regex("""(?i)\b(?:will|shall)\s+be\s+(?:credited|refunded|reversed|allotted)\b""")
        private val RE_URL = Regex("""(?i)\bhttps?://|\bwww\.|\b[a-z0-9-]+\.(?:com|in|ly|me|co)/""")
        private val RE_CURRENCY_AMOUNT = Regex("""(?i)(?:\brs\.?|\binr|\busd)\s*\d""")
        private val RE_OFFER_TERMS = Regex("""(?i)\bt\s*&\s*c\b|\bapply\s+now\b|\boffer\s+(?:valid|ends)\b|\blimited\s+period\b|\bpre-?approved\b|\beligible\s+for\b|\buse\s+code\b|\bshop\s+now\b|\bhurry\b""")

        private val SIGNALS: List<Pair<String, Regex>> = listOf(
            "sig_bank_debit_code" to RE_BANK_DEBIT_CODE,
            "sig_avl_bal" to RE_AVL_BAL,
            "sig_masked_account" to RE_MASKED_ACCOUNT,
            "sig_future_debit" to RE_FUTURE_DEBIT,
            "sig_ensure_funds" to RE_ENSURE_FUNDS,
            "sig_doctor_name" to RE_DOCTOR_NAME,
            "sig_flight_code" to RE_FLIGHT_CODE,
            "sig_ten_digit_pnr" to RE_TEN_DIGIT_PNR,
            "sig_hotel_stay" to RE_HOTEL_STAY,
            "sig_movie_ticket" to RE_MOVIE_TICKET,
            "sig_completed_processing" to RE_COMPLETED_PROCESSING,
            "sig_payment_ack" to RE_PAYMENT_ACK,
            "sig_due_date" to RE_DUE_DATE,
            "sig_future_credit" to RE_FUTURE_CREDIT,
            "sig_url" to RE_URL,
            "sig_currency_amount" to RE_CURRENCY_AMOUNT,
            "sig_offer_terms" to RE_OFFER_TERMS
        )

        /** The text the model reads: sender header and body. */
        internal fun classifyText(rawAddress: String, body: String): String = "$rawAddress $body"

        /** The rupee sign becomes " rs " and anything outside printable ASCII a space, as in the training script. */
        internal fun normalizeText(text: String): String =
            text.replace("\u20B9", " rs ").replace(NON_PRINTABLE_ASCII, " ")

        /** Indices of the vocabulary features present in [text] (sorted, no repeats). */
        internal fun extractFeatureIndices(text: String, tokenToIndex: Map<String, Int>): IntArray {
            if (tokenToIndex.isEmpty()) return IntArray(0)
            val normalized = normalizeText(text)
            val active = java.util.TreeSet<Int>()
            fun add(key: String) {
                tokenToIndex[key]?.let { active.add(it) }
            }
            val words = WORD_SPLIT_REGEX.split(normalized.lowercase(Locale.ROOT)).filter { it.isNotEmpty() }
            for (w in words) {
                add(w)
                if ('-' in w || '/' in w) {
                    val parts = SUBTOKEN_SPLIT_REGEX.split(w).filter { it.isNotEmpty() }
                    for (p in parts) add(p)
                    for (i in 0 until parts.lastIndex) add("${parts[i]}_${parts[i + 1]}")
                }
            }
            for (i in 0 until words.lastIndex) add("${words[i]}_${words[i + 1]}")
            for (i in 0 until words.size - 2) add("${words[i]}_${words[i + 1]}_${words[i + 2]}")
            for ((name, regex) in SIGNALS) {
                if (regex.containsMatchIn(normalized)) add(name)
            }
            return active.toIntArray()
        }

        /** Dense 0/1 features (kept for callers and tests that want the model's input vector). */
        internal fun extractFeatures(text: String, tokenToIndex: Map<String, Int>): FloatArray {
            val vec = FloatArray(tokenToIndex.size)
            for (i in extractFeatureIndices(text, tokenToIndex)) vec[i] = 1f
            return vec
        }

        /** 64-bit FNV-1a over the sender and body: the cache key. */
        private fun textKey(rawAddress: String, body: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (c in rawAddress) h = (h xor c.code.toLong()) * 0x100000001b3L
            h = (h xor 0x1FL) * 0x100000001b3L
            for (c in body) h = (h xor c.code.toLong()) * 0x100000001b3L
            return h
        }
    }
}

package com.example.domain.classifier

import android.content.Context
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.exp

/**
 * Semantic SMS intent categories predicted by the bundled 28 KB LiteRT neural classifier.
 */
enum class SmsSemanticIntent {
    BANK_TRANSACTION_ALERT,
    FUTURE_PRE_DEBIT_NOTICE,
    APPOINTMENT_BOOKING,
    TRAVEL_OR_STAY_BOOKING,
    EVENT_OR_MOVIE_TICKET,
    GENERAL_OR_OTHER
}

data class SemanticIntentPrediction(
    val intent: SmsSemanticIntent,
    val confidence: Float,
    val probabilities: Map<SmsSemanticIntent, Float>,
    val engineUsed: String
)

/**
 * 100% offline LiteRT (`com.google.ai.edge.litert`) 2-layer neural SMS Semantic Intent Classifier.
 *
 * - On real Android devices, loads `assets/models/sms_intent_classifier.tflite` (TFL3 FlatBuffer, ~28 KB)
 *   directly into `org.tensorflow.lite.Interpreter` for sub-millisecond on-device neural inference.
 * - On host JVM / Robolectric (where Android bionic `libtensorflowlite_jni.so` is unavailable),
 *   executes the bit-for-bit identical 2-layer MLP weights from `assets/models/sms_intent_weights.json`.
 */
class LiteRtSmsIntentClassifier(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    private var initialized = false
    private var tfliteInterpreter: Interpreter? = null
    private var tokenToIndex: Map<String, Int> = emptyMap()
    private var fallbackWeights: FallbackMlpWeights? = null

    private data class FallbackMlpWeights(
        val numFeatures: Int,
        val hiddenDim: Int,
        val w1: Array<FloatArray>,
        val b1: FloatArray,
        val w2: Array<FloatArray>,
        val b2: FloatArray
    )

    private val labelOrder = listOf(
        SmsSemanticIntent.BANK_TRANSACTION_ALERT,
        SmsSemanticIntent.FUTURE_PRE_DEBIT_NOTICE,
        SmsSemanticIntent.APPOINTMENT_BOOKING,
        SmsSemanticIntent.TRAVEL_OR_STAY_BOOKING,
        SmsSemanticIntent.EVENT_OR_MOVIE_TICKET,
        SmsSemanticIntent.GENERAL_OR_OTHER
    )

    fun isLiteRtNativeActive(): Boolean {
        ensureInitialized()
        return tfliteInterpreter != null
    }

    fun classify(rawAddress: String, body: String): SemanticIntentPrediction {
        ensureInitialized()
        val combinedText = "$rawAddress $body"
        val features = extractFeatures(combinedText, tokenToIndex)

        val interpreter = tfliteInterpreter
        if (interpreter != null && features.isNotEmpty()) {
            val probs = runLiteRtInference(interpreter, features)
            if (probs != null) {
                return buildPrediction(probs, ENGINE_LITERT_NATIVE)
            }
        }

        val fallback = fallbackWeights
        if (fallback != null && features.size == fallback.numFeatures) {
            val probs = runKotlinFallbackInference(fallback, features)
            return buildPrediction(probs, ENGINE_KOTLIN_FALLBACK)
        }

        val uniform = FloatArray(labelOrder.size) { 0f }
        uniform[labelOrder.lastIndex] = 1f
        return buildPrediction(uniform, ENGINE_UNINITIALIZED)
    }

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            try {
                tokenToIndex = loadVocab()
                fallbackWeights = loadFallbackWeights()
                if (tokenToIndex.isNotEmpty()) {
                    val modelBytes = appContext.assets.open("$MODELS_DIR/$TFLITE_MODEL_FILENAME").use { it.readBytes() }
                    val directBuffer = ByteBuffer.allocateDirect(modelBytes.size)
                        .order(ByteOrder.nativeOrder())
                    directBuffer.put(modelBytes)
                    directBuffer.rewind()
                    val options = Interpreter.Options().apply {
                        setNumThreads(2)
                    }
                    tfliteInterpreter = Interpreter(directBuffer, options)
                }
            } catch (_: Throwable) {
                tfliteInterpreter = null
            } finally {
                initialized = true
            }
        }
    }

    private fun runLiteRtInference(interpreter: Interpreter, features: FloatArray): FloatArray? {
        return try {
            val inputBatch = arrayOf(features)
            val outputBatch = Array(1) { FloatArray(labelOrder.size) }
            synchronized(lock) {
                interpreter.run(inputBatch, outputBatch)
            }
            outputBatch[0]
        } catch (_: Throwable) {
            null
        }
    }

    private fun runKotlinFallbackInference(weights: FallbackMlpWeights, x: FloatArray): FloatArray {
        val hidden = FloatArray(weights.hiddenDim)
        for (j in 0 until weights.hiddenDim) {
            var acc = weights.b1[j]
            val row = weights.w1[j]
            for (i in 0 until weights.numFeatures) {
                val xi = x[i]
                if (xi != 0f) {
                    acc += row[i] * xi
                }
            }
            hidden[j] = if (acc > 0f) acc else 0f
        }
        val logits = FloatArray(labelOrder.size)
        var maxLogit = Float.NEGATIVE_INFINITY
        for (c in labelOrder.indices) {
            var acc = weights.b2[c]
            val row = weights.w2[c]
            for (j in 0 until weights.hiddenDim) {
                acc += row[j] * hidden[j]
            }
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
        return FloatArray(labelOrder.size) { c ->
            if (sumExp > 0.0) (exps[c] / sumExp).toFloat() else 0f
        }
    }

    private fun buildPrediction(probs: FloatArray, engine: String): SemanticIntentPrediction {
        var bestIdx = labelOrder.lastIndex
        var bestProb = -1f
        val probMap = LinkedHashMap<SmsSemanticIntent, Float>(labelOrder.size)
        for (i in labelOrder.indices) {
            val p = probs.getOrElse(i) { 0f }
            val intent = labelOrder[i]
            probMap[intent] = p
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

    private fun loadVocab(): Map<String, Int> = runCatching {
        val map = LinkedHashMap<String, Int>()
        appContext.assets.open("$MODELS_DIR/$VOCAB_FILENAME").bufferedReader().useLines { lines ->
            var idx = 0
            lines.forEach { raw ->
                val tok = raw.trim()
                if (tok.isNotEmpty()) {
                    map[tok] = idx++
                }
            }
        }
        map
    }.getOrDefault(emptyMap())

    private fun loadFallbackWeights(): FallbackMlpWeights? = runCatching {
        val raw = appContext.assets.open("$MODELS_DIR/$WEIGHTS_JSON_FILENAME").bufferedReader().use { it.readText() }
        val root = JSONObject(raw)
        val numFeatures = root.getInt("num_features")
        val hiddenDim = root.getInt("hidden_dim")
        val w1Json = root.getJSONArray("w1")
        val b1Json = root.getJSONArray("b1")
        val w2Json = root.getJSONArray("w2")
        val b2Json = root.getJSONArray("b2")

        val w1 = Array(hiddenDim) { j ->
            val row = w1Json.getJSONArray(j)
            FloatArray(numFeatures) { i -> row.getDouble(i).toFloat() }
        }
        val b1 = FloatArray(hiddenDim) { j -> b1Json.getDouble(j).toFloat() }
        val w2 = Array(labelOrder.size) { c ->
            val row = w2Json.getJSONArray(c)
            FloatArray(hiddenDim) { j -> row.getDouble(j).toFloat() }
        }
        val b2 = FloatArray(labelOrder.size) { c -> b2Json.getDouble(c).toFloat() }
        FallbackMlpWeights(numFeatures, hiddenDim, w1, b1, w2, b2)
    }.getOrNull()

    companion object {
        private const val MODELS_DIR = "models"
        private const val TFLITE_MODEL_FILENAME = "sms_intent_classifier.tflite"
        private const val VOCAB_FILENAME = "sms_intent_vocab.txt"
        private const val WEIGHTS_JSON_FILENAME = "sms_intent_weights.json"
        const val ENGINE_LITERT_NATIVE = "LITERT_TFL3"
        const val ENGINE_KOTLIN_FALLBACK = "LITERT_KOTLIN_FALLBACK"
        const val ENGINE_UNINITIALIZED = "UNINITIALIZED"

        private val WORD_SPLIT_REGEX = Regex("[^a-z0-9/+-]+")
        private val SUBTOKEN_SPLIT_REGEX = Regex("[-/]+")
        private val RE_BANK_DEBIT_CODE = Regex("""(?i)\b(?:ach|nach|ecs|upi|neft|imps|rtgs)[-/]dr\b|\bdr[-/]tp\b""")
        private val RE_AVL_BAL = Regex("""(?i)\b(?:avl\.?\s*bal|available\s+bal(?:ance)?|whatsapp\s+bal)\b""")
        private val RE_MASKED_ACCOUNT = Regex("""(?i)\b(?:a/c|acct|account)\s*(?:no\.?\s*)?(?:xx+|x+\d|\*+\d|\d{2,4}x+)""")
        private val RE_FUTURE_DEBIT = Regex(
            """(?i)\b(?:will\s+be\s+(?:auto[- ]?)?(?:debited|deducted|charged)|to\s+be\s+(?:auto[- ]?)?debited|pre[- ]?debit|upcoming\s+(?:sip|emi|autopay|mandate))\b"""
        )
        private val RE_ENSURE_FUNDS = Regex("""(?i)\b(?:ensure\s+sufficient|maintain\s+sufficient|keep\s+sufficient)\b""")
        private val RE_DOCTOR_NAME = Regex(
            """(?<![-/])\bDr\.?\s+(?!(?:Rs|Inr|Usd|Eur|Gbp|From|To|Bal|Ac|Acct|Account|Upi|Ach|Ecs|Nach|Neft|Imps|Rtgs|Txn|Ref|Card|Amt|Amount|Bank|Tp|Cr|Dr)\b)[A-Z][a-z]{1,18}"""
        )
        private val RE_FLIGHT_CODE = Regex("""\b(?:6E|AI|UK|SG|QP|IX|EK|LH|BA|QR|SQ)[-\s]?\d{2,4}\b""")
        private val RE_TEN_DIGIT_PNR = Regex("""(?i)\bpnr\s*(?:no\.?|number|:|#|-)?\s*\d{10}\b""")
        private val RE_HOTEL_STAY = Regex("""(?i)\b(?:check[- ]?in|check[- ]?out|hotel\s+booking|room\s+booking|stay\s+booking|stay\s+confirmed)\b""")
        private val RE_MOVIE_TICKET = Regex("""(?i)\b(?:movie\s+ticket|bookmyshow|pvr|inox|cinepolis|showtime|audi\s*\d|screen\s*\d|concert\s+ticket)\b""")

        /**
         * Feature extraction mirrored identically from `scripts/train_sms_intent_litert.py`.
         */
        internal fun extractFeatures(text: String, tokenToIndex: Map<String, Int>): FloatArray {
            if (tokenToIndex.isEmpty()) return FloatArray(0)
            val vec = FloatArray(tokenToIndex.size)
            val lower = text.lowercase(Locale.ROOT)
            val words = WORD_SPLIT_REGEX.split(lower).filter { it.isNotEmpty() }

            for (w in words) {
                tokenToIndex[w]?.let { vec[it] = 1f }
                if ('-' in w || '/' in w) {
                    val parts = SUBTOKEN_SPLIT_REGEX.split(w).filter { it.isNotEmpty() }
                    for (p in parts) {
                        tokenToIndex[p]?.let { vec[it] = 1f }
                    }
                    for (i in 0 until parts.lastIndex) {
                        tokenToIndex["${parts[i]}_${parts[i + 1]}"]?.let { vec[it] = 1f }
                    }
                }
            }
            for (i in 0 until words.lastIndex) {
                tokenToIndex["${words[i]}_${words[i + 1]}"]?.let { vec[it] = 1f }
            }
            for (i in 0 until words.size - 2) {
                tokenToIndex["${words[i]}_${words[i + 1]}_${words[i + 2]}"]?.let { vec[it] = 1f }
            }

            if (RE_BANK_DEBIT_CODE.containsMatchIn(text)) tokenToIndex["sig_bank_debit_code"]?.let { vec[it] = 1f }
            if (RE_AVL_BAL.containsMatchIn(text)) tokenToIndex["sig_avl_bal"]?.let { vec[it] = 1f }
            if (RE_MASKED_ACCOUNT.containsMatchIn(text)) tokenToIndex["sig_masked_account"]?.let { vec[it] = 1f }
            if (RE_FUTURE_DEBIT.containsMatchIn(text)) tokenToIndex["sig_future_debit"]?.let { vec[it] = 1f }
            if (RE_ENSURE_FUNDS.containsMatchIn(text)) tokenToIndex["sig_ensure_funds"]?.let { vec[it] = 1f }
            if (RE_DOCTOR_NAME.containsMatchIn(text)) tokenToIndex["sig_doctor_name"]?.let { vec[it] = 1f }
            if (RE_FLIGHT_CODE.containsMatchIn(text)) tokenToIndex["sig_flight_code"]?.let { vec[it] = 1f }
            if (RE_TEN_DIGIT_PNR.containsMatchIn(text)) tokenToIndex["sig_ten_digit_pnr"]?.let { vec[it] = 1f }
            if (RE_HOTEL_STAY.containsMatchIn(text)) tokenToIndex["sig_hotel_stay"]?.let { vec[it] = 1f }
            if (RE_MOVIE_TICKET.containsMatchIn(text)) tokenToIndex["sig_movie_ticket"]?.let { vec[it] = 1f }
            return vec
        }
    }
}

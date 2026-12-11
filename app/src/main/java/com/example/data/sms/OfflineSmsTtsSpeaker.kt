package com.example.data.sms

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * 100% offline wrapper around Android's on-device [TextToSpeech] engine for reading SMS messages
 * aloud. Guarantees main-thread state callbacks, immediate Stop cancellation even during cold
 * TTS initialization, stale-utterance filtering, and live playback speed control (1.0x / 1.25x / 1.5x).
 */
class OfflineSmsTtsSpeaker(
    context: Context,
    private val onSpeakingStateChanged: (isSpeaking: Boolean, messageId: Long?) -> Unit = { _, _ -> }
) {
    private val appContext = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val stateLock = Any()
    private var tts: TextToSpeech? = null
    private var isInitializing: Boolean = false
    private var isReady: Boolean = false
    private var deferredInitStatus: Int? = null
    @Volatile
    private var isShutdown: Boolean = false
    private var pendingMessageId: Long? = null
    private var pendingText: String? = null
    private var activeMessageId: Long? = null
    private var activeText: String? = null
    @Volatile
    private var activeUtteranceId: String? = null
    private var currentSpeechRate: Float = DEFAULT_SPEECH_RATE

    fun getSpeechRate(): Float = synchronized(stateLock) { currentSpeechRate }

    fun setSpeechRate(rate: Float): Float {
        val safeRate = SUPPORTED_SPEECH_RATES.minByOrNull { kotlin.math.abs(it - rate) } ?: DEFAULT_SPEECH_RATE
        var activeId: Long? = null
        var activeBody: String? = null
        var ready = false
        var engine: TextToSpeech? = null
        synchronized(stateLock) {
            currentSpeechRate = safeRate
            activeId = activeMessageId
            activeBody = activeText
            ready = isReady && !isShutdown
            engine = tts
        }
        runCatching { engine?.setSpeechRate(safeRate) }
        if (activeId != null && !activeBody.isNullOrBlank() && ready) {
            speakNow(activeId, activeBody)
        }
        return safeRate
    }

    fun cycleSpeechRate(): Float {
        val next = nextSpeechRate(getSpeechRate())
        return setSpeechRate(next)
    }

    fun speak(messageId: Long, rawText: String): Boolean {
        if (isShutdown) return false
        val cleaned = sanitizeTextForSpeech(rawText)
        if (cleaned.isEmpty()) return false

        var shouldInit = false
        var readyNow = false
        synchronized(stateLock) {
            if (isShutdown) return false
            activeMessageId = messageId
            activeText = cleaned
            if (tts == null && !isInitializing) {
                isInitializing = true
                deferredInitStatus = null
                pendingMessageId = messageId
                pendingText = cleaned
                shouldInit = true
            } else if (!isReady) {
                pendingMessageId = messageId
                pendingText = cleaned
            } else {
                readyNow = true
            }
        }

        if (shouldInit) {
            // Show pinned Stop control immediately even while cold TTS engine initializes
            notifyStateOnMain(isSpeaking = true, messageId = messageId, expectedUtteranceId = null)
            val createdRef = AtomicReference<TextToSpeech?>(null)
            var synchronousCallbackStatus: Int? = null
            val initOk = runCatching {
                val engine = TextToSpeech(appContext) { status ->
                    val resolved = createdRef.get()
                    if (resolved != null) {
                        handleTtsInitCallback(resolved, status)
                    } else {
                        synchronized(stateLock) {
                            deferredInitStatus = status
                        }
                    }
                }
                createdRef.set(engine)
                var duplicateEngineToShutdown: TextToSpeech? = null
                val alreadyShutdown = synchronized(stateLock) {
                    synchronousCallbackStatus = deferredInitStatus
                    deferredInitStatus = null
                    if (isShutdown) {
                        isInitializing = false
                        true
                    } else if (tts == null) {
                        tts = engine
                        false
                    } else {
                        duplicateEngineToShutdown = engine
                        false
                    }
                }
                if (alreadyShutdown) {
                    runCatching { engine.shutdown() }
                    return false
                }
                if (duplicateEngineToShutdown != null) {
                    runCatching { duplicateEngineToShutdown.shutdown() }
                }
                true
            }.getOrDefault(false)
            if (!initOk) {
                synchronized(stateLock) {
                    isInitializing = false
                    isReady = false
                    pendingMessageId = null
                    pendingText = null
                }
                clearActiveAndNotifyStopped(expectedUtteranceId = null)
                return false
            }
            synchronousCallbackStatus?.let { syncStatus ->
                handleTtsInitCallback(createdRef.get(), syncStatus)
                // An engine that fails inside the constructor (e.g. no visible TTS engine) must report failure
                // so the caller can show "Text-to-Speech unavailable" instead of silently doing nothing.
                if (syncStatus != TextToSpeech.SUCCESS) return false
            }
            return true
        }

        if (!readyNow) {
            notifyStateOnMain(isSpeaking = true, messageId = messageId, expectedUtteranceId = null)
            return true
        }
        return speakNow(messageId, cleaned)
    }

    private fun handleTtsInitCallback(callbackEngine: TextToSpeech?, status: Int) {
        val engineToUse: TextToSpeech?
        val failedEngineToShutdown: TextToSpeech?
        val rateToApply: Float
        val queuedId: Long?
        val queuedText: String?
        synchronized(stateLock) {
            isInitializing = false
            if (isShutdown) {
                engineToUse = tts ?: callbackEngine
                tts = null
                isReady = false
                pendingMessageId = null
                pendingText = null
                runCatching { engineToUse?.shutdown() }
                return
            }
            if (tts == null && callbackEngine != null) {
                tts = callbackEngine
            }
            rateToApply = currentSpeechRate
            if (status == TextToSpeech.SUCCESS) {
                engineToUse = tts
                failedEngineToShutdown = null
                isReady = true
                queuedId = pendingMessageId
                queuedText = pendingText
                pendingMessageId = null
                pendingText = null
            } else {
                failedEngineToShutdown = tts ?: callbackEngine
                tts = null
                engineToUse = null
                isReady = false
                queuedId = null
                queuedText = null
                pendingMessageId = null
                pendingText = null
            }
        }
        if (failedEngineToShutdown != null) {
            runCatching { failedEngineToShutdown.shutdown() }
        }
        if (status == TextToSpeech.SUCCESS && engineToUse != null) {
            runCatching {
                engineToUse.language = Locale.getDefault()
                engineToUse.setSpeechRate(rateToApply)
                engineToUse.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId == null) return
                        val matchedMsgId = synchronized(stateLock) {
                            if (!isShutdown && utteranceId == activeUtteranceId) activeMessageId else null
                        }
                        if (matchedMsgId != null) {
                            notifyStateOnMain(
                                isSpeaking = true,
                                messageId = matchedMsgId,
                                expectedUtteranceId = utteranceId
                            )
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        handleUtteranceTerminal(utteranceId)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        handleUtteranceTerminal(utteranceId)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        handleUtteranceTerminal(utteranceId)
                    }
                })
            }
            if (queuedId != null && !queuedText.isNullOrBlank()) {
                speakNow(queuedId, queuedText)
            }
        } else {
            clearActiveAndNotifyStopped(expectedUtteranceId = null)
        }
    }

    private fun handleUtteranceTerminal(utteranceId: String?) {
        val matchesActive = synchronized(stateLock) {
            if (isShutdown) return
            val current = activeUtteranceId
            if (utteranceId == null) {
                current == null
            } else {
                utteranceId == current
            }
        }
        if (matchesActive) {
            clearActiveAndNotifyStopped(expectedUtteranceId = utteranceId)
        }
    }

    private fun speakNow(messageId: Long, cleanedText: String): Boolean {
        val engine: TextToSpeech
        val utteranceId: String
        val rateToApply: Float
        synchronized(stateLock) {
            if (isShutdown) return false
            engine = tts ?: return false
            activeMessageId = messageId
            activeText = cleanedText
            utteranceId = "traisms_tts_${messageId}_${UUID.randomUUID()}"
            activeUtteranceId = utteranceId
            rateToApply = currentSpeechRate
        }
        mainHandler.removeCallbacksAndMessages(null)
        notifyStateOnMain(isSpeaking = true, messageId = messageId, expectedUtteranceId = utteranceId)
        val res = runCatching {
            engine.setSpeechRate(rateToApply)
            engine.speak(cleanedText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (res != TextToSpeech.SUCCESS) {
            val stillSame = synchronized(stateLock) { activeUtteranceId == utteranceId }
            if (stillSame) {
                clearActiveAndNotifyStopped(expectedUtteranceId = utteranceId)
            }
            return false
        }
        return true
    }

    fun stop() {
        val engine = synchronized(stateLock) {
            pendingMessageId = null
            pendingText = null
            activeUtteranceId = null
            activeMessageId = null
            activeText = null
            tts
        }
        mainHandler.removeCallbacksAndMessages(null)
        runCatching { engine?.stop() }
        if (!isShutdown) {
            notifyStateOnMain(isSpeaking = false, messageId = null, expectedUtteranceId = null)
        }
    }

    fun shutdown() {
        val engine = synchronized(stateLock) {
            isShutdown = true
            isReady = false
            pendingMessageId = null
            pendingText = null
            activeUtteranceId = null
            activeMessageId = null
            activeText = null
            val current = tts
            tts = null
            current
        }
        mainHandler.removeCallbacksAndMessages(null)
        runCatching {
            engine?.stop()
            engine?.shutdown()
        }
    }

    private fun clearActiveAndNotifyStopped(expectedUtteranceId: String?) {
        synchronized(stateLock) {
            if (expectedUtteranceId != null && activeUtteranceId != expectedUtteranceId) {
                return
            }
            activeUtteranceId = null
            activeMessageId = null
            activeText = null
        }
        if (!isShutdown) {
            notifyStateOnMain(isSpeaking = false, messageId = null, expectedUtteranceId = null)
        }
    }

    private fun notifyStateOnMain(isSpeaking: Boolean, messageId: Long?, expectedUtteranceId: String?) {
        val deliver = {
            val shouldDeliver = synchronized(stateLock) {
                if (isShutdown) {
                    false
                } else if (expectedUtteranceId != null) {
                    activeUtteranceId == expectedUtteranceId
                } else {
                    true
                }
            }
            if (shouldDeliver) {
                onSpeakingStateChanged(isSpeaking, messageId)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            deliver()
        } else {
            mainHandler.post(deliver)
        }
    }

    companion object {
        const val DEFAULT_SPEECH_RATE: Float = 1.0f
        val SUPPORTED_SPEECH_RATES: List<Float> = listOf(1.0f, 1.25f, 1.5f)

        private val urlRegex = Regex("""(?i)\bhttps?://[^\s]+""")
        private val multiSpaceRegex = Regex("""\s+""")

        fun nextSpeechRate(current: Float): Float {
            val idx = SUPPORTED_SPEECH_RATES.indexOfFirst { kotlin.math.abs(it - current) < 0.05f }
            return if (idx < 0) SUPPORTED_SPEECH_RATES.first()
            else SUPPORTED_SPEECH_RATES[(idx + 1) % SUPPORTED_SPEECH_RATES.size]
        }

        fun formatSpeechRateLabel(rate: Float): String = when {
            kotlin.math.abs(rate - 1.25f) < 0.05f -> "1.25x"
            kotlin.math.abs(rate - 1.5f) < 0.05f -> "1.5x"
            else -> "1.0x"
        }

        /**
         * Strips raw URLs (replaces with "link") and normalizes whitespace so spoken SMS sounds clean.
         */
        fun sanitizeTextForSpeech(raw: String, maxChars: Int = 1_500): String {
            val withoutUrls = urlRegex.replace(raw, "link")
            val collapsed = multiSpaceRegex.replace(withoutUrls, " ").trim()
            return if (collapsed.length <= maxChars) collapsed else collapsed.take(maxChars).trimEnd()
        }
    }
}

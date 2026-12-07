package com.example.data.sms

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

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
    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var isShutdown: Boolean = false
    private var pendingMessageId: Long? = null
    private var pendingText: String? = null
    private var activeMessageId: Long? = null
    private var activeText: String? = null
    @Volatile
    private var activeUtteranceId: String? = null
    private var currentSpeechRate: Float = DEFAULT_SPEECH_RATE

    fun getSpeechRate(): Float = currentSpeechRate

    fun setSpeechRate(rate: Float): Float {
        val safeRate = SUPPORTED_SPEECH_RATES.minByOrNull { kotlin.math.abs(it - rate) } ?: DEFAULT_SPEECH_RATE
        currentSpeechRate = safeRate
        runCatching { tts?.setSpeechRate(safeRate) }
        val activeId = activeMessageId
        val activeBody = activeText
        if (activeId != null && !activeBody.isNullOrBlank() && isReady && !isShutdown) {
            speakNow(activeId, activeBody)
        }
        return safeRate
    }

    fun cycleSpeechRate(): Float {
        val next = nextSpeechRate(currentSpeechRate)
        return setSpeechRate(next)
    }

    fun speak(messageId: Long, rawText: String): Boolean {
        if (isShutdown) return false
        val cleaned = sanitizeTextForSpeech(rawText)
        if (cleaned.isEmpty()) return false

        activeMessageId = messageId
        activeText = cleaned

        if (tts == null) {
            pendingMessageId = messageId
            pendingText = cleaned
            // Show pinned Stop control immediately even while cold TTS engine initializes
            notifyStateOnMain(true, messageId)
            val initOk = runCatching {
                tts = TextToSpeech(appContext) { status ->
                    if (isShutdown) {
                        runCatching { tts?.shutdown() }
                        tts = null
                        return@TextToSpeech
                    }
                    if (status == TextToSpeech.SUCCESS) {
                        isReady = true
                        runCatching {
                            tts?.language = Locale.getDefault()
                            tts?.setSpeechRate(currentSpeechRate)
                            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    if (utteranceId != null && utteranceId == activeUtteranceId) {
                                        notifyStateOnMain(true, activeMessageId)
                                    }
                                }

                                override fun onDone(utteranceId: String?) {
                                    if (utteranceId == null || utteranceId == activeUtteranceId) {
                                        clearActiveAndNotifyStopped()
                                    }
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    if (utteranceId == null || utteranceId == activeUtteranceId) {
                                        clearActiveAndNotifyStopped()
                                    }
                                }

                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    if (utteranceId == null || utteranceId == activeUtteranceId) {
                                        clearActiveAndNotifyStopped()
                                    }
                                }
                            })
                        }
                        val queuedId = pendingMessageId
                        val queuedText = pendingText
                        pendingMessageId = null
                        pendingText = null
                        if (queuedId != null && !queuedText.isNullOrBlank()) {
                            speakNow(queuedId, queuedText)
                        }
                    } else {
                        pendingMessageId = null
                        pendingText = null
                        clearActiveAndNotifyStopped()
                    }
                }
                true
            }.getOrDefault(false)
            if (!initOk) {
                pendingMessageId = null
                pendingText = null
                clearActiveAndNotifyStopped()
            }
            return initOk
        }

        if (!isReady) {
            pendingMessageId = messageId
            pendingText = cleaned
            notifyStateOnMain(true, messageId)
            return true
        }
        return speakNow(messageId, cleaned)
    }

    private fun speakNow(messageId: Long, cleanedText: String): Boolean {
        val engine = tts ?: return false
        activeMessageId = messageId
        activeText = cleanedText
        val utteranceId = "traisms_tts_${messageId}_${UUID.randomUUID()}"
        activeUtteranceId = utteranceId
        notifyStateOnMain(true, messageId)
        val res = runCatching {
            engine.setSpeechRate(currentSpeechRate)
            engine.speak(cleanedText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (res != TextToSpeech.SUCCESS) {
            if (activeUtteranceId == utteranceId) {
                clearActiveAndNotifyStopped()
            }
            return false
        }
        return true
    }

    fun stop() {
        pendingMessageId = null
        pendingText = null
        activeUtteranceId = null
        activeMessageId = null
        activeText = null
        runCatching { tts?.stop() }
        notifyStateOnMain(false, null)
    }

    fun shutdown() {
        isShutdown = true
        isReady = false
        pendingMessageId = null
        pendingText = null
        activeUtteranceId = null
        activeMessageId = null
        activeText = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    private fun clearActiveAndNotifyStopped() {
        activeUtteranceId = null
        activeMessageId = null
        activeText = null
        notifyStateOnMain(false, null)
    }

    private fun notifyStateOnMain(isSpeaking: Boolean, messageId: Long?) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            onSpeakingStateChanged(isSpeaking, messageId)
        } else {
            mainHandler.post {
                onSpeakingStateChanged(isSpeaking, messageId)
            }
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

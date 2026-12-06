package com.example.data.sms

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.UUID

/**
 * 100% offline wrapper around Android's on-device [TextToSpeech] engine for reading SMS messages
 * aloud. Handles missing TTS engines gracefully without throwing and always supports immediate
 * cancellation and clean resource shutdown.
 */
class OfflineSmsTtsSpeaker(
    context: Context,
    private val onSpeakingStateChanged: (isSpeaking: Boolean, messageId: Long?) -> Unit = { _, _ -> }
) {
    private val appContext = context.applicationContext ?: context
    private var tts: TextToSpeech? = null
    private var isReady: Boolean = false
    private var isShutdown: Boolean = false
    private var pendingMessageId: Long? = null
    private var pendingText: String? = null
    private var activeMessageId: Long? = null

    fun speak(messageId: Long, rawText: String): Boolean {
        if (isShutdown) return false
        val cleaned = sanitizeTextForSpeech(rawText)
        if (cleaned.isEmpty()) return false

        if (tts == null) {
            pendingMessageId = messageId
            pendingText = cleaned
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
                            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                override fun onStart(utteranceId: String?) {
                                    onSpeakingStateChanged(true, activeMessageId)
                                }

                                override fun onDone(utteranceId: String?) {
                                    activeMessageId = null
                                    onSpeakingStateChanged(false, null)
                                }

                                @Deprecated("Deprecated in Java")
                                override fun onError(utteranceId: String?) {
                                    activeMessageId = null
                                    onSpeakingStateChanged(false, null)
                                }

                                override fun onError(utteranceId: String?, errorCode: Int) {
                                    activeMessageId = null
                                    onSpeakingStateChanged(false, null)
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
                        activeMessageId = null
                        onSpeakingStateChanged(false, null)
                    }
                }
                true
            }.getOrDefault(false)
            if (!initOk) {
                pendingMessageId = null
                pendingText = null
                onSpeakingStateChanged(false, null)
            }
            return initOk
        }

        if (!isReady) {
            pendingMessageId = messageId
            pendingText = cleaned
            return true
        }
        return speakNow(messageId, cleaned)
    }

    private fun speakNow(messageId: Long, cleanedText: String): Boolean {
        val engine = tts ?: return false
        activeMessageId = messageId
        onSpeakingStateChanged(true, messageId)
        val utteranceId = "traisms_tts_${messageId}_${UUID.randomUUID()}"
        val res = runCatching {
            engine.speak(cleanedText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        if (res != TextToSpeech.SUCCESS) {
            activeMessageId = null
            onSpeakingStateChanged(false, null)
            return false
        }
        return true
    }

    fun stop() {
        pendingMessageId = null
        pendingText = null
        activeMessageId = null
        runCatching { tts?.stop() }
        onSpeakingStateChanged(false, null)
    }

    fun shutdown() {
        isShutdown = true
        isReady = false
        pendingMessageId = null
        pendingText = null
        activeMessageId = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    companion object {
        private val urlRegex = Regex("""(?i)\bhttps?://[^\s]+""")
        private val multiSpaceRegex = Regex("""\s+""")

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

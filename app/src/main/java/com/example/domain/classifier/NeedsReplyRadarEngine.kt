package com.example.domain.classifier

import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ReplyQuoteFormatter
import java.util.Locale

data class NeedsReplyCandidate(
    val threadKey: String,
    val messageId: Long,
    val senderDisplay: String,
    val snippet: String,
    val timestampMillis: Long,
    val reasonLabel: String
)

/**
 * 100% offline follow-up heuristic that identifies active Personal conversations where the
 * latest message is incoming, asks a question or requests a follow-up, and has not yet been
 * answered or dismissed by the user.
 */
object NeedsReplyRadarEngine {

    const val DEFAULT_MAX_AGE_MILLIS: Long = 14L * 24L * 60L * 60L * 1000L

    private val urlRegex = Regex("https?://\\S+", RegexOption.IGNORE_CASE)

    private val automatedExclusionPhrases = listOf(
        "do not reply",
        "don't reply",
        "noreply",
        "no-reply",
        "one time password",
        "verification code",
        "otp is",
        "is your otp",
        "unsubscribe",
        "opt out",
        "reply stop"
    )

    private val followUpCues: List<Pair<String, String>> = listOf(
        "let me know" to "Asked to let them know",
        "please confirm" to "Needs confirmation",
        "kindly confirm" to "Needs confirmation",
        "confirm if" to "Needs confirmation",
        "can you" to "Asked a question",
        "could you" to "Asked a question",
        "would you" to "Asked a question",
        "will you" to "Asked a question",
        "are you" to "Asked a question",
        "did you" to "Asked a question",
        "have you" to "Asked a question",
        "call me" to "Requested a call back",
        "give me a call" to "Requested a call back",
        "text me" to "Requested a reply",
        "ping me" to "Requested a reply",
        "revert" to "Requested a reply",
        "update me" to "Requested an update",
        "what time" to "Asked about timing",
        "when are" to "Asked about timing",
        "where are" to "Asked about location",
        "free today" to "Asked about availability",
        "free tomorrow" to "Asked about availability",
        "rsvp" to "Needs RSVP",
        "waiting for your" to "Waiting on you"
    )

    fun detectNeedsReply(
        messages: List<SmsMessageEntity>,
        dismissedMessageIds: Set<Long> = emptySet(),
        nicknamesBySender: Map<String, String> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = DEFAULT_MAX_AGE_MILLIS
    ): List<NeedsReplyCandidate> {
        val activeByThread = messages
            .asSequence()
            .filter { !it.isTrashed && !it.isArchived && !it.isHiddenReaction }
            .groupBy { it.threadKey }

        val results = mutableListOf<NeedsReplyCandidate>()

        for ((threadKey, threadMsgs) in activeByThread) {
            val latest = threadMsgs.maxWithOrNull(
                compareBy<SmsMessageEntity> { it.timestampMillis }.thenBy { it.id }
            ) ?: continue

            // User already replied after the last incoming SMS (regardless of reply category)
            if (!latest.isIncoming) continue
            if (latest.category != SmsCategory.PERSONAL) continue
            if (latest.id in dismissedMessageIds) continue
            if (latest.extractedOtp != null) continue
            if (nowMillis - latest.timestampMillis > maxAgeMillis) continue

            val cleanBody = ReplyQuoteFormatter.extractDisplayBody(latest.body).trim()
            if (cleanBody.length < 3) continue

            val reason = matchFollowUpReason(cleanBody) ?: continue
            val senderDisplay = nicknamesBySender[PowerSearchMatcher.canonicalKey(threadKey)]
                ?.takeIf { it.isNotBlank() }
                ?: latest.contactName?.takeIf { it.isNotBlank() }
                ?: PhoneAndSenderNormalizer.formatDisplaySender(latest.rawAddress)

            results.add(
                NeedsReplyCandidate(
                    threadKey = threadKey,
                    messageId = latest.id,
                    senderDisplay = senderDisplay,
                    snippet = cleanBody.replace('\n', ' ').take(120),
                    timestampMillis = latest.timestampMillis,
                    reasonLabel = reason
                )
            )
        }

        return results.sortedByDescending { it.timestampMillis }
    }

    internal fun matchFollowUpReason(body: String): String? {
        val lower = body.lowercase(Locale.ROOT)
        if (automatedExclusionPhrases.any { it in lower }) return null

        // Strip URLs before checking for '?' so query strings don't trigger false positives
        val withoutUrls = urlRegex.replace(body, " ")
        if (withoutUrls.contains('?')) {
            return "Question waiting for reply"
        }
        return followUpCues.firstOrNull { (phrase, _) -> phrase in lower }?.second
    }
}

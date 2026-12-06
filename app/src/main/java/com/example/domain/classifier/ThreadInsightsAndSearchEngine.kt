package com.example.domain.classifier

import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.ReplyQuoteFormatter
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class ThreadDateBucket(
    val dayKey: String,
    val dateLabel: String,
    val firstMessageIndex: Int,
    val firstMessageId: Long,
    val messageCount: Int
)

data class ThreadMediaItem(
    val messageId: Long,
    val timestampMillis: Long,
    val attachment: MmsAttachmentEntity
)

data class ThreadLinkItem(
    val messageId: Long,
    val timestampMillis: Long,
    val url: String,
    val snippet: String
)

data class ThreadAmountItem(
    val messageId: Long,
    val timestampMillis: Long,
    val currencyCode: String,
    val symbol: String,
    val amount: Double,
    val direction: MoneyDirection,
    val merchant: String,
    val snippet: String
)

data class ThreadOtpItem(
    val messageId: Long,
    val timestampMillis: Long,
    val otpCode: String,
    val snippet: String
)

data class ThreadInfoSnapshot(
    val totalMessages: Int,
    val incomingCount: Int,
    val outgoingCount: Int,
    val firstMessageMillis: Long?,
    val lastMessageMillis: Long?,
    val mediaItems: List<ThreadMediaItem>,
    val links: List<ThreadLinkItem>,
    val amounts: List<ThreadAmountItem>,
    val otps: List<ThreadOtpItem>
)

/**
 * 100% offline engine powering Feature #7 (In-Thread Search, Jump-to-Date, and Thread Info & Media
 * Drawer) and Feature #8 (Batch copy/forward formatting for multi-selected messages).
 */
object ThreadInsightsAndSearchEngine {

    private val urlRegex = Regex(
        """(?i)\bhttps?://[^\s<>()\[\]"']+""",
        RegexOption.IGNORE_CASE
    )
    private val trailingUrlPunctuation = charArrayOf('.', ',', ';', ':', '!', '?', ')', ']', '}', '"', '\'')

    /**
     * Returns chronological indices (0-based into [messages]) whose display body, MMS subject,
     * or extracted OTP contains [query] (case-insensitive).
     */
    fun searchInThread(
        messages: List<SmsMessageEntity>,
        query: String
    ): List<Int> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val matches = ArrayList<Int>()
        messages.forEachIndexed { idx, msg ->
            if (msg.isHiddenReaction) return@forEachIndexed
            val displayBody = ReplyQuoteFormatter.extractDisplayBody(msg.body)
            val hit = displayBody.contains(needle, ignoreCase = true) ||
                msg.body.contains(needle, ignoreCase = true) ||
                (msg.mmsSubject?.contains(needle, ignoreCase = true) == true) ||
                (msg.extractedOtp?.contains(needle, ignoreCase = true) == true)
            if (hit) {
                matches.add(idx)
            }
        }
        return matches
    }

    /**
     * Groups messages by local calendar day, returning newest-first buckets pointing to the
     * first (earliest) message index on each day for instant Jump-to-Date scrolling.
     */
    fun buildDateBuckets(
        messages: List<SmsMessageEntity>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<ThreadDateBucket> {
        if (messages.isEmpty()) return emptyList()
        val dayKeyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val displayFmt = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())

        val todayKey = dayKeyFmt.format(Date(nowMillis))
        val yesterdayCal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val yesterdayKey = dayKeyFmt.format(yesterdayCal.time)

        data class Accumulator(
            val dayKey: String,
            val dateLabel: String,
            val firstIndex: Int,
            val firstMessageId: Long,
            val latestMillis: Long,
            var count: Int
        )

        val buckets = LinkedHashMap<String, Accumulator>()
        messages.forEachIndexed { index, msg ->
            if (msg.isHiddenReaction) return@forEachIndexed
            val date = Date(msg.timestampMillis)
            val key = dayKeyFmt.format(date)
            val existing = buckets[key]
            if (existing == null) {
                val label = when (key) {
                    todayKey -> "Today"
                    yesterdayKey -> "Yesterday"
                    else -> displayFmt.format(date)
                }
                buckets[key] = Accumulator(
                    dayKey = key,
                    dateLabel = label,
                    firstIndex = index,
                    firstMessageId = msg.id,
                    latestMillis = msg.timestampMillis,
                    count = 1
                )
            } else {
                existing.count += 1
            }
        }

        return buckets.values
            .sortedByDescending { it.latestMillis }
            .map { acc ->
                ThreadDateBucket(
                    dayKey = acc.dayKey,
                    dateLabel = acc.dateLabel,
                    firstMessageIndex = acc.firstIndex,
                    firstMessageId = acc.firstMessageId,
                    messageCount = acc.count
                )
            }
    }

    /**
     * Extracts Media/Attachments, Links, Parsed Amounts, and OTP codes for the Thread Info Drawer.
     */
    fun extractThreadInsights(
        messages: List<SmsMessageEntity>,
        attachmentsByMessageId: Map<Long, List<MmsAttachmentEntity>> = emptyMap()
    ): ThreadInfoSnapshot {
        val visible = messages.filterNot { it.isHiddenReaction }
        val media = ArrayList<ThreadMediaItem>()
        val links = ArrayList<ThreadLinkItem>()
        val amounts = ArrayList<ThreadAmountItem>()
        val otps = ArrayList<ThreadOtpItem>()

        for (msg in visible.asReversed()) {
            val cleanBody = ReplyQuoteFormatter.extractDisplayBody(msg.body).trim()
            val snippet = cleanBody.replace('\n', ' ').take(110)

            // 1. Media / Attachments (exclude internal RBM JSON blobs)
            attachmentsByMessageId[msg.id].orEmpty()
                .filterNot { RcsInteropCodec.isRbmDisplayAttachmentMime(it.contentType) }
                .forEach { att ->
                    media.add(
                        ThreadMediaItem(
                            messageId = msg.id,
                            timestampMillis = msg.timestampMillis,
                            attachment = att
                        )
                    )
                }

            // 2. Links
            if (cleanBody.contains("http", ignoreCase = true)) {
                urlRegex.findAll(cleanBody).forEach { m ->
                    val cleanedUrl = m.value.trimEnd(*trailingUrlPunctuation)
                    if (cleanedUrl.length >= 10) {
                        links.add(
                            ThreadLinkItem(
                                messageId = msg.id,
                                timestampMillis = msg.timestampMillis,
                                url = cleanedUrl,
                                snippet = snippet
                            )
                        )
                    }
                }
            }

            // 3. Amounts
            val parsedAmount = MoneyAndBillAnalyticsEngine.extractPrimaryAmount(cleanBody)
            if (parsedAmount != null && parsedAmount.amount > 0.0) {
                val direction = MoneyAndBillAnalyticsEngine.classifyDirection(cleanBody)
                val merchant = MoneyAndBillAnalyticsEngine.extractMerchant(cleanBody)
                    .ifBlank { msg.contactName ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress) }
                amounts.add(
                    ThreadAmountItem(
                        messageId = msg.id,
                        timestampMillis = msg.timestampMillis,
                        currencyCode = parsedAmount.currencyCode,
                        symbol = parsedAmount.symbol,
                        amount = parsedAmount.amount,
                        direction = direction,
                        merchant = merchant,
                        snippet = snippet
                    )
                )
            }

            // 4. OTPs
            val otp = msg.extractedOtp?.takeIf { it.isNotBlank() }
                ?: OtpDetector.analyze(cleanBody).extractedCode
            if (!otp.isNullOrBlank()) {
                otps.add(
                    ThreadOtpItem(
                        messageId = msg.id,
                        timestampMillis = msg.timestampMillis,
                        otpCode = otp,
                        snippet = snippet
                    )
                )
            }
        }

        return ThreadInfoSnapshot(
            totalMessages = visible.size,
            incomingCount = visible.count { it.isIncoming },
            outgoingCount = visible.count { !it.isIncoming },
            firstMessageMillis = visible.minOfOrNull { it.timestampMillis },
            lastMessageMillis = visible.maxOfOrNull { it.timestampMillis },
            mediaItems = media,
            links = links,
            amounts = amounts,
            otps = otps
        )
    }

    /**
     * Formats multi-selected thread messages cleanly in chronological order for Copy or Forward.
     */
    fun formatSelectedMessagesForShare(
        selectedMessages: List<SmsMessageEntity>,
        senderDisplay: String
    ): String {
        if (selectedMessages.isEmpty()) return ""
        val ordered = selectedMessages.sortedWith(
            compareBy<SmsMessageEntity> { it.timestampMillis }.thenBy { it.id }
        )
        if (ordered.size == 1) {
            return ReplyQuoteFormatter.extractDisplayBody(ordered.first().body).trim()
        }
        val fmt = SimpleDateFormat("dd MMM, HH:mm", Locale.US)
        return ordered.joinToString("\n") { msg ->
            val who = if (msg.isIncoming) {
                msg.contactName?.takeIf { it.isNotBlank() } ?: senderDisplay
            } else {
                "You"
            }
            val body = ReplyQuoteFormatter.extractDisplayBody(msg.body).trim()
            "[${fmt.format(Date(msg.timestampMillis))}] $who: $body"
        }
    }
}

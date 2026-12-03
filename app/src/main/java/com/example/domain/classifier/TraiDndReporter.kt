package com.example.domain.classifier

import com.example.data.db.SmsCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Formats official TRAI 1909 UCC DND SMS complaints completely offline:
 * `<Brief Category/Description>, <Sender Header or 10-digit Number>, <dd/MM/yy>`
 */
object TraiDndReporter {

    const val TRAI_DND_SHORTCODE = "1909"
    const val DEFAULT_BRIEF_DESCRIPTION = "Unsolicited promotional spam SMS"

    fun extractReportableSender(rawAddress: String): String {
        val unwrapped = PhoneAndSenderNormalizer.unwrapTransportAddress(rawAddress).trim()
        if (unwrapped.isEmpty()) return "UNKNOWN"

        return if (PhoneAndSenderNormalizer.classifySenderType(unwrapped) == SenderAddressType.FULL_NUMERIC_PHONE) {
            val digits = unwrapped.filter { it.isDigit() }
            if (digits.length >= 10) digits.takeLast(10) else digits.ifEmpty { unwrapped }
        } else {
            unwrapped.uppercase(Locale.ROOT)
        }
    }

    fun formatDateDdMmYy(timestampMillis: Long): String {
        return SimpleDateFormat("dd/MM/yy", Locale.US).format(Date(timestampMillis))
    }

    fun defaultDescriptionFor(category: SmsCategory, body: String): String {
        val lower = body.lowercase(Locale.ROOT)
        return when {
            listOf("loan", "credit card", "emi", "pre-approved", "personal loan").any { it in lower } ->
                "Unsolicited loan or credit offer SMS"
            listOf("bet", "casino", "rummy", "lottery", "jackpot", "win cash").any { it in lower } ->
                "Unsolicited gambling or lottery spam SMS"
            listOf("real estate", "property", "flat", "plot", "villa", "bhk").any { it in lower } ->
                "Unsolicited real estate promotional SMS"
            listOf("job", "work from home", "part time", "earn daily", "salary").any { it in lower } ->
                "Unsolicited job or earning spam SMS"
            category == SmsCategory.UNKNOWN ->
                "Unsolicited spam SMS from unknown sender"
            else -> DEFAULT_BRIEF_DESCRIPTION
        }
    }

    fun formatComplaintSms(
        briefDescription: String,
        rawAddress: String,
        timestampMillis: Long
    ): String {
        val cleanDesc = briefDescription
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(',', ';')
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(100)
            .ifEmpty { DEFAULT_BRIEF_DESCRIPTION }
        val sender = extractReportableSender(rawAddress)
        val dateStr = formatDateDdMmYy(timestampMillis)
        return "$cleanDesc, $sender, $dateStr"
    }
}

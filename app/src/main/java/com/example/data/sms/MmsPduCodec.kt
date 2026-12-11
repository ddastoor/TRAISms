package com.example.data.sms

import com.example.domain.classifier.PhoneAndSenderNormalizer
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Locale

enum class MmsPduType(val code: Int) {
    SEND_REQ(0x80),
    SEND_CONF(0x81),
    NOTIFICATION_IND(0x82),
    NOTIFYRESP_IND(0x83),
    RETRIEVE_CONF(0x84),
    ACKNOWLEDGE_IND(0x85),
    DELIVERY_IND(0x86),
    READ_REC_IND(0x87),
    READ_ORIG_IND(0x88);

    companion object {
        fun fromCode(code: Int): MmsPduType? = entries.firstOrNull { it.code == code }
    }
}

data class MmsPart(
    val contentType: String,
    val contentId: String? = null,
    val contentLocation: String? = null,
    val fileName: String? = null,
    val charset: Int = 106,
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MmsPart) return false
        return contentType == other.contentType &&
            contentId == other.contentId &&
            contentLocation == other.contentLocation &&
            fileName == other.fileName &&
            charset == other.charset &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = contentType.hashCode()
        result = 31 * result + (contentId?.hashCode() ?: 0)
        result = 31 * result + (contentLocation?.hashCode() ?: 0)
        result = 31 * result + (fileName?.hashCode() ?: 0)
        result = 31 * result + charset
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class MmsSendReqInput(
    val transactionId: String,
    val toAddresses: List<String>,
    val fromAddress: String? = null,
    val subject: String? = null,
    val epochSeconds: Long,
    val deliveryReport: Boolean = true,
    val readReport: Boolean = false,
    val parts: List<MmsPart>
)

data class ParsedMmsPdu(
    val messageType: MmsPduType,
    val transactionId: String? = null,
    val messageId: String? = null,
    val contentLocation: String? = null,
    val fromAddress: String? = null,
    val toAddresses: List<String> = emptyList(),
    val ccAddresses: List<String> = emptyList(),
    val subject: String? = null,
    val dateEpochSeconds: Long = 0L,
    val messageSizeBytes: Long = 0L,
    val statusByte: Int? = null,
    val responseStatus: Int? = null,
    val readReportRequested: Boolean = false,
    val parts: List<MmsPart> = emptyList()
)

data class MmsDeliveryInd(
    val messageId: String?,
    val toAddress: String?,
    val status: Int
)

/**
 * Pure-Kotlin OMA-TS-MMS-ENC / WAP-209 binary MMS PDU encoder and decoder.
 * Zero hidden `@hide` framework APIs and zero network dependencies.
 */
object MmsPduCodec {

    // MMS Header Field Assignments (OMA-TS-MMS-ENC Table 12)
    private const val HEADER_BCC = 0x81
    private const val HEADER_CC = 0x82
    private const val HEADER_CONTENT_LOCATION = 0x83
    private const val HEADER_CONTENT_TYPE = 0x84
    private const val HEADER_DATE = 0x85
    private const val HEADER_DELIVERY_REPORT = 0x86
    private const val HEADER_EXPIRY = 0x88
    private const val HEADER_FROM = 0x89
    private const val HEADER_MESSAGE_CLASS = 0x8A
    private const val HEADER_MESSAGE_ID = 0x8B
    private const val HEADER_MESSAGE_TYPE = 0x8C
    private const val HEADER_MMS_VERSION = 0x8D
    private const val HEADER_MESSAGE_SIZE = 0x8E
    private const val HEADER_PRIORITY = 0x8F
    private const val HEADER_READ_REPORT = 0x90
    private const val HEADER_REPORT_ALLOWED = 0x91
    private const val HEADER_RESPONSE_STATUS = 0x92
    private const val HEADER_RESPONSE_TEXT = 0x93
    private const val HEADER_SENDER_VISIBILITY = 0x94
    private const val HEADER_STATUS = 0x95
    private const val HEADER_SUBJECT = 0x96
    private const val HEADER_TO = 0x97
    private const val HEADER_TRANSACTION_ID = 0x98
    private const val HEADER_RETRIEVE_STATUS = 0x99
    private const val HEADER_RETRIEVE_TEXT = 0x9A
    private const val HEADER_READ_STATUS = 0x9B

    // MMS Field Values
    private const val MMS_VERSION_1_0 = 0x90
    private const val MMS_VERSION_1_2 = 0x92
    private const val VALUE_YES = 0x80
    private const val VALUE_NO = 0x81
    private const val FROM_ADDRESS_PRESENT = 0x80
    private const val FROM_INSERT_ADDRESS = 0x81
    private const val MESSAGE_CLASS_PERSONAL = 0x80
    const val RESPONSE_STATUS_OK = 0x80
    const val DELIVERY_STATUS_EXPIRED = 0x80
    const val DELIVERY_STATUS_RETRIEVED = 0x81
    const val DELIVERY_STATUS_REJECTED = 0x82
    const val DELIVERY_STATUS_DEFERRED = 0x83
    // X-Mms-Status values per OMA-TS-MMS_ENC (and AOSP PduHeaders): 0x84 Unrecognised, 0x85 Indeterminate,
    // 0x86 Forwarded, 0x87 Unreachable.
    const val DELIVERY_STATUS_UNRECOGNIZED = 0x84
    const val DELIVERY_STATUS_INDETERMINATE = 0x85
    const val DELIVERY_STATUS_FORWARDED = 0x86
    const val DELIVERY_STATUS_UNREACHABLE = 0x87

    // WSP Part Headers
    private const val PART_HEADER_CONTENT_LOCATION = 0x8E
    private const val PART_HEADER_CONTENT_ID = 0xC0

    // WSP Content-Type Parameters
    private const val PARAM_CHARSET = 0x81
    private const val PARAM_NAME = 0x85
    private const val PARAM_TYPE_REL = 0x89
    private const val PARAM_START = 0x8A
    private const val PARAM_FILENAME = 0x97

    private const val CHARSET_UTF8 = 106

    private val WELL_KNOWN_CONTENT_TYPES = mapOf(
        0x00 to "*/*",
        0x01 to "text/*",
        0x02 to "text/html",
        0x03 to "text/plain",
        0x04 to "text/x-hdml",
        0x05 to "text/x-ttml",
        0x06 to "text/x-vCalendar",
        0x07 to "text/x-vCard",
        0x08 to "text/vnd.wap.wml",
        0x09 to "text/vnd.wap.wmlscript",
        0x0A to "text/vnd.wap.wta-event",
        0x0B to "multipart/*",
        0x0C to "multipart/mixed",
        0x0D to "multipart/form-data",
        0x0E to "multipart/byteranges",
        0x0F to "multipart/alternative",
        0x10 to "application/*",
        0x11 to "application/java-vm",
        0x12 to "application/x-www-form-urlencoded",
        0x13 to "application/x-hdmlc",
        0x14 to "application/vnd.wap.wmlc",
        0x15 to "application/vnd.wap.wmlscriptc",
        0x16 to "application/vnd.wap.wta-eventc",
        0x17 to "application/vnd.wap.uaprof",
        0x18 to "application/vnd.wap.wtls-ca-certificate",
        0x19 to "application/vnd.wap.wtls-user-certificate",
        0x1A to "application/x-x509-ca-cert",
        0x1B to "application/x-x509-user-cert",
        0x1C to "image/*",
        0x1D to "image/gif",
        0x1E to "image/jpeg",
        0x1F to "image/tiff",
        0x20 to "image/png",
        0x21 to "image/vnd.wap.wbmp",
        0x22 to "application/vnd.wap.multipart.*",
        0x23 to "application/vnd.wap.multipart.mixed",
        0x24 to "application/vnd.wap.multipart.form-data",
        0x25 to "application/vnd.wap.multipart.byteranges",
        0x26 to "application/vnd.wap.multipart.alternative",
        0x27 to "application/xml",
        0x28 to "text/xml",
        0x29 to "application/vnd.wap.wbxml",
        0x2A to "application/x-x968-cross-cert",
        0x2B to "application/x-x968-ca-cert",
        0x2C to "application/x-x968-user-cert",
        0x2D to "text/vnd.wap.si",
        0x2E to "application/vnd.wap.sic",
        0x2F to "text/vnd.wap.sl",
        0x30 to "application/vnd.wap.slc",
        0x31 to "text/vnd.wap.co",
        0x32 to "application/vnd.wap.coc",
        0x33 to "application/vnd.wap.multipart.related",
        0x34 to "application/vnd.wap.sia"
    )

    private val CONTENT_TYPE_TO_CODE = WELL_KNOWN_CONTENT_TYPES.entries
        .associate { (k, v) -> v.lowercase(Locale.ROOT) to k }

    private val WELL_KNOWN_CHARSETS = mapOf(
        0x03 to "US-ASCII",
        0x04 to "ISO-8859-1",
        0x6A to "UTF-8",
        0x03E8 to "UTF-16BE",
        0x03EA to "UTF-16BE",
        0x03EB to "UTF-16LE",
        0x03F5 to "UTF-16BE",
        0x03F6 to "UTF-16LE",
        0x03F7 to "UTF-16",
        // Less common IANA MIBenums seen from gateways and other regions.
        0x05 to "ISO-8859-2", 0x06 to "ISO-8859-3", 0x07 to "ISO-8859-4", 0x08 to "ISO-8859-5",
        0x09 to "ISO-8859-6", 0x0A to "ISO-8859-7", 0x0B to "ISO-8859-8", 0x0C to "ISO-8859-9",
        0x11 to "Shift_JIS", 0x12 to "EUC-JP", 0x26 to "EUC-KR", 0x27 to "ISO-2022-JP",
        0x6F to "ISO-8859-15", 0x71 to "GBK", 0x72 to "GB18030", 0x07E9 to "GB2312", 0x07EA to "Big5",
        0x0824 to "KOI8-R", 0x08CA to "windows-1250", 0x08CB to "windows-1251", 0x08CC to "windows-1252",
        0x08CD to "windows-1253", 0x08CE to "windows-1254", 0x08CF to "windows-1255", 0x08D0 to "windows-1256"
    )

    private val CHARSET_NAME_TO_MIB = mapOf(
        "us-ascii" to 0x03,
        "ascii" to 0x03,
        "iso-8859-1" to 0x04,
        "latin1" to 0x04,
        "utf-8" to 0x6A,
        "utf8" to 0x6A,
        "ucs-2" to 0x03E8,
        "utf-16be" to 0x03F5,
        "utf-16le" to 0x03F6,
        "utf-16" to 0x03F7
    )

    internal fun charsetForMibEnum(mibEnum: Int): Charset {
        val name = WELL_KNOWN_CHARSETS[mibEnum] ?: "UTF-8"
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }

    fun encodeSendReq(input: MmsSendReqInput): ByteArray {
        val out = ByteArrayOutputStream()

        // X-Mms-Message-Type: M-Send.req
        out.write(HEADER_MESSAGE_TYPE)
        out.write(MmsPduType.SEND_REQ.code)

        // X-Mms-Transaction-Id
        out.write(HEADER_TRANSACTION_ID)
        writeTextString(out, input.transactionId.ifBlank { "tx_${input.epochSeconds}" })

        // X-Mms-MMS-Version: 1.0 (0x90)
        out.write(HEADER_MMS_VERSION)
        out.write(MMS_VERSION_1_0)

        // Date (long-integer epoch seconds)
        if (input.epochSeconds > 0L) {
            out.write(HEADER_DATE)
            writeLongInteger(out, input.epochSeconds)
        }

        // From
        out.write(HEADER_FROM)
        val cleanFrom = input.fromAddress?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanFrom == null) {
            // Value-length = 1, Insert-address-token = 0x81
            out.write(1)
            out.write(FROM_INSERT_ADDRESS)
        } else {
            val formattedFrom = formatMmsAddress(cleanFrom)
            val fromBytes = ByteArrayOutputStream()
            fromBytes.write(FROM_ADDRESS_PRESENT)
            writeEncodedStringValue(fromBytes, formattedFrom)
            val payload = fromBytes.toByteArray()
            writeValueLength(out, payload.size)
            out.write(payload)
        }

        // To (multiple headers for group MMS)
        input.toAddresses
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { addr ->
                out.write(HEADER_TO)
                writeEncodedStringValue(out, formatMmsAddress(addr))
            }

        // Optional Subject
        input.subject?.trim()?.takeIf { it.isNotEmpty() }?.let { subj ->
            out.write(HEADER_SUBJECT)
            writeEncodedStringValue(out, subj)
        }

        // X-Mms-Delivery-Report
        out.write(HEADER_DELIVERY_REPORT)
        out.write(if (input.deliveryReport) VALUE_YES else VALUE_NO)

        // X-Mms-Read-Report
        out.write(HEADER_READ_REPORT)
        out.write(if (input.readReport) VALUE_YES else VALUE_NO)

        // X-Mms-Message-Class: Personal (placed strictly after HEADER_MESSAGE_TYPE [0..1])
        out.write(HEADER_MESSAGE_CLASS)
        out.write(MESSAGE_CLASS_PERSONAL)

        // Build SMIL presentation + payload parts
        val hasSmilAlready = input.parts.any {
            it.contentType.substringBefore(';').trim().equals("application/smil", ignoreCase = true)
        }
        val allParts = if (hasSmilAlready || input.parts.isEmpty()) {
            input.parts
        } else {
            val smilXml = buildSmilXml(input.parts)
            val smilPart = MmsPart(
                contentType = "application/smil",
                contentId = "<smil>",
                contentLocation = "smil.xml",
                charset = CHARSET_UTF8,
                data = smilXml.toByteArray(Charsets.UTF_8)
            )
            listOf(smilPart) + input.parts
        }

        // Content-Type MUST be the final header before multipart body
        out.write(HEADER_CONTENT_TYPE)
        if (allParts.any {
            it.contentType.substringBefore(';').trim().equals("application/smil", ignoreCase = true)
        }) {
            val ctBytes = ByteArrayOutputStream()
            // application/vnd.wap.multipart.related = 0x33 -> short-int 0xB3
            ctBytes.write(0x33 or 0x80)
            ctBytes.write(PARAM_TYPE_REL)
            writeTextString(ctBytes, "application/smil")
            ctBytes.write(PARAM_START)
            writeTextString(ctBytes, "<smil>")
            val rawCt = ctBytes.toByteArray()
            writeValueLength(out, rawCt.size)
            out.write(rawCt)
        } else {
            // application/vnd.wap.multipart.mixed = 0x23 -> short-int 0xA3
            out.write(0x23 or 0x80)
        }

        // Multipart Body: uintvar count followed by each part
        writeUintvar(out, allParts.size)
        for ((index, part) in allParts.withIndex()) {
            writeMultipartEntry(out, part, index)
        }

        return out.toByteArray()
    }

    fun encodeNotifyRespInd(transactionId: String, status: Int = 0x81): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(HEADER_MESSAGE_TYPE)
        out.write(MmsPduType.NOTIFYRESP_IND.code)
        out.write(HEADER_TRANSACTION_ID)
        writeTextString(out, transactionId.ifBlank { "tx_notify" })
        out.write(HEADER_MMS_VERSION)
        out.write(MMS_VERSION_1_0)
        out.write(HEADER_STATUS)
        out.write(status or 0x80)
        out.write(HEADER_REPORT_ALLOWED)
        out.write(VALUE_YES)
        return out.toByteArray()
    }

    fun encodeAcknowledgeInd(transactionId: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(HEADER_MESSAGE_TYPE)
        out.write(MmsPduType.ACKNOWLEDGE_IND.code)
        out.write(HEADER_TRANSACTION_ID)
        writeTextString(out, transactionId.ifBlank { "tx_ack" })
        out.write(HEADER_MMS_VERSION)
        out.write(MMS_VERSION_1_0)
        return out.toByteArray()
    }

    fun encodeReadRecInd(messageId: String, toAddress: String, epochSeconds: Long): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(HEADER_MESSAGE_TYPE)
        out.write(MmsPduType.READ_REC_IND.code)
        out.write(HEADER_MMS_VERSION)
        out.write(MMS_VERSION_1_2)
        out.write(HEADER_MESSAGE_ID)
        writeTextString(out, messageId)
        out.write(HEADER_TO)
        writeEncodedStringValue(out, formatMmsAddress(toAddress))
        out.write(HEADER_FROM)
        out.write(1)
        out.write(FROM_INSERT_ADDRESS)
        out.write(HEADER_DATE)
        writeLongInteger(out, epochSeconds)
        out.write(HEADER_READ_STATUS)
        out.write(0x80) // Read
        return out.toByteArray()
    }

    fun buildSmilXml(parts: List<MmsPart>): String {
        val nonSmil = parts.filterNot {
            it.contentType.substringBefore(';').trim().equals("application/smil", ignoreCase = true)
        }
        val bodyElements = StringBuilder()
        var hasImage = false
        var hasText = false

        nonSmil.forEachIndexed { idx, part ->
            val src = part.contentLocation?.takeIf { it.isNotBlank() }
                ?: part.fileName?.takeIf { it.isNotBlank() }
                ?: "part_$idx"
            val cleanCid = part.contentId?.trim()?.trim('<', '>')?.trim()?.takeIf { it.isNotEmpty() }
            val cidRef = escapeXmlAttr(cleanCid?.let { "cid:$it" } ?: src)
            val mime = part.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
            when {
                mime.startsWith("image/") -> {
                    hasImage = true
                    bodyElements.append("""<img src="$cidRef" region="Image"/>""")
                }
                mime.startsWith("video/") -> {
                    hasImage = true
                    bodyElements.append("""<video src="$cidRef" region="Image"/>""")
                }
                mime.startsWith("audio/") -> {
                    bodyElements.append("""<audio src="$cidRef"/>""")
                }
                mime == "text/plain" -> {
                    hasText = true
                    bodyElements.append("""<text src="$cidRef" region="Text"/>""")
                }
                else -> {
                    bodyElements.append("""<ref src="$cidRef"/>""")
                }
            }
        }

        val regions = StringBuilder()
        regions.append("""<root-layout width="100%" height="100%"/>""")
        if (hasImage) regions.append("""<region id="Image" width="100%" height="70%" fit="meet"/>""")
        if (hasText) regions.append("""<region id="Text" width="100%" height="30%" fit="scroll"/>""")

        return """<smil><head><layout>$regions</layout></head><body><par dur="5000ms">$bodyElements</par></body></smil>"""
    }

    fun decodePdu(pduBytes: ByteArray): ParsedMmsPdu? {
        if (pduBytes.size < 2) return null
        return runCatching {
            val reader = PduReader(pduBytes)
            var messageType: MmsPduType? = null
            var transactionId: String? = null
            var messageId: String? = null
            var contentLocation: String? = null
            var fromAddress: String? = null
            val toAddresses = mutableListOf<String>()
            val ccAddresses = mutableListOf<String>()
            var subject: String? = null
            var dateEpochSeconds = 0L
            var messageSizeBytes = 0L
            var statusByte: Int? = null
            var responseStatus: Int? = null
            var readReportRequested = false
            var bodyContentType: String? = null

            while (reader.hasRemaining()) {
                val field = reader.readUnsignedByte() ?: break
                when (field) {
                    HEADER_MESSAGE_TYPE -> {
                        val code = reader.readUnsignedByte() ?: return null
                        messageType = MmsPduType.fromCode(code) ?: return null
                    }
                    HEADER_TRANSACTION_ID -> {
                        transactionId = reader.readTextString()
                    }
                    HEADER_MMS_VERSION -> {
                        reader.readUnsignedByte()
                    }
                    HEADER_MESSAGE_ID -> {
                        messageId = reader.readTextString()
                    }
                    HEADER_CONTENT_LOCATION -> {
                        contentLocation = reader.readTextString()
                    }
                    HEADER_DATE -> {
                        dateEpochSeconds = reader.readLongInteger()
                    }
                    HEADER_MESSAGE_SIZE -> {
                        messageSizeBytes = reader.readLongInteger()
                    }
                    HEADER_EXPIRY -> {
                        // Value-length + token + long-integer
                        val len = reader.readValueLength()
                        if (len > 0) reader.skip(len)
                    }
                    HEADER_FROM -> {
                        val len = reader.readValueLength()
                        if (len > 0) {
                            val sub = reader.slice(len)
                            val token = sub.readUnsignedByte()
                            if (token == FROM_ADDRESS_PRESENT && sub.hasRemaining()) {
                                fromAddress = stripMmsAddressSuffix(sub.readEncodedStringValue())
                            }
                        }
                    }
                    HEADER_TO -> {
                        val raw = stripMmsAddressSuffix(reader.readEncodedStringValue())
                        if (raw.isNotEmpty()) toAddresses.add(raw)
                    }
                    HEADER_CC -> {
                        val raw = stripMmsAddressSuffix(reader.readEncodedStringValue())
                        if (raw.isNotEmpty()) ccAddresses.add(raw)
                    }
                    HEADER_BCC -> {
                        reader.readEncodedStringValue()
                    }
                    HEADER_SUBJECT -> {
                        subject = reader.readEncodedStringValue().takeIf { it.isNotEmpty() }
                    }
                    HEADER_DELIVERY_REPORT,
                    HEADER_SENDER_VISIBILITY,
                    HEADER_PRIORITY,
                    HEADER_REPORT_ALLOWED -> {
                        reader.readUnsignedByte()
                    }
                    HEADER_READ_REPORT -> {
                        val v = reader.readUnsignedByte()
                        readReportRequested = (v == VALUE_YES)
                    }
                    HEADER_STATUS -> {
                        statusByte = reader.readUnsignedByte()
                    }
                    HEADER_READ_STATUS -> {
                        statusByte = reader.readUnsignedByte()
                    }
                    HEADER_RESPONSE_STATUS,
                    HEADER_RETRIEVE_STATUS -> {
                        responseStatus = reader.readUnsignedByte()
                    }
                    HEADER_RESPONSE_TEXT,
                    HEADER_RETRIEVE_TEXT -> {
                        reader.readEncodedStringValue()
                    }
                    HEADER_MESSAGE_CLASS -> {
                        val next = reader.peekUnsignedByte() ?: break
                        if (next >= 0x80) reader.readUnsignedByte() else reader.readTextString()
                    }
                    HEADER_CONTENT_TYPE -> {
                        bodyContentType = reader.readContentType().first
                        // Content-Type is the last header before multipart body in SEND_REQ and RETRIEVE_CONF
                        if (messageType == MmsPduType.SEND_REQ || messageType == MmsPduType.RETRIEVE_CONF) {
                            break
                        }
                    }
                    else -> {
                        // Skip unknown well-known header safely
                        val peek = reader.peekUnsignedByte() ?: break
                        when {
                            peek < 31 -> {
                                val len = reader.readValueLength()
                                if (len > 0) reader.skip(len)
                            }
                            peek == 31 -> {
                                reader.readUnsignedByte()
                                val len = reader.readUintvar()
                                if (len > 0) reader.skip(len)
                            }
                            peek in 32..127 -> reader.readTextString()
                            else -> reader.readUnsignedByte()
                        }
                    }
                }
            }

            val resolvedType = messageType ?: return null
            val parts = if ((resolvedType == MmsPduType.SEND_REQ || resolvedType == MmsPduType.RETRIEVE_CONF) &&
                bodyContentType != null &&
                reader.hasRemaining()
            ) {
                readMultipartBody(reader)
            } else {
                emptyList()
            }

            ParsedMmsPdu(
                messageType = resolvedType,
                transactionId = transactionId,
                messageId = messageId,
                contentLocation = contentLocation,
                fromAddress = fromAddress,
                toAddresses = toAddresses,
                ccAddresses = ccAddresses,
                subject = subject,
                dateEpochSeconds = dateEpochSeconds,
                messageSizeBytes = messageSizeBytes,
                statusByte = statusByte,
                responseStatus = responseStatus,
                readReportRequested = readReportRequested,
                parts = parts
            )
        }.getOrNull()
    }

    fun parseSendConfStatus(pduBytes: ByteArray?): Int? {
        if (pduBytes == null || pduBytes.isEmpty()) return null
        val parsed = decodePdu(pduBytes) ?: return null
        if (parsed.messageType != MmsPduType.SEND_CONF) return null
        return parsed.responseStatus
    }

    fun parseSendConfMessageId(pduBytes: ByteArray?): String? {
        if (pduBytes == null || pduBytes.isEmpty()) return null
        val parsed = decodePdu(pduBytes) ?: return null
        if (parsed.messageType != MmsPduType.SEND_CONF) return null
        return parsed.messageId?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun parseDeliveryInd(pduBytes: ByteArray): MmsDeliveryInd? {
        if (pduBytes.isEmpty()) return null
        val parsed = decodePdu(pduBytes) ?: return null
        if (parsed.messageType != MmsPduType.DELIVERY_IND) return null
        val status = parsed.statusByte ?: return null
        return MmsDeliveryInd(
            messageId = parsed.messageId?.trim()?.takeIf { it.isNotEmpty() },
            toAddress = parsed.toAddresses.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() },
            status = status
        )
    }

    fun extractSmilOrderedParts(parts: List<MmsPart>): List<MmsPart> {
        val smilPart = parts.firstOrNull {
            it.contentType.substringBefore(';').trim().equals("application/smil", ignoreCase = true)
        }
        val contentParts = parts.filterNot {
            it.contentType.substringBefore(';').trim().equals("application/smil", ignoreCase = true)
        }
        if (smilPart == null || contentParts.size <= 1) return contentParts

        val smilXml = runCatching { smilPart.data.toString(Charsets.UTF_8) }.getOrNull() ?: return contentParts
        val srcRegex = Regex("""src\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        val ordered = mutableListOf<MmsPart>()
        val remaining = contentParts.toMutableList()

        for (match in srcRegex.findAll(smilXml)) {
            val rawRef = unescapeXmlAttr(match.groupValues[1].trim())
            val cidClean = rawRef.removePrefix("cid:").trim('<', '>').trim()
            val foundIdx = remaining.indexOfFirst { part ->
                val pCid = part.contentId?.trim()?.trim('<', '>')?.trim()?.takeIf { it.isNotEmpty() }
                val pLoc = part.contentLocation
                val pFile = part.fileName
                (pCid != null && pCid == cidClean) || pLoc == rawRef || (cidClean.isNotEmpty() && pLoc == cidClean) || pFile == rawRef
            }
            if (foundIdx >= 0) {
                ordered.add(remaining.removeAt(foundIdx))
            }
        }
        ordered.addAll(remaining)
        return ordered
    }

    private fun writeMultipartEntry(out: ByteArrayOutputStream, part: MmsPart, index: Int) {
        val headerBytes = ByteArrayOutputStream()
        writeContentType(headerBytes, part)

        part.contentId?.trim()?.trim('<', '>')?.trim()?.takeIf { it.isNotEmpty() }?.let { cid ->
            headerBytes.write(PART_HEADER_CONTENT_ID)
            writeQuotedString(headerBytes, "<$cid>")
        }

        val rawLoc = part.contentLocation?.trim()?.takeIf { it.isNotEmpty() }
            ?: part.fileName?.trim()?.takeIf { it.isNotEmpty() }
        val loc = sanitizeContentLocation(rawLoc, part.contentType, index)
        headerBytes.write(PART_HEADER_CONTENT_LOCATION)
        writeTextString(headerBytes, loc)

        val headersRaw = headerBytes.toByteArray()
        writeUintvar(out, headersRaw.size)
        writeUintvar(out, part.data.size)
        out.write(headersRaw)
        out.write(part.data)
    }

    private fun writeContentType(out: ByteArrayOutputStream, part: MmsPart) {
        val cleanMime = part.contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
            .ifEmpty { "application/octet-stream" }
        val knownCode = CONTENT_TYPE_TO_CODE[cleanMime]
        val hasParams = cleanMime.startsWith("text/") || !part.fileName.isNullOrBlank()

        if (!hasParams) {
            if (knownCode != null) {
                out.write(knownCode or 0x80)
            } else {
                writeTextString(out, cleanMime)
            }
            return
        }

        val buf = ByteArrayOutputStream()
        if (knownCode != null) {
            buf.write(knownCode or 0x80)
        } else {
            writeTextString(buf, cleanMime)
        }

        if (cleanMime.startsWith("text/")) {
            buf.write(PARAM_CHARSET)
            if (part.charset in 0..127) {
                buf.write(part.charset or 0x80)
            } else {
                writeLongInteger(buf, part.charset.toLong())
            }
        }

        part.fileName?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            buf.write(PARAM_NAME)
            writeTextString(buf, sanitizeContentLocation(name, cleanMime, 0))
        }

        val raw = buf.toByteArray()
        writeValueLength(out, raw.size)
        out.write(raw)
    }

    private fun readMultipartBody(reader: PduReader): List<MmsPart> {
        val count = reader.readUintvar()
        if (count < 0) {
            throw IllegalArgumentException("Negative multipart part count: $count")
        }
        val maxPossible = (reader.remaining() / 2).coerceAtMost(1024)
        if (count > maxPossible) {
            throw IllegalArgumentException("Multipart part count $count exceeds remaining payload (${reader.remaining()} bytes)")
        }
        val parts = ArrayList<MmsPart>(count)

        repeat(count) {
            if (!reader.hasRemaining()) {
                throw IllegalArgumentException("Truncated multipart body before part $it")
            }
            val headersLen = reader.readUintvar()
            val dataLen = reader.readUintvar()
            if (headersLen <= 0 || dataLen < 0) {
                throw IllegalArgumentException("Invalid multipart part lengths: headers=$headersLen data=$dataLen")
            }
            if (headersLen.toLong() + dataLen.toLong() > reader.remaining().toLong()) {
                throw IllegalArgumentException("Truncated multipart part: need ${headersLen.toLong() + dataLen.toLong()}, remaining ${reader.remaining()}")
            }

            val headerReader = reader.slice(headersLen)
            val (contentType, params) = headerReader.readContentType()
            var contentId: String? = null
            var contentLocation: String? = null

            while (headerReader.hasRemaining()) {
                val hdr = headerReader.readUnsignedByte() ?: break
                when (hdr) {
                    PART_HEADER_CONTENT_ID -> {
                        contentId = headerReader.readTextString().trim('"', '<', '>').trim().takeIf { it.isNotEmpty() }
                    }
                    PART_HEADER_CONTENT_LOCATION -> {
                        contentLocation = headerReader.readTextString()
                    }
                    else -> {
                        val peek = headerReader.peekUnsignedByte() ?: break
                        if (peek < 31) {
                            val len = headerReader.readValueLength()
                            if (len > 0) headerReader.skip(len)
                        } else if (peek == 31) {
                            headerReader.readUnsignedByte()
                            val len = headerReader.readUintvar()
                            if (len > 0) headerReader.skip(len)
                        } else if (peek in 32..127) {
                            headerReader.readTextString()
                        } else {
                            headerReader.readUnsignedByte()
                        }
                    }
                }
            }

            val data = reader.readBytes(dataLen)
            val fileName = params["name"] ?: params["filename"] ?: contentLocation
            val charset = params["charset"]?.toIntOrNull() ?: CHARSET_UTF8

            parts.add(
                MmsPart(
                    contentType = contentType,
                    contentId = contentId,
                    contentLocation = contentLocation,
                    fileName = fileName,
                    charset = charset,
                    data = data
                )
            )
        }
        return parts
    }

    internal fun normalizeRecipientForPlmn(raw: String): String {
        var cleaned = raw.trim()
        if (cleaned.startsWith("tel:", ignoreCase = true)) {
            cleaned = cleaned.substring(4).trim()
        }
        val typeIdx = cleaned.indexOf("/TYPE=", ignoreCase = true)
        if (typeIdx >= 0) {
            cleaned = cleaned.substring(0, typeIdx).trim()
        }
        if (cleaned.contains('@')) return cleaned
        val hasLetters = cleaned.any { it.isLetter() }
        if (hasLetters) {
            return cleaned.filterNot { it.isWhitespace() }
        }
        val hasLeadingPlus = cleaned.startsWith("+")
        val digits = cleaned.filter { it in '0'..'9' }
        return if (digits.isNotEmpty()) {
            if (hasLeadingPlus) "+$digits" else digits
        } else {
            cleaned.filterNot { it.isWhitespace() }
        }
    }

    internal fun sanitizeContentLocation(name: String?, contentType: String, index: Int): String {
        val ext = when (contentType.substringBefore(';').trim().lowercase(Locale.ROOT)) {
            "application/smil" -> "xml"
            "text/plain" -> "txt"
            "text/x-vcard", "text/vcard" -> "vcf"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "video/mp4" -> "mp4"
            "video/3gpp" -> "3gp"
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/aac" -> "aac"
            "audio/amr" -> "amr"
            "audio/ogg" -> "ogg"
            "application/pdf" -> "pdf"
            else -> "bin"
        }
        val raw = name?.trim()?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
        val asciiOnly = raw.map { ch ->
            if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-') {
                ch
            } else {
                '_'
            }
        }.joinToString("").trim('.', '_').take(64)
        return asciiOnly.ifEmpty { "part_$index.$ext" }
    }

    private fun formatMmsAddress(address: String): String {
        // sip:+91...@ims... (RCS-bridged threads) must go out as a phone number, not as an e-mail address.
        val trimmed = PhoneAndSenderNormalizer.unwrapTransportAddress(address).ifBlank { address.trim() }.trim()
        if (trimmed.contains("/TYPE=", ignoreCase = true) || trimmed.contains('@')) {
            return trimmed
        }
        val normalized = normalizeRecipientForPlmn(trimmed)
        if (normalized.contains('@')) return normalized
        return "$normalized/TYPE=PLMN"
    }

    private fun stripMmsAddressSuffix(address: String): String {
        val idx = address.indexOf("/TYPE=", ignoreCase = true)
        return (if (idx >= 0) address.substring(0, idx) else address).trim()
    }

    private fun writeTextString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) >= 0x80) {
            out.write(0x7F) // Quote prefix for text-string starting >= 0x80
        }
        out.write(bytes)
        out.write(0)
    }

    private fun writeQuotedString(out: ByteArrayOutputStream, text: String) {
        out.write('"'.code)
        out.write(text.toByteArray(Charsets.UTF_8))
        out.write(0)
    }

    private fun writeEncodedStringValue(out: ByteArrayOutputStream, text: String) {
        val utf8Bytes = text.toByteArray(Charsets.UTF_8)
        val hasNonAscii = utf8Bytes.any { (it.toInt() and 0x80) != 0 }
        if (!hasNonAscii) {
            writeTextString(out, text)
            return
        }
        // Value-length + Charset(UTF-8 = 0x6A -> short-int 0xEA) + Text-string
        val payload = ByteArrayOutputStream()
        payload.write(CHARSET_UTF8 or 0x80)
        writeTextString(payload, text)
        val raw = payload.toByteArray()
        writeValueLength(out, raw.size)
        out.write(raw)
    }

    private fun writeLongInteger(out: ByteArrayOutputStream, value: Long) {
        val safeValue = value.coerceAtLeast(0L)
        if (safeValue == 0L) {
            out.write(1)
            out.write(0)
            return
        }
        val bytes = mutableListOf<Int>()
        var remaining = safeValue
        while (remaining > 0L) {
            bytes.add((remaining and 0xFFL).toInt())
            remaining = remaining ushr 8
        }
        out.write(bytes.size)
        for (i in bytes.indices.reversed()) {
            out.write(bytes[i])
        }
    }

    private fun writeValueLength(out: ByteArrayOutputStream, length: Int) {
        if (length <= 30) {
            out.write(length)
        } else {
            out.write(31)
            writeUintvar(out, length)
        }
    }

    private fun writeUintvar(out: ByteArrayOutputStream, value: Int) {
        var v = value.coerceAtLeast(0)
        val chunks = IntArray(5)
        var count = 0
        do {
            chunks[count++] = v and 0x7F
            v = v ushr 7
        } while (v > 0 && count < 5)

        for (i in (count - 1) downTo 0) {
            val b = chunks[i] or if (i > 0) 0x80 else 0
            out.write(b)
        }
    }

    private fun escapeXmlAttr(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun unescapeXmlAttr(escaped: String): String {
        return escaped
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    private val RFC2047_ADJACENT_WS_REGEX = Regex("""(?<=\?=)\s+(?==\?)""")
    private val RFC2047_WORD_REGEX = Regex("""=\?([^?\s]+)\?([BbQq])\?([^?]*)\?=""")

    private fun decodeRfc2047Words(input: String): String {
        if (!input.contains("=?")) return input
        val normalized = RFC2047_ADJACENT_WS_REGEX.replace(input, "")
        return RFC2047_WORD_REGEX.replace(normalized) { match ->
            val charsetName = match.groupValues[1].trim()
            val encoding = match.groupValues[2].uppercase(Locale.ROOT)
            val payload = match.groupValues[3]
            val charset = runCatching { Charset.forName(charsetName) }.getOrDefault(Charsets.UTF_8)
            val decodedBytes = when (encoding) {
                "B" -> decodeBase64Pure(payload)
                "Q" -> decodeRfc2047QBytes(payload)
                else -> null
            }
            if (decodedBytes != null) {
                runCatching { String(decodedBytes, charset) }.getOrElse { match.value }
            } else {
                match.value
            }
        }
    }

    private fun decodeRfc2047QBytes(payload: String): ByteArray {
        val out = ByteArrayOutputStream(payload.length)
        var i = 0
        while (i < payload.length) {
            val c = payload[i]
            if (c == '_') {
                out.write(' '.code)
                i++
            } else if (c == '=' && i + 2 < payload.length) {
                val hi = Character.digit(payload[i + 1], 16)
                val lo = Character.digit(payload[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                } else {
                    out.write(c.code)
                    i++
                }
            } else {
                out.write(c.code)
                i++
            }
        }
        return out.toByteArray()
    }

    private fun decodeBase64Pure(input: String): ByteArray? {
        val clean = input.filterNot { it.isWhitespace() }
        if (clean.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream((clean.length * 3) / 4)
        var acc = 0
        var bits = 0
        for (ch in clean) {
            if (ch == '=') break
            val v = when (ch) {
                in 'A'..'Z' -> ch.code - 'A'.code
                in 'a'..'z' -> ch.code - 'a'.code + 26
                in '0'..'9' -> ch.code - '0'.code + 52
                '+' -> 62
                '/' -> 63
                else -> return null
            }
            acc = (acc shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((acc ushr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    private class PduReader(
        private val data: ByteArray,
        private var pos: Int = 0,
        private val limit: Int = data.size
    ) {
        fun remaining(): Int = (limit - pos).coerceAtLeast(0)

        fun hasRemaining(): Boolean = pos < limit

        fun peekUnsignedByte(): Int? = if (pos < limit) data[pos].toInt() and 0xFF else null

        fun readUnsignedByte(): Int? = if (pos < limit) data[pos++].toInt() and 0xFF else null

        fun skip(count: Int) {
            if (count < 0 || count > remaining()) {
                throw IllegalArgumentException("Skip count $count out of bounds (remaining=${remaining()})")
            }
            pos += count
        }

        fun slice(length: Int): PduReader {
            if (length < 0 || length > remaining()) {
                throw IllegalArgumentException("Slice length $length out of bounds (remaining=${remaining()})")
            }
            val start = pos
            pos += length
            return PduReader(data, start, start + length)
        }

        fun readBytes(length: Int): ByteArray {
            if (length < 0 || length > remaining()) {
                throw IllegalArgumentException("Read length $length out of bounds (remaining=${remaining()})")
            }
            val copy = data.copyOfRange(pos, pos + length)
            pos += length
            return copy
        }

        fun readUintvar(): Int {
            var result = 0L
            var count = 0
            while (true) {
                val b = readUnsignedByte()
                    ?: throw IllegalArgumentException("Unexpected EOF in uintvar")
                result = (result shl 7) or (b and 0x7F).toLong()
                count++
                if (result > Int.MAX_VALUE.toLong()) {
                    throw IllegalArgumentException("Uintvar overflows 32-bit signed Int")
                }
                if ((b and 0x80) == 0) break
                if (count >= 5) {
                    throw IllegalArgumentException("Uintvar exceeds maximum 5 octets")
                }
            }
            return result.toInt()
        }

        fun readValueLength(): Int {
            val first = readUnsignedByte()
                ?: throw IllegalArgumentException("Unexpected EOF in Value-length")
            return when {
                first <= 30 -> first
                first == 31 -> readUintvar()
                else -> throw IllegalArgumentException("Invalid Value-length octet: $first")
            }
        }

        fun readLongInteger(): Long {
            val len = readUnsignedByte()
                ?: throw IllegalArgumentException("Unexpected EOF in Long-integer")
            if (len !in 0..8) {
                throw IllegalArgumentException("Invalid Long-integer length: $len")
            }
            if (remaining() < len) {
                throw IllegalArgumentException("Truncated Long-integer (need $len, remaining ${remaining()})")
            }
            var result = 0L
            repeat(len) {
                val b = data[pos++].toInt() and 0xFF
                result = (result shl 8) or b.toLong()
            }
            return result
        }

        fun readTextString(charset: Charset = Charsets.UTF_8): String {
            if (pos >= limit) return ""
            val isUtf16 = charset == Charsets.UTF_16 ||
                charset == Charsets.UTF_16BE ||
                charset == Charsets.UTF_16LE
            if (!isUtf16) {
                // Only the 0x7F Quote is a Text-string prefix; a leading '"' is real text ("Hi" there). Quoted
                // strings (Content-ID) trim their quotes at the call site.
                val first = data[pos].toInt() and 0xFF
                if (first == 0x7F) {
                    pos++
                }
                val start = pos
                while (pos < limit && data[pos] != 0.toByte()) {
                    pos++
                }
                val end = pos
                if (pos < limit && data[pos] == 0.toByte()) {
                    pos++
                }
                return if (end > start) String(data, start, end - start, charset) else ""
            }

            if ((data[pos].toInt() and 0xFF) == 0x7F && pos + 2 < limit) {
                val b1 = data[pos + 1].toInt() and 0xFF
                val b2 = data[pos + 2].toInt() and 0xFF
                if ((b1 == 0xFE && b2 == 0xFF) || (b1 == 0xFF && b2 == 0xFE)) {
                    pos++
                }
            }

            val start = pos
            while (pos + 1 < limit) {
                if (data[pos] == 0.toByte() && data[pos + 1] == 0.toByte()) {
                    break
                }
                pos += 2
            }
            val end = if (pos + 1 >= limit && pos < limit && data[pos] == 0.toByte()) {
                pos++
                pos - 1
            } else if (pos + 1 >= limit && pos < limit) {
                pos = limit
                limit
            } else {
                pos
            }
            if (pos + 1 < limit && data[pos] == 0.toByte() && data[pos + 1] == 0.toByte()) {
                pos += 2
            }

            val evenLen = (end - start) and 1.inv()
            if (evenLen <= 0) return ""
            var decodeStart = start
            var decodeLen = evenLen
            var effectiveCharset = charset
            val b0 = data[decodeStart].toInt() and 0xFF
            val b1 = data[decodeStart + 1].toInt() and 0xFF
            if (b0 == 0xFE && b1 == 0xFF) {
                effectiveCharset = Charsets.UTF_16BE
                decodeStart += 2
                decodeLen -= 2
            } else if (b0 == 0xFF && b1 == 0xFE) {
                effectiveCharset = Charsets.UTF_16LE
                decodeStart += 2
                decodeLen -= 2
            }
            return if (decodeLen > 0) String(data, decodeStart, decodeLen, effectiveCharset) else ""
        }

        fun readEncodedStringValue(): String {
            val peek = peekUnsignedByte() ?: return ""
            if (peek >= 32) {
                return decodeRfc2047Words(readTextString())
            }
            val len = readValueLength()
            if (len <= 0) return ""
            val sub = slice(len)
            val charsetToken = sub.peekUnsignedByte() ?: return ""
            val charset = if (charsetToken >= 0x80) {
                val mib = (sub.readUnsignedByte() ?: 0xEA) and 0x7F
                resolveCharset(mib)
            } else if (charsetToken < 31) {
                val intVal = sub.readIntegerValue()
                resolveCharset(intVal)
            } else {
                Charsets.UTF_8
            }
            return decodeRfc2047Words(sub.readTextString(charset))
        }

        fun readIntegerValue(): Int {
            val peek = peekUnsignedByte()
                ?: throw IllegalArgumentException("Unexpected EOF in Integer-value")
            return when {
                peek >= 0x80 -> (readUnsignedByte() ?: 0x80) and 0x7F
                peek in 0..30 -> readLongInteger().toInt()
                else -> throw IllegalArgumentException("Invalid Integer-value prefix: $peek")
            }
        }

        fun readContentType(): Pair<String, Map<String, String>> {
            val peek = peekUnsignedByte() ?: return "application/octet-stream" to emptyMap()
            return when {
                peek >= 0x80 -> {
                    val code = (readUnsignedByte() ?: 0x80) and 0x7F
                    val mime = WELL_KNOWN_CONTENT_TYPES[code] ?: "application/octet-stream"
                    mime to emptyMap()
                }
                peek in 32..127 -> {
                    val mime = readTextString().ifBlank { "application/octet-stream" }
                    mime to emptyMap()
                }
                else -> {
                    val len = readValueLength()
                    val sub = slice(len)
                    val first = sub.peekUnsignedByte() ?: return "application/octet-stream" to emptyMap()
                    val mime = if (first >= 0x80) {
                        val code = (sub.readUnsignedByte() ?: 0x80) and 0x7F
                        WELL_KNOWN_CONTENT_TYPES[code] ?: "application/octet-stream"
                    } else {
                        sub.readTextString().ifBlank { "application/octet-stream" }
                    }
                    val params = mutableMapOf<String, String>()
                    while (sub.hasRemaining()) {
                        val pPeek = sub.peekUnsignedByte() ?: break
                        if (pPeek >= 0x80) {
                            val p = sub.readUnsignedByte() ?: break
                            when (p and 0x7F) {
                                (PARAM_CHARSET and 0x7F) -> parseCharsetParam(sub, params)
                                (PARAM_NAME and 0x7F) -> params["name"] = decodeRfc2047Words(sub.readTextString())
                                (PARAM_FILENAME and 0x7F) -> params["filename"] = decodeRfc2047Words(sub.readTextString())
                                else -> skipParamValue(sub)
                            }
                        } else if (pPeek in 32..127) {
                            val paramName = sub.readTextString().trim().lowercase(Locale.ROOT)
                            if (!sub.hasRemaining()) break
                            when (paramName) {
                                "charset" -> parseCharsetParam(sub, params)
                                "name" -> params["name"] = decodeRfc2047Words(sub.readTextString())
                                "filename" -> params["filename"] = decodeRfc2047Words(sub.readTextString())
                                else -> skipParamValue(sub)
                            }
                        } else {
                            break
                        }
                    }
                    mime to params
                }
            }
        }

        private fun parseCharsetParam(sub: PduReader, params: MutableMap<String, String>) {
            val vPeek = sub.peekUnsignedByte() ?: return
            if (vPeek in 32..127) {
                val csName = sub.readTextString().trim()
                val mib = CHARSET_NAME_TO_MIB[csName.lowercase(Locale.ROOT)]
                if (mib != null) {
                    params["charset"] = mib.toString()
                }
            } else {
                params["charset"] = sub.readIntegerValue().toString()
            }
        }

        private fun skipParamValue(sub: PduReader) {
            val vPeek = sub.peekUnsignedByte() ?: return
            when {
                vPeek in 32..127 -> sub.readTextString()
                vPeek >= 0x80 -> sub.readUnsignedByte()
                else -> {
                    val vLen = sub.readValueLength()
                    if (vLen > 0) sub.skip(vLen)
                }
            }
        }

        private fun resolveCharset(mibEnum: Int): Charset = charsetForMibEnum(mibEnum)
    }
}

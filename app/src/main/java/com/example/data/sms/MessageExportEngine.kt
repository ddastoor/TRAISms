package com.example.data.sms

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.db.SmsCategory
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SmartEntityExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExportFormat(val extension: String, val mimeType: String) {
    PDF("pdf", "application/pdf"),
    CSV("csv", "text/csv"),
    TXT("txt", "text/plain")
}

data class ExportableMessage(
    val id: Long,
    val timestampMillis: Long,
    val rawAddress: String,
    val contactName: String?,
    val nickname: String?,
    val category: SmsCategory,
    val isIncoming: Boolean,
    val extractedOtp: String?,
    val body: String,
    val mmsSubject: String? = null
)

/**
 * 100% offline export engine generating PDF transcripts, RFC-4180 CSVs (with formula-injection
 * neutralization), and readable TXT transcripts for SAF saving or FileProvider sharing.
 */
object MessageExportEngine {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_X = 40f
    private const val TOP_Y = 48f
    private const val BOTTOM_Y = 800f
    private const val STALE_EXPORT_TTL_MILLIS = 24L * 60L * 60L * 1000L

    private val plainE164Regex = Regex("^\\+[0-9]{7,15}$")

    fun buildSuggestedFileName(
        prefix: String,
        format: ExportFormat,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val safePrefix = prefix
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifEmpty { "traisms_export" }
            .take(48)
        val ts = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(nowMillis))
        return "${safePrefix}_$ts.${format.extension}"
    }

    fun sanitizeCsvCell(value: String, allowPlainE164Phone: Boolean = false): String {
        if (value.isEmpty()) return ""
        if (allowPlainE164Phone && plainE164Regex.matches(value)) {
            return value
        }
        val firstChar = value.first()
        val trimmedFirst = value.trimStart().firstOrNull()
        val isDangerous = firstChar == '=' ||
            firstChar == '+' ||
            firstChar == '-' ||
            firstChar == '@' ||
            firstChar == '\t' ||
            firstChar == '\r' ||
            trimmedFirst == '=' ||
            trimmedFirst == '+' ||
            trimmedFirst == '-' ||
            trimmedFirst == '@'
        return if (isDangerous) "'$value" else value
    }

    fun escapeAndQuoteCsvField(rawSanitized: String): String {
        val needsQuotes = rawSanitized.contains(',') ||
            rawSanitized.contains('"') ||
            rawSanitized.contains('\n') ||
            rawSanitized.contains('\r')
        return if (needsQuotes) {
            "\"${rawSanitized.replace("\"", "\"\"")}\""
        } else {
            rawSanitized
        }
    }

    fun exportToCsv(
        messages: List<ExportableMessage>,
        outputStream: OutputStream
    ) {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        val writer = outputStream.bufferedWriter(Charsets.UTF_8)
        writer.write("timestamp_millis,iso_datetime,sender,nickname,category,direction,extracted_amount,extracted_otp,body\r\n")
        for (msg in messages) {
            val senderRaw = msg.contactName?.takeIf { it.isNotBlank() }
                ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress)
            val fullBody = buildString {
                if (!msg.mmsSubject.isNullOrBlank()) {
                    append("[Subject: ")
                    append(msg.mmsSubject)
                    append("] ")
                }
                append(msg.body)
            }
            val extractedAmount = SmartEntityExtractor.extractPrimaryAmount(msg.body).orEmpty()
            val cells = listOf(
                msg.timestampMillis.toString(),
                isoFormatter.format(Date(msg.timestampMillis)),
                sanitizeCsvCell(senderRaw, allowPlainE164Phone = true),
                sanitizeCsvCell(msg.nickname.orEmpty()),
                sanitizeCsvCell(msg.category.name),
                if (msg.isIncoming) "INCOMING" else "OUTGOING",
                sanitizeCsvCell(extractedAmount),
                sanitizeCsvCell(msg.extractedOtp.orEmpty()),
                sanitizeCsvCell(fullBody)
            )
            writer.write(cells.joinToString(",") { escapeAndQuoteCsvField(it) })
            writer.write("\r\n")
        }
        writer.flush()
    }

    fun exportToTxt(
        title: String,
        messages: List<ExportableMessage>,
        outputStream: OutputStream,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val dtFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val writer = outputStream.bufferedWriter(Charsets.UTF_8)
        writer.write("$title\n")
        writer.write("Generated: ${dtFormatter.format(Date(nowMillis))} • Total messages: ${messages.size}\n")
        writer.write("=".repeat(64) + "\n\n")
        for (msg in messages) {
            val sender = msg.nickname?.takeIf { it.isNotBlank() }?.let { nick ->
                val raw = msg.contactName?.takeIf { it.isNotBlank() } ?: msg.rawAddress
                "$nick ($raw)"
            } ?: msg.contactName?.takeIf { it.isNotBlank() }
            ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress)
            val direction = if (msg.isIncoming) "IN" else "OUT"
            val amount = SmartEntityExtractor.extractPrimaryAmount(msg.body)
            writer.write("[${dtFormatter.format(Date(msg.timestampMillis))}] [$direction] $sender • ${msg.category.title}\n")
            if (!msg.mmsSubject.isNullOrBlank()) {
                writer.write("Subject: ${msg.mmsSubject}\n")
            }
            if (!amount.isNullOrBlank()) {
                writer.write("Amount: $amount\n")
            }
            if (!msg.extractedOtp.isNullOrBlank()) {
                writer.write("OTP: ${msg.extractedOtp}\n")
            }
            writer.write("${msg.body}\n")
            writer.write("-".repeat(48) + "\n")
        }
        writer.flush()
    }

    fun exportToPdf(
        title: String,
        messages: List<ExportableMessage>,
        outputStream: OutputStream,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val lines = buildPdfDocumentLines(title, messages, nowMillis)
        val androidPdfBytes = runCatching {
            val doc = PdfDocument()
            try {
                val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.BLACK
                    textSize = 14f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                }
                val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.DKGRAY
                    textSize = 10f
                    typeface = Typeface.MONOSPACE
                }
                val linesPerPage = 48
                val pageChunks = lines.chunked(linesPerPage).ifEmpty { listOf(listOf(title)) }
                pageChunks.forEachIndexed { idx, chunk ->
                    val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, idx + 1).create()
                    val page = doc.startPage(pageInfo)
                    var y = TOP_Y
                    chunk.forEachIndexed { lineIdx, line ->
                        val paint = if (idx == 0 && lineIdx == 0) titlePaint else bodyPaint
                        page.canvas.drawText(line, MARGIN_X, y, paint)
                        y += if (idx == 0 && lineIdx == 0) 22f else 15f
                        if (y > BOTTOM_Y) return@forEachIndexed
                    }
                    doc.finishPage(page)
                }
                ByteArrayOutputStream().use { buffer ->
                    doc.writeTo(buffer)
                    buffer.toByteArray()
                }
            } finally {
                runCatching { doc.close() }
            }
        }.getOrNull()

        val validAndroidPdf = androidPdfBytes?.takeIf { bytes ->
            if (bytes.size < 64) return@takeIf false
            val text = String(bytes, Charsets.ISO_8859_1)
            text.startsWith("%PDF-") && text.contains("%%EOF")
        }

        val finalBytes = validAndroidPdf ?: buildStandardsCompliantPdfBytes(lines)
        outputStream.write(finalBytes)
        outputStream.flush()
    }

    private fun buildPdfDocumentLines(
        title: String,
        messages: List<ExportableMessage>,
        nowMillis: Long
    ): List<String> {
        val dtFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val out = ArrayList<String>()
        out.add(title)
        out.add("Generated: ${dtFormatter.format(Date(nowMillis))} | Messages: ${messages.size}")
        val amounts = messages.mapNotNull { SmartEntityExtractor.extractPrimaryAmount(it.body) }
        if (amounts.isNotEmpty()) {
            out.add("Detected Amounts (${amounts.size}): ${amounts.take(6).joinToString(", ")}")
        }
        out.add("-".repeat(76))
        if (messages.isEmpty()) {
            out.add("No messages matched this export.")
            return out
        }
        for (msg in messages) {
            val sender = msg.nickname?.takeIf { it.isNotBlank() }?.let { "$it (${msg.rawAddress})" }
                ?: msg.contactName?.takeIf { it.isNotBlank() }
                ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress)
            val dir = if (msg.isIncoming) "IN" else "OUT"
            val amountTag = SmartEntityExtractor.extractPrimaryAmount(msg.body)?.let { " | Amt: $it" }.orEmpty()
            val otpTag = msg.extractedOtp?.takeIf { it.isNotBlank() }?.let { " | OTP: $it" }.orEmpty()
            out.add("${dtFormatter.format(Date(msg.timestampMillis))} [$dir] $sender (${msg.category.title})$amountTag$otpTag")
            val bodyText = buildString {
                if (!msg.mmsSubject.isNullOrBlank()) append("Subject: ${msg.mmsSubject} — ")
                append(msg.body)
            }
            for (paragraph in bodyText.replace("\r\n", "\n").split('\n')) {
                wrapLine(paragraph, 76).forEach { wrapped ->
                    out.add("  $wrapped")
                }
            }
            out.add("")
        }
        return out
    }

    private fun wrapLine(text: String, maxChars: Int): List<String> {
        val trimmed = text.trimEnd()
        if (trimmed.length <= maxChars) return listOf(trimmed)
        val lines = ArrayList<String>()
        var idx = 0
        while (idx < trimmed.length) {
            val end = (idx + maxChars).coerceAtMost(trimmed.length)
            lines.add(trimmed.substring(idx, end))
            idx = end
        }
        return lines
    }

    /**
     * Pure-Kotlin multi-page `%PDF-1.4` writer ensuring standards-compliant PDF output
     * even in JVM/Robolectric test environments where Android `PdfDocument` is a no-op shadow.
     */
    private fun buildStandardsCompliantPdfBytes(lines: List<String>): ByteArray {
        val linesPerPage = 48
        val pageChunks = lines.chunked(linesPerPage).ifEmpty { listOf(listOf("TRAISms Export")) }
        val pageCount = pageChunks.size

        // Object layout:
        // 1: Catalog, 2: Pages, 3: Font (/Helvetica)
        // For each page i in 0 until pageCount:
        //   pageObjId = 4 + i * 2
        //   contentObjId = 5 + i * 2
        val fontObjId = 3
        val pageObjIds = (0 until pageCount).map { 4 + it * 2 }
        val totalObjects = 3 + pageCount * 2

        val bodyObjects = ArrayList<Pair<Int, ByteArray>>(totalObjects)
        bodyObjects.add(1 to "<< /Type /Catalog /Pages 2 0 R >>".toByteArray(Charsets.US_ASCII))
        val kidsStr = pageObjIds.joinToString(" ") { "$it 0 R" }
        bodyObjects.add(2 to "<< /Type /Pages /Kids [ $kidsStr ] /Count $pageCount >>".toByteArray(Charsets.US_ASCII))
        bodyObjects.add(fontObjId to "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>".toByteArray(Charsets.US_ASCII))

        pageChunks.forEachIndexed { idx, chunk ->
            val pageObjId = 4 + idx * 2
            val contentObjId = 5 + idx * 2
            val streamBuilder = StringBuilder()
            streamBuilder.append("BT\n/F1 10 Tf\n")
            var y = 792
            for (line in chunk) {
                val safeText = escapePdfLiteral(toAsciiSafe(line))
                streamBuilder.append("1 0 0 1 40 $y Tm ($safeText) Tj\n")
                y -= 15
            }
            streamBuilder.append("ET\n")
            val streamBytes = streamBuilder.toString().toByteArray(Charsets.US_ASCII)
            val contentBytes = ByteArrayOutputStream().apply {
                write("<< /Length ${streamBytes.size} >>\nstream\n".toByteArray(Charsets.US_ASCII))
                write(streamBytes)
                write("endstream".toByteArray(Charsets.US_ASCII))
            }.toByteArray()
            val pageDict = "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 $fontObjId 0 R >> >> /Contents $contentObjId 0 R >>"
            bodyObjects.add(pageObjId to pageDict.toByteArray(Charsets.US_ASCII))
            bodyObjects.add(contentObjId to contentBytes)
        }

        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n".toByteArray(Charsets.US_ASCII))
        val offsets = IntArray(totalObjects + 1)
        for ((objId, content) in bodyObjects) {
            offsets[objId] = out.size()
            out.write("$objId 0 obj\n".toByteArray(Charsets.US_ASCII))
            out.write(content)
            out.write("\nendobj\n".toByteArray(Charsets.US_ASCII))
        }

        val xrefOffset = out.size()
        out.write("xref\n0 ${totalObjects + 1}\n".toByteArray(Charsets.US_ASCII))
        out.write("0000000000 65535 f \n".toByteArray(Charsets.US_ASCII))
        for (objId in 1..totalObjects) {
            out.write(String.format(Locale.US, "%010d 00000 n \n", offsets[objId]).toByteArray(Charsets.US_ASCII))
        }
        out.write("trailer\n<< /Size ${totalObjects + 1} /Root 1 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n".toByteArray(Charsets.US_ASCII))
        return out.toByteArray()
    }

    private fun toAsciiSafe(input: String): String {
        val replaced = input
            .replace("\u20B9", "INR ")
            .replace("\u2022", "-")
            .replace("\u2014", "--")
        val sb = StringBuilder(replaced.length)
        for (ch in replaced) {
            if (ch.code in 32..126) sb.append(ch) else sb.append('?')
        }
        return sb.toString()
    }

    private fun escapePdfLiteral(ascii: String): String {
        val sb = StringBuilder(ascii.length)
        for (ch in ascii) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '(' -> sb.append("\\(")
                ')' -> sb.append("\\)")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun writeExportToUri(
        context: Context,
        targetUri: Uri,
        format: ExportFormat,
        title: String,
        messages: List<ExportableMessage>
    ): Result<Int> = runCatching {
        val out = runCatching {
            context.contentResolver.openOutputStream(targetUri, "wt")
        }.getOrNull()
            ?: context.contentResolver.openOutputStream(targetUri)
            ?: throw IllegalStateException("Unable to open export destination.")
        out.use { stream ->
            when (format) {
                ExportFormat.PDF -> exportToPdf(title, messages, stream)
                ExportFormat.CSV -> exportToCsv(messages, stream)
                ExportFormat.TXT -> exportToTxt(title, messages, stream)
            }
        }
        messages.size
    }

    fun stageExportForShare(
        context: Context,
        format: ExportFormat,
        fileNamePrefix: String,
        title: String,
        messages: List<ExportableMessage>
    ): Result<Uri> = runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val staleCutoff = System.currentTimeMillis() - STALE_EXPORT_TTL_MILLIS
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.lastModified() < staleCutoff) {
                runCatching { old.delete() }
            }
        }
        val targetFile = File(exportDir, buildSuggestedFileName(fileNamePrefix, format))
        FileOutputStream(targetFile).use { stream ->
            when (format) {
                ExportFormat.PDF -> exportToPdf(title, messages, stream)
                ExportFormat.CSV -> exportToCsv(messages, stream)
                ExportFormat.TXT -> exportToTxt(title, messages, stream)
            }
        }
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.mmsfileprovider",
            targetFile
        )
    }

    fun launchShareExportIntent(
        context: Context,
        shareUri: Uri,
        format: ExportFormat,
        title: String
    ): Boolean {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = format.mimeType
            putExtra(Intent.EXTRA_STREAM, shareUri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, title, shareUri)
        }
        val chooser = Intent.createChooser(sendIntent, "Share $title").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}

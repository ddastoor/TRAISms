package com.example.data.sms

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import androidx.core.content.FileProvider
import com.example.data.db.SmsCategory
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityExtractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class ExportFormat(val extension: String, val mimeType: String) {
    PDF("pdf", "application/pdf"),
    CSV("csv", "text/csv"),
    TXT("txt", "text/plain"),
    HTML("html", "text/html"),
    ICS("ics", "text/calendar")
}

data class ExpenseLedgerRow(
    val dateIso: String,
    val timestampMillis: Long,
    val sender: String,
    val nickname: String,
    val merchantOrCounterparty: String,
    val direction: String,
    val amount: String,
    val accountLast4: String,
    val referenceId: String,
    val category: String,
    val snippet: String
)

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
    private val debitSignalRegex = Regex(
        """(?i)\b(?:debited|debit|spent|paid|withdrawn|purchase|purchased|deducted|sent|transferred|dr|payment\s+(?:of|to)|autopay)\b"""
    )
    private val creditSignalRegex = Regex(
        """(?i)\b(?:credited|received|deposited|refund|refunded|cashback|cr|credit(?!\s*card))\b"""
    )
    private val merchantPrepRegex = Regex(
        """(?i)\b(?:at|to|towards|info:|merchant:|payee:|beneficiary:|paid\s+to|spent\s+at|purchase\s+at|transfer\s+to|vpa)\s+([=@+\-]?[A-Za-z0-9][A-Za-z0-9 &._'/\-]{1,48})"""
    )
    private val merchantTrailingStopRegex = Regex(
        """(?i)\s+(?:on|via|using|for|from|ref|utr|rrn|avl|bal|available|balance|dated|dt)\b.*$"""
    )
    private val maskedAccountMerchantRegex = Regex(
        """(?i)^(?:a/c|acct|account|card|xx+\d*|xxxx+\d*|\*+\d+|bank|upi|imps|neft|rtgs|your|the|rs\.?|inr)$"""
    )
    private val accountLast4Regex = Regex(
        """(?i)(?:\b(?:a/c|acct|account|card|ending(?:\s+with)?|no\.?)\s*(?:no\.?|ending|with)?\s*[:#-]?\s*(?:x+|[*]+)?(\d{4})\b|(?:xx+|[*]{2,})(\d{4})\b)"""
    )
    private val ledgerRefRegex = Regex(
        """(?i)\b(?:utr|rrn|ref(?:\s*no\.?|\s*id)?|txn(?:\s*id|\s*no\.?)?|reference(?:\s*no\.?|\s*id)?)\s*[:#-]?\s*([A-Z0-9]{6,24})\b"""
    )
    private val vpaFallbackRegex = Regex("""(?<![A-Za-z0-9._-])[A-Za-z0-9._-]{2,64}@[A-Za-z]{2,32}(?![A-Za-z0-9._-])""")

    fun buildSuggestedFileName(
        prefix: String,
        format: ExportFormat,
        nowMillis: Long = System.currentTimeMillis()
    ): String {
        val safePrefix = prefix
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifEmpty { "mysms_export" }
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
                ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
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
            ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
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
                ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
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
        val pageChunks = lines.chunked(linesPerPage).ifEmpty { listOf(listOf("MySms Export")) }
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
                ExportFormat.HTML -> exportToHtml(title, messages, stream)
                ExportFormat.ICS -> exportToIcs(title, messages, stream)
            }
        }
        messages.size
    }

    /**
     * Prints messages through Android's print service (any printer app, or "Save as PDF"): renders the same PDF as
     * the export, then hands it to the print dialog. Needs an Activity context.
     */
    /** Renders the PDF off the main thread (a long chat can take a while), then hands it to Android's print dialog. */
    suspend fun printAsPdf(activityContext: Context, jobName: String, title: String, messages: List<ExportableMessage>): Boolean {
        val printManager = activityContext.getSystemService(Context.PRINT_SERVICE) as? android.print.PrintManager
            ?: return false
        val pdf = withContext(Dispatchers.IO) {
            runCatching {
                val exportDir = File(activityContext.cacheDir, "exports").apply { mkdirs() }
                File(exportDir, buildSuggestedFileName("print_${System.currentTimeMillis()}", ExportFormat.PDF)).also { file ->
                    FileOutputStream(file).use { stream -> exportToPdf(title, messages, stream) }
                }
            }.getOrNull()
        } ?: return false
        return runCatching {
            printManager.print(jobName, PdfFilePrintAdapter(pdf, jobName), null)
            true
        }.getOrDefault(false)
    }

    private class PdfFilePrintAdapter(private val pdf: File, private val name: String) : android.print.PrintDocumentAdapter() {
        override fun onLayout(
            oldAttributes: android.print.PrintAttributes?,
            newAttributes: android.print.PrintAttributes?,
            cancellationSignal: android.os.CancellationSignal?,
            callback: LayoutResultCallback,
            extras: android.os.Bundle?
        ) {
            if (cancellationSignal?.isCanceled == true) {
                callback.onLayoutCancelled()
                return
            }
            val info = android.print.PrintDocumentInfo.Builder("$name.pdf")
                .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .build()
            callback.onLayoutFinished(info, oldAttributes != newAttributes)
        }

        override fun onWrite(
            pages: Array<out android.print.PageRange>?,
            destination: android.os.ParcelFileDescriptor,
            cancellationSignal: android.os.CancellationSignal?,
            callback: WriteResultCallback
        ) {
            runCatching {
                pdf.inputStream().use { input ->
                    FileOutputStream(destination.fileDescriptor).use { output -> input.copyTo(output) }
                }
            }.onSuccess {
                callback.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
            }.onFailure {
                callback.onWriteFailed(it.message)
            }
        }

        override fun onFinish() {
            runCatching { pdf.delete() }
        }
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
                ExportFormat.HTML -> exportToHtml(title, messages, stream)
                ExportFormat.ICS -> exportToIcs(title, messages, stream)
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
            clipData = sendIntent.clipData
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

    // -------------------------------------------------------------------------
    // Item 1: Google Sheets Expense Ledger & TSV Clipboard Export
    // -------------------------------------------------------------------------

    fun parseExpenseLedgerRows(messages: List<ExportableMessage>): List<ExpenseLedgerRow> {
        val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val rows = ArrayList<ExpenseLedgerRow>()
        for (msg in messages) {
            val amount = SmartEntityExtractor.extractPrimaryAmount(msg.body).orEmpty()
            val isDebit = debitSignalRegex.containsMatchIn(msg.body)
            val isCredit = creditSignalRegex.containsMatchIn(msg.body)
            val includeRow = msg.category == SmsCategory.TRANSACTIONAL ||
                (amount.isNotEmpty() && (isDebit || isCredit))
            if (!includeRow) continue

            val sender = msg.contactName?.takeIf { it.isNotBlank() }
                ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
            val direction = when {
                isDebit -> "Debit"
                isCredit -> "Credit"
                !msg.isIncoming -> "Debit"
                else -> "Info"
            }
            val merchant = extractLedgerMerchant(msg.body)
            val accountMatch = accountLast4Regex.find(msg.body)
            val accountLast4 = accountMatch?.let { m ->
                m.groupValues[1].ifEmpty { m.groupValues[2] }
            }.orEmpty()
            val refId = ledgerRefRegex.find(msg.body)?.groupValues?.get(1).orEmpty()
            val snippet = msg.body.replace(Regex("\\s+"), " ").trim().take(120)

            rows.add(
                ExpenseLedgerRow(
                    dateIso = dateFormatter.format(Date(msg.timestampMillis)),
                    timestampMillis = msg.timestampMillis,
                    sender = sender,
                    nickname = msg.nickname.orEmpty(),
                    merchantOrCounterparty = merchant,
                    direction = direction,
                    amount = amount,
                    accountLast4 = accountLast4,
                    referenceId = refId,
                    category = msg.category.title,
                    snippet = snippet
                )
            )
        }
        return rows
    }

    private fun extractLedgerMerchant(body: String): String {
        var searchStart = 0
        while (searchStart < body.length) {
            val match = merchantPrepRegex.find(body, searchStart) ?: break
            val raw = match.groupValues[1]
            val cleaned = merchantTrailingStopRegex.replace(raw, "")
                .trim()
                .trimEnd('.', ',', ';', ':', '-', ')')
                .trim()
            if (cleaned.isEmpty()) {
                searchStart = match.range.first + 1
                continue
            }
            val lower = cleaned.lowercase(Locale.ROOT)
            val firstToken = lower.split(Regex("\\s+")).firstOrNull().orEmpty()
            if (maskedAccountMerchantRegex.matches(lower) ||
                maskedAccountMerchantRegex.matches(firstToken) ||
                lower.startsWith("xx") ||
                lower.startsWith("****") ||
                cleaned.all { it.isDigit() || it == '-' || it == '*' }
            ) {
                searchStart = match.range.first + 1
                continue
            }
            return cleaned
        }
        return vpaFallbackRegex.find(body)?.value?.trim().orEmpty()
    }

    fun formatLedgerCsv(rows: List<ExpenseLedgerRow>): String {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        sb.append("Date,ISO Timestamp,Sender,Nickname,Merchant / Counterparty,Direction,Amount,Account / Card Last-4,Reference / UTR,Category,Message Snippet\r\n")
        for (row in rows) {
            val cells = listOf(
                sanitizeCsvCell(row.dateIso),
                isoFormatter.format(Date(row.timestampMillis)),
                sanitizeCsvCell(row.sender, allowPlainE164Phone = true),
                sanitizeCsvCell(row.nickname),
                sanitizeCsvCell(row.merchantOrCounterparty),
                sanitizeCsvCell(row.direction),
                sanitizeCsvCell(row.amount),
                sanitizeCsvCell(row.accountLast4),
                sanitizeCsvCell(row.referenceId),
                sanitizeCsvCell(row.category),
                sanitizeCsvCell(row.snippet)
            )
            sb.append(cells.joinToString(",") { escapeAndQuoteCsvField(it) })
            sb.append("\r\n")
        }
        return sb.toString()
    }

    fun formatLedgerTsv(rows: List<ExpenseLedgerRow>, includeHeader: Boolean = true): String {
        val isoFormatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
        val sb = StringBuilder()
        if (includeHeader) {
            sb.append("Date\tISO Timestamp\tSender\tNickname\tMerchant / Counterparty\tDirection\tAmount\tAccount / Card Last-4\tReference / UTR\tCategory\tMessage Snippet")
        }
        for (row in rows) {
            if (sb.isNotEmpty()) sb.append('\n')
            val cells = listOf(
                cleanTsvCell(row.dateIso),
                isoFormatter.format(Date(row.timestampMillis)),
                cleanTsvCell(row.sender, allowPlainE164Phone = true),
                cleanTsvCell(row.nickname),
                cleanTsvCell(row.merchantOrCounterparty),
                cleanTsvCell(row.direction),
                cleanTsvCell(row.amount),
                cleanTsvCell(row.accountLast4),
                cleanTsvCell(row.referenceId),
                cleanTsvCell(row.category),
                cleanTsvCell(row.snippet)
            )
            sb.append(cells.joinToString("\t"))
        }
        return sb.toString()
    }

    private fun cleanTsvCell(value: String, allowPlainE164Phone: Boolean = false): String {
        val flattened = value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ')
        return sanitizeCsvCell(flattened, allowPlainE164Phone = allowPlainE164Phone)
    }

    fun exportLedgerCsv(messages: List<ExportableMessage>, outputStream: OutputStream) {
        val rows = parseExpenseLedgerRows(messages)
        val csvContent = formatLedgerCsv(rows)
        val writer = outputStream.bufferedWriter(Charsets.UTF_8)
        writer.write(csvContent)
        writer.flush()
    }

    fun stageLedgerCsvForShare(
        context: Context,
        fileNamePrefix: String,
        messages: List<ExportableMessage>
    ): Result<Uri> = runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val staleCutoff = System.currentTimeMillis() - STALE_EXPORT_TTL_MILLIS
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.lastModified() < staleCutoff) {
                runCatching { old.delete() }
            }
        }
        val targetFile = File(exportDir, buildSuggestedFileName(fileNamePrefix, ExportFormat.CSV))
        FileOutputStream(targetFile).use { stream ->
            exportLedgerCsv(messages, stream)
        }
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.mmsfileprovider",
            targetFile
        )
    }

    fun copyLedgerTsvToClipboard(
        context: Context,
        messages: List<ExportableMessage>,
        includeHeader: Boolean = true
    ): Int {
        val rows = parseExpenseLedgerRows(messages)
        if (rows.isEmpty()) return 0
        val tsv = formatLedgerTsv(rows, includeHeader = includeHeader)
        // A large ledger exceeds the ~1 MB binder limit and setPrimaryClip() throws (crash); callers get -1 and
        // suggest Sheets/CSV export instead. Amounts and card digits are sensitive: hide them from previews.
        if (tsv.length > MAX_CLIPBOARD_TSV_CHARS) return -1
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return -1
        val clip = ClipData.newPlainText("MySms Ledger TSV", tsv)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        return if (runCatching { clipboard.setPrimaryClip(clip) }.isSuccess) rows.size else -1
    }

    private const val MAX_CLIPBOARD_TSV_CHARS = 100_000

    fun buildOpenInGoogleSheetsIntent(
        context: Context,
        shareUri: Uri,
        title: String,
        targetPackage: String? = AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS
    ): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareUri, ExportFormat.CSV.mimeType)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, title, shareUri)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun launchOpenInGoogleSheets(
        context: Context,
        fileNamePrefix: String,
        title: String,
        messages: List<ExportableMessage>
    ): Result<Intent> = runCatching {
        val uri = stageLedgerCsvForShare(context, fileNamePrefix, messages).getOrThrow()
        val targeted = buildOpenInGoogleSheetsIntent(context, uri, title, AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS)
        try {
            context.startActivity(targeted)
            targeted
        } catch (_: ActivityNotFoundException) {
            val fallback = buildOpenInGoogleSheetsIntent(context, uri, title, null)
            val chooser = Intent.createChooser(fallback, "Open spreadsheet with").apply {
                clipData = fallback.clipData
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            chooser
        }
    }

    // -------------------------------------------------------------------------
    // Item 2: Google Docs Offline HTML Dossier Export
    // -------------------------------------------------------------------------

    fun exportToHtml(
        title: String,
        messages: List<ExportableMessage>,
        outputStream: OutputStream,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val dtFormatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val amounts = messages.mapNotNull { SmartEntityExtractor.extractPrimaryAmount(it.body) }
        val writer = outputStream.bufferedWriter(Charsets.UTF_8)
        writer.write("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\" />\n")
        writer.write("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />\n")
        writer.write("<title>${escapeHtml(title)}</title>\n")
        writer.write(
            "<style>body{font-family:system-ui,-apple-system,sans-serif;max-width:840px;margin:24px auto;padding:0 16px;color:#111827;background:#ffffff;}" +
                "header{border-bottom:2px solid #e5e7eb;padding-bottom:14px;margin-bottom:20px;}" +
                "h1{font-size:1.4rem;margin:0 0 6px 0;} .meta{color:#4b5563;font-size:0.9rem;}" +
                ".card{border:1px solid #e5e7eb;border-radius:10px;padding:12px 14px;margin-bottom:12px;background:#f9fafb;}" +
                ".card-head{display:flex;justify-content:space-between;flex-wrap:wrap;gap:6px;font-size:0.85rem;color:#374151;margin-bottom:6px;}" +
                ".badge{display:inline-block;padding:2px 8px;border-radius:999px;background:#e0e7ff;color:#1e40af;font-weight:600;font-size:0.75rem;}" +
                ".body{white-space:pre-wrap;line-height:1.45;font-size:0.95rem;}</style>\n"
        )
        writer.write("</head>\n<body>\n<header>\n")
        writer.write("<h1>${escapeHtml(title)}</h1>\n")
        writer.write("<div class=\"meta\">Generated: ${escapeHtml(dtFormatter.format(Date(nowMillis)))} &bull; Total messages: ${messages.size}</div>\n")
        if (amounts.isNotEmpty()) {
            writer.write("<div class=\"meta\">Detected amounts (${amounts.size}): ${escapeHtml(amounts.take(10).joinToString(", "))}</div>\n")
        }
        writer.write("</header>\n")
        if (messages.isEmpty()) {
            writer.write("<p>No messages matched this export.</p>\n")
        } else {
            for (msg in messages) {
                val senderDisplay = msg.nickname?.takeIf { it.isNotBlank() }?.let { nick ->
                    val raw = msg.contactName?.takeIf { it.isNotBlank() } ?: msg.rawAddress
                    "$nick ($raw)"
                } ?: msg.contactName?.takeIf { it.isNotBlank() }
                ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
                val direction = if (msg.isIncoming) "INCOMING" else "OUTGOING"
                val amount = SmartEntityExtractor.extractPrimaryAmount(msg.body)
                writer.write("<article class=\"card\">\n<div class=\"card-head\">\n")
                writer.write("<span><strong>${escapeHtml(senderDisplay)}</strong> (${escapeHtml(msg.rawAddress)}) &bull; $direction</span>\n")
                writer.write("<span><span class=\"badge\">${escapeHtml(msg.category.title)}</span> ${escapeHtml(dtFormatter.format(Date(msg.timestampMillis)))}</span>\n")
                writer.write("</div>\n")
                if (!msg.mmsSubject.isNullOrBlank()) {
                    writer.write("<div class=\"meta\"><strong>Subject:</strong> ${escapeHtml(msg.mmsSubject)}</div>\n")
                }
                if (!amount.isNullOrBlank() || !msg.extractedOtp.isNullOrBlank()) {
                    val tags = listOfNotNull(
                        amount?.let { "Amount: $it" },
                        msg.extractedOtp?.takeIf { it.isNotBlank() }?.let { "OTP: $it" }
                    ).joinToString(" | ")
                    writer.write("<div class=\"meta\">${escapeHtml(tags)}</div>\n")
                }
                writer.write("<div class=\"body\">${escapeHtml(msg.body).replace("\r\n", "\n").replace("\n", "<br/>")}</div>\n")
                writer.write("</article>\n")
            }
        }
        writer.write("</body>\n</html>\n")
        writer.flush()
    }

    private fun escapeHtml(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun stageSingleNoteHtmlForDocs(
        context: Context,
        title: String,
        bodyText: String
    ): Result<Uri> = runCatching {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val staleCutoff = System.currentTimeMillis() - STALE_EXPORT_TTL_MILLIS
        exportDir.listFiles()?.forEach { old ->
            if (old.isFile && old.lastModified() < staleCutoff) {
                runCatching { old.delete() }
            }
        }
        val targetFile = File(exportDir, buildSuggestedFileName("mysms_note", ExportFormat.HTML))
        val escapedTitle = escapeHtml(title)
        val escapedBody = escapeHtml(bodyText).replace("\r\n", "\n").replace("\n", "<br/>")
        val html = "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\" />\n" +
            "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\" />\n" +
            "<title>$escapedTitle</title>\n</head>\n<body>\n" +
            "<h1>$escapedTitle</h1>\n<p>$escapedBody</p>\n</body>\n</html>\n"
        FileOutputStream(targetFile).use { stream ->
            stream.write(html.toByteArray(Charsets.UTF_8))
            stream.flush()
        }
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.mmsfileprovider",
            targetFile
        )
    }

    fun buildOpenInGoogleDocsIntent(
        context: Context,
        shareUri: Uri,
        title: String,
        targetPackage: String? = AppIntegrationHelper.PACKAGE_GOOGLE_DOCS
    ): Intent {
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(shareUri, ExportFormat.HTML.mimeType)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newUri(context.contentResolver, title, shareUri)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun launchOpenInGoogleDocs(
        context: Context,
        fileNamePrefix: String,
        title: String,
        messages: List<ExportableMessage>
    ): Result<Intent> = runCatching {
        val uri = stageExportForShare(context, ExportFormat.HTML, fileNamePrefix, title, messages).getOrThrow()
        val targeted = buildOpenInGoogleDocsIntent(context, uri, title, AppIntegrationHelper.PACKAGE_GOOGLE_DOCS)
        try {
            context.startActivity(targeted)
            targeted
        } catch (_: ActivityNotFoundException) {
            val fallback = buildOpenInGoogleDocsIntent(context, uri, title, null)
            val chooser = Intent.createChooser(fallback, "Open document with").apply {
                clipData = fallback.clipData
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            chooser
        }
    }

    // -------------------------------------------------------------------------
    // Item 5: RFC-5545 .ics Calendar Export
    // -------------------------------------------------------------------------

    private fun extractCalendarEventChips(messages: List<ExportableMessage>): List<Pair<ExportableMessage, SmartActionChip>> {
        val out = ArrayList<Pair<ExportableMessage, SmartActionChip>>()
        for (msg in messages) {
            val chips = SmartEntityExtractor.extract(
                rawAddress = msg.rawAddress,
                body = msg.body,
                category = msg.category,
                messageTimestampMillis = msg.timestampMillis,
                isSuspiciousScam = false
            )
            for (chip in chips) {
                if (chip.eventStartMillis != null) {
                    out.add(msg to chip)
                }
            }
        }
        return out
    }

    fun countCalendarEvents(messages: List<ExportableMessage>): Int =
        extractCalendarEventChips(messages).size

    fun exportToIcs(
        title: String,
        messages: List<ExportableMessage>,
        outputStream: OutputStream,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        val events = extractCalendarEventChips(messages)
        val utcFmt = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val dateFmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val stamp = utcFmt.format(Date(nowMillis))
        val writer = outputStream.bufferedWriter(Charsets.UTF_8)
        writer.write("BEGIN:VCALENDAR\r\n")
        writer.write("VERSION:2.0\r\n")
        writer.write("PRODID:-//MySms//Offline Calendar Export//EN\r\n")
        writer.write("CALSCALE:GREGORIAN\r\n")
        writer.write("METHOD:PUBLISH\r\n")
        writer.write("X-WR-CALNAME:${escapeIcsText(title)}\r\n")

        events.forEachIndexed { idx, (msg, chip) ->
            val startMillis = chip.eventStartMillis ?: return@forEachIndexed
            val endMillis = chip.eventEndMillis ?: (startMillis + 60L * 60L * 1000L)
            writer.write("BEGIN:VEVENT\r\n")
            writer.write("UID:traisms-${msg.id}-$idx@offline.local\r\n")
            writer.write("DTSTAMP:$stamp\r\n")
            if (chip.allDay) {
                writer.write("DTSTART;VALUE=DATE:${dateFmt.format(Date(startMillis))}\r\n")
                writer.write("DTEND;VALUE=DATE:${dateFmt.format(Date(endMillis))}\r\n")
            } else {
                writer.write("DTSTART:${utcFmt.format(Date(startMillis))}\r\n")
                writer.write("DTEND:${utcFmt.format(Date(endMillis))}\r\n")
            }
            writer.write("SUMMARY:${escapeIcsText(chip.calendarTitle ?: chip.label)}\r\n")
            chip.calendarDescription?.takeIf { it.isNotBlank() }?.let { desc ->
                writer.write("DESCRIPTION:${escapeIcsText(desc)}\r\n")
            }
            chip.eventLocation?.takeIf { it.isNotBlank() }?.let { loc ->
                writer.write("LOCATION:${escapeIcsText(loc)}\r\n")
            }
            chip.reminderMinutes?.takeIf { it > 0 }?.let { mins ->
                writer.write("BEGIN:VALARM\r\n")
                writer.write("ACTION:DISPLAY\r\n")
                writer.write("DESCRIPTION:Reminder\r\n")
                writer.write("TRIGGER:-PT${mins}M\r\n")
                writer.write("END:VALARM\r\n")
            }
            writer.write("END:VEVENT\r\n")
        }

        writer.write("END:VCALENDAR\r\n")
        writer.flush()
        return events.size
    }

    private fun escapeIcsText(raw: String): String {
        return raw
            .replace("\\", "\\\\")
            .replace("\r\n", "\\n")
            .replace("\n", "\\n")
            .replace(";", "\\;")
            .replace(",", "\\,")
    }

    fun launchOpenInGoogleCalendar(
        context: Context,
        fileNamePrefix: String,
        title: String,
        messages: List<ExportableMessage>
    ): Result<Intent> = runCatching {
        if (countCalendarEvents(messages) == 0) {
            throw IllegalStateException("No calendar events detected in selected messages.")
        }
        val uri = stageExportForShare(context, ExportFormat.ICS, fileNamePrefix, title, messages).getOrThrow()
        val targeted = AppIntegrationHelper.buildOpenIcsCalendarIntent(
            context = context,
            shareUri = uri,
            targetPackage = AppIntegrationHelper.PACKAGE_GOOGLE_CALENDAR
        )
        try {
            context.startActivity(targeted)
            targeted
        } catch (_: ActivityNotFoundException) {
            val fallback = AppIntegrationHelper.buildOpenIcsCalendarIntent(context, uri, null)
            val chooser = Intent.createChooser(fallback, "Add to calendar with").apply {
                clipData = fallback.clipData
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            chooser
        }
    }

    fun launchEmailMoneyStatementViaGmail(
        context: Context,
        fileNamePrefix: String,
        subject: String,
        summaryBody: String,
        messages: List<ExportableMessage>
    ): Result<Boolean> = runCatching {
        val stagedCsvUri = if (messages.isNotEmpty()) {
            stageLedgerCsvForShare(context, fileNamePrefix, messages).getOrNull()
        } else {
            null
        }
        val launched = AppIntegrationHelper.launchEmailStatementViaGmail(
            context = context,
            subject = subject,
            bodyText = summaryBody,
            attachmentUri = stagedCsvUri,
            attachmentMimeType = ExportFormat.CSV.mimeType
        )
        if (!launched) {
            throw IllegalStateException("No email app available on this device.")
        }
        true
    }
}

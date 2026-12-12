package com.example.ui.common

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.security.ScamShieldDetector
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** What a QR code shows: a UPI payment link, a phone number or plain text, with a caption for the user. */
data class QrContent(val payload: String, val caption: String) {
    companion object {
        private const val MAX_TEXT_LENGTH = 600

        /**
         * Prefers the message's UPI payment link, then a phone number in it, then the text itself. A message the scam
         * check flags is only ever shown as text, never as a scannable payment link or number.
         */
        fun forMessage(text: String, message: SmsMessageEntity): QrContent {
            val scam = ScamShieldDetector.assess(message.rawAddress, text, message.contactName != null, message.category)
            if (scam.isSuspicious) {
                return QrContent(text.take(MAX_TEXT_LENGTH), "Possible scam: shown as text only, not as a payment link")
            }
            val chips = SmartEntityExtractor.extract(message.rawAddress, text, message.category, message.timestampMillis)
            chips.firstOrNull { it.kind == SmartEntityKind.UPI_PAY && !it.actionUri.isNullOrBlank() }?.let {
                return QrContent(it.actionUri!!, "Scan with any UPI app to pay")
            }
            chips.firstOrNull { it.kind == SmartEntityKind.DIAL_NUMBER && !it.actionUri.isNullOrBlank() }?.let {
                return QrContent("tel:${it.actionUri}", "Scan to call ${it.actionUri}")
            }
            return QrContent(text.take(MAX_TEXT_LENGTH), "Scan to read this message on another phone")
        }
    }
}

/** Draws [payload] as a QR code bitmap (black on white), or null if it can't be encoded. */
fun renderQrBitmap(payload: String, sizePx: Int = 640): Bitmap? = runCatching {
    val matrix = QRCodeWriter().encode(
        payload,
        BarcodeFormat.QR_CODE,
        sizePx,
        sizePx,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
    )
    val pixels = IntArray(matrix.width * matrix.height) { i ->
        if (matrix.get(i % matrix.width, i / matrix.width)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
}.getOrNull()

/** "Show as QR": made on the phone (ZXing), so another phone can scan a UPI link, a number or the text. */
@Composable
fun QrCodeDialog(content: QrContent, onDismiss: () -> Unit) {
    val bitmap = remember(content.payload) { renderQrBitmap(content.payload) }
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QR code") },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .testTag("qr_code_dialog")
                    .verticalScroll(rememberScrollState())
            ) {
                if (bitmap != null) {
                    Box(modifier = Modifier.background(Color.White).padding(8.dp)) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "QR code",
                            filterQuality = FilterQuality.None,
                            modifier = Modifier
                                .widthIn(max = 240.dp)
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .testTag("qr_code_image")
                        )
                    }
                    Text(content.caption, style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text("This is too long to fit in a QR code.", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    text = content.payload,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

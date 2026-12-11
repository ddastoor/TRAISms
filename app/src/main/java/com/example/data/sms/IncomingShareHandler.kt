package com.example.data.sms

import android.content.Intent
import android.net.Uri
import android.os.Build
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class SharedAttachmentDraft(
    val uriString: String = "",
    val contentType: String,
    val fileName: String,
    val localFilePath: String? = null,
    val sizeBytes: Long = 0L,
    val textContent: String? = null
) {
    fun toPendingMmsAttachment(): PendingMmsAttachment = PendingMmsAttachment(
        uri = uriString.takeIf { it.isNotBlank() }?.let { runCatching { Uri.parse(it) }.getOrNull() },
        contentType = contentType,
        fileName = fileName,
        localFilePath = localFilePath,
        sizeBytes = sizeBytes,
        textContent = textContent
    )

    companion object {
        fun fromPendingMmsAttachment(att: PendingMmsAttachment): SharedAttachmentDraft =
            SharedAttachmentDraft(
                uriString = att.uri?.toString().orEmpty(),
                contentType = att.contentType,
                fileName = att.fileName,
                localFilePath = att.localFilePath,
                sizeBytes = att.sizeBytes,
                textContent = att.textContent
            )
    }
}

data class IncomingShareResult(
    val recipient: String = "",
    val body: String = "",
    val attachments: List<SharedAttachmentDraft> = emptyList(),
    val isShareTarget: Boolean = false
)

/**
 * Handles external Android Share Target intents (`ACTION_SEND`, `ACTION_SEND_MULTIPLE`)
 * staging `EXTRA_STREAM` images offline into `PendingMmsAttachment` drafts and marking the
 * intent consumed so config changes / `Activity.recreate()` never re-import duplicates.
 */
object IncomingShareHandler {
    const val EXTRA_SHARE_CONSUMED = "com.traisms.app.extra.SHARE_CONSUMED"
    private val messagingSchemes = setOf("sms", "smsto", "mms", "mmsto")
    private const val MAX_SHARED_ATTACHMENTS = 10

    fun consumeIncomingShareIntent(
        intent: Intent?,
        systemSmsHelper: SystemSmsHelper
    ): IncomingShareResult? {
        if (intent == null) return null
        if (intent.getBooleanExtra(EXTRA_SHARE_CONSUMED, false)) return null

        val action = intent.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            return null
        }

        val scheme = intent.data?.scheme?.lowercase(Locale.ROOT)
        if (scheme in messagingSchemes) {
            return null
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()

        val streamUris = extractSharedStreamUris(intent, action)
            .filter { systemSmsHelper.isSafeIncomingShareUri(it) }
        val fallbackMime = intent.type?.trim()?.takeIf { it.isNotEmpty() } ?: "image/jpeg"
        val stagedAttachments = streamUris
            .take(MAX_SHARED_ATTACHMENTS)
            .mapIndexedNotNull { idx, uri ->
                systemSmsHelper.stageLocalAttachmentFromUri(
                    sourceUri = uri,
                    fallbackMime = if (fallbackMime == "*/*") "image/jpeg" else fallbackMime,
                    fallbackName = "shared_${idx + 1}_${System.currentTimeMillis()}"
                ).getOrNull()?.let { SharedAttachmentDraft.fromPendingMmsAttachment(it) }
            }

        if (sharedText.isEmpty() && stagedAttachments.isEmpty()) {
            return null
        }

        intent.putExtra(EXTRA_SHARE_CONSUMED, true)
        intent.action = null
        intent.data = null
        intent.removeExtra(Intent.EXTRA_TEXT)
        intent.removeExtra(Intent.EXTRA_SUBJECT)
        intent.removeExtra(Intent.EXTRA_STREAM)

        return IncomingShareResult(
            recipient = "",
            body = sharedText,
            attachments = stagedAttachments,
            isShareTarget = true
        )
    }

    @Suppress("DEPRECATION")
    private fun extractSharedStreamUris(intent: Intent, action: String): List<Uri> {
        val uris = LinkedHashSet<Uri>()
        if (action == Intent.ACTION_SEND) {
            val single: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            if (single != null) {
                uris.add(single)
            }
        } else if (action == Intent.ACTION_SEND_MULTIPLE) {
            val multiple: ArrayList<Uri>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            multiple?.forEach { uris.add(it) }
        }

        if (uris.isEmpty()) {
            val clipData = intent.clipData
            if (clipData != null) {
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i)?.uri?.let { uris.add(it) }
                }
            }
        }
        return uris.toList()
    }
}

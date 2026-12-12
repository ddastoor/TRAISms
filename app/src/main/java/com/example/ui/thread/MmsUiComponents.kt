package com.example.ui.thread

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContactPage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.R
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.db.MmsAttachmentEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.MessageReaction
import com.example.data.sms.ParsedRbmPayload
import com.example.data.sms.ParsedVcfCard
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.RbmSuggestionAction
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.ReplyQuoteFormatter
import com.example.data.sms.SimpleContact
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.VcfCardParser
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.common.SizeDialogWindow
import com.example.ui.common.safeDialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPickerBottomSheet(
    onDismiss: () -> Unit,
    onPickMedia: () -> Unit,
    onPickFile: () -> Unit,
    onPickContact: () -> Unit,
    onPickLocation: () -> Unit,
    onTakePhoto: (() -> Unit)? = null,
    onRecordVoiceNote: (() -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("attachment_picker_sheet")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("attachment_picker_sheet_content")
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Add MMS Attachment",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            AttachmentOptionRow(
                icon = Icons.Outlined.Image,
                label = stringResource(R.string.attach_media_label),
                subtitle = "Select photos or videos from your device",
                testTag = "attach_option_media",
                onClick = {
                    onDismiss()
                    onPickMedia()
                }
            )
            if (onTakePhoto != null) {
                AttachmentOptionRow(
                    icon = Icons.Outlined.PhotoCamera,
                    label = "Camera",
                    subtitle = "Take a photo with your camera app",
                    testTag = "attach_option_camera",
                    onClick = {
                        onDismiss()
                        onTakePhoto()
                    }
                )
            }
            if (onRecordVoiceNote != null) {
                AttachmentOptionRow(
                    icon = Icons.Outlined.Mic,
                    label = "Voice note",
                    subtitle = "Record with your voice recorder app",
                    testTag = "attach_option_voice",
                    onClick = {
                        onDismiss()
                        onRecordVoiceNote()
                    }
                )
            }
            AttachmentOptionRow(
                icon = Icons.Outlined.AttachFile,
                label = stringResource(R.string.attach_file_label),
                subtitle = "Attach audio, PDF, or document",
                testTag = "attach_option_file",
                onClick = {
                    onDismiss()
                    onPickFile()
                }
            )
            AttachmentOptionRow(
                icon = Icons.Outlined.ContactPage,
                label = stringResource(R.string.attach_contact_label),
                subtitle = "Share a saved contact as a .vcf card",
                testTag = "attach_option_contact",
                onClick = {
                    onDismiss()
                    onPickContact()
                }
            )
            AttachmentOptionRow(
                icon = Icons.Outlined.LocationOn,
                label = stringResource(R.string.attach_location_label),
                subtitle = "Share an offline location or landmark note",
                testTag = "attach_option_location",
                onClick = {
                    onDismiss()
                    onPickLocation()
                }
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun AttachmentOptionRow(
    icon: ImageVector,
    label: String,
    subtitle: String,
    testTag: String,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun ContactVCardPickerDialog(
    contactCache: ContactLookupCache?,
    onDismiss: () -> Unit,
    onSelectContact: (SimpleContact) -> Unit
) {
    var query by remember { mutableStateOf("") }
    var contacts by remember { mutableStateOf<List<SimpleContact>>(emptyList()) }

    LaunchedEffect(query, contactCache) {
        contacts = withContext(Dispatchers.IO) {
            contactCache?.searchContacts(query).orEmpty()
        }
    }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("contact_vcard_picker_dialog"),
        title = { Text("Share Contact Card") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Search contacts") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (contacts.isEmpty()) {
                    Text(
                        text = "No saved contacts found or Contacts permission not granted.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 240.dp)) {
                        items(contacts, key = { "${it.displayName}_${it.phoneNumber}" }) { c ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectContact(c) }
                                    .padding(vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ContactPage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(text = c.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = c.phoneNumber,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun OfflineLocationTextDialog(
    onDismiss: () -> Unit,
    onConfirmLocation: (String) -> Unit
) {
    var locationText by remember { mutableStateOf("") }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("location_text_share_dialog"),
        title = { Text("Share Offline Location Note") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "MySms uses zero location or internet permissions. Enter an address, landmark, or meeting spot to share.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = locationText,
                    onValueChange = { locationText = it },
                    label = { Text("Address or meeting place") },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("location_text_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = locationText.trim()
                    if (trimmed.isNotEmpty()) {
                        onConfirmLocation(trimmed)
                    }
                },
                enabled = locationText.isNotBlank(),
                modifier = Modifier.testTag("location_text_confirm_button")
            ) {
                Text("Attach")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun PendingAttachmentsStrip(
    attachments: List<PendingMmsAttachment>,
    onRemoveAt: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (attachments.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        itemsIndexed(attachments) { index, att ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Icon(
                        imageVector = iconForMime(att.contentType),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = att.fileName,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.widthIn(max = 160.dp)
                    )
                    IconButton(
                        onClick = { onRemoveAt(index) },
                        modifier = Modifier
                            .size(24.dp)
                            .testTag("remove_pending_attachment_$index")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remove attachment",
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MmsAttachmentBubbleContent(
    attachment: MmsAttachmentEntity,
    isIncoming: Boolean,
    systemSmsHelper: SystemSmsHelper?,
    messageId: Long = attachment.messageId,
    attIndex: Int = attachment.partIndex,
    subCardBgColor: Color? = null,
    subCardContentColor: Color? = null,
    chipBgColor: Color? = null,
    chipContentColor: Color? = null,
    borderColor: Color? = null,
    onSaveAttachment: ((MmsAttachmentEntity) -> Unit)? = null
) {
    val context = LocalContext.current
    val mime = attachment.contentType.lowercase(Locale.ROOT)
    if (RcsInteropCodec.isRbmDisplayAttachmentMime(mime)) {
        return
    }
    var showFullScreenImage by remember { mutableStateOf(false) }
    val isVcfAttachment = mime.contains("vcard") ||
        attachment.fileName?.endsWith(".vcf", ignoreCase = true) == true
    val loadedVcfText by produceState<String?>(
        initialValue = attachment.textContent?.takeIf { it.isNotBlank() },
        attachment.textContent,
        attachment.localFilePath,
        isVcfAttachment
    ) {
        if (!isVcfAttachment) {
            value = null
            return@produceState
        }
        if (!attachment.textContent.isNullOrBlank()) {
            value = attachment.textContent
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            val path = attachment.localFilePath ?: return@withContext null
            val f = File(path)
            if (f.exists() && f.length() in 1L..262_144L) {
                runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
            } else null
        }
    }
    val parsedVcf = remember(loadedVcfText, isVcfAttachment) {
        if (isVcfAttachment && !loadedVcfText.isNullOrBlank()) {
            VcfCardParser.parse(loadedVcfText!!)
        } else null
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .testTag("mms_attachment_${attachment.id}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            when {
                RcsInteropCodec.isGsmaFtHttpContentType(mime) -> {
                    val ftInfo = remember(attachment.textContent) {
                        RcsInteropCodec.parseGsmaFtHttpXml(attachment.textContent.orEmpty())
                    }
                    val resolvedSize = ftInfo?.fileSizeBytes?.takeIf { it > 0L } ?: attachment.sizeBytes
                    val subtitleParts = listOfNotNull(
                        ftInfo?.contentType?.takeIf { it.isNotBlank() },
                        formatSize(resolvedSize).takeIf { it.isNotBlank() },
                        "100% Offline Mode"
                    )
                    MediaFallbackCard(
                        icon = Icons.Outlined.Description,
                        title = ftInfo?.fileName ?: attachment.fileName ?: "RCS File",
                        subtitle = subtitleParts.joinToString(" • "),
                        isIncoming = isIncoming,
                        containerColorOverride = subCardBgColor,
                        contentColorOverride = subCardContentColor,
                        modifier = Modifier.testTag("mms_file_card_${attachment.id}")
                    )
                }

                mime.startsWith("image/") -> {
                    val bitmap by produceState<Bitmap?>(initialValue = null, attachment.localFilePath) {
                        value = withContext(Dispatchers.IO) {
                            decodeSampledBitmap(attachment.localFilePath, maxDim = 900)
                        }
                    }
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap!!.asImageBitmap(),
                            contentDescription = attachment.fileName ?: "MMS Image",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 120.dp, max = 220.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showFullScreenImage = true }
                                .testTag("mms_image_preview_${attachment.id}")
                        )
                    } else {
                        MediaFallbackCard(
                            icon = Icons.Outlined.Image,
                            title = attachment.fileName ?: "Photo",
                            subtitle = formatSize(attachment.sizeBytes),
                            isIncoming = isIncoming,
                            containerColorOverride = subCardBgColor,
                            contentColorOverride = subCardContentColor,
                            modifier = Modifier.testTag("mms_image_preview_${attachment.id}")
                        )
                    }

                    if (showFullScreenImage && bitmap != null) {
                        Dialog(onDismissRequest = { showFullScreenImage = false }, properties = safeDialogProperties()) {
                            SizeDialogWindow()
                            Surface(
                                color = Color.Black,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("mms_image_fullscreen_dialog")
                            ) {
                                Column(horizontalAlignment = Alignment.End) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val imagePath = attachment.localFilePath
                                        if (imagePath != null && systemSmsHelper != null) {
                                            TextButton(
                                                onClick = {
                                                    val uri = runCatching {
                                                        systemSmsHelper.buildExternalShareUri(java.io.File(imagePath))
                                                    }.getOrNull()
                                                    if (uri != null) {
                                                        AppIntegrationHelper.launchImageSearch(context, uri, attachment.contentType)
                                                    }
                                                },
                                                modifier = Modifier.testTag("mms_image_search_${attachment.id}")
                                            ) {
                                                Text("Search image", color = Color.White)
                                            }
                                        }
                                        IconButton(onClick = { showFullScreenImage = false }) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Close",
                                                tint = Color.White
                                            )
                                        }
                                    }
                                    Image(
                                        bitmap = bitmap!!.asImageBitmap(),
                                        contentDescription = attachment.fileName ?: "Full image",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f, fill = false)
                                            .padding(bottom = 16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                mime.startsWith("video/") -> {
                    MediaFallbackCard(
                        icon = Icons.Outlined.Videocam,
                        title = attachment.fileName ?: "Video clip",
                        subtitle = "Tap to play • ${formatSize(attachment.sizeBytes)}",
                        isIncoming = isIncoming,
                        containerColorOverride = subCardBgColor,
                        contentColorOverride = subCardContentColor,
                        modifier = Modifier
                            .clickable {
                                openFileExternally(context, systemSmsHelper, attachment.localFilePath, attachment.contentType)
                            }
                            .testTag("mms_video_card_${attachment.id}")
                    )
                }

                mime.startsWith("audio/") -> {
                    AudioAttachmentPlayerCard(
                        attachment = attachment,
                        isIncoming = isIncoming,
                        containerColorOverride = subCardBgColor,
                        contentColorOverride = subCardContentColor
                    )
                }

                else -> {
                    if (parsedVcf != null) {
                        VcfContactAttachmentCard(
                            parsedVcf = parsedVcf,
                            isIncoming = isIncoming,
                            messageId = messageId,
                            attIndex = attIndex,
                            attachmentId = attachment.id,
                            subCardBgColor = subCardBgColor,
                            subCardContentColor = subCardContentColor,
                            onClick = {
                                openFileExternally(context, systemSmsHelper, attachment.localFilePath, attachment.contentType)
                            }
                        )
                    } else {
                        val vCardSummary = if (mime.contains("vcard") && !attachment.textContent.isNullOrBlank()) {
                            RcsInteropCodec.parseVCardSummary(attachment.textContent)
                        } else null
                        MediaFallbackCard(
                            icon = if (vCardSummary != null) Icons.Outlined.ContactPage else Icons.Outlined.Description,
                            title = vCardSummary?.first ?: attachment.fileName ?: "Attachment",
                            subtitle = vCardSummary?.second?.takeIf { it.isNotBlank() }
                                ?: "${attachment.contentType} • ${formatSize(attachment.sizeBytes)}",
                            isIncoming = isIncoming,
                            containerColorOverride = subCardBgColor,
                            contentColorOverride = subCardContentColor,
                            modifier = Modifier
                                .clickable {
                                    openFileExternally(context, systemSmsHelper, attachment.localFilePath, attachment.contentType)
                                }
                                .testTag("mms_file_card_${attachment.id}")
                        )
                    }
                }
            }

            val localFile = remember(attachment.localFilePath) {
                attachment.localFilePath?.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.exists() }
            }
            val isMediaForPhotos = attachment.contentType.startsWith("image/", ignoreCase = true) ||
                attachment.contentType.startsWith("video/", ignoreCase = true)
            val canOpenOrDrive = localFile != null && systemSmsHelper != null
            if ((isIncoming && onSaveAttachment != null) || (isIncoming && canOpenOrDrive) || parsedVcf != null) {
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isIncoming && onSaveAttachment != null) {
                        OutlinedButton(
                            onClick = { onSaveAttachment(attachment) },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, borderColor ?: MaterialTheme.colorScheme.outlineVariant),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = chipBgColor ?: MaterialTheme.colorScheme.surface,
                                contentColor = chipContentColor ?: MaterialTheme.colorScheme.onSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("save_mms_attachment_${messageId}_$attIndex")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = "Save attachment",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Save",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (isIncoming && localFile != null && systemSmsHelper != null && isMediaForPhotos) {
                        OutlinedButton(
                            onClick = {
                                val uri = runCatching { systemSmsHelper.buildExternalShareUri(localFile) }.getOrNull()
                                    ?: return@OutlinedButton
                                AppIntegrationHelper.launchOpenInGooglePhotos(
                                    context = context,
                                    contentUri = uri,
                                    mimeType = attachment.contentType
                                )
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, borderColor ?: MaterialTheme.colorScheme.outlineVariant),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = chipBgColor ?: MaterialTheme.colorScheme.surface,
                                contentColor = chipContentColor ?: MaterialTheme.colorScheme.onSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("open_mms_photos_${messageId}_$attIndex")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoLibrary,
                                contentDescription = "Open image",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Photos",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (isIncoming && localFile != null && systemSmsHelper != null) {
                        OutlinedButton(
                            onClick = {
                                val uri = runCatching { systemSmsHelper.buildExternalShareUri(localFile) }.getOrNull()
                                    ?: return@OutlinedButton
                                AppIntegrationHelper.launchSaveToGoogleDrive(
                                    context = context,
                                    contentUri = uri,
                                    mimeType = attachment.contentType,
                                    fileName = attachment.fileName
                                )
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, borderColor ?: MaterialTheme.colorScheme.outlineVariant),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = chipBgColor ?: MaterialTheme.colorScheme.surface,
                                contentColor = chipContentColor ?: MaterialTheme.colorScheme.onSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("save_mms_drive_${messageId}_$attIndex")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.CloudUpload,
                                contentDescription = "Save or share file",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Drive",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (parsedVcf != null) {
                        OutlinedButton(
                            onClick = {
                                AppIntegrationHelper.launchInsertContact(
                                    context = context,
                                    phone = parsedVcf.phone,
                                    name = parsedVcf.fullName,
                                    email = parsedVcf.email,
                                    organization = parsedVcf.organization
                                )
                            },
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, borderColor ?: MaterialTheme.colorScheme.outlineVariant),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = chipBgColor ?: MaterialTheme.colorScheme.surface,
                                contentColor = chipContentColor ?: MaterialTheme.colorScheme.onSurface
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("import_vcf_attachment_${messageId}_$attIndex")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PersonAdd,
                                contentDescription = "Import Contact",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Import Contact",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VcfContactAttachmentCard(
    parsedVcf: ParsedVcfCard,
    isIncoming: Boolean,
    messageId: Long,
    attIndex: Int,
    attachmentId: Long,
    subCardBgColor: Color?,
    subCardContentColor: Color?,
    onClick: () -> Unit
) {
    val containerColor = subCardBgColor ?: if (isIncoming) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f)
    }
    val contentColor = subCardContentColor ?: if (isIncoming) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("mms_file_card_$attachmentId")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("vcf_contact_card_${messageId}_$attIndex")
        ) {
            Icon(
                imageVector = Icons.Outlined.ContactPage,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = parsedVcf.fullName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                parsedVcf.phone?.let { phone ->
                    Text(
                        text = phone,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                parsedVcf.email?.let { email ->
                    Text(
                        text = email,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                parsedVcf.organization?.let { org ->
                    Text(
                        text = org,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RbmRichCardCarousel(
    messageId: Long,
    payload: ParsedRbmPayload,
    imageAttachments: List<MmsAttachmentEntity>,
    isIncoming: Boolean,
    onActionClick: (RbmSuggestionAction) -> Unit,
    cardContainerColorOverride: Color? = null,
    cardContentColorOverride: Color? = null,
    buttonContentColorOverride: Color? = null,
    buttonBorderColorOverride: Color? = null
) {
    val cardContainerColor = cardContainerColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.12f)
    }
    val cardContentColor = cardContentColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    val resolvedButtonColor = buttonContentColorOverride ?: cardContentColor
    val resolvedButtonBorder = buttonBorderColorOverride ?: MaterialTheme.colorScheme.outlineVariant

    if (payload.cards.isNotEmpty()) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .testTag("rbm_card_carousel_$messageId")
        ) {
            itemsIndexed(payload.cards) { cardIndex, card ->
                val localImage = imageAttachments.getOrNull(cardIndex)
                val cardModifier = if (payload.cards.size > 1) {
                    Modifier.width(264.dp)
                } else {
                    Modifier.fillParentMaxWidth()
                }
                var fullScreenCardBitmap by remember { mutableStateOf<Bitmap?>(null) }

                Surface(
                    color = cardContainerColor,
                    contentColor = cardContentColor,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, resolvedButtonBorder),
                    modifier = cardModifier.testTag("rbm_card_${messageId}_$cardIndex")
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val bitmap by produceState<Bitmap?>(initialValue = null, localImage?.localFilePath) {
                            value = withContext(Dispatchers.IO) {
                                decodeSampledBitmap(localImage?.localFilePath, maxDim = 900)
                            }
                        }
                        if (bitmap != null) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                Image(
                                    bitmap = bitmap!!.asImageBitmap(),
                                    contentDescription = card.mediaAltText ?: card.title ?: "RBM media",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(148.dp)
                                        .clickable { fullScreenCardBitmap = bitmap }
                                        .testTag("rbm_card_image_${messageId}_$cardIndex")
                                )
                                if (payload.cards.size > 1) {
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.62f),
                                        contentColor = Color.White,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                    ) {
                                        Text(
                                            text = "${cardIndex + 1}/${payload.cards.size}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .padding(horizontal = 7.dp, vertical = 2.dp)
                                                .testTag("rbm_card_page_badge_${messageId}_$cardIndex")
                                        )
                                    }
                                }
                            }
                        } else if (card.mediaAltText != null || card.mediaMimeType != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(cardContainerColorOverride ?: MaterialTheme.colorScheme.surfaceContainerLow)
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("rbm_card_offline_media_${messageId}_$cardIndex")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Image,
                                    contentDescription = null,
                                    tint = resolvedButtonColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = card.mediaAltText ?: "Rich media (100% Offline Mode)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cardContentColor.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (!card.title.isNullOrBlank() || !card.description.isNullOrBlank() || card.suggestions.isNotEmpty()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(12.dp)
                            ) {
                                card.title?.takeIf { it.isNotBlank() }?.let { title ->
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.testTag("rbm_card_title_${messageId}_$cardIndex")
                                    )
                                }
                                card.description?.takeIf { it.isNotBlank() }?.let { desc ->
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cardContentColor.copy(alpha = 0.88f),
                                        modifier = Modifier.testTag("rbm_card_description_${messageId}_$cardIndex")
                                    )
                                }
                                if (card.suggestions.isNotEmpty()) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp)
                                    ) {
                                        card.suggestions.forEachIndexed { actionIndex, action ->
                                            OutlinedButton(
                                                onClick = { onActionClick(action) },
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, resolvedButtonBorder),
                                                colors = if (buttonContentColorOverride != null) {
                                                    ButtonDefaults.outlinedButtonColors(contentColor = resolvedButtonColor)
                                                } else {
                                                    ButtonDefaults.outlinedButtonColors()
                                                },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("rbm_card_action_${messageId}_${cardIndex}_$actionIndex")
                                            ) {
                                                Icon(
                                                    imageVector = when (action.kind.uppercase(Locale.ROOT)) {
                                                        "OPEN_URL" -> Icons.Outlined.Public
                                                        "OPEN_MAP" -> Icons.Outlined.LocationOn
                                                        "DIAL" -> Icons.Outlined.Call
                                                        else -> Icons.Outlined.ChatBubbleOutline
                                                    },
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text(
                                                    text = action.label,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                fullScreenCardBitmap?.let { zoomBmp ->
                    Dialog(onDismissRequest = { fullScreenCardBitmap = null }, properties = safeDialogProperties()) {
                        SizeDialogWindow()
                        Surface(
                            color = Color.Black,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("mms_image_fullscreen_dialog")
                        ) {
                            Column(horizontalAlignment = Alignment.End) {
                                IconButton(onClick = { fullScreenCardBitmap = null }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Close",
                                        tint = Color.White
                                    )
                                }
                                Image(
                                    bitmap = zoomBmp.asImageBitmap(),
                                    contentDescription = card.title ?: "Full image",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f, fill = false)
                                        .padding(bottom = 16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (payload.suggestions.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .testTag("rbm_standalone_suggestions_$messageId")
        ) {
            val baseCardIdx = payload.cards.size
            payload.suggestions.forEachIndexed { actionIndex, action ->
                OutlinedButton(
                    onClick = { onActionClick(action) },
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, resolvedButtonBorder),
                    colors = if (buttonContentColorOverride != null) {
                        ButtonDefaults.outlinedButtonColors(
                            containerColor = cardContainerColorOverride ?: Color.Transparent,
                            contentColor = resolvedButtonColor
                        )
                    } else {
                        ButtonDefaults.outlinedButtonColors()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("rbm_card_action_${messageId}_${baseCardIdx}_$actionIndex")
                ) {
                    Icon(
                        imageVector = when (action.kind.uppercase(Locale.ROOT)) {
                            "OPEN_URL" -> Icons.Outlined.Public
                            "OPEN_MAP" -> Icons.Outlined.LocationOn
                            "DIAL" -> Icons.Outlined.Call
                            else -> Icons.Outlined.ChatBubbleOutline
                        },
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = action.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioAttachmentPlayerCard(
    attachment: MmsAttachmentEntity,
    isIncoming: Boolean,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null
) {
    var isPlaying by remember { mutableStateOf(false) }
    val player = remember(attachment.localFilePath) { MediaPlayer() }
    // Once prepared, play/pause just resumes; re-preparing on every tap restarted the clip from 0:00 after pause.
    var isPrepared by remember(attachment.localFilePath) { mutableStateOf(false) }

    DisposableEffect(attachment.localFilePath) {
        onDispose {
            runCatching {
                if (player.isPlaying) player.stop()
                player.release()
            }
        }
    }

    val containerColor = containerColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f)
    }
    val contentColor = contentColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimary
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mms_audio_card_${attachment.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            IconButton(
                onClick = {
                    val path = attachment.localFilePath
                    if (path.isNullOrBlank() || !File(path).exists()) return@IconButton
                    runCatching {
                        if (isPlaying) {
                            player.pause()
                            isPlaying = false
                        } else if (isPrepared) {
                            player.start()
                            isPlaying = true
                        } else {
                            player.reset()
                            player.setDataSource(path)
                            player.setOnCompletionListener { isPlaying = false }
                            player.prepare()
                            isPrepared = true
                            player.start()
                            isPlaying = true
                        }
                    }.onFailure {
                        isPlaying = false
                        isPrepared = false
                    }
                },
                modifier = Modifier
                    .size(36.dp)
                    .testTag("mms_audio_play_${attachment.id}")
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = if (isPlaying) "Pause audio" else "Play audio",
                    tint = contentColor
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.fileName ?: "Audio clip",
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatSize(attachment.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor.copy(alpha = 0.78f)
                )
            }
            Icon(
                imageVector = Icons.Outlined.AudioFile,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = contentColor.copy(alpha = 0.78f)
            )
        }
    }
}

@Composable
private fun MediaFallbackCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isIncoming: Boolean,
    modifier: Modifier = Modifier,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null
) {
    val containerColor = containerColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f)
    }
    val contentColor = contentColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimary
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor.copy(alpha = 0.78f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun QuotedReplyPreviewCard(
    messageId: Long,
    sender: String?,
    snippet: String?,
    isIncoming: Boolean,
    onClick: () -> Unit,
    containerColorOverride: Color? = null,
    contentColorOverride: Color? = null,
    accentColorOverride: Color? = null,
    quotedInSms: Boolean = false
) {
    if (sender.isNullOrBlank() && snippet.isNullOrBlank()) return
    val bgColor = containerColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.15f)
    }
    val fgColor = contentColorOverride ?: if (isIncoming) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onPrimary
    }
    val accent = accentColorOverride ?: if (isIncoming) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimary

    Surface(
        color = bgColor,
        contentColor = fgColor,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .testTag("quoted_reply_preview_$messageId")
    ) {
        Row(modifier = Modifier.padding(8.dp)) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(30.dp)
                    .background(accent, RoundedCornerShape(2.dp))
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = sender ?: "Quoted message",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (quotedInSms) {
                        Surface(
                            color = accent.copy(alpha = 0.12f),
                            contentColor = accent,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.testTag("quoted_in_sms_badge_$messageId")
                        ) {
                            Text(
                                text = "Quoted in SMS",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = snippet.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = fgColor.copy(alpha = 0.85f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ReplyQuoteModeDialog(
    originalSender: String,
    originalMessageBody: String?,
    initialMode: ReplyQuoteMode,
    currentReplyDraft: String = "",
    includeNoQuoteOption: Boolean = true,
    onConfirm: (ReplyQuoteMode) -> Unit,
    onDismiss: () -> Unit
) {
    val hasQuotableText = remember(originalMessageBody) {
        ReplyQuoteFormatter.hasQuotableText(originalMessageBody)
    }
    val isShortForPartial = remember(originalMessageBody) {
        ReplyQuoteFormatter.isShortMessageForPartial(originalMessageBody)
    }
    val resolvedInitialMode = remember(initialMode, hasQuotableText, includeNoQuoteOption) {
        when {
            !hasQuotableText -> ReplyQuoteMode.NONE
            !includeNoQuoteOption && initialMode == ReplyQuoteMode.NONE -> ReplyQuoteMode.PARTIAL
            else -> initialMode
        }
    }
    var selectedMode by remember(originalMessageBody, resolvedInitialMode) {
        mutableStateOf(resolvedInitialMode)
    }

    val previewText = remember(originalMessageBody, selectedMode, currentReplyDraft) {
        ReplyQuoteFormatter.buildRecipientPreview(
            originalMessageBody = originalMessageBody,
            mode = selectedMode,
            sampleReply = currentReplyDraft
        )
    }
    val previewSegments = remember(previewText) {
        ReplyQuoteFormatter.calculateSmsSegments(previewText)
    }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Reply options",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Replying to $originalSender — choose how the original SMS appears on their phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                val allOptions = listOf(
                    Triple(
                        ReplyQuoteMode.NONE,
                        "Don't quote original message",
                        "Send only your reply text"
                    ),
                    Triple(
                        ReplyQuoteMode.FULL,
                        "Quote full original message",
                        if (!hasQuotableText) {
                            "Unavailable — original message has no text"
                        } else {
                            "Include the complete original SMS above your reply"
                        }
                    ),
                    Triple(
                        ReplyQuoteMode.PARTIAL,
                        "Quote partial message",
                        when {
                            !hasQuotableText -> "Unavailable — original message has no text"
                            isShortForPartial -> "Same as full (message is already short)"
                            else -> "Include a short excerpt above your reply"
                        }
                    )
                )
                val options = if (includeNoQuoteOption) {
                    allOptions
                } else {
                    allOptions.filter { it.first != ReplyQuoteMode.NONE }
                }

                options.forEach { (mode, title, subtitle) ->
                    val enabled = mode == ReplyQuoteMode.NONE || hasQuotableText
                    val isSelected = selectedMode == mode
                    Surface(
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = isSelected,
                                enabled = enabled,
                                role = Role.RadioButton,
                                onClick = { selectedMode = mode }
                            )
                            .testTag("reply_quote_option_${mode.name}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = null,
                                enabled = enabled
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (enabled) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                                    }
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (enabled) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reply_quote_preview_box")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Recipient sees",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${previewSegments.charCount} chars • ${previewSegments.segmentCount} SMS",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = previewText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("reply_quote_preview_text")
                        )
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("reply_quote_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedMode) },
                modifier = Modifier.testTag("reply_quote_confirm_button")
            ) {
                Text("Reply")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("reply_quote_mode_dialog")
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionPillsRow(
    messageId: Long,
    reactions: List<MessageReaction>,
    onToggleReaction: (String) -> Unit
) {
    if (reactions.isEmpty()) return
    val grouped = remember(reactions) {
        reactions.groupBy { it.emoji }
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .padding(top = 4.dp)
            .testTag("reaction_pills_row_$messageId")
    ) {
        grouped.forEach { (emoji, list) ->
            val reactedBySelf = list.any { it.isFromSelf }
            Surface(
                color = if (reactedBySelf) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .border(
                        1.dp,
                        if (reactedBySelf) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                        else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(14.dp)
                    )
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onToggleReaction(emoji) }
                    .testTag("reaction_pill_${messageId}_$emoji")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(text = emoji, style = MaterialTheme.typography.labelMedium)
                    if (list.size > 1) {
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = list.size.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun QuickEmojiReactionBar(
    messageId: Long,
    onSelectEmoji: (String) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .padding(top = 4.dp)
            .testTag("emoji_reaction_bar_$messageId")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            RcsInteropCodec.QUICK_TAPBACK_EMOJIS.forEachIndexed { index, emoji ->
                Surface(
                    color = Color.Transparent,
                    shape = CircleShape,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable { onSelectEmoji(emoji) }
                        .testTag("reaction_emoji_${messageId}_$index")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(text = emoji, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
fun DeliveryStatusIndicator(
    messageId: Long,
    deliveryStatus: String,
    onRetry: () -> Unit,
    onEdit: (() -> Unit)? = null
) {
    val label = RcsInteropCodec.formatDeliveryStatusLabel(deliveryStatus)
    if (label.isEmpty()) return
    val upper = deliveryStatus.uppercase(Locale.ROOT)
    val isFailed = upper == "FAILED"
    val color = when (upper) {
        "FAILED" -> MaterialTheme.colorScheme.error
        "READ" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (upper) {
        "SENDING" -> Icons.Outlined.Schedule
        "SENT" -> Icons.Outlined.Done
        "DELIVERED", "READ" -> Icons.Outlined.DoneAll
        "FAILED" -> Icons.Outlined.ErrorOutline
        else -> null
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier
            .semantics(mergeDescendants = true) {}
            .testTag("message_status_$messageId")
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = color,
                modifier = Modifier.size(13.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
        if (isFailed) {
            Text(
                text = "• Retry",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("retry_failed_msg_$messageId")
            )
            Icon(
                imageVector = Icons.Outlined.Refresh,
                contentDescription = "Retry",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(13.dp)
            )
            if (onEdit != null) {
                // Edit & resend: put the text back in the message box to fix it (a wrong number, a typo) before sending.
                Text(
                    text = "• Edit",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clickable(onClick = onEdit)
                        .padding(horizontal = 4.dp, vertical = 2.dp)
                        .testTag("edit_failed_msg_$messageId")
                )
            }
        }
    }
}

private fun decodeSampledBitmap(filePath: String?, maxDim: Int): Bitmap? {
    if (filePath.isNullOrBlank()) return null
    val file = File(filePath)
    if (!file.exists()) return null
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }.getOrNull()
}

private fun openFileExternally(
    context: android.content.Context,
    systemSmsHelper: SystemSmsHelper?,
    filePath: String?,
    mimeType: String
) {
    if (filePath.isNullOrBlank() || systemSmsHelper == null) return
    val file = File(filePath)
    if (!file.exists()) return
    runCatching {
        val uri = systemSmsHelper.buildExternalShareUri(file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}

private fun iconForMime(mime: String): ImageVector {
    val lower = mime.lowercase(Locale.ROOT)
    return when {
        lower.startsWith("image/") -> Icons.Outlined.Image
        lower.startsWith("video/") -> Icons.Outlined.Videocam
        lower.startsWith("audio/") -> Icons.Outlined.AudioFile
        lower.contains("vcard") -> Icons.Outlined.ContactPage
        else -> Icons.Outlined.Description
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

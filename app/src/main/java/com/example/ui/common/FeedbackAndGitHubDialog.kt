package com.example.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.FeedbackHelper
import com.example.domain.FeedbackType
import com.example.domain.SafeDeviceDiagnostics

private const val MAX_TITLE_LENGTH = 120
private const val MAX_DESCRIPTION_LENGTH = 4000

/**
 * 100% offline Feedback, Bug Report & GitHub Repository dialog.
 * Delegates exclusively to Android `ACTION_VIEW` (pre-filled GitHub Issue URL),
 * `ACTION_SEND` (Share with optional screenshot URI), or clipboard copy — zero `INTERNET` permission.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeedbackAndGitHubDialog(
    isDefaultSmsApp: Boolean,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    diagnosticsOverride: SafeDeviceDiagnostics? = null,
    onLaunchUrl: ((String) -> Boolean)? = null,
    onShareFeedback: ((subject: String, body: String, screenshotUri: Uri?) -> Boolean)? = null
) {
    val context = LocalContext.current
    val diagnostics = remember(isDefaultSmsApp, diagnosticsOverride) {
        diagnosticsOverride ?: FeedbackHelper.collectSafeDiagnostics(isDefaultSmsApp)
    }

    var selectedTypeName by rememberSaveable { mutableStateOf(FeedbackType.SUGGESTION.name) }
    val selectedType = remember(selectedTypeName) {
        runCatching { FeedbackType.valueOf(selectedTypeName) }.getOrDefault(FeedbackType.SUGGESTION)
    }
    var titleText by rememberSaveable { mutableStateOf("") }
    var descriptionText by rememberSaveable { mutableStateOf("") }
    var includeDiagnostics by rememberSaveable { mutableStateOf(true) }
    var selectedScreenshotUriString by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedScreenshotUri = remember(selectedScreenshotUriString) {
        selectedScreenshotUriString?.let { Uri.parse(it) }
    }
    val selectedScreenshotName = remember(context, selectedScreenshotUri) {
        selectedScreenshotUri?.let { resolveDisplayName(context, it) }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedScreenshotUriString = uri.toString()
        }
    }

    val openUrlAction: (String) -> Boolean = onLaunchUrl ?: { url ->
        FeedbackHelper.launchUrlSafely(context, url)
    }
    val shareAction: (String, String, Uri?) -> Boolean = onShareFeedback ?: { subject, body, uri ->
        FeedbackHelper.launchShareFeedbackSafely(context, subject, body, uri)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("feedback_github_dialog"),
        icon = {
            Icon(
                imageVector = Icons.Outlined.Feedback,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Feedback & GitHub",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            FeedbackDialogBody(
                selectedType = selectedType,
                onSelectType = { selectedTypeName = it.name },
                titleText = titleText,
                onTitleChange = { titleText = it.take(MAX_TITLE_LENGTH) },
                descriptionText = descriptionText,
                onDescriptionChange = { descriptionText = it.take(MAX_DESCRIPTION_LENGTH) },
                includeDiagnostics = includeDiagnostics,
                onIncludeDiagnosticsChange = { includeDiagnostics = it },
                diagnostics = diagnostics,
                selectedScreenshotName = selectedScreenshotName,
                onPickScreenshot = {
                    val launched = runCatching {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                        true
                    }.getOrDefault(false)
                    if (!launched) {
                        onShowMessage("Photo picker unavailable on this device")
                    }
                },
                onClearScreenshot = { selectedScreenshotUriString = null },
                onOpenGitHubRepo = {
                    if (openUrlAction(FeedbackHelper.GITHUB_REPO_URL)) {
                        onShowMessage("Opening MySms GitHub repository")
                    } else {
                        copyTextToClipboard(context, "MySms GitHub URL", FeedbackHelper.GITHUB_REPO_URL)
                        onShowMessage("No browser found — GitHub repository link copied")
                    }
                },
                onShareClick = {
                    val subject = FeedbackHelper.formatIssueTitle(selectedType, titleText)
                    val plainBody = FeedbackHelper.buildPlainTextReport(
                        type = selectedType,
                        rawTitle = titleText,
                        rawDescription = descriptionText,
                        includeDiagnostics = includeDiagnostics,
                        diagnostics = diagnostics
                    )
                    if (shareAction(subject, plainBody, selectedScreenshotUri)) {
                        onDismiss()
                    } else {
                        copyTextToClipboard(context, "MySms Feedback", plainBody)
                        onShowMessage("No share app found — feedback copied to clipboard")
                    }
                },
                onCopyClick = {
                    val plainBody = FeedbackHelper.buildPlainTextReport(
                        type = selectedType,
                        rawTitle = titleText,
                        rawDescription = descriptionText,
                        includeDiagnostics = includeDiagnostics,
                        diagnostics = diagnostics
                    )
                    copyTextToClipboard(context, "MySms Feedback", plainBody)
                    onShowMessage("Feedback report copied to clipboard")
                }
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    val result = FeedbackHelper.buildGitHubNewIssueUrl(
                        type = selectedType,
                        rawTitle = titleText,
                        rawDescription = descriptionText,
                        includeDiagnostics = includeDiagnostics,
                        diagnostics = diagnostics,
                        hasLocalScreenshotPicked = selectedScreenshotUri != null
                    )
                    if (result.wasBodyTruncated) {
                        copyTextToClipboard(context, "MySms Feedback", result.fullMarkdownReport)
                    }
                    val opened = openUrlAction(result.url)
                    if (opened) {
                        val message = when {
                            result.wasBodyTruncated && selectedScreenshotUri != null ->
                                "Opening GitHub — full text copied & tap Attach files for your screenshot"
                            result.wasBodyTruncated ->
                                "Opening GitHub — full report copied to clipboard (body exceeded URL limit)"
                            selectedScreenshotUri != null ->
                                "Opening GitHub — tap Attach files in GitHub's editor to upload your screenshot"
                            else ->
                                "Opening pre-filled GitHub Issue in your browser"
                        }
                        onShowMessage(message)
                        onDismiss()
                    } else {
                        copyTextToClipboard(context, "MySms Feedback", result.fullMarkdownReport)
                        onShowMessage("No browser found — feedback copied to clipboard")
                    }
                },
                modifier = Modifier.testTag("feedback_submit_github_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Submit on GitHub")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("feedback_cancel_button")
            ) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackDialogBody(
    selectedType: FeedbackType,
    onSelectType: (FeedbackType) -> Unit,
    titleText: String,
    onTitleChange: (String) -> Unit,
    descriptionText: String,
    onDescriptionChange: (String) -> Unit,
    includeDiagnostics: Boolean,
    onIncludeDiagnosticsChange: (Boolean) -> Unit,
    diagnostics: SafeDeviceDiagnostics,
    selectedScreenshotName: String?,
    onPickScreenshot: () -> Unit,
    onClearScreenshot: () -> Unit,
    onOpenGitHubRepo: () -> Unit,
    onShareClick: () -> Unit,
    onCopyClick: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = "100% offline — opens a pre-filled GitHub Issue in your browser or lets you share directly. MySms never accesses the internet.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FeedbackType.entries.forEach { type ->
                FilterChip(
                    selected = selectedType == type,
                    onClick = { onSelectType(type) },
                    label = { Text(type.displayLabel) },
                    leadingIcon = {
                        Icon(
                            imageVector = when (type) {
                                FeedbackType.BUG -> Icons.Outlined.BugReport
                                FeedbackType.SUGGESTION -> Icons.Outlined.Lightbulb
                                FeedbackType.FEEDBACK -> Icons.Outlined.Feedback
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    modifier = Modifier.testTag("feedback_type_${type.name.lowercase()}")
                )
            }
        }

        OutlinedTextField(
            value = titleText,
            onValueChange = onTitleChange,
            singleLine = true,
            label = { Text("Short title") },
            placeholder = { Text("e.g. Support custom swipe threshold") },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_title_input")
        )

        OutlinedTextField(
            value = descriptionText,
            onValueChange = onDescriptionChange,
            minLines = 3,
            maxLines = 5,
            label = { Text("Details") },
            placeholder = { Text(selectedType.descriptionHint) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_description_input")
        )

        FeedbackScreenshotSection(
            selectedScreenshotName = selectedScreenshotName,
            onPickScreenshot = onPickScreenshot,
            onClearScreenshot = onClearScreenshot
        )

        FeedbackDiagnosticsSection(
            includeDiagnostics = includeDiagnostics,
            onIncludeDiagnosticsChange = onIncludeDiagnosticsChange,
            diagnostics = diagnostics
        )

        HorizontalDivider()

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onShareClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .testTag("feedback_share_button")
            ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Share", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = onCopyClick,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 42.dp)
                    .testTag("feedback_copy_button")
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Copy", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        TextButton(
            onClick = onOpenGitHubRepo,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_open_repo_button")
        ) {
            Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("View GitHub Repository (ddastoor/TRAISms)")
        }
    }
}

@Composable
private fun FeedbackScreenshotSection(
    selectedScreenshotName: String?,
    onPickScreenshot: () -> Unit,
    onClearScreenshot: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(10.dp)
        ) {
            if (selectedScreenshotName == null) {
                OutlinedButton(
                    onClick = onPickScreenshot,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_attach_screenshot_button")
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Attach Screenshot (Optional)")
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_attached_screenshot_row")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = selectedScreenshotName,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onClearScreenshot,
                        modifier = Modifier
                            .size(32.dp)
                            .testTag("feedback_remove_screenshot_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Remove screenshot",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Text(
                text = if (selectedScreenshotName != null) {
                    "Attaches automatically via Share. For GitHub Issues, tap Attach files in GitHub's editor. Reminder: blur sensitive SMS info before sharing publicly."
                } else {
                    "Attaches directly via Share, or attach inside GitHub's editor. Reminder: blur sensitive SMS details first."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun FeedbackDiagnosticsSection(
    includeDiagnostics: Boolean,
    onIncludeDiagnosticsChange: (Boolean) -> Unit,
    diagnostics: SafeDeviceDiagnostics
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Checkbox(
                checked = includeDiagnostics,
                onCheckedChange = onIncludeDiagnosticsChange,
                modifier = Modifier.testTag("feedback_include_diagnostics_checkbox")
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Include safe device & app version info",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Never includes SMS messages, contacts, or phone numbers.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (includeDiagnostics) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("feedback_diagnostics_preview")
            ) {
                Text(
                    text = diagnostics.toCompactPreview(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }
    }
}

private fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
    return queried?.takeIf { it.isNotBlank() }
        ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Selected screenshot"
}

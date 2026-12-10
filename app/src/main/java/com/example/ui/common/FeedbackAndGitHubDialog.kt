package com.example.ui.common

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.domain.FeedbackHelper
import com.example.domain.FeedbackType
import com.example.domain.SafeDeviceDiagnostics
import com.example.domain.ScreenshotRedactorEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_TITLE_LENGTH = 120
private const val MAX_DESCRIPTION_LENGTH = 4000

/**
 * 100% offline Feedback, Bug Report & GitHub Repository dialog with built-in
 * irreversible blackout Screenshot Redactor.
 *
 * Uses a bounded, edge-to-edge-safe `Dialog` with a pinned header, independently
 * scrollable body (`weight(1f, fill = false)`), and pinned bottom action bar so primary
 * actions ("Close" / "Submit on GitHub") and top controls are NEVER clipped on short
 * viewports, high font scales (`1.3x`–`1.5x`), Android 15–17 edge-to-edge bars, or open IME.
 */
@Composable
fun FeedbackAndGitHubDialog(
    isDefaultSmsApp: Boolean,
    onDismiss: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
    diagnosticsOverride: SafeDeviceDiagnostics? = null,
    initialScreenshotUriOverride: Uri? = null,
    redactorBitmapOverride: Bitmap? = null,
    onSaveRedactedToCacheOverride: ((Bitmap) -> Uri?)? = null,
    onSaveRedactedToGalleryOverride: ((Bitmap) -> Uri?)? = null,
    onLaunchUrl: ((String) -> Boolean)? = null,
    onShareFeedback: ((subject: String, body: String, screenshotUri: Uri?) -> Boolean)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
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
    var selectedScreenshotUriString by rememberSaveable(initialScreenshotUriOverride) {
        mutableStateOf(initialScreenshotUriOverride?.toString())
    }
    var isScreenshotRedacted by rememberSaveable(initialScreenshotUriOverride) { mutableStateOf(false) }
    var isRedactedSavedToPhotos by rememberSaveable(initialScreenshotUriOverride) { mutableStateOf(false) }
    var showRedactorDialog by remember { mutableStateOf(false) }
    var showUnredactedGitHubWarning by remember { mutableStateOf(false) }

    val selectedScreenshotUri = remember(selectedScreenshotUriString) {
        selectedScreenshotUriString?.let { Uri.parse(it) }
    }
    val selectedScreenshotName = remember(context, selectedScreenshotUri, isScreenshotRedacted) {
        when {
            selectedScreenshotUri == null -> null
            isScreenshotRedacted -> "Redacted screenshot (PNG)"
            else -> resolveDisplayName(context, selectedScreenshotUri)
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            selectedScreenshotUriString = uri.toString()
            isScreenshotRedacted = false
            isRedactedSavedToPhotos = false
        }
    }

    val openUrlAction: (String) -> Boolean = onLaunchUrl ?: { url ->
        FeedbackHelper.launchUrlSafely(context, url)
    }
    val shareAction: (String, String, Uri?) -> Boolean = onShareFeedback ?: { subject, body, uri ->
        FeedbackHelper.launchShareFeedbackSafely(context, subject, body, uri)
    }

    fun proceedToOpenGitHubIssue(savedCopyInPhotos: Boolean) {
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
                selectedScreenshotUri != null && savedCopyInPhotos ->
                    "Opening GitHub — redacted screenshot saved to Photos/MySms; tap Attach files to upload"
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
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 6.dp,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .testTag("feedback_github_dialog")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // 1. Pinned compact header (never scrolls away)
                    FeedbackDialogHeader(onDismiss = onDismiss)

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 2. Scrollable body (shrinks gracefully on any viewport / font scale / open IME)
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
                        isScreenshotRedacted = isScreenshotRedacted,
                        isRedactedSavedToPhotos = isRedactedSavedToPhotos,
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
                        onOpenRedactor = {
                            if (selectedScreenshotUri != null) {
                                showRedactorDialog = true
                            }
                        },
                        onClearScreenshot = {
                            selectedScreenshotUriString = null
                            isScreenshotRedacted = false
                            isRedactedSavedToPhotos = false
                        },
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
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // 3. Pinned bottom action bar (always visible, never clipped off-screen)
                    FeedbackDialogFooter(
                        onDismiss = onDismiss,
                        onSubmitGitHub = {
                            val attachedUri = selectedScreenshotUri
                            when {
                                attachedUri != null && !isScreenshotRedacted -> {
                                    showUnredactedGitHubWarning = true
                                }
                                attachedUri != null && isScreenshotRedacted && !isRedactedSavedToPhotos -> {
                                    scope.launch {
                                        val savedToPhotos = withContext(Dispatchers.IO) {
                                            val bmp = redactorBitmapOverride
                                                ?: ScreenshotRedactorEngine.loadSafeBitmapForRedaction(context, attachedUri)
                                            val savedUri = bmp?.let {
                                                onSaveRedactedToGalleryOverride?.invoke(it)
                                                    ?: ScreenshotRedactorEngine.saveRedactedPngToGallery(context, it)
                                            }
                                            savedUri != null
                                        }
                                        if (savedToPhotos) {
                                            isRedactedSavedToPhotos = true
                                        }
                                        proceedToOpenGitHubIssue(savedCopyInPhotos = savedToPhotos)
                                    }
                                }
                                else -> proceedToOpenGitHubIssue(savedCopyInPhotos = isRedactedSavedToPhotos)
                            }
                        }
                    )
                }
            }
        }
    }

    if (showUnredactedGitHubWarning && selectedScreenshotUri != null) {
        AlertDialog(
            onDismissRequest = { showUnredactedGitHubWarning = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 460.dp)
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("feedback_unredacted_warning_dialog"),
            icon = {
                Icon(
                    imageVector = Icons.Outlined.Draw,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text("Redact screenshot first?") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = "GitHub Issues are public. You can black out sensitive SMS text, phone numbers, or OTPs right inside MySms before opening GitHub (and save a clean copy to Photos/MySms for 1-tap upload).",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUnredactedGitHubWarning = false
                        showRedactorDialog = true
                    },
                    modifier = Modifier.testTag("feedback_warning_redact_first_button")
                ) {
                    Text("Redact Screenshot")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showUnredactedGitHubWarning = false
                        proceedToOpenGitHubIssue(savedCopyInPhotos = false)
                    },
                    modifier = Modifier.testTag("feedback_warning_continue_github_button")
                ) {
                    Text("Continue to GitHub")
                }
            }
        )
    }

    if (showRedactorDialog && selectedScreenshotUri != null) {
        ScreenshotRedactorDialog(
            sourceUri = selectedScreenshotUri,
            onDismiss = { showRedactorDialog = false },
            onRedactionApplied = { redactedCacheUri, savedToPhotos ->
                selectedScreenshotUriString = redactedCacheUri.toString()
                isScreenshotRedacted = true
                isRedactedSavedToPhotos = savedToPhotos
                showRedactorDialog = false
            },
            onShowMessage = onShowMessage,
            initialBitmapOverride = redactorBitmapOverride,
            onSaveToCacheOverride = onSaveRedactedToCacheOverride,
            onSaveToGalleryOverride = onSaveRedactedToGalleryOverride
        )
    }
}

@Composable
private fun FeedbackDialogHeader(onDismiss: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.Feedback,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Feedback & GitHub",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "100% offline — opens in browser or shares",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("feedback_header_close_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Close feedback dialog"
            )
        }
    }
}

@Composable
private fun FeedbackDialogFooter(
    onDismiss: () -> Unit,
    onSubmitGitHub: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        TextButton(
            onClick = onDismiss,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.testTag("feedback_cancel_button")
        ) {
            Text("Close", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(modifier = Modifier.weight(1f))
        Button(
            onClick = onSubmitGitHub,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .heightIn(min = 44.dp)
                .testTag("feedback_submit_github_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("GitHub Issue", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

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
    isScreenshotRedacted: Boolean,
    isRedactedSavedToPhotos: Boolean,
    onPickScreenshot: () -> Unit,
    onOpenRedactor: () -> Unit,
    onClearScreenshot: () -> Unit,
    onOpenGitHubRepo: () -> Unit,
    onShareClick: () -> Unit,
    onCopyClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            FeedbackType.entries.forEach { type ->
                val isSelected = selectedType == type
                val shortLabel = when (type) {
                    FeedbackType.BUG -> "Bug"
                    FeedbackType.SUGGESTION -> "Idea"
                    FeedbackType.FEEDBACK -> "Other"
                }
                Surface(
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .clickable { onSelectType(type) }
                        .testTag("feedback_type_${type.name.lowercase()}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = when (type) {
                                FeedbackType.BUG -> Icons.Outlined.BugReport
                                FeedbackType.SUGGESTION -> Icons.Outlined.Lightbulb
                                FeedbackType.FEEDBACK -> Icons.Outlined.Feedback
                            },
                            contentDescription = null,
                            tint = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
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
            minLines = 2,
            maxLines = 5,
            label = { Text("Details") },
            placeholder = { Text(selectedType.descriptionHint) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_description_input")
        )

        FeedbackScreenshotSection(
            selectedScreenshotName = selectedScreenshotName,
            isScreenshotRedacted = isScreenshotRedacted,
            isRedactedSavedToPhotos = isRedactedSavedToPhotos,
            onPickScreenshot = onPickScreenshot,
            onOpenRedactor = onOpenRedactor,
            onClearScreenshot = onClearScreenshot
        )

        FeedbackDiagnosticsSection(
            includeDiagnostics = includeDiagnostics,
            onIncludeDiagnosticsChange = onIncludeDiagnosticsChange,
            diagnostics = diagnostics
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onShareClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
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
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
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
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("feedback_open_repo_button")
        ) {
            Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "View GitHub Repository",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FeedbackScreenshotSection(
    selectedScreenshotName: String?,
    isScreenshotRedacted: Boolean,
    isRedactedSavedToPhotos: Boolean,
    onPickScreenshot: () -> Unit,
    onOpenRedactor: () -> Unit,
    onClearScreenshot: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(12.dp),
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
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_attach_screenshot_button")
                ) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Attach Screenshot",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_attached_screenshot_row")
                ) {
                    Icon(
                        imageVector = if (isScreenshotRedacted) Icons.Outlined.CheckCircle else Icons.Outlined.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedScreenshotName,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                isScreenshotRedacted && isRedactedSavedToPhotos ->
                                    "Redacted & saved to Photos/MySms (EXIF stripped)"
                                isScreenshotRedacted ->
                                    "Redacted & EXIF stripped"
                                else ->
                                    "Not redacted yet — tap below to black out sensitive info"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("feedback_screenshot_status_text")
                        )
                    }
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

                FilledTonalButton(
                    onClick = onOpenRedactor,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("feedback_redact_screenshot_button")
                ) {
                    Icon(Icons.Outlined.Draw, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isScreenshotRedacted) "Edit Redaction" else "Redact Sensitive Info",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = if (selectedScreenshotName != null) {
                    "Attaches via Share. For GitHub, saving to Photos/MySms puts your redacted copy first when tapping Attach files."
                } else {
                    "Never auto-captures your screen. Pick a manual screenshot to redact sensitive SMS info first."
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
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onIncludeDiagnosticsChange(!includeDiagnostics) }
        ) {
            Checkbox(
                checked = includeDiagnostics,
                onCheckedChange = onIncludeDiagnosticsChange,
                modifier = Modifier.testTag("feedback_include_diagnostics_checkbox")
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Include safe device & app info",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = "Never includes SMS, contacts, or phone numbers.",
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

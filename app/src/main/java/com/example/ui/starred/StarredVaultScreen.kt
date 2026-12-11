package com.example.ui.starred

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchMatcher
import com.example.ui.common.CategoryBadgePill
import com.example.ui.common.ExportOptionsDialog
import com.example.ui.common.formatFullDateTime
import com.example.ui.common.twoLineTopAppBarHeight
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarredVaultScreen(
    starredMessages: List<SmsMessageEntity>,
    onBack: () -> Unit,
    onOpenThread: (String) -> Unit,
    onUnstarMessage: (SmsMessageEntity) -> Unit,
    nicknamesBySender: Map<String, String> = emptyMap(),
    onWriteExportToUri: (Uri, ExportFormat, String, List<ExportableMessage>, (Result<Int>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Export unavailable")))
    },
    onShareExport: (ExportFormat, String, String, List<ExportableMessage>, (Result<Uri>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Share unavailable")))
    }
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showExportDialog by remember { mutableStateOf(false) }
    // Saveable: rotating/theme change while the system "Save as" picker is open must not write an empty file.
    var pendingSaveFormat by rememberSaveable { mutableStateOf<ExportFormat?>(null) }

    val exportableMessages = remember(starredMessages, nicknamesBySender) {
        starredMessages.map { msg ->
            ExportableMessage(
                id = msg.id,
                timestampMillis = msg.timestampMillis,
                rawAddress = msg.rawAddress,
                contactName = msg.contactName,
                nickname = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
                    ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)],
                category = msg.category,
                isIncoming = msg.isIncoming,
                extractedOtp = msg.extractedOtp,
                body = msg.body,
                mmsSubject = msg.mmsSubject
            )
        }
    }

    val saveExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fmt = pendingSaveFormat
        pendingSaveFormat = null
        if (uri != null && fmt != null) {
            onWriteExportToUri(uri, fmt, "MySms Starred Vault", exportableMessages) { res ->
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        if (res.isSuccess) "Exported ${res.getOrDefault(0)} starred message(s)"
                        else res.exceptionOrNull()?.message ?: "Export failed"
                    )
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    expandedHeight = twoLineTopAppBarHeight(),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("starred_vault_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "Starred Vault",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Protected from OTP & Promotional auto-delete",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                if (starredMessages.isEmpty()) {
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("No starred messages to export")
                                    }
                                } else {
                                    showExportDialog = true
                                }
                            },
                            modifier = Modifier.testTag("starred_export_action")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = "Export Starred Vault"
                            )
                        }
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .testTag("starred_vault_screen")
    ) { innerPadding ->
        if (starredMessages.isEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp)
                    .testTag("starred_vault_empty_state")
            ) {
                Icon(
                    imageVector = Icons.Outlined.StarOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "No starred messages yet",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Tap the star icon on any message inside a conversation to protect it in your Starred Vault.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
            ) {
                items(
                    items = starredMessages,
                    key = { it.id }
                ) { msg ->
                    val baseSenderTitle = msg.contactName
                        ?: PhoneAndSenderNormalizer.formatDisplaySender(msg.rawAddress)
                    val nickname = (nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
                        ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)])
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
                    val senderTitle = nickname ?: baseSenderTitle
                    Card(
                        onClick = { onOpenThread(msg.threadKey) },
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("starred_vault_item_${msg.id}")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = senderTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (nickname != null) {
                                        Text(
                                            text = if (msg.contactName != null && msg.contactName != msg.rawAddress) {
                                                "${msg.contactName} • ${msg.rawAddress}"
                                            } else {
                                                msg.rawAddress
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("starred_nickname_subtitle_${msg.id}")
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                CategoryBadgePill(category = msg.category)
                                Spacer(modifier = Modifier.width(4.dp))
                                IconButton(
                                    onClick = { onUnstarMessage(msg) },
                                    modifier = Modifier
                                        .size(32.dp)
                                        .testTag("unstar_message_button_${msg.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Star,
                                        contentDescription = "Unstar message",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            Text(
                                text = msg.body,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = formatFullDateTime(msg.timestampMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showExportDialog) {
        ExportOptionsDialog(
            title = "Starred Vault",
            includeTxt = false,
            onDismiss = { showExportDialog = false },
            onSaveFormat = { fmt ->
                showExportDialog = false
                pendingSaveFormat = fmt
                saveExportLauncher.launch(
                    MessageExportEngine.buildSuggestedFileName("mysms_starred_vault", fmt)
                )
            },
            onShareFormat = { fmt ->
                showExportDialog = false
                onShareExport(fmt, "mysms_starred_vault", "MySms Starred Vault", exportableMessages) { res ->
                    res.onSuccess { uri ->
                        if (!MessageExportEngine.launchShareExportIntent(context, uri, fmt, "MySms Starred Vault")) {
                            scope.launch {
                                snackbarHostState.showSnackbar("No app available to share export")
                            }
                        }
                    }.onFailure { err ->
                        scope.launch {
                            snackbarHostState.showSnackbar(err.message ?: "Share export failed")
                        }
                    }
                }
            },
            onOpenInSheets = {
                showExportDialog = false
                MessageExportEngine.launchOpenInGoogleSheets(
                    context = context,
                    fileNamePrefix = "mysms_starred_vault_ledger",
                    title = "MySms Starred Vault Ledger",
                    messages = exportableMessages
                ).onFailure { err ->
                    scope.launch {
                        snackbarHostState.showSnackbar(err.message ?: "Unable to open in Google Sheets")
                    }
                }
            },
            onCopyTsv = {
                showExportDialog = false
                val copied = MessageExportEngine.copyLedgerTsvToClipboard(
                    context = context,
                    messages = exportableMessages,
                    includeHeader = true
                )
                scope.launch {
                    snackbarHostState.showSnackbar(
                        when {
                            copied > 0 -> "Copied $copied ledger row(s) as TSV"
                            copied < 0 -> "Too many rows for the clipboard. Use Open in Sheets or CSV export."
                            else -> "No transactional rows found to copy"
                        }
                    )
                }
            },
            onOpenInDocs = {
                showExportDialog = false
                MessageExportEngine.launchOpenInGoogleDocs(
                    context = context,
                    fileNamePrefix = "mysms_starred_vault",
                    title = "MySms Starred Vault",
                    messages = exportableMessages
                ).onFailure { err ->
                    scope.launch {
                        snackbarHostState.showSnackbar(err.message ?: "Unable to open in Google Docs")
                    }
                }
            },
            onExportIcsCalendar = {
                showExportDialog = false
                val eventCount = MessageExportEngine.countCalendarEvents(exportableMessages)
                if (eventCount == 0) {
                    scope.launch {
                        snackbarHostState.showSnackbar("No calendar events detected in Starred Vault")
                    }
                } else {
                    val res = MessageExportEngine.launchOpenInGoogleCalendar(
                        context = context,
                        fileNamePrefix = "mysms_starred_vault_events",
                        title = "MySms Starred Vault Events",
                        messages = exportableMessages
                    )
                    res.onFailure {
                        pendingSaveFormat = ExportFormat.ICS
                        saveExportLauncher.launch(
                            MessageExportEngine.buildSuggestedFileName("mysms_starred_vault_events", ExportFormat.ICS)
                        )
                    }
                }
            }
        )
    }
}

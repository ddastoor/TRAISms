package com.example.ui.privacy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PhoneDisabled
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.BlockedSenderEntity
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.SystemBlockList
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.TraiDndReporter
import com.example.domain.security.PrivacyAndFocusPolicy
import com.example.ui.common.AutoShrinkText
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.common.twoLineTopAppBarHeight
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun BlockedAndSpamScreen(
    blockedSenders: List<BlockedSenderEntity>,
    blockedMessages: List<SmsMessageEntity>,
    spam1909Candidates: List<SmsMessageEntity>,
    initialTabIndex: Int = 0,
    nowMillis: Long? = null,
    onUnblockSender: (String) -> Unit,
    onOpenThread: (String) -> Unit,
    onDeleteBlockedThread: (String) -> Unit,
    onReportBatchTo1909: (List<String>, (sentCount: Int, failedCount: Int) -> Unit) -> Unit,
    onBack: () -> Unit,
    reported1909MessageIds: Set<Long> = emptySet(),
    onMarkReportedTo1909: (List<Long>) -> Unit = {},
    noisySenders: List<NoisySender> = emptyList(),
    onNoisySenderAction: (NoisySender, NoisySenderAction) -> Unit = { _, _ -> }
) {
    val effectiveNowMillis = nowMillis ?: remember { System.currentTimeMillis() }
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTabIndex.coerceIn(0, 2)) }
    val selectedFor1909Ids = remember { mutableStateListOf<Long>() }
    var showBatchConfirmDialog by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val blockedCountByThread = remember(blockedMessages) {
        blockedMessages.groupingBy { it.threadKey }.eachCount()
    }
    val eligibleCandidates = remember(spam1909Candidates, effectiveNowMillis) {
        spam1909Candidates.filter {
            it.id !in reported1909MessageIds &&
                PrivacyAndFocusPolicy.isEligibleForTrai1909(it.timestampMillis, effectiveNowMillis)
        }
    }
    LaunchedEffect(eligibleCandidates) {
        val validIds = eligibleCandidates.mapTo(HashSet()) { it.id }
        selectedFor1909Ids.retainAll { it in validIds }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                expandedHeight = twoLineTopAppBarHeight(),
                title = {
                    Column {
                        AutoShrinkText(
                            text = "Blocked & Spam (1909)",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${blockedSenders.size} blocked • ${eligibleCandidates.size} eligible for 1909",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("blocked_spam_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    val ctx = LocalContext.current
                    IconButton(
                        onClick = {
                            if (!SystemBlockList.openSystemBlockedNumbers(ctx)) {
                                scope.launch { snackbarHostState.showSnackbar("Your phone's block list isn't available") }
                            }
                        },
                        modifier = Modifier.testTag("blocked_spam_phone_block_list")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PhoneDisabled,
                            contentDescription = "Phone's call block list"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        modifier = Modifier
            .fillMaxSize()
            .testTag("blocked_and_spam_screen")
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                modifier = Modifier.testTag("blocked_spam_tabs")
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { AutoShrinkText(text = "Blocked (${blockedSenders.size})", style = LocalTextStyle.current) },
                    modifier = Modifier.testTag("blocked_tab_senders")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { AutoShrinkText(text = "1909 (${eligibleCandidates.size})", style = LocalTextStyle.current) },
                    modifier = Modifier.testTag("blocked_tab_1909")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { AutoShrinkText(text = "Noisy (${noisySenders.size})", style = LocalTextStyle.current) },
                    modifier = Modifier.testTag("blocked_tab_noisy")
                )
            }

            if (selectedTab == 0) {
                if (blockedSenders.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp)
                            .testTag("blocked_senders_empty_state")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Block,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(44.dp)
                            )
                            Text(
                                text = "No blocked senders",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Blocked numbers and spam headers are silently quarantined here with zero notifications, badges, or Inbox clutter.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("blocked_senders_list")
                    ) {
                        items(blockedSenders, key = { it.threadKey }) { sender ->
                            val title = sender.displayName?.takeIf { it.isNotBlank() }
                                ?: PhoneAndSenderNormalizer.formatSenderTitle(sender.rawAddress)
                            val count = blockedCountByThread[sender.threadKey] ?: 0
                            val blockedDate = remember(sender.blockedAtMillis) {
                                SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
                                    .format(Date(sender.blockedAtMillis))
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("blocked_sender_card_${sender.threadKey}")
                            ) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(14.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = title,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "$count quarantined SMS • Blocked $blockedDate",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                onDeleteBlockedThread(sender.threadKey)
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Moved quarantined messages from $title to Trash")
                                                }
                                            },
                                            modifier = Modifier.testTag("blocked_delete_thread_${sender.threadKey}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.DeleteOutline,
                                                contentDescription = "Delete quarantined messages",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        if (count > 0) {
                                            OutlinedButton(
                                                onClick = { onOpenThread(sender.threadKey) },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("blocked_view_thread_${sender.threadKey}")
                                            ) {
                                                Text("View", style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                onUnblockSender(sender.threadKey)
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Unblocked $title")
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.testTag("blocked_unblock_btn_${sender.threadKey}")
                                        ) {
                                            Text("Unblock", style = MaterialTheme.typography.labelMedium)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (selectedTab == 2) {
                NoisySendersList(
                    senders = noisySenders,
                    onAction = { sender, action ->
                        onNoisySenderAction(sender, action)
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                when (action) {
                                    NoisySenderAction.BLOCK -> "Blocked ${sender.title}"
                                    NoisySenderAction.MUTE -> "Muted ${sender.title}"
                                    NoisySenderAction.AUTO_TRASH -> "New messages from ${sender.title} will go to Trash"
                                }
                            )
                        }
                    }
                )
            } else {
                // Batch TRAI 1909 Queue
                Column(modifier = Modifier.fillMaxSize()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "TRAI 1909 7-Day Report Window",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Select unsolicited SMS received within 7 days to report to 1909 offline.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = { showBatchConfirmDialog = true },
                                enabled = selectedFor1909Ids.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.testTag("batch_1909_send_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Report,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Report (${selectedFor1909Ids.size})",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }

                    if (spam1909Candidates.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp)
                                .testTag("batch_1909_empty_state")
                        ) {
                            Text(
                                text = "No blocked, promotional, or unknown spam messages found.",
                                style = MaterialTheme.typography.bodySmall,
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
                                .testTag("batch_1909_list")
                        ) {
                            items(spam1909Candidates, key = { it.id }) { msg ->
                                val alreadyReported = msg.id in reported1909MessageIds
                                val eligible = !alreadyReported &&
                                    PrivacyAndFocusPolicy.isEligibleForTrai1909(msg.timestampMillis, effectiveNowMillis)
                                val hoursLeft = PrivacyAndFocusPolicy.remainingTraiWindowHours(msg.timestampMillis, effectiveNowMillis)
                                val checked = msg.id in selectedFor1909Ids
                                val senderLabel = PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress)
                                Surface(
                                    color = if (checked) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (checked) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = eligible) {
                                            if (checked) selectedFor1909Ids.remove(msg.id)
                                            else selectedFor1909Ids.add(msg.id)
                                        }
                                        .testTag("batch_1909_item_${msg.id}")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        modifier = Modifier.padding(12.dp)
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            enabled = eligible,
                                            onCheckedChange = { isChecked ->
                                                if (isChecked) {
                                                    if (msg.id !in selectedFor1909Ids) selectedFor1909Ids.add(msg.id)
                                                } else {
                                                    selectedFor1909Ids.remove(msg.id)
                                                }
                                            },
                                            modifier = Modifier.testTag("batch_1909_checkbox_${msg.id}")
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Column(
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            // The status pill wraps under the sender when both don't fit (large
                                            // fonts), instead of squeezing the sender ID to a few letters.
                                            FlowRow(
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = senderLabel,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .align(Alignment.CenterVertically)
                                                        .padding(end = 8.dp)
                                                )
                                                Surface(
                                                    color = if (eligible) {
                                                        MaterialTheme.colorScheme.secondaryContainer
                                                    } else {
                                                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.6f)
                                                    },
                                                    shape = RoundedCornerShape(6.dp)
                                                ) {
                                                    Text(
                                                        text = when {
                                                            alreadyReported -> "Reported to 1909 ✓"
                                                            eligible -> "Eligible • ${formatTraiTimeLeft(hoursLeft)} left"
                                                            else -> "Expired (>7 days)"
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = if (eligible) {
                                                            MaterialTheme.colorScheme.onSecondaryContainer
                                                        } else {
                                                            MaterialTheme.colorScheme.onErrorContainer
                                                        },
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = msg.body,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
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
        }
    }

    if (showBatchConfirmDialog) {
        val selectedMessages = spam1909Candidates.filter { it.id in selectedFor1909Ids }
        val complaints = selectedMessages.map { msg ->
            TraiDndReporter.formatComplaintSms(
                briefDescription = TraiDndReporter.defaultDescriptionFor(msg.category, msg.body),
                rawAddress = msg.rawAddress,
                timestampMillis = msg.timestampMillis
            )
        }
        FullWidthAlertDialog(
            onDismissRequest = { showBatchConfirmDialog = false },
            title = { Text("Report ${complaints.size} SMS to TRAI 1909?") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "MySms will send ${complaints.size} standard TRAI UCC complaint SMS directly to 1909 from your SIM:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    complaints.take(3).forEach { line ->
                        Text(
                            text = "• $line",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (complaints.size > 3) {
                        Text(
                            text = "+ ${complaints.size - 3} more complaint(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showBatchConfirmDialog = false },
                    modifier = Modifier.testTag("batch_1909_cancel_button")
                ) {
                    Text("Cancel")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatchConfirmDialog = false
                        val reportedIds = selectedFor1909Ids.toList()
                        selectedFor1909Ids.clear()
                        onReportBatchTo1909(complaints) { sent, failed ->
                            // Only remember a fully sent batch; after a partial failure the user can resend it.
                            if (failed == 0 && sent > 0) onMarkReportedTo1909(reportedIds)
                            scope.launch {
                                val notice = if (failed == 0) {
                                    "Sent $sent TRAI 1909 spam complaint(s)"
                                } else {
                                    "Sent $sent complaint(s), $failed failed"
                                }
                                snackbarHostState.showSnackbar(notice)
                            }
                        }
                    },
                    modifier = Modifier.testTag("batch_1909_confirm_button")
                ) {
                    Text("Send to 1909")
                }
            },
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .testTag("batch_1909_confirm_dialog")
        )
    }
}

private fun formatTraiTimeLeft(hoursLeft: Int): String =
    if (hoursLeft < 24) "${hoursLeft}h" else "${hoursLeft / 24}d ${hoursLeft % 24}h"

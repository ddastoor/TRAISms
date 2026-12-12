package com.example.ui.messages

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.NotificationsPaused
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.BuildConfig
import com.example.R
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.SmsCategory
import com.example.data.db.ThreadSummary
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.OtpClipboardHelper
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.ThreadSnoozeScheduler
import com.example.domain.classifier.NeedsReplyCandidate
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchFilter
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.SearchDateRange
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyStripSummary
import com.example.domain.travel.TripsParcelsStripSummary
import com.example.ui.common.ExportOptionsDialog
import com.example.ui.common.FeedbackAndGitHubDialog
import com.example.ui.common.GlobalDeleteAllMessagesDialog
import com.example.ui.common.MoveSenderCategoryBottomSheet
import com.example.ui.common.MuteForAWhileDialog
import com.example.ui.common.SenderNicknameDialog
import com.example.ui.common.SnoozedThreadEntry
import com.example.ui.common.SnoozedThreadsDialog
import com.example.ui.common.ThreadRowItem
import com.example.ui.common.ThreadSnoozeDialog
import com.example.ui.common.copyOtpToClipboard
import com.example.ui.common.swipeToCall
import com.example.ui.common.visualStyle
import com.example.ui.privacy.LockConversationModeDialog
import com.example.ui.theme.CategoryTabSelectedBadgeBg
import com.example.ui.theme.CategoryTabSelectedPaleBlueBg
import com.example.ui.theme.CategoryTabSelectedPaleBlueBorder
import com.example.ui.theme.CategoryTabTextBlack
import com.example.ui.theme.CategoryTabUnselectedBadgeBg
import com.example.ui.theme.CategoryTabUnselectedBorder
import com.example.ui.theme.CategoryTabUnselectedDarkBg
import com.example.ui.theme.CategoryTabUnselectedLightBg
import com.example.ui.theme.ComposeFabDarkBlueFg
import com.example.ui.theme.ComposeFabLightBlueBg
import com.example.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

internal fun formatInboxAppVersion(rawVersion: String): String =
    rawVersion.trim().removePrefix("v").removePrefix("V").trim()

internal fun formatInboxAppTitleText(appName: String, rawVersion: String): String {
    val normalizedVersion = formatInboxAppVersion(rawVersion)
    return if (normalizedVersion.isEmpty()) appName else "$appName ($normalizedVersion)"
}

private fun formatConversationSenderTitle(thread: ThreadSummary): String =
    thread.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(thread.rawAddress)

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun MessagesScreen(
    selectedCategory: SmsCategory,
    threads: List<ThreadSummary>,
    categoryCounts: Map<SmsCategory, CategoryUnreadCount>,
    totalMessageCount: Int,
    searchQuery: String,
    leftSwipeAction: LeftSwipeAction,
    rightSwipeAction: LeftSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
    activeRegionBadge: String = "",
    syncProgress: SyncProgressState,
    isDefaultSmsApp: Boolean,
    showSetupBanner: Boolean,
    showEmulatorDemoBanner: Boolean,
    systemSmsHelper: SystemSmsHelper,
    onSelectCategory: (SmsCategory) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onOpenThread: (String) -> Unit,
    onOpenCompose: () -> Unit,
    onOpenOnboardingGuide: () -> Unit,
    onDismissSetupBanner: () -> Unit,
    onArchiveThread: (String, Boolean) -> Unit,
    onDeleteThread: (String) -> Unit,
    onAssignSenderCategory: (threadKey: String, senderTitle: String, target: SmsCategory, alwaysRule: Boolean) -> Unit,
    onDeleteAllInCurrentTab: (SmsCategory, (Int) -> Unit) -> Unit,
    onRequestCountInCurrentTab: suspend (SmsCategory) -> Int,
    onDeleteAllInApp: () -> Unit,
    onTriggerDeviceSync: () -> Unit,
    onSeedDemoInbox: () -> Unit,
    promoAutoDeleteDays: Int = 7,
    otpAutoDeleteDays: Int = 0,
    onUpdatePromoAutoDelete: (Int) -> Unit = {},
    onUpdateOtpAutoDelete: (Int) -> Unit = {},
    showUnreadOnly: Boolean = true,
    onToggleCategoryUnreadOnly: (SmsCategory, Boolean) -> Unit = { _, _ -> },
    onMarkAllReadInCurrentTab: (SmsCategory, (Int) -> Unit) -> Unit = { _, onDone -> onDone(0) },
    onOpenStarredVault: () -> Unit = {},
    onOpenReminders: () -> Unit = {},
    activeReminderCount: Int = 0,
    onOpenMoneyAndBills: () -> Unit = {},
    txnMoneyStrip: MoneyStripSummary? = null,
    isMoneyBillsLocked: Boolean = false,
    onOpenTripsAndParcels: () -> Unit = {},
    svcHubStrip: TripsParcelsStripSummary? = null,
    onOpenAutomationAndDigest: () -> Unit = {},
    onOpenLockedVault: () -> Unit = {},
    onLockConversation: (threadKey: String, mode: ChatLockMode) -> Unit = { _, _ -> },
    onRemoveConversationLock: (threadKey: String, senderTitle: String) -> Unit = { _, _ -> },
    onSwitchConversationLockMode: (threadKey: String, senderTitle: String, targetMode: ChatLockMode) -> Unit = { _, _, _ -> },
    onOpenBlockedAndSpam: () -> Unit = {},
    isManualQuietModeActive: Boolean = false,
    onDisableManualQuietMode: () -> Unit = {},
    needsReplyCandidates: List<NeedsReplyCandidate> = emptyList(),
    onDismissNeedsReply: (Long) -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onTogglePinThread: (String) -> Unit = {},
    onMarkThreadRead: (String) -> Unit = {},
    appVersion: String = BuildConfig.VERSION_NAME,
    markOtpReadOnCopy: Boolean = true,
    autoClearOtpClipboard: Boolean = false,
    searchFilter: PowerSearchFilter = PowerSearchFilter(),
    onSearchFilterChange: (PowerSearchFilter) -> Unit = {},
    powerSearchThreads: List<ThreadSummary>? = null,
    onSetSenderNickname: (threadKeyOrAddress: String, nickname: String) -> Unit = { _, _ -> },
    onClearSenderNickname: (threadKeyOrAddress: String) -> Unit = {},
    onToggleMuteThread: (String) -> Unit = {},
    onMuteThreadUntil: (String, Long) -> Unit = { _, _ -> },
    onRequestExportCategory: suspend (SmsCategory) -> List<ExportableMessage> = { emptyList() },
    onWriteExportToUri: (Uri, ExportFormat, String, List<ExportableMessage>, (Result<Int>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Export unavailable")))
    },
    onShareExport: (ExportFormat, String, String, List<ExportableMessage>, (Result<Uri>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Share unavailable")))
    },
    onBatchArchiveThreads: ((List<String>, Boolean) -> Unit)? = null,
    onBatchDeleteThreads: ((List<String>) -> Unit)? = null,
    onBatchMarkThreadsRead: ((List<String>) -> Unit)? = null,
    onBatchAssignCategory: ((List<Pair<String, String>>, SmsCategory, Boolean) -> Unit)? = null,
    onMarkThreadUnread: ((String, (Boolean) -> Unit) -> Unit)? = null,
    onBatchMarkThreadsUnread: ((List<String>, (Int) -> Unit) -> Unit)? = null,
    onMarkAllUnreadInCurrentTab: ((SmsCategory, (Int) -> Unit) -> Unit)? = null,
    initialSelectedThreadKeys: Set<String> = emptySet(),
    snoozedThreadEntries: List<SnoozedThreadEntry> = emptyList(),
    onSnoozeThread: (threadKey: String, wakeUpMillis: Long) -> Unit = { _, _ -> },
    onUnsnoozeThread: (threadKey: String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val currentCatCounts = categoryCounts[selectedCategory]
    val unreadInTab = currentCatCounts?.unreadCount ?: 0
    val totalInTab = currentCatCounts?.totalCount ?: 0
    val latestSelectedCategory by rememberUpdatedState(selectedCategory)
    val latestShowUnreadOnly by rememberUpdatedState(showUnreadOnly)
    val latestOnToggleCategoryUnreadOnly by rememberUpdatedState(onToggleCategoryUnreadOnly)
    val displayedThreads = remember(threads, selectedCategory, showUnreadOnly, searchQuery) {
        if (searchQuery.isNotBlank()) {
            threads
        } else {
            threads.filter { thread ->
                thread.category == selectedCategory && (!showUnreadOnly || thread.unreadCount > 0)
            }
        }
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onTriggerDeviceSync()
    }

    val roleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        if (systemSmsHelper.isDefaultSmsApp()) {
            val perms = buildList {
                add(Manifest.permission.READ_CONTACTS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            permissionsLauncher.launch(perms)
        } else {
            onTriggerDeviceSync()
            onOpenOnboardingGuide()
        }
    }

    var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }
    var showNeedsReplyOnly by rememberSaveable { mutableStateOf(false) }
    var isInboxMultiSelectMode by rememberSaveable { mutableStateOf(initialSelectedThreadKeys.isNotEmpty()) }
    // Saved together with isInboxMultiSelectMode; otherwise rotation/tab switches restored the mode with
    // "0 selected" (search hidden, Back captured).
    var selectedThreadKeys by rememberSaveable(stateSaver = ThreadKeySetSaver) {
        mutableStateOf(initialSelectedThreadKeys)
    }
    var showBatchCategoryDialog by remember { mutableStateOf(false) }
    var batchCategoryAlwaysRule by remember { mutableStateOf(true) }
    var internalSearchFilter by remember { mutableStateOf(searchFilter) }
    var overflowExpanded by remember { mutableStateOf(false) }
    var moveSheetTarget by remember { mutableStateOf<ThreadSummary?>(null) }
    var pinContextThreadKey by remember { mutableStateOf<String?>(null) }
    var nicknameTargetThread by remember { mutableStateOf<ThreadSummary?>(null) }
    var snoozeTargetThread by remember { mutableStateOf<ThreadSummary?>(null) }
    var timedMuteTarget by remember { mutableStateOf<ThreadSummary?>(null) }
    var lockModePickerTarget by remember { mutableStateOf<ThreadSummary?>(null) }
    var showSnoozedThreadsDialog by remember { mutableStateOf(false) }
    var showGlobalDeleteDialog by remember { mutableStateOf(false) }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var confirmMarkAllUnreadCategory by remember { mutableStateOf<SmsCategory?>(null) }
    var categoryExportTarget by remember { mutableStateOf<Pair<SmsCategory, List<ExportableMessage>>?>(null) }
    var pendingExportFormat by remember { mutableStateOf<ExportFormat?>(null) }

    LaunchedEffect(searchFilter) {
        internalSearchFilter = searchFilter
    }

    LaunchedEffect(selectedCategory, needsReplyCandidates.isEmpty()) {
        if (selectedCategory != SmsCategory.PERSONAL || needsReplyCandidates.isEmpty()) {
            showNeedsReplyOnly = false
        }
    }

    fun updateFilter(next: PowerSearchFilter) {
        internalSearchFilter = next
        onSearchFilterChange(next)
    }

    val isPowerFilterActive = internalSearchFilter.hasActiveFilters()
    val powerFilteredThreads = remember(
        displayedThreads,
        powerSearchThreads,
        threads,
        searchQuery,
        internalSearchFilter,
        isPowerFilterActive
    ) {
        if (!isPowerFilterActive) {
            displayedThreads
        } else {
            powerSearchThreads ?: PowerSearchMatcher.filterSummaryListFallback(
                threads = threads,
                query = searchQuery,
                filter = internalSearchFilter
            )
        }
    }

    val exportCategoryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fmt = pendingExportFormat
        val target = categoryExportTarget
        pendingExportFormat = null
        categoryExportTarget = null
        if (uri != null && fmt != null && target != null) {
            val (cat, exportMessages) = target
            onWriteExportToUri(uri, fmt, "MySms ${cat.title} Messages", exportMessages) { res ->
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        if (res.isSuccess) "Exported ${res.getOrDefault(0)} ${cat.title} message(s)"
                        else res.exceptionOrNull()?.message ?: "Export failed"
                    )
                }
            }
        }
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery.isNotEmpty()) {
            isSearchExpanded = true
        }
    }

    LaunchedEffect(internalSearchFilter) {
        if (internalSearchFilter.hasActiveFilters()) {
            isSearchExpanded = true
        }
    }

    var lastCategoryForMultiSelect by remember { mutableStateOf(selectedCategory) }
    LaunchedEffect(selectedCategory) {
        if (selectedCategory != lastCategoryForMultiSelect) {
            lastCategoryForMultiSelect = selectedCategory
            if (isInboxMultiSelectMode) {
                isInboxMultiSelectMode = false
                selectedThreadKeys = emptySet()
            }
        }
    }

    LaunchedEffect(powerFilteredThreads) {
        if (selectedThreadKeys.isNotEmpty()) {
            val visibleKeys = powerFilteredThreads.mapTo(HashSet()) { it.threadKey }
            val pruned = selectedThreadKeys.intersect(visibleKeys)
            if (pruned.size != selectedThreadKeys.size) {
                selectedThreadKeys = pruned
                if (pruned.isEmpty()) {
                    isInboxMultiSelectMode = false
                }
            }
        }
    }

    // In Compose, the last-registered enabled BackHandler wins, so Multi-Select takes priority over Search.
    BackHandler(enabled = isSearchExpanded) {
        isSearchExpanded = false
        if (searchQuery.isNotEmpty()) {
            onSearchQueryChange("")
        }
        if (internalSearchFilter.hasActiveFilters()) {
            updateFilter(PowerSearchFilter())
        }
    }

    BackHandler(enabled = isInboxMultiSelectMode) {
        isInboxMultiSelectMode = false
        selectedThreadKeys = emptySet()
    }

    fun showReplacingSnackbar(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = SnackbarDuration.Short,
        onAction: (() -> Unit)? = null
    ) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val res = snackbarHostState.showSnackbar(
                message = message,
                actionLabel = actionLabel,
                duration = duration
            )
            if (res == SnackbarResult.ActionPerformed) {
                onAction?.invoke()
            }
        }
    }

    fun executeInboxSwipeAction(action: LeftSwipeAction, swiped: ThreadSummary) {
        val senderTitle = formatConversationSenderTitle(swiped)
        when (action) {
            LeftSwipeAction.ARCHIVE -> {
                onArchiveThread(swiped.threadKey, true)
                showReplacingSnackbar(
                    message = "Archived $senderTitle",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Short,
                    onAction = { onArchiveThread(swiped.threadKey, false) }
                )
            }
            LeftSwipeAction.DELETE -> {
                onDeleteThread(swiped.threadKey)
                showReplacingSnackbar(
                    message = "Moved to Trash",
                    duration = SnackbarDuration.Short
                )
            }
            LeftSwipeAction.ASSIGN_CATEGORY -> {
                moveSheetTarget = swiped
            }
            LeftSwipeAction.MARK_UNREAD -> {
                if (swiped.unreadCount > 0) {
                    onMarkThreadRead(swiped.threadKey)
                    showReplacingSnackbar(
                        message = "Marked $senderTitle as read",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Short,
                        onAction = { onMarkThreadUnread?.invoke(swiped.threadKey) {} }
                    )
                } else {
                    onMarkThreadUnread?.invoke(swiped.threadKey) { marked ->
                        if (marked) {
                            showReplacingSnackbar(
                                message = "Marked $senderTitle as unread",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Short,
                                onAction = { onMarkThreadRead(swiped.threadKey) }
                            )
                        } else {
                            showReplacingSnackbar("No incoming messages to mark unread")
                        }
                    }
                }
            }
            LeftSwipeAction.SNOOZE -> {
                snoozeTargetThread = swiped
            }
            LeftSwipeAction.CALL -> swipeToCall(context, swiped) { message -> showReplacingSnackbar(message) }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
                val visibleSelectableThreads = if (isPowerFilterActive) powerFilteredThreads else displayedThreads
                if (isInboxMultiSelectMode) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            navigationIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            actionIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        navigationIcon = {
                            IconButton(
                                onClick = {
                                    isInboxMultiSelectMode = false
                                    selectedThreadKeys = emptySet()
                                },
                                modifier = Modifier.testTag("inbox_multi_select_close")
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "Exit selection")
                            }
                        },
                        title = {
                            Text(
                                text = "${selectedThreadKeys.size} selected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("inbox_multi_select_count")
                            )
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    val allVisibleKeys = visibleSelectableThreads
                                        .filterNot { it.isLockedInInbox }
                                        .map { it.threadKey }
                                        .toSet()
                                    selectedThreadKeys = if (selectedThreadKeys.containsAll(allVisibleKeys) && allVisibleKeys.isNotEmpty()) {
                                        emptySet()
                                    } else {
                                        allVisibleKeys
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("inbox_multi_select_all")
                            ) {
                                Icon(Icons.Outlined.SelectAll, contentDescription = "Select all conversations", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedThreadKeys.isNotEmpty(),
                                onClick = {
                                    val keys = selectedThreadKeys.toList()
                                    if (onBatchMarkThreadsRead != null) {
                                        onBatchMarkThreadsRead(keys)
                                    } else {
                                        keys.forEach { onMarkThreadRead(it) }
                                    }
                                    isInboxMultiSelectMode = false
                                    selectedThreadKeys = emptySet()
                                    showReplacingSnackbar("Marked ${keys.size} conversation${if (keys.size == 1) "" else "s"} as read")
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("inbox_batch_mark_read")
                            ) {
                                Icon(Icons.Outlined.MarkEmailRead, contentDescription = "Mark selected read", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedThreadKeys.isNotEmpty(),
                                onClick = {
                                    val keys = selectedThreadKeys.toList()
                                    isInboxMultiSelectMode = false
                                    selectedThreadKeys = emptySet()
                                    if (onBatchMarkThreadsUnread != null) {
                                        onBatchMarkThreadsUnread(keys) { count ->
                                            showReplacingSnackbar(
                                                if (count > 0) "Marked $count conversation${if (count == 1) "" else "s"} as unread"
                                                else "No incoming messages to mark unread"
                                            )
                                        }
                                    } else if (onMarkThreadUnread != null) {
                                        keys.forEach { key -> onMarkThreadUnread(key) {} }
                                        showReplacingSnackbar("Marked ${keys.size} conversation${if (keys.size == 1) "" else "s"} as unread")
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("inbox_batch_mark_unread")
                            ) {
                                Icon(Icons.Outlined.MarkEmailUnread, contentDescription = "Mark selected unread", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedThreadKeys.isNotEmpty(),
                                onClick = {
                                    val keys = selectedThreadKeys.toList()
                                    if (onBatchArchiveThreads != null) {
                                        onBatchArchiveThreads(keys, true)
                                    } else {
                                        keys.forEach { onArchiveThread(it, true) }
                                    }
                                    isInboxMultiSelectMode = false
                                    selectedThreadKeys = emptySet()
                                    showReplacingSnackbar("Archived ${keys.size} conversation${if (keys.size == 1) "" else "s"}")
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("inbox_batch_archive")
                            ) {
                                Icon(Icons.Outlined.Archive, contentDescription = "Archive selected", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedThreadKeys.isNotEmpty(),
                                onClick = { showBatchCategoryDialog = true },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("inbox_batch_move_category")
                            ) {
                                Icon(Icons.Outlined.DriveFileMove, contentDescription = "Move selected to category", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedThreadKeys.isNotEmpty(),
                                onClick = {
                                    val keys = selectedThreadKeys.toList()
                                    if (onBatchDeleteThreads != null) {
                                        onBatchDeleteThreads(keys)
                                    } else {
                                        keys.forEach { onDeleteThread(it) }
                                    }
                                    isInboxMultiSelectMode = false
                                    selectedThreadKeys = emptySet()
                                    showReplacingSnackbar("Moved ${keys.size} conversation${if (keys.size == 1) "" else "s"} to Trash")
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("inbox_batch_delete")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete selected", modifier = Modifier.size(20.dp))
                            }
                        },
                        modifier = Modifier.testTag("inbox_multi_select_bar")
                    )
                } else {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    title = {
                        val appName = stringResource(R.string.app_name)
                        val normalizedVersion = formatInboxAppVersion(appVersion)
                        val versionColor = MaterialTheme.colorScheme.onSurfaceVariant
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                                    append(appName)
                                }
                                if (normalizedVersion.isNotEmpty()) {
                                    withStyle(
                                        SpanStyle(
                                            fontWeight = FontWeight.Normal,
                                            color = versionColor
                                        )
                                    ) {
                                        append(" ($normalizedVersion)")
                                    }
                                }
                            },
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("inbox_app_title")
                        )
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                isSearchExpanded = !isSearchExpanded
                                if (!isSearchExpanded) {
                                    if (searchQuery.isNotEmpty()) {
                                        onSearchQueryChange("")
                                    }
                                    if (internalSearchFilter.hasActiveFilters()) {
                                        updateFilter(PowerSearchFilter())
                                    }
                                }
                            },
                            modifier = Modifier.testTag("inbox_search_toggle")
                        ) {
                            Icon(
                                imageVector = if (isSearchExpanded) Icons.Outlined.Close else Icons.Outlined.Search,
                                contentDescription = if (isSearchExpanded) "Close search" else "Search messages"
                            )
                        }

                        Box {
                            IconButton(
                                onClick = { overflowExpanded = true },
                                modifier = Modifier.testTag("inbox_overflow_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = "More options"
                                )
                            }

                            DropdownMenu(
                                expanded = overflowExpanded,
                                onDismissRequest = { overflowExpanded = false },
                                modifier = Modifier.semantics { testTagsAsResourceId = true }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Select conversations") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.CheckBox, contentDescription = null)
                                    },
                                    enabled = displayedThreads.isNotEmpty() || powerFilteredThreads.isNotEmpty(),
                                    onClick = {
                                        overflowExpanded = false
                                        // "Select all" acts on displayedThreads, so leave the Needs Reply card view:
                                        // selection must only ever cover conversations the user can see.
                                        showNeedsReplyOnly = false
                                        isInboxMultiSelectMode = true
                                        selectedThreadKeys = emptySet()
                                    },
                                    modifier = Modifier.testTag("menu_inbox_multi_select")
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Starred Vault") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.StarOutline, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenStarredVault()
                                    },
                                    modifier = Modifier.testTag("menu_starred_vault")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (activeReminderCount > 0) {
                                                "${stringResource(R.string.reminders_title)} ($activeReminderCount)"
                                            } else {
                                                stringResource(R.string.reminders_title)
                                            }
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.NotificationsActive, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenReminders()
                                    },
                                    modifier = Modifier.testTag("menu_reminders")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (snoozedThreadEntries.isNotEmpty()) {
                                                "Snoozed (${snoozedThreadEntries.size})"
                                            } else {
                                                "Snoozed"
                                            }
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Snooze, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        showSnoozedThreadsDialog = true
                                    },
                                    modifier = Modifier.testTag("menu_snoozed_threads")
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.money_and_bills_title)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenMoneyAndBills()
                                    },
                                    modifier = Modifier.testTag("menu_money_and_bills")
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.trips_and_parcels_title)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.LocalShipping, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenTripsAndParcels()
                                    },
                                    modifier = Modifier.testTag("menu_trips_and_parcels")
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.automation_and_digest_title)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenAutomationAndDigest()
                                    },
                                    modifier = Modifier.testTag("menu_automation_rules")
                                )
                                DropdownMenuItem(
                                    text = { Text("Locked Vault") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Lock, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenLockedVault()
                                    },
                                    modifier = Modifier.testTag("menu_locked_vault")
                                )
                                DropdownMenuItem(
                                    text = { Text("Blocked & Spam (1909)") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Block, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenBlockedAndSpam()
                                    },
                                    modifier = Modifier.testTag("menu_blocked_spam")
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.nav_trash)) },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenTrash()
                                    },
                                    modifier = Modifier.testTag("menu_open_trash")
                                )
                                DropdownMenuItem(
                                    text = { Text("Sync Device SMS Inbox") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Sync, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onTriggerDeviceSync()
                                    },
                                    modifier = Modifier.testTag("menu_sync_sms")
                                )
                                DropdownMenuItem(
                                    text = { Text("Default SMS & Privacy Guide") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Info, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        onOpenOnboardingGuide()
                                    },
                                    modifier = Modifier.testTag("menu_open_onboarding")
                                )
                                DropdownMenuItem(
                                    text = { Text("Send Feedback & GitHub") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Feedback, contentDescription = null)
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        showFeedbackDialog = true
                                    },
                                    modifier = Modifier.testTag("menu_send_feedback")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.mark_all_read_in_tab, selectedCategory.title))
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.DoneAll, contentDescription = null)
                                    },
                                    enabled = unreadInTab > 0,
                                    onClick = {
                                        val targetCat = selectedCategory
                                        overflowExpanded = false
                                        onMarkAllReadInCurrentTab(targetCat) { markedCount ->
                                            showReplacingSnackbar(
                                                if (markedCount == 0) {
                                                    "No unread ${targetCat.title} messages"
                                                } else {
                                                    "Marked $markedCount ${targetCat.title} message(s) as read"
                                                }
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("menu_mark_all_read_in_tab")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.mark_all_unread_in_tab, selectedCategory.title))
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.MarkEmailUnread, contentDescription = null)
                                    },
                                    enabled = totalInTab > 0,
                                    onClick = {
                                        val targetCat = selectedCategory
                                        overflowExpanded = false
                                        confirmMarkAllUnreadCategory = targetCat
                                    },
                                    modifier = Modifier.testTag("menu_mark_all_unread_in_tab")
                                )
                                DropdownMenuItem(
                                    text = { Text("Export ${selectedCategory.title}") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Download, contentDescription = null)
                                    },
                                    onClick = {
                                        val targetCat = selectedCategory
                                        overflowExpanded = false
                                        scope.launch {
                                            val exportMsgs = onRequestExportCategory(targetCat)
                                            if (exportMsgs.isEmpty()) {
                                                showReplacingSnackbar("No ${targetCat.title} messages to export")
                                            } else {
                                                categoryExportTarget = targetCat to exportMsgs
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("menu_export_category")
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(stringResource(R.string.delete_all_in_tab, selectedCategory.title))
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.DeleteSweep, contentDescription = null)
                                    },
                                    onClick = {
                                        val targetCat = selectedCategory
                                        overflowExpanded = false
                                        scope.launch {
                                            val count = onRequestCountInCurrentTab(targetCat)
                                            if (count == 0) {
                                                showReplacingSnackbar("No ${targetCat.title} messages to delete")
                                            } else {
                                                onDeleteAllInCurrentTab(targetCat) { moved ->
                                                    showReplacingSnackbar(
                                                        if (moved > 0) "Moved to Trash"
                                                        else "No ${targetCat.title} messages to delete"
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("menu_delete_all_in_tab")
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.delete_all_in_app),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.DeleteForever,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        showGlobalDeleteDialog = true
                                    },
                                    modifier = Modifier.testTag("menu_delete_all_in_app")
                                )
                            }
                        }
                    }
                )
                }

                AnimatedVisibility(visible = isSearchExpanded && !isInboxMultiSelectMode) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // The field keeps its own text: round-tripping every keystroke through the ViewModel's
                        // StateFlow lags a frame, which drops characters and jumps the cursor when typing fast.
                        var searchFieldText by rememberSaveable { mutableStateOf(searchQuery) }
                        LaunchedEffect(searchQuery) {
                            if (searchQuery.isEmpty() && searchFieldText.isNotEmpty()) searchFieldText = ""
                        }
                        OutlinedTextField(
                            value = searchFieldText,
                            onValueChange = { text ->
                                searchFieldText = text
                                onSearchQueryChange(text)
                            },
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.search_messages_hint)) },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                            trailingIcon = {
                                if (searchFieldText.isNotEmpty()) {
                                    IconButton(onClick = {
                                        searchFieldText = ""
                                        onSearchQueryChange("")
                                    }) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Clear search")
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .testTag("inbox_search_input")
                        )

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("search_filter_pills_row")
                        ) {
                            item(key = "unread") {
                                FilterChip(
                                    selected = internalSearchFilter.unreadOnly,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(unreadOnly = !internalSearchFilter.unreadOnly))
                                    },
                                    label = { Text("Unread", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_unread")
                                )
                            }
                            item(key = "otp") {
                                FilterChip(
                                    selected = internalSearchFilter.hasOtp,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(hasOtp = !internalSearchFilter.hasOtp))
                                    },
                                    label = { Text("Has OTP", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_otp")
                                )
                            }
                            item(key = "amount") {
                                FilterChip(
                                    selected = internalSearchFilter.hasAmount,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(hasAmount = !internalSearchFilter.hasAmount))
                                    },
                                    label = { Text("₹ Amounts", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_amount")
                                )
                            }
                            item(key = "link") {
                                FilterChip(
                                    selected = internalSearchFilter.hasLink,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(hasLink = !internalSearchFilter.hasLink))
                                    },
                                    label = { Text("Has Link", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_link")
                                )
                            }
                            item(key = "attachments") {
                                FilterChip(
                                    selected = internalSearchFilter.hasAttachments,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(hasAttachments = !internalSearchFilter.hasAttachments))
                                    },
                                    label = { Text("Attachments", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_attachments")
                                )
                            }
                            item(key = "starred") {
                                FilterChip(
                                    selected = internalSearchFilter.starredOnly,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(starredOnly = !internalSearchFilter.starredOnly))
                                    },
                                    label = { Text("Starred", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_starred")
                                )
                            }
                            item(key = "date_all") {
                                FilterChip(
                                    selected = internalSearchFilter.dateRange == SearchDateRange.ALL,
                                    onClick = {
                                        updateFilter(internalSearchFilter.copy(dateRange = SearchDateRange.ALL))
                                    },
                                    label = { Text("All Time", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_date_ALL")
                                )
                            }
                            item(key = "date_today") {
                                FilterChip(
                                    selected = internalSearchFilter.dateRange == SearchDateRange.TODAY,
                                    onClick = {
                                        val next = if (internalSearchFilter.dateRange == SearchDateRange.TODAY) SearchDateRange.ALL else SearchDateRange.TODAY
                                        updateFilter(internalSearchFilter.copy(dateRange = next))
                                    },
                                    label = { Text("Today", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_date_TODAY")
                                )
                            }
                            item(key = "date_7d") {
                                FilterChip(
                                    selected = internalSearchFilter.dateRange == SearchDateRange.LAST_7_DAYS,
                                    onClick = {
                                        val next = if (internalSearchFilter.dateRange == SearchDateRange.LAST_7_DAYS) SearchDateRange.ALL else SearchDateRange.LAST_7_DAYS
                                        updateFilter(internalSearchFilter.copy(dateRange = next))
                                    },
                                    label = { Text("Last 7 Days", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_date_7D")
                                )
                            }
                            item(key = "date_month") {
                                FilterChip(
                                    selected = internalSearchFilter.dateRange == SearchDateRange.THIS_MONTH,
                                    onClick = {
                                        val next = if (internalSearchFilter.dateRange == SearchDateRange.THIS_MONTH) SearchDateRange.ALL else SearchDateRange.THIS_MONTH
                                        updateFilter(internalSearchFilter.copy(dateRange = next))
                                    },
                                    label = { Text("This Month", maxLines = 1, softWrap = false) },
                                    modifier = Modifier.testTag("search_filter_date_MONTH")
                                )
                            }
                        }
                    }
                }

                if (syncProgress.isSyncing) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f))
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.sync_progress_label, syncProgress.importedCount),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                // Exhaustive 8-Category Pill-Style PrimaryScrollableTabRow with unread badges
                if (searchQuery.isBlank() && !isPowerFilterActive) {
                    val tabs = SmsCategory.orderedTabs
                    val selectedIndex = tabs.indexOf(selectedCategory).coerceAtLeast(0)
                    val isDarkTheme = LocalIsDarkTheme.current
                    PrimaryScrollableTabRow(
                        selectedTabIndex = selectedIndex,
                        edgePadding = 12.dp,
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = CategoryTabTextBlack,
                        indicator = {},
                        divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)) },
                        modifier = Modifier.testTag("category_scrollable_tab_row")
                    ) {
                        tabs.forEach { category ->
                            val unread = categoryCounts[category]?.unreadCount ?: 0
                            val isSelected = category == selectedCategory
                            val pillShape = RoundedCornerShape(999.dp)
                            val pillBg = if (isSelected) {
                                CategoryTabSelectedPaleBlueBg
                            } else if (isDarkTheme) {
                                CategoryTabUnselectedDarkBg
                            } else {
                                CategoryTabUnselectedLightBg
                            }
                            val pillBorder = if (isSelected) {
                                BorderStroke(1.5.dp, CategoryTabSelectedPaleBlueBorder)
                            } else {
                                BorderStroke(1.dp, CategoryTabUnselectedBorder)
                            }
                            Tab(
                                selected = isSelected,
                                onClick = { onSelectCategory(category) },
                                modifier = Modifier
                                    .padding(horizontal = 3.dp, vertical = 6.dp)
                                    .testTag("tab_${category.name.lowercase(Locale.ROOT)}"),
                                content = {
                                    Surface(
                                        color = pillBg,
                                        contentColor = CategoryTabTextBlack,
                                        shape = pillShape,
                                        border = pillBorder
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                        ) {
                                            Text(
                                                text = category.title,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = CategoryTabTextBlack,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            if (unread > 0) {
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Box(
                                                    contentAlignment = Alignment.Center,
                                                    modifier = Modifier
                                                        .defaultMinSize(minWidth = 20.dp)
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(
                                                            if (isSelected) CategoryTabSelectedBadgeBg
                                                            else CategoryTabUnselectedBadgeBg
                                                        )
                                                        .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                ) {
                                                    Text(
                                                        text = unread.coerceAtMost(99).toString(),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = CategoryTabTextBlack,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            )
                        }
                    }
                } else {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                }
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onOpenCompose,
                shape = RoundedCornerShape(18.dp),
                containerColor = ComposeFabLightBlueBg,
                contentColor = ComposeFabDarkBlueFg,
                modifier = Modifier.testTag("compose_sms_fab")
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = stringResource(R.string.compose_new_sms)
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            if (snoozedThreadEntries.isNotEmpty() && searchQuery.isBlank() && !isPowerFilterActive) {
                Surface(
                    onClick = { showSnoozedThreadsDialog = true },
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("inbox_snoozed_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Snooze,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Snoozed (${snoozedThreadEntries.size})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "View / Unsnooze",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Icon(
                            imageVector = Icons.Outlined.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            if (isManualQuietModeActive) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                        .testTag("inbox_quiet_mode_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.NotificationsOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Quiet Mode ON • Non-VIP alerts paused",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = onDisableManualQuietMode,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.testTag("inbox_quiet_mode_turn_off_button")
                        ) {
                            Text("Resume", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            val bannerContext = LocalContext.current
            var notificationsBlocked by remember {
                mutableStateOf(SmsNotificationHelper.areMessageNotificationsBlocked(bannerContext))
            }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                notificationsBlocked = SmsNotificationHelper.areMessageNotificationsBlocked(bannerContext)
            }
            if (isDefaultSmsApp && notificationsBlocked && searchQuery.isBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("inbox_notifications_blocked_banner")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        Text(
                            text = "Notifications are off for MySms, so new messages and OTPs won't alert you.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { SmsNotificationHelper.openNotificationSettings(bannerContext) },
                            modifier = Modifier.testTag("inbox_notifications_turn_on_button")
                        ) {
                            Text("Turn on")
                        }
                    }
                }
            }

            if (!isDefaultSmsApp && showSetupBanner && searchQuery.isBlank() && !isPowerFilterActive) {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("inline_default_sms_banner")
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Sms,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Enable Default SMS & Offline Sync",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = onDismissSetupBanner,
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = "Dismiss setup card",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Text(
                            text = "Set MySms as Default SMS handler to import, categorize, and encrypt your messages 100% offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    val roleIntent = systemSmsHelper.createDefaultSmsRequestIntent()
                                    // A missing SMS role / default-apps screen (Wi-Fi tablets, trimmed ROMs) falls back to
                                    // the permission request instead of crashing.
                                    val launched = roleIntent != null &&
                                        runCatching { roleLauncher.launch(roleIntent) }.isSuccess
                                    if (!launched) {
                                        val perms = buildList {
                                            add(Manifest.permission.READ_SMS)
                                            add(Manifest.permission.SEND_SMS)
                                            add(Manifest.permission.RECEIVE_SMS)
                                            add(Manifest.permission.RECEIVE_MMS)
                                            add(Manifest.permission.READ_CONTACTS)
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                                add(Manifest.permission.POST_NOTIFICATIONS)
                                            }
                                        }.toTypedArray()
                                        permissionsLauncher.launch(perms)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("banner_set_default_sms_button")
                            ) {
                                Text(
                                    text = "Set Default SMS",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            OutlinedButton(
                                onClick = onOpenOnboardingGuide,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("banner_privacy_guide_button")
                            ) {
                                Text(
                                    text = "Privacy Guide",
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (searchQuery.isBlank() && !isPowerFilterActive && selectedCategory == SmsCategory.PERSONAL && needsReplyCandidates.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .testTag("personal_needs_reply_strip")
                ) {
                    FilterChip(
                        selected = showNeedsReplyOnly,
                        onClick = { showNeedsReplyOnly = !showNeedsReplyOnly },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.Reply,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = {
                            Text(
                                text = "Needs Reply (${needsReplyCandidates.size})",
                                maxLines = 1,
                                softWrap = false
                            )
                        },
                        modifier = Modifier.testTag("personal_needs_reply_filter_chip")
                    )
                    if (showNeedsReplyOnly) {
                        Text(
                            text = "Unanswered personal follow-ups",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (searchQuery.isBlank() && !isPowerFilterActive && selectedCategory == SmsCategory.TRANSACTIONAL && txnMoneyStrip != null) {
                Surface(
                    onClick = onOpenMoneyAndBills,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("txn_money_summary_strip")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Icon(
                            imageVector = if (isMoneyBillsLocked) {
                                Icons.Outlined.Lock
                            } else {
                                Icons.Outlined.AccountBalanceWallet
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            if (isMoneyBillsLocked) {
                                Text(
                                    text = "Money & Bills • Protected",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Tap to unlock with biometrics",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                val spendFormatted = MoneyAndBillAnalyticsEngine.formatMoney(
                                    txnMoneyStrip.thisMonthDebit,
                                    txnMoneyStrip.primaryCurrencyCode,
                                    txnMoneyStrip.primaryCurrencySymbol
                                )
                                Text(
                                    text = "Money & Bills • This month: $spendFormatted",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val subParts = buildList {
                                    if (txnMoneyStrip.overdueBillCount > 0) {
                                        add("${txnMoneyStrip.overdueBillCount} overdue")
                                    }
                                    if (txnMoneyStrip.unpaidBillCount > 0) {
                                        add("${txnMoneyStrip.unpaidBillCount} unpaid bill${if (txnMoneyStrip.unpaidBillCount == 1) "" else "s"}")
                                    }
                                    if (txnMoneyStrip.thisMonthDebitCount > 0) {
                                        add("${txnMoneyStrip.thisMonthDebitCount} debit${if (txnMoneyStrip.thisMonthDebitCount == 1) "" else "s"}")
                                    }
                                    if (txnMoneyStrip.foreignCurrencyCount > 0) {
                                        add("+${txnMoneyStrip.foreignCurrencyCount} foreign currency")
                                    }
                                }
                                if (subParts.isNotEmpty()) {
                                    Text(
                                        text = subParts.joinToString(" • "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        Icon(
                            imageVector = Icons.Outlined.ChevronRight,
                            contentDescription = "Open Money & Bills",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (searchQuery.isBlank() && !isPowerFilterActive && selectedCategory == SmsCategory.SERVICE && svcHubStrip != null) {
                Surface(
                    onClick = onOpenTripsAndParcels,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("svc_trips_parcels_strip")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocalShipping,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Trips & Parcels • ${svcHubStrip.activeParcelCount} active parcel${if (svcHubStrip.activeParcelCount == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val svcSubParts = buildList {
                                if (svcHubStrip.outForDeliveryCount > 0) {
                                    add("${svcHubStrip.outForDeliveryCount} out for delivery")
                                }
                                if (svcHubStrip.upcomingTripCount > 0) {
                                    add("${svcHubStrip.upcomingTripCount} upcoming trip${if (svcHubStrip.upcomingTripCount == 1) "" else "s"}")
                                }
                            }
                            if (svcSubParts.isNotEmpty()) {
                                Text(
                                    text = svcSubParts.joinToString(" • "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Outlined.ChevronRight,
                            contentDescription = "Open Trips & Parcels",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (searchQuery.isBlank() && !isPowerFilterActive) {
                val filterCardShape = RoundedCornerShape(14.dp)
                // Quiet filter strip: blends into the canvas while OFF, becomes a tinted card when ON.
                Surface(
                    color = if (showUnreadOnly) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
                    } else {
                        Color.Transparent
                    },
                    shape = filterCardShape,
                    border = if (showUnreadOnly) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp)
                        .clip(filterCardShape)
                        .testTag("category_unread_filter_bar")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Switch) {
                                latestOnToggleCategoryUnreadOnly(latestSelectedCategory, !latestShowUnreadOnly)
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MarkEmailUnread,
                                contentDescription = null,
                                tint = if (showUnreadOnly) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = stringResource(R.string.show_unread_toggle_label),
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = if (showUnreadOnly) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        },
                                        modifier = Modifier.testTag("category_unread_state_badge")
                                    ) {
                                        Text(
                                            text = if (showUnreadOnly) "ON" else "OFF",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = if (showUnreadOnly) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = if (showUnreadOnly) "Unread only ($unreadInTab)" else "All ($totalInTab)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (showUnreadOnly) FontWeight.Medium else FontWeight.Normal,
                                    color = if (showUnreadOnly) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("category_unread_filter_summary")
                                )
                            }
                        }
                        Switch(
                            checked = showUnreadOnly,
                            onCheckedChange = { enabled -> onToggleCategoryUnreadOnly(selectedCategory, enabled) },
                            thumbContent = {
                                Icon(
                                    imageVector = if (showUnreadOnly) Icons.Filled.Check else Icons.Filled.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize)
                                )
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                checkedIconColor = MaterialTheme.colorScheme.primary,
                                uncheckedThumbColor = MaterialTheme.colorScheme.surface,
                                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
                                uncheckedIconColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier
                                .testTag("category_unread_only_switch")
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(
                                            requireUnconsumed = false,
                                            pass = PointerEventPass.Initial
                                        )
                                        var totalDx = 0f
                                        var totalDy = 0f
                                        var isHorizontalDrag = false
                                        while (true) {
                                            val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) {
                                                if (isHorizontalDrag) {
                                                    change.consume()
                                                    val targetChecked = totalDx > 0f
                                                    if (targetChecked != latestShowUnreadOnly) {
                                                        latestOnToggleCategoryUnreadOnly(
                                                            latestSelectedCategory,
                                                            targetChecked
                                                        )
                                                    }
                                                }
                                                break
                                            }
                                            val delta = change.position - change.previousPosition
                                            totalDx += delta.x
                                            totalDy += delta.y
                                            if (!isHorizontalDrag &&
                                                abs(totalDx) > viewConfiguration.touchSlop &&
                                                abs(totalDx) > abs(totalDy)
                                            ) {
                                                isHorizontalDrag = true
                                            }
                                            if (isHorizontalDrag) {
                                                change.consume()
                                            }
                                        }
                                    }
                                }
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
            if (isPowerFilterActive) {
                if (powerFilteredThreads.isEmpty()) {
                    MessagesEmptyStateContent(
                        selectedCategory = selectedCategory,
                        isSearching = true,
                        showUnreadOnly = showUnreadOnly,
                        totalInTab = totalInTab,
                        showEmulatorDemoBanner = false,
                        onShowAllInCategory = { latestOnToggleCategoryUnreadOnly(latestSelectedCategory, false) },
                        onSeedDemoInbox = onSeedDemoInbox,
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 88.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("messages_lazy_column")
                    ) {
                        items(
                            items = powerFilteredThreads,
                            key = { "${it.category.name}_${it.threadKey}" }
                        ) { thread ->
                            MessagesThreadItemRow(
                                thread = thread,
                                // Rows glide to their new slot when a thread jumps to the top or leaves the list.
                                modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                                leftSwipeAction = leftSwipeAction,
                                rightSwipeAction = rightSwipeAction,
                                showCategoryPill = true,
                                isSelected = isInboxMultiSelectMode && (thread.threadKey in selectedThreadKeys),
                                isMultiSelectMode = isInboxMultiSelectMode,
                                isContextMenuExpanded = pinContextThreadKey == thread.threadKey,
                                markOtpReadOnCopy = markOtpReadOnCopy,
                                autoClearOtpClipboard = autoClearOtpClipboard,
                                onOpenThread = onOpenThread,
                                onToggleSelect = { key ->
                                    isInboxMultiSelectMode = true
                                    selectedThreadKeys = if (key in selectedThreadKeys) {
                                        selectedThreadKeys - key
                                    } else {
                                        selectedThreadKeys + key
                                    }
                                },
                                onOpenContextMenu = { pinContextThreadKey = thread.threadKey },
                                onDismissContextMenu = { pinContextThreadKey = null },
                                onMarkThreadRead = onMarkThreadRead,
                                onMarkThreadUnread = onMarkThreadUnread,
                                onTogglePinThread = onTogglePinThread,
                                onEditNickname = { nicknameTargetThread = it },
                                onToggleMuteThread = onToggleMuteThread,
                                onRequestTimedMute = { timedMuteTarget = it },
                                onSnoozeConversation = { snoozeTargetThread = it },
                                onRequestLockConversation = { lockModePickerTarget = it },
                                onRequestRemoveLock = { target ->
                                    onRemoveConversationLock(target.threadKey, formatConversationSenderTitle(target))
                                },
                                onRequestSwitchLockMode = { target, mode ->
                                    onSwitchConversationLockMode(target.threadKey, formatConversationSenderTitle(target), mode)
                                },
                                onDeleteConversation = { target ->
                                    onDeleteThread(target.threadKey)
                                    showReplacingSnackbar(
                                        message = "Moved to Trash",
                                        duration = SnackbarDuration.Short
                                    )
                                },
                                onSwipeLeftAction = { swiped -> executeInboxSwipeAction(leftSwipeAction, swiped) },
                                onSwipeRightAction = { swiped -> executeInboxSwipeAction(rightSwipeAction, swiped) },
                                onFeedback = { msg -> showReplacingSnackbar(message = msg, duration = SnackbarDuration.Short) }
                            )
                        }
                    }
                }
            } else if (showNeedsReplyOnly && !isInboxMultiSelectMode && selectedCategory == SmsCategory.PERSONAL && searchQuery.isBlank() && !isPowerFilterActive && needsReplyCandidates.isNotEmpty()) {
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("personal_needs_reply_list")
                ) {
                    items(
                        items = needsReplyCandidates,
                        key = { "needs_reply_${it.messageId}" }
                    ) { candidate ->
                        Card(
                            onClick = { onOpenThread(candidate.threadKey) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("needs_reply_card_${candidate.messageId}")
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(14.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = candidate.senderDisplay,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        shape = RoundedCornerShape(999.dp)
                                    ) {
                                        Text(
                                            text = candidate.reasonLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = candidate.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    horizontalArrangement = Arrangement.End,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TextButton(
                                        onClick = { onDismissNeedsReply(candidate.messageId) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.testTag("needs_reply_dismiss_${candidate.messageId}")
                                    ) {
                                        Text("Dismiss")
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    TextButton(
                                        onClick = { onOpenThread(candidate.threadKey) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                        modifier = Modifier.testTag("needs_reply_reply_${candidate.messageId}")
                                    ) {
                                        Text("Reply")
                                    }
                                }
                            }
                        }
                    }
                }
            } else if (displayedThreads.isEmpty()) {
                MessagesEmptyStateContent(
                    selectedCategory = selectedCategory,
                    isSearching = searchQuery.isNotBlank(),
                    showUnreadOnly = showUnreadOnly,
                    totalInTab = totalInTab,
                    showEmulatorDemoBanner = showEmulatorDemoBanner && searchQuery.isBlank(),
                    onShowAllInCategory = { latestOnToggleCategoryUnreadOnly(latestSelectedCategory, false) },
                    onSeedDemoInbox = onSeedDemoInbox,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 88.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("messages_lazy_column")
                ) {
                    items(
                        items = displayedThreads,
                        key = { "${it.category.name}_${it.threadKey}" }
                    ) { thread ->
                        MessagesThreadItemRow(
                            thread = thread,
                            // Rows glide to their new slot when a thread jumps to the top or leaves the list.
                            modifier = Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null),
                            leftSwipeAction = leftSwipeAction,
                            rightSwipeAction = rightSwipeAction,
                            showCategoryPill = searchQuery.isNotBlank(),
                            isSelected = isInboxMultiSelectMode && (thread.threadKey in selectedThreadKeys),
                            isMultiSelectMode = isInboxMultiSelectMode,
                            isContextMenuExpanded = pinContextThreadKey == thread.threadKey,
                            markOtpReadOnCopy = markOtpReadOnCopy,
                            autoClearOtpClipboard = autoClearOtpClipboard,
                            onOpenThread = onOpenThread,
                            onToggleSelect = { key ->
                                isInboxMultiSelectMode = true
                                selectedThreadKeys = if (key in selectedThreadKeys) {
                                    selectedThreadKeys - key
                                } else {
                                    selectedThreadKeys + key
                                }
                            },
                            onOpenContextMenu = { pinContextThreadKey = thread.threadKey },
                            onDismissContextMenu = { pinContextThreadKey = null },
                            onMarkThreadRead = onMarkThreadRead,
                            onMarkThreadUnread = onMarkThreadUnread,
                            onTogglePinThread = onTogglePinThread,
                            onEditNickname = { nicknameTargetThread = it },
                            onToggleMuteThread = onToggleMuteThread,
                            onRequestTimedMute = { timedMuteTarget = it },
                            onSnoozeConversation = { snoozeTargetThread = it },
                            onRequestLockConversation = { lockModePickerTarget = it },
                            onRequestRemoveLock = { target ->
                                onRemoveConversationLock(target.threadKey, formatConversationSenderTitle(target))
                            },
                            onRequestSwitchLockMode = { target, mode ->
                                onSwitchConversationLockMode(target.threadKey, formatConversationSenderTitle(target), mode)
                            },
                            onDeleteConversation = { target ->
                                onDeleteThread(target.threadKey)
                                showReplacingSnackbar(
                                    message = "Moved to Trash",
                                    duration = SnackbarDuration.Short
                                )
                            },
                            onSwipeLeftAction = { swiped -> executeInboxSwipeAction(leftSwipeAction, swiped) },
                            onSwipeRightAction = { swiped -> executeInboxSwipeAction(rightSwipeAction, swiped) },
                            onFeedback = { msg -> showReplacingSnackbar(message = msg, duration = SnackbarDuration.Short) }
                        )
                    }

                    if (searchQuery.isBlank() && showUnreadOnly && totalInTab > displayedThreads.sumOf { it.messageCount }) {
                        item(key = "show_read_threads_footer") {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { latestOnToggleCategoryUnreadOnly(latestSelectedCategory, false) },
                                    modifier = Modifier.testTag("show_read_threads_footer_button")
                                ) {
                                    Text(
                                        text = stringResource(
                                            R.string.show_all_in_category_button,
                                            selectedCategory.title
                                        ),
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
        }
    }

    // Swipe Right: Move Sender Category Bottom Sheet
    moveSheetTarget?.let { targetThread ->
        val senderTitle = formatConversationSenderTitle(targetThread)
        MoveSenderCategoryBottomSheet(
            senderTitle = senderTitle,
            currentCategory = targetThread.category,
            onDismiss = { moveSheetTarget = null },
            onConfirm = { chosenCat, saveRule ->
                moveSheetTarget = null
                onAssignSenderCategory(targetThread.threadKey, senderTitle, chosenCat, saveRule)
                showReplacingSnackbar(
                    message = if (saveRule) {
                        "Always routing $senderTitle to ${chosenCat.title}"
                    } else {
                        "Moved $senderTitle to ${chosenCat.title}"
                    },
                    duration = SnackbarDuration.Short
                )
            }
        )
    }

    // App-Wide "Delete All Messages in App" two-step dialog
    if (showGlobalDeleteDialog) {
        GlobalDeleteAllMessagesDialog(
            totalCount = totalMessageCount,
            onDismiss = { showGlobalDeleteDialog = false },
            onConfirmDeleteAll = {
                showGlobalDeleteDialog = false
                onDeleteAllInApp()
                showReplacingSnackbar("All SMS messages permanently deleted")
            }
        )
    }

    nicknameTargetThread?.let { target ->
        val senderDisplay = formatConversationSenderTitle(target)
        SenderNicknameDialog(
            senderDisplay = senderDisplay,
            initialNickname = target.customNickname.orEmpty(),
            onDismiss = { nicknameTargetThread = null },
            onSave = { newNick ->
                nicknameTargetThread = null
                onSetSenderNickname(target.threadKey, newNick)
                showReplacingSnackbar("Saved nickname \"$newNick\"")
            },
            onClear = {
                nicknameTargetThread = null
                onClearSenderNickname(target.threadKey)
                showReplacingSnackbar("Cleared nickname")
            }
        )
    }

    categoryExportTarget?.let { (cat, exportMessages) ->
        if (pendingExportFormat == null) {
            ExportOptionsDialog(
                title = "${cat.title} Messages",
                includeTxt = false,
                onDismiss = { categoryExportTarget = null },
                onSaveFormat = { fmt ->
                    pendingExportFormat = fmt
                    exportCategoryLauncher.launch(
                        MessageExportEngine.buildSuggestedFileName(
                            "mysms_${cat.name.lowercase(Locale.ROOT)}",
                            fmt
                        )
                    )
                },
                onShareFormat = { fmt ->
                    categoryExportTarget = null
                    onShareExport(
                        fmt,
                        "mysms_${cat.name.lowercase(Locale.ROOT)}",
                        "MySms ${cat.title} Messages",
                        exportMessages
                    ) { res ->
                        res.onSuccess { uri ->
                            if (!MessageExportEngine.launchShareExportIntent(
                                    context,
                                    uri,
                                    fmt,
                                    "MySms ${cat.title} Messages"
                                )
                            ) {
                                showReplacingSnackbar("No app available to share export")
                            }
                        }.onFailure { err ->
                            showReplacingSnackbar(err.message ?: "Share export failed")
                        }
                    }
                },
                onOpenInSheets = {
                    categoryExportTarget = null
                    MessageExportEngine.launchOpenInGoogleSheets(
                        context = context,
                        fileNamePrefix = "mysms_${cat.name.lowercase(Locale.ROOT)}_ledger",
                        title = "MySms ${cat.title} Ledger",
                        messages = exportMessages
                    ).onFailure { err ->
                        showReplacingSnackbar(err.message ?: "Unable to open as a spreadsheet")
                    }
                },
                onCopyTsv = {
                    categoryExportTarget = null
                    val copied = MessageExportEngine.copyLedgerTsvToClipboard(
                        context = context,
                        messages = exportMessages,
                        includeHeader = true
                    )
                    showReplacingSnackbar(
                        when {
                            copied > 0 -> "Copied $copied ledger row(s) as TSV"
                            copied < 0 -> "Too many rows for the clipboard. Use Open in Sheets or CSV export."
                            else -> "No transactional rows found to copy"
                        }
                    )
                },
                onOpenInDocs = {
                    categoryExportTarget = null
                    MessageExportEngine.launchOpenInGoogleDocs(
                        context = context,
                        fileNamePrefix = "mysms_${cat.name.lowercase(Locale.ROOT)}",
                        title = "MySms ${cat.title} Messages",
                        messages = exportMessages
                    ).onFailure { err ->
                        showReplacingSnackbar(err.message ?: "Unable to open as a document")
                    }
                },
                onExportIcsCalendar = {
                    val eventCount = MessageExportEngine.countCalendarEvents(exportMessages)
                    if (eventCount == 0) {
                        categoryExportTarget = null
                        showReplacingSnackbar("No calendar events detected in ${cat.title}")
                    } else {
                        val res = MessageExportEngine.launchOpenInGoogleCalendar(
                            context = context,
                            fileNamePrefix = "mysms_${cat.name.lowercase(Locale.ROOT)}_events",
                            title = "MySms ${cat.title} Events",
                            messages = exportMessages
                        )
                        if (res.isSuccess) {
                            categoryExportTarget = null
                        } else {
                            pendingExportFormat = ExportFormat.ICS
                            exportCategoryLauncher.launch(
                                MessageExportEngine.buildSuggestedFileName(
                                    "mysms_${cat.name.lowercase(Locale.ROOT)}_events",
                                    ExportFormat.ICS
                                )
                            )
                        }
                    }
                }
            )
        }
    }

    if (showBatchCategoryDialog && selectedThreadKeys.isNotEmpty()) {
        val lookupPool = remember(threads, powerFilteredThreads) {
            (threads + powerFilteredThreads).associateBy { it.threadKey }
        }
        AlertDialog(
            onDismissRequest = { showBatchCategoryDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = { Text("Move ${selectedThreadKeys.size} conversation${if (selectedThreadKeys.size == 1) "" else "s"}") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { batchCategoryAlwaysRule = !batchCategoryAlwaysRule }
                    ) {
                        Checkbox(
                            checked = batchCategoryAlwaysRule,
                            onCheckedChange = { batchCategoryAlwaysRule = it }
                        )
                        Text(
                            text = "Always move future SMS from these senders",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    HorizontalDivider()
                    SmsCategory.entries.forEach { cat ->
                        Surface(
                            onClick = {
                                val targets = selectedThreadKeys.map { key ->
                                    val title = lookupPool[key]?.let { formatConversationSenderTitle(it) } ?: key
                                    key to title
                                }
                                if (onBatchAssignCategory != null) {
                                    onBatchAssignCategory(targets, cat, batchCategoryAlwaysRule)
                                } else {
                                    targets.forEach { (key, title) ->
                                        onAssignSenderCategory(key, title, cat, batchCategoryAlwaysRule)
                                    }
                                }
                                showBatchCategoryDialog = false
                                isInboxMultiSelectMode = false
                                selectedThreadKeys = emptySet()
                                showReplacingSnackbar("Moved ${targets.size} conversation${if (targets.size == 1) "" else "s"} to ${cat.title}")
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("batch_category_option_${cat.name}")
                        ) {
                            Text(
                                text = cat.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showBatchCategoryDialog = false },
                    modifier = Modifier.testTag("batch_category_cancel_button")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .padding(horizontal = 20.dp)
                .testTag("inbox_batch_category_dialog")
        )
    }

    confirmMarkAllUnreadCategory?.let { targetCat ->
        AlertDialog(
            onDismissRequest = { confirmMarkAllUnreadCategory = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            title = {
                Text(
                    text = stringResource(R.string.mark_all_unread_in_tab, targetCat.title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Mark the latest incoming message of every active conversation in ${targetCat.title} as unread? Other categories and Archive will not be affected.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmMarkAllUnreadCategory = null
                        onMarkAllUnreadInCurrentTab?.invoke(targetCat) { markedCount ->
                            showReplacingSnackbar(
                                if (markedCount == 0) {
                                    "No incoming ${targetCat.title} conversations to mark unread"
                                } else {
                                    "Marked $markedCount ${targetCat.title} conversation${if (markedCount == 1) "" else "s"} as unread"
                                }
                            )
                        }
                    },
                    modifier = Modifier.testTag("confirm_mark_all_unread_button")
                ) {
                    Text("Mark Unread")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmMarkAllUnreadCategory = null },
                    modifier = Modifier.testTag("cancel_mark_all_unread_button")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .padding(horizontal = 20.dp)
                .testTag("confirm_mark_all_unread_dialog")
        )
    }

    lockModePickerTarget?.let { target ->
        val senderTitle = formatConversationSenderTitle(target)
        LockConversationModeDialog(
            conversationTitle = senderTitle,
            threadKey = target.threadKey,
            onSelectMode = { mode ->
                lockModePickerTarget = null
                onLockConversation(target.threadKey, mode)
                showReplacingSnackbar(
                    message = if (mode == ChatLockMode.IN_INBOX) {
                        "Locked \"$senderTitle\" in Inbox"
                    } else {
                        "Hid \"$senderTitle\" in Locked Vault"
                    },
                    duration = SnackbarDuration.Short
                )
            },
            onDismiss = { lockModePickerTarget = null }
        )
    }

    timedMuteTarget?.let { target ->
        MuteForAWhileDialog(
            onDismiss = { timedMuteTarget = null },
            onPick = { until ->
                timedMuteTarget = null
                onMuteThreadUntil(target.threadKey, until)
                showReplacingSnackbar("Muted ${formatConversationSenderTitle(target)} for a while")
            }
        )
    }

    snoozeTargetThread?.let { target ->
        val senderTitle = formatConversationSenderTitle(target)
        ThreadSnoozeDialog(
            senderTitle = senderTitle,
            onDismiss = { snoozeTargetThread = null },
            onConfirmWakeUp = { wakeUpMillis ->
                snoozeTargetThread = null
                onSnoozeThread(target.threadKey, wakeUpMillis)
                showReplacingSnackbar(
                    message = "Snoozed $senderTitle until ${ThreadSnoozeScheduler.formatWakeUpLabel(wakeUpMillis)}",
                    actionLabel = "Unsnooze",
                    duration = SnackbarDuration.Short,
                    onAction = { onUnsnoozeThread(target.threadKey) }
                )
            }
        )
    }

    if (showFeedbackDialog) {
        FeedbackAndGitHubDialog(
            isDefaultSmsApp = isDefaultSmsApp,
            onDismiss = { showFeedbackDialog = false },
            onShowMessage = { msg ->
                showReplacingSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Short
                )
            }
        )
    }

    if (showSnoozedThreadsDialog) {
        SnoozedThreadsDialog(
            entries = snoozedThreadEntries,
            onUnsnooze = { threadKey ->
                onUnsnoozeThread(threadKey)
                showReplacingSnackbar(
                    message = "Unsnoozed conversation",
                    duration = SnackbarDuration.Short
                )
            },
            onOpenThread = { threadKey ->
                showSnoozedThreadsDialog = false
                onOpenThread(threadKey)
            },
            onDismiss = { showSnoozedThreadsDialog = false }
        )
    }
}

@Composable
private fun MessagesEmptyStateContent(
    selectedCategory: SmsCategory,
    isSearching: Boolean,
    showUnreadOnly: Boolean,
    totalInTab: Int,
    showEmulatorDemoBanner: Boolean,
    onShowAllInCategory: () -> Unit,
    onSeedDemoInbox: () -> Unit,
    modifier: Modifier = Modifier
) {
    val style = selectedCategory.visualStyle(LocalIsDarkTheme.current)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 96.dp)
            .widthIn(max = 420.dp)
            .testTag("messages_empty_state")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(style.containerColor)
        ) {
            Icon(
                imageVector = style.icon,
                contentDescription = null,
                tint = style.contentColor,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = when {
                isSearching -> "No matching messages"
                showUnreadOnly -> stringResource(
                    R.string.empty_unread_category_title,
                    selectedCategory.title
                )
                else -> stringResource(
                    R.string.empty_category_title,
                    selectedCategory.title
                )
            },
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = when {
                isSearching -> "Try searching by sender header, nickname, contact name, or OTP digits."
                showUnreadOnly && totalInTab > 0 -> stringResource(
                    R.string.empty_unread_with_read_subtitle,
                    totalInTab,
                    selectedCategory.title
                )
                else -> stringResource(
                    R.string.empty_category_subtitle,
                    selectedCategory.title
                )
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        if (!isSearching && showUnreadOnly && totalInTab > 0) {
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = onShowAllInCategory,
                modifier = Modifier.testTag("empty_unread_show_all_button")
            ) {
                Text(
                    stringResource(
                        R.string.show_all_in_category_button,
                        selectedCategory.title
                    )
                )
            }
        }

        if (showEmulatorDemoBanner) {
            Spacer(modifier = Modifier.height(20.dp))
            OutlinedButton(
                onClick = onSeedDemoInbox,
                modifier = Modifier.testTag("empty_inbox_demo_seed_button")
            ) {
                Icon(Icons.Outlined.Science, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.onboarding_demo_seed))
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MessagesThreadItemRow(
    thread: ThreadSummary,
    leftSwipeAction: LeftSwipeAction,
    rightSwipeAction: LeftSwipeAction,
    showCategoryPill: Boolean,
    isSelected: Boolean = false,
    isMultiSelectMode: Boolean = false,
    isContextMenuExpanded: Boolean,
    markOtpReadOnCopy: Boolean,
    autoClearOtpClipboard: Boolean,
    onOpenThread: (String) -> Unit,
    onToggleSelect: (String) -> Unit = {},
    onOpenContextMenu: () -> Unit,
    onDismissContextMenu: () -> Unit,
    onMarkThreadRead: (String) -> Unit,
    onMarkThreadUnread: ((String, (Boolean) -> Unit) -> Unit)? = null,
    onTogglePinThread: (String) -> Unit,
    onEditNickname: (ThreadSummary) -> Unit,
    onToggleMuteThread: (String) -> Unit,
    onRequestTimedMute: (ThreadSummary) -> Unit = {},
    onSnoozeConversation: (ThreadSummary) -> Unit = {},
    onRequestLockConversation: (ThreadSummary) -> Unit = {},
    onRequestRemoveLock: (ThreadSummary) -> Unit = {},
    onRequestSwitchLockMode: (ThreadSummary, ChatLockMode) -> Unit = { _, _ -> },
    onDeleteConversation: (ThreadSummary) -> Unit = {},
    onSwipeLeftAction: (ThreadSummary) -> Unit,
    onSwipeRightAction: (ThreadSummary) -> Unit,
    onFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(modifier = modifier) {
        ThreadRowItem(
            thread = thread,
            isArchiveScreen = false,
            leftSwipeAction = leftSwipeAction,
            rightSwipeAction = rightSwipeAction,
            showCategoryPill = showCategoryPill,
            isSelected = isSelected,
            onClick = {
                if (isMultiSelectMode) {
                    if (thread.isLockedInInbox) {
                        onFeedback("Unlock conversation first to multi-select")
                    } else {
                        onToggleSelect(thread.threadKey)
                    }
                } else {
                    onOpenThread(thread.threadKey)
                }
            },
            onLongClick = {
                if (isMultiSelectMode) {
                    if (thread.isLockedInInbox) {
                        onFeedback("Unlock conversation first to multi-select")
                    } else {
                        onToggleSelect(thread.threadKey)
                    }
                } else {
                    onOpenContextMenu()
                }
            },
            onAvatarClick = {
                if (thread.isLockedInInbox) {
                    onFeedback("Unlock conversation first to multi-select")
                } else {
                    onToggleSelect(thread.threadKey)
                }
            },
            onCopyOtp = { code ->
                copyOtpToClipboard(context, code)
                if (autoClearOtpClipboard) {
                    OtpClipboardHelper.scheduleAutoClear(context, code)
                }
                if (markOtpReadOnCopy) {
                    onMarkThreadRead(thread.threadKey)
                }
                onFeedback(context.getString(R.string.otp_copied_toast, code))
            },
            onSwipeLeftAction = onSwipeLeftAction,
            onSwipeRightAction = onSwipeRightAction,
            onSmartActionFeedback = onFeedback
        )
        DropdownMenu(
            expanded = isContextMenuExpanded,
            onDismissRequest = onDismissContextMenu,
            modifier = Modifier.semantics { testTagsAsResourceId = true }
        ) {
            if (thread.isLockedInInbox) {
                DropdownMenuItem(
                    text = { Text("Remove lock") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.LockOpen,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        onDismissContextMenu()
                        onRequestRemoveLock(thread)
                    },
                    modifier = Modifier.testTag("remove_lock_thread_action")
                )
                DropdownMenuItem(
                    text = { Text("Move to Hidden Vault") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        onDismissContextMenu()
                        onRequestSwitchLockMode(thread, ChatLockMode.HIDDEN_VAULT)
                    },
                    modifier = Modifier.testTag("move_to_vault_thread_action")
                )
                HorizontalDivider()
                DropdownMenuItem(
                    text = {
                        Text(if (thread.isPinned) "Unpin conversation" else "Pin conversation")
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (thread.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        onDismissContextMenu()
                        onTogglePinThread(thread.threadKey)
                    },
                    modifier = Modifier.testTag("thread_pin_action_${thread.threadKey}")
                )
            } else {
            if (thread.unreadCount > 0) {
                DropdownMenuItem(
                    text = { Text("Mark as read") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.DoneAll,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        onDismissContextMenu()
                        onMarkThreadRead(thread.threadKey)
                    },
                    modifier = Modifier.testTag("mark_thread_read_action")
                )
            } else if (onMarkThreadUnread != null) {
                DropdownMenuItem(
                    text = { Text("Mark as unread") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.MarkEmailUnread,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        onDismissContextMenu()
                        onMarkThreadUnread(thread.threadKey) { marked ->
                            onFeedback(
                                if (marked) "Marked as unread"
                                else "No incoming messages to mark unread"
                            )
                        }
                    },
                    modifier = Modifier.testTag("mark_thread_unread_action")
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        if (thread.isPinned) "Unpin conversation" else "Pin conversation"
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (thread.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                        contentDescription = null
                    )
                },
                onClick = {
                    onDismissContextMenu()
                    onTogglePinThread(thread.threadKey)
                },
                modifier = Modifier.testTag("thread_pin_action_${thread.threadKey}")
            )
            DropdownMenuItem(
                text = { Text("Edit Nickname") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = null
                    )
                },
                onClick = {
                    onDismissContextMenu()
                    onEditNickname(thread)
                },
                modifier = Modifier.testTag("edit_nickname_thread_action")
            )
            DropdownMenuItem(
                text = {
                    Text(if (thread.isMuted) "Unmute notifications" else "Mute notifications")
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (thread.isMuted) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff,
                        contentDescription = null
                    )
                },
                onClick = {
                    onDismissContextMenu()
                    onToggleMuteThread(thread.threadKey)
                },
                modifier = Modifier.testTag("mute_thread_action")
            )
            if (!thread.isMuted) {
                DropdownMenuItem(
                    text = { Text("Mute for a while…") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Outlined.NotificationsPaused, contentDescription = null)
                    },
                    onClick = {
                        onDismissContextMenu()
                        onRequestTimedMute(thread)
                    },
                    modifier = Modifier.testTag("mute_thread_for_while_action")
                )
            }
            DropdownMenuItem(
                text = { Text("Snooze conversation") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Snooze,
                        contentDescription = null
                    )
                },
                onClick = {
                    onDismissContextMenu()
                    onSnoozeConversation(thread)
                },
                modifier = Modifier.testTag("snooze_thread_action")
            )
            DropdownMenuItem(
                text = { Text("Lock conversation...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Lock,
                        contentDescription = null
                    )
                },
                onClick = {
                    onDismissContextMenu()
                    onRequestLockConversation(thread)
                },
                modifier = Modifier.testTag("lock_thread_action")
            )
            if (AppIntegrationHelper.isCallableSender(thread.rawAddress)) {
                DropdownMenuItem(
                    text = { Text("Add to Contacts") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.PersonAdd,
                            contentDescription = null
                        )
                    },
                    onClick = {
                        onDismissContextMenu()
                        val displayName = thread.customNickname?.trim()?.takeIf { it.isNotEmpty() }
                            ?: thread.contactName
                        if (!AppIntegrationHelper.launchInsertContact(
                                context = context,
                                phone = thread.rawAddress,
                                name = displayName
                            )
                        ) {
                            onFeedback("No contacts app available")
                        }
                    },
                    modifier = Modifier.testTag("add_contact_thread_action")
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = {
                    Text(
                        text = "Delete conversation",
                        color = MaterialTheme.colorScheme.error
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                },
                onClick = {
                    onDismissContextMenu()
                    onDeleteConversation(thread)
                },
                modifier = Modifier.testTag("delete_thread_context_action")
            )
            }
        }
    }
}

private val ThreadKeySetSaver: Saver<Set<String>, ArrayList<String>> = Saver(
    save = { ArrayList(it) },
    restore = { it.toSet() }
)

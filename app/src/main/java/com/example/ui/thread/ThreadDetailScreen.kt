package com.example.ui.thread

import android.app.Activity
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.AddToHomeScreen
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.NotificationsPaused
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonAddAlt
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Subject
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.ReminderDestination
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.ConversationShortcuts
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.NotificationCooldownAndDeduper
import com.example.data.sms.OfflineSmsTtsSpeaker
import com.example.data.sms.OtpClipboardHelper
import com.example.data.sms.ParsedRbmPayload
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.RbmSuggestionAction
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.ReplyQuoteFormatter
import com.example.data.sms.SendToDestination
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SmsReminderScheduler
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.suggestedSaveFileName
import com.example.domain.classifier.OtpDetector
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.ReplySuggestionEngine
import com.example.domain.classifier.SenderAddressType
import com.example.domain.classifier.SenderDirectory
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.classifier.ThreadInsightsAndSearchEngine
import com.example.domain.classifier.TraiDndReporter
import com.example.domain.classifier.UnknownContactNameExtractor
import com.example.domain.finance.ExpensePackAndSplitEngine
import com.example.ui.common.AutoShrinkText
import com.example.ui.common.BigScreenShowDialog
import com.example.ui.common.CategoryBadgePill
import com.example.ui.common.Dnd1909ConfirmDialog
import com.example.ui.common.ExportOptionsDialog
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.common.MessageInsights
import com.example.ui.common.MoveSenderCategoryBottomSheet
import com.example.ui.common.MuteForAWhileDialog
import com.example.ui.common.OtpCountdownLabel
import com.example.ui.common.PartialTextSelectDialog
import com.example.ui.common.PinnedMessagesBanner
import com.example.ui.common.QrCodeDialog
import com.example.ui.common.QrContent
import com.example.ui.common.ReportFraudDialog
import com.example.ui.common.ScamLinkConfirmDialog
import com.example.ui.common.ScamShieldBanner
import com.example.ui.common.SendMessageToDialog
import com.example.ui.common.SenderNicknameDialog
import com.example.ui.common.SimSelectorPill
import com.example.ui.common.SmartActionChipPill
import com.example.ui.common.SmsReminderDialog
import com.example.ui.common.ThreadActiveRemindersBanner
import com.example.ui.common.WhatsAppFormatChoiceDialog
import com.example.ui.common.buildFraudReportDetails
import com.example.ui.common.copyOtpToClipboard
import com.example.ui.common.copyPlainTextToClipboard
import com.example.ui.common.executeSmartActionChip
import com.example.ui.common.formatChatDayHeader
import com.example.ui.common.formatMessageTime
import com.example.ui.common.localDayKey
import com.example.ui.common.highlightLinkDomains
import com.example.ui.common.launchLocalCalendarInsert
import com.example.ui.common.linkDestinationLabel
import com.example.ui.common.openVerifiedHttpUrl
import com.example.ui.common.rememberOtpRemainingMillis
import com.example.ui.common.smartChipIconOverride
import com.example.ui.common.twoLineTopAppBarHeight
import com.example.ui.privacy.LockConversationModeDialog
import com.example.ui.theme.CategoryOtpBg
import com.example.ui.theme.CategoryOtpFg
import com.example.ui.theme.DarkCategoryOtpBg
import com.example.ui.theme.DarkCategoryOtpFg
import com.example.ui.theme.ErrorContainerRose
import com.example.ui.theme.ErrorCrimson
import com.example.ui.theme.IphoneBubbleChipBg
import com.example.ui.theme.IphoneBubbleMetadataDark
import com.example.ui.theme.IphoneBubbleSubCardBg
import com.example.ui.theme.IphoneBubbleTextBlack
import com.example.ui.theme.IphoneIncomingBubbleBg
import com.example.ui.theme.IphoneIncomingBubbleBgDim
import com.example.ui.theme.IphoneIncomingBubbleBorder
import com.example.ui.theme.IphoneOutgoingBubbleBg
import com.example.ui.theme.IphoneOutgoingBubbleBgDim
import com.example.ui.theme.IphoneOutgoingBubbleBorder
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.LocalSmsTextPreferences
import com.example.ui.theme.smsMessageBodyStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
    ExperimentalLayoutApi::class,
    ExperimentalComposeUiApi::class
)
@Composable
fun ThreadDetailScreen(
    threadKey: String,
    messages: List<SmsMessageEntity>,
    onBack: () -> Unit,
    onMarkThreadRead: (String) -> Unit,
    onSendReply: (destinationAddress: String, text: String, onResult: (Result<String>) -> Unit) -> Unit,
    onDeleteSingleMessage: (Long) -> Unit,
    onToggleArchive: (String, Boolean) -> Unit,
    onAssignCategory: (threadKey: String, senderTitle: String, target: SmsCategory, alwaysRule: Boolean) -> Unit,
    onForwardMessage: (String) -> Unit = {},
    attachmentsByMessageId: Map<Long, List<MmsAttachmentEntity>> = emptyMap(),
    rcsChatsEnabled: Boolean = true,
    contactCache: ContactLookupCache? = null,
    systemSmsHelper: SystemSmsHelper? = null,
    onSendReplyWithQuote: ((destinationAddress: String, text: String, replyToMessageId: Long?, onResult: (Result<String>) -> Unit) -> Unit)? = null,
    onSendMmsReply: ((recipients: List<String>, text: String, subject: String?, attachments: List<PendingMmsAttachment>, replyToMessageId: Long?, onResult: (Result<String>) -> Unit) -> Unit)? = null,
    onToggleReaction: (Long, String) -> Unit = { _, _ -> },
    onDownloadMms: (Long) -> Unit = {},
    onRetryMessage: (Long) -> Unit = {},
    isPinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    starredMessageIds: Set<Long> = emptySet(),
    onToggleStarMessage: (Long) -> Unit = {},
    activeSimSlots: List<SimSlotInfo> = emptyList(),
    selectedSubscriptionId: Int = -1,
    onSelectSubscriptionId: (Int) -> Unit = {},
    onMarkMessageRead: (Long) -> Unit = {},
    onSaveAttachmentToUri: (MmsAttachmentEntity, Uri, (Result<Long>) -> Unit) -> Unit = { _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Save unavailable")))
    },
    markOtpReadOnCopy: Boolean = true,
    autoClearOtpClipboard: Boolean = false,
    customNickname: String? = null,
    onSetSenderNickname: (String) -> Unit = {},
    onClearSenderNickname: () -> Unit = {},
    isMuted: Boolean = false,
    onToggleMute: () -> Unit = {},
    undoSendEnabled: Boolean = false,
    privateNote: String? = null,
    onSavePrivateNote: ((String) -> Unit)? = null,
    findSharedOtpSource: (suspend (String) -> String?)? = null,
    onMuteUntil: ((Long) -> Unit)? = null,
    quickReplyTemplates: List<String> = emptyList(),
    onReportDnd1909: (body: String, onResult: (Result<String>) -> Unit) -> Unit = { _, cb ->
        cb(Result.failure(UnsupportedOperationException("DND report unavailable")))
    },
    onWriteExportToUri: (Uri, ExportFormat, String, List<ExportableMessage>, (Result<Int>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Export unavailable")))
    },
    onShareExport: (ExportFormat, String, String, List<ExportableMessage>, (Result<Uri>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Share unavailable")))
    },
    mmsStatusMessage: String? = null,
    onConsumeMmsStatusMessage: () -> Unit = {},
    onDeleteConversation: ((String) -> Unit)? = null,
    onNotifyTransientMessage: ((String) -> Unit)? = null,
    threadReminders: List<SmsReminderEntity> = emptyList(),
    focusMessageId: Long? = null,
    onFocusMessageConsumed: () -> Unit = {},
    onSetSmsReminder: (message: SmsMessageEntity, senderDisplay: String, noteText: String, remindAtMillis: Long, onComplete: (Result<SmsReminderEntity>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Reminders unavailable")))
    },
    onSnoozeSmsReminder: (Long, Int) -> Unit = { _, _ -> },
    onCompleteSmsReminder: (Long) -> Unit = {},
    onDeleteSmsReminder: (Long) -> Unit = {},
    reminderDestination: ReminderDestination = ReminderDestination.IN_APP,
    onUpdateReminderDestination: (ReminderDestination) -> Unit = {},
    defaultReplyQuoteMode: ReplyQuoteMode = ReplyQuoteMode.PARTIAL,
    onUpdateReplyQuoteMode: (ReplyQuoteMode) -> Unit = {},
    isLockedInVault: Boolean = false,
    onToggleLockInVault: () -> Unit = {},
    conversationLockMode: ChatLockMode? = if (isLockedInVault) ChatLockMode.HIDDEN_VAULT else null,
    onSetConversationLockMode: ((ChatLockMode?) -> Unit)? = null,
    isBlockedSender: Boolean = false,
    onToggleBlockSender: () -> Unit = {},
    isVipSender: Boolean = false,
    onToggleVipSender: () -> Unit = {},
    onDeleteMultipleMessages: ((List<Long>) -> Unit)? = null,
    onStarMultipleMessages: ((List<Long>) -> Unit)? = null,
    onMarkThreadUnread: ((String, (Boolean) -> Unit) -> Unit)? = null,
    onMarkMessageUnread: ((Long, (Boolean) -> Unit) -> Unit)? = null,
    onMarkMessagesUnread: ((List<Long>, (Int) -> Unit) -> Unit)? = null,
    initialInThreadSearchQuery: String = "",
    initialShowInfoDrawer: Boolean = false,
    initialInfoDrawerTab: Int = 0,
    initialSelectedMessageIds: Set<Long> = emptySet(),
    initialReadingMessageId: Long? = null,
    isMergedBrandThread: Boolean = false,
    duplicateSmsCollapseEnabled: Boolean = true,
    pinnedMessageIds: List<Long> = emptyList(),
    onTogglePinMessage: (Long) -> Unit = {}
) {
    val context = LocalContext.current
    var isInThreadSearchOpen by rememberSaveable(threadKey) { mutableStateOf(initialInThreadSearchQuery.isNotEmpty()) }
    var inThreadSearchQuery by rememberSaveable(threadKey) { mutableStateOf(initialInThreadSearchQuery) }
    var activeSearchMatchCursor by rememberSaveable(threadKey) { mutableIntStateOf(0) }
    var showJumpToDateDialog by remember { mutableStateOf(false) }
    var showInfoDrawerDialog by remember { mutableStateOf(initialShowInfoDrawer) }
    var isMessageMultiSelectMode by rememberSaveable(threadKey) { mutableStateOf(initialSelectedMessageIds.isNotEmpty()) }
    var selectedMessageIds by remember(threadKey) { mutableStateOf(initialSelectedMessageIds) }
    var suppressAutoMarkRead by rememberSaveable(threadKey) { mutableStateOf(false) }
    var dismissedContactSuggestion by rememberSaveable(threadKey) { mutableStateOf(false) }
    var refreshContactsOnResume by rememberSaveable(threadKey) { mutableStateOf(false) }
    var sawPauseForContactRefresh by rememberSaveable(threadKey) { mutableStateOf(false) }
    var contactRefreshEpoch by rememberSaveable(threadKey) { mutableIntStateOf(0) }

    val lifecycleOwner = LocalLifecycleOwner.current
    val keyguardManager = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    var isLifecycleResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE && refreshContactsOnResume) {
                sawPauseForContactRefresh = true
            }
            isLifecycleResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val hapticFeedback = LocalHapticFeedback.current
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val isDark = LocalIsDarkTheme.current
    val smsTextPrefs = LocalSmsTextPreferences.current
    val scope = rememberCoroutineScope()
    var lastQuickReplySendAtMs by remember { mutableStateOf<Long?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val replyInputFocusRequester = remember { FocusRequester() }

    var replyText by rememberSaveable { mutableStateOf("") }
    var showTimedMuteDialog by rememberSaveable { mutableStateOf(false) }
    var showPrivateNoteDialog by rememberSaveable { mutableStateOf(false) }
    var showReportFraudDialog by rememberSaveable { mutableStateOf(false) }
    var qrCodeRequest by remember { mutableStateOf<QrContent?>(null) }
    var messageTextZoom by rememberSaveable(threadKey) { mutableFloatStateOf(1f) }
    // Undo Send: the tapped message waits UNDO_SEND_MILLIS with a "Sending… Undo" bar; leaving the chat sends it at once.
    var pendingUndoSend by remember { mutableStateOf<PendingGuardedSend?>(null) }
    // OTP-sharing warning: the text contains a code received in the last few minutes.
    var otpShareConfirm by remember { mutableStateOf<Pair<String, PendingGuardedSend>?>(null) }
    // The text waiting on that warning, kept in saved state so a rotation or theme change puts it back in the box.
    var otpWarningDraft by rememberSaveable(threadKey) { mutableStateOf("") }
    LaunchedEffect(Unit) {
        if (otpWarningDraft.isNotEmpty() && otpShareConfirm == null) {
            if (replyText.isEmpty()) replyText = otpWarningDraft
            otpWarningDraft = ""
        }
    }
    val guardScope = rememberCoroutineScope()
    // Keeps sends in the order they were tapped while an OTP check is still running.
    val guardMutex = remember { Mutex() }
    fun stageOrDispatch(send: PendingGuardedSend) {
        if (!undoSendEnabled) {
            send.dispatch()
            return
        }
        // Tapping Send again during the hold sends the earlier message now: a staged message is never dropped.
        pendingUndoSend?.let { earlier ->
            pendingUndoSend = null
            earlier.dispatch()
        }
        pendingUndoSend = send
    }
    fun requestGuardedSend(text: String, dispatch: () -> Unit, restore: () -> Unit) {
        val send = PendingGuardedSend(dispatch, restore, preview = text.trim().replace('\n', ' '))
        val finder = findSharedOtpSource
        val needsOtpCheck = finder != null && text.any { it.isDigit() }
        if (!needsOtpCheck && !guardMutex.isLocked) {
            stageOrDispatch(send)
            return
        }
        guardScope.launch {
            try {
                guardMutex.withLock {
                    val lookup = if (needsOtpCheck && finder != null) runCatching { finder(text) } else null
                    (lookup?.exceptionOrNull() as? CancellationException)?.let { throw it }
                    val source = lookup?.getOrNull()
                    if (source != null) {
                        otpWarningDraft = text
                        otpShareConfirm = source to send
                    } else {
                        stageOrDispatch(send)
                    }
                }
            } catch (cancelled: CancellationException) {
                // The chat closed mid-check. Leaving a chat sends a tapped message at once, but only if the check
                // (finished here without the screen) finds no code the user just received.
                val otpSource = if (needsOtpCheck && finder != null) {
                    withContext(NonCancellable) { runCatching { finder(text) }.getOrNull() }
                } else {
                    null
                }
                if (otpSource == null) send.dispatch()
                throw cancelled
            }
        }
    }
    LaunchedEffect(pendingUndoSend) {
        val staged = pendingUndoSend ?: return@LaunchedEffect
        delay(UNDO_SEND_MILLIS)
        if (pendingUndoSend === staged) {
            pendingUndoSend = null
            staged.dispatch()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            pendingUndoSend?.let { staged ->
                pendingUndoSend = null
                staged.dispatch()
            }
        }
    }
    // Dual SIM: when a chat opens, reply from the SIM the latest message arrived on (once; the user can still switch).
    var simDefaultApplied by rememberSaveable(threadKey) { mutableStateOf(false) }
    val currentSelectedSubscriptionId by rememberUpdatedState(selectedSubscriptionId)
    val currentOnSelectSubscriptionId by rememberUpdatedState(onSelectSubscriptionId)
    LaunchedEffect(threadKey, activeSimSlots, messages.size) {
        if (simDefaultApplied || activeSimSlots.size < 2) return@LaunchedEffect
        val arrivedOn = messages.lastOrNull { it.isIncoming && it.subscriptionId >= 0 }?.subscriptionId
            ?: return@LaunchedEffect
        simDefaultApplied = true
        if (arrivedOn != currentSelectedSubscriptionId && activeSimSlots.any { it.subscriptionId == arrivedOn }) {
            currentOnSelectSubscriptionId(arrivedOn)
        }
    }
    var mmsSubject by rememberSaveable { mutableStateOf("") }
    var showSubjectInput by rememberSaveable { mutableStateOf(false) }
    var draftThreadKey by rememberSaveable { mutableStateOf(threadKey) }
    var replyTargetId by rememberSaveable(threadKey) { mutableStateOf<Long?>(null) }
    var replyQuoteDialogTargetId by rememberSaveable(threadKey) { mutableStateOf<Long?>(null) }
    var quoteDialogIncludeNoQuote by rememberSaveable(threadKey) { mutableStateOf(true) }
    var partialTextSelectCandidate by remember { mutableStateOf<SmsMessageEntity?>(null) }
    var bigScreenShowCandidate by remember { mutableStateOf<SmsMessageEntity?>(null) }
    var expandedDuplicatePrimaryIds by remember(threadKey) { mutableStateOf<Set<Long>>(emptySet()) }
    var activeReplyQuoteModeName by rememberSaveable(threadKey) { mutableStateOf(defaultReplyQuoteMode.name) }
    val activeReplyQuoteMode = remember(activeReplyQuoteModeName, defaultReplyQuoteMode) {
        ReplyQuoteMode.entries.firstOrNull { it.name == activeReplyQuoteModeName } ?: defaultReplyQuoteMode
    }
    val replyTarget = remember(messages, replyTargetId) {
        replyTargetId?.let { targetId -> messages.firstOrNull { it.id == targetId } }
    }
    val replyQuoteDialogTarget = remember(messages, replyQuoteDialogTargetId) {
        replyQuoteDialogTargetId?.let { targetId -> messages.firstOrNull { it.id == targetId } }
    }
    var activeEmojiBarMessageId by remember { mutableStateOf<Long?>(null) }

    val activateReplyTarget: (SmsMessageEntity, ReplyQuoteMode) -> Unit = { targetMsg, chosenMode ->
        val effectiveMode = if (ReplyQuoteFormatter.hasQuotableText(targetMsg.body)) {
            chosenMode
        } else {
            ReplyQuoteMode.NONE
        }
        replyTargetId = targetMsg.id
        activeReplyQuoteModeName = effectiveMode.name
        scope.launch {
            runCatching { replyInputFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    val dismissReplyTarget: () -> Unit = {
        replyTargetId = null
        replyQuoteDialogTargetId = null
        if (replyText.isEmpty()) {
            keyboardController?.hide()
        }
    }

    val formatReplyForSend: (String) -> String = { outgoing ->
        val target = replyTarget
        if (target != null && activeReplyQuoteMode != ReplyQuoteMode.NONE) {
            ReplyQuoteFormatter.formatOutgoingSms(
                replyText = outgoing,
                originalMessageBody = target.body,
                mode = activeReplyQuoteMode
            )
        } else {
            outgoing
        }
    }

    // In Compose, the last-registered enabled BackHandler takes highest priority:
    // Multi-Select > In-Thread Search > Emoji/Reply > Back navigation.
    BackHandler {
        onBack()
    }
    BackHandler(enabled = replyTarget != null || activeEmojiBarMessageId != null) {
        if (activeEmojiBarMessageId != null) {
            activeEmojiBarMessageId = null
        } else {
            dismissReplyTarget()
        }
    }
    BackHandler(enabled = isInThreadSearchOpen) {
        isInThreadSearchOpen = false
        inThreadSearchQuery = ""
    }
    BackHandler(enabled = isMessageMultiSelectMode) {
        isMessageMultiSelectMode = false
        selectedMessageIds = emptySet()
    }

    var actionMenuMessage by remember(threadKey) { mutableStateOf<SmsMessageEntity?>(null) }
    var sendToCandidate by remember(threadKey) { mutableStateOf<SmsMessageEntity?>(null) }
    var whatsAppCandidate by remember(threadKey) { mutableStateOf<SmsMessageEntity?>(null) }
    var isReadingAloud by remember(threadKey) { mutableStateOf(initialReadingMessageId != null) }
    var readingMessageId by remember(threadKey) { mutableStateOf(initialReadingMessageId) }
    var readingPreviewText by remember(threadKey) {
        mutableStateOf(
            initialReadingMessageId?.let { id ->
                messages.firstOrNull { it.id == id }?.body?.take(60)
            }.orEmpty()
        )
    }
    var ttsPlaybackRate by remember(threadKey) { mutableStateOf(OfflineSmsTtsSpeaker.DEFAULT_SPEECH_RATE) }
    val ttsSpeaker = remember(context, threadKey) {
        OfflineSmsTtsSpeaker(context) { speaking, msgId ->
            isReadingAloud = speaking
            readingMessageId = if (speaking) msgId else null
            if (!speaking) readingPreviewText = ""
        }
    }
    DisposableEffect(ttsSpeaker) {
        onDispose {
            ttsSpeaker.shutdown()
        }
    }

    LaunchedEffect(threadKey) {
        activeEmojiBarMessageId = null
        if (draftThreadKey != threadKey) {
            draftThreadKey = threadKey
            replyText = ""
            mmsSubject = ""
            showSubjectInput = false
        }
        if (initialReadingMessageId == null) {
            ttsSpeaker.stop()
        }
    }

    LaunchedEffect(messages) {
        val currentIds = messages.mapTo(HashSet()) { it.id }
        val currentTargetId = replyTargetId
        if (currentTargetId != null && currentTargetId !in currentIds) {
            replyTargetId = null
        }
        val currentDialogId = replyQuoteDialogTargetId
        if (currentDialogId != null && currentDialogId !in currentIds) {
            replyQuoteDialogTargetId = null
        }
        if (selectedMessageIds.isNotEmpty()) {
            val pruned = selectedMessageIds.intersect(currentIds)
            if (pruned.size != selectedMessageIds.size) {
                selectedMessageIds = pruned
                if (pruned.isEmpty()) {
                    isMessageMultiSelectMode = false
                }
            }
        }
        val speakingId = readingMessageId
        if (speakingId != null && speakingId !in currentIds) {
            ttsSpeaker.stop()
        }
    }
    var remindCandidate by remember(threadKey) { mutableStateOf<SmsMessageEntity?>(null) }
    val remindersByMessageId = remember(threadReminders) {
        threadReminders.associateBy { it.messageId }
    }
    var showMoveSheet by remember(threadKey) { mutableStateOf(false) }
    var showAttachmentSheet by remember(threadKey) { mutableStateOf(false) }
    var showContactVCardDialog by remember(threadKey) { mutableStateOf(false) }
    var showLocationDialog by remember(threadKey) { mutableStateOf(false) }
    var moreMenuExpanded by remember(threadKey) { mutableStateOf(false) }
    var showNicknameDialog by remember(threadKey) { mutableStateOf(false) }
    var showLockModeDialog by remember(threadKey) { mutableStateOf(false) }
    var showExportDialog by remember(threadKey) { mutableStateOf(false) }
    // Saveable: rotating/theme change while the system "Save as" picker is open must not write an empty file.
    var pendingExportFormat by rememberSaveable(threadKey) { mutableStateOf<ExportFormat?>(null) }
    var dndReportCandidate by remember(threadKey) { mutableStateOf<SmsMessageEntity?>(null) }
    var pendingScamLinkUrl by remember(threadKey) { mutableStateOf<String?>(null) }
    var pendingScamChipAction by remember(threadKey) { mutableStateOf<SmartActionChip?>(null) }
    var pendingSaveAttachment by remember(threadKey) { mutableStateOf<MmsAttachmentEntity?>(null) }
    // Saveable like replyText: after rotation/theme/font changes the typed text survived but staged attachments
    // vanished, so the reply could go out without the photo.
    val pendingAttachments = rememberSaveable(threadKey, saver = PendingAttachmentsStateSaver) {
        mutableStateListOf<PendingMmsAttachment>()
    }

    val carrierMmsStatus = remember(systemSmsHelper, selectedSubscriptionId, activeSimSlots) {
        systemSmsHelper?.checkCarrierMmsSupport(selectedSubscriptionId)
    }

    LaunchedEffect(mmsStatusMessage) {
        val msg = mmsStatusMessage?.trim()?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
        onConsumeMmsStatusMessage()
    }

    val saveAttachmentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val targetAtt = pendingSaveAttachment
        pendingSaveAttachment = null
        if (uri != null && targetAtt != null) {
            onSaveAttachmentToUri(targetAtt, uri) { result ->
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    val feedback = if (result.isSuccess) {
                        "Saved ${targetAtt.suggestedSaveFileName()}"
                    } else {
                        result.exceptionOrNull()?.message ?: "Failed to save attachment"
                    }
                    snackbarHostState.showSnackbar(feedback)
                }
            }
        }
    }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(5)
    ) { uris ->
        if (uris.isEmpty() || systemSmsHelper == null) return@rememberLauncherForActivityResult
        scope.launch {
            val staged = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    systemSmsHelper.stageLocalAttachmentFromUri(
                        sourceUri = uri,
                        fallbackMime = "image/jpeg",
                        fallbackName = "media_${System.currentTimeMillis()}"
                    ).getOrNull()
                }
            }
            pendingAttachments.addAll(staged)
        }
    }

    // Camera: the camera app writes to our cache (no CAMERA permission needed for ACTION_IMAGE_CAPTURE).
    // Saved as a path so the photo survives Android recreating the screen while the camera app is open.
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { saved ->
        val photo = pendingCameraPath?.let(::File)
        pendingCameraPath = null
        if (photo == null || systemSmsHelper == null) return@rememberLauncherForActivityResult
        if (!saved || !photo.exists() || photo.length() == 0L) {
            photo.delete()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val staged = withContext(Dispatchers.IO) {
                systemSmsHelper.stageLocalAttachmentFromUri(
                    sourceUri = Uri.fromFile(photo),
                    fallbackMime = "image/jpeg",
                    fallbackName = "photo_${System.currentTimeMillis()}.jpg"
                ).getOrNull().also { photo.delete() }
            }
            if (staged != null) pendingAttachments.add(staged)
        }
    }
    // Voice note: any recorder app that answers RECORD_SOUND_ACTION returns the recording.
    val recordVoiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val audioUri = result.data?.data ?: return@rememberLauncherForActivityResult
        if (systemSmsHelper == null) return@rememberLauncherForActivityResult
        scope.launch {
            val staged = withContext(Dispatchers.IO) {
                systemSmsHelper.stageLocalAttachmentFromUri(
                    sourceUri = audioUri,
                    fallbackMime = "audio/mp4",
                    fallbackName = "voice_note_${System.currentTimeMillis()}"
                ).getOrNull()
            }
            if (staged != null) pendingAttachments.add(staged)
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || systemSmsHelper == null) return@rememberLauncherForActivityResult
        scope.launch {
            val staged = withContext(Dispatchers.IO) {
                systemSmsHelper.stageLocalAttachmentFromUri(
                    sourceUri = uri,
                    fallbackMime = "application/octet-stream",
                    fallbackName = "attachment_${System.currentTimeMillis()}"
                ).getOrNull()
            }
            if (staged != null) {
                pendingAttachments.add(staged)
            }
        }
    }

    val latestMessage = messages.lastOrNull()
    val groupRecipients = remember(messages) {
        val rawJson = messages.lastOrNull { !it.groupRecipientsJson.isNullOrBlank() }?.groupRecipientsJson
        if (!rawJson.isNullOrBlank()) {
            runCatching {
                Json.decodeFromString(ListSerializer(String.serializer()), rawJson)
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
    }
    val rawAddress = latestMessage?.rawAddress ?: threadKey
    val formattedAddress = remember(rawAddress) {
        PhoneAndSenderNormalizer.formatSenderTitle(rawAddress)
    }
    val registeredSenderLabel = remember(rawAddress) { SenderDirectory.registeredSenderLabel(rawAddress) }
    val resolvedContactName by produceState<String?>(
        initialValue = latestMessage?.contactName,
        latestMessage?.contactName,
        rawAddress,
        contactCache,
        contactRefreshEpoch
    ) {
        val known = latestMessage?.contactName
        value = if (!known.isNullOrBlank()) {
            known
        } else {
            withContext(Dispatchers.IO) {
                contactCache?.resolveContactName(rawAddress)
            }
        }
    }
    val mergedBrandSpec = remember(threadKey, isMergedBrandThread) {
        if (isMergedBrandThread) {
            com.example.domain.classifier.BrandThreadMerger.parseMergedBrandThreadKey(threadKey)
        } else {
            null
        }
    }
    val senderTitle = when {
        mergedBrandSpec != null -> {
            val distinctSenders = messages.map { it.rawAddress }.distinct().size
            if (distinctSenders > 1) "${mergedBrandSpec.brandToken} ($distinctSenders IDs)"
            else mergedBrandSpec.brandToken
        }
        groupRecipients.size > 1 -> latestMessage?.contactName ?: groupRecipients.joinToString(", ")
        else -> resolvedContactName ?: formattedAddress
    }
    val effectiveNickname = customNickname?.trim()?.takeIf { it.isNotEmpty() }
    val displayHeaderTitle = effectiveNickname ?: senderTitle
    val exportableThreadMessages = remember(messages, effectiveNickname) {
        messages.map { msg ->
            ExportableMessage(
                id = msg.id,
                timestampMillis = msg.timestampMillis,
                rawAddress = msg.rawAddress,
                contactName = msg.contactName,
                nickname = effectiveNickname,
                category = msg.category,
                isIncoming = msg.isIncoming,
                extractedOtp = msg.extractedOtp,
                body = msg.body,
                mmsSubject = msg.mmsSubject
            )
        }
    }
    val exportThreadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fmt = pendingExportFormat
        pendingExportFormat = null
        if (uri != null && fmt != null) {
            onWriteExportToUri(uri, fmt, "MySms Conversation: $displayHeaderTitle", exportableThreadMessages) { res ->
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        if (res.isSuccess) "Exported ${res.getOrDefault(0)} message(s)"
                        else res.exceptionOrNull()?.message ?: "Export failed"
                    )
                }
            }
        }
    }
    val currentCategory = latestMessage?.category ?: SmsCategory.PERSONAL
    val isArchived = latestMessage?.isArchived == true
    val isSyntheticThreadKey = rawAddress.startsWith("NUM_") || rawAddress.startsWith("GRP_")
    val isRcsBusinessThread = remember(messages, attachmentsByMessageId, rawAddress) {
        PhoneAndSenderNormalizer.isRbmAgentAddress(rawAddress) ||
            messages.any { msg ->
                PhoneAndSenderNormalizer.isRbmAgentAddress(msg.rawAddress) ||
                    (msg.transportType == "RCS" && attachmentsByMessageId[msg.id].orEmpty().any {
                        RcsInteropCodec.isRbmDisplayAttachmentMime(it.contentType)
                    })
            }
    }
    val canReply = remember(rawAddress, groupRecipients, isMergedBrandThread) {
        !isMergedBrandThread && (
            groupRecipients.size > 1 ||
                isSyntheticThreadKey ||
                PhoneAndSenderNormalizer.classifySenderType(rawAddress) != SenderAddressType.ALPHANUMERIC_HEADER
            )
    }
    val isNumericDirectThread = remember(
        rawAddress,
        threadKey,
        groupRecipients.size,
        isRcsBusinessThread,
        isMergedBrandThread
    ) {
        !isMergedBrandThread &&
            !isRcsBusinessThread &&
            groupRecipients.size <= 1 &&
            AppIntegrationHelper.isNumericPhoneAddress(rawAddress, threadKey)
    }
    val pinnedMessages = remember(messages, pinnedMessageIds) {
        pinnedMessageIds.mapNotNull { pid -> messages.firstOrNull { it.id == pid } }
    }
    val collapsedEntries = remember(messages, duplicateSmsCollapseEnabled, attachmentsByMessageId) {
        val attachmentMessageIds = attachmentsByMessageId
            .filterValues { it.isNotEmpty() }
            .keys
        NotificationCooldownAndDeduper.collapseDuplicateMessages(
            messages = messages,
            enabled = duplicateSmsCollapseEnabled,
            attachmentMessageIds = attachmentMessageIds
        )
    }
    val displayedMessageRows = remember(collapsedEntries, expandedDuplicatePrimaryIds) {
        buildList<Pair<SmsMessageEntity, NotificationCooldownAndDeduper.CollapsedMessageItem?>> {
            for (entry in collapsedEntries) {
                add(entry.primary to entry)
                if (entry.hasDuplicates && entry.primary.id in expandedDuplicatePrimaryIds) {
                    for (dup in entry.duplicateMessages) {
                        add(dup to null)
                    }
                }
            }
        }
    }
    // The first message of each calendar day carries a centred day header ("Today", "Yesterday", "Thu, 20 Feb").
    // It is drawn inside that message's list item so item indices (search jumps, scroll-to-message) are unchanged.
    val dayHeaderMessageIds = remember(displayedMessageRows) {
        val ids = HashSet<Long>()
        var previousDay = Long.MIN_VALUE
        for ((rowMsg, _) in displayedMessageRows) {
            val day = localDayKey(rowMsg.timestampMillis)
            if (day != previousDay) {
                ids += rowMsg.id
                previousDay = day
            }
        }
        ids
    }
    fun findDisplayIndexForMessageId(targetMessageId: Long): Int {
        val directIdx = displayedMessageRows.indexOfFirst { it.first.id == targetMessageId }
        if (directIdx >= 0) return directIdx
        return displayedMessageRows.indexOfFirst { (_, group) ->
            group != null && group.duplicateMessages.any { it.id == targetMessageId }
        }
    }

    // Cached per message (filled in the background by the conversation's data stream), so a new message doesn't
    // re-run the scam check for the whole conversation on the UI thread.
    val scamAssessmentsByMessageId = remember(messages) {
        messages.associate { msg -> msg.id to MessageInsights.scam(msg) }
    }
    val flaggedAssessments = remember(scamAssessmentsByMessageId) {
        scamAssessmentsByMessageId.values.filter { it.isSuspicious }
    }
    val suggestedUnknownContact = remember(
        rawAddress,
        messages,
        resolvedContactName,
        effectiveNickname,
        groupRecipients.size,
        isBlockedSender
    ) {
        UnknownContactNameExtractor.extractSuggestion(
            rawAddress = rawAddress,
            messages = messages,
            resolvedContactName = resolvedContactName,
            customNickname = effectiveNickname,
            isGroupThread = groupRecipients.size > 1,
            isBlockedSender = isBlockedSender
        )
    }
    val activeContactSuggestion = if (dismissedContactSuggestion) null else suggestedUnknownContact
    LaunchedEffect(isLifecycleResumed, refreshContactsOnResume, sawPauseForContactRefresh) {
        if (isLifecycleResumed && refreshContactsOnResume && sawPauseForContactRefresh) {
            refreshContactsOnResume = false
            sawPauseForContactRefresh = false
            withContext(Dispatchers.IO) {
                contactCache?.warmCache(forceRefresh = true)
            }
            contactRefreshEpoch += 1
        }
    }
    val headerItemCount = (if (flaggedAssessments.isNotEmpty()) 1 else 0) +
        (if (threadReminders.isNotEmpty()) 1 else 0) +
        (if (isRcsBusinessThread) 1 else 0)

    val inThreadSearchMatchIndices = remember(messages, inThreadSearchQuery) {
        ThreadInsightsAndSearchEngine.searchInThread(messages, inThreadSearchQuery)
    }
    val clampedSearchCursor = if (inThreadSearchMatchIndices.isEmpty()) {
        0
    } else {
        activeSearchMatchCursor.coerceIn(0, inThreadSearchMatchIndices.lastIndex)
    }
    val activeSearchMatchedMessageId = inThreadSearchMatchIndices.getOrNull(clampedSearchCursor)
        ?.let { idx -> messages.getOrNull(idx)?.id }

    fun scrollToMessageById(targetMessageId: Long) {
        val ownerGroup = collapsedEntries.firstOrNull { entry ->
            entry.hasDuplicates && entry.duplicateMessages.any { it.id == targetMessageId }
        }
        if (ownerGroup != null && ownerGroup.primary.id !in expandedDuplicatePrimaryIds) {
            expandedDuplicatePrimaryIds = expandedDuplicatePrimaryIds + ownerGroup.primary.id
        }
        val idx = findDisplayIndexForMessageId(targetMessageId)
        if (idx >= 0) {
            scope.launch {
                listState.animateScrollToItem(headerItemCount + idx)
            }
        }
    }

    var lastSearchedQuery by rememberSaveable(threadKey) { mutableStateOf(initialInThreadSearchQuery) }
    LaunchedEffect(inThreadSearchQuery, inThreadSearchMatchIndices) {
        val queryChanged = inThreadSearchQuery != lastSearchedQuery
        lastSearchedQuery = inThreadSearchQuery
        if (inThreadSearchMatchIndices.isNotEmpty()) {
            val targetCursor = if (queryChanged) {
                inThreadSearchMatchIndices.lastIndex
            } else {
                activeSearchMatchCursor.coerceIn(0, inThreadSearchMatchIndices.lastIndex)
            }
            activeSearchMatchCursor = targetCursor
            if (queryChanged) {
                val targetId = messages.getOrNull(inThreadSearchMatchIndices[targetCursor])?.id
                if (targetId != null) {
                    val ownerGroup = collapsedEntries.firstOrNull { entry ->
                        entry.hasDuplicates && entry.duplicateMessages.any { it.id == targetId }
                    }
                    if (ownerGroup != null && ownerGroup.primary.id !in expandedDuplicatePrimaryIds) {
                        expandedDuplicatePrimaryIds = expandedDuplicatePrimaryIds + ownerGroup.primary.id
                    }
                    val displayIdx = findDisplayIndexForMessageId(targetId)
                    if (displayIdx >= 0) {
                        listState.animateScrollToItem(headerItemCount + displayIdx)
                    }
                }
            }
        } else {
            activeSearchMatchCursor = 0
        }
    }

    val threadDateBuckets = remember(messages, showJumpToDateDialog) {
        if (showJumpToDateDialog) ThreadInsightsAndSearchEngine.buildDateBuckets(messages) else emptyList()
    }
    val threadInfoSnapshot = remember(messages, attachmentsByMessageId, showInfoDrawerDialog) {
        if (showInfoDrawerDialog) {
            ThreadInsightsAndSearchEngine.extractThreadInsights(messages, attachmentsByMessageId)
        } else {
            null
        }
    }
    val selectedMessagesList = remember(messages, selectedMessageIds) {
        messages.filter { it.id in selectedMessageIds }
    }
    val selectedExpensePackSummary = remember(selectedMessagesList, displayHeaderTitle) {
        if (selectedMessagesList.isEmpty()) null
        else ExpensePackAndSplitEngine.fromMessages(
            messages = selectedMessagesList,
            title = displayHeaderTitle,
            splitWays = 2
        ).takeIf { it.items.isNotEmpty() }
    }

    var hadNonEmptyMessages by remember(threadKey) { mutableStateOf(false) }
    var didInvokeBack by remember(threadKey) { mutableStateOf(false) }
    var hasCompletedInitialScroll by remember(threadKey) { mutableStateOf(false) }
    var lastFocusedMessageId by remember(threadKey) { mutableStateOf<Long?>(null) }
    var lastObservedMessageId by remember(threadKey) { mutableStateOf<Long?>(null) }
    val latestOnFocusMessageConsumed by rememberUpdatedState(onFocusMessageConsumed)

    LaunchedEffect(threadKey, messages.size, isLifecycleResumed, suppressAutoMarkRead) {
        if (!suppressAutoMarkRead && isLifecycleResumed && keyguardManager?.isKeyguardLocked != true) {
            onMarkThreadRead(threadKey)
        }
        if (messages.isNotEmpty()) {
            hadNonEmptyMessages = true
        } else if (hadNonEmptyMessages && !didInvokeBack) {
            didInvokeBack = true
            onBack()
        }
    }

    LaunchedEffect(threadKey, messages.size, messages.lastOrNull()?.id, focusMessageId) {
        if (messages.isEmpty()) return@LaunchedEffect
        val latestId = messages.lastOrNull()?.id
        val newMessageArrived = lastObservedMessageId != null && latestId != lastObservedMessageId
        if (focusMessageId != null && focusMessageId != lastFocusedMessageId) {
            val ownerGroup = collapsedEntries.firstOrNull { entry ->
                entry.hasDuplicates && entry.duplicateMessages.any { it.id == focusMessageId }
            }
            if (ownerGroup != null && ownerGroup.primary.id !in expandedDuplicatePrimaryIds) {
                expandedDuplicatePrimaryIds = expandedDuplicatePrimaryIds + ownerGroup.primary.id
            }
            val targetIdx = findDisplayIndexForMessageId(focusMessageId)
            if (targetIdx >= 0) {
                lastFocusedMessageId = focusMessageId
                hasCompletedInitialScroll = true
                lastObservedMessageId = latestId
                listState.animateScrollToItem(headerItemCount + targetIdx)
                latestOnFocusMessageConsumed()
                return@LaunchedEffect
            }
        }
        if (!hasCompletedInitialScroll || newMessageArrived) {
            val isFirstPosition = !hasCompletedInitialScroll
            hasCompletedInitialScroll = true
            lastObservedMessageId = latestId
            val lastIndex = headerItemCount + displayedMessageRows.lastIndex.coerceAtLeast(0)
            // Opening a chat jumps straight to the newest message (animating there scrolled through, and composed,
            // the whole conversation); only a message arriving while it's open glides into view.
            if (isFirstPosition) listState.scrollToItem(lastIndex) else listState.animateScrollToItem(lastIndex)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                if (isMessageMultiSelectMode) {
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
                                    isMessageMultiSelectMode = false
                                    selectedMessageIds = emptySet()
                                },
                                modifier = Modifier.testTag("thread_multi_select_close")
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "Exit selection")
                            }
                        },
                        title = {
                            AutoShrinkText(
                                text = "${selectedMessageIds.size} selected",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("thread_multi_select_count")
                            )
                        },
                        actions = {
                            IconButton(
                                onClick = {
                                    val visibleIds = displayedMessageRows.map { it.first.id }.toSet()
                                    selectedMessageIds = if (selectedMessageIds.size == visibleIds.size && visibleIds.isNotEmpty()) {
                                        emptySet()
                                    } else {
                                        visibleIds
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_multi_select_all")
                            ) {
                                Icon(Icons.Outlined.SelectAll, contentDescription = "Select all messages", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedMessagesList.isNotEmpty(),
                                onClick = {
                                    val formatted = ThreadInsightsAndSearchEngine.formatSelectedMessagesForShare(
                                        selectedMessages = selectedMessagesList,
                                        senderDisplay = displayHeaderTitle
                                    )
                                    copyPlainTextToClipboard(
                                        context,
                                        "SMS Messages",
                                        formatted,
                                        sensitive = selectedMessagesList.any { it.extractedOtp != null }
                                    )
                                    val count = selectedMessagesList.size
                                    isMessageMultiSelectMode = false
                                    selectedMessageIds = emptySet()
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("Copied $count message${if (count == 1) "" else "s"}")
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_batch_copy")
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy selected", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedMessagesList.isNotEmpty(),
                                onClick = {
                                    val formatted = ThreadInsightsAndSearchEngine.formatSelectedMessagesForShare(
                                        selectedMessages = selectedMessagesList,
                                        senderDisplay = displayHeaderTitle
                                    )
                                    isMessageMultiSelectMode = false
                                    selectedMessageIds = emptySet()
                                    onForwardMessage(formatted)
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_batch_forward")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Forward selected", modifier = Modifier.size(20.dp))
                            }
                            IconButton(
                                enabled = selectedMessagesList.isNotEmpty(),
                                onClick = {
                                    val ids = selectedMessagesList.map { it.id }
                                    if (onStarMultipleMessages != null) {
                                        onStarMultipleMessages(ids)
                                    } else {
                                        ids.forEach { id ->
                                            if (id !in starredMessageIds) onToggleStarMessage(id)
                                        }
                                    }
                                    isMessageMultiSelectMode = false
                                    selectedMessageIds = emptySet()
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("Starred ${ids.size} message${if (ids.size == 1) "" else "s"}")
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_batch_star")
                            ) {
                                Icon(Icons.Outlined.StarOutline, contentDescription = "Star selected", modifier = Modifier.size(20.dp))
                            }
                            val selectedIncomingIds = selectedMessagesList.filter { it.isIncoming }.map { it.id }
                            if (selectedIncomingIds.isNotEmpty() && (onMarkMessagesUnread != null || onMarkMessageUnread != null)) {
                                IconButton(
                                    onClick = {
                                        suppressAutoMarkRead = true
                                        isMessageMultiSelectMode = false
                                        selectedMessageIds = emptySet()
                                        if (onMarkMessagesUnread != null) {
                                            onMarkMessagesUnread(selectedIncomingIds) { count ->
                                                if (count <= 0 && messages.none { it.isIncoming && !it.isRead }) {
                                                    suppressAutoMarkRead = false
                                                }
                                                scope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    snackbarHostState.showSnackbar(
                                                        if (count > 0) "Marked $count message${if (count == 1) "" else "s"} as unread"
                                                        else "No incoming messages to mark unread"
                                                    )
                                                }
                                            }
                                        } else if (onMarkMessageUnread != null) {
                                            selectedIncomingIds.forEach { id -> onMarkMessageUnread(id) {} }
                                            scope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                snackbarHostState.showSnackbar("Marked ${selectedIncomingIds.size} message${if (selectedIncomingIds.size == 1) "" else "s"} as unread")
                                            }
                                        }
                                    },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("thread_batch_mark_unread")
                                ) {
                                    Icon(Icons.Outlined.MarkEmailUnread, contentDescription = "Mark selected unread", modifier = Modifier.size(20.dp))
                                }
                            }
                            if (selectedExpensePackSummary != null) {
                                IconButton(
                                    onClick = {
                                        val splitText = ExpensePackAndSplitEngine.formatSplitSmsText(selectedExpensePackSummary)
                                        isMessageMultiSelectMode = false
                                        selectedMessageIds = emptySet()
                                        onForwardMessage(splitText)
                                    },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("thread_batch_pack_split")
                                ) {
                                    Icon(Icons.Outlined.ReceiptLong, contentDescription = "Expense pack & split", modifier = Modifier.size(20.dp))
                                }
                            }
                            IconButton(
                                enabled = selectedMessagesList.isNotEmpty(),
                                onClick = {
                                    val ids = selectedMessagesList.map { it.id }
                                    if (onDeleteMultipleMessages != null) {
                                        onDeleteMultipleMessages(ids)
                                    } else {
                                        ids.forEach { onDeleteSingleMessage(it) }
                                    }
                                    isMessageMultiSelectMode = false
                                    selectedMessageIds = emptySet()
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("Moved ${ids.size} message${if (ids.size == 1) "" else "s"} to Trash")
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_batch_delete")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete selected", modifier = Modifier.size(20.dp))
                            }
                        },
                        modifier = Modifier.testTag("thread_multi_select_bar")
                    )
                } else {
                    TopAppBar(
                        expandedHeight = twoLineTopAppBarHeight(),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("thread_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    title = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = displayHeaderTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (isRcsBusinessThread) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Filled.Verified,
                                        contentDescription = "Verified RCS business",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .testTag("thread_header_rbm_badge")
                                    )
                                } else if (registeredSenderLabel != null) {
                                    // TRAI-registered header (VM-HDFCBK-T): only registered businesses can send these.
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Outlined.VerifiedUser,
                                        contentDescription = registeredSenderLabel,
                                        tint = MaterialTheme.colorScheme.tertiary,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .testTag("thread_header_dlt_badge")
                                    )
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CategoryBadgePill(category = currentCategory)
                                if (groupRecipients.size > 1) {
                                    Text(
                                        text = "${groupRecipients.size} participants",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("thread_group_participants_label")
                                    )
                                } else if (effectiveNickname != null) {
                                    Text(
                                        text = senderTitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("thread_detail_nickname_subtitle")
                                    )
                                } else if (latestMessage?.contactName != null || formattedAddress != rawAddress) {
                                    Text(
                                        text = rawAddress,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("thread_header_address_subtitle")
                                    )
                                }
                                if (isVipSender) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.testTag("thread_detail_vip_badge")
                                    ) {
                                        Text(
                                            text = "VIP",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isLockedInVault) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.testTag("thread_detail_locked_badge")
                                    ) {
                                        Text(
                                            text = "Vault",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isBlockedSender) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.testTag("thread_detail_blocked_badge")
                                    ) {
                                        Text(
                                            text = "Blocked",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (isMuted) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.testTag("thread_detail_muted_badge")
                                    ) {
                                        Text(
                                            text = "Muted",
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    },
                    actions = {
                        // Person chats add Call + WhatsApp. On a phone, six 36dp icons left a 360dp screen ~90dp for
                        // the contact's name (nothing at large font sizes), so the two least-used actions move into
                        // the ⋮ menu there; business and group chats and tablets keep them as icons.
                        val foldSecondaryActions = isNumericDirectThread &&
                            LocalConfiguration.current.screenWidthDp < 600
                        val markThreadReadNow: () -> Unit = {
                            suppressAutoMarkRead = false
                            onMarkThreadRead(threadKey)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Conversation marked as read")
                            }
                        }
                        if (isNumericDirectThread) {
                            IconButton(
                                onClick = {
                                    if (!AppIntegrationHelper.launchDirectPhoneDialer(context, rawAddress)) {
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar("No dialer app available")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_header_call_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Call,
                                    contentDescription = "Call sender",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    if (!AppIntegrationHelper.launchDirectWhatsAppChat(context, rawAddress)) {
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar("WhatsApp is not installed")
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_header_whatsapp_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.Chat,
                                    contentDescription = "Open in WhatsApp",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (!foldSecondaryActions) {
                            IconButton(
                                onClick = markThreadReadNow,
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_mark_read_action")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MarkEmailRead,
                                    contentDescription = "Mark as read",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = { showMoveSheet = true },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_move_category_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DriveFileMove,
                                    contentDescription = "Move sender category",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                onToggleArchive(threadKey, !isArchived)
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        if (!isArchived) "Conversation archived" else "Conversation unarchived"
                                    )
                                }
                            },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("thread_archive_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive,
                                contentDescription = if (isArchived) "Unarchive" else "Archive",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Box {
                            IconButton(
                                onClick = { moreMenuExpanded = true },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_more_options_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.MoreVert,
                                    contentDescription = "More thread options",
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            DropdownMenu(
                                expanded = moreMenuExpanded,
                                onDismissRequest = { moreMenuExpanded = false },
                                modifier = Modifier.semantics { testTagsAsResourceId = true }
                            ) {
                                if (foldSecondaryActions) {
                                    DropdownMenuItem(
                                        text = { Text("Mark as read") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.MarkEmailRead, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            markThreadReadNow()
                                        },
                                        modifier = Modifier.testTag("thread_menu_mark_read_action")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Move sender category") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.DriveFileMove, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            showMoveSheet = true
                                        },
                                        modifier = Modifier.testTag("thread_menu_move_category_action")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Search in conversation") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Search, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        isInThreadSearchOpen = true
                                    },
                                    modifier = Modifier.testTag("thread_search_action")
                                )
                                if (onMarkThreadUnread != null) {
                                    DropdownMenuItem(
                                        text = { Text("Mark conversation as unread") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.MarkEmailUnread, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            suppressAutoMarkRead = true
                                            onMarkThreadUnread(threadKey) { marked ->
                                                if (marked) {
                                                    onNotifyTransientMessage?.invoke("Conversation marked as unread")
                                                    onBack()
                                                } else {
                                                    if (messages.none { it.isIncoming && !it.isRead }) {
                                                        suppressAutoMarkRead = false
                                                    }
                                                    scope.launch {
                                                        snackbarHostState.currentSnackbarData?.dismiss()
                                                        snackbarHostState.showSnackbar("No incoming messages to mark unread")
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.testTag("thread_mark_unread_action")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Jump to date") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.CalendarToday, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        showJumpToDateDialog = true
                                    },
                                    modifier = Modifier.testTag("thread_jump_date_action")
                                )
                                DropdownMenuItem(
                                    text = { Text("Thread info & media") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Info, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        showInfoDrawerDialog = true
                                    },
                                    modifier = Modifier.testTag("thread_info_drawer_action")
                                )
                                DropdownMenuItem(
                                    text = { Text("Select messages") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.CheckBox, contentDescription = null)
                                    },
                                    enabled = messages.isNotEmpty(),
                                    onClick = {
                                        moreMenuExpanded = false
                                        isMessageMultiSelectMode = true
                                        selectedMessageIds = emptySet()
                                    },
                                    modifier = Modifier.testTag("thread_multi_select_action")
                                )
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text(if (isPinned) "Unpin conversation" else "Pin conversation") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onTogglePin()
                                    },
                                    modifier = Modifier.testTag("thread_pin_toggle_button")
                                )
                                DropdownMenuItem(
                                    text = { Text("Edit Nickname") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Edit, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        showNicknameDialog = true
                                    },
                                    modifier = Modifier.testTag("thread_edit_nickname_action")
                                )
                                DropdownMenuItem(
                                    text = { Text(if (isMuted) "Unmute notifications" else "Mute notifications") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isMuted) Icons.Outlined.NotificationsActive else Icons.Outlined.NotificationsOff,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onToggleMute()
                                    },
                                    modifier = Modifier.testTag("thread_mute_toggle_action")
                                )
                                if (latestMessage?.contactName == null && messages.any { it.isIncoming }) {
                                    DropdownMenuItem(
                                        text = { Text("Report fraud") },
                                        leadingIcon = { Icon(Icons.Outlined.Security, contentDescription = null) },
                                        onClick = {
                                            moreMenuExpanded = false
                                            showReportFraudDialog = true
                                        },
                                        modifier = Modifier.testTag("thread_report_fraud_action")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Add to home screen") },
                                    leadingIcon = { Icon(Icons.Outlined.AddToHomeScreen, contentDescription = null) },
                                    onClick = {
                                        moreMenuExpanded = false
                                        val requested = ConversationShortcuts.requestPinConversation(context, threadKey, displayHeaderTitle)
                                        if (!requested) {
                                            scope.launch { snackbarHostState.showSnackbar("Your home screen app doesn't support pinned shortcuts") }
                                        }
                                    },
                                    modifier = Modifier.testTag("thread_pin_home_action")
                                )
                                if (onSavePrivateNote != null) {
                                    DropdownMenuItem(
                                        text = { Text(if (privateNote.isNullOrBlank()) "Add private note" else "Edit private note") },
                                        leadingIcon = { Icon(Icons.Outlined.StickyNote2, contentDescription = null) },
                                        onClick = {
                                            moreMenuExpanded = false
                                            showPrivateNoteDialog = true
                                        },
                                        modifier = Modifier.testTag("thread_private_note_action")
                                    )
                                }
                                if (!isMuted && onMuteUntil != null) {
                                    DropdownMenuItem(
                                        text = { Text("Mute for a while…") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.NotificationsPaused, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            showTimedMuteDialog = true
                                        },
                                        modifier = Modifier.testTag("thread_mute_for_while_action")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (isVipSender) "Remove VIP status" else "Mark as VIP (bypasses Quiet Hours)") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (isVipSender) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onToggleVipSender()
                                    },
                                    modifier = Modifier.testTag("thread_vip_toggle_action")
                                )
                                if (isVipSender && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    DropdownMenuItem(
                                        text = { Text("Customize VIP tone") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Tune, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            val channelId = SmsNotificationHelper.vipChannelIdFor(threadKey)
                                            val intent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                                                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                                putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            try {
                                                context.startActivity(intent)
                                            } catch (_: ActivityNotFoundException) {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("Open Android App Notifications to customize this VIP tone.")
                                                }
                                            }
                                        },
                                        modifier = Modifier.testTag("thread_vip_tone_action")
                                    )
                                }
                                val effectiveLockMode = conversationLockMode
                                DropdownMenuItem(
                                    text = {
                                        Text(if (effectiveLockMode != null) "Remove lock" else "Lock conversation...")
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (effectiveLockMode != null) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        if (effectiveLockMode != null) {
                                            if (onSetConversationLockMode != null) {
                                                onSetConversationLockMode(null)
                                            } else {
                                                onToggleLockInVault()
                                            }
                                        } else {
                                            if (onSetConversationLockMode != null) {
                                                showLockModeDialog = true
                                            } else {
                                                onToggleLockInVault()
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("thread_lock_vault_action")
                                )
                                if (effectiveLockMode != null && onSetConversationLockMode != null) {
                                    val nextMode = if (effectiveLockMode == ChatLockMode.IN_INBOX) {
                                        ChatLockMode.HIDDEN_VAULT
                                    } else {
                                        ChatLockMode.IN_INBOX
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (nextMode == ChatLockMode.HIDDEN_VAULT) {
                                                    "Move to Hidden Vault"
                                                } else {
                                                    "Show locked in Inbox"
                                                }
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (nextMode == ChatLockMode.HIDDEN_VAULT) {
                                                    Icons.Outlined.VisibilityOff
                                                } else {
                                                    Icons.Outlined.Lock
                                                },
                                                contentDescription = null
                                            )
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            onSetConversationLockMode(nextMode)
                                        },
                                        modifier = Modifier.testTag("thread_switch_lock_mode_action")
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(if (isBlockedSender) "Unblock sender" else "Block sender") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Block, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        onToggleBlockSender()
                                    },
                                    modifier = Modifier.testTag("thread_block_sender_action")
                                )
                                DropdownMenuItem(
                                    text = { Text("Export Conversation") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Download, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        showExportDialog = true
                                    },
                                    modifier = Modifier.testTag("thread_export_action")
                                )
                                DropdownMenuItem(
                                    text = { Text("Start Google Meet / Video Call") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Videocam, contentDescription = null)
                                    },
                                    onClick = {
                                        moreMenuExpanded = false
                                        if (!AppIntegrationHelper.launchStartGoogleMeet(context)) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar("No video calling app available")
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("thread_start_meet_action")
                                )
                                if (AppIntegrationHelper.isCallableSender(rawAddress, groupRecipients)) {
                                    DropdownMenuItem(
                                        text = { Text("Call Sender") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.Call, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            if (!AppIntegrationHelper.launchDialer(context, rawAddress)) {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("No phone dialer app available")
                                                }
                                            }
                                        },
                                        modifier = Modifier.testTag("thread_dial_sender_action")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to Contacts") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.PersonAdd, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            if (AppIntegrationHelper.launchInsertContact(
                                                    context = context,
                                                    phone = rawAddress,
                                                    name = effectiveNickname ?: resolvedContactName ?: suggestedUnknownContact?.displayName,
                                                    organization = suggestedUnknownContact?.organization
                                                )
                                            ) {
                                                refreshContactsOnResume = true
                                            } else {
                                                scope.launch {
                                                    snackbarHostState.showSnackbar("No contacts app available")
                                                }
                                            }
                                        },
                                        modifier = Modifier.testTag("thread_add_contact_action")
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to existing contact") },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.PersonAddAlt, contentDescription = null)
                                        },
                                        onClick = {
                                            moreMenuExpanded = false
                                            if (AppIntegrationHelper.launchAddToExistingContact(context, rawAddress)) {
                                                refreshContactsOnResume = true
                                            } else {
                                                scope.launch { snackbarHostState.showSnackbar("No contacts app available") }
                                            }
                                        },
                                        modifier = Modifier.testTag("thread_add_existing_contact_action")
                                    )
                                }
                                if (onDeleteConversation != null) {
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
                                            moreMenuExpanded = false
                                            onDeleteConversation(threadKey)
                                            if (!didInvokeBack) {
                                                didInvokeBack = true
                                                onBack()
                                            }
                                        },
                                        modifier = Modifier.testTag("thread_delete_conversation_action")
                                    )
                                }
                            }
                        }
                    }
                )
                }
                if (isInThreadSearchOpen && !isMessageMultiSelectMode) {
                    ThreadInSearchBar(
                        query = inThreadSearchQuery,
                        matchCount = inThreadSearchMatchIndices.size,
                        activeMatchIndex = clampedSearchCursor,
                        onQueryChange = { inThreadSearchQuery = it },
                        onPreviousMatch = {
                            if (inThreadSearchMatchIndices.isNotEmpty()) {
                                val prev = if (clampedSearchCursor > 0) clampedSearchCursor - 1 else inThreadSearchMatchIndices.lastIndex
                                activeSearchMatchCursor = prev
                                messages.getOrNull(inThreadSearchMatchIndices[prev])?.id?.let(::scrollToMessageById)
                            }
                        },
                        onNextMatch = {
                            if (inThreadSearchMatchIndices.isNotEmpty()) {
                                val next = (clampedSearchCursor + 1) % inThreadSearchMatchIndices.size
                                activeSearchMatchCursor = next
                                messages.getOrNull(inThreadSearchMatchIndices[next])?.id?.let(::scrollToMessageById)
                            }
                        },
                        onClose = {
                            isInThreadSearchOpen = false
                            inThreadSearchQuery = ""
                        }
                    )
                }
                if (isReadingAloud) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)),
                        shadowElevation = 2.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("tts_reading_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.16f))
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.VolumeUp,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Reading SMS aloud",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (readingPreviewText.isNotBlank()) {
                                    Text(
                                        text = readingPreviewText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Surface(
                                onClick = {
                                    ttsPlaybackRate = ttsSpeaker.cycleSpeechRate()
                                },
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.testTag("tts_speed_button")
                            ) {
                                Text(
                                    text = OfflineSmsTtsSpeaker.formatSpeechRateLabel(ttsPlaybackRate),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                            Button(
                                onClick = { ttsSpeaker.stop() },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .heightIn(min = 34.dp)
                                    .testTag("tts_stop_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Stop,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.stop_reading_action),
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
                if (activeContactSuggestion != null && !isMessageMultiSelectMode) {
                    SuggestedContactNameBanner(
                        suggestion = activeContactSuggestion,
                        phoneNumber = formattedAddress,
                        onSaveToContacts = {
                            if (AppIntegrationHelper.launchInsertContact(
                                    context = context,
                                    phone = rawAddress,
                                    name = activeContactSuggestion.displayName,
                                    organization = activeContactSuggestion.organization
                                )
                            ) {
                                refreshContactsOnResume = true
                            } else {
                                scope.launch {
                                    snackbarHostState.showSnackbar("No contacts app available")
                                }
                            }
                        },
                        onSetNickname = {
                            val label = if (!activeContactSuggestion.organization.isNullOrBlank()) {
                                "${activeContactSuggestion.displayName} (${activeContactSuggestion.organization})"
                            } else {
                                activeContactSuggestion.displayName
                            }
                            onSetSenderNickname(label)
                            dismissedContactSuggestion = true
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Nickname set to $label")
                            }
                        },
                        onDismiss = { dismissedContactSuggestion = true },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                if (pinnedMessages.isNotEmpty() && !isMessageMultiSelectMode) {
                    PinnedMessagesBanner(
                        pinnedMessages = pinnedMessages,
                        onJumpToMessage = { targetMsgId ->
                            val idx = findDisplayIndexForMessageId(targetMsgId)
                            if (idx >= 0) {
                                scope.launch {
                                    listState.animateScrollToItem(headerItemCount + idx)
                                }
                            }
                        },
                        onUnpinMessage = { targetMsgId ->
                            onTogglePinMessage(targetMsgId)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Message unpinned")
                            }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                privateNote?.takeIf { it.isNotBlank() && onSavePrivateNote != null }?.let { note ->
                    Surface(
                        onClick = { showPrivateNoteDialog = true },
                        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f),
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("thread_private_note_banner")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.StickyNote2,
                                contentDescription = "Private note",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = note,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            ) {
                if (canReply) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                    ) {
                        replyTarget?.let { target ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .testTag("reply_context_banner")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Reply,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "Replying to ${if (target.isIncoming) (target.contactName ?: target.rawAddress) else "You"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                            ),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    quoteDialogIncludeNoQuote = true
                                                    replyQuoteDialogTargetId = target.id
                                                }
                                                .testTag("reply_quote_mode_chip")
                                        ) {
                                            Text(
                                                text = activeReplyQuoteMode.shortLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = ReplyQuoteFormatter.extractDisplayBody(resolveActionableMessageText(target)),
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = dismissReplyTarget,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(36.dp)
                                        .testTag("cancel_reply_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "Cancel reply",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }

                        PendingAttachmentsStrip(
                            attachments = pendingAttachments,
                            onRemoveAt = { idx ->
                                if (idx in pendingAttachments.indices) {
                                    pendingAttachments.removeAt(idx)
                                }
                            },
                            modifier = Modifier.testTag("thread_pending_attachments_strip")
                        )

                        val isStagingMmsReply = pendingAttachments.isNotEmpty() ||
                            mmsSubject.isNotBlank() ||
                            groupRecipients.size > 1
                        if (carrierMmsStatus != null && !carrierMmsStatus.isSupported && isStagingMmsReply) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("thread_mms_carrier_unsupported_banner")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = carrierMmsStatus.userReason ?: "Your carrier does not support carrier MMS",
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (showSubjectInput) {
                            OutlinedTextField(
                                value = mmsSubject,
                                onValueChange = { mmsSubject = it },
                                singleLine = true,
                                label = { Text(stringResource(R.string.mms_subject_label)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("thread_mms_subject_input")
                            )
                        }

                        if (activeSimSlots.size >= 2) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                SimSelectorPill(
                                    simSlots = activeSimSlots,
                                    selectedSubscriptionId = selectedSubscriptionId,
                                    onSelectSubscription = onSelectSubscriptionId
                                )
                            }
                        }

                        // Reply suggestions for the latest received message (person chats only); tapping one puts it in
                        // the message box, so the user still taps Send.
                        val suggestionSource = remember(messages) {
                            messages.lastOrNull()?.takeIf { it.isIncoming && it.category == SmsCategory.PERSONAL }
                        }
                        // A suggestion that is already one of the user's quick-reply templates (shown in the row
                        // below) isn't repeated.
                        val replySuggestions = remember(suggestionSource?.id, suggestionSource?.body, quickReplyTemplates) {
                            val templates = quickReplyTemplates.map { it.trim().lowercase() }.toSet()
                            suggestionSource?.let { ReplySuggestionEngine.suggest(it.body) }.orEmpty()
                                .filterNot { it.trim().lowercase() in templates }
                        }
                        if (replySuggestions.isNotEmpty() && replyText.isEmpty() && replyTarget == null) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reply_suggestion_strip")
                            ) {
                                itemsIndexed(replySuggestions) { index, suggestion ->
                                    Surface(
                                        onClick = {
                                            replyText = suggestion
                                            scope.launch {
                                                runCatching { replyInputFocusRequester.requestFocus() }
                                            }
                                        },
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.testTag("reply_suggestion_chip_$index")
                                    ) {
                                        Text(
                                            text = suggestion,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // "Running late…" rides in the quick-reply row (no extra row above the message box).
                        val showRunningLate = canReply && groupRecipients.size <= 1
                        if (quickReplyTemplates.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quick_reply_strip")
                            ) {
                                if (showRunningLate) {
                                    item(key = "running_late") {
                                        var runningLateMenu by remember { mutableStateOf(false) }
                                        Box {
                                            Surface(
                                                onClick = { runningLateMenu = true },
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                shape = RoundedCornerShape(16.dp),
                                                modifier = Modifier.testTag("running_late_chip")
                                            ) {
                                                Text(
                                                    text = "Running late…",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = runningLateMenu,
                                                onDismissRequest = { runningLateMenu = false }
                                            ) {
                                                listOf(5, 10, 15, 30).forEach { minutes ->
                                                    DropdownMenuItem(
                                                        text = { Text("$minutes minutes") },
                                                        onClick = {
                                                            runningLateMenu = false
                                                            replyText = "Running about $minutes minutes late, sorry!"
                                                            scope.launch {
                                                                runCatching { replyInputFocusRequester.requestFocus() }
                                                            }
                                                        },
                                                        modifier = Modifier.testTag("running_late_$minutes")
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                itemsIndexed(quickReplyTemplates) { index, template ->
                                    Surface(
                                        onClick = {
                                            replyText = template
                                            scope.launch {
                                                runCatching { replyInputFocusRequester.requestFocus() }
                                            }
                                        },
                                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
                                        modifier = Modifier.testTag("quick_reply_chip_$index")
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                        ) {
                                            Text(
                                                text = template,
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 180.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            IconButton(
                                                onClick = {
                                                    val outgoing = template.trim()
                                                    // The tiny send icon gives no immediate feedback; ignore a second
                                                    // tap within 1 s so a double tap doesn't send the template twice.
                                                    val tapAt = SystemClock.elapsedRealtime()
                                                    val lastTapAt = lastQuickReplySendAtMs
                                                    if (lastTapAt != null && tapAt - lastTapAt < 1_000L) return@IconButton
                                                    lastQuickReplySendAtMs = tapAt
                                                    if (outgoing.isNotEmpty()) {
                                                        val wireOutgoing = formatReplyForSend(outgoing)
                                                        val targetRecipients = if (groupRecipients.size > 1) groupRecipients else listOf(rawAddress)
                                                        val quoteId = replyTarget?.id
                                                        replyTargetId = null
                                                        if (replyText.isEmpty()) {
                                                            keyboardController?.hide()
                                                        }
                                                        val onQuickSendComplete: (Result<String>) -> Unit = { res ->
                                                            if (res.isFailure) {
                                                                scope.launch {
                                                                    snackbarHostState.showSnackbar(
                                                                        res.exceptionOrNull()?.message ?: "Unable to send message"
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        if (targetRecipients.size > 1 && onSendMmsReply != null) {
                                                            onSendMmsReply(targetRecipients, wireOutgoing, null, emptyList(), quoteId, onQuickSendComplete)
                                                        } else if (quoteId != null && onSendReplyWithQuote != null) {
                                                            onSendReplyWithQuote(rawAddress, wireOutgoing, quoteId, onQuickSendComplete)
                                                        } else {
                                                            onSendReply(rawAddress, wireOutgoing, onQuickSendComplete)
                                                        }
                                                    }
                                                },
                                                modifier = Modifier
                                                    .size(26.dp)
                                                    .testTag("quick_reply_send_$index")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                                    contentDescription = "Send quick reply",
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        pendingUndoSend?.let { staged ->
                            Surface(
                                color = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                                    .testTag("undo_send_bar")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 16.dp, end = 4.dp)
                                ) {
                                    Text(
                                        text = if (staged.preview.isBlank()) "Sending…" else "Sending “${staged.preview}”",
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = {
                                            pendingUndoSend = null
                                            staged.restore()
                                        },
                                        colors = ButtonDefaults.textButtonColors(
                                            contentColor = MaterialTheme.colorScheme.inversePrimary
                                        ),
                                        modifier = Modifier.testTag("undo_send_button")
                                    ) {
                                        Text("Undo", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        val effectiveSmsPayload = remember(replyText, replyTarget?.body, activeReplyQuoteMode) {
                            val trimmed = replyText.trim()
                            if (replyTarget != null && activeReplyQuoteMode != ReplyQuoteMode.NONE) {
                                val prefix = ReplyQuoteFormatter.buildQuotePrefix(
                                    originalMessageBody = replyTarget.body,
                                    mode = activeReplyQuoteMode
                                )
                                if (prefix.isNotEmpty()) "$prefix$trimmed" else replyText
                            } else {
                                replyText
                            }
                        }
                        if (!isStagingMmsReply && effectiveSmsPayload.isNotEmpty()) {
                            val segmentMetrics = remember(effectiveSmsPayload) {
                                ReplyQuoteFormatter.calculateSmsSegments(effectiveSmsPayload)
                            }
                            val quoteSuffix = when {
                                replyTarget == null -> ""
                                activeReplyQuoteMode == ReplyQuoteMode.PARTIAL -> " • includes partial quote"
                                activeReplyQuoteMode == ReplyQuoteMode.FULL -> " • includes full quote"
                                else -> ""
                            }
                            // Emoji (and Indian scripts) switch the SMS to Unicode: 70 characters per part instead of 160,
                            // so a long message can cost 2-3x more. Say so, and offer to drop just the emoji.
                            val canSaveByRemovingEmoji = remember(replyText, segmentMetrics.isUnicode) {
                                segmentMetrics.isUnicode && ReplyQuoteFormatter.containsEmoji(replyText)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "${segmentMetrics.charCount} chars • ${segmentMetrics.segmentCount} SMS$quoteSuffix" +
                                        if (segmentMetrics.isUnicode) " • Unicode: 70 per SMS" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (segmentMetrics.isUnicode && segmentMetrics.segmentCount > 1) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("thread_sms_segment_counter")
                                )
                                if (canSaveByRemovingEmoji) {
                                    TextButton(
                                        onClick = { replyText = ReplyQuoteFormatter.stripEmoji(replyText) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.testTag("thread_remove_emoji_button")
                                    ) {
                                        Text(
                                            text = "Remove emoji",
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                        ) {
                            IconButton(
                                onClick = { showAttachmentSheet = true },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("thread_attach_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AddCircleOutline,
                                    contentDescription = "Attach media or file",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { showSubjectInput = !showSubjectInput },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("thread_toggle_subject_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Subject,
                                    contentDescription = "Toggle MMS subject",
                                    tint = if (showSubjectInput) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            val canSend = replyText.isNotBlank() ||
                                pendingAttachments.isNotEmpty() ||
                                mmsSubject.isNotBlank()
                            OutlinedTextField(
                                value = replyText,
                                onValueChange = { replyText = it },
                                textStyle = smsMessageBodyStyle(
                                    MaterialTheme.typography.bodyLarge,
                                    smsTextPrefs.fontSize,
                                    smsTextPrefs.bold
                                ),
                                placeholder = {
                                    Text(
                                        text = stringResource(R.string.reply_placeholder),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                maxLines = 4,
                                shape = RoundedCornerShape(24.dp),
                                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                    unfocusedBorderColor = Color.Transparent
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(replyInputFocusRequester)
                                    .testTag("thread_reply_input")
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            IconButton(
                                onClick = {
                                    val outgoing = replyText.trim()
                                    val wireOutgoing = if (outgoing.isNotEmpty()) formatReplyForSend(outgoing) else outgoing
                                    val subject = mmsSubject.trim().takeIf { it.isNotEmpty() }
                                    val quoteId = replyTarget?.id
                                    val stagedAtts = pendingAttachments.toList()
                                    val targetRecipients = if (groupRecipients.size > 1) {
                                        groupRecipients
                                    } else {
                                        listOf(rawAddress)
                                    }
                                    val isMmsSend = stagedAtts.isNotEmpty() ||
                                        subject != null ||
                                        targetRecipients.size > 1

                                    if (!canSend) return@IconButton

                                    val restoreText = replyText
                                    val restoreSubject = mmsSubject
                                    replyText = ""
                                    mmsSubject = ""
                                    showSubjectInput = false
                                    replyTargetId = null
                                    pendingAttachments.clear()
                                    keyboardController?.hide()
                                    val restoreDraft: () -> Unit = {
                                        replyText = restoreText
                                        mmsSubject = restoreSubject
                                        showSubjectInput = restoreSubject.isNotBlank()
                                        replyTargetId = quoteId
                                        pendingAttachments.addAll(stagedAtts)
                                    }

                                    val onSendComplete: (Result<String>) -> Unit = { res ->
                                        if (res.isFailure) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    res.exceptionOrNull()?.message ?: "Unable to send message"
                                                )
                                            }
                                        }
                                    }

                                    val dispatchSend: () -> Unit = {
                                        if (isMmsSend && onSendMmsReply != null) {
                                            onSendMmsReply(
                                                targetRecipients,
                                                wireOutgoing,
                                                subject,
                                                stagedAtts,
                                                quoteId,
                                                onSendComplete
                                            )
                                        } else if (quoteId != null && onSendReplyWithQuote != null) {
                                            onSendReplyWithQuote(rawAddress, wireOutgoing, quoteId, onSendComplete)
                                        } else {
                                            onSendReply(rawAddress, wireOutgoing, onSendComplete)
                                        }
                                    }
                                    requestGuardedSend(outgoing, dispatchSend, restoreDraft)
                                },
                                enabled = canSend,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("thread_send_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = stringResource(R.string.send_sms_cd)
                                )
                            }
                        }
                    }
                } else if (messages.isNotEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        if (isRcsBusinessThread) {
                            Text(
                                text = "RCS for Business chat ($formattedAddress) — live RCS replies require carrier/Google RCS network access.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.testTag("rcs_business_readonly_footer")
                            )
                        } else {
                            Text(
                                text = "One-way alphanumeric sender header ($rawAddress) — replies are not supported by carrier.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
        ) {
            val bubbleMaxWidth = (maxWidth * 0.85f).coerceIn(240.dp, 420.dp)
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    // Two-finger pinch zooms message text in this chat only (one finger still scrolls normally).
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.changes.count { it.pressed } >= 2) {
                                    val zoom = event.calculateZoom()
                                    if (zoom != 1f) {
                                        messageTextZoom = (messageTextZoom * zoom).coerceIn(
                                            MIN_MESSAGE_TEXT_ZOOM,
                                            MAX_MESSAGE_TEXT_ZOOM
                                        )
                                    }
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    }
                    .testTag("thread_messages_list")
            ) {
            if (flaggedAssessments.isNotEmpty()) {
                item(key = "scam_shield_banner") {
                    ScamShieldBanner(
                        assessments = flaggedAssessments,
                        onReportFraud = { showReportFraudDialog = true }
                    )
                }
            }
            if (threadReminders.isNotEmpty()) {
                item(key = "thread_active_reminders_banner") {
                    ThreadActiveRemindersBanner(
                        reminders = threadReminders,
                        onJumpToMessage = { targetMsgId -> scrollToMessageById(targetMsgId) },
                        onSnooze15m = { remId ->
                            onSnoozeSmsReminder(remId, 15)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Snoozed for 15 minutes")
                            }
                        },
                        onMarkDone = { remId ->
                            onCompleteSmsReminder(remId)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Reminder marked done")
                            }
                        }
                    )
                }
            }
            if (isRcsBusinessThread) {
                item(key = "rcs_business_chat_banner") {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rcs_business_chat_banner")
                    ) {
                        Text(
                            text = stringResource(R.string.rcs_business_chat_banner),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
            items(
                items = displayedMessageRows,
                key = { it.first.id }
            ) { (msg, collapsedGroup) ->
                val isIncoming = msg.isIncoming
                val attachments = attachmentsByMessageId[msg.id].orEmpty()
                val inlineRbmPayload = remember(attachments) {
                    attachments.firstOrNull {
                        RcsInteropCodec.isRbmDisplayAttachmentMime(it.contentType) ||
                            it.textContent?.trimStart()?.startsWith("{") == true
                    }
                        ?.textContent
                        ?.let { RcsInteropCodec.decodeRbmPayload(it) }
                }
                val diskRbmPayload by produceState<ParsedRbmPayload?>(
                    initialValue = null,
                    msg.id,
                    attachments,
                    inlineRbmPayload
                ) {
                    if (inlineRbmPayload != null) {
                        value = null
                        return@produceState
                    }
                    value = withContext(Dispatchers.IO) {
                        val candidate = attachments.firstOrNull { att ->
                            !att.localFilePath.isNullOrBlank() && (
                                RcsInteropCodec.isRbmJsonContentType(att.contentType) ||
                                    att.contentType.equals("application/octet-stream", ignoreCase = true) ||
                                    att.fileName?.endsWith(".json", ignoreCase = true) == true
                                )
                        }
                        val path = candidate?.localFilePath ?: return@withContext null
                        val file = File(path)
                        if (!file.exists() || file.length() <= 0L || file.length() > 262_144L) {
                            return@withContext null
                        }
                        runCatching {
                            val raw = file.readText(Charsets.UTF_8)
                            if (raw.trimStart().startsWith("{")) {
                                RcsInteropCodec.decodeRbmPayload(raw)
                            } else {
                                null
                            }
                        }.getOrNull()
                    }
                }
                val imageAttachments = remember(attachments) {
                    attachments.filter { it.contentType.startsWith("image/", ignoreCase = true) }
                }
                val isMsgRcsBusiness = remember(msg, isRcsBusinessThread, inlineRbmPayload, diskRbmPayload) {
                    isRcsBusinessThread ||
                        msg.transportType == "RCS" ||
                        PhoneAndSenderNormalizer.isRbmAgentAddress(msg.rawAddress) ||
                        inlineRbmPayload != null ||
                        diskRbmPayload != null
                }
                val rbmPayload = inlineRbmPayload
                    ?: diskRbmPayload
                    ?: remember(msg.body, imageAttachments.size, isMsgRcsBusiness) {
                        if (imageAttachments.size >= 2 && isMsgRcsBusiness) {
                            RcsInteropCodec.synthesizeBridgedMultiImageCarousel(msg.body, imageAttachments.size)
                        } else {
                            null
                        }
                    }
                val displayAttachments = remember(attachments, rbmPayload) {
                    if (rbmPayload != null && rbmPayload.cards.isNotEmpty()) {
                        attachments.filterNot {
                            RcsInteropCodec.isRbmDisplayAttachmentMime(it.contentType) ||
                                it.contentType.startsWith("image/", ignoreCase = true) ||
                                (diskRbmPayload != null && it.contentType.equals("application/octet-stream", ignoreCase = true))
                        }
                    } else {
                        attachments.filterNot { RcsInteropCodec.isRbmDisplayAttachmentMime(it.contentType) }
                    }
                }
                val reactions = remember(msg.reactionsJson) {
                    RcsInteropCodec.decodeReactions(msg.reactionsJson)
                }
                val hasQuoteCard = !msg.replyToSender.isNullOrBlank() || !msg.replyToSnippet.isNullOrBlank()
                val parsedQuotedSms = remember(msg.body, hasQuoteCard) {
                    if (hasQuoteCard) ReplyQuoteFormatter.parseQuotedSms(msg.body) else null
                }
                val displayMessageBody = parsedQuotedSms?.replyBody ?: msg.body
                val actionableMsg = remember(msg, displayMessageBody, rbmPayload) {
                    val rbmSummary = rbmPayload?.summaryText?.takeIf { it.isNotBlank() }
                    when {
                        displayMessageBody.isBlank() && rbmSummary != null -> msg.copy(body = rbmSummary)
                        displayMessageBody != msg.body -> msg.copy(body = displayMessageBody)
                        else -> msg
                    }
                }
                val bubbleShape = RoundedCornerShape(
                    topStart = 22.dp,
                    topEnd = 22.dp,
                    bottomStart = if (isIncoming) 6.dp else 22.dp,
                    bottomEnd = if (isIncoming) 22.dp else 6.dp
                )
                val isSelectedInMultiSelect = isMessageMultiSelectMode && (msg.id in selectedMessageIds)
                val isActiveSearchMatch = isInThreadSearchOpen && activeSearchMatchedMessageId == msg.id
                val baseBubbleBgColor = if (isDark) {
                    if (isIncoming) IphoneIncomingBubbleBgDim else IphoneOutgoingBubbleBgDim
                } else {
                    if (isIncoming) IphoneIncomingBubbleBg else IphoneOutgoingBubbleBg
                }
                val baseBubbleBorderColor = if (isIncoming) IphoneIncomingBubbleBorder else IphoneOutgoingBubbleBorder
                val bubbleBgColor = if (isSelectedInMultiSelect) MaterialTheme.colorScheme.primaryContainer else baseBubbleBgColor
                val bubbleBorderColor = if (isSelectedInMultiSelect || isActiveSearchMatch) MaterialTheme.colorScheme.primary else baseBubbleBorderColor
                // Bubbles are flat (no outline, no shadow); only a selection or search match draws a ring.
                val bubbleOutline = if (isSelectedInMultiSelect || isActiveSearchMatch) {
                    BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                } else {
                    null
                }
                Column(
                    horizontalAlignment = if (isIncoming) Alignment.Start else Alignment.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        // New messages fade in; the rest of the chat glides when one is deleted or collapses.
                        .animateItem(fadeInSpec = tween(durationMillis = 200), fadeOutSpec = null)
                ) {
                    if (msg.id in dayHeaderMessageIds) {
                        ChatDayHeader(
                            epochMillis = msg.timestampMillis,
                            modifier = Modifier.testTag("thread_day_header_${msg.id}")
                        )
                    }
                    if (isActiveSearchMatch && !isSelectedInMultiSelect) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .padding(bottom = 4.dp)
                                .testTag("thread_search_active_match_${msg.id}")
                        ) {
                            Text(
                                text = "Search match",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Surface(
                        color = bubbleBgColor,
                        contentColor = IphoneBubbleTextBlack,
                        shape = bubbleShape,
                        border = bubbleOutline,
                        modifier = Modifier
                            .widthIn(max = bubbleMaxWidth)
                            .clip(bubbleShape)
                            .combinedClickable(
                                onClick = {
                                    if (isMessageMultiSelectMode) {
                                        selectedMessageIds = if (msg.id in selectedMessageIds) {
                                            selectedMessageIds - msg.id
                                        } else {
                                            selectedMessageIds + msg.id
                                        }
                                    }
                                },
                                onDoubleClick = if (isMessageMultiSelectMode) null else {
                                    {
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onToggleStarMessage(msg.id)
                                    }
                                },
                                onLongClick = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    if (isMessageMultiSelectMode) {
                                        selectedMessageIds = selectedMessageIds + msg.id
                                    } else {
                                        actionMenuMessage = actionableMsg
                                    }
                                }
                            )
                            .pointerInput(msg.id, canReply, isMessageMultiSelectMode, density) {
                                if (!canReply || isMessageMultiSelectMode) return@pointerInput
                                val swipeThresholdPx = with(density) { 72.dp.toPx() }
                                var totalDrag = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { totalDrag = 0f },
                                    onDragCancel = { totalDrag = 0f },
                                    onDragEnd = {
                                        if (totalDrag >= swipeThresholdPx) {
                                            if (ReplyQuoteFormatter.hasQuotableText(msg.body)) {
                                                quoteDialogIncludeNoQuote = false
                                                replyQuoteDialogTargetId = msg.id
                                            } else {
                                                activateReplyTarget(msg, ReplyQuoteMode.NONE)
                                            }
                                        }
                                        totalDrag = 0f
                                    },
                                    onHorizontalDrag = { _, dragAmount ->
                                        totalDrag = (totalDrag + dragAmount).coerceAtLeast(0f)
                                    }
                                )
                            }
                            .testTag("thread_message_bubble_${msg.id}")
                    ) {
                        Box(modifier = Modifier.testTag("msg_bubble_${msg.id}")) {
                            Box(
                                modifier = Modifier.testTag(
                                    if (isIncoming) "msg_bubble_incoming_${msg.id}"
                                    else "msg_bubble_outgoing_${msg.id}"
                                )
                            ) {
                                CompositionLocalProvider(LocalContentColor provides IphoneBubbleTextBlack) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            if (isMergedBrandThread && isIncoming) {
                                Surface(
                                    color = IphoneBubbleSubCardBg,
                                    contentColor = IphoneBubbleMetadataDark,
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier
                                        .padding(bottom = 4.dp)
                                        .testTag("merged_sender_tag_${msg.id}")
                                ) {
                                    Text(
                                        text = msg.rawAddress,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            if (isSelectedInMultiSelect) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .padding(bottom = 4.dp)
                                        .testTag("msg_selected_indicator_${msg.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Selected message",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Selected",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            QuotedReplyPreviewCard(
                                messageId = msg.id,
                                sender = msg.replyToSender,
                                snippet = msg.replyToSnippet,
                                isIncoming = isIncoming,
                                containerColorOverride = IphoneBubbleSubCardBg,
                                contentColorOverride = IphoneBubbleTextBlack,
                                accentColorOverride = IphoneBubbleMetadataDark,
                                quotedInSms = parsedQuotedSms != null,
                                onClick = {
                                    msg.replyToMessageId?.let(::scrollToMessageById)
                                }
                            )

                            msg.mmsSubject?.takeIf { it.isNotBlank() }?.let { subj ->
                                Text(
                                    text = "Subject: $subj",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = IphoneBubbleMetadataDark,
                                    modifier = Modifier
                                        .padding(bottom = 4.dp)
                                        .testTag("mms_subject_header_${msg.id}")
                                )
                            }

                            if (msg.deliveryStatus == "PENDING_DOWNLOAD") {
                                Surface(
                                    color = IphoneBubbleSubCardBg,
                                    contentColor = IphoneBubbleTextBlack,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 6.dp)
                                        .testTag("mms_download_card_${msg.id}")
                                ) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.padding(10.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.mms_offline_notice),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = IphoneBubbleMetadataDark
                                        )
                                        OutlinedButton(
                                            onClick = { onDownloadMms(msg.id) },
                                            border = BorderStroke(1.dp, bubbleBorderColor),
                                            colors = ButtonDefaults.outlinedButtonColors(
                                                containerColor = IphoneBubbleChipBg,
                                                contentColor = IphoneBubbleTextBlack
                                            ),
                                            modifier = Modifier.testTag("download_mms_button_${msg.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Download,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(R.string.mms_download_cta))
                                        }
                                    }
                                }
                            }

                            displayAttachments.forEachIndexed { attIndex, att ->
                                MmsAttachmentBubbleContent(
                                    attachment = att,
                                    isIncoming = isIncoming,
                                    systemSmsHelper = systemSmsHelper,
                                    messageId = msg.id,
                                    attIndex = attIndex,
                                    subCardBgColor = IphoneBubbleSubCardBg,
                                    subCardContentColor = IphoneBubbleTextBlack,
                                    chipBgColor = IphoneBubbleChipBg,
                                    chipContentColor = IphoneBubbleTextBlack,
                                    borderColor = bubbleBorderColor,
                                    onSaveAttachment = if (isIncoming) {
                                        { targetAtt ->
                                            pendingSaveAttachment = targetAtt
                                            saveAttachmentLauncher.launch(targetAtt.suggestedSaveFileName())
                                        }
                                    } else null
                                )
                            }

                            if (rbmPayload != null) {
                                RbmRichCardCarousel(
                                    messageId = msg.id,
                                    payload = rbmPayload,
                                    imageAttachments = imageAttachments,
                                    isIncoming = isIncoming,
                                    cardContainerColorOverride = IphoneBubbleSubCardBg,
                                    cardContentColorOverride = IphoneBubbleTextBlack,
                                    buttonContentColorOverride = IphoneBubbleTextBlack,
                                    buttonBorderColorOverride = bubbleBorderColor,
                                    onActionClick = { action ->
                                        val feedback = launchRbmSuggestionAction(context, action)
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar(feedback)
                                        }
                                    }
                                )
                            }

                            val hasCardTextContent = rbmPayload != null &&
                                rbmPayload.cards.any { !it.title.isNullOrBlank() || !it.description.isNullOrBlank() }
                            val isRedundantPlaceholderBody = rbmPayload != null &&
                                rbmPayload.cards.isNotEmpty() &&
                                displayMessageBody.matches(Regex("^📎 \\d+ (?:Images?|Attachments?)$"))
                            val shouldRenderBodyText = when {
                                displayMessageBody.isBlank() || isRedundantPlaceholderBody -> false
                                rbmPayload == null || rbmPayload.cards.isEmpty() -> true
                                hasCardTextContent && displayMessageBody == rbmPayload.summaryText -> false
                                else -> true
                            }
                            if (shouldRenderBodyText) {
                                val highlightedBody = remember(displayMessageBody) {
                                    highlightLinkDomains(displayMessageBody)
                                }
                                Text(
                                    text = highlightedBody,
                                    color = IphoneBubbleTextBlack,
                                    style = smsMessageBodyStyle(
                                        MaterialTheme.typography.bodyLarge,
                                        smsTextPrefs.fontSize,
                                        smsTextPrefs.bold
                                    ).let { base ->
                                        if (messageTextZoom == 1f) {
                                            base
                                        } else {
                                            base.copy(
                                                fontSize = base.fontSize * messageTextZoom,
                                                lineHeight = base.lineHeight * messageTextZoom
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("thread_message_text_${msg.id}")
                                )
                            }

                            msg.extractedOtp?.let { otpCode ->
                                val otpBg = CategoryOtpBg
                                val otpFg = CategoryOtpFg
                                Spacer(modifier = Modifier.height(8.dp))
                                val otpChipShape = RoundedCornerShape(8.dp)
                                val otpExpiresAt = remember(msg.id, msg.body) {
                                    OtpDetector.expiresAtMillis(msg.body, msg.timestampMillis)
                                }
                                val otpRemaining = rememberOtpRemainingMillis(otpExpiresAt)
                                Surface(
                                    color = otpBg,
                                    contentColor = otpFg,
                                    shape = otpChipShape,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .border(1.dp, otpFg.copy(alpha = 0.45f), otpChipShape)
                                        .clip(otpChipShape)
                                        .combinedClickable(
                                            onClick = {
                                                copyOtpToClipboard(context, otpCode)
                                                if (autoClearOtpClipboard) {
                                                    OtpClipboardHelper.scheduleAutoClear(context, otpCode)
                                                }
                                                if (markOtpReadOnCopy) {
                                                    onMarkMessageRead(msg.id)
                                                }
                                                scope.launch {
                                                    snackbarHostState.showSnackbar(
                                                        context.getString(R.string.otp_copied_toast, otpCode)
                                                    )
                                                }
                                            },
                                            onLongClick = {
                                                hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                                actionMenuMessage = actionableMsg
                                            }
                                        )
                                        .testTag("bubble_copy_otp_${msg.id}")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ContentCopy,
                                            contentDescription = null, // label text is adjacent
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.copy_otp_chip, otpCode),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = JetBrainsMonoFamily,
                                                fontWeight = FontWeight.Bold
                                            )
                                        )
                                        if (otpRemaining != null) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            OtpCountdownLabel(
                                                remainingMillis = otpRemaining,
                                                color = otpFg.copy(alpha = 0.8f)
                                            )
                                        }
                                    }
                                }
                            }

                            val msgScamAssessment = scamAssessmentsByMessageId[msg.id]
                            if (msgScamAssessment != null &&
                                msgScamAssessment.isSuspicious &&
                                msgScamAssessment.detectedUrls.isNotEmpty()
                            ) {
                                Spacer(modifier = Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    msgScamAssessment.detectedUrls.forEachIndexed { idx, detectedUrl ->
                                        Surface(
                                            onClick = { pendingScamLinkUrl = detectedUrl },
                                            color = ErrorContainerRose,
                                            contentColor = ErrorCrimson,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, ErrorCrimson.copy(alpha = 0.35f)),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("scam_link_chip_${msg.id}_$idx")
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Outlined.OpenInNew,
                                                    contentDescription = "Inspect flagged link",
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    // The real destination, not the start of the URL (which a scam
                                                    // fills with a bank's name).
                                                    text = "Goes to ${linkDestinationLabel(detectedUrl)}",
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            val smartChips = remember(msg.id, msg.body, msg.category, msg.timestampMillis, msgScamAssessment?.isSuspicious) {
                                MessageInsights.chips(msg, msgScamAssessment?.isSuspicious == true)
                            }
                            if (smartChips.isNotEmpty()) {
                                // Chips already carry 48dp touch boxes; extra spacing produced ~25dp visual gaps.
                                Spacer(modifier = Modifier.height(if (msg.extractedOtp != null) 0.dp else 8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(0.dp)
                                ) {
                                    smartChips.forEachIndexed { idx, chip ->
                                        val isCalendar = chip.eventStartMillis != null
                                        val chipTag = when {
                                            chip.kind == SmartEntityKind.MEET_JOIN -> "smart_meet_chip_${msg.id}_$idx"
                                            chip.kind == SmartEntityKind.DIAL_NUMBER -> "smart_dial_chip_${msg.id}_$idx"
                                            chip.kind == SmartEntityKind.UPI_PAY -> "smart_upi_chip_${msg.id}_$idx"
                                            chip.kind == SmartEntityKind.OPEN_MAPS -> "smart_maps_chip_${msg.id}_$idx"
                                            chip.kind == SmartEntityKind.SET_ALARM -> "smart_alarm_chip_${msg.id}_$idx"
                                            chip.kind == SmartEntityKind.SET_TIMER -> "smart_timer_chip_${msg.id}_$idx"
                                            isCalendar -> "smart_calendar_chip_${msg.id}_$idx"
                                            else -> "smart_copy_chip_${msg.id}_$idx"
                                        }
                                        SmartActionChipPill(
                                            label = chip.label,
                                            isCalendar = isCalendar,
                                            iconOverride = smartChipIconOverride(chip.kind),
                                            containerColor = IphoneBubbleChipBg,
                                            contentColor = IphoneBubbleTextBlack,
                                            borderColor = bubbleBorderColor,
                                            onClick = {
                                                if (chip.requiresScamConfirmation && chip.actionUri != null) {
                                                    pendingScamChipAction = chip
                                                } else {
                                                    executeSmartActionChip(context, chip)?.let { feedback ->
                                                        scope.launch {
                                                            snackbarHostState.showSnackbar(feedback)
                                                        }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.testTag(chipTag)
                                        )
                                    }
                                }
                            }
                        }
                                }
                            }
                        }
                    }

                    if (reactions.isNotEmpty()) {
                        ReactionPillsRow(
                            messageId = msg.id,
                            reactions = reactions,
                            onToggleReaction = { emoji -> onToggleReaction(msg.id, emoji) }
                        )
                    }

                    if (activeEmojiBarMessageId == msg.id && rcsChatsEnabled) {
                        QuickEmojiReactionBar(
                            messageId = msg.id,
                            onSelectEmoji = { emoji ->
                                activeEmojiBarMessageId = null
                                onToggleReaction(msg.id, emoji)
                            }
                        )
                    }

                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 28.dp) {
                    Column(
                        horizontalAlignment = if (isIncoming) Alignment.Start else Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .padding(top = 5.dp, start = 4.dp, end = 4.dp)
                            .testTag("thread_metadata_row_${msg.id}")
                    ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            // The internal classifier source (RULE, PIPELINE, SAVED_CONTACT...) is not user-facing.
                            text = formatMessageTime(msg.timestampMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        if (!isIncoming && msg.deliveryStatus != "NONE") {
                            Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                                DeliveryStatusIndicator(
                                    messageId = msg.id,
                                    deliveryStatus = msg.deliveryStatus,
                                    onRetry = { onRetryMessage(msg.id) },
                                    onEdit = if (canReply && msg.body.isNotBlank()) {
                                        {
                                            replyText = msg.body
                                            runCatching { replyInputFocusRequester.requestFocus() }
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                        if (isReadingAloud && readingMessageId == msg.id) {
                            Surface(
                                onClick = { ttsSpeaker.stop() },
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("bubble_stop_tts_${msg.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Stop,
                                        contentDescription = null, // label text is adjacent
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Stop reading",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        if (!msg.isRead && isIncoming) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("thread_message_unread_badge_${msg.id}")
                            ) {
                                Text(
                                    text = "Unread",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                            Surface(
                                onClick = { onMarkMessageRead(msg.id) },
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("mark_message_read_${msg.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Done,
                                        contentDescription = null, // label text is adjacent
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Mark read",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (canReply) {
                            val isSelectedReplyTarget = replyTarget?.id == msg.id
                            IconButton(
                                onClick = {
                                    if (isSelectedReplyTarget) {
                                        dismissReplyTarget()
                                    } else {
                                        quoteDialogIncludeNoQuote = true
                                        replyQuoteDialogTargetId = msg.id
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .size(28.dp)
                                    .testTag("reply_msg_button_${msg.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Reply,
                                    contentDescription = "Reply to message",
                                    tint = if (isSelectedReplyTarget) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        if (rcsChatsEnabled) {
                            IconButton(
                                onClick = {
                                    activeEmojiBarMessageId =
                                        if (activeEmojiBarMessageId == msg.id) null else msg.id
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .size(28.dp)
                                    .testTag("react_msg_button_${msg.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.AddReaction,
                                    contentDescription = "React to message",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        val isMsgStarred = msg.id in starredMessageIds
                        IconButton(
                            onClick = { onToggleStarMessage(msg.id) },
                            modifier = Modifier
                                .align(Alignment.CenterVertically)
                                .size(28.dp)
                                .testTag("star_message_button_${msg.id}")
                        ) {
                            Icon(
                                imageVector = if (isMsgStarred) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = if (isMsgStarred) "Unstar message" else "Star message",
                                tint = if (isMsgStarred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        if (isIncoming && (msg.category == SmsCategory.PROMOTIONAL || msg.category == SmsCategory.UNKNOWN)) {
                            Surface(
                                onClick = { dndReportCandidate = msg },
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                contentColor = MaterialTheme.colorScheme.error,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("report_dnd_1909_${msg.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Report,
                                        contentDescription = "Report spam to 1909",
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Report DND",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (msg.category == SmsCategory.TRANSACTIONAL) {
                            Surface(
                                onClick = {
                                    val singleExport = ExportableMessage(
                                        id = msg.id,
                                        timestampMillis = msg.timestampMillis,
                                        rawAddress = msg.rawAddress,
                                        contactName = msg.contactName,
                                        nickname = effectiveNickname,
                                        category = msg.category,
                                        isIncoming = msg.isIncoming,
                                        extractedOtp = msg.extractedOtp,
                                        body = msg.body,
                                        mmsSubject = msg.mmsSubject
                                    )
                                    val copiedCount = MessageExportEngine.copyLedgerTsvToClipboard(
                                        context = context,
                                        messages = listOf(singleExport),
                                        includeHeader = false
                                    )
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            if (copiedCount > 0) "Copied ledger row to clipboard"
                                            else "No ledger fields found"
                                        )
                                    }
                                },
                                color = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("copy_ledger_row_${msg.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.TableChart,
                                        contentDescription = null, // label text is adjacent
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Copy Row",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        if (actionableMsg.body.isNotBlank() || !actionableMsg.mmsSubject.isNullOrBlank()) {
                            Surface(
                                onClick = { sendToCandidate = actionableMsg },
                                color = Color.Transparent,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("send_to_action_${msg.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.OpenInNew,
                                        contentDescription = null, // label text is adjacent
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "Send To",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                        val activeMsgReminder = remindersByMessageId[msg.id]
                        val isMsgReminderOverdue = activeMsgReminder != null &&
                            activeMsgReminder.remindAtMillis <= System.currentTimeMillis()
                        val remindPillBg = when {
                            isMsgReminderOverdue -> MaterialTheme.colorScheme.errorContainer
                            activeMsgReminder != null -> MaterialTheme.colorScheme.primaryContainer
                            else -> Color.Transparent
                        }
                        val remindPillFg = when {
                            isMsgReminderOverdue -> MaterialTheme.colorScheme.onErrorContainer
                            activeMsgReminder != null -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val remindPillLabel = if (activeMsgReminder != null) {
                            "Remind • ${SmsReminderScheduler.formatCompactPillTime(activeMsgReminder.remindAtMillis)}"
                        } else {
                            stringResource(R.string.remind_pill_label)
                        }
                        // Remind, the duplicate badge and Delete wrap as one group, so a narrow or large-font row never
                        // leaves the delete icon alone on a line of its own.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.align(Alignment.CenterVertically)
                        ) {
                            Surface(
                                onClick = { remindCandidate = actionableMsg },
                                color = remindPillBg,
                                contentColor = remindPillFg,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .testTag("remind_action_${msg.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.NotificationsActive,
                                        contentDescription = null, // label text is adjacent
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = remindPillLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (collapsedGroup != null && collapsedGroup.hasDuplicates) {
                                val isExpanded = msg.id in expandedDuplicatePrimaryIds
                                Surface(
                                    onClick = {
                                        expandedDuplicatePrimaryIds = if (isExpanded) {
                                            expandedDuplicatePrimaryIds - msg.id
                                        } else {
                                            expandedDuplicatePrimaryIds + msg.id
                                        }
                                    },
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .align(Alignment.CenterVertically)
                                        .testTag("duplicate_collapse_badge_${msg.id}")
                                ) {
                                    Text(
                                        text = if (isExpanded) {
                                            val dupCount = collapsedGroup.duplicateMessages.size
                                            "Hide $dupCount duplicate${if (dupCount == 1) "" else "s"}"
                                        } else {
                                            "×${collapsedGroup.totalCount} identical"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    val idToDelete = msg.id
                                    if (replyTargetId == idToDelete) {
                                        replyTargetId = null
                                    }
                                    onDeleteSingleMessage(idToDelete)
                                    if (onNotifyTransientMessage != null) {
                                        onNotifyTransientMessage("Moved to Trash")
                                    } else {
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar(
                                                message = "Moved to Trash",
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    }
                                    if (messages.size <= 1 && !didInvokeBack) {
                                        didInvokeBack = true
                                        onBack()
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .size(28.dp)
                                    .testTag("delete_single_msg_${msg.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete message",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(15.dp)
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

    otpShareConfirm?.let { (source, send) ->
        FullWidthAlertDialog(
            onDismissRequest = {
                otpShareConfirm = null
                otpWarningDraft = ""
                send.restore()
            },
            title = { Text("Sharing an OTP?") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "This message has the code you just got from $source. Banks, delivery agents and " +
                            "customer care never need your OTP by SMS. Only send it if you're sure who it's for."
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        otpShareConfirm = null
                        otpWarningDraft = ""
                        stageOrDispatch(send)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("otp_share_send_anyway")
                ) { Text("Send anyway") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        otpShareConfirm = null
                        otpWarningDraft = ""
                        send.restore()
                    },
                    modifier = Modifier.testTag("otp_share_dont_send")
                ) { Text("Don't send") }
            },
            modifier = Modifier.testTag("otp_share_warning_dialog")
        )
    }

    qrCodeRequest?.let { request ->
        QrCodeDialog(content = request, onDismiss = { qrCodeRequest = null })
    }

    if (showReportFraudDialog) {
        val reported = messages.lastOrNull { it.isIncoming }
        ReportFraudDialog(
            reportDetails = buildFraudReportDetails(
                sender = reported?.rawAddress ?: rawAddress,
                timestampMillis = reported?.timestampMillis ?: System.currentTimeMillis(),
                body = reported?.body.orEmpty()
            ),
            onDismiss = { showReportFraudDialog = false }
        )
    }

    if (showPrivateNoteDialog && onSavePrivateNote != null) {
        PrivateNoteDialog(
            initialText = privateNote.orEmpty(),
            onDismiss = { showPrivateNoteDialog = false },
            onSave = { text ->
                showPrivateNoteDialog = false
                onSavePrivateNote(text)
            }
        )
    }

    if (showTimedMuteDialog && onMuteUntil != null) {
        MuteForAWhileDialog(
            onDismiss = { showTimedMuteDialog = false },
            onPick = { until ->
                showTimedMuteDialog = false
                onMuteUntil(until)
            }
        )
    }

    actionMenuMessage?.let { selectedMsg ->
        val actionSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val optionShape = RoundedCornerShape(12.dp)

        ModalBottomSheet(
            onDismissRequest = { actionMenuMessage = null },
            sheetState = actionSheetState,
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .testTag("message_actions_prompt")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.message_actions_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = resolveActionableMessageText(selectedMsg),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(14.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = optionShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(optionShape)
                        .clickable {
                            val bodyToCopy = resolveActionableMessageText(selectedMsg)
                            copyPlainTextToClipboard(
                                context,
                                "SMS",
                                bodyToCopy,
                                sensitive = selectedMsg.extractedOtp != null
                            )
                            val copiedToast = context.getString(R.string.message_copied_toast)
                            actionMenuMessage = null
                            scope.launch {
                                snackbarHostState.showSnackbar(copiedToast)
                            }
                        }
                        .testTag("message_action_copy")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.message_action_copy),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = optionShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(optionShape)
                        .clickable {
                            actionMenuMessage = null
                            partialTextSelectCandidate = selectedMsg
                        }
                        .testTag("message_action_select_text")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.SelectAll,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Select partial text",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = optionShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(optionShape)
                        .clickable {
                            actionMenuMessage = null
                            qrCodeRequest = QrContent.forMessage(resolveActionableMessageText(selectedMsg), selectedMsg)
                        }
                        .testTag("message_action_show_qr")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.QrCode2,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Show as QR code",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = optionShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(optionShape)
                        .clickable {
                            actionMenuMessage = null
                            bigScreenShowCandidate = selectedMsg
                        }
                        .testTag("message_action_show_large")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Fullscreen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = "Show large (Big Screen)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                val isSelectedMsgPinned = selectedMsg.id in pinnedMessageIds
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = optionShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(optionShape)
                        .clickable {
                            actionMenuMessage = null
                            onTogglePinMessage(selectedMsg.id)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar(
                                    if (isSelectedMsgPinned) "Message unpinned" else "Message pinned to conversation"
                                )
                            }
                        }
                        .testTag("message_action_pin_toggle")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.tertiaryContainer)
                        ) {
                            Icon(
                                imageVector = if (isSelectedMsgPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = if (isSelectedMsgPinned) "Unpin message" else "Pin message",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    shape = optionShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(optionShape)
                        .clickable {
                            val bodyToForward = resolveActionableMessageText(selectedMsg)
                            actionMenuMessage = null
                            onForwardMessage(bodyToForward)
                        }
                        .testTag("message_action_forward")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondaryContainer)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.message_action_forward),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                if (selectedMsg.isIncoming && (onMarkMessageUnread != null || !selectedMsg.isRead)) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val shouldMarkUnread = selectedMsg.isRead
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        shape = optionShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(optionShape)
                            .clickable {
                                actionMenuMessage = null
                                if (shouldMarkUnread) {
                                    suppressAutoMarkRead = true
                                    onMarkMessageUnread?.invoke(selectedMsg.id) { marked ->
                                        if (!marked && messages.none { it.isIncoming && !it.isRead }) {
                                            suppressAutoMarkRead = false
                                        }
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar(
                                                if (marked) "Message marked as unread"
                                                else "Unable to mark message as unread"
                                            )
                                        }
                                    }
                                } else {
                                    onMarkMessageRead(selectedMsg.id)
                                    if (messages.none { it.id != selectedMsg.id && it.isIncoming && !it.isRead }) {
                                        suppressAutoMarkRead = false
                                    }
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("Message marked as read")
                                    }
                                }
                            }
                            .testTag(if (shouldMarkUnread) "message_action_mark_unread" else "message_action_mark_read")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.tertiaryContainer)
                            ) {
                                Icon(
                                    imageVector = if (shouldMarkUnread) Icons.Outlined.MarkEmailUnread else Icons.Outlined.MarkEmailRead,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(
                                    if (shouldMarkUnread) R.string.message_action_mark_unread
                                    else R.string.message_action_mark_read
                                ),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    if (showJumpToDateDialog) {
        ThreadJumpToDateDialog(
            buckets = threadDateBuckets,
            onSelectBucket = { bucket ->
                showJumpToDateDialog = false
                messages.getOrNull(bucket.firstMessageIndex)?.id?.let(::scrollToMessageById)
            },
            onDismiss = { showJumpToDateDialog = false }
        )
    }

    if (showInfoDrawerDialog && threadInfoSnapshot != null) {
        ThreadInfoAndMediaDialog(
            senderTitle = displayHeaderTitle,
            rawAddress = rawAddress,
            snapshot = threadInfoSnapshot,
            initialTabIndex = initialInfoDrawerTab,
            onJumpToMessage = { targetMsgId ->
                showInfoDrawerDialog = false
                scrollToMessageById(targetMsgId)
            },
            onNotice = { note ->
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(note)
                }
            },
            onDismiss = { showInfoDrawerDialog = false }
        )
    }

    sendToCandidate?.let { candidate ->
        val candidatePreview = resolveActionableMessageText(candidate)
        SendMessageToDialog(
            messagePreview = candidatePreview,
            onDismiss = { sendToCandidate = null },
            onSelectDestination = { destination ->
                sendToCandidate = null
                if (destination == SendToDestination.WHATSAPP) {
                    whatsAppCandidate = candidate
                } else {
                    val (subjectTitle, bodyText) = AppIntegrationHelper.buildTaskTitleAndBody(
                        msg = candidate,
                        senderDisplay = displayHeaderTitle
                    )
                    val candidateAttachments = attachmentsByMessageId[candidate.id].orEmpty()
                    scope.launch {
                        val resolvedAttachment = withContext(Dispatchers.IO) {
                            val firstAttachment = candidateAttachments.firstOrNull { att ->
                                !att.localFilePath.isNullOrBlank() && File(att.localFilePath).exists()
                            }
                            val uri = if (destination == SendToDestination.GMAIL && firstAttachment != null && systemSmsHelper != null) {
                                runCatching {
                                    systemSmsHelper.buildExternalShareUri(File(firstAttachment.localFilePath!!))
                                }.getOrNull()
                            } else {
                                null
                            }
                            firstAttachment to uri
                        }
                        val (firstAttachment, attachmentUri) = resolvedAttachment
                        if (!AppIntegrationHelper.launchSendToDestination(
                                context = context,
                                destination = destination,
                                subjectTitle = subjectTitle,
                                bodyText = bodyText,
                                attachmentUri = attachmentUri,
                                attachmentMimeType = firstAttachment?.contentType
                            )
                        ) {
                            snackbarHostState.showSnackbar("No compatible app available")
                        }
                    }
                }
            },
            onReadAloud = {
                sendToCandidate = null
                readingPreviewText = OfflineSmsTtsSpeaker.sanitizeTextForSpeech(candidatePreview, maxChars = 72)
                val started = ttsSpeaker.speak(candidate.id, candidatePreview)
                if (!started) {
                    readingPreviewText = ""
                    scope.launch {
                        snackbarHostState.showSnackbar("Text-to-Speech unavailable on this device")
                    }
                }
            }
        )
    }

    whatsAppCandidate?.let { candidate ->
        val textOnlyBody = remember(candidate.id, candidate.body, candidate.mmsSubject) {
            AppIntegrationHelper.buildWhatsAppShareText(
                msg = candidate,
                senderDisplay = displayHeaderTitle,
                includeSenderHeader = false
            )
        }
        val withSenderBody = remember(candidate.id, candidate.body, candidate.mmsSubject, displayHeaderTitle) {
            AppIntegrationHelper.buildWhatsAppShareText(
                msg = candidate,
                senderDisplay = displayHeaderTitle,
                includeSenderHeader = true
            )
        }
        WhatsAppFormatChoiceDialog(
            textOnlyPreview = textOnlyBody,
            withSenderPreview = withSenderBody,
            onDismiss = { whatsAppCandidate = null },
            onSelectFormat = { includeSenderHeader ->
                whatsAppCandidate = null
                val chosenBody = if (includeSenderHeader) withSenderBody else textOnlyBody
                val candidateAttachments = attachmentsByMessageId[candidate.id].orEmpty()
                scope.launch {
                    val resolvedAttachment = withContext(Dispatchers.IO) {
                        val firstAttachment = candidateAttachments.firstOrNull { att ->
                            !att.localFilePath.isNullOrBlank() && File(att.localFilePath).exists()
                        }
                        val uri = if (firstAttachment != null && systemSmsHelper != null) {
                            runCatching {
                                systemSmsHelper.buildExternalShareUri(File(firstAttachment.localFilePath!!))
                            }.getOrNull()
                        } else {
                            null
                        }
                        firstAttachment to uri
                    }
                    val (firstAttachment, attachmentUri) = resolvedAttachment
                    if (!AppIntegrationHelper.launchWhatsAppSend(
                            context = context,
                            bodyText = chosenBody,
                            attachmentUri = attachmentUri,
                            attachmentMimeType = firstAttachment?.contentType
                        )
                    ) {
                        snackbarHostState.showSnackbar("No compatible app available")
                    }
                }
            }
        )
    }

    if (showMoveSheet) {
        MoveSenderCategoryBottomSheet(
            senderTitle = senderTitle,
            currentCategory = currentCategory,
            onDismiss = { showMoveSheet = false },
            onConfirm = { targetCat, alwaysRule ->
                showMoveSheet = false
                onAssignCategory(threadKey, senderTitle, targetCat, alwaysRule)
                scope.launch {
                    snackbarHostState.showSnackbar("Moved $senderTitle to ${targetCat.title}")
                }
            }
        )
    }

    if (showAttachmentSheet) {
        AttachmentPickerBottomSheet(
            onDismiss = { showAttachmentSheet = false },
            onPickMedia = {
                mediaPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
            },
            onPickFile = { filePickerLauncher.launch(arrayOf("*/*")) },
            onPickContact = { showContactVCardDialog = true },
            onPickLocation = { showLocationDialog = true },
            onTakePhoto = {
                val launched = runCatching {
                    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
                    val photo = File(dir, "photo_${System.currentTimeMillis()}.jpg")
                    val output = FileProvider.getUriForFile(context, "${context.packageName}.mmsfileprovider", photo)
                    pendingCameraPath = photo.absolutePath
                    takePictureLauncher.launch(output)
                }.isSuccess
                if (!launched) {
                    pendingCameraPath = null
                    scope.launch { snackbarHostState.showSnackbar("No camera app available") }
                }
            },
            onRecordVoiceNote = {
                val launched = runCatching {
                    recordVoiceLauncher.launch(Intent(MediaStore.Audio.Media.RECORD_SOUND_ACTION))
                }.isSuccess
                if (!launched) {
                    scope.launch { snackbarHostState.showSnackbar("No voice recorder app can record for MySms") }
                }
            }
        )
    }

    if (showContactVCardDialog) {
        ContactVCardPickerDialog(
            contactCache = contactCache,
            onDismiss = { showContactVCardDialog = false },
            onSelectContact = { selected ->
                showContactVCardDialog = false
                val vCard = RcsInteropCodec.buildVCardContent(selected.displayName, selected.phoneNumber)
                val baseVcfName = selected.displayName
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .trim('_')
                    .ifEmpty { "contact" }
                    .take(60)
                val safeFile = systemSmsHelper?.sanitizeFileName("$baseVcfName.vcf", "contact.vcf")
                    ?: "$baseVcfName.vcf"
                scope.launch {
                    val staged = withContext(Dispatchers.IO) {
                        systemSmsHelper?.stageTextAttachment("text/x-vcard", safeFile, vCard)?.getOrNull()
                    } ?: PendingMmsAttachment(
                        contentType = "text/x-vcard",
                        fileName = safeFile,
                        sizeBytes = vCard.length.toLong(),
                        textContent = vCard
                    )
                    pendingAttachments.add(staged)
                }
            }
        )
    }

    if (showLocationDialog) {
        OfflineLocationTextDialog(
            onDismiss = { showLocationDialog = false },
            onConfirmLocation = { note ->
                showLocationDialog = false
                val content = "Location: $note"
                scope.launch {
                    val staged = withContext(Dispatchers.IO) {
                        systemSmsHelper?.stageTextAttachment("text/plain", "location.txt", content)?.getOrNull()
                    } ?: PendingMmsAttachment(
                        contentType = "text/plain",
                        fileName = "location.txt",
                        sizeBytes = content.length.toLong(),
                        textContent = content
                    )
                    pendingAttachments.add(staged)
                }
            }
        )
    }

    pendingScamLinkUrl?.let { targetUrl ->
        ScamLinkConfirmDialog(
            url = targetUrl,
            onDismiss = { pendingScamLinkUrl = null },
            onProceed = { url ->
                pendingScamLinkUrl = null
                val opened = openVerifiedHttpUrl(context, url)
                if (!opened) {
                    scope.launch {
                        snackbarHostState.showSnackbar("Blocked unsafe link or no browser app available")
                    }
                }
            }
        )
    }

    pendingScamChipAction?.let { gatedChip ->
        ScamLinkConfirmDialog(
            url = gatedChip.actionUri.orEmpty(),
            onDismiss = { pendingScamChipAction = null },
            onProceed = { _ ->
                pendingScamChipAction = null
                executeSmartActionChip(context, gatedChip)?.let { feedback ->
                    scope.launch {
                        snackbarHostState.showSnackbar(feedback)
                    }
                }
            }
        )
    }

    replyQuoteDialogTarget?.let { dialogTarget ->
        val dialogSender = if (dialogTarget.isIncoming) {
            dialogTarget.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(dialogTarget.rawAddress)
        } else {
            "You"
        }
        val initialDialogMode = if (replyTarget?.id == dialogTarget.id) {
            activeReplyQuoteMode
        } else {
            defaultReplyQuoteMode
        }
        ReplyQuoteModeDialog(
            originalSender = dialogSender,
            originalMessageBody = dialogTarget.body,
            initialMode = initialDialogMode,
            currentReplyDraft = replyText,
            includeNoQuoteOption = quoteDialogIncludeNoQuote,
            onConfirm = { chosenMode ->
                replyQuoteDialogTargetId = null
                quoteDialogIncludeNoQuote = true
                if (ReplyQuoteFormatter.hasQuotableText(dialogTarget.body)) {
                    onUpdateReplyQuoteMode(chosenMode)
                }
                activateReplyTarget(dialogTarget, chosenMode)
            },
            onDismiss = {
                replyQuoteDialogTargetId = null
                quoteDialogIncludeNoQuote = true
            }
        )
    }

    partialTextSelectCandidate?.let { candidate ->
        val candidateText = resolveActionableMessageText(candidate)
        PartialTextSelectDialog(
            senderTitle = if (candidate.isIncoming) {
                candidate.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(candidate.rawAddress)
            } else {
                "You"
            },
            messageText = candidateText,
            onCopyAll = {
                copyPlainTextToClipboard(context, "SMS", candidateText, sensitive = candidate.extractedOtp != null)
                partialTextSelectCandidate = null
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar("Copied message text")
                }
            },
            onDismiss = { partialTextSelectCandidate = null }
        )
    }

    bigScreenShowCandidate?.let { candidate ->
        val candidateText = resolveActionableMessageText(candidate)
        BigScreenShowDialog(
            senderTitle = if (candidate.isIncoming) {
                candidate.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(candidate.rawAddress)
            } else {
                "You"
            },
            messageText = candidateText,
            highlightedCode = candidate.extractedOtp,
            onDismiss = { bigScreenShowCandidate = null }
        )
    }

    if (showLockModeDialog && onSetConversationLockMode != null) {
        LockConversationModeDialog(
            conversationTitle = senderTitle,
            threadKey = threadKey,
            onSelectMode = { mode ->
                showLockModeDialog = false
                onSetConversationLockMode(mode)
            },
            onDismiss = { showLockModeDialog = false }
        )
    }

    if (showNicknameDialog) {
        SenderNicknameDialog(
            senderDisplay = senderTitle,
            initialNickname = effectiveNickname.orEmpty(),
            onDismiss = { showNicknameDialog = false },
            onSave = { newNick ->
                showNicknameDialog = false
                onSetSenderNickname(newNick)
                scope.launch {
                    snackbarHostState.showSnackbar("Saved nickname \"$newNick\"")
                }
            },
            onClear = {
                showNicknameDialog = false
                onClearSenderNickname()
                scope.launch {
                    snackbarHostState.showSnackbar("Cleared nickname")
                }
            }
        )
    }

    dndReportCandidate?.let { candidate ->
        val candidateSender = candidate.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(candidate.rawAddress)
        Dnd1909ConfirmDialog(
            senderDisplay = candidateSender,
            rawAddress = candidate.rawAddress,
            timestampMillis = candidate.timestampMillis,
            initialDescription = TraiDndReporter.defaultDescriptionFor(candidate.category, candidate.body),
            onDismiss = { dndReportCandidate = null },
            onConfirmSend = { _, formattedSmsBody ->
                dndReportCandidate = null
                onReportDnd1909(formattedSmsBody) { res ->
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            if (res.isSuccess) "DND spam complaint sent to 1909"
                            else res.exceptionOrNull()?.message ?: "Failed to send DND report to 1909"
                        )
                    }
                }
            }
        )
    }

    if (showExportDialog) {
        ExportOptionsDialog(
            title = displayHeaderTitle,
            includeTxt = true,
            onDismiss = { showExportDialog = false },
            onPrint = {
                showExportDialog = false
                scope.launch {
                    val printed = MessageExportEngine.printAsPdf(
                        activityContext = context,
                        jobName = "MySms - $displayHeaderTitle",
                        title = "MySms Conversation: $displayHeaderTitle",
                        messages = exportableThreadMessages
                    )
                    if (!printed) snackbarHostState.showSnackbar("Printing isn't available on this phone")
                }
            },
            onSaveFormat = { fmt ->
                showExportDialog = false
                pendingExportFormat = fmt
                exportThreadLauncher.launch(
                    MessageExportEngine.buildSuggestedFileName("mysms_$displayHeaderTitle", fmt)
                )
            },
            onShareFormat = { fmt ->
                showExportDialog = false
                onShareExport(
                    fmt,
                    "mysms_$displayHeaderTitle",
                    "MySms Conversation: $displayHeaderTitle",
                    exportableThreadMessages
                ) { res ->
                    res.onSuccess { uri ->
                        if (!MessageExportEngine.launchShareExportIntent(
                                context,
                                uri,
                                fmt,
                                "MySms Conversation: $displayHeaderTitle"
                            )
                        ) {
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
                scope.launch {
                    val res = MessageExportEngine.launchOpenInGoogleSheets(
                        context = context,
                        fileNamePrefix = "mysms_ledger_$displayHeaderTitle",
                        title = "MySms Ledger: $displayHeaderTitle",
                        messages = exportableThreadMessages
                    )
                    res.onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "Unable to open as a spreadsheet")
                    }
                }
            },
            onCopyTsv = {
                showExportDialog = false
                val copied = MessageExportEngine.copyLedgerTsvToClipboard(
                    context = context,
                    messages = exportableThreadMessages,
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
                scope.launch {
                    val res = MessageExportEngine.launchOpenInGoogleDocs(
                        context = context,
                        fileNamePrefix = "mysms_$displayHeaderTitle",
                        title = "MySms Conversation: $displayHeaderTitle",
                        messages = exportableThreadMessages
                    )
                    res.onFailure { err ->
                        snackbarHostState.showSnackbar(err.message ?: "Unable to open as a document")
                    }
                }
            },
            onExportIcsCalendar = {
                showExportDialog = false
                val eventCount = MessageExportEngine.countCalendarEvents(exportableThreadMessages)
                if (eventCount == 0) {
                    scope.launch {
                        snackbarHostState.showSnackbar("No calendar events detected in this conversation")
                    }
                } else {
                    val res = MessageExportEngine.launchOpenInGoogleCalendar(
                        context = context,
                        fileNamePrefix = "mysms_events_$displayHeaderTitle",
                        title = "MySms Events: $displayHeaderTitle",
                        messages = exportableThreadMessages
                    )
                    res.onFailure {
                        pendingExportFormat = ExportFormat.ICS
                        exportThreadLauncher.launch(
                            MessageExportEngine.buildSuggestedFileName("mysms_events_$displayHeaderTitle", ExportFormat.ICS)
                        )
                    }
                }
            }
        )
    }

    remindCandidate?.let { targetMsg ->
        val existingReminder = remindersByMessageId[targetMsg.id]
        val previewText = targetMsg.body.ifBlank { targetMsg.mmsSubject.orEmpty() }
        SmsReminderDialog(
            senderDisplay = displayHeaderTitle,
            messagePreview = previewText,
            existingReminder = existingReminder,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { remindCandidate = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                remindCandidate = null
                onSetSmsReminder(targetMsg, displayHeaderTitle, noteText, remindAtMillis) { result ->
                    if (result.isSuccess && alsoSetClockAlarm) {
                        val alarmLabel = SmsReminderScheduler.buildReminderSummaryLabel(
                            senderDisplay = displayHeaderTitle,
                            messageSnippet = SmsReminderScheduler.buildMessageSnippet(targetMsg.body, targetMsg.mmsSubject),
                            noteText = noteText
                        )
                        val launched = SmsReminderScheduler.launchSystemClockAlarm(
                            context = context,
                            triggerAtMillis = remindAtMillis,
                            label = alarmLabel
                        )
                        if (!launched) {
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Reminder set; no Clock app available")
                            }
                            return@onSetSmsReminder
                        }
                    }
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            if (result.isSuccess) {
                                "Reminder set for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                            } else {
                                result.exceptionOrNull()?.message ?: "Could not save reminder"
                            }
                        )
                    }
                }
            },
            onRemove = existingReminder?.let { existing ->
                {
                    remindCandidate = null
                    onDeleteSmsReminder(existing.id)
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar("Reminder removed")
                    }
                }
            },
            onAddToCalendar = { remindAtMillis, noteText ->
                val cleanSnippet = SmsReminderScheduler.buildMessageSnippet(targetMsg.body, targetMsg.mmsSubject)
                val title = SmsReminderScheduler.buildReminderSummaryLabel(
                    senderDisplay = displayHeaderTitle,
                    messageSnippet = cleanSnippet,
                    noteText = noteText
                )
                val desc = SmsReminderScheduler.buildCalendarDescription(
                    senderDisplay = displayHeaderTitle,
                    messageSnippet = cleanSnippet,
                    noteText = noteText
                )
                val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                    context = context,
                    title = title,
                    description = desc,
                    startMillis = remindAtMillis
                )
                if (launched) {
                    remindCandidate = null
                    existingReminder?.let { existing -> onDeleteSmsReminder(existing.id) }
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar(
                            if (existingReminder != null) {
                                "Moved reminder to Calendar"
                            } else {
                                "Opening Calendar for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                            }
                        )
                    }
                }
                launched
            }
        )
    }
}

private fun launchRbmSuggestionAction(
    context: Context,
    action: RbmSuggestionAction
): String {
    val kind = action.kind.uppercase(Locale.ROOT)
    val rawUrl = action.url?.trim().orEmpty()
    val rawPhone = action.phoneNumber?.trim().orEmpty()

    if (kind == "OPEN_MAP" || rawUrl.startsWith("geo:", ignoreCase = true)) {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT)
        if (uri == null || scheme != "geo") {
            return "Blocked unsafe link scheme"
        }
        val mapIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(mapIntent) }.isSuccess) {
            "Opening map: ${action.label}"
        } else {
            "No map app available for: ${action.label}"
        }
    }

    if (rawUrl.isNotEmpty() || kind == "OPEN_URL") {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT)
        if (uri == null || scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) {
            return "Blocked unsafe link scheme"
        }
        val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(viewIntent) }.isSuccess) {
            "Opening in browser: ${action.label}"
        } else {
            "No browser app available for: ${action.label}"
        }
    }

    if (rawPhone.isNotEmpty() || kind == "DIAL") {
        if (rawPhone.isEmpty()) return "No phone number available for: ${action.label}"
        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", rawPhone, null)).apply {
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (runCatching { context.startActivity(dialIntent) }.isSuccess) {
            "Opening dialer: ${action.label}"
        } else {
            "No dialer app available for: ${action.label}"
        }
    }

    return "Selected: ${action.label}"
}

private fun resolveActionableMessageText(msg: SmsMessageEntity): String {
    return msg.body.takeIf { it.isNotBlank() }
        ?: msg.mmsSubject?.takeIf { it.isNotBlank() }
        ?: "Forwarded MMS message"
}

/** Centred day divider pill shown above the first message of each calendar day. */
@Composable
private fun ChatDayHeader(epochMillis: Long, modifier: Modifier = Modifier) {
    val label = remember(epochMillis) { formatChatDayHeader(epochMillis) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 8.dp)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = RoundedCornerShape(999.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { heading() }
            )
        }
    }
}

private const val MIN_MESSAGE_TEXT_ZOOM = 0.8f
private const val MAX_MESSAGE_TEXT_ZOOM = 2.2f

/** A message the user tapped Send on, held for Undo Send or the OTP-sharing check. */
private class PendingGuardedSend(val dispatch: () -> Unit, val restore: () -> Unit, val preview: String = "")

private const val UNDO_SEND_MILLIS = 5_000L

/**
 * Private note pinned to a conversation (e.g. the landlord's account number or a complaint reference). It is kept in
 * MySms' encrypted settings, never sent anywhere and only shown inside this chat.
 */
@Composable
private fun PrivateNoteDialog(initialText: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var text by remember(initialText) { mutableStateOf(initialText) }
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Private note") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = "Only you can see this note. It stays encrypted on this phone and is never sent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { if (it.length <= MAX_PRIVATE_NOTE_LENGTH) text = it },
                    minLines = 3,
                    maxLines = 6,
                    placeholder = { Text("Account number, complaint ID, anything to remember…") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("private_note_input")
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text.trim()) }, modifier = Modifier.testTag("private_note_save")) {
                Text(if (text.isBlank() && initialText.isNotBlank()) "Delete note" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private const val MAX_PRIVATE_NOTE_LENGTH = 1_000

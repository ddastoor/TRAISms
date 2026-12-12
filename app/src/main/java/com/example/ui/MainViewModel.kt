package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupSchedule
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.NotABillRule
import com.example.data.crypto.ReminderDestination
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.crypto.SmsFontSize
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.BillPaymentStatus
import com.example.data.db.BlockedSenderEntity
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.ParcelDeliveryStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsMessageWithAttachments
import com.example.data.db.SmsReminderEntity
import com.example.data.db.ThreadSummary
import com.example.data.db.TrashItem
import com.example.data.db.VipSenderEntity
import com.example.data.sms.ConversationShortcuts
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.RestoreSummary
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.SimSubscriptionHelper
import com.example.data.sms.StorageCleanupSummary
import com.example.data.sms.SyncProgressState
import com.example.domain.automation.DailyDigestEngine
import com.example.domain.automation.DailyDigestSummary
import com.example.domain.classifier.BrandThreadMerger
import com.example.domain.classifier.NeedsReplyCandidate
import com.example.domain.classifier.NeedsReplyRadarEngine
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchFilter
import com.example.domain.finance.BillRadarItem
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.MoneyRadarSnapshot
import com.example.domain.finance.MoneyStripSummary
import com.example.domain.finance.NotABillMemory
import com.example.domain.finance.PendingRefundSnapshot
import com.example.domain.finance.PendingRefundTrackerEngine
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.domain.finance.SubscriptionRadarSnapshot
import com.example.domain.security.PrivacyAndFocusPolicy
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.domain.travel.TripsAndParcelsSnapshot
import com.example.domain.travel.TripsParcelsStripSummary
import com.example.ui.common.MessageInsights
import com.example.ui.common.SnoozedThreadEntry
import com.example.ui.common.ThreadRowInsights
import com.example.ui.privacy.NoisySender
import com.example.ui.privacy.NoisySenderAction
import com.example.worker.WorkScheduler
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class AssignCategoryRequest(
    val threadKey: String,
    val rawAddress: String,
    val senderTitle: String,
    val currentCategory: SmsCategory
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val container: AppContainer
) : ViewModel() {

    val repository = container.smsRepository
    val systemSmsHelper = container.systemSmsHelper
    val contactCache = container.contactCache
    private val settingsStore = container.settingsStore
    private val workScheduler = container.workScheduler
    private val regionDetector = container.regionDetector

    private val _isSettingsReady = MutableStateFlow(false)
    val isSettingsReady: StateFlow<Boolean> = _isSettingsReady.asStateFlow()

    val settings: StateFlow<AppSettings> = settingsStore.settingsFlow
        .onEach { _isSettingsReady.value = true }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = AppSettings()
        )

    private val _selectedCategory = MutableStateFlow(SmsCategory.PERSONAL)
    val selectedCategory: StateFlow<SmsCategory> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _searchFilter = MutableStateFlow(PowerSearchFilter())
    val searchFilter: StateFlow<PowerSearchFilter> = _searchFilter.asStateFlow()

    val senderNicknames: StateFlow<Map<String, String>> = repository.observeSenderNicknames()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap()
        )

    val mutedThreadKeys: StateFlow<Set<String>> = repository.observeMutedThreadKeys()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet()
        )

    val lockedThreadKeys: StateFlow<Set<String>> = repository.observeLockedThreadKeys()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet()
        )

    val lockedThreads: StateFlow<List<ThreadSummary>> = repository.observeLockedThreads()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val blockedSenders: StateFlow<List<BlockedSenderEntity>> = repository.observeBlockedSenders()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val blockedThreadKeys: StateFlow<Set<String>> = repository.observeBlockedThreadKeys()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet()
        )

    val blockedMessages: StateFlow<List<SmsMessageEntity>> = repository.observeBlockedMessages()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val spam1909Candidates: StateFlow<List<SmsMessageEntity>> = repository.observeSpam1909Candidates()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val vipSenders: StateFlow<List<VipSenderEntity>> = repository.observeVipSenders()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val vipThreadKeys: StateFlow<Set<String>> = repository.observeVipThreadKeys()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet()
        )

    private val _isDefaultSmsApp = MutableStateFlow(systemSmsHelper.isDefaultSmsApp())
    val isDefaultSmsApp: StateFlow<Boolean> = _isDefaultSmsApp.asStateFlow()

    private val _deviceSystemSmsCount = MutableStateFlow(0)

    private val _isBackupInProgress = MutableStateFlow(false)
    val isBackupInProgress: StateFlow<Boolean> = _isBackupInProgress.asStateFlow()

    private val _pendingAssignCategory = MutableStateFlow<AssignCategoryRequest?>(null)
    val pendingAssignCategory: StateFlow<AssignCategoryRequest?> = _pendingAssignCategory.asStateFlow()

    private val _mmsStatusMessage = MutableStateFlow<String?>(null)
    val mmsStatusMessage: StateFlow<String?> = _mmsStatusMessage.asStateFlow()

    private val transientSeq = AtomicLong(0L)
    private val _transientNotice = MutableStateFlow<Pair<Long, String>?>(null)
    val transientNotice: StateFlow<Pair<Long, String>?> = _transientNotice.asStateFlow()

    fun postTransientNotice(message: String) {
        _transientNotice.value = transientSeq.incrementAndGet() to message
    }

    fun clearTransientNotice(token: Long) {
        if (_transientNotice.value?.first == token) {
            _transientNotice.value = null
        }
    }

    fun postMmsStatusMessage(message: String) {
        _mmsStatusMessage.value = message
    }

    fun clearMmsStatusMessage() {
        _mmsStatusMessage.value = null
    }

    val syncProgress: StateFlow<SyncProgressState> = repository.syncProgress

    private val unreadOverrideSeq = AtomicLong(0L)
    private val unreadPersistMutex = Mutex()
    private val _pendingUnreadOverrides =
        MutableStateFlow<Map<SmsCategory, Pair<Long, Boolean>>>(emptyMap())

    private fun effectiveUnreadOnly(
        category: SmsCategory,
        appSettings: AppSettings,
        pendingOverrides: Map<SmsCategory, Pair<Long, Boolean>>
    ): Boolean = pendingOverrides[category]?.second ?: appSettings.isCategoryUnreadOnly(category)

    val currentCategoryUnreadOnly: StateFlow<Boolean> = combine(
        _selectedCategory,
        settings,
        _pendingUnreadOverrides
    ) { cat, appSettings, overrides ->
        effectiveUnreadOnly(cat, appSettings, overrides)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = true
    )

    private data class ActiveThreadsQueryKey(
        val category: SmsCategory,
        val query: String,
        val unreadOnly: Boolean,
        val mergeBrandThreads: Boolean,
        val snoozedThreads: Map<String, Long>,
        val lockedBrandRules: Map<String, ChatLockMode>
    )

    val activeThreads: StateFlow<List<ThreadSummary>> = combine(
        _selectedCategory,
        _searchQuery,
        settings,
        _pendingUnreadOverrides
    ) { cat, query, appSettings, overrides ->
        ActiveThreadsQueryKey(
            category = cat,
            query = query.trim(),
            unreadOnly = effectiveUnreadOnly(cat, appSettings, overrides),
            mergeBrandThreads = appSettings.mergeBrandThreadsEnabled,
            snoozedThreads = appSettings.snoozedThreads,
            lockedBrandRules = appSettings.lockedBrandRules
        )
    }.distinctUntilChanged().flatMapLatest { (cat, query, unreadOnly, mergeBrandThreads, snoozedThreads, lockedBrandRules) ->
        if (query.isEmpty()) {
            repository.observeCategoryThreads(cat, unreadOnly = unreadOnly)
                .map { list -> list.filter { it.category == cat && (!unreadOnly || it.unreadCount > 0) } }
                .map { list ->
                    val now = System.currentTimeMillis()
                    val unsnoozed = list.filter { thread ->
                        snoozedThreads[thread.threadKey]?.let { it <= now } ?: true
                    }
                    BrandThreadMerger.mergeThreadsWithinCategory(
                        threads = unsnoozed,
                        enabled = mergeBrandThreads,
                        lockedBrandRules = lockedBrandRules
                    )
                }
        } else {
            repository.searchActiveThreads(query)
        }
    }.onEach { threads -> ThreadRowInsights.warm(threads) }
        .flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val powerSearchThreads: StateFlow<List<ThreadSummary>> = combine(
        _searchQuery,
        _searchFilter
    ) { query, filter ->
        query.trim() to filter
    }.distinctUntilChanged().flatMapLatest { (query, filter) ->
        // MessagesScreen only uses these results while a power filter chip is active; plain text search is served
        // by the regular search flow, so don't run the heavy all-messages scan on every keystroke.
        if (!filter.hasActiveFilters()) {
            kotlinx.coroutines.flow.flowOf(emptyList())
        } else {
            repository.searchActiveThreadsWithFilters(query, filter)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val allActiveThreads: StateFlow<List<ThreadSummary>> = repository.searchActiveThreads("")
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val snoozedThreadEntries: StateFlow<List<SnoozedThreadEntry>> = combine(
        allActiveThreads,
        settings.map { it.snoozedThreads }.distinctUntilChanged(),
        senderNicknames
    ) { threads, snoozedMap, nicknames ->
        if (snoozedMap.isEmpty()) {
            emptyList()
        } else {
            val now = System.currentTimeMillis()
            val threadByKey = threads.associateBy { it.threadKey }
            snoozedMap.entries
                .filter { it.value > now }
                .sortedBy { it.value }
                .mapNotNull { (key, wakeAt) ->
                    val summary = threadByKey[key] ?: return@mapNotNull null
                    val nick = summary.customNickname?.takeIf { it.isNotBlank() }
                        ?: nicknames[com.example.domain.classifier.PowerSearchMatcher.canonicalKey(key)]
                    val title = nick
                        ?: summary.contactName?.takeIf { it.isNotBlank() }
                        ?: PhoneAndSenderNormalizer.formatSenderTitle(summary.rawAddress)
                    SnoozedThreadEntry(
                        threadKey = key,
                        displayTitle = title,
                        previewSnippet = summary.latestBody,
                        wakeUpMillis = wakeAt
                    )
                }
        }
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val archivedThreads: StateFlow<List<ThreadSummary>> = repository.observeArchivedThreads()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val categoryCounts: StateFlow<Map<SmsCategory, CategoryUnreadCount>> = repository.observeCategoryCounts()
        .map { list -> list.associateBy { it.category } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap()
        )

    val archivedMessageCount: StateFlow<Int> = repository.observeArchivedMessageCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0
        )

    val totalMessageCount: StateFlow<Int> = repository.observeTotalMessageCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0
        )

    val trashItems: StateFlow<List<TrashItem>> = repository.observeTrashItems()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val trashItemCount: StateFlow<Int> = repository.observeTrashItemCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0
        )

    val trashedMessageCount: StateFlow<Int> = repository.observeTrashedMessageCount()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = 0
        )

    val activeReminders: StateFlow<List<SmsReminderEntity>> = repository.observeActiveReminders()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    // One shared subscription to the full non-trashed message table. Each radar/digest flow used to open its own
    // Room query, so every DB write (incoming SMS, mark-read, each sync batch) re-read and decrypted the whole
    // table six times over.
    private val nonTrashedMessages: Flow<List<SmsMessageEntity>> =
        repository.observeNonTrashedMessagesForMoneyRadar()
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val _moneyPeriod = MutableStateFlow(MoneyPeriod.THIS_MONTH)
    val moneyPeriod: StateFlow<MoneyPeriod> = _moneyPeriod.asStateFlow()

    private val _selectedMoneyAccount = MutableStateFlow<String?>(null)
    val selectedMoneyAccount: StateFlow<String?> = _selectedMoneyAccount.asStateFlow()

    // The Money and Trips screens collect their (heavy) analyses only while open, so the first open of a session
    // shows a spinner until the first real result instead of a misleading "No transactions". (A flag, not an identity
    // check: an empty result equals the placeholder, and StateFlow skips equal values.)
    private val moneyRadarPlaceholder = MoneyAndBillAnalyticsEngine.analyze(messages = emptyList(), paymentStates = emptyMap())
    private val tripsPlaceholder = TripsAndParcelsEngine.analyze(messages = emptyList(), deliveryStates = emptyMap())
    private val _moneyRadarReady = MutableStateFlow(false)
    val moneyRadarReady: StateFlow<Boolean> = _moneyRadarReady.asStateFlow()
    private val _tripsReady = MutableStateFlow(false)
    val tripsReady: StateFlow<Boolean> = _tripsReady.asStateFlow()

    val moneyRadarSnapshot: StateFlow<MoneyRadarSnapshot> = combine(
        nonTrashedMessages,
        repository.observeBillPaymentStates(),
        senderNicknames,
        _moneyPeriod,
        combine(
            _selectedMoneyAccount,
            settings.map { it.excludedMoneyMessageIds }.distinctUntilChanged(),
            settings.map { it.notABillRules }.distinctUntilChanged()
        ) { acc, excl, notABill ->
            Triple(acc, excl, notABill)
        }
    ) { messages, paymentStates, nicknames, period, (accountLast4, excludedIds, notABillRules) ->
        withContext(Dispatchers.Default) {
            MoneyAndBillAnalyticsEngine.analyze(
                messages = messages,
                paymentStates = paymentStates,
                nicknamesBySender = nicknames,
                period = period,
                selectedAccountLast4 = accountLast4,
                excludedMessageIds = excludedIds.toHashSet(),
                notABillRules = notABillRules
            )
        }
    }.onEach { _moneyRadarReady.value = true }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = moneyRadarPlaceholder
    )

    val subscriptionRadarSnapshot: StateFlow<SubscriptionRadarSnapshot> = combine(
        nonTrashedMessages,
        senderNicknames
    ) { messages, nicknames ->
        withContext(Dispatchers.Default) {
            SubscriptionAndAutoPayEngine.analyze(
                messages = messages,
                nicknamesBySender = nicknames
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubscriptionAndAutoPayEngine.analyze(emptyList())
    )

    val pendingRefundSnapshot: StateFlow<PendingRefundSnapshot> = combine(
        nonTrashedMessages,
        settings.map { it.refundStatusOverrides }.distinctUntilChanged(),
        senderNicknames
    ) { messages, overrides, nicknames ->
        withContext(Dispatchers.Default) {
            PendingRefundTrackerEngine.analyze(
                messages = messages,
                overridesByMessageId = overrides,
                nicknamesBySender = nicknames
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PendingRefundTrackerEngine.analyze(emptyList())
    )

    val needsReplyCandidates: StateFlow<List<NeedsReplyCandidate>> = combine(
        nonTrashedMessages,
        settings.map { it.needsReplyDismissedMessageIds }.distinctUntilChanged(),
        senderNicknames
    ) { messages, dismissedIds, nicknames ->
        withContext(Dispatchers.Default) {
            NeedsReplyRadarEngine.detectNeedsReply(
                messages = messages,
                dismissedMessageIds = dismissedIds.toSet(),
                nicknamesBySender = nicknames
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    val txnMoneyStrip: StateFlow<MoneyStripSummary?> = moneyRadarSnapshot
        .map { snap ->
            val strip = snap.thisMonthStrip
            if (strip.thisMonthDebitCount > 0 || strip.unpaidBillCount > 0 || strip.foreignCurrencyCount > 0 || snap.bills.isNotEmpty()) {
                strip
            } else {
                null
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    val tripsAndParcelsSnapshot: StateFlow<TripsAndParcelsSnapshot> = combine(
        nonTrashedMessages,
        repository.observeParcelDeliveryStates(),
        senderNicknames
    ) { messages, deliveryStates, nicknames ->
        withContext(Dispatchers.Default) {
            TripsAndParcelsEngine.analyze(
                messages = messages,
                deliveryStates = deliveryStates,
                nicknamesBySender = nicknames
            )
        }
    }.onEach { _tripsReady.value = true }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = tripsPlaceholder
    )

    val svcHubStrip: StateFlow<TripsParcelsStripSummary?> = tripsAndParcelsSnapshot
        .map { snap ->
            val s = snap.stripSummary
            if (s.activeParcelCount > 0 || s.upcomingTripCount > 0) s else null
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    val automationRules: StateFlow<List<AutomationRuleEntity>> = repository.observeAutomationRules()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    val dailyDigestSummary: StateFlow<DailyDigestSummary> = combine(
        nonTrashedMessages,
        repository.observeBillPaymentStates(),
        repository.observeParcelDeliveryStates(),
        activeReminders,
        settings.map { it.notABillRules }.distinctUntilChanged()
    ) { messages, billStates, parcelStates, reminders, notABillRules ->
        withContext(Dispatchers.Default) {
            DailyDigestEngine.buildDigest(
                messages = messages,
                billStates = billStates,
                parcelStates = parcelStates,
                pendingReminders = reminders,
                notABillRules = notABillRules
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = DailyDigestSummary(
            todayDebitInr = 0.0,
            todayDebitCount = 0,
            billsAttentionCount = 0,
            overdueBillCount = 0,
            activeParcelCount = 0,
            outForDeliveryCount = 0,
            upcomingTripCount = 0,
            pendingReminderCount = 0,
            unreadPersonalCount = 0
        )
    )

    val pinnedThreadKeys: StateFlow<Set<String>> = repository.observePinnedThreadKeys()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet()
        )

    val starredMessageIds: StateFlow<Set<Long>> = repository.observeStarredMessageIds()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptySet()
        )

    val starredMessages: StateFlow<List<SmsMessageEntity>> = repository.observeStarredMessages()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val _activeSimSlots = MutableStateFlow<List<SimSlotInfo>>(emptyList())
    val activeSimSlots: StateFlow<List<SimSlotInfo>> = _activeSimSlots.asStateFlow()

    private val _selectedSubscriptionId = MutableStateFlow(-1)
    val selectedSubscriptionId: StateFlow<Int> = _selectedSubscriptionId.asStateFlow()

    val activeRegionBadge: StateFlow<String> = settings
        .map { s ->
            val (profile, label) = regionDetector.detectActiveRegion(s.regionOverride)
            "${profile.code} • $label"
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = "AUTO"
        )

    // Strictly true ONLY on an emulator when both device SMS provider and Room DB have 0 messages
    val showEmulatorDemoOption: StateFlow<Boolean> = combine(
        totalMessageCount,
        _deviceSystemSmsCount
    ) { roomCount, sysCount ->
        systemSmsHelper.isRunningOnEmulator() && roomCount == 0 && sysCount == 0
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = systemSmsHelper.isRunningOnEmulator()
    )

    init {
        refreshPermissionsAndSyncIfAuthorized()
    }

    fun refreshPermissionsAndSyncIfAuthorized(forceContactRefresh: Boolean = false) {
        val defaultHeld = systemSmsHelper.isDefaultSmsApp()
        _isDefaultSmsApp.value = defaultHeld
        refreshActiveSimSlots()
        viewModelScope.launch {
            try {
                val currentSettings = settingsStore.getSettingsSnapshot()
                repository.wakeUpDueSnoozedThreads()
                repository.purgeExpiredTrashedMessages(currentSettings.effectiveTrashAutoDeleteDays())
                if (forceContactRefresh && systemSmsHelper.hasContactsPermission()) {
                    repository.refreshMissingContactNames()
                }
                if (systemSmsHelper.hasReadSmsPermission()) {
                    _deviceSystemSmsCount.value = withContext(Dispatchers.IO) {
                        systemSmsHelper.getSystemSmsCount()
                    }
                    repository.syncDeviceSmsInChunks()
                } else {
                    _deviceSystemSmsCount.value = 0
                    if (!forceContactRefresh && systemSmsHelper.hasContactsPermission()) {
                        repository.refreshMissingContactNames()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    fun dismissOnboarding() {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(onboardingDismissed = true) }
        }
    }

    fun selectCategory(category: SmsCategory) {
        _selectedCategory.value = category
    }

    fun updateCategoryUnreadOnly(category: SmsCategory, unreadOnly: Boolean) {
        val token = unreadOverrideSeq.incrementAndGet()
        _pendingUnreadOverrides.update { it + (category to (token to unreadOnly)) }
        viewModelScope.launch {
            unreadPersistMutex.withLock {
                val (targetToken, targetValue) = _pendingUnreadOverrides.value[category] ?: return@withLock
                try {
                    settingsStore.updateSettings { current ->
                        current.copy(
                            categoryShowUnreadOnly = current.categoryShowUnreadOnly + (category.name to targetValue)
                        )
                    }
                    settings.first { emitted ->
                        (_isSettingsReady.value && emitted.isCategoryUnreadOnly(category) == targetValue) ||
                            _pendingUnreadOverrides.value[category]?.first != targetToken
                    }
                } finally {
                    _pendingUnreadOverrides.update { current ->
                        if (current[category]?.first == targetToken) current - category else current
                    }
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun updateSearchFilter(filter: PowerSearchFilter) {
        _searchFilter.value = filter
    }

    fun clearSearchFilter() {
        _searchFilter.value = PowerSearchFilter()
    }

    fun setSenderNickname(threadKeyOrAddress: String, nickname: String) {
        viewModelScope.launch {
            for (key in resolveActionThreadKeys(threadKeyOrAddress)) {
                repository.setSenderNickname(key, nickname)
            }
        }
    }

    fun clearSenderNickname(threadKeyOrAddress: String) {
        viewModelScope.launch {
            for (key in resolveActionThreadKeys(threadKeyOrAddress)) {
                repository.clearSenderNickname(key)
            }
        }
    }

    private suspend fun resolveActionThreadKeys(threadKey: String): List<String> =
        if (BrandThreadMerger.isMergedBrandThreadKey(threadKey)) {
            repository.resolveMergedBrandMemberKeys(threadKey)
                .ifEmpty { BrandThreadMerger.resolveMemberThreadKeys(allActiveThreads.value, threadKey) }
        } else {
            listOf(threadKey)
        }

    fun toggleMuteThread(threadKey: String) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            if (keys.size == 1) {
                repository.toggleMuteThread(keys.first())
            } else {
                val mutedSet = mutedThreadKeys.value
                val allMuted = keys.all { it in mutedSet }
                repository.setThreadsMutedUniform(keys, muted = !allMuted)
            }
        }
    }

    /** "Mute for a while": mutes the conversation (all members of a merged brand thread) until [untilMillis]. */
    fun muteThreadUntil(threadKey: String, untilMillis: Long) {
        viewModelScope.launch {
            repository.muteThreadsUntil(resolveActionThreadKeys(threadKey), untilMillis)
        }
    }

    fun observeThreadMessages(threadKey: String): Flow<List<SmsMessageEntity>> =
        if (BrandThreadMerger.isMergedBrandThreadKey(threadKey)) {
            repository.observeNonTrashedMessagesForMoneyRadar().map { all ->
                BrandThreadMerger.filterMessagesForMergedBrand(all, threadKey)
            }
        } else {
            repository.observeThreadMessages(threadKey)
        }

    fun observeThreadMessagesWithAttachments(threadKey: String): Flow<List<SmsMessageWithAttachments>> =
        if (BrandThreadMerger.isMergedBrandThreadKey(threadKey)) {
            repository.observeMergedBrandMessagesWithAttachments(threadKey)
        } else {
            repository.observeThreadMessagesWithAttachments(threadKey)
        }
            // Scam checks and smart chips for the conversation, computed here off the UI thread.
            .onEach { rows -> MessageInsights.warm(rows.map { it.message }) }
            .flowOn(Dispatchers.Default)

    fun refreshActiveSimSlots() {
        val slots = SimSubscriptionHelper.getActiveSimSlots(container.appContext)
        _activeSimSlots.value = slots
        if (slots.isEmpty()) {
            _selectedSubscriptionId.value = -1
        } else if (slots.none { it.subscriptionId == _selectedSubscriptionId.value }) {
            _selectedSubscriptionId.value = slots.first().subscriptionId
        }
    }

    fun selectSubscriptionId(subscriptionId: Int) {
        _selectedSubscriptionId.value = subscriptionId
    }

    fun togglePinThread(threadKey: String) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            if (keys.size == 1) {
                repository.togglePinThread(keys.first())
            } else {
                val pinnedSet = pinnedThreadKeys.value
                val anyPinned = keys.any { it in pinnedSet }
                repository.setThreadsPinnedUniform(keys, pinned = !anyPinned)
            }
        }
    }

    fun toggleStarMessage(messageId: Long, threadKey: String) {
        viewModelScope.launch {
            repository.toggleStarMessage(messageId, threadKey)
        }
    }

    fun starMessages(messageIds: List<Long>, threadKey: String) {
        if (messageIds.isEmpty()) return
        viewModelScope.launch {
            repository.starMessages(messageIds, threadKey)
        }
    }

    fun markThreadRead(threadKey: String) {
        viewModelScope.launch {
            for (key in resolveActionThreadKeys(threadKey)) {
                repository.markThreadAsRead(key)
            }
        }
    }

    fun markThreadsRead(threadKeys: List<String>) {
        if (threadKeys.isEmpty()) return
        viewModelScope.launch {
            for (key in threadKeys.flatMap { resolveActionThreadKeys(it) }.distinct()) {
                repository.markThreadAsRead(key)
            }
        }
    }

    fun markMessageAsRead(messageId: Long) {
        viewModelScope.launch {
            repository.markMessageAsRead(messageId)
        }
    }

    fun markMessageAsUnread(messageId: Long, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val marked = repository.markMessageAsUnread(messageId).getOrDefault(false)
            onDone(marked)
        }
    }

    fun markMessagesAsUnread(messageIds: List<Long>, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val marked = repository.markMessagesAsUnread(messageIds)
            onDone(marked)
        }
    }

    fun markThreadUnread(threadKey: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            val marked = repository.markThreadsAsUnread(keys) > 0
            onDone(marked)
        }
    }

    fun markThreadsUnread(threadKeys: List<String>, onDone: (Int) -> Unit = {}) {
        if (threadKeys.isEmpty()) {
            onDone(0)
            return
        }
        viewModelScope.launch {
            val resolved = threadKeys.flatMap { resolveActionThreadKeys(it) }.distinct()
            val marked = repository.markThreadsAsUnread(resolved)
            onDone(marked)
        }
    }

    fun saveMmsAttachment(
        attachment: MmsAttachmentEntity,
        destinationUri: Uri,
        onComplete: (Result<Long>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.saveAttachmentToUri(attachment, destinationUri)
            onComplete(result)
        }
    }

    fun setThreadArchived(threadKey: String, archived: Boolean) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            if (keys.size == 1) {
                repository.setThreadArchived(keys.first(), archived)
            } else {
                repository.setThreadsArchived(keys, archived)
            }
        }
    }

    fun setThreadsArchived(threadKeys: List<String>, archived: Boolean) {
        viewModelScope.launch {
            val resolved = threadKeys.flatMap { resolveActionThreadKeys(it) }.distinct()
            repository.setThreadsArchived(resolved, archived)
        }
    }

    fun requestAssignCategory(request: AssignCategoryRequest) {
        _pendingAssignCategory.value = request
    }

    fun dismissAssignCategory() {
        _pendingAssignCategory.value = null
    }

    fun assignSenderCategory(
        threadKey: String,
        senderTitle: String,
        targetCategory: SmsCategory,
        savePermanentRule: Boolean
    ) {
        viewModelScope.launch {
            for (key in resolveActionThreadKeys(threadKey)) {
                repository.assignSenderCategory(
                    threadKey = key,
                    displaySender = senderTitle,
                    targetCategory = targetCategory,
                    savePermanentRule = savePermanentRule
                )
            }
        }
    }

    fun assignSendersCategory(
        targets: List<Pair<String, String>>,
        targetCategory: SmsCategory,
        savePermanentRule: Boolean
    ) {
        if (targets.isEmpty()) return
        viewModelScope.launch {
            for ((threadKey, senderTitle) in targets.distinctBy { it.first }) {
                for (key in resolveActionThreadKeys(threadKey)) {
                    repository.assignSenderCategory(
                        threadKey = key,
                        displaySender = senderTitle,
                        targetCategory = targetCategory,
                        savePermanentRule = savePermanentRule
                    )
                }
            }
        }
    }

    /**
     * Keeps the person you just texted in Android's share sheet (direct share). Never for a locked or hidden chat, nor
     * while App Lock is on. Runs off the main thread: the contact lookup can hit the contacts database.
     */
    private fun refreshDirectShare(destination: String) {
        viewModelScope.launch(Dispatchers.IO) {
            if (!repository.mayShowInDirectShare(destination)) return@launch
            val title = runCatching { container.contactCache.resolveContactName(destination) }.getOrNull() ?: destination
            ConversationShortcuts.pushConversation(container.appContext, destination, title)
        }
    }

    fun sendSms(
        recipient: String,
        body: String,
        onResult: (Result<String>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.sendOutgoingSms(
                destinationAddress = recipient,
                body = body,
                subscriptionId = _selectedSubscriptionId.value
            )
            if (result.isSuccess) refreshDirectShare(recipient)
            onResult(result)
        }
    }

    fun sendSmsWithQuote(
        recipient: String,
        body: String,
        replyToMessageId: Long?,
        onResult: (Result<String>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.sendOutgoingSms(
                destinationAddress = recipient,
                body = body,
                replyToMessageId = replyToMessageId,
                subscriptionId = _selectedSubscriptionId.value
            )
            if (result.isSuccess) refreshDirectShare(recipient)
            onResult(result)
        }
    }

    fun updateReplyQuoteMode(mode: ReplyQuoteMode) {
        viewModelScope.launch {
            settingsStore.updateSettings { current ->
                current.copy(replyQuoteMode = mode)
            }
        }
    }

    fun sendMms(
        recipients: List<String>,
        body: String,
        subject: String?,
        attachments: List<PendingMmsAttachment>,
        replyToMessageId: Long? = null,
        onResult: (Result<String>) -> Unit
    ) {
        viewModelScope.launch {
            val result = repository.sendOutgoingMms(
                recipients = recipients,
                body = body,
                subject = subject,
                attachments = attachments,
                replyToMessageId = replyToMessageId,
                subscriptionId = _selectedSubscriptionId.value
            )
            result.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Failed to send MMS"
                _mmsStatusMessage.value = msg
            }
            onResult(result)
        }
    }

    fun sendReaction(
        targetMessageId: Long,
        emoji: String,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = repository.sendReaction(targetMessageId, emoji)
            onResult(result)
        }
    }

    fun downloadPendingMms(
        messageId: Long,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = repository.downloadMmsByMessageId(messageId)
            onResult(result)
        }
    }

    fun retryFailedMessage(
        messageId: Long,
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = repository.retryFailedMessage(messageId)
            result.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "Retry failed"
                _mmsStatusMessage.value = msg
            }
            onResult(result)
        }
    }

    fun deleteSingleMessage(messageId: Long) {
        viewModelScope.launch {
            repository.moveSingleMessageToTrash(messageId)
        }
    }

    fun deleteSingleMessages(messageIds: List<Long>) {
        if (messageIds.isEmpty()) return
        viewModelScope.launch {
            for (id in messageIds.distinct()) {
                repository.moveSingleMessageToTrash(id)
            }
        }
    }

    fun deleteThread(threadKey: String) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            if (keys.size == 1) {
                repository.moveThreadToTrash(keys.first())
            } else {
                repository.moveThreadsToTrash(keys)
            }
        }
    }

    fun deleteThreads(threadKeys: List<String>) {
        viewModelScope.launch {
            val resolved = threadKeys.flatMap { resolveActionThreadKeys(it) }.distinct()
            repository.moveThreadsToTrash(resolved)
        }
    }

    fun restoreTrashedMessage(messageId: Long, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val restored = repository.restoreTrashedMessage(messageId)
            onDone(restored)
        }
    }

    fun restoreTrashedConversation(trashGroupId: String, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val restoredCount = repository.restoreTrashedConversation(trashGroupId)
            onDone(restoredCount)
        }
    }

    fun emptyTrash(onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val purged = repository.emptyTrash()
            onDone(purged)
        }
    }

    suspend fun countActiveMessagesInCategory(category: SmsCategory): Int =
        repository.countActiveMessagesInCategory(category)

    fun deleteAllInCategory(category: SmsCategory, onDone: (Int) -> Unit) {
        viewModelScope.launch {
            val moved = repository.moveAllActiveInCategoryToTrash(category)
            onDone(moved)
        }
    }

    fun markAllReadInCategory(category: SmsCategory, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val marked = repository.markAllActiveInCategoryAsRead(category)
            onDone(marked)
        }
    }

    fun markAllUnreadInCategory(category: SmsCategory, onDone: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val marked = repository.markAllActiveInCategoryAsUnread(category)
            onDone(marked)
        }
    }

    fun deleteAllMessagesInApp() {
        viewModelScope.launch {
            repository.deleteAllMessagesInApp()
            _deviceSystemSmsCount.value = 0
        }
    }

    fun seedDemoInbox() {
        viewModelScope.launch {
            repository.seedEmulatorDemoInbox()
        }
    }

    // Settings updates
    fun setSectionAutoDeleteDays(category: SmsCategory?, days: Int) {
        viewModelScope.launch {
            val updated = settingsStore.setSectionAutoDeleteDays(category, days)
            workScheduler.syncAutoDeleteWork(updated)
            workScheduler.syncPromotionalCleanupSchedule(updated.promoAutoDeleteDays)
            workScheduler.syncOtpCleanupSchedule(updated.otpAutoDeleteDays)
            if (days > 0) {
                if (category == null) {
                    repository.purgeAllConfiguredExpiredMessages(updated)
                } else {
                    repository.purgeExpiredMessagesForCategory(category, updated.autoDeleteDaysFor(category))
                }
            }
        }
    }

    fun setTrashAutoDeleteDays(days: Int) {
        viewModelScope.launch {
            val updated = settingsStore.setTrashAutoDeleteDays(days)
            workScheduler.syncTrashCleanupSchedule(updated.effectiveTrashAutoDeleteDays())
            if (updated.effectiveTrashAutoDeleteDays() > 0) {
                repository.purgeExpiredTrashedMessages(updated.effectiveTrashAutoDeleteDays())
            }
        }
    }

    fun setPromoAutoDeleteDays(days: Int) {
        setSectionAutoDeleteDays(SmsCategory.PROMOTIONAL, days)
    }

    fun setOtpAutoDeleteDays(days: Int) {
        setSectionAutoDeleteDays(SmsCategory.OTP, days)
    }

    fun updatePromoAutoDeleteDays(days: Int) {
        setSectionAutoDeleteDays(SmsCategory.PROMOTIONAL, days)
    }

    fun updateOtpAutoDeleteDays(days: Int) {
        setSectionAutoDeleteDays(SmsCategory.OTP, days)
    }

    fun updateLeftSwipeAction(action: LeftSwipeAction) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(leftSwipeAction = action) }
        }
    }

    fun updateRightSwipeAction(action: LeftSwipeAction) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(rightSwipeAction = action) }
        }
    }

    fun updateUnarchiveOnNewSms(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(unarchiveOnNewSms = enabled) }
        }
    }

    fun updateSmsFontSize(size: SmsFontSize) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(smsFontSize = size) }
        }
    }

    fun updateSmsFontBold(bold: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(smsFontBold = bold) }
        }
    }

    fun updateThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(themeMode = mode) }
        }
    }

    fun updateRcsChatsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(rcsChatsEnabled = enabled) }
        }
    }

    fun updateAutoDownloadMms(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(autoDownloadMms = enabled) }
        }
    }

    fun updateSendReadReceipts(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(sendReadReceipts = enabled) }
        }
    }

    fun updateMergeBrandThreadsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(mergeBrandThreadsEnabled = enabled) }
        }
    }

    fun updateSenderBuzzCooldownEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(senderBuzzCooldownEnabled = enabled) }
        }
    }

    fun updateDuplicateSmsCollapseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(duplicateSmsCollapseEnabled = enabled) }
        }
    }

    fun snoozeThread(threadKey: String, wakeUpMillis: Long) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            repository.snoozeThreads(keys, wakeUpMillis)
        }
    }

    fun unsnoozeThread(threadKey: String) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            for (k in keys) {
                repository.unsnoozeThread(k)
            }
        }
    }

    fun wakeUpDueSnoozedThreads() {
        viewModelScope.launch {
            repository.wakeUpDueSnoozedThreads()
            repository.syncPendingSnoozedThreads()
        }
    }

    fun togglePinMessageInThread(threadKey: String, messageId: Long) {
        viewModelScope.launch {
            repository.togglePinMessageInThread(threadKey, messageId)
        }
    }

    fun markRefundCredited(messageId: Long) {
        viewModelScope.launch {
            repository.setRefundStatusOverride(messageId, PendingRefundTrackerEngine.OVERRIDE_CREDITED)
        }
    }

    fun dismissRefund(messageId: Long) {
        viewModelScope.launch {
            repository.setRefundStatusOverride(messageId, PendingRefundTrackerEngine.OVERRIDE_DISMISSED)
        }
    }

    fun updateRegionOverride(regionCode: String) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(regionOverride = regionCode) }
            repository.rerunCategorizationOnAllMessages()
        }
    }

    fun saveDriveDestination(uriString: String, fileName: String) {
        viewModelScope.launch {
            var newSchedule: BackupSchedule? = null
            var customDays = 7
            settingsStore.updateSettings { current ->
                // Default to Weekly once both Drive URI and passphrase are set
                val resolvedSchedule = if (current.backupSchedule == BackupSchedule.OFF &&
                    uriString.isNotBlank() &&
                    current.backupPassphrase.isNotBlank()
                ) {
                    BackupSchedule.WEEKLY
                } else {
                    current.backupSchedule
                }
                newSchedule = resolvedSchedule
                customDays = current.customBackupDays
                current.copy(
                    persistedDriveUri = uriString,
                    driveFileName = fileName,
                    backupSchedule = resolvedSchedule
                )
            }
            newSchedule?.let { workScheduler.syncBackupSchedule(it, customDays) }
        }
    }

    fun saveBackupPassphrase(passphrase: String) {
        viewModelScope.launch {
            var newSchedule: BackupSchedule? = null
            var customDays = 7
            settingsStore.updateSettings { current ->
                // Default to Weekly once both Drive URI and passphrase are set
                val resolvedSchedule = if (current.backupSchedule == BackupSchedule.OFF &&
                    current.persistedDriveUri.isNotBlank() &&
                    passphrase.isNotBlank()
                ) {
                    BackupSchedule.WEEKLY
                } else {
                    current.backupSchedule
                }
                newSchedule = resolvedSchedule
                customDays = current.customBackupDays
                current.copy(
                    backupPassphrase = passphrase,
                    backupSchedule = resolvedSchedule
                )
            }
            newSchedule?.let { workScheduler.syncBackupSchedule(it, customDays) }
        }
    }

    fun updateBackupSchedule(schedule: BackupSchedule, customDays: Int) {
        viewModelScope.launch {
            val safeDays = customDays.coerceIn(1, 365)
            settingsStore.updateSettings {
                it.copy(backupSchedule = schedule, customBackupDays = safeDays)
            }
            workScheduler.syncBackupSchedule(schedule, safeDays)
        }
    }

    fun runManualBackupNow(onComplete: (Result<Int>) -> Unit) {
        if (!_isBackupInProgress.compareAndSet(false, true)) {
            onComplete(Result.failure(IllegalStateException("Backup or restore is already in progress.")))
            return
        }
        viewModelScope.launch {
            try {
                val snap = settingsStore.getSettingsSnapshot()
                if (snap.persistedDriveUri.isBlank() || snap.backupPassphrase.isBlank()) {
                    onComplete(Result.failure(IllegalStateException("Backup URI or passphrase missing.")))
                    return@launch
                }
                val uri = Uri.parse(snap.persistedDriveUri)
                val result = repository.exportEncryptedBackupToUri(uri, snap.backupPassphrase)
                onComplete(result)
            } finally {
                _isBackupInProgress.value = false
            }
        }
    }

    fun runRestoreFromUri(
        sourceUri: Uri,
        passphrase: String,
        onComplete: (Result<RestoreSummary>) -> Unit
    ) {
        if (!_isBackupInProgress.compareAndSet(false, true)) {
            onComplete(Result.failure(IllegalStateException("Backup or restore is already in progress.")))
            return
        }
        viewModelScope.launch {
            try {
                val result = repository.restoreEncryptedBackupFromUri(sourceUri, passphrase)
                onComplete(result)
            } finally {
                _isBackupInProgress.value = false
            }
        }
    }

    fun updateAppLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(appLockEnabled = enabled) }
            if (enabled) ConversationShortcuts.removeAllConversations(container.appContext)
            com.example.widget.TraiSmsWidgetUpdater.requestUpdate(container.appContext)
        }
    }

    fun updateMoneyBillsLockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(moneyBillsLockEnabled = enabled) }
        }
    }

    fun updateReminderDestination(destination: ReminderDestination) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(reminderDestination = destination) }
        }
    }

    fun upsertAutomationRule(rule: AutomationRuleEntity) {
        viewModelScope.launch {
            repository.upsertAutomationRule(rule)
        }
    }

    fun setAutomationRuleEnabled(ruleId: Long, enabled: Boolean) {
        viewModelScope.launch {
            repository.setAutomationRuleEnabled(ruleId, enabled)
        }
    }

    fun deleteAutomationRule(ruleId: Long) {
        viewModelScope.launch {
            repository.deleteAutomationRule(ruleId)
        }
    }

    fun updateDailyDigest(enabled: Boolean, hourOfDay: Int, minute: Int = 0) {
        viewModelScope.launch {
            val safeHour = hourOfDay.coerceIn(0, 23)
            val safeMinute = minute.coerceIn(0, 59)
            settingsStore.updateSettings {
                it.copy(
                    dailyDigestEnabled = enabled,
                    dailyDigestHour = safeHour,
                    dailyDigestMinute = safeMinute
                )
            }
            workScheduler.syncDailyDigestSchedule(enabled, safeHour, safeMinute, realign = true)
        }
    }

    fun sendDailyDigestPreviewNow() {
        viewModelScope.launch {
            val currentSettings = settings.value
            val (title, body) = DailyDigestEngine.formatNotificationContent(
                digest = dailyDigestSummary.value,
                redactForAppLock = currentSettings.appLockEnabled
            )
            container.notificationHelper.postDailyDigestNotification(title, body)
        }
    }

    private val _storageCleanupSummary = MutableStateFlow<StorageCleanupSummary?>(null)
    val storageCleanupSummary: StateFlow<StorageCleanupSummary?> = _storageCleanupSummary.asStateFlow()

    fun refreshStorageCleanupSummary() {
        _storageCleanupSummary.value = null
        viewModelScope.launch {
            _storageCleanupSummary.value = runCatching { repository.buildStorageCleanupSummary() }.getOrNull()
        }
    }

    fun trashOldPromotions() {
        viewModelScope.launch {
            val moved = runCatching { repository.trashOldPromotions() }.getOrDefault(0)
            _mmsStatusMessage.value = "Moved $moved old promotions to Trash"
            _storageCleanupSummary.value = runCatching { repository.buildStorageCleanupSummary() }.getOrNull()
        }
    }

    fun trashOldOtps() {
        viewModelScope.launch {
            val moved = runCatching { repository.trashOldOtps() }.getOrDefault(0)
            _mmsStatusMessage.value = "Moved $moved old OTPs to Trash"
            _storageCleanupSummary.value = runCatching { repository.buildStorageCleanupSummary() }.getOrNull()
        }
    }

    suspend fun findRecentlyReceivedOtpSource(text: String): String? = repository.findRecentlyReceivedOtpSource(text)

    private val _noisySenders = MutableStateFlow<List<NoisySender>>(emptyList())
    val noisySenders: StateFlow<List<NoisySender>> = _noisySenders.asStateFlow()

    fun refreshNoisySenders() {
        viewModelScope.launch {
            val muted = mutedThreadKeys.value
            _noisySenders.value = runCatching { repository.findNoisySenders() }.getOrDefault(emptyList()).map { row ->
                NoisySender(
                    threadKey = row.threadKey,
                    rawAddress = row.rawAddress,
                    title = PhoneAndSenderNormalizer.formatSenderTitle(row.rawAddress),
                    messageCount = row.messageCount,
                    isMuted = row.threadKey in muted,
                    ruleSenderTerm = (BrandThreadMerger.extractBrandToken(row.rawAddress, threadKey = "") ?: row.rawAddress)
                        .lowercase(Locale.ROOT)
                )
            }
        }
    }

    /** Noisy-sender cleanup actions. Auto-trash only ever matches this sender's PROMOTIONAL messages. */
    fun applyNoisySenderAction(sender: NoisySender, action: NoisySenderAction) {
        viewModelScope.launch {
            runCatching {
                when (action) {
                    NoisySenderAction.BLOCK ->
                        repository.blockSender(sender.threadKey, sender.rawAddress, sender.title, "Noisy sender")
                    NoisySenderAction.MUTE -> repository.setThreadMuted(sender.threadKey, muted = true)
                    NoisySenderAction.AUTO_TRASH -> repository.upsertAutomationRule(
                        AutomationRuleEntity(
                            name = "Auto-trash ${sender.title} promotions",
                            senderContains = sender.ruleSenderTerm,
                            categoryFilter = SmsCategory.PROMOTIONAL.name,
                            actionType = AutomationRuleAction.MOVE_TO_TRASH
                        )
                    )
                }
            }
            refreshNoisySenders()
        }
    }

    fun updateAlsoBlockCalls(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(alsoBlockCalls = enabled) } }
    }

    fun updateBirthdayWishesEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(birthdayWishesEnabled = enabled) }
            WorkScheduler.syncBirthdayWishSchedule(container.appContext, enabled)
        }
    }

    fun saveMonthlyBudgets(budgets: Map<String, Double>) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(monthlyBudgets = budgets) } }
    }

    fun confirmUnusualDebit(messageId: Long) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(confirmedUnusualDebitIds = it.confirmedUnusualDebitIds + messageId) }
        }
    }

    /** Saves (or, when blank, deletes) the private note pinned to [threadKey]. */
    fun savePrivateNote(threadKey: String, text: String) {
        viewModelScope.launch {
            settingsStore.updateSettings { s ->
                val notes = if (text.isBlank()) s.conversationNotes - threadKey else s.conversationNotes + (threadKey to text)
                s.copy(conversationNotes = notes)
            }
        }
    }

    fun updateUndoSendEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(undoSendEnabled = enabled) } }
    }

    fun updateDeliveryDayCardEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(deliveryDayCardEnabled = enabled) } }
    }

    fun updateTravelDayCardEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsStore.updateSettings { it.copy(travelDayCardEnabled = enabled) } }
    }

    fun updateNotificationSwipeMarksRead(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(notificationSwipeMarksRead = enabled) }
        }
    }

    fun updateMarkOtpReadOnCopy(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(markOtpReadOnCopy = enabled) }
        }
    }

    fun updateAutoClearOtpClipboard(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(autoClearOtpClipboard = enabled) }
        }
    }

    fun updateAutoMarkMutedRead(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(autoMarkMutedRead = enabled) }
        }
    }

    fun addQuickReplyTemplate(text: String) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.withAddedQuickReply(text) }
        }
    }

    fun updateQuickReplyTemplate(index: Int, text: String) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.withUpdatedQuickReply(index, text) }
        }
    }

    fun moveQuickReplyTemplateUp(index: Int) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.withMovedQuickReplyUp(index) }
        }
    }

    fun deleteQuickReplyTemplate(index: Int) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.withDeletedQuickReply(index) }
        }
    }

    fun resetQuickReplyTemplates() {
        viewModelScope.launch {
            settingsStore.updateSettings { it.withResetQuickReplies() }
        }
    }

    suspend fun getExportableMessagesForCategory(category: SmsCategory): List<ExportableMessage> =
        repository.getExportableMessagesForCategory(category)

    fun writeExportToUri(
        targetUri: Uri,
        format: ExportFormat,
        title: String,
        messages: List<ExportableMessage>,
        onResult: (Result<Int>) -> Unit
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                MessageExportEngine.writeExportToUri(
                    context = container.appContext,
                    targetUri = targetUri,
                    format = format,
                    title = title,
                    messages = messages
                )
            }
            onResult(result)
        }
    }

    fun shareExport(
        format: ExportFormat,
        fileNamePrefix: String,
        title: String,
        messages: List<ExportableMessage>,
        onResult: (Result<Uri>) -> Unit
    ) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                MessageExportEngine.stageExportForShare(
                    context = container.appContext,
                    format = format,
                    fileNamePrefix = fileNamePrefix,
                    title = title,
                    messages = messages
                )
            }
            onResult(result)
        }
    }

    fun rerunCategorizationOnAll(onComplete: (Int) -> Unit) {
        viewModelScope.launch {
            val count = repository.rerunCategorizationOnAllMessages()
            onComplete(count)
        }
    }

    fun observeThreadReminders(threadKey: String): Flow<List<SmsReminderEntity>> =
        if (BrandThreadMerger.isMergedBrandThreadKey(threadKey)) {
            repository.observeRemindersForMergedBrand(threadKey)
        } else {
            repository.observeActiveRemindersForThread(threadKey)
        }

    fun setSmsReminder(
        message: SmsMessageEntity,
        senderDisplay: String,
        noteText: String,
        remindAtMillis: Long,
        onComplete: (Result<SmsReminderEntity>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = runCatching {
                repository.upsertSmsReminder(
                    message = message,
                    senderDisplay = senderDisplay,
                    noteText = noteText,
                    remindAtMillis = remindAtMillis
                )
            }
            onComplete(result)
        }
    }

    fun snoozeSmsReminder(reminderId: Long, minutes: Int = 15, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.snoozeSmsReminder(reminderId, minutes) }
            onComplete()
        }
    }

    fun completeSmsReminder(reminderId: Long, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.completeSmsReminder(reminderId) }
            onComplete()
        }
    }

    fun deleteSmsReminder(reminderId: Long, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.deleteSmsReminder(reminderId) }
            onComplete()
        }
    }

    fun syncPendingReminders() {
        viewModelScope.launch {
            runCatching { repository.syncPendingReminders() }
        }
    }

    fun setMoneyTransactionExcluded(messageId: Long, excluded: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setMoneyMessageExcluded(messageId, excluded) }
        }
    }

    fun selectMoneyPeriod(period: MoneyPeriod) {
        _moneyPeriod.value = period
    }

    fun selectMoneyAccount(accountLast4: String?) {
        _selectedMoneyAccount.value = if (_selectedMoneyAccount.value == accountLast4) null else accountLast4
    }

    fun markBillPaid(messageId: Long, threadKey: String) {
        viewModelScope.launch {
            runCatching { repository.setBillPaymentStatus(messageId, threadKey, BillPaymentStatus.PAID) }
        }
    }

    fun markBillUnpaid(messageId: Long, threadKey: String) {
        viewModelScope.launch {
            runCatching { repository.setBillPaymentStatus(messageId, threadKey, BillPaymentStatus.UNPAID) }
        }
    }

    /**
     * "Not a bill": remembers [bill]'s sender and wording so it and messages like it leave the Bills tab.
     * Returns the rule so the screen can offer Undo.
     */
    fun markNotABill(bill: BillRadarItem): NotABillRule {
        val rule = NotABillMemory.ruleFor(bill.sourceMessage, bill.billerTitle, System.currentTimeMillis())
        viewModelScope.launch {
            runCatching { repository.addNotABillRule(rule) }
        }
        return rule
    }

    /** Undo, or "Show as bills again" for a remembered choice. */
    fun forgetNotABill(rule: NotABillRule) {
        viewModelScope.launch {
            runCatching { repository.removeNotABillRule(rule) }
        }
    }

    fun clearBillPaymentOverride(messageId: Long) {
        viewModelScope.launch {
            runCatching { repository.clearBillPaymentState(messageId) }
        }
    }

    fun markParcelDelivered(messageId: Long, threadKey: String) {
        viewModelScope.launch {
            runCatching { repository.setParcelDeliveryStatus(messageId, threadKey, ParcelDeliveryStatus.DELIVERED) }
        }
    }

    fun markParcelActive(messageId: Long, threadKey: String) {
        viewModelScope.launch {
            runCatching { repository.setParcelDeliveryStatus(messageId, threadKey, ParcelDeliveryStatus.ACTIVE) }
        }
    }

    fun clearParcelDeliveryOverride(messageId: Long) {
        viewModelScope.launch {
            runCatching { repository.clearParcelDeliveryState(messageId) }
        }
    }

    // --- Release 1: Locked Vault (#1), Blocked Senders & Batch 1909 (#2), VIP & Quiet Hours (#3) ---

    fun setConversationLock(
        threadKey: String,
        mode: ChatLockMode?,
        onDone: (ChatLockMode?) -> Unit = {}
    ) {
        viewModelScope.launch {
            runCatching {
                repository.setConversationLock(threadKey, mode)
            }
            onDone(mode)
        }
    }

    fun setThreadLocked(threadKey: String, locked: Boolean, onDone: (Boolean) -> Unit = {}) {
        setConversationLock(
            threadKey = threadKey,
            mode = if (locked) ChatLockMode.HIDDEN_VAULT else null,
            onDone = { onDone(it != null) }
        )
    }

    fun setCustomChatLockPin(pin: String, onDone: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val saved = runCatching { repository.setCustomChatLockPin(pin) }.getOrDefault(false)
            onDone(saved)
        }
    }

    fun clearCustomChatLockPin(onDone: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching { repository.clearCustomChatLockPin() }
            onDone()
        }
    }

    fun setChatLockAllowBiometric(allowed: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setChatLockAllowBiometric(allowed) }
        }
    }

    fun verifyCustomChatLockPin(candidatePin: String): Boolean =
        repository.verifyCustomChatLockPin(candidatePin, settings.value)

    fun chatLockPinLockoutRemainingMillis(): Long =
        repository.chatLockPinLockoutRemainingMillis(settings.value)

    fun lockModeForConversation(
        threadKey: String,
        lockedKeys: Set<String> = lockedThreadKeys.value,
        appSettings: AppSettings = settings.value
    ): ChatLockMode? {
        val mergedSpec = BrandThreadMerger.parseMergedBrandThreadKey(threadKey)
        if (mergedSpec != null) {
            return appSettings.lockedBrandRules[BrandThreadMerger.brandRuleKey(mergedSpec.category, mergedSpec.brandToken)]
        }
        if (threadKey !in lockedKeys) return null
        return appSettings.lockModeForThread(threadKey)
    }

    fun blockSender(
        threadKey: String,
        rawAddress: String,
        displayName: String? = null,
        reason: String? = null,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            runCatching {
                for (key in resolveActionThreadKeys(threadKey)) {
                    repository.blockSender(key, rawAddress, displayName, reason)
                }
            }
            onDone()
        }
    }

    fun unblockSender(threadKey: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            runCatching {
                for (key in resolveActionThreadKeys(threadKey)) {
                    repository.unblockSender(key)
                }
            }
            onDone()
        }
    }

    fun toggleVipSender(threadKey: String, displayName: String? = null, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val keys = resolveActionThreadKeys(threadKey)
            val isNowVip = runCatching {
                if (keys.size == 1) {
                    repository.toggleVipSender(keys.first(), displayName)
                } else {
                    val vipSet = vipThreadKeys.value
                    val targetVip = keys.none { it in vipSet }
                    keys.forEach { k ->
                        val currentlyVip = k in vipSet
                        if (currentlyVip != targetVip) {
                            repository.toggleVipSender(k, displayName)
                        }
                    }
                    targetVip
                }
            }.getOrDefault(false)
            onResult(isNowVip)
        }
    }

    fun updateQuietHoursSettings(
        enabled: Boolean,
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int
    ) {
        viewModelScope.launch {
            settingsStore.updateSettings { current ->
                current.copy(
                    quietHoursEnabled = enabled,
                    quietHoursStartHour = startHour.coerceIn(0, 23),
                    quietHoursStartMinute = startMinute.coerceIn(0, 59),
                    quietHoursEndHour = endHour.coerceIn(0, 23),
                    quietHoursEndMinute = endMinute.coerceIn(0, 59)
                )
            }
            com.example.tile.QuickSettingsTileUpdater.requestQuietModeTileUpdate(container.appContext)
        }
    }

    fun setManualQuietMode(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { current ->
                current.copy(manualQuietModeEnabled = enabled)
            }
            com.example.tile.QuickSettingsTileUpdater.requestQuietModeTileUpdate(container.appContext)
        }
    }

    fun setQuietHoursAllowOtp(allowOtp: Boolean) {
        viewModelScope.launch {
            settingsStore.updateSettings { current ->
                current.copy(quietHoursAllowOtp = allowOtp)
            }
        }
    }

    fun dismissNeedsReplyMessage(messageId: Long) {
        viewModelScope.launch {
            settingsStore.updateSettings { current ->
                val updated = (current.needsReplyDismissedMessageIds + messageId)
                    .distinct()
                    .takeLast(200)
                current.copy(needsReplyDismissedMessageIds = updated)
            }
        }
    }

    val reported1909MessageIds: StateFlow<Set<Long>> = settings
        .map { it.reported1909MessageIds.keys }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Remembers messages already reported to 1909 so the batch screen doesn't offer them a second time. */
    fun updateAppLockGraceMinutes(minutes: Int) {
        viewModelScope.launch {
            settingsStore.updateSettings { it.copy(appLockGraceMinutes = minutes.coerceIn(0, 60)) }
        }
    }

    fun markReportedTo1909(messageIds: List<Long>) {
        if (messageIds.isEmpty()) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val keepAfter = now - PrivacyAndFocusPolicy.TRAI_1909_WINDOW_MILLIS - 24L * 60L * 60L * 1000L
            settingsStore.updateSettings { current ->
                val pruned = current.reported1909MessageIds.filterValues { it >= keepAfter }
                current.copy(reported1909MessageIds = pruned + messageIds.associateWith { now })
            }
        }
    }

    fun reportBatchTo1909(
        formattedComplaints: List<String>,
        onComplete: (sentCount: Int, failedCount: Int) -> Unit
    ) {
        viewModelScope.launch {
            var sent = 0
            var failed = 0
            for (complaint in formattedComplaints) {
                val res = repository.sendOutgoingSms(
                    destinationAddress = com.example.domain.classifier.TraiDndReporter.TRAI_DND_SHORTCODE,
                    body = complaint,
                    subscriptionId = _selectedSubscriptionId.value
                )
                if (res.isSuccess) sent++ else failed++
            }
            onComplete(sent, failed)
        }
    }

    companion object {
        fun provideFactory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return MainViewModel(container) as T
                }
            }
    }
}

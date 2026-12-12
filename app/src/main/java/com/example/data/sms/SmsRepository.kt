package com.example.data.sms

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.room.withTransaction
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AutomationRuleBackupRecord
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupMessageRecord
import com.example.data.crypto.BackupSenderRuleRecord
import com.example.data.crypto.BackupSettingsSnapshot
import com.example.data.crypto.BillPaymentBackupRecord
import com.example.data.crypto.BlockedSenderBackupRecord
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.ChatLockPinEngine
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.crypto.LockedThreadBackupRecord
import com.example.data.crypto.MutedThreadBackupRecord
import com.example.data.crypto.NotABillRule
import com.example.data.crypto.ParcelDeliveryBackupRecord
import com.example.data.crypto.ScheduledBackupRecord
import com.example.data.crypto.SenderNicknameBackupRecord
import com.example.data.crypto.SmsReminderBackupRecord
import com.example.data.crypto.StarredBackupFingerprint
import com.example.data.crypto.VipSenderBackupRecord
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.BillPaymentStateEntity
import com.example.data.db.BillPaymentStatus
import com.example.data.db.BlockedSenderEntity
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.LockedThreadEntity
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.MutedThreadEntity
import com.example.data.db.ParcelDeliveryStateEntity
import com.example.data.db.ParcelDeliveryStatus
import com.example.data.db.PinnedThreadEntity
import com.example.data.db.ScheduledSmsStatus
import com.example.data.db.SenderCategoryRuleEntity
import com.example.data.db.SenderMessageCount
import com.example.data.db.SenderNicknameEntity
import com.example.data.db.SenderRuleDao
import com.example.data.db.SmsCategory
import com.example.data.db.SmsDao
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsMessageWithAttachments
import com.example.data.db.SmsReminderEntity
import com.example.data.db.SmsReminderStatus
import com.example.data.db.StarredMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.db.TraiSmsDatabase
import com.example.data.db.TrashItem
import com.example.data.db.VipSenderEntity
import com.example.domain.automation.InboxAutomationEngine
import com.example.domain.classifier.BrandThreadMerger
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchFilter
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.RegionProfileDetector
import com.example.domain.classifier.SmsCategorizationPipeline
import com.example.domain.finance.BudgetCategory
import com.example.domain.finance.BudgetEngine
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.NotABillMemory
import com.example.domain.security.IncomingNotificationDecision
import com.example.domain.security.PrivacyAndFocusPolicy
import com.example.tile.QuickSettingsTileUpdater
import com.example.widget.TraiSmsWidgetUpdater
import com.example.worker.WorkScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class SyncProgressState(
    val isSyncing: Boolean = false,
    val importedCount: Int = 0
)

data class RestoreSummary(
    val insertedCount: Int,
    val skippedDuplicates: Int,
    val restoredRulesCount: Int
)

/**
 * Central offline SMS/MMS repository coordinating SQLCipher Room persistence, Android `Telephony.Sms`
 * & `Telephony.Mms` ContentProvider synchronization, Multi-Layer Categorization, Archive/Swipe rules,
 * Google Messages-style RCS/SMS fallback reactions, and SAF AES-GCM Backups.
 */
class SmsRepository(
    context: Context,
    private val smsDao: SmsDao,
    private val senderRuleDao: SenderRuleDao,
    private val settingsStore: EncryptedSettingsStore,
    private val regionDetector: RegionProfileDetector,
    private val pipeline: SmsCategorizationPipeline,
    val contactCache: ContactLookupCache,
    val systemSmsHelper: SystemSmsHelper,
    private val notificationHelper: SmsNotificationHelper,
    private val database: TraiSmsDatabase? = null
) {
    private val appContext = context.applicationContext
    private val importMutex = Mutex()
    private val livePersistMutex = Mutex()
    private val rerunCategorizationMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val notifiedMessageKeysLock = Any()
    private val notifiedMessageKeys = LinkedHashSet<String>()

    @Volatile
    var mmsSendTimeoutMs: Long = DEFAULT_MMS_SEND_TIMEOUT_MS

    private val watchdogScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingMmsWatchdogs = ConcurrentHashMap<Long, Job>()

    // Message id -> when this process (re)started sending it. Stale-SENDING recovery targets rows orphaned by a
    // process death; a retry keeps the message's original (old) timestamp and must not be failed right away by
    // the next sync. Cleared by the send-status callbacks.
    private val sendStartedAtMillis = ConcurrentHashMap<Long, Long>()

    // Messages with a failed part in the current send attempt: a later part's success or delivery report must not
    // turn them into SENT/DELIVERED. Cleared when a retry starts.
    private val sendPartFailed: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    private fun scheduleMmsSendWatchdog(messageId: Long) {
        if (messageId <= 0L) return
        pendingMmsWatchdogs.remove(messageId)?.cancel()
        val timeoutMs = mmsSendTimeoutMs.coerceAtLeast(1L)
        val job = watchdogScope.launch {
            delay(timeoutMs)
            try {
                val current = smsDao.getMessageById(messageId)
                if (current != null && !current.isIncoming && current.deliveryStatus == "SENDING") {
                    smsDao.updateDeliveryStatus(messageId, "FAILED")
                    current.systemMmsId?.let { sysMmsId ->
                        systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_FAILED)
                    }
                    systemSmsHelper.deleteSendPduFilesForMessage(messageId)
                }
            } finally {
                coroutineContext[Job]?.let { currentJob ->
                    pendingMmsWatchdogs.remove(messageId, currentJob)
                }
            }
        }
        pendingMmsWatchdogs[messageId] = job
    }

    private fun cancelMmsSendWatchdog(messageId: Long) {
        pendingMmsWatchdogs.remove(messageId)?.cancel()
    }

    suspend fun recoverStaleSendingMessages(
        nowMillis: Long = System.currentTimeMillis(),
        maxAgeMillis: Long = STALE_SENDING_RECOVERY_AGE_MS
    ): Int = withContext(Dispatchers.IO) {
        val cutoffMillis = nowMillis - maxAgeMillis.coerceAtLeast(0L)
        val stale = smsDao.getStaleSendingMessages(cutoffMillis)
        if (stale.isEmpty()) return@withContext 0
        var recoveredCount = 0
        for (msg in stale) {
            val restartedAt = sendStartedAtMillis[msg.id]
            if (restartedAt != null && restartedAt >= cutoffMillis) continue
            sendStartedAtMillis.remove(msg.id)
            cancelMmsSendWatchdog(msg.id)
            smsDao.updateDeliveryStatus(msg.id, "FAILED")
            if (msg.transportType != "MMS") {
                msg.systemSmsId?.let { systemSmsHelper.updateSystemSmsType(it, Telephony.Sms.MESSAGE_TYPE_FAILED) }
            }
            if (msg.transportType == "MMS") {
                msg.systemMmsId?.let { sysMmsId ->
                    systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_FAILED)
                }
                systemSmsHelper.deleteSendPduFilesForMessage(msg.id)
            }
            recoveredCount++
        }
        recoveredCount
    }

    private fun markNotificationDispatchedIfNew(key: String): Boolean = synchronized(notifiedMessageKeysLock) {
        if (!notifiedMessageKeys.add(key)) return false
        while (notifiedMessageKeys.size > 500) {
            val iterator = notifiedMessageKeys.iterator()
            if (iterator.hasNext()) {
                iterator.next()
                iterator.remove()
            }
        }
        true
    }

    private val _syncProgress = MutableStateFlow(SyncProgressState())
    val syncProgress: StateFlow<SyncProgressState> = _syncProgress.asStateFlow()

    fun observeCategoryThreads(
        category: SmsCategory,
        unreadOnly: Boolean = false
    ): Flow<List<ThreadSummary>> {
        val baseFlow = if (unreadOnly) {
            smsDao.observeUnreadCategoryThreads(category)
        } else {
            smsDao.observeCategoryThreads(category)
        }
        return enrichThreadSummaries(baseFlow, sortPinnedFirst = true)
    }

    fun searchActiveThreads(query: String): Flow<List<ThreadSummary>> {
        val trimmed = query.trim()
        val escaped = query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        val baseFlow = smsDao.searchActiveThreads(escaped)
        val nicknameDao = database?.senderNicknameDao()
        val combinedFlow = if (nicknameDao == null || trimmed.isEmpty()) {
            baseFlow
        } else {
            combine(baseFlow, nicknameDao.observeAllNicknames()) { sqlThreads, allNicknames ->
                val matchingKeys = allNicknames
                    .filter { it.nickname.contains(trimmed, ignoreCase = true) }
                    .map { it.senderKey }
                    .distinct()
                if (matchingKeys.isEmpty()) {
                    sqlThreads
                } else {
                    val existingKeys = sqlThreads.mapTo(HashSet()) { it.threadKey }
                    val extraKeys = matchingKeys.filterNot { it in existingKeys }
                    if (extraKeys.isEmpty()) {
                        sqlThreads
                    } else {
                        val extraThreads = withContext(Dispatchers.IO) {
                            extraKeys.chunked(500).flatMap { chunk ->
                                smsDao.getActiveThreadsByKeys(chunk)
                            }
                        }
                        (sqlThreads + extraThreads).distinctBy { it.threadKey }
                    }
                }
            }
        }
        return enrichThreadSummaries(combinedFlow, sortPinnedFirst = true, excludeAllLocked = true)
    }

    fun canonicalNicknameKey(threadKeyOrAddress: String): String {
        val trimmed = threadKeyOrAddress.trim()
        if (trimmed.isEmpty()) return "UNKNOWN_SENDER"
        if (trimmed.startsWith("NUM_") || trimmed.startsWith("GRP_") || trimmed == "UNKNOWN_SENDER") {
            return trimmed
        }
        return PhoneAndSenderNormalizer.normalizeThreadKey(trimmed)
    }

    fun observeSenderNicknames(): Flow<Map<String, String>> {
        val nicknameDao = database?.senderNicknameDao() ?: return flowOf(emptyMap())
        return nicknameDao.observeAllNicknames().map { list ->
            list.associate { it.senderKey to it.nickname }
        }
    }

    suspend fun setSenderNickname(threadKeyOrAddress: String, nickname: String) = withContext(Dispatchers.IO) {
        val nicknameDao = database?.senderNicknameDao() ?: return@withContext
        val key = canonicalNicknameKey(threadKeyOrAddress)
        val clean = nickname.trim()
        if (clean.isEmpty()) {
            nicknameDao.deleteNickname(key)
        } else {
            nicknameDao.upsertNickname(
                SenderNicknameEntity(
                    senderKey = key,
                    nickname = clean,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun clearSenderNickname(threadKeyOrAddress: String) = withContext(Dispatchers.IO) {
        database?.senderNicknameDao()?.deleteNickname(canonicalNicknameKey(threadKeyOrAddress))
    }

    fun observeMutedThreadKeys(): Flow<Set<String>> {
        val mutedDao = database?.mutedThreadDao() ?: return flowOf(emptySet())
        return mutedDao.observeMutedThreadKeys().map { it.toHashSet() }
    }

    suspend fun toggleMuteThread(threadKey: String, autoMarkRead: Boolean? = null): Boolean = withContext(Dispatchers.IO) {
        val mutedDao = database?.mutedThreadDao() ?: return@withContext false
        clearTimedMute(listOf(threadKey))
        val existing = mutedDao.getMutedThread(threadKey)
        if (existing != null) {
            mutedDao.unmuteThread(threadKey)
            false
        } else {
            val resolvedAutoMark = autoMarkRead ?: runCatching {
                settingsStore.getSettingsSnapshot().autoMarkMutedRead
            }.getOrDefault(false)
            mutedDao.muteThread(
                MutedThreadEntity(
                    threadKey = threadKey,
                    autoMarkRead = resolvedAutoMark,
                    mutedAtMillis = System.currentTimeMillis()
                )
            )
            true
        }
    }

    suspend fun setThreadMuted(threadKey: String, muted: Boolean, autoMarkRead: Boolean = false) = withContext(Dispatchers.IO) {
        val mutedDao = database?.mutedThreadDao() ?: return@withContext
        clearTimedMute(listOf(threadKey))
        if (muted) {
            mutedDao.muteThread(
                MutedThreadEntity(
                    threadKey = threadKey,
                    autoMarkRead = autoMarkRead,
                    mutedAtMillis = System.currentTimeMillis()
                )
            )
        } else {
            mutedDao.unmuteThread(threadKey)
        }
    }

    fun searchActiveThreadsWithFilters(
        query: String,
        filter: PowerSearchFilter
    ): Flow<List<ThreadSummary>> {
        val activeMsgsFlow = smsDao.observeAllActiveMessages()
        val attIdsFlow = smsDao.observeMessageIdsWithAttachments()
        val pinnedFlow = database?.pinnedThreadDao()?.observePinnedThreadKeys() ?: flowOf(emptyList())
        val starredFlow = database?.starredMessageDao()?.observeStarredMessageIds() ?: flowOf(emptyList())
        val nicknameFlow = database?.senderNicknameDao()?.observeAllNicknames() ?: flowOf(emptyList())
        val mutedFlow = database?.mutedThreadDao()?.observeMutedThreadKeys() ?: flowOf(emptyList())
        val hiddenKeysFlow = observeHiddenThreadKeys()

        val auxFlow = combine(pinnedFlow, starredFlow, nicknameFlow, mutedFlow, hiddenKeysFlow) { pinned, starred, nicknames, muted, hidden ->
            listOf(pinned, starred, nicknames, muted, hidden)
        }

        return combine(activeMsgsFlow, attIdsFlow, auxFlow) { msgs, attIds, aux ->
            @Suppress("UNCHECKED_CAST")
            val pinnedKeys = (aux[0] as List<String>).toHashSet()
            @Suppress("UNCHECKED_CAST")
            val starredIds = (aux[1] as List<Long>).toHashSet()
            @Suppress("UNCHECKED_CAST")
            val nicknameMap = (aux[2] as List<SenderNicknameEntity>).associate { it.senderKey to it.nickname }
            @Suppress("UNCHECKED_CAST")
            val mutedKeys = (aux[3] as List<String>).toHashSet()
            @Suppress("UNCHECKED_CAST")
            val hiddenKeys = aux[4] as Set<String>
            val visibleMsgs = if (hiddenKeys.isEmpty()) msgs else msgs.filterNot { it.threadKey in hiddenKeys }

            PowerSearchMatcher.filterActiveThreads(
                allActiveMessages = visibleMsgs,
                attachmentMessageIds = attIds.toHashSet(),
                starredMessageIds = starredIds,
                nicknamesByKey = nicknameMap,
                pinnedKeys = pinnedKeys,
                mutedKeys = mutedKeys,
                query = query,
                filter = filter
            )
        }.flowOn(Dispatchers.Default)
    }

    suspend fun getExportableMessagesForCategory(category: SmsCategory): List<ExportableMessage> = withContext(Dispatchers.IO) {
        val msgs = smsDao.getActiveMessagesByCategory(category)
        getExportableMessagesForMessages(msgs)
    }

    suspend fun getExportableMessagesForMessages(messages: List<SmsMessageEntity>): List<ExportableMessage> = withContext(Dispatchers.IO) {
        val nicknameMap = database?.senderNicknameDao()?.getAllNicknames()
            ?.associate { it.senderKey to it.nickname }
            .orEmpty()
        messages.map { msg ->
            ExportableMessage(
                id = msg.id,
                timestampMillis = msg.timestampMillis,
                rawAddress = msg.rawAddress,
                contactName = msg.contactName,
                nickname = nicknameMap[canonicalNicknameKey(msg.threadKey)],
                category = msg.category,
                isIncoming = msg.isIncoming,
                extractedOtp = msg.extractedOtp,
                body = msg.body,
                mmsSubject = msg.mmsSubject
            )
        }
    }

    private fun observeHiddenThreadKeys(): Flow<Set<String>> {
        val lockedFlow = database?.lockedThreadDao()?.observeLockedThreadKeys() ?: flowOf(emptyList())
        val blockedFlow = database?.blockedSenderDao()?.observeBlockedThreadKeys() ?: flowOf(emptyList())
        return combine(lockedFlow, blockedFlow) { locked, blocked ->
            if (locked.isEmpty() && blocked.isEmpty()) emptySet()
            else (locked + blocked).toHashSet()
        }
    }

    /**
     * Thread keys hidden from Inbox/Archive list rendering and tab counts:
     * Blocked senders + `HIDDEN_VAULT` locked threads.
     * Conversations locked with [ChatLockMode.IN_INBOX] remain visible in their Inbox tab
     * (with lock badge & redacted snippet) while still excluded from search/widgets/auto-delete.
     */
    private fun observeHiddenFromInboxKeys(): Flow<Set<String>> {
        val lockedFlow = database?.lockedThreadDao()?.observeLockedThreadKeys() ?: flowOf(emptyList())
        val blockedFlow = database?.blockedSenderDao()?.observeBlockedThreadKeys() ?: flowOf(emptyList())
        val lockModesFlow = settingsStore.settingsFlow
            .map { it.threadLockModes }
            .distinctUntilChanged()
        return combine(lockedFlow, blockedFlow, lockModesFlow) { locked, blocked, modes ->
            val hiddenLocked = locked.filter { key -> modes[key] != ChatLockMode.IN_INBOX }
            if (hiddenLocked.isEmpty() && blocked.isEmpty()) emptySet()
            else (hiddenLocked + blocked).toHashSet()
        }
    }

    private fun observeInInboxLockedThreadKeys(): Flow<Set<String>> {
        val lockedFlow = database?.lockedThreadDao()?.observeLockedThreadKeys() ?: flowOf(emptyList())
        val lockModesFlow = settingsStore.settingsFlow
            .map { it.threadLockModes }
            .distinctUntilChanged()
        return combine(lockedFlow, lockModesFlow) { locked, modes ->
            if (locked.isEmpty()) emptySet()
            else locked.filterTo(HashSet()) { key -> modes[key] == ChatLockMode.IN_INBOX }
        }
    }

    private fun enrichThreadSummaries(
        baseFlow: Flow<List<ThreadSummary>>,
        sortPinnedFirst: Boolean,
        excludeHiddenFromInbox: Boolean = true,
        excludeAllLocked: Boolean = false
    ): Flow<List<ThreadSummary>> {
        val pinnedFlow = database?.pinnedThreadDao()?.observePinnedThreadKeys() ?: flowOf(emptyList())
        val nicknameFlow = database?.senderNicknameDao()?.observeAllNicknames() ?: flowOf(emptyList())
        val mutedFlow = database?.mutedThreadDao()?.observeMutedThreadKeys() ?: flowOf(emptyList())
        val hiddenFlow = when {
            excludeAllLocked -> observeHiddenThreadKeys()
            excludeHiddenFromInbox -> observeHiddenFromInboxKeys()
            else -> flowOf(emptySet())
        }
        val inInboxLockedFlow = if (excludeHiddenFromInbox && !excludeAllLocked) {
            observeInInboxLockedThreadKeys()
        } else {
            flowOf(emptySet())
        }
        val lockPairFlow = combine(hiddenFlow, inInboxLockedFlow) { hidden, inInbox -> hidden to inInbox }
        return combine(baseFlow, pinnedFlow, nicknameFlow, mutedFlow, lockPairFlow) { threads, pinnedList, nicknameList, mutedList, (hiddenKeys, inInboxLockedKeys) ->
            val visibleThreads = if (hiddenKeys.isEmpty()) {
                threads
            } else {
                threads.filterNot { it.threadKey in hiddenKeys }
            }
            if (pinnedList.isEmpty() && nicknameList.isEmpty() && mutedList.isEmpty() && inInboxLockedKeys.isEmpty()) {
                visibleThreads
            } else {
                val pinnedSet = pinnedList.toHashSet()
                val nicknameMap = nicknameList.associate { it.senderKey to it.nickname }
                val mutedSet = mutedList.toHashSet()
                val enriched = visibleThreads.map { thread ->
                    val isInInboxLocked = thread.threadKey in inInboxLockedKeys
                    thread.copy(
                        isPinned = thread.threadKey in pinnedSet,
                        customNickname = nicknameMap[canonicalNicknameKey(thread.threadKey)],
                        isMuted = thread.threadKey in mutedSet,
                        isLockedInInbox = isInInboxLocked,
                        extractedOtp = if (isInInboxLocked) null else thread.extractedOtp
                    )
                }
                if (sortPinnedFirst && pinnedSet.isNotEmpty()) {
                    enriched.sortedWith(
                        compareByDescending<ThreadSummary> { it.isPinned }
                            .thenByDescending { it.latestTimestampMillis }
                            .thenByDescending { it.latestMessageId }
                    )
                } else {
                    enriched
                }
            }
        }.flowOn(Dispatchers.Default) // copying, regex and sorting thousands of threads: never on the UI thread
    }

    fun observePinnedThreadKeys(): Flow<Set<String>> {
        val pinnedDao = database?.pinnedThreadDao() ?: return flowOf(emptySet())
        return pinnedDao.observePinnedThreadKeys().map { it.toHashSet() }
    }

    suspend fun togglePinThread(threadKey: String): Boolean = withContext(Dispatchers.IO) {
        val pinnedDao = database?.pinnedThreadDao() ?: return@withContext false
        val currentlyPinned = pinnedDao.isPinned(threadKey)
        if (currentlyPinned) {
            pinnedDao.unpinThread(threadKey)
            false
        } else {
            pinnedDao.pinThread(PinnedThreadEntity(threadKey = threadKey, pinnedAtMillis = System.currentTimeMillis()))
            true
        }
    }

    suspend fun setThreadPinned(threadKey: String, pinned: Boolean) = withContext(Dispatchers.IO) {
        val pinnedDao = database?.pinnedThreadDao() ?: return@withContext
        if (pinned) {
            pinnedDao.pinThread(PinnedThreadEntity(threadKey = threadKey, pinnedAtMillis = System.currentTimeMillis()))
        } else {
            pinnedDao.unpinThread(threadKey)
        }
    }

    fun observeStarredMessageIds(): Flow<Set<Long>> {
        val starredDao = database?.starredMessageDao() ?: return flowOf(emptySet())
        return starredDao.observeStarredMessageIds().map { it.toHashSet() }
    }

    fun observeStarredMessages(): Flow<List<SmsMessageEntity>> {
        val starredDao = database?.starredMessageDao() ?: return flowOf(emptyList())
        return combine(
            starredDao.observeAllStarredRecords(),
            smsDao.observeTotalMessageCount(),
            observeHiddenThreadKeys()
        ) { records, _, hiddenKeys -> records to hiddenKeys }
            .map { (records, hiddenKeys) ->
                if (records.isEmpty()) {
                    emptyList()
                } else {
                    withContext(Dispatchers.IO) {
                        val ids = records.map { it.messageId }
                        val byId = HashMap<Long, SmsMessageEntity>(ids.size)
                        for (chunk in ids.chunked(500)) {
                            smsDao.getMessagesByIds(chunk).forEach { msg ->
                                if (!msg.isTrashed && msg.threadKey !in hiddenKeys) {
                                    byId[msg.id] = msg
                                }
                            }
                        }
                        records.mapNotNull { rec -> byId[rec.messageId] }
                    }
                }
            }
    }

    suspend fun toggleStarMessage(messageId: Long, threadKey: String): Boolean = withContext(Dispatchers.IO) {
        val starredDao = database?.starredMessageDao() ?: return@withContext false
        val currentlyStarred = starredDao.isStarred(messageId)
        if (currentlyStarred) {
            starredDao.unstarMessage(messageId)
            false
        } else {
            starredDao.starMessage(
                StarredMessageEntity(
                    messageId = messageId,
                    threadKey = threadKey,
                    starredAtMillis = System.currentTimeMillis()
                )
            )
            true
        }
    }

    suspend fun starMessages(messageIds: List<Long>, threadKey: String): Int = withContext(Dispatchers.IO) {
        val starredDao = database?.starredMessageDao() ?: return@withContext 0
        val now = System.currentTimeMillis()
        var count = 0
        for (id in messageIds.distinct()) {
            starredDao.starMessage(
                StarredMessageEntity(
                    messageId = id,
                    threadKey = threadKey,
                    starredAtMillis = now
                )
            )
            count++
        }
        count
    }

    /**
     * v1.0.79 removed scheduled / repeating SMS: sending without a tap at send time is the pattern Google Play Protect
     * associates with SMS-fraud apps. Anything an older version left waiting is never sent: it is cancelled, the old
     * alarm and WorkManager job are cleared, and the user is told which messages did not go out. Cheap no-op once
     * nothing is pending; runs at app start.
     */
    suspend fun retireScheduledSending(): Int = withContext(Dispatchers.IO) {
        WorkScheduler.cancelLegacyScheduledSms(appContext)
        val scheduledDao = database?.scheduledSmsDao() ?: return@withContext 0
        val pending = scheduledDao.getAllPending()
        if (pending.isEmpty()) return@withContext 0
        pending.forEach {
            scheduledDao.updateStatus(it.id, ScheduledSmsStatus.CANCELED, "Scheduled sending was removed in v1.0.79")
        }
        val previews = pending.sortedBy { it.scheduledAtMillis }.map { item ->
            val to = decodeRecipientsList(item.recipientsJson)
                .joinToString(", ") { PhoneAndSenderNormalizer.formatSenderTitle(it) }
                .ifBlank { item.threadKey }
            val text = item.body.replace(Regex("\\s+"), " ").trim()
            "To $to: \"${if (text.length > 60) text.take(59) + "…" else text}\""
        }
        notificationHelper.postScheduledSendingRemovedNotification(previews)
        pending.size
    }

    fun observeArchivedThreads(): Flow<List<ThreadSummary>> =
        enrichThreadSummaries(smsDao.observeArchivedThreads(), sortPinnedFirst = false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeCategoryCounts(): Flow<List<CategoryUnreadCount>> {
        val activeSnoozedFlow = settingsStore.settingsFlow
            .map { settings ->
                val now = System.currentTimeMillis()
                settings.snoozedThreads
                    .filterValues { wakeUp -> wakeUp > now }
                    .keys
            }
            .distinctUntilChanged()
        return combine(observeHiddenFromInboxKeys(), activeSnoozedFlow) { hidden, snoozed ->
            if (snoozed.isEmpty()) hidden else hidden + snoozed
        }
            .distinctUntilChanged()
            .flatMapLatest { excludedKeys ->
                if (excludedKeys.isEmpty()) {
                    smsDao.observeCategoryCounts()
                } else {
                    smsDao.observeAllActiveMessages().map { activeMsgs ->
                        activeMsgs
                            .asSequence()
                            .filterNot { it.isHiddenReaction || it.threadKey in excludedKeys }
                            .groupBy { it.category }
                            .map { (cat, list) ->
                                CategoryUnreadCount(
                                    category = cat,
                                    totalCount = list.size,
                                    unreadCount = list.count { it.isIncoming && !it.isRead }
                                )
                            }
                    }
                }
            }
    }

    fun observeArchivedMessageCount(): Flow<Int> =
        smsDao.observeArchivedMessageCount()

    fun observeTotalMessageCount(): Flow<Int> =
        smsDao.observeTotalMessageCount()

    // --- Locked Vault (#1), Blocked Senders & Batch 1909 (#2), VIP Senders (#3) ---

    fun observeLockedThreadKeys(): Flow<Set<String>> {
        val dao = database?.lockedThreadDao() ?: return flowOf(emptySet())
        return dao.observeLockedThreadKeys().map { it.toHashSet() }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeLockedThreads(): Flow<List<ThreadSummary>> {
        val lockedFlow = database?.lockedThreadDao()?.observeLockedThreadKeys() ?: flowOf(emptyList())
        // Most people lock nothing: then don't watch (and decrypt) the whole message table at all.
        return lockedFlow
            .map { it.isEmpty() }
            .distinctUntilChanged()
            .flatMapLatest { noneLocked ->
                if (noneLocked) flowOf(emptyList()) else observeLockedThreadsFrom(lockedFlow)
            }
            .flowOn(Dispatchers.Default)
    }

    private fun observeLockedThreadsFrom(lockedFlow: Flow<List<String>>): Flow<List<ThreadSummary>> {
        val allMsgsFlow = smsDao.observeAllNonTrashedMessages()
        val nicknameFlow = database?.senderNicknameDao()?.observeAllNicknames() ?: flowOf(emptyList())
        val lockModesFlow = settingsStore.settingsFlow
            .map { it.threadLockModes }
            .distinctUntilChanged()
        return combine(lockedFlow, allMsgsFlow, nicknameFlow, lockModesFlow) { lockedList, allMsgs, nicknames, lockModes ->
            if (lockedList.isEmpty()) return@combine emptyList()
            val lockedSet = lockedList.toHashSet()
            val nicknameMap = nicknames.associate { it.senderKey to it.nickname }
            allMsgs
                .asSequence()
                .filter { !it.isHiddenReaction && it.threadKey in lockedSet }
                .groupBy { it.threadKey }
                .mapNotNull { (key, list) ->
                    val latest = list.maxWithOrNull(compareBy<SmsMessageEntity> { it.timestampMillis }.thenBy { it.id })
                        ?: return@mapNotNull null
                    ThreadSummary(
                        latestMessageId = latest.id,
                        threadKey = key,
                        rawAddress = latest.rawAddress,
                        contactName = latest.contactName,
                        latestBody = latest.body,
                        latestTimestampMillis = latest.timestampMillis,
                        category = latest.category,
                        extractedOtp = latest.extractedOtp,
                        isArchived = latest.isArchived,
                        unreadCount = list.count { it.isIncoming && !it.isRead },
                        messageCount = list.size,
                        classificationSource = latest.classificationSource,
                        transportType = latest.transportType,
                        deliveryStatus = latest.deliveryStatus,
                        isPinned = false,
                        customNickname = nicknameMap[canonicalNicknameKey(key)],
                        isMuted = false,
                        isLockedInInbox = lockModes[key] == ChatLockMode.IN_INBOX
                    )
                }
                .sortedByDescending { it.latestTimestampMillis }
        }
    }

    /**
     * v1.0.76 corrected brand tokens (e.g. "FLPKR" -> "FLPKRT"). Brand-lock rules saved under the old token would
     * stop applying to new sender IDs of a locked (possibly hidden) brand, so copy each rule to the new token once.
     */
    suspend fun migrateLegacyBrandLockRuleKeys() = withContext(Dispatchers.IO) {
        val settings = settingsStore.getSettingsSnapshot()
        if (settings.brandLockRulesMigratedV2) return@withContext
        val additions = HashMap<String, ChatLockMode>()
        if (settings.lockedBrandRules.isNotEmpty()) {
            for (msg in smsDao.getAllMessagesSnapshot().distinctBy { it.threadKey }) {
                val legacy = BrandThreadMerger.extractLegacyBrandToken(msg.rawAddress, msg.threadKey, msg.contactName) ?: continue
                val current = BrandThreadMerger.extractBrandToken(msg.rawAddress, msg.threadKey, msg.contactName) ?: continue
                if (legacy == current) continue
                val mode = settings.lockedBrandRules[BrandThreadMerger.brandRuleKey(msg.category, legacy)] ?: continue
                val newKey = BrandThreadMerger.brandRuleKey(msg.category, current)
                if (newKey !in settings.lockedBrandRules) additions[newKey] = mode
            }
        }
        settingsStore.updateSettings { now ->
            now.copy(lockedBrandRules = additions + now.lockedBrandRules, brandLockRulesMigratedV2 = true)
        }
    }

    /**
     * Startup upkeep for features added in v1.0.88–v1.0.91:
     * - Direct share: removes people whose chat is locked or hidden (or everyone while App Lock is on), including
     *   share targets an older version published before those rules existed.
     * - "Block calls too": once, records which MySms-blocked numbers are on Android's block list, so unblocking in
     *   MySms still removes the blocks v1.0.89/v1.0.90 added before MySms started tracking them.
     */
    suspend fun reconcileSharingAndSystemBlocks() = withContext(Dispatchers.IO) {
        val settings = settingsStore.getSettingsSnapshot()
        if (settings.appLockEnabled) {
            ConversationShortcuts.removeAllConversations(appContext)
        } else {
            val locked = database?.lockedThreadDao()?.getAllLockedThreads()?.map { it.threadKey }.orEmpty()
            ConversationShortcuts.removeConversationsForThreads(appContext, locked)
        }
        if (!settings.systemBlockTrackingSeeded) {
            val onSystemList = database?.blockedSenderDao()?.getAllBlockedSenders().orEmpty()
                .filter { SystemBlockList.isOnList(appContext, it.rawAddress) }
                .map { it.threadKey }
                .toSet()
            settingsStore.updateSettings {
                it.copy(
                    systemBlockAddedThreadKeys = it.systemBlockAddedThreadKeys + onSystemList,
                    systemBlockTrackingSeeded = true
                )
            }
        }
    }

    /** Direct share may list this person: App Lock is off and their chat isn't locked or hidden. */
    suspend fun mayShowInDirectShare(rawAddress: String): Boolean = withContext(Dispatchers.IO) {
        if (settingsStore.getSettingsSnapshot().appLockEnabled) return@withContext false
        val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey(rawAddress)
        database?.lockedThreadDao()?.isThreadLocked(threadKey) != true
    }

    private suspend fun resolveOrInheritThreadLock(
        threadKey: String,
        rawAddress: String,
        contactName: String?,
        category: SmsCategory,
        settings: AppSettings
    ): Boolean {
        val lockedDao = database?.lockedThreadDao() ?: return false
        if (lockedDao.isThreadLocked(threadKey)) return true
        val brand = BrandThreadMerger.extractBrandToken(rawAddress, threadKey, contactName) ?: return false
        val ruleKey = BrandThreadMerger.brandRuleKey(category, brand)
        val inheritedMode = settings.lockedBrandRules[ruleKey] ?: return false
        lockedDao.lockThread(LockedThreadEntity(threadKey = threadKey, lockedAtMillis = System.currentTimeMillis()))
        settingsStore.updateSettings { current ->
            if (current.threadLockModes[threadKey] == inheritedMode) current
            else current.copy(threadLockModes = current.threadLockModes + (threadKey to inheritedMode))
        }
        return true
    }

    /**
     * Locks, switches lock mode (`IN_INBOX` vs `HIDDEN_VAULT`), or permanently removes the lock
     * (`mode == null`) for either a single conversation or a merged brand group (`MERGED_BRAND|...`).
     *
     * Category-strict Brand Lock rules:
     * - Locking a `MERGED_BRAND|<CAT>|<BRAND>` key locks all active members AND stores a
     *   `(category, brandToken)` auto-lock rule so future carrier headers for that brand in the
     *   same category automatically inherit the lock.
     * - Removing lock (`mode == null`) on a merged brand removes both all member locks AND the
     *   brand auto-lock rule.
     * - Removing lock (`mode == null`) on a single sender unlocks that sender and drops any matching
     *   brand auto-lock rule (so it never silently re-locks) while leaving other locked sender IDs intact.
     */
    suspend fun setConversationLock(threadKey: String, mode: ChatLockMode?) = withContext(Dispatchers.IO) {
        val dao = database?.lockedThreadDao() ?: return@withContext
        val mergedSpec = BrandThreadMerger.parseMergedBrandThreadKey(threadKey)
        val now = System.currentTimeMillis()

        if (mergedSpec != null) {
            val brandRule = BrandThreadMerger.brandRuleKey(mergedSpec.category, mergedSpec.brandToken)
            val allMsgs = smsDao.getAllMessagesSnapshot()
            val memberKeys = BrandThreadMerger.filterMessagesForMergedBrand(allMsgs, threadKey)
                .map { it.threadKey }
                .distinct()

            if (mode != null) {
                ConversationShortcuts.removeConversationsForThreads(appContext, memberKeys)
                memberKeys.forEach { key ->
                    dao.lockThread(LockedThreadEntity(threadKey = key, lockedAtMillis = now))
                    if (mode == ChatLockMode.HIDDEN_VAULT) {
                        database.pinnedThreadDao().unpinThread(key)
                    }
                    SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
                }
                settingsStore.updateSettings { current ->
                    val updatedModes = current.threadLockModes.toMutableMap()
                    memberKeys.forEach { key -> updatedModes[key] = mode }
                    current.copy(
                        threadLockModes = updatedModes,
                        lockedBrandRules = current.lockedBrandRules + (brandRule to mode)
                    )
                }
                cancelSnoozesForThreadKeys(memberKeys)
                memberKeys.forEach { key ->
                    val msgIds = smsDao.getMessageIdsForThread(key)
                    pauseRemindersForMessageIds(msgIds)
                }
            } else {
                memberKeys.forEach { key ->
                    dao.unlockThread(key)
                }
                settingsStore.updateSettings { current ->
                    val updatedModes = current.threadLockModes.toMutableMap()
                    memberKeys.forEach { key -> updatedModes.remove(key) }
                    current.copy(
                        threadLockModes = updatedModes,
                        lockedBrandRules = current.lockedBrandRules - brandRule
                    )
                }
                memberKeys.forEach { key ->
                    val msgIds = smsDao.getActiveMessageIdsForThread(key)
                    resumeRemindersForMessageIds(msgIds)
                }
            }
        } else {
            if (mode != null) {
                ConversationShortcuts.removeConversationsForThreads(appContext, listOf(threadKey))
                dao.lockThread(LockedThreadEntity(threadKey = threadKey, lockedAtMillis = now))
                if (mode == ChatLockMode.HIDDEN_VAULT) {
                    database.pinnedThreadDao().unpinThread(threadKey)
                }
                SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey)
                settingsStore.updateSettings { current ->
                    current.copy(threadLockModes = current.threadLockModes + (threadKey to mode))
                }
                cancelSnoozesForThreadKeys(listOf(threadKey))
                val msgIds = smsDao.getMessageIdsForThread(threadKey)
                pauseRemindersForMessageIds(msgIds)
            } else {
                dao.unlockThread(threadKey)
                val threadMsgs = smsDao.getMessagesInThreadSnapshot(threadKey)
                val matchingBrandRules = threadMsgs
                    .mapNotNull { msg ->
                        val brand = BrandThreadMerger.extractBrandToken(msg.rawAddress, msg.threadKey, msg.contactName)
                            ?: return@mapNotNull null
                        BrandThreadMerger.brandRuleKey(msg.category, brand)
                    }
                    .toSet()
                settingsStore.updateSettings { current ->
                    current.copy(
                        threadLockModes = current.threadLockModes - threadKey,
                        lockedBrandRules = if (matchingBrandRules.isEmpty()) {
                            current.lockedBrandRules
                        } else {
                            current.lockedBrandRules - matchingBrandRules
                        }
                    )
                }
                val msgIds = smsDao.getActiveMessageIdsForThread(threadKey)
                resumeRemindersForMessageIds(msgIds)
            }
        }
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        QuickSettingsTileUpdater.requestCopyOtpTileUpdate(appContext)
    }

    suspend fun setThreadLocked(threadKey: String, locked: Boolean) {
        setConversationLock(threadKey, if (locked) ChatLockMode.HIDDEN_VAULT else null)
    }

    suspend fun setCustomChatLockPin(pin: String): Boolean = withContext(Dispatchers.IO) {
        if (!ChatLockPinEngine.isValidPinFormat(pin)) return@withContext false
        val (saltHex, hashHex) = ChatLockPinEngine.hashPin(pin)
        settingsStore.updateSettings { current ->
            current.copy(
                chatLockPinSaltHex = saltHex,
                chatLockPinHashHex = hashHex,
                chatLockFailedPinAttempts = 0,
                chatLockPinLockoutUntilMillis = 0L
            )
        }
        true
    }

    suspend fun clearCustomChatLockPin() = withContext(Dispatchers.IO) {
        settingsStore.updateSettings { current ->
            current.copy(
                chatLockPinSaltHex = "",
                chatLockPinHashHex = "",
                chatLockFailedPinAttempts = 0,
                chatLockPinLockoutUntilMillis = 0L
            )
        }
    }

    suspend fun setChatLockAllowBiometric(allowed: Boolean) = withContext(Dispatchers.IO) {
        settingsStore.updateSettings { current ->
            current.copy(chatLockAllowBiometric = allowed)
        }
    }

    /** Time left on the Lock PIN lock-out after repeated wrong PINs (0 when not locked out). */
    fun chatLockPinLockoutRemainingMillis(
        settings: AppSettings,
        nowMillis: Long = System.currentTimeMillis()
    ): Long = (settings.chatLockPinLockoutUntilMillis - nowMillis)
        // Clamp: a clock moved backwards must not stretch the lock-out beyond its maximum.
        .coerceIn(0L, CHAT_LOCK_PIN_BASE_LOCKOUT_MS shl 8)

    /**
     * Verifies the custom Lock PIN with a persisted brute-force guard: after 5 consecutive wrong PINs every further
     * attempt is refused (without running PBKDF2) for 30 s, doubling per extra failure up to ~2 h. A 4-digit PIN
     * otherwise allowed all 10,000 guesses to anyone holding the unlocked phone.
     */
    fun verifyCustomChatLockPin(candidatePin: String, settings: AppSettings): Boolean {
        val nowMillis = System.currentTimeMillis()
        if (settings.chatLockPinHashHex.isBlank() || !ChatLockPinEngine.isValidPinFormat(candidatePin)) return false
        if (chatLockPinLockoutRemainingMillis(settings, nowMillis) > 0L) return false
        val ok = ChatLockPinEngine.verifyPin(candidatePin, settings.chatLockPinSaltHex, settings.chatLockPinHashHex)
        if (ok && settings.chatLockFailedPinAttempts == 0) return true
        watchdogScope.launch {
            runCatching {
                settingsStore.updateSettings { current ->
                    if (ok) {
                        current.copy(chatLockFailedPinAttempts = 0, chatLockPinLockoutUntilMillis = 0L)
                    } else {
                        val failures = current.chatLockFailedPinAttempts + 1
                        val lockoutUntil = if (failures >= CHAT_LOCK_PIN_FREE_ATTEMPTS) {
                            nowMillis + (CHAT_LOCK_PIN_BASE_LOCKOUT_MS shl (failures - CHAT_LOCK_PIN_FREE_ATTEMPTS).coerceAtMost(8))
                        } else {
                            0L
                        }
                        current.copy(chatLockFailedPinAttempts = failures, chatLockPinLockoutUntilMillis = lockoutUntil)
                    }
                }
            }
        }
        return ok
    }

    fun observeBlockedSenders(): Flow<List<BlockedSenderEntity>> =
        database?.blockedSenderDao()?.observeAllBlockedSenders() ?: flowOf(emptyList())

    fun observeBlockedThreadKeys(): Flow<Set<String>> {
        val dao = database?.blockedSenderDao() ?: return flowOf(emptySet())
        return dao.observeBlockedThreadKeys().map { it.toHashSet() }
    }

    fun observeBlockedMessages(): Flow<List<SmsMessageEntity>> {
        val blockedFlow = database?.blockedSenderDao()?.observeBlockedThreadKeys() ?: flowOf(emptyList())
        val allMsgsFlow = smsDao.observeAllNonTrashedMessages()
        return combine(blockedFlow, allMsgsFlow) { blockedList, allMsgs ->
            if (blockedList.isEmpty()) emptyList()
            else {
                val blockedSet = blockedList.toHashSet()
                allMsgs
                    .filter { !it.isHiddenReaction && it.threadKey in blockedSet }
                    .sortedByDescending { it.timestampMillis }
            }
        }
    }

    fun observeSpam1909Candidates(): Flow<List<SmsMessageEntity>> {
        val blockedFlow = database?.blockedSenderDao()?.observeBlockedThreadKeys() ?: flowOf(emptyList())
        val lockedFlow = database?.lockedThreadDao()?.observeLockedThreadKeys() ?: flowOf(emptyList())
        val allMsgsFlow = smsDao.observeAllNonTrashedMessages()
        return combine(blockedFlow, lockedFlow, allMsgsFlow) { blockedList, lockedList, allMsgs ->
            val blockedSet = blockedList.toHashSet()
            val lockedSet = lockedList.toHashSet()
            allMsgs
                .filter { msg ->
                    msg.isIncoming &&
                        !msg.isHiddenReaction &&
                        msg.threadKey !in lockedSet &&
                        (msg.threadKey in blockedSet ||
                            msg.category == SmsCategory.PROMOTIONAL ||
                            msg.category == SmsCategory.UNKNOWN)
                }
                .sortedByDescending { it.timestampMillis }
        }
    }

    suspend fun blockSender(
        threadKey: String,
        rawAddress: String,
        displayName: String? = null,
        reason: String? = null
    ) = withContext(Dispatchers.IO) {
        val dao = database?.blockedSenderDao() ?: return@withContext
        dao.blockSender(
            BlockedSenderEntity(
                threadKey = threadKey,
                rawAddress = rawAddress.trim().ifBlank { threadKey },
                displayName = displayName?.trim()?.takeIf { it.isNotEmpty() },
                reason = reason?.trim()?.takeIf { it.isNotEmpty() },
                blockedAtMillis = System.currentTimeMillis()
            )
        )
        database.pinnedThreadDao().unpinThread(threadKey)
        database.vipSenderDao().removeVip(threadKey)
        notificationHelper.deleteVipNotificationChannel(threadKey)
        smsDao.markThreadRead(threadKey)
        SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey)
        cancelSnoozesForThreadKeys(listOf(threadKey))
        val msgIds = smsDao.getMessageIdsForThread(threadKey)
        pauseRemindersForMessageIds(msgIds)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        QuickSettingsTileUpdater.requestCopyOtpTileUpdate(appContext)
        // "Block calls too": a person's number also goes on Android's own block list (calls and SMS).
        val alsoBlockCalls = runCatching { settingsStore.getSettingsSnapshot().alsoBlockCalls }.getOrDefault(false)
        if (alsoBlockCalls && SystemBlockList.block(appContext, rawAddress)) {
            settingsStore.updateSettings { it.copy(systemBlockAddedThreadKeys = it.systemBlockAddedThreadKeys + threadKey) }
        }
    }

    suspend fun unblockSender(threadKey: String) = withContext(Dispatchers.IO) {
        val blockedAddress = runCatching {
            database?.blockedSenderDao()?.getAllBlockedSenders()?.firstOrNull { it.threadKey == threadKey }?.rawAddress
        }.getOrNull()
        database?.blockedSenderDao()?.unblockSender(threadKey)
        // Only undo a block MySms added itself; a number the user blocked in the Phone app stays blocked there.
        val addedByMySms = runCatching {
            threadKey in settingsStore.getSettingsSnapshot().systemBlockAddedThreadKeys
        }.getOrDefault(false)
        if (addedByMySms) {
            blockedAddress?.let { SystemBlockList.unblock(appContext, it) }
            settingsStore.updateSettings { it.copy(systemBlockAddedThreadKeys = it.systemBlockAddedThreadKeys - threadKey) }
        }
        val msgIds = smsDao.getActiveMessageIdsForThread(threadKey)
        resumeRemindersForMessageIds(msgIds)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        QuickSettingsTileUpdater.requestCopyOtpTileUpdate(appContext)
    }

    fun observeVipSenders(): Flow<List<VipSenderEntity>> =
        database?.vipSenderDao()?.observeAllVipSenders() ?: flowOf(emptyList())

    fun observeVipThreadKeys(): Flow<Set<String>> {
        val dao = database?.vipSenderDao() ?: return flowOf(emptySet())
        return dao.observeVipThreadKeys().map { it.toHashSet() }
    }

    suspend fun toggleVipSender(threadKey: String, displayName: String? = null): Boolean = withContext(Dispatchers.IO) {
        val dao = database?.vipSenderDao() ?: return@withContext false
        if (dao.isVipSender(threadKey)) {
            dao.removeVip(threadKey)
            notificationHelper.deleteVipNotificationChannel(threadKey)
            false
        } else {
            val cleanName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            dao.upsertVip(
                VipSenderEntity(
                    threadKey = threadKey,
                    displayName = cleanName,
                    addedAtMillis = System.currentTimeMillis()
                )
            )
            notificationHelper.ensureVipNotificationChannel(threadKey, cleanName ?: threadKey)
            true
        }
    }

    fun observeTrashItems(): Flow<List<TrashItem>> =
        combine(
            smsDao.observeTrashedVisibleMessages(),
            observeSenderNicknames(),
            observeLockedThreadKeys()
        ) { trashedMessages, nicknames, lockedKeys ->
            val visibleTrashed = if (lockedKeys.isEmpty()) {
                trashedMessages
            } else {
                trashedMessages.filterNot { it.threadKey in lockedKeys }
            }
            buildTrashItems(visibleTrashed, nicknames)
        }

    fun observeTrashItemCount(): Flow<Int> =
        combine(
            smsDao.observeTrashedVisibleMessages(),
            observeLockedThreadKeys()
        ) { trashedMessages, lockedKeys ->
            val visibleTrashed = if (lockedKeys.isEmpty()) {
                trashedMessages
            } else {
                trashedMessages.filterNot { it.threadKey in lockedKeys }
            }
            buildTrashItems(visibleTrashed, emptyMap()).size
        }

    fun observeTrashedMessageCount(): Flow<Int> =
        combine(
            smsDao.observeTrashedVisibleMessages(),
            observeLockedThreadKeys()
        ) { trashedMessages, lockedKeys ->
            if (lockedKeys.isEmpty()) {
                trashedMessages.size
            } else {
                trashedMessages.count { it.threadKey !in lockedKeys }
            }
        }

    // --- Per-SMS Reminder Operations (Offline AlarmManager + Trash-Aware) ---

    fun observeActiveReminders(): Flow<List<SmsReminderEntity>> {
        val reminderFlow = database?.smsReminderDao()?.observeActivePendingReminders() ?: return flowOf(emptyList())
        return combine(reminderFlow, observeHiddenThreadKeys()) { reminders, hiddenKeys ->
            if (hiddenKeys.isEmpty()) reminders else reminders.filterNot { it.threadKey in hiddenKeys }
        }
    }

    fun observeActiveRemindersForThread(threadKey: String): Flow<List<SmsReminderEntity>> =
        database?.smsReminderDao()?.observeActivePendingRemindersForThread(threadKey) ?: flowOf(emptyList())

    // --- Money & Bill Radar Operations (100% Offline) ---

    fun observeNonTrashedMessagesForMoneyRadar(): Flow<List<SmsMessageEntity>> =
        combine(smsDao.observeAllNonTrashedMessages(), observeHiddenThreadKeys()) { msgs, hiddenKeys ->
            if (hiddenKeys.isEmpty()) msgs else msgs.filterNot { it.threadKey in hiddenKeys }
        }

    fun observeBillPaymentStates(): Flow<Map<Long, BillPaymentStateEntity>> =
        database?.billPaymentStateDao()?.observeAllStates()
            ?.map { list -> list.associateBy { it.messageId } }
            ?: flowOf(emptyMap())

    suspend fun setBillPaymentStatus(
        messageId: Long,
        threadKey: String,
        status: String,
        nowMillis: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext
        database?.billPaymentStateDao()?.upsert(
            BillPaymentStateEntity(
                messageId = messageId,
                threadKey = threadKey,
                status = status,
                paidAtMillis = if (status == BillPaymentStatus.PAID) nowMillis else null,
                updatedAtMillis = nowMillis
            )
        )
    }

    suspend fun clearBillPaymentState(messageId: Long) = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext
        database?.billPaymentStateDao()?.deleteByMessageId(messageId)
    }

    // --- Trips, Parcels & Tickets Hub Operations (100% Offline) ---

    fun observeParcelDeliveryStates(): Flow<Map<Long, ParcelDeliveryStateEntity>> =
        database?.parcelDeliveryStateDao()?.observeAllStates()
            ?.map { list -> list.associateBy { it.messageId } }
            ?: flowOf(emptyMap())

    suspend fun setParcelDeliveryStatus(
        messageId: Long,
        threadKey: String,
        status: String,
        nowMillis: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext
        database?.parcelDeliveryStateDao()?.upsert(
            ParcelDeliveryStateEntity(
                messageId = messageId,
                threadKey = threadKey,
                status = status,
                deliveredAtMillis = if (status == ParcelDeliveryStatus.DELIVERED) nowMillis else null,
                updatedAtMillis = nowMillis
            )
        )
    }

    suspend fun clearParcelDeliveryState(messageId: Long) = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext
        database?.parcelDeliveryStateDao()?.deleteByMessageId(messageId)
    }

    // --- Offline Inbox Automation Rules Operations ---

    fun observeAutomationRules(): Flow<List<AutomationRuleEntity>> =
        database?.automationRuleDao()?.observeAllRules() ?: flowOf(emptyList())

    suspend fun upsertAutomationRule(rule: AutomationRuleEntity): Long = withContext(Dispatchers.IO) {
        val dao = database?.automationRuleDao() ?: return@withContext -1L
        val now = System.currentTimeMillis()
        val sanitized = rule.copy(
            name = rule.name.trim().ifEmpty { "Automation Rule" }.take(80),
            senderContains = rule.senderContains.trim().take(120),
            bodyContains = rule.bodyContains.trim().take(240),
            reminderDelayHours = rule.reminderDelayHours.coerceIn(1, 168),
            createdAtMillis = if (rule.id == 0L) now else rule.createdAtMillis,
            updatedAtMillis = now
        )
        dao.upsert(sanitized)
    }

    suspend fun setAutomationRuleEnabled(ruleId: Long, enabled: Boolean) = withContext(Dispatchers.IO) {
        if (ruleId <= 0L) return@withContext
        database?.automationRuleDao()?.setEnabled(ruleId, enabled, System.currentTimeMillis())
    }

    suspend fun deleteAutomationRule(ruleId: Long) = withContext(Dispatchers.IO) {
        if (ruleId <= 0L) return@withContext
        database?.automationRuleDao()?.deleteById(ruleId)
    }

    suspend fun getReminderForMessage(messageId: Long): SmsReminderEntity? = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext null
        database?.smsReminderDao()?.getByMessageId(messageId)
    }

    suspend fun upsertSmsReminder(
        message: SmsMessageEntity,
        senderDisplay: String,
        noteText: String,
        remindAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): SmsReminderEntity = withContext(Dispatchers.IO) {
        val dao = database?.smsReminderDao()
            ?: throw IllegalStateException("Reminders database unavailable")
        val existing = dao.getByMessageId(message.id)
        val cleanSnippet = SmsReminderScheduler.buildMessageSnippet(message.body, message.mmsSubject)
        val cleanSender = senderDisplay.trim().ifBlank { message.contactName ?: message.rawAddress }
        val cleanNote = noteText.trim().take(240)
        val entity = SmsReminderEntity(
            id = existing?.id ?: 0L,
            messageId = message.id,
            threadKey = message.threadKey,
            senderDisplay = cleanSender,
            messageSnippet = cleanSnippet,
            noteText = cleanNote,
            remindAtMillis = remindAtMillis,
            status = SmsReminderStatus.PENDING,
            createdAtMillis = existing?.createdAtMillis ?: nowMillis,
            updatedAtMillis = nowMillis
        )
        val savedId = dao.upsert(entity)
        val saved = entity.copy(id = if (existing != null && existing.id > 0L) existing.id else savedId)
        SmsNotificationHelper.cancelSmsReminderNotification(appContext, saved.id)
        SmsReminderScheduler.scheduleReminder(appContext, saved)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        saved
    }

    suspend fun snoozeSmsReminder(
        reminderId: Long,
        minutes: Int = 15,
        nowMillis: Long = System.currentTimeMillis()
    ): SmsReminderEntity? = withContext(Dispatchers.IO) {
        if (reminderId <= 0L) return@withContext null
        val dao = database?.smsReminderDao() ?: return@withContext null
        val existing = dao.getById(reminderId) ?: return@withContext null
        val newRemindAt = nowMillis + minutes.coerceAtLeast(1).toLong() * 60L * 1000L
        dao.updateRemindAt(
            id = reminderId,
            remindAtMillis = newRemindAt,
            status = SmsReminderStatus.PENDING,
            updatedAtMillis = nowMillis
        )
        val updated = existing.copy(
            remindAtMillis = newRemindAt,
            status = SmsReminderStatus.PENDING,
            updatedAtMillis = nowMillis
        )
        SmsNotificationHelper.cancelSmsReminderNotification(appContext, reminderId)
        SmsReminderScheduler.scheduleReminder(appContext, updated)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        updated
    }

    suspend fun completeSmsReminder(
        reminderId: Long,
        nowMillis: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        if (reminderId <= 0L) return@withContext
        database?.smsReminderDao()?.updateStatus(reminderId, SmsReminderStatus.COMPLETED, nowMillis)
        SmsReminderScheduler.cancelReminder(appContext, reminderId)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
    }

    suspend fun deleteSmsReminder(reminderId: Long) = withContext(Dispatchers.IO) {
        if (reminderId <= 0L) return@withContext
        database?.smsReminderDao()?.deleteById(reminderId)
        SmsReminderScheduler.cancelReminder(appContext, reminderId)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
    }

    suspend fun deleteSmsReminderForMessage(messageId: Long) = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext
        val existing = database?.smsReminderDao()?.getByMessageId(messageId)
        if (existing != null) {
            SmsReminderScheduler.cancelReminder(appContext, existing.id)
        }
        database?.smsReminderDao()?.deleteByMessageId(messageId)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
    }

    suspend fun syncPendingReminders(nowMillis: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val dao = database?.smsReminderDao() ?: return@withContext
        val pending = dao.getActivePendingReminders()
        if (pending.isEmpty()) return@withContext
        val lockedKeys = database.lockedThreadDao().getAllLockedThreads().mapTo(HashSet()) { it.threadKey }
        val blockedKeys = database.blockedSenderDao().getAllBlockedSenders().mapTo(HashSet()) { it.threadKey }
        val hiddenKeys = lockedKeys + blockedKeys
        val visiblePending = ArrayList<SmsReminderEntity>(pending.size)
        for (rem in pending) {
            if (rem.threadKey in hiddenKeys) {
                SmsReminderScheduler.cancelReminder(appContext, rem.id)
            } else {
                visiblePending.add(rem)
            }
        }
        if (visiblePending.isEmpty()) return@withContext
        val redactForLock = runCatching { settingsStore.getSettingsSnapshot().appLockEnabled }.getOrDefault(true)
        SmsReminderScheduler.syncPendingReminders(
            context = appContext,
            pendingReminders = visiblePending,
            redactPreviewForAppLock = redactForLock,
            nowMillis = nowMillis,
            notificationHelper = notificationHelper
        )
    }

    private suspend fun pauseRemindersForMessageIds(messageIds: Collection<Long>) {
        val dao = database?.smsReminderDao() ?: return
        val ids = messageIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return
        for (chunk in ids.chunked(500)) {
            dao.getPendingRemindersByMessageIds(chunk).forEach { rem ->
                SmsReminderScheduler.cancelReminder(appContext, rem.id)
            }
        }
    }

    private suspend fun resumeRemindersForMessageIds(
        messageIds: Collection<Long>,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val dao = database?.smsReminderDao() ?: return
        val ids = messageIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return
        for (chunk in ids.chunked(500)) {
            dao.getPendingRemindersByMessageIds(chunk).forEach { rem ->
                if (rem.remindAtMillis > nowMillis) {
                    SmsReminderScheduler.scheduleReminder(appContext, rem)
                }
            }
        }
    }

    private suspend fun cancelAndDeleteRemindersForMessageIds(messageIds: Collection<Long>) {
        val dao = database?.smsReminderDao() ?: return
        val ids = messageIds.filter { it > 0L }.distinct()
        if (ids.isEmpty()) return
        for (chunk in ids.chunked(500)) {
            dao.getPendingRemindersByMessageIds(chunk).forEach { rem ->
                SmsReminderScheduler.cancelReminder(appContext, rem.id)
            }
            dao.deleteByMessageIds(chunk)
        }
    }

    private fun buildTrashItems(
        trashedMessages: List<SmsMessageEntity>,
        nicknames: Map<String, String>
    ): List<TrashItem> {
        if (trashedMessages.isEmpty()) return emptyList()
        val result = ArrayList<TrashItem>()
        val groupedByConv = LinkedHashMap<String, MutableList<SmsMessageEntity>>()

        for (msg in trashedMessages) {
            val groupId = msg.trashGroupId?.takeIf { it.isNotBlank() }
            if (groupId == null) {
                val nick = nicknames[PowerSearchMatcher.canonicalKey(msg.threadKey)]
                    ?: nicknames[PowerSearchMatcher.canonicalKey(msg.rawAddress)]
                result.add(
                    TrashItem.IndividualMessage(
                        message = msg,
                        customNickname = nick
                    )
                )
            } else {
                groupedByConv.getOrPut(groupId) { ArrayList() }.add(msg)
            }
        }

        for ((groupId, msgs) in groupedByConv) {
            val ordered = msgs.sortedWith(
                compareBy<SmsMessageEntity> { it.timestampMillis }.thenBy { it.id }
            )
            val latest = ordered.last()
            val trashedAt = msgs.mapNotNull { it.trashedAtMillis }.maxOrNull() ?: latest.timestampMillis
            val unreadCount = ordered.count { !it.isRead && it.isIncoming }
            val nick = nicknames[PowerSearchMatcher.canonicalKey(latest.threadKey)]
                ?: nicknames[PowerSearchMatcher.canonicalKey(latest.rawAddress)]
            result.add(
                TrashItem.Conversation(
                    trashGroupId = groupId,
                    threadKey = latest.threadKey,
                    rawAddress = latest.rawAddress,
                    contactName = ordered.firstNotNullOfOrNull { it.contactName?.takeIf(String::isNotBlank) } ?: latest.contactName,
                    customNickname = nick,
                    category = latest.category,
                    trashedAtMillis = trashedAt,
                    originalTimestampMillis = latest.timestampMillis,
                    previewBody = latest.body,
                    messageCount = ordered.size,
                    unreadCount = unreadCount,
                    wasArchived = ordered.all { it.isArchived },
                    messageIds = ordered.map { it.id }
                )
            )
        }

        return result.sortedWith(
            compareByDescending<TrashItem> { it.trashedAtMillis }
                .thenByDescending { it.originalTimestampMillis }
                .thenBy { it.stableKey }
        )
    }

    fun observeThreadMessages(threadKey: String): Flow<List<SmsMessageEntity>> =
        smsDao.observeThreadMessages(threadKey)

    fun observeThreadMessagesWithAttachments(threadKey: String): Flow<List<SmsMessageWithAttachments>> =
        smsDao.observeThreadMessagesWithAttachments(threadKey)

    fun observeSenderRules(): Flow<List<SenderCategoryRuleEntity>> =
        senderRuleDao.observeAllRules()

    suspend fun getTotalMessageCount(): Int = withContext(Dispatchers.IO) {
        smsDao.getTotalMessageCount()
    }

    /**
     * Asynchronous chunked import (500 SMS + 100 MMS per batch on Dispatchers.IO) reading existing
     * SMS and MMS/RCS-bridged messages, resolving contacts via cached map, running the
     * Multi-Layer Categorization Engine, folding Google Messages reactions, and saving into SQLCipher Room.
     */
    suspend fun syncDeviceSmsInChunks() = withContext(Dispatchers.IO) {
        if (!systemSmsHelper.hasReadSmsPermission()) return@withContext

        importMutex.withLock {
            if (!systemSmsHelper.hasReadSmsPermission()) return@withLock
            _syncProgress.value = SyncProgressState(isSyncing = true, importedCount = 0)
            try {
                recoverStaleSendingMessages()
                contactCache.warmCache(forceRefresh = true)
                val settings = settingsStore.getSettingsSnapshot()
                val isPostInitialDeltaSync = settings.initialSyncCompleted
                val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
                val existingRules = senderRuleDao.getAllRules().associateBy { it.normalizedSender }
                val mutedMap = database?.mutedThreadDao()?.getAllMutedThreads()
                    ?.associateBy { it.threadKey }
                    .orEmpty()
                val blockedKeys = database?.blockedSenderDao()?.getAllBlockedSenders()
                    ?.mapTo(HashSet()) { it.threadKey }
                    .orEmpty()
                // Complete deletions made while we weren't the default app (if we are now), and never re-import
                // provider rows the user deleted while we couldn't remove them.
                runCatching { systemSmsHelper.flushDeletionsMadeWhileNotDefault() }
                val alreadyImportedIds = smsDao.getImportedSystemSmsIds().toHashSet()
                alreadyImportedIds.addAll(systemSmsHelper.getSmsIdsDeletedWhileNotDefault())

                var runningImported = 0
                systemSmsHelper.readSystemSmsInBatches(
                    batchSize = 500,
                    skipIds = alreadyImportedIds
                ) { batch ->
                    var batchImported = 0
                    val promoSystemIdsToMarkRead = ArrayList<Long>()
                    livePersistMutex.withLock {
                        val entities = ArrayList<SmsMessageEntity>(batch.size)
                        val rbmSmsWithAttachments = ArrayList<Pair<SmsMessageEntity, MmsAttachmentEntity>>()
                        val batchSeenKeys = HashSet<String>(batch.size)
                        for (raw in batch) {
                            if (!alreadyImportedIds.add(raw.systemId) || smsDao.existsBySystemSmsId(raw.systemId)) {
                                continue
                            }
                            // Another app's Outbox/Queued SMS may still go out: don't freeze it as FAILED. A later sync
                            // imports it once settled (or once it is clearly stuck).
                            if (!raw.isIncoming &&
                                (raw.smsType == Telephony.Sms.MESSAGE_TYPE_OUTBOX || raw.smsType == Telephony.Sms.MESSAGE_TYPE_QUEUED) &&
                                System.currentTimeMillis() - raw.timestampMillis < STALE_SENDING_RECOVERY_AGE_MS
                            ) {
                                continue
                            }
                            val parsedRbm = RcsInteropCodec.parseRbmPayload(raw.body)
                            val displayBody = parsedRbm?.summaryText?.takeIf { it.isNotBlank() } ?: raw.body
                            val rawSender = PhoneAndSenderNormalizer.repairGsm7AlphanumericAddress(
                                parsedRbm?.senderName
                                    ?.takeIf { PhoneAndSenderNormalizer.isPlaceholderSender(raw.address) && it.isNotBlank() }
                                    ?: raw.address
                            )
                            val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey(rawSender)
                            val bodySha = BackupCryptoEngine.sha256Hex(displayBody)
                            val existingUnsynced = smsDao.findMatchingUnsyncedSms(
                                threadKey = threadKey,
                                bodySha256 = bodySha,
                                isIncoming = raw.isIncoming,
                                timestampMillis = raw.timestampMillis
                            )
                            if (existingUnsynced != null) {
                                smsDao.updateMessage(existingUnsynced.copy(systemSmsId = raw.systemId))
                                continue
                            }
                            val dedupKey = "$threadKey|${raw.timestampMillis}|$bodySha"
                            if (!batchSeenKeys.add(dedupKey) || smsDao.existsDuplicate(threadKey, raw.timestampMillis, bodySha)) {
                                continue
                            }
                            val contactName = contactCache.resolveContactName(rawSender)
                            val ruleCategory = existingRules[threadKey]?.category
                            val outcome = pipeline.categorize(
                                rawAddress = rawSender,
                                body = displayBody,
                                isSavedContact = contactName != null,
                                customRuleCategory = ruleCategory,
                                activeRegion = region
                            )
                            val mutedEntry = mutedMap[threadKey]
                            val isBlocked = threadKey in blockedKeys
                            val muteAutoRead = isPostInitialDeltaSync && mutedEntry != null &&
                                (mutedEntry.autoMarkRead || settings.autoMarkMutedRead)
                            val effectiveIsRead = if (isBlocked || (isPostInitialDeltaSync && outcome.category == SmsCategory.PROMOTIONAL) || muteAutoRead) {
                                true
                            } else {
                                raw.isRead
                            }
                            if ((isBlocked || (isPostInitialDeltaSync && outcome.category == SmsCategory.PROMOTIONAL) || muteAutoRead) && !raw.isRead) {
                                promoSystemIdsToMarkRead.add(raw.systemId)
                            }
                            val keepArchived = if (isPostInitialDeltaSync && smsDao.isThreadCurrentlyArchived(threadKey)) {
                                if (settings.unarchiveOnNewSms && !isBlocked) {
                                    smsDao.setThreadArchived(threadKey, false)
                                    false
                                } else {
                                    true
                                }
                            } else {
                                false
                            }

                            val parsedReaction = if (parsedRbm == null) RcsInteropCodec.parseReactionFallback(displayBody) else null
                            val entity = SmsMessageEntity(
                                systemSmsId = raw.systemId,
                                threadKey = threadKey,
                                rawAddress = rawSender,
                                contactName = contactName,
                                body = displayBody,
                                bodySha256 = bodySha,
                                timestampMillis = raw.timestampMillis,
                                isIncoming = raw.isIncoming,
                                isRead = effectiveIsRead,
                                isArchived = keepArchived,
                                category = outcome.category,
                                extractedOtp = outcome.extractedOtp,
                                confidenceScore = outcome.confidenceScore,
                                classificationSource = outcome.source,
                                transportType = if ((parsedRbm != null || parsedReaction != null || isRcsTransportAddress(rawSender)) && settings.rcsChatsEnabled) "RCS" else "SMS",
                                deliveryStatus = when {
                                    raw.isIncoming -> "NONE"
                                    // Failed / outbox / queued rows never went out: show them as FAILED so the
                                    // user can retry instead of a "sent" bubble.
                                    raw.smsType == Telephony.Sms.MESSAGE_TYPE_FAILED ||
                                        raw.smsType == Telephony.Sms.MESSAGE_TYPE_OUTBOX ||
                                        raw.smsType == Telephony.Sms.MESSAGE_TYPE_QUEUED -> "FAILED"
                                    else -> "SENT"
                                },
                                isHiddenReaction = false
                            )
                            if (parsedRbm != null) {
                                val rbmAtt = MmsAttachmentEntity(
                                    messageId = 0L,
                                    partIndex = 0,
                                    contentType = RcsInteropCodec.MIME_RBM_CARD,
                                    fileName = "rbm_card.json",
                                    localFilePath = null,
                                    contentId = null,
                                    sizeBytes = raw.body.toByteArray(Charsets.UTF_8).size.toLong(),
                                    textContent = RcsInteropCodec.encodeRbmPayload(parsedRbm)
                                )
                                rbmSmsWithAttachments.add(entity to rbmAtt)
                            } else {
                                entities.add(entity)
                            }
                        }
                        if (entities.isNotEmpty()) {
                            smsDao.insertMessages(entities)
                            batchImported += entities.size
                        }
                        if (rbmSmsWithAttachments.isNotEmpty()) {
                            for ((entity, att) in rbmSmsWithAttachments) {
                                val insertedId = smsDao.insertMessage(entity)
                                smsDao.insertAttachments(listOf(att.copy(messageId = insertedId)))
                                batchImported++
                            }
                        }
                    }
                    if (batchImported > 0) {
                        if (promoSystemIdsToMarkRead.isNotEmpty()) {
                            systemSmsHelper.markSystemMessagesRead(promoSystemIdsToMarkRead)
                        }
                        runningImported += batchImported
                        _syncProgress.value = SyncProgressState(
                            isSyncing = true,
                            importedCount = runningImported
                        )
                    }
                }

                // Sync MMS & RCS-bridged messages from Telephony.Mms (including healing incomplete rows)
                val incompleteMmsBySysId = smsDao.getIncompleteSystemMmsRows()
                    .filter { it.systemMmsId != null }
                    .associateBy { it.systemMmsId!! }
                val importedMmsIds = smsDao.getImportedSystemMmsIds()
                    .filterNot { it in incompleteMmsBySysId }
                    .toHashSet()
                importedMmsIds.addAll(systemSmsHelper.getMmsIdsDeletedWhileNotDefault())
                systemSmsHelper.readSystemMmsInBatches(
                    batchSize = 100,
                    skipMmsIds = importedMmsIds
                ) { mmsBatch ->
                    val promoMmsIdsToMarkRead = ArrayList<Long>()
                    var insertedMmsCount = 0
                    livePersistMutex.withLock {
                        val mmsBatchSeenKeys = HashSet<String>(mmsBatch.size)
                        for (rawMms in mmsBatch) {
                            val existingIncomplete = incompleteMmsBySysId[rawMms.systemMmsId]
                            if (existingIncomplete == null) {
                                if (!importedMmsIds.add(rawMms.systemMmsId) || smsDao.existsBySystemMmsId(rawMms.systemMmsId)) {
                                    discardSyncCopiedMmsParts(rawMms)
                                    continue
                                }
                            }
                            val existingByTx = if (existingIncomplete == null) {
                                rawMms.transactionId?.let { txId -> smsDao.getMessageByTransactionId(txId) }
                            } else null
                            if (existingByTx != null &&
                                existingByTx.deliveryStatus != "PENDING_DOWNLOAD" &&
                                existingByTx.systemMmsId == null
                            ) {
                                smsDao.updateMessage(existingByTx.copy(systemMmsId = rawMms.systemMmsId))
                                discardSyncCopiedMmsParts(rawMms)
                                continue
                            }

                            val isGroup = rawMms.allAddresses.size > 2 ||
                                (!rawMms.isIncoming && rawMms.allAddresses.size > 1)
                            val groupRecipients = if (isGroup) {
                                val participants = rawMms.allAddresses.filterNot { PhoneAndSenderNormalizer.isPlaceholderSender(it) }
                                if (rawMms.isIncoming) {
                                    resolveIncomingGroupRecipients(rawMms.fromAddress, participants)
                                } else {
                                    participants
                                }
                            } else emptyList()
                            val threadKey = if (groupRecipients.size > 1) {
                                buildGroupThreadKey(groupRecipients)
                            } else {
                                PhoneAndSenderNormalizer.normalizeThreadKey(rawMms.fromAddress)
                            }
                            val displayBody = when {
                                rawMms.body.isNotBlank() -> rawMms.body
                                rawMms.isPendingDownload -> rawMms.subject?.takeIf { it.isNotBlank() }
                                    ?: "Incoming MMS (${formatBytesLabel(rawMms.messageSizeBytes)}) • 100% Offline Mode"
                                else -> rawMms.subject ?: buildAttachmentFallbackSummary(rawMms.parts.map { it.contentType })
                            }
                            val partsFingerprint = if (rawMms.parts.isNotEmpty()) {
                                rawMms.parts.joinToString(",") { p ->
                                    "${p.contentType}:${p.fileName.orEmpty()}:${p.sizeBytes}:${p.textContent?.take(64).orEmpty()}"
                                }
                            } else ""
                            val bodySha = BackupCryptoEngine.sha256Hex(
                                if (partsFingerprint.isNotEmpty()) "$displayBody|${rawMms.parts.size}|$partsFingerprint"
                                else "$displayBody|${rawMms.parts.size}"
                            )
                            val mmsDedupKey = "${rawMms.systemMmsId}|$threadKey|${rawMms.timestampMillis}|$bodySha"
                            if (existingIncomplete == null &&
                                (!mmsBatchSeenKeys.add(mmsDedupKey) || smsDao.existsDuplicateForSync(threadKey, rawMms.timestampMillis, bodySha))
                            ) {
                                discardSyncCopiedMmsParts(rawMms)
                                continue
                            }

                            if (existingIncomplete != null &&
                                existingIncomplete.deliveryStatus == "PENDING_DOWNLOAD" &&
                                rawMms.isPendingDownload &&
                                existingIncomplete.rawAddress == rawMms.fromAddress &&
                                existingIncomplete.body == displayBody
                            ) {
                                discardSyncCopiedMmsParts(rawMms)
                                continue
                            }

                            val contactName = contactCache.resolveContactName(rawMms.fromAddress)
                            val ruleCategory = existingRules[threadKey]?.category
                            val extraText = rawMms.parts
                                .mapNotNull { part ->
                                    if (part.contentType == RcsInteropCodec.MIME_RBM_CARD) {
                                        RcsInteropCodec.decodeRbmPayload(part.textContent)?.summaryText
                                            ?: part.textContent
                                    } else {
                                        part.textContent
                                    }
                                }
                                .filter { it.isNotBlank() }
                                .joinToString("\n")
                                .takeIf { it.isNotBlank() }
                            val classificationText = buildCategorizationText(
                                subject = rawMms.subject,
                                body = displayBody,
                                extraText = extraText
                            )
                            val preserveManualCategory = existingIncomplete != null &&
                                existingIncomplete.classificationSource in setOf("USER_RULE", "MANUAL_MOVE")
                            val outcome = pipeline.categorize(
                                rawAddress = rawMms.fromAddress,
                                body = classificationText,
                                isSavedContact = contactName != null || groupRecipients.isNotEmpty(),
                                customRuleCategory = ruleCategory,
                                activeRegion = region
                            )
                            val resolvedCategory = if (existingIncomplete != null && preserveManualCategory) existingIncomplete.category else outcome.category
                            val resolvedSource = if (existingIncomplete != null && preserveManualCategory) existingIncomplete.classificationSource else outcome.source
                            val resolvedConfidence = if (existingIncomplete != null && preserveManualCategory) existingIncomplete.confidenceScore else outcome.confidenceScore
                            val mutedEntry = mutedMap[threadKey]
                            val isBlocked = threadKey in blockedKeys
                            val muteAutoRead = isPostInitialDeltaSync && mutedEntry != null &&
                                (mutedEntry.autoMarkRead || settings.autoMarkMutedRead)
                            val effectiveIsRead = if (isBlocked || (isPostInitialDeltaSync && resolvedCategory == SmsCategory.PROMOTIONAL) || muteAutoRead) {
                                true
                            } else {
                                rawMms.isRead
                            }
                            if ((isBlocked || (isPostInitialDeltaSync && resolvedCategory == SmsCategory.PROMOTIONAL) || muteAutoRead) && !rawMms.isRead) {
                                promoMmsIdsToMarkRead.add(rawMms.systemMmsId)
                            }

                            val existingPending = existingIncomplete
                                ?: existingByTx?.takeIf { it.deliveryStatus == "PENDING_DOWNLOAD" }

                            val targetDeliveryStatus = when {
                                rawMms.isPendingDownload -> "PENDING_DOWNLOAD"
                                rawMms.isIncoming -> "NONE"
                                rawMms.messageBox == Telephony.Mms.MESSAGE_BOX_FAILED -> "FAILED"
                                rawMms.messageBox == Telephony.Mms.MESSAGE_BOX_OUTBOX -> {
                                    val isStaleOutbox = (System.currentTimeMillis() - rawMms.timestampMillis) >= STALE_SENDING_RECOVERY_AGE_MS
                                    if (isStaleOutbox) "FAILED" else "SENDING"
                                }
                                else -> "SENT"
                            }

                            val resolvedMmsSizeBytes = rawMms.messageSizeBytes.takeIf { it > 0L }
                                ?: rawMms.parts.sumOf { it.sizeBytes }.takeIf { it > 0L }
                                ?: existingPending?.mmsSizeBytes
                                ?: 0L
                            val resolvedGroupJson = encodeRecipientsList(groupRecipients)
                            val targetEntity = if (existingPending != null) {
                                val preservedRead = if (existingPending.deliveryStatus == "PENDING_DOWNLOAD") {
                                    effectiveIsRead
                                } else {
                                    existingPending.isRead
                                }
                                existingPending.copy(
                                    systemMmsId = rawMms.systemMmsId,
                                    threadKey = threadKey,
                                    rawAddress = rawMms.fromAddress,
                                    contactName = contactName ?: existingPending.contactName,
                                    body = displayBody,
                                    bodySha256 = bodySha,
                                    timestampMillis = rawMms.timestampMillis,
                                    isIncoming = rawMms.isIncoming,
                                    isRead = preservedRead,
                                    category = resolvedCategory,
                                    extractedOtp = outcome.extractedOtp ?: existingPending.extractedOtp,
                                    confidenceScore = resolvedConfidence,
                                    classificationSource = resolvedSource,
                                    transportType = if (rawMms.isRcsBridged) "RCS" else "MMS",
                                    deliveryStatus = targetDeliveryStatus,
                                    mmsSubject = rawMms.subject ?: existingPending.mmsSubject,
                                    mmsContentLocation = rawMms.contentLocation ?: existingPending.mmsContentLocation,
                                    mmsTransactionId = rawMms.transactionId ?: existingPending.mmsTransactionId,
                                    mmsSizeBytes = resolvedMmsSizeBytes,
                                    groupRecipientsJson = resolvedGroupJson ?: existingPending.groupRecipientsJson
                                )
                            } else {
                                val keepMmsArchived = if (isPostInitialDeltaSync && smsDao.isThreadCurrentlyArchived(threadKey)) {
                                    if (settings.unarchiveOnNewSms && !isBlocked) {
                                        smsDao.setThreadArchived(threadKey, false)
                                        false
                                    } else {
                                        true
                                    }
                                } else {
                                    false
                                }
                                SmsMessageEntity(
                                    id = 0L,
                                    systemMmsId = rawMms.systemMmsId,
                                    threadKey = threadKey,
                                    rawAddress = rawMms.fromAddress,
                                    contactName = contactName,
                                    body = displayBody,
                                    bodySha256 = bodySha,
                                    timestampMillis = rawMms.timestampMillis,
                                    isIncoming = rawMms.isIncoming,
                                    isRead = effectiveIsRead,
                                    isArchived = keepMmsArchived,
                                    category = resolvedCategory,
                                    extractedOtp = outcome.extractedOtp,
                                    confidenceScore = resolvedConfidence,
                                    classificationSource = resolvedSource,
                                    transportType = if (rawMms.isRcsBridged) "RCS" else "MMS",
                                    deliveryStatus = targetDeliveryStatus,
                                    mmsSubject = rawMms.subject,
                                    mmsContentLocation = rawMms.contentLocation,
                                    mmsTransactionId = rawMms.transactionId,
                                    mmsSizeBytes = resolvedMmsSizeBytes,
                                    groupRecipientsJson = resolvedGroupJson,
                                    isHiddenReaction = false
                                )
                            }

                            val insertedMsgId = if (existingPending != null) {
                                if (rawMms.parts.isNotEmpty()) {
                                    smsDao.getAttachmentsForMessage(existingPending.id).forEach { oldAtt ->
                                        oldAtt.localFilePath?.let { path -> runCatching { File(path).delete() } }
                                    }
                                    smsDao.deleteAttachmentsForMessage(existingPending.id)
                                }
                                smsDao.updateMessage(targetEntity)
                                existingPending.id
                            } else {
                                smsDao.insertMessage(targetEntity)
                            }

                            if (rawMms.parts.isNotEmpty()) {
                                smsDao.insertAttachments(
                                    rawMms.parts.map { p ->
                                        MmsAttachmentEntity(
                                            messageId = insertedMsgId,
                                            partIndex = p.partIndex,
                                            contentType = p.contentType,
                                            fileName = p.fileName,
                                            localFilePath = p.localFilePath,
                                            contentId = p.contentId,
                                            sizeBytes = p.sizeBytes,
                                            textContent = p.textContent
                                        )
                                    }
                                )
                            }
                            insertedMmsCount++
                        }
                    }

                    if (promoMmsIdsToMarkRead.isNotEmpty()) {
                        systemSmsHelper.markSystemMmsRead(promoMmsIdsToMarkRead)
                    }
                    if (insertedMmsCount > 0) {
                        runningImported += insertedMmsCount
                        _syncProgress.value = SyncProgressState(
                            isSyncing = true,
                            importedCount = runningImported
                        )
                    }
                }

                if (runningImported > 0) {
                    val nonHidden = smsDao.getAllMessagesSnapshot().filter { !it.isHiddenReaction }
                    for (msg in nonHidden) {
                        val parsedReaction = RcsInteropCodec.parseReactionFallback(msg.body) ?: continue
                        if (!smsDao.getAttachmentsForMessage(msg.id).isEmpty()) continue
                        val folded = tryFoldReactionIntoThread(
                            threadKey = msg.threadKey,
                            senderAddress = msg.rawAddress,
                            senderDisplay = if (msg.isIncoming) (msg.contactName ?: msg.rawAddress) else "You",
                            isFromSelf = !msg.isIncoming,
                            timestampMillis = msg.timestampMillis,
                            parsed = parsedReaction,
                            excludeMessageId = msg.id
                        )
                        if (folded) {
                            smsDao.updateMessage(
                                msg.copy(
                                    isRead = true,
                                    isHiddenReaction = true,
                                    transportType = if (settings.rcsChatsEnabled) "RCS" else msg.transportType
                                )
                            )
                        }
                    }
                }

                // Eventual contact-based upgrade & missing contactName backfill
                refreshMissingContactNames()

                if (!isPostInitialDeltaSync) {
                    settingsStore.updateSettings { current ->
                        if (current.initialSyncCompleted) current else current.copy(initialSyncCompleted = true)
                    }
                }
            } finally {
                _syncProgress.value = SyncProgressState(isSyncing = false, importedCount = 0)
            }
        }
    }

    /**
     * Seeds realistic multi-category sample SMS messages ONLY when user explicitly taps
     * "Preview Demo Inbox" on an empty emulator.
     */
    suspend fun seedEmulatorDemoInbox() = withContext(Dispatchers.IO) {
        val settings = settingsStore.getSettingsSnapshot()
        val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
        val demoMessages = DemoInboxSeeder.buildDemoMessages(pipeline, region)
        smsDao.insertMessages(demoMessages)
        settingsStore.updateSettings {
            it.copy(initialSyncCompleted = true, onboardingDismissed = true)
        }
    }

    /**
     * Processes a newly received SMS PDU from `SmsDeliverReceiver`:
     * categorizes via pipeline first, folds Google Messages fallback reactions if matched,
     * auto-marks `PROMOTIONAL` as read, writes to system `Telephony.Sms.Inbox`, saves to Room,
     * honors `unarchiveOnNewSms`, and dispatches notification.
     */
    suspend fun handleIncomingSms(
        rawAddress: String,
        body: String,
        timestampMillis: Long,
        subscriptionId: Int = -1,
        sentTimestampMillis: Long? = null,
        // False for MySms' own notices (e.g. an unreadable MMS push): they live in MySms only, never in the phone's
        // real SMS store, where other apps and system backups would see a message nobody sent.
        writeToSystemProvider: Boolean = true,
        // A second attempt (the receiver ran out of time): the first attempt already wrote the provider row, and it
        // or a sync may already have saved the message, so match by content instead of inserting a duplicate.
        isRetry: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val safeTimestamp = normalizeEpochMillis(timestampMillis, System.currentTimeMillis())
        val parsedRbm = RcsInteropCodec.parseRbmPayload(body)
        val displayBody = parsedRbm?.summaryText?.takeIf { it.isNotBlank() } ?: body
        val trimmedInputAddress = rawAddress.trim()
        val effectiveRawAddress = parsedRbm?.senderName
            ?.takeIf { PhoneAndSenderNormalizer.isPlaceholderSender(trimmedInputAddress) && it.isNotBlank() }
            ?: trimmedInputAddress
        val cleanAddress = PhoneAndSenderNormalizer.repairGsm7AlphanumericAddress(
            effectiveRawAddress.trim().ifEmpty { "UNKNOWN" }
        )
        val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey(cleanAddress)
        val bodySha = BackupCryptoEngine.sha256Hex(displayBody)

        // As the default SMS app we are the only writer of this SMS. Put it in the system provider FIRST: before
        // settings decryption, contact lookup, categorisation and SQLCipher opens (seconds on a cold start of a slow
        // phone) and before waiting on livePersistMutex (a restore or sync batch can hold it far longer than the
        // receiver's 8.5 s timeout). A cancelled handler would otherwise lose the message for good; if we time out
        // after this point, the next sync imports the provider row.
        val isDefaultApp = systemSmsHelper.isDefaultSmsApp()
        val earlySystemId = if (isDefaultApp && writeToSystemProvider && !isRetry) {
            systemSmsHelper.insertIntoSystemProvider(
                address = cleanAddress,
                body = displayBody,
                timestampMillis = safeTimestamp,
                isIncoming = true,
                isRead = false,
                subscriptionId = subscriptionId,
                dateSentMillis = sentTimestampMillis
            )
        } else {
            null
        }

        val settings = runCatching { settingsStore.getSettingsSnapshot() }.getOrDefault(AppSettings())
        val contactName = try {
            contactCache.resolveContactName(cleanAddress)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val outcome = try {
            val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
            val rule = senderRuleDao.getRuleForSender(threadKey)
            pipeline.categorize(
                rawAddress = cleanAddress,
                body = displayBody,
                isSavedContact = contactName != null,
                customRuleCategory = rule?.category,
                activeRegion = region
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SmsCategorizationPipeline.CategorizationOutcome(
                category = SmsCategory.OTHER,
                extractedOtp = null,
                confidenceScore = 0.0f,
                source = "FALLBACK"
            )
        }
        val mutedEntity = activeMutedThread(threadKey)
        val isThreadMuted = mutedEntity != null
        val isSenderBlocked = database?.blockedSenderDao()?.isSenderBlocked(threadKey) == true
        val isThreadLocked = resolveOrInheritThreadLock(
            threadKey = threadKey,
            rawAddress = cleanAddress,
            contactName = contactName,
            category = outcome.category,
            settings = settings
        )
        val isVipSender = database?.vipSenderDao()?.isVipSender(threadKey) == true
        val notifDecision = PrivacyAndFocusPolicy.evaluateIncomingNotification(
            category = outcome.category,
            extractedOtp = outcome.extractedOtp,
            isBlocked = isSenderBlocked,
            isLocked = isThreadLocked,
            isMuted = isThreadMuted,
            isVip = isVipSender,
            settings = settings,
            nowMillis = safeTimestamp
        )
        val muteAutoMarkRead = mutedEntity != null && (mutedEntity.autoMarkRead || settings.autoMarkMutedRead)
        val autoMarkRead = isSenderBlocked || outcome.category == SmsCategory.PROMOTIONAL || muteAutoMarkRead

        var insertedMessageId = 0L
        var keepArchived = false
        var folded = false
        var shouldNotify = false

        // Auto-read (promo / blocked / muted) is only known after categorising; fix up the early provider row.
        if (autoMarkRead && earlySystemId != null) {
            runCatching { systemSmsHelper.markSystemMessagesRead(listOf(earlySystemId)) }
        }

        livePersistMutex.withLock {
            run {
                // Non-default: the default app wrote the provider row and a sync may already have imported it.
                // Default: our own early insert can trigger a sync that imports the row before we get the mutex;
                // in both cases notify from the synced row instead of inserting a duplicate (or staying silent).
                val syncedMatch = if (!isDefaultApp || isRetry) {
                    smsDao.findRecentSyncedIncomingSms(
                        threadKey = threadKey,
                        bodySha256 = bodySha,
                        timestampMillis = safeTimestamp
                    ) ?: if (isRetry) {
                        smsDao.findMatchingUnsyncedSms(
                            threadKey = threadKey,
                            bodySha256 = bodySha,
                            isIncoming = true,
                            timestampMillis = safeTimestamp
                        )
                    } else {
                        null
                    }
                } else {
                    earlySystemId?.let { smsDao.findBySystemSmsId(it) }
                }
                if (syncedMatch != null) {
                    if ((isSenderBlocked || muteAutoMarkRead) && !syncedMatch.isRead) {
                        smsDao.markMessageReadById(syncedMatch.id)
                        systemSmsHelper.markSingleMessageAsRead(syncedMatch)
                    }
                    val canNotifySynced = notifDecision != IncomingNotificationDecision.SUPPRESS_BLOCKED &&
                        notifDecision != IncomingNotificationDecision.SUPPRESS_MUTED &&
                        notifDecision != IncomingNotificationDecision.SUPPRESS_QUIET_HOURS
                    if (canNotifySynced && !syncedMatch.isArchived && !syncedMatch.isHiddenReaction &&
                        markNotificationDispatchedIfNew("${syncedMatch.threadKey}|${syncedMatch.bodySha256}|${safeTimestamp / 15_000L}")
                    ) {
                        val notifSenderTitle = resolveNotificationSenderTitle(
                            threadKey = syncedMatch.threadKey,
                            rawAddress = syncedMatch.rawAddress,
                            contactName = syncedMatch.contactName
                        )
                        try {
                            val silentAlert = NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                                senderKey = syncedMatch.threadKey,
                                body = syncedMatch.body,
                                category = syncedMatch.category,
                                nowMillis = syncedMatch.timestampMillis,
                                buzzCooldownEnabled = settings.senderBuzzCooldownEnabled,
                                duplicateCollapseEnabled = settings.duplicateSmsCollapseEnabled
                            )
                            notificationHelper.postIncomingSmsNotification(
                                messageId = syncedMatch.id,
                                threadKey = syncedMatch.threadKey,
                                rawAddress = syncedMatch.rawAddress,
                                senderTitle = notifSenderTitle,
                                body = syncedMatch.body,
                                category = syncedMatch.category,
                                extractedOtp = syncedMatch.extractedOtp,
                                redactPreviewForAppLock = settings.appLockEnabled,
                                timestampMillis = syncedMatch.timestampMillis,
                                subscriptionId = subscriptionId,
                                isVip = notifDecision == IncomingNotificationDecision.POST_VIP,
                                redactForLockedVault = notifDecision == IncomingNotificationDecision.POST_LOCKED_REDACTED,
                                silentAlert = silentAlert
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                        }
                    }
                    return@withLock
                }
            }

            val systemId = earlySystemId

            val wasArchived = smsDao.isThreadCurrentlyArchived(threadKey)
            keepArchived = if (wasArchived && settings.unarchiveOnNewSms) {
                smsDao.setThreadArchived(threadKey, false)
                false
            } else {
                wasArchived
            }

            val parsedReaction = if (parsedRbm == null) RcsInteropCodec.parseReactionFallback(displayBody) else null
            folded = if (parsedReaction != null) {
                tryFoldReactionIntoThread(
                    threadKey = threadKey,
                    senderAddress = cleanAddress,
                    senderDisplay = contactName ?: cleanAddress,
                    isFromSelf = false,
                    timestampMillis = safeTimestamp,
                    parsed = parsedReaction
                )
            } else false

            val entity = SmsMessageEntity(
                systemSmsId = systemId,
                threadKey = threadKey,
                rawAddress = cleanAddress,
                contactName = contactName,
                body = displayBody,
                bodySha256 = bodySha,
                timestampMillis = safeTimestamp,
                isIncoming = true,
                isRead = autoMarkRead || folded,
                isArchived = keepArchived,
                category = outcome.category,
                extractedOtp = outcome.extractedOtp,
                confidenceScore = outcome.confidenceScore,
                classificationSource = outcome.source,
                transportType = if ((parsedRbm != null || parsedReaction != null || isRcsTransportAddress(cleanAddress)) && settings.rcsChatsEnabled) "RCS" else "SMS",
                deliveryStatus = "NONE",
                isHiddenReaction = folded,
                // Which SIM it arrived on: the reply box defaults to that SIM on dual-SIM phones.
                subscriptionId = subscriptionId
            )
            insertedMessageId = smsDao.insertMessage(entity)
            if (parsedRbm != null) {
                smsDao.insertAttachments(
                    listOf(
                        MmsAttachmentEntity(
                            messageId = insertedMessageId,
                            partIndex = 0,
                            contentType = RcsInteropCodec.MIME_RBM_CARD,
                            fileName = "rbm_card.json",
                            localFilePath = null,
                            contentId = null,
                            sizeBytes = body.toByteArray(Charsets.UTF_8).size.toLong(),
                            textContent = RcsInteropCodec.encodeRbmPayload(parsedRbm)
                        )
                    )
                )
            }
            val policyAllowsNotif = notifDecision != IncomingNotificationDecision.SUPPRESS_BLOCKED &&
                notifDecision != IncomingNotificationDecision.SUPPRESS_MUTED &&
                notifDecision != IncomingNotificationDecision.SUPPRESS_QUIET_HOURS
            shouldNotify = policyAllowsNotif && !keepArchived && !folded &&
                markNotificationDispatchedIfNew("msg:$insertedMessageId")
        }

        // Execute 100% offline Inbox Automation Rules on newly inserted incoming SMS (skip for blocked quarantine and locked vault)
        var effectiveCategory = outcome.category
        if (insertedMessageId > 0L && !folded && !isSenderBlocked && !isThreadLocked) {
            val ruleDao = database?.automationRuleDao()
            val enabledRules = runCatching { ruleDao?.getEnabledRules().orEmpty() }.getOrDefault(emptyList())
            if (enabledRules.isNotEmpty()) {
                val insertedMsg = smsDao.getMessageById(insertedMessageId)
                if (insertedMsg != null) {
                    val matchedRules = InboxAutomationEngine.evaluate(insertedMsg, enabledRules)
                    var movedToTrashByRule = false
                    var archivedByRule = false
                    var markedReadByRule = false
                    val nowRule = System.currentTimeMillis()
                    for (rule in matchedRules) {
                        when (rule.actionType) {
                            AutomationRuleAction.MOVE_CATEGORY -> {
                                val targetCat = rule.targetCategory
                                    ?.let { runCatching { SmsCategory.valueOf(it) }.getOrNull() }
                                if (targetCat != null) {
                                    smsDao.updateCategoryForMessage(insertedMessageId, targetCat, "AUTOMATION_RULE")
                                    effectiveCategory = targetCat
                                }
                            }
                            AutomationRuleAction.STAR -> {
                                database?.starredMessageDao()?.starMessage(
                                    StarredMessageEntity(
                                        messageId = insertedMessageId,
                                        threadKey = threadKey,
                                        starredAtMillis = nowRule
                                    )
                                )
                            }
                            AutomationRuleAction.MARK_READ -> {
                                markMessageAsRead(insertedMessageId)
                                markedReadByRule = true
                            }
                            AutomationRuleAction.ARCHIVE -> {
                                smsDao.setThreadArchived(threadKey, true)
                                archivedByRule = true
                            }
                            AutomationRuleAction.MOVE_TO_TRASH -> {
                                moveSingleMessageToTrash(insertedMessageId)
                                movedToTrashByRule = true
                            }
                            AutomationRuleAction.CREATE_REMINDER -> {
                                if (!movedToTrashByRule) {
                                    val delayMs = rule.reminderDelayHours.coerceIn(1, 168).toLong() * 3_600_000L
                                    val senderTitle = contactName?.takeIf { it.isNotBlank() }
                                        ?: PhoneAndSenderNormalizer.formatSenderTitle(cleanAddress)
                                    upsertSmsReminder(
                                        message = insertedMsg,
                                        senderDisplay = senderTitle,
                                        noteText = "Auto-rule: ${rule.name}",
                                        remindAtMillis = nowRule + delayMs,
                                        nowMillis = nowRule
                                    )
                                }
                            }
                        }
                        ruleDao?.incrementMatchCount(rule.id, nowRule)
                    }
                    if (movedToTrashByRule || archivedByRule || markedReadByRule) {
                        shouldNotify = false
                    }
                }
            }
        }

        // Auto-unsnooze thread if a brand-new incoming SMS arrives before wake-up time
        if (threadKey in settings.snoozedThreads) {
            runCatching { unsnoozeThread(threadKey, markLatestUnread = false) }
        }

        if (shouldNotify) {
            val notifSenderTitle = resolveNotificationSenderTitle(
                threadKey = threadKey,
                rawAddress = cleanAddress,
                contactName = contactName
            )
            try {
                val silentAlert = NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                    senderKey = threadKey,
                    body = displayBody,
                    category = effectiveCategory,
                    nowMillis = safeTimestamp,
                    buzzCooldownEnabled = settings.senderBuzzCooldownEnabled,
                    duplicateCollapseEnabled = settings.duplicateSmsCollapseEnabled
                )
                notificationHelper.postIncomingSmsNotification(
                    messageId = insertedMessageId,
                    threadKey = threadKey,
                    rawAddress = cleanAddress,
                    senderTitle = notifSenderTitle,
                    body = displayBody,
                    category = effectiveCategory,
                    extractedOtp = outcome.extractedOtp,
                    redactPreviewForAppLock = settings.appLockEnabled,
                    timestampMillis = safeTimestamp,
                    subscriptionId = subscriptionId,
                    isVip = notifDecision == IncomingNotificationDecision.POST_VIP,
                    redactForLockedVault = notifDecision == IncomingNotificationDecision.POST_LOCKED_REDACTED,
                    silentAlert = silentAlert
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }

        // After the message's own notification, so these extras can never delay or lose it.
        // Delivery-day / travel-day cards (quiet notification; never sends anything).
        if (insertedMessageId > 0L && !folded && !isSenderBlocked && !isThreadLocked) {
            try {
                smsDao.getMessageById(insertedMessageId)?.let { inserted ->
                    DayCardNotifier.onIncomingMessage(appContext, inserted, settings)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }

        // Monthly budgets: a bank debit may push a category past 80% / 100% (one notification per threshold a month).
        if (insertedMessageId > 0L && !folded && outcome.category == SmsCategory.TRANSACTIONAL &&
            settings.monthlyBudgets.isNotEmpty()
        ) {
            try {
                checkBudgetAlerts()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        if (!outcome.extractedOtp.isNullOrBlank()) {
            QuickSettingsTileUpdater.requestCopyOtpTileUpdate(appContext)
        }
    }

    /**
     * Handles incoming binary MMS WAP Push PDU (`M-Notification.ind`, `M-Delivery.ind`,
     * `M-Read-Orig.ind`, or direct `M-Retrieve.conf`).
     */
    suspend fun handleIncomingMmsWapPush(
        pduBytes: ByteArray?,
        subscriptionId: Int = -1,
        timestampMillis: Long = System.currentTimeMillis()
    ) = withContext(Dispatchers.IO) {
        if (pduBytes == null || pduBytes.isEmpty()) return@withContext
        val safeFallbackTimestamp = normalizeEpochMillis(timestampMillis, System.currentTimeMillis())
        val parsed = try {
            MmsPduCodec.decodePdu(pduBytes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (parsed == null) {
            handleIncomingSms(
                rawAddress = "MMS-GATEWAY",
                body = "[Incoming Multimedia Message (MMS) notification received in 100% Offline Mode.]",
                timestampMillis = safeFallbackTimestamp,
                writeToSystemProvider = false
            )
            return@withContext
        }

        when (parsed.messageType) {
            MmsPduType.DELIVERY_IND -> {
                val deliveryInd = MmsPduCodec.parseDeliveryInd(pduBytes)
                val statusCode = deliveryInd?.status ?: parsed.statusByte
                val targetStatus = when (statusCode) {
                    MmsPduCodec.DELIVERY_STATUS_RETRIEVED,
                    MmsPduCodec.DELIVERY_STATUS_FORWARDED -> "DELIVERED"
                    MmsPduCodec.DELIVERY_STATUS_EXPIRED,
                    MmsPduCodec.DELIVERY_STATUS_REJECTED,
                    MmsPduCodec.DELIVERY_STATUS_UNREACHABLE,
                    MmsPduCodec.DELIVERY_STATUS_UNRECOGNIZED -> "FAILED"
                    // DEFERRED / INDETERMINATE: outcome unknown, keep the current status.
                    else -> null
                }
                if (targetStatus != null) {
                    val primaryId = deliveryInd?.messageId?.takeIf { it.isNotBlank() }
                    val fallbackTxId = parsed.transactionId?.takeIf { it.isNotBlank() }
                    val toAddress = deliveryInd?.toAddress ?: parsed.toAddresses.firstOrNull()
                    livePersistMutex.withLock {
                        var target = primaryId?.let { smsDao.getMessageByTransactionId(it) }
                        if (target == null && fallbackTxId != null && fallbackTxId != primaryId) {
                            target = smsDao.getMessageByTransactionId(fallbackTxId)
                        }
                        if (target == null && !toAddress.isNullOrBlank()) {
                            val normalizedToKey = PhoneAndSenderNormalizer.normalizeThreadKey(toAddress)
                            target = smsDao.findRecentOutgoingMmsForThread(normalizedToKey)
                            if (target == null) {
                                target = smsDao.getRecentOutgoingMmsCandidates().firstOrNull { candidate ->
                                    PhoneAndSenderNormalizer.normalizeThreadKey(candidate.rawAddress) == normalizedToKey ||
                                        decodeRecipientsList(candidate.groupRecipientsJson).any {
                                            PhoneAndSenderNormalizer.normalizeThreadKey(it) == normalizedToKey
                                        }
                                }
                            }
                        }
                        if (target != null) {
                            cancelMmsSendWatchdog(target.id)
                            when (targetStatus) {
                                "DELIVERED" -> {
                                    upgradeDeliveryStatus(target.id, target.deliveryStatus, "DELIVERED")
                                    target.systemMmsId?.let { sysMmsId ->
                                        systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_SENT)
                                    }
                                }
                                "FAILED" -> {
                                    if (statusRank(target.deliveryStatus) < statusRank("DELIVERED")) {
                                        smsDao.updateDeliveryStatus(target.id, "FAILED")
                                        target.systemMmsId?.let { sysMmsId ->
                                            systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_FAILED)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            MmsPduType.READ_ORIG_IND -> {
                val txId = parsed.messageId ?: parsed.transactionId
                if (!txId.isNullOrBlank()) {
                    livePersistMutex.withLock {
                        val target = smsDao.getMessageByTransactionId(txId)
                        if (target != null) {
                            upgradeDeliveryStatus(target.id, target.deliveryStatus, "READ")
                        }
                    }
                }
            }
            MmsPduType.RETRIEVE_CONF -> {
                persistRetrievedMms(
                    parsed = parsed,
                    existingPendingMessage = null,
                    fallbackTimestampMillis = safeFallbackTimestamp,
                    subscriptionId = subscriptionId
                )
            }
            MmsPduType.NOTIFICATION_IND -> {
                // Not the default SMS app: the default app downloads this MMS and MySms imports its copy on the next
                // sync. Saving our own pending copy (and downloading it again) showed every incoming MMS twice and
                // fetched it from the carrier twice.
                if (!systemSmsHelper.isDefaultSmsApp()) return@withContext
                val settings = runCatching { settingsStore.getSettingsSnapshot() }.getOrDefault(AppSettings())
                val txId = parsed.transactionId ?: "mms_${safeFallbackTimestamp}"
                val rawSender = parsed.fromAddress?.trim()?.ifEmpty { "MMS-GATEWAY" } ?: "MMS-GATEWAY"
                val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey(rawSender)
                val contactName = try {
                    contactCache.resolveContactName(rawSender)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
                val placeholderBody = parsed.subject?.takeIf { it.isNotBlank() }
                    ?: "Incoming MMS (${formatBytesLabel(parsed.messageSizeBytes)}) • 100% Offline Mode"
                val outcome = try {
                    val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
                    val rule = senderRuleDao.getRuleForSender(threadKey)
                    pipeline.categorize(
                        rawAddress = rawSender,
                        body = placeholderBody,
                        isSavedContact = contactName != null,
                        customRuleCategory = rule?.category,
                        activeRegion = region
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    SmsCategorizationPipeline.CategorizationOutcome(
                        category = SmsCategory.OTHER,
                        extractedOtp = null,
                        confidenceScore = 0.0f,
                        source = "FALLBACK"
                    )
                }
                val mutedEntity = activeMutedThread(threadKey)
                val isThreadMuted = mutedEntity != null
                val isSenderBlocked = database?.blockedSenderDao()?.isSenderBlocked(threadKey) == true
                val isThreadLocked = resolveOrInheritThreadLock(
                    threadKey = threadKey,
                    rawAddress = rawSender,
                    contactName = contactName,
                    category = outcome.category,
                    settings = settings
                )
                val isVipSender = database?.vipSenderDao()?.isVipSender(threadKey) == true
                val mmsPendingDecision = PrivacyAndFocusPolicy.evaluateIncomingNotification(
                    category = outcome.category,
                    extractedOtp = outcome.extractedOtp,
                    isBlocked = isSenderBlocked,
                    isLocked = isThreadLocked,
                    isMuted = isThreadMuted,
                    isVip = isVipSender,
                    settings = settings,
                    nowMillis = safeFallbackTimestamp
                )
                val muteAutoMarkRead = mutedEntity != null && (mutedEntity.autoMarkRead || settings.autoMarkMutedRead)
                val autoMarkRead = isSenderBlocked || outcome.category == SmsCategory.PROMOTIONAL || muteAutoMarkRead

                var pendingId = -1L
                var keepArchived = false
                livePersistMutex.withLock {
                    // After download the row's transaction id is replaced by the Message-ID, so a re-sent notice
                    // is also matched by its content location.
                    val noticeLocation = parsed.contentLocation?.trim()?.takeIf { it.isNotEmpty() }
                    if (smsDao.getMessageByTransactionId(txId) != null ||
                        (noticeLocation != null && smsDao.getMessageByContentLocation(noticeLocation) != null)
                    ) {
                        return@withLock
                    }
                    val wasArchived = smsDao.isThreadCurrentlyArchived(threadKey)
                    keepArchived = if (wasArchived && settings.unarchiveOnNewSms) {
                        smsDao.setThreadArchived(threadKey, false)
                        false
                    } else {
                        wasArchived
                    }

                    pendingId = smsDao.insertMessage(
                        SmsMessageEntity(
                            threadKey = threadKey,
                            rawAddress = rawSender,
                            contactName = contactName,
                            body = placeholderBody,
                            bodySha256 = BackupCryptoEngine.sha256Hex("$txId|$placeholderBody"),
                            timestampMillis = normalizeEpochMillis(parsed.dateEpochSeconds, safeFallbackTimestamp),
                            isIncoming = true,
                            isRead = autoMarkRead,
                            isArchived = keepArchived,
                            category = outcome.category,
                            extractedOtp = outcome.extractedOtp,
                            confidenceScore = outcome.confidenceScore,
                            classificationSource = outcome.source,
                            transportType = "MMS",
                            deliveryStatus = "PENDING_DOWNLOAD",
                            mmsSubject = parsed.subject,
                            mmsContentLocation = parsed.contentLocation,
                            mmsTransactionId = txId,
                            mmsSizeBytes = parsed.messageSizeBytes
                        )
                    )
                }
                if (pendingId < 0L) return@withContext

                val contentLoc = parsed.contentLocation
                val downloadDispatched = if (settings.autoDownloadMms && !contentLoc.isNullOrBlank()) {
                    systemSmsHelper.downloadMultimediaMessage(
                        contentLocation = contentLoc,
                        messageId = pendingId,
                        transactionId = txId,
                        subscriptionId = subscriptionId
                    ).isSuccess
                } else {
                    false
                }
                val canNotifyMmsPending = mmsPendingDecision != IncomingNotificationDecision.SUPPRESS_BLOCKED &&
                    mmsPendingDecision != IncomingNotificationDecision.SUPPRESS_MUTED &&
                    mmsPendingDecision != IncomingNotificationDecision.SUPPRESS_QUIET_HOURS
                if (!downloadDispatched && !keepArchived && canNotifyMmsPending) {
                    val notifSenderTitle = resolveNotificationSenderTitle(
                        threadKey = threadKey,
                        rawAddress = rawSender,
                        contactName = contactName
                    )
                    try {
                        val silentAlert = NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                            senderKey = threadKey,
                            body = placeholderBody,
                            category = outcome.category,
                            nowMillis = safeFallbackTimestamp,
                            buzzCooldownEnabled = settings.senderBuzzCooldownEnabled,
                            duplicateCollapseEnabled = settings.duplicateSmsCollapseEnabled
                        )
                        notificationHelper.postIncomingSmsNotification(
                            messageId = pendingId,
                            threadKey = threadKey,
                            rawAddress = rawSender,
                            senderTitle = notifSenderTitle,
                            body = placeholderBody,
                            category = outcome.category,
                            extractedOtp = outcome.extractedOtp,
                            redactPreviewForAppLock = settings.appLockEnabled,
                            timestampMillis = safeFallbackTimestamp,
                            subscriptionId = subscriptionId,
                            isVip = mmsPendingDecision == IncomingNotificationDecision.POST_VIP,
                            redactForLockedVault = mmsPendingDecision == IncomingNotificationDecision.POST_LOCKED_REDACTED,
                            silentAlert = silentAlert
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                    }
                }
            }
            else -> Unit
        }
    }

    /**
     * Posts the "new MMS" placeholder notification once when an automatic download failed. The notice path skips it
     * whenever a download was dispatched, so with mobile data off / no MMS APN every incoming MMS arrived silently.
     */
    private suspend fun notifyPendingMmsOnce(msg: SmsMessageEntity, subscriptionId: Int) {
        if (!msg.isIncoming || msg.isRead || msg.isArchived || msg.isTrashed || msg.isHiddenReaction) return
        if (!markNotificationDispatchedIfNew("mmsdl_${msg.id}")) return
        try {
            val settings = runCatching { settingsStore.getSettingsSnapshot() }.getOrDefault(AppSettings())
            val decision = PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = msg.category,
                extractedOtp = msg.extractedOtp,
                isBlocked = database?.blockedSenderDao()?.isSenderBlocked(msg.threadKey) == true,
                isLocked = database?.lockedThreadDao()?.isThreadLocked(msg.threadKey) == true,
                isMuted = database?.mutedThreadDao()?.getMutedThread(msg.threadKey) != null,
                isVip = database?.vipSenderDao()?.isVipSender(msg.threadKey) == true,
                settings = settings,
                nowMillis = System.currentTimeMillis()
            )
            if (decision == IncomingNotificationDecision.SUPPRESS_BLOCKED ||
                decision == IncomingNotificationDecision.SUPPRESS_MUTED ||
                decision == IncomingNotificationDecision.SUPPRESS_QUIET_HOURS
            ) {
                return
            }
            notificationHelper.postIncomingSmsNotification(
                messageId = msg.id,
                threadKey = msg.threadKey,
                rawAddress = msg.rawAddress,
                senderTitle = resolveNotificationSenderTitle(
                    threadKey = msg.threadKey,
                    rawAddress = msg.rawAddress,
                    contactName = msg.contactName
                ),
                body = msg.body,
                category = msg.category,
                extractedOtp = msg.extractedOtp,
                redactPreviewForAppLock = settings.appLockEnabled,
                timestampMillis = msg.timestampMillis,
                subscriptionId = subscriptionId,
                isVip = decision == IncomingNotificationDecision.POST_VIP,
                redactForLockedVault = decision == IncomingNotificationDecision.POST_LOCKED_REDACTED,
                silentAlert = false
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
        }
    }

    suspend fun downloadMmsByMessageId(messageId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val msg = smsDao.getMessageById(messageId)
            ?: return@withContext Result.failure(IllegalArgumentException("MMS message not found."))
        val contentLoc = msg.mmsContentLocation?.trim()
        if (contentLoc.isNullOrEmpty()) {
            return@withContext Result.failure(IllegalStateException("MMS download URL unavailable."))
        }
        val txId = msg.mmsTransactionId ?: "dl_$messageId"
        systemSmsHelper.downloadMultimediaMessage(
            contentLocation = contentLoc,
            messageId = messageId,
            transactionId = txId
        ).map { Unit }
    }

    suspend fun handleDownloadedMmsPdu(
        messageId: Long,
        pduFilePath: String,
        resultCode: Int,
        subscriptionId: Int = -1
    ) = withContext(Dispatchers.IO) {
        val file = pduFilePath.takeIf { it.isNotBlank() }?.let { File(it) }
        try {
            val existing = smsDao.getMessageById(messageId) ?: return@withContext
            if (resultCode != Activity.RESULT_OK || file == null || !file.exists() || file.length() == 0L) {
                smsDao.updateDeliveryStatus(messageId, "PENDING_DOWNLOAD")
                notifyPendingMmsOnce(existing, subscriptionId)
                return@withContext
            }
            val pduBytes = file.readBytes()
            val parsed = MmsPduCodec.decodePdu(pduBytes)
            // Only a successful M-Retrieve.conf replaces the pending row. An error Retrieve-Status (e.g. "message
            // not found", no body) used to turn it into an empty "MMS message" that could never be downloaded again.
            val retrieveStatus = parsed?.responseStatus
            if (parsed == null || parsed.messageType != MmsPduType.RETRIEVE_CONF ||
                (retrieveStatus != null && retrieveStatus != MmsPduCodec.RESPONSE_STATUS_OK)
            ) {
                smsDao.updateDeliveryStatus(messageId, "PENDING_DOWNLOAD")
                notifyPendingMmsOnce(existing, subscriptionId)
                return@withContext
            }
            persistRetrievedMms(
                parsed = parsed,
                existingPendingMessage = existing,
                fallbackTimestampMillis = existing.timestampMillis,
                subscriptionId = subscriptionId
            )
        } finally {
            file?.let { runCatching { it.delete() } }
        }
    }

    private suspend fun persistRetrievedMms(
        parsed: ParsedMmsPdu,
        existingPendingMessage: SmsMessageEntity?,
        fallbackTimestampMillis: Long,
        subscriptionId: Int = -1
    ) {
        val settings = runCatching { settingsStore.getSettingsSnapshot() }.getOrDefault(AppSettings())
        val rawSender = parsed.fromAddress?.trim()?.takeIf { it.isNotEmpty() }
            ?: existingPendingMessage?.rawAddress
            ?: "MMS-GATEWAY"
        val allParticipants = (listOf(rawSender) + parsed.toAddresses + parsed.ccAddresses)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val isGroup = allParticipants.size > 2
        val recipients = if (isGroup) {
            resolveIncomingGroupRecipients(rawSender, allParticipants)
        } else {
            allParticipants
        }
        val threadKey = if (isGroup) {
            buildGroupThreadKey(recipients)
        } else {
            PhoneAndSenderNormalizer.normalizeThreadKey(rawSender)
        }

        val orderedParts = MmsPduCodec.extractSmilOrderedParts(parsed.parts)
        val textSegments = mutableListOf<String>()
        val attachmentEntities = mutableListOf<MmsAttachmentEntity>()
        val persistedParts = mutableListOf<MmsPart>()
        var hasRcsPayloadPart = false

        orderedParts.forEachIndexed { index, part ->
            val baseMime = part.contentType.substringBefore(';').trim()
            if (baseMime.equals("text/plain", ignoreCase = true)) {
                val txt = runCatching {
                    String(part.data, MmsPduCodec.charsetForMibEnum(part.charset))
                }.getOrNull().orEmpty().trim()
                if (txt.isNotEmpty()) {
                    val rbmFromText = RcsInteropCodec.parseRbmPayload(txt)
                    if (rbmFromText != null) {
                        hasRcsPayloadPart = true
                        if (rbmFromText.summaryText.isNotBlank()) textSegments.add(rbmFromText.summaryText)
                        attachmentEntities.add(
                            MmsAttachmentEntity(
                                messageId = existingPendingMessage?.id ?: 0L,
                                partIndex = index,
                                contentType = RcsInteropCodec.MIME_RBM_CARD,
                                fileName = part.fileName ?: "rbm_card.json",
                                localFilePath = null,
                                contentId = part.contentId,
                                sizeBytes = part.data.size.toLong(),
                                textContent = RcsInteropCodec.encodeRbmPayload(rbmFromText)
                            )
                        )
                        persistedParts.add(part)
                    } else {
                        textSegments.add(txt)
                    }
                }
            } else if (RcsInteropCodec.isRbmJsonContentType(baseMime)) {
                hasRcsPayloadPart = true
                val rawJson = runCatching {
                    String(part.data, MmsPduCodec.charsetForMibEnum(part.charset))
                }.getOrNull().orEmpty()
                val parsedRbm = RcsInteropCodec.parseRbmPayload(rawJson)
                if (parsedRbm != null) {
                    if (parsedRbm.summaryText.isNotBlank()) textSegments.add(parsedRbm.summaryText)
                    attachmentEntities.add(
                        MmsAttachmentEntity(
                            messageId = existingPendingMessage?.id ?: 0L,
                            partIndex = index,
                            contentType = RcsInteropCodec.MIME_RBM_CARD,
                            fileName = part.fileName ?: "rbm_card.json",
                            localFilePath = null,
                            contentId = part.contentId,
                            sizeBytes = part.data.size.toLong(),
                            textContent = RcsInteropCodec.encodeRbmPayload(parsedRbm)
                        )
                    )
                } else {
                    val savedFile = systemSmsHelper.persistMmsPartBytes(
                        partIndex = index,
                        contentType = part.contentType,
                        fileName = part.fileName ?: part.contentLocation,
                        bytes = part.data
                    )
                    attachmentEntities.add(
                        MmsAttachmentEntity(
                            messageId = existingPendingMessage?.id ?: 0L,
                            partIndex = index,
                            contentType = part.contentType,
                            fileName = part.fileName ?: part.contentLocation ?: savedFile?.name,
                            localFilePath = savedFile?.absolutePath,
                            contentId = part.contentId,
                            sizeBytes = part.data.size.toLong(),
                            textContent = rawJson.takeIf { it.isNotBlank() }
                        )
                    )
                }
                persistedParts.add(part)
            } else if (RcsInteropCodec.isGsmaFtHttpContentType(baseMime)) {
                hasRcsPayloadPart = true
                val rawXml = runCatching {
                    String(part.data, MmsPduCodec.charsetForMibEnum(part.charset))
                }.getOrNull().orEmpty()
                val ftInfo = RcsInteropCodec.parseGsmaFtHttpXml(rawXml)
                if (ftInfo != null && ftInfo.summaryText.isNotBlank()) {
                    textSegments.add(ftInfo.summaryText)
                }
                attachmentEntities.add(
                    MmsAttachmentEntity(
                        messageId = existingPendingMessage?.id ?: 0L,
                        partIndex = index,
                        contentType = RcsInteropCodec.MIME_RCS_FT_HTTP,
                        fileName = ftInfo?.fileName ?: part.fileName ?: part.contentLocation ?: "rcs_file.xml",
                        localFilePath = null,
                        contentId = part.contentId,
                        sizeBytes = ftInfo?.fileSizeBytes?.takeIf { it > 0L } ?: part.data.size.toLong(),
                        textContent = rawXml.takeIf { it.isNotBlank() }
                    )
                )
                persistedParts.add(part)
            } else if (baseMime.equals("text/html", ignoreCase = true)) {
                val rawHtml = runCatching {
                    String(part.data, MmsPduCodec.charsetForMibEnum(part.charset))
                }.getOrNull().orEmpty()
                val stripped = RcsInteropCodec.stripHtmlOffline(rawHtml)
                if (stripped.isNotEmpty()) textSegments.add(stripped)
            } else {
                val savedFile = systemSmsHelper.persistMmsPartBytes(
                    partIndex = index,
                    contentType = part.contentType,
                    fileName = part.fileName ?: part.contentLocation,
                    bytes = part.data
                )
                val vCardText = if (baseMime.contains("vcard", ignoreCase = true)) {
                    runCatching {
                        String(part.data, MmsPduCodec.charsetForMibEnum(part.charset))
                    }.getOrNull()
                } else null
                attachmentEntities.add(
                    MmsAttachmentEntity(
                        messageId = existingPendingMessage?.id ?: 0L,
                        partIndex = index,
                        contentType = part.contentType,
                        fileName = part.fileName ?: part.contentLocation ?: savedFile?.name,
                        localFilePath = savedFile?.absolutePath,
                        contentId = part.contentId,
                        sizeBytes = part.data.size.toLong(),
                        textContent = vCardText
                    )
                )
                persistedParts.add(part)
            }
        }

        val bodyText = textSegments.joinToString("\n").trim().ifEmpty {
            parsed.subject ?: buildAttachmentFallbackSummary(attachmentEntities.map { it.contentType })
        }
        val contactName = try {
            contactCache.resolveContactName(rawSender)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val extraAttachmentText = attachmentEntities
            .mapNotNull { att ->
                if (att.contentType == RcsInteropCodec.MIME_RBM_CARD) {
                    RcsInteropCodec.decodeRbmPayload(att.textContent)?.summaryText ?: att.textContent
                } else {
                    att.textContent
                }
            }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .takeIf { it.isNotBlank() }
        val classificationText = buildCategorizationText(
            subject = parsed.subject,
            body = bodyText,
            extraText = extraAttachmentText
        )
        val outcome = try {
            val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
            val rule = senderRuleDao.getRuleForSender(threadKey)
            pipeline.categorize(
                rawAddress = rawSender,
                body = classificationText,
                isSavedContact = contactName != null || isGroup,
                customRuleCategory = rule?.category,
                activeRegion = region
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            SmsCategorizationPipeline.CategorizationOutcome(
                category = SmsCategory.OTHER,
                extractedOtp = null,
                confidenceScore = 0.0f,
                source = "FALLBACK"
            )
        }
        val isRcsPayload = hasRcsPayloadPart || parsed.parts.any {
            it.contentType.contains("rcs", ignoreCase = true) ||
                it.contentType.contains("gsma", ignoreCase = true) ||
                RcsInteropCodec.isRbmJsonContentType(it.contentType) ||
                RcsInteropCodec.isGsmaFtHttpContentType(it.contentType)
        } || isRcsTransportAddress(rawSender)
        val mutedEntity = activeMutedThread(threadKey)
        val isThreadMuted = mutedEntity != null
        val isSenderBlocked = database?.blockedSenderDao()?.isSenderBlocked(threadKey) == true
        val isThreadLocked = resolveOrInheritThreadLock(
            threadKey = threadKey,
            rawAddress = rawSender,
            contactName = contactName,
            category = outcome.category,
            settings = settings
        )
        val isVipSender = database?.vipSenderDao()?.isVipSender(threadKey) == true
        val mmsRetrievedDecision = PrivacyAndFocusPolicy.evaluateIncomingNotification(
            category = outcome.category,
            extractedOtp = outcome.extractedOtp,
            isBlocked = isSenderBlocked,
            isLocked = isThreadLocked,
            isMuted = isThreadMuted,
            isVip = isVipSender,
            settings = settings,
            nowMillis = fallbackTimestampMillis
        )
        val muteAutoMarkRead = mutedEntity != null && (mutedEntity.autoMarkRead || settings.autoMarkMutedRead)
        val autoMarkRead = isSenderBlocked || outcome.category == SmsCategory.PROMOTIONAL || muteAutoMarkRead
        val timestampMillis = normalizeEpochMillis(parsed.dateEpochSeconds, fallbackTimestampMillis)
        val parsedReaction = RcsInteropCodec.parseReactionFallback(bodyText)

        var targetId = 0L
        var keepArchived = false
        var folded = false
        livePersistMutex.withLock {
            folded = if (parsedReaction != null && attachmentEntities.isEmpty()) {
                tryFoldReactionIntoThread(
                    threadKey = threadKey,
                    senderAddress = rawSender,
                    senderDisplay = contactName ?: rawSender,
                    isFromSelf = false,
                    timestampMillis = timestampMillis,
                    parsed = parsedReaction,
                    excludeMessageId = existingPendingMessage?.id ?: -1L
                )
            } else false

            val systemMmsId = systemSmsHelper.insertMmsIntoSystemProvider(
                fromAddress = rawSender,
                toAddresses = parsed.toAddresses.ifEmpty { listOf("self") },
                subject = parsed.subject,
                body = bodyText,
                parts = persistedParts,
                timestampMillis = timestampMillis,
                isIncoming = true,
                isRead = autoMarkRead || folded,
                transactionId = parsed.transactionId ?: existingPendingMessage?.mmsTransactionId
            )

            val wasArchived = smsDao.isThreadCurrentlyArchived(threadKey)
            keepArchived = if (wasArchived && settings.unarchiveOnNewSms) {
                smsDao.setThreadArchived(threadKey, false)
                false
            } else {
                wasArchived
            }

            val updatedEntity = SmsMessageEntity(
                id = existingPendingMessage?.id ?: 0L,
                // Keep state the user set while the download was in flight (trashed, reactions).
                isTrashed = existingPendingMessage?.isTrashed ?: false,
                trashedAtMillis = existingPendingMessage?.trashedAtMillis,
                trashGroupId = existingPendingMessage?.trashGroupId,
                reactionsJson = existingPendingMessage?.reactionsJson,
                systemMmsId = systemMmsId,
                threadKey = threadKey,
                rawAddress = rawSender,
                contactName = contactName,
                body = bodyText,
                bodySha256 = BackupCryptoEngine.sha256Hex(bodyText),
                timestampMillis = timestampMillis,
                isIncoming = true,
                isRead = autoMarkRead || folded,
                isArchived = keepArchived,
                category = outcome.category,
                extractedOtp = outcome.extractedOtp,
                confidenceScore = outcome.confidenceScore,
                classificationSource = outcome.source,
                transportType = if (isRcsPayload) "RCS" else "MMS",
                deliveryStatus = if (parsed.readReportRequested && !autoMarkRead) "READ_REPORT_REQUESTED" else "NONE",
                mmsSubject = parsed.subject ?: existingPendingMessage?.mmsSubject,
                mmsContentLocation = parsed.contentLocation ?: existingPendingMessage?.mmsContentLocation,
                mmsTransactionId = parsed.messageId ?: parsed.transactionId ?: existingPendingMessage?.mmsTransactionId,
                mmsSizeBytes = parsed.messageSizeBytes.takeIf { it > 0L }
                    ?: attachmentEntities.sumOf { it.sizeBytes },
                groupRecipientsJson = encodeRecipientsList(if (isGroup) recipients else emptyList()),
                isHiddenReaction = folded
            )

            targetId = if (existingPendingMessage != null) {
                smsDao.getAttachmentsForMessage(existingPendingMessage.id).forEach { oldAtt ->
                    oldAtt.localFilePath?.let { path -> runCatching { File(path).delete() } }
                }
                smsDao.deleteAttachmentsForMessage(existingPendingMessage.id)
                smsDao.updateMessage(updatedEntity)
                existingPendingMessage.id
            } else {
                smsDao.insertMessage(updatedEntity)
            }

            if (attachmentEntities.isNotEmpty()) {
                smsDao.insertAttachments(attachmentEntities.map { it.copy(messageId = targetId) })
            }
        }

        if (threadKey in settings.snoozedThreads) {
            runCatching { unsnoozeThread(threadKey, markLatestUnread = false) }
        }
        if (!keepArchived && !folded && existingPendingMessage?.isTrashed != true) {
            val canNotifyRetrieved = mmsRetrievedDecision != IncomingNotificationDecision.SUPPRESS_BLOCKED &&
                mmsRetrievedDecision != IncomingNotificationDecision.SUPPRESS_MUTED &&
                mmsRetrievedDecision != IncomingNotificationDecision.SUPPRESS_QUIET_HOURS
            if (canNotifyRetrieved) {
                val notifSenderTitle = resolveNotificationSenderTitle(
                    threadKey = threadKey,
                    rawAddress = rawSender,
                    contactName = contactName
                )
                try {
                    val silentAlert = NotificationCooldownAndDeduper.shouldSilenceIncomingAlert(
                        senderKey = threadKey,
                        body = bodyText,
                        category = outcome.category,
                        nowMillis = timestampMillis,
                        buzzCooldownEnabled = settings.senderBuzzCooldownEnabled,
                        duplicateCollapseEnabled = settings.duplicateSmsCollapseEnabled
                    )
                    notificationHelper.postIncomingSmsNotification(
                        messageId = targetId,
                        threadKey = threadKey,
                        rawAddress = rawSender,
                        senderTitle = notifSenderTitle,
                        body = bodyText,
                        category = outcome.category,
                        extractedOtp = outcome.extractedOtp,
                        redactPreviewForAppLock = settings.appLockEnabled,
                        timestampMillis = timestampMillis,
                        subscriptionId = subscriptionId,
                        isVip = mmsRetrievedDecision == IncomingNotificationDecision.POST_VIP,
                        redactForLockedVault = mmsRetrievedDecision == IncomingNotificationDecision.POST_LOCKED_REDACTED,
                        silentAlert = silentAlert
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                }
            }
        }
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        if (!outcome.extractedOtp.isNullOrBlank()) {
            QuickSettingsTileUpdater.requestCopyOtpTileUpdate(appContext)
        }
    }

    /**
     * Sends an outgoing SMS via `SmsManager.sendMultipartTextMessage` with immutable
     * sent/delivery `PendingIntent`s and records it in SQLCipher Room + `Telephony.Sms.Sent`.
     */
    suspend fun sendOutgoingSms(
        destinationAddress: String,
        body: String,
        replyToMessageId: Long? = null,
        subscriptionId: Int = -1
    ): Result<String> = withContext(Dispatchers.IO) {
        val trimmedDest = destinationAddress.trim()
        val trimmedBody = body.trim()
        if (trimmedDest.isEmpty() || trimmedBody.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Recipient and message cannot be empty."))
        }

        val now = System.currentTimeMillis()
        val threadKey = PhoneAndSenderNormalizer.normalizeThreadKey(trimmedDest)
        val contactName = contactCache.resolveContactName(trimmedDest)
        val settings = settingsStore.getSettingsSnapshot()
        val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
        val rule = senderRuleDao.getRuleForSender(threadKey)

        val outcome = pipeline.categorize(
            rawAddress = trimmedDest,
            body = ReplyQuoteFormatter.extractDisplayBody(trimmedBody),
            isSavedContact = contactName != null,
            customRuleCategory = rule?.category,
            activeRegion = region
        )
        val assignedCategory = if (threadKey == "1909" && rule == null) {
            SmsCategory.SERVICE
        } else {
            resolveManualMoveOrOutcomeCategory(
                threadKey = threadKey,
                outcome = outcome,
                contactName = contactName,
                isGroup = false,
                rule = rule
            )
        }

        val (quotedId, replyToSender, replyToSnippet) = resolveReplyContext(replyToMessageId)

        val insertedId = livePersistMutex.withLock {
            if (smsDao.isThreadCurrentlyArchived(threadKey)) {
                smsDao.setThreadArchived(threadKey, false)
            }
            cancelSnoozesForThreadKeys(listOf(threadKey))
            val systemId = systemSmsHelper.insertIntoSystemProvider(
                address = trimmedDest,
                body = trimmedBody,
                timestampMillis = now,
                isIncoming = false,
                isRead = true,
                subscriptionId = subscriptionId,
                // Outbox until the radio reports the result; moved to Sent/Failed by the status callbacks.
                outgoingType = Telephony.Sms.MESSAGE_TYPE_OUTBOX
            )

            smsDao.insertMessage(
                SmsMessageEntity(
                    systemSmsId = systemId,
                    threadKey = threadKey,
                    rawAddress = trimmedDest,
                    contactName = contactName,
                    body = trimmedBody,
                    bodySha256 = BackupCryptoEngine.sha256Hex(trimmedBody),
                    timestampMillis = now,
                    isIncoming = false,
                    isRead = true,
                    isArchived = false,
                    category = assignedCategory,
                    extractedOtp = null,
                    confidenceScore = 1.0f,
                    classificationSource = "SENT",
                    transportType = "SMS",
                    deliveryStatus = "SENDING",
                    replyToMessageId = quotedId,
                    replyToSender = replyToSender,
                    replyToSnippet = replyToSnippet,
                    subscriptionId = subscriptionId
                )
            )
        }

        val carrierDest = PhoneAndSenderNormalizer.unwrapTransportAddress(trimmedDest).ifBlank { trimmedDest }
        val sendResult = systemSmsHelper.sendMultipartSms(
            destinationAddress = carrierDest,
            messageText = trimmedBody,
            messageId = insertedId,
            requestDeliveryReport = true,
            subscriptionId = subscriptionId
        )
        if (sendResult.isFailure) {
            if (systemSmsHelper.isRunningOnEmulator()) {
                smsDao.updateDeliveryStatus(insertedId, "SENT")
                syncSystemSmsType(insertedId, Telephony.Sms.MESSAGE_TYPE_SENT)
            } else {
                smsDao.updateDeliveryStatus(insertedId, "FAILED")
                syncSystemSmsType(insertedId, Telephony.Sms.MESSAGE_TYPE_FAILED)
                return@withContext Result.failure(
                    sendResult.exceptionOrNull() ?: IllegalStateException("Failed to transmit SMS.")
                )
            }
        }
        Result.success(threadKey)
    }

    /**
     * Sends an outgoing MMS (single or Group MMS, optional subject, multi-part SMIL media/vCard/text)
     * via OS-brokered `SmsManager.sendMultimediaMessage`.
     */
    suspend fun sendOutgoingMms(
        recipients: List<String>,
        body: String,
        subject: String? = null,
        attachments: List<PendingMmsAttachment>,
        replyToMessageId: Long? = null,
        subscriptionId: Int = -1
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanRecipients = recipients.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val trimmedBody = body.trim()
        val trimmedSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanRecipients.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("At least one recipient is required."))
        }
        if (trimmedBody.isEmpty() && attachments.isEmpty() && trimmedSubject.isNullOrEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Message text or attachment is required."))
        }

        val now = System.currentTimeMillis()
        val primaryAddress = cleanRecipients.first()
        val isGroup = cleanRecipients.size > 1
        val threadKey = if (isGroup) {
            buildGroupThreadKey(cleanRecipients)
        } else {
            PhoneAndSenderNormalizer.normalizeThreadKey(primaryAddress)
        }

        val contactName = if (isGroup) {
            cleanRecipients.joinToString(", ") { addr -> contactCache.resolveContactName(addr) ?: addr }
        } else {
            contactCache.resolveContactName(primaryAddress)
        }

        val settings = settingsStore.getSettingsSnapshot()
        val preparedAttachments = systemSmsHelper.prepareOutgoingMmsAttachments(attachments, subscriptionId)
        val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
        val rule = senderRuleDao.getRuleForSender(threadKey)
        val displayBody = trimmedBody.ifEmpty {
            trimmedSubject ?: buildAttachmentFallbackSummary(preparedAttachments.map { it.contentType })
        }
        val outcome = pipeline.categorize(
            rawAddress = primaryAddress,
            body = ReplyQuoteFormatter.extractDisplayBody(displayBody),
            isSavedContact = contactName != null || isGroup,
            customRuleCategory = rule?.category,
            activeRegion = region
        )
        val assignedCategory = resolveManualMoveOrOutcomeCategory(
            threadKey = threadKey,
            outcome = outcome,
            contactName = contactName,
            isGroup = isGroup,
            rule = rule
        )

        val (quotedId, replyToSender, replyToSnippet) = resolveReplyContext(replyToMessageId)

        val pduParts = mutableListOf<MmsPart>()
        if (trimmedBody.isNotEmpty()) {
            pduParts.add(
                MmsPart(
                    contentType = "text/plain",
                    contentId = "<text_0>",
                    contentLocation = "text_0.txt",
                    fileName = "text_0.txt",
                    data = trimmedBody.toByteArray(Charsets.UTF_8)
                )
            )
        }

        val attachmentEntities = mutableListOf<MmsAttachmentEntity>()
        preparedAttachments.forEachIndexed { idx, att ->
            val bytes = when {
                !att.localFilePath.isNullOrBlank() && File(att.localFilePath).exists() ->
                    File(att.localFilePath).readBytes()
                att.textContent != null -> att.textContent.toByteArray(Charsets.UTF_8)
                else -> ByteArray(0)
            }
            val persistedPath = if (!att.localFilePath.isNullOrBlank()) {
                att.localFilePath
            } else if (bytes.isNotEmpty()) {
                systemSmsHelper.persistMmsPartBytes(idx, att.contentType, att.fileName, bytes)?.absolutePath
            } else null

            val safeName = MmsPduCodec.sanitizeContentLocation(att.fileName, att.contentType, idx)
            val cid = "<part_$idx>"
            pduParts.add(
                MmsPart(
                    contentType = att.contentType,
                    contentId = cid,
                    contentLocation = safeName,
                    fileName = safeName,
                    data = bytes
                )
            )
            attachmentEntities.add(
                MmsAttachmentEntity(
                    messageId = 0L,
                    partIndex = idx,
                    contentType = att.contentType,
                    fileName = safeName,
                    localFilePath = persistedPath,
                    contentId = cid,
                    sizeBytes = bytes.size.toLong().coerceAtLeast(att.sizeBytes),
                    textContent = att.textContent
                )
            )
        }

        val txId = "traisms_${now}_${UUID.randomUUID().toString().take(6)}"
        val carrierSupport = systemSmsHelper.checkCarrierMmsSupport(subscriptionId)
        val initialBox = if (carrierSupport.isSupported) {
            Telephony.Mms.MESSAGE_BOX_OUTBOX
        } else {
            Telephony.Mms.MESSAGE_BOX_FAILED
        }
        val initialDeliveryStatus = if (carrierSupport.isSupported) "SENDING" else "FAILED"

        val (systemMmsId, messageId) = livePersistMutex.withLock {
            if (smsDao.isThreadCurrentlyArchived(threadKey)) {
                smsDao.setThreadArchived(threadKey, false)
            }
            cancelSnoozesForThreadKeys(listOf(threadKey))
            val insertedSystemMmsId = systemSmsHelper.insertMmsIntoSystemProvider(
                fromAddress = "insert-address-token",
                toAddresses = cleanRecipients,
                subject = trimmedSubject,
                body = trimmedBody,
                parts = pduParts,
                timestampMillis = now,
                isIncoming = false,
                isRead = true,
                transactionId = txId,
                messageBox = initialBox
            )

            val insertedMessageId = smsDao.insertMessage(
                SmsMessageEntity(
                    systemMmsId = insertedSystemMmsId,
                    threadKey = threadKey,
                    rawAddress = primaryAddress,
                    contactName = contactName,
                    body = displayBody,
                    bodySha256 = BackupCryptoEngine.sha256Hex("$txId|$displayBody"),
                    timestampMillis = now,
                    isIncoming = false,
                    isRead = true,
                    isArchived = false,
                    category = assignedCategory,
                    extractedOtp = null,
                    confidenceScore = 1.0f,
                    classificationSource = "SENT",
                    transportType = "MMS",
                    deliveryStatus = initialDeliveryStatus,
                    mmsSubject = trimmedSubject,
                    mmsTransactionId = txId,
                    mmsSizeBytes = pduParts.sumOf { it.data.size.toLong() },
                    groupRecipientsJson = encodeRecipientsList(if (isGroup) cleanRecipients else emptyList()),
                    replyToMessageId = quotedId,
                    replyToSender = replyToSender,
                    replyToSnippet = replyToSnippet
                )
            )

            if (attachmentEntities.isNotEmpty()) {
                smsDao.insertAttachments(attachmentEntities.map { it.copy(messageId = insertedMessageId) })
            }
            insertedSystemMmsId to insertedMessageId
        }

        if (!carrierSupport.isSupported) {
            val baseReason = carrierSupport.userReason ?: "Your carrier does not support carrier MMS"
            return@withContext Result.failure(
                CarrierMmsUnsupportedException(
                    userMessage = "$baseReason — marked as Failed",
                    carrierLabel = carrierSupport.carrierLabel,
                    threadKey = threadKey
                )
            )
        }

        val pduBytes = MmsPduCodec.encodeSendReq(
            MmsSendReqInput(
                transactionId = txId,
                toAddresses = cleanRecipients,
                subject = trimmedSubject,
                epochSeconds = now / 1000L,
                deliveryReport = true,
                readReport = settings.sendReadReceipts,
                parts = pduParts
            )
        )

        val sendResult = systemSmsHelper.sendMultimediaMessage(pduBytes, messageId, subscriptionId = subscriptionId)
        if (sendResult.isFailure) {
            if (systemSmsHelper.isRunningOnEmulator()) {
                smsDao.updateDeliveryStatus(messageId, "SENT")
                systemMmsId?.let { systemSmsHelper.updateSystemMmsBox(it, Telephony.Mms.MESSAGE_BOX_SENT) }
            } else {
                smsDao.updateDeliveryStatus(messageId, "FAILED")
                systemMmsId?.let { systemSmsHelper.updateSystemMmsBox(it, Telephony.Mms.MESSAGE_BOX_FAILED) }
                return@withContext Result.failure(
                    sendResult.exceptionOrNull() ?: IllegalStateException("Failed to transmit MMS.")
                )
            }
        } else {
            scheduleMmsSendWatchdog(messageId)
        }
        Result.success(threadKey)
    }

    suspend fun handleSmsDeliveryStatusCallback(
        messageId: Long,
        isDeliveryReport: Boolean,
        resultCode: Int,
        partIndex: Int = 0,
        partCount: Int = 1
    ) = withContext(Dispatchers.IO) {
        val msg = smsDao.getMessageById(messageId) ?: return@withContext
        val isLastPart = partIndex >= partCount - 1
        if (isLastPart || resultCode != Activity.RESULT_OK) sendStartedAtMillis.remove(messageId)
        if (isDeliveryReport) {
            // One delivery report per part; the last part's report stands for the whole message.
            if (resultCode == Activity.RESULT_OK && isLastPart && msg.id !in sendPartFailed) {
                upgradeDeliveryStatus(msg.id, msg.deliveryStatus, "DELIVERED")
            }
            return@withContext
        }
        if (resultCode != Activity.RESULT_OK) {
            // Any failed part fails the whole message, even if another part already reported success.
            sendPartFailed.add(msg.id)
            if (statusRank(msg.deliveryStatus) <= statusRank("SENT")) {
                smsDao.updateDeliveryStatus(msg.id, "FAILED")
                msg.systemSmsId?.let { systemSmsHelper.updateSystemSmsType(it, Telephony.Sms.MESSAGE_TYPE_FAILED) }
            }
            return@withContext
        }
        // Only the last part's success completes the send, and never over an earlier part's failure.
        // (Still upgrades FAILED -> SENT when no part failed, e.g. stale recovery fired before the callback.)
        if (isLastPart && msg.id !in sendPartFailed) {
            upgradeDeliveryStatus(msg.id, msg.deliveryStatus, "SENT")
            msg.systemSmsId?.let { systemSmsHelper.updateSystemSmsType(it, Telephony.Sms.MESSAGE_TYPE_SENT) }
        }
    }

    suspend fun handleMmsSentResult(
        messageId: Long,
        pduFilePath: String?,
        resultCode: Int,
        responsePduBytes: ByteArray?
    ) = withContext(Dispatchers.IO) {
        cancelMmsSendWatchdog(messageId)
        sendStartedAtMillis.remove(messageId)
        pduFilePath?.let { path -> runCatching { File(path).delete() } }
        systemSmsHelper.deleteSendPduFilesForMessage(messageId)
        val msg = smsDao.getMessageById(messageId) ?: return@withContext
        val sendConfStatus = MmsPduCodec.parseSendConfStatus(responsePduBytes)
        val sendConfMsgId = MmsPduCodec.parseSendConfMessageId(responsePduBytes)
        val isCarrierAccepted = resultCode == Activity.RESULT_OK &&
            (sendConfStatus == null || sendConfStatus == MmsPduCodec.RESPONSE_STATUS_OK)
        if (isCarrierAccepted) {
            val updatedMsgId = sendConfMsgId
                ?: responsePduBytes?.let { MmsPduCodec.decodePdu(it)?.messageId }?.trim()?.takeIf { it.isNotEmpty() }
            if (!updatedMsgId.isNullOrBlank()) {
                smsDao.updateMessage(
                    msg.copy(
                        deliveryStatus = if (statusRank(msg.deliveryStatus) < statusRank("SENT")) "SENT" else msg.deliveryStatus,
                        mmsTransactionId = updatedMsgId
                    )
                )
            } else {
                upgradeDeliveryStatus(msg.id, msg.deliveryStatus, "SENT")
            }
            msg.systemMmsId?.let { sysMmsId ->
                systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_SENT)
            }
        } else {
            upgradeDeliveryStatus(msg.id, msg.deliveryStatus, "FAILED")
            if (statusRank(msg.deliveryStatus) <= statusRank("SENDING")) {
                msg.systemMmsId?.let { sysMmsId ->
                    systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_FAILED)
                }
            }
        }
    }

    suspend fun retryFailedMessage(messageId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val msg = smsDao.getMessageById(messageId)
            ?: return@withContext Result.failure(IllegalArgumentException("Message not found."))
        if (msg.isIncoming || msg.deliveryStatus != "FAILED") {
            return@withContext Result.failure(IllegalStateException("Only failed outgoing messages can be retried."))
        }

        if (msg.transportType == "MMS") {
            val carrierSupport = systemSmsHelper.checkCarrierMmsSupport()
            if (!carrierSupport.isSupported) {
                msg.systemMmsId?.let { sysMmsId ->
                    systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_FAILED)
                }
                val baseReason = carrierSupport.userReason ?: "Your carrier does not support carrier MMS"
                return@withContext Result.failure(
                    CarrierMmsUnsupportedException(
                        userMessage = "$baseReason — marked as Failed",
                        carrierLabel = carrierSupport.carrierLabel,
                        threadKey = msg.threadKey
                    )
                )
            }
            smsDao.updateDeliveryStatus(messageId, "SENDING")
            sendStartedAtMillis[messageId] = System.currentTimeMillis()
            sendPartFailed.remove(messageId)
            msg.systemMmsId?.let { sysMmsId ->
                systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_OUTBOX)
            }
            val recipients = decodeRecipientsList(msg.groupRecipientsJson)
                .ifEmpty { listOf(msg.rawAddress) }
            val attachments = smsDao.getAttachmentsForMessage(messageId)
            val pendingInput = attachments.mapIndexed { idx, att ->
                PendingMmsAttachment(
                    uri = null,
                    contentType = att.contentType,
                    fileName = att.fileName ?: "part_$idx",
                    localFilePath = att.localFilePath,
                    sizeBytes = att.sizeBytes,
                    textContent = att.textContent
                )
            }
            val prepared = systemSmsHelper.prepareOutgoingMmsAttachments(pendingInput)
            val pduParts = mutableListOf<MmsPart>()
            val fallbackSummary = if (prepared.isNotEmpty()) {
                buildAttachmentFallbackSummary(prepared.map { it.contentType })
            } else null
            val hasTextBody = msg.body.isNotBlank() &&
                msg.body != msg.mmsSubject &&
                msg.body != fallbackSummary
            if (hasTextBody) {
                pduParts.add(
                    MmsPart(
                        contentType = "text/plain",
                        contentId = "<text_0>",
                        contentLocation = "text_0.txt",
                        fileName = "text_0.txt",
                        data = msg.body.toByteArray(Charsets.UTF_8)
                    )
                )
            }
            val updatedEntities = mutableListOf<MmsAttachmentEntity>()
            var attachmentsChanged = false
            prepared.forEachIndexed { idx, att ->
                val orig = attachments.getOrNull(idx)
                val data = att.localFilePath?.let { File(it) }?.takeIf { it.exists() }?.readBytes()
                    ?: att.textContent?.toByteArray(Charsets.UTF_8)
                    ?: ByteArray(0)
                val safeName = MmsPduCodec.sanitizeContentLocation(att.fileName, att.contentType, idx)
                if (orig != null && (orig.localFilePath != att.localFilePath || orig.contentType != att.contentType || orig.fileName != safeName)) {
                    attachmentsChanged = true
                }
                val cid = orig?.contentId ?: "<part_$idx>"
                pduParts.add(
                    MmsPart(
                        contentType = att.contentType,
                        contentId = cid,
                        contentLocation = safeName,
                        fileName = safeName,
                        data = data
                    )
                )
                if (orig != null) {
                    updatedEntities.add(
                        orig.copy(
                            contentType = att.contentType,
                            fileName = safeName,
                            localFilePath = att.localFilePath,
                            sizeBytes = data.size.toLong().coerceAtLeast(att.sizeBytes)
                        )
                    )
                }
            }
            if (attachmentsChanged && updatedEntities.isNotEmpty()) {
                smsDao.deleteAttachmentsForMessage(messageId)
                smsDao.insertAttachments(updatedEntities)
            }
            val txId = msg.mmsTransactionId ?: "retry_${System.currentTimeMillis()}"
            val pdu = MmsPduCodec.encodeSendReq(
                MmsSendReqInput(
                    transactionId = txId,
                    toAddresses = recipients,
                    subject = msg.mmsSubject,
                    epochSeconds = System.currentTimeMillis() / 1000L,
                    parts = pduParts
                )
            )
            systemSmsHelper.sendMultimediaMessage(pdu, messageId, subscriptionId = msg.subscriptionId).map { Unit }.onSuccess {
                scheduleMmsSendWatchdog(messageId)
            }.onFailure {
                if (systemSmsHelper.isRunningOnEmulator()) {
                    smsDao.updateDeliveryStatus(messageId, "SENT")
                    msg.systemMmsId?.let { sysMmsId ->
                        systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_SENT)
                    }
                } else {
                    smsDao.updateDeliveryStatus(messageId, "FAILED")
                    msg.systemMmsId?.let { sysMmsId ->
                        systemSmsHelper.updateSystemMmsBox(sysMmsId, Telephony.Mms.MESSAGE_BOX_FAILED)
                    }
                }
            }
        } else {
            smsDao.updateDeliveryStatus(messageId, "SENDING")
            sendStartedAtMillis[messageId] = System.currentTimeMillis()
            sendPartFailed.remove(messageId)
            msg.systemSmsId?.let { systemSmsHelper.updateSystemSmsType(it, Telephony.Sms.MESSAGE_TYPE_OUTBOX) }
            val carrierDest = PhoneAndSenderNormalizer.unwrapTransportAddress(msg.rawAddress).ifBlank { msg.rawAddress }
            // Retry on the SIM the message was first sent from (-1 = phone's default SMS SIM).
            systemSmsHelper.sendMultipartSms(
                carrierDest,
                msg.body,
                messageId = messageId,
                subscriptionId = msg.subscriptionId
            ).onFailure {
                if (systemSmsHelper.isRunningOnEmulator()) {
                    smsDao.updateDeliveryStatus(messageId, "SENT")
                    msg.systemSmsId?.let { systemSmsHelper.updateSystemSmsType(it, Telephony.Sms.MESSAGE_TYPE_SENT) }
                } else {
                    smsDao.updateDeliveryStatus(messageId, "FAILED")
                    msg.systemSmsId?.let { systemSmsHelper.updateSystemSmsType(it, Telephony.Sms.MESSAGE_TYPE_FAILED) }
                }
            }
        }
    }

    /**
     * Toggles a tapback emoji reaction on [targetMessageId] locally and optionally dispatches
     * a Google Messages-compatible SMS/MMS fallback reaction when RCS/MMS interop is active.
     */
    suspend fun sendReaction(targetMessageId: Long, emoji: String): Result<Unit> = withContext(Dispatchers.IO) {
        val target = smsDao.getMessageById(targetMessageId)
            ?: return@withContext Result.failure(IllegalArgumentException("Target message not found."))
        val now = System.currentTimeMillis()
        val (updatedJson, wasRemoved) = RcsInteropCodec.toggleReaction(
            existingJson = target.reactionsJson,
            emoji = emoji,
            senderAddress = "SELF",
            senderDisplay = "You",
            isFromSelf = true,
            timestampMillis = now
        )
        smsDao.updateReactionsJson(targetMessageId, updatedJson)

        val settings = settingsStore.getSettingsSnapshot()
        // Only real phone numbers (or groups) get the SMS reaction fallback; a 3-6 digit commercial short code
        // (bank/2FA) would receive a chargeable "Liked ..." SMS, possibly read as a keyword.
        val reactionTargetIsGroup = decodeRecipientsList(target.groupRecipientsJson).size > 1
        if (settings.rcsChatsEnabled && (reactionTargetIsGroup ||
                PhoneAndSenderNormalizer.classifySenderType(target.rawAddress) ==
                com.example.domain.classifier.SenderAddressType.FULL_NUMERIC_PHONE)
        ) {
            val firstAttachmentMime = smsDao.getAttachmentsForMessage(targetMessageId).firstOrNull()?.contentType
            val fallbackText = RcsInteropCodec.encodeReactionFallback(
                emoji = emoji,
                targetBody = target.body,
                primaryAttachmentMime = firstAttachmentMime,
                isRemoval = wasRemoved
            )
            val recipients = decodeRecipientsList(target.groupRecipientsJson)
                .ifEmpty { listOf(target.rawAddress) }
            if (recipients.size > 1) {
                val pdu = MmsPduCodec.encodeSendReq(
                    MmsSendReqInput(
                        transactionId = "rx_${now}",
                        toAddresses = recipients,
                        epochSeconds = now / 1000L,
                        deliveryReport = false,
                        readReport = false,
                        parts = listOf(
                            MmsPart(
                                contentType = "text/plain",
                                contentId = "<text_0>",
                                contentLocation = "text_0.txt",
                                data = fallbackText.toByteArray(Charsets.UTF_8)
                            )
                        )
                    )
                )
                systemSmsHelper.sendMultimediaMessage(pdu, -1L)
            } else if (systemSmsHelper.hasSendSmsPermission()) {
                val rawDest = recipients.first()
                val carrierDest = PhoneAndSenderNormalizer.unwrapTransportAddress(rawDest).ifBlank { rawDest }
                systemSmsHelper.sendMultipartSms(
                    destinationAddress = carrierDest,
                    messageText = fallbackText,
                    messageId = -1L,
                    requestDeliveryReport = false
                )
            }
        }
        Result.success(Unit)
    }

    private suspend fun tryFoldReactionIntoThread(
        threadKey: String,
        senderAddress: String,
        senderDisplay: String,
        isFromSelf: Boolean,
        timestampMillis: Long,
        parsed: ParsedReactionFallback,
        excludeMessageId: Long = -1L
    ): Boolean {
        val candidates = smsDao.getMessagesInThreadSnapshot(threadKey)
            .filter { it.id != excludeMessageId && RcsInteropCodec.parseReactionFallback(it.body) == null }
        if (candidates.isEmpty()) return false

        val quoted = parsed.quotedText?.trim()?.lowercase(Locale.ROOT)
        val matched = (if (!quoted.isNullOrEmpty()) {
            candidates.firstOrNull { msg ->
                msg.body.trim().lowercase(Locale.ROOT) == quoted
            } ?: candidates.firstOrNull { msg ->
                msg.body.trim().lowercase(Locale.ROOT).startsWith(quoted)
            } ?: if (quoted.length >= 4) {
                candidates.firstOrNull { msg ->
                    msg.body.trim().lowercase(Locale.ROOT).contains(quoted)
                }
            } else null
        } else if (!parsed.mediaKind.isNullOrBlank()) {
            val kind = parsed.mediaKind.lowercase(Locale.ROOT)
            candidates.firstOrNull { msg ->
                val atts = smsDao.getAttachmentsForMessage(msg.id)
                atts.any { att ->
                    val mime = att.contentType.lowercase(Locale.ROOT)
                    when (kind) {
                        "image", "photo" -> mime.startsWith("image/")
                        "video" -> mime.startsWith("video/")
                        "audio message" -> mime.startsWith("audio/")
                        "contact" -> mime.contains("vcard")
                        "file" -> true
                        else -> false
                    }
                }
            } ?: candidates.firstOrNull()
        } else {
            candidates.firstOrNull()
        }) ?: return false

        val currentList = RcsInteropCodec.decodeReactions(matched.reactionsJson).toMutableList()
        val targetSenderKey = normalizeReactionSenderKey(senderAddress)
        val targetEmojiKey = RcsInteropCodec.normalizeEmojiKey(parsed.emoji)
        if (parsed.isRemoval) {
            currentList.removeAll {
                normalizeReactionSenderKey(it.senderAddress) == targetSenderKey &&
                    RcsInteropCodec.normalizeEmojiKey(it.emoji) == targetEmojiKey
            }
        } else {
            currentList.removeAll { normalizeReactionSenderKey(it.senderAddress) == targetSenderKey }
            currentList.add(
                MessageReaction(
                    emoji = parsed.emoji,
                    senderAddress = senderAddress,
                    senderDisplay = senderDisplay,
                    timestampMillis = timestampMillis,
                    isFromSelf = isFromSelf
                )
            )
        }
        smsDao.updateReactionsJson(matched.id, RcsInteropCodec.encodeReactions(currentList))
        return true
    }

    private fun normalizeReactionSenderKey(senderAddress: String): String {
        val trimmed = senderAddress.trim()
        if (trimmed.equals("SELF", ignoreCase = true)) return "SELF"
        return PhoneAndSenderNormalizer.normalizeThreadKey(trimmed)
    }

    private fun isRcsTransportAddress(rawAddress: String): Boolean {
        val lower = rawAddress.trim().lowercase(Locale.ROOT)
        return lower.contains("@rbm.") ||
            lower.contains(".rcs.") ||
            lower.startsWith("sip:") ||
            lower.startsWith("sips:") ||
            lower.startsWith("rbm:") ||
            lower.startsWith("bot:")
    }

    private suspend fun resolveNotificationSenderTitle(
        threadKey: String,
        rawAddress: String,
        contactName: String?
    ): String {
        val nickname = database?.senderNicknameDao()?.getNickname(canonicalNicknameKey(threadKey))
            ?.nickname?.trim()?.takeIf { it.isNotEmpty() }
        return nickname ?: contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(rawAddress)
    }

    private suspend fun resolveReplyContext(replyToMessageId: Long?): Triple<Long?, String?, String?> {
        val quotedTarget = replyToMessageId?.let { smsDao.getMessageById(it) } ?: return Triple(null, null, null)
        val replyToSender = if (quotedTarget.isIncoming) {
            quotedTarget.contactName ?: quotedTarget.rawAddress
        } else {
            "You"
        }
        val cleanTargetBody = ReplyQuoteFormatter.extractDisplayBody(quotedTarget.body).trim()
        val snippetSource = cleanTargetBody.ifEmpty { quotedTarget.mmsSubject?.trim().orEmpty() }
        val replyToSnippet = snippetSource.takeIf { it.isNotEmpty() }?.let {
            RcsInteropCodec.takeCodePointSafe(it, 100)
        } ?: if (smsDao.getAttachmentsForMessage(quotedTarget.id).isNotEmpty()) {
            "Attachment"
        } else {
            null
        }
        return Triple(quotedTarget.id, replyToSender, replyToSnippet)
    }

    private suspend fun resolveManualMoveOrOutcomeCategory(
        threadKey: String,
        outcome: SmsCategorizationPipeline.CategorizationOutcome,
        contactName: String?,
        isGroup: Boolean,
        rule: SenderCategoryRuleEntity?
    ): SmsCategory {
        if (rule != null) return rule.category
        val threadMessages = smsDao.getMessagesInThreadSnapshot(threadKey)
        val manualMoveMsg = threadMessages.firstOrNull { it.classificationSource == "MANUAL_MOVE" }
        if (manualMoveMsg != null) {
            return manualMoveMsg.category
        }
        val latestThreadMsg = threadMessages.firstOrNull()
        if (contactName != null || isGroup) return SmsCategory.PERSONAL
        if (outcome.source == "LOW_CONF_FALLBACK") {
            return latestThreadMsg?.category ?: outcome.category
        }
        return outcome.category
    }

    private fun normalizeEpochMillis(rawTimestamp: Long, fallbackMillis: Long): Long = when {
        rawTimestamp <= 0L -> fallbackMillis
        rawTimestamp < 10_000_000_000L -> rawTimestamp * 1000L
        else -> rawTimestamp
    }

    private suspend fun upgradeDeliveryStatus(messageId: Long, currentStatus: String, newStatus: String) {
        if (newStatus == "FAILED") {
            if (statusRank(currentStatus) <= statusRank("SENDING")) {
                smsDao.updateDeliveryStatus(messageId, "FAILED")
            }
            return
        }
        if (statusRank(newStatus) > statusRank(currentStatus)) {
            smsDao.updateDeliveryStatus(messageId, newStatus)
        }
    }

    private fun statusRank(status: String): Int = when (status.uppercase(Locale.ROOT)) {
        "NONE" -> 0
        "FAILED" -> 1
        "SENDING" -> 2
        "SENT" -> 3
        "DELIVERED" -> 4
        "READ" -> 5
        else -> 0
    }

    /**
     * Incoming group MMS list every participant including the user's own number, while groups started in this app
     * are keyed without it, so replies split into a second thread (and replying there also messaged ourselves).
     * Without READ_PHONE_NUMBERS we can't read our own number, so: if a group thread already exists for the
     * participants minus exactly one recipient address, that address is ours; drop it.
     */
    private suspend fun resolveIncomingGroupRecipients(sender: String, participants: List<String>): List<String> {
        if (participants.size <= 2) return participants
        if (smsDao.countVisibleMessagesInThread(buildGroupThreadKey(participants)) > 0) return participants
        val senderKey = PhoneAndSenderNormalizer.normalizeThreadKey(sender)
        for (candidate in participants) {
            val candidateKey = PhoneAndSenderNormalizer.normalizeThreadKey(candidate)
            if (candidateKey == senderKey) continue
            val withoutCandidate = participants.filterNot { PhoneAndSenderNormalizer.normalizeThreadKey(it) == candidateKey }
            if (withoutCandidate.size < 2) continue
            if (smsDao.countVisibleMessagesInThread(buildGroupThreadKey(withoutCandidate)) > 0) return withoutCandidate
        }
        return participants
    }

    private fun buildGroupThreadKey(recipients: List<String>): String {
        val normalized = recipients
            .map { PhoneAndSenderNormalizer.normalizeThreadKey(it) }
            .distinct()
            .sorted()
            .joinToString("|")
        return "GRP_${BackupCryptoEngine.sha256Hex(normalized).take(12)}"
    }

    private fun encodeRecipientsList(recipients: List<String>): String? {
        if (recipients.isEmpty()) return null
        return json.encodeToString(ListSerializer(String.serializer()), recipients)
    }

    private fun decodeRecipientsList(recipientsJson: String?): List<String> {
        if (recipientsJson.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(String.serializer()), recipientsJson)
        }.getOrDefault(emptyList())
    }

    private fun buildCategorizationText(
        subject: String?,
        body: String,
        extraText: String? = null
    ): String = listOfNotNull(
        subject?.trim()?.takeIf { it.isNotEmpty() },
        body.trim().takeIf { it.isNotEmpty() },
        extraText?.trim()?.takeIf { it.isNotEmpty() }
    ).distinct().joinToString("\n")

    private fun buildAttachmentFallbackSummary(mimeTypes: List<String>): String {
        val first = mimeTypes.firstOrNull()?.lowercase(Locale.ROOT) ?: return "MMS message"
        return when {
            first.startsWith("image/") -> "📷 Photo"
            first.startsWith("video/") -> "🎬 Video"
            first.startsWith("audio/") -> "🎵 Audio message"
            first.contains("vcard") -> "👤 Contact card"
            else -> "📎 Attachment"
        }
    }

    private fun formatBytesLabel(bytes: Long): String = when {
        bytes <= 0L -> "MMS"
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    suspend fun saveAttachmentToUri(
        attachment: MmsAttachmentEntity,
        destinationUri: Uri
    ): Result<Long> = withContext(Dispatchers.IO) {
        systemSmsHelper.saveAttachmentToUri(attachment, destinationUri)
    }

    suspend fun markMessageAsRead(messageId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        val msg = smsDao.getMessageById(messageId)
            ?: return@withContext Result.failure(IllegalArgumentException("Message not found."))
        smsDao.markMessageReadById(messageId)
        systemSmsHelper.markSingleMessageAsRead(msg)
        SmsNotificationHelper.cancelMessageNotification(appContext, msg.id, msg.threadKey)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        Result.success(Unit)
    }

    suspend fun markMessageAsUnread(messageId: Long): Result<Boolean> = withContext(Dispatchers.IO) {
        val msg = smsDao.getMessageById(messageId)
            ?: return@withContext Result.failure(IllegalArgumentException("Message not found."))
        if (!msg.isIncoming) {
            return@withContext Result.success(false)
        }
        val updated = smsDao.markMessageUnreadById(messageId)
        if (updated > 0) {
            systemSmsHelper.markSingleMessageAsUnread(msg)
            TraiSmsWidgetUpdater.requestUpdate(appContext)
        }
        Result.success(updated > 0)
    }

    suspend fun markMessagesAsUnread(messageIds: List<Long>): Int = withContext(Dispatchers.IO) {
        val distinctIds = messageIds.distinct()
        if (distinctIds.isEmpty()) return@withContext 0
        val incomingTargets = distinctIds.chunked(500)
            .flatMap { chunk -> smsDao.getMessagesByIds(chunk) }
            .filter { it.isIncoming && !it.isTrashed }
        if (incomingTargets.isEmpty()) return@withContext 0
        val updated = runInTransaction {
            var total = 0
            for (chunk in incomingTargets.map { it.id }.chunked(500)) {
                total += smsDao.markMessagesUnreadByIds(chunk)
            }
            total
        }
        val sysSmsIds = incomingTargets.mapNotNull { it.systemSmsId }
        val sysMmsIds = incomingTargets.mapNotNull { it.systemMmsId }
        if (sysSmsIds.isNotEmpty()) systemSmsHelper.markSystemMessagesUnread(sysSmsIds)
        if (sysMmsIds.isNotEmpty()) systemSmsHelper.markSystemMmsUnread(sysMmsIds)
        if (updated > 0) TraiSmsWidgetUpdater.requestUpdate(appContext)
        updated
    }

    /**
     * Marks the latest incoming non-trashed message in [threadKey] as unread (`isRead = false`)
     * so the conversation cleanly surfaces with badge `1` without inflating unread counts.
     */
    suspend fun markThreadAsUnread(threadKey: String): Boolean = withContext(Dispatchers.IO) {
        val latestIncoming = smsDao.getLatestIncomingMessageForThread(threadKey)
            ?: return@withContext false
        val updated = smsDao.markMessageUnreadById(latestIncoming.id)
        if (updated > 0) {
            systemSmsHelper.markSingleMessageAsUnread(latestIncoming)
            TraiSmsWidgetUpdater.requestUpdate(appContext)
        }
        updated > 0
    }

    suspend fun markThreadsAsUnread(threadKeys: List<String>): Int = withContext(Dispatchers.IO) {
        var markedThreads = 0
        for (key in threadKeys.distinct()) {
            if (markThreadAsUnread(key)) {
                markedThreads++
            }
        }
        markedThreads
    }

    suspend fun markThreadAsRead(threadKey: String) = withContext(Dispatchers.IO) {
        val threadMsgs = smsDao.getMessagesInThreadSnapshot(threadKey)
        val settings = settingsStore.getSettingsSnapshot()
        if (settings.sendReadReceipts && systemSmsHelper.isDefaultSmsApp()) {
            threadMsgs.filter {
                it.isIncoming &&
                    it.transportType == "MMS" &&
                    it.deliveryStatus == "READ_REPORT_REQUESTED"
            }.forEach { mmsMsg ->
                val pdu = MmsPduCodec.encodeReadRecInd(
                    messageId = mmsMsg.mmsTransactionId ?: "rr_${mmsMsg.id}",
                    toAddress = mmsMsg.rawAddress,
                    epochSeconds = System.currentTimeMillis() / 1000L
                )
                systemSmsHelper.sendMultimediaMessage(pdu, -1L)
                smsDao.updateDeliveryStatus(mmsMsg.id, "NONE")
            }
        }
        val systemIds = smsDao.getSystemIdsForThread(threadKey)
        systemSmsHelper.markSystemMessagesRead(systemIds)
        val mmsIds = smsDao.getSystemMmsIdsForThread(threadKey)
        systemSmsHelper.markSystemMmsRead(mmsIds)
        val notifIdsToCancel = (
            listOf(SmsNotificationHelper.notificationIdForThread(threadKey)) +
                threadMsgs.map { SmsNotificationHelper.notificationIdForMessage(it.id) } +
                SmsNotificationHelper.findActiveNotificationIdsForThread(appContext, threadKey)
            ).distinct()
        notifIdsToCancel.forEach { notifId ->
            SmsNotificationHelper.cancelNotification(appContext, notifId)
        }
        smsDao.markThreadRead(threadKey)
        TraiSmsWidgetUpdater.requestUpdate(appContext)
    }

    suspend fun archiveNotificationMessage(
        messageId: Long,
        fallbackThreadKey: String? = null
    ) = withContext(Dispatchers.IO) {
        val targetThreadKey = fallbackThreadKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: messageId.takeIf { it > 0L }?.let { smsDao.getThreadKeyForMessage(it) }
        if (!targetThreadKey.isNullOrBlank()) {
            setThreadArchived(targetThreadKey, true)
        }
    }

    suspend fun setThreadArchived(threadKey: String, archived: Boolean) = withContext(Dispatchers.IO) {
        smsDao.setThreadArchived(threadKey, archived)
        if (archived) {
            cancelSnoozesForThreadKeys(listOf(threadKey))
        }
        TraiSmsWidgetUpdater.requestUpdate(appContext)
    }

    suspend fun setThreadsArchived(threadKeys: List<String>, archived: Boolean) = withContext(Dispatchers.IO) {
        if (threadKeys.isEmpty()) return@withContext
        for (chunk in threadKeys.chunked(500)) {
            smsDao.setThreadsArchived(chunk, archived)
        }
        if (archived) {
            cancelSnoozesForThreadKeys(threadKeys)
        }
        TraiSmsWidgetUpdater.requestUpdate(appContext)
    }

    /**
     * Moves a conversation's category and optionally saves a permanent `SenderCategoryRuleEntity`
     * so all existing and future SMS from this sender route to [targetCategory].
     */
    suspend fun assignSenderCategory(
        threadKey: String,
        displaySender: String,
        targetCategory: SmsCategory,
        savePermanentRule: Boolean
    ) = withContext(Dispatchers.IO) {
        if (savePermanentRule) {
            senderRuleDao.upsertRule(
                SenderCategoryRuleEntity(
                    normalizedSender = threadKey,
                    displaySender = displaySender,
                    category = targetCategory,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
        }
        smsDao.updateCategoryForThread(
            threadKey = threadKey,
            category = targetCategory,
            source = if (savePermanentRule) "USER_RULE" else "MANUAL_MOVE"
        )
    }

    suspend fun deleteSingleMessage(messageId: Long) = withContext(Dispatchers.IO) {
        cancelMmsSendWatchdog(messageId)
        systemSmsHelper.deleteSendPduFilesForMessage(messageId)
        val msg = smsDao.getMessageById(messageId)
        val threadKey = msg?.threadKey ?: smsDao.getThreadKeyForMessage(messageId)
        val sysId = smsDao.getSystemIdForMessage(messageId)
        if (sysId != null) {
            systemSmsHelper.deleteFromSystemProvider(listOf(sysId))
        }
        val mmsId = smsDao.getSystemMmsIdForMessage(messageId)
        if (mmsId != null) {
            systemSmsHelper.deleteMmsFromSystemProvider(listOf(mmsId))
        }
        smsDao.getAttachmentsForMessage(messageId).forEach { att ->
            att.localFilePath?.let { path -> runCatching { File(path).delete() } }
        }
        smsDao.deleteAttachmentsForMessage(messageId)
        val messageNotifIds = (
            (if (messageId > 0L) listOf(SmsNotificationHelper.notificationIdForMessage(messageId)) else emptyList()) +
                SmsNotificationHelper.findActiveNotificationIdsForMessage(appContext, messageId)
            ).distinct()
        messageNotifIds.forEach { notifId ->
            SmsNotificationHelper.cancelNotification(appContext, notifId)
        }
        if (msg != null && !msg.isHiddenReaction && threadKey != null && smsDao.countVisibleMessagesInThread(threadKey) <= 1) {
            smsDao.deleteHiddenReactionsForThread(threadKey)
            SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey)
        }
        smsDao.deleteMessageById(messageId)
        database?.starredMessageDao()?.unstarMessage(messageId)
        database?.smsReminderDao()?.getByMessageId(messageId)?.let { rem ->
            SmsReminderScheduler.cancelReminder(appContext, rem.id)
        }
        database?.smsReminderDao()?.deleteByMessageId(messageId)
        database?.billPaymentStateDao()?.deleteByMessageId(messageId)
        database?.parcelDeliveryStateDao()?.deleteByMessageId(messageId)
        if (threadKey != null && smsDao.countVisibleMessagesInThread(threadKey) == 0) {
            smsDao.deleteHiddenReactionsForThread(threadKey)
            database?.pinnedThreadDao()?.unpinThread(threadKey)
            SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey)
        }
    }

    suspend fun deleteNotificationMessage(
        messageId: Long,
        fallbackThreadKey: String? = null
    ) = withContext(Dispatchers.IO) {
        if (messageId > 0L) {
            moveSingleMessageToTrash(messageId)
        } else if (!fallbackThreadKey.isNullOrBlank()) {
            val latestId = smsDao.getLatestMessageIdForThread(fallbackThreadKey)
            if (latestId != null) {
                moveSingleMessageToTrash(latestId)
            }
        }
    }

    // --- Reversible Trash / Recycle Bin Operations ---

    suspend fun moveSingleMessageToTrash(
        messageId: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext false
        cancelMmsSendWatchdog(messageId)
        val msg = smsDao.getMessageById(messageId) ?: return@withContext false
        if (msg.isTrashed) return@withContext false

        val moved = runInTransaction {
            smsDao.moveMessageToTrash(messageId, nowMillis)
        }
        if (moved <= 0) return@withContext false

        val messageNotifIds = (
            listOf(SmsNotificationHelper.notificationIdForMessage(messageId)) +
                SmsNotificationHelper.findActiveNotificationIdsForMessage(appContext, messageId)
            ).distinct()
        messageNotifIds.forEach { notifId ->
            SmsNotificationHelper.cancelNotification(appContext, notifId)
        }
        if (smsDao.countVisibleMessagesInThread(msg.threadKey) == 0) {
            SmsNotificationHelper.cancelNotificationsForThread(appContext, msg.threadKey)
        }
        pauseRemindersForMessageIds(listOf(messageId))
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        true
    }

    suspend fun moveThreadToTrash(
        threadKey: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        if (threadKey.isBlank()) return@withContext 0
        val activeIds = smsDao.getActiveMessageIdsForThread(threadKey)
        if (activeIds.isEmpty()) return@withContext 0

        activeIds.forEach { msgId -> cancelMmsSendWatchdog(msgId) }
        val groupId = "CONV_${threadKey}_${nowMillis}_${UUID.randomUUID().toString().take(8)}"
        val moved = runInTransaction {
            smsDao.moveThreadToTrash(threadKey, nowMillis, groupId)
        }
        if (moved > 0) {
            SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey, activeIds)
            cancelSnoozesForThreadKeys(listOf(threadKey))
            pauseRemindersForMessageIds(activeIds)
            TraiSmsWidgetUpdater.requestUpdate(appContext)
        }
        moved
    }

    suspend fun moveThreadsToTrash(
        threadKeys: List<String>,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        val uniqueKeys = threadKeys.filter { it.isNotBlank() }.distinct()
        if (uniqueKeys.isEmpty()) return@withContext 0

        val allActiveIds = ArrayList<Long>()
        val movedTotal = runInTransaction {
            var count = 0
            for (key in uniqueKeys) {
                val activeIds = smsDao.getActiveMessageIdsForThread(key)
                if (activeIds.isEmpty()) continue
                allActiveIds.addAll(activeIds)
                val groupId = "CONV_${key}_${nowMillis}_${UUID.randomUUID().toString().take(8)}"
                count += smsDao.moveThreadToTrash(key, nowMillis, groupId)
            }
            count
        }
        allActiveIds.forEach { msgId ->
            cancelMmsSendWatchdog(msgId)
            if (msgId > 0L) {
                SmsNotificationHelper.cancelNotification(
                    appContext,
                    SmsNotificationHelper.notificationIdForMessage(msgId)
                )
            }
        }
        uniqueKeys.forEach { key ->
            SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
        }
        cancelSnoozesForThreadKeys(uniqueKeys)
        pauseRemindersForMessageIds(allActiveIds)
        if (movedTotal > 0) TraiSmsWidgetUpdater.requestUpdate(appContext)
        movedTotal
    }

    suspend fun moveAllActiveInCategoryToTrash(
        category: SmsCategory,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        val allCategoryIds = smsDao.getActiveMessageIdsByCategory(category)
        if (allCategoryIds.isEmpty()) return@withContext 0

        val starredIds = database?.starredMessageDao()?.getAllStarredMessageIds()?.toHashSet().orEmpty()
        val trashedCandidates = if (starredIds.isEmpty()) {
            allCategoryIds
        } else {
            allCategoryIds.filterNot { it in starredIds }
        }
        if (trashedCandidates.isEmpty()) return@withContext 0
        trashMessageIdsGroupedByThread(trashedCandidates, nowMillis)
    }

    /**
     * Moves [candidateIds] to Trash, one restorable group per conversation (snoozed conversations are skipped), and
     * cancels their notifications, MMS watchdogs and reminders. Returns how many messages moved.
     */
    private suspend fun trashMessageIdsGroupedByThread(candidateIds: List<Long>, nowMillis: Long): Int {
        val trashedCandidates = candidateIds
        val activeSnoozedKeys = runCatching {
            settingsStore.getSettingsSnapshot().snoozedThreads
                .filterValues { it > nowMillis }
                .keys
        }.getOrDefault(emptySet())
        val messagesByThread = trashedCandidates.chunked(500)
            .flatMap { smsDao.getMessagesByIds(it) }
            .filterNot { it.threadKey in activeSnoozedKeys }
            .groupBy { it.threadKey }
        if (messagesByThread.isEmpty()) return 0

        val moved = runInTransaction {
            var total = 0
            for ((threadKey, msgs) in messagesByThread) {
                val ids = msgs.map { it.id }
                if (ids.isEmpty()) continue
                val groupId = "CONV_${threadKey}_${nowMillis}_${UUID.randomUUID().toString().take(8)}"
                for (chunk in ids.chunked(500)) {
                    total += smsDao.moveMessagesToTrashWithGroup(chunk, nowMillis, groupId)
                }
            }
            total
        }
        // Only the messages actually moved (snoozed threads were filtered out above); messages left active must
        // keep their notifications, MMS watchdogs and reminder alarms.
        val movedIds = messagesByThread.values.flatten().map { it.id }
        movedIds.forEach { msgId ->
            cancelMmsSendWatchdog(msgId)
            if (msgId > 0L) {
                SmsNotificationHelper.cancelNotification(
                    appContext,
                    SmsNotificationHelper.notificationIdForMessage(msgId)
                )
            }
        }
        messagesByThread.keys.forEach { key ->
            if (smsDao.countVisibleMessagesInThread(key) == 0) {
                SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
            }
        }
        pauseRemindersForMessageIds(movedIds)
        if (moved > 0) TraiSmsWidgetUpdater.requestUpdate(appContext)
        return moved
    }

    /**
     * OTP-sharing check: if [outgoingText] contains a one-time code that arrived in the last [windowMillis], returns who
     * sent it (for the warning), otherwise null.
     */
    suspend fun findRecentlyReceivedOtpSource(
        outgoingText: String,
        windowMillis: Long = 15L * 60L * 1000L,
        nowMillis: Long = System.currentTimeMillis()
    ): String? = withContext(Dispatchers.IO) {
        val digitsRuns = Regex("(?<!\\d)\\d{4,8}(?!\\d)").findAll(outgoingText).map { it.value }.toSet()
        if (digitsRuns.isEmpty()) return@withContext null
        smsDao.getRecentIncomingOtpMessages(nowMillis - windowMillis)
            .firstOrNull { msg -> msg.extractedOtp?.trim()?.let { it in digitsRuns } == true }
            ?.let { msg -> msg.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(msg.rawAddress) }
    }

    /** Posts a budget notification when this month's spend in a budgeted category first reaches 80% or 100%. */
    suspend fun checkBudgetAlerts(nowMillis: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        val settings = settingsStore.getSettingsSnapshot()
        if (settings.monthlyBudgets.isEmpty()) return@withContext
        val monthStart = java.util.Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val spend = MoneyAndBillAnalyticsEngine.analyze(
            messages = smsDao.getNonTrashedMessagesSince(monthStart),
            paymentStates = emptyMap(),
            nowMillis = nowMillis,
            // Same exclusions as the Money screen, so the alert never disagrees with the budget card.
            excludedMessageIds = settings.excludedMoneyMessageIds.toSet()
        ).thisMonthBudgetSpend
        val monthKey = BudgetEngine.monthKey(nowMillis)
        for ((name, limit) in settings.monthlyBudgets) {
            val category = BudgetCategory.entries.firstOrNull { it.name == name } ?: continue
            val spent = spend[category] ?: 0.0
            val reached = BudgetEngine.thresholdReached(spent, limit)
            val key = "$monthKey|$name"
            if (reached > (settings.budgetAlertsSent[key] ?: 0)) {
                BudgetAlertNotifier.post(appContext, category, spent, limit, reached)
                settingsStore.updateSettings { s ->
                    s.copy(budgetAlertsSent = s.budgetAlertsSent.filterKeys { it.startsWith(monthKey) } + (key to reached))
                }
            }
        }
    }

    /** Noisy-sender cleanup: the promotional senders who messaged most in the last 30 days (not already blocked). */
    suspend fun findNoisySenders(nowMillis: Long = System.currentTimeMillis(), limit: Int = 10): List<SenderMessageCount> =
        withContext(Dispatchers.IO) {
            val blocked = runCatching {
                database?.blockedSenderDao()?.getAllBlockedSenders()?.map { it.threadKey }?.toHashSet()
            }.getOrNull().orEmpty()
            smsDao.getTopSendersInCategory(SmsCategory.PROMOTIONAL, nowMillis - 30L * 24L * 60L * 60L * 1000L, limit + blocked.size)
                .filter { it.threadKey !in blocked && it.messageCount >= 2 }
                .take(limit)
        }

    /** Storage cleanup: what can be cleared and roughly how much space it holds. Nothing is deleted here. */
    suspend fun buildStorageCleanupSummary(nowMillis: Long = System.currentTimeMillis()): StorageCleanupSummary =
        withContext(Dispatchers.IO) {
            val day = 24L * 60L * 60L * 1000L
            val oldPromoIds = smsDao.getExpiredActiveUnstarredIdsByCategory(
                SmsCategory.PROMOTIONAL,
                nowMillis - STORAGE_PROMO_AGE_DAYS * day
            )
            val oldOtpIds = smsDao.getExpiredActiveUnstarredIdsByCategory(
                SmsCategory.OTP,
                nowMillis - STORAGE_OTP_AGE_DAYS * day
            )
            val heavy = smsDao.getAttachmentBytesByThread(limit = 5)
                .filter { it.totalBytes > 0L }
                .map { row ->
                    val latest = smsDao.getLatestMessageForThread(row.threadKey)
                    StorageHeavyConversation(
                        threadKey = row.threadKey,
                        title = latest?.let { it.contactName ?: PhoneAndSenderNormalizer.formatSenderTitle(it.rawAddress) }
                            ?: row.threadKey,
                        attachmentBytes = row.totalBytes,
                        attachmentCount = row.attachmentCount
                    )
                }
            StorageCleanupSummary(
                oldPromotionalCount = oldPromoIds.size,
                oldOtpCount = oldOtpIds.size,
                heavyConversations = heavy
            )
        }

    /** Moves promotions older than 30 days (unstarred, not archived or locked) to Trash. */
    suspend fun trashOldPromotions(nowMillis: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val ids = smsDao.getExpiredActiveUnstarredIdsByCategory(
            SmsCategory.PROMOTIONAL,
            nowMillis - STORAGE_PROMO_AGE_DAYS * 24L * 60L * 60L * 1000L
        )
        if (ids.isEmpty()) 0 else trashMessageIdsGroupedByThread(ids, nowMillis)
    }

    /** Moves OTPs older than 7 days (unstarred, not archived or locked) to Trash. */
    suspend fun trashOldOtps(nowMillis: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val ids = smsDao.getExpiredActiveUnstarredIdsByCategory(
            SmsCategory.OTP,
            nowMillis - STORAGE_OTP_AGE_DAYS * 24L * 60L * 60L * 1000L
        )
        if (ids.isEmpty()) 0 else trashMessageIdsGroupedByThread(ids, nowMillis)
    }

    suspend fun restoreTrashedMessage(messageId: Long): Boolean = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext false
        val msg = smsDao.getMessageById(messageId) ?: return@withContext false
        if (!msg.isTrashed) return@withContext false

        val activeRule = senderRuleDao.getRuleForSender(msg.threadKey)
        val restored = runInTransaction {
            val rows = smsDao.restoreTrashedMessageById(messageId)
            if (rows > 0 && activeRule != null && activeRule.category != msg.category) {
                smsDao.updateCategoryForMessage(messageId, activeRule.category, "USER_RULE")
            }
            rows
        }
        if (restored > 0) {
            resumeRemindersForMessageIds(listOf(messageId))
            TraiSmsWidgetUpdater.requestUpdate(appContext)
        }
        restored > 0
    }

    suspend fun restoreTrashedConversation(trashGroupId: String): Int = withContext(Dispatchers.IO) {
        if (trashGroupId.isBlank()) return@withContext 0
        val trashedRows = smsDao.getTrashedMessagesByGroupId(trashGroupId)
        if (trashedRows.isEmpty()) return@withContext 0

        val threadKey = trashedRows.first().threadKey
        val activeRule = senderRuleDao.getRuleForSender(threadKey)
        val restored = runInTransaction {
            val count = smsDao.restoreTrashedConversationByGroupId(trashGroupId)
            if (count > 0 && activeRule != null) {
                val idsToRecategorize = trashedRows
                    .filter { it.category != activeRule.category }
                    .map { it.id }
                for (chunk in idsToRecategorize.chunked(500)) {
                    smsDao.updateCategoryForMessages(chunk, activeRule.category, "USER_RULE")
                }
            }
            count
        }
        if (restored > 0) {
            resumeRemindersForMessageIds(trashedRows.map { it.id })
            TraiSmsWidgetUpdater.requestUpdate(appContext)
        }
        restored
    }

    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        val trashedIds = smsDao.getAllTrashedMessageIds()
        if (trashedIds.isEmpty()) return@withContext 0
        val affectedThreads = smsDao.getAllTrashedThreadKeys()
        permanentlyDeleteTrashedMessageIds(trashedIds, affectedThreads)
    }

    suspend fun purgeExpiredTrashedMessages(
        daysOld: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Int = withContext(Dispatchers.IO) {
        if (daysOld <= 0) return@withContext 0
        val cutoffMillis = nowMillis - (daysOld.toLong() * 24L * 60L * 60L * 1000L)
        val expiredIds = smsDao.getExpiredTrashedMessageIds(cutoffMillis)
        if (expiredIds.isEmpty()) return@withContext 0
        val affectedThreads = expiredIds.chunked(500)
            .flatMap { chunk -> smsDao.getMessagesByIds(chunk) }
            .map { it.threadKey }
            .distinct()
        permanentlyDeleteTrashedMessageIds(expiredIds, affectedThreads)
    }

    private suspend fun permanentlyDeleteTrashedMessageIds(
        targetIds: List<Long>,
        affectedThreads: List<String>
    ): Int {
        if (targetIds.isEmpty()) return 0
        val distinctIds = targetIds.distinct()
        val sysSmsIds = ArrayList<Long>()
        val sysMmsIds = ArrayList<Long>()
        val attachmentPaths = ArrayList<String>()

        for (chunk in distinctIds.chunked(500)) {
            chunk.forEach { msgId ->
                cancelMmsSendWatchdog(msgId)
                systemSmsHelper.deleteSendPduFilesForMessage(msgId)
            }
            sysSmsIds.addAll(smsDao.getSystemSmsIdsForMessageIds(chunk))
            sysMmsIds.addAll(smsDao.getSystemMmsIdsForMessageIds(chunk))
            attachmentPaths.addAll(smsDao.getAttachmentPathsForMessageIds(chunk))
        }

        pauseRemindersForMessageIds(distinctIds)
        val deletedCount = runInTransaction {
            var totalDeleted = 0
            for (chunk in distinctIds.chunked(500)) {
                database?.starredMessageDao()?.unstarMessagesByIds(chunk)
                database?.smsReminderDao()?.deleteByMessageIds(chunk)
                database?.billPaymentStateDao()?.deleteByMessageIds(chunk)
                database?.parcelDeliveryStateDao()?.deleteByMessageIds(chunk)
                smsDao.deleteAttachmentsForMessageIds(chunk)
                totalDeleted += smsDao.deleteMessagesByIds(chunk)
            }
            for (threadKey in affectedThreads.distinct()) {
                if (smsDao.countAllVisibleMessagesInThreadIncludingTrash(threadKey) == 0) {
                    smsDao.deleteHiddenReactionsForThread(threadKey)
                    database?.pinnedThreadDao()?.unpinThread(threadKey)
                    database?.mutedThreadDao()?.unmuteThread(threadKey)
                    // Purging old trash must not silently cancel a message the user scheduled later to this contact.
                    database?.scheduledSmsDao()?.deleteNonPendingForThread(threadKey)
                    database?.smsReminderDao()?.deleteForThread(threadKey)
                    database?.billPaymentStateDao()?.deleteForThread(threadKey)
                    database?.parcelDeliveryStateDao()?.deleteForThread(threadKey)
                }
            }
            totalDeleted
        }

        if (sysSmsIds.isNotEmpty()) {
            systemSmsHelper.deleteFromSystemProvider(sysSmsIds.distinct())
        }
        if (sysMmsIds.isNotEmpty()) {
            systemSmsHelper.deleteMmsFromSystemProvider(sysMmsIds.distinct())
        }
        if (attachmentPaths.isNotEmpty()) {
            deleteAttachmentFiles(attachmentPaths.distinct())
        }
        distinctIds.filter { it > 0L }
            .map(SmsNotificationHelper::notificationIdForMessage)
            .distinct()
            .forEach { notifId ->
                SmsNotificationHelper.cancelNotification(appContext, notifId)
            }
        affectedThreads.distinct().forEach { key ->
            if (smsDao.countVisibleMessagesInThread(key) == 0) {
                SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
            }
        }
        return deletedCount
    }

    private suspend fun <T> runInTransaction(block: suspend () -> T): T {
        val db = database
        return if (db != null) db.withTransaction { block() } else block()
    }

    private fun deleteAttachmentFiles(paths: List<String>) {
        paths.forEach { path -> runCatching { File(path).delete() } }
    }

    suspend fun deleteThreadPermanently(threadKey: String) = withContext(Dispatchers.IO) {
        val messageIds = smsDao.getMessageIdsForThread(threadKey)
        messageIds.forEach { msgId ->
            cancelMmsSendWatchdog(msgId)
            systemSmsHelper.deleteSendPduFilesForMessage(msgId)
        }
        val sysIds = smsDao.getSystemIdsForThread(threadKey)
        systemSmsHelper.deleteFromSystemProvider(sysIds)
        val mmsIds = smsDao.getSystemMmsIdsForThread(threadKey)
        systemSmsHelper.deleteMmsFromSystemProvider(mmsIds)
        deleteAttachmentFiles(smsDao.getAttachmentPathsForThread(threadKey))
        smsDao.deleteAttachmentsForThread(threadKey)
        SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey, messageIds)
        if (messageIds.isNotEmpty()) {
            for (chunk in messageIds.chunked(500)) {
                database?.starredMessageDao()?.unstarMessagesByIds(chunk)
            }
        }
        database?.pinnedThreadDao()?.unpinThread(threadKey)
        database?.mutedThreadDao()?.unmuteThread(threadKey)
        database?.scheduledSmsDao()?.deleteForThread(threadKey)
        pauseRemindersForMessageIds(messageIds)
        database?.smsReminderDao()?.deleteForThread(threadKey)
        database?.billPaymentStateDao()?.deleteForThread(threadKey)
        database?.parcelDeliveryStateDao()?.deleteForThread(threadKey)
        smsDao.deleteThread(threadKey)
    }

    suspend fun deleteThreadsPermanently(threadKeys: List<String>) = withContext(Dispatchers.IO) {
        if (threadKeys.isEmpty()) return@withContext
        val allMessageIds = threadKeys.chunked(500).flatMap { smsDao.getMessageIdsForThreads(it) }
        allMessageIds.forEach { msgId ->
            cancelMmsSendWatchdog(msgId)
            systemSmsHelper.deleteSendPduFilesForMessage(msgId)
        }
        allMessageIds.filter { it > 0L }
            .map(SmsNotificationHelper::notificationIdForMessage)
            .distinct()
            .forEach { notifId ->
                SmsNotificationHelper.cancelNotification(appContext, notifId)
            }
        if (allMessageIds.isNotEmpty()) {
            for (chunk in allMessageIds.chunked(500)) {
                database?.starredMessageDao()?.unstarMessagesByIds(chunk)
            }
        }
        threadKeys.forEach { key ->
            database?.pinnedThreadDao()?.unpinThread(key)
            database?.mutedThreadDao()?.unmuteThread(key)
            SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
        }
        pauseRemindersForMessageIds(allMessageIds)
        for (chunk in threadKeys.chunked(500)) {
            database?.scheduledSmsDao()?.deleteForThreads(chunk)
            database?.smsReminderDao()?.deleteForThreads(chunk)
            database?.billPaymentStateDao()?.deleteForThreads(chunk)
            database?.parcelDeliveryStateDao()?.deleteForThreads(chunk)
            val sysIds = smsDao.getSystemIdsForThreads(chunk)
            systemSmsHelper.deleteFromSystemProvider(sysIds)
            val mmsIds = smsDao.getSystemMmsIdsForThreads(chunk)
            systemSmsHelper.deleteMmsFromSystemProvider(mmsIds)
            deleteAttachmentFiles(smsDao.getAttachmentPathsForThreads(chunk))
            smsDao.deleteAttachmentsForThreads(chunk)
            smsDao.deleteThreads(chunk)
        }
    }

    suspend fun countActiveMessagesInCategory(category: SmsCategory): Int = withContext(Dispatchers.IO) {
        smsDao.countActiveMessagesInCategory(category)
    }

    private suspend fun deleteMessageIdsChunked(targetIds: List<Long>): Int {
        if (targetIds.isEmpty()) return 0
        var totalDeleted = 0
        for (chunk in targetIds.chunked(500)) {
            chunk.forEach { msgId ->
                cancelMmsSendWatchdog(msgId)
                systemSmsHelper.deleteSendPduFilesForMessage(msgId)
            }
            val sysIds = smsDao.getSystemSmsIdsForMessageIds(chunk)
            if (sysIds.isNotEmpty()) {
                systemSmsHelper.deleteFromSystemProvider(sysIds)
            }
            val mmsIds = smsDao.getSystemMmsIdsForMessageIds(chunk)
            if (mmsIds.isNotEmpty()) {
                systemSmsHelper.deleteMmsFromSystemProvider(mmsIds)
            }
            deleteAttachmentFiles(smsDao.getAttachmentPathsForMessageIds(chunk))
            smsDao.deleteAttachmentsForMessageIds(chunk)
            cancelAndDeleteRemindersForMessageIds(chunk)
            database?.billPaymentStateDao()?.deleteByMessageIds(chunk)
            database?.parcelDeliveryStateDao()?.deleteByMessageIds(chunk)
            totalDeleted += smsDao.deleteMessagesByIds(chunk)
        }
        return totalDeleted
    }

    private suspend fun getHiddenThreadKeysSnapshot(): Set<String> {
        val db = database ?: return emptySet()
        val locked = runCatching { db.lockedThreadDao().getAllLockedThreads().map { it.threadKey } }.getOrDefault(emptyList())
        val blocked = runCatching { db.blockedSenderDao().getAllBlockedSenders().map { it.threadKey } }.getOrDefault(emptyList())
        return if (locked.isEmpty() && blocked.isEmpty()) emptySet() else (locked + blocked).toHashSet()
    }

    suspend fun deleteAllActiveInCategory(category: SmsCategory): Int = withContext(Dispatchers.IO) {
        val allCategoryIds = smsDao.getActiveMessageIdsByCategory(category)
        if (allCategoryIds.isEmpty()) return@withContext 0

        val starredIds = database?.starredMessageDao()?.getAllStarredMessageIds()?.toHashSet().orEmpty()
        val deletableIds = if (starredIds.isEmpty()) {
            allCategoryIds
        } else {
            allCategoryIds.filterNot { it in starredIds }
        }
        if (deletableIds.isEmpty()) return@withContext 0

        val hiddenKeys = getHiddenThreadKeysSnapshot()
        val threadKeys = smsDao.getThreadKeysInActiveCategory(category).filterNot { it in hiddenKeys }
        deletableIds.filter { it > 0L }
            .map(SmsNotificationHelper::notificationIdForMessage)
            .distinct()
            .forEach { notifId ->
                SmsNotificationHelper.cancelNotification(appContext, notifId)
            }
        threadKeys.forEach { key ->
            SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
        }
        deleteMessageIdsChunked(deletableIds)
    }

    /**
     * Strictly marks ONLY unarchived unread messages in [category] as read (`isRead = true`)
     * in both SQLCipher Room and Android's `Telephony.Sms` / `Telephony.Mms` ContentProvider,
     * leaving all other categories, archived conversations, locked vault, and blocked senders untouched.
     */
    suspend fun markAllActiveInCategoryAsRead(category: SmsCategory): Int = withContext(Dispatchers.IO) {
        val hiddenKeys = getHiddenThreadKeysSnapshot()
        val messageIds = smsDao.getUnreadMessageIdsInActiveCategory(category)
        if (messageIds.isEmpty()) return@withContext 0

        val updated = if (hiddenKeys.isEmpty()) {
            val sysIds = smsDao.getUnreadSystemIdsInActiveCategory(category)
            val mmsIds = smsDao.getUnreadSystemMmsIdsInActiveCategory(category)
            val threadKeys = smsDao.getUnreadThreadKeysInActiveCategory(category)
            if (sysIds.isNotEmpty()) {
                systemSmsHelper.markSystemMessagesRead(sysIds)
            }
            if (mmsIds.isNotEmpty()) {
                systemSmsHelper.markSystemMmsRead(mmsIds)
            }
            messageIds.filter { it > 0L }
                .map(SmsNotificationHelper::notificationIdForMessage)
                .distinct()
                .forEach { notifId ->
                    SmsNotificationHelper.cancelNotification(appContext, notifId)
                }
            threadKeys.forEach { key ->
                val hasUnreadInOtherCategories = smsDao.getMessagesInThreadSnapshot(key)
                    .any { it.isIncoming && !it.isRead && it.category != category }
                if (!hasUnreadInOtherCategories) {
                    SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
                }
            }
            smsDao.markAllReadInActiveCategory(category)
        } else {
            val visibleTargets = messageIds.chunked(500)
                .flatMap { smsDao.getMessagesByIds(it) }
                .filter { it.threadKey !in hiddenKeys }
            if (visibleTargets.isEmpty()) return@withContext 0
            val sysIds = visibleTargets.mapNotNull { it.systemSmsId }
            val mmsIds = visibleTargets.mapNotNull { it.systemMmsId }
            val threadKeys = visibleTargets.map { it.threadKey }.distinct()
            if (sysIds.isNotEmpty()) {
                systemSmsHelper.markSystemMessagesRead(sysIds)
            }
            if (mmsIds.isNotEmpty()) {
                systemSmsHelper.markSystemMmsRead(mmsIds)
            }
            visibleTargets.map { it.id }
                .filter { it > 0L }
                .map(SmsNotificationHelper::notificationIdForMessage)
                .distinct()
                .forEach { notifId ->
                    SmsNotificationHelper.cancelNotification(appContext, notifId)
                }
            threadKeys.forEach { key ->
                val hasUnreadInOtherCategories = smsDao.getMessagesInThreadSnapshot(key)
                    .any { it.isIncoming && !it.isRead && it.category != category }
                if (!hasUnreadInOtherCategories) {
                    SmsNotificationHelper.cancelNotificationsForThread(appContext, key)
                }
            }
            runInTransaction {
                var total = 0
                for (chunk in visibleTargets.map { it.id }.chunked(500)) {
                    total += smsDao.markMessagesReadByIds(chunk)
                }
                total
            }
        }
        if (updated > 0) TraiSmsWidgetUpdater.requestUpdate(appContext)
        updated
    }

    /**
     * Strictly marks ONLY the latest incoming message of each active (unarchived, non-trashed)
     * conversation in [category] as unread (`isRead = false`) in both Room and Android's
     * Telephony ContentProvider, leaving all other 7 categories and Archive untouched.
     */
    suspend fun markAllActiveInCategoryAsUnread(category: SmsCategory): Int = withContext(Dispatchers.IO) {
        val targets = smsDao.getLatestIncomingMessagesInActiveCategory(category)
        if (targets.isEmpty()) return@withContext 0
        val updated = runInTransaction {
            var total = 0
            for (chunk in targets.map { it.id }.chunked(500)) {
                total += smsDao.markMessagesUnreadByIds(chunk)
            }
            total
        }
        val sysSmsIds = targets.mapNotNull { it.systemSmsId }
        val sysMmsIds = targets.mapNotNull { it.systemMmsId }
        if (sysSmsIds.isNotEmpty()) systemSmsHelper.markSystemMessagesUnread(sysSmsIds)
        if (sysMmsIds.isNotEmpty()) systemSmsHelper.markSystemMmsUnread(sysMmsIds)
        if (updated > 0) TraiSmsWidgetUpdater.requestUpdate(appContext)
        updated
    }

    /**
     * Strictly deletes ONLY unarchived, unstarred `PROMOTIONAL` messages older than [daysOld] days
     * from both SQLCipher Room and `Telephony.Sms` ContentProvider.
     */
    suspend fun purgeExpiredPromotionalMessages(daysOld: Int): Int =
        purgeExpiredMessagesForCategory(SmsCategory.PROMOTIONAL, daysOld)

    /**
     * Strictly deletes ONLY unarchived, unstarred `OTP` messages older than [daysOld] days
     * from both SQLCipher Room and `Telephony.Sms` ContentProvider.
     */
    suspend fun purgeExpiredOtpMessages(daysOld: Int): Int =
        purgeExpiredMessagesForCategory(SmsCategory.OTP, daysOld)

    /**
     * Strictly deletes ONLY unarchived, unstarred messages in [category] older than [daysOld] days
     * from both SQLCipher Room and Android's `Telephony.Sms` / `Telephony.Mms` ContentProviders.
     */
    suspend fun purgeExpiredMessagesForCategory(category: SmsCategory, daysOld: Int): Int = withContext(Dispatchers.IO) {
        if (daysOld <= 0) return@withContext 0
        val cutoffMillis = System.currentTimeMillis() - (daysOld.toLong() * 24L * 60L * 60L * 1000L)
        val deletableIds = smsDao.getExpiredActiveUnstarredIdsByCategory(category, cutoffMillis)
        if (deletableIds.isEmpty()) return@withContext 0
        val affectedThreads = deletableIds.chunked(500)
            .flatMap { chunk -> smsDao.getMessagesByIds(chunk) }
            .map { it.threadKey }
            .distinct()
        deletableIds.filter { it > 0L }
            .map(SmsNotificationHelper::notificationIdForMessage)
            .distinct()
            .forEach { SmsNotificationHelper.cancelNotification(appContext, it) }
        val deleted = deleteMessageIdsChunked(deletableIds)
        affectedThreads.forEach { threadKey ->
            if (smsDao.countVisibleMessagesInThread(threadKey) == 0) {
                smsDao.deleteHiddenReactionsForThread(threadKey)
                database?.pinnedThreadDao()?.unpinThread(threadKey)
                SmsNotificationHelper.cancelNotificationsForThread(appContext, threadKey)
            }
        }
        deleted
    }

    suspend fun purgeAllConfiguredExpiredMessages(settings: AppSettings): Int = withContext(Dispatchers.IO) {
        var total = 0
        for (category in SmsCategory.entries) {
            val days = settings.autoDeleteDaysFor(category)
            if (days > 0) {
                total += purgeExpiredMessagesForCategory(category, days)
            }
        }
        total
    }

    suspend fun deleteAllMessagesInApp() = withContext(Dispatchers.IO) {
        pendingMmsWatchdogs.keys.toList().forEach(::cancelMmsSendWatchdog)
        val allSysIds = smsDao.getAllSystemIds()
        systemSmsHelper.deleteFromSystemProvider(allSysIds)
        val allMmsIds = smsDao.getAllSystemMmsIds()
        systemSmsHelper.deleteMmsFromSystemProvider(allMmsIds)
        systemSmsHelper.wipeAllFromSystemProvider()
        runCatching { systemSmsHelper.getMmsMediaDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsPduCacheDir().deleteRecursively() }
        runCatching { systemSmsHelper.getMmsShareDir().deleteRecursively() }
        smsDao.deleteAllAttachments()
        appContext.getSystemService(NotificationManager::class.java)?.cancelAll()
        database?.starredMessageDao()?.deleteAllStarredMessages()
        database?.pinnedThreadDao()?.deleteAllPinnedThreads()
        database?.scheduledSmsDao()?.deleteAllScheduledMessages()
        database?.senderNicknameDao()?.deleteAllNicknames()
        database?.mutedThreadDao()?.deleteAllMutedThreads()
        database?.smsReminderDao()?.getAllPendingIncludingTrashed()?.forEach { rem ->
            SmsReminderScheduler.cancelReminder(appContext, rem.id)
        }
        database?.smsReminderDao()?.deleteAllReminders()
        database?.billPaymentStateDao()?.deleteAllStates()
        database?.parcelDeliveryStateDao()?.deleteAllStates()
        val existingSnoozed = runCatching {
            settingsStore.getSettingsSnapshot().snoozedThreads.keys
        }.getOrDefault(emptySet())
        existingSnoozed.forEach { key ->
            ThreadSnoozeScheduler.cancelSnoozeWakeUp(appContext, key)
        }
        runCatching {
            settingsStore.updateSettings { current ->
                current.copy(
                    snoozedThreads = emptyMap(),
                    pinnedMessagesByThread = emptyMap(),
                    refundStatusOverrides = emptyMap(),
                    needsReplyDismissedMessageIds = emptyList(),
                    excludedMoneyMessageIds = emptyList()
                )
            }
        }
        smsDao.deleteAllMessages()
        TraiSmsWidgetUpdater.requestUpdate(appContext)
        QuickSettingsTileUpdater.requestAllTilesUpdate(appContext)
    }

    /**
     * Re-evaluates all stored messages through the Multi-Layer Categorization Engine
     * (useful when user switches region override or updates contacts).
     */
    suspend fun rerunCategorizationOnAllMessages(): Int = withContext(Dispatchers.IO) {
        rerunCategorizationMutex.withLock {
            contactCache.warmCache(forceRefresh = true)
            val settings = settingsStore.getSettingsSnapshot()
            val (region, _) = regionDetector.detectActiveRegion(settings.regionOverride)
            val rulesMap = senderRuleDao.getAllRules().associateBy { it.normalizedSender }
            val allMessages = smsDao.getAllMessagesSnapshot()
            if (allMessages.isEmpty()) return@withLock 0

            val resolvedCategoryByThread = HashMap<String, SmsCategory>()
            val incomingFirst = allMessages.map { msg ->
                if (msg.isHiddenReaction || !msg.isIncoming) {
                    msg
                } else {
                    val contactName = contactCache.resolveContactName(msg.rawAddress) ?: msg.contactName
                    val isGroup = msg.threadKey.startsWith("GRP_") || decodeRecipientsList(msg.groupRecipientsJson).size > 1
                    val ruleCategory = rulesMap[msg.threadKey]?.category
                    if (ruleCategory == null && msg.classificationSource == "MANUAL_MOVE") {
                        resolvedCategoryByThread[msg.threadKey] = msg.category
                        msg.copy(contactName = contactName)
                    } else {
                        val attachmentText = if (msg.transportType != "SMS" || msg.systemMmsId != null) {
                            smsDao.getAttachmentsForMessage(msg.id)
                                .mapNotNull { att ->
                                    if (att.contentType == RcsInteropCodec.MIME_RBM_CARD) {
                                        RcsInteropCodec.decodeRbmPayload(att.textContent)?.summaryText
                                            ?: att.textContent
                                    } else {
                                        att.textContent
                                    }
                                }
                                .filter { it.isNotBlank() }
                                .joinToString("\n")
                                .takeIf { it.isNotBlank() }
                        } else null
                        val classificationText = buildCategorizationText(msg.mmsSubject, msg.body, attachmentText)
                        val outcome = pipeline.categorize(
                            rawAddress = msg.rawAddress,
                            body = classificationText,
                            isSavedContact = contactName != null || isGroup,
                            customRuleCategory = ruleCategory,
                            activeRegion = region
                        )
                        resolvedCategoryByThread[msg.threadKey] = outcome.category
                        msg.copy(
                            contactName = contactName,
                            category = outcome.category,
                            extractedOtp = outcome.extractedOtp,
                            confidenceScore = outcome.confidenceScore,
                            classificationSource = outcome.source
                        )
                    }
                }
            }

            val updated = incomingFirst.map { msg ->
                if (msg.isHiddenReaction || msg.isIncoming) {
                    msg
                } else {
                    val contactName = contactCache.resolveContactName(msg.rawAddress) ?: msg.contactName
                    val isGroup = msg.threadKey.startsWith("GRP_") || decodeRecipientsList(msg.groupRecipientsJson).size > 1
                    val ruleCategory = rulesMap[msg.threadKey]?.category
                    val resolvedOutgoingCategory = when {
                        ruleCategory != null -> ruleCategory
                        msg.classificationSource == "MANUAL_MOVE" -> msg.category
                        contactName != null || isGroup -> SmsCategory.PERSONAL
                        else -> resolvedCategoryByThread[msg.threadKey] ?: msg.category
                    }
                    msg.copy(
                        contactName = contactName,
                        category = resolvedOutgoingCategory,
                        extractedOtp = null,
                        confidenceScore = 1.0f,
                        classificationSource = if (msg.classificationSource == "MANUAL_MOVE") "MANUAL_MOVE" else "SENT"
                    )
                }
            }

            // Write back only the classification columns of rows whose classification changed. A full-row
            // @Update of this (possibly minutes-old) snapshot would revert concurrent changes: trash/restore,
            // archive, read state, delivery status, folded reactions and systemSmsId links.
            val changed = allMessages.zip(updated).mapNotNull { (before, after) ->
                after.takeIf { hasClassificationChanged(before, it) }
            }
            for (chunk in changed.chunked(500)) {
                runInTransaction { chunk.forEach { writeClassificationFields(it) } }
            }
            updated.size
        }
    }

    /**
     * The MMS reader copies every part into mms_media before the importer decides whether to keep the message.
     * When it is skipped (already imported, linked to an existing row, or a duplicate), delete those fresh copies;
     * they were never referenced and piled up again on every sync.
     */
    private fun discardSyncCopiedMmsParts(rawMms: RawSystemMms) {
        rawMms.parts.forEach { part ->
            part.localFilePath?.let { path -> runCatching { File(path).delete() } }
        }
    }

    private suspend fun syncSystemSmsType(messageId: Long, type: Int) {
        smsDao.getSystemIdForMessage(messageId)?.let { systemSmsHelper.updateSystemSmsType(it, type) }
    }

    private fun hasClassificationChanged(before: SmsMessageEntity, after: SmsMessageEntity): Boolean =
        before.contactName != after.contactName ||
            before.category != after.category ||
            before.extractedOtp != after.extractedOtp ||
            before.confidenceScore != after.confidenceScore ||
            before.classificationSource != after.classificationSource

    private suspend fun writeClassificationFields(msg: SmsMessageEntity) {
        smsDao.updateClassificationFields(
            id = msg.id,
            contactName = msg.contactName,
            category = msg.category,
            extractedOtp = msg.extractedOtp,
            confidenceScore = msg.confidenceScore,
            classificationSource = msg.classificationSource
        )
    }

    /**
     * Resolves missing `contactName` fields after `READ_CONTACTS` permission is granted,
     * upgrading `UNKNOWN` (`UNSAVED_NUMBER`) threads without custom rules to `PERSONAL`
     * while preserving `MANUAL_MOVE`, `USER_RULE`, and `SENT`.
     */
    suspend fun refreshMissingContactNames(): Int = withContext(Dispatchers.IO) {
        rerunCategorizationMutex.withLock {
            contactCache.warmCache(forceRefresh = true)
            if (!contactCache.hasContactsPermission()) return@withLock 0

            val rulesMap = senderRuleDao.getAllRules().associateBy { it.normalizedSender }
            val missing = smsDao.getMessagesMissingContactName()
            if (missing.isEmpty()) return@withLock 0

            val toUpdate = ArrayList<SmsMessageEntity>()
            for (msg in missing) {
                val resolved = contactCache.resolveContactName(msg.rawAddress) ?: continue
                val shouldUpgradeUnknown = msg.category == SmsCategory.UNKNOWN &&
                    msg.classificationSource == "UNSAVED_NUMBER" &&
                    rulesMap[msg.threadKey] == null
                val updatedMsg = if (shouldUpgradeUnknown) {
                    msg.copy(
                        contactName = resolved,
                        category = SmsCategory.PERSONAL,
                        confidenceScore = 1.0f,
                        classificationSource = "SAVED_CONTACT"
                    )
                } else {
                    msg.copy(contactName = resolved)
                }
                toUpdate.add(updatedMsg)
            }
            if (toUpdate.isNotEmpty()) {
                // Targeted column update: this runs on every sync, so a full-row write of the snapshot would
                // undo concurrent read/trash/archive/delivery changes.
                for (chunk in toUpdate.chunked(500)) {
                    runInTransaction { chunk.forEach { writeClassificationFields(it) } }
                }
            }
            toUpdate.size
        }
    }

    /**
     * Exports all SMS/MMS messages, archive states, reactions, replies, and custom sender rules
     * as GZIP + AES-256-GCM encrypted `.trai` archive to the user's Google Drive SAF URI.
     */
    suspend fun exportEncryptedBackupToUri(
        targetUri: Uri,
        passphrase: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val allEntities = smsDao.getAllMessagesSnapshot()
            val entityById = allEntities.associateBy { it.id }
            val messages = allEntities.map { msg ->
                val replyFp = msg.replyToMessageId?.let { entityById[it] }?.let { target ->
                    val targetHash = target.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(target.body) }
                    "${target.threadKey}|${target.timestampMillis}|$targetHash"
                }
                BackupMessageRecord(
                    threadKey = msg.threadKey,
                    rawAddress = msg.rawAddress,
                    contactName = msg.contactName,
                    body = msg.body,
                    bodySha256 = msg.bodySha256,
                    timestampMillis = msg.timestampMillis,
                    isIncoming = msg.isIncoming,
                    isRead = msg.isRead,
                    isArchived = msg.isArchived,
                    category = msg.category,
                    extractedOtp = msg.extractedOtp,
                    confidenceScore = msg.confidenceScore,
                    classificationSource = msg.classificationSource,
                    transportType = msg.transportType,
                    mmsSubject = msg.mmsSubject,
                    replyToSender = msg.replyToSender,
                    replyToSnippet = msg.replyToSnippet,
                    reactionsJson = msg.reactionsJson,
                    groupRecipientsJson = msg.groupRecipientsJson,
                    isHiddenReaction = msg.isHiddenReaction,
                    replyToFingerprint = replyFp,
                    isTrashed = msg.isTrashed,
                    trashedAtMillis = msg.trashedAtMillis,
                    trashGroupId = msg.trashGroupId
                )
            }
            val rules = senderRuleDao.getAllRules().map { r ->
                BackupSenderRuleRecord(
                    normalizedSender = r.normalizedSender,
                    displaySender = r.displaySender,
                    category = r.category,
                    updatedAtMillis = r.updatedAtMillis
                )
            }
            val pinnedKeys = database?.pinnedThreadDao()?.getAllPinnedThreadKeys().orEmpty()
            val starredFingerprints = database?.starredMessageDao()?.getAllStarredRecords().orEmpty()
                .mapNotNull { starred ->
                    val msg = entityById[starred.messageId] ?: return@mapNotNull null
                    StarredBackupFingerprint(
                        threadKey = msg.threadKey,
                        timestampMillis = msg.timestampMillis,
                        bodyHash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) },
                        starredAtMillis = starred.starredAtMillis
                    )
                }
            // Scheduled sending was removed in v1.0.79: backups no longer carry scheduled messages.
            val scheduledRecords = emptyList<ScheduledBackupRecord>()

            val nicknameRecords = database?.senderNicknameDao()?.getAllNicknames().orEmpty()
                .map { n ->
                    SenderNicknameBackupRecord(
                        senderKey = n.senderKey,
                        nickname = n.nickname,
                        updatedAtMillis = n.updatedAtMillis
                    )
                }
            val mutedRecords = database?.mutedThreadDao()?.getAllMutedThreads().orEmpty()
                .map { m ->
                    MutedThreadBackupRecord(
                        threadKey = m.threadKey,
                        autoMarkRead = m.autoMarkRead,
                        mutedAtMillis = m.mutedAtMillis
                    )
                }
            val reminderRecords = database?.smsReminderDao()?.getAllPendingIncludingTrashed().orEmpty()
                .mapNotNull { rem ->
                    val msg = entityById[rem.messageId] ?: return@mapNotNull null
                    SmsReminderBackupRecord(
                        threadKey = msg.threadKey,
                        messageTimestampMillis = msg.timestampMillis,
                        messageBodyHash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) },
                        senderDisplay = rem.senderDisplay,
                        messageSnippet = rem.messageSnippet,
                        noteText = rem.noteText,
                        remindAtMillis = rem.remindAtMillis,
                        status = rem.status,
                        createdAtMillis = rem.createdAtMillis,
                        updatedAtMillis = rem.updatedAtMillis
                    )
                }
            val billPaymentRecords = database?.billPaymentStateDao()?.getAllStates().orEmpty()
                .mapNotNull { state ->
                    val msg = entityById[state.messageId] ?: return@mapNotNull null
                    BillPaymentBackupRecord(
                        threadKey = msg.threadKey,
                        messageTimestampMillis = msg.timestampMillis,
                        messageBodyHash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) },
                        status = state.status,
                        paidAtMillis = state.paidAtMillis,
                        updatedAtMillis = state.updatedAtMillis
                    )
                }
            val parcelDeliveryRecords = database?.parcelDeliveryStateDao()?.getAllStates().orEmpty()
                .mapNotNull { state ->
                    val msg = entityById[state.messageId] ?: return@mapNotNull null
                    ParcelDeliveryBackupRecord(
                        threadKey = msg.threadKey,
                        messageTimestampMillis = msg.timestampMillis,
                        messageBodyHash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) },
                        status = state.status,
                        deliveredAtMillis = state.deliveredAtMillis,
                        updatedAtMillis = state.updatedAtMillis
                    )
                }
            val automationRuleRecords = database?.automationRuleDao()?.getAllRules().orEmpty()
                .map { r ->
                    AutomationRuleBackupRecord(
                        name = r.name,
                        enabled = r.enabled,
                        senderContains = r.senderContains,
                        bodyContains = r.bodyContains,
                        categoryFilter = r.categoryFilter,
                        minAmountInr = r.minAmountInr,
                        actionType = r.actionType,
                        targetCategory = r.targetCategory,
                        reminderDelayHours = r.reminderDelayHours,
                        matchCount = r.matchCount,
                        createdAtMillis = r.createdAtMillis,
                        updatedAtMillis = r.updatedAtMillis
                    )
                }
            val lockedThreadRecords = database?.lockedThreadDao()?.getAllLockedThreads()
                .orEmpty()
                .map { LockedThreadBackupRecord(threadKey = it.threadKey, lockedAtMillis = it.lockedAtMillis) }
            val blockedSenderRecords = database?.blockedSenderDao()?.getAllBlockedSenders()
                .orEmpty()
                .map {
                    BlockedSenderBackupRecord(
                        threadKey = it.threadKey,
                        rawAddress = it.rawAddress,
                        displayName = it.displayName,
                        reason = it.reason,
                        blockedAtMillis = it.blockedAtMillis
                    )
                }
            val vipSenderRecords = database?.vipSenderDao()?.getAllVipSenders()
                .orEmpty()
                .map {
                    VipSenderBackupRecord(
                        threadKey = it.threadKey,
                        displayName = it.displayName,
                        addedAtMillis = it.addedAtMillis
                    )
                }
            val currentSettings = runCatching { settingsStore.getSettingsSnapshot() }.getOrNull()
            val backupSettings = currentSettings?.let { s ->
                val dismissedFingerprints = s.needsReplyDismissedMessageIds.mapNotNull { msgId ->
                    val msg = entityById[msgId] ?: return@mapNotNull null
                    val hash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) }
                    "${msg.threadKey}|${msg.timestampMillis}|$hash"
                }.distinct().takeLast(200)
                val pinnedFingerprintsByThread = s.pinnedMessagesByThread.mapValues { (_, ids) ->
                    ids.mapNotNull { msgId ->
                        val msg = entityById[msgId] ?: return@mapNotNull null
                        val hash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) }
                        "${msg.threadKey}|${msg.timestampMillis}|$hash"
                    }.distinct().take(2)
                }.filterValues { it.isNotEmpty() }
                val refundOverrideFingerprints = s.refundStatusOverrides.mapNotNull { (msgId, status) ->
                    val msg = entityById[msgId] ?: return@mapNotNull null
                    val hash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) }
                    "${msg.threadKey}|${msg.timestampMillis}|$hash" to status
                }.toMap()
                val excludedMoneyFingerprints = s.excludedMoneyMessageIds.mapNotNull { msgId ->
                    val msg = entityById[msgId] ?: return@mapNotNull null
                    val hash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) }
                    "${msg.threadKey}|${msg.timestampMillis}|$hash"
                }.distinct().takeLast(500)
                BackupSettingsSnapshot(
                    promoAutoDeleteDays = s.promoAutoDeleteDays,
                    otpAutoDeleteDays = s.otpAutoDeleteDays,
                    leftSwipeAction = s.leftSwipeAction,
                    rightSwipeAction = s.rightSwipeAction,
                    unarchiveOnNewSms = s.unarchiveOnNewSms,
                    regionOverride = s.regionOverride,
                    smsFontSize = s.smsFontSize,
                    smsFontBold = s.smsFontBold,
                    categoryShowUnreadOnly = s.categoryShowUnreadOnly,
                    rcsChatsEnabled = s.rcsChatsEnabled,
                    autoDownloadMms = s.autoDownloadMms,
                    sendReadReceipts = s.sendReadReceipts,
                    themeMode = s.themeMode,
                    sectionAutoDeleteDays = s.sectionAutoDeleteDays,
                    markOtpReadOnCopy = s.markOtpReadOnCopy,
                    autoClearOtpClipboard = s.autoClearOtpClipboard,
                    autoMarkMutedRead = s.autoMarkMutedRead,
                    notificationSwipeMarksRead = s.notificationSwipeMarksRead,
                    deliveryDayCardEnabled = s.deliveryDayCardEnabled,
                    travelDayCardEnabled = s.travelDayCardEnabled,
                    undoSendEnabled = s.undoSendEnabled,
                    conversationNotes = s.conversationNotes,
                    monthlyBudgets = s.monthlyBudgets,
                    birthdayWishesEnabled = s.birthdayWishesEnabled,
                    alsoBlockCalls = s.alsoBlockCalls,
                    quickReplyTemplates = s.quickReplyTemplates,
                    trashAutoDeleteDays = s.effectiveTrashAutoDeleteDays(),
                    dailyDigestEnabled = s.dailyDigestEnabled,
                    dailyDigestHour = s.dailyDigestHour,
                    dailyDigestMinute = s.dailyDigestMinute,
                    replyQuoteMode = s.replyQuoteMode,
                    quietHoursEnabled = s.quietHoursEnabled,
                    quietHoursStartHour = s.quietHoursStartHour,
                    quietHoursStartMinute = s.quietHoursStartMinute,
                    quietHoursEndHour = s.quietHoursEndHour,
                    quietHoursEndMinute = s.quietHoursEndMinute,
                    manualQuietModeEnabled = s.manualQuietModeEnabled,
                    quietHoursAllowOtp = s.quietHoursAllowOtp,
                    moneyBillsLockEnabled = s.moneyBillsLockEnabled,
                    reminderDestination = s.reminderDestination,
                    mergeBrandThreadsEnabled = s.mergeBrandThreadsEnabled,
                    senderBuzzCooldownEnabled = s.senderBuzzCooldownEnabled,
                    duplicateSmsCollapseEnabled = s.duplicateSmsCollapseEnabled,
                    snoozedThreads = s.snoozedThreads,
                    pinnedMessagesByThread = s.pinnedMessagesByThread,
                    pinnedMessageFingerprintsByThread = pinnedFingerprintsByThread,
                    refundStatusOverrides = s.refundStatusOverrides,
                    refundStatusOverrideFingerprints = refundOverrideFingerprints,
                    needsReplyDismissedMessageIds = s.needsReplyDismissedMessageIds,
                    needsReplyDismissedFingerprints = dismissedFingerprints,
                    threadLockModes = s.threadLockModes,
                    lockedBrandRules = s.lockedBrandRules,
                    excludedMoneyMessageIds = s.excludedMoneyMessageIds,
                    excludedMoneyMessageFingerprints = excludedMoneyFingerprints,
                    notABillRules = s.notABillRules
                )
            }

            val payload = EncryptedBackupPayload(
                formatVersion = 1,
                createdAtMillis = System.currentTimeMillis(),
                messages = messages,
                senderRules = rules,
                pinnedThreadKeys = pinnedKeys,
                starredMessageFingerprints = starredFingerprints,
                scheduledMessages = scheduledRecords,
                senderNicknames = nicknameRecords,
                mutedThreads = mutedRecords,
                reminders = reminderRecords,
                billPaymentStates = billPaymentRecords,
                parcelDeliveryStates = parcelDeliveryRecords,
                automationRules = automationRuleRecords,
                lockedThreads = lockedThreadRecords,
                blockedSenders = blockedSenderRecords,
                vipSenders = vipSenderRecords,
                settingsSnapshot = backupSettings
            )
            val encryptedBytes = BackupCryptoEngine.encryptPayload(payload, passphrase)
            // Prove the new backup can be restored BEFORE the old file is replaced: decrypting it here also enforces
            // the restore size limit, so a backup that could never be restored fails now, loudly, with the old one kept.
            val restoredCount = runCatching { BackupCryptoEngine.decryptPayload(encryptedBytes, passphrase).messages.size }
                .getOrElse { throw IllegalStateException("This backup couldn't be verified, so the previous backup was kept.", it) }
            check(restoredCount == messages.size) { "This backup couldn't be verified, so the previous backup was kept." }

            val outputStream = runCatching {
                appContext.contentResolver.openOutputStream(targetUri, "wt")
            }.getOrNull()
                ?: appContext.contentResolver.openOutputStream(targetUri)
                ?: throw IllegalStateException("Unable to open Google Drive backup destination URI.")

            outputStream.use { out ->
                out.write(encryptedBytes)
                out.flush()
            }
            // Read it back: a full disk or a storage provider error must not be reported as a good backup.
            val writtenBytes = appContext.contentResolver.openInputStream(targetUri)?.use { it.readBytes() }
            check(writtenBytes != null && writtenBytes.contentEquals(encryptedBytes)) {
                "The backup file didn't save completely. Check free space and try again."
            }

            val now = System.currentTimeMillis()
            settingsStore.updateSettings {
                it.copy(
                    lastBackupEpochMillis = now,
                    lastBackupStatus = "Success (AES-256-GCM verified)",
                    lastBackupCount = messages.size
                )
            }
            Result.success(messages.size)
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            runCatching {
                settingsStore.updateSettings {
                    it.copy(lastBackupStatus = "Failed: ${err.message ?: "Write error"}")
                }
            }
            Result.failure(err)
        }
    }

    /**
     * Restores `.trai` encrypted backup from Google Drive SAF URI, verifies GCM authenticity,
     * deduplicates by `(normalizedAddress/threadKey, timestampMillis, bodySha256)`, writes missing
     * messages to both SQLCipher Room and `Telephony.Sms` (if Default SMS), and restores rules.
     */
    suspend fun restoreEncryptedBackupFromUri(
        sourceUri: Uri,
        passphrase: String
    ): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        try {
            val encryptedBytes = appContext.contentResolver.openInputStream(sourceUri)?.use {
                it.readBytes()
            } ?: throw IllegalStateException("Unable to read selected backup file.")

            val payload = BackupCryptoEngine.decryptPayload(encryptedBytes, passphrase)

            val restoredRules = payload.senderRules.map { r ->
                SenderCategoryRuleEntity(
                    normalizedSender = r.normalizedSender,
                    displaySender = r.displaySender,
                    category = r.category,
                    updatedAtMillis = r.updatedAtMillis
                )
            }

            val applyDbRestore: suspend () -> Pair<RestoreSummary, List<Long>?> = {
                // Merge by recency: an older backup must not undo a sender move the user made since.
                val localRuleTimes = senderRuleDao.getAllRules().associate { it.normalizedSender to it.updatedAtMillis }
                val newerRestoredRules = restoredRules.filter { rule ->
                    (localRuleTimes[rule.normalizedSender] ?: Long.MIN_VALUE) < rule.updatedAtMillis
                }
                if (newerRestoredRules.isNotEmpty()) {
                    senderRuleDao.upsertRules(newerRestoredRules)
                }

                var inserted = 0
                var duplicates = 0
                val toInsert = ArrayList<SmsMessageEntity>()
                val seenBatchKeys = HashSet<String>()
                val pendingReplyRemaps = ArrayList<Pair<String, String>>()

                for (record in payload.messages) {
                    val groupRecipients = decodeRecipientsList(record.groupRecipientsJson)
                    val normalizedKey = if (groupRecipients.size > 1) {
                        buildGroupThreadKey(groupRecipients)
                    } else {
                        PhoneAndSenderNormalizer.normalizeThreadKey(record.rawAddress)
                    }
                    val bodySha = record.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(record.body) }
                    val dedupKey = "$normalizedKey|${record.timestampMillis}|$bodySha"

                    if (!seenBatchKeys.add(dedupKey) || smsDao.existsDuplicate(normalizedKey, record.timestampMillis, bodySha)) {
                        duplicates++
                        continue
                    }

                    val sysId = if (!record.isHiddenReaction && !record.isTrashed && record.transportType == "SMS") {
                        // The phone's SMS store isn't part of this transaction: after an interrupted restore its rows
                        // stay, so reuse a matching row instead of adding the message to the store a second time.
                        systemSmsHelper.findSystemSmsId(record.rawAddress, record.body, record.timestampMillis, record.isIncoming)
                            ?: systemSmsHelper.insertIntoSystemProvider(
                                address = record.rawAddress,
                                body = record.body,
                                timestampMillis = record.timestampMillis,
                                isIncoming = record.isIncoming,
                                isRead = record.isRead
                            )
                    } else null

                    record.replyToFingerprint?.takeIf { it.isNotBlank() }?.let { targetFp ->
                        pendingReplyRemaps.add(dedupKey to targetFp)
                    }

                    toInsert.add(
                        SmsMessageEntity(
                            systemSmsId = sysId,
                            threadKey = normalizedKey,
                            rawAddress = record.rawAddress,
                            contactName = record.contactName ?: contactCache.resolveContactName(record.rawAddress),
                            body = record.body,
                            bodySha256 = bodySha,
                            timestampMillis = record.timestampMillis,
                            isIncoming = record.isIncoming,
                            isRead = record.isRead,
                            isArchived = record.isArchived,
                            category = record.category,
                            extractedOtp = record.extractedOtp,
                            confidenceScore = record.confidenceScore,
                            classificationSource = record.classificationSource,
                            transportType = record.transportType,
                            mmsSubject = record.mmsSubject,
                            replyToSender = record.replyToSender,
                            replyToSnippet = record.replyToSnippet,
                            reactionsJson = record.reactionsJson,
                            groupRecipientsJson = record.groupRecipientsJson,
                            isHiddenReaction = record.isHiddenReaction,
                            isTrashed = record.isTrashed,
                            trashedAtMillis = record.trashedAtMillis,
                            trashGroupId = record.trashGroupId
                        )
                    )
                    inserted++

                    if (toInsert.size >= 500) {
                        smsDao.insertMessages(toInsert.toList())
                        toInsert.clear()
                    }
                }

                if (toInsert.isNotEmpty()) {
                    smsDao.insertMessages(toInsert)
                }

                for (rule in newerRestoredRules) {
                    smsDao.updateCategoryForThread(
                        threadKey = rule.normalizedSender,
                        category = rule.category,
                        source = "USER_RULE"
                    )
                }

                database?.pinnedThreadDao()?.let { pinnedDao ->
                    val basePinTime = System.currentTimeMillis()
                    payload.pinnedThreadKeys.forEachIndexed { idx, key ->
                        if (key.isNotBlank()) {
                            pinnedDao.pinThread(
                                PinnedThreadEntity(
                                    threadKey = key,
                                    pinnedAtMillis = basePinTime - idx
                                )
                            )
                        }
                    }
                }

                var remappedDismissedIds: List<Long>? = null
                val dismissedFingerprints = payload.settingsSnapshot?.needsReplyDismissedFingerprints.orEmpty()
                if (pendingReplyRemaps.isNotEmpty() || payload.starredMessageFingerprints.isNotEmpty() || payload.reminders.isNotEmpty() || payload.billPaymentStates.isNotEmpty() || payload.parcelDeliveryStates.isNotEmpty() || dismissedFingerprints.isNotEmpty()) {
                    val allSnapshots = smsDao.getAllMessagesSnapshot()
                    val byFingerprint = HashMap<String, SmsMessageEntity>(allSnapshots.size)
                    for (msg in allSnapshots) {
                        val fp = "${msg.threadKey}|${msg.timestampMillis}|${msg.bodySha256}"
                        byFingerprint.putIfAbsent(fp, msg)
                    }
                    if (dismissedFingerprints.isNotEmpty()) {
                        remappedDismissedIds = dismissedFingerprints.mapNotNull { fp -> byFingerprint[fp]?.id }
                            .distinct()
                            .takeLast(200)
                    }
                    if (pendingReplyRemaps.isNotEmpty()) {
                        val replyUpdates = ArrayList<SmsMessageEntity>()
                        for ((childFp, targetFp) in pendingReplyRemaps) {
                            val child = byFingerprint[childFp] ?: continue
                            val target = byFingerprint[targetFp] ?: continue
                            if (child.replyToMessageId != target.id) {
                                replyUpdates.add(child.copy(replyToMessageId = target.id))
                            }
                        }
                        for (chunk in replyUpdates.chunked(500)) {
                            smsDao.updateMessages(chunk)
                        }
                    }
                    if (payload.starredMessageFingerprints.isNotEmpty()) {
                        database?.starredMessageDao()?.let { starredDao ->
                            for (starFp in payload.starredMessageFingerprints) {
                                val key = "${starFp.threadKey}|${starFp.timestampMillis}|${starFp.bodyHash}"
                                val matched = byFingerprint[key] ?: continue
                                starredDao.starMessage(
                                    StarredMessageEntity(
                                        messageId = matched.id,
                                        threadKey = matched.threadKey,
                                        starredAtMillis = starFp.starredAtMillis
                                    )
                                )
                            }
                        }
                    }
                    if (payload.reminders.isNotEmpty()) {
                        database?.smsReminderDao()?.let { reminderDao ->
                            val nowRestore = System.currentTimeMillis()
                            for (remRec in payload.reminders) {
                                if (remRec.status != SmsReminderStatus.PENDING) continue
                                val key = "${remRec.threadKey}|${remRec.messageTimestampMillis}|${remRec.messageBodyHash}"
                                val matched = byFingerprint[key] ?: continue
                                val existing = reminderDao.getByMessageId(matched.id)
                                // Keep the local reminder when it is as new or newer (e.g. completed after the
                                // backup was made); an old PENDING copy must not resurrect it as overdue.
                                if (existing != null && existing.updatedAtMillis >= remRec.updatedAtMillis) continue
                                val entity = SmsReminderEntity(
                                    id = existing?.id ?: 0L,
                                    messageId = matched.id,
                                    threadKey = matched.threadKey,
                                    senderDisplay = remRec.senderDisplay.ifBlank { matched.contactName ?: matched.rawAddress },
                                    messageSnippet = remRec.messageSnippet.ifBlank {
                                        SmsReminderScheduler.buildMessageSnippet(matched.body, matched.mmsSubject)
                                    },
                                    noteText = remRec.noteText,
                                    remindAtMillis = remRec.remindAtMillis,
                                    status = SmsReminderStatus.PENDING,
                                    createdAtMillis = remRec.createdAtMillis,
                                    updatedAtMillis = remRec.updatedAtMillis
                                )
                                val savedId = reminderDao.upsert(entity)
                                val resolvedId = if (existing != null && existing.id > 0L) existing.id else savedId
                                if (!matched.isTrashed && remRec.remindAtMillis > nowRestore) {
                                    SmsReminderScheduler.scheduleReminder(
                                        appContext,
                                        entity.copy(id = resolvedId)
                                    )
                                }
                            }
                        }
                    }
                    if (payload.billPaymentStates.isNotEmpty()) {
                        database?.billPaymentStateDao()?.let { billDao ->
                            for (billRec in payload.billPaymentStates) {
                                val key = "${billRec.threadKey}|${billRec.messageTimestampMillis}|${billRec.messageBodyHash}"
                                val matched = byFingerprint[key] ?: continue
                                val localBill = billDao.getByMessageId(matched.id)
                                if (localBill != null && localBill.updatedAtMillis >= billRec.updatedAtMillis) continue
                                billDao.upsert(
                                    BillPaymentStateEntity(
                                        messageId = matched.id,
                                        threadKey = matched.threadKey,
                                        status = billRec.status,
                                        paidAtMillis = billRec.paidAtMillis,
                                        updatedAtMillis = billRec.updatedAtMillis
                                    )
                                )
                            }
                        }
                    }
                    if (payload.parcelDeliveryStates.isNotEmpty()) {
                        database?.parcelDeliveryStateDao()?.let { parcelDao ->
                            for (parcelRec in payload.parcelDeliveryStates) {
                                val key = "${parcelRec.threadKey}|${parcelRec.messageTimestampMillis}|${parcelRec.messageBodyHash}"
                                val matched = byFingerprint[key] ?: continue
                                val localParcel = parcelDao.getByMessageId(matched.id)
                                if (localParcel != null && localParcel.updatedAtMillis >= parcelRec.updatedAtMillis) continue
                                parcelDao.upsert(
                                    ParcelDeliveryStateEntity(
                                        messageId = matched.id,
                                        threadKey = matched.threadKey,
                                        status = parcelRec.status,
                                        deliveredAtMillis = parcelRec.deliveredAtMillis,
                                        updatedAtMillis = parcelRec.updatedAtMillis
                                    )
                                )
                            }
                        }
                    }
                }

                // Scheduled messages in older backups are not restored: MySms no longer sends at a set time (v1.0.79).

                if (payload.senderNicknames.isNotEmpty()) {
                    database?.senderNicknameDao()?.let { nicknameDao ->
                        val restoredNicknames = payload.senderNicknames
                            .filter { it.senderKey.isNotBlank() && it.nickname.isNotBlank() }
                            .map { rec ->
                                SenderNicknameEntity(
                                    senderKey = canonicalNicknameKey(rec.senderKey),
                                    nickname = rec.nickname.trim(),
                                    updatedAtMillis = rec.updatedAtMillis
                                )
                            }
                        if (restoredNicknames.isNotEmpty()) {
                            nicknameDao.upsertNicknames(restoredNicknames)
                        }
                    }
                }

                if (payload.mutedThreads.isNotEmpty()) {
                    database?.mutedThreadDao()?.let { mutedDao ->
                        val restoredMuted = payload.mutedThreads
                            .filter { it.threadKey.isNotBlank() }
                            .map { rec ->
                                MutedThreadEntity(
                                    threadKey = rec.threadKey,
                                    autoMarkRead = rec.autoMarkRead,
                                    mutedAtMillis = rec.mutedAtMillis
                                )
                            }
                        if (restoredMuted.isNotEmpty()) {
                            mutedDao.muteThreads(restoredMuted)
                        }
                    }
                }

                if (payload.automationRules.isNotEmpty()) {
                    database?.automationRuleDao()?.let { ruleDao ->
                        val existingKeys = ruleDao.getAllRules()
                            .mapTo(HashSet()) { "${it.name}|${it.actionType}|${it.senderContains}|${it.bodyContains}" }
                        val toRestore = payload.automationRules.mapNotNull { rec ->
                            val key = "${rec.name}|${rec.actionType}|${rec.senderContains}|${rec.bodyContains}"
                            if (!existingKeys.add(key)) return@mapNotNull null
                            AutomationRuleEntity(
                                name = rec.name,
                                enabled = rec.enabled,
                                senderContains = rec.senderContains,
                                bodyContains = rec.bodyContains,
                                categoryFilter = rec.categoryFilter,
                                minAmountInr = rec.minAmountInr,
                                actionType = rec.actionType,
                                targetCategory = rec.targetCategory,
                                reminderDelayHours = rec.reminderDelayHours.coerceIn(1, 168),
                                matchCount = rec.matchCount,
                                createdAtMillis = rec.createdAtMillis,
                                updatedAtMillis = rec.updatedAtMillis
                            )
                        }
                        if (toRestore.isNotEmpty()) {
                            ruleDao.upsertAll(toRestore)
                        }
                    }
                }

                if (payload.lockedThreads.isNotEmpty()) {
                    database?.lockedThreadDao()?.let { lockedDao ->
                        val restoredLocked = payload.lockedThreads
                            .filter { it.threadKey.isNotBlank() }
                            .map { LockedThreadEntity(threadKey = it.threadKey, lockedAtMillis = it.lockedAtMillis) }
                        if (restoredLocked.isNotEmpty()) lockedDao.lockThreads(restoredLocked)
                    }
                }

                if (payload.blockedSenders.isNotEmpty()) {
                    database?.blockedSenderDao()?.let { blockedDao ->
                        val restoredBlocked = payload.blockedSenders
                            .filter { it.threadKey.isNotBlank() }
                            .map {
                                BlockedSenderEntity(
                                    threadKey = it.threadKey,
                                    rawAddress = it.rawAddress.ifBlank { it.threadKey },
                                    displayName = it.displayName,
                                    reason = it.reason,
                                    blockedAtMillis = it.blockedAtMillis
                                )
                            }
                        if (restoredBlocked.isNotEmpty()) blockedDao.blockSenders(restoredBlocked)
                    }
                }

                if (payload.vipSenders.isNotEmpty()) {
                    database?.vipSenderDao()?.let { vipDao ->
                        val restoredVips = payload.vipSenders
                            .filter { it.threadKey.isNotBlank() }
                            .map {
                                VipSenderEntity(
                                    threadKey = it.threadKey,
                                    displayName = it.displayName,
                                    addedAtMillis = it.addedAtMillis
                                )
                            }
                        if (restoredVips.isNotEmpty()) vipDao.upsertAllVips(restoredVips)
                    }
                }

                RestoreSummary(
                    insertedCount = inserted,
                    skippedDuplicates = duplicates,
                    restoredRulesCount = restoredRules.size
                ) to remappedDismissedIds
            }

            val (summary, remappedDismissedIds) = importMutex.withLock {
                livePersistMutex.withLock {
                    if (database != null) {
                        database.withTransaction { applyDbRestore() }
                    } else {
                        applyDbRestore()
                    }
                }
            }
            var updatedSettingsSnapshot: AppSettings? = null
            payload.settingsSnapshot?.let { snap ->
                runCatching {
                    val fingerprintToNewId: Map<String, Long> = if (
                        snap.pinnedMessageFingerprintsByThread.isNotEmpty() ||
                        snap.refundStatusOverrideFingerprints.isNotEmpty() ||
                        snap.excludedMoneyMessageFingerprints.isNotEmpty()
                    ) {
                        smsDao.getAllMessagesSnapshot().associate { msg ->
                            val hash = msg.bodySha256.ifEmpty { BackupCryptoEngine.sha256Hex(msg.body) }
                            "${msg.threadKey}|${msg.timestampMillis}|$hash" to msg.id
                        }
                    } else {
                        emptyMap()
                    }
                    val resolvedPinnedByThread = if (snap.pinnedMessageFingerprintsByThread.isNotEmpty()) {
                        snap.pinnedMessageFingerprintsByThread.mapValues { (_, fps) ->
                            fps.mapNotNull { fingerprintToNewId[it] }.distinct().take(2)
                        }.filterValues { it.isNotEmpty() }
                    } else {
                        emptyMap()
                    }
                    val resolvedRefundOverrides = if (snap.refundStatusOverrideFingerprints.isNotEmpty()) {
                        snap.refundStatusOverrideFingerprints.mapNotNull { (fp, status) ->
                            val newId = fingerprintToNewId[fp] ?: return@mapNotNull null
                            newId to status
                        }.toMap()
                    } else {
                        emptyMap()
                    }
                    val resolvedExcludedMoneyIds = if (snap.excludedMoneyMessageFingerprints.isNotEmpty()) {
                        snap.excludedMoneyMessageFingerprints.mapNotNull { fp -> fingerprintToNewId[fp] }.distinct()
                    } else {
                        emptyList()
                    }
                    settingsStore.updateSettings { current ->
                        val resolvedDismissed = (current.needsReplyDismissedMessageIds + remappedDismissedIds.orEmpty())
                            .distinct()
                            .takeLast(200)
                        val mergedExcludedMoney = (current.excludedMoneyMessageIds + resolvedExcludedMoneyIds)
                            .distinct()
                            .takeLast(500)
                        val mergedSnoozed = current.snoozedThreads + snap.snoozedThreads
                        val mergedPinned = current.pinnedMessagesByThread.toMutableMap().apply {
                            resolvedPinnedByThread.forEach { (threadKey, ids) ->
                                put(threadKey, (ids + get(threadKey).orEmpty()).distinct().take(2))
                            }
                        }
                        val mergedRefundOverrides = current.refundStatusOverrides + resolvedRefundOverrides
                        val mergedThreadLockModes = current.threadLockModes + snap.threadLockModes
                        val mergedLockedBrandRules = current.lockedBrandRules + snap.lockedBrandRules
                        // Retention (auto-delete) is deliberately NOT restored: a backup taken with "delete promotions
                        // after 7 days" would otherwise switch deletion back on and wipe the messages just restored.
                        current.copy(
                            leftSwipeAction = snap.leftSwipeAction,
                            rightSwipeAction = snap.rightSwipeAction,
                            unarchiveOnNewSms = snap.unarchiveOnNewSms,
                            regionOverride = snap.regionOverride,
                            smsFontSize = snap.smsFontSize,
                            smsFontBold = snap.smsFontBold,
                            categoryShowUnreadOnly = snap.categoryShowUnreadOnly,
                            rcsChatsEnabled = snap.rcsChatsEnabled,
                            autoDownloadMms = snap.autoDownloadMms,
                            sendReadReceipts = snap.sendReadReceipts,
                            themeMode = snap.themeMode,
                            markOtpReadOnCopy = snap.markOtpReadOnCopy,
                            autoClearOtpClipboard = snap.autoClearOtpClipboard,
                            autoMarkMutedRead = snap.autoMarkMutedRead,
                            notificationSwipeMarksRead = snap.notificationSwipeMarksRead,
                            deliveryDayCardEnabled = snap.deliveryDayCardEnabled,
                            travelDayCardEnabled = snap.travelDayCardEnabled,
                            undoSendEnabled = snap.undoSendEnabled,
                            // Merged, the phone's own entries win: an older backup never erases newer notes or budgets.
                            conversationNotes = snap.conversationNotes + current.conversationNotes,
                            monthlyBudgets = snap.monthlyBudgets + current.monthlyBudgets,
                            birthdayWishesEnabled = snap.birthdayWishesEnabled,
                            alsoBlockCalls = snap.alsoBlockCalls,
                            quickReplyTemplates = snap.quickReplyTemplates,
                            dailyDigestEnabled = snap.dailyDigestEnabled,
                            dailyDigestHour = snap.dailyDigestHour.coerceIn(0, 23),
                            dailyDigestMinute = snap.dailyDigestMinute.coerceIn(0, 59),
                            replyQuoteMode = snap.replyQuoteMode,
                            quietHoursEnabled = snap.quietHoursEnabled,
                            quietHoursStartHour = snap.quietHoursStartHour.coerceIn(0, 23),
                            quietHoursStartMinute = snap.quietHoursStartMinute.coerceIn(0, 59),
                            quietHoursEndHour = snap.quietHoursEndHour.coerceIn(0, 23),
                            quietHoursEndMinute = snap.quietHoursEndMinute.coerceIn(0, 59),
                            manualQuietModeEnabled = snap.manualQuietModeEnabled,
                            quietHoursAllowOtp = snap.quietHoursAllowOtp,
                            moneyBillsLockEnabled = snap.moneyBillsLockEnabled,
                            reminderDestination = snap.reminderDestination,
                            mergeBrandThreadsEnabled = snap.mergeBrandThreadsEnabled,
                            senderBuzzCooldownEnabled = snap.senderBuzzCooldownEnabled,
                            duplicateSmsCollapseEnabled = snap.duplicateSmsCollapseEnabled,
                            snoozedThreads = mergedSnoozed,
                            pinnedMessagesByThread = mergedPinned,
                            refundStatusOverrides = mergedRefundOverrides,
                            needsReplyDismissedMessageIds = resolvedDismissed,
                            threadLockModes = mergedThreadLockModes,
                            lockedBrandRules = mergedLockedBrandRules,
                            excludedMoneyMessageIds = mergedExcludedMoney,
                            notABillRules = NotABillMemory.merge(current.notABillRules, snap.notABillRules)
                        ).also { updatedSettingsSnapshot = it }
                    }
                }
            }
            // Re-sync offline schedulers, widgets, and Quick Settings tiles AFTER restore commits
            runCatching { syncPendingReminders() }
            runCatching { syncPendingSnoozedThreads() }
            updatedSettingsSnapshot?.let { restoredSettings ->
                runCatching {
                    WorkScheduler.syncDailyDigestSchedule(
                        appContext,
                        restoredSettings.dailyDigestEnabled,
                        restoredSettings.dailyDigestHour,
                        restoredSettings.dailyDigestMinute,
                        realign = true
                    )
                }
                runCatching { WorkScheduler.syncAutoDeleteWork(appContext, restoredSettings) }
                runCatching {
                    WorkScheduler.syncTrashCleanupSchedule(
                        appContext,
                        restoredSettings.effectiveTrashAutoDeleteDays()
                    )
                }
            }
            TraiSmsWidgetUpdater.requestUpdate(appContext)
            QuickSettingsTileUpdater.requestAllTilesUpdate(appContext)
            Result.success(summary)
        } catch (e: CancellationException) {
            throw e
        } catch (err: Throwable) {
            Result.failure(err)
        }
    }

    // --- Thread Snooze (Feature #3), In-Thread Pinned Messages (Feature #8) & Refund Overrides (Feature #10) ---

    suspend fun cancelSnoozesForThreadKeys(threadKeys: Collection<String>) = withContext(Dispatchers.IO) {
        val cleanKeys = threadKeys.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (cleanKeys.isEmpty()) return@withContext
        val currentMap = runCatching { settingsStore.getSettingsSnapshot().snoozedThreads }.getOrDefault(emptyMap())
        val matching = cleanKeys.filter { it in currentMap }
        if (matching.isNotEmpty()) {
            settingsStore.updateSettings { current ->
                current.copy(snoozedThreads = current.snoozedThreads - matching.toSet())
            }
            matching.forEach { key ->
                ThreadSnoozeScheduler.cancelSnoozeWakeUp(appContext, key)
            }
        }
    }

    suspend fun snoozeThreads(threadKeys: List<String>, wakeUpMillis: Long) = withContext(Dispatchers.IO) {
        val cleanKeys = threadKeys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (cleanKeys.isEmpty()) return@withContext
        val safeWakeUp = maxOf(wakeUpMillis, System.currentTimeMillis() + 60_000L)
        settingsStore.updateSettings { current ->
            val updated = current.snoozedThreads.toMutableMap()
            cleanKeys.forEach { key -> updated[key] = safeWakeUp }
            current.copy(snoozedThreads = updated)
        }
        cleanKeys.forEach { key ->
            ThreadSnoozeScheduler.scheduleSnoozeWakeUp(appContext, key, safeWakeUp)
        }
    }

    suspend fun unsnoozeThread(threadKey: String, markLatestUnread: Boolean = false) = withContext(Dispatchers.IO) {
        val cleanKey = threadKey.trim()
        if (cleanKey.isEmpty()) return@withContext
        settingsStore.updateSettings { current ->
            if (cleanKey !in current.snoozedThreads) current
            else current.copy(snoozedThreads = current.snoozedThreads - cleanKey)
        }
        ThreadSnoozeScheduler.cancelSnoozeWakeUp(appContext, cleanKey)
        if (markLatestUnread) {
            markThreadAsUnread(cleanKey)
        }
    }

    suspend fun wakeUpDueSnoozedThreads(
        nowMillis: Long = System.currentTimeMillis(),
        triggeredThreadKey: String? = null
    ): Int = withContext(Dispatchers.IO) {
        val currentMap = runCatching { settingsStore.getSettingsSnapshot().snoozedThreads }.getOrDefault(emptyMap())
        val dueKeys = currentMap.filter { (key, wakeUp) ->
            wakeUp <= nowMillis || (triggeredThreadKey != null && key == triggeredThreadKey && wakeUp <= nowMillis + 5_000L)
        }.keys.toList()
        if (dueKeys.isEmpty()) return@withContext 0
        settingsStore.updateSettings { current ->
            current.copy(snoozedThreads = current.snoozedThreads - dueKeys.toSet())
        }
        dueKeys.forEach { key ->
            ThreadSnoozeScheduler.cancelSnoozeWakeUp(appContext, key)
            val isBlocked = runCatching { database?.blockedSenderDao()?.isSenderBlocked(key) == true }.getOrDefault(false)
            val isLocked = runCatching { database?.lockedThreadDao()?.isThreadLocked(key) == true }.getOrDefault(false)
            val isArchived = runCatching { smsDao.isThreadCurrentlyArchived(key) }.getOrDefault(false)
            val hasActive = runCatching { smsDao.getActiveMessageIdsForThread(key).isNotEmpty() }.getOrDefault(false)
            if (!isBlocked && !isLocked && !isArchived && hasActive) {
                runCatching { markThreadAsUnread(key) }
            }
        }
        dueKeys.size
    }

    suspend fun syncPendingSnoozedThreads(nowMillis: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        wakeUpDueSnoozedThreads(nowMillis)
        val remaining = runCatching { settingsStore.getSettingsSnapshot().snoozedThreads }.getOrDefault(emptyMap())
        remaining.forEach { (key, wakeUp) ->
            if (wakeUp > nowMillis) {
                ThreadSnoozeScheduler.scheduleSnoozeWakeUp(appContext, key, wakeUp)
            }
        }
    }

    /**
     * Resolves all real Room member thread keys belonging to a `MERGED_BRAND|<CATEGORY>|<BRAND>`
     * synthetic key directly from active messages so multi-category senders are never dropped.
     *
     * Enforces strict lock isolation: if the brand itself is NOT brand-locked in [AppSettings.lockedBrandRules],
     * individually locked member thread keys are excluded so they never leak into an unlocked merged group.
     */
    suspend fun resolveMergedBrandMemberKeys(mergedThreadKey: String): List<String> = withContext(Dispatchers.IO) {
        val spec = BrandThreadMerger.parseMergedBrandThreadKey(mergedThreadKey)
            ?: return@withContext listOf(mergedThreadKey)
        val settings = runCatching { settingsStore.getSettingsSnapshot() }.getOrDefault(AppSettings())
        val brandRule = BrandThreadMerger.brandRuleKey(spec.category, spec.brandToken)
        val isBrandLocked = settings.lockedBrandRules.containsKey(brandRule)
        val excludedKeys = if (isBrandLocked) {
            emptySet()
        } else {
            runCatching { database?.lockedThreadDao()?.getAllLockedThreads()?.mapTo(HashSet()) { it.threadKey } }
                .getOrNull()
                .orEmpty()
        }
        val allMsgs = smsDao.getAllMessagesSnapshot()
        BrandThreadMerger.filterMessagesForMergedBrand(allMsgs, mergedThreadKey, excludedKeys)
            .map { it.threadKey }
            .distinct()
    }

    suspend fun setThreadsPinnedUniform(threadKeys: List<String>, pinned: Boolean) = withContext(Dispatchers.IO) {
        val dao = database?.pinnedThreadDao() ?: return@withContext
        val now = System.currentTimeMillis()
        threadKeys.distinct().forEachIndexed { idx, key ->
            if (key.isNotBlank()) {
                if (pinned) {
                    dao.pinThread(PinnedThreadEntity(threadKey = key, pinnedAtMillis = now - idx))
                } else {
                    dao.unpinThread(key)
                }
            }
        }
    }

    /** The thread's mute row, unless it was a "mute for a while" that has run out (then it is lifted here). */
    private suspend fun activeMutedThread(threadKey: String): MutedThreadEntity? {
        val dao = database?.mutedThreadDao() ?: return null
        val entity = dao.getMutedThread(threadKey) ?: return null
        val until = runCatching { settingsStore.getSettingsSnapshot().timedMuteUntil[threadKey] }.getOrNull()
        if (until != null && until <= System.currentTimeMillis()) {
            dao.unmuteThread(threadKey)
            runCatching { settingsStore.updateSettings { it.copy(timedMuteUntil = it.timedMuteUntil - threadKey) } }
            return null
        }
        return entity
    }

    /** "Mute for a while": mutes [threadKeys] until [untilMillis], then a one-off worker (or the next SMS) unmutes. */
    suspend fun muteThreadsUntil(threadKeys: List<String>, untilMillis: Long) = withContext(Dispatchers.IO) {
        val dao = database?.mutedThreadDao() ?: return@withContext
        val keys = threadKeys.distinct().filter { it.isNotBlank() }
        if (keys.isEmpty()) return@withContext
        val autoMark = runCatching { settingsStore.getSettingsSnapshot().autoMarkMutedRead }.getOrDefault(false)
        val now = System.currentTimeMillis()
        keys.forEach { key ->
            dao.muteThread(MutedThreadEntity(threadKey = key, autoMarkRead = autoMark, mutedAtMillis = now))
        }
        settingsStore.updateSettings { s -> s.copy(timedMuteUntil = s.timedMuteUntil + keys.associateWith { untilMillis }) }
        // One pending run at the earliest expiry; each run reschedules for the next one.
        val earliest = runCatching { settingsStore.getSettingsSnapshot().timedMuteUntil.values.minOrNull() }.getOrNull()
        WorkScheduler.scheduleTimedUnmute(appContext, earliest ?: untilMillis)
    }

    /** Lifts every "mute for a while" whose time is up. Returns how many threads were unmuted. */
    suspend fun expireTimedMutes(nowMillis: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val dao = database?.mutedThreadDao() ?: return@withContext 0
        val timed = runCatching { settingsStore.getSettingsSnapshot().timedMuteUntil }.getOrDefault(emptyMap())
        val expired = timed.filterValues { it <= nowMillis }.keys
        if (expired.isEmpty()) return@withContext 0
        expired.forEach { dao.unmuteThread(it) }
        settingsStore.updateSettings { s -> s.copy(timedMuteUntil = s.timedMuteUntil - expired) }
        val next = (timed - expired).values.minOrNull()
        if (next != null) WorkScheduler.scheduleTimedUnmute(appContext, next)
        expired.size
    }

    /** Forget a pending timed unmute (the user unmuted by hand or made the mute permanent). */
    private suspend fun clearTimedMute(threadKeys: Collection<String>) {
        val timed = runCatching { settingsStore.getSettingsSnapshot().timedMuteUntil }.getOrDefault(emptyMap())
        if (threadKeys.none { it in timed }) return
        runCatching { settingsStore.updateSettings { s -> s.copy(timedMuteUntil = s.timedMuteUntil - threadKeys.toSet()) } }
    }

    suspend fun setThreadsMutedUniform(threadKeys: List<String>, muted: Boolean) = withContext(Dispatchers.IO) {
        clearTimedMute(threadKeys)
        val dao = database?.mutedThreadDao() ?: return@withContext
        val now = System.currentTimeMillis()
        threadKeys.distinct().forEach { key ->
            if (key.isNotBlank()) {
                if (muted) {
                    dao.muteThread(MutedThreadEntity(threadKey = key, mutedAtMillis = now))
                } else {
                    dao.unmuteThread(key)
                }
            }
        }
    }

    fun observeMergedBrandMessagesWithAttachments(mergedThreadKey: String): Flow<List<SmsMessageWithAttachments>> {
        val spec = BrandThreadMerger.parseMergedBrandThreadKey(mergedThreadKey)
        val lockedFlow = database?.lockedThreadDao()?.observeLockedThreadKeys() ?: flowOf(emptyList())
        val brandLockedFlow = settingsStore.settingsFlow
            .map { settings ->
                spec != null && settings.lockedBrandRules.containsKey(
                    BrandThreadMerger.brandRuleKey(spec.category, spec.brandToken)
                )
            }
            .distinctUntilChanged()
        return combine(smsDao.observeAllNonTrashedMessages(), lockedFlow, brandLockedFlow) { allMsgs, lockedKeys, isBrandLocked ->
            val excludedKeys = if (isBrandLocked || lockedKeys.isEmpty()) emptySet() else lockedKeys.toHashSet()
            BrandThreadMerger.filterMessagesForMergedBrand(allMsgs, mergedThreadKey, excludedKeys)
        }.map { filtered ->
            if (filtered.isEmpty()) {
                emptyList()
            } else {
                val ids = filtered.map { it.id }
                val attachmentsByMsgId = withContext(Dispatchers.IO) {
                    ids.chunked(500).flatMap { smsDao.getAttachmentsForMessageIds(it) }.groupBy { it.messageId }
                }
                filtered.map { msg ->
                    SmsMessageWithAttachments(
                        message = msg,
                        attachments = attachmentsByMsgId[msg.id].orEmpty()
                    )
                }
            }
        }
    }

    fun observeRemindersForMergedBrand(mergedThreadKey: String): Flow<List<SmsReminderEntity>> {
        val activeRemFlow = observeActiveReminders()
        val allMsgsFlow = smsDao.observeAllNonTrashedMessages()
        return combine(activeRemFlow, allMsgsFlow) { reminders, allMsgs ->
            val memberKeys = com.example.domain.classifier.BrandThreadMerger
                .filterMessagesForMergedBrand(allMsgs, mergedThreadKey)
                .mapTo(HashSet()) { it.threadKey }
            if (memberKeys.isEmpty()) emptyList()
            else reminders.filter { it.threadKey in memberKeys }
        }
    }

    suspend fun setMoneyMessageExcluded(messageId: Long, excluded: Boolean) = withContext(Dispatchers.IO) {
        if (messageId <= 0L) return@withContext
        settingsStore.updateSettings { current ->
            val updated = if (excluded) {
                (current.excludedMoneyMessageIds + messageId).distinct().takeLast(500)
            } else {
                current.excludedMoneyMessageIds.filterNot { it == messageId }
            }
            current.copy(excludedMoneyMessageIds = updated)
        }
    }

    /** "Not a bill": remember [rule] so messages like it never show as bills again. */
    suspend fun addNotABillRule(rule: NotABillRule) = withContext(Dispatchers.IO) {
        if (rule.senderKey.isBlank() || rule.wording.isBlank()) return@withContext
        settingsStore.updateSettings { current ->
            current.copy(notABillRules = NotABillMemory.add(current.notABillRules, rule))
        }
    }

    /** Undo or "Show as a bill again": forget [rule]. */
    suspend fun removeNotABillRule(rule: NotABillRule) = withContext(Dispatchers.IO) {
        settingsStore.updateSettings { current ->
            current.copy(notABillRules = NotABillMemory.remove(current.notABillRules, rule))
        }
    }

    suspend fun togglePinMessageInThread(threadKey: String, messageId: Long): Boolean = withContext(Dispatchers.IO) {
        var nowPinned = false
        settingsStore.updateSettings { current ->
            val existing = current.pinnedMessagesByThread[threadKey].orEmpty()
            val updatedList = if (messageId in existing) {
                nowPinned = false
                existing.filterNot { it == messageId }
            } else {
                nowPinned = true
                // Keep at most 2 pinned messages per thread (most recent pins kept)
                (listOf(messageId) + existing).distinct().take(2)
            }
            val updatedMap = current.pinnedMessagesByThread.toMutableMap()
            if (updatedList.isEmpty()) {
                updatedMap.remove(threadKey)
            } else {
                updatedMap[threadKey] = updatedList
            }
            current.copy(pinnedMessagesByThread = updatedMap)
        }
        nowPinned
    }

    suspend fun setRefundStatusOverride(messageId: Long, status: String?) = withContext(Dispatchers.IO) {
        settingsStore.updateSettings { current ->
            val updated = current.refundStatusOverrides.toMutableMap()
            if (status.isNullOrBlank()) {
                updated.remove(messageId)
            } else {
                updated[messageId] = status
            }
            current.copy(refundStatusOverrides = updated)
        }
    }

    companion object {
        private const val CHAT_LOCK_PIN_FREE_ATTEMPTS = 5
        private const val CHAT_LOCK_PIN_BASE_LOCKOUT_MS = 30_000L
        // The system MMS service can take ~1 minute just to bring up the MMS connection, plus a minute per HTTP
        // attempt: 45 s used to fail sends that were still going, and a Retry then sent the MMS twice.
        const val DEFAULT_MMS_SEND_TIMEOUT_MS = 300_000L
        const val STALE_SENDING_RECOVERY_AGE_MS = 120_000L
    }
}

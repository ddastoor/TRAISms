package com.example.data.db

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

object ScheduledSmsStatus {
    const val PENDING = "PENDING"
    const val SENT = "SENT"
    const val FAILED = "FAILED"
    const val CANCELED = "CANCELED"
}

/**
 * How a scheduled SMS repeats after it is sent (stored as text in `scheduled_messages.repeatRule`).
 * Monthly rules carry their anchor day ("MONTHLY@31") so a message set for the 31st goes out on 31 Jan, 28 Feb,
 * then 31 Mar again instead of drifting to the 28th for the rest of the year.
 */
object ScheduledRepeatRule {
    const val NONE = "NONE"
    const val WEEKLY = "WEEKLY"
    const val MONTHLY = "MONTHLY"
    private const val ANCHOR_SEPARATOR = '@'

    /** NONE / WEEKLY / MONTHLY, ignoring any monthly anchor day. */
    fun kind(raw: String?): String =
        when (raw?.trim()?.uppercase(java.util.Locale.ROOT)?.substringBefore(ANCHOR_SEPARATOR)) {
            WEEKLY -> WEEKLY
            MONTHLY -> MONTHLY
            else -> NONE
        }

    /** The monthly anchor day (1..31) stored with the rule, if any. */
    fun anchorDay(raw: String?): Int? =
        raw?.substringAfter(ANCHOR_SEPARATOR, "")?.trim()?.toIntOrNull()?.takeIf { it in 1..31 }

    /** Canonical stored form of [raw] (unknown text becomes NONE; a valid monthly anchor is kept). */
    fun normalize(raw: String?): String = when (kind(raw)) {
        WEEKLY -> WEEKLY
        MONTHLY -> anchorDay(raw)?.let { "$MONTHLY$ANCHOR_SEPARATOR$it" } ?: MONTHLY
        else -> NONE
    }

    /** The value to store for a new schedule: monthly rules are anchored to the first send's day of month. */
    fun forNewSchedule(
        kind: String?,
        scheduledAtMillis: Long,
        timeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): String = when (kind(kind)) {
        WEEKLY -> WEEKLY
        MONTHLY -> {
            val day = java.util.Calendar.getInstance(timeZone).apply { timeInMillis = scheduledAtMillis }
                .get(java.util.Calendar.DAY_OF_MONTH)
            "$MONTHLY$ANCHOR_SEPARATOR$day"
        }
        else -> NONE
    }

    /**
     * The first occurrence after [afterMillis], stepping from [scheduledAtMillis] by the rule. Missed occurrences
     * (phone off, app killed) are skipped rather than sent in a burst. Monthly uses the stored anchor day (or the
     * scheduled day), clamped to shorter months. Returns null for [NONE].
     */
    fun nextOccurrenceMillis(
        rule: String,
        scheduledAtMillis: Long,
        afterMillis: Long,
        timeZone: java.util.TimeZone = java.util.TimeZone.getDefault()
    ): Long? {
        val ruleKind = kind(rule)
        if (ruleKind == NONE) return null
        val origin = java.util.Calendar.getInstance(timeZone).apply { timeInMillis = scheduledAtMillis }
        val dayOfMonth = anchorDay(rule) ?: origin.get(java.util.Calendar.DAY_OF_MONTH)
        var step = 1
        while (step < MAX_STEPS) {
            val candidate = java.util.Calendar.getInstance(timeZone).apply {
                timeInMillis = scheduledAtMillis
                if (ruleKind == WEEKLY) {
                    add(java.util.Calendar.WEEK_OF_YEAR, step)
                } else {
                    set(java.util.Calendar.DAY_OF_MONTH, 1)
                    add(java.util.Calendar.MONTH, step)
                    set(
                        java.util.Calendar.DAY_OF_MONTH,
                        minOf(dayOfMonth, getActualMaximum(java.util.Calendar.DAY_OF_MONTH))
                    )
                }
            }.timeInMillis
            if (candidate > afterMillis) return candidate
            step++
        }
        return null
    }

    private const val MAX_STEPS = 10_000
}

@Entity(tableName = "pinned_threads")
data class PinnedThreadEntity(
    @PrimaryKey val threadKey: String,
    val pinnedAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "starred_messages",
    indices = [
        Index(value = ["threadKey"]),
        Index(value = ["starredAtMillis"])
    ]
)
data class StarredMessageEntity(
    @PrimaryKey val messageId: Long,
    val threadKey: String,
    val starredAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "scheduled_messages",
    indices = [
        Index(value = ["threadKey"]),
        Index(value = ["status", "scheduledAtMillis"])
    ]
)
data class ScheduledSmsEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val threadKey: String,
    val recipientsJson: String,
    val body: String,
    val subscriptionId: Int = -1,
    val scheduledAtMillis: Long,
    val status: String = ScheduledSmsStatus.PENDING,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val failureReason: String? = null,
    @ColumnInfo(defaultValue = ScheduledRepeatRule.NONE)
    val repeatRule: String = ScheduledRepeatRule.NONE
)

@Dao
interface PinnedThreadDao {
    @Query("SELECT threadKey FROM pinned_threads ORDER BY pinnedAtMillis DESC")
    fun observePinnedThreadKeys(): Flow<List<String>>

    @Query("SELECT threadKey FROM pinned_threads")
    suspend fun getAllPinnedThreadKeys(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM pinned_threads WHERE threadKey = :threadKey)")
    suspend fun isPinned(threadKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun pinThread(entity: PinnedThreadEntity)

    @Query("DELETE FROM pinned_threads WHERE threadKey = :threadKey")
    suspend fun unpinThread(threadKey: String)

    @Query("DELETE FROM pinned_threads")
    suspend fun deleteAllPinnedThreads()
}

@Dao
interface StarredMessageDao {
    @Query("SELECT messageId FROM starred_messages ORDER BY starredAtMillis DESC")
    fun observeStarredMessageIds(): Flow<List<Long>>

    @Query("SELECT messageId FROM starred_messages")
    suspend fun getAllStarredMessageIds(): List<Long>

    @Query("SELECT * FROM starred_messages ORDER BY starredAtMillis DESC")
    fun observeAllStarredRecords(): Flow<List<StarredMessageEntity>>

    @Query("SELECT * FROM starred_messages ORDER BY starredAtMillis DESC")
    suspend fun getAllStarredRecords(): List<StarredMessageEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM starred_messages WHERE messageId = :messageId)")
    suspend fun isStarred(messageId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun starMessage(entity: StarredMessageEntity)

    @Query("DELETE FROM starred_messages WHERE messageId = :messageId")
    suspend fun unstarMessage(messageId: Long)

    @Query("DELETE FROM starred_messages WHERE messageId IN (:messageIds)")
    suspend fun unstarMessagesByIds(messageIds: List<Long>)

    @Query("DELETE FROM starred_messages")
    suspend fun deleteAllStarredMessages()
}

@Dao
interface ScheduledSmsDao {
    @Query("SELECT * FROM scheduled_messages WHERE threadKey = :threadKey AND status = 'PENDING' ORDER BY scheduledAtMillis ASC")
    fun observePendingForThread(threadKey: String): Flow<List<ScheduledSmsEntity>>

    @Query("SELECT * FROM scheduled_messages WHERE status = 'PENDING' ORDER BY scheduledAtMillis ASC")
    fun observeAllPending(): Flow<List<ScheduledSmsEntity>>

    @Query("SELECT * FROM scheduled_messages WHERE status = 'PENDING' ORDER BY scheduledAtMillis ASC")
    suspend fun getAllPending(): List<ScheduledSmsEntity>

    @Query("SELECT * FROM scheduled_messages")
    suspend fun getAll(): List<ScheduledSmsEntity>

    @Query("SELECT * FROM scheduled_messages WHERE status = 'PENDING' AND scheduledAtMillis <= :nowMillis ORDER BY scheduledAtMillis ASC")
    suspend fun getDuePendingMessages(nowMillis: Long): List<ScheduledSmsEntity>

    @Query("SELECT MIN(scheduledAtMillis) FROM scheduled_messages WHERE status = 'PENDING'")
    suspend fun getNextPendingScheduledAtMillis(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ScheduledSmsEntity): Long

    @Query("UPDATE scheduled_messages SET status = :status, failureReason = :failureReason WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, failureReason: String? = null)

    @Query("DELETE FROM scheduled_messages WHERE threadKey = :threadKey")
    suspend fun deleteForThread(threadKey: String)

    @Query("DELETE FROM scheduled_messages WHERE threadKey = :threadKey AND status != 'PENDING'")
    suspend fun deleteNonPendingForThread(threadKey: String)

    @Query("DELETE FROM scheduled_messages WHERE threadKey IN (:threadKeys)")
    suspend fun deleteForThreads(threadKeys: List<String>)

    @Query("DELETE FROM scheduled_messages")
    suspend fun deleteAllScheduledMessages()
}

@Entity(tableName = "sender_nicknames")
data class SenderNicknameEntity(
    @PrimaryKey val senderKey: String,
    val nickname: String,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "muted_threads")
data class MutedThreadEntity(
    @PrimaryKey val threadKey: String,
    val autoMarkRead: Boolean = false,
    val mutedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface SenderNicknameDao {
    @Query("SELECT * FROM sender_nicknames ORDER BY updatedAtMillis DESC")
    fun observeAllNicknames(): Flow<List<SenderNicknameEntity>>

    @Query("SELECT * FROM sender_nicknames")
    suspend fun getAllNicknames(): List<SenderNicknameEntity>

    @Query("SELECT * FROM sender_nicknames WHERE senderKey = :senderKey LIMIT 1")
    suspend fun getNickname(senderKey: String): SenderNicknameEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNickname(entity: SenderNicknameEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNicknames(entities: List<SenderNicknameEntity>)

    @Query("DELETE FROM sender_nicknames WHERE senderKey = :senderKey")
    suspend fun deleteNickname(senderKey: String)

    @Query("DELETE FROM sender_nicknames")
    suspend fun deleteAllNicknames()
}

@Dao
interface MutedThreadDao {
    @Query("SELECT * FROM muted_threads ORDER BY mutedAtMillis DESC")
    fun observeAllMutedThreads(): Flow<List<MutedThreadEntity>>

    @Query("SELECT threadKey FROM muted_threads")
    fun observeMutedThreadKeys(): Flow<List<String>>

    @Query("SELECT * FROM muted_threads")
    suspend fun getAllMutedThreads(): List<MutedThreadEntity>

    @Query("SELECT * FROM muted_threads WHERE threadKey = :threadKey LIMIT 1")
    suspend fun getMutedThread(threadKey: String): MutedThreadEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM muted_threads WHERE threadKey = :threadKey)")
    suspend fun isMuted(threadKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun muteThread(entity: MutedThreadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun muteThreads(entities: List<MutedThreadEntity>)

    @Query("DELETE FROM muted_threads WHERE threadKey = :threadKey")
    suspend fun unmuteThread(threadKey: String)

    @Query("DELETE FROM muted_threads")
    suspend fun deleteAllMutedThreads()
}

object SmsReminderStatus {
    const val PENDING = "PENDING"
    const val COMPLETED = "COMPLETED"
    const val DISMISSED = "DISMISSED"
}

@Entity(
    tableName = "sms_reminders",
    indices = [
        Index(value = ["messageId"], unique = true),
        Index(value = ["threadKey"]),
        Index(value = ["status", "remindAtMillis"])
    ]
)
data class SmsReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val messageId: Long,
    val threadKey: String,
    val senderDisplay: String,
    val messageSnippet: String,
    val noteText: String = "",
    val remindAtMillis: Long,
    val status: String = SmsReminderStatus.PENDING,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface SmsReminderDao {
    @Query(
        """
        SELECT * FROM sms_reminders
        WHERE status = 'PENDING'
          AND messageId IN (SELECT id FROM sms_messages WHERE isTrashed = 0)
        ORDER BY remindAtMillis ASC
        """
    )
    fun observeActivePendingReminders(): Flow<List<SmsReminderEntity>>

    @Query(
        """
        SELECT * FROM sms_reminders
        WHERE threadKey = :threadKey
          AND status = 'PENDING'
          AND messageId IN (SELECT id FROM sms_messages WHERE isTrashed = 0)
        ORDER BY remindAtMillis ASC
        """
    )
    fun observeActivePendingRemindersForThread(threadKey: String): Flow<List<SmsReminderEntity>>

    @Query(
        """
        SELECT * FROM sms_reminders
        WHERE status = 'PENDING'
          AND messageId IN (SELECT id FROM sms_messages WHERE isTrashed = 0)
        ORDER BY remindAtMillis ASC
        """
    )
    suspend fun getActivePendingReminders(): List<SmsReminderEntity>

    @Query("SELECT * FROM sms_reminders WHERE status = 'PENDING' ORDER BY remindAtMillis ASC")
    suspend fun getAllPendingIncludingTrashed(): List<SmsReminderEntity>

    @Query("SELECT * FROM sms_reminders WHERE messageId IN (:messageIds) AND status = 'PENDING'")
    suspend fun getPendingRemindersByMessageIds(messageIds: List<Long>): List<SmsReminderEntity>

    @Query("SELECT * FROM sms_reminders WHERE messageId = :messageId LIMIT 1")
    suspend fun getByMessageId(messageId: Long): SmsReminderEntity?

    @Query("SELECT * FROM sms_reminders WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): SmsReminderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SmsReminderEntity): Long

    @Query("UPDATE sms_reminders SET status = :status, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, updatedAtMillis: Long)

    @Query(
        """
        UPDATE sms_reminders
        SET remindAtMillis = :remindAtMillis, status = :status, updatedAtMillis = :updatedAtMillis
        WHERE id = :id
        """
    )
    suspend fun updateRemindAt(id: Long, remindAtMillis: Long, status: String, updatedAtMillis: Long)

    @Query("DELETE FROM sms_reminders WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sms_reminders WHERE messageId = :messageId")
    suspend fun deleteByMessageId(messageId: Long)

    @Query("DELETE FROM sms_reminders WHERE messageId IN (:messageIds)")
    suspend fun deleteByMessageIds(messageIds: List<Long>)

    @Query("DELETE FROM sms_reminders WHERE threadKey = :threadKey")
    suspend fun deleteForThread(threadKey: String)

    @Query("DELETE FROM sms_reminders WHERE threadKey IN (:threadKeys)")
    suspend fun deleteForThreads(threadKeys: List<String>)

    @Query("DELETE FROM sms_reminders")
    suspend fun deleteAllReminders()
}

object BillPaymentStatus {
    const val PAID = "PAID"
    const val UNPAID = "UNPAID"
}

@Entity(
    tableName = "bill_payment_states",
    indices = [
        Index(value = ["threadKey"]),
        Index(value = ["updatedAtMillis"])
    ]
)
data class BillPaymentStateEntity(
    @PrimaryKey val messageId: Long,
    val threadKey: String,
    val status: String = BillPaymentStatus.PAID,
    val paidAtMillis: Long? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface BillPaymentStateDao {
    @Query("SELECT * FROM bill_payment_states ORDER BY updatedAtMillis DESC")
    fun observeAllStates(): Flow<List<BillPaymentStateEntity>>

    @Query("SELECT * FROM bill_payment_states")
    suspend fun getAllStates(): List<BillPaymentStateEntity>

    @Query("SELECT * FROM bill_payment_states WHERE messageId = :messageId LIMIT 1")
    suspend fun getByMessageId(messageId: Long): BillPaymentStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: BillPaymentStateEntity)

    @Query("DELETE FROM bill_payment_states WHERE messageId = :messageId")
    suspend fun deleteByMessageId(messageId: Long)

    @Query("DELETE FROM bill_payment_states WHERE messageId IN (:messageIds)")
    suspend fun deleteByMessageIds(messageIds: List<Long>)

    @Query("DELETE FROM bill_payment_states WHERE threadKey = :threadKey")
    suspend fun deleteForThread(threadKey: String)

    @Query("DELETE FROM bill_payment_states WHERE threadKey IN (:threadKeys)")
    suspend fun deleteForThreads(threadKeys: List<String>)

    @Query("DELETE FROM bill_payment_states")
    suspend fun deleteAllStates()
}

object ParcelDeliveryStatus {
    const val DELIVERED = "DELIVERED"
    const val ACTIVE = "ACTIVE"
}

@Entity(
    tableName = "parcel_delivery_states",
    indices = [
        Index(value = ["threadKey"]),
        Index(value = ["updatedAtMillis"])
    ]
)
data class ParcelDeliveryStateEntity(
    @PrimaryKey val messageId: Long,
    val threadKey: String,
    val status: String = ParcelDeliveryStatus.DELIVERED,
    val deliveredAtMillis: Long? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface ParcelDeliveryStateDao {
    @Query("SELECT * FROM parcel_delivery_states ORDER BY updatedAtMillis DESC")
    fun observeAllStates(): Flow<List<ParcelDeliveryStateEntity>>

    @Query("SELECT * FROM parcel_delivery_states")
    suspend fun getAllStates(): List<ParcelDeliveryStateEntity>

    @Query("SELECT * FROM parcel_delivery_states WHERE messageId = :messageId LIMIT 1")
    suspend fun getByMessageId(messageId: Long): ParcelDeliveryStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ParcelDeliveryStateEntity)

    @Query("DELETE FROM parcel_delivery_states WHERE messageId = :messageId")
    suspend fun deleteByMessageId(messageId: Long)

    @Query("DELETE FROM parcel_delivery_states WHERE messageId IN (:messageIds)")
    suspend fun deleteByMessageIds(messageIds: List<Long>)

    @Query("DELETE FROM parcel_delivery_states WHERE threadKey = :threadKey")
    suspend fun deleteForThread(threadKey: String)

    @Query("DELETE FROM parcel_delivery_states WHERE threadKey IN (:threadKeys)")
    suspend fun deleteForThreads(threadKeys: List<String>)

    @Query("DELETE FROM parcel_delivery_states")
    suspend fun deleteAllStates()
}

object AutomationRuleAction {
    const val STAR = "STAR"
    const val CREATE_REMINDER = "CREATE_REMINDER"
    const val MOVE_TO_TRASH = "MOVE_TO_TRASH"
    const val ARCHIVE = "ARCHIVE"
    const val MARK_READ = "MARK_READ"
    const val MOVE_CATEGORY = "MOVE_CATEGORY"
}

@Entity(
    tableName = "automation_rules",
    indices = [
        Index(value = ["enabled"]),
        Index(value = ["updatedAtMillis"])
    ]
)
data class AutomationRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val enabled: Boolean = true,
    val senderContains: String = "",
    val bodyContains: String = "",
    val categoryFilter: String? = null,
    val minAmountInr: Double? = null,
    val actionType: String = AutomationRuleAction.STAR,
    val targetCategory: String? = null,
    val reminderDelayHours: Int = 4,
    val matchCount: Int = 0,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface AutomationRuleDao {
    @Query("SELECT * FROM automation_rules ORDER BY enabled DESC, updatedAtMillis DESC, id DESC")
    fun observeAllRules(): Flow<List<AutomationRuleEntity>>

    @Query("SELECT * FROM automation_rules ORDER BY id ASC")
    suspend fun getAllRules(): List<AutomationRuleEntity>

    @Query("SELECT * FROM automation_rules WHERE enabled = 1 ORDER BY id ASC")
    suspend fun getEnabledRules(): List<AutomationRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: AutomationRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<AutomationRuleEntity>)

    @Query("UPDATE automation_rules SET enabled = :enabled, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    suspend fun setEnabled(id: Long, enabled: Boolean, updatedAtMillis: Long)

    @Query("UPDATE automation_rules SET matchCount = matchCount + 1, updatedAtMillis = :updatedAtMillis WHERE id = :id")
    suspend fun incrementMatchCount(id: Long, updatedAtMillis: Long)

    @Query("DELETE FROM automation_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM automation_rules")
    suspend fun deleteAllRules()
}

@Entity(
    tableName = "locked_threads",
    indices = [Index(value = ["lockedAtMillis"])]
)
data class LockedThreadEntity(
    @PrimaryKey val threadKey: String,
    val lockedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface LockedThreadDao {
    @Query("SELECT * FROM locked_threads ORDER BY lockedAtMillis DESC")
    fun observeAllLockedThreads(): Flow<List<LockedThreadEntity>>

    @Query("SELECT threadKey FROM locked_threads")
    fun observeLockedThreadKeys(): Flow<List<String>>

    @Query("SELECT * FROM locked_threads ORDER BY lockedAtMillis DESC")
    suspend fun getAllLockedThreads(): List<LockedThreadEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM locked_threads WHERE threadKey = :threadKey)")
    suspend fun isThreadLocked(threadKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun lockThread(entity: LockedThreadEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun lockThreads(entities: List<LockedThreadEntity>)

    @Query("DELETE FROM locked_threads WHERE threadKey = :threadKey")
    suspend fun unlockThread(threadKey: String)

    @Query("DELETE FROM locked_threads")
    suspend fun deleteAllLockedThreads()
}

@Entity(
    tableName = "blocked_senders",
    indices = [Index(value = ["blockedAtMillis"])]
)
data class BlockedSenderEntity(
    @PrimaryKey val threadKey: String,
    val rawAddress: String,
    val displayName: String? = null,
    val reason: String? = null,
    val blockedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface BlockedSenderDao {
    @Query("SELECT * FROM blocked_senders ORDER BY blockedAtMillis DESC")
    fun observeAllBlockedSenders(): Flow<List<BlockedSenderEntity>>

    @Query("SELECT threadKey FROM blocked_senders")
    fun observeBlockedThreadKeys(): Flow<List<String>>

    @Query("SELECT * FROM blocked_senders ORDER BY blockedAtMillis DESC")
    suspend fun getAllBlockedSenders(): List<BlockedSenderEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM blocked_senders WHERE threadKey = :threadKey)")
    suspend fun isSenderBlocked(threadKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun blockSender(entity: BlockedSenderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun blockSenders(entities: List<BlockedSenderEntity>)

    @Query("DELETE FROM blocked_senders WHERE threadKey = :threadKey")
    suspend fun unblockSender(threadKey: String)

    @Query("DELETE FROM blocked_senders")
    suspend fun deleteAllBlockedSenders()
}

@Entity(
    tableName = "vip_senders",
    indices = [Index(value = ["addedAtMillis"])]
)
data class VipSenderEntity(
    @PrimaryKey val threadKey: String,
    val displayName: String? = null,
    val addedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface VipSenderDao {
    @Query("SELECT * FROM vip_senders ORDER BY addedAtMillis DESC")
    fun observeAllVipSenders(): Flow<List<VipSenderEntity>>

    @Query("SELECT threadKey FROM vip_senders")
    fun observeVipThreadKeys(): Flow<List<String>>

    @Query("SELECT * FROM vip_senders ORDER BY addedAtMillis DESC")
    suspend fun getAllVipSenders(): List<VipSenderEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM vip_senders WHERE threadKey = :threadKey)")
    suspend fun isVipSender(threadKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVip(entity: VipSenderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAllVips(entities: List<VipSenderEntity>)

    @Query("DELETE FROM vip_senders WHERE threadKey = :threadKey")
    suspend fun removeVip(threadKey: String)

    @Query("DELETE FROM vip_senders")
    suspend fun deleteAllVipSenders()
}

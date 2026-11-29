package com.example.data.db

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
    val failureReason: String? = null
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

    @Query("SELECT * FROM scheduled_messages WHERE status = 'PENDING' AND scheduledAtMillis <= :nowMillis ORDER BY scheduledAtMillis ASC")
    suspend fun getDuePendingMessages(nowMillis: Long): List<ScheduledSmsEntity>

    @Query("SELECT MIN(scheduledAtMillis) FROM scheduled_messages WHERE status = 'PENDING'")
    suspend fun getNextPendingScheduledAtMillis(): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: ScheduledSmsEntity): Long

    @Query("UPDATE scheduled_messages SET status = :status, failureReason = :failureReason WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, failureReason: String? = null)

    @Query("DELETE FROM scheduled_messages")
    suspend fun deleteAllScheduledMessages()
}

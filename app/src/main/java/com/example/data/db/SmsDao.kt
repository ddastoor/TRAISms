package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsDao {

    @Query(
        """
        SELECT 
            m.id AS latestMessageId,
            m.threadKey AS threadKey,
            m.rawAddress AS rawAddress,
            m.contactName AS contactName,
            m.body AS latestBody,
            m.timestampMillis AS latestTimestampMillis,
            m.category AS category,
            m.extractedOtp AS extractedOtp,
            m.isArchived AS isArchived,
            agg.unreadCount AS unreadCount,
            agg.messageCount AS messageCount,
            m.classificationSource AS classificationSource,
            m.transportType AS transportType,
            m.deliveryStatus AS deliveryStatus,
            EXISTS(SELECT 1 FROM mms_attachments att WHERE att.messageId = m.id) AS hasAttachments,
            m.mmsSubject AS mmsSubject,
            m.groupRecipientsJson AS groupRecipientsJson,
            0 AS isPinned
        FROM sms_messages m
        INNER JOIN (
            SELECT 
                threadKey,
                SUM(CASE WHEN isRead = 0 AND isIncoming = 1 THEN 1 ELSE 0 END) AS unreadCount,
                COUNT(*) AS messageCount
            FROM sms_messages
            WHERE isArchived = 0 AND isTrashed = 0 AND category = :category AND isHiddenReaction = 0
            GROUP BY threadKey
        ) agg ON m.threadKey = agg.threadKey
        WHERE m.isArchived = 0 AND m.isTrashed = 0 AND m.category = :category AND m.isHiddenReaction = 0
          AND m.id = (
              SELECT m2.id FROM sms_messages m2
              WHERE m2.threadKey = m.threadKey
                AND m2.isArchived = 0
                AND m2.isTrashed = 0
                AND m2.category = :category
                AND m2.isHiddenReaction = 0
              ORDER BY m2.timestampMillis DESC, m2.id DESC
              LIMIT 1
          )
        ORDER BY m.timestampMillis DESC, m.id DESC
        """
    )
    fun observeCategoryThreads(category: SmsCategory): Flow<List<ThreadSummary>>

    @Query(
        """
        SELECT 
            m.id AS latestMessageId,
            m.threadKey AS threadKey,
            m.rawAddress AS rawAddress,
            m.contactName AS contactName,
            m.body AS latestBody,
            m.timestampMillis AS latestTimestampMillis,
            m.category AS category,
            m.extractedOtp AS extractedOtp,
            m.isArchived AS isArchived,
            agg.unreadCount AS unreadCount,
            agg.messageCount AS messageCount,
            m.classificationSource AS classificationSource,
            m.transportType AS transportType,
            m.deliveryStatus AS deliveryStatus,
            EXISTS(SELECT 1 FROM mms_attachments att WHERE att.messageId = m.id) AS hasAttachments,
            m.mmsSubject AS mmsSubject,
            m.groupRecipientsJson AS groupRecipientsJson,
            0 AS isPinned
        FROM sms_messages m
        INNER JOIN (
            SELECT 
                threadKey,
                COUNT(*) AS unreadCount,
                (SELECT COUNT(*) FROM sms_messages all_m WHERE all_m.threadKey = sms_messages.threadKey AND all_m.isArchived = 0 AND all_m.isTrashed = 0 AND all_m.category = :category AND all_m.isHiddenReaction = 0) AS messageCount
            FROM sms_messages
            WHERE isArchived = 0 AND isTrashed = 0 AND category = :category AND isRead = 0 AND isIncoming = 1 AND isHiddenReaction = 0
            GROUP BY threadKey
        ) agg ON m.threadKey = agg.threadKey
        WHERE m.isArchived = 0 AND m.isTrashed = 0 AND m.category = :category AND m.isRead = 0 AND m.isIncoming = 1 AND m.isHiddenReaction = 0
          AND m.id = (
              SELECT m2.id FROM sms_messages m2
              WHERE m2.threadKey = m.threadKey
                AND m2.isArchived = 0
                AND m2.isTrashed = 0
                AND m2.category = :category
                AND m2.isRead = 0
                AND m2.isIncoming = 1
                AND m2.isHiddenReaction = 0
              ORDER BY m2.timestampMillis DESC, m2.id DESC
              LIMIT 1
          )
        ORDER BY m.timestampMillis DESC, m.id DESC
        """
    )
    fun observeUnreadCategoryThreads(category: SmsCategory): Flow<List<ThreadSummary>>

    @Query(
        """
        SELECT 
            m.id AS latestMessageId,
            m.threadKey AS threadKey,
            m.rawAddress AS rawAddress,
            m.contactName AS contactName,
            m.body AS latestBody,
            m.timestampMillis AS latestTimestampMillis,
            m.category AS category,
            m.extractedOtp AS extractedOtp,
            m.isArchived AS isArchived,
            agg.unreadCount AS unreadCount,
            agg.messageCount AS messageCount,
            m.classificationSource AS classificationSource,
            m.transportType AS transportType,
            m.deliveryStatus AS deliveryStatus,
            EXISTS(SELECT 1 FROM mms_attachments att WHERE att.messageId = m.id) AS hasAttachments,
            m.mmsSubject AS mmsSubject,
            m.groupRecipientsJson AS groupRecipientsJson,
            0 AS isPinned
        FROM sms_messages m
        INNER JOIN (
            SELECT 
                threadKey,
                SUM(CASE WHEN isRead = 0 AND isIncoming = 1 THEN 1 ELSE 0 END) AS unreadCount,
                COUNT(*) AS messageCount
            FROM sms_messages
            WHERE isArchived = 0 AND isTrashed = 0 AND isHiddenReaction = 0 AND (
                rawAddress LIKE '%' || :query || '%' ESCAPE '\' OR
                (:query != '' AND INSTR(LOWER(REPLACE(REPLACE(rawAddress, '_', ' '), '-', ' ')), LOWER(:query)) > 0) OR
                IFNULL(contactName, '') LIKE '%' || :query || '%' ESCAPE '\' OR
                body LIKE '%' || :query || '%' ESCAPE '\' OR
                IFNULL(mmsSubject, '') LIKE '%' || :query || '%' ESCAPE '\' OR
                IFNULL(extractedOtp, '') LIKE '%' || :query || '%' ESCAPE '\'
            )
            GROUP BY threadKey
        ) agg ON m.threadKey = agg.threadKey
        WHERE m.isArchived = 0 AND m.isTrashed = 0 AND m.isHiddenReaction = 0
          AND m.id = (
              SELECT m2.id FROM sms_messages m2
              WHERE m2.threadKey = m.threadKey
                AND m2.isArchived = 0
                AND m2.isTrashed = 0
                AND m2.isHiddenReaction = 0
                AND (
                    m2.rawAddress LIKE '%' || :query || '%' ESCAPE '\' OR
                    (:query != '' AND INSTR(LOWER(REPLACE(REPLACE(m2.rawAddress, '_', ' '), '-', ' ')), LOWER(:query)) > 0) OR
                    IFNULL(m2.contactName, '') LIKE '%' || :query || '%' ESCAPE '\' OR
                    m2.body LIKE '%' || :query || '%' ESCAPE '\' OR
                    IFNULL(m2.mmsSubject, '') LIKE '%' || :query || '%' ESCAPE '\' OR
                    IFNULL(m2.extractedOtp, '') LIKE '%' || :query || '%' ESCAPE '\'
                )
              ORDER BY m2.timestampMillis DESC, m2.id DESC
              LIMIT 1
          )
        ORDER BY m.timestampMillis DESC, m.id DESC
        """
    )
    fun searchActiveThreads(query: String): Flow<List<ThreadSummary>>

    @Query(
        """
        SELECT 
            m.id AS latestMessageId,
            m.threadKey AS threadKey,
            m.rawAddress AS rawAddress,
            m.contactName AS contactName,
            m.body AS latestBody,
            m.timestampMillis AS latestTimestampMillis,
            m.category AS category,
            m.extractedOtp AS extractedOtp,
            m.isArchived AS isArchived,
            agg.unreadCount AS unreadCount,
            agg.messageCount AS messageCount,
            m.classificationSource AS classificationSource,
            m.transportType AS transportType,
            m.deliveryStatus AS deliveryStatus,
            EXISTS(SELECT 1 FROM mms_attachments att WHERE att.messageId = m.id) AS hasAttachments,
            m.mmsSubject AS mmsSubject,
            m.groupRecipientsJson AS groupRecipientsJson,
            0 AS isPinned
        FROM sms_messages m
        INNER JOIN (
            SELECT 
                threadKey,
                SUM(CASE WHEN isRead = 0 AND isIncoming = 1 THEN 1 ELSE 0 END) AS unreadCount,
                COUNT(*) AS messageCount
            FROM sms_messages
            WHERE isArchived = 1 AND isTrashed = 0 AND isHiddenReaction = 0
            GROUP BY threadKey
        ) agg ON m.threadKey = agg.threadKey
        WHERE m.isArchived = 1 AND m.isTrashed = 0 AND m.isHiddenReaction = 0
          AND m.id = (
              SELECT m2.id FROM sms_messages m2
              WHERE m2.threadKey = m.threadKey
                AND m2.isArchived = 1
                AND m2.isTrashed = 0
                AND m2.isHiddenReaction = 0
              ORDER BY m2.timestampMillis DESC, m2.id DESC
              LIMIT 1
          )
        ORDER BY m.timestampMillis DESC, m.id DESC
        """
    )
    fun observeArchivedThreads(): Flow<List<ThreadSummary>>

    @Query(
        """
        SELECT 
            category AS category,
            SUM(CASE WHEN isRead = 0 AND isIncoming = 1 THEN 1 ELSE 0 END) AS unreadCount,
            COUNT(*) AS totalCount
        FROM sms_messages
        WHERE isArchived = 0 AND isTrashed = 0 AND isHiddenReaction = 0
        GROUP BY category
        """
    )
    fun observeCategoryCounts(): Flow<List<CategoryUnreadCount>>

    @Query(
        """
        SELECT COUNT(*) FROM sms_messages
        WHERE isArchived = 1
          AND isTrashed = 0
          AND isHiddenReaction = 0
          AND threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND threadKey NOT IN (SELECT threadKey FROM blocked_senders)
        """
    )
    fun observeArchivedMessageCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_messages WHERE isTrashed = 0 AND isHiddenReaction = 0")
    fun observeTotalMessageCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_messages WHERE isTrashed = 0 AND isHiddenReaction = 0")
    suspend fun getTotalMessageCount(): Int

    @Query("SELECT * FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0 AND isHiddenReaction = 0 ORDER BY timestampMillis ASC, id ASC")
    fun observeThreadMessages(threadKey: String): Flow<List<SmsMessageEntity>>

    @Transaction
    @Query("SELECT * FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0 AND isHiddenReaction = 0 ORDER BY timestampMillis ASC, id ASC")
    fun observeThreadMessagesWithAttachments(threadKey: String): Flow<List<SmsMessageWithAttachments>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAttachments(attachments: List<MmsAttachmentEntity>)

    @Query("SELECT * FROM mms_attachments WHERE messageId = :messageId ORDER BY partIndex ASC, id ASC")
    suspend fun getAttachmentsForMessage(messageId: Long): List<MmsAttachmentEntity>

    @Query("SELECT * FROM mms_attachments WHERE messageId IN (:messageIds) ORDER BY partIndex ASC, id ASC")
    suspend fun getAttachmentsForMessageIds(messageIds: List<Long>): List<MmsAttachmentEntity>

    @Query("SELECT * FROM sms_messages WHERE id = :id LIMIT 1")
    suspend fun getMessageById(id: Long): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE mmsTransactionId = :transactionId LIMIT 1")
    suspend fun getMessageByTransactionId(transactionId: String): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE mmsContentLocation = :contentLocation LIMIT 1")
    suspend fun getMessageByContentLocation(contentLocation: String): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0 AND isHiddenReaction = 0 ORDER BY timestampMillis DESC, id DESC")
    suspend fun getMessagesInThreadSnapshot(threadKey: String): List<SmsMessageEntity>

    @Query("SELECT * FROM sms_messages ORDER BY timestampMillis ASC, id ASC")
    suspend fun getAllMessagesSnapshot(): List<SmsMessageEntity>

    @Query("SELECT systemSmsId FROM sms_messages WHERE systemSmsId IS NOT NULL")
    suspend fun getImportedSystemSmsIds(): List<Long>

    @Query("SELECT systemMmsId FROM sms_messages WHERE systemMmsId IS NOT NULL")
    suspend fun getImportedSystemMmsIds(): List<Long>

    @Query("SELECT systemMmsId FROM sms_messages WHERE threadKey = :threadKey AND systemMmsId IS NOT NULL")
    suspend fun getSystemMmsIdsForThread(threadKey: String): List<Long>

    @Query("SELECT systemMmsId FROM sms_messages WHERE threadKey IN (:threadKeys) AND systemMmsId IS NOT NULL")
    suspend fun getSystemMmsIdsForThreads(threadKeys: List<String>): List<Long>

    @Query("SELECT systemMmsId FROM sms_messages WHERE category = :category AND isArchived = 0 AND systemMmsId IS NOT NULL")
    suspend fun getSystemMmsIdsInActiveCategory(category: SmsCategory): List<Long>

    @Query("SELECT systemMmsId FROM sms_messages WHERE id = :id AND systemMmsId IS NOT NULL")
    suspend fun getSystemMmsIdForMessage(id: Long): Long?

    @Query("SELECT systemMmsId FROM sms_messages WHERE systemMmsId IS NOT NULL")
    suspend fun getAllSystemMmsIds(): List<Long>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM sms_messages 
            WHERE threadKey = :threadKey 
              AND timestampMillis = :timestampMillis 
              AND bodySha256 = :bodySha256
        )
        """
    )
    suspend fun existsDuplicate(threadKey: String, timestampMillis: Long, bodySha256: String): Boolean

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM sms_messages
            WHERE threadKey = :threadKey
              AND timestampMillis = :timestampMillis
              AND bodySha256 = :bodySha256
              AND systemMmsId IS NULL
        )
        """
    )
    suspend fun existsDuplicateForSync(threadKey: String, timestampMillis: Long, bodySha256: String): Boolean

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE systemMmsId IS NOT NULL
          AND isTrashed = 0
          AND (
              deliveryStatus = 'PENDING_DOWNLOAD'
              OR rawAddress IN ('UNKNOWN', 'UNKNOWN_SENDER', 'MMS-GATEWAY')
              OR (
                  body IN ('MMS message', '📎 Attachment')
                  AND NOT EXISTS (
                      SELECT 1 FROM mms_attachments a WHERE a.messageId = sms_messages.id
                  )
              )
          )
        """
    )
    suspend fun getIncompleteSystemMmsRows(): List<SmsMessageEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM sms_messages WHERE threadKey = :threadKey AND isArchived = 1 AND isTrashed = 0)")
    suspend fun isThreadCurrentlyArchived(threadKey: String): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: SmsMessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessages(messages: List<SmsMessageEntity>)

    @Update
    suspend fun updateMessage(message: SmsMessageEntity)

    @Update
    suspend fun updateMessages(messages: List<SmsMessageEntity>)

    /**
     * Updates only the classification columns of one row. Background passes (re-categorization, contact
     * backfill) must use this instead of writing back a stale full-row snapshot, which would revert concurrent
     * user changes such as read/trash/archive state or delivery status.
     */
    @Query(
        """
        UPDATE sms_messages
        SET contactName = :contactName, category = :category, extractedOtp = :extractedOtp,
            confidenceScore = :confidenceScore, classificationSource = :classificationSource
        WHERE id = :id
        """
    )
    suspend fun updateClassificationFields(
        id: Long,
        contactName: String?,
        category: SmsCategory,
        extractedOtp: String?,
        confidenceScore: Float,
        classificationSource: String
    )

    @Query("UPDATE sms_messages SET deliveryStatus = :status WHERE id = :id")
    suspend fun updateDeliveryStatus(id: Long, status: String)

    @Query("UPDATE sms_messages SET reactionsJson = :reactionsJson WHERE id = :id")
    suspend fun updateReactionsJson(id: Long, reactionsJson: String?)

    @Query("UPDATE sms_messages SET isRead = 1 WHERE threadKey = :threadKey AND isRead = 0 AND isTrashed = 0")
    suspend fun markThreadRead(threadKey: String)

    @Query("UPDATE sms_messages SET isRead = 1 WHERE id = :id")
    suspend fun markMessageReadById(id: Long)

    @Query("UPDATE sms_messages SET isRead = 1 WHERE id IN (:ids) AND isTrashed = 0")
    suspend fun markMessagesReadByIds(ids: List<Long>): Int

    @Query("UPDATE sms_messages SET isRead = 0 WHERE id = :id AND isIncoming = 1 AND isTrashed = 0")
    suspend fun markMessageUnreadById(id: Long): Int

    @Query("UPDATE sms_messages SET isRead = 0 WHERE id IN (:ids) AND isIncoming = 1 AND isTrashed = 0")
    suspend fun markMessagesUnreadByIds(ids: List<Long>): Int

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE threadKey = :threadKey
          AND isIncoming = 1
          AND isTrashed = 0
          AND isHiddenReaction = 0
        ORDER BY timestampMillis DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestIncomingMessageForThread(threadKey: String): SmsMessageEntity?

    @Query(
        """
        SELECT m.* FROM sms_messages m
        WHERE m.category = :category
          AND m.isArchived = 0
          AND m.isTrashed = 0
          AND m.isIncoming = 1
          AND m.isHiddenReaction = 0
          AND m.threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND m.threadKey NOT IN (SELECT threadKey FROM blocked_senders)
          AND NOT EXISTS (
              SELECT 1 FROM sms_messages m2
              WHERE m2.threadKey = m.threadKey
                AND m2.category = :category
                AND m2.isArchived = 0
                AND m2.isTrashed = 0
                AND m2.isIncoming = 1
                AND m2.isHiddenReaction = 0
                AND (m2.timestampMillis > m.timestampMillis
                     OR (m2.timestampMillis = m.timestampMillis AND m2.id > m.id))
          )
        """
    )
    suspend fun getLatestIncomingMessagesInActiveCategory(category: SmsCategory): List<SmsMessageEntity>

    // Auto-delete never touches starred, archived or locked messages, pinned chats, or a message with a pending reminder.
    @Query("SELECT id FROM sms_messages WHERE category = :category AND isArchived = 0 AND isTrashed = 0 AND timestampMillis < :cutoffMillis AND id NOT IN (SELECT messageId FROM starred_messages) AND threadKey NOT IN (SELECT threadKey FROM locked_threads) AND threadKey NOT IN (SELECT threadKey FROM pinned_threads) AND id NOT IN (SELECT messageId FROM sms_reminders WHERE status = 'PENDING')")
    suspend fun getExpiredActiveUnstarredIdsByCategory(category: SmsCategory, cutoffMillis: Long): List<Long>

    /** Storage cleanup: conversations ranked by the size of their (non-trashed) MMS attachments. */
    @Query(
        """
        SELECT m.threadKey AS threadKey, SUM(a.sizeBytes) AS totalBytes, COUNT(a.id) AS attachmentCount
        FROM mms_attachments a
        INNER JOIN sms_messages m ON a.messageId = m.id
        WHERE m.isTrashed = 0
        GROUP BY m.threadKey
        ORDER BY totalBytes DESC
        LIMIT :limit
        """
    )
    suspend fun getAttachmentBytesByThread(limit: Int): List<ThreadAttachmentBytes>

    @Query(
        "SELECT * FROM sms_messages WHERE isIncoming = 1 AND extractedOtp IS NOT NULL AND isTrashed = 0 " +
            "AND timestampMillis >= :sinceMillis ORDER BY timestampMillis DESC LIMIT 20"
    )
    suspend fun getRecentIncomingOtpMessages(sinceMillis: Long): List<SmsMessageEntity>

    /** Noisy-sender cleanup: senders ranked by how many messages of [category] they sent since [sinceMillis]. */
    @Query(
        """
        SELECT threadKey AS threadKey, MAX(rawAddress) AS rawAddress, COUNT(*) AS messageCount
        FROM sms_messages
        WHERE category = :category AND isIncoming = 1 AND isTrashed = 0 AND timestampMillis >= :sinceMillis
        GROUP BY threadKey
        ORDER BY messageCount DESC
        LIMIT :limit
        """
    )
    suspend fun getTopSendersInCategory(category: SmsCategory, sinceMillis: Long, limit: Int): List<SenderMessageCount>

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 0 AND timestampMillis >= :sinceMillis ORDER BY timestampMillis DESC")
    suspend fun getNonTrashedMessagesSince(sinceMillis: Long): List<SmsMessageEntity>

    @Query("SELECT * FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0 ORDER BY timestampMillis DESC LIMIT 1")
    suspend fun getLatestMessageForThread(threadKey: String): SmsMessageEntity?

    @Query("UPDATE sms_messages SET isArchived = :archived WHERE threadKey = :threadKey AND isTrashed = 0")
    suspend fun setThreadArchived(threadKey: String, archived: Boolean)

    @Query("UPDATE sms_messages SET isArchived = :archived WHERE threadKey IN (:threadKeys) AND isTrashed = 0")
    suspend fun setThreadsArchived(threadKeys: List<String>, archived: Boolean)

    @Query(
        """
        UPDATE sms_messages 
        SET category = :category, classificationSource = :source, confidenceScore = 1.0 
        WHERE threadKey = :threadKey AND isTrashed = 0
        """
    )
    suspend fun updateCategoryForThread(threadKey: String, category: SmsCategory, source: String)

    @Query("SELECT systemSmsId FROM sms_messages WHERE id = :id AND systemSmsId IS NOT NULL")
    suspend fun getSystemIdForMessage(id: Long): Long?

    @Query("SELECT id FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0 AND isHiddenReaction = 0 ORDER BY timestampMillis DESC, id DESC LIMIT 1")
    suspend fun getLatestMessageIdForThread(threadKey: String): Long?

    @Query("DELETE FROM mms_attachments WHERE messageId = :messageId")
    suspend fun deleteAttachmentsForMessage(messageId: Long)

    @Query("DELETE FROM mms_attachments WHERE messageId IN (SELECT id FROM sms_messages WHERE threadKey = :threadKey)")
    suspend fun deleteAttachmentsForThread(threadKey: String)

    @Query("DELETE FROM mms_attachments WHERE messageId IN (SELECT id FROM sms_messages WHERE threadKey IN (:threadKeys))")
    suspend fun deleteAttachmentsForThreads(threadKeys: List<String>)

    @Query("DELETE FROM mms_attachments WHERE messageId IN (SELECT id FROM sms_messages WHERE category = :category AND isArchived = 0)")
    suspend fun deleteAttachmentsInActiveCategory(category: SmsCategory)

    @Query("DELETE FROM mms_attachments")
    suspend fun deleteAllAttachments()

    @Query("DELETE FROM sms_messages WHERE id = :id")
    suspend fun deleteMessageById(id: Long)

    @Query("SELECT systemSmsId FROM sms_messages WHERE threadKey = :threadKey AND systemSmsId IS NOT NULL")
    suspend fun getSystemIdsForThread(threadKey: String): List<Long>

    @Query("DELETE FROM sms_messages WHERE threadKey = :threadKey")
    suspend fun deleteThread(threadKey: String)

    @Query("SELECT systemSmsId FROM sms_messages WHERE threadKey IN (:threadKeys) AND systemSmsId IS NOT NULL")
    suspend fun getSystemIdsForThreads(threadKeys: List<String>): List<Long>

    @Query("DELETE FROM sms_messages WHERE threadKey IN (:threadKeys)")
    suspend fun deleteThreads(threadKeys: List<String>)

    @Query(
        """
        SELECT COUNT(*) FROM sms_messages
        WHERE category = :category
          AND isArchived = 0
          AND isTrashed = 0
          AND isHiddenReaction = 0
          AND threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND threadKey NOT IN (SELECT threadKey FROM blocked_senders)
        """
    )
    suspend fun countActiveMessagesInCategory(category: SmsCategory): Int

    @Query("SELECT systemSmsId FROM sms_messages WHERE category = :category AND isArchived = 0 AND isTrashed = 0 AND systemSmsId IS NOT NULL")
    suspend fun getSystemIdsInActiveCategory(category: SmsCategory): List<Long>

    @Query("DELETE FROM sms_messages WHERE category = :category AND isArchived = 0 AND isTrashed = 0")
    suspend fun deleteActiveMessagesInCategory(category: SmsCategory): Int

    @Query(
        """
        SELECT systemSmsId FROM sms_messages 
        WHERE category = :category 
          AND isArchived = 0 
          AND isTrashed = 0
          AND isRead = 0 
          AND isIncoming = 1 
          AND isHiddenReaction = 0 
          AND systemSmsId IS NOT NULL
        """
    )
    suspend fun getUnreadSystemIdsInActiveCategory(category: SmsCategory): List<Long>

    @Query(
        """
        SELECT systemMmsId FROM sms_messages 
        WHERE category = :category 
          AND isArchived = 0 
          AND isTrashed = 0
          AND isRead = 0 
          AND isIncoming = 1 
          AND isHiddenReaction = 0 
          AND systemMmsId IS NOT NULL
        """
    )
    suspend fun getUnreadSystemMmsIdsInActiveCategory(category: SmsCategory): List<Long>

    @Query(
        """
        SELECT DISTINCT threadKey FROM sms_messages 
        WHERE category = :category 
          AND isArchived = 0 
          AND isTrashed = 0
          AND isRead = 0 
          AND isIncoming = 1 
          AND isHiddenReaction = 0
        """
    )
    suspend fun getUnreadThreadKeysInActiveCategory(category: SmsCategory): List<String>

    @Query(
        """
        UPDATE sms_messages 
        SET isRead = 1 
        WHERE category = :category 
          AND isArchived = 0 
          AND isTrashed = 0
          AND isRead = 0 
          AND isIncoming = 1 
          AND isHiddenReaction = 0
        """
    )
    suspend fun markAllReadInActiveCategory(category: SmsCategory): Int

    /**
     * Strictly deletes ONLY unarchived Promotional messages older than cutoffMillis.
     * Never touches Personal, Transactional, Service, OTP, Government, Unknown, Other, or Archived.
     */
    @Query(
        """
        SELECT systemSmsId FROM sms_messages 
        WHERE category = 'PROMOTIONAL' 
          AND isArchived = 0 
          AND isTrashed = 0
          AND timestampMillis < :cutoffMillis 
          AND systemSmsId IS NOT NULL
        """
    )
    suspend fun getExpiredPromotionalSystemIds(cutoffMillis: Long): List<Long>

    @Query(
        """
        SELECT systemMmsId FROM sms_messages 
        WHERE category = 'PROMOTIONAL' 
          AND isArchived = 0 
          AND isTrashed = 0
          AND timestampMillis < :cutoffMillis 
          AND systemMmsId IS NOT NULL
        """
    )
    suspend fun getExpiredPromotionalSystemMmsIds(cutoffMillis: Long): List<Long>

    @Query(
        """
        SELECT localFilePath FROM mms_attachments 
        WHERE localFilePath IS NOT NULL 
          AND messageId IN (
              SELECT id FROM sms_messages 
              WHERE category = 'PROMOTIONAL' 
                AND isArchived = 0 
                AND isTrashed = 0
                AND timestampMillis < :cutoffMillis
          )
        """
    )
    suspend fun getExpiredPromotionalAttachmentPaths(cutoffMillis: Long): List<String>

    @Query(
        """
        DELETE FROM mms_attachments 
        WHERE messageId IN (
            SELECT id FROM sms_messages 
            WHERE category = 'PROMOTIONAL' 
              AND isArchived = 0 
              AND isTrashed = 0
              AND timestampMillis < :cutoffMillis
        )
        """
    )
    suspend fun deleteExpiredPromotionalAttachments(cutoffMillis: Long)

    @Query(
        """
        DELETE FROM sms_messages 
        WHERE category = 'PROMOTIONAL' 
          AND isArchived = 0 
          AND isTrashed = 0
          AND timestampMillis < :cutoffMillis
        """
    )
    suspend fun deleteExpiredPromotionalMessages(cutoffMillis: Long): Int

    /**
     * Strictly deletes ONLY unarchived OTP messages older than cutoffMillis.
     * Never touches Personal, Transactional, Service, Promotional, Government, Unknown, Other, or Archived.
     */
    @Query(
        """
        SELECT systemSmsId FROM sms_messages 
        WHERE category = 'OTP' 
          AND isArchived = 0 
          AND isTrashed = 0
          AND timestampMillis < :cutoffMillis 
          AND systemSmsId IS NOT NULL
        """
    )
    suspend fun getExpiredOtpSystemIds(cutoffMillis: Long): List<Long>

    @Query(
        """
        SELECT systemMmsId FROM sms_messages 
        WHERE category = 'OTP' 
          AND isArchived = 0 
          AND isTrashed = 0
          AND timestampMillis < :cutoffMillis 
          AND systemMmsId IS NOT NULL
        """
    )
    suspend fun getExpiredOtpSystemMmsIds(cutoffMillis: Long): List<Long>

    @Query(
        """
        SELECT localFilePath FROM mms_attachments 
        WHERE localFilePath IS NOT NULL 
          AND messageId IN (
              SELECT id FROM sms_messages 
              WHERE category = 'OTP' 
                AND isArchived = 0 
                AND isTrashed = 0
                AND timestampMillis < :cutoffMillis
          )
        """
    )
    suspend fun getExpiredOtpAttachmentPaths(cutoffMillis: Long): List<String>

    @Query(
        """
        DELETE FROM mms_attachments 
        WHERE messageId IN (
            SELECT id FROM sms_messages 
            WHERE category = 'OTP' 
              AND isArchived = 0 
              AND isTrashed = 0
              AND timestampMillis < :cutoffMillis
        )
        """
    )
    suspend fun deleteExpiredOtpAttachments(cutoffMillis: Long)

    @Query(
        """
        DELETE FROM sms_messages 
        WHERE category = 'OTP' 
          AND isArchived = 0 
          AND isTrashed = 0
          AND timestampMillis < :cutoffMillis
        """
    )
    suspend fun deleteExpiredOtpMessages(cutoffMillis: Long): Int

    @Query("SELECT EXISTS(SELECT 1 FROM sms_messages WHERE systemSmsId = :systemSmsId)")
    suspend fun existsBySystemSmsId(systemSmsId: Long): Boolean

    @Query("SELECT * FROM sms_messages WHERE systemSmsId = :systemSmsId LIMIT 1")
    suspend fun findBySystemSmsId(systemSmsId: Long): SmsMessageEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM sms_messages WHERE systemMmsId = :systemMmsId)")
    suspend fun existsBySystemMmsId(systemMmsId: Long): Boolean

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE systemSmsId IS NULL
          AND threadKey = :threadKey
          AND bodySha256 = :bodySha256
          AND isIncoming = :isIncoming
          AND ABS(timestampMillis - :timestampMillis) <= :windowMillis
        ORDER BY id DESC
        LIMIT 1
        """
    )
    suspend fun findMatchingUnsyncedSms(
        threadKey: String,
        bodySha256: String,
        isIncoming: Boolean,
        timestampMillis: Long,
        windowMillis: Long = 15_000L
    ): SmsMessageEntity?

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE systemSmsId IS NOT NULL
          AND threadKey = :threadKey
          AND bodySha256 = :bodySha256
          AND isIncoming = 1
          AND ABS(timestampMillis - :timestampMillis) <= :windowMillis
        ORDER BY id DESC
        LIMIT 1
        """
    )
    suspend fun findRecentSyncedIncomingSms(
        threadKey: String,
        bodySha256: String,
        timestampMillis: Long,
        windowMillis: Long = 15_000L
    ): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE contactName IS NULL AND isHiddenReaction = 0")
    suspend fun getMessagesMissingContactName(): List<SmsMessageEntity>

    @Query("SELECT localFilePath FROM mms_attachments WHERE localFilePath IS NOT NULL AND messageId IN (SELECT id FROM sms_messages WHERE threadKey = :threadKey)")
    suspend fun getAttachmentPathsForThread(threadKey: String): List<String>

    @Query("SELECT localFilePath FROM mms_attachments WHERE localFilePath IS NOT NULL AND messageId IN (SELECT id FROM sms_messages WHERE threadKey IN (:threadKeys))")
    suspend fun getAttachmentPathsForThreads(threadKeys: List<String>): List<String>

    @Query("SELECT localFilePath FROM mms_attachments WHERE localFilePath IS NOT NULL AND messageId IN (SELECT id FROM sms_messages WHERE category = :category AND isArchived = 0)")
    suspend fun getAttachmentPathsInActiveCategory(category: SmsCategory): List<String>

    @Query("SELECT systemSmsId FROM sms_messages WHERE systemSmsId IS NOT NULL")
    suspend fun getAllSystemIds(): List<Long>

    @Query("SELECT threadKey FROM sms_messages WHERE id = :id LIMIT 1")
    suspend fun getThreadKeyForMessage(id: Long): String?

    @Query("SELECT COUNT(*) FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0 AND isHiddenReaction = 0")
    suspend fun countVisibleMessagesInThread(threadKey: String): Int

    @Query("SELECT COUNT(*) FROM sms_messages WHERE threadKey = :threadKey AND isHiddenReaction = 0")
    suspend fun countAllVisibleMessagesInThreadIncludingTrash(threadKey: String): Int

    @Query("DELETE FROM sms_messages WHERE threadKey = :threadKey AND isHiddenReaction = 1")
    suspend fun deleteHiddenReactionsForThread(threadKey: String)

    @Query("SELECT DISTINCT threadKey FROM sms_messages WHERE category = :category AND isArchived = 0 AND isTrashed = 0")
    suspend fun getThreadKeysInActiveCategory(category: SmsCategory): List<String>

    @Query("SELECT id FROM sms_messages WHERE threadKey = :threadKey")
    suspend fun getMessageIdsForThread(threadKey: String): List<Long>

    @Query("SELECT id FROM sms_messages WHERE threadKey = :threadKey AND isTrashed = 0")
    suspend fun getActiveMessageIdsForThread(threadKey: String): List<Long>

    @Query("SELECT id FROM sms_messages WHERE threadKey IN (:threadKeys)")
    suspend fun getMessageIdsForThreads(threadKeys: List<String>): List<Long>

    @Query("SELECT id FROM sms_messages WHERE category = :category AND isArchived = 0 AND isTrashed = 0")
    suspend fun getMessageIdsInActiveCategory(category: SmsCategory): List<Long>

    @Query(
        """
        SELECT id FROM sms_messages
        WHERE category = :category
          AND isArchived = 0
          AND isTrashed = 0
          AND isRead = 0
          AND isIncoming = 1
          AND isHiddenReaction = 0
          AND threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND threadKey NOT IN (SELECT threadKey FROM blocked_senders)
        """
    )
    suspend fun getUnreadMessageIdsInActiveCategory(category: SmsCategory): List<Long>

    @Query("SELECT id FROM sms_messages WHERE category = 'PROMOTIONAL' AND isArchived = 0 AND isTrashed = 0 AND timestampMillis < :cutoffMillis")
    suspend fun getExpiredPromotionalMessageIds(cutoffMillis: Long): List<Long>

    @Query("SELECT id FROM sms_messages WHERE category = 'OTP' AND isArchived = 0 AND isTrashed = 0 AND timestampMillis < :cutoffMillis")
    suspend fun getExpiredOtpMessageIds(cutoffMillis: Long): List<Long>

    @Query(
        """
        SELECT id FROM sms_messages
        WHERE category = :category
          AND isArchived = 0
          AND isTrashed = 0
          AND threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND threadKey NOT IN (SELECT threadKey FROM blocked_senders)
        """
    )
    suspend fun getActiveMessageIdsByCategory(category: SmsCategory): List<Long>

    @Query("SELECT systemSmsId FROM sms_messages WHERE id IN (:ids) AND systemSmsId IS NOT NULL")
    suspend fun getSystemSmsIdsForMessageIds(ids: List<Long>): List<Long>

    @Query("SELECT systemMmsId FROM sms_messages WHERE id IN (:ids) AND systemMmsId IS NOT NULL")
    suspend fun getSystemMmsIdsForMessageIds(ids: List<Long>): List<Long>

    @Query("SELECT localFilePath FROM mms_attachments WHERE localFilePath IS NOT NULL AND localFilePath != '' AND messageId IN (:messageIds)")
    suspend fun getAttachmentPathsForMessageIds(messageIds: List<Long>): List<String>

    @Query("DELETE FROM mms_attachments WHERE messageId IN (:messageIds)")
    suspend fun deleteAttachmentsForMessageIds(messageIds: List<Long>): Int

    @Query("DELETE FROM sms_messages WHERE id IN (:ids)")
    suspend fun deleteMessagesByIds(ids: List<Long>): Int

    @Query("SELECT * FROM sms_messages WHERE id IN (:ids) ORDER BY timestampMillis DESC")
    suspend fun getMessagesByIds(ids: List<Long>): List<SmsMessageEntity>

    @Query("DELETE FROM sms_messages")
    suspend fun deleteAllMessages()

    @Query("SELECT * FROM sms_messages WHERE isArchived = 0 AND isTrashed = 0 AND isHiddenReaction = 0 ORDER BY timestampMillis DESC, id DESC")
    fun observeAllActiveMessages(): Flow<List<SmsMessageEntity>>

    @Query("SELECT DISTINCT messageId FROM mms_attachments")
    fun observeMessageIdsWithAttachments(): Flow<List<Long>>

    @Query(
        """
        SELECT 
            m.id AS latestMessageId,
            m.threadKey AS threadKey,
            m.rawAddress AS rawAddress,
            m.contactName AS contactName,
            m.body AS latestBody,
            m.timestampMillis AS latestTimestampMillis,
            m.category AS category,
            m.extractedOtp AS extractedOtp,
            m.isArchived AS isArchived,
            agg.unreadCount AS unreadCount,
            agg.messageCount AS messageCount,
            m.classificationSource AS classificationSource,
            m.transportType AS transportType,
            m.deliveryStatus AS deliveryStatus,
            EXISTS(SELECT 1 FROM mms_attachments att WHERE att.messageId = m.id) AS hasAttachments,
            m.mmsSubject AS mmsSubject,
            m.groupRecipientsJson AS groupRecipientsJson,
            0 AS isPinned
        FROM sms_messages m
        INNER JOIN (
            SELECT 
                threadKey,
                SUM(CASE WHEN isRead = 0 AND isIncoming = 1 THEN 1 ELSE 0 END) AS unreadCount,
                COUNT(*) AS messageCount
            FROM sms_messages
            WHERE isArchived = 0 AND isTrashed = 0 AND isHiddenReaction = 0 AND threadKey IN (:threadKeys)
            GROUP BY threadKey
        ) agg ON m.threadKey = agg.threadKey
        WHERE m.isArchived = 0 AND m.isTrashed = 0 AND m.isHiddenReaction = 0
          AND m.id = (
              SELECT m2.id FROM sms_messages m2
              WHERE m2.threadKey = m.threadKey
                AND m2.isArchived = 0
                AND m2.isTrashed = 0
                AND m2.isHiddenReaction = 0
              ORDER BY m2.timestampMillis DESC, m2.id DESC
              LIMIT 1
          )
        ORDER BY m.timestampMillis DESC, m.id DESC
        """
    )
    suspend fun getActiveThreadsByKeys(threadKeys: List<String>): List<ThreadSummary>

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE category = :category
          AND isArchived = 0
          AND isTrashed = 0
          AND isHiddenReaction = 0
          AND threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND threadKey NOT IN (SELECT threadKey FROM blocked_senders)
        ORDER BY timestampMillis ASC, id ASC
        """
    )
    suspend fun getActiveMessagesByCategory(category: SmsCategory): List<SmsMessageEntity>

    // --- Trash / Recycle Bin Queries ---

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 1 AND isHiddenReaction = 0 ORDER BY trashedAtMillis DESC, timestampMillis DESC, id DESC")
    fun observeTrashedVisibleMessages(): Flow<List<SmsMessageEntity>>

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 1 AND isHiddenReaction = 0 ORDER BY trashedAtMillis DESC, timestampMillis DESC, id DESC")
    suspend fun getTrashedVisibleMessagesSnapshot(): List<SmsMessageEntity>

    @Query("SELECT COUNT(*) FROM sms_messages WHERE isTrashed = 1 AND isHiddenReaction = 0")
    fun observeTrashedMessageCount(): Flow<Int>

    @Query(
        """
        UPDATE sms_messages
        SET isTrashed = 1, trashedAtMillis = :trashedAtMillis, trashGroupId = NULL
        WHERE id = :id AND isTrashed = 0
        """
    )
    suspend fun moveMessageToTrash(id: Long, trashedAtMillis: Long): Int

    @Query(
        """
        UPDATE sms_messages
        SET isTrashed = 1, trashedAtMillis = :trashedAtMillis, trashGroupId = :trashGroupId
        WHERE threadKey = :threadKey AND isTrashed = 0
        """
    )
    suspend fun moveThreadToTrash(threadKey: String, trashedAtMillis: Long, trashGroupId: String): Int

    @Query(
        """
        UPDATE sms_messages
        SET isTrashed = 1, trashedAtMillis = :trashedAtMillis, trashGroupId = :trashGroupId
        WHERE id IN (:ids) AND isTrashed = 0
        """
    )
    suspend fun moveMessagesToTrashWithGroup(ids: List<Long>, trashedAtMillis: Long, trashGroupId: String): Int

    @Query(
        """
        UPDATE sms_messages
        SET isTrashed = 0, trashedAtMillis = NULL, trashGroupId = NULL
        WHERE id = :id AND isTrashed = 1
        """
    )
    suspend fun restoreTrashedMessageById(id: Long): Int

    @Query(
        """
        UPDATE sms_messages
        SET isTrashed = 0, trashedAtMillis = NULL, trashGroupId = NULL
        WHERE trashGroupId = :trashGroupId AND isTrashed = 1
        """
    )
    suspend fun restoreTrashedConversationByGroupId(trashGroupId: String): Int

    @Query("SELECT * FROM sms_messages WHERE trashGroupId = :trashGroupId AND isTrashed = 1 ORDER BY timestampMillis ASC, id ASC")
    suspend fun getTrashedMessagesByGroupId(trashGroupId: String): List<SmsMessageEntity>

    @Query("SELECT id FROM sms_messages WHERE isTrashed = 1")
    suspend fun getAllTrashedMessageIds(): List<Long>

    @Query("SELECT DISTINCT threadKey FROM sms_messages WHERE isTrashed = 1")
    suspend fun getAllTrashedThreadKeys(): List<String>

    @Query("SELECT id FROM sms_messages WHERE isTrashed = 1 AND trashedAtMillis IS NOT NULL AND trashedAtMillis < :cutoffMillis")
    suspend fun getExpiredTrashedMessageIds(cutoffMillis: Long): List<Long>

    @Query("UPDATE sms_messages SET category = :category, classificationSource = :source, confidenceScore = 1.0 WHERE id = :id")
    suspend fun updateCategoryForMessage(id: Long, category: SmsCategory, source: String)

    @Query("UPDATE sms_messages SET category = :category, classificationSource = :source, confidenceScore = 1.0 WHERE id IN (:ids)")
    suspend fun updateCategoryForMessages(ids: List<Long>, category: SmsCategory, source: String)

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 0 AND isIncoming = 0 AND deliveryStatus = 'SENDING' AND timestampMillis < :cutoffMillis")
    suspend fun getStaleSendingMessages(cutoffMillis: Long): List<SmsMessageEntity>

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 0 AND isIncoming = 0 AND transportType = 'MMS' AND threadKey = :threadKey AND deliveryStatus IN ('SENDING', 'SENT') ORDER BY timestampMillis DESC, id DESC LIMIT 1")
    suspend fun findRecentOutgoingMmsForThread(threadKey: String): SmsMessageEntity?

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 0 AND isIncoming = 0 AND transportType = 'MMS' AND deliveryStatus IN ('SENDING', 'SENT') ORDER BY timestampMillis DESC, id DESC LIMIT :limit")
    suspend fun getRecentOutgoingMmsCandidates(limit: Int = 25): List<SmsMessageEntity>

    @Query("SELECT * FROM sms_messages WHERE isTrashed = 0 AND isHiddenReaction = 0 ORDER BY timestampMillis DESC")
    fun observeAllNonTrashedMessages(): Flow<List<SmsMessageEntity>>

    @Query(
        """
        SELECT * FROM sms_messages
        WHERE isTrashed = 0 AND isArchived = 0 AND isHiddenReaction = 0 AND isIncoming = 1
          AND extractedOtp IS NOT NULL AND extractedOtp != ''
          AND threadKey NOT IN (SELECT threadKey FROM locked_threads)
          AND threadKey NOT IN (SELECT threadKey FROM blocked_senders)
        ORDER BY timestampMillis DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestActiveOtpMessage(): SmsMessageEntity?

    @Query(
        """
        SELECT COUNT(*) FROM sms_messages
        WHERE isTrashed = 0 AND isArchived = 0 AND isHiddenReaction = 0 AND isIncoming = 1
          AND isRead = 0 AND category = :category
        """
    )
    suspend fun countUnreadInCategory(category: SmsCategory): Int
}

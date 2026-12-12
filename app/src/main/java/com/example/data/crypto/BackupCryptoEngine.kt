package com.example.data.crypto

import com.example.data.db.SmsCategory
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class BackupMessageRecord(
    val threadKey: String,
    val rawAddress: String,
    val contactName: String? = null,
    val body: String,
    val bodySha256: String,
    val timestampMillis: Long,
    val isIncoming: Boolean,
    val isRead: Boolean,
    val isArchived: Boolean,
    val category: SmsCategory,
    val extractedOtp: String? = null,
    val confidenceScore: Float = 1.0f,
    val classificationSource: String = "RESTORED",
    val transportType: String = "SMS",
    val mmsSubject: String? = null,
    val replyToSender: String? = null,
    val replyToSnippet: String? = null,
    val reactionsJson: String? = null,
    val groupRecipientsJson: String? = null,
    val isHiddenReaction: Boolean = false,
    val replyToFingerprint: String? = null,
    val isTrashed: Boolean = false,
    val trashedAtMillis: Long? = null,
    val trashGroupId: String? = null
)

@Serializable
data class BackupSenderRuleRecord(
    val normalizedSender: String,
    val displaySender: String,
    val category: SmsCategory,
    val updatedAtMillis: Long
)

@Serializable
data class StarredBackupFingerprint(
    val threadKey: String,
    val timestampMillis: Long,
    val bodyHash: String,
    val starredAtMillis: Long
)

@Serializable
data class ScheduledBackupRecord(
    val threadKey: String,
    val recipientsJson: String,
    val body: String,
    val subscriptionId: Int = -1,
    val scheduledAtMillis: Long,
    val status: String,
    val createdAtMillis: Long,
    /** Added in v1.0.77; older backups decode as NONE. */
    val repeatRule: String = "NONE"
)

@Serializable
data class SenderNicknameBackupRecord(
    val senderKey: String,
    val nickname: String,
    val updatedAtMillis: Long
)

@Serializable
data class MutedThreadBackupRecord(
    val threadKey: String,
    val autoMarkRead: Boolean = false,
    val mutedAtMillis: Long
)

@Serializable
data class SmsReminderBackupRecord(
    val threadKey: String,
    val messageTimestampMillis: Long,
    val messageBodyHash: String,
    val senderDisplay: String,
    val messageSnippet: String,
    val noteText: String = "",
    val remindAtMillis: Long,
    val status: String,
    val createdAtMillis: Long,
    val updatedAtMillis: Long
)

@Serializable
data class BillPaymentBackupRecord(
    val threadKey: String,
    val messageTimestampMillis: Long,
    val messageBodyHash: String,
    val status: String,
    val paidAtMillis: Long? = null,
    val updatedAtMillis: Long
)

@Serializable
data class ParcelDeliveryBackupRecord(
    val threadKey: String,
    val messageTimestampMillis: Long,
    val messageBodyHash: String,
    val status: String,
    val deliveredAtMillis: Long? = null,
    val updatedAtMillis: Long
)

@Serializable
data class AutomationRuleBackupRecord(
    val name: String,
    val enabled: Boolean = true,
    val senderContains: String = "",
    val bodyContains: String = "",
    val categoryFilter: String? = null,
    val minAmountInr: Double? = null,
    val actionType: String,
    val targetCategory: String? = null,
    val reminderDelayHours: Int = 4,
    val matchCount: Int = 0,
    val createdAtMillis: Long = 0L,
    val updatedAtMillis: Long = 0L
)

@Serializable
data class BackupSettingsSnapshot(
    val promoAutoDeleteDays: Int = 0,
    val otpAutoDeleteDays: Int = 0,
    val leftSwipeAction: LeftSwipeAction = LeftSwipeAction.ARCHIVE,
    val rightSwipeAction: LeftSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
    val unarchiveOnNewSms: Boolean = true,
    val regionOverride: String = "AUTO",
    val smsFontSize: SmsFontSize = SmsFontSize.DEFAULT,
    val smsFontBold: Boolean = false,
    val categoryShowUnreadOnly: Map<String, Boolean> = emptyMap(),
    val rcsChatsEnabled: Boolean = true,
    val autoDownloadMms: Boolean = true,
    val sendReadReceipts: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val sectionAutoDeleteDays: Map<String, Int> = emptyMap(),
    val markOtpReadOnCopy: Boolean = true,
    val autoClearOtpClipboard: Boolean = false,
    val autoMarkMutedRead: Boolean = false,
    val notificationSwipeMarksRead: Boolean = false,
    val deliveryDayCardEnabled: Boolean = true,
    val travelDayCardEnabled: Boolean = true,
    val undoSendEnabled: Boolean = true,
    val conversationNotes: Map<String, String> = emptyMap(),
    val monthlyBudgets: Map<String, Double> = emptyMap(),
    val birthdayWishesEnabled: Boolean = true,
    val alsoBlockCalls: Boolean = true,
    val quickReplyTemplates: List<String> = AppSettings.DEFAULT_QUICK_REPLY_TEMPLATES,
    val trashAutoDeleteDays: Int = AppSettings.DEFAULT_TRASH_AUTO_DELETE_DAYS,
    val dailyDigestEnabled: Boolean = false,
    val dailyDigestHour: Int = 20,
    val dailyDigestMinute: Int = 0,
    val replyQuoteMode: ReplyQuoteMode = ReplyQuoteMode.PARTIAL,
    val quietHoursEnabled: Boolean = false,
    val quietHoursStartHour: Int = 22,
    val quietHoursStartMinute: Int = 0,
    val quietHoursEndHour: Int = 7,
    val quietHoursEndMinute: Int = 0,
    val manualQuietModeEnabled: Boolean = false,
    val quietHoursAllowOtp: Boolean = true,
    val moneyBillsLockEnabled: Boolean = true,
    val reminderDestination: ReminderDestination = ReminderDestination.IN_APP,
    val mergeBrandThreadsEnabled: Boolean = false,
    val senderBuzzCooldownEnabled: Boolean = true,
    val duplicateSmsCollapseEnabled: Boolean = true,
    val snoozedThreads: Map<String, Long> = emptyMap(),
    val pinnedMessagesByThread: Map<String, List<Long>> = emptyMap(),
    val pinnedMessageFingerprintsByThread: Map<String, List<String>> = emptyMap(),
    val refundStatusOverrides: Map<Long, String> = emptyMap(),
    val refundStatusOverrideFingerprints: Map<String, String> = emptyMap(),
    val needsReplyDismissedMessageIds: List<Long> = emptyList(),
    val needsReplyDismissedFingerprints: List<String> = emptyList(),
    val threadLockModes: Map<String, ChatLockMode> = emptyMap(),
    val lockedBrandRules: Map<String, ChatLockMode> = emptyMap(),
    val excludedMoneyMessageIds: List<Long> = emptyList(),
    val excludedMoneyMessageFingerprints: List<String> = emptyList(),
    /** "Not a bill" choices: sender and wording, so they restore onto any phone without message ids. */
    val notABillRules: List<NotABillRule> = emptyList()
)

@Serializable
data class LockedThreadBackupRecord(
    val threadKey: String,
    val lockedAtMillis: Long
)

@Serializable
data class BlockedSenderBackupRecord(
    val threadKey: String,
    val rawAddress: String,
    val displayName: String? = null,
    val reason: String? = null,
    val blockedAtMillis: Long
)

@Serializable
data class VipSenderBackupRecord(
    val threadKey: String,
    val displayName: String? = null,
    val addedAtMillis: Long
)

@Serializable
data class EncryptedBackupPayload(
    val formatVersion: Int = 1,
    val createdAtMillis: Long,
    val messages: List<BackupMessageRecord>,
    val senderRules: List<BackupSenderRuleRecord>,
    val pinnedThreadKeys: List<String> = emptyList(),
    val starredMessageFingerprints: List<StarredBackupFingerprint> = emptyList(),
    val scheduledMessages: List<ScheduledBackupRecord> = emptyList(),
    val senderNicknames: List<SenderNicknameBackupRecord> = emptyList(),
    val mutedThreads: List<MutedThreadBackupRecord> = emptyList(),
    val reminders: List<SmsReminderBackupRecord> = emptyList(),
    val billPaymentStates: List<BillPaymentBackupRecord> = emptyList(),
    val parcelDeliveryStates: List<ParcelDeliveryBackupRecord> = emptyList(),
    val automationRules: List<AutomationRuleBackupRecord> = emptyList(),
    val lockedThreads: List<LockedThreadBackupRecord> = emptyList(),
    val blockedSenders: List<BlockedSenderBackupRecord> = emptyList(),
    val vipSenders: List<VipSenderBackupRecord> = emptyList(),
    val settingsSnapshot: BackupSettingsSnapshot? = null
)

/**
 * Handles PBKDF2-HMAC-SHA256 (600,000 iterations) + GZIP + AES-256-GCM encryption
 * and integrity-verified decryption for `.trai` backup archives.
 */
object BackupCryptoEngine {

    private val MAGIC_HEADER = byteArrayOf('T'.code.toByte(), 'R'.code.toByte(), 'A'.code.toByte(), 'I'.code.toByte(), 1)
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val PBKDF2_ITERATIONS = 600_000
    private const val KEY_LENGTH_BITS = 256
    private const val MAX_DECOMPRESSED_BYTES = 128 * 1024 * 1024 // 128 MB zip-bomb safety cap

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format("%02x", b))
        }
        return sb.toString()
    }

    fun encryptPayload(payload: EncryptedBackupPayload, passphrase: String): ByteArray {
        require(passphrase.isNotBlank()) { "Backup passphrase must not be empty." }

        val jsonBytes = json.encodeToString(EncryptedBackupPayload.serializer(), payload)
            .toByteArray(Charsets.UTF_8)

        val compressedBytes = ByteArrayOutputStream().use { baos ->
            GZIPOutputStream(baos).use { gzip ->
                gzip.write(jsonBytes)
            }
            baos.toByteArray()
        }

        val secureRandom = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }

        val secretKey = deriveAesKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(MAGIC_HEADER)
        val cipherTextWithTag = cipher.doFinal(compressedBytes)

        val out = ByteArrayOutputStream(MAGIC_HEADER.size + SALT_BYTES + IV_BYTES + cipherTextWithTag.size)
        out.write(MAGIC_HEADER)
        out.write(salt)
        out.write(iv)
        out.write(cipherTextWithTag)
        return out.toByteArray()
    }

    fun decryptPayload(encryptedArchive: ByteArray, passphrase: String): EncryptedBackupPayload {
        require(passphrase.isNotBlank()) { "Passphrase is required to unlock backup." }
        val minSize = MAGIC_HEADER.size + SALT_BYTES + IV_BYTES + 16
        require(encryptedArchive.size >= minSize) { "Invalid or truncated .trai backup file." }

        for (i in MAGIC_HEADER.indices) {
            if (encryptedArchive[i] != MAGIC_HEADER[i]) {
                throw IllegalArgumentException("Unrecognized file header. Please select a valid .trai backup file.")
            }
        }

        val saltStart = MAGIC_HEADER.size
        val ivStart = saltStart + SALT_BYTES
        val payloadStart = ivStart + IV_BYTES

        val salt = encryptedArchive.copyOfRange(saltStart, ivStart)
        val iv = encryptedArchive.copyOfRange(ivStart, payloadStart)
        val cipherTextWithTag = encryptedArchive.copyOfRange(payloadStart, encryptedArchive.size)

        fun tryDecrypt(candidatePassphrase: String): ByteArray {
            val secretKey = deriveAesKey(candidatePassphrase, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(MAGIC_HEADER)
            return cipher.doFinal(cipherTextWithTag)
        }

        val compressedBytes = try {
            tryDecrypt(passphrase)
        } catch (e: Exception) {
            val trimmedPassphrase = passphrase.trim()
            if (trimmedPassphrase != passphrase && trimmedPassphrase.isNotEmpty()) {
                try {
                    tryDecrypt(trimmedPassphrase)
                } catch (retryErr: Exception) {
                    throw SecurityException("Incorrect backup password or corrupted archive (AES-GCM verification failed).", retryErr)
                }
            } else {
                throw SecurityException("Incorrect backup password or corrupted archive (AES-GCM verification failed).", e)
            }
        }

        val decompressedBytes = ByteArrayOutputStream().use { baos ->
            GZIPInputStream(ByteArrayInputStream(compressedBytes)).use { gzip ->
                val buffer = ByteArray(8192)
                var totalRead = 0
                var read = gzip.read(buffer)
                while (read != -1) {
                    totalRead += read
                    if (totalRead > MAX_DECOMPRESSED_BYTES) {
                        throw SecurityException("Backup exceeds maximum safe decompressed size.")
                    }
                    baos.write(buffer, 0, read)
                    read = gzip.read(buffer)
                }
            }
            baos.toByteArray()
        }

        val payload = json.decodeFromString(
            EncryptedBackupPayload.serializer(),
            decompressedBytes.toString(Charsets.UTF_8)
        )
        if (payload.formatVersion != 1) {
            throw IllegalArgumentException("Unsupported backup format version: ${payload.formatVersion}")
        }
        return payload
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray): SecretKeySpec {
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        var keyBytes: ByteArray? = null
        return try {
            keyBytes = try {
                val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                factory.generateSecret(spec).encoded
            } catch (_: NoSuchAlgorithmException) {
                // Android 7.0-7.1 (API 24-25) lacks PBKDF2WithHmacSHA256 in platform JCA;
                // derive byte-identical RFC 2898 key via HmacSHA256 (available since API 1).
                derivePbkdf2HmacSha256Fallback(
                    passphraseBytes = passphrase.toByteArray(Charsets.UTF_8),
                    salt = salt,
                    iterations = PBKDF2_ITERATIONS,
                    keyLengthBytes = KEY_LENGTH_BITS / 8
                )
            }
            SecretKeySpec(keyBytes, "AES")
        } finally {
            keyBytes?.fill(0)
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    /**
     * Pure-Kotlin RFC 2898 PBKDF2-HMAC-SHA256 fallback for API 24-25 compatibility.
     */
    internal fun derivePbkdf2HmacSha256Fallback(
        passphraseBytes: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyLengthBytes: Int
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(passphraseBytes, "HmacSHA256"))
        val hashLen = mac.macLength
        val blockCount = (keyLengthBytes + hashLen - 1) / hashLen
        val derived = ByteArray(blockCount * hashLen)
        val blockIndex = ByteArray(4)

        for (i in 1..blockCount) {
            blockIndex[0] = (i ushr 24).toByte()
            blockIndex[1] = (i ushr 16).toByte()
            blockIndex[2] = (i ushr 8).toByte()
            blockIndex[3] = i.toByte()

            mac.update(salt)
            mac.update(blockIndex)
            var u = mac.doFinal()
            val t = u.copyOf()
            for (iter in 2..iterations) {
                u = mac.doFinal(u)
                for (b in t.indices) {
                    t[b] = (t[b].toInt() xor u[b].toInt()).toByte()
                }
            }
            System.arraycopy(t, 0, derived, (i - 1) * hashLen, hashLen)
        }
        return derived.copyOf(keyLengthBytes)
    }
}

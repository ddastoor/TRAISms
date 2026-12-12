package com.example.data.crypto

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import com.example.data.db.SmsCategory
import com.google.crypto.tink.Aead
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
enum class LeftSwipeAction(val label: String) {
    ARCHIVE("Archive"),
    DELETE("Delete"),
    ASSIGN_CATEGORY("Assign Category"),
    MARK_UNREAD("Mark Read / Unread"),
    SNOOZE("Snooze"),
    /** Opens the dialer with the person's number (the user taps Call there; no CALL_PHONE permission). */
    CALL("Call")
}

typealias SwipeAction = LeftSwipeAction

@Serializable
enum class SmsFontSize(val label: String) {
    DEFAULT("Default"),
    LARGE("Large"),
    LARGER("Larger")
}

@Serializable
enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    AMOLED_BLACK("AMOLED Black")
}

@Serializable
enum class ReplyQuoteMode(val label: String, val shortLabel: String) {
    NONE("Don't quote original message", "No quote"),
    FULL("Quote full original message", "Full quote"),
    PARTIAL("Quote partial message", "Partial quote")
}

@Serializable
enum class BackupSchedule(val label: String, val intervalDays: Int) {
    OFF("Off", 0),
    DAILY("Daily", 1),
    EVERY_3_DAYS("Every 3 Days", 3),
    WEEKLY("Weekly", 7),
    MONTHLY("Monthly", 30),
    CUSTOM("Custom (N Days)", -1)
}

@Serializable
enum class ReminderDestination(val label: String) {
    IN_APP("In-App Reminder"),
    CALENDAR("Default Calendar App")
}

@Serializable
enum class ChatLockMode(val label: String) {
    IN_INBOX("Lock in Inbox"),
    HIDDEN_VAULT("Hide in Vault")
}

/**
 * One "Not a bill" choice: messages from [senderKey] worded like [wording] never show as bills.
 *
 * [wording] is the message's words with every number masked as `#`, so next month's message (new amount, date and
 * reference number) still matches. [senderLabel] and [sample] are only for showing the choice back to the person.
 */
@Serializable
data class NotABillRule(
    val senderKey: String,
    val wording: String,
    val senderLabel: String = "",
    val sample: String = "",
    val createdAtMillis: Long = 0L
)

@Serializable
data class AppSettings(
    val promoAutoDeleteDays: Int = 0, // Default: 0 = Off (0, 1, 3, 7, 15, 30, 90)
    val otpAutoDeleteDays: Int = 0, // Default: 0 = Off; options: 0, 1, 3, 7, 15, 30, 90
    val leftSwipeAction: LeftSwipeAction = LeftSwipeAction.ARCHIVE,
    val unarchiveOnNewSms: Boolean = true,
    val regionOverride: String = "AUTO", // AUTO, IN, US, GB, CA, EU_EN, GLOBAL_EN
    val backupSchedule: BackupSchedule = BackupSchedule.OFF,
    val customBackupDays: Int = 7,
    val persistedDriveUri: String = "",
    val driveFileName: String = "",
    val backupPassphrase: String = "",
    val lastBackupEpochMillis: Long = 0L,
    val lastBackupStatus: String = "No backup created yet",
    val lastBackupCount: Int = 0,
    val appLockEnabled: Boolean = false, // OFF by default
    val moneyBillsLockEnabled: Boolean = true, // ON by default when device has PIN/biometric lock
    val reminderDestination: ReminderDestination = ReminderDestination.IN_APP,
    val initialSyncCompleted: Boolean = false,
    val onboardingDismissed: Boolean = false,
    val smsFontSize: SmsFontSize = SmsFontSize.DEFAULT,
    val smsFontBold: Boolean = false,
    val categoryShowUnreadOnly: Map<String, Boolean> = emptyMap(), // Per-tab Show Unread toggle; absent keys default to true = Unread Only
    val rightSwipeAction: LeftSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
    val rcsChatsEnabled: Boolean = true,
    val autoDownloadMms: Boolean = true,
    // Off by default (v1.0.79): a read report is an MMS MySms would send without a tap.
    val sendReadReceipts: Boolean = false,
    val themeMode: AppThemeMode = AppThemeMode.LIGHT,
    val sectionAutoDeleteDays: Map<String, Int> = emptyMap(),
    val markOtpReadOnCopy: Boolean = true,
    val autoClearOtpClipboard: Boolean = false,
    val autoMarkMutedRead: Boolean = false,
    /** Swiping a message notification away marks that message read (off by default). */
    val notificationSwipeMarksRead: Boolean = false,
    /** Quiet "Delivery today" card (OTP, agent number, tracking ID) when an out-for-delivery SMS arrives. */
    val deliveryDayCardEnabled: Boolean = true,
    /** Quiet "Train / Flight today" card (PNR, seat, departure) on the morning of the trip. */
    val travelDayCardEnabled: Boolean = true,
    /** Undo Send: a tapped message waits 5 seconds with an "Undo" bar before it goes. */
    val undoSendEnabled: Boolean = true,
    /** Private notes pinned to conversations: thread key -> note text (encrypted with the rest of the settings). */
    val conversationNotes: Map<String, String> = emptyMap(),
    /** "Was this you?" flags the user cleared with "It was me" (debit message ids). */
    val confirmedUnusualDebitIds: Set<Long> = emptySet(),
    /** Monthly budgets: BudgetCategory name -> limit in rupees. */
    val monthlyBudgets: Map<String, Double> = emptyMap(),
    /** Budget alerts already shown: "2026-12|FUEL" -> 80 or 100, so each threshold notifies once a month. */
    val budgetAlertsSent: Map<String, Int> = emptyMap(),
    /** Morning birthday notification with a ready wish (never sent automatically). */
    val birthdayWishesEnabled: Boolean = true,
    /** Blocking a phone number in MySms also adds it to Android's block list, which blocks calls too. */
    val alsoBlockCalls: Boolean = true,
    /** Chats whose number MySms itself put on Android's block list, so unblocking never touches the user's own blocks. */
    val systemBlockAddedThreadKeys: Set<String> = emptySet(),
    /** One-time: numbers blocked by v1.0.89/v1.0.90 (before tracking) have been added to the set above. */
    val systemBlockTrackingSeeded: Boolean = false,
    /** "Mute for a while": thread key -> epoch millis when the mute ends (the mute row itself is in muted_threads). */
    val timedMuteUntil: Map<String, Long> = emptyMap(),
    val quickReplyTemplates: List<String> = DEFAULT_QUICK_REPLY_TEMPLATES,
    val trashAutoDeleteDays: Int = DEFAULT_TRASH_AUTO_DELETE_DAYS,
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
    val mergeBrandThreadsEnabled: Boolean = false,
    val senderBuzzCooldownEnabled: Boolean = true,
    val duplicateSmsCollapseEnabled: Boolean = true,
    val snoozedThreads: Map<String, Long> = emptyMap(),
    val pinnedMessagesByThread: Map<String, List<Long>> = emptyMap(),
    val refundStatusOverrides: Map<Long, String> = emptyMap(),
    val needsReplyDismissedMessageIds: List<Long> = emptyList(),
    val threadLockModes: Map<String, ChatLockMode> = emptyMap(),
    val lockedBrandRules: Map<String, ChatLockMode> = emptyMap(),
    val chatLockPinSaltHex: String = "",
    val chatLockPinHashHex: String = "",
    val chatLockAllowBiometric: Boolean = true,
    // Brute-force guard for the Lock PIN: consecutive wrong PINs and the lock-out end time.
    val chatLockFailedPinAttempts: Int = 0,
    val chatLockPinLockoutUntilMillis: Long = 0L,
    // Message id -> when it was reported to TRAI 1909 (pruned once past the 7-day complaint window).
    val reported1909MessageIds: Map<Long, Long> = emptyMap(),
    // App Lock grace period: re-lock only after the app was in the background at least this long (0 = always).
    val appLockGraceMinutes: Int = 0,
    // One-time copy of brand-lock rules from the v1.0.75 brand tokens to the corrected tokens.
    val brandLockRulesMigratedV2: Boolean = false,
    val excludedMoneyMessageIds: List<Long> = emptyList(),
    /** "Not a bill" choices (NotABillMemory): sender + wording of messages never to show as bills. */
    val notABillRules: List<NotABillRule> = emptyList()
) {
    fun hasCustomChatLockPin(): Boolean =
        chatLockPinSaltHex.isNotBlank() && chatLockPinHashHex.isNotBlank()

    fun lockModeForThread(threadKey: String): ChatLockMode =
        threadLockModes[threadKey] ?: ChatLockMode.HIDDEN_VAULT
    fun isCategoryUnreadOnly(category: SmsCategory): Boolean =
        categoryShowUnreadOnly[category.name] ?: true

    fun autoDeleteDaysFor(category: SmsCategory): Int {
        val mapped = sectionAutoDeleteDays[category.name]
        if (mapped != null) return sanitizeAutoDeleteDays(mapped)
        return when (category) {
            SmsCategory.PROMOTIONAL -> sanitizeAutoDeleteDays(promoAutoDeleteDays)
            SmsCategory.OTP -> sanitizeAutoDeleteDays(otpAutoDeleteDays)
            else -> 0
        }
    }

    fun uniformAllSectionsAutoDeleteDaysOrNull(): Int? =
        SmsCategory.entries.map { autoDeleteDaysFor(it) }.distinct().singleOrNull()

    fun withSectionAutoDeleteDays(category: SmsCategory?, days: Int): AppSettings {
        val safeDays = sanitizeAutoDeleteDays(days)
        val updatedMap = if (category == null) {
            SmsCategory.entries.associate { it.name to safeDays }
        } else {
            val base = SmsCategory.entries.associate { it.name to autoDeleteDaysFor(it) }.toMutableMap()
            base[category.name] = safeDays
            base
        }
        return copy(
            sectionAutoDeleteDays = updatedMap,
            promoAutoDeleteDays = updatedMap[SmsCategory.PROMOTIONAL.name] ?: 0,
            otpAutoDeleteDays = updatedMap[SmsCategory.OTP.name] ?: 0
        )
    }

    fun effectiveTrashAutoDeleteDays(): Int = sanitizeAutoDeleteDays(trashAutoDeleteDays)

    fun withTrashAutoDeleteDays(days: Int): AppSettings =
        copy(trashAutoDeleteDays = sanitizeAutoDeleteDays(days))

    fun withAddedQuickReply(text: String): AppSettings {
        val clean = text.trim().take(160)
        if (clean.isEmpty()) return this
        if (quickReplyTemplates.any { it.equals(clean, ignoreCase = true) }) return this
        return copy(quickReplyTemplates = quickReplyTemplates + clean)
    }

    fun withUpdatedQuickReply(index: Int, text: String): AppSettings {
        val clean = text.trim().take(160)
        if (clean.isEmpty() || index !in quickReplyTemplates.indices) return this
        val mutable = quickReplyTemplates.toMutableList()
        mutable[index] = clean
        return copy(quickReplyTemplates = mutable)
    }

    fun withMovedQuickReplyUp(index: Int): AppSettings {
        if (index !in 1 until quickReplyTemplates.size) return this
        val mutable = quickReplyTemplates.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(index - 1, item)
        return copy(quickReplyTemplates = mutable)
    }

    fun withDeletedQuickReply(index: Int): AppSettings {
        if (index !in quickReplyTemplates.indices) return this
        val mutable = quickReplyTemplates.toMutableList()
        mutable.removeAt(index)
        return copy(quickReplyTemplates = mutable)
    }

    fun withResetQuickReplies(): AppSettings = copy(quickReplyTemplates = DEFAULT_QUICK_REPLY_TEMPLATES)

    companion object {
        const val DEFAULT_TRASH_AUTO_DELETE_DAYS: Int = 30
        val VALID_AUTO_DELETE_DAYS: Set<Int> = setOf(0, 1, 3, 7, 15, 30, 90)
        val DEFAULT_QUICK_REPLY_TEMPLATES: List<String> = listOf(
            "Leave parcel at the door",
            "In a meeting, will call back",
            "On my way",
            "Thanks!"
        )

        fun sanitizeAutoDeleteDays(days: Int): Int =
            if (days in VALID_AUTO_DELETE_DAYS) days else 0
    }
}

/**
 * Tink AEAD Serializer for Jetpack DataStore so sensitive settings, SAF URIs,
 * and unattended auto-backup passphrases are encrypted at rest with AES-256-GCM.
 */
class TinkAppSettingsSerializer(
    private val tinkKeyManager: TinkKeyManager
) : Serializer<AppSettings> {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override val defaultValue: AppSettings = AppSettings()

    override suspend fun readFrom(input: InputStream): AppSettings {
        val encryptedBytes = input.readBytes()
        if (encryptedBytes.isEmpty()) return defaultValue
        // The Keystore can be briefly unavailable (just after boot, OEM quirks). That is NOT corruption: fail the read
        // (IOException) so nothing is ever written over the real settings, and let the store retry.
        val aead = obtainAeadOrNull() ?: throw IOException("Settings key is not available right now")
        val decrypted = try {
            aead.decrypt(encryptedBytes, ASSOCIATED_DATA)
        } catch (e: GeneralSecurityException) {
            throw CorruptionException("Settings could not be decrypted", e)
        }
        // Decryption succeeded, so AES-GCM has proven the file is intact. If this version still can't parse it, that
        // is a code problem (e.g. an older build after an update), not damage: fail closed and keep the real file
        // rather than replacing it with defaults.
        return try {
            json.decodeFromString(AppSettings.serializer(), decrypted.decodeToString())
        } catch (e: SerializationException) {
            throw IOException("Settings could not be read by this version", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Settings could not be read by this version", e)
        }
    }

    private suspend fun obtainAeadOrNull(): Aead? {
        repeat(AEAD_ATTEMPTS) { attempt ->
            val aead = runCatching { tinkKeyManager.getAead() }.getOrNull()
            if (aead != null) return aead
            if (attempt < AEAD_ATTEMPTS - 1) delay(AEAD_RETRY_DELAY_MILLIS * (attempt + 1))
        }
        return null
    }

    override suspend fun writeTo(t: AppSettings, output: OutputStream) {
        val jsonBytes = json.encodeToString(AppSettings.serializer(), t).encodeToByteArray()
        val encryptedBytes = tinkKeyManager.getAead().encrypt(jsonBytes, ASSOCIATED_DATA)
        output.write(encryptedBytes)
    }

    companion object {
        private val ASSOCIATED_DATA = "traisms_encrypted_datastore_v1".toByteArray(Charsets.UTF_8)
        private const val AEAD_ATTEMPTS = 3
        private const val AEAD_RETRY_DELAY_MILLIS = 300L
    }
}

class EncryptedSettingsStore(
    context: Context,
    tinkKeyManager: TinkKeyManager
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val settingsFile = File(appContext.noBackupFilesDir, "traisms_secure_settings.pb")

    private val dataStore: DataStore<AppSettings> = DataStoreFactory.create(
        serializer = TinkAppSettingsSerializer(tinkKeyManager),
        // Truly unreadable (wrong key, damaged file): keep a copy of the old file before starting fresh, so it can
        // still be recovered by hand. A key that is only temporarily unavailable never reaches this handler.
        corruptionHandler = ReplaceFileCorruptionHandler {
            runCatching { settingsFile.copyTo(File(settingsFile.path + ".unreadable"), overwrite = true) }
            AppSettings()
        },
        scope = scope,
        produceFile = { settingsFile }
    )

    @Volatile
    private var cachedAppLockEnabled: Boolean? = null

    fun cachedAppLockEnabledOrNull(): Boolean? = cachedAppLockEnabled

    /**
     * Settings as they change. If they can't be read after a few retries (the key is unavailable), this falls back to
     * fail-closed values held only in memory: App Lock on, nothing else changed. They are never written: writes
     * re-read the file first and are refused until it can be read again.
     */
    val settingsFlow: Flow<AppSettings> = dataStore.data
        .retryWhen { cause, attempt ->
            if (cause !is IOException) return@retryWhen false
            // After a few quick retries, show the locked fallback once, then keep trying quietly so the real
            // settings come back as soon as the key is available again.
            if (attempt == READ_RETRIES) emit(FAIL_CLOSED_SETTINGS)
            delay(if (attempt < READ_RETRIES) READ_RETRY_DELAY_MILLIS * (attempt + 1) else SLOW_RETRY_DELAY_MILLIS)
            true
        }

    suspend fun getSettingsSnapshot(): AppSettings = settingsFlow.first().also {
        cachedAppLockEnabled = it.appLockEnabled
    }

    /** Applies [transform]; if the settings can't be read right now, nothing is written (the real file is kept). */
    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        val updated = try {
            dataStore.updateData(transform)
        } catch (_: IOException) {
            return
        }
        cachedAppLockEnabled = updated.appLockEnabled
    }

    suspend fun setSectionAutoDeleteDays(category: SmsCategory?, days: Int): AppSettings {
        var updated = getSettingsSnapshot()
        try {
            dataStore.updateData { current ->
                updated = current.withSectionAutoDeleteDays(category, days)
                updated
            }
        } catch (_: IOException) {
            return getSettingsSnapshot()
        }
        return updated
    }

    suspend fun setTrashAutoDeleteDays(days: Int): AppSettings {
        var updated = getSettingsSnapshot()
        try {
            dataStore.updateData { current ->
                updated = current.withTrashAutoDeleteDays(days)
                updated
            }
        } catch (_: IOException) {
            return getSettingsSnapshot()
        }
        return updated
    }

    companion object {
        /** The settings file in no_backup (the same name the store opens above). */
        internal const val SETTINGS_FILE_NAME = "traisms_secure_settings.pb"

        private const val READ_RETRIES = 3L
        private const val READ_RETRY_DELAY_MILLIS = 500L
        private const val SLOW_RETRY_DELAY_MILLIS = 5_000L

        // Shown only while the real settings can't be read: locked, and no cleanup or sending features act on it
        // because writes are refused.
        private val FAIL_CLOSED_SETTINGS =
            AppSettings(appLockEnabled = true, initialSyncCompleted = true, onboardingDismissed = true)
    }
}

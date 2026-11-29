# TRAISms Phase 1 Scoped Architecture Plan (Features 2, 3, 4, 5, 6, 7)

> **Scope & Phase Guardrail**: Phase 1 planning artifact only. Zero application/test source files and zero version/release files (`version.properties`, `README.md`, `RELEASE_NOTES.md`) are modified in Phase 1.

---

## 1. Existing-Test & Security Audit Findings + Minimal File Change List

### 1.1 Critical Non-Regression Audit Findings (Locked Spec & Robolectric Constraints)

1. **Room `version = 2 -> 3` Migration Test Update Required (Known Lock Conflict)**:
   - `app/src/test/test_mms_rcs_default_sms_spec.py` (lines 718, 721) currently asserts regex `r"version\s*=\s*2"` and `".addMigrations(MIGRATION_1_2)"` inside `TraiSmsDatabase.kt`.
   - `app/src/test/java/com/example/ApkUpgradeAndMigrationRobolectricTest.kt` (lines 190, 247, 492) and `app/src/test/java/com/example/MmsRcsDefaultSmsRobolectricTest.kt` (line 415) instantiate `Room.databaseBuilder(...)` from seeded v1 SQLite files while registering only `TraiSmsDatabase.MIGRATION_1_2`.
   - **Mandatory Plan Action**: When incrementing `TraiSmsDatabase` to `version = 3` and adding `MIGRATION_2_3`, update those 4 Robolectric `.addMigrations(...)` calls to pass `TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3`, and update the two lines in `test_mms_rcs_default_sms_spec.py` to expect `version = 3` and `.addMigrations(MIGRATION_1_2, MIGRATION_2_3)`. Add new v1→v3 and v2→v3 upgrade tests asserting zero data loss.

2. **`SmsDao.kt` Fixed 28-Column v2 SQLite Fixture in Python Spec Suites**:
   - Six Python spec suites parse `@Query` SQL strings directly out of `SmsDao.kt` and execute them against a hardcoded 28-column `sms_messages` + `mms_attachments` in-memory SQLite fixture (without new tables or columns).
   - **Mandatory Plan Action**:
     - Do **NOT** alter `sms_messages` or `mms_attachments` columns.
     - Create 3 separate Room entities & DAOs (`pinned_threads`, `starred_messages`, `scheduled_messages`) rather than altering `sms_messages`.
     - Do **NOT** reference `pinned_threads`, `starred_messages`, or `scheduled_messages` in any existing `@Query` inside `SmsDao.kt`.
     - Add `val isPinned: Boolean = false` strictly as the final (18th) constructor property on `ThreadSummary`, appending `, 0 AS isPinned` at the end of the `SELECT` list in the 4 `ThreadSummary` queries (`observeCategoryThreads`, `observeUnreadCategoryThreads`, `searchActiveThreads`, `observeArchivedThreads`). This preserves indices `[0..16]` (required by `test_show_unread_toggle_fix_spec.py`) and runs cleanly on Python's v2 SQLite fixture.
     - Perform pinned-state enrichment (`copy(isPinned = threadKey in pinnedKeys)`) and pinned-first ordering (`sortedWith(compareByDescending<ThreadSummary> { it.isPinned }.thenByDescending { it.latestTimestampMillis })`) inside `SmsRepository` via `Flow.combine` with `PinnedThreadDao` (with safe no-op pass-through when `database == null`).
     - Keep all 10 `ESCAPE '\'` clauses in `SmsDao.searchActiveThreads` verbatim.
     - Keep existing `deleteExpiredPromotionalMessages` and `deleteExpiredOtpMessages` `@Query` methods in `SmsDao.kt` intact; add **new** ID-based helper `@Query` methods in `SmsDao.kt` for starred-safe cleanup and bulk category deletion (chunked at `<= 500` IDs to stay under SQLite's 999 bind parameter limit).

3. **`SmsRepository` Constructor Signature Lock**:
   - `app/src/test/test_comprehensive_bug_hunt_spec.py` (line 664) asserts verbatim `"private val database: TraiSmsDatabase? = null"` in `SmsRepository.kt`.
   - **Mandatory Plan Action**: Keep `SmsRepository`'s constructor signature unchanged; access `database?.pinnedThreadDao()`, `database?.starredMessageDao()`, and `database?.scheduledSmsDao()` internally with null-safe fallbacks when `database == null`.

4. **Banned Tokens Across `app/src/main/java/**/*.kt` (`FLAG_MUTABLE` & `java.net.URL`)**:
   - `app/src/test/test_incoming_message_reception_cohort_spec.py` strictly bans `\bFLAG_MUTABLE\b` across **all** `.kt` files under `app/src/main/java/` (including comments).
   - `ScamShieldDetector.kt` and all source files must avoid `\bjava\.net\.URL\b` and use Kotlin regex + `android.net.Uri`.
   - **Mandatory Plan Action**:
     - Feature 4 (`RemoteInput` inline Reply `PendingIntent`) **must** use `PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE` and **must never** contain `FLAG_MUTABLE` anywhere in `app/src/main/java/` (not even in code comments).
     - Honest Android OS nuance: On Android 12+ (`API 31+`) real SystemUI limits `fillIn` `ClipData` delivery to `FLAG_IMMUTABLE` `PendingIntent`s; strictly adhere to the zero-`FLAG_MUTABLE` security rule while safely handling null/empty `RemoteInput.getResultsFromIntent(intent)` (never sending blank replies and never canceling the notification on blank input) and exercising the full `RemoteInput.addResultsToIntent(...)` flow in Robolectric.

5. **Stacked Notification Action Slot & Verbatim Builder Contracts**:
   - `SmsNotificationHelper.kt` must retain verbatim `"applyStandardActions(newBaseBuilder())"` in at least the standard path.
   - `requestCodeForSlot(notificationId, slot)` reserves slots `0..4` (`notificationId * 8 + slot`). Use slot `5` for `"Reply"` so request codes never collide.
   - Existing tests assert exact 3-action list `["Archive", "Assign Category", "Delete"]` on `TRANSACTIONAL`, `SERVICE`, `PROMOTIONAL`, and app-lock-redacted notifications. Existing `PERSONAL` / numeric `UNKNOWN` tests query actions by title (`first { it.title.toString() == ... }`).
   - **Mandatory Plan Action**: Gate `"Reply"` strictly on `!redactPreviewForAppLock && actionableOtp == null && !isRbmAgentAddress(rawAddress) && !isPlaceholderSender(rawAddress) && !rawAddress.startsWith("GRP_") && (category == SmsCategory.PERSONAL || PhoneAndSenderNormalizer.classifySenderType(rawAddress) == SenderType.FULL_NUMERIC_PHONE)`. In the `if (canInlineReply)` branch call `applyStandardActions(newBaseBuilder().addAction(buildInlineReplyAction(...)))`, and in `else` call `applyStandardActions(newBaseBuilder())` verbatim.
   - `SmsNotificationActionReceiver.kt` must never contain `cancelAll(`, `startActivity(`, or `FLAG_MUTABLE`. On valid reply dispatch, cancel **only** that pane's `notificationId` via `NotificationManagerCompat` / `notificationHelper.cancelNotification(notificationId)`.

6. **UI Layout, Composable Signatures & Hardcoded Activity / ViewModel Locks**:
   - `InboxUiRefinementsRobolectricTest.kt` (lines 1074–1096) and `UiGlitchesAndUnreadPolishRobolectricTest.kt` (lines 339–346) enforce at `360.dp` width: single-line `"TRAISms v<ver>"` (`inbox_app_title`) with **no visual overflow**, followed horizontally by `inbox_search_toggle` and `inbox_overflow_menu_button`. Adding another `48.dp` icon button in `TopAppBar.actions` risks title ellipsis/overflow at `360.dp`.
     - **Mandatory Plan Action**: Place Starred Vault navigation inside the overflow menu (`menu_starred_vault`) in `MessagesScreen` TopAppBar (consistent with `Archived` and `Backup`), preserving `360.dp` title zero-overflow guarantees.
   - `MainActivity.kt`: Keep all 3 `LaunchedEffect(...)` header signatures verbatim; keep 20-space closing `)` indentation on `MessagesScreen(...)` and `SettingsScreen(...)`; never pass auto-delete or region-badge arguments to `MessagesScreen(...)`.
   - `MessagesScreen.kt`: Keep `displayedThreads` `remember(...)` block verbatim; keep `FAB` (`FloatingActionButton`) using `ComposeFabLightBlueBg` / `ComposeFabDarkBlueFg` with zero `Text(` inside FAB.
   - `MainViewModel.kt`: Keep `activeThreads` `if (query.isEmpty())` expression verbatim.
   - `SettingsScreen.kt`: Keep `onToggleBlockScreenshots: (Boolean) -> Unit = {}`.
   - All new parameters on existing composables (`TraiSmsTheme`, `MessagesScreen`, `ThreadRowItem`, `ThreadDetailScreen`, `ComposeSmsScreen`, `SettingsScreen`, `BackupScreen`) must have default values so all existing Robolectric callers compile unchanged.
   - **Theme Default**: Default `AppSettings.themeMode` to `AppThemeMode.LIGHT` (with `SYSTEM`, `DARK`, `AMOLED_BLACK` options in `SettingsScreen`) so all existing screenshot/UI/default-settings assertions experience zero breaking visual shifts.
   - **Permissions & Security Flags**: Zero `INTERNET`, zero `ACCESS_NETWORK_STATE`, zero `READ_PHONE_STATE` added to `AndroidManifest.xml`, single `<activity android:name=".MainActivity">`, zero `FLAG_SECURE` / `SecureFlagPolicy.SecureOn`.
   - **RBM CTA Validation Tokens**: Keep `http`, `https`, `tel`, `mailto` URL/CTA validation intact in `ThreadDetailScreen.kt`.

---

### 1.2 Minimal File Change List

#### New Files (Main Source)
1. `app/src/main/java/com/example/domain/security/ScamShieldDetector.kt` — Pure offline smishing, fake-KYC, `.apk`, raw IP, and suspicious shortened-URL analyzer (Feature 2).
2. `app/src/main/java/com/example/domain/classifier/SmartEntityExtractor.kt` — Pure offline extractor for bill due dates/amounts, flights/PNRs, IRCTC train/coach/berth details, and courier AWB codes (Feature 3).
3. `app/src/main/java/com/example/data/db/FeatureSupportEntities.kt` — Room v3 entities (`PinnedThreadEntity`, `StarredMessageEntity`, `ScheduledSmsEntity`, `ScheduledSmsStatus`) + DAOs (`PinnedThreadDao`, `StarredMessageDao`, `ScheduledSmsDao`) (Features 6, 7).
4. `app/src/main/java/com/example/data/sms/SimSubscriptionHelper.kt` — Active Dual-SIM subscription resolver (`SubscriptionManager` with `SecurityException`-safe fallback and `@VisibleForTesting` test override) (Feature 6).
5. `app/src/main/java/com/example/worker/ScheduledSmsWorker.kt` — Offline `CoroutineWorker` dispatching due pending scheduled SMS via `SmsRepository` and chaining next wake-up (Feature 6).
6. `app/src/main/java/com/example/ui/starred/StarredVaultScreen.kt` — Dedicated Starred Vault screen displaying protected starred messages with unstar and jump-to-thread actions (Feature 7).
7. `app/src/main/java/com/example/ui/common/SmartActionComponents.kt` — Shared Compose UI helpers for smart chips (`CalendarContract.Events.CONTENT_URI` launcher + 1-tap copy), scam shield link-confirmation dialog, SIM selector pill, and Schedule Send dialog (Features 2, 3, 6).

#### New Files (Tests)
8. `app/src/test/test_new_features_offline_contract_spec.py` — Locked Python contract spec validating v3 Room migration, zero banned tokens (`FLAG_MUTABLE`, `java.net.URL`, `INTERNET`, `READ_PHONE_STATE`), `RemoteInput` `FLAG_IMMUTABLE`, backup schema backward compatibility, and all new testTags.
9. `app/src/test/java/com/example/ScamAndSmartActionsRobolectricTest.kt` — Robolectric tests for Feature 2 (scam detection, badge, banner, link confirmation dialog, zero false positives on saved/TRAI DLT) and Feature 3 (bill/flight/IRCTC/AWB chips, copy PNR/AWB, `CalendarContract` intent).
10. `app/src/test/java/com/example/InlineReplyAndDualSimScheduledRobolectricTest.kt` — Robolectric tests for Feature 4 (`RemoteInput` Reply pane gating, single-pane cancellation, Room + Telephony persistence) and Feature 6 (Dual-SIM pill fallback & switching, `subscriptionId` routing, Scheduled SMS create/cancel/`ScheduledSmsWorker` execution).
11. `app/src/test/java/com/example/ThemePinnedAndStarredVaultRobolectricTest.kt` — Robolectric tests for Feature 5 (`SYSTEM`/`LIGHT`/`DARK`/`AMOLED_BLACK` palette & `#000000` surface verification, Settings persistence) and Feature 7 (pin sort within tabs, starring protection against Promotional/OTP auto-delete & bulk category delete, Starred Vault UI, v1/v2→v3 DB migration & old/new `.trai` backup compatibility).

#### Modified Files (Existing)
- Data & DB:
  - `app/src/main/java/com/example/data/db/SmsEntities.kt` — Append `val isPinned: Boolean = false` at end of `ThreadSummary`.
  - `app/src/main/java/com/example/data/db/SmsDao.kt` — Append `, 0 AS isPinned` to the 4 `ThreadSummary` `SELECT` queries; add new starred-safe ID-query & chunked delete helpers without modifying existing cleanup `@Query`s or `searchActiveThreads`.
  - `app/src/main/java/com/example/data/db/TraiSmsDatabase.kt` — Register the 3 new entities & DAOs, bump `version = 3`, define & register `MIGRATION_2_3`.
  - `app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt` — Add `AppThemeMode` enum + `themeMode: AppThemeMode = AppThemeMode.LIGHT` on `AppSettings`.
  - `app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt` — Add optional defaulted `pinnedThreadKeys`, `starredMessageFingerprints`, `scheduledMessages` fields on `EncryptedBackupPayload` (keeping `formatVersion = 1`).
- SMS, Notifications & Workers:
  - `app/src/main/java/com/example/data/sms/SystemSmsHelper.kt` — Add `subscriptionId: Int = -1` parameter to `sendMultipartSms` and pass through to `resolveSmsManager(subscriptionId)`.
  - `app/src/main/java/com/example/data/sms/SmsRepository.kt` — Add `subscriptionId: Int = -1` on `sendOutgoingSms`/`sendOutgoingMms`; pin sorting/toggle; star toggle + starred-safe OTP/Promo auto-delete & bulk category delete + Starred Vault flow; scheduled SMS CRUD; extended `.trai` backup export/restore.
  - `app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt` — Add `RemoteInput` `"Reply"` action (slot `5`, `FLAG_IMMUTABLE`) on eligible `Personal`/numeric-phone panes.
  - `app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt` — Handle `ACTION_INLINE_REPLY`, persist & dispatch reply, mark thread read, cancel only that `notificationId`.
  - `app/src/main/java/com/example/worker/WorkScheduler.kt` — Add `scheduleScheduledSms(...)` for due/pending offline dispatch.
- UI & Theme:
  - `app/src/main/java/com/example/ui/theme/Color.kt` — Add Dark & AMOLED `#000000` surface/text/category color tokens alongside untouched light tokens.
  - `app/src/main/java/com/example/ui/theme/Theme.kt` — Support `AppThemeMode` (`SYSTEM`, `LIGHT`, `DARK`, `AMOLED_BLACK`) + `LocalIsDarkTheme` / `LocalIsAmoledTheme`.
  - `app/src/main/java/com/example/ui/common/CategoryUiHelpers.kt` — Add `SmsCategory.visualStyle(isDark: Boolean)` overload preserving 0-arg `visualStyle()`.
  - `app/src/main/java/com/example/ui/common/ThreadRowItem.kt` — Render scam warning badge, smart action chips, pin indicator, pin toggle hook, and dark/AMOLED surface contrast.
  - `app/src/main/java/com/example/ui/messages/MessagesScreen.kt` — Add overflow menu `"Starred Vault"` item (`menu_starred_vault`), thread long-press pin option, dark/AMOLED surface harmony.
  - `app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt` — Scam Shield banner + flagged URL confirmation dialog, smart action chips inside bubbles, message star toggle, thread pin action, Dual-SIM pill, Send Later trigger + pending scheduled banner, dark/AMOLED bubble/container colors.
  - `app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt` — Dual-SIM pill, Send Later trigger + scheduling flow, dark/AMOLED surface contrast.
  - `app/src/main/java/com/example/ui/settings/SettingsScreen.kt` — Theme mode selector card (`System`, `Light`, `Dark`, `AMOLED Black`) + dark/AMOLED card contrast.
  - `app/src/main/java/com/example/ui/archive/ArchiveScreen.kt`, `app/src/main/java/com/example/ui/backup/BackupScreen.kt`, `app/src/main/java/com/example/ui/thread/MmsUiComponents.kt` — Replace any bright hardcoded light fills with theme-aware dark/AMOLED support.
  - `app/src/main/java/com/example/ui/MainViewModel.kt` — Expose theme mode setter, pin toggle, star toggle + starred messages flow, scheduled SMS actions, Dual-SIM active selection.
  - `app/src/main/java/com/example/MainActivity.kt` — Wire `TraiSmsTheme(themeMode = settings.themeMode)`, edge-to-edge system bar dark/light switching, and `Screen.StarredVault` route.
- Existing Test Migration Updates Only:
  - `app/src/test/test_mms_rcs_default_sms_spec.py` (lines 718, 721: update DB version expectation `2 -> 3` and `MIGRATION_1_2, MIGRATION_2_3`).
  - `app/src/test/java/com/example/ApkUpgradeAndMigrationRobolectricTest.kt` (lines 190, 247, 492: add `TraiSmsDatabase.MIGRATION_2_3`).
  - `app/src/test/java/com/example/MmsRcsDefaultSmsRobolectricTest.kt` (line 415: add `TraiSmsDatabase.MIGRATION_2_3`).

---

## 2. Exact File Paths, Room v3 `MIGRATION_2_3` SQL & Module Signatures

### 2.1 Room Schema v3 & `MIGRATION_2_3` (`TraiSmsDatabase.kt`, `FeatureSupportEntities.kt`, `SmsEntities.kt`, `SmsDao.kt`)

#### `SmsEntities.kt` (minimal additive change)
- `ThreadSummary`: keep existing 17 parameters in exact order and append:
  ```kotlin
  val isPinned: Boolean = false
  ```

#### `FeatureSupportEntities.kt` (`com.example.data.db`)
```kotlin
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
}

@Dao
interface StarredMessageDao {
    @Query("SELECT messageId FROM starred_messages ORDER BY starredAtMillis DESC")
    fun observeStarredMessageIds(): Flow<List<Long>>

    @Query("SELECT messageId FROM starred_messages")
    suspend fun getAllStarredMessageIds(): List<Long>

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
}
```

#### `TraiSmsDatabase.kt` (`version = 3`, `MIGRATION_2_3` SQL)
- `@Database(entities = [SmsMessageEntity::class, SenderCategoryRuleEntity::class, MmsAttachmentEntity::class, PinnedThreadEntity::class, StarredMessageEntity::class, ScheduledSmsEntity::class], version = 3, exportSchema = false)`
- Add abstract DAOs: `abstract fun pinnedThreadDao(): PinnedThreadDao`, `abstract fun starredMessageDao(): StarredMessageDao`, `abstract fun scheduledSmsDao(): ScheduledSmsDao`.
- Register `.addMigrations(MIGRATION_1_2, MIGRATION_2_3)` in `getInstance(...)`.
- Exact non-destructive SQL in `MIGRATION_2_3 = object : Migration(2, 3)`:
  ```sql
  CREATE TABLE IF NOT EXISTS `pinned_threads` (
      `threadKey` TEXT NOT NULL,
      `pinnedAtMillis` INTEGER NOT NULL,
      PRIMARY KEY(`threadKey`)
  );
  CREATE TABLE IF NOT EXISTS `starred_messages` (
      `messageId` INTEGER NOT NULL,
      `threadKey` TEXT NOT NULL,
      `starredAtMillis` INTEGER NOT NULL,
      PRIMARY KEY(`messageId`)
  );
  CREATE INDEX IF NOT EXISTS `index_starred_messages_threadKey` ON `starred_messages` (`threadKey`);
  CREATE INDEX IF NOT EXISTS `index_starred_messages_starredAtMillis` ON `starred_messages` (`starredAtMillis`);
  CREATE TABLE IF NOT EXISTS `scheduled_messages` (
      `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
      `threadKey` TEXT NOT NULL,
      `recipientsJson` TEXT NOT NULL,
      `body` TEXT NOT NULL,
      `subscriptionId` INTEGER NOT NULL,
      `scheduledAtMillis` INTEGER NOT NULL,
      `status` TEXT NOT NULL,
      `createdAtMillis` INTEGER NOT NULL,
      `failureReason` TEXT
  );
  CREATE INDEX IF NOT EXISTS `index_scheduled_messages_threadKey` ON `scheduled_messages` (`threadKey`);
  CREATE INDEX IF NOT EXISTS `index_scheduled_messages_status_scheduledAtMillis` ON `scheduled_messages` (`status`, `scheduledAtMillis`);
  ```

#### `SmsDao.kt` (additive non-breaking updates)
- Append `, 0 AS isPinned` to `SELECT` projections of `observeCategoryThreads`, `observeUnreadCategoryThreads`, `searchActiveThreads`, and `observeArchivedThreads` only.
- Add starred-safe helper queries (keep existing `deleteExpiredPromotionalMessages` and `deleteExpiredOtpMessages` intact):
  ```kotlin
  @Query("SELECT id FROM sms_messages WHERE category = 'PROMOTIONAL' AND isArchived = 0 AND timestampMillis < :cutoffMillis")
  suspend fun getExpiredPromotionalMessageIds(cutoffMillis: Long): List<Long>

  @Query("SELECT id FROM sms_messages WHERE extractedOtp IS NOT NULL AND isArchived = 0 AND timestampMillis < :cutoffMillis")
  suspend fun getExpiredOtpMessageIds(cutoffMillis: Long): List<Long>

  @Query("SELECT id FROM sms_messages WHERE category = :category AND isArchived = 0")
  suspend fun getActiveMessageIdsByCategory(category: String): List<Long>

  @Query("SELECT systemSmsId FROM sms_messages WHERE id IN (:ids) AND systemSmsId > 0")
  suspend fun getSystemSmsIdsForMessageIds(ids: List<Long>): List<Long>

  @Query("SELECT systemMmsId FROM sms_messages WHERE id IN (:ids) AND systemMmsId > 0")
  suspend fun getSystemMmsIdsForMessageIds(ids: List<Long>): List<Long>

  @Query("SELECT localFilePath FROM mms_attachments WHERE messageId IN (:messageIds) AND localFilePath != ''")
  suspend fun getAttachmentPathsForMessageIds(messageIds: List<Long>): List<String>

  @Query("DELETE FROM mms_attachments WHERE messageId IN (:messageIds)")
  suspend fun deleteAttachmentsForMessageIds(messageIds: List<Long>): Int

  @Query("DELETE FROM sms_messages WHERE id IN (:ids)")
  suspend fun deleteMessagesByIds(ids: List<Long>): Int

  @Query("SELECT * FROM sms_messages WHERE id IN (:ids) ORDER BY timestampMillis DESC")
  suspend fun getMessagesByIds(ids: List<Long>): List<SmsMessageEntity>
  ```

---

### 2.2 Feature 2 — Offline Smishing & Fake-KYC Scam Shield

- File: `app/src/main/java/com/example/domain/security/ScamShieldDetector.kt`
- Package: `com.example.domain.security`
- Banned-import note: **Do NOT import `java.net.URL`**; use Kotlin regex + `android.net.Uri` / pure string host matching.
- Public API:
  ```kotlin
  data class ScamAssessment(
      val isSuspicious: Boolean,
      val riskScore: Int,
      val reasons: List<String>,
      val detectedUrls: List<String>,
      val hasApkLink: Boolean,
      val hasRawIpUrl: Boolean,
      val hasShortenerUrl: Boolean,
      val isVerifiedDltHeader: Boolean
  )

  object ScamShieldDetector {
      fun assess(
          rawAddress: String,
          body: String,
          isSavedContact: Boolean,
          category: SmsCategory,
          senderType: SenderType = PhoneAndSenderNormalizer.classifySenderType(rawAddress)
      ): ScamAssessment
  }
  ```
- Detection Logic:
  1. Extract URLs cleanly (`https?://...`, bare raw IPv4 URLs, known shortener domains `bit.ly`, `tinyurl.com`, `cutt.ly`, `rb.gy`, `shorturl.at`, `is.gd`, `t.co`, `ow.ly`, `tiny.cc`, `goo.gl`).
  2. Verified sender check: `isVerifiedDltHeader = senderType == SenderType.TRAI_HEADER` (matching standard TRAI suffixes `-T`, `-S`, `-G`, `-P`) or `PhoneAndSenderNormalizer.isRbmAgentAddress(rawAddress)`.
  3. Unconditional high-severity flags (even on contacts/headers): `.apk` download URL, raw IPv4 URL (`http(s)://\d+\.\d+\.\d+\.\d+...`).
  4. Unverified sender (`!isSavedContact && !isVerifiedDltHeader`) high-risk scam patterns:
     - Electricity / utility disconnection tonight (`electricity|power|bijli|bescom|msedcl|water|gas` + `disconnect|cut off|tonight|pm|update`)
     - Fake PAN / Aadhaar / KYC / bank suspension (`kyc|pan|aadhaar|aadhar|upi|yono|bank account|atm|card|sim` + `blocked|suspend|freeze|frozen|deactivate|expir|verify now|update immediately`)
     - Customs / courier parcel arrest/seizure (`customs|fedex|dhl|bluedart|parcel|courier|consignment|trai` + `seized|held|illegal|arrest|police|cbi|penalty|clearance`)
     - Shortener URL + urgency/credential/payment action verb (`verify|click|update|blocked|urgent|today|tonight|download|claim|prize|lottery|loan`).
  5. Safe default for legitimate TRAI headers without `.apk`/raw-IP and saved contacts without `.apk`/raw-IP.
- UI Flow:
  - `ThreadRowItem`: Displays `scam_warning_badge_<threadKey>` when latest message assesses as suspicious.
  - `ThreadDetailScreen`: Renders `scam_shield_banner` summarizing reasons + unverified sender warning when any incoming thread message is flagged. Extracted URLs in flagged messages open via `scam_link_confirm_dialog` showing full URL & warning before calling `Intent(Intent.ACTION_VIEW, Uri.parse(normalizedSafeHttpUrl))` (`http`/`https` only; preserves RBM CTA scheme validation).

---

### 2.3 Feature 3 — Smart Action Chips for Travel, Bills & Deliveries

- File: `app/src/main/java/com/example/domain/classifier/SmartEntityExtractor.kt`
- Package: `com.example.domain.classifier`
- Public API:
  ```kotlin
  enum class SmartEntityKind { BILL_DUE, FLIGHT_TRAVEL, TRAIN_IRCTC, DELIVERY_AWB }

  data class SmartActionChip(
      val kind: SmartEntityKind,
      val label: String,
      val copyValue: String? = null,
      val calendarTitle: String? = null,
      val calendarDescription: String? = null,
      val eventStartMillis: Long? = null,
      val eventEndMillis: Long? = null,
      val allDay: Boolean = false
  )

  object SmartEntityExtractor {
      fun extract(
          rawAddress: String,
          body: String,
          category: SmsCategory,
          messageTimestampMillis: Long = System.currentTimeMillis(),
          isSuspiciousScam: Boolean = false
      ): List<SmartActionChip>
  }
  ```
- Extraction Rules:
  - Suppressed if `isSuspiciousScam == true` or `category == SmsCategory.PROMOTIONAL`. Works across `TRANSACTIONAL`, `SERVICE`, `GOVERNMENT`, and non-scam `PERSONAL` (e.g. forwarded tickets/bills).
  - **`BILL_DUE`**: Currency amount (`Rs.` / `INR` / `₹`) + due date (`dd MMM yyyy`, `dd-MM-yyyy`, `dd/MM/yyyy`, `dd-MMM`, etc.) → calendar chip scheduling reminder at 09:00–10:00 local on the due date (`CalendarContract.Events.CONTENT_URI`).
  - **`FLIGHT_TRAVEL`**: Airline flight number (e.g., `6E-204`, `AI 101`, `UK-815`, `QP-1302`, etc. with flight/boarding/departure context) + 6-char PNR + optional departure date/time → `Copy PNR: <PNR>` + `Add Flight to Calendar`.
  - **`TRAIN_IRCTC`**: 10-digit PNR (`PNR[: ]+\d{10}` with IRCTC/Train/Coach/Berth context) + optional Train number / Coach & Berth (`B2/45`) / DOJ → `Copy PNR: <PNR>` + `Add Train to Calendar`.
  - **`DELIVERY_AWB`**: Courier/AWB/Tracking context + alphanumeric AWB tracking ID (8–22 chars with at least 1 digit) → `Copy AWB: <AWB>` (+ optional delivery date calendar reminder).
- UI Helper (`SmartActionComponents.kt`):
  - `fun launchLocalCalendarInsert(context: Context, chip: SmartActionChip): Boolean` builds `Intent(Intent.ACTION_INSERT).apply { data = CalendarContract.Events.CONTENT_URI; ... }` and wraps `context.startActivity(intent)` in `runCatching` (showing fallback snackbar if no calendar app installed).

---

### 2.4 Feature 4 — Inline "Reply" on Notification Panes (`RemoteInput`)

- Constants (`SmsNotificationHelper.kt`):
  - `const val ACTION_INLINE_REPLY = "com.example.action.NOTIFICATION_INLINE_REPLY"`
  - `const val KEY_TEXT_REPLY = "key_text_reply"`
  - `private const val SLOT_INLINE_REPLY = 5` (via existing `requestCodeForSlot(notificationId, 5)`)
- Eligibility Predicate (exported/internal for unit testing):
  - `internal fun isInlineReplyEligible(rawAddress: String, category: SmsCategory, actionableOtp: String?, redactPreviewForAppLock: Boolean): Boolean`
  - Returns `true` **iff**: `!redactPreviewForAppLock && actionableOtp == null && !PhoneAndSenderNormalizer.isRbmAgentAddress(rawAddress) && !PhoneAndSenderNormalizer.isPlaceholderSender(rawAddress) && !rawAddress.startsWith("GRP_") && (category == SmsCategory.PERSONAL || PhoneAndSenderNormalizer.classifySenderType(rawAddress) == SenderType.FULL_NUMERIC_PHONE)`.
- `PendingIntent` Flag Rule:
  - **STRICT**: Use `PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE` ONLY. Zero `\bFLAG_MUTABLE\b` tokens anywhere in `app/src/main/java/`.
  - Keep `"applyStandardActions(newBaseBuilder())"` verbatim in `SmsNotificationHelper.kt` (`else` path when `!canInlineReply`), and use `applyStandardActions(newBaseBuilder().addAction(replyAction))` when `canInlineReply`.
- Receiver Behavior (`SmsNotificationActionReceiver.kt`):
  - Handle `ACTION_INLINE_REPLY` asynchronously via `goAsync()`:
    1. Extract `replyText = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT_REPLY)?.toString()?.trim()`.
    2. If `replyText.isNullOrEmpty()` -> finish cleanly without sending or canceling notification.
    3. Read `address = intent.getStringExtra(EXTRA_ADDRESS)` and `threadKey`, `notificationId`, `messageId`, `subscriptionId = intent.getIntExtra(EXTRA_SUBSCRIPTION_ID, -1)`.
    4. Call `appContainer.smsRepository.sendOutgoingSms(destinationAddress = address, body = replyText, replyToMessageId = messageId.takeIf { it > 0L }, subscriptionId = subscriptionId)`.
    5. On success, mark thread read (`smsRepository.markThreadRead(threadKey)`) and dismiss **only** `notificationId` (`notificationHelper.cancelNotification(notificationId)` — **never** `cancelAll(` or `startActivity(`).

---

### 2.5 Feature 5 — True OLED Black & System-Adaptive Dark Theme

- `EncryptedSettingsStore.kt`:
  ```kotlin
  @Serializable
  enum class AppThemeMode {
      SYSTEM,
      LIGHT,
      DARK,
      AMOLED_BLACK
  }
  ```
  Append `val themeMode: AppThemeMode = AppThemeMode.LIGHT` to `AppSettings` (keeps `ignoreUnknownKeys = true` & `encodeDefaults = true` 100% compatible with older settings payloads and existing unit tests).
- `Color.kt`:
  - Keep existing Light colors & `ComposeFabLightBlueBg` / `ComposeFabDarkBlueFg` untouched.
  - Add `DarkColorPalette` tokens (slate `#0E1318` / `#121820` surfaces, high-contrast light inks) and `AmoledColorPalette` tokens (`AmoledBlack = Color(0xFF000000)` background, surface, `surfaceContainerLowest`; elevated dark charcoal cards `#0D0D0D` / `#141414` with subtle borders `#262626` for crisp bubble & card separation).
- `Theme.kt`:
  - `val LocalIsDarkTheme = compositionLocalOf { false }`
  - `val LocalIsAmoledTheme = compositionLocalOf { false }`
  - Signature preserving 100% backward compatibility:
    ```kotlin
    @Composable
    fun TraiSmsTheme(
        darkTheme: Boolean = isSystemInDarkTheme(),
        themeMode: AppThemeMode? = null,
        content: @Composable () -> Unit
    )
    ```
    When `themeMode == null`, behaves identically to `darkTheme`. When `themeMode != null`:
    - `LIGHT` → light colorScheme
    - `DARK` → dark colorScheme
    - `AMOLED_BLACK` → pure `#000000` AMOLED colorScheme
    - `SYSTEM` → `isSystemInDarkTheme()` switches between dark/light colorScheme.
- `CategoryUiHelpers.kt`:
  - Keep `fun SmsCategory.visualStyle(): CategoryVisualStyle` untouched.
  - Add `fun SmsCategory.visualStyle(isDark: Boolean): CategoryVisualStyle` providing darkened translucent fills + bright high-contrast foreground text/border colors when `isDark == true`.
- `MainActivity.kt`:
  - Compute `effectiveDarkTheme` from `settings.themeMode` & `isSystemInDarkTheme()`; update `enableEdgeToEdge(statusBarStyle = ..., navigationBarStyle = ...)` dynamically inside `SideEffect`/`LaunchedEffect(effectiveDarkTheme)`.
- `SettingsScreen.kt`:
  - Add `themeMode: AppThemeMode = AppThemeMode.LIGHT` and `onUpdateThemeMode: (AppThemeMode) -> Unit = {}` parameters (defaulted!).
  - Render `settings_theme_mode_card` with 4 selectable options (`System`, `Light`, `Dark`, `AMOLED Black`).

---

### 2.6 Feature 6 — Dual-SIM Selector & Scheduled SMS ("Send Later")

- `SimSubscriptionHelper.kt` (`com.example.data.sms`):
  ```kotlin
  data class SimSlotInfo(
      val subscriptionId: Int,
      val simSlotIndex: Int,
      val displayName: String,
      val carrierName: String
  ) {
      val shortLabel: String get() = "SIM ${simSlotIndex + 1}"
      val pillLabel: String get() = carrierName.ifBlank { displayName }.let { "SIM ${simSlotIndex + 1} · $it" }
  }

  object SimSubscriptionHelper {
      @VisibleForTesting internal var testSimSlotsOverride: List<SimSlotInfo>? = null

      fun getActiveSimSlots(context: Context): List<SimSlotInfo> // SecurityException-safe SubscriptionManager query; zero READ_PHONE_STATE manifest permission added
  }
  ```
- Outgoing Subscription Routing:
  - `SystemSmsHelper.sendMultipartSms(..., subscriptionId: Int = -1): Result<Unit>` routes through `resolveSmsManager(subscriptionId)` and optionally writes `"sub_id"` in `Telephony.Sms.Sent` when `subscriptionId >= 0`.
  - `SmsRepository.sendOutgoingSms(..., subscriptionId: Int = -1): Result<String>` and `sendOutgoingMms(..., subscriptionId: Int = -1): Result<String>`.
- Scheduled SMS Repository & Worker:
  - `SmsRepository`:
    - `suspend fun scheduleSms(recipients: List<String>, body: String, scheduledAtMillis: Long, subscriptionId: Int = -1): Result<ScheduledSmsEntity>` (inserts `ScheduledSmsEntity` and invokes `WorkScheduler.scheduleScheduledSms(context, scheduledAtMillis)`)
    - `suspend fun cancelScheduledSms(scheduledId: Long): Result<Unit>`
    - `fun observePendingScheduledForThread(threadKey: String): Flow<List<ScheduledSmsEntity>>`
    - `fun observeAllPendingScheduled(): Flow<List<ScheduledSmsEntity>>`
  - `WorkScheduler.kt`:
    - `fun scheduleScheduledSms(context: Context, triggerAtMillis: Long)` (`OneTimeWorkRequestBuilder<ScheduledSmsWorker>`, unique work `"trai_scheduled_sms_dispatch"`, `ExistingWorkPolicy.REPLACE`, delay `maxOf(0L, triggerAtMillis - System.currentTimeMillis())`, zero network constraints).
  - `ScheduledSmsWorker.kt`:
    - Queries `scheduledSmsDao.getDuePendingMessages(nowMillis)`. For single recipient calls `smsRepository.sendOutgoingSms(recipient, entity.body, subscriptionId = entity.subscriptionId)`; for multi-recipient calls `smsRepository.sendOutgoingMms(recipients, entity.body, attachments = emptyList(), subscriptionId = entity.subscriptionId)` (or per-recipient SMS fallback if needed). Updates status to `SENT` or `FAILED`, then queries `getNextPendingScheduledAtMillis()` and reschedules `WorkScheduler` if any remain.

---

### 2.7 Feature 7 — Pinned Conversations & Starred Vault + Backup Compatibility

- `SmsRepository.kt`:
  - `suspend fun togglePinThread(threadKey: String): Boolean`
  - `suspend fun setThreadPinned(threadKey: String, pinned: Boolean)`
  - Combine `PinnedThreadDao.observePinnedThreadKeys()` on `observeCategoryThreads`, `observeUnreadCategoryThreads`, and `searchActiveThreads` (inject `isPinned` and sort `isPinned` descending then `latestTimestampMillis` descending).
  - `suspend fun toggleStarMessage(messageId: Long, threadKey: String): Boolean`
  - `fun observeStarredMessageIds(): Flow<Set<Long>>`
  - `fun observeStarredMessages(): Flow<List<SmsMessageEntity>>`
  - **Starred Deletion Protection** inside `SmsRepository`:
    - `cleanupExpiredPromotionalMessages(...)` (used by `PromotionalCleanupWorker`): fetch `getExpiredPromotionalMessageIds(cutoff)`, subtract `starredMessageDao.getAllStarredMessageIds().toSet()`, delete remaining in chunks of `<= 500` (with Telephony/MMS/attachment file cleanup).
    - `cleanupExpiredOtpMessages(...)` (used by `OtpCleanupWorker`): fetch `getExpiredOtpMessageIds(cutoff)`, subtract `starredIds`, delete remaining in chunks of `<= 500`.
    - Bulk category delete (`deleteAllCategoryMessages` / `deletePromotionalMessages` / etc.): fetch `getActiveMessageIdsByCategory(category)`, subtract `starredIds`, delete remaining in chunks of `<= 500` and return counts of deleted & protected starred messages.
- `BackupCryptoEngine.kt` & `SmsRepository.kt` `.trai` Backup Extension:
  ```kotlin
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
      val createdAtMillis: Long
  )
  ```
  Append with defaults to `EncryptedBackupPayload` (`formatVersion = 1` stays unchanged!):
  - `val pinnedThreadKeys: List<String> = emptyList()`
  - `val starredMessageFingerprints: List<StarredBackupFingerprint> = emptyList()`
  - `val scheduledMessages: List<ScheduledBackupRecord> = emptyList()`
  Restore handles legacy `.trai` backups cleanly via defaults (`emptyList()`), restores pins, resolves `starredMessageFingerprints` against imported `sms_messages` IDs, and re-enqueues any still-future `PENDING` `scheduledMessages`.

---

## 3. Exact Compose `Modifier.testTag(...)` Selectors (All 6 Features)

| Feature | Screen / Component | `Modifier.testTag(...)` Selector | Purpose |
|---|---|---|---|
| **F2: Scam Shield** | `ThreadRowItem` | `scam_warning_badge_${thread.threadKey}` | Compact scam/unverified-sender warning chip on inbox row |
| F2 | `ThreadDetailScreen` | `scam_shield_banner` | High-visibility warning banner listing scam reasons at top of thread |
| F2 | `ThreadDetailScreen` | `scam_link_chip_${msg.id}_$idx` | Clickable flagged-link pill inside scam-flagged message bubble |
| F2 | `ThreadDetailScreen` | `scam_link_confirm_dialog` | Confirmation `AlertDialog` shown before opening URL in flagged message |
| F2 | `ThreadDetailScreen` | `scam_link_cancel_button` | Dismiss/cancel button inside `scam_link_confirm_dialog` |
| F2 | `ThreadDetailScreen` | `scam_link_proceed_button` | Proceed-anyway button inside `scam_link_confirm_dialog` |
| **F3: Smart Chips** | `ThreadRowItem` | `smart_row_chip_${thread.threadKey}_$idx` | Compact smart bill/travel/AWB preview chip on inbox row (alongside untouched `copy_otp_chip_*`) |
| F3 | `ThreadDetailScreen` | `smart_copy_chip_${msg.id}_$idx` | 1-tap copy chip for PNR / courier AWB tracking code on message bubble |
| F3 | `ThreadDetailScreen` | `smart_calendar_chip_${msg.id}_$idx` | 1-tap "Add Reminder to Calendar" chip launching `CalendarContract.Events.CONTENT_URI` |
| **F5: Theme** | `SettingsScreen` | `settings_theme_mode_card` | Appearance / Theme selector card in `SettingsScreen` |
| F5 | `SettingsScreen` | `theme_option_system` | System-adaptive theme choice |
| F5 | `SettingsScreen` | `theme_option_light` | Light theme choice (default) |
| F5 | `SettingsScreen` | `theme_option_dark` | Standard Dark theme choice |
| F5 | `SettingsScreen` | `theme_option_amoled_black` | True `#000000` OLED Black theme choice |
| **F6: Dual-SIM** | `ThreadDetailScreen` / `ComposeSmsScreen` | `sim_selector_pill` | Switcher pill visible when >= 2 active SIM subscriptions are available |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `sim_option_${slot.subscriptionId}` | Individual SIM slot option when chooser menu opens (>2 SIMs or dropdown) |
| **F6: Send Later** | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_sms_button` | "Send Later" clock icon button in composer bar |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_sms_dialog` | Time-selection dialog for scheduling SMS |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_preset_15m` | "+15 min" quick preset chip |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_preset_1h` | "+1 hour" quick preset chip |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_preset_tomorrow_9am` | "Tomorrow 9:00 AM" quick preset chip |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_custom_datetime_button` | Custom date & time selector trigger |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_confirm_button` | Confirm scheduling action button |
| F6 | `ThreadDetailScreen` / `ComposeSmsScreen` | `schedule_cancel_button` | Dismiss schedule dialog button |
| F6 | `ThreadDetailScreen` | `scheduled_sms_banner_${item.id}` | Pending scheduled message card displayed in thread |
| F6 | `ThreadDetailScreen` | `cancel_scheduled_sms_button_${item.id}` | Cancel button on pending scheduled SMS banner |
| **F7: Pinned** | `ThreadRowItem` | `pinned_indicator_${thread.threadKey}` | Pin badge icon rendered on pinned thread rows |
| F7 | `ThreadRowItem` (long-press menu) | `thread_pin_action_${thread.threadKey}` | Context-menu Pin/Unpin action on conversation row |
| F7 | `ThreadDetailScreen` TopAppBar | `thread_pin_toggle_button` | Top-bar Pin/Unpin toggle icon button in thread detail |
| **F7: Starred Vault** | `MessagesScreen` overflow menu | `menu_starred_vault` | Overflow menu entry opening Starred Vault (preserves 360dp TopAppBar width) |
| F7 | `ThreadDetailScreen` | `star_message_button_${msg.id}` | Star/Unstar icon button on individual message bubble |
| F7 | `StarredVaultScreen` | `starred_vault_screen` | Root screen container (`LazyColumn` / `Scaffold`) |
| F7 | `StarredVaultScreen` | `starred_vault_empty_state` | Empty-state view when zero messages are starred |
| F7 | `StarredVaultScreen` | `starred_vault_item_${msg.id}` | Clickable starred message card navigating to source thread |
| F7 | `StarredVaultScreen` | `unstar_message_button_${msg.id}` | Unstar action button inside Starred Vault row |

*(Note: Feature 4 is a system notification `RemoteInput` action using `Notification.Action` title `"Reply"`, `KEY_TEXT_REPLY = "key_text_reply"`, and slot `5`, requiring no Compose `testTag`.)*

---

## 4. Verified Fast Build & Test Commands

Use this environment setup for all build and Gradle commands:
```bash
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export PATH="$HOME/.maestro/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/bin:$JAVA_HOME/bin:$PATH"
```

1. **Fast Compile & Resource Verification (Kotlin Main + Unit Tests)** *(baseline verified: `BUILD SUCCESSFUL in 2s`)*:
   ```bash
   gradle :app:processDebugResources :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --console=plain
   ```
2. **All Python Static Security & Spec Suites** *(baseline verified: `Ran 112 tests in 2.756s`, `OK`)*:
   ```bash
   python3 -m unittest discover -s app/src/test -p "test_*.py" -v
   ```
3. **TRAI Simulator Classifier Self-Test** *(baseline verified: `25 scenarios verified`, exit 0)*:
   ```bash
   python3 tools/trai_message_simulator.py --self-test
   ```
4. **Targeted New-Feature & Migration Robolectric Suites (fast inner loop)**:
   ```bash
   gradle :app:testDebugUnitTest \
     --tests "com.example.ApkUpgradeAndMigrationRobolectricTest" \
     --tests "com.example.SmsNotificationActionsRobolectricTest" \
     --tests "com.example.ScamAndSmartActionsRobolectricTest" \
     --tests "com.example.InlineReplyAndDualSimScheduledRobolectricTest" \
     --tests "com.example.ThemePinnedAndStarredVaultRobolectricTest" \
     --console=plain
   ```
5. **Full Unit & Robolectric Regression Suite + Debug/Release APKs (final gate)**:
   ```bash
   gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --console=plain
   ```

---

## 5. Acceptance Checklist (1:1 Mapped to Features 2–7 & Non-Regression Guardrails)

### Feature 2 — Offline Smishing & Fake-KYC Scam Shield
- [x] `ScamShieldDetector.assess(...)` detects unsaved-number electricity-disconnection scams, fake PAN/Aadhaar/KYC suspension lures, customs/FedEx parcel arrest lures, `.apk` download links, raw IPv4 URLs, and urgency+shortener combinations 100% offline with zero network calls or `java.net.URL` imports.
- [x] Saved contacts (without `.apk` or raw IPv4 URLs) and verified TRAI `-T`/`-S`/`-G`/`-P` DLT headers (without `.apk` or raw IPv4 URLs) are not false-flagged.
- [x] `ThreadRowItem` displays `scam_warning_badge_<threadKey>` when the thread's latest incoming message is flagged.
- [x] `ThreadDetailScreen` displays `scam_shield_banner` when flagged messages exist and intercepts URL taps via `scam_link_confirm_dialog` (`scam_link_cancel_button` / `scam_link_proceed_button`), preserving existing RBM CTA URL scheme checks.

### Feature 3 — Smart Action Chips for Travel, Bills & Deliveries
- [x] `SmartEntityExtractor.extract(...)` parses bill amounts + due dates, flight numbers + PNRs, IRCTC train/PNR/coach/berth details, and courier AWB tracking codes 100% offline (and suppresses extraction on promotional spam or scam-flagged messages).
- [x] `ThreadRowItem` shows concise `smart_row_chip_<threadKey>_<idx>` chips without disrupting `copy_otp_chip_<threadKey>` or single-line row layout.
- [x] `ThreadDetailScreen` renders `smart_copy_chip_<msgId>_<idx>` (copies PNR/AWB to clipboard) and `smart_calendar_chip_<msgId>_<idx>` (fires `Intent(Intent.ACTION_INSERT)` on `CalendarContract.Events.CONTENT_URI` with pre-populated title, description, and timestamps, safely catching `ActivityNotFoundException`).

### Feature 4 — Inline `Reply` on Personal Notification Panes (`RemoteInput`)
- [x] `SmsNotificationHelper` attaches `RemoteInput` `"Reply"` action (`KEY_TEXT_REPLY = "key_text_reply"`, slot `5`) using strictly `PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE` (zero `FLAG_MUTABLE` tokens anywhere in `app/src/main/java/`).
- [x] `"Reply"` is added **only** on non-redacted, non-OTP, non-RBM, non-group `Personal` or numeric-phone notifications; `TRANSACTIONAL`, `SERVICE`, `PROMOTIONAL`, OTP, RBM, group MMS, and redacted notifications retain exact existing 3-action structure `["Archive", "Assign Category", "Delete"]`, and `"applyStandardActions(newBaseBuilder())"` stays verbatim.
- [x] `SmsNotificationActionReceiver` handles `ACTION_INLINE_REPLY`: skips empty/null replies, sends non-empty replies via `SmsRepository.sendOutgoingSms`, persists in Room & Telephony (when Default SMS App), marks thread read, and cancels **only** that pane's `notificationId` (no `cancelAll(`, no `startActivity(`).

### Feature 5 — True OLED Black & System-Adaptive Dark Theme
- [x] `AppThemeMode` (`SYSTEM`, `LIGHT`, `DARK`, `AMOLED_BLACK`) persists in `EncryptedSettingsStore` (`AppSettings.themeMode`), defaulting to `AppThemeMode.LIGHT` and tolerating older settings JSON via `ignoreUnknownKeys = true`.
- [x] `TraiSmsTheme` supports `AMOLED_BLACK` pure `#000000` background/surface contrast, `DARK`, `LIGHT`, and `SYSTEM`, keeping backward compatibility for existing 0-arg / `darkTheme`-only callers.
- [x] `MainActivity` updates edge-to-edge system bar styles dynamically per theme mode; `SettingsScreen` renders `settings_theme_mode_card` with all 4 theme options; `SmsCategory.visualStyle(isDark)` + screen surfaces/bubbles/dialogs remain high-contrast across all 4 modes.

### Feature 6 — Dual-SIM Selector & Scheduled SMS ("Send Later")
- [x] `SimSubscriptionHelper` queries `SubscriptionManager` safely without adding `READ_PHONE_STATE` to `AndroidManifest.xml`, falling back cleanly when permission is absent or `< 2` SIMs exist.
- [x] `sim_selector_pill` appears in `ComposeSmsScreen` and `ThreadDetailScreen` when `>= 2` active SIMs are present and routes chosen `subscriptionId` through `SmsRepository.sendOutgoingSms` / `sendOutgoingMms` and `SystemSmsHelper.sendMultipartSms` / `sendMultimediaMessage`.
- [x] `scheduled_messages` table, `ScheduledSmsDao`, `WorkScheduler.scheduleScheduledSms`, and `ScheduledSmsWorker` schedule, persist encrypted, cancel (`cancel_scheduled_sms_button_<id>`), and dispatch due SMS offline via `WorkManager`.
- [x] `schedule_sms_button` opens `schedule_sms_dialog` with presets and custom date/time validation rejecting past timestamps; pending scheduled messages render cleanly in `ThreadDetailScreen` (`scheduled_sms_banner_<id>`).

### Feature 7 — Pinned Conversations & Starred Vault
- [x] `pinned_threads` & `PinnedThreadDao` support pinning/unpinning from both `ThreadRowItem` context menu (`thread_pin_action_<threadKey>`) and `ThreadDetailScreen` (`thread_pin_toggle_button`).
- [x] Pinned threads sort above unpinned threads within every category tab and search results while preserving recency within pinned and unpinned groups, displaying `pinned_indicator_<threadKey>`.
- [x] `starred_messages` & `StarredMessageDao` allow starring/unstarring individual messages (`star_message_button_<msgId>`) in `ThreadDetailScreen`, protecting starred messages from Promotional auto-delete, OTP auto-delete, and bulk category deletion.
- [x] `StarredVaultScreen` (`menu_starred_vault` in `MessagesScreen` overflow menu) browses starred messages, supports unstarring, and navigates cleanly to source threads without breaking the `360.dp` `MessagesScreen` TopAppBar title fit.
- [x] `.trai` backup payload includes defaulted `pinnedThreadKeys`, `starredMessageFingerprints`, and `scheduledMessages` while retaining `formatVersion = 1` compatibility with legacy `.trai` backup files.

### Non-Regression Guardrails (Mandatory Zero Breakage)
- [x] `TraiSmsDatabase` (`version = 3`) cleanly migrates from both v1 and v2 databases via `MIGRATION_1_2` + `MIGRATION_2_3` with zero row loss; `sms_messages` 28-column schema and all 10 `ESCAPE '\'` clauses in `SmsDao.searchActiveThreads` remain intact.
- [x] Zero `INTERNET`, `ACCESS_NETWORK_STATE`, or `READ_PHONE_STATE` permissions; single `<activity android:name=".MainActivity">`; zero `FLAG_SECURE` / `SecureFlagPolicy.SecureOn`; zero `FLAG_MUTABLE` or `java.net.URL` tokens in `app/src/main/java/`.
- [x] All existing `Modifier.testTag(...)` selectors, `MainActivity` `LaunchedEffect` / 20-space call layout, `MessagesScreen` `displayedThreads` / FAB rules, `MainViewModel.activeThreads` expression, `SettingsScreen.onToggleBlockScreenshots`, and `SmsRepository`'s `"private val database: TraiSmsDatabase? = null"` parameter remain intact.
- [x] Fast build, ALL Python spec suites, `tools/trai_message_simulator.py --self-test`, and ALL Kotlin/Robolectric test suites pass 100% after final edits (`version.properties` untouched during planning/dev phases until release).

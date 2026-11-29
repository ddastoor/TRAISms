<!-- spec-baseline-commit: de56314bf58a90235cd2802e84eb8cd63c8a75f6 -->

# TRAISms — Authoritative Technical Specification

**Application ID:** `com.traisms.app` (`namespace = "com.example"`)  
**Current Release Metadata:** `VERSION_NAME=1.0.15`, `VERSION_CODE=16` (`version.properties`)  
**Baseline Git Commit:** `de56314bf58a90235cd2802e84eb8cd63c8a75f6` (`main`)

## Table of Contents

1. [System Overview & Purpose](#1-system-overview--purpose)
2. [Tech Stack, Runtime & Dependencies](#2-tech-stack-runtime--dependencies)
3. [Repository Structure & Module Inventory](#3-repository-structure--module-inventory)
4. [System Architecture & Execution Lifecycle](#4-system-architecture--execution-lifecycle)
5. [Data Architecture, Schemas & State Management](#5-data-architecture-schemas--state-management)
6. [Interfaces, APIs, Routes, CLI & UI Surface](#6-interfaces-apis-routes-cli--ui-surface)
7. [Core Domain Logic, Algorithms & Workflows](#7-core-domain-logic-algorithms--workflows)
8. [Authentication, Authorization & Security Controls](#8-authentication-authorization--security-controls)
9. [External Integrations & Third-Party Services](#9-external-integrations--third-party-services)
10. [Configuration, Environment Variables & Feature Flags](#10-configuration-environment-variables--feature-flags)
11. [Error Handling, Resilience & Observability](#11-error-handling-resilience--observability)
12. [Build, Tooling, Testing & CI/CD Pipeline](#12-build-tooling-testing--cicd-pipeline)
13. [Known Constraints, Quirk Behaviors & Technical Debt](#13-known-constraints-quirk-behaviors--technical-debt)

---

## 1. System Overview & Purpose

**TRAISms** (`com.traisms.app`) is an Android SMS, MMS, and locally bridged RCS organizer designed to operate with **zero network permissions** (`android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` are explicitly stripped via `tools:node="remove"` in `app/src/main/AndroidManifest.xml`).

### Problem Solved & System Boundaries
- **Primary Problem**: Automatically classifies high-volume SMS, MMS, and Google Messages-bridged RCS threads into 8 structured categories (`PERSONAL`, `TRANSACTIONAL`, `SERVICE`, `OTP`, `PROMOTIONAL`, `GOVERNMENT`, `UNKNOWN`, `OTHER`), with specialized support for India TRAI DLT headers (`-P`, `-S`, `-T`, `-G`, `_P`, `_S`, `_T`, `_G`, and `127xxx` consent codes), strict OTP extraction, GSMA Universal Profile 2.0 RCS for Business (RBM) rich cards/carousels, and offline tapback reaction folding—all inside an encrypted local vault.
- **Execution Model**: Single-process Kotlin/Jetpack Compose Android application (`:app` Gradle module) running on Android 7.0+ (`minSdk = 24`) through Android 16 (`targetSdk = 36`, `compileSdk = 36.1`), paired with background `WorkManager` workers (`CoroutineWorker`), a manual DI `AppContainer`, an encrypted local Room/SQLCipher database (`traisms_encrypted_vault.db`), a Tink-encrypted JSON settings DataStore (`traisms_secure_settings.pb`), an encrypted `.trai` SAF backup engine, and a standalone offline Python 3GPP PDU test simulator (`tools/trai_message_simulator.py`).
- **System Boundaries**:
  - **Inside the trust/execution boundary**: On-device Telephony/MMS content providers (read/written only via Android OS `ContentResolver`, `SmsManager`, and `RoleManager.ROLE_SMS` when granted), on-device `ContactsContract`, Storage Access Framework (`SAF`) URIs chosen interactively by the user, Android Keystore hardware-backed master key via Tink, SQLCipher AES encryption, and local Compose UI.
  - **Outside the boundary**: All internet endpoints, remote analytics, cloud telemetry, and live proprietary Google Jibe/Carrier RCS `BIND_IMS_SERVICE` sockets. Because TRAISms strips network permissions and holds no `BIND_IMS_SERVICE` signature privilege, MMS network auto-retrieval logs/marks `PENDING_DOWNLOAD` unless the OS MMS stack (`SmsManager`) provides/retrieves data locally, and RBM replies are intentionally blocked read-only.

---

## 2. Tech Stack, Runtime & Dependencies

### Core Runtime & Build Toolchain

| Component | Exact Version / Value | Source of Truth |
| :--- | :--- | :--- |
| **Language** | Kotlin (`2.4.21` plugins), Java source/target `11`, JDK `21` (Temurin in CI) | `gradle/libs.versions.toml`, `app/build.gradle.kts`, `.github/workflows/release-apk.yml` |
| **Gradle Wrapper** | `9.3.1` (`gradle-9.3.1-bin.zip`, `validateDistributionUrl=true`) | `gradle/wrapper/gradle-wrapper.properties` |
| **Android Gradle Plugin** | `9.1.1` | `gradle/libs.versions.toml` |
| **KSP Compiler Plugin** | `2.3.5` | `gradle/libs.versions.toml` |
| **Android SDK** | `minSdk = 24`, `targetSdk = 36`, `compileSdk = 36` (`minorApiLevel = 1`) | `app/build.gradle.kts` |
| **UI Framework** | Jetpack Compose BOM `2024.09.00` + Material 3 + Activity Compose `1.10.1` | `gradle/libs.versions.toml`, `app/build.gradle.kts` |
| **Offline Simulator Tooling** | Python 3 (stdlib only) | `tools/trai_message_simulator.py` |

### Complete Active Dependency Inventory (`gradle/libs.versions.toml` & `app/build.gradle.kts`)

| Category | Coordinates / Alias | Exact Version | Concrete Role in Codebase |
| :--- | :--- | :--- | :--- |
| **Core & Activity** | `androidx.core:core-ktx` (`androidx-core-ktx`) | `1.18.0` | `ContextCompat`, `NotificationCompat`, `FileProvider`, window insets |
| **Activity Compose** | `androidx.activity:activity-compose` (`androidx-activity-compose`) | `1.10.1` | `ComponentActivity.setContent`, `enableEdgeToEdge`, `BackHandler`, `ActivityResultContracts` |
| **Compose UI BOM** | `androidx.compose:compose-bom` (`androidx-compose-bom`) | `2024.09.00` | Aligns `compose-ui`, `ui-graphics`, `ui-tooling-preview`, `material3`, `material-icons-core`, `material-icons-extended`, `ui-test-junit4`, `ui-test-manifest` |
| **Lifecycle** | `androidx.lifecycle:lifecycle-runtime-ktx` | `2.8.7` | Process/Activity lifecycle observers (`TraiSmsApp`, `MainActivity`) |
| **Lifecycle Compose** | `androidx.lifecycle:lifecycle-runtime-compose` & `lifecycle-viewmodel-compose` | `2.8.7` | `collectAsStateWithLifecycle`, `LifecycleEventEffect`, `MainViewModel` |
| **Navigation** | `androidx.navigation:navigation-compose` | `2.8.9` | Type-safe `@Serializable` `NavHost` routes in `MainActivity.kt` |
| **Database** | `androidx.room:room-runtime`, `room-ktx`, `ksp(room-compiler)` | `2.7.0` | Room DAOs, entities, Flows, transactions, `MIGRATION_1_2` |
| **SQLite KTX** | `androidx.sqlite:sqlite-ktx` | `2.5.0` | `SupportSQLiteOpenHelper` APIs underlying Room & SQLCipher |
| **Encrypted SQLite** | `net.zetetic:sqlcipher-android` | `4.6.1` | Native `libsqlcipher.so` + `SupportOpenHelperFactory` encrypting `traisms_encrypted_vault.db` |
| **Hardware Crypto** | `com.google.crypto.tink:tink-android` | `1.15.0` | Android Keystore `AndroidKeysetManager` AEAD (`AES256_GCM`) protecting DB passphrase & settings DataStore |
| **Preferences / DataStore** | `androidx.datastore:datastore` & `datastore-preferences` | `1.1.7` | `DataStoreFactory.create` with custom `TinkAppSettingsSerializer` (`traisms_secure_settings.pb`) |
| **Background Jobs** | `androidx.work:work-runtime-ktx` | `2.10.0` | `WorkManager` + `CoroutineWorker` for promo/OTP auto-delete and scheduled backups |
| **On-Device ML** | `com.google.ai.edge.litert:litert` | `1.0.1` | Optional INT8 TFLite `Interpreter` execution in `OfflineSmsMlClassifier` |
| **Serialization** | `org.jetbrains.kotlinx:kotlinx-serialization-json` | `1.8.0` | JSON encoding/decoding for `AppSettings`, navigation routes, `.trai` backups, RBM cards, and reactions |
| **Coroutines** | `org.jetbrains.kotlinx:kotlinx-coroutines-core` & `coroutines-android` | `1.10.2` | `Dispatchers.IO`, `StateFlow`, `Mutex`, `flatMapLatest`, `goAsync()` workers |
| **Gradle Plugins** | `secrets-gradle-plugin` (`2.0.1`), `google-services` (`4.5.0`) | `2.0.1`, `4.5.0` | `.env.example` passthrough (`googleServices.missing.passthrough=true` warns when `google-services.json` is absent) |
| **Unit / Robolectric Tests** | `junit` (`4.13.2`), `androidx.test.ext:junit` (`1.3.0`), `androidx.test:core` (`1.6.1`), `kotlinx-coroutines-test` (`1.10.2`), `org.robolectric:robolectric` (`4.16.1`), `androidx-compose-ui-test-junit4` | Listed | 24 JVM/Robolectric test suites under `app/src/test/java/com/example/` |
| **Instrumented / Debug** | `androidx.test.espresso:espresso-core` (`3.7.0`), `androidx.test:runner` (`1.6.2`), `androidx-ui-tooling`, `androidx-ui-test-manifest` | Listed | `ExampleInstrumentedTest` and Compose preview/test manifest support |

### Declared-But-Inactive Dependencies
In `app/build.gradle.kts`, entries for `firebase-bom` (`35.1.0`), `firebase-ai`, `firebase-firestore`, `firebase-auth`, `firebase-appcheck-*`, `accompanist-permissions` (`0.37.3`), `camera-*` (`1.5.0`), `androidx-biometric` (`1.1.0`), `coil-compose` (`2.7.0`), `retrofit` (`2.12.0`), `converter-moshi` (`2.12.0`), `moshi-kotlin` (`1.15.2`), `okhttp` (`4.10.0`), `play-services-location` (`21.3.0`), `credentials` (`1.5.0`), and `googleid` (`1.1.1`) remain declared in `gradle/libs.versions.toml` and **commented out** in `app/build.gradle.kts` so zero networking libraries are packaged in the compiled APK.

---

## 3. Repository Structure & Module Inventory

At baseline commit `de56314bf58a90235cd2802e84eb8cd63c8a75f6`, the repository tracks **129 files**:

```text
TRAISms/
├── .agents/
│   ├── mcp_config.json
│   └── skills/
│       └── traisms-auto-release/
│           └── SKILL.md
├── .env.example
├── .github/
│   └── workflows/
│       └── release-apk.yml
├── .gitignore
├── AGENTS.md
├── README.md
├── RELEASE_NOTES.md
├── build.gradle.kts
├── gradle/
│   ├── libs.versions.toml
│   └── wrapper/
│       └── gradle-wrapper.properties
├── gradle.properties
├── metadata.json
├── settings.gradle.kts
├── tools/
│   └── trai_message_simulator.py
├── version.properties
└── app/
    ├── .gitignore
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/
        ├── androidTest/java/com/example/ExampleInstrumentedTest.kt
        ├── main/
        │   ├── AndroidManifest.xml
        │   ├── assets/models/vocab.txt
        │   ├── java/com/example/
        │   │   ├── MainActivity.kt
        │   │   ├── TraiSmsApp.kt
        │   │   ├── data/
        │   │   │   ├── crypto/ (3 files)
        │   │   │   ├── db/ (5 files)
        │   │   │   └── sms/ (13 files)
        │   │   ├── domain/classifier/ (6 files)
        │   │   ├── ui/
        │   │   │   ├── MainViewModel.kt
        │   │   │   ├── archive/ArchiveScreen.kt
        │   │   │   ├── backup/BackupScreen.kt
        │   │   │   ├── common/ (2 files)
        │   │   │   ├── messages/MessagesScreen.kt
        │   │   │   ├── onboarding/OnboardingScreen.kt
        │   │   │   ├── settings/SettingsScreen.kt
        │   │   │   ├── theme/ (3 files)
        │   │   │   └── thread/ (3 files)
        │   │   └── worker/ (4 files)
        │   └── res/ (23 resource files across drawable, font, layout, mipmap-*, values, xml)
        └── test/
            ├── java/com/example/ (24 Kotlin unit & Robolectric test files)
            └── test_*.py (12 Python spec & SQLite test files)
```

### Complete Tracked File Inventory (All 129 Tracked Files)

| Path | Layer / Role |
| :--- | :--- |
| `.agents/mcp_config.json` | Registers the local `maestro` MCP server (`command: "maestro"`, `args: ["mcp"]`). |
| `.agents/skills/traisms-auto-release/SKILL.md` | Agent release runbook automating version bumps, APK builds, verification, commit/tag/push, and CI asset verification. |
| `.env.example` | Default property template for `secrets-gradle-plugin` (commented placeholder `# GEMINI_API_KEY`). |
| `.github/workflows/release-apk.yml` | GitHub Actions workflow building, testing, signing, verifying, and publishing release/debug APKs. |
| `.gitignore` | Excludes `.gradle`, `.kotlin`, `local.properties`, `.env`, all `*.jks`/`*.keystore`/`*.p12`/`*.pfx`/`*.pem`/`*.der`, `keystore.properties`, `/release-dist`, `.workflow`, and `__pycache__/`. |
| `AGENTS.md` | Workspace-scoped agent governance requiring test verification and release execution after code/UI/doc edits. |
| `README.md` | Repository overview, permanent release signing SHA-256 documentation, and Android 15/16 Restricted Settings guide. |
| `RELEASE_NOTES.md` | Release changelog and SHA-256 verification instructions through `v1.0.15`. |
| `build.gradle.kts` | Root Gradle build registering shared plugins with `apply false`. |
| `gradle.properties` | JVM memory (`-Xmx4g`), parallel/caching/configuration-cache flags, `nonTransitiveRClass=true`, and `googleServices.missing.passthrough=true`. |
| `gradle/libs.versions.toml` | Version catalog of plugins and libraries. |
| `gradle/wrapper/gradle-wrapper.properties` | Pins Gradle distribution `9.3.1`. |
| `metadata.json` | Project metadata descriptor (`TRAISms` offline organizer). |
| `settings.gradle.kts` | Sets `rootProject.name = "TRAISms"`, enables `foojay-resolver-convention` `1.0.0`, includes `:app`, configures repos. |
| `version.properties` | Single source of truth for `VERSION_NAME=1.0.15` and `VERSION_CODE=16`. |
| `tools/trai_message_simulator.py` | Offline 3GPP TS 23.040 PDU encoder, self-test runner, and ADB emulator injector (`25` scenarios). |
| `app/.gitignore` | Ignores module `/build`. |
| `app/build.gradle.kts` | `:app` module build, SDK 36 config, externalized release/debug v1/v2/v3 signing, Robolectric test config. |
| `app/proguard-rules.pro` | R8/ProGuard keep rules for Tink, SQLCipher, Room, `kotlinx.serialization`, and LiteRT. |
| `app/src/main/AndroidManifest.xml` | App manifest stripping `INTERNET`/`ACCESS_NETWORK_STATE`, declaring SMS/MMS/Boot/Biometric permissions and components. |
| `app/src/main/assets/models/vocab.txt` | 105-line token vocabulary (`[PAD]`, `[UNK]`, `[CLS]`, `[SEP]`, plus 101 SMS domain words) for LiteRT tokenizer. |
| `app/src/main/java/com/example/TraiSmsApp.kt` | `Application` class and manual DI `AppContainer` syncing initial WorkManager schedules on startup. |
| `app/src/main/java/com/example/MainActivity.kt` | Single exported `ComponentActivity`, edge-to-edge setup, `ContentObserver`, `AppLockGateScreen`, biometric unlock, type-safe `NavHost`, adaptive phone/tablet nav. |
| `app/src/main/java/com/example/data/crypto/TinkKeyManager.kt` | Hardware AndroidKeyStore Tink AEAD keyset + 32-byte SQLCipher passphrase manager. |
| `app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt` | Tink AEAD-encrypted DataStore (`AppSettings`, `LeftSwipeAction`/`SwipeAction`, `SmsFontSize`, `BackupSchedule`). |
| `app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt` | Password-derived AES-256-GCM + GZIP `.trai` binary backup encryptor/decryptor (`PBKDF2WithHmacSHA256`, 600,000 iterations). |
| `app/src/main/java/com/example/data/db/SmsCategory.kt` | 8-value `SmsCategory` enum (`Personal`, `Txn`, `Svc`, `OTP`, `Promo`, `Govt`, `Unknown`, `Othr`). |
| `app/src/main/java/com/example/data/db/SmsEntities.kt` | Room `@Entity` tables (`sms_messages`, `mms_attachments`, `sender_category_rules`), relations, and summary projections. |
| `app/src/main/java/com/example/data/db/SmsDao.kt` | Encrypted SQLite DAO with reactive unread/all/search/archive Flows, incomplete-MMS healing queries, and promo/OTP expiry deletes. |
| `app/src/main/java/com/example/data/db/SenderRuleDao.kt` | DAO for persistent user sender-to-category override rules (`USER_RULE`). |
| `app/src/main/java/com/example/data/db/TraiSmsDatabase.kt` | Room v2 database backed by lazy SQLCipher (`traisms_encrypted_vault.db`) and `MIGRATION_1_2`. |
| `app/src/main/java/com/example/data/sms/ContactLookupCache.kt` | Thread-safe 60-second contact resolution & compose search cache over `ContactsContract`. |
| `app/src/main/java/com/example/data/sms/DemoInboxSeeder.kt` | Seeds 15 representative demo messages across all 8 categories for emulator/empty-inbox previews. |
| `app/src/main/java/com/example/data/sms/HeadlessSmsSendService.kt` | Exported `RESPOND_VIA_MESSAGE` background service handling quick-reply intents from incoming calls. |
| `app/src/main/java/com/example/data/sms/MmsPduCodec.kt` | Pure-Kotlin binary OMA-TS-MMS-ENC PDU decoder/encoder, SMIL builder/orderer, RFC 2047, and UTF-16/MIBenum charset handler. |
| `app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt` | Exported `WAP_PUSH_DELIVER` receiver decoding MMS PDUs offline or logging an offline placeholder. |
| `app/src/main/java/com/example/data/sms/RcsInteropCodec.kt` | Offline GSMA UP 2.0 RBM JSON rich-card/carousel parser, FT-HTTP XML parser, HTML stripper, vCard codec, and reaction tapback engine. |
| `app/src/main/java/com/example/data/sms/SmsDeliverReceiver.kt` | Exported `SMS_DELIVER` receiver reassembling multipart PDUs per sender onto `Dispatchers.IO`. |
| `app/src/main/java/com/example/data/sms/SmsMmsStatusReceiver.kt` | Internal receiver handling carrier callbacks (`SMS_SENT`, `SMS_DELIVERED`, `MMS_SENT`, `MMS_DOWNLOADED`). |
| `app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt` | Internal receiver handling notification `Copy OTP`, `Archive`, and `Delete` button broadcasts. |
| `app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt` | Manages 3 notification channels, App-Lock preview redaction, `RemoteViews` OTP quick actions, and `FLAG_IMMUTABLE` `PendingIntent`s. |
| `app/src/main/java/com/example/data/sms/SmsRepository.kt` | Central data orchestrator: batch SMS/MMS/RBM sync, incomplete-MMS healing, send/retry/reaction flows, deletion, rules, backup/restore. |
| `app/src/main/java/com/example/data/sms/SystemSmsHelper.kt` | Android Telephony/MMS/FileProvider/RoleManager bridge with OEM column/sort fallback and multi-tier `thread_id` sender resolution. |
| `app/src/main/java/com/example/data/sms/TraiMessageSimulator.kt` | In-app Kotlin simulator (`26` scenarios) generating `M-Notification.ind`/`M-Retrieve.conf` MMS PDUs, RBM cards, and TRAI headers. |
| `app/src/main/java/com/example/domain/classifier/EmbeddedKotlinSmsModel.kt` | Deterministic Naive-Bayes/lexicon classifier with 6 class priors, universal & regional lexicons, and promo/gov/currency structural boosters. |
| `app/src/main/java/com/example/domain/classifier/OfflineSmsMlClassifier.kt` | Lazy LiteRT INT8 neural classifier blending `0.65f` TFLite + `0.35f` prior when `.tflite` exists, falling back cleanly to `EmbeddedKotlinSmsModel`. |
| `app/src/main/java/com/example/domain/classifier/OtpDetector.kt` | Context-gated OTP extractor scrubbing currency, durations, phone numbers, years `1990..2099`, and masked card suffixes. |
| `app/src/main/java/com/example/domain/classifier/PhoneAndSenderNormalizer.kt` | Unwraps `tel:`/`sip:`/`rbm:`/`bot:`/`00`-IDD addresses, classifies sender types, normalizes thread keys, and humanizes RBM agent handles. |
| `app/src/main/java/com/example/domain/classifier/RegionProfileDetector.kt` | Resolves `RegionProfile` (`IN`, `US`, `GB`, `CA`, `EU_EN`, `GLOBAL_EN`) via Manual Override -> Network ISO -> SIM ISO -> Locale. |
| `app/src/main/java/com/example/domain/classifier/SmsCategorizationPipeline.kt` | 9-step hierarchical categorization waterfall (`USER_RULE` -> `SAVED_CONTACT` -> `UNSAVED_NUMBER` -> `OTP_DETECTOR` -> `TRAI_DLT` -> `TRAI_127` -> `PENDING_MMS` -> `ML >= 0.60f` -> `OTHER`). |
| `app/src/main/java/com/example/ui/MainViewModel.kt` | Shared `ViewModel` holding `SharingStarted.Eagerly` settings, optimistic `unreadPersistMutex` unread toggles, filtered thread Flows, and backup actions. |
| `app/src/main/java/com/example/ui/archive/ArchiveScreen.kt` | Archived threads browser with local search, long-press multi-select batch unarchive/delete, and swipe actions. |
| `app/src/main/java/com/example/ui/backup/BackupScreen.kt` | SAF `.trai` encrypted backup/restore UI with passphrase validation (`>= 6` trimmed chars) and schedule selector. |
| `app/src/main/java/com/example/ui/common/CategoryUiHelpers.kt` | Visual style mapping for 8 categories, timestamps, Android 13+ sensitive OTP copy, avatar label builder, category sheet, delete-all modal. |
| `app/src/main/java/com/example/ui/common/ThreadRowItem.kt` | `SwipeToDismissBox` thread card showing avatar, RBM verified badge, body snippet, OTP copy chip, transport badge, and unread badge. |
| `app/src/main/java/com/example/ui/messages/MessagesScreen.kt` | Main inbox screen: bold `"TRAISms (<version>)"` header, 8 shortened tabs, search, `Show unread` pill/switch with thumb drag, defensive filtering, light-blue icon-only compose FAB. |
| `app/src/main/java/com/example/ui/onboarding/OnboardingScreen.kt` | Offline privacy pillars, Default SMS setup CTA, and `RestrictedSettingsGuidanceCard` for Android 15/16 Enhanced Confirmation Mode. |
| `app/src/main/java/com/example/ui/settings/SettingsScreen.kt` | Settings UI: Default SMS, text sizing/bold, Promotional & OTP auto-delete presets (`0..30` days), RCS/MMS switches, independent left/right swipes, region, backup schedule, AppLock, maintenance/wipe. |
| `app/src/main/java/com/example/ui/theme/Color.kt` | Light-theme palette tokens, 8 category badge/icon colors, and `ComposeFabLightBlueBg`/`ComposeFabDarkBlueFg`. |
| `app/src/main/java/com/example/ui/theme/Theme.kt` | Light-only `TraiSmsTheme` (`TraiSmsLightColorScheme`), shapes (`TraiSmsShapes`), status/nav bar appearance side effect, and unused `MyApplicationTheme` wrapper. |
| `app/src/main/java/com/example/ui/theme/Type.kt` | Bundled `PlusJakartaFamily` + `JetBrainsMonoFamily` typography and `SmsFontSize` (`DEFAULT`, `LARGE`, `LARGER`) helpers. |
| `app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt` | New 1:1/group MMS+SMS composer with live contact suggestions, recipient chips, attachment picker, subject toggle, and GSM/MMS counter. |
| `app/src/main/java/com/example/ui/thread/MmsUiComponents.kt` | `AttachmentPickerBottomSheet`, `ContactVCardPickerDialog`, `OfflineLocationTextDialog`, `PendingAttachmentsStrip`, media previews, `AudioAttachmentPlayerCard`, `RbmRichCardCarousel`, `QuotedReplyPreviewCard`, `ReactionPillsRow`, `QuickEmojiReactionBar`, `DeliveryStatusIndicator`. |
| `app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt` | Conversation view: message bubbles, quote swipe-to-reply, RBM carousel/3-tier payload resolver & safe scheme CTA launcher, download/retry/forward/copy/delete. |
| `app/src/main/java/com/example/worker/OtpCleanupWorker.kt` | Periodic `CoroutineWorker` purging unarchived expired `OTP` messages after `otpAutoDeleteDays`. |
| `app/src/main/java/com/example/worker/PromotionalCleanupWorker.kt` | Periodic `CoroutineWorker` purging unarchived expired `PROMOTIONAL` messages after `promoAutoDeleteDays`. |
| `app/src/main/java/com/example/worker/ScheduledBackupWorker.kt` | Periodic `CoroutineWorker` exporting `.trai` backups to persisted SAF Drive URI. |
| `app/src/main/java/com/example/worker/WorkScheduler.kt` | Enqueues/cancels the 3 periodic workers (`NetworkType.NOT_REQUIRED`). |
| `app/src/main/res/drawable/ic_launcher_background.xml` | Solid `#0B2545` launcher background shape. |
| `app/src/main/res/drawable/ic_launcher_foreground.xml` | 66dp inset/centered layer-list referencing app launcher raster icon. |
| `app/src/main/res/drawable/ic_stat_traisms.xml` | 24dp white (`#FFFFFFFF`) status bar notification vector icon. |
| `app/src/main/res/drawable/img_onboarding_hero_1795444375102.jpg` | Onboarding screen hero illustration. |
| `app/src/main/res/drawable/img_traisms_icon_1795444372983.jpg` | Launcher foreground raster artwork. |
| `app/src/main/res/font/jetbrains_mono.ttf` | Monospace display/tag font bundled offline. |
| `app/src/main/res/font/plus_jakarta_sans.ttf` | Primary sans-serif UI font bundled offline. |
| `app/src/main/res/layout/notification_sms_otp_collapsed.xml` | Collapsed custom `RemoteViews` layout for OTP notifications. |
| `app/src/main/res/layout/notification_sms_otp_expanded.xml` | Expanded custom `RemoteViews` OTP notification layout with 4 action buttons (`Copy OTP`, `Archive`, `Assign`, `Delete`). |
| `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` & `ic_launcher_round.xml` | Adaptive icon definitions linking background & foreground drawables. |
| `app/src/main/res/mipmap-{hdpi,mdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher{,_round}.png` | Legacy density PNG launcher icons (10 files). |
| `app/src/main/res/values/colors.xml` | Legacy template resource color constants. |
| `app/src/main/res/values/strings.xml` | Localized UI strings (`app_name`, categories, onboarding, settings, actions, MMS/RCS, Android 15 Restricted Settings guidance). |
| `app/src/main/res/values/themes.xml` | Activity platform window theme (`Theme.Material.Light.NoActionBar` + `#FFFFFF` windowBackground). |
| `app/src/main/res/xml/backup_rules.xml` | Disables legacy cloud/Auto Backup across `root`, `file`, `database`, `sharedpref`, `external`. |
| `app/src/main/res/xml/data_extraction_rules.xml` | Disables Android 12+ cloud backup & device transfer across all app data domains. |
| `app/src/main/res/xml/mms_file_paths.xml` | `FileProvider` path whitelist for `cache-path` (`mms_pdu/`) and `files-path` (`mms_share/`). |
| `app/src/androidTest/java/com/example/ExampleInstrumentedTest.kt` | Instrumented template test asserting `com.traisms.app` package ID. |
| `app/src/test/java/com/example/*.kt` | 24 Kotlin JVM & Robolectric test suites (`130` tests total; itemized in Section 12). |
| `app/src/test/test_*.py` | 12 Python contract & SQLite test suites (`92` tests total; itemized in Section 12). |

---

## 4. System Architecture & Execution Lifecycle

### Bootstrap, Lazy Crypto/DB Initialization & Dependency Graph
1. **Process Launch (`TraiSmsApp.onCreate`)**: Creates `AppContainer(applicationContext)` with `by lazy` properties so zero SQLCipher/Tink disk I/O blocks app startup on the main thread. Launches `appScope` (`SupervisorJob() + Dispatchers.IO`) to read `settingsStore.getSettingsSnapshot()` and call `workScheduler` to synchronize `PromotionalCleanupWorker` (12h), `OtpCleanupWorker` (12h), and `ScheduledBackupWorker` (`N` days or cancelled).
2. **Activity Launch (`MainActivity.onCreate`)**: Enables light edge-to-edge system bars, unconditionally clears `WindowManager.LayoutParams.FLAG_SECURE`, parses launch intents (`onCreate`/`onNewIntent`), attaches `MainViewModel` (`MainViewModel.provideFactory(app.container)`), registers a debounced `500 ms` `ContentObserver` on `Telephony.MmsSms.CONTENT_URI`, triggers `refreshPermissionsAndSyncIfAuthorized()` on `ON_RESUME`, and gates navigation behind `AppLockGateScreen` if `appLockEnabled && !isSessionUnlocked`.
3. **Database & Keyset Lazy Initialization**: The first background DAO operation opens `TraiSmsDatabase` (`LazySqlCipherOpenHelperFactory`), calling `TinkKeyManager.getOrCreateDatabasePassphrase()` -> loading `libsqlcipher.so` -> opening `traisms_encrypted_vault.db` -> executing `MIGRATION_1_2` if upgrading from schema `1` -> zeroing the temporary passphrase byte array in `finally`.

```mermaid
flowchart TD
    UI["MainActivity + Compose Screens"] --> VM["MainViewModel (StateFlows + Mutex)"]
    OS_SMS["SMS_DELIVER / WAP_PUSH_DELIVER / RESPOND_VIA_MESSAGE"] --> REPO["SmsRepository"]
    OBSERVER["Telephony.MmsSms ContentObserver (500ms Debounce)"] --> VM
    WORK["WorkManager (Promo / OTP / Scheduled Backup)"] --> REPO
    VM --> REPO
    REPO --> PIPE["SmsCategorizationPipeline"]
    PIPE --> NORM["PhoneAndSenderNormalizer + OtpDetector + RegionProfileDetector"]
    PIPE --> ML["OfflineSmsMlClassifier (LiteRT INT8 / EmbeddedKotlinSmsModel)"]
    REPO --> SYS["SystemSmsHelper + ContactLookupCache + MmsPduCodec + RcsInteropCodec"]
    REPO --> DB["TraiSmsDatabase (SQLCipher Room v2)"]
    REPO --> PREF["EncryptedSettingsStore (Tink AEAD DataStore)"]
    REPO --> NOTIF["SmsNotificationHelper (OTP RemoteViews + Actions)"]
    CRYPTO["TinkKeyManager (AndroidKeyStore) + BackupCryptoEngine (AES-GCM)"] --> DB
    CRYPTO --> PREF
    REPO --> CRYPTO
```

### Critical Execution Flows

```mermaid
sequenceDiagram
    participant Carrier as "Android Telephony / RBM"
    participant Recv as "SmsDeliverReceiver / MmsWapPushReceiver"
    participant Repo as "SmsRepository (Dispatchers.IO)"
    participant Pipe as "SmsCategorizationPipeline"
    participant DB as "SQLCipher Room + Telephony"
    participant Notif as "SmsNotificationHelper"

    Carrier->>Recv: "SMS_DELIVER / WAP_PUSH_DELIVER"
    Recv->>Repo: "goAsync() -> handleIncomingSms / handleIncomingMmsWapPush"
    Repo->>Pipe: "categorize(sender, body, isContact, userRule, region)"
    Pipe-->>Repo: "CategorizationOutcome(category, otp, confidence, source)"
    Repo->>Repo: "Check promoAutoRead, reaction folding, unarchiveOnNewSms"
    Repo->>DB: "Insert into System Provider (if Default SMS) + Encrypted Room DB"
    alt "Not archived AND not hidden reaction"
        Repo->>Notif: "postIncomingSmsNotification(redactIfAppLocked)"
    end
    Notif-->>Recv: "Broadcast/Activity PendingIntents (FLAG_IMMUTABLE)"
```

### Threading & Concurrency Controls
- **Repository Mutexes**: `importMutex` serializes `syncDeviceSmsInChunks()`, preventing concurrent `ON_RESUME` / `ContentObserver` races; `rerunCategorizationMutex` serializes `rerunCategorizationOnAllMessages()`.
- **ViewModel Mutex & Optimistic Overrides**: `MainViewModel.unreadPersistMutex` paired with `AtomicLong unreadOverrideSeq` and `_pendingUnreadOverrides` provides immediate UI feedback when toggling `Show unread` per category while serializing Tink DataStore persistence; `isBackupInProgress.compareAndSet(false, true)` guards concurrent manual backup/restore invocations.
- **DataStore Serialization**: Jetpack DataStore serializes concurrent `updateSettings` lambdas through `SingleProcessCoordinator`.
- **Contact Cache Locking**: `ContactLookupCache` uses `loadLock` around OS `ContactsContract` queries and `lock` around in-memory `HashMap` updates (`60_000L` ms TTL).

---

## 5. Data Architecture, Schemas & State Management

### Relational Database (`traisms_encrypted_vault.db`, Room v2, SQLCipher AES)

```mermaid
erDiagram
    SMS_MESSAGES {
        INTEGER id PK
        INTEGER systemSmsId
        TEXT threadKey
        TEXT rawAddress
        TEXT contactName
        TEXT body
        TEXT bodySha256
        INTEGER timestampMillis
        INTEGER isIncoming
        INTEGER isRead
        INTEGER isArchived
        TEXT category
        TEXT extractedOtp
        REAL confidenceScore
        TEXT classificationSource
        TEXT transportType
        TEXT deliveryStatus
        INTEGER systemMmsId
        TEXT mmsSubject
        TEXT mmsContentLocation
        TEXT mmsTransactionId
        INTEGER mmsSizeBytes
        TEXT groupRecipientsJson
        INTEGER replyToMessageId
        TEXT replyToSender
        TEXT replyToSnippet
        TEXT reactionsJson
        INTEGER isHiddenReaction
    }
    MMS_ATTACHMENTS {
        INTEGER id PK
        INTEGER messageId
        INTEGER partIndex
        TEXT contentType
        TEXT fileName
        TEXT localFilePath
        TEXT contentId
        INTEGER sizeBytes
        TEXT textContent
    }
    SENDER_CATEGORY_RULES {
        TEXT normalizedSender PK
        TEXT displaySender
        TEXT category
        INTEGER updatedAtMillis
    }
    SMS_MESSAGES ||--o{ MMS_ATTACHMENTS : "logical messageId relation"
    SENDER_CATEGORY_RULES ||--o{ SMS_MESSAGES : "normalizedSender governs threadKey category"
```

#### Table Inventory, Columns, Indexes & Constraints
- **Foreign Keys**: No SQLite `FOREIGN KEY` constraints are declared via `@Entity(foreignKeys = ...)`; parent-child deletion across `sms_messages` and `mms_attachments` (plus local files in `noBackupFilesDir/mms_media`) is enforced inside `SmsDao` and `SmsRepository`.
- **TypeConverters (`SmsTypeConverters`)**: Stores `SmsCategory` as uppercase enum `.name`; reads back via `SmsCategory.valueOf`, falling back to `SmsCategory.OTHER`.

1. **`sms_messages` (`SmsMessageEntity`)**:
   - **Indexes**:
     - `(threadKey, isArchived, timestampMillis)`
     - `(category, isArchived, timestampMillis)`
     - `(systemSmsId)`
     - `(threadKey, timestampMillis, bodySha256)`
   - **Columns**:
     - `id`: `INTEGER` (`Long = 0L`, PK `autoGenerate = true`, `NOT NULL`)
     - `systemSmsId`: `INTEGER` (`Long? = null`, nullable)
     - `threadKey`: `TEXT` (`String`, `NOT NULL`)
     - `rawAddress`: `TEXT` (`String`, `NOT NULL`)
     - `contactName`: `TEXT` (`String? = null`, nullable)
     - `body`: `TEXT` (`String`, `NOT NULL`)
     - `bodySha256`: `TEXT` (`String`, `NOT NULL`)
     - `timestampMillis`: `INTEGER` (`Long`, `NOT NULL`)
     - `isIncoming`: `INTEGER` (`Boolean`, `NOT NULL`)
     - `isRead`: `INTEGER` (`Boolean`, `NOT NULL`)
     - `isArchived`: `INTEGER` (`Boolean = false`, `NOT NULL`)
     - `category`: `TEXT` (`SmsCategory`, `NOT NULL`)
     - `extractedOtp`: `TEXT` (`String? = null`, nullable)
     - `confidenceScore`: `REAL` (`Float = 1.0f`, `NOT NULL`)
     - `classificationSource`: `TEXT` (`String = "PIPELINE"`, `NOT NULL`)
     - `transportType`: `TEXT` (`String = "SMS"`, `NOT NULL`, default `'SMS'` in `MIGRATION_1_2`)
     - `deliveryStatus`: `TEXT` (`String = "NONE"`, `NOT NULL`, default `'NONE'` in `MIGRATION_1_2`)
     - `systemMmsId`: `INTEGER` (`Long? = null`, nullable)
     - `mmsSubject`: `TEXT` (`String? = null`, nullable)
     - `mmsContentLocation`: `TEXT` (`String? = null`, nullable)
     - `mmsTransactionId`: `TEXT` (`String? = null`, nullable)
     - `mmsSizeBytes`: `INTEGER` (`Long = 0L`, `NOT NULL`, default `0` in `MIGRATION_1_2`)
     - `groupRecipientsJson`: `TEXT` (`String? = null`, nullable)
     - `replyToMessageId`: `INTEGER` (`Long? = null`, nullable)
     - `replyToSender`: `TEXT` (`String? = null`, nullable)
     - `replyToSnippet`: `TEXT` (`String? = null`, nullable)
     - `reactionsJson`: `TEXT` (`String? = null`, nullable)
     - `isHiddenReaction`: `INTEGER` (`Boolean = false`, `NOT NULL`, default `0` in `MIGRATION_1_2`)

2. **`mms_attachments` (`MmsAttachmentEntity`)**:
   - **Index**: `(messageId)` (`index_mms_attachments_messageId`)
   - **Columns**: `id` (`INTEGER`, PK `autoGenerate = true`), `messageId` (`INTEGER`, `NOT NULL`), `partIndex` (`INTEGER = 0`, `NOT NULL`), `contentType` (`TEXT`, `NOT NULL`), `fileName` (`TEXT?`), `localFilePath` (`TEXT?`), `contentId` (`TEXT?`), `sizeBytes` (`INTEGER = 0L`, `NOT NULL`), `textContent` (`TEXT?`).

3. **`sender_category_rules` (`SenderCategoryRuleEntity`)**:
   - **Columns**: `normalizedSender` (`TEXT`, PK, `NOT NULL`), `displaySender` (`TEXT`, `NOT NULL`), `category` (`TEXT` via `SmsCategory`, `NOT NULL`), `updatedAtMillis` (`INTEGER`, `NOT NULL`).

4. **Migration Strategy (`TraiSmsDatabase.MIGRATION_1_2`)**:
   - Executes 13 `ALTER TABLE sms_messages ADD COLUMN` statements (`transportType`, `deliveryStatus`, `systemMmsId`, `mmsSubject`, `mmsContentLocation`, `mmsTransactionId`, `mmsSizeBytes`, `groupRecipientsJson`, `replyToMessageId`, `replyToSender`, `replyToSnippet`, `reactionsJson`, `isHiddenReaction`), creates `mms_attachments`, and creates `index_mms_attachments_messageId`.

#### `SmsDao` & `SenderRuleDao` Query Surface
- **Reactive Flows**: `observeCategoryThreads(category)`, `observeUnreadCategoryThreads(category)`, `searchActiveThreads(query)` (10 `ESCAPE '\'` clauses plus `REPLACE` normalization for `_` and `-` RBM handles), `observeArchivedThreads()`, `observeCategoryCounts()`, `observeArchivedMessageCount()`, `observeTotalMessageCount()`, `observeThreadMessages(threadKey)`, `observeThreadMessagesWithAttachments(threadKey)`, and `SenderRuleDao.observeAllRules()`.
- **Incomplete-MMS Healing Query (`getIncompleteSystemMmsRows`)**: Returns rows where `systemMmsId IS NOT NULL` and `deliveryStatus = 'PENDING_DOWNLOAD' OR rawAddress IN ('UNKNOWN', 'UNKNOWN_SENDER', 'MMS-GATEWAY') OR body IN ('MMS message', '📎 Attachment')`.
- **Category Expiry Queries**: `getExpiredPromotionalSystemIds`, `getExpiredPromotionalSystemMmsIds`, `getExpiredPromotionalAttachmentPaths`, `deleteExpiredPromotionalAttachments`, `deleteExpiredPromotionalMessages` (restricted to `category = 'PROMOTIONAL' AND isArchived = 0 AND timestampMillis < :cutoffMillis`), plus symmetric OTP expiry queries (`category = 'OTP' AND isArchived = 0`).

### Encrypted Preferences & Settings State (`EncryptedSettingsStore`)
- **Storage**: `noBackupFilesDir/traisms_secure_settings.pb`, serialized as UTF-8 JSON (`Json { ignoreUnknownKeys = true; encodeDefaults = true }`) and encrypted with Tink `AES256_GCM` using associated data `"traisms_encrypted_datastore_v1"`. Corrupt or undecryptable files reset safely to default `AppSettings()`.
- **`AppSettings` Fields (`23` fields)**:
  - `promoAutoDeleteDays: Int = 7`
  - `otpAutoDeleteDays: Int = 0`
  - `leftSwipeAction: LeftSwipeAction = ARCHIVE` (`ARCHIVE`, `DELETE`, `ASSIGN_CATEGORY`)
  - `rightSwipeAction: LeftSwipeAction = ASSIGN_CATEGORY`
  - `unarchiveOnNewSms: Boolean = true`
  - `regionOverride: String = "AUTO"`
  - `backupSchedule: BackupSchedule = OFF` (`OFF(0)`, `DAILY(1)`, `EVERY_3_DAYS(3)`, `WEEKLY(7)`, `MONTHLY(30)`, `CUSTOM(-1)`)
  - `customBackupDays: Int = 7`
  - `persistedDriveUri: String = ""`
  - `driveFileName: String = ""`
  - `backupPassphrase: String = ""`
  - `lastBackupEpochMillis: Long = 0L`
  - `lastBackupStatus: String = "No backup created yet"`
  - `lastBackupCount: Int = 0`
  - `appLockEnabled: Boolean = false`
  - `initialSyncCompleted: Boolean = false`
  - `onboardingDismissed: Boolean = false`
  - `smsFontSize: SmsFontSize = DEFAULT` (`DEFAULT`, `LARGE`, `LARGER`)
  - `smsFontBold: Boolean = false`
  - `categoryShowUnreadOnly: Map<String, Boolean> = emptyMap()` (`isCategoryUnreadOnly(cat)` defaults absent categories to `true`)
  - `rcsChatsEnabled: Boolean = true`
  - `autoDownloadMms: Boolean = true`
  - `sendReadReceipts: Boolean = true`

### Binary `.trai` Backup Format & Local File Storage
- **`.trai` Envelope (`BackupCryptoEngine`)**:
  - Offset `0` (5 bytes): `MAGIC_HEADER = "TRAI\u0001"` (`0x54, 0x52, 0x41, 0x49, 0x01`).
  - Offset `5` (16 bytes): random `SecureRandom` PBKDF2 salt.
  - Offset `21` (12 bytes): random `SecureRandom` AES-GCM IV.
  - Offset `33..end`: AES-256-GCM ciphertext + 128-bit auth tag over GZIP-compressed `EncryptedBackupPayload(formatVersion = 1, createdAtMillis, messages: List<BackupMessageRecord>, senderRules: List<BackupSenderRuleRecord>)`, authenticated with AAD = `MAGIC_HEADER`.
  - Enforces a `128 * 1024 * 1024` byte decompression limit to mitigate zip bombs.
- **Local App Directories**:
  - `noBackupFilesDir/traisms_sqlcipher_passphrase.enc`: Tink-encrypted 32-byte SQLCipher key.
  - `noBackupFilesDir/traisms_secure_settings.pb`: Tink-encrypted `AppSettings` JSON.
  - `noBackupFilesDir/mms_media/`: Imported and staged MMS binary/media attachments (excluded from OS cloud backups).
  - `cacheDir/mms_pdu/`: Transient `M-Send.req` and `M-Retrieve.conf` PDUs shared with carrier MMS services via `FileProvider` (`mms_pdu/`) and deleted in `finally` blocks after callbacks.
  - `filesDir/mms_share/`: Staged copies for external `ACTION_VIEW` opens via `FileProvider` (`mms_share/`).
- **In-Memory Caches & StateFlows**:
  - `ContactLookupCache`: 60-second TTL (`60_000L` ms) in-memory map keyed by normalized contact suffix (`contactMatchKey`) + deduplicated list (`allContactsList`).
  - `MainViewModel`: `settings` (`SharingStarted.Eagerly`), `selectedCategory`, `searchQuery`, `isDefaultSmsApp`, `isBackupInProgress`, `pendingAssignCategory`, `syncProgress`, `currentCategoryUnreadOnly`, `activeThreads`, `archivedThreads`, `categoryCounts`, `archivedMessageCount`, `totalMessageCount`, `activeRegionBadge`, `showEmulatorDemoOption`.

---

## 6. Interfaces, APIs, Routes, CLI & UI Surface

### Backend / HTTP APIs
`Not Applicable` — TRAISms contains no HTTP/GraphQL/gRPC/WebSocket server or client endpoints because network permissions are removed at manifest merge. All IPC occurs via Android Intents, BroadcastReceivers, ContentProviders, and a Respond-Via-Message Service.

### Android Manifest Components & Intent Contracts (`AndroidManifest.xml`)

| Component | Class | Exported / Permission | Intent Filters / Authorities / Extras |
| :--- | :--- | :--- | :--- |
| **Activity** | `.MainActivity` | `exported="true"`, `adjustResize` | 1) `MAIN` / `LAUNCHER`; 2) `SEND`, `SENDTO` (`DEFAULT`, `BROWSABLE`, schemes `sms`, `smsto`, `mms`, `mmsto`, optional `sms_body` / `EXTRA_TEXT`); internal notification extras `open_thread_key`, `notification_id`, `ACTION_ASSIGN_CATEGORY` |
| **Receiver** | `.data.sms.SmsDeliverReceiver` | `exported="true"`, `BROADCAST_SMS` | `android.provider.Telephony.SMS_DELIVER` (raw PDU bytes via `getMessagesFromIntent`) |
| **Receiver** | `.data.sms.MmsWapPushReceiver` | `exported="true"`, `BROADCAST_WAP_PUSH` | `android.provider.Telephony.WAP_PUSH_DELIVER`, MIME `application/vnd.wap.mms-message`, extras `"data"` (`ByteArray`), `"subscription"` (`Int`) |
| **Receiver** | `.data.sms.SmsMmsStatusReceiver` | `exported="false"` | Custom actions `SMS_SENT`, `SMS_DELIVERED`, `MMS_SENT`, `MMS_DOWNLOADED`; extras `extra_message_id`, `extra_pdu_file_path`, `extra_thread_key`, `extra_subscription_id`, `SmsManager.EXTRA_MMS_DATA` |
| **Receiver** | `.data.sms.SmsNotificationActionReceiver` | `exported="false"` | Custom actions `ACTION_COPY_OTP`, `ACTION_ARCHIVE`, `ACTION_DELETE`; extras `extra_notification_id`, `extra_message_id`, `extra_thread_key`, `extra_otp_code` |
| **Service** | `.data.sms.HeadlessSmsSendService` | `exported="true"`, `SEND_RESPOND_VIA_MESSAGE` | `android.intent.action.RESPOND_VIA_MESSAGE` (`DEFAULT`, schemes `sms`, `smsto`, `mms`, `mmsto`), text via `Intent.EXTRA_TEXT` or `"sms_body"` |
| **Provider** | `androidx.core.content.FileProvider` | `exported="false"`, `grantUriPermissions="true"` | Authority `${applicationId}.mmsfileprovider`; paths `@xml/mms_file_paths` (`mms_pdu/`, `mms_share/`) |

### CLI Tooling (`tools/trai_message_simulator.py`)
Invoked as `python3 tools/trai_message_simulator.py [OPTIONS]` (zero positional arguments, zero network imports):

| Flag | Type | Default | Description & Exit Contract |
| :--- | :--- | :--- | :--- |
| `--self-test` | `store_true` | `False` | Verifies GSM-7 `_ -> 0x11`, 9 TRAI underscore round-trips, 3 numeric `TP-OA` round-trips, UCS-2 emoji/Hindi fallback (`TP-DCS = 0x08`), and 25 scenarios; prints `trai_message_simulator self-test PASSED (25 scenarios verified).` (exit `0` on pass, `1` on assertion error) |
| `--list-scenarios` | `store_true` | `False` | Prints all 25 `SimulatedMessageScenario` items as UTF-8 JSON (`indent=2`, exit `0`) |
| `--encode-pdu` | `store_true` | `False` | Prints uppercase 3GPP TS 23.040 SMS-DELIVER hex PDU using `--scenario` or `--address` + `--body` and optional `--timestamp`; exits `2` on invalid/missing arguments |
| `--send-adb` | `store_true` | `False` | Encodes PDU and executes `adb [-s <serial>] emu sms pdu <PDU_HEX>`; exits `2` if `adb_pdu_supported == False` (long entity >11 chars, RCS, or MMS), exits `adb` returncode on failure, exits `0` on injection |
| `--scenario` | `str` | `None` | Selects a built-in scenario ID (`25` total, see Section 12 test/simulator reference & Section 7 scenarios) |
| `--address` | `str` | `None` | Custom sender header or phone number (`--encode-pdu` / `--send-adb`) |
| `--body` | `str` | `None` | Custom message body (`--encode-pdu` / `--send-adb`, allows empty `""`) |
| `--timestamp` | `int` | `None` | Optional UTC Unix epoch seconds for `TP-SCTS` (`--encode-pdu` only; defaults to current UTC time) |
| `--serial` | `str` | `None` | Optional ADB emulator serial (`--send-adb` only) |
| `-h`, `--help` | `argparse` | — | Prints CLI usage and exits `0` (also default when no action flag is provided) |

### Navigation & Compose UI Hierarchy (`MainActivity.kt` & `ui/`)

| Route (`@Serializable`) | Screen / Destination | Chrome Mode & Triggers | Key UI Flows & Test Tags |
| :--- | :--- | :--- | :--- |
| `MessagesRoute` | `MessagesScreen` | Top-level tab (`bottom_nav_messages`); shows unread badge (`<= 99`); `NavigationBar` (`< 600.dp`) or `NavigationRail` (`>= 600.dp`) | Bold `"TRAISms (<version>)"` (`inbox_app_title`), expandable search (`inbox_search_input`), overflow menu (`inbox_overflow_menu_button`: Sync, Privacy Guide, Mark All Read in Tab, Delete All in Tab, Delete All in App), 8 shortened category tabs (`tab_personal`, `tab_transactional`, `tab_service`, `tab_otp`, `tab_promotional`, `tab_government`, `tab_unknown`, `tab_other`), `Show unread` bar (`category_unread_filter_bar`, `category_unread_state_badge`, `category_unread_filter_summary`, horizontal-drag `Switch` `category_unread_only_switch`), defensive thread list (`messages_lazy_column`), compact light-blue icon-only compose FAB (`compose_sms_fab`) |
| `ArchiveRoute` | `ArchiveScreen` | Top-level tab (`bottom_nav_archive`) | Local search (`archive_search_input`), long-press multi-select batch Unarchive/Delete, swipe gestures (`Unarchive` + Undo snackbar) |
| `BackupRoute` | `BackupScreen` | Top-level tab (`bottom_nav_backup`) | 4-step `.trai` SAF encrypted Drive backup/restore, passphrase validation (`>= 6` trimmed chars), schedule `FilterChip`s (`OFF`, `DAILY`, `EVERY_3_DAYS`, `WEEKLY`, `MONTHLY`, `CUSTOM` `1..365` days) |
| `SettingsRoute` | `SettingsScreen` | Top-level tab (`bottom_nav_settings`) | Default SMS activation + Restricted Settings guidance, font size/bold + live preview, **Settings-exclusive** Promotional (`promo_preset_*`) & OTP (`otp_preset_*`) auto-delete chips (`0, 1, 3, 7, 15, 30` days), RCS/MMS toggles, independent left/right swipe chips, unarchive toggle, region selector (`AUTO`, `IN`, `US`, `GB`, `CA`, `EU_EN`, `GLOBAL_EN`), backup schedule, Biometric AppLock toggle, manual re-categorization, Danger Zone Delete All (`"DELETE"` confirmation), version footer |
| `OnboardingRoute` | `OnboardingScreen` | Child modal/full route (`BackHandler` supported; auto-pops when `hasReadSmsPermission()` completes) | Offline security pillars, `ROLE_SMS` & runtime permissions setup, `RestrictedSettingsGuidanceCard`, optional emulator Demo Inbox seed button |
| `ThreadDetailRoute(threadKey)` | `ThreadDetailScreen` | Child route (`thread_back_button`) | Verified RBM header badge, move category & archive actions, RBM Business banner + horizontal `RbmRichCardCarousel` + scheme-validated CTA buttons (`https`/`http`/`tel`/`geo`), inline image/video/audio/file/vCard previews & zoom dialog, swipe/tap quoted reply, long-press Copy/Forward, tapback reactions, SMS/MMS/quoted composer (hidden on read-only alphanumeric/RBM threads) |
| `ComposeSmsRoute(initialRecipient, initialBody)` | `ComposeSmsScreen` | Child route (`compose_back_button`); navigates to `ThreadDetailRoute` on send | Single & multi-recipient group MMS chips (`compose_recipient_input`), live `ContactLookupCache` suggestions, attachment picker (`Media`, `File`, `Contact vCard`, `Location Note`), toggleable MMS subject, GSM/MMS counter |
| Pre-Navigation Gate | `AppLockGateScreen` | Rendered directly in `TraiSmsPrimaryApp` whenever `settings.appLockEnabled && !isSessionUnlocked` | Biometric/Device Credential gate (`unlock_biometric_button`); blocks navigation & defers external intents until unlocked |

### Libraries / SDKs
`Not Applicable` — `:app` is an Android application module rather than a published library or SDK; internal data/domain interfaces are detailed in Sections 4, 5, and 7.

---

## 7. Core Domain Logic, Algorithms & Workflows

### Hierarchical SMS/MMS/RCS Categorization (`SmsCategorizationPipeline`)

```mermaid
flowchart TD
    IN["Raw Message (rawAddress, body, isContact, customRule, region)"] --> OTP_PRE["Pre-pass: OtpDetector.analyze(body)"]
    OTP_PRE --> L0{"customRuleCategory != null?"}
    L0 -- Yes --> R0["Category = customRuleCategory (USER_RULE, 1.0f)"]
    L0 -- No --> L1A{"isSavedContact == true?"}
    L1A -- Yes --> R1A["Category = PERSONAL (SAVED_CONTACT, 1.0f)"]
    L1A -- No --> L1A5{"SenderType == FULL_NUMERIC_PHONE?"}
    L1A5 -- Yes --> L1A5_OTP{"Strict OTP + Code?"}
    L1A5_OTP -- Yes --> R1A5_O["Category = OTP (OTP_DETECTOR, 0.99f)"]
    L1A5_OTP -- No --> R1A5_U["Category = UNKNOWN (UNSAVED_NUMBER, 1.0f)"]
    L1A5 -- No --> L1B{"Strict OTP + Code?"}
    L1B -- Yes --> R1B["Category = OTP (OTP_DETECTOR, 0.99f)"]
    L1B -- No --> L1C{"TRAI DLT Suffix (P/S/T/G) or 127xxx?"}
    L1C -- Yes --> R1C["PROMOTIONAL / SERVICE / TRANSACTIONAL / GOVERNMENT (0.96-0.98f)"]
    L1C -- No --> L1D{"Placeholder + Pending MMS?"}
    L1D -- Yes --> R1D["Category = OTHER (PENDING_MMS_FALLBACK, 0.0f)"]
    L1D -- No --> L2["OfflineSmsMlClassifier (LiteRT + EmbeddedKotlinSmsModel)"]
    L2 --> L3{"topConfidence >= 0.60f?"}
    L3 -- Yes --> R2["Predicted Category (LITERT_INT8 or EMBEDDED_ML)"]
    L3 -- No --> R3["Category = OTHER (LOW_CONF_FALLBACK)"]
```

- **Address Normalization & RBM Humanization (`PhoneAndSenderNormalizer`)**:
  - `unwrapTransportAddress`: Strips schemes (`tel:`, `sip:`, `sips:`, `smsto:`, `sms:`, `mmsto:`, `mms:`, `rbm:`, `bot:`), carrier type suffixes (`/TYPE=PLMN|IPv4|IPv6`), query/URI params (`?`, `;`), SIP `@domain` on numeric local parts (`>= 7` digits with no letters), and converts `00([1-9]\d{6,})` international dialing prefixes into `+$1`.
  - `normalizeThreadKey`: Numeric phones >= 10 digits normalize to `"NUM_<last10>"`; shortcodes (3–6 digits) keep digits; alphanumeric/RBM handles uppercase with whitespace collapsed to `-`.
  - `isRbmAgentAddress` & `formatDisplaySender`: Detects `rbm:`/`bot:`, `@rbm.`, `@botplatform.`, and `.rbm.goog` addresses; strips scheme, `@domain`, trailing `_agent`/`_bot`, trailing alphanumeric console hash tokens (excluding `"24x7"`/`"360"`) or 8-char console IDs outside `commonEightCharWords` (34 words), preserves uppercase initialisms across the 30-token `upperInitialismTokens` set (`sbi`, `hdfc`, `icici`, `idfc`, `idbi`, `hsbc`, `pnb`, `rbl`, `lic`, `irctc`, `bsnl`, `mtnl`, `uidai`, `epfo`, `npci`, `rbi`, `trai`, `pvr`, `kfc`, `bmw`, `tvs`, `upi`, `emi`, `otp`, `kyc`, `gst`, `uk`, `usa`, `uae`, `ai`), and title-cases readable brand names (for example `burger_king_india_ixyeuooe_agent@rbm.goog` -> `Burger King India`).
- **Context-Gated OTP Extraction (`OtpDetector`)**:
  - Requires explicit OTP context (`otp`, `one-time-password`, `verification code`, `security code`, `login code`, `auth(entication) code`, `passcode`, `2fa code`, `sign-in code`, `verify your`, `verification pin`, `secret code`, `confirm(ation) code`) or secrecy warnings (`do not share`/`never share` without pure transaction phrasing like `debited`, `credited`, `withdrawn`, `deposited`, `avl bal`, `statement for`).
  - Scrubs currency amounts (`inr`/`rs.`/`$`/`₹`), durations (`10 mins`, `30 secs`), and phone numbers (`+\d...`, `9+` digits); excludes 4-digit years (`1990..2099`) and masked card/account fragments (`ending in XXXX`, `XX1234`, `****1234`); prioritizes alphanumeric tokens after `code/otp/pin/passcode` and 6-digit numeric codes before 4–8 digit fallback tokens.
- **ML Classifier (`OfflineSmsMlClassifier` & `EmbeddedKotlinSmsModel`)**:
  - Tokenizes `"$senderHeader $body"` lowercase against `assets/models/vocab.txt` (`maxSeqLen = 64`). When `models/universal_en_sms_int8.tflite` is bundled, blends `0.65f` LiteRT output with `0.35f` `EmbeddedKotlinSmsModel`; currently `universal_en_sms_int8.tflite` is absent from `assets/models/`, so `EmbeddedKotlinSmsModel` runs natively with calibrated log-priors across 6 classes (`PERSONAL`, `TRANSACTIONAL`, `SERVICE`, `OTP`, `PROMOTIONAL`, `GOVERNMENT`), regional priors (`IN`, `US`, `GB`, `CA`, `EU_EN`), government header rules, and structural boosts for opt-out footers (`reply stop`, `t&c apply`), `% off`/`cashback`, promotional campaign phrases (`black friday`, `flash sale`, `order now`), and currency symbols.

### MMS PDU Codec & Offline GSMA RBM Interop (`MmsPduCodec` & `RcsInteropCodec`)
- **`MmsPduCodec`**: Encodes and decodes OMA-TS-MMS-ENC binary PDUs (`M-Send.req`, `M-Notification.ind`, `M-Retrieve.conf`, `M-Delivery.ind`, `M-Read-Orig.ind`, `M-NotifyResp.ind`, `M-Acknowledge.ind`, `M-Read-Rec.ind`, `M-Send.conf`), automatically builds `application/smil` XML slide presentations and orders parts by SMIL `src` refs, decodes RFC 2047 `=?charset?B|Q?...?=` headers, and handles UTF-16BE/UTF-16LE/UTF-8/ISO-8859-1 MIBenum charsets.
- **`RcsInteropCodec`**:
  - Parses both `richCard` (`standaloneCard` / `carouselCard`) and GSMA UP 2.0 `generalPurposeCard` / `generalPurposeCardCarousel` payloads offline, extracting media (`contentInfo` / `mediaUrl`), titles, descriptions, and suggestion buttons (`OPEN_URL`, `DIAL`, `OPEN_MAP` `geo:` URI).
  - Synthesizes multi-image bridged RBM MMS broadcasts into interactive horizontal carousels (`synthesizeBridgedMultiImageCarousel`) by splitting paragraphs and extracting inline URLs as `"Order Now"` / `"Open Link"` actions.
  - Parses GSMA File Transfer over HTTP XML (`parseGsmaFtHttpXml`), strips HTML offline (`stripHtmlOffline`), builds/parses vCard 3.0 contacts, and encodes/parses Google Messages reaction fallback strings (`Liked/Loved/Laughed at/Disliked "..."` and `Reacted <emoji> to "..."`).

### Sync, Incomplete-MMS Healing, Send, Delete, Backup & Scheduled Jobs (`SmsRepository`, `SystemSmsHelper`, `worker/`)
- **Device Inbox Sync (`syncDeviceSmsInChunks`)**:
  - Serialized by `importMutex`. Reads `Telephony.Sms` in batches of `500` and `Telephony.Mms` in batches of `100` sorted `date DESC`, with `queryWithColumnFallback` handling OEM column/sort rejections.
  - Resolves missing MMS senders across 6 tiers: `content://mms/<id>/addr` (`type=137` -> non-recipients -> recipients) -> `canonical-addresses` + `conversations?simple=true` -> sibling `content://sms` rows -> RBM JSON `senderName` -> `"MMS-GATEWAY"` / `"UNKNOWN"`.
  - Excludes `smsDao.getIncompleteSystemMmsRows()` from `skipMmsIds` so previously imported `"PENDING_DOWNLOAD"` / unresolved MMS rows are automatically healed in-place when Google Messages or the OS completes download or metadata population (preserving any `"USER_RULE"` or `"MANUAL_MOVE"` manual override).
  - Scans imported messages lacking attachments for reaction fallback text and folds them onto target messages (`isHiddenReaction = true`, `isRead = true`, `transportType = "RCS"` when `rcsChatsEnabled`).
  - Auto-marks newly incoming `PROMOTIONAL` delta SMS/MMS as read when `!isInitialSync` (while leaving initial historical bulk imports untouched), and upgrades prior `"UNSAVED_NUMBER"`/`UNKNOWN` rows to `PERSONAL` if a contact now resolves.
  - Updates `initialSyncCompleted = true` only when `!isPostInitialDeltaSync`, avoiding redundant DataStore re-encryption on routine foreground syncs.
- **Periodic Workers (`WorkScheduler`)**:
  - `PromotionalCleanupWorker` (every 12h when `promoAutoDeleteDays > 0`): deletes expired unarchived `PROMOTIONAL` SMS/MMS from Room + Telephony + disk attachments.
  - `OtpCleanupWorker` (every 12h when `otpAutoDeleteDays > 0`): deletes expired unarchived `OTP` SMS/MMS from Room + Telephony + disk attachments.
  - `ScheduledBackupWorker` (every `1`, `3`, `7`, `30`, or `N` days `1..365`): exports encrypted `.trai` backup to the persisted SAF Drive URI whenever `backupSchedule != OFF`, URI is saved, and passphrase is set (`runAttemptCount < 3` retry cap across all 3 workers).

---

## 8. Authentication, Authorization & Security Controls

### Network & OS Data-Exfiltration Controls
- **Zero Network Permissions (`app/src/main/AndroidManifest.xml`)**: Declares `<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />` and `<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove" />`. Transitive libraries cannot re-introduce network access.
- **Zero Network Client Code**: Zero imports or usages of `java.net.HttpURLConnection`, `java.net.URLConnection`, `okhttp3`, `retrofit2`, `android.webkit.WebView`, `Firebase`, or external sockets exist in `app/src/main/java` or `tools/trai_message_simulator.py`.
- **Android Cloud Backup & Device-to-Device Transfer Disabled**: `android:allowBackup="false"`, `android:fullBackupContent="false"`, `tools:replace="android:allowBackup,android:fullBackupContent"`, `res/xml/backup_rules.xml`, and `res/xml/data_extraction_rules.xml` exclude `root`, `file`, `database`, `sharedpref`, and `external`.
- **Stripped Play Dependency Metadata**: `dependenciesInfo { includeInApk = false; includeInBundle = true }` omits encrypted Play Store dependency metadata blocks from release APKs.

### Android Permission & Component Protection Matrix

| Permission / Boundary | Component / Caller | Purpose & Enforcement |
| :--- | :--- | :--- |
| `READ_SMS`, `SEND_SMS`, `RECEIVE_SMS`, `RECEIVE_MMS`, `RECEIVE_WAP_PUSH` | Telephony sync, `SmsDeliverReceiver`, `MmsWapPushReceiver`, `HeadlessSmsSendService` | Checked via `SystemSmsHelper.hasReadSmsPermission()` / `hasSendSmsPermission()` / `isDefaultSmsApp()` (`RoleManager.ROLE_SMS` on API 29+) |
| `BROADCAST_SMS`, `BROADCAST_WAP_PUSH`, `SEND_RESPOND_VIA_MESSAGE` | Exported system receivers & service | Restricted by Android signature-level broadcast/service permissions so untrusted third-party apps cannot spoof `SMS_DELIVER`, `WAP_PUSH_DELIVER`, or `RESPOND_VIA_MESSAGE` |
| `READ_CONTACTS` | `ContactLookupCache` | Optional permission (`ContextCompat.checkSelfPermission`); clears cache and skips OS lookup cleanly when denied |
| `POST_NOTIFICATIONS` | `SmsNotificationHelper` | Runtime checked on Android 13+ (API 33+) before posting notifications |
| `USE_BIOMETRIC` | `MainActivity` | Guards local vault unlock via Android `BiometricPrompt` + `KeyguardManager` |
| Non-exported internal components | `SmsNotificationActionReceiver`, `SmsMmsStatusReceiver`, `FileProvider` | Declared `android:exported="false"`; `PendingIntent`s strictly use `FLAG_IMMUTABLE` (zero `FLAG_MUTABLE`) |

### Biometric / Device-Credential App Lock & Privacy Controls
- **App Lock (`MainActivity` + `AppLockGateScreen`)**:
  - When `AppSettings.appLockEnabled` is `true`, `TraiSmsPrimaryApp` blocks navigation (rendering `AppLockGateScreen` and deferring pending deep links/intents) until unlocked via native `android.hardware.biometrics.BiometricPrompt` (`BIOMETRIC_STRONG or BIOMETRIC_WEAK or DEVICE_CREDENTIAL` on API 30+, deprecated `setDeviceCredentialAllowed(true)` on API 29, automatic pass on insecure/pre-API-29 devices).
  - *Session scope*: `isSessionUnlocked` uses `rememberSaveable` for the process lifetime and does **not** re-lock automatically on `ON_STOP` or inactivity timeout.
- **Notification Redaction (`SmsNotificationHelper`)**: Uses `NotificationCompat.VISIBILITY_PRIVATE`. When `settings.appLockEnabled` is `true`, replaces sender/body with `"New ${category.title} SMS"` / `"Unlock TRAISms to view encrypted message"`, strips extracted OTP previews, and omits the `Copy OTP` action button.
- **Screenshots Explicitly Unblocked**: `MainActivity.onCreate` calls `window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)`. Zero `FLAG_SECURE` or `SecureFlagPolicy.SecureOn` occurrences exist across the codebase so users can capture screenshots freely.
- **Sensitive Clipboard Tagging (`CategoryUiHelpers.copyOtpToClipboard`, `SmsNotificationActionReceiver`)**: On Android 13+ (API 33+), sets `ClipDescription.EXTRA_IS_SENSITIVE = true` in `PersistableBundle` so the OS keyboard/clipboard overlay masks copied OTP values.

### Cryptographic Controls & Input Sanitization
- **Hardware Master Key & Settings (`TinkKeyManager`, `EncryptedSettingsStore`)**: `AndroidKeysetManager` stores `AES256_GCM` keyset inside `android-keystore://traisms_hardware_master_key_v1` (falling back to in-memory keyset only on headless unit-test VMs without Keystore), protecting `traisms_sqlcipher_passphrase.enc` and `traisms_secure_settings.pb`.
- **SQLCipher Database (`TraiSmsDatabase`)**: 32-byte `SecureRandom` key passed as a copy to `SupportOpenHelperFactory`, zeroed in `finally` immediately after opening `traisms_encrypted_vault.db`.
- **Encrypted `.trai` Exports (`BackupCryptoEngine`)**: `PBKDF2WithHmacSHA256` (`600_000` iterations, 16-byte salt, 256-bit AES-GCM, 12-byte IV, `MAGIC_HEADER` AAD), explicit array/char zeroing in `finally`, `128 MiB` decompressed size limit.
- **SQL Injection & File/Intent Validation**:
  - Room `@Query` bindings parameterize every user argument; `SmsRepository.searchActiveThreads` escapes `\`, `%`, and `_` and `SmsDao.searchActiveThreads` retains all `10` `LIKE ... ESCAPE '\'` clauses.
  - `SystemSmsHelper.sanitizeFileName` strips path traversal separators (`..`, `/`, `\`), control bytes, and invalid chars; `FileProvider` is restricted to `mms_pdu/` and `mms_share/`.
  - `ThreadDetailScreen.launchRbmSuggestionAction` validates URI schemes strictly: allows only `https`/`http` with non-blank `host` for `ACTION_VIEW` and `geo:` for maps (`tel:` via `Uri.fromParts` for `ACTION_DIAL`), rejecting unsafe schemes such as `javascript:` or `file:`.
  - **Destructive Action Confirmation**: Global delete in `MessagesScreen` and `SettingsScreen` requires typing exact uppercase `"DELETE"` in `GlobalDeleteAllMessagesDialog`.

---

## 9. External Integrations & Third-Party Services

Because all internet permissions are removed and no networking libraries are compiled, TRAISms performs **zero outbound HTTP, cloud, Firebase, Gemini API, or analytics calls**. All external interactions are strictly **local on-device Android OS / Telephony / Storage bridges**:

| On-Device OS Interface | Android API / Package | Direction | Fallback & Offline Behavior |
| :--- | :--- | :--- | :--- |
| **Telephony SMS / MMS / MMS-SMS Providers** | `Telephony.Sms`, `Telephony.Mms`, `Telephony.MmsSms` (`content://mms-sms/conversations?simple=true`, `canonical-addresses`, `content://mms/<id>/part`, `addr`) | Read + Default-SMS Write/Delete | `queryWithColumnFallback` degrades through 4 projection/sort tiers when OEM ContentProviders reject optional columns (`date_sent`, `m_type`, `sub_cs`) |
| **Carrier SMS / MMS Radio Dispatch** | `SmsManager` (`sendMultipartTextMessage`, `sendMultimediaMessage`, `downloadMultimediaMessage`) | Local Carrier Dispatch | `PendingIntent` (`FLAG_IMMUTABLE`) callbacks to `SmsMmsStatusReceiver`; URI permissions granted strictly to `com.android.mms.service` and `com.android.phone`; falls back cleanly in emulator tests |
| **Contacts Provider** | `ContactsContract.CommonDataKinds.Phone`, `PhoneLookup` | Read-only | Optional `READ_CONTACTS`; degrades cleanly when denied; 60s in-memory `ContactLookupCache` |
| **Storage Access Framework (SAF)** | `ActivityResultContracts.CreateDocument`, `OpenDocument`, `ContentResolver.takePersistableUriPermission` | Local / User-Chosen Provider (for example Google Drive client app via Android SAF) | Opening `"wt"` falls back to default `openOutputStream(uri)` if target SAF document provider rejects truncate mode |
| **OS Intents & File Viewing** | `RoleManager.ROLE_SMS`, `Settings.ACTION_APPLICATION_DETAILS_SETTINGS`, `ACTION_MANAGE_DEFAULT_APPS_SETTINGS`, `ACTION_VIEW`, `ACTION_DIAL` | Activity Launch | `launchExternalSettingsIntent` attaches `FLAG_ACTIVITY_NEW_TASK` for non-Activity contexts and falls back safely; RBM URLs enforce `http`/`https`/`geo`/`tel` schemes |
| **Biometric / Keyguard Auth** | `android.hardware.biometrics.BiometricPrompt`, `BiometricManager`, `KeyguardManager` | Local OS Auth | Auto-passes when device lacks lockscreen security or runs pre-API-29 |
| **Google Services & Secrets Plugins** | `com.google.gms.google-services`, `secrets-gradle-plugin` | Build-time only (inert) | Configured with `googleServices.missing.passthrough=true` (`MissingGoogleServicesStrategy.WARN`) and `.env.example` commented out (`GEMINI_API_KEY` unset) so no Firebase/Gemini SDKs or API keys enter the build |

---

## 10. Configuration, Environment Variables & Feature Flags

Zero `System.getenv` or `System.getProperty` calls appear in production Kotlin code (`app/src/main/java`). All build-time properties, local shell variables, CI inputs/secrets, `BuildConfig` constants, and runtime `AppSettings` flags are listed below (with **zero secret values exposed**):

### 10.1 Build, Versioning & Signing Configuration Keys

| Key / Variable Name | Source / File | Type | Required | Default Value | Exact Effect |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `VERSION_NAME` | `version.properties` | `String` | Yes | `1.0.15` | Baseline semantic version consumed by Gradle & GitHub Releases |
| `VERSION_CODE` | `version.properties` | `Int` | Yes | `16` | Monotonic Android integer `versionCode` consumed by Gradle & CI |
| `-PversionName` | Gradle property (`app/build.gradle.kts`) | `String` | No | `version.properties` `VERSION_NAME` (`"1.0.0"` if missing) | Overrides APK `versionName` and `BuildConfig.VERSION_NAME` at build time |
| `-PversionCode` | Gradle property (`app/build.gradle.kts`) | `Int` | No | `version.properties` `VERSION_CODE` (`1` if missing) | Overrides APK `versionCode` and `BuildConfig.VERSION_CODE` at build time |
| `-PreleaseKeystorePath` / `KEYSTORE_PATH` / `keystore.properties:storeFile` | CLI prop -> Env -> Properties (`app/build.gradle.kts`) | `String` (path) | For release signing | `"${rootDir}/my-upload-key.jks"` | Selects PKCS12/JKS keystore for `signingConfigs.release` |
| `-PreleaseStorePassword` / `STORE_PASSWORD` / `RELEASE_KEYSTORE_PASSWORD` / `keystore.properties:storePassword` | CLI prop -> Env -> Properties | `String` | If `storeFile` exists | Empty / omitted | Password unlocking the release keystore |
| `-PreleaseKeyAlias` / `KEY_ALIAS` / `RELEASE_KEY_ALIAS` / `keystore.properties:keyAlias` | CLI prop -> Env -> Properties | `String` | No | `"upload"` | Key alias inside release keystore |
| `-PreleaseKeyPassword` / `KEY_PASSWORD` / `RELEASE_KEY_PASSWORD` / `keystore.properties:keyPassword` | CLI prop -> Env -> Properties | `String` | If `storeFile` exists | Empty / omitted | Private key password for release alias |
| `org.gradle.jvmargs` | `gradle.properties` | `String` | Yes | `-Xmx4g -Dfile.encoding=UTF-8` | Configures Gradle daemon heap & UTF-8 encoding |
| `org.gradle.parallel` / `caching` / `configuration-cache` / `workers.max` | `gradle.properties` | `Boolean` / `Int` | Yes | `true` / `true` / `true` / `4` | Enables parallel cached Gradle execution |
| `kotlin.code.style` / `kotlin.compiler.execution.strategy` | `gradle.properties` | `String` | Yes | `official` / `in-process` | Enforces Kotlin style and in-process compiler strategy |
| `android.nonTransitiveRClass` | `gradle.properties` | `Boolean` | Yes | `true` | Scopes generated `R` classes per module |
| `googleServices.missing.passthrough` | `gradle.properties` | `Boolean` | Yes | `true` | Allows builds without `google-services.json` |
| `GEMINI_API_KEY` | `.env.example` (commented out) / `.env` | `String` | No | Commented out (`""`) | Secrets Gradle Plugin template entry; remains unpopulated |
| `FIREBASE_APPCHECK_DEBUG_TOKEN` | `app/build.gradle.kts` `secrets.ignoreList` | `String` | No | Ignored | Excluded by Secrets Gradle Plugin if present in environment |

### 10.2 GitHub Actions Workflow Secrets, Variables, Inputs & Shell Environment

| Name | Source | Type | Required | Default | Exact Effect |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `PINNED_RELEASE_CERT_SHA256` | `.github/workflows/release-apk.yml` | `String` | Yes | `d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6` | Pinned expected SHA-256 of release keystore and verified APK signer |
| `vars.RELEASE_SIGNING_CERT_SHA256` | GitHub Repo Variable | `String` | No | `""` | If configured in GitHub Repo Variables, CI fails on mismatch with pinned digest |
| `secrets.RELEASE_KEYSTORE_BASE64` | GitHub Repo Secret | `String` (b64) | Yes | — | Decoded to `my-upload-key.jks` during CI build; CI fails hard if absent |
| `secrets.RELEASE_KEYSTORE_PASSWORD` / `secrets.STORE_PASSWORD` | GitHub Repo Secret | `String` | Yes | — | Release keystore store password (`::add-mask::` masked) |
| `secrets.RELEASE_KEY_PASSWORD` / `secrets.KEY_PASSWORD` | GitHub Repo Secret | `String` | No / Fallback | Empty if unset (key password check requires non-empty primary/legacy) | Release key password (`::add-mask::` masked) |
| `secrets.RELEASE_KEY_ALIAS` | GitHub Repo Secret | `String` | No | `"upload"` | Release signing key alias |
| `secrets.DEBUG_KEYSTORE_BASE64` | GitHub Repo Secret | `String` (b64) | Yes on `ddastoor/TRAISms` / tag / dispatch | Generates ephemeral debug keystore only on forks | Persistent `debug.keystore` for upgradeable debug CI builds |
| `secrets.GITHUB_TOKEN` | GitHub Actions | `String` | Yes (auto) | Auto-injected | Used as `GH_TOKEN` for `gh release create` / `upload` / `edit` |
| `github.event.inputs.release_tag` / `version_code` | `workflow_dispatch` | `String` | No | `""` | Manual tag/versionCode overrides during dispatch |
| `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `PATH` | Shell / `test_apk_upgrade_compatibility_spec.py` | `String` | Local build/test | Host JDK 21 & Android SDK | Configures Java 21, `gradle`, `aapt2`, `apksigner`, `adb` |

### 10.3 `BuildConfig` & Runtime `AppSettings` Flags

- **`BuildConfig`**: `APPLICATION_ID` (`"com.traisms.app"`), `BUILD_TYPE`, `DEBUG`, `VERSION_CODE` (`16`), `VERSION_NAME` (`"1.0.15"`).
- **Runtime Settings (`AppSettings` in `EncryptedSettingsStore.kt`)**:
  - `promoAutoDeleteDays` (`7`), `otpAutoDeleteDays` (`0`): Days before unarchived `PROMOTIONAL`/`OTP` items expire (12h periodic workers; `<= 0` cancels).
  - `leftSwipeAction` (`ARCHIVE`), `rightSwipeAction` (`ASSIGN_CATEGORY`): Swipe actions across Inbox & Archive rows (`ARCHIVE`, `DELETE`, `ASSIGN_CATEGORY`).
  - `unarchiveOnNewSms` (`true`): Reopens archived threads into Inbox upon new incoming SMS.
  - `regionOverride` (`"AUTO"`): `"AUTO"`, `"IN"`, `"US"`, `"GB"`, `"CA"`, `"EU_EN"`, or `"GLOBAL_EN"`.
  - `backupSchedule` (`OFF`) & `customBackupDays` (`7`): Controls `ScheduledBackupWorker` cadence (`1..365` days).
  - `appLockEnabled` (`false`): Activates `AppLockGateScreen`, biometric prompt, and notification redaction.
  - `initialSyncCompleted` (`false`), `onboardingDismissed` (`false`): Controls initial vs post-initial promotional auto-read delta handling and setup banner visibility.
  - `smsFontSize` (`DEFAULT`: `DEFAULT`, `LARGE`, `LARGER`) & `smsFontBold` (`false`): Scales message bodies (`15/18/21 sp`) and snippets (`14/16.5/19 sp`).
  - `categoryShowUnreadOnly` (`emptyMap()` -> defaults each category to `true`): Independent per-category unread filter state.
  - `rcsChatsEnabled` (`true`), `autoDownloadMms` (`true`), `sendReadReceipts` (`true`): Controls reaction bar/fallback transmission, automatic `M-Notification.ind` carrier download trigger, and `M-Read-Rec.ind` read receipts on thread open.

---

## 11. Error Handling, Resilience & Observability

- **Zero External Observability / Crash Reporting**: Zero third-party analytics, Crashlytics, or HTTP telemetry endpoints exist (`0` network permissions).
- **Telephony & OEM Provider Resilience (`SystemSmsHelper`)**: `queryWithColumnFallback` catches OEM `SQLiteException`/`IllegalArgumentException` across `Sms` and `Mms` queries and degrades safely across projection tiers and `sortOrder = null`. Malformed charset / Latin-1-encoded UTF-8 MMS subjects and parts are automatically repaired using `MmsPduCodec.charsetForMibEnum`.
- **Database & Settings Fault Tolerance**: `EncryptedSettingsStore` catches decryption or JSON deserialization exceptions on `traisms_secure_settings.pb` and recovers gracefully to `AppSettings()`. `TinkKeyManager` regenerates missing/corrupted database passphrases cleanly inside `noBackupFilesDir`. Room transactions (`withTransaction`) wrap multi-table `.trai` restores.
- **Incomplete-MMS Self-Healing**: Any MMS initially stored as `"PENDING_DOWNLOAD"`, unresolved sender, or placeholder body is queried via `SmsDao.getIncompleteSystemMmsRows()`, excluded from skip sets on subsequent syncs, and healed seamlessly once carrier/system tables populate parts or addresses.
- **PDU Bounds & Carrier Dispatch Fallback**: `MmsPduCodec` caps uintvar counts (`<= remaining / 2`, max `1024` parts) and validates header/payload slices before array copies. Temporary `.pdu` files are deleted inside `finally` blocks in `SmsMmsStatusReceiver` callbacks. Failed outgoing SMS/MMS on emulators lacking radio hardware transition cleanly to `"SENT"` for simulator workflows, while physical devices mark `"FAILED"` and surface inline Retry actions (`DeliveryStatusIndicator`).
- **Worker & Cancellation Discipline**: All `CoroutineWorker` classes, `BroadcastReceiver.goAsync()` coroutines, `HeadlessSmsSendService`, and `MainViewModel` coroutines explicitly rethrow `CancellationException` and cap worker retries at `runAttemptCount < 3`.
- **UI Progress & Snackbar Feedback**: `SmsRepository.syncProgress` (`SyncProgressState(isSyncing, importedCount)`) drives `LinearProgressIndicator` (`sync_progress_label`); `MessagesScreen` uses `showReplacingSnackbar` and `SettingsScreen` dismisses prior snackbars before showing confirmations so rapid user taps never queue stale banners.

---

## 12. Build, Tooling, Testing & CI/CD Pipeline

### Build Commands, Signing & ProGuard (`app/build.gradle.kts`, `app/proguard-rules.pro`)
- **Required Toolchain Environment**: `JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64`, `ANDROID_HOME=$HOME/Android/Sdk`, Android Build Tools `37.0.0`, Gradle `9.3.1`.
- **Signing**: Release builds enable v1, v2, and v3 signing (`enableV4Signing = false`) reading credentials from Gradle `-P` properties -> environment variables -> gitignored `keystore.properties` -> `${rootDir}/my-upload-key.jks`. Pinned SHA-256 release signing certificate digest: `d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`. Debug builds sign consistently with `${rootDir}/debug.keystore` (`androiddebugkey`).
- **Build & Verification Commands**:
  1. Release & Debug APKs: `gradle :app:assembleRelease :app:assembleDebug --console=plain`
  2. Kotlin + Unit Test Compile: `gradle :app:compileDebugKotlin :app:compileDebugUnitTestKotlin --console=plain`
  3. Python Spec Suite (`92` tests across `12` files): `python3 -m unittest discover -s app/src/test -p "test_*.py" -v`
  4. Offline PDU Simulator (`25` scenarios): `python3 tools/trai_message_simulator.py --self-test`
  5. Kotlin Unit & Robolectric Suite (`130` tests across `24` files): `gradle :app:testDebugUnitTest --console=plain`
  6. Android Instrumented Test (`1` test, requires device/emulator): `gradle :app:connectedDebugAndroidTest`
- **ProGuard (`app/proguard-rules.pro`)**: Note `isMinifyEnabled = false` in `release` currently, though `proguard-rules.pro` defines keep rules for Tink, SQLCipher native calls, Room entities/DAOs, `@Serializable` serializers/enums, and LiteRT.

### Complete Automated Test Suite Inventory (`223` Automated Checks Across `37` Test Files + `25`-Scenario CLI Self-Test)

#### Kotlin JVM & Robolectric Suites (`24` files under `app/src/test/java/com/example/`, `130` `@Test` methods; Robolectric `sdk = [34]`)

| Suite File | `@Test` | Key Harness & Scope |
| :--- | :---: | :--- |
| `AndroidToolsBugHuntRobolectricTest.kt` | 6 | Fake SMS/MMS/SAF/Contacts providers, `createEmptyComposeRule()`, `360dp`/`411dp`/`526dp`/`840dp` viewports: DESC reaction folding, SAF `wt` fallback, surrogate SMS split, `ic_stat_traisms`, AppLock deep-link deferral |
| `ApkUpgradeAndMigrationRobolectricTest.kt` | 4 | Package/authority invariants, Room `MIGRATION_1_2` preservation, Tink `AppSettings` forward/backward migration, `.trai` round-trip |
| `BugHuntEdgeCasesRobolectricTest.kt` | 6 | Fake providers + services: `MmsPduCodec` malformed/UTF-16/RFC2047 guards, normalizer/OTP/crypto bounds, SQL `LIKE` escaping & 1000-key chunking, receivers/`HeadlessSmsSendService`/workers, OTP clipboard sensitivity, rotation intent cleanup |
| `CategoryMarkAllReadRobolectricTest.kt` | 3 | Fake SMS provider: `markAllActiveInCategoryAsRead` updating Room + Telephony + cancelling notifications while isolating archived & other 7 categories |
| `CategoryUnreadFilterRobolectricTest.kt` | 5 | Per-category `Show unread` default `true`, Tink cold reload, unread Room Flow filtering, `empty_unread_show_all_button`, reactive `MainViewModel` state |
| `ComposeSmsScreenRobolectricTest.kt` | 2 | Keyboard-open `526dp` layout visibility, live contact search/selection, and send flow |
| `ExampleRobolectricTest.kt` | 9 | Semantic `BuildConfig`, categorization hierarchy, UK/US/CA ML priors, `.trai` wrong-passphrase rejection, 4-tab nav launch, App Info/ECM intents |
| `ExampleUnitTest.kt` | 1 | Plain JUnit 4 baseline sanity test (`addition_isCorrect`) |
| `GsmaRbmCarouselAndSenderPolishRobolectricTest.kt` | 5 | `formatDisplaySender`, GSMA UP 2.0 carousel parsing offline, bridged 4-image Burger King upgrade at `360dp`, CTA URI scheme safety, space-normalized RBM search |
| `InboxUiRefinementsRobolectricTest.kt` | 6 | Settings-exclusive OTP/Promo auto-delete, icon-only light-blue FAB across `360dp`/`840dp`, shortened tabs at `360dp` `LARGER`, bold `"TRAISms (<version>)"` header without region badge, security invariants |
| `IndependentSwipeActionsRobolectricTest.kt` | 4 | 9 left/right swipe configs, legacy Tink migration, live swipes in `MessagesScreen` and `ArchiveScreen` |
| `MmsRcsDefaultSmsRobolectricTest.kt` | 8 | Group `M-Send.req` + SMIL PDU round-trip, `MIGRATION_1_2`, `MmsWapPushReceiver`/`FileProvider`/`SmsMmsStatusReceiver`, RBM reactions/vCard, non-deadlocking location dialog, Default SMS anti-loop + AppLock gate |
| `OtpAutoDeleteRobolectricTest.kt` | 4 | Surgical expired unarchived `OTP` deletion across Room + Telephony + disk, `MessagesScreen` omitting inline auto-delete bar, `SettingsScreen` OTP/Promo presets, persistence |
| `PromotionalAutoReadRobolectricTest.kt` | 5 | Fake SMS provider: delta `PROMOTIONAL` SMS auto-read even off Default SMS role, keeping non-Promo + `_P`-OTP unread |
| `RbmRichCardAndMmsSyncRobolectricTest.kt` | 6 | RBM carousel/FT-HTTP/HTML offline parsers, OEM projection fallback recovery for Burger King MMS, same-second MMS coexistence, footer reveal & CTA feedback |
| `RcsRbmAndMmsVisibilityRobolectricTest.kt` | 8 | MMS `m_type`/`msg_box`/timestamp fallbacks, 6-tier MMS sender resolution, out-of-order incremental sync healing, subject-only/image-only/FT-HTTP extraction, carousel UX |
| `ScreenshotSupportRobolectricTest.kt` | 8 | `FLAG_SECURE` unconditionally cleared across windows/routes/dialogs/sheets, zero `blockScreenshots` toggle, legacy setting migration, AppLock/backup/clipboard/delete non-regression |
| `ShowUnreadToggleComprehensiveRobolectricTest.kt` | 6 | Repeated tap/swipe without double-toggle, zero read leakage across outgoing/archived/reactions/mark-read/sync guard, `sumOf` footer, all 8 category tabs + cold reload, `360dp`/`840dp` themes |
| `SmsNotificationActionsRobolectricTest.kt` | 7 | Non-OTP/App-Locked 3 standard actions vs unlocked OTP `RemoteViews` 4 actions, sensitive clipboard `Copy OTP`, Archive, Delete, and AppLock-gated Assign Category |
| `SmsTextAppearanceRobolectricTest.kt` | 4 | `SmsFontSize` (`DEFAULT`/`LARGE`/`LARGER`), Bold switch, `TextLayoutResult` live preview, Tink reload persistence, bubble/snippet scaling |
| `ThreadDetailMessageActionsRobolectricTest.kt` | 3 | Bubble long-press strictly Copy & Forward, forwarding into `ComposeSmsScreen`, OTP chip vs long-press distinction |
| `TraiSimulationAndFullFeaturesRobolectricTest.kt` | 5 | Multi-provider 5-scenario e2e: TRAI/RCS/MMS categorization, inbox UI/search/archive/move, forwarding special chars & blank MMS, multi-scope deletion, encrypted `.trai` round-trip |
| `TraiSuffixSimulationAndFlowsRobolectricTest.kt` | 6 | `TraiMessageSimulator` flows, underscore search, `ALWAYS` vs `MANUAL_MOVE` reply rules, silent reaction cleanup, external last-message auto-back, WAP Push download + `.trai` |
| `UiGlitchesAndUnreadPolishRobolectricTest.kt` | 9 | Viewport bounds (`360dp`/`411dp`/`840dp`) at `LARGER` bold, tablet `NavigationRail` vs phone `BottomNavigationBar`, Show-Unread + Mark-All-Read + horizontal thumb swipe, defensive UI filtering |

#### Python Specification & SQLite Contract Suites (`12` files under `app/src/test/test_*.py`, `92` test methods)

| Spec File | Tests | Verified Ground-Truth Contracts |
| :--- | :---: | :--- |
| `test_android_tools_bug_hunt_spec.py` | 8 | ProGuard R8 keep rules, `@Serializable` annotations, monochrome `ic_stat_traisms` icon, XML/manifest/lint integrity, reaction folding, SAF `wt` fallback, MIME/UTF-16 split, AppLock nav deferral |
| `test_apk_upgrade_compatibility_spec.py` | 6 | Externalized v1/v2/v3 release signing, `.github/workflows/release-apk.yml` secret enforcement & cert SHA-256 pinning, git keystore exclusion, `gh` secret check, `apksigner`/`aapt2` verification on built release APK |
| `test_comprehensive_bug_hunt_spec.py` | 12 | Real `sqlite3` v2 execution of `SmsDao` SQL, `MmsPduCodec` uintvar/RFC2047/SMIL, `BackupCryptoEngine` key zeroing, normalizer/OTP/RCS edge cases, FileProvider sanitization, concurrency & security |
| `test_gsma_rbm_carousel_and_sender_spec.py` | 3 | `formatDisplaySender`/`isRbmAgentAddress`, GSMA UP 2.0 carousel parser, `SmsDao` space-normalized search (preserving 10 `ESCAPE '\'` clauses), CTA scheme safety, offline/screenshot invariants |
| `test_inbox_ui_refinements_spec.py` | 5 | Settings-only OTP/Promo auto-delete, icon-only light-blue Compose FAB, shortened category labels, bold `TRAISms (<version>)` header without region badge, SQL/security preservation |
| `test_mms_rcs_default_sms_spec.py` | 9 | OMA MMS uintvar/`M-Send.req` math, zero-hidden-API codecs, receiver/FileProvider contracts, Google Messages tapback interop, Room `MIGRATION_1_2` SQLite run, Default SMS chooser/AppLock contracts |
| `test_rbm_mms_sync_spec.py` | 4 | RBM normalizer/ML priors, `@Serializable` RBM models, sync & incomplete-MMS healing contracts, `ContentObserver`, simulator RBM parity, offline invariants |
| `test_rcs_rbm_mms_visibility_spec.py` | 5 | MMS `content://mms` fallback projections, 6-tier sender resolution SQLite queries, incremental healing, offline FT-HTTP/subject-only parsing, simulator & zero-network checks |
| `test_screenshot_and_security_spec.py` | 19 | Screenshots allowed on every route/dialog/sheet (`clearFlags(FLAG_SECURE)`), zero network permissions/cloud backup, SQLCipher/Tink/PBKDF2+GCM, Biometric AppLock, notification redaction, OTP masking, export/SQL escaping |
| `test_show_unread_toggle_fix_spec.py` | 5 | `rememberUpdatedState` switch handler, horizontal drag, `category_unread_state_badge`, defensive `activeThreads`/`displayedThreads`, `SharingStarted.Eagerly`, post-initial delta sync guard, `SmsDao` unread SQL |
| `test_trai_simulator_and_features_spec.py` | 6 | Subprocess invocation of `tools/trai_message_simulator.py` (`--self-test`, `--list-scenarios`, `--encode-pdu`), zero network imports, pipeline/OTP contracts, literal `_` SQL & delete cleanup |
| `test_ui_polish_and_unread_spec.py` | 10 | SQLite execution of unread incoming + outgoing reply, reaction exclusion, MMS Mark-All-Read, 7-category isolation, multi-screen layout polish & security invariants |

#### Instrumented Test (`app/src/androidTest/`)
- `ExampleInstrumentedTest.kt` (`1` `@Test`): verifies target app context package name equals `com.traisms.app`.

### CI/CD Pipeline & Agent Automation
- **`.github/workflows/release-apk.yml`**: Triggers on `push` (`main`, `master`, tags `'v*'`) and `workflow_dispatch`. Uses JDK 21, Android SDK, Gradle `9.3.1`, persistent keystores decoded from GitHub secrets, runs `gradle :app:testDebugUnitTest`, builds `:app:assembleRelease :app:assembleDebug`, enforces `versionCode >= 11`, package `com.traisms.app`, zero `INTERNET`/`ACCESS_NETWORK_STATE`, v2/v3 signatures matching pinned SHA-256 `d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`, uploads `TRAISms-v<VERSION_NAME>-APKs`, and creates/updates the GitHub Release (`TRAISms-v<VERSION_NAME>-release.apk`, `TRAISms-v<VERSION_NAME>-debug.apk`, `SHA256SUMS.txt`) on tags or `workflow_dispatch`.
- **Workspace `.agents/` Automation**: `AGENTS.md` + `.agents/skills/traisms-auto-release/SKILL.md` govern local version bumping, APK + test verification (`Python`, `simulator`, `Robolectric`), secret-safe staging, tagging, and CI release monitoring; `.agents/mcp_config.json` mounts `maestro` MCP.

---

## 13. Known Constraints, Quirk Behaviors & Technical Debt

### Platform & Protocol Constraints Verified in Code
1. **Android 15/16 Sideloaded `ROLE_SMS` Restriction (`SystemSmsHelper.isSmsRoleRestricted`, `OnboardingScreen.RestrictedSettingsGuidanceCard`)**: Android API 35+ Enhanced Confirmation Mode blocks sideloaded APKs (`getInstallSourceInfo`) from acquiring `RoleManager.ROLE_SMS` until the user manually taps **App info -> overflow -> Allow restricted settings**.
2. **Offline Mode & OS-Locked Carrier RCS (`MmsWapPushReceiver`, `ThreadDetailScreen`)**: Because `INTERNET` and `ACCESS_NETWORK_STATE` are stripped and Google Jibe/carrier `BIND_IMS_SERVICE` APIs are system/Play-restricted, remote MMS retrieval PDUs remain `"PENDING_DOWNLOAD"` unless OS carrier services deliver/fetch the underlying `content://mms` data, and one-way alphanumeric/RBM threads disable the reply composer (`rcs_business_readonly_footer`).
3. **Absent `.tflite` Neural Model File**: `app/src/main/assets/models/vocab.txt` (`105` tokens) is bundled, whereas `models/universal_en_sms_int8.tflite` is not present; `OfflineSmsMlClassifier` intentionally executes cleanly via `EmbeddedKotlinSmsModel` (`EMBEDDED_ML+<REGION>`).
4. **In-App `TraiMessageSimulator` vs CLI Scenario Count Discrepancy**: `TraiMessageSimulator.kt` defines **26** scenarios (it includes `mms_notification_pending`, `SimulatedTransport.MMS_WAP_PUSH`), whereas `tools/trai_message_simulator.py` defines **25** scenarios (`10` of which mark `adb_pdu_supported = False` because >11-char alphanumeric `TP-OA` headers, mixed-separator lengths, RCS URIs, and MMS PDUs cannot be sent via `adb emu sms pdu`).
5. **App-Lock Lifecycle Retention (`MainActivity`)**: `isSessionUnlocked` uses `rememberSaveable`, so unlocking once keeps the vault open across app backgrounding (`ON_STOP`) until process termination rather than re-prompting on every background return.
6. **Region Detection Scope (`RegionProfileDetector`)**: Uses `TelephonyManager.networkCountryIso`, `simCountryIso`, and `Locale.getDefault().country` ISO codes; does not inspect numeric MCC codes directly.
7. **Unused / Legacy Code & Asymmetries Observed in Source**:
   - `MainActivity.kt` contains unused starter template composable `Greeting(name, modifier)`.
   - `Theme.kt` retains unused starter wrapper `MyApplicationTheme` (also referenced cleanly by dark-theme test assertions alongside `TraiSmsTheme`).
   - `MessagesScreen.kt` retains `@Suppress("UNUSED_PARAMETER")` defaults (`activeRegionBadge`, `promoAutoDeleteDays`, `otpAutoDeleteDays`, `onUpdatePromoAutoDelete`, `onUpdateOtpAutoDelete`) and `SettingsScreen.kt` retains unused `onToggleBlockScreenshots` for backward call-site compatibility across Robolectric tests.
   - `ThreadRowItem.kt` retains unused fallback parameter `onSwipeRightAssignCategory`.
   - `SystemSmsHelper.buildFileProviderUriIfCacheable(file)` returns `Uri.fromFile(file)` rather than `FileProvider.getUriForFile(...)`, and `downloadMultimediaMessage` omits an explicit `hasSendSmsPermission()` pre-check.
   - `MmsPduCodec.encodeNotifyRespInd` and `encodeAcknowledgeInd` are implemented codecs with no callers in `SmsRepository`; `OfflineSmsMlClassifier` exposes no `close()` method for its cached `Interpreter`.
   - `ExampleUnitTest`, `ExampleRobolectricTest` (baseline tests), and `ExampleInstrumentedTest` remain in the test source sets alongside feature/regression suites.
   - `.github/workflows/release-apk.yml` triggers `:app:testDebugUnitTest` cleanly in CI, while `python3 -m unittest` specs and `tools/trai_message_simulator.py --self-test` run locally via [SKILL.md](.agents/skills/traisms-auto-release/SKILL.md) rather than as CI steps.
   - Pushing directly to `main` (without a `v*` tag or `[skip ci]`) triggers `.github/workflows/release-apk.yml` (skipping the GitHub Release upload step unless `refs/tags/v*` or `workflow_dispatch`).

### Active In-Code `TODO` / `FIXME` / `HACK` / `XXX` Markers
- **None observed in source tree**: Scanning all 129 tracked files via `git ls-files | xargs rg -n "\b(TODO|FIXME|HACK|XXX)\b"` returned `0` matches.

# MyPhone (`com.traisms.app`)

**Production-grade, security-hardened, 100% offline Android SMS organizer** *(formerly TRAISms — same internal package ID `com.traisms.app` and permanent signing key for seamless in-place upgrades)* built with Kotlin, Jetpack Compose, Material Design 3, SQLCipher, Google Tink, Jetpack DataStore, LiteRT, and WorkManager.

> **Latest Release & APK Download (`v1.0.61`):** Visit the [**MyPhone Latest Release Page**](https://ddastoor.github.io/TRAISms/) (GitHub Pages) or [**GitHub Releases**](https://github.com/ddastoor/TRAISms/releases/latest) to download `MyPhone-v1.0.61-release.apk` (pattern: `MyPhone-v<version>-release.apk`) and `SHA256SUMS.txt`.
>
> **Permanent Release Signing Certificate SHA-256:**
> - Hex: `d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`
> - Colon-formatted: `D2:8E:00:87:A0:A1:B0:8F:1E:5E:4C:E9:EB:39:F6:B8:89:44:68:C5:BA:21:CB:8B:DA:DC:1A:A0:2B:64:84:E6`
>
> **One-Time Migration from `<= v1.0.10` (Fixing `"App not installed"` / `"Something went wrong"`):** Earlier CI builds (`<= v1.0.10`) lacked persistent repository signing secrets and generated an ephemeral release certificate per run (`v1.0.9`: `a3ddbe39...`, `v1.0.10`: `e8bf038b...`), causing Android to reject in-place upgrades (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`). Note also that `-debug.apk` and `-release.apk` use separate signing certificates and cannot upgrade over one another. If you are currently on an older ephemeral-signed build (`<= v1.0.10`):
> 1. Open MyPhone (or TRAISms) → **Backup & Restore** and export an encrypted `.trai` backup (remember your passphrase).
> 2. Uninstall the old `<= v1.0.10` APK once.
> 3. Install the permanent-signed `MyPhone-v<version>-release.apk` (and optionally verify its cert SHA-256 above).
> 4. Set MyPhone as Default SMS App (following the Android 15/16 Restricted Settings steps below if prompted) and import your `.trai` backup in **Backup & Restore**.
> All `MyPhone-v*-release.apk` (and prior `TRAISms-v*-release.apk` `>= v1.0.11`) releases share this permanent certificate and upgrade directly in-place without uninstalling or data loss.
>
> **Android 15+ / Pixel Sideloading Note:** Android 15/16's *Enhanced Confirmation Mode* blocks sideloaded APKs from becoming the Default SMS App until you allow restricted settings. If Android denies the request:
> 1. Tap **Open App Info** in MyPhone (or open **Settings → Apps → MyPhone**).
> 2. Tap the **⋮** menu (top-right) → **Allow restricted settings** and verify with your PIN or fingerprint *(note: on Android 13–16, the **⋮** menu often appears only after tapping **Set MyPhone as Default SMS App** once and seeing Android's blocked dialog)*.
> 3. Return to **MyPhone** and tap **Set MyPhone as Default SMS App** again (or select MyPhone under **Settings → Apps → Default apps → SMS app**).

---

## Core Architecture & Security Guarantees

| Pillar | Implementation |
| :--- | :--- |
| **100% Offline Execution** | `INTERNET` and `ACCESS_NETWORK_STATE` explicitly stripped via `tools:node="remove"` in `AndroidManifest.xml` |
| **Database Encryption** | Full Room SQLite encryption via **SQLCipher 4.6** (`SupportOpenHelperFactory`) + 32-byte key wrapped in Android Keystore via **Google Tink** |
| **Settings Encryption** | Jetpack DataStore encrypted with Google Tink `Aead` (`AES256_GCM`) — zero `EncryptedSharedPreferences` |
| **Google Drive Backup** | Zero-permission Android Storage Access Framework (`SAF`) + `GZIP` + `AES-256-GCM` (`PBKDF2WithHmacSHA256`, 600,000 iterations) |
| **Biometric App Lock** | Optional `BiometricPrompt` / Device PIN App Lock (`AppLockGateScreen`) with full screenshot support across all screens |
| **UI Aesthetic** | Ultra-clean, high-contrast Material 3 **Light, Dark, System-Adaptive & True OLED Black (#000000)** with `Plus Jakarta Sans` & `JetBrains Mono` |

---

## 8-Tab Exhaustive SMS Categorization

Each tab includes a dedicated horizontal **Show unread** toggle strip (enabled by default and persisted per category in Tink-encrypted DataStore), a per-category **Mark all as read in [Category]** action exclusively in the top-right **⋮** overflow menu (automatically disabled when a tab has zero unread messages, and strictly scoped to active messages in that tab without touching other categories or Archive), and **independently configurable Left & Right swipe gestures** (`Archive`, `Delete`, or `Assign Category`, persisted in Tink-encrypted DataStore across both **Inbox** and **Archive**) so your inbox stays focused on unread messages while keeping full read history and rapid triage one tap or swipe away:

1. **Personal** — Saved device contacts & user-assigned personal senders
2. **Transactional** — Banking, UPI, cards, invoices & TRAI `-T` headers
3. **Service** — Telecom, deliveries, travel/IRCTC, `127xxx` consent & TRAI `-S` headers
4. **OTP** — Priority-extracted 4–8 char 2FA/verification codes with one-tap **Copy OTP** chips (with optional 1–90 day auto-cleanup, Off by default)
5. **Promotional** — Offers, marketing & TRAI `-P` headers (automatically marked as read on arrival, with optional 1–90 day auto-cleanup, Off by default)
6. **Government** — Civic advisories, emergency alerts, NHS/GOVUK/IRS/CRA/NDMA & TRAI `-G` headers
7. **Unknown** — Unsaved raw 7–15 digit phone numbers without alphanumeric headers
8. **Other** — Safe catch-all for messages below the `0.60` local ML confidence threshold

---

## Package Structure

```text
app/src/main/java/com/example/
├── data/
│   ├── crypto/       # TinkKeyManager, EncryptedSettingsStore, BackupCryptoEngine
│   ├── db/           # SQLCipher TraiSmsDatabase, SmsDao, SenderRuleDao, Entities
│   └── sms/          # SmsRepository, SmsDeliverReceiver, SmsNotificationHelper, SmsNotificationActionReceiver, MmsWapPushReceiver, HeadlessSmsSendService
├── domain/
│   └── classifier/   # SmsCategorizationPipeline, OtpDetector, OfflineSmsMlClassifier, RegionProfileDetector
├── worker/           # PromotionalCleanupWorker (12h), OtpCleanupWorker (12h), ScheduledBackupWorker, WorkScheduler
└── ui/
    ├── messages/     # 8-tab Inbox, per-tab unread filter & mark-all-read, search, configurable L/R swipe gestures, per-tab & global delete
    ├── thread/       # ThreadDetailScreen & ComposeSmsScreen
    ├── archive/      # Dedicated Archive screen with multi-select & configurable L/R swipe actions
    ├── backup/       # SAF Google Drive encrypted .trai Backup & Restore Center
    ├── settings/     # Grouped Material 3 Settings, independent L/R Swipe Gesture controls & Security Hardening
    └── onboarding/   # Default SMS RoleManager onboarding & emulator demo seeder
```

---

## Versioning & Automated GitHub Release Workflow

App versioning is defined in a single source of truth at [`version.properties`](version.properties) (`VERSION_NAME` and `VERSION_CODE`), which drives both Gradle (`BuildConfig.VERSION_NAME`, `BuildConfig.VERSION_CODE`, and the APK manifest) and GitHub Releases.

This repository includes [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml), which automatically:
1. Reads `VERSION_NAME` and `VERSION_CODE` from `version.properties` (or a pushed `v*` tag / manual override).
2. Runs unit and Robolectric verification tests (`:app:testDebugUnitTest`).
3. Builds signed release and debug APKs (`TRAISms-v<version>-release.apk` and `TRAISms-v<version>-debug.apk`).
4. Verifies via `aapt2` that the release APK embeds the exact matching `versionName`/`versionCode` and contains zero network permissions.
5. Generates `SHA256SUMS.txt` and uploads the versioned APKs + checksums (`TRAISms-v<version>-APKs`) as a workflow artifact on pushes to `main`/`master` (after `:app:testDebugUnitTest` and `aapt2` zero-network-permission verification), while publishing the formatted release page from [`RELEASE_NOTES.md`](RELEASE_NOTES.md) directly to [**GitHub Releases**](https://github.com/ddastoor/TRAISms/releases) when tagged `v*` (e.g. `v1.0.4`) or triggered manually via `workflow_dispatch` from the **Actions** tab.

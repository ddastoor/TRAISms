# MySms v1.0.77 — Real Bold Typography, Repeating Scheduled Messages & Safer SMS Delivery (Zero Internet Permission)

**Package ID:** `com.traisms.app`  
**Minimum Android Version:** Android 7.0 (API 24) • **Target SDK:** Android 16 (API 36)  
**Network Permissions:** **0 (`INTERNET` & `ACCESS_NETWORK_STATE` stripped at Manifest merge)**

---

## Download & Install

Download **`MySms-v1.0.77-release.apk`** from the [**MySms Latest Release Page**](https://ddastoor.github.io/TRAISms/) or the **Assets** section below:

1. Verify the file's SHA-256 checksum against `SHA256SUMS.txt`:
   ```bash
   sha256sum -c SHA256SUMS.txt
   ```
2. Transfer `MySms-v1.0.77-release.apk` to your Android phone and open it to install.
3. Launch **MySms** and tap **Set MySms as Default SMS App** to import and encrypt your existing SMS/MMS inbox on-device *(existing TRAISms `v1.0.11+` installs upgrade smoothly in-place with zero data loss)*.

### Release Signing Certificate & Upgrading from `<= v1.0.10`

- **Permanent Release Signing Certificate SHA-256:**
  - `d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`
  - `D2:8E:00:87:A0:A1:B0:8F:1E:5E:4C:E9:EB:39:F6:B8:89:44:68:C5:BA:21:CB:8B:DA:DC:1A:A0:2B:64:84:E6`
- **Why earlier builds (`<= v1.0.10`) showed `"App not installed"` / `"Something went wrong"`:** Earlier CI runs lacked persistent signing secrets and generated an ephemeral signing certificate on every build (`v1.0.9`: `a3ddbe39...`, `v1.0.10`: `e8bf038b...`), triggering Android `INSTALL_FAILED_UPDATE_INCOMPATIBLE` rejections on update. Separately, `-debug.apk` and `-release.apk` use different signing certificates and cannot be installed over one another.
- **One-Time Migration (only if upgrading off an older `<= v1.0.10` build):**
  1. Open MySms (or TRAISms) → **Backup & Restore** and export an encrypted `.trai` backup (remembering your passphrase).
  2. Uninstall the old ephemeral-signed `<= v1.0.10` build once.
  3. Install the permanent-signed `MySms-v<version>-release.apk` (verify the cert SHA-256 above if desired).
  4. Set MySms as Default SMS App (following Android 15/16 Restricted Settings instructions below if prompted) and import your `.trai` backup under **Backup & Restore**.
  5. All `MySms-v*-release.apk` (and prior `TRAISms-v*-release.apk` `>= v1.0.11`) releases share the permanent signing certificate and internal package ID (`com.traisms.app`) and upgrade directly in-place without uninstalling or losing data.

### Installing on Android 15 / 16 (Google Pixel & Sideloaded APKs)

On Android 15 and 16 (including Google Pixel devices), Android's **Enhanced Confirmation Mode** restricts APKs sideloaded outside the Play Store from becoming the Default SMS App, displaying *"App was denied access to be default SMS app ... restricted permissions"*. This is an OS sideloading safeguard — MySms meets all Android 14–16 `ROLE_SMS` requirements while maintaining zero network permissions.

**If installing shows _"Google Play Protect — App blocked to protect your device"_ (Enhanced Fraud Protection, e.g. on Pixels in India):** Play Protect blocks *every* sideloaded app that requests SMS permissions when it is installed from a browser, chat app or file manager, and the dialog has no install option. Either:

- **Pause Play Protect scanning just for the install:** Play Store → profile icon → **Play Protect** → ⚙️ → turn off **Scan apps with Play Protect**, install the APK, then turn scanning back on; or
- **Install from a computer over USB:** `adb install MySms-v<version>-release.apk` (ADB installs are not blocked).

To unlock Default SMS access in 3 steps:

1. **Open MySms App info** — Tap **Open App Info** inside MySms (or go to **Settings → Apps → MySms**).
2. **Allow restricted settings** — Tap the **⋮** (top-right) menu → **Allow restricted settings**, then verify with your PIN, pattern, or fingerprint.
3. **Set MySms as Default SMS App** — Return to **MySms** and tap **Set MySms as Default SMS App** (or choose **MySms** under **Settings → Apps → Default apps → SMS app**).

> **Tip:** On Android 13–16, the **⋮ → Allow restricted settings** menu item in App info often appears **only after** you first tap **Set MySms as Default SMS App** once and dismiss Android's blocked dialog.

---

## What's New in v1.0.77 (versionCode 78)

Typography, repeating scheduled messages and a sturdier incoming-SMS path. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Real bold text everywhere:** earlier versions shipped one Regular font file for every weight, so every heading, sender name, unread conversation, button and OTP code that was meant to be bold actually rendered at regular weight. MySms now bundles the real Medium, SemiBold and Bold weights of Plus Jakarta Sans and JetBrains Mono, so titles and names stand out properly.
- **Cleaner labels and numbers:**
  - Timestamps, sender IDs, counts and badges now use the app's own typeface instead of monospace, at a slightly larger 11–12sp. Codes such as OTPs and reference numbers stay monospace.
  - Amounts, times and counts use fixed-width digits so they line up in lists.
  - The ₹ sign and the time picker's clock digits now come from the app font.
  - In a squeezed conversation header (large font on a small phone), the category tag drops its icon instead of cutting off its name.
- **Repeating scheduled messages:** in **Schedule**, choose **Repeat → Weekly** or **Monthly**, for example a rent reminder to your landlord. A new **Pick date & time** option sets the exact day.
  - A monthly message set for the 31st goes out on the last day of shorter months, then returns to the 31st.
  - If the phone was off when a repeat was due, it is skipped rather than sent late in a burst.
  - Cancel the upcoming message to stop the series. Backups keep repeating schedules.
- **Incoming SMS can't be lost on slow phones:** MySms now writes each new SMS to Android's SMS store before decrypting settings, looking up contacts or sorting it. On a cold start of a budget phone that work could take longer than Android allows a message receiver, and the SMS was lost.
- **Fixes:** the Blocked & Spam header said "72-Hour" although TRAI's 1909 window is now 7 days.
- Font licences (SIL Open Font License 1.1) now ship inside the app.

---

## What's New in v1.0.76 (versionCode 77)

A bug-fix and polish release from a full-app review, plus two small additions to existing features. Still **zero `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.

- **Small additions to existing features:**
  - **App Lock grace period** (Settings → App Lock): stay unlocked for 1 or 5 minutes after leaving MySms, or keep the default of locking immediately.
  - **"Reported to 1909 ✓"**: messages you have reported to TRAI 1909 are marked, so you don't report the same spam twice.
  - The 1909 report window now follows TRAI's current **7-day** limit (it was 3 days).
  - Wrong Conversation Lock PINs: after 5 tries, MySms makes you wait before trying again, starting at 30 seconds and doubling with each further miss.

- **Messages are no longer lost or resurrected:**
  - Incoming SMS are written to Android's SMS store before any slow work, so an SMS arriving during a backup restore or large sync can't be dropped.
  - Messages deleted while MySms is not the default SMS app no longer reappear (unread) on the next sync.
  - Background re-classification and contact refresh no longer undo your read / archive / trash changes or a message's sent status.
  - Unsent drafts from a previous SMS app are no longer imported as sent; its failed messages import as Failed so you can retry them.
  - Multi-part SMS with a failed part now show Failed instead of Sent; retrying an older failed message no longer flips straight back to Failed.
  - Scheduled SMS can't be sent twice, and one bad scheduled message no longer blocks the rest.
- **Correct OTP, money and date detection:**
  - Bank alerts with a "Never share OTP" footer or a toll-free number are no longer mistaken for OTPs (and auto-deleted by OTP cleanup); explicit codes such as "OTP is 2045" are detected.
  - "OTP for purchase" messages no longer count as spending, and biller receipts ("we have received your payment") no longer count as income.
  - "15 Dec, 10:30 AM" no longer becomes the year 2010; year-less due dates roll into next year; "6.30 PM" / "7 PM" times are recognised; delivery ranges like "3-5 days" are no longer dates.
  - Brand threads such as Flipkart / Blue Dart now merge correctly; 1909 spam descriptions use whole words.
- **Privacy & security hardening:**
  - Setting the first Conversation Lock PIN and re-enabling the biometric shortcut now require proving it's you; lock PINs work on Android 7.0–7.1.
  - App Lock re-locks if you leave the app while the default-SMS / permission dialog is open.
  - OTPs copied from the thread, Big Screen, OTP tab or parcels are hidden from clipboard previews (Android 13+), and auto-clear also clears a second OTP.
  - The Copy OTP quick-settings tile never shows a previous OTP on the lock screen.
  - The share target refuses files from MySms' own private storage, and the encrypted database refuses to fall back to plaintext.
  - A screenshot can't be marked "redacted" without blacking anything out.
- **Fixes across the app:** opening another conversation keeps your unsent draft and attachments (also across rotation); no crash on "Set default SMS" on devices without the SMS role; correct SMS part counter in New Message; scheduling no longer silently drops attachments; the Money account filter can always be cleared; Daily Digest timing stays correct and tells you when notifications are off; correct MMS delivery-report statuses; audio clips resume after pause; vCard phone numbers after a photo are kept; and smaller fixes to reminders, trash, parcels and inbox selection.
- **MMS fixes:** picture messages land in the right Android conversation, failed or duplicate MMS downloads no longer create empty or doubled messages, more character sets decode correctly (no more garbled non-English text), group MMS keep every participant, and MMS you have trashed no longer notify.
- **More fixes:**
  - Read Aloud finds your text-to-speech engine on Android 11+.
  - Sent SMS now appear in Android's SMS store as Outbox → Sent / Failed, so other apps and backups see the right state.
  - Incoming SMS show the time your phone received them (not the network's clock).
  - Sharing large files to MySms no longer freezes the screen.
  - Restoring a backup no longer overwrites newer reminders, bills, parcels or sender rules on the phone.
  - With App Lock on, tapping Archive or Delete on a notification no longer makes the notification vanish without doing anything.
  - Brand conversation locks set before this version keep working after the brand-merge fix.
  - Copying a very large Money ledger to the clipboard now tells you to export to a file instead.
- **UI polish:** cleaner message timestamps (internal classification codes removed), tighter chips, consistent dialog titles, one-line screen subtitles, tabs that blend with the background, and better TalkBack labels on switches and icons.
- **Installing on non-Pixel phones:** on Xiaomi / Redmi / POCO, Oppo, Vivo, Realme and OnePlus, allow **Autostart** (or "Allow background activity") for MySms and set battery use to **No restrictions**, so scheduled messages, reminders and the Daily Digest fire on time.

---

## What's New in v1.0.75 (versionCode 76)

- **Bundled 28 KB On-Device LiteRT Semantic Intent Classifier (`sms_intent_classifier.tflite`):**
  - Trained and bundled a real 2-layer TFLite v3 (`TFL3`) neural intent model executing natively inside Android's `com.google.ai.edge.litert` (`org.tensorflow.lite.Interpreter`) in sub-millisecond time, 100% offline with zero network permissions and negligible APK overhead (~28 KB).
  - Classifies incoming SMS across 6 semantic intents (`BANK_TRANSACTION_ALERT`, `FUTURE_PRE_DEBIT_NOTICE`, `APPOINTMENT_BOOKING`, `TRAVEL_OR_STAY_BOOKING`, `EVENT_OR_MOVIE_TICKET`, `GENERAL_OR_OTHER`) and reinforces both **Smart Action / Calendar extraction** (`SmartEntityExtractor`) and **Money & Bills future pre-debit detection** (`MoneyAndBillAnalyticsEngine`).
- **Fixed False "Add Appointment to Calendar" on Bank Debit Alerts (`ACH-DR-TP`, `UPI/DR`, Hospital/Salon/Hotel Spend Receipts):**
  - Removed bare case-insensitive `\bdr\.?\b` matching (which misread Indian banking `ACH-DR-TP` / `UPI/DR` debit codes as *"Dr."*) and hardened doctor-name + bank-receipt guards backed by the LiteRT intent veto so completed bank debits never trigger false appointment or hotel booking chips.
- **Fixed Same-Day Past Events Showing as "Upcoming" in Trips & Tickets:**
  - Updated `TripsAndParcelsEngine` to compare events with explicit clock times (e.g., `10-12-26 07:14:58`) against exact current time (`eventStart >= nowMillis`) instead of midnight (`startOfToday`), so earlier-today events accurately move to Past once their time passes while date-only events remain upcoming through the day.

---

## What's New in v1.0.74 (versionCode 75)

- **Fixed Feedback & GitHub Dialog Vertical Cut-Off on Edge-to-Edge & Large-Font Screens:**
  - Replaced the unbounded Material 3 `AlertDialog` with an edge-to-edge-safe `Dialog` (`statusBarsPadding()`, `navigationBarsPadding()`, `imePadding()`) featuring a **pinned compact header**, an **independently scrollable middle body** (`weight(1f, fill = false)`), and a **pinned bottom action bar** (`Close` + `GitHub Issue`) so top category chips (`Bug` / `Idea` / `Other`) and bottom actions are never clipped on Android 15–17 phones, compact `360×640dp` displays, high font scales (`1.3x`–`1.5x`), or when the keyboard is open.
  - Polished button and header labels across **Feedback & GitHub** and **Redact Screenshot** after real-pixel visual stress testing at `1.3x`, `1.35x`, and `1.5x` Android font scales so zero buttons or subtitles truncate with ellipses.
  - Added 7 native Skia Roborazzi visual stress-test goldens (`FeedbackAndRedactorVisualStressTest`) protecting Light/Dark, standard `411×914dp`, Pixel large-font `384×854dp` (`1.35x`), compact `360×640dp` (`1.3x` & `1.5x`), attached screenshot, Screenshot Redactor, and Settings → About MySms layouts.

---

## What's New in v1.0.73 (versionCode 74)

- **100% Offline Feedback, Suggestions & GitHub Repository Integration:**
  - Added **Send Feedback / Suggestions** and **View GitHub Repository (`ddastoor/TRAISms`)** directly in **Settings → About MySms** and a quick **Send Feedback & GitHub** shortcut in the **Inbox ⋮ overflow menu** — preserving **0 `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.
  - Interactive offline Feedback composer supports **Bug**, **Idea**, and **Feedback** with live safe-diagnostics preview (app version, Android API level, device model, Default SMS status — strictly zero SMS bodies, contacts, or phone numbers), **Submit on GitHub** (opens a pre-filled, labeled GitHub Issue in your browser or GitHub app with automatic clipboard preservation if the report exceeds URL length limits), **Share** (works with Gmail/WhatsApp/Email for non-GitHub users), and 1-tap **Copy**.
- **Built-In 100% Offline Screenshot Redactor:**
  - Never auto-captures your screen. When you manually attach a screenshot via Android's zero-permission Photo Picker, tap **Redact Sensitive Info** to draw **irreversible solid blackout boxes** over OTPs, phone numbers, account numbers, or private SMS text (with **Undo** and **Clear**).
  - Exports a fresh **EXIF-stripped PNG copy** without modifying the original photo: **Apply** attaches it directly for **Share**, and **Save to Photos** writes a clean copy to `Pictures/MySms` (zero-permission `MediaStore` on Android 10+) so it appears first when tapping **Attach files** in GitHub's issue editor.
  - **Public-Issue Safety Guard:** Prompts to **Redact Screenshot** before opening GitHub if an attached screenshot has not been redacted yet, and automatically saves already-redacted screenshots to `Pictures/MySms` when tapping **Submit on GitHub**.
  - Added structured `.github/ISSUE_TEMPLATE/` forms (`bug_report.yml`, `feature_request.yml`, `config.yml`) and fixed Robolectric Compose dispatcher teardown hygiene so all 415 JVM/Robolectric/Roborazzi tests pass cleanly in CI.

---

## What's New in v1.0.72 (versionCode 73)

- **Built-In 100% Offline Screenshot Redactor for Feedback & GitHub Issues:**
  - When a user manually attaches a screenshot inside **Feedback & GitHub**, MySms now provides a built-in full-screen **Redact Sensitive Info** tool (never auto-captures the screen; zero storage or internet permissions).
  - Drag your finger to draw **irreversible solid blackout boxes** over OTPs, phone numbers, account numbers, or private SMS text, with **Undo** and **Clear** controls.
  - Exporting generates a fresh **EXIF-stripped PNG copy** (never mutating the original screenshot): **Apply** attaches it directly for **Share**, and **Save to Photos** saves a clean copy to `Pictures/MySms` via zero-permission `MediaStore` (Android 10+) so it appears first when tapping **Attach files** inside GitHub's issue editor.
  - **Public-Issue Safety Guard:** If a screenshot is attached without redaction yet, tapping **Submit on GitHub** asks whether to **Redact Screenshot** first or **Continue to GitHub**. If already redacted, tapping **Submit on GitHub** ensures a clean copy is saved to `Pictures/MySms` before opening the pre-filled GitHub Issue.
- **Fixed Feedback Dialog Layout Stability:**
  - Fixed a Material 3 `AlertDialog` width/remeasure loop on standard 411dp+ phone screens by using explicit dialog width constraints (`DialogProperties(usePlatformDefaultWidth = false)`) and a crisp single-row category selector (`Bug` / `Idea` / `Feedback`).

---

## What's New in v1.0.71 (versionCode 72)

- **100% Offline Feedback, Suggestions & GitHub Repository Integration:**
  - Added **Send Feedback / Suggestions** and **View GitHub Repository (`ddastoor/TRAISms`)** directly in **Settings → About MySms** and a quick **Send Feedback & GitHub** shortcut in the **Inbox ⋮ overflow menu** — preserving **0 `INTERNET` / `ACCESS_NETWORK_STATE` permissions**.
  - Interactive offline Feedback composer supports **Bug Report**, **Feature Suggestion**, and **General Feedback** with live safe-diagnostics preview (app version, Android API level, device model, Default SMS status — strictly zero SMS bodies, contacts, or phone numbers), **Submit on GitHub** (opens a pre-filled, labeled GitHub Issue in the user's browser or GitHub app with automatic clipboard preservation if the report exceeds URL length limits), **Share** (works with Gmail/WhatsApp/Email for non-GitHub users), and 1-tap **Copy**.
  - Optional zero-permission **Attach Screenshot** picker (`PickVisualMedia.ImageOnly`) attaches the selected screenshot directly when sharing via other apps and provides a clear privacy blur reminder + 1-line guide to attach screenshots in GitHub's issue editor.
  - Added structured `.github/ISSUE_TEMPLATE/` forms (`bug_report.yml`, `feature_request.yml`, `config.yml`) in the repository.

---

## What's New in v1.0.70 (versionCode 71)

- **Definitive Fix for Biometric Prompt When Exiting Money & Bills (and Locked Vault):**
  - Eliminated the `NavHost` exit-transition race where resetting the unlock flag on `navBackStackEntry` change (combined with cached `NavGraph` destination state) briefly swapped **Money & Bills** back to the biometric lock gate mid-animation and fired a biometric prompt while navigating Back.
  - Switched `MoneyAndBillsRoute` and `LockedVaultRoute` to reactive per-entry lifecycle tracking (`entry.lifecycle.currentStateAsState() == Lifecycle.State.RESUMED`), explicit exit-in-progress state (`isExiting` / `wasUnlockedThisEntry`), once-per-entry auto-prompt keying, and post-exit disposal re-locking (`DisposableEffect` + `navController.getBackStackEntry<Route>()`).
  - Preserves unlock state while diving into a message thread from **Money & Bills** (or **Locked Vault**) and returning, prevents flashing private financial data if backing out of the lock gate after cancelling biometric, and re-locks cleanly once fully popped so the next visit prompts once as expected.
  - Added a real Compose `NavHost` end-to-end Robolectric regression test covering entry prompt, unlock, exit with zero extra prompts, post-exit re-lock, and cancel-then-exit behavior.

---

## What's New in v1.0.69 (versionCode 70)

- **Fixed Biometric Prompt When Exiting Money & Bills (and Locked Vault):**
  - Pressing Back to exit **Money & Bills** (or **Locked Vault**) no longer triggers a biometric prompt mid-transition, while still re-locking cleanly after leaving so the next entry prompts as expected.
- **Smart Deterministic Tense & Semantic Financial SMS Parser:**
  - Distinguishes **completed debits/credits** from **future/scheduled pre-debit alerts** (such as *"SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on 10-12-2026. Pls ensure sufficient fund in Ac X2001."*), future credit notices, and mandate creation alerts.
  - Future pre-debit alerts are **never counted in Spent**; instead they appear under **Bills** (with their parsed due date such as `10-12-2026`, account last-4 like `2001`, Remind, and Add to Calendar actions) and **Subs & AutoPay** (under upcoming SIP/EMI/AutoPay mandates).
- **1-Tap "Exclude from Spend" Override & Restore:**
  - Added a subtle **Exclude from Spend** button (with instant **Undo** snackbar) on every transaction row in **Money & Bills → Overview**, plus an **`Excluded (N)`** chip & restore dialog (persisted in Tink-encrypted settings and `.trai` backups).

---

## Previous: v1.0.68 (versionCode 69)

- **Single-Conversation Lock (Two Per-Conversation Modes):**
  - **Lock in Inbox:** Keep a locked conversation visible in its category tab with a lock indicator and `"Locked conversation"` placeholder (hiding SMS text preview, OTP chips, smart chips, and attachments, and disabling unauthenticated swipes/multi-select). Tapping it prompts Biometric or PIN right away.
  - **Hide in Vault:** Classic hidden **Locked Vault** mode (completely invisible in Inbox, viewable under `⋮ → Locked Vault` or Settings).
  - Lock, switch modes, or **permanently remove a lock** (making a conversation 100% normal again) from the **Inbox long-press menu** (authenticated), inside the unlocked conversation's **`⋮` menu**, or from **Locked Vault** (which now manages both modes cleanly).
- **Optional Custom 4–6 Digit Conversation Lock PIN:**
  - Defaults to Android **Biometric + OS Device PIN/Pattern** with zero setup.
  - Optionally configure a separate **4–6 digit Custom Lock PIN** under **Settings → Security & Privacy → Conversation Lock PIN** (stored as a salted PBKDF2-HMAC-SHA256 hash inside Tink-encrypted DataStore, with an optional Biometric shortcut and offline reset via Android Device Screen Lock).
- **Immediate Per-Conversation Auto-Relock:**
  - Unlocking Conversation A unlocks **only** Conversation A, and it immediately re-locks as soon as you navigate back or background MySms.
- **Unified Brand View (Unclutter Grouping) Lock Isolation & Brand Lock:**
  - **Category-Strict Brand Lock:** Locking a merged brand group (e.g., `HDFCBK` in `Txn`) auto-locks any future carrier sender IDs for that brand in the same category (e.g., `BZ-HDFCBK-T`) without affecting other categories like `OTP`, and keeps members individually locked if grouping is later turned off.
  - **Strict Isolation:** Individually locked sender IDs never merge into an unlocked brand group when Unified Brand View is enabled, and never leak into Inbox search, Home Widgets, Starred Vault, or auto-delete.
  - Both per-thread lock modes and brand lock rules are preserved across encrypted `.trai` backups and restores.

---

## Previous: v1.0.67 (versionCode 68)

- **Data Integrity, Vault Safety & Backup/Restore Fixes:**
  - Protected **Locked Vault** messages from OTP/Promotional auto-delete cleanup so locked conversations are never purged.
  - Prevented `.trai` backup restore from inserting trashed messages into Android's live `Telephony.Sms` inbox, from archiving active threads on duplicate archived message hits, and from clobbering existing local snoozed/pinned/refund/needs-reply maps or importing raw cross-device numeric IDs.
  - Hardened **Delete All Messages** to cancel all active snooze alarms, clear snooze/pin/refund/dismissed state maps, sync scheduled SMS work, and refresh widgets and Quick Settings tiles.
- **Thread Snooze & Unified Brand View Fixes:**
  - Excluded snoozed threads from Inbox category unread badges and bulk "Delete all in category", auto-cancelled snoozes when locking/blocking/archiving/trashing/replying, resynced snooze alarms on app startup and receiver wakeups, and guarded wake-ups against early `AlarmManager` delivery jitter or locked/blocked/archived threads.
  - Resolved merged brand threads (`MERGED_BRAND|...`) across every thread action (Pin, Mute, Vault Lock, Block/Unblock, VIP, Nickname, Assign Category, Star, Attachments, and Reminders) with clean brand titles in the conversation header.
- **Finance, Refund, Parcel, Digest & Automation Accuracy Fixes:**
  - Fixed Pending Refund Tracker false positives (rejecting already-credited SMS, non-numeric order refs, and account-balance amounts; respecting manual "Mark Credited" overrides).
  - Fixed recurring bill grouping across varying bill amounts, refund-credit classification on `"cancelled"` messages, duplicate parcel delivery matching across AWBs, failed/cancelled AutoPay mandates & multi-currency/one-time mandate totals, 1st-of-month Daily Digest spend windows & trip highlights, and balance-alert false triggers in high-value automation rules.
  - Replaced plaintext body storage in the 60-second notification deduper with bounded SHA-256 digests.
- **UI, Biometric Lock & Android Platform Reliability Fixes:**
  - Eliminated PIN-fallback re-lock loops in `BiometricPrompt`, kept Money & Bills unlocked when drilling into a child thread, fixed `focusMessageId` scroll bounce-back and collapsed-duplicate jump targets across all 5 thread navigation paths, fixed Multi-Select "Select All" with collapsed duplicates, moved Compose vCard/Location staging off the main thread, and made the 4-tab Money & Bills header horizontally scrollable on compact/large-font screens.
  - Eliminated Home Widget `PendingIntent` request-code collisions with notification IDs, added `goAsync()` timeout guards, hardened 60s OTP clipboard auto-clear on Android 10–16, fixed offline TTS initialization races, protected Reminder notifications from thread-cancel sweeps, surfaced clear toast feedback when notification Archive/Delete is tapped under App Lock, resolved device country calling codes for WhatsApp links globally, capped `DailyDigestWorker` retries, prevented `ScheduledSmsWorker` from cancelling its own active work, and made the Quiet Hours Quick Settings tile disable both manual and scheduled quiet mode in one tap.

---

## Previous: v1.0.65 (versionCode 66)

- **Pale Blue Category Pills & Bold Black Tab Labels:**
  - Replaced the dark navy/black active category pill background in the Inbox tab bar with a crisp **pale blue** fill (`#C7E2FF` with `#60A5FA` outline border) matching the Compose FAB aesthetic.
  - Updated **every** category pill label (`Personal`, `Txn`, `Svc`, `OTP`, `Promo`, `Govt`, `Unknown`, `Other`) and unread count badge to **pure black (`#000000`) bold** typography with WCAG AAA contrast (`> 15:1`) across both Light and Dark/OLED themes.

---

## Previous: v1.0.64 (versionCode 65)

- **1. Optional Unified Brand View (Category-Strict Sender Merging):**
  - Opt-in toggle (OFF by default) in **Settings → Smart Inbox & Noise Control** groups fragmented bank/brand alphanumeric headers (e.g., `AD-HDFCBK-T`, `VM-HDFCBK`, `JX-HDFCBK`) strictly **within the same category tab** — never crosses categories and never merges numeric phone numbers or saved contacts. Displays subtle raw sender-ID tags on each bubble inside merged views.
- **2. Per-Sender Rapid-Fire Buzz Cooldown (2 min):**
  - ON by default (toggle in Settings): the first incoming SMS from a sender chimes normally while rapid follow-ups within 2 minutes stack silently. **OTP** and **Government** categories are always exempt so follow-up OTPs always chime.
- **3. 1-Tap "Snooze Thread" with Early Unsnooze:**
  - Snooze any conversation via long-press context menu or configurable Left/Right Swipe Action (`Snooze`) with presets (`Later today +3h`, `Tonight 7:00 PM`, `Tomorrow 9:00 AM`, `Next Monday 9:00 AM`, or `Custom date & time`).
  - View and **unsnooze early anytime** from the compact **`Snoozed (N)`** Inbox bar or Inbox `⋮ → Snoozed` menu. Automatically resurfaces as unread at wake-up time (via offline `AlarmManager`) and auto-unsnoozes immediately if a new SMS/MMS arrives in that thread.
- **4. Duplicate SMS Auto-Collapse (60s):**
  - ON by default (toggle in Settings): identical back-to-back SMS from the same sender within 60 seconds suppress duplicate alert buzzes and collapse in the conversation timeline with a clickable **`×N identical`** badge to expand/collapse duplicates.
- **5. Selectable "Copy Partial Text" Sheet:**
  - Long-press any message → **Select partial text** opens a clean `SelectionContainer` dialog so you can highlight and copy just an account number, tracking ID, address, or phone number without copying the entire SMS.
- **6. 1-Tap "Big Screen / Show Mode":**
  - Long-press any message → **Show large (Big Screen)** displays extracted OTPs/codes in giant monospace (`36sp`) plus adjustable large body text (`18–42sp`) for effortless reading at security gates, check-in counters, or delivery handoffs.
- **7. Direct Call & WhatsApp Chat Buttons in Thread Header:**
  - Numeric phone-number conversations (unknown numbers and saved contacts; hidden for alphanumeric bank headers, RBM agents, and groups) show instant **Call** (`ACTION_DIAL`, zero `CALL_PHONE` permission) and **WhatsApp Chat** (`https://wa.me/<digits>`, zero accessibility settings, never auto-calls) buttons in the top bar.
- **8. WhatsApp-Style "Pin Message" Inside Any Conversation:**
  - Long-press any message → **Pin message / Unpin message** pins up to 2 key messages per thread in a slim collapsible top banner (tap to jump straight to the message; persisted in encrypted `.trai` backups).
- **9. Swipe-to-Quote-Reply (Partial/Full Picker) & Double-Tap-to-Star:**
  - Swiping right on a message bubble opens the quote picker with **Partial Quote** and **Full Quote** options (omitting the no-quote option), while keeping the existing reply arrow button untouched with all 3 options. Double-tapping any bubble toggles **Star / Unstar**.
- **10. Pending Refund Tracker Inside Money & Bills:**
  - New 4th **`Refunds`** tab inside **Money & Bills** (plus a clickable summary banner on **Overview**) detects refund-initiated SMS offline, auto-matches subsequent bank/card credits (±1% or ≤ ₹2 within 14 days) as **`Credited ✓`**, flags unmatched refunds older than 7 days as **`Overdue (>7d)`**, and supports 1-tap **Mark Credited**, **Remind** (In-App or Calendar), **Open SMS**, and **Dismiss**.

---

## Previous: v1.0.62 (versionCode 63)

- **Official Rebrand to MySms (Seamless In-Place Upgrade):**
  - Updated all user-facing branding from `MyPhone` / `TRAISms` to **`MySms`** across the Android launcher app name (`MySms`), Inbox top bar, onboarding, Settings, App Lock prompt, notifications, Daily Digest, Home-Screen Widget (`MySms Quick Hub`), Quick Settings tiles, encrypted backup filenames (`MySms_Encrypted_Backup.trai`), and CSV/PDF/HTML/ICS export titles & filenames (`mysms_*`), while keeping India's regulatory telecom labels (`TRAI DLT`, `TRAI 1909 DND`) accurate.
  - Updated APK release filenames (`MySms-v1.0.62-release.apk`, `MySms-v1.0.62-debug.apk`), GitHub Release titles/notes, and the GitHub Pages release site (`ddastoor.github.io/TRAISms/`) to **`MySms`** (keeping the GitHub repository URL unchanged).
  - Preserved the internal package ID (`com.traisms.app`), permanent release signing certificate (`d28e0087...`), and encrypted database/keystore identifiers so existing phones upgrade smoothly in-place without uninstalling or losing data.
- **Arctic Glass Dual Bubbles App Icon Retained:**
  - Keeps the new **Arctic Glass Dual Bubbles** adaptive launcher icon (`#0EA5E9` → `#4338CA` sky-to-indigo gradient, layered frosted & white dual conversation bubbles, cobalt/sky lines, amber accent dot, Material You `evenOdd` monochrome silhouette, and legacy `mipmap-*` rasters).

---

## What's New in v1.0.61 (versionCode 62)

- **Complete Rebrand from TRAISms to MySms (Seamless In-Place Upgrade):**
  - Rebranded the launcher app name (`MySms`), top Inbox bar, onboarding, Settings, App Lock prompt, notifications, Daily Digest, Home-Screen Widget (`MySms Quick Hub`), Quick Settings tiles, encrypted backup filenames (`MySms_Encrypted_Backup.trai`), and CSV/PDF/HTML/ICS export titles & filenames to **MySms** (while keeping India's regulatory telecom labels such as TRAI DLT / TRAI 1909 DND accurate).
  - Rebranded the APK release filenames (`MySms-v1.0.61-release.apk`, `MySms-v1.0.61-debug.apk`), GitHub Release titles/notes, and the GitHub Pages release site (`ddastoor.github.io/TRAISms/`) to **MySms**.
  - Preserved the internal package ID (`com.traisms.app`), permanent release signing certificate (`d28e0087...`), and encrypted database/keystore identifiers so existing TRAISms phones upgrade smoothly in-place without uninstalling or losing data.
- **New App Icon — Arctic Glass Dual Bubbles:**
  - Replaced the adaptive launcher icon (`ic_launcher_background.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`), all 10 legacy `mipmap-*` PNG rasters (`mdpi`–`xxxhdpi`), and the GitHub Pages hero icon (`docs/icon.svg`) with the new **Arctic Glass Dual Bubbles** design (sky-to-indigo gradient `#0EA5E9` → `#4338CA`, layered frosted & crisp white dual conversation bubbles, cobalt/sky lines, amber accent dot, and Material You `evenOdd` monochrome silhouette).
  - Updated `AppLauncherIconRobolectricTest` and `test_app_launcher_icon_spec.py` to verify exact 192×192 rendered Canvas pixels and safe-zone vector geometry.

---

## What's New in v1.0.59 (versionCode 60)

- **Default Calendar App Option Everywhere Reminders Exist (Zero Extra Permissions):**
  - **In-App vs. Default Calendar Mode Selector (`SmsReminderDialog`):** Every interactive reminder flow across TRAISms (**SMS Thread "Remind" pill**, **Money & Bills → Bills**, **Money & Bills → Subscriptions**, **Trips & Parcels**, and **Reminders Center → Edit**) now features a top **"Save reminder in"** switcher (**In-App** vs **Calendar**). Choosing **Calendar** hides the in-app-only Clock alarm switch, switches the primary button to **Add to Calendar** (or **Move to Calendar** when editing an existing in-app reminder), and launches your default Calendar app via zero-permission `Intent.ACTION_INSERT` pre-filled with the title, contextual bill/subscription/trip note, SMS snippet, chosen date/time, 30-minute duration, and alert — without creating a duplicate in-app reminder.
  - **Remembered Destination Preference & Settings Mirror (`ReminderDestination`):** Your last confirmed destination (`In-App Reminder` or `Default Calendar App`) is automatically remembered in Tink-encrypted settings, backed up in `.trai` encrypted backups, and configurable directly under **Settings → Default Reminder Destination**.
  - **One-Tap Move to Calendar in Reminders Center:** Added a direct **Calendar** button on every card in **Reminders Center** (`RemindersScreen`) so existing in-app reminders (including ones created automatically by background Automation Rules) can be handed off to your default Calendar app in one tap — removing the in-app reminder only after Calendar launches successfully (and safely keeping it intact if no calendar app is installed).
- **Verification:** Added `CalendarReminderDestinationRobolectricTest` (8 unit & Compose UI suites), updated `SmsReminderRobolectricTest` & 2 Roborazzi visual goldens (`19_sms_reminder_dialog_light_tall.png`, `20_reminders_screen_dark_compact.png`), and verified Detekt, Android Lint, all 39 Roborazzi goldens, and all 191 Python security/upgrade specs.

---

## What's New in v1.0.58 (versionCode 59)

- **Biometric Protection for Money & Bills (ON by Default):**
  - **Every-Visit Biometric / Device PIN Gate (`MoneyBillsLockGateScreen`):** Opening **Money & Bills** from any entry point (`Txn` tab banner, Inbox overflow `⋮ → Money & Bills`, Automation & Digest shortcut, or the `Money & Bills` launcher shortcut) now immediately prompts fingerprint, face, or device PIN authentication (`BiometricPrompt` on API 29+, `KeyguardManager` device-credential fallback on API 24–28).
  - **Automatic Re-Lock on Exit & Background:** Leaving Money & Bills (back button or navigating to another screen) or backgrounding TRAISms immediately re-locks Money & Bills for the next visit — independently of full-app App Lock.
  - **Masked `Txn` Summary Strip:** While Money & Bills biometric lock is active, the `Txn` tab banner hides monthly spend amounts and debit/bill counts behind a lock badge (**`Money & Bills • Protected`** • **`Tap to unlock with biometrics`**).
  - **Settings Control & Graceful Fallback:** Added **Money & Bills Biometric Lock** under **Settings → Security Hardening** (ON by default, backed up in encrypted `.trai` backups). Turning the lock OFF requires biometric/device PIN verification first, and devices with no system screen lock configured fall back cleanly until a PIN or biometric is set.
- **Verification:** Added `MoneyBillsBiometricLockRobolectricTest` & `MoneyBillsBiometricGateActivityRobolectricTest` (6 unit, Compose UI & full-Activity integration tests) and verified Detekt, Android Lint, Roborazzi visual goldens, and Python security/upgrade specs.

---

## What's New in v1.0.57 (versionCode 58)

- **Send Individual SMS to WhatsApp (Zero Accessibility / Zero Extra Permissions):**
  - Added **WhatsApp** to the **Send to** pill under every individual SMS in conversations (`SendToDestination.WHATSAPP`).
  - **Per-Send Format Choice Prompt:** Every time you tap **WhatsApp**, TRAISms presents two previewed options before launching WhatsApp's native contact & group picker with the message pre-filled:
    1. **Message text only** — clean SMS body with no `"From:"` header.
    2. **Include sender name** — `From: <Sender>\n<Message text>`.
  - **Multi-App Fallback & MMS Media Support:** Targets `com.whatsapp` first, falls back cleanly to **WhatsApp Business** (`com.whatsapp.w4b`) and then the Android share sheet via `ActivityNotFoundException` (keeping `0` `<queries>` and `0` network/accessibility permissions), and automatically attaches local MMS media when present.
- **Tests & Visual Golden:** Added `WhatsAppSendToRobolectricTest` (5 unit & Compose UI end-to-end suites) and refreshed `06_send_to_dialog_light_tall.png`.

---

## What's New in v1.0.56 (versionCode 57)

- **Doze-Proof Exact Scheduled SMS (Send Later) Wake-Up (`ScheduledSmsAlarmScheduler` + `ScheduledSmsAlarmReceiver`):**
  - Added a dedicated non-exported `AlarmManager` wake-up receiver (`setExactAndAllowWhileIdle` with graceful `setAndAllowWhileIdle` fallback) alongside the existing offline WorkManager safety net so Scheduled SMS messages dispatch on the exact minute even while the phone is in deep Doze.
  - Added `dispatchMutex` concurrency serialization in `ScheduledSmsWorker.dispatchDueMessages(...)` to guarantee zero duplicate sends if both the exact alarm and WorkManager fire near the same timestamp.
  - Wired `SmsReminderBootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, `TIME_SET`, `TIMEZONE_CHANGED`, `SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED`) to automatically re-arm pending Scheduled SMS alarms across reboots and app upgrades.
- **Background Reliability & Battery Status Card in Settings (`BatteryOptimizationHelper` + `SettingsScreen`):**
  - Added a live **Background Reliability & Battery** card in **Settings** that checks `PowerManager.isIgnoringBatteryOptimizations` (**zero extra permissions**, no `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), updates automatically on `ON_RESUME`, displays an **Unrestricted** or **Optimized / Restricted** status badge, and provides a 1-tap **Open Battery Settings** button with multi-OEM fallback (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` → `ACTION_APPLICATION_DETAILS_SETTINGS`).
- **Tests:** Added `ScheduledSmsAlarmAndBatteryOptimizationRobolectricTest` (5 suites) and `test_scheduled_sms_alarm_and_battery_spec.py` (3 static/security contracts).

---

## What's New in v1.0.54 (versionCode 55)

- **Biometric App Lock, Locked Vault & Lockscreen Privacy Hardening:**
  - **Session Re-Lock & Zero Cold-Start Flash:** `isSessionUnlocked` now automatically re-locks whenever TRAISms returns from background (no longer persisted in `rememberSaveable`), and cold start renders a neutral background until encrypted settings finish loading so inbox content never flashes when App Lock is enabled. Added Android 7–9 (`API 24–28`) `KeyguardManager.createConfirmDeviceCredentialIntent` fallback instead of fail-open unlock.
  - **Complete Locked Vault & Blocked Sender Isolation:** Hardened `LockedVaultRoute` (`BackHandler` re-lock, route-exit re-lock, and `ThreadDetailRoute` + deep-link vault gate) and closed every leakage vector across **Trash**, **Starred**, **Reminders**, **Archive badge count**, **Category exports**, **Bulk Category actions**, **Automation Rules**, **Home Widget**, **Copy Latest OTP Quick Settings Tile**, and `getLatestActiveOtpMessage()`.
  - **Notification, Tile & Widget Security:** Enforced fail-closed App Lock checks across `SmsNotificationActionReceiver`, `SmsReminderReceiver`, `CopyLatestOtpTileService`, `QuietModeTileService` (`unlockAndRun` when device is locked), and `TraiSmsHomeWidgetProvider` (validating OTPs against Room DB, omitting raw OTP digits from Android 13+ Toasts, and adding `VISIBILITY_PRIVATE` + public redaction to Daily Digest notifications).
- **Database, Sync, Backup & Platform Reliability Fixes:**
  - **Chunked SQLite Bulk Unread Operations:** Chunked `markAllActiveInCategoryAsUnread` and `markMessagesAsUnread` into 500-row batches inside a Room transaction (eliminating `SQLITE_MAX_VARIABLE_NUMBER` crashes on 1,000+ conversations).
  - **API 24–25 Encrypted Backup Compatibility & Full Restore Resync:** Added a pure-Kotlin RFC 2898 `PBKDF2-HMAC-SHA256` fallback for Android 7.0–7.1, remapped `needsReplyDismissedMessageIds` via message fingerprints across restore, fixed `deleteSmsReminderForMessage` accidentally deleting `bill_payment_states`, preserved local metadata/Trash/attachments during MMS sync healing, added bounded `withTimeout(8_500L)` + safe `pendingResult.finish()` across all `BroadcastReceiver`s, and added R8/ProGuard keep rules for `@Serializable` models and WorkManager `ListenableWorker` subclasses.
  - **UPI / GPay Package-Visibility Fix:** Replaced `getLaunchIntentForPackage` in `AppIntegrationHelper.launchBillUpiOrGpay` with package-targeted `Intent(ACTION_VIEW, upi://pay)` + fallback so bill payments work cleanly on Android 11–16 with zero `<queries>`.
- **UI State, StrictMode & Offline Domain Engine Precision:**
  - Moved contact resolution, attachment existence checks, vCard/location staging, and Expense Pack CSV staging off the main thread (`Dispatchers.IO`), fixed `OfflineSmsTtsSpeaker` thread-safety and post-shutdown callback cancellation, fixed `ThreadDetailScreen` `BackHandler` priority, contact-return refresh gating, draft clearing across thread switches, and `Flow` memoization in `MainActivity`.
  - Fixed false positives in `UnknownContactNameExtractor` (rejecting `"Best regards"` / `"Thanks a lot"` / `"Best wishes"` while matching `"Cult.fit"`), `NeedsReplyRadarEngine` (honoring non-Personal outgoing replies), `SubscriptionAndAutoPayEngine` (word-boundary `\bemi\b`/`\bsip\b` and clearing `isUpcoming24hMandate` after actual debit), and `ExpensePackAndSplitEngine` (transparent mixed-currency split disclosures).
- **Regression Tests:** Added `ExhaustiveBugHuntFixesRobolectricTest` (8 multi-assertion suites) and `test_exhaustive_bug_hunt_v2_spec.py` (5 static/security contracts); verified **346/346** Gradle tests (including all **43** Roborazzi golden screenshots), **0** Detekt issues, **0** Android Lint errors, and **188/188** Python specs.

---

## What's New in v1.0.53 (versionCode 54)

- **Mark as Unread (Individual SMS, Entire Conversation & Whole Category Tab):**
  - **Individual SMS:** Long-press any incoming SMS → **Mark as unread** (or batch-select messages in Thread Multi-Select → **Mark unread**). Stays in the conversation, suppresses auto-re-read for the rest of that visit, and surfaces a crisp **Unread** badge right below the message.
  - **Entire Conversation:** Mark any conversation unread from Inbox thread long-press, Inbox multi-select batch bar, Thread overflow (**⋮ → Mark conversation as unread**, returning cleanly to Inbox), or the new configurable **Mark Read / Unread** Left/Right swipe gesture in **Settings** (strictly flips the latest incoming SMS so the thread shows badge `1` cleanly and syncs `READ=0` to Android's Telephony provider).
  - **Entire Category Tab:** Added **Mark all as unread in [Category]** to the Inbox **⋮** overflow menu with a confirmation dialog, strictly scoped to active (non-archived) conversations in that tab without touching other categories or Archive.
- **Fixed & Upgraded TTS "Read Aloud" Stop & Playback Speed Bar:**
  - Fixed the z-order and Binder-thread callback bug in `OfflineSmsTtsSpeaker` + `ThreadDetailScreen` that hid the Stop control behind the message list.
  - Added a sleek **pinned audio control bar** right below the thread TopAppBar displaying the message preview, 1-tap playback speed cycling (**1.0x / 1.25x / 1.5x**), and a prominent **Stop** button — plus an inline **Stop reading** chip on the message bubble being spoken.
- **Sleek Material 3 Expressive / Fintech-Clean UI Polish:**
  - Upgraded the shared theme canvas and card hierarchy across **Light**, **Dark**, and **True AMOLED Black** with elevated rounded conversation cards, tonal avatar rings, pill-shaped scrollable category tabs, a streamlined bordered **Show unread** card, a tidy two-tier message bubble footer with zero awkward wrapping, a pill-shaped reply composer, and a refined bottom navigation bar.

---

## What's New in v1.0.52 (versionCode 53)

- **#9 Unknown-Number Auto-Name Extractor → 1-Tap Save to Contacts (`UnknownContactNameExtractor`, `SuggestedContactNameBanner`):**
  - Automatically scans incoming messages from unsaved numeric phone numbers 100% offline to detect self-introductions (*"Hi, this is Rahul Sharma from Urban Company"*), delivery/service partners (*"Your Swiggy delivery partner Arjun Kumar"*), titles/initials (*"Dr. R. Mehta"*), and message sign-offs (*"Regards, Ananya Rao"*), while strictly rejecting OTPs, banking alerts, URLs, stopwords, TRAI alphanumeric headers, short codes, group threads, blocked senders, and already-saved contacts.
  - Pins a compact, dismissible **Save as [Name • Company]?** suggestion banner at the top of the conversation with **1-tap Save to Contacts** (launches Android's native Contacts insert screen pre-filled with phone, name, and company — zero `WRITE_CONTACTS` permission needed), **1-tap Use as Nickname** (offline in-app alias), and automatic contact-cache refresh on resume.
  - Also pre-fills the extracted name and organization in the thread overflow menu's **Add to Contacts** action.
- **#10 Android Quick Settings Tiles & 4 Launcher Shortcuts (`QuietModeTileService`, `CopyLatestOtpTileService`, `res/xml/shortcuts.xml`):**
  - **TRAI Quiet Tile (`QuietModeTileService`):** 1-tap toggle for TRAISms Quiet Mode right from the Android Quick Settings shade (synchronized with manual and scheduled Quiet Hours in Tink-encrypted DataStore).
  - **Copy OTP Tile (`CopyLatestOtpTileService`):** 1-tap copy of the latest active verification code from Quick Settings using Android 13+ sensitive clipboard masking (`EXTRA_IS_SENSITIVE`) and optional auto-clear; strictly redacts OTP digits when the lockscreen or Biometric App Lock is active and excludes Locked Vault & Blocked senders.
  - **1-Tap Tile Pinning in Settings:** Added **Add Quiet Tile** and **Add OTP Tile** buttons under **Settings → Quiet Hours, VIP & Privacy Vault** using Android 13+ `StatusBarManager.requestAddTileService` (with clean instructions on Android 7–12).
  - **4 Static Launcher Shortcuts:** Long-press the TRAISms app icon on your home screen for instant 1-tap jumps to **New SMS**, **Money & Bills**, **Reminders**, and **Locked Vault** — all strictly respecting Biometric App Lock when enabled.

---

## What's New in v1.0.51 (versionCode 52)

- **Upgraded Zero-Bug Testing & Static Analysis Stack (`/testing-setup`):**
  - **Static Analysis & Lint Enforced in CI:** Installed **Detekt `2.0.0-alpha.6`** + **Jetpack Compose Rules `0.6.8`** (`config/detekt/detekt.yml` + baseline) and added `:app:detekt`, `:app:lintDebug`, and all `176+` Python security/architecture/APK specs (with Python 3.12 + Pillow provisioned on CI runners) directly to `.github/workflows/release-apk.yml`.
  - **Hermetic Python CI Specs:** Removed a stale `.workflow/change-code-plan.md` reference from `test_bubbles_mms_read_autodelete_spec.py` so the full Python verification suite runs cleanly on fresh CI checkouts.
  - **Deterministic Flow & WorkManager Harnesses:** Added **Cash App Turbine `1.2.1`** and **AndroidX WorkManager Testing `2.10.0`** with `FlowAndWorkerTestingHarnessRobolectricTest` verifying reactive `StateFlow` emissions and `TrashCleanupWorker`/`OtpCleanupWorker` execution.
  - **Exported Room v10 Schema & UI Automator:** Enabled Room KSP schema JSON export (`app/schemas/com.example.data.db.TraiSmsDatabase/10.json`), added `androidx.room:room-testing:2.7.0`, and added **UI Automator `2.4.1`** (`SystemUiAutomatorSmokeTest`) for real OS SystemUI verification.
  - **Debug-Only Runtime Diagnostics:** Added **LeakCanary `2.14`** (`debugImplementation`, 0 bytes in release APK) and debug-only log-only `StrictMode` in `TraiSmsApp` (auto-disabled under Robolectric) to catch memory leaks and main-thread disk I/O during development and E2E runs.

---

## What's New in v1.0.49 (versionCode 50)

- **#7 In-Thread Search, Jump-to-Date & Thread Info / Media Drawer (`ThreadInsightsAndSearchEngine`, `ThreadSearchAndInfoComponents`):**
  - **Search in conversation (`Thread ⋮ → Search in conversation`):** Live case-insensitive in-thread search across message text, MMS subjects, and OTP codes with match counter (`1/N`), Previous/Next jump arrows, active match highlight ring + `"Search match"` pill, and smooth auto-scroll.
  - **Jump to Date (`Thread ⋮ → Jump to date`):** Instant day-bucket index (`Today`, `Yesterday`, `dd MMM yyyy`) showing message counts per day with 1-tap scroll to the first message of any day.
  - **Thread Info & Media Drawer (`Thread ⋮ → Thread info & media`):** 100% offline 4-tab drawer (**Media**, **Links**, **Money**, **OTPs**) with conversation stats, 1-tap jump-to-message, and 1-tap copy for links & OTP codes.
- **#8 Multi-Select Batch Actions in Inbox & Threads (`MessagesScreen`, `ThreadDetailScreen`, `ThreadRowItem`):**
  - **Inbox Multi-Select (preserving existing long-press menus):** Tap any conversation's circular avatar or **Inbox ⋮ → Select conversations** to enter contextual selection mode with Select All, **Mark Read**, **Archive**, **Move Category** (with optional *"Always move future SMS"* rule), and **Delete to Trash**.
  - **Thread Message Multi-Select (preserving existing Copy & Forward long-press sheet):** Enter via **Thread ⋮ → Select messages** to batch **Copy**, **Forward**, **Star**, **Expense Pack & Split** (when selected messages contain amounts), or **Delete to Trash**.

---

## What's New in v1.0.48 (versionCode 49)

- **#4 Subscriptions, EMIs & RBI UPI AutoPay / e-Mandate Radar (`SubscriptionAndAutoPayEngine`, `MoneyAndBillsScreen` → `Subs` tab):**
  - Added a dedicated **Subs** tab in **Money & Bills** (`Overview | Bills | Subs`) that 100% offline detects recurring monthly/quarterly/annual subscriptions, EMIs & SIPs, and **RBI 24-hour UPI AutoPay / e-Mandate pre-debit alerts**.
  - Displays live **Estimated Monthly Burn** and **Annualized Burn**, highlights upcoming 24-hour AutoPay mandates at the top, flags **silent price hikes** (e.g., `Price hike detected: ₹119 → ₹139 (+17%)`), and provides 1-tap **Remind**, **Calendar**, and **SMS** actions on every card.
- **#5 "Needs Reply" Follow-Up Radar (`NeedsReplyRadarEngine`, `MessagesScreen` Personal Tab):**
  - Added a dismissible **`Needs Reply (N)`** filter chip on the **Personal** tab surfacing active Personal threads (within 14 days) whose latest incoming message asks a question or requests a follow-up (automatically excluding URL query strings, OTPs, automated *"do not reply"* senders, threads you already answered, and nested reply quotes).
  - Tapping **Needs Reply** displays unanswered follow-ups even when **Show unread** is on, with 1-tap **Reply** and **Dismiss** persisted in Tink-encrypted DataStore and `.trai` backups.
- **#6 Expense / Trip Pack & Bill Split Builder (`ExpensePackAndSplitEngine`, `ExpensePackAndSplitDialog`):**
  - Added **Pack & Split** in the **Money & Bills** top bar and Overview quick actions to bundle selected transactions into a named trip/expense pack, adjust split ways (`1..50`), and see live total & per-person shares (`Total: ₹4,800 • Split 3 ways: ₹1,600 each`).
  - One-tap offline export and sharing to **Share via SMS** (pre-filled GSM-7-safe itemized split in **Compose SMS**), **Copy Split**, **Google Sheets**, **Gmail** (with CSV ledger attached), and **Google Drive**.

---

## What's New in v1.0.46 (versionCode 47)

- **#1 Locked "Ghost Vault" Folder (`LockedVaultScreen`, `locked_threads`, `MIGRATION_9_10`):**
  - Lock any conversation behind Android `BiometricPrompt` + Device PIN/Pattern fallback (independent of global App Lock; prompts to enable a device screen lock if none is set) via **Thread ⋮ → Lock in Vault**, and access hidden conversations from **Messages ⋮ → Locked Vault** or **Settings**.
  - Locked threads are completely hidden from Inbox, Unread badges, Power Search, Home Widget, and Daily Digest; incoming alerts redact sender and preview to a neutral *"New message"* notification with zero quick-action leaks.
- **#2 Dedicated Sender Blocklist & Batch TRAI `1909` Queue (`BlockedAndSpamScreen`, `blocked_senders`):**
  - Block numbers or alphanumeric spam headers from **Thread ⋮ → Block sender** to silently quarantine all future SMS with zero sound, zero notification, and zero Inbox clutter, with 1-tap Unblock, View, or Delete in **Blocked & Spam (1909)**.
  - Added a **Batch `1909`** tab showing automatic **TRAI 72-hour eligibility badges** (*"Eligible • Nh left"* vs *"Expired (>72h)"*) with multi-select checkboxes and 1-tap compliant TRAI `1909` complaint sending.
- **#3 VIP Bypass, Per-VIP Custom Tones & Scheduled Quiet Hours (`PrivacyAndFocusPolicy`, `vip_senders`):**
  - Configure **Quiet Mode Now** (with an Inbox resume banner) or **Scheduled Quiet Hours** (`10 PM – 7 AM`, `11 PM – 7 AM`, `9 PM – 8 AM`, `Work 9 AM – 6 PM`) in **Settings → Quiet Hours, VIP & Privacy Vault** to silence non-VIP alerts while letting VIP senders, Government alerts, and optional OTPs break through.
  - Mark any thread as **VIP** (`Thread ⋮ → Mark as VIP`) to create a dedicated Android `NotificationChannel` (*"VIP • Sender"*) with 1-tap **Customize VIP tone** in Android Notification Settings, plus full encrypted `.trai` backup/restore of locked threads, blocked senders, VIPs, and Quiet Hours settings.

---

## What's New in v1.0.45 (versionCode 46)

- **Dismissible Text-Only Reply Quote Options Modal (`ReplyQuoteModeDialog` & `ReplyQuoteFormatter`):**
  - Tapping the reply arrow below any individual SMS now opens a clean, dismissible, text-only modal card with **3 radio options** so the recipient on any phone (Android or iPhone) sees clear reply context over standard SMS:
    1. **Don't quote original message** — sends only your reply text over SMS (while still preserving TRAISms's local quote card on your own phone).
    2. **Quote full original message** — includes the complete original SMS text, a clean GSM-7 demarcation line (`---`), and your reply.
    3. **Quote partial message** *(initial default, remembers your last choice in Tink-encrypted DataStore)* — includes a WhatsApp-style ~65-character word-boundary excerpt (`...` only when truncated), `---`, and your reply.
  - Includes a live **Recipient sees** text preview with exact SMS character & segment count right inside the modal card, plus automatic handling of attachment-only MMS (disables Full/Partial safely) and nested replies (quotes only the reply body, never recursive quotes).
- **100% GSM-7 Safe Wire Format, Live Segment Counter & Clean Own-Bubble Display:**
  - Uses strictly 1-byte GSM-7 delimiters (`> "..."` + `---`) so standard SMS stays at 160 chars/segment without dropping to 70-char UCS-2.
  - Keeps the reply composer clean (auto-prepends quote on Send/Quick Reply/Schedule), shows a 1-tap mode chip (`No quote` / `Partial quote` / `Full quote`) on the reply banner to switch modes mid-compose, and displays a live combined SMS char/segment counter.
  - On your own phone, TRAISms keeps the clean native quote card on top with a subtle **`Quoted in SMS`** tag and renders **only your reply text** below (and in Inbox thread previews) — zero duplicate raw `> "..."` clutter and zero database schema changes.

---

## What's New in v1.0.44 (versionCode 45)

- **Full Releases 1–4 Live Android 16 KVM E2E Verification (`07_productivity_hubs_and_automation.yaml`):**
  - Verified **Money & Bills** (overview summary, Bills tab, Sheets/Gmail/Calendar/CSV/PDF export dialog), **Trips & Parcels** (active parcels/trips, Calendar/Docs/Gmail export dialog), **Send to… Gmail / Google Translate / Offline Read Aloud**, and **Inbox Automation Rules & Daily Evening Digest** end-to-end on live Android 16 (`7/7` Maestro E2E flows passing with 0 crashes).
- **12/12 Google Suite & Default-App Intent Resolution Checks (`scripts/run-e2e-regression.sh`):**
  - Expanded live OS intent resolution verification to cover **Gmail**, **Google Calendar**, **Google Photos**, **Google Drive**, and **Google Translate** alongside Sheets, Docs, Tasks, Keep, Meet, Maps, and Phone Dialer, plus deterministic pre-run cleanup of emulator `content://sms` / `content://mms`.
- **Parallel-Safe Headless KVM Runner & On-Device Room SQLite Verification (`scripts/android-headless-runner.sh`):**
  - Upgraded the headless emulator harness to `-read-only` per-slot `flock` isolation and verified `RoomDatabaseInstrumentedTest` (`:app:connectedDebugAndroidTest`) across all 11 DAOs and the full `v1 → v9` SQLite migration chain on real Android 16 SQLite.

---

## What's New in v1.0.43 (versionCode 44)

- **100% Offline Inbox Automation Rules (`InboxAutomationEngine`, `AutomationAndDigestScreen`, `Room v8 → v9`):**
  - Added **Automation & Digest** in the Messages `⋮` overflow menu with a full custom **"If SMS matches → Do X"** rule builder (`Sender contains`, `Message text keywords`, `Category filter`, and `Minimum Amount ₹` → `Star in Vault`, `Create Reminder`, `Move to Trash`, `Auto-Archive`, `Mark as Read`, or `Move to Category`).
  - Includes **4 one-tap Starter Templates** (`Remind on Credit Card Bills`, `Star Receipts ≥ ₹5,000`, `Trash Loan & Gaming Spam`, `Auto-Read Delivery OTPs`), per-rule Enable/Disable switches, live match counters (`Matched N×`), and built-in **OTP safety guardrails** preventing non-OTP Trash/Archive rules from touching 2FA codes.
  - Persists rules in `automation_rules` (`MIGRATION_8_9`) with full encrypted `.trai` backup/restore support (deduplicated on restore).
- **100% Offline Daily Evening Digest (`DailyDigestEngine`, `DailyDigestWorker`):**
  - Optional daily offline WorkManager notification (Off by default, configurable for `7:00 PM`, `8:00 PM`, `9:00 PM`, or `10:00 PM`, persisted in Tink-encrypted DataStore & `.trai` backups) summarizing **24h Spend**, **Bills Due/Overdue**, **Active Parcels**, **Pending Reminders**, and **Unread Personal SMS**.
  - Includes a live **Today's Digest Preview** card with 1-tap shortcuts into **Money & Bills**, **Trips & Parcels**, and **Reminders**, a **"Send Digest Notification Now"** button, and automatic **Biometric App Lock redaction** so financial/personal details never leak on a locked device.

---

## What's New in v1.0.42 (versionCode 43)

- **100% Offline Home-Screen Widget (`TraiSmsHomeWidgetProvider`, `TraiSmsWidgetUpdater`):**
  - Resizable `4×2` home-screen widget displaying your **latest active OTP** with a **1-tap `Copy` button** (honoring `autoClearOtpClipboard` & `markOtpReadOnCopy` without opening the app), **next due SMS Reminder** (1-tap jump straight to **Reminders**), and **unread Personal count** (1-tap jump to the **Personal** tab).
  - **Biometric App Lock Privacy Protection:** Automatically redacts OTP digits and reminder details on the home screen (and blocks 1-tap OTP copy) whenever Biometric/PIN App Lock is enabled.
  - Zero new dependencies, zero battery drain when unpinned, and strictly `FLAG_IMMUTABLE` on every widget `PendingIntent`.
- **Google Suite & Default-App Power-Ups (`Send To`, MMS Attachments & Offline TTS):**
  - **Email via Gmail (`SendToDestination.GMAIL`):** Pre-fills structured subject & body in Gmail (`com.google.android.gm` with chooser fallback) and automatically attaches the message's local MMS photo/PDF/file via `FileProvider` when present.
  - **Translate via Google Translate (`SendToDestination.GOOGLE_TRANSLATE`):** Launches `ACTION_PROCESS_TEXT` directly into Google Translate (`com.google.android.apps.translate`, falling back to `ACTION_SEND` and system chooser) for regional-language SMS — works offline with downloaded language packs and zero `<queries>`.
  - **Offline Read Aloud (`OfflineSmsTtsSpeaker`):** Speaks any SMS on-device via Android `TextToSpeech` (stripping raw URLs for natural listening), displays a live **"Reading SMS aloud (offline)… Stop"** bar in `ThreadDetailScreen`, and shuts down cleanly on screen exit.
  - **MMS Attachment Quick Actions (`Photos` & `Drive`):** Added 1-tap **Photos** (`image/*` & `video/*` → Google Photos) and **Drive** (all attachments → Google Drive) buttons alongside **Save** under incoming MMS attachments using temporary `FileProvider` read grants.

---

## What's New in v1.0.41 (versionCode 42)

- **Offline Trips, Parcels & Tickets Hub (`TripsAndParcelsScreen`, `TripsAndParcelsEngine`):**
  - Added dual entry points: a compact inline **Trips & Parcels** summary strip at the top of the **Svc** tab (showing active parcels, out-for-delivery count, and upcoming trips) AND a **Trips & Parcels** menu item in the Messages `⋮` overflow menu.
  - **Parcels & Deliveries Tab:** Automatically detects courier/shipment SMS (BlueDart, Delhivery, Ekart, DTDC, FedEx, DHL, etc., excluding promotional messages and plain bank debits), consolidates multi-SMS updates sharing an AWB, highlights **Delivery OTP** and **AWB** copy chips, extracts delivery-agent phone numbers without colliding with AWB digits, and gates shortened or suspicious tracking links behind `ScamLinkConfirmDialog`.
  - **Hybrid Delivered Tracking (`Room v7 → v8`, `MIGRATION_7_8`):** Auto-detects follow-up `"delivered"` confirmations as **Likely Delivered** with 1-tap **Confirm Delivered** / **Keep Active** actions, persists manual **Delivered / Undo** overrides in `parcel_delivery_states`, preserves states across encrypted `.trai` backups/restores, and automatically cleans up states on Empty Trash / permanent deletion.
  - **Trips & Tickets Tab:** Unifies Flights (`6E`/`AI`/PNR/route), IRCTC Trains (10-digit PNR/coach/berth), Hotels, Movies/Events, and Appointments across non-trashed messages (including Archived SMS) with **Upcoming** vs. **All** filtering.
- **Google Suite & Default-App Integrations (100% offline, 0 network permissions, 0 `<queries>`):**
  - Per-parcel 1-tap **Copy Delivery OTP**, **Copy AWB**, **Call Agent**, **Track** (Scam-Shield protected), **Remind** (`SmsReminderDialog`), **Delivered / Undo**, and **Open SMS**.
  - Per-trip 1-tap **Copy PNR / Booking Ref**, **Navigate in Google Maps**, **Add to Google Calendar**, **Remind**, and **Open SMS**.
  - Batch exports: **Export Upcoming Trips to Google Calendar (`.ics`)**, **Open Trip & Parcel Dossier in Google Docs**, **Email Dossier via Gmail** (FileProvider HTML attachment + chooser fallback), and **Save PDF / HTML Dossier**.

---

## What's New in v1.0.40 (versionCode 41)

- **Offline Money & Bill Radar Hub (`MoneyAndBillsScreen`, `MoneyAndBillAnalyticsEngine`):**
  - Added dual entry points: a compact inline **Money & Bills** summary strip at the top of the **Txn** tab (showing current month spend + unpaid/overdue bill count) AND a **Money & Bills** menu item in the Messages `⋮` overflow menu.
  - **Overview Tab:** Period switcher (`This Month`, `Last Month`, `90 Days`, `All`), Spent / Received / Net Cashflow summary in INR with separate tracking for foreign currencies (`USD`, `EUR`, `GBP`, etc.) so mixed currencies never mis-sum, interactive **Account / Card Last-4** filter chips, **Top Merchants** ranking, and tappable transactions that jump straight to the exact SMS bubble. Guards against counting Available Balance, Credit Limit, OTPs, failed/declined transactions, or Promotional SMS as spend.
  - **Bills & Subscriptions Tab:** Tracks **Overdue**, **Upcoming**, **Likely Paid**, and **Paid** bills plus detected **Recurring Subscriptions** across non-trashed messages (including Archived SMS so archiving read bank/bill texts never breaks totals).
  - **Hybrid Paid Tracking (`Room v6 → v7`, `MIGRATION_6_7`):** Persists manual **Mark Paid / Undo** and **Keep Unpaid** overrides in `bill_payment_states` (with full encrypted `.trai` backup/restore and automatic cleanup on Empty Trash / permanent deletion), while auto-matching subsequent debit SMS from TRAI DLT billers (`AD-BESCOM-S` → `BESCOM`) as **Likely Paid**.
- **Google Suite & Default-App Integrations (100% offline, 0 network permissions):**
  - Open Period Ledger in **Google Sheets**, Copy Ledger TSV, Save CSV/PDF Statement, Batch Export Upcoming Bills to **Google Calendar (`.ics`)**, and **Email Statement via Gmail** (`com.google.android.gm` with FileProvider CSV attachment & chooser fallback).
  - Per-bill 1-tap **Pay UPI / GPay**, **Remind** (reusing `SmsReminderDialog`), **Calendar**, **Mark Paid / Undo**, and **Open SMS**.

---

## What's New in v1.0.39 (versionCode 40)

- **Expanded Testing Infrastructure & Strategy (`docs/testing.md`, `AGENTS.md`):**
  - Added **JaCoCo `0.8.12`** local code coverage reporting (`gradle :app:jacocoTestDebugUnitTestReport`) generating HTML and XML reports across all JVM & Robolectric test suites.
  - Added a dedicated **Navigation & Deep-Links** test suite (`NavigationAndDeepLinksRobolectricTest`) verifying 5-tab navigation, back handling (`Reminders`, `Starred Vault`, `ComposeSms`), `smsto:` URIs, `ACTION_SEND` share intents, reminder notification `EXTRA_FOCUS_MESSAGE_ID` deep-links, `ACTION_ASSIGN_CATEGORY` sheets, and expanded-width `NavigationRail` adaptation.
  - Added **3 new native Roborazzi visual goldens (`22–24`)** covering medium/expanded tablet `NavigationRail` viewports (`610dp` Light, `900dp` Dark) and `1.5×` accessibility font scaling on `ThreadDetailScreen`.
  - Added on-device instrumented Room SQLite tests (`RoomDatabaseInstrumentedTest`) exercising all 8 DAOs, Trash-excluded reminder queries, and the full `v1 → v6` migration chain on real Android SQLite.
  - Documented the complete testing pyramid, commands, coverage paths, and golden screenshot catalog in `docs/testing.md` and `AGENTS.md`.

---

## What's New in v1.0.38 (versionCode 39)

- **Per-SMS Remind Pill Next to `Send To` (`ThreadDetailScreen`):**
  - Added a compact **Remind** pill directly next to **Send To** under every individual SMS message while keeping existing incoming green and outgoing blue bubbles untouched.
  - Supports one active reminder per SMS: once scheduled, the pill highlights the scheduled time (`Remind • 8:00 PM` or `Remind • Overdue`), and tapping reopens the dialog pre-filled to reschedule, edit the note, or remove the reminder.
  - Added an inline top thread banner (`ThreadActiveRemindersBanner`) displaying active reminders for the open conversation with tap-to-jump-to-SMS, quick `+15m` snooze, and `Done` actions.
- **Remind Dialog (`SmsReminderDialog`):**
  - Shows sender + 2-line SMS preview header, `15 min` / `1 hour` / `Tonight 8 PM` / `Custom` presets, dual `Custom` selectors (numeric `Minutes from now` and Material 3 `Pick Date & Time`), optional blank `Reminder note (optional)`, **`Also set audible Clock alarm`** toggle (`AlarmClock.ACTION_SET_ALARM`), and **`Add to Calendar`** button (`CalendarContract.Events.CONTENT_URI`) with graceful `ActivityNotFoundException` fallbacks.
- **Dedicated Reminders Screen & Foreground/Background Alerts:**
  - Added a **Reminders** screen accessible from the Messages `⋮` overflow menu (with active reminder count badge) to review, open directly scrolled to the SMS, snooze `+15m`, edit, or complete reminders.
  - Added 100% offline `AlarmManager` scheduling (`SmsReminderScheduler`), reboot/time-change rescheduling (`SmsReminderBootReceiver`), high-priority `SMS Reminders` notifications with `Open Thread`, `Snooze 15m`, and `Done` actions (all `FLAG_IMMUTABLE`, zero notification trampolines), plus an in-app foreground due banner (`InAppDueReminderBanner`).
- **Room v6 Migration, Trash Awareness & `.trai` Encrypted Backup:**
  - Upgraded `TraiSmsDatabase` (`v5 → v6`, `MIGRATION_5_6`) with the `sms_reminders` table while preserving all existing SMS columns and data.
  - Moving an SMS or conversation to Trash pauses its active alarm and hides it from Reminders; restoring from Trash re-schedules future reminders; Empty Trash / permanent deletion cleans up associated reminders; `.trai` backups export and restore reminders matched by message fingerprint.
- **Verification:** Passed all **234** JVM/Robolectric/Roborazzi tests (including 10 new `SmsReminderRobolectricTest` tests and 3 new native Roborazzi goldens) and **154** Python specification tests.

---

## What's New in v1.0.37 (versionCode 38)

- **Expanded Interactive Trash & Multi-Viewport UI Verification (`TrashSystemRobolectricTest`, `VisualRegressionScreenshotTest` 15–18):**
  - Added interactive Compose UI tests covering contextual long-press conversation deletion, overflow-menu Trash navigation, full conversation restore with verified incoming green / outgoing blue bubble chronological order, Archive swipe-delete and multi-select batch-delete → Trash → restore back to Archive, and 5-tab bottom navigation viewport bounds at compact `360dp`.
  - Added native Roborazzi visual regression goldens for the Trash empty state + 5-tab `BottomNavigationBar` on compact `360dp` (`17_trash_empty_and_nav_light_compact.png`) and the Settings Auto-Delete card with **Trash** selected at `1.3x` accessibility font scale (`18_settings_trash_autodelete_a11y_light_mid.png`).

---

## What's New in v1.0.36 (versionCode 37)

- **Reversible Trash / Recycle Bin Section (`TrashScreen`, `TrashRoute`, `TraiSmsDatabase` v5 `MIGRATION_4_5`):**
  - Added a dedicated **Trash** section accessible from the primary navigation bar/rail (`bottom_nav_trash` with live item badge) and the Messages overflow menu (`menu_open_trash`), supporting both individual trashed SMS messages (`Message • Received` / `Message • Sent`) and entire trashed conversations (`Conversation • N messages`) with clear visual type badges, original category pills, and original/trashed timestamps.
  - Added lossless Room soft-delete columns (`isTrashed`, `trashedAtMillis`, `trashGroupId`) via `MIGRATION_4_5` so moving messages or conversations to Trash preserves exact original `id`, `systemSmsId`/`systemMmsId`, `timestampMillis`, `body`, `isIncoming`, `isRead`, `isArchived`, `category`, `extractedOtp`, attachments, stars, and conversation metadata without deleting or recreating records.
- **Instant Move-to-Trash Across All Ordinary Delete Actions (`MessagesScreen`, `ThreadDetailScreen`, `ArchiveScreen`, `SmsNotificationActionReceiver`):**
  - Replaced ordinary delete confirmation popups and immediate permanent deletion with instant, transactional move-to-Trash accompanied by a transient **"Moved to Trash"** notification across per-message delete (`delete_single_msg_<id>`), conversation swipe-delete, contextual/overflow `"Delete conversation"` actions, Archive batch delete, per-tab delete, and notification Delete.
- **Exact One-Tap Restore & Confirmed Empty Trash (`SmsRepository`, `MainViewModel`, `TrashScreen`):**
  - Restoring an individual SMS or entire conversation returns records in-place with original IDs, timestamps, chronological ordering, categories (respecting active permanent sender rules), and contact associations while handling mixed individual + conversation deletion/restoration edge cases without duplicates.
  - Added **Empty Trash** (hidden when Trash is empty) with an explicit permanent-deletion confirmation dialog (`Cancel` / `Permanently Delete`) that permanently removes all trashed messages, attachments, media files, system `Telephony.Sms`/`Telephony.Mms` entries, and orphaned thread metadata without affecting non-trashed items.
- **Independent 30-Day Automatic Trash Cleanup (`SettingsScreen`, `EncryptedSettingsStore`, `TrashCleanupWorker`, `WorkScheduler`):**
  - Integrated **Trash** as an independent radio-button target inside the consolidated **Auto-Delete Old Messages** card with a **30-day default** retention period calculated strictly from `trashedAtMillis` (never the original SMS timestamp), running reliably via periodic offline `TrashCleanupWorker` and on app startup/resume without affecting OTP, Promotional, or any other category's retention settings.

---

## What's New in v1.0.35 (versionCode 36)

- **GitHub Pages Latest Release Landing Page (`docs/index.html`, `docs/icon.svg`, `docs/release-data.json`):**
  - Added a dedicated, responsive, Light / Dark / True OLED AMOLED release download page published at `https://ddastoor.github.io/TRAISms/` featuring direct Release & Debug APK downloads, file sizes, one-click SHA-256 & permanent signing certificate copy controls, Android 15/16 Restricted Settings 3-step install instructions, 8-tab categorization highlights, and a collapsible Recent Releases drawer.
  - Added dual-layer auto-updating: `.github/workflows/release-apk.yml` automatically generates fresh `docs/release-data.json` with exact CI-built APK SHA-256 checksums and deploys to GitHub Pages on every `v*` release, while the page also hydrates live from `api.github.com/repos/ddastoor/TRAISms/releases/latest` with zero-flicker static fallback.
- **Deterministic Release Page Generator & Spec Tests (`scripts/generate_release_page.py`, `app/src/test/test_release_page_generator.py`):**
  - Parses `version.properties`, `RELEASE_NOTES.md`, `PINNED_RELEASE_CERT_SHA256`, and `SHA256SUMS.txt` into `docs/release-data.json` and safely syncs inline fallback JSON + `<title>`/`<meta>` tags in `docs/index.html`.

---

## What's New in v1.0.34 (versionCode 35)

- **Quoted Reply, Scroll-to-Quote & Under-Bubble Alignment Fixes (`ThreadDetailScreen`):**
  - Made `replyTarget` rotation-safe (`rememberSaveable(threadKey)` storing `replyTargetId`) without resetting it on restoration `LaunchedEffect`, added offset accounting for Scam Shield & Pending Scheduled header items when tapping a quoted reply card or jumping to the latest message, prevented auto-closing a thread when only pending scheduled messages remain, separated lifecycle-resume mark-read from auto-scrolling, focused the compose field when tapping a quick-reply chip, and dismissed the soft keyboard consistently after send/schedule.
  - Eliminated the staircase vertical drop in under-bubble action rows (`Send To`, `Copy Row`, star, react, reply, delete) via compact `28.dp` minimum touch-target sizing and `Alignment.CenterVertically` across the `FlowRow`, plus RBM rich-card summary fallback for blank-body `Send To` / `Copy` / `Forward`.
- **Real Google Suite Intent Compatibility & Share Target Fixes (`AppIntegrationHelper`, `MessageExportEngine`):**
  - Aligned **Google Docs** (`text/html`) and **Google Sheets** (`text/csv`) launches to `Intent.ACTION_VIEW` with `setDataAndType(uri, mimeType)` matching real Google Workspace APK filters, added HTML staging for **Send To → Google Docs**, and preserved `ClipData` + `FLAG_GRANT_READ_URI_PERMISSION` on `Intent.createChooser` fallbacks.
- **RFC 5724 `sms:` / `smsto:` URI, Dual-SIM Headless Service & Share Target Fixes (`PhoneAndSenderNormalizer`, `MainActivity`, `HeadlessSmsSendService`, `ComposeSmsScreen`):**
  - Decoded `%26` and query-param `+` spaces cleanly while normalizing multi-recipient separators (`;`/`,`) and leading `//` transport prefixes, forwarded explicit SIM `subscriptionId` extras with synchronized `stopSelfResult` in `HeadlessSmsSendService`, preserved `groupRecipients` across rotation, and excluded non-replyable `@rbm.goog` agent handles from Share Target quick-pick threads.
- **Backup/Restore, SQLite Chunking, Workers, Cache & Dark/OLED Contrast (`BackupCryptoEngine`, `SmsRepository`, `OtpCleanupWorker`, `PromotionalCleanupWorker`, `ContactLookupCache`, `PowerSearchFilter`, `OnboardingScreen`):**
  - Added `isHiddenReaction`, `replyToFingerprint` cross-device ID remapping, `BackupSettingsSnapshot`, and passphrase whitespace-trim fallback on decrypt; chunked multi-thread deletion (`chunked(500)`) with `muted_threads` / `scheduled_messages` cleanup; unarchived threads on outgoing replies; routed outgoing `1909` DND complaints cleanly to `SERVICE`; preserved `MANUAL_MOVE` / `SENT` affinity during re-categorization; guarded inline notifications on group/alphanumeric threads; added `O(1)` 60s miss caching in `ContactLookupCache`; fixed per-message `Unread + Has OTP` filtering in `PowerSearchMatcher`; and hardened Dark/AMOLED Restricted Settings contrast.
- **Expanded 3-Layer Spec-Anchored Regression Suite (`FullSpecSweepAndCrossAppRegressionRobolectricTest`, `VisualRegressionScreenshotTest` 01–14, `.maestro/04_...yaml`, `run-e2e-regression.sh`):**
  - Checked in comprehensive Robolectric, Python spec, 14 Roborazzi light/dark/AMOLED/compact/a11y screenshot goldens, and 4 live KVM Maestro + Google Workspace intent resolution flows verified on both `agent_phone` (20:9) and `agent_small_phone` (`360x640`).

---

## What's New in v1.0.33

- **Quoted Reply (`"Replying to"`) Fixes & UX Polish (`ThreadDetailScreen`, `SmsRepository`):**
  - Replaced the accidental `56px` raw-pixel full-row horizontal drag trigger with a density-scaled `72.dp` intentional rightward swipe strictly on the message bubble (`thread_message_bubble_<id>`), preventing scroll wiggles from unexpectedly re-opening `"Replying to"`.
  - Made per-message reply arrows (`reply_msg_button_<id>`) toggleable on/off with active primary-color highlighting, automatic composer focus (`FocusRequester`), and clean keyboard dismissal when cancelling an empty draft.
  - Enlarged `cancel_reply_button` touch target, added Android Back gesture/button interception to dismiss `"Replying to"` before exiting the conversation, auto-cleared stale reply banners on message deletion or thread switch, added `"Attachment"` quote snippet fallback for media-only MMS, and guarded `sendOutgoingSms` / `sendOutgoingMms` with `livePersistMutex` against `ContentObserver` sync races.
- **GSM-7 `§` → `_` TRAI DLT Header Repair & Smart Chip / Dark Theme Fixes (`PhoneAndSenderNormalizer`, `SmartEntityExtractor`, `SettingsScreen`):**
  - Automatically repairs GSM 03.38 `0x5F` (`§`) mis-encoded alphanumeric sender headers (`VM§HDFCBK§T` → `VM_HDFCBK_T`) for accurate TRAI `-T`/`-S`/`-P`/`-G` categorization.
  - Prevented leading 6-digit OTPs (`"482910 is your OTP..."`) from matching as Google Maps postal PIN chips, and restored high-contrast text/icon legibility on the active Default SMS status card in Dark and True OLED Black themes.
- **Checked-In 3-Layer Unattended Headless Testing Suite:**
  - Added `VisualRegressionScreenshotTest` (12 native Roborazzi golden screenshots across tall 20:9, accessibility `1.3x`, and compact `360dp` displays), `QuotedReplyBehaviorRobolectricTest`, `.maestro/` E2E YAML journeys, and `scripts/android-headless-runner.sh` + `scripts/run-e2e-regression.sh`.

### Previous Highlights (v1.0.32, v1.0.31, v1.0.30, v1.0.29, v1.0.28, v1.0.27, v1.0.26, v1.0.24, v1.0.23, v1.0.22, v1.0.21, v1.0.19, v1.0.18, v1.0.15, v1.0.13, v1.0.12, v1.0.11, v1.0.10, v1.0.9, v1.0.8, v1.0.7, v1.0.6, v1.0.5, v1.0.4, v1.0.3, v1.0.2 & v1.0.1)

- **Extensible Per-Message `"Send To"` Action & Popup (`v1.0.32`):**
  - Replaced `"Tasks / Keep"` with **`"Send To"`** (`send_to_action_<id>`) and structured `SendMessageToDialog` (`Google Tasks`, `Google Keep`, `Google Docs`, `Other App…`).

- **10 Offline Google Workspace & Default Phone App Integrations (`v1.0.31`):**

1. **Google Sheets — 1-Tap Expense Ledger & TSV Clipboard Table (`MessageExportEngine`, `ExportOptionsDialog`, `ThreadDetailScreen`):**
   - Offline parsing of Debit/Credit `Txn` & `Svc` messages into structured ledger rows (`ExpenseLedgerRow`: Date, ISO Timestamp, Sender, Nickname, Merchant/Counterparty, Direction, Amount, Account/Card Last-4, Reference/UTR, Category, Snippet) with CSV/TSV formula-injection neutralization.
   - Added **"Open in Google Sheets"** (`export_open_sheets_button`, staging `.csv` via `FileProvider` with chooser fallback), **"Copy Table for Sheets (TSV)"** (`export_copy_tsv_button`), and single-message **"Copy Ledger Row"** (`copy_ledger_row_<id>`) on transaction messages.
2. **Google Docs — Formatted Thread Dossier & Receipt Pack (`MessageExportEngine`, `ExportOptionsDialog`):**
   - Added **"Open in Google Docs"** (`export_open_docs_button`) and **"Save HTML"** (`export_save_html_button`) generating styled UTF-8 HTML5 dossiers with DLT sender metadata, parsed amount summaries, and HTML-escaped chronological messages.
3. **Google Tasks & Google Keep — 1-Tap "Turn SMS into To-Do" (`AppIntegrationHelper`, `ThreadDetailScreen`):**
   - Added **"Add to Tasks / Keep"** (`add_to_tasks_keep_<id>`) pre-filling concise task titles (`EXTRA_SUBJECT`) and SMS details (`EXTRA_TEXT`) into Google Tasks or Google Keep with chooser fallback.
4. **Google Meet — Smart Join Chip & Quick Video Call Launch (`SmartEntityExtractor`, `ThreadRowItem`, `ThreadDetailScreen`, `AppIntegrationHelper`):**
   - Detects `meet.google.com`, Zoom, and Teams links offline to show a 1-tap **"Join Meet"** chip (`Intent.ACTION_VIEW`, gated behind Scam Shield when suspicious) plus **"Start Google Meet / Video Call"** (`thread_start_meet_action`) in the thread overflow menu.
5. **Google Calendar — Multi-Event `.ics` Export & Rich Venue/Ticket Parsing (`SmartEntityExtractor`, `MessageExportEngine`, `SmartActionComponents`):**
   - Expanded calendar extraction for movie/event tickets, clinic/salon appointments, hotel check-ins, and flights/IRCTC trains (`EVENT_LOCATION`, start/end timestamps, reminder extras) plus RFC-5545 **".ics Calendar Export"** (`export_ics_calendar_button`).
6. **Default Phone Dialer — 1-Tap Call & In-Body Phone Number Chips (`AppIntegrationHelper`, `SmartEntityExtractor`, `ThreadDetailScreen`):**
   - Added **"Call Sender"** (`thread_dial_sender_action`) and in-body **"Call …"** chips launching `Intent.ACTION_DIAL` (`tel:...`) with zero `CALL_PHONE` permission.
7. **UPI Bill Pay — Smart Bill Pay Chip (`SmartEntityExtractor`, `AppIntegrationHelper`, `ThreadDetailScreen`):**
   - Extracts Indian UPI VPAs / `upi://pay` links paired with bill amounts into **"Pay ₹… via UPI"** smart chips (ignoring regular email addresses and gated behind Scam Shield when suspicious).
8. **Google Maps — Delivery, Venue & Address Chips (`SmartEntityExtractor`, `AppIntegrationHelper`, `ThreadDetailScreen`):**
   - Detects Google Maps URLs, coordinates, and Indian 6-digit PIN/venue addresses for 1-tap **"Open in Maps"** (`geo:0,0?q=...`) navigation.
9. **Default Contacts App — "Save to Contacts" & Inline `.vcf` vCard Support (`VcfCardParser`, `MmsUiComponents`, `MessagesScreen`, `ThreadDetailScreen`):**
   - Added **"Add to Contacts"** (`thread_add_contact_action` / `add_contact_thread_action`, pre-filling phone and local nickname) plus inline `.vcf` vCard parsing (`vcf_contact_card_<id>_<idx>`) and **"Import Contact"** (`import_vcf_attachment_<id>_<idx>`) on MMS cards.
10. **Two-Way Android Share Target (`AndroidManifest.xml`, `IncomingShareHandler`, `MainViewModel`, `ComposeSmsScreen`, `MainActivity`):**
    - Accepts `ACTION_SEND` (`text/plain`, `image/*`) and `ACTION_SEND_MULTIPLE` (`image/*`) directly on `.MainActivity` to pre-populate `ComposeSmsScreen` with shared text/images, rotation-safe `rememberSaveable` attachment state, and recent-conversation quick-pick.

- **Strictly 0-Internet MMS Jio/No-MMSC Fail-Fast, Outbound Watchdog Timeout & `m-delivery-ind` Fix (`v1.0.30`):**
  - Strictly preserves `0` `INTERNET`, `0` `ACCESS_NETWORK_STATE`, and `0` `READ_PHONE_STATE` permissions while checking permissionless `SmsManager.MMS_CONFIG_MMS_ENABLED` and Reliance Jio India (`MCC=405`, MNC `840..874`, or `"Jio"` operator strings) upfront before attempting carrier MMS transmission (`mms_carrier_unsupported_banner` / `thread_mms_carrier_unsupported_banner`).
  - Added a `45s` bounded watchdog timer (`DEFAULT_MMS_SEND_TIMEOUT_MS`) and cold-start `recoverStaleSendingMessages()` (`STALE_SENDING_RECOVERY_AGE_MS = 120s`) so stuck `"Sending…"` rows transition deterministically to `FAILED` with working retry/delete controls.
  - Parsed OMA MMS `M-Send.conf` `Message-ID` (`parseSendConfMessageId`) and incoming `m-delivery-ind` (`parseDeliveryInd`, `0x81`/`0x84`/`0x86` -> `DELIVERED`, `0x80`/`0x82`/`0x85`/`0x87` -> `FAILED`), aligned `Telephony.Mms` box states (`MESSAGE_BOX_OUTBOX` -> `MESSAGE_BOX_SENT` / `MESSAGE_BOX_FAILED`), and scoped `sentIntent` / `dlIntent` package targeting explicitly while preserving `FLAG_IMMUTABLE`.

- **Productivity & Convenience Suite (`v1.0.29`):**
  - Added configurable **Mark OTP read on Copy** (`markOtpReadOnCopy`) across the inbox card chip, conversation bubble chip, and inline notification `Copy OTP` action (syncing Room, system `Telephony.Sms`, and dismissing that message's notification pane).
  - Added optional **60-second OTP clipboard auto-clear** (`autoClearOtpClipboard`) that wipes `ClipboardManager` after 60 seconds only if the primary clip still matches the copied OTP.
- **Local Sender Nicknames & Aliases (`SenderNicknameEntity`, `SenderNicknameDao`, `TraiSmsDatabase` `v4` `MIGRATION_3_4`):**
  - Assign, edit, or clear private on-device nicknames/aliases (e.g., `VM-HDFCBK-T` → `"HDFC Salary A/c"`) stored in encrypted SQLCipher Room and `.trai` backups without touching Android's Contacts provider, displayed alongside raw header/number subtitles across `MessagesScreen`, `ThreadDetailScreen`, `ArchiveScreen`, `StarredVaultScreen`, and search.
- **1-Tap Quick-Reply Templates (`EncryptedSettingsStore`, `ThreadDetailScreen`, `SettingsScreen`):**
  - Added customizable quick-reply template chips (add, edit, reorder up, delete, reset) displayed above the reply composer in reply-capable conversations to populate or send replies in one tap.
- **Power Search Filter Pills (`PowerSearchFilter`, `MessagesScreen`, `SmsRepository`):**
  - Added combinable search filter chips (**Unread**, **Has OTP**, **₹ Amounts**, **Has Link**, **Attachments**, **Starred**, and **Date Range**: All Time, Today, Last 7 Days, This Month) supporting both query-combined and chip-only instant filtering.
- **Sender Mute & One-Tap TRAI `1909` DND Spam Reporter (`MutedThreadEntity`, `MutedThreadDao`, `TraiDndReporter`):**
  - Added per-thread Mute/Unmute (`muted_threads` in Room `v4` + `.trai` backups) with inbox muted badges, notification suppression, and optional auto-read while preserving message history.
  - Added a `"Report DND"` action (`report_dnd_1909_<id>`) on incoming Promotional and Unknown messages opening a pre-filled `1909` UCC complaint confirmation dialog (`<Description>, <Sender>, <dd/MM/yy>`).
- **100% Offline PDF, RFC-4180 CSV & TXT Export (`MessageExportEngine`, `mms_file_paths.xml`):**
  - Export conversation transcripts, Starred Vault messages, and active category tabs (including `Txn` expense amounts) via SAF (`CreateDocument`) or `FileProvider` share sheet with CSV formula-injection neutralization and zero network permissions.

- **WorkManager Robolectric Determinism Follow-Up (`v1.0.28`):**
  - Synchronized `BubblesMmsReadAutoDeleteRobolectricTest` WorkManager enqueue polling with `MainViewModel.setSectionAutoDeleteDays` coroutine completion.

- **Feature Pack (`v1.0.27`):**
  - **iPhone-Style Blue & Green Conversation Bubbles (`ThreadDetailScreen`, `Color.kt`, `MmsUiComponents.kt`, `SmartActionComponents.kt`):**
    - Outgoing messages render right-aligned in rounded Light Blue chat bubbles (`IphoneOutgoingBubbleBg`) with black text and dark metadata; incoming messages render left-aligned in rounded Light Green chat bubbles (`IphoneIncomingBubbleBg`) with black text and dark metadata, maintaining crisp legibility across Light, Dark, and True OLED Black (`#000000`) outer themes and responsive screen widths.
  - **Save Attachments in Incoming MMS Messages (`SystemSmsHelper`, `SmsRepository`, `MainViewModel`, `ThreadDetailScreen`):**
    - Added one-tap `"Save"` actions (`save_mms_attachment_<msgId>_<idx>`) on incoming MMS attachments using Android's zero-permission Storage Access Framework (`ActivityResultContracts.CreateDocument`) with stream copy verification and Snackbar feedback.
  - **Outgoing Image MMS Delivery Fix & Automatic Carrier-Limit Compression (`SystemSmsHelper`, `MmsPduCodec`, `SmsRepository`):**
    - Fixed outgoing image MMS failures caused by oversized raw photos exceeding carrier MMSC size caps (`300–600 KB`), non-canonical formats (`WebP`/`HEIC`/large `PNG`) & missing EXIF orientation handling, `To` `/TYPE=PLMN` & `Content-Location` encoding edge cases, missing `X-Mms-Message-Class: Personal`, default SMS subscription resolution, temp `.pdu` filename collision / `com.android.providers.telephony` URI grant gaps, and `M-Send.conf` response status checks.
    - Added offline `prepareOutgoingMmsAttachments` image downscaling, EXIF rotation correction, and iterative JPEG compression scaled to carrier MMSC limits (`<= 276 KB` safe default image budget so full encoded `M-Send.req` PDUs remain `< 300 KB`).
  - **"Mark as Read" Across Single Messages, Entire Conversations & Category Tabs:**
    - Single unread messages in `ThreadDetailScreen` (`mark_message_read_<id>`), whole conversations from `MessagesScreen` long-press menus (`mark_thread_read_action`) and `ThreadDetailScreen` top bar (`thread_mark_read_action`), and all conversations in a category tab (`menu_mark_all_read_in_tab`) update encrypted Room state, system `Telephony.Sms`/`Telephony.Mms` (`READ=1, SEEN=1`), and stacked notifications cleanly.
  - **Consolidated Single Auto-Delete Card Across All Sections (`SettingsScreen`, `EncryptedSettingsStore`, `AutoDeleteCleanupWorker`):**
    - Combined the separate Promotional and OTP auto-delete cards into one consolidated card (`settings_consolidated_auto_delete_card`) with presets for **Off**, **1 day**, **3 days**, **7 days**, **15 days**, **30 days**, and **90 days**, radio buttons for **All Sections** plus each individual section (**Personal**, **Txn**, **Svc**, **OTP**, **Promo**, **Govt**, **Unknown**, **Othr**), and **Off** as the default for every section while continuing to protect Archived and Starred messages.

- **CI Google GCS Maven Mirror Pre-Fetch & Cache Hardening (`v1.0.26`):**
  - Switched the CI Robolectric SDK 34 pre-fetch to prioritize Google's official GCS Maven Central mirror (`maven-central.storage-download.googleapis.com/maven2`) with `repo1.maven.org` fallback and strict curl timeouts alongside `actions/cache@v4` and per-SHA concurrency serialization.

- **Android 12–16 Inline Reply Fix, Scheduled SMS Launch Recovery & OLED Polish (`v1.0.24`):**
  - Scoped `PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE` (on `API 31+`) with explicit `setPackage(appContext.packageName)` strictly to the non-exported `ACTION_INLINE_REPLY` action in `SmsNotificationHelper`, keeping `FLAG_IMMUTABLE` on all standard PendingIntents (`slots 0..4`).
  - Added `SmsRepository.syncPendingScheduledSmsWork()` from `TraiSmsApp.onCreate()`, post-schedule navigation from `ComposeSmsScreen` to `ThreadDetailScreen`, and Dark/OLED empty-category icon styling in `MessagesScreen`.

- **Offline Smishing Shield, Smart Action Chips, Inline Reply, OLED Black Theme, Dual-SIM Scheduled SMS & Pinned/Starred Vault (`v1.0.23`):**
  - Added `ScamShieldDetector` offline smishing/fake-KYC/customs/`.apk`/raw-IP/shortener shield with link confirmation dialogs; `SmartEntityExtractor` bill/flight/IRCTC/AWB smart action chips with 1-tap copy & local Calendar reminders; `RemoteInput` inline notification reply; `AppThemeMode` (`SYSTEM`, `LIGHT`, `DARK`, `AMOLED_BLACK`); `SimSubscriptionHelper` dual-SIM selector + `ScheduledSmsWorker`; and `pinned_threads` + `starred_messages` (`StarredVaultScreen`, Room `version = 3` `MIGRATION_2_3`, and `.trai` backup support).

- **Smart Stack App Icon & Material You Monochrome Support (`v1.0.22`):**
  - Replaced launcher artwork with the custom `108dp × 108dp` `"Smart Stack — Sapphire Bento Stack"` adaptive VectorDrawable icon (`ic_launcher_background.xml`, `ic_launcher_foreground.xml`), Android 13+ Material You `<monochrome>` cutout layer (`ic_launcher_monochrome.xml`), and updated `mdpi`–`xxxhdpi` raster fallbacks.

- **Category Pane Swipe-Delete Confirmation Dialog & Notification Sync Ordering (`v1.0.21`):**

- **Swipe-Delete Confirmation Dialog in Category Pane (`MessagesScreen`):**
  - Swiping to delete an entire conversation row in the category pane (`EndToStart` or `StartToEnd` whenever configured to `SwipeAction.DELETE`, across all category tabs, unread-filtered lists, and search results) now snaps the row cleanly back to settled state and opens a Material 3 confirmation dialog (`SwipeDeleteConversationDialog`, `swipe_delete_confirm_dialog`) displaying the sender name and message count before deleting.
  - Cancelling (`swipe_delete_cancel_button`) or dismissing the dialog leaves all messages untouched across Room, the system SMS/MMS provider, attachments, and notifications, while confirming (`swipe_delete_confirm_button`) permanently deletes the entire conversation and shows `"Deleted conversation with <sender>"`.
  - Non-delete swipes (`ARCHIVE` + `"Undo"` snackbar, `ASSIGN_CATEGORY`) continue executing immediately without confirmation.
  - Updated `SmsRepository` delete and mark-read operations (`markThreadAsRead`, `deleteSingleMessage`, `deleteThreadPermanently`, `deleteThreadsPermanently`, `deleteAllActiveInCategory`, `markAllActiveInCategoryAsRead`, and `deleteAllMessagesInApp`) to cancel notifications deterministically before final Room database commits.
  - Added checked-in regression suites `SwipeDeleteConfirmationRobolectricTest` and `test_swipe_delete_confirmation_spec.py` alongside aligned swipe-delete checks in `IndependentSwipeActionsRobolectricTest` and `TraiSimulationAndFullFeaturesRobolectricTest`.

- **Individual Stacked, Expandable & Unlock-Persistent Message Notifications (`v1.0.19`):**

- **Individual Stacked Notification Panes Without Merging:**
  - Updated `SmsNotificationHelper` to assign a unique per-message notification ID (`notificationIdForMessage(messageId)` or unique negative synthetic IDs) and unique per-notification group key (`setGroup("traisms_msg_$notificationId")`, `setGroupSummary(false)`, `GROUP_ALERT_ALL`) so multiple messages from the same sender or different senders never overwrite one another and bypass Android SystemUI's automatic `>= 4` `ranker_group` bundling.
  - Updated `SmsRepository.handleIncomingSms` to deduplicate newly inserted inbound notifications per message (`"msg:$insertedMessageId"`) so consecutive identical messages from the same sender still stack individually.
- **Collapsed by Default, Expandable Per Pane & Background Actions Without Opening App:**
  - Configured each notification pane with compact single-line collapsed formatting and expandable `BigTextStyle` / 6-line `notification_sms_otp_expanded.xml` (`DecoratedCustomViewStyle` with `BigTextStyle` fallback), swipe-dismissible flags (`setOngoing(false)`), and unique per-`(notificationId, slot)` `PendingIntent` `requestCode`s (`requestCodeForSlot`).
  - Updated `SmsNotificationActionReceiver` (`ACTION_COPY_OTP`, `ACTION_ARCHIVE`, `ACTION_DELETE`) and `SmsRepository` (`archiveNotificationMessage`, `deleteSingleMessage`, `markThreadAsRead`, and thread/category cleanup queries in `SmsDao`) so acting on or swiping away one pane dismisses only that message's notification without launching `MainActivity` or wiping sibling panes.
- **Persistence Across Phone Unlock:**
  - Removed any lockscreen timeout expiration (`timeoutAfter = 0`) while keeping `VISIBILITY_PRIVATE` + redacted `publicVersion`, and guarded `ThreadDetailScreen`'s `LaunchedEffect` with lifecycle `RESUMED` + `!keyguardManager.isKeyguardLocked` so unlocking the phone preserves all stacked notification panes.
  - Added checked-in regression suites `StackedPersistentNotificationsRobolectricTest`, `test_stacked_persistent_notifications_spec.py`, and `test_stacked_notifications_spec.py`, alongside updated per-message notification assertions in `SmsNotificationActionsRobolectricTest`.

- **Incoming SMS/MMS Reception Cohort Hardening & Atomic Contact Backfill (`v1.0.18`):**

- **Non-Default & Default Incoming SMS/MMS Reception (`SMS_RECEIVED` / `WAP_PUSH_RECEIVED` + `ROLE_SMS`):**
  - Added permission-protected (`BROADCAST_SMS` / `BROADCAST_WAP_PUSH`) `SMS_RECEIVED` and `WAP_PUSH_RECEIVED` fallback intent filters in `AndroidManifest.xml` alongside `SMS_DELIVER` / `WAP_PUSH_DELIVER` (plus `Intent.ACTION_VIEW` for messaging URIs), processing fallback broadcasts cleanly when `!isDefaultSmsApp()` with zero double-delivery when `TRAISms` is the Default SMS App.
  - Added fallback `SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX` lookup in `MmsWapPushReceiver` and `DATE_SENT` population for incoming SMS in `SystemSmsHelper`.
- **Companion Runtime Permissions (`POST_NOTIFICATIONS`, `READ_CONTACTS`, `RECEIVE_MMS`) & Live Sync Observer Hardening:**
  - Updated `SystemSmsHelper`, `MainActivity`, `OnboardingScreen`, `MessagesScreen`, `SettingsScreen`, and `MainViewModel` so `POST_NOTIFICATIONS` (Android 13+) and `READ_CONTACTS` (and missing non-default SMS/MMS permissions) are requested cleanly without prompting loops, refreshing contacts (`refreshMissingContactNames`) and registering idempotent `ContentObserver` watches across `Telephony.MmsSms`, `Telephony.Sms`, and `Telephony.Mms` on both `ON_START` and `ON_RESUME`.
- **Inbound Timestamp, Dedup, Sync Mutex & Exception Resilience:**
  - Normalized incoming SMS timestamps (`normalizeEpochMillis`), added `livePersistMutex` serialization with `SmsDao.findMatchingUnsyncedSms` / `findRecentSyncedIncomingSms` / MMS `transactionId` linking so `ContentObserver` syncs never race or duplicate `SMS_RECEIVED` rows across PDU-second vs provider-millisecond jitter, added live RBM-over-SMS card parsing, and wrapped malformed MMS PDU, classifier, contact, and notification `RemoteViews` side effects safely so inbound messages are never dropped.
  - Added checked-in regression suites `IncomingMessageReceptionCohortRobolectricTest` and `test_incoming_message_reception_cohort_spec.py`.

- **Compact Inbox Header, Shortened Category Tabs & Icon-Only Compose FAB (`v1.0.15`):**
  - Removed inline auto-delete OTP and Promotional selector bars (`inbox_auto_delete_bar`) from `MessagesScreen`, keeping both OTP (`otp_preset_*`) and Promotional (`promo_preset_*`) auto-delete controls exclusively in `SettingsScreen` (with clean snackbar replacement on preset changes).
  - Replaced the dark expanded `"New Message"` `ExtendedFloatingActionButton` in `MessagesScreen` with a compact icon-only `FloatingActionButton` (`compose_sms_fab`) keeping only the pencil icon (`Icons.Filled.Edit`, `contentDescription = "New Message"`) on a high-contrast light-blue container (`ComposeFabLightBlueBg` `#BFDBFE` + `ComposeFabDarkBlueFg` `#0B2545`).
  - Shortened category titles to **`Txn`** (Transactional), **`Svc`** (Service), **`Promo`** (Promotional), **`Govt`** (Government), and **`Othr`** (Other) across `SmsCategory` and `strings.xml`.
  - Removed `"IN • Network (IN)"` (`inbox_region_badge`) from the main Messages top bar and updated `inbox_app_title` to render **`TRAISms`** in **bold** followed by the parenthesized app version (**`TRAISms (1.0.15)`**).
  - Hardened `MainActivity` deep-link / `ACTION_SENDTO` startup navigation (`LaunchedEffect`) to wait until `navBackStackEntry` is attached so cold launches never invoke `navController.navigate(...)` before `NavHost` mounts its graph.
  - Added `InboxUiRefinementsRobolectricTest` and `test_inbox_ui_refinements_spec.py` alongside aligned existing suites.

- **Unmistakable `Show unread` Visual State, Thumb Drag/Swipe & Stale-List Hardening (`v1.0.13`):**
  - Updated `MessagesScreen` (`category_unread_filter_bar` & `category_unread_only_switch`) with `rememberUpdatedState` captures across `selectedCategory`, `showUnreadOnly`, and toggle callbacks, unified `Role.Switch` bar semantics, horizontal Switch thumb swipe/drag support (`PointerEventPass.Initial`, without double-toggling), an explicit `ON`/`OFF` pill badge (`category_unread_state_badge`), `Check`/`Close` thumb icons, and distinct active `primaryContainer` vs inactive `surfaceContainerLow` bar styling.
  - Added defensive `displayedThreads` filtering in `MessagesScreen` and `activeThreads` filtering in `MainViewModel` so transient read or cross-category rows never appear during async `flatMapLatest` Room transitions when **Show unread** is enabled; fixed `show_read_threads_footer_button` to compare `totalInTab > displayedThreads.sumOf { it.messageCount }` so multi-message unread threads do not falsely show the read-threads footer.
  - Switched `MainViewModel.settings` to `SharingStarted.Eagerly` so `updateCategoryUnreadOnly` cannot stall across `ON_STOP` lifecycle transitions, and guarded `SmsRepository.syncDeviceSmsInChunks()` `initialSyncCompleted` writes with `!isPostInitialDeltaSync` to avoid redundant DataStore re-encryption churn on foreground syncs.
  - Added extensive Compose UI, Room, ViewModel, DataStore, and multi-viewport regression tests (`ShowUnreadToggleComprehensiveRobolectricTest`, `UiGlitchesAndUnreadPolishRobolectricTest`, `test_show_unread_toggle_fix_spec.py`, and `test_ui_polish_and_unread_spec.py`).

- **Humanized RCS for Business (RBM) Brand Headers, GSMA UP 2.0 Carousel Parity & Safe CTA Actions (`v1.0.12`):**
  - Added `PhoneAndSenderNormalizer.isRbmAgentAddress` and `formatDisplaySender` to turn raw RBM handles (such as `burger_king_india_ixyeuooe_agent@rbm.goog` or `rbm:sbi_card_..._agent@rbm.goog`) into readable brand names (**Burger King India**, **SBI Card**) with verified business badges across the Inbox, Thread Detail, Archive, swipe snackbars, category sheets, and notifications while keeping `0` `INTERNET` permissions.
  - Updated `SmsDao.searchActiveThreads` with space-normalized `REPLACE` matching (preserving all `10` literal `ESCAPE` clauses) so searching `"Burger King"` finds underscore/hyphenated RBM bot handles.
  - Extended `RcsInteropCodec` and `SystemSmsHelper` to parse GSMA UP 2.0 `generalPurposeCardCarousel` / `generalPurposeCard` JSON (`urlAction.openUrl`, `dialerAction.dialPhoneNumber`, `mapAction.showLocation`) and `application/octet-stream` / `.json` / `.xml` fallback parts, plus `synthesizeBridgedMultiImageCarousel` so even already-imported multi-image RBM threads display horizontally with `1/N` page badges and tap-to-zoom previews.
  - Updated `ThreadDetailScreen` with `3`-tier carousel payload resolution, an explicit RBM read-only footer (`rcs_business_readonly_footer`), and strict scheme-validated OS intent launching (`https`/`http`/`tel`/`geo`, blocking unsafe schemes such as `javascript:` and `file:`), backed by `GsmaRbmCarouselAndSenderPolishRobolectricTest` and `test_gsma_rbm_carousel_and_sender_spec.py`.

- **Permanent Release Signing Key & Seamless In-Place APK Upgrades (`v1.0.11`):**
  - Replaced ephemeral CI-generated release keypairs with one permanent 4096-bit RSA PKCS12 release signing key backed by encrypted GitHub Actions secrets (`RELEASE_KEYSTORE_BASE64`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`) and persistent `DEBUG_KEYSTORE_BASE64`.
  - Updated [`.github/workflows/release-apk.yml`](.github/workflows/release-apk.yml) to fail hard if release signing secrets are absent and pin `apksigner verify --verbose --print-certs` against the permanent release certificate SHA-256 (`d28e0087a0a1b08f1e5e4ce9eb39f6b8894468c5ba21cb8bdadc1aa02b6484e6`).
  - Configured explicit v1/v2/v3 signing schemes and externalized `keystore.properties` / CI credential resolution in `app/build.gradle.kts`, expanded `.gitignore` keystore protections, and added automated upgrade-compatibility and migration tests (`test_apk_upgrade_compatibility_spec.py` and `ApkUpgradeAndMigrationRobolectricTest`).

- **RCS for Business (RBM) Rich Cards, Carousel UI & MMS Visibility Fixes (`v1.0.10`):**
  - Hardened `SystemSmsHelper` `content://mms` queries with column/sort-order fallback (no `m_type` allowlist filtering), treated non-outgoing `msg_box` values (`!= SENT/DRAFTS/OUTBOX/FAILED`) as incoming, added `date_sent` fallback and UTF-8 `sub_cs = 106` subject decoding, added multi-tier `thread_id` sender resolution (`content://mms-sms/conversations?simple=true`, `canonical-addresses`, sibling `content://sms`, RBM metadata), and normalized `rbm:` / `bot:` handles.
  - Added `@Serializable` RBM models and 100%-offline JSON/FT-HTTP/HTML parsers (`parseRbmPayload`, `parseGsmaFtHttpXml`, `stripHtmlOffline`) in `RcsInteropCodec`, automatic re-sync/healing of incomplete `systemMmsId` rows (`SmsDao.getIncompleteSystemMmsRows`), campaign `PROMOTIONAL` signals, inline `show_read_threads_footer_button` in `MessagesScreen`, horizontal `RbmRichCardCarousel` UI and `"This is an RCS for Business chat."` banner in `ThreadDetailScreen`, lifecycle-bound `Telephony.MmsSms.CONTENT_URI` `ContentObserver` in `MainActivity`, and the `rbm_burger_king_carousel` offline simulator scenario.

- **Comprehensive Bug-Hunt Hardening, TRAI/RCS/MMS Simulators & Action Fixes (`v1.0.9`):**
  - Hardened `MmsPduCodec` binary MMS PDU, UTF-16, RFC 2047, and SMIL handling alongside `MmsWapPushReceiver` offline-mode invariants; fixed `_` TRAI suffix parsing, mixed separators, `127xxx`, and unsaved-phone OTP categorization across `PhoneAndSenderNormalizer`, `OtpDetector`, and `SmsCategorizationPipeline`.
  - Improved `RcsInteropCodec` handle detection and silent reaction folding, escaped SQLite `LIKE` wildcards and prevented thread sort overflow in `SmsDao`, added orphan reaction/attachment/notification cleanup on delete plus blank-MMS forwarding and last-message auto-back behavior, hardened `FileProvider` sanitization and `@Serializable` R8 ProGuard rules, and added offline `tools/trai_message_simulator.py` and `TraiMessageSimulator.kt`.

- **Mark All as Read, Show Unread Sync & Multi-Viewport UI Polish (`v1.0.8`):**
  - Aligned `SmsDao` unread queries (`getUnreadSystemIdsInActiveCategory`, `getUnreadSystemMmsIdsInActiveCategory`, `getUnreadThreadKeysInActiveCategory`, and `markAllReadInActiveCategory`) with `isIncoming = 1 AND isHiddenReaction = 0`, excluded archived threads from `searchActiveThreads`, cancelled active thread notifications inside `SmsRepository.markThreadAsRead`, and added generation-guarded synchronous optimistic per-category `Show unread` state in `MainViewModel`.
  - Stacked the **Show unread** title and `Unread only (N)` / `All (N)` summary vertically with a tinted icon container, wrapped `ThreadRowItem` badges/OTP chips and `ThreadDetailScreen` metadata/actions in `FlowRow`, capped tablet conversation bubbles via `BoxWithConstraints`, prevented `ComposeSmsScreen` counter/`Send MMS` collisions, replaced overlapping snackbars immediately, made empty states/sheets/dialogs scrollable with FAB clearance, added `ArchiveScreen` multi-select `BackHandler`, and consumed `safeDrawing` window insets for tablet `NavigationRail` layouts.

- **Guaranteed Eventual Categorization & `Other` Fallback Across SMS, MMS, and RCS (`v1.0.7`):**
  - Unwraps RCS IMS/SIP/tel URIs (`tel:`, `sip:`, `@ims...`, `/TYPE=PLMN`) and cleans RBM agent domains (`@rbm.goog`) before categorizing so personal/unsaved RCS handles route cleanly to **Personal** or **Unknown** and uncategorizable RCS Business/MMS/SMS messages deterministically fall back into **Other**.
  - Supports underscore/short TRAI DLT suffixes (`VM_HDFCBK_T`, `SBI_P`, `VM-HDFCBK-T@rbm.goog`) alongside `-P`/`-S`/`-T`/`-G` and `127xxx`.
  - Automatically upgrades temporary **Other** `PENDING_DOWNLOAD` MMS placeholders once downloaded (`M-Retrieve.conf` or `Telephony.Mms` sync) and upgrades previously **Unknown** senders to **Personal** when saved into device Contacts, while preserving Group MMS/RCS in **Personal** across full re-categorization.

### Previous Highlights (v1.0.6, v1.0.5, v1.0.4, v1.0.3, v1.0.2 & v1.0.1)

- **Real Carrier MMS Send & Receive (Zero `INTERNET` Permissions):**
  - Added full OS-brokered `SmsManager` multimedia messaging (`sendMultimediaMessage` / `downloadMultimediaMessage`), a pure-Kotlin binary MMS PDU encoder/decoder (`M-Send.req`, `M-Notification.ind`, `M-Retrieve.conf`, `M-Delivery.ind`, `M-Read-Orig.ind`, SMIL multipart payloads), non-exported `FileProvider` staging, `MmsWapPushReceiver` auto/manual download handling, `Telephony.Mms` sync, group MMS recipients, optional MMS subjects, and non-destructive SQLCipher Room `MIGRATION_1_2` (`v1 -> v2`).
- **Google Messages-Style RCS Rich Messaging UX & Interoperability:**
  - Added emoji tapback reactions (`👍`, `❤️`, `😂`, `😮`, `😢`, `😡`) with Google Messages fallback text encoding/parsing (`Liked “…”`, `Loved “…”`, `Laughed at “…”`, `Reacted … to “…”`), inline quoted message replies, real `Sending…` / `Sent` / `Delivered` / `Read` / `Failed` status indicators via immutable `PendingIntent` delivery callbacks, rich media/audio/file/vCard/offline-location attachments, RCS history import, and Tink-encrypted **RCS & Multimedia Messaging (MMS)** settings toggles.
- **Automatic Default SMS App Check & Chooser Popup on Every Launch:**
  - Checks `isDefaultSmsApp()` on cold start and foreground return (`onStop -> onStart`, respecting `AppLockGateScreen` when enabled) and automatically pops up the system Default SMS chooser (`RoleManager.ROLE_SMS` with `ACTION_CHANGE_DEFAULT` fallback), guarded against `onPause -> onResume` dismissal relaunch loops.

### Previous Highlights (v1.0.5, v1.0.4, v1.0.3, v1.0.2 & v1.0.1)

- **Unrestricted Screenshot Support (`v1.0.5`):**
  - Removed `WindowManager.LayoutParams.FLAG_SECURE` restrictions so you can freely capture screenshots of any screen, category tab, conversation thread, bottom sheet, dropdown menu, or dialog across TRAISms on both physical devices and emulators.
  - Seamlessly migrates existing encrypted `traisms_secure_settings.pb` Tink DataStore installations so upgrading from earlier releases immediately unlocks screenshots without losing any preferences or messages.
- **All Security-Hardened Protections Preserved Intact:**
  - Keeps 100% offline manifest network stripping (`INTERNET` and `ACCESS_NETWORK_STATE` removed), 256-bit SQLCipher database encryption, Google Tink Android Hardware Keystore key wrapping, PBKDF2-HMAC-SHA256 (`600,000` iterations) + AES-256-GCM `.trai` backups, Biometric / Device PIN **App Lock**, lockscreen notification privacy & App Lock OTP redaction, and Android 13+ sensitive OTP clipboard masking completely untouched.

### Previous Highlights (v1.0.4, v1.0.3, v1.0.2 & v1.0.1)

- **Cleaner Horizontal "Show Unread" Strip (`v1.0.4`):**
  - Removed the inline **Mark all as read** button from the horizontal per-category filter strip (`category_unread_filter_bar`) so the strip houses **only** the **Show unread** toggle, crisp single-line `Unread only (N)` / `All (N)` summary, and Material 3 switch without text crowding or touch-target interference on narrow screens.
- **Exclusive 3-Dot (`⋮`) Overflow Menu "Mark All as Read in [Category]":**
  - Kept per-category **Mark all as read in [Category]** exclusively inside the inbox **⋮** overflow menu (automatically enabled when `unreadCount > 0` and disabled when a tab has zero unread messages), surgically marking only active messages in the selected tab as read across SQLCipher Room and `Telephony.Sms` while dismissing their notifications and leaving all 7 other tabs and Archive untouched.

### Previous Highlights (v1.0.3, v1.0.2 & v1.0.1)

- **Independently Configurable Left & Right Swipe Gestures (`v1.0.3`):**
  - Both **Left Swipe** (`EndToStart`) and **Right Swipe** (`StartToEnd`) conversation motions across **Inbox** and **Archive** can be independently configured to any of the 3 swipe actions under **Settings → Swipe Gestures & Archive**: **Archive** (or **Unarchive** in Archive, with **Undo**), **Delete**, or **Assign Category** (`MoveSenderCategoryBottomSheet`).
  - Persists `leftSwipeAction` (default: **Archive**) and `rightSwipeAction` (default: **Assign Category**) independently in Tink-encrypted DataStore (`AppSettings`), supporting all $3 \times 3 = 9$ combinations with dynamic live updates and contextual color-coded swipe backgrounds.
- **Per-Category "Mark All as Read" (`v1.0.3`, refined to `⋮` menu in `v1.0.4`):**
  - Surgically marks **only** active (unarchived) unread messages in the selected category tab as read via **Mark all as read in [Category]** in the inbox **⋮** overflow menu (`isRead = true` in SQLCipher Room and `READ = 1` in Android's `Telephony.Sms` provider when TRAISms is the Default SMS app, while dismissing active notifications for those conversations) — leaving all 7 other category tabs and archived conversations completely untouched.
- **Automatic Mark-as-Read for New Promotional Messages:**
  - Newly received and post-setup delta-synced messages classified into the **Promotional** tab (`outcome.category == SmsCategory.PROMOTIONAL` — via TRAI `-P` headers, local ML promotional detection, or custom Promotional sender rules) are automatically marked as read (`isRead = true` in SQLCipher Room and `READ = 1` in Android's `Telephony.Sms` provider when TRAISms is the Default SMS app) so promotional clutter never inflates unread counts.
  - Strictly and exclusively scoped to **Promotional** — incoming messages across all 7 other categories (**Personal**, **Transactional**, **Service**, **OTP** including OTPs sent from `-P` headers, **Government**, **Unknown**, and **Other**) remain unread until opened, and initial device inbox imports preserve existing read/unread history.
- **Per-Category "Show Unread" Toggle (Default: Unread Only):**
  - Added an independent **Show unread** Material 3 filter bar at the top of every category tab (**Personal**, **Transactional**, **Service**, **OTP**, **Promotional**, **Government**, **Unknown**, and **Other**), defaulting to **Unread Only** (`ON`) so each tab highlights unread incoming messages by default while displaying live `Unread only (N)` / `All (N)` counts.
  - Persists each category's toggle state independently in Tink-encrypted DataStore (`AppSettings.categoryShowUnreadOnly`) — toggling **Show unread** off on **Personal** reveals all read **Personal** conversations without affecting **Transactional**, **OTP**, or any other tab, and includes a one-tap **Show all [Category] messages** button whenever a tab has zero unread messages but existing read history.
- **OTP Auto-Delete (`Off`, `1`, `3`, `7`, `15`, `30` Days) & In-Tab Auto-Delete Bar:**
  - Added configurable **OTP Auto-Delete** (`Off` [Default], `1`, `3`, `7`, `15`, or `30` Days) directly inside an in-tab quick-preset bar at the top of the **OTP** tab (alongside a matching quick-preset bar on the **Promotional** tab) as well as under **Settings → OTP Auto-Delete**.
  - Powered by a periodic 12-hour offline `OtpCleanupWorker` (`WorkManager` with `NetworkType.NOT_REQUIRED`) plus immediate purge on preset selection, surgically restricted to unarchived **OTP** messages in both SQLCipher Room and the system `Telephony.Sms` provider — never touching **Personal**, **Transactional**, **Service**, **Promotional**, **Government**, **Unknown**, **Other**, or **Archived** messages.
- **4-Button OTP Custom `RemoteViews` Notifications:** Unlocked OTP alerts use `NotificationCompat.DecoratedCustomViewStyle` with custom collapsed, expanded, and heads-up `RemoteViews` (`Copy OTP`, `Archive`, `Assign Category`, `Delete`), overcoming Android SystemUI's 3-action cap cleanly without duplicate standard notification actions.
- **3-Button Standard Actions & App Lock Redaction:** Non-OTP and App-Locked notifications provide 3 standard actions (`Archive`, `Assign Category`, `Delete`). When **App Lock** is enabled, sender and OTP/message previews are fully redacted and `Copy OTP` is omitted so verification codes cannot be exfiltrated while locked.
- **Clipboard Privacy, Background Actions & Trampoline-Compliant Category Routing:**
  - `Copy OTP` sets `ClipDescription.EXTRA_IS_SENSITIVE` on Android 13+ (API 33+) to mask OTPs in system clipboard overlays (with a toast confirmation on Android 7–12).
  - `Archive` and `Delete` execute asynchronously in the background via non-exported `SmsNotificationActionReceiver` (`goAsync()`) and immediately dismiss the active notification.
  - `Assign Category` launches `MainActivity` directly via `PendingIntent.getActivity` (Android 12+ / `targetSdk 36` notification-trampoline compliant) to open `MoveSenderCategoryBottomSheet` — strictly gated behind `AppLockGateScreen` when App Lock is enabled.
- **Long-Press SMS Copy & Forward:** Long-pressing any message bubble in an open conversation (`ThreadDetailScreen`) triggers haptic feedback and opens a Material 3 **Message Options** sheet with **Copy** (copies full SMS text to the clipboard with snackbar confirmation) and **Forward** (pre-fills the message body in **New Message** so you can pick a contact or enter a number), while preserving one-tap **Copy OTP** chips inside OTP bubbles.
- **Customizable SMS Font Size (`Default`, `Large`, `Larger`) & Bold Text:** Added **Settings → SMS Text Appearance** with `Default` (`15sp` / `14sp`), `Large` (`18sp` / `16.5sp`), and `Larger` (`21sp` / `19sp`) font size presets, a **Bold SMS text** toggle, and a live sample preview — persisted in Tink-encrypted DataStore and applied across open conversation bubbles, reply/compose inputs, and inbox/archive previews.
- **Expanded Robolectric 4.16.1 Verification Suite:** Added `IndependentSwipeActionsRobolectricTest`, `OtpAutoDeleteRobolectricTest`, and `SmsNotificationActionsRobolectricTest` covering independent Left/Right swipe configurations across all 9 action pairs in Inbox and Archive, surgical OTP auto-cleanup safety across all 8 categories and archived OTPs, in-tab and Settings preset bars, 4-button OTP custom views, 3-button non-OTP and App-Locked redaction, negative `hashCode()` thread notification cancellation, sensitive clipboard flags, background archive/delete database updates, and `MainActivity` `MoveSenderCategoryBottomSheet` + App Lock gating flows.
- **New Message Keyboard Inset Fix & Smarter Contact Search (`v1.0.2`):** Eliminated double-applied `WindowInsets.ime` and `statusBars` insets across `MainActivity`, `ComposeSmsScreen`, and `ThreadDetailScreen` on Pixel / Android 15–16, and added digit-normalized formatted phone matching in `ContactLookupCache`, recipient clear/auto-focus UX, and direct-send rows for unsaved numbers.
- **Pixel / Android 15+ Restricted Settings Recovery & Unified Versioning (`v1.0.1`):** Added built-in detection and one-tap **Open App Info** / **Open Default Apps** recovery shortcuts when Android blocks Default SMS role assignment on sideloaded APKs, alongside centralized `version.properties` versioning across Gradle, **Settings → About TRAISms**, APK filenames, and GitHub Releases.

---

## Core Highlights

### 1. 100% Offline Privacy Guarantee
- Explicitly strips `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE` via `tools:node="remove"` in `AndroidManifest.xml`.
- Blocks unencrypted OS cloud backups and ADB device-transfer extraction (`android:allowBackup="false"`, `android:fullBackupContent="false"`, hardened `data_extraction_rules.xml`).
- Zero telemetry, zero analytics SDKs, and zero sensitive Logcat output.

### 2. Exhaustive 8-Category Inbox (TRAI DLT + Multi-Country Local ML)
Every incoming and imported SMS is evaluated completely offline in strict waterfall order:
- **Layer 0 — Custom Sender Rules:** Instant routing for senders you manually assign via **Move Sender Category** (configurable on Left or Right Swipe, or from conversations and notifications).
- **Layer 1A — Contacts vs. Raw Numbers:** Saved contacts route to **Personal**; unsaved full 7–15 digit phone numbers without alphanumeric headers route strictly to **Unknown**.
- **Layer 1B — High-Precision OTP Fast-Path:** Extracts 4–8 character verification codes (excluding currency amounts) with priority over `-T`/`-S` headers and surfaces a one-tap **Copy OTP** chip.
- **Layer 1C — India TRAI DLT Header Rules:** Parses `-P` (**Promotional**), `-S` (**Service**), `-T` (**Transactional**), `-G` (**Government**), and `127xxx` consent shortcodes.
- **Layer 2 & 3 — Local ML Classifier & Thresholding:** Runs LiteRT INT8 (`universal_en_sms_int8.tflite`) / calibrated `EmbeddedKotlinSmsModel` with regional priors for **India (`IN`)**, **United States (`US`)**, **United Kingdom (`GB`)**, **Canada (`CA`)**, **Ireland & Europe (`EU_EN`)**, and **Universal English (`GLOBAL_EN`)**. Predictions below `0.60` confidence route safely to **Other**.

### 3. Fast Material 3 Light UI & Smart Controls
- **Strict High-Contrast Light Mode:** Crisp `Plus Jakarta Sans` + `JetBrains Mono` typography and indexed Room queries for instant scrolling.
- **Per-Tab Unread Filter & Overflow Mark All as Read:** Horizontal filter strip housing exclusively the independent **Show unread** toggle across all 8 tabs (enabled by default and backed by Tink-encrypted DataStore preferences, with one-tap read-history expansion), while **Mark all as read in [Tab]** lives exclusively in the **⋮** overflow menu — strictly isolated to active messages in the current category.
- **Independently Configurable Swipe Gestures:** Configure **Left Swipe** and **Right Swipe** independently across **Inbox** and **Archive** to **Archive**/**Unarchive** (with Undo), **Delete**, or **Assign Category** (opening **Move Sender Category** to save permanent sender rules).
- **Targeted Promotional & OTP Auto-Delete:** Independent periodic 12-hour offline `WorkManager` cleanup schedules strictly restricted to unarchived **Promotional** (`7` days default) and unarchived **OTP** (`Off` default) messages (`Off`, `1`, `3`, `7`, `15`, or `30` days), configurable directly from in-tab preset bars and **Settings**.
- **Bulk Hygiene:** Per-tab *Mark all as read in [Tab]* and *Delete all in [Tab]* actions, plus two-step *Delete All Messages in App* guarded by `DELETE` confirmation.

### 4. Hardware-Backed Encryption & Google Drive SAF Backup
- **Database at Rest:** Encrypted with 256-bit **SQLCipher** (`net.zetetic:sqlcipher-android`) using a random 32-byte key wrapped by **Google Tink** (`AndroidKeysetManager` AES-256-GCM in Android Hardware Keystore).
- **Preferences at Rest:** Encrypted Jetpack DataStore via Tink AEAD serializer (zero deprecated `EncryptedSharedPreferences`).
- **Offline-Safe Google Drive Backup:** Uses Android's Storage Access Framework (`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`) to write GZIP + `AES/GCM/NoPadding` (`PBKDF2WithHmacSHA256`, 600,000 iterations) `.trai` archives directly through the Google Drive app without network permissions in TRAISms.
- **Runtime Protections:** Optional `BiometricPrompt` / Device PIN App Lock (`AppLockGateScreen`), lockscreen notification redaction, and Android 13+ sensitive clipboard masking while allowing screenshots across the app.

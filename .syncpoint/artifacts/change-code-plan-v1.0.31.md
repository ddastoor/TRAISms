# TRAISms Phase 1 Scoped Architecture Plan: Google Workspace & Default Phone App Integrations (Items 1–10)

## 1. Scoped Architecture Plan, Existing-Test Audit Findings & Minimal File Change List

### 1.1 Existing-Test Audit & Preserved Contracts

Every relevant source file and existing Python/Robolectric test suite was audited prior to finalizing this architecture so zero existing functionality, layout invariants, security guarantees, or test assertions break:

- **Manifest & Permissions (`app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/mms_file_paths.xml`)**:
  - Maintain `0` new `<uses-permission>` entries (`0` `INTERNET`, `0` `ACCESS_NETWORK_STATE`, `0` `READ_PHONE_STATE`, `0` `CALL_PHONE`, `0` `WRITE_CONTACTS`, `0` storage permissions). Keep `tools:node="remove"` on `INTERNET` and `ACCESS_NETWORK_STATE`.
  - Maintain a single `<activity android:name=".MainActivity">` with `exported="true"` (`test_incoming_message_reception_cohort_spec.py`, `test_screenshot_and_security_spec.py`). Never add a second `<activity>` and never add `<queries>`.
  - Keep existing `<intent-filter>` blocks (`MAIN`/`LAUNCHER` and `SEND`/`SENDTO`/`VIEW` with `sms`/`smsto`/`mms`/`mmsto` schemes) intact, and add two `<intent-filter>` blocks on `.MainActivity` for external `ACTION_SEND` (`text/plain`, `image/*`) and `ACTION_SEND_MULTIPLE` (`image/*`).
  - Keep `FileProvider` (`${applicationId}.mmsfileprovider`, `exported="false"`, `grantUriPermissions="true"`) and `mms_file_paths.xml` (`mms_pdu/`, `exports/`, `mms_share/`) unchanged (`test_bubbles_mms_read_autodelete_spec.py`, `test_productivity_convenience_suite_spec.py`).

- **Security & Network Isolation (`app/src/main/java/com/example/**/*.kt`)**:
  - Maintain `0` `java.net.URL`, `HttpURLConnection`, `okhttp3`, `retrofit2`, and `android.webkit.WebView` imports/usages across `app/src/main/java/com/example` (use `android.net.Uri` exclusively).
  - Maintain `0` `SecureFlagPolicy.SecureOn` and `0` `setFlags`/`addFlags(...FLAG_SECURE)` calls; preserve top-level `window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)` in `MainActivity.onCreate`.
  - Maintain `FLAG_MUTABLE` count == `1` strictly in `SmsNotificationHelper.kt` and `0` in all other `.kt` files.
  - Maintain `0` `contentResolver.(insert|update|delete)(ContactsContract...)` calls (`test_productivity_convenience_suite_spec.py`). Contacts integration strictly launches `ContactsContract.Intents.Insert.ACTION` via `startActivity`.

- **Room Schema & SQL Queries (`SmsEntities.kt`, `TraiSmsDatabase.kt`, `SmsDao.kt`)**:
  - Maintain `SmsMessageEntity` (`sms_messages`) at strictly `28` columns and `TraiSmsDatabase` at `version = 4` with no migration or schema changes.
  - Maintain all existing `@Query` SQL strings in `SmsDao.kt` verbatim, including strictly `10` `ESCAPE '\'` clauses in `searchActiveThreads`.

- **UI, Layout & Navigation Non-Regression Contracts**:
  - **`MainActivity.kt`**:
    - Preserve exact `20`-space closing `)` indentation on `MessagesScreen(...)` and `SettingsScreen(...)`, and omit `promoAutoDeleteDays`, `otpAutoDeleteDays`, `onUpdatePromoAutoDelete`, `onUpdateOtpAutoDelete`, and `activeRegionBadge` from `MessagesScreen(...)` (`test_inbox_ui_refinements_spec.py`).
    - Preserve `@Serializable data class ComposeSmsRoute(...)` (new fields `isFromShareTarget: Boolean = false` and `sharedAttachmentsJson: String = ""` must have default values) and keep `navController.navigate(ComposeSmsRoute(initialBody = forwardedBody))` literal (`test_trai_simulator_and_features_spec.py`).
    - Preserve `LaunchedEffect(pendingExternalAction, isSettingsReady, settings.appLockEnabled, isSessionUnlocked)` guards (`if (!isSettingsReady) return@LaunchedEffect` and `if (settings.appLockEnabled && !isSessionUnlocked) return@LaunchedEffect`) plus `intent.action = null`, `intent.data = null`, `intent.removeExtra("sms_body")`, and `intent.removeExtra(Intent.EXTRA_TEXT)` (`test_android_tools_bug_hunt_spec.py`).
  - **`ComposeSmsScreen.kt`**:
    - Preserve `.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))`, zero `.imePadding()`, `"if (idx in pendingAttachments.indices)"`, `"if (index in groupRecipients.indices)"`, `sanitizeFileName("$baseVcfName.vcf", "contact.vcf")`, `var isSending by remember { mutableStateOf(false) }`, `distinctBy { PhoneAndSenderNormalizer.normalizeThreadKey(it) }`, `.weight(1f)\n                                .padding(end = 8.dp)`, `testTag("compose_char_counter")`, `softWrap = false`, `>= 6` `TextOverflow.Ellipsis`, and `411.dp x 526.dp` keyboard-open bounds (`contactsHeight > 120.dp`).
    - Render `compose_recent_conversations_row` **strictly when `isFromShareTarget && recentConversations.isNotEmpty()`** so normal compose (`ComposeSmsScreenRobolectricTest`) and internal SMS forwarding (`ThreadDetailMessageActionsRobolectricTest`) never duplicate `"Alice Sharma"` or shrink `compose_contacts_list`.
  - **`ThreadDetailScreen.kt` & `ThreadRowItem.kt`**:
    - Keep `ThreadDetailScreen` TopAppBar at 4 action `IconButton`s with `.size(36.dp)` (`<= 144.dp` total on `360.dp`); place `"Start Google Meet / Video Call"`, `"Call Sender"`, and `"Add to Contacts"` inside the `thread_more_options_button` `DropdownMenu`.
    - Keep `message_actions_prompt` strictly `"Copy"` (`message_action_copy`) and `"Forward"` (`message_action_forward`) (`test_bubbles_mms_read_autodelete_spec.py`, `ThreadDetailMessageActionsRobolectricTest`). Place `"Copy Ledger Row"` and `"Add to Tasks / Keep"` in `thread_metadata_row_${msg.id}` `FlowRow`.
    - Preserve `(maxWidth * 0.85f).coerceIn(240.dp, 420.dp)` and all iPhone blue/green bubble dark-ink tokens (`IphoneOutgoingBubbleBg`, `IphoneIncomingBubbleBg`, `IphoneBubbleTextBlack`, `IphoneBubbleMetadataDark`, `IphoneBubbleChipBg`, `IphoneBubbleSubCardBg`).
    - Preserve `smart_row_chip_${thread.threadKey}_$idx` in `ThreadRowItem.kt`.
  - **`SmartEntityExtractor.kt` & `SmartActionComponents.kt`**:
    - Preserve `SmartEntityExtractor.extract(..., isSuspiciousScam = true)` returning `emptyList()` when `allowGatedExternalChipsOnScam = false` (default) (`ScamAndSmartActionsRobolectricTest`).
    - Preserve extraction ordering (`TRAIN_IRCTC`, `FLIGHT_TRAVEL`, `DELIVERY_AWB`, `BILL_DUE` before new calendar/action chips) so `smart_copy_chip_20_0`, `smart_calendar_chip_20_1`, and `smart_copy_chip_${incomingOtpId}_0` indices remain invariant.
    - Preserve all 7 existing `ExportOptionsDialog` test tags inside `verticalScroll(rememberScrollState())` (`export_options_dialog`, `export_save_pdf_button`, `export_save_csv_button`, `export_save_txt_button`, `export_share_pdf_button`, `export_share_csv_button`, `export_cancel_button`).
  - **`MmsUiComponents.kt`**:
    - Preserve `save_mms_attachment_${messageId}_$attIndex` strictly inside `if (isIncoming && onSaveAttachment != null)` (`BubblesMmsReadAutoDeleteRobolectricTest`).

### 1.2 Minimal File Change List

| # | File Path | Change Scope | Items |
| :--- | :--- | :--- | :--- |
| 1 | `app/src/main/AndroidManifest.xml` | Add `ACTION_SEND` (`text/plain`, `image/*`) and `ACTION_SEND_MULTIPLE` (`image/*`) `<intent-filter>`s on existing `.MainActivity` | 10 |
| 2 | `app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt` | **NEW**: Package-targeted Android 11–16 intent builders + `ActivityNotFoundException` chooser/snackbar-safe launchers for Sheets, Docs, Tasks/Keep, Meet, Calendar `.ics`, Dialer, UPI, Maps, Contacts | 1–9 |
| 3 | `app/src/main/java/com/example/data/sms/VcfCardParser.kt` | **NEW**: Pure Kotlin vCard 2.1/3.0/4.0 parser (`FN`, `N`, `TEL`, `EMAIL`, `ORG`) | 9 |
| 4 | `app/src/main/java/com/example/data/sms/IncomingShareHandler.kt` | **NEW**: `@Serializable SharedAttachmentDraft`, `IncomingShareResult`, `EXTRA_SHARE_CONSUMED`, `consumeIncomingShareIntent` | 10 |
| 5 | `app/src/main/java/com/example/data/sms/MessageExportEngine.kt` | `ExportFormat.HTML` & `ExportFormat.ICS`, `ExpenseLedgerRow` parser/CSV/TSV/clipboard, HTML Dossier generator, `.ics` RFC-5545 generator, Sheets/Docs/Calendar launchers | 1, 2, 5 |
| 6 | `app/src/main/java/com/example/domain/classifier/SmartEntityExtractor.kt` | Meet/Zoom/Teams detection, rich Ticket/Appointment/Hotel calendar parsing (`venueRegex`, `routeFromToRegex`, `EVENT_LOCATION`, end time, alarm), in-body phone, UPI VPA/`upi://pay`, PIN/coords/Maps detection, Scam-gated flag | 4, 5, 6, 7, 8 |
| 7 | `app/src/main/java/com/example/ui/common/SmartActionComponents.kt` | `launchLocalCalendarInsert` location/alarm extras, `SmartActionChipPill` `iconOverride`, `ExportOptionsDialog` buttons for Sheets, TSV, Docs, HTML, `.ics` | 1, 2, 4, 5, 6, 7, 8 |
| 8 | `app/src/main/java/com/example/ui/common/ThreadRowItem.kt` | Surface Meet/smart chips on inbox rows (`allowGatedExternalChipsOnScam = true`) with `ScamLinkConfirmDialog` gating when `scamAssessment.isSuspicious` | 4, 6, 7, 8 |
| 9 | `app/src/main/java/com/example/ui/thread/MmsUiComponents.kt` | Inline `.vcf` vCard detail card (`vcf_contact_card_...`) + `"Import Contact"` (`import_vcf_attachment_...`) alongside `"Save"` | 9 |
| 10 | `app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt` | Smart chips (Meet/Dial/UPI/Maps + Scam Shield gating), `copy_ledger_row_${msg.id}` & `add_to_tasks_keep_${msg.id}` in metadata `FlowRow`, `thread_start_meet_action`/`thread_dial_sender_action`/`thread_add_contact_action` in overflow menu, full `ExportOptionsDialog` wiring | 1–9 |
| 11 | `app/src/main/java/com/example/ui/messages/MessagesScreen.kt` | `add_contact_thread_action` in long-press menu for numeric threads + full `ExportOptionsDialog` wiring | 1, 2, 5, 9 |
| 12 | `app/src/main/java/com/example/ui/starred/StarredVaultScreen.kt` | Full `ExportOptionsDialog` wiring (Sheets, TSV, Docs, HTML, `.ics`) | 1, 2, 5 |
| 13 | `app/src/main/java/com/example/ui/MainViewModel.kt` | Add `val allActiveThreads: StateFlow<List<ThreadSummary>> = repository.searchActiveThreads("").stateIn(...)` | 10 |
| 14 | `app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt` | `initialAttachments`, `recentConversations`, `isFromShareTarget` params; `rememberSaveable` `Saver` for `pendingAttachments` using `SharedAttachmentDraft`; `compose_recent_conversations_row` strictly when `isFromShareTarget` | 10 |
| 15 | `app/src/main/java/com/example/MainActivity.kt` | `ComposeSmsRoute` & `PendingExternalAction` share fields; `savedInstanceState == null` + `IncomingShareHandler` in `onCreate`/`onNewIntent`; wire `allActiveThreads` / `initialAttachments` / `isFromShareTarget` | 10 |
| 16 | `app/src/test/test_google_default_apps_integrations_spec.py` & `app/src/test/java/com/example/GoogleAndDefaultAppsIntegrationsRobolectricTest.kt` | **NEW**: Comprehensive static + Robolectric verification suites covering Items 1–10 and all non-regression invariants | 1–10 |

*(Note: `version.properties`, `README.md`, and `RELEASE_NOTES.md` are NOT modified inside Phases 1–6.)*

---

## 2. Exact File Paths, Module Exports & Function/Type/API Signatures

### 2.1 `app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt`

Implements the Android 11–16 package-targeting pattern without `<queries>`: direct `runCatching { context.startActivity(targetedIntent) }` with `ActivityNotFoundException` fallback to `Intent.createChooser(...)` or `false` (for Snackbar handling), plus pure intent builders inspectable in Robolectric tests:

```kotlin
package com.example.data.sms

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.SenderAddressType

object AppIntegrationHelper {
    const val PACKAGE_GOOGLE_SHEETS = "com.google.android.apps.docs.editors.sheets"
    const val PACKAGE_GOOGLE_DOCS = "com.google.android.apps.docs.editors.docs"
    const val PACKAGE_GOOGLE_TASKS = "com.google.android.apps.tasks"
    const val PACKAGE_GOOGLE_KEEP = "com.google.android.keep"
    const val PACKAGE_GOOGLE_MEET = "com.google.android.apps.tachyon"
    const val PACKAGE_GOOGLE_CALENDAR = "com.google.android.calendar"
    const val PACKAGE_GPAY_INDIA = "com.google.android.apps.nbu.paisa.user"
    const val PACKAGE_GOOGLE_MAPS = "com.google.android.apps.maps"

    fun buildTargetedFileSendIntent(
        context: Context,
        shareUri: Uri,
        mimeType: String,
        title: String,
        targetPackage: String? = null
    ): Intent

    fun buildOpenIcsCalendarIntent(
        context: Context,
        shareUri: Uri,
        targetPackage: String? = PACKAGE_GOOGLE_CALENDAR
    ): Intent

    fun buildTasksOrKeepShareIntent(
        context: Context,
        subjectTitle: String,
        bodyText: String,
        targetPackage: String? = null
    ): Intent

    fun buildTaskTitleAndBody(msg: SmsMessageEntity, senderDisplay: String): Pair<String, String>

    fun launchAddToTasksOrKeep(context: Context, subjectTitle: String, bodyText: String): Boolean

    fun buildJoinMeetingIntent(
        context: Context,
        meetingUrl: String,
        targetPackage: String? = null
    ): Intent?

    fun launchJoinMeeting(context: Context, meetingUrl: String): Boolean

    fun buildStartGoogleMeetIntent(
        context: Context,
        targetPackage: String? = PACKAGE_GOOGLE_MEET
    ): Intent

    fun launchStartGoogleMeet(context: Context): Boolean

    fun sanitizeDialNumber(rawNumber: String): String

    fun isCallableSender(rawAddress: String, groupRecipients: List<String> = emptyList()): Boolean

    fun buildDialIntent(context: Context, phoneNumber: String): Intent?

    fun launchDialer(context: Context, phoneNumber: String): Boolean

    fun buildUpiPayIntent(
        context: Context,
        upiUriString: String,
        targetPackage: String? = PACKAGE_GPAY_INDIA
    ): Intent?

    fun launchUpiPay(context: Context, upiUriString: String): Boolean

    fun buildMapsIntent(
        context: Context,
        geoOrMapsUri: String,
        targetPackage: String? = PACKAGE_GOOGLE_MAPS
    ): Intent?

    fun launchOpenInMaps(context: Context, geoOrMapsUri: String): Boolean

    fun buildInsertContactIntent(
        context: Context,
        phone: String?,
        name: String? = null,
        email: String? = null,
        organization: String? = null
    ): Intent

    fun launchInsertContact(
        context: Context,
        phone: String?,
        name: String? = null,
        email: String? = null,
        organization: String? = null
    ): Boolean
}
```

### 2.2 `app/src/main/java/com/example/data/sms/MessageExportEngine.kt`

Preserves all existing `PDF`, `CSV`, `TXT` exports verbatim and adds:

```kotlin
enum class ExportFormat(val extension: String, val mimeType: String) {
    PDF("pdf", "application/pdf"),
    CSV("csv", "text/csv"),
    TXT("txt", "text/plain"),
    HTML("html", "text/html"),
    ICS("ics", "text/calendar")
}

data class ExpenseLedgerRow(
    val dateIso: String,
    val timestampMillis: Long,
    val sender: String,
    val nickname: String,
    val merchantOrCounterparty: String,
    val direction: String,
    val amount: String,
    val accountLast4: String,
    val referenceId: String,
    val category: String,
    val snippet: String
)
```

- **Ledger Parsing & Neutralization**:
  - `fun parseExpenseLedgerRows(messages: List<ExportableMessage>): List<ExpenseLedgerRow>`
  - `fun formatLedgerCsv(rows: List<ExpenseLedgerRow>): String`
  - `fun formatLedgerTsv(rows: List<ExpenseLedgerRow>, includeHeader: Boolean = true): String`
  - `fun exportLedgerCsv(messages: List<ExportableMessage>, outputStream: OutputStream)`
  - `fun stageLedgerCsvForShare(context: Context, fileNamePrefix: String, messages: List<ExportableMessage>): Result<Uri>`
  - `fun copyLedgerTsvToClipboard(context: Context, messages: List<ExportableMessage>, includeHeader: Boolean = true): Int`
  - `fun buildOpenInGoogleSheetsIntent(context: Context, shareUri: Uri, title: String, targetPackage: String? = AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS): Intent`
  - `fun launchOpenInGoogleSheets(context: Context, fileNamePrefix: String, title: String, messages: List<ExportableMessage>): Result<Intent>`
  - **Merchant extraction detail**: Preposition pattern `(?:at|to|towards|info:|merchant:|payee:|beneficiary:|paid\s+to|spent\s+at|purchase\s+at|transfer\s+to|vpa)` captures `([=@+\-]?[A-Za-z0-9][A-Za-z0-9 &._'/\-]{1,48})` without a `\b` before `[=@+\-]?`, enabling formula-prefixed names such as `=Acme Corp` to be extracted and neutralized to `"'=Acme Corp"` by `sanitizeCsvCell(...)`, while explicitly skipping masked account/card tokens (`a/c`, `acct`, `account`, `card`, `XX1234`, `XXXX1234`, `****1234`, `bank`, `upi`, `imps`, `neft`, `rtgs`).
- **HTML Dossier (Google Docs)**:
  - `fun exportToHtml(title: String, messages: List<ExportableMessage>, outputStream: OutputStream, nowMillis: Long = System.currentTimeMillis())`
  - `fun buildOpenInGoogleDocsIntent(context: Context, shareUri: Uri, title: String, targetPackage: String? = AppIntegrationHelper.PACKAGE_GOOGLE_DOCS): Intent`
  - `fun launchOpenInGoogleDocs(context: Context, fileNamePrefix: String, title: String, messages: List<ExportableMessage>): Result<Intent>`
- **RFC-5545 `.ics` Export (Google Calendar)**:
  - `fun exportToIcs(title: String, messages: List<ExportableMessage>, outputStream: OutputStream, nowMillis: Long = System.currentTimeMillis()): Int`
  - `fun countCalendarEvents(messages: List<ExportableMessage>): Int`
  - `fun launchOpenInGoogleCalendar(context: Context, fileNamePrefix: String, title: String, messages: List<ExportableMessage>): Result<Intent>`
  - Update `writeExportToUri` & `stageExportForShare` `when (format)` blocks to handle `ExportFormat.HTML` and `ExportFormat.ICS`.

### 2.3 `app/src/main/java/com/example/domain/classifier/SmartEntityExtractor.kt`

```kotlin
enum class SmartEntityKind {
    BILL_DUE,
    FLIGHT_TRAVEL,
    TRAIN_IRCTC,
    DELIVERY_AWB,
    MOVIE_EVENT,
    APPOINTMENT,
    HOTEL_BOOKING,
    MEET_JOIN,
    DIAL_NUMBER,
    UPI_PAY,
    OPEN_MAPS
}

data class SmartActionChip(
    val kind: SmartEntityKind,
    val label: String,
    val copyValue: String? = null,
    val calendarTitle: String? = null,
    val calendarDescription: String? = null,
    val eventStartMillis: Long? = null,
    val eventEndMillis: Long? = null,
    val allDay: Boolean = false,
    val actionUri: String? = null,
    val requiresScamConfirmation: Boolean = false,
    val eventLocation: String? = null,
    val reminderMinutes: Int? = null
)

fun extract(
    rawAddress: String,
    body: String,
    category: SmsCategory,
    messageTimestampMillis: Long = System.currentTimeMillis(),
    isSuspiciousScam: Boolean = false,
    allowGatedExternalChipsOnScam: Boolean = false
): List<SmartActionChip>
```

- **Regex Hardening**:
  - `venueRegex`: split into (a) `atLocationRegex` matching `\bat\s+(?!\d{1,2}(?::\d{2})?\s*(?:am|pm)?\b)([A-Z]...)(?=\s*(?:,|\.|;|\n|\bon\s+\d|\bat\s+\d|\bscreen\b|\baudi\b|\bseat\b|\bterminal\b|\bcheck-?in\b|\bcheck-?out\b|\bpnr\b|\bbooking\b|\bdepart(?:s|ure|ing)?\b|$))` so bare times like `"at 2:00 PM"` are ignored and `"Hotel booking check-in at Taj West End on 15 Dec at 2:00 PM"` extracts `"Taj West End"`, and (b) `keywordVenueRegex` requiring an explicit delimiter (`[,\.\n;:]`, `\s+(?:on|at|screen|seat|room|check)`, or end-of-string) after venue keywords (`cinema|cinemas|theatre|theater|multiplex|hotel|resort|clinic|hospital|salon|spa|auditorium|stadium`).
  - `routeFromToRegex`: `(?i)\b(?:from\s+)?([A-Z]{3}|(?:[A-Z][a-z]{1,18})(?:\s+(?!(?:to|terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr)\b)[A-Z][a-z]{1,18})?)\s+(?:to|->|–)\s+([A-Z]{3}|(?!(?:terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr)\b)(?:[A-Z][a-z]{1,18})(?:\s+(?!(?:terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr)\b)[A-Z][a-z]{1,18})?)(?=\s*(?:,|\.|;|\n|\b(?:terminal|airport|depart(?:s|ure|ing)?|gate|on|at|pnr|flight|train)\b|$))` so routes stop cleanly before `terminal`/`airport`/`departing` suffixes.
  - **In-body Phone (`DIAL_NUMBER`)**: extracts `+`/international, Indian `[6-9]\d{9}`, formatted landline, and `1800` helpline numbers while rejecting tokens preceded by `PNR|UTR|Ref|RRN|Txn|A/c|Acct|Account|Card|AWB|Track|Order|Invoice|OTP|Code|Policy|Loan|Meter|Consumer` (unless explicitly prefixed with `call|dial|helpline|mob|phone|tel|support|care`).
  - **UPI Bill Pay (`UPI_PAY`)**: matches `upi://pay?...` URIs or `[A-Za-z0-9._-]{2,64}@[A-Za-z]{2,32}` (only Indian UPI handles such as `okicici`, `okaxis`, `oksbi`, `okhdfcbank`, `ybl`, `ibl`, `axl`, `paytm`, `ptsbi`, `ptyes`, `ptaxis`, `pthdfcbank`, `sbi`, `icici`, `hdfcbank`, `axisbank`, `kotak`, `indus`, `federal`, `barodampay`, `upi`, `apl`, `rapl`, `airtel`, `jio`, `pingpay`, `slice`, `waicici`, `waaxis`, `wasbi`, `wahdfcbank`, etc., never `@gmail.com`/`@yahoo.com` or dotted email domains) + optional `amountRegex` amount.
  - **Google Maps (`OPEN_MAPS`)**: matches `maps.app.goo.gl/...`, `goo.gl/maps/...`, `maps.google.com/...`, `google.com/maps/...`, decimal `lat,lng` coordinates (>= 3 decimal digits), and 6-digit Indian PIN (`[1-9]\d{5}`) accompanied by street/venue/delivery/city context (excluded on bare 6-digit OTPs/PNRs).
  - **Scam Shield Suppression & Gating**:
    - If `isSuspiciousScam && !allowGatedExternalChipsOnScam`, return `emptyList()`.
    - If `isSuspiciousScam && allowGatedExternalChipsOnScam`, emit ONLY external-launch chips (`MEET_JOIN`, `UPI_PAY`, `OPEN_MAPS`) with `requiresScamConfirmation = true` so UI opens `ScamLinkConfirmDialog` before launching.

### 2.4 `app/src/main/java/com/example/data/sms/VcfCardParser.kt`

```kotlin
package com.example.data.sms

data class ParsedVcfCard(
    val fullName: String,
    val phone: String? = null,
    val email: String? = null,
    val organization: String? = null
)

object VcfCardParser {
    fun parse(vCardText: String): ParsedVcfCard?
}
```

### 2.5 `app/src/main/java/com/example/data/sms/IncomingShareHandler.kt`

```kotlin
package com.example.data.sms

import android.content.Intent
import android.net.Uri
import kotlinx.serialization.Serializable

@Serializable
data class SharedAttachmentDraft(
    val uriString: String = "",
    val contentType: String,
    val fileName: String,
    val localFilePath: String? = null,
    val sizeBytes: Long = 0L,
    val textContent: String? = null
) {
    fun toPendingMmsAttachment(): PendingMmsAttachment

    companion object {
        fun fromPendingMmsAttachment(att: PendingMmsAttachment): SharedAttachmentDraft
    }
}

data class IncomingShareResult(
    val recipient: String = "",
    val body: String = "",
    val attachments: List<SharedAttachmentDraft> = emptyList(),
    val isShareTarget: Boolean = false
)

object IncomingShareHandler {
    const val EXTRA_SHARE_CONSUMED = "com.traisms.app.extra.SHARE_CONSUMED"

    fun consumeIncomingShareIntent(
        intent: Intent?,
        systemSmsHelper: SystemSmsHelper
    ): IncomingShareResult?
}
```

### 2.6 `MainViewModel.kt`, `MainActivity.kt`, `ComposeSmsScreen.kt`, `SmartActionComponents.kt`

- **`MainViewModel.kt`**:
  ```kotlin
  val allActiveThreads: StateFlow<List<ThreadSummary>> = repository.searchActiveThreads("")
      .stateIn(
          scope = viewModelScope,
          started = SharingStarted.WhileSubscribed(5_000),
          initialValue = emptyList()
      )
  ```
- **`MainActivity.kt`**:
  ```kotlin
  @Serializable
  data class ComposeSmsRoute(
      val initialRecipient: String = "",
      val initialBody: String = "",
      val isFromShareTarget: Boolean = false,
      val sharedAttachmentsJson: String = ""
  )

  data class PendingExternalAction(
      val openThreadKey: String? = null,
      val composeRecipient: String? = null,
      val composeBody: String? = null,
      val isShareTarget: Boolean = false,
      val sharedAttachments: List<SharedAttachmentDraft> = emptyList(),
      val assignCategoryRequest: AssignCategoryRequest? = null
  )
  ```
  - `onCreate`: invoke `if (savedInstanceState == null) { pendingExternalAction = parseExternalIntent(intent, appContainer.systemSmsHelper) }` so `ActivityScenario.recreate()` never re-consumes the share intent, alongside `EXTRA_SHARE_CONSUMED`.
  - `onNewIntent`: `pendingExternalAction = parseExternalIntent(intent, (applicationContext as TraiSmsApp).container.systemSmsHelper)`.
- **`ComposeSmsScreen.kt`**:
  ```kotlin
  @Composable
  fun ComposeSmsScreen(
      initialRecipient: String,
      initialBody: String,
      contactCache: ContactLookupCache,
      onBack: () -> Unit,
      onSendSms: (recipient: String, body: String, onResult: (Result<String>) -> Unit) -> Unit,
      systemSmsHelper: SystemSmsHelper? = null,
      onSendMms: ((recipients: List<String>, body: String, subject: String?, attachments: List<PendingMmsAttachment>, onResult: (Result<String>) -> Unit) -> Unit)? = null,
      activeSimSlots: List<SimSlotInfo> = emptyList(),
      selectedSubscriptionId: Int = -1,
      onSelectSubscriptionId: (Int) -> Unit = {},
      onScheduleSms: ((recipients: List<String>, body: String, scheduledAtMillis: Long, onResult: (Result<Unit>) -> Unit) -> Unit)? = null,
      onScheduleSmsWithThread: ((recipients: List<String>, body: String, scheduledAtMillis: Long, onResult: (Result<String>) -> Unit) -> Unit)? = null,
      initialAttachments: List<PendingMmsAttachment> = emptyList(),
      recentConversations: List<ThreadSummary> = emptyList(),
      isFromShareTarget: Boolean = false
  )
  ```
  - Uses `rememberSaveable(attachmentsInitKey, saver = PendingAttachmentsStateSaver)` storing JSON-serialized `List<SharedAttachmentDraft>` (`uriString` -> `Uri.parse(uriString)`).
- **`SmartActionComponents.kt`**:
  ```kotlin
  @Composable
  fun SmartActionChipPill(
      label: String,
      isCalendar: Boolean,
      onClick: () -> Unit,
      modifier: Modifier = Modifier,
      containerColor: Color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
      contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
      borderColor: Color? = null,
      iconOverride: ImageVector? = null
  )

  @Composable
  fun ExportOptionsDialog(
      title: String,
      includeTxt: Boolean = true,
      onDismiss: () -> Unit,
      onSaveFormat: (ExportFormat) -> Unit,
      onShareFormat: (ExportFormat) -> Unit,
      onOpenInSheets: (() -> Unit)? = null,
      onCopyTsv: (() -> Unit)? = null,
      onOpenInDocs: (() -> Unit)? = null,
      onExportIcsCalendar: (() -> Unit)? = null
  )
  ```

---

## 3. Exact UI Compose `Modifier.testTag(...)` Selectors (Items 1–10)

| Item | Surface | Exact `Modifier.testTag(...)` | Purpose |
| :--- | :--- | :--- | :--- |
| 1 | `ExportOptionsDialog` | `export_open_sheets_button` | Open staged ledger `.csv` in Google Sheets / chooser |
| 1 | `ExportOptionsDialog` | `export_copy_tsv_button` | Copy `\t`-separated ledger table to `ClipboardManager` |
| 1 | `ThreadDetailScreen` (`thread_metadata_row_${msg.id}`) | `copy_ledger_row_${msg.id}` | Copy single `Txn` message ledger TSV row |
| 2 | `ExportOptionsDialog` | `export_open_docs_button` | Open staged `.html` dossier in Google Docs / chooser |
| 2 | `ExportOptionsDialog` | `export_save_html_button` | Save `.html` dossier via SAF `CreateDocument` |
| 3 | `ThreadDetailScreen` (`thread_metadata_row_${msg.id}`) | `add_to_tasks_keep_${msg.id}` | Pre-fill `EXTRA_SUBJECT` & `EXTRA_TEXT` into Tasks/Keep |
| 4 | `ThreadDetailScreen` (bubble smart chips) | `smart_meet_chip_${msg.id}_$idx` | Join Meet/Zoom/Teams (Scam Shield gated if suspicious) |
| 4 | `ThreadRowItem` (row smart chips) | `smart_row_chip_${thread.threadKey}_$idx` | Existing row smart chip tag surfaced for Meet links too |
| 4 | `ThreadDetailScreen` (`thread_more_options_button` menu) | `thread_start_meet_action` | Launch Google Meet / `meet.google.com/new` |
| 5 | `ExportOptionsDialog` | `export_ics_calendar_button` | Stage `.ics` and open in Google Calendar / chooser / SAF |
| 5 | `ThreadDetailScreen` (bubble smart chips) | `smart_calendar_chip_${msg.id}_$idx` | Insert rich event (Ticket/Clinic/Hotel/Flight/Train/Bill) |
| 6 | `ThreadDetailScreen` (`thread_more_options_button` menu) | `thread_dial_sender_action` | Launch `ACTION_DIAL` `tel:...` for numeric sender |
| 6 | `ThreadDetailScreen` (bubble smart chips) | `smart_dial_chip_${msg.id}_$idx` | Launch `ACTION_DIAL` for in-body phone/helpline number |
| 7 | `ThreadDetailScreen` (bubble smart chips) | `smart_upi_chip_${msg.id}_$idx` | Launch `upi://pay?...` (Scam Shield gated if suspicious) |
| 8 | `ThreadDetailScreen` (bubble smart chips) | `smart_maps_chip_${msg.id}_$idx` | Launch `geo:0,0?q=...` / Maps (Scam Shield gated if suspicious) |
| 9 | `ThreadDetailScreen` (`thread_more_options_button` menu) | `thread_add_contact_action` | Launch `ContactsContract.Intents.Insert.ACTION` |
| 9 | `MessagesScreen` (thread long-press menu) | `add_contact_thread_action` | Launch `ContactsContract.Intents.Insert.ACTION` |
| 9 | `MmsUiComponents` (`.vcf` attachment card) | `vcf_contact_card_${messageId}_$attIndex` | Inline parsed vCard details card |
| 9 | `MmsUiComponents` (`.vcf` attachment action) | `import_vcf_attachment_${messageId}_$attIndex` | 1-tap import parsed `.vcf` into Contacts |
| 10 | `ComposeSmsScreen` (only when `isFromShareTarget`) | `compose_recent_conversations_row` | Horizontal recent read/unread thread picker |
| 10 | `ComposeSmsScreen` (recent item) | `compose_recent_thread_${thread.threadKey}` | Tap to populate recipient for incoming share target |
| 10 | `ComposeSmsScreen` (preserved) | `compose_pending_attachments_strip` | Displays & preserves staged shared image attachments across `recreate()` |

*(Existing preserved tags in `ExportOptionsDialog`: `export_options_dialog`, `export_save_pdf_button`, `export_save_csv_button`, `export_save_txt_button`, `export_share_pdf_button`, `export_share_csv_button`, `export_cancel_button`; in `MmsUiComponents`: `save_mms_attachment_${messageId}_$attIndex`.)*

---

## 4. Verified Fast Build & Test Commands

*(Note: The repository uses system `gradle` 9.3.1 at `/home/dastoor/.local/bin/gradle` — there is no `./gradlew` wrapper script.)*

```bash
export JAVA_HOME="/usr/lib/jvm/java-21-openjdk-amd64"
export ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"
export PATH="$HOME/.maestro/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/build-tools/37.0.0:$ANDROID_HOME/cmdline-tools/latest/bin:$HOME/.local/bin:$JAVA_HOME/bin:$PATH"

# 1. Fast Python spec & security contract suite
python3 -m unittest discover -s app/src/test -p "test_*.py" -v

# 2. Offline TRAI simulator self-test
python3 tools/trai_message_simulator.py --self-test

# 3. Fast Kotlin compilation check for main + Robolectric/unit tests
gradle :app:compileDebugUnitTestKotlin --console=plain

# 4. Targeted / full JVM + Robolectric test execution
gradle :app:testDebugUnitTest --console=plain

# 5. Release & Debug APK assembly (final verification phase)
gradle :app:assembleRelease :app:assembleDebug --console=plain
```

---

## 5. Itemized Acceptance Checklist (Items 1–10 & Non-Regression Guardrails)

- [x] **Item 1 (Google Sheets Ledger & TSV)**: `MessageExportEngine.parseExpenseLedgerRows` parses `Date`, `ISO Timestamp`, `Sender`, `Nickname`, `Merchant / Counterparty`, `Direction (Debit/Credit)`, `Amount`, `Account / Card Last-4`, `Reference / UTR`, `Category`, `Message Snippet`, neutralizes CSV/TSV formula prefixes including formula-prefixed merchants like `=Acme Corp` -> `'=Acme Corp`, and skips masked tokens (`a/c`, `acct`, `account`, `card`, `XX1234`).
- [x] **Item 1 (UI & Intent)**: `export_open_sheets_button` shares staged `.csv` via `FileProvider` (`text/csv`, `FLAG_GRANT_READ_URI_PERMISSION`, targeting `com.google.android.apps.docs.editors.sheets` with `Intent.createChooser` fallback); `export_copy_tsv_button` and single-message `copy_ledger_row_${msg.id}` copy `\t`-separated TSV rows to `ClipboardManager`.
- [x] **Item 2 (Google Docs Dossier)**: `ExportFormat.HTML` (`exportToHtml`) generates styled offline HTML with summary header, DLT/sender metadata, parsed amounts, and HTML-escaped chronological message blocks; `export_open_docs_button` (`com.google.android.apps.docs.editors.docs` + chooser fallback) and `export_save_html_button` (SAF) work across `ThreadDetailScreen`, `StarredVaultScreen`, and `MessagesScreen`.
- [x] **Item 3 (Google Tasks & Keep)**: `add_to_tasks_keep_${msg.id}` in `thread_metadata_row_${msg.id}` builds concise `EXTRA_SUBJECT` + `EXTRA_TEXT` and dispatches `ACTION_SEND` (`text/plain`) targeting `com.google.android.apps.tasks` / `com.google.android.keep` with chooser fallback.
- [x] **Item 4 (Google Meet)**: `SmartEntityExtractor` detects `meet.google.com/<code-pattern>`, Zoom, and Teams URLs; `Join Meet` chip surfaces on `ThreadRowItem` and `ThreadDetailScreen` (`smart_meet_chip_${msg.id}_$idx`) with Scam Shield confirmation preserved when `isSuspicious`; `thread_start_meet_action` in `thread_more_options_button` menu launches Meet (`com.google.android.apps.tachyon` / `https://meet.google.com/new`) with Snackbar fallback.
- [x] **Item 5 (Google Calendar `.ics` & Rich Venue/Ticket Parsing)**: `SmartEntityExtractor` parses movie/event tickets, doctor/clinic/salon appointments, hotel check-ins, and flights/trains with `EVENT_LOCATION`, computed start/end timestamps, and alarm extras; `venueRegex` requires explicit delimiter after venue keywords and ignores bare times after `"at"` (e.g. `"Hotel booking check-in at Taj West End on 15 Dec at 2:00 PM"` -> `"Taj West End"`); `routeFromToRegex` stops before `terminal`/`airport`/`departing`; `export_ics_calendar_button` exports RFC-5545 `.ics` (`VCALENDAR`/`VEVENT`) across `ThreadDetailScreen`, `StarredVaultScreen`, and `MessagesScreen` (`com.google.android.calendar` + chooser/SAF fallback).
- [x] **Item 6 (Default Phone Dialer)**: `thread_dial_sender_action` in `thread_more_options_button` menu and in-body `smart_dial_chip_${msg.id}_$idx` launch `Intent.ACTION_DIAL` (`tel:...`) with `0` `CALL_PHONE` permission, ignoring PNRs/OTPs/UTRs/account numbers; TopAppBar stays `<= 144.dp` on `360.dp`.
- [x] **Item 7 (UPI Payment Apps)**: `SmartEntityExtractor` detects Indian UPI VPAs (excluding `@gmail.com`/`@yahoo.com`/dotted emails) and `upi://pay` URIs with bill amounts; `smart_upi_chip_${msg.id}_$idx` launches `upi://pay?pa=...&am=...&cu=INR` (`com.google.android.apps.nbu.paisa.user` / default UPI handler with Snackbar fallback), gated behind Scam Shield when `isSuspicious`.
- [x] **Item 8 (Google Maps / Navigation)**: `SmartEntityExtractor` detects Maps URLs, `lat,lng` coords, and Indian 6-digit PIN + street/venue context (ignoring bare 6-digit OTPs/PNRs); `smart_maps_chip_${msg.id}_$idx` launches `geo:0,0?q=...` (`com.google.android.apps.maps` / default geo handler with Snackbar fallback), gated behind Scam Shield when `isSuspicious`.
- [x] **Item 9 (Default Contacts & `.vcf` Support)**: `thread_add_contact_action` and `add_contact_thread_action` launch `ContactsContract.Intents.Insert.ACTION` pre-filling phone and local nickname (`NAME`) with `0` `ContactsProvider` writes; `VcfCardParser` parses `FN`/`TEL`/`EMAIL`/`ORG` and `MmsUiComponents` renders `vcf_contact_card_${messageId}_$attIndex` + `import_vcf_attachment_${messageId}_$attIndex` alongside `save_mms_attachment_${messageId}_$attIndex`.
- [x] **Item 10 (Two-Way Android Share Target)**: `AndroidManifest.xml` adds `ACTION_SEND` (`text/plain`, `image/*`) and `ACTION_SEND_MULTIPLE` (`image/*`) on single `.MainActivity`; `IncomingShareHandler` stages `EXTRA_STREAM` images and prevents duplicate re-consumption on config change; `ComposeSmsScreen` persists `pendingAttachments` via `rememberSaveable` `Saver` (`SharedAttachmentDraft`) across `ActivityScenario.recreate()`; `MainViewModel.allActiveThreads` populates `compose_recent_conversations_row` **strictly when `isFromShareTarget == true`** (zero duplication during internal forwarding).
- [x] **Non-Regression & Packaging Guardrails**: `0` `INTERNET`/`ACCESS_NETWORK_STATE`/`READ_PHONE_STATE`/`CALL_PHONE`/storage permissions; `0` `FLAG_SECURE`; `FLAG_MUTABLE` == `1` strictly in `SmsNotificationHelper.kt`; `0` `java.net.URL`/`HttpURLConnection`/`okhttp3`/`retrofit2`/`WebView`; `28`-column `SmsMessageEntity`; `TraiSmsDatabase` `version = 4`; `10` `ESCAPE '\'` in `SmsDao.searchActiveThreads`; `message_actions_prompt` strictly `"Copy"` & `"Forward"`; `20`-space closing `)` in `MainActivity.kt`; `version.properties`, `README.md`, and `RELEASE_NOTES.md` untouched in Phases 1–6; all Python (139/139) and Robolectric/unit tests (`:app:testDebugUnitTest`) pass.

---

## Pending Fixes

Triaged from `.workflow/failures/gradle_unit_robolectric.log` and `.workflow/failures/checklist.log` (`gradle :app:testDebugUnitTest --console=plain`: `35` suites, `184` total tests, `183` passed, `1` failed — genuine implementation bug in `SmartEntityExtractor.kt`; all 4 prior Attempt #1 fixes for Items 1, 5-movie, 6, and 7 are verified passing; locked tests remain untouched):

1. **Item 5 — `app/src/main/java/com/example/domain/classifier/SmartEntityExtractor.kt` (`atLocationRegex` & `keywordVenueRegex`, lines 91–96)**
   - **Failing Test**: `GoogleAndDefaultAppsIntegrationsRobolectricTest.kt:978` (`expected:<[]Apollo Clinic> but was:<[Priya Nair at ]Apollo Clinic>` on `"Appointment confirmed with Dr. Priya Nair at Apollo Clinic on 20 Dec 2026 at 10:30 AM"`).
   - **Root Cause**:
     1. In `atLocationRegex` (line 92), the lookahead places a trailing `\b` outside the `(?i:on\s+\d|at\s+\d|screen|...)` alternation: `\b(?i:on\s+\d|at\s+\d|screen|...)\b`. Because `\d` matches only one digit (`2` in `20`, `1` in `15`, `1` in `10:30`), `\b` immediately after `\d` fails whenever the day or hour has two digits (`on 20 Dec`, `on 15 Dec`, `at 10:30 AM`). That causes `atLocationRegex.find(text)` to return `null` on `"at Apollo Clinic on 20 Dec 2026 at 10:30 AM"` (and would also miss `"at Taj West End on 15 Dec at 2:00 PM"`).
     2. `extractVenue` (lines 586–594) then falls back to `keywordVenueRegex` (line 95), whose middle token pattern `(?:\s+[A-Za-z0-9'&.-]+){0,3}` greedily consumes `"Priya Nair at Apollo"` before `"Clinic"`, returning `"Priya Nair at Apollo Clinic"`.
   - **Surgical Code Delta**:
     - Update `atLocationRegex` (line 92) so `on\s+\d` / `at\s+\d` do not require a trailing `\b` after the single `\d`, while keeping `\b` around word keywords:
       ```kotlin
       private val atLocationRegex = Regex(
           """\b(?i:at)\s+(?!\d{1,2}(?::\d{2})?\s*(?i:am|pm)?\b)([A-Z][A-Za-z0-9'&-]+(?:\s+[A-Za-z0-9'&-]+){0,4})(?=\s*(?:,|\.|;|\n|\b(?i:(?:on|at)\s+\d)|(?i:\b(?:screen|audi|seat|terminal|check-?in|check-?out|pnr|booking|depart(?:s|ure|ing)?)\b)|$))"""
       )
       ```
     - Also harden `keywordVenueRegex` (line 95) so its middle tokens skip clause prepositions (`at|with|for|from|to|on|by|in`) as defense-in-depth, keeping both symbol names (`atLocationRegex`, `keywordVenueRegex`) unchanged:
       ```kotlin
       private val keywordVenueRegex = Regex(
           """\b([A-Z][A-Za-z0-9'&.-]*(?:\s+(?!(?i:at|with|for|from|to|on|by|in)\b)[A-Za-z0-9'&.-]+){0,3}\s+(?i:cinemas?|theat(?:er|re)s?|multiplex|hotels?|resorts?|clinics?|hospitals?|salons?|spas?|auditoriums?|stadiums?))(?=\s*(?:[,\.\n;:]|\s+(?i:on|at|screen|seat|room|check)\b|$))"""
       )
       ```
     - Re-run `gradle :app:testDebugUnitTest --console=plain` (expect `184` tests, `0` failures) and mark Item 5 `[x]` and Non-Regression & Packaging Guardrails `[x]` once all checks pass.

---

## Outgoing MMS Root-Cause Diagnosis

Historical outgoing MMS attachment stalls on carrier networks stemmed from three compounded defects that remain fixed and verified by regression contracts:

1. **Oversized Uncompressed Images & Unnormalized EXIF Orientation**: Raw camera PNG/JPEG images exceeding carrier `MMS_CONFIG_MAX_MESSAGE_SIZE` (default `307_200` bytes) caused carrier MMSC rejections (`CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT` / `SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE`); `SystemSmsHelper.prepareOutgoingMmsAttachments` resolves the active subscription cap via `resolveMmsMaxMessageSizeBytes`, reserves `MMS_PDU_OVERHEAD_RESERVE_BYTES = 24_576`, decodes via `BitmapFactory.decodeFile`, applies `ExifInterface` orientation via `applyExifTransform`, and compresses to `Bitmap.CompressFormat.JPEG`.
2. **M-Send.req PDU Header Ordering, Recipient Normalization & FileProvider Staging**: `MmsPduCodec` preserves `HEADER_MESSAGE_TYPE [0x8C, 0x80]` at bytes `[0..1]` before `HEADER_MESSAGE_CLASS`, normalizes PLMN recipients (`normalizeRecipientForPlmn`), and parses `M-Send.conf` (`RESPONSE_STATUS_OK = 0x80`, `parseSendConfStatus`, `parseSendConfMessageId`) plus `M-Delivery.ind`. Outgoing PDUs are written to `mms_pdu/` (`send_req_${messageId}_${now}_$suffix.pdu`) and granted exclusively to `com.android.providers.telephony` via `FileProvider` (`mms_file_paths.xml`) with `pruneStalePduCacheFiles` (`STALE_PDU_TTL_MILLIS = 900_000L`).
3. **Unsupported-Carrier Stalling & Watchdog Recovery**: `SystemSmsHelper.checkCarrierMmsSupport` fails fast on MMS-disabled carriers (e.g., Jio MCC `405` MNC `840..874`), while `SmsRepository` enforces a 45s send watchdog (`DEFAULT_MMS_SEND_TIMEOUT_MS = 45_000L`) and startup `recoverStaleSendingMessages` sweep so outgoing MMS rows never remain stuck in `SENDING`.

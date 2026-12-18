import pathlib
import re
import unittest
import xml.etree.ElementTree as ET
from manifest_queries_invariant import assert_only_tts_queries


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and single-line comments while preserving string literals."""
    pattern = re.compile(
        r'"""[\s\S]*?"""'
        r'|"(?:\\.|[^"\\])*"'
        r"|/\*[\s\S]*?\*/"
        r"|//[^\n]*"
    )
    return pattern.sub(
        lambda m: m.group(0) if m.group(0).startswith('"') else "",
        source,
    )


def read_text(rel_path: str) -> str:
    path = REPO_ROOT / rel_path
    if not path.is_file():
        raise AssertionError(f"Expected file does not exist: {rel_path}")
    return path.read_text(encoding="utf-8")


class GoogleAndDefaultAppsIntegrationsSpecTest(unittest.TestCase):
    """Spec-anchored static & security contract suite for Items 1–10."""

    def test_manifest_permissions_single_activity_share_filters_and_fileprovider(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()

        removed_perms = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        granted_perms = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        self.assertIn("android.permission.INTERNET", removed_perms)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed_perms)
        for banned_perm in (
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.READ_PHONE_STATE",
            "android.permission.CALL_PHONE",
            "android.permission.WRITE_CONTACTS",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
        ):
            self.assertNotIn(banned_perm, granted_perms)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        assert_only_tts_queries(self, manifest_root)

        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1, "Must keep strictly a single <activity> (.MainActivity)")
        main_activity = activities[0]
        self.assertEqual(main_activity.attrib.get(f"{ANDROID_NS}name"), ".MainActivity")
        self.assertEqual(main_activity.attrib.get(f"{ANDROID_NS}exported"), "true")

        filters = main_activity.findall("intent-filter")
        has_send_share = False
        has_send_multiple_share = False
        has_launcher = False
        has_sms_scheme = False
        for f in filters:
            actions = {a.attrib.get(f"{ANDROID_NS}name") for a in f.findall("action")}
            categories = {c.attrib.get(f"{ANDROID_NS}name") for c in f.findall("category")}
            mimes = {d.attrib.get(f"{ANDROID_NS}mimeType") for d in f.findall("data")}
            schemes = {d.attrib.get(f"{ANDROID_NS}scheme") for d in f.findall("data")}
            if "android.intent.action.MAIN" in actions and "android.intent.category.LAUNCHER" in categories:
                has_launcher = True
            if {"sms", "smsto", "mms", "mmsto"}.issubset(schemes):
                has_sms_scheme = True
            if (
                "android.intent.action.SEND" in actions
                and "android.intent.category.DEFAULT" in categories
                and {"text/plain", "image/*"}.issubset(mimes)
            ):
                has_send_share = True
            if (
                "android.intent.action.SEND_MULTIPLE" in actions
                and "android.intent.category.DEFAULT" in categories
                and "image/*" in mimes
            ):
                has_send_multiple_share = True

        self.assertTrue(has_launcher, "MAIN/LAUNCHER intent-filter missing")
        self.assertTrue(has_sms_scheme, "sms/smsto/mms/mmsto intent-filter missing")
        self.assertTrue(has_send_share, "External ACTION_SEND (text/plain + image/*) share filter missing")
        self.assertTrue(has_send_multiple_share, "External ACTION_SEND_MULTIPLE (image/*) share filter missing")

        providers = app_elem.findall("provider")
        file_provider = next(
            (p for p in providers if p.attrib.get(f"{ANDROID_NS}name") == "androidx.core.content.FileProvider"),
            None,
        )
        self.assertIsNotNone(file_provider)
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}authorities"), "${applicationId}.mmsfileprovider")
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}exported"), "false")
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}grantUriPermissions"), "true")

    def test_security_schema_sql_and_non_regression_invariants(self) -> None:
        entities_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsEntities.kt"))
        entity_match = re.search(r"data\s+class\s+SmsMessageEntity\s*\(([\s\S]*?)\n\)", entities_code)
        self.assertIsNotNone(entity_match)
        columns = re.findall(r"\bval\s+[A-Za-z0-9_]+\s*:", entity_match.group(1))
        self.assertEqual(len(columns), 32, f"SmsMessageEntity must stay 32 columns (v11 added subscriptionId), got {len(columns)}")

        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*12")

        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        self.assertEqual(dao_code.count("ESCAPE '\\'"), 10)

        for kt_path in sorted(JAVA_DIR.rglob("*.kt")):
            cleaned = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 1, f"Expected single FLAG_MUTABLE in {kt_path}")
            else:
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 0, f"Forbidden FLAG_MUTABLE in {kt_path}")

            self.assertNotIn("SecureFlagPolicy.SecureOn", cleaned, f"Forbidden SecureOn in {kt_path}")
            self.assertIsNone(
                re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", cleaned),
                f"Forbidden FLAG_SECURE setter in {kt_path}",
            )
            self.assertIsNone(re.search(r"\bjava\.net\.URL\b", cleaned), f"Forbidden java.net.URL in {kt_path}")
            for banned_net in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned_net, cleaned, f"Forbidden network API {banned_net} in {kt_path}")

            if "ContactsContract" in cleaned:
                self.assertIsNone(
                    re.search(r"contentResolver\.(insert|update|delete)\s*\(\s*ContactsContract", cleaned),
                    f"Must never write to Android ContactsProvider in {kt_path}",
                )

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)", main_code)
        self.assertIsNotNone(re.search(r"MessagesScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code))
        self.assertIsNotNone(re.search(r"SettingsScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code))

    def test_items_1_to_3_sheets_docs_tasks_keep_contracts(self) -> None:
        export_engine = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MessageExportEngine.kt"))
        app_helper = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt"))
        smart_ui = read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt")
        thread_detail = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        starred_ui = read_text("app/src/main/java/com/example/ui/starred/StarredVaultScreen.kt")
        messages_ui = read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")

        # Item 1: Google Sheets Ledger & TSV
        for token in (
            "data class ExpenseLedgerRow(",
            "fun parseExpenseLedgerRows(",
            "fun formatLedgerCsv(",
            "fun formatLedgerTsv(",
            "fun stageLedgerCsvForShare(",
            "fun copyLedgerTsvToClipboard(",
            "fun launchOpenInGoogleSheets(",
            "maskedAccountMerchantRegex",
            "sanitizeCsvCell(",
        ):
            self.assertIn(token, export_engine)
        self.assertIn('PACKAGE_GOOGLE_SHEETS = "com.google.android.apps.docs.editors.sheets"', app_helper)
        self.assertIn('testTag("export_open_sheets_button")', smart_ui)
        self.assertIn('testTag("export_copy_tsv_button")', smart_ui)
        self.assertIn('testTag("copy_ledger_row_${msg.id}")', thread_detail)

        # Item 2: Google Docs HTML Dossier
        for token in ('HTML("html", "text/html")', "fun exportToHtml(", "fun launchOpenInGoogleDocs("):
            self.assertIn(token, export_engine)
        self.assertIn('PACKAGE_GOOGLE_DOCS = "com.google.android.apps.docs.editors.docs"', app_helper)
        self.assertIn('testTag("export_open_docs_button")', smart_ui)
        self.assertIn('testTag("export_save_html_button")', smart_ui)
        for screen in (thread_detail, starred_ui, messages_ui):
            self.assertIn("onOpenInDocs =", screen)
            self.assertIn("onOpenInSheets =", screen)
            self.assertIn("onCopyTsv =", screen)
            self.assertIn("onExportIcsCalendar =", screen)

        # Item 3: Extensible "Send To" Popup (Google Tasks, Google Keep, Google Docs, Other App...)
        for token in (
            'PACKAGE_GOOGLE_TASKS = "com.google.android.apps.tasks"',
            'PACKAGE_GOOGLE_KEEP = "com.google.android.keep"',
            "enum class SendToDestination",
            "fun buildTaskTitleAndBody(",
            "fun launchSendToDestination(",
        ):
            self.assertIn(token, app_helper)
        for token in (
            "fun SendMessageToDialog(",
            'testTag("send_to_dialog")',
            'testTag("send_to_option_${destination.id}")',
        ):
            self.assertIn(token, smart_ui)
        self.assertIn('testTag("send_to_action_${msg.id}")', thread_detail)
        self.assertIn('text = "Send To"', thread_detail)

    def test_items_4_to_8_meet_calendar_dialer_upi_maps_contracts(self) -> None:
        extractor = strip_kotlin_comments(read_text("app/src/main/java/com/example/domain/classifier/SmartEntityExtractor.kt"))
        app_helper = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt"))
        export_engine = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MessageExportEngine.kt"))
        smart_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt"))
        row_item = read_text("app/src/main/java/com/example/ui/common/ThreadRowItem.kt")
        thread_detail = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")

        # Item 4: Google Meet
        for token in ("MEET_JOIN", "googleMeetRegex", "zoomUrlRegex", "teamsUrlRegex"):
            self.assertIn(token, extractor)
        self.assertIn('PACKAGE_GOOGLE_MEET = "com.google.android.apps.tachyon"', app_helper)
        self.assertIn("https://meet.google.com/new", app_helper)
        # Inbox rows get their chips from ThreadRowInsights (computed off the UI thread and cached).
        self.assertIn("ThreadRowInsights.get(thread)", row_item)
        row_insights = read_text("app/src/main/java/com/example/ui/common/ThreadRowInsights.kt")
        self.assertIn("allowGatedExternalChipsOnScam = true", row_insights)
        self.assertIn("ScamLinkConfirmDialog", row_item)
        self.assertIn('smart_meet_chip_${msg.id}_$idx', thread_detail)
        self.assertIn('testTag("thread_start_meet_action")', thread_detail)

        # Item 5: Google Calendar .ics & Rich Parsing
        for token in (
            "MOVIE_EVENT",
            "APPOINTMENT",
            "HOTEL_BOOKING",
            "atLocationRegex",
            "keywordVenueRegex",
            "routeFromToRegex",
            "val eventLocation: String? = null",
            "val reminderMinutes: Int? = null",
        ):
            self.assertIn(token, extractor)
        for token in ("CalendarContract.Events.EVENT_LOCATION", "CalendarContract.Events.HAS_ALARM", "CalendarContract.Reminders.MINUTES"):
            self.assertIn(token, smart_ui)
        for token in ('ICS("ics", "text/calendar")', "fun exportToIcs(", "BEGIN:VCALENDAR", "BEGIN:VEVENT", "BEGIN:VALARM"):
            self.assertIn(token, export_engine)
        self.assertIn('PACKAGE_GOOGLE_CALENDAR = "com.google.android.calendar"', app_helper)
        self.assertIn('testTag("export_ics_calendar_button")', read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt"))

        # Item 6: Default Phone Dialer & TopAppBar compactness
        self.assertIn("Intent.ACTION_DIAL", app_helper)
        self.assertIn("DIAL_NUMBER", extractor)
        self.assertIn('smart_dial_chip_${msg.id}_$idx', thread_detail)
        self.assertIn('testTag("thread_dial_sender_action")', thread_detail)
        for action_tag in ("thread_mark_read_action", "thread_move_category_button", "thread_archive_toggle_button", "thread_more_options_button"):
            self.assertRegex(
                thread_detail,
                rf"\.size\(36\.dp\)\s*\.testTag\(\"{action_tag}\"\)",
                f"TopAppBar action {action_tag} must stay 36.dp (<= 144.dp total on 360.dp)",
            )

        # Item 7: UPI IDs can be copied; the "Pay via UPI" chip was removed in v1.0.106
        self.assertIn("knownUpiHandles", extractor)
        for token in ("UPI_PAY", "upiUriRegex", "upi://pay?pa="):
            self.assertNotIn(token, extractor)
        self.assertNotIn("PACKAGE_GPAY_INDIA", app_helper)
        self.assertNotIn("smart_upi_chip_", thread_detail)

        # Item 8: Google Maps
        for token in ("OPEN_MAPS", "mapsUrlRegex", "latLngRegex", "pinCodeRegex", "geo:0,0?q="):
            self.assertIn(token, extractor)
        self.assertIn('PACKAGE_GOOGLE_MAPS = "com.google.android.apps.maps"', app_helper)
        self.assertIn('smart_maps_chip_${msg.id}_$idx', thread_detail)

    def test_items_9_and_10_contacts_vcf_and_two_way_share_target_contracts(self) -> None:
        vcf_parser = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/VcfCardParser.kt"))
        mms_ui = read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt")
        thread_detail = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        messages_ui = read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        share_handler = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/IncomingShareHandler.kt"))
        view_model = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/MainViewModel.kt"))
        compose_ui = read_text("app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt")
        main_activity = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))

        # Item 9: Contacts & inline .vcf
        for token in ("data class ParsedVcfCard(", "object VcfCardParser", "fun parse(vCardText: String): ParsedVcfCard?"):
            self.assertIn(token, vcf_parser)
        self.assertIn('testTag("vcf_contact_card_${messageId}_$attIndex")', mms_ui)
        self.assertIn('testTag("import_vcf_attachment_${messageId}_$attIndex")', mms_ui)
        self.assertIn('testTag("save_mms_attachment_${messageId}_$attIndex")', mms_ui)
        self.assertIn('testTag("thread_add_contact_action")', thread_detail)
        self.assertIn('testTag("add_contact_thread_action")', messages_ui)

        # Item 10: Two-Way Share Target
        for token in (
            "@Serializable",
            "data class SharedAttachmentDraft(",
            "EXTRA_SHARE_CONSUMED",
            "fun consumeIncomingShareIntent(",
            "Intent.ACTION_SEND",
            "Intent.ACTION_SEND_MULTIPLE",
        ):
            self.assertIn(token, share_handler)
        self.assertIn("val allActiveThreads: StateFlow<List<ThreadSummary>> = repository.searchActiveThreads(\"\")", view_model)
        for token in (
            "PendingAttachmentsStateSaver",
            "rememberSaveable(attachmentsInitKey, saver = PendingAttachmentsStateSaver)",
            "if (isFromShareTarget && recentConversations.isNotEmpty())",
            'testTag("compose_recent_conversations_row")',
            'testTag("compose_recent_thread_${thread.threadKey}")',
            'testTag("compose_pending_attachments_strip")',
        ):
            self.assertIn(token, compose_ui)
        for token in (
            "if (savedInstanceState == null)",
            "override fun onNewIntent(intent: Intent)",
            "IncomingShareHandler.consumeIncomingShareIntent(",
            "recentConversations = if (route.isFromShareTarget) allActiveThreads else emptyList()",
            "isFromShareTarget = route.isFromShareTarget",
        ):
            self.assertIn(token, main_activity)

        # Preserve message_actions_prompt strictly Copy & Forward
        self.assertIn('testTag("message_actions_prompt")', thread_detail)
        self.assertIn('testTag("message_action_copy")', thread_detail)
        self.assertIn('testTag("message_action_forward")', thread_detail)


if __name__ == "__main__":
    unittest.main()

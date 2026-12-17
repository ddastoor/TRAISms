import pathlib
import re
import sqlite3
import tempfile
import unittest
import xml.etree.ElementTree as ET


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


class ProductivityConvenienceSuiteSpecTest(unittest.TestCase):
    """Spec-anchored static, security, and SQLite MIGRATION_3_4 contract suite for Features 1, 4, 5, 6, 7, 8."""

    def test_security_manifest_fileprovider_schema_and_hard_invariants(self) -> None:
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
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
        ):
            self.assertNotIn(banned_perm, granted_perms)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual(app_elem.attrib.get(f"{ANDROID_NS}allowBackup"), "false")
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        providers = app_elem.findall("provider")
        file_provider = next(
            (p for p in providers if p.attrib.get(f"{ANDROID_NS}name") == "androidx.core.content.FileProvider"),
            None,
        )
        self.assertIsNotNone(file_provider)
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}authorities"), "${applicationId}.mmsfileprovider")
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}exported"), "false")
        self.assertEqual(file_provider.attrib.get(f"{ANDROID_NS}grantUriPermissions"), "true")

        file_paths_xml = read_text("app/src/main/res/xml/mms_file_paths.xml")
        self.assertIn('path="mms_pdu/"', file_paths_xml)
        self.assertIn('path="mms_share/"', file_paths_xml)
        self.assertIn('<cache-path name="exports_cache" path="exports/" />', file_paths_xml)

        # SmsMessageEntity remains strictly 31 columns
        entities_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsEntities.kt"))
        entity_match = re.search(r"data\s+class\s+SmsMessageEntity\s*\(([\s\S]*?)\n\)", entities_code)
        self.assertIsNotNone(entity_match)
        columns = re.findall(r"\bval\s+[A-Za-z0-9_]+\s*:", entity_match.group(1))
        self.assertEqual(len(columns), 32, f"SmsMessageEntity must stay 32 columns (v11 added subscriptionId), got {len(columns)}")

        # SmsDao.kt preserves exact count 10 of ESCAPE '\'
        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        self.assertEqual(dao_code.count("ESCAPE '\\'"), 10)

        # FLAG_MUTABLE strictly 1 in SmsNotificationHelper.kt, 0 elsewhere; 0 FLAG_SECURE setters; 0 network imports; 0 Contacts writes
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
            self.assertIsNone(
                re.search(r"\bjava\.net\.URL\b", cleaned),
                f"Forbidden network API java.net.URL in {kt_path}",
            )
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

    def test_room_v4_migration_3_to_4_executes_cleanly_on_populated_sqlite_v3(self) -> None:
        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*12")
        self.assertIn(".addMigrations(*ALL_MIGRATIONS)", db_code)
        self.assertRegex(
            db_code,
            r"val ALL_MIGRATIONS: Array<Migration> = arrayOf\(\s*MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, "
            r"MIGRATION_5_6, MIGRATION_6_7,\s*MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12\s*\)",
        )
        self.assertNotIn("fallbackToDestructiveMigration", db_code)
        self.assertIn("SenderNicknameEntity::class", db_code)
        self.assertIn("MutedThreadEntity::class", db_code)

        mig_match = re.search(
            r"val\s+MIGRATION_3_4\s*:\s*Migration\s*=\s*object\s*:\s*Migration\s*\(\s*3\s*,\s*4\s*\)\s*\{([\s\S]*?)\n\s{8}\}",
            db_code,
        )
        self.assertIsNotNone(mig_match, "MIGRATION_3_4 block not found")
        mig_body = mig_match.group(1)

        sql_statements: list[str] = []
        for stmt_match in re.finditer(r'db\.execSQL\s*\(\s*(?:"""([\s\S]*?)"""|"([^"]*)")', mig_body):
            raw_sql = stmt_match.group(1) if stmt_match.group(1) is not None else stmt_match.group(2)
            sql_statements.append(raw_sql.strip())
        self.assertEqual(len(sql_statements), 2, "Expected CREATE TABLE for sender_nicknames and muted_threads")

        with tempfile.TemporaryDirectory() as tmpdir:
            conn = sqlite3.connect(pathlib.Path(tmpdir) / "v3_vault.db")
            try:
                conn.executescript(
                    """
                    CREATE TABLE sms_messages (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        systemSmsId INTEGER,
                        threadKey TEXT NOT NULL,
                        rawAddress TEXT NOT NULL,
                        contactName TEXT,
                        body TEXT NOT NULL,
                        bodySha256 TEXT NOT NULL,
                        timestampMillis INTEGER NOT NULL,
                        isIncoming INTEGER NOT NULL,
                        isRead INTEGER NOT NULL,
                        isArchived INTEGER NOT NULL,
                        category TEXT NOT NULL,
                        extractedOtp TEXT,
                        confidenceScore REAL NOT NULL,
                        classificationSource TEXT NOT NULL,
                        transportType TEXT NOT NULL DEFAULT 'SMS',
                        deliveryStatus TEXT NOT NULL DEFAULT 'NONE',
                        systemMmsId INTEGER,
                        mmsSubject TEXT,
                        mmsContentLocation TEXT,
                        mmsTransactionId TEXT,
                        mmsSizeBytes INTEGER NOT NULL DEFAULT 0,
                        groupRecipientsJson TEXT,
                        replyToMessageId INTEGER,
                        replyToSender TEXT,
                        replyToSnippet TEXT,
                        reactionsJson TEXT,
                        isHiddenReaction INTEGER NOT NULL DEFAULT 0
                    );
                    CREATE TABLE pinned_threads (threadKey TEXT NOT NULL PRIMARY KEY, pinnedAtMillis INTEGER NOT NULL);
                    CREATE TABLE starred_messages (messageId INTEGER NOT NULL PRIMARY KEY, threadKey TEXT NOT NULL, starredAtMillis INTEGER NOT NULL);
                    CREATE TABLE scheduled_messages (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, threadKey TEXT NOT NULL, recipientsJson TEXT NOT NULL, body TEXT NOT NULL, subscriptionId INTEGER NOT NULL, scheduledAtMillis INTEGER NOT NULL, status TEXT NOT NULL, createdAtMillis INTEGER NOT NULL, failureReason TEXT);
                    INSERT INTO sms_messages (
                        threadKey, rawAddress, body, bodySha256, timestampMillis,
                        isIncoming, isRead, isArchived, category, confidenceScore, classificationSource
                    ) VALUES ('VM-HDFCBK-T', 'VM-HDFCBK-T', 'Salary credited INR 50000', 'sha', 1740000000000, 1, 0, 0, 'TRANSACTIONAL', 1.0, 'TRAI_HEADER');
                    """
                )
                for sql in sql_statements:
                    conn.execute(sql)
                conn.commit()

                tables = {r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
                self.assertIn("sender_nicknames", tables)
                self.assertIn("muted_threads", tables)

                conn.execute(
                    "INSERT INTO sender_nicknames (senderKey, nickname, updatedAtMillis) VALUES ('VM-HDFCBK-T', 'HDFC Salary A/c', 1740000001000)"
                )
                conn.execute(
                    "INSERT INTO muted_threads (threadKey, autoMarkRead, mutedAtMillis) VALUES ('VM-HDFCBK-T', 1, 1740000002000)"
                )
                self.assertEqual(conn.execute("SELECT COUNT(*) FROM sms_messages").fetchone()[0], 1)
                self.assertEqual(
                    conn.execute("SELECT nickname FROM sender_nicknames WHERE senderKey='VM-HDFCBK-T'").fetchone()[0],
                    "HDFC Salary A/c",
                )
                self.assertEqual(
                    conn.execute("SELECT autoMarkRead FROM muted_threads WHERE threadKey='VM-HDFCBK-T'").fetchone()[0],
                    1,
                )
            finally:
                conn.close()

    def test_feature_1_otp_workflow_contracts(self) -> None:
        settings_store = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt"))
        self.assertIn("val markOtpReadOnCopy: Boolean = true", settings_store)
        self.assertIn("val autoClearOtpClipboard: Boolean = false", settings_store)

        otp_helper = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/OtpClipboardHelper.kt"))
        for token in (
            "DEFAULT_AUTO_CLEAR_DELAY_MS: Long = 60_000L",
            "ClipDescription.EXTRA_IS_SENSITIVE",
            "clipboard.clearPrimaryClip()",
            'ClipData.newPlainText("", "")',
            "fun clearClipboardIfMatches(",
        ):
            self.assertIn(token, otp_helper)

        receiver = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt"))
        for token in (
            "ACTION_COPY_OTP",
            "autoClearOtpClipboard",
            "OtpClipboardHelper.scheduleAutoClear(",
            "markOtpReadOnCopy",
            "markMessageAsRead(messageId)",
        ):
            self.assertIn(token, receiver)
        self.assertNotIn("cancelAll(", receiver)
        self.assertNotIn("startActivity(", receiver)

        settings_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt"))
        self.assertIn('testTag("settings_otp_workflow_card")', settings_ui)
        self.assertIn(".testTag(testTag)", settings_ui)
        self.assertIn(".semantics { contentDescription = title }", settings_ui)
        for tag in ("toggle_mark_otp_read_on_copy", "toggle_auto_clear_otp_clipboard"):
            self.assertIn(f'"{tag}"', settings_ui)

    def test_feature_4_nicknames_backup_and_ui_contracts(self) -> None:
        backup_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt"))
        self.assertIn("val formatVersion: Int = 1", backup_code)
        self.assertIn("val senderNicknames: List<SenderNicknameBackupRecord> = emptyList()", backup_code)
        self.assertIn("val mutedThreads: List<MutedThreadBackupRecord> = emptyList()", backup_code)

        row_item = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/ThreadRowItem.kt"))
        self.assertIn('testTag("thread_nickname_subtitle_${thread.threadKey}")', row_item)

        detail = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        self.assertIn('testTag("thread_more_options_button")', detail)
        self.assertIn('testTag("thread_edit_nickname_action")', detail)
        self.assertIn('testTag("thread_detail_nickname_subtitle")', detail)

        messages_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn('testTag("edit_nickname_thread_action")', messages_ui)

        starred_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/starred/StarredVaultScreen.kt"))
        self.assertIn('testTag("starred_nickname_subtitle_${msg.id}")', starred_ui)

        archive_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/archive/ArchiveScreen.kt"))
        self.assertIn("customNickname", archive_ui)

        smart_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt"))
        for tag in (
            "sender_nickname_dialog",
            "sender_nickname_input",
            "sender_nickname_save_button",
            "sender_nickname_clear_button",
            "sender_nickname_cancel_button",
        ):
            self.assertIn(f'testTag("{tag}")', smart_ui)

    def test_feature_5_quick_reply_templates_contracts(self) -> None:
        settings_store = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt"))
        for template in ("Leave parcel at the door", "In a meeting, will call back", "On my way", "Thanks!"):
            self.assertIn(template, settings_store)

        detail = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        self.assertIn('testTag("quick_reply_strip")', detail)
        self.assertIn('testTag("quick_reply_chip_$index")', detail)
        self.assertIn('testTag("quick_reply_send_$index")', detail)
        self.assertIn('testTag("thread_reply_input")', detail)
        self.assertIn('testTag("thread_send_button")', detail)

        settings_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt"))
        for tag in (
            "settings_quick_replies_card",
            "quick_reply_input",
            "quick_reply_add_button",
            "quick_reply_reset_button",
        ):
            self.assertIn(f'testTag("{tag}")', settings_ui)
        for prefix in ("quick_reply_item_", "quick_reply_edit_", "quick_reply_move_up_", "quick_reply_delete_"):
            self.assertIn(prefix, settings_ui)

    def test_feature_6_power_search_filter_pills_contracts(self) -> None:
        power_filter = strip_kotlin_comments(read_text("app/src/main/java/com/example/domain/classifier/PowerSearchFilter.kt"))
        for token in ("enum class SearchDateRange", "data class PowerSearchFilter", "object PowerSearchMatcher"):
            self.assertIn(token, power_filter)

        messages_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn("val displayedThreads = remember(threads, selectedCategory, showUnreadOnly, searchQuery)", messages_ui)
        for tag in (
            "search_filter_pills_row",
            "search_filter_unread",
            "search_filter_otp",
            "search_filter_amount",
            "search_filter_link",
            "search_filter_attachments",
            "search_filter_starred",
            "search_filter_date_ALL",
            "search_filter_date_TODAY",
            "search_filter_date_7D",
            "search_filter_date_MONTH",
        ):
            self.assertIn(f'testTag("{tag}")', messages_ui)

    def test_feature_7_mute_and_1909_dnd_reporter_contracts(self) -> None:
        dnd_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/domain/classifier/TraiDndReporter.kt"))
        self.assertIn('TRAI_DND_SHORTCODE = "1909"', dnd_code)
        self.assertIn("fun formatComplaintSms(", dnd_code)

        row_item = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/ThreadRowItem.kt"))
        self.assertIn('testTag("thread_muted_badge_${thread.threadKey}")', row_item)

        messages_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn('testTag("mute_thread_action")', messages_ui)

        detail = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        self.assertIn('testTag("thread_mute_toggle_action")', detail)
        self.assertIn('testTag("thread_detail_muted_badge")', detail)
        self.assertIn('testTag("report_dnd_1909_${msg.id}")', detail)

        # Preserve TopAppBar 4 x 36.dp action width <= 144.dp and strictly Copy & Forward in message_actions_prompt
        self.assertGreaterEqual(detail.count(".size(36.dp)"), 4)
        prompt_match = re.search(r'testTag\("message_actions_prompt"\)([\s\S]*?)sendToCandidate\?\.let', detail)
        self.assertIsNotNone(prompt_match)
        self.assertIn('testTag("message_action_copy")', prompt_match.group(1))
        self.assertIn('testTag("message_action_forward")', prompt_match.group(1))
        self.assertNotIn("report_dnd_1909", prompt_match.group(1))

        smart_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt"))
        for tag in (
            "dnd_1909_confirm_dialog",
            "dnd_1909_description_input",
            "dnd_1909_preview_text",
            "dnd_1909_cancel_button",
            "dnd_1909_send_button",
        ):
            self.assertIn(f'testTag("{tag}")', smart_ui)

        settings_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt"))
        self.assertIn('testTag("settings_mute_dnd_card")', settings_ui)
        self.assertIn('"toggle_auto_mark_muted_read"', settings_ui)
        self.assertIn(".testTag(testTag)", settings_ui)
        self.assertIn(".semantics { contentDescription = title }", settings_ui)

    def test_feature_8_offline_pdf_csv_export_contracts(self) -> None:
        export_engine = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MessageExportEngine.kt"))
        for token in (
            "PdfDocument()",
            "%PDF-1.4",
            "%%EOF",
            "fun sanitizeCsvCell(",
            "fun exportToCsv(",
            "fun exportToPdf(",
            "fun exportToTxt(",
            "FileProvider.getUriForFile(",
            ".mmsfileprovider",
        ):
            self.assertIn(token, export_engine)

        detail = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        starred = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/starred/StarredVaultScreen.kt"))
        messages_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        smart_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt"))

        self.assertIn('testTag("thread_export_action")', detail)
        self.assertIn('testTag("starred_export_action")', starred)
        self.assertIn('testTag("menu_export_category")', messages_ui)
        self.assertIn("ActivityResultContracts.CreateDocument(", detail)
        self.assertIn("ActivityResultContracts.CreateDocument(", starred)
        self.assertIn("ActivityResultContracts.CreateDocument(", messages_ui)
        for tag in (
            "export_options_dialog",
            "export_save_pdf_button",
            "export_save_csv_button",
            "export_save_txt_button",
            "export_share_pdf_button",
            "export_share_csv_button",
            "export_cancel_button",
        ):
            self.assertIn(f'testTag("{tag}")', smart_ui)


if __name__ == "__main__":
    unittest.main()

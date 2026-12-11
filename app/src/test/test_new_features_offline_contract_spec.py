import pathlib
import re
import sqlite3
import tempfile
import unittest


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]


def read_text(rel_path: str) -> str:
    return (REPO_ROOT / rel_path).read_text(encoding="utf-8")


def strip_kotlin_comments(src: str) -> str:
    src = re.sub(r"/\*[\s\S]*?\*/", "", src)
    src = re.sub(r"//.*", "", src)
    return src


class NewFeaturesOfflineContractSpecTest(unittest.TestCase):
    """Static & SQLite contract checks for Features 2, 3, 4, 5, 6, and 7."""

    def test_zero_banned_permissions_and_zero_flag_mutable_or_java_net_url(self) -> None:
        manifest = read_text("app/src/main/AndroidManifest.xml")
        self.assertIn('android.permission.INTERNET" tools:node="remove"', manifest)
        self.assertIn('android.permission.ACCESS_NETWORK_STATE" tools:node="remove"', manifest)
        self.assertNotIn("android.permission.READ_PHONE_STATE", manifest)
        self.assertEqual(len(re.findall(r"<activity\b", manifest)), 1)

        main_src_dir = REPO_ROOT / "app/src/main/java"
        for kt_path in main_src_dir.rglob("*.kt"):
            raw = kt_path.read_text(encoding="utf-8")
            cleaned = strip_kotlin_comments(raw)
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(len(re.findall(r"\bFLAG_MUTABLE\b", cleaned)), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotRegex(cleaned, r"\bFLAG_MUTABLE\b", f"FLAG_MUTABLE forbidden in {kt_path}")
            self.assertNotRegex(raw, r"\bjava\.net\.URL\b", f"java.net.URL forbidden in {kt_path}")
            self.assertNotIn("FLAG_SECURE", raw if "clearFlags" not in raw else raw.replace("clearFlags(WindowManager.LayoutParams.FLAG_SECURE)", ""))
            self.assertNotIn("SecureFlagPolicy.SecureOn", raw)

    def test_room_v3_migration_2_to_3_executes_cleanly_on_populated_sqlite_v2(self) -> None:
        db_raw = read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt")
        db_code = strip_kotlin_comments(db_raw)
        self.assertRegex(db_code, r"version\s*=\s*10")
        self.assertIn(".addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)", db_code)

        mig_match = re.search(
            r"val\s+MIGRATION_2_3\s*:\s*Migration\s*=\s*object\s*:\s*Migration\s*\(\s*2\s*,\s*3\s*\)\s*\{([\s\S]*?)\n\s{8}\}",
            db_code,
        )
        self.assertIsNotNone(mig_match, "MIGRATION_2_3 block not found")
        mig_body = mig_match.group(1)

        sql_statements: list[str] = []
        for stmt_match in re.finditer(r'db\.execSQL\s*\(\s*(?:"""([\s\S]*?)"""|"([^"]*)")', mig_body):
            raw_sql = stmt_match.group(1) if stmt_match.group(1) is not None else stmt_match.group(2)
            sql_statements.append(raw_sql.strip())
        self.assertGreaterEqual(len(sql_statements), 7)

        with tempfile.TemporaryDirectory() as tmpdir:
            conn = sqlite3.connect(pathlib.Path(tmpdir) / "v2_vault.db")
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
                    INSERT INTO sms_messages (
                        threadKey, rawAddress, body, bodySha256, timestampMillis,
                        isIncoming, isRead, isArchived, category, confidenceScore, classificationSource
                    ) VALUES ('NUM_9876543210', '+919876543210', 'Hi there', 'hash', 1700000000000, 1, 0, 0, 'PERSONAL', 1.0, 'SAVED_CONTACT');
                    """
                )
                for sql in sql_statements:
                    conn.execute(sql)
                conn.commit()

                tables = {r[0] for r in conn.execute("SELECT name FROM sqlite_master WHERE type='table'").fetchall()}
                self.assertIn("pinned_threads", tables)
                self.assertIn("starred_messages", tables)
                self.assertIn("scheduled_messages", tables)
                msg_count = conn.execute("SELECT COUNT(*) FROM sms_messages").fetchone()[0]
                self.assertEqual(msg_count, 1)
            finally:
                conn.close()

    def test_inline_reply_uses_explicit_remote_input_and_preserves_standard_actions(self) -> None:
        notif_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt"))
        self.assertIn("applyStandardActions(newBaseBuilder())", notif_code)
        self.assertIn("RemoteInput.Builder(KEY_TEXT_REPLY)", notif_code)
        self.assertIn("setPackage(appContext.packageName)", notif_code)
        self.assertIn("PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE", notif_code)
        self.assertIn("PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE", notif_code)

        receiver_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt"))
        self.assertIn("ACTION_INLINE_REPLY", receiver_code)
        self.assertIn("RemoteInput.getResultsFromIntent(intent)", receiver_code)
        self.assertNotIn("cancelAll(", receiver_code)
        self.assertNotIn("startActivity(", receiver_code)

    def test_all_new_feature_test_tags_and_contracts_present(self) -> None:
        row_item = read_text("app/src/main/java/com/example/ui/common/ThreadRowItem.kt")
        thread_detail = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        smart_components = read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt")
        settings_ui = read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt")
        messages_ui = read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        starred_ui = read_text("app/src/main/java/com/example/ui/starred/StarredVaultScreen.kt")

        self.assertIn('testTag("scam_warning_badge_${thread.threadKey}")', row_item)
        self.assertIn('testTag("smart_row_chip_${thread.threadKey}_$idx")', row_item)
        self.assertIn('testTag("pinned_indicator_${thread.threadKey}")', row_item)

        self.assertIn('testTag("scam_shield_banner")', smart_components)
        self.assertIn('testTag("scam_link_confirm_dialog")', smart_components)
        self.assertIn('testTag("scam_link_cancel_button")', smart_components)
        self.assertIn('testTag("scam_link_proceed_button")', smart_components)
        self.assertIn('testTag("sim_selector_pill")', smart_components)
        self.assertIn('testTag("sim_option_${slot.subscriptionId}")', smart_components)
        self.assertIn('testTag("schedule_sms_dialog")', smart_components)
        self.assertIn('testTag("schedule_preset_15m")', smart_components)
        self.assertIn('testTag("schedule_preset_1h")', smart_components)
        self.assertIn('testTag("schedule_preset_tomorrow_9am")', smart_components)
        self.assertIn('testTag("schedule_custom_datetime_button")', smart_components)
        self.assertIn('testTag("schedule_confirm_button")', smart_components)
        self.assertIn('testTag("schedule_cancel_button")', smart_components)
        self.assertIn('testTag("scheduled_sms_banner_${item.id}")', smart_components)
        self.assertIn('testTag("cancel_scheduled_sms_button_${item.id}")', smart_components)

        self.assertIn('testTag("scam_link_chip_${msg.id}_$idx")', thread_detail)
        self.assertIn('testTag("thread_pin_toggle_button")', thread_detail)
        self.assertIn('testTag("star_message_button_${msg.id}")', thread_detail)
        self.assertIn('testTag("schedule_sms_button")', thread_detail)

        self.assertIn('testTag("settings_theme_mode_card")', settings_ui)
        self.assertIn("theme_option_${mode.name.lowercase()}", settings_ui)

        self.assertIn('testTag("menu_starred_vault")', messages_ui)
        self.assertIn('testTag("thread_pin_action_${thread.threadKey}")', messages_ui)

        self.assertIn('testTag("starred_vault_screen")', starred_ui)
        self.assertIn('testTag("starred_vault_empty_state")', starred_ui)
        self.assertIn('testTag("starred_vault_item_${msg.id}")', starred_ui)
        self.assertIn('testTag("unstar_message_button_${msg.id}")', starred_ui)


if __name__ == "__main__":
    unittest.main()

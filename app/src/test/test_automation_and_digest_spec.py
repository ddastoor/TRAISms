import pathlib
import re
import unittest
import xml.etree.ElementTree as ET
from manifest_queries_invariant import assert_only_tts_queries

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
MAIN_DIR = REPO_ROOT / "app" / "src" / "main"
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def read_text(rel_path: str) -> str:
    return (REPO_ROOT / rel_path).read_text(encoding="utf-8")


def strip_kotlin_comments(src: str) -> str:
    pattern = re.compile(r'"(?:\\.|[^"\\])*"|/\*[\s\S]*?\*/|//[^\n]*')
    return pattern.sub(lambda m: m.group(0) if m.group(0).startswith('"') else "", src)


class AutomationAndDigestSpecTest(unittest.TestCase):
    """Spec-anchored static, schema, backup, and offline-security checks for Release 4 Automation & Daily Digest."""

    def test_room_v9_migration_and_trai_backup_support_automation_rules_and_digest(self) -> None:
        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*11")
        self.assertIn("AutomationRuleEntity::class", db_code)
        self.assertIn("MIGRATION_8_9", db_code)
        self.assertIn("CREATE TABLE IF NOT EXISTS `automation_rules`", db_code)
        self.assertIn(
            ".addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)",
            db_code,
        )

        backup_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt"))
        self.assertIn("data class AutomationRuleBackupRecord", backup_code)
        self.assertIn("val automationRules: List<AutomationRuleBackupRecord> = emptyList()", backup_code)
        self.assertIn("val dailyDigestEnabled: Boolean = false", backup_code)

        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        self.assertIn("InboxAutomationEngine.evaluate(", repo_code)
        self.assertIn("automationRules = automationRuleRecords", repo_code)
        self.assertIn("observeAutomationRules()", repo_code)

    def test_automation_and_digest_files_are_100_percent_offline_with_zero_flag_secure_or_mutable(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)
        assert_only_tts_queries(self, manifest_root)

        for rel in (
            "app/src/main/java/com/example/domain/automation/InboxAutomationEngine.kt",
            "app/src/main/java/com/example/domain/automation/DailyDigestEngine.kt",
            "app/src/main/java/com/example/worker/DailyDigestWorker.kt",
            "app/src/main/java/com/example/ui/automation/AutomationAndDigestScreen.kt",
        ):
            src = strip_kotlin_comments(read_text(rel))
            self.assertNotIn("FLAG_SECURE", src, f"Unexpected FLAG_SECURE in {rel}")
            self.assertNotIn("FLAG_MUTABLE", src, f"Unexpected FLAG_MUTABLE in {rel}")
            self.assertNotIn("SecureFlagPolicy.SecureOn", src, f"Unexpected SecureOn in {rel}")
            self.assertNotIn("HttpURLConnection", src, f"Unexpected network class in {rel}")
            self.assertNotIn("okhttp3", src, f"Unexpected okhttp3 in {rel}")
            self.assertNotIn("retrofit2", src, f"Unexpected retrofit2 in {rel}")

        # Verify SmsNotificationHelper keeps strictly 1 FLAG_MUTABLE (inline reply only) and adds CHANNEL_DIGEST
        notif_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt"))
        self.assertEqual(notif_code.count("FLAG_MUTABLE"), 1)
        self.assertIn("CHANNEL_DIGEST", notif_code)
        self.assertIn("fun postDailyDigestNotification(", notif_code)

    def test_entry_points_and_navigation_wired_for_automation_and_digest(self) -> None:
        messages_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn('testTag("menu_automation_rules")', messages_code)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("object AutomationAndDigestRoute", main_code)
        self.assertIn("composable<AutomationAndDigestRoute>", main_code)

        screen_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/automation/AutomationAndDigestScreen.kt"))
        # Full-width dialogs go through FullWidthAlertDialog: usePlatformDefaultWidth = false ran tall dialogs
        # off the bottom of the screen on Android 15+ (see test_dialog_window_sizing_spec.py).
        self.assertIn("FullWidthAlertDialog(", screen_code)
        self.assertNotIn("usePlatformDefaultWidth = false", screen_code)


if __name__ == "__main__":
    unittest.main()

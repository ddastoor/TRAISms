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
    no_block = re.sub(r"/\*[\s\S]*?\*/", "", src)
    return re.sub(r"//.*", "", no_block)


class MoneyAndBillsHubSpecTest(unittest.TestCase):
    """Spec-anchored static, schema, backup, and offline-security checks for Money & Bill Radar Hub."""

    def test_room_v7_migration_and_trai_backup_support_bill_payment_states(self) -> None:
        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*10")
        self.assertIn("BillPaymentStateEntity::class", db_code)
        self.assertIn("MIGRATION_6_7", db_code)
        self.assertIn("CREATE TABLE IF NOT EXISTS `bill_payment_states`", db_code)

        backup_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt"))
        self.assertIn("data class BillPaymentBackupRecord", backup_code)
        self.assertIn("val billPaymentStates: List<BillPaymentBackupRecord> = emptyList()", backup_code)

    def test_money_and_bills_files_are_100_percent_offline_with_zero_flag_secure_or_queries(self) -> None:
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
            "app/src/main/java/com/example/domain/finance/MoneyAndBillAnalyticsEngine.kt",
            "app/src/main/java/com/example/ui/finance/MoneyAndBillsScreen.kt",
        ):
            src = strip_kotlin_comments(read_text(rel))
            self.assertNotIn("FLAG_SECURE", src)
            self.assertNotIn("FLAG_MUTABLE", src)
            self.assertNotIn("SecureFlagPolicy.SecureOn", src)
            self.assertNotIn("HttpURLConnection", src)
            self.assertNotIn("okhttp3", src)
            self.assertNotIn("retrofit2", src)

    def test_entry_points_wired_in_messages_screen_and_main_activity(self) -> None:
        messages_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn('testTag("txn_money_summary_strip")', messages_code)
        self.assertIn('testTag("menu_money_and_bills")', messages_code)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("object MoneyAndBillsRoute", main_code)
        self.assertIn("composable<MoneyAndBillsRoute>", main_code)


if __name__ == "__main__":
    unittest.main()

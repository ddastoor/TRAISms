import pathlib
import re
import unittest
import xml.etree.ElementTree as ET
from manifest_queries_invariant import assert_only_tts_queries

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read_text(rel_path: str) -> str:
    return (REPO_ROOT / rel_path).read_text(encoding="utf-8")


class PrivacyVaultBlocklistVipRelease1SpecTest(unittest.TestCase):
    def test_room_v10_migration_and_trai_backup_support_vault_blocklist_vip(self) -> None:
        db_code = read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt")
        self.assertIn("version = 11", db_code)
        for token in (
            "LockedThreadEntity::class",
            "BlockedSenderEntity::class",
            "VipSenderEntity::class",
            "MIGRATION_9_10",
            "locked_threads",
            "blocked_senders",
            "vip_senders",
        ):
            self.assertIn(token, db_code)

        backup_code = read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt")
        for token in (
            "LockedThreadBackupRecord",
            "BlockedSenderBackupRecord",
            "VipSenderBackupRecord",
            "lockedThreads",
            "blockedSenders",
            "vipSenders",
            "quietHoursEnabled",
        ):
            self.assertIn(token, backup_code)

    def test_entry_points_and_isolation_wired_in_main_activity_widget_and_digest(self) -> None:
        main_activity = read_text("app/src/main/java/com/example/MainActivity.kt")
        for token in (
            "object LockedVaultRoute",
            "object BlockedAndSpamRoute",
            "LockedVaultScreen(",
            "BlockedAndSpamScreen(",
            "EXTRA_OPEN_LOCKED_VAULT",
            "launchLockedVaultBiometricUnlock",
        ):
            self.assertIn(token, main_activity)

        widget_code = read_text("app/src/main/java/com/example/widget/TraiSmsHomeWidgetProvider.kt")
        self.assertIn("lockedThreadDao()", widget_code)
        self.assertIn("blockedSenderDao()", widget_code)

        digest_worker = read_text("app/src/main/java/com/example/worker/DailyDigestWorker.kt")
        self.assertIn("lockedThreadDao()", digest_worker)
        self.assertIn("blockedSenderDao()", digest_worker)

    def test_release1_preserves_zero_network_single_activity_and_zero_flag_secure(self) -> None:
        manifest_path = REPO_ROOT / "app/src/main/AndroidManifest.xml"
        root = ET.parse(manifest_path).getroot()
        app_elem = root.find("application")
        self.assertIsNotNone(app_elem)
        activities = app_elem.findall("activity")
        self.assertEqual(1, len(activities))
        self.assertEqual(".MainActivity", activities[0].attrib.get(f"{ANDROID_NS}name"))
        assert_only_tts_queries(self, root)

        for rel in (
            "app/src/main/java/com/example/domain/security/PrivacyAndFocusPolicy.kt",
            "app/src/main/java/com/example/ui/privacy/LockedVaultScreen.kt",
            "app/src/main/java/com/example/ui/privacy/BlockedAndSpamScreen.kt",
        ):
            src = read_text(rel)
            self.assertNotIn("FLAG_SECURE", src)
            self.assertIsNone(re.search(r"\b(okhttp|retrofit|HttpURLConnection|java\.net\.URL)\b", src))


if __name__ == "__main__":
    unittest.main()

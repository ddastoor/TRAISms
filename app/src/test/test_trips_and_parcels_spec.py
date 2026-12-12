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


class TripsAndParcelsHubSpecTest(unittest.TestCase):
    """Spec-anchored static, schema, backup, and offline-security checks for Trips, Parcels & Tickets Hub."""

    def test_room_v8_migration_and_trai_backup_support_parcel_delivery_states(self) -> None:
        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*11")
        self.assertIn("ParcelDeliveryStateEntity::class", db_code)
        self.assertIn("MIGRATION_7_8", db_code)
        self.assertIn("CREATE TABLE IF NOT EXISTS `parcel_delivery_states`", db_code)
        self.assertIn(
            ".addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11)",
            db_code,
        )

        backup_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt"))
        self.assertIn("data class ParcelDeliveryBackupRecord", backup_code)
        self.assertIn("val parcelDeliveryStates: List<ParcelDeliveryBackupRecord> = emptyList()", backup_code)

        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        self.assertIn("observeParcelDeliveryStates()", repo_code)
        self.assertIn("setParcelDeliveryStatus(", repo_code)
        self.assertIn("parcelDeliveryStateDao()?.deleteByMessageId(", repo_code)
        self.assertIn("parcelDeliveryStateDao()?.deleteAllStates()", repo_code)
        self.assertIn("parcelDeliveryStates = parcelDeliveryRecords", repo_code)

    def test_trips_and_parcels_files_are_100_percent_offline_with_zero_flag_secure_or_queries(self) -> None:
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
            "app/src/main/java/com/example/domain/travel/TripsAndParcelsEngine.kt",
            "app/src/main/java/com/example/ui/travel/TripsAndParcelsScreen.kt",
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
        self.assertIn('testTag("svc_trips_parcels_strip")', messages_code)
        self.assertIn('testTag("menu_trips_and_parcels")', messages_code)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("object TripsAndParcelsRoute", main_code)
        self.assertIn("composable<TripsAndParcelsRoute>", main_code)

        screen_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/travel/TripsAndParcelsScreen.kt"))
        self.assertIn("ScamLinkConfirmDialog", screen_code)
        # Full-width dialogs go through FullWidthAlertDialog: usePlatformDefaultWidth = false ran tall dialogs
        # off the bottom of the screen on Android 15+ (see test_dialog_window_sizing_spec.py).
        self.assertIn("FullWidthAlertDialog(", screen_code)
        self.assertNotIn("usePlatformDefaultWidth = false", screen_code)


if __name__ == "__main__":
    unittest.main()

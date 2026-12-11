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


class SmsReminderFeatureSpecTest(unittest.TestCase):
    """Spec-anchored static, manifest, schema, and security contract checks for SMS Remind."""

    def test_manifest_declares_offline_alarm_receivers_without_network_or_queries(self) -> None:
        root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        granted = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)
        assert_only_tts_queries(self, root)

        for required in (
            "com.android.alarm.permission.SET_ALARM",
            "android.permission.SCHEDULE_EXACT_ALARM",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.VIBRATE",
        ):
            self.assertIn(required, granted, f"Missing offline reminder permission {required}")

        app_elem = root.find("application")
        self.assertIsNotNone(app_elem)
        receivers = {
            el.attrib.get(f"{ANDROID_NS}name"): el
            for el in app_elem.findall("receiver")
        }
        rem_receiver = receivers.get(".data.sms.SmsReminderReceiver")
        self.assertIsNotNone(rem_receiver)
        self.assertEqual(rem_receiver.attrib.get(f"{ANDROID_NS}exported"), "false")

        boot_receiver = receivers.get(".data.sms.SmsReminderBootReceiver")
        self.assertIsNotNone(boot_receiver)
        self.assertEqual(boot_receiver.attrib.get(f"{ANDROID_NS}exported"), "true")
        boot_actions = {
            a.attrib.get(f"{ANDROID_NS}name")
            for a in boot_receiver.findall("intent-filter/action")
        }
        self.assertTrue(
            {
                "android.intent.action.BOOT_COMPLETED",
                "android.intent.action.MY_PACKAGE_REPLACED",
                "android.intent.action.TIME_SET",
                "android.intent.action.TIMEZONE_CHANGED",
                "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
            }.issubset(boot_actions)
        )

    def test_remind_pill_positioned_immediately_next_to_send_to_and_preserves_bubbles(self) -> None:
        thread_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        )
        send_to_idx = thread_code.find('testTag("send_to_action_${msg.id}")')
        remind_idx = thread_code.find('testTag("remind_action_${msg.id}")')
        delete_idx = thread_code.find('testTag("delete_single_msg_${msg.id}")')
        self.assertGreater(send_to_idx, 0)
        self.assertGreater(remind_idx, send_to_idx, "Remind pill must appear right next to Send To pill")
        self.assertGreater(delete_idx, remind_idx, "Remind pill must precede Delete icon in under-bubble row")

        # Existing SMS bubbles untouched
        self.assertIn("IphoneIncomingBubbleBg", thread_code)
        self.assertIn("IphoneOutgoingBubbleBg", thread_code)

        # Reminder dialog & Reminders screen exist with zero FLAG_SECURE and zero FLAG_MUTABLE
        for rel in (
            "app/src/main/java/com/example/data/sms/SmsReminderScheduler.kt",
            "app/src/main/java/com/example/data/sms/SmsReminderReceiver.kt",
            "app/src/main/java/com/example/data/sms/SmsReminderBootReceiver.kt",
            "app/src/main/java/com/example/ui/common/SmsReminderDialog.kt",
            "app/src/main/java/com/example/ui/reminders/RemindersScreen.kt",
        ):
            src = strip_kotlin_comments(read_text(rel))
            self.assertNotIn("FLAG_SECURE", src)
            self.assertNotIn("FLAG_MUTABLE", src)
            self.assertNotIn("SecureFlagPolicy.SecureOn", src)
            self.assertNotIn("HttpURLConnection", src)
            self.assertNotIn("okhttp3", src)

    def test_room_v6_migration_and_trai_backup_support_reminders(self) -> None:
        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*11")
        self.assertIn("SmsReminderEntity::class", db_code)
        self.assertIn("MIGRATION_5_6", db_code)
        self.assertIn("CREATE TABLE IF NOT EXISTS `sms_reminders`", db_code)

        backup_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt"))
        self.assertIn("data class SmsReminderBackupRecord", backup_code)
        self.assertIn("val reminders: List<SmsReminderBackupRecord> = emptyList()", backup_code)


if __name__ == "__main__":
    unittest.main()

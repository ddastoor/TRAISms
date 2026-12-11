import pathlib
import unittest
import xml.etree.ElementTree as ET
from manifest_queries_invariant import assert_only_tts_queries

ROOT = pathlib.Path(__file__).resolve().parents[3]
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read_text(rel_path: str) -> str:
    return (ROOT / rel_path).read_text(encoding="utf-8")


class ScheduledSmsAlarmAndBatteryOptimizationSpecTest(unittest.TestCase):
    """Scheduled sending is gone (v1.0.79) and stays gone; Settings battery guidance contracts.

    Google Play Protect blocked MySms v1.0.77 as a "Harmful app": sending SMS without a tap at send time (scheduled
    and repeating messages) is the pattern it associates with SMS-fraud apps, so the app no longer sends in the
    background.
    """

    def test_manifest_has_no_scheduled_sms_receiver_and_no_extra_permissions(self):
        manifest_text = read_text("app/src/main/AndroidManifest.xml")
        root = ET.fromstring(manifest_text)

        self.assertNotIn(
            "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            manifest_text,
            "Must NOT request privileged REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission",
        )
        assert_only_tts_queries(self, root)

        app = root.find("application")
        self.assertIsNotNone(app)
        receivers = {r.attrib.get(f"{ANDROID_NS}name"): r for r in app.findall("receiver")}
        self.assertNotIn(".data.sms.ScheduledSmsAlarmReceiver", receivers)

    def test_scheduled_sending_is_removed_and_leftovers_are_retired(self):
        for removed in (
            "app/src/main/java/com/example/data/sms/ScheduledSmsAlarmScheduler.kt",
            "app/src/main/java/com/example/data/sms/ScheduledSmsAlarmReceiver.kt",
            "app/src/main/java/com/example/worker/ScheduledSmsWorker.kt",
        ):
            self.assertFalse((ROOT / removed).exists(), f"{removed} must stay deleted")

        for screen in ("ThreadDetailScreen.kt", "ComposeSmsScreen.kt"):
            ui = read_text(f"app/src/main/java/com/example/ui/thread/{screen}")
            self.assertNotIn("schedule_sms_button", ui)
            self.assertNotIn("ScheduleSmsDialog", ui)

        repo = read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")
        self.assertNotIn("suspend fun scheduleSms(", repo)
        self.assertIn("suspend fun retireScheduledSending()", repo)
        self.assertIn("ScheduledSmsStatus.CANCELED", repo)
        self.assertIn("postScheduledSendingRemovedNotification(previews)", repo)
        self.assertIn("container.smsRepository.retireScheduledSending()", read_text("app/src/main/java/com/example/TraiSmsApp.kt"))

        work_sched = read_text("app/src/main/java/com/example/worker/WorkScheduler.kt")
        self.assertIn("fun cancelLegacyScheduledSms(context: Context)", work_sched)
        self.assertIn("PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE", work_sched)
        self.assertNotIn("FLAG_MUTABLE", work_sched)

        # No background worker may send an SMS or MMS: every send starts from a user's tap.
        for worker in (ROOT / "app/src/main/java/com/example/worker").glob("*.kt"):
            code = worker.read_text(encoding="utf-8")
            for send in ("sendOutgoingSms(", "sendOutgoingMms(", "sendTextMessage(", "sendMultipartTextMessage("):
                self.assertNotIn(send, code, f"{worker.name} must not send messages in the background")

    def test_battery_helper_and_settings_ui_contracts(self):
        helper = read_text("app/src/main/java/com/example/data/sms/BatteryOptimizationHelper.kt")
        self.assertIn("isIgnoringBatteryOptimizations", helper)
        self.assertIn("ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS", helper)
        self.assertIn("ACTION_APPLICATION_DETAILS_SETTINGS", helper)
        self.assertNotIn("ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", helper)

        settings = read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt")
        self.assertIn("settings_battery_optimization_card", settings)
        self.assertIn("settings_battery_optimization_status_badge", settings)
        self.assertIn("settings_open_battery_optimization_button", settings)
        self.assertIn("LifecycleEventEffect(Lifecycle.Event.ON_RESUME)", settings)


if __name__ == "__main__":
    unittest.main()

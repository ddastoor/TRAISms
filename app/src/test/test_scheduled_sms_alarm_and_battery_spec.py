import pathlib
import unittest
import xml.etree.ElementTree as ET
from manifest_queries_invariant import assert_only_tts_queries

ROOT = pathlib.Path(__file__).resolve().parents[3]
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read_text(rel_path: str) -> str:
    return (ROOT / rel_path).read_text(encoding="utf-8")


class ScheduledSmsAlarmAndBatteryOptimizationSpecTest(unittest.TestCase):
    """Static & security contracts for Doze-proof Scheduled SMS alarms and Settings battery guidance."""

    def test_manifest_registers_non_exported_scheduled_sms_receiver_with_zero_extra_permissions(self):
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
        self.assertIn(".data.sms.ScheduledSmsAlarmReceiver", receivers)
        self.assertEqual(
            receivers[".data.sms.ScheduledSmsAlarmReceiver"].attrib.get(f"{ANDROID_NS}exported"),
            "false",
        )

    def test_scheduler_receiver_worker_and_boot_resync_contracts(self):
        scheduler = read_text("app/src/main/java/com/example/data/sms/ScheduledSmsAlarmScheduler.kt")
        self.assertIn("PendingIntent.FLAG_IMMUTABLE", scheduler)
        self.assertNotIn("FLAG_MUTABLE", scheduler)
        self.assertIn("setExactAndAllowWhileIdle", scheduler)
        self.assertIn("setAndAllowWhileIdle", scheduler)

        receiver = read_text("app/src/main/java/com/example/data/sms/ScheduledSmsAlarmReceiver.kt")
        self.assertIn("withTimeout(", receiver)
        self.assertIn("runCatching { pendingResult?.finish() }", receiver)
        self.assertIn("ScheduledSmsWorker.dispatchDueMessages(app)", receiver)

        worker = read_text("app/src/main/java/com/example/worker/ScheduledSmsWorker.kt")
        self.assertIn("dispatchMutex.withLock", worker)

        boot = read_text("app/src/main/java/com/example/data/sms/SmsReminderBootReceiver.kt")
        self.assertIn("syncPendingScheduledSmsWork()", boot)

        work_sched = read_text("app/src/main/java/com/example/worker/WorkScheduler.kt")
        self.assertIn("ScheduledSmsAlarmScheduler.scheduleNextAlarm", work_sched)
        self.assertIn("ScheduledSmsAlarmScheduler.cancelScheduledAlarm", work_sched)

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

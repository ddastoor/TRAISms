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


class PowerUpsAndWidgetSpecTest(unittest.TestCase):
    """Spec-anchored static, manifest, and offline-security checks for Release 3 Power-Ups & Home-Screen Widget."""

    def test_manifest_registers_offline_home_widget_preserving_single_activity_and_zero_network_or_queries(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()

        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)
        assert_only_tts_queries(self, manifest_root)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        receivers = {r.attrib.get(f"{ANDROID_NS}name"): r for r in app_elem.findall("receiver")}
        self.assertIn(".widget.TraiSmsHomeWidgetProvider", receivers)
        widget_rec = receivers[".widget.TraiSmsHomeWidgetProvider"]
        # Not exported: the system AppWidget service can still deliver updates, but other apps can't send the
        # widget's refresh / copy-OTP actions.
        self.assertEqual(widget_rec.attrib.get(f"{ANDROID_NS}exported"), "false")

        actions = [
            a.attrib.get(f"{ANDROID_NS}name")
            for flt in widget_rec.findall("intent-filter")
            for a in flt.findall("action")
        ]
        self.assertIn("android.appwidget.action.APPWIDGET_UPDATE", actions)

        meta = widget_rec.find("meta-data")
        self.assertIsNotNone(meta)
        self.assertEqual(meta.attrib.get(f"{ANDROID_NS}name"), "android.appwidget.provider")
        self.assertEqual(meta.attrib.get(f"{ANDROID_NS}resource"), "@xml/traisms_home_widget_info")

        # Validate widget XML files are well-formed
        ET.parse(MAIN_DIR / "res" / "xml" / "traisms_home_widget_info.xml")
        ET.parse(MAIN_DIR / "res" / "layout" / "widget_traisms_home.xml")

    def test_powerups_and_widget_files_have_zero_flag_secure_flag_mutable_or_network_imports(self) -> None:
        for rel in (
            "app/src/main/java/com/example/widget/TraiSmsHomeWidgetProvider.kt",
            "app/src/main/java/com/example/data/sms/OfflineSmsTtsSpeaker.kt",
            "app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt",
            "app/src/main/java/com/example/ui/common/SmartActionComponents.kt",
            "app/src/main/java/com/example/ui/thread/MmsUiComponents.kt",
        ):
            src = strip_kotlin_comments(read_text(rel))
            self.assertNotIn("FLAG_SECURE", src, f"Unexpected FLAG_SECURE in {rel}")
            self.assertNotIn("FLAG_MUTABLE", src, f"Unexpected FLAG_MUTABLE in {rel}")
            self.assertNotIn("SecureFlagPolicy.SecureOn", src, f"Unexpected SecureOn in {rel}")
            self.assertNotIn("HttpURLConnection", src, f"Unexpected network class in {rel}")
            self.assertNotIn("okhttp3", src, f"Unexpected okhttp3 in {rel}")
            self.assertNotIn("retrofit2", src, f"Unexpected retrofit2 in {rel}")

    def test_gmail_translate_photos_drive_tts_and_widget_deep_link_contracts_present(self) -> None:
        helper = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt"))
        for token in (
            'PACKAGE_GOOGLE_TRANSLATE = "com.google.android.apps.translate"',
            'PACKAGE_GOOGLE_PHOTOS = "com.google.android.apps.photos"',
            'PACKAGE_GOOGLE_DRIVE = "com.google.android.apps.docs"',
            "GMAIL(",
            "GOOGLE_TRANSLATE(",
            "fun launchGoogleTranslate(",
            "fun launchOpenInGooglePhotos(",
            "fun launchSaveToGoogleDrive(",
        ):
            self.assertIn(token, helper)

        mms_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt"))
        self.assertIn('testTag("open_mms_photos_${messageId}_$attIndex")', mms_ui)
        self.assertIn('testTag("save_mms_drive_${messageId}_$attIndex")', mms_ui)

        thread_detail = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        self.assertIn("OfflineSmsTtsSpeaker", thread_detail)
        self.assertIn('testTag("tts_reading_banner")', thread_detail)
        self.assertIn('testTag("tts_stop_button")', thread_detail)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("TraiSmsHomeWidgetProvider.EXTRA_WIDGET_DESTINATION", main_code)
        self.assertIn("TraiSmsHomeWidgetProvider.WIDGET_DEST_REMINDERS", main_code)
        self.assertIn("TraiSmsHomeWidgetProvider.WIDGET_DEST_PERSONAL", main_code)


if __name__ == "__main__":
    unittest.main()

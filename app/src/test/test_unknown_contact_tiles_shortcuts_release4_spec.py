import pathlib
import re
import unittest
import xml.etree.ElementTree as ET
from manifest_queries_invariant import assert_only_tts_queries

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"


def read_text(rel_path: str) -> str:
    p = REPO_ROOT / rel_path
    if not p.exists():
        raise AssertionError(f"Expected file does not exist: {rel_path}")
    return p.read_text(encoding="utf-8")


class UnknownContactTilesAndShortcutsRelease4SpecTest(unittest.TestCase):
    """Static, manifest, security, and wiring specs for Release 4 (#9 + #10)."""

    def test_release4_files_exist_and_stay_strictly_offline(self) -> None:
        release4_files = [
            "app/src/main/java/com/example/domain/classifier/UnknownContactNameExtractor.kt",
            "app/src/main/java/com/example/tile/QuickSettingsTileController.kt",
            "app/src/main/java/com/example/tile/QuietModeTileService.kt",
            "app/src/main/java/com/example/tile/CopyLatestOtpTileService.kt",
            "app/src/main/res/xml/shortcuts.xml",
            "app/src/main/res/drawable/ic_qs_quiet_mode.xml",
            "app/src/main/res/drawable/ic_qs_copy_otp.xml",
            "app/src/main/res/drawable/ic_shortcut_compose.xml",
            "app/src/main/res/drawable/ic_shortcut_money.xml",
            "app/src/main/res/drawable/ic_shortcut_reminders.xml",
            "app/src/main/res/drawable/ic_shortcut_vault.xml",
        ]
        for rel in release4_files:
            content = read_text(rel)
            for banned in ("java.net.", "okhttp3", "retrofit2", "FLAG_SECURE", "FLAG_MUTABLE"):
                self.assertNotIn(banned, content, f"Banned token {banned} found in {rel}")

    def test_manifest_preserves_security_invariants_and_binds_qs_tiles_with_system_permission(self) -> None:
        manifest_text = read_text("app/src/main/AndroidManifest.xml")
        self.assertEqual(len(re.findall(r"<activity\b", manifest_text)), 1)
        assert_only_tts_queries(self, manifest_text)
        self.assertIn('android:name="android.permission.INTERNET" tools:node="remove"', manifest_text)
        self.assertIn('android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove"', manifest_text)

        root = ET.fromstring(manifest_text)
        app_el = root.find("application")
        self.assertIsNotNone(app_el)

        # MainActivity registers @xml/shortcuts
        main_activity = app_el.find("activity")
        self.assertIsNotNone(main_activity)
        shortcut_meta = [
            m for m in main_activity.findall("meta-data")
            if m.attrib.get(f"{ANDROID_NS}name") == "android.app.shortcuts"
        ]
        self.assertEqual(len(shortcut_meta), 1)
        self.assertEqual(shortcut_meta[0].attrib.get(f"{ANDROID_NS}resource"), "@xml/shortcuts")

        # Both Quick Settings TileServices are protected by BIND_QUICK_SETTINGS_TILE
        services = {s.attrib.get(f"{ANDROID_NS}name"): s for s in app_el.findall("service")}
        for tile_svc_name in (".tile.QuietModeTileService", ".tile.CopyLatestOtpTileService"):
            svc = services.get(tile_svc_name)
            self.assertIsNotNone(svc, f"Missing Quick Settings tile service {tile_svc_name}")
            self.assertEqual(svc.attrib.get(f"{ANDROID_NS}exported"), "true")
            self.assertEqual(
                svc.attrib.get(f"{ANDROID_NS}permission"),
                "android.permission.BIND_QUICK_SETTINGS_TILE",
            )
            actions = [
                a.attrib.get(f"{ANDROID_NS}name")
                for a in svc.findall("intent-filter/action")
            ]
            self.assertIn("android.service.quicksettings.action.QS_TILE", actions)

    def test_shortcuts_xml_defines_four_valid_shortcuts_targeting_main_activity(self) -> None:
        shortcuts_xml = read_text("app/src/main/res/xml/shortcuts.xml")
        strings_xml = read_text("app/src/main/res/values/strings.xml")
        strings_root = ET.fromstring(strings_xml)
        string_map = {el.attrib["name"]: (el.text or "") for el in strings_root.findall("string")}

        root = ET.fromstring(shortcuts_xml)
        shortcuts = root.findall("shortcut")
        self.assertEqual(len(shortcuts), 4, "Expected exactly 4 static launcher shortcuts")

        expected_actions = {
            "com.traisms.app.action.SHORTCUT_COMPOSE",
            "com.traisms.app.action.SHORTCUT_MONEY_BILLS",
            "com.traisms.app.action.SHORTCUT_REMINDERS",
            "com.traisms.app.action.SHORTCUT_LOCKED_VAULT",
        }
        seen_actions = set()
        for sc in shortcuts:
            self.assertEqual(sc.attrib.get(f"{ANDROID_NS}enabled"), "true")
            short_ref = sc.attrib.get(f"{ANDROID_NS}shortcutShortLabel", "").removeprefix("@string/")
            long_ref = sc.attrib.get(f"{ANDROID_NS}shortcutLongLabel", "").removeprefix("@string/")
            self.assertIn(short_ref, string_map)
            self.assertIn(long_ref, string_map)
            self.assertLessEqual(len(string_map[short_ref]), 10)
            self.assertLessEqual(len(string_map[long_ref]), 25)

            intent_el = sc.find("intent")
            self.assertIsNotNone(intent_el)
            self.assertEqual(intent_el.attrib.get(f"{ANDROID_NS}targetPackage"), "com.traisms.app")
            self.assertEqual(intent_el.attrib.get(f"{ANDROID_NS}targetClass"), "com.example.MainActivity")
            seen_actions.add(intent_el.attrib.get(f"{ANDROID_NS}action"))

        self.assertEqual(seen_actions, expected_actions)

    def test_release4_wiring_across_thread_main_activity_settings_widget_and_viewmodel(self) -> None:
        thread_ui = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        self.assertIn("UnknownContactNameExtractor.extractSuggestion(", thread_ui)
        self.assertIn("SuggestedContactNameBanner(", thread_ui)
        self.assertIn("refreshContactsOnResume = true", thread_ui)

        main_activity = read_text("app/src/main/java/com/example/MainActivity.kt")
        self.assertIn("TraiSmsLauncherShortcuts.ACTION_SHORTCUT_COMPOSE", main_activity)
        self.assertIn("TraiSmsLauncherShortcuts.ACTION_SHORTCUT_MONEY_BILLS", main_activity)
        self.assertIn("TraiSmsLauncherShortcuts.ACTION_SHORTCUT_REMINDERS", main_activity)
        self.assertIn("TraiSmsLauncherShortcuts.ACTION_SHORTCUT_LOCKED_VAULT", main_activity)

        settings_ui = read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt")
        self.assertIn("settings_add_quiet_tile_button", settings_ui)
        self.assertIn("settings_add_otp_tile_button", settings_ui)
        self.assertIn("QuickSettingsTileUpdater.requestAddQuietModeTile", settings_ui)
        self.assertIn("QuickSettingsTileUpdater.requestAddCopyOtpTile", settings_ui)

        widget_code = read_text("app/src/main/java/com/example/widget/TraiSmsHomeWidgetProvider.kt")
        self.assertIn("QuickSettingsTileUpdater.requestCopyOtpTileUpdate", widget_code)

        vm_code = read_text("app/src/main/java/com/example/ui/MainViewModel.kt")
        self.assertIn("QuickSettingsTileUpdater.requestQuietModeTileUpdate", vm_code)


if __name__ == "__main__":
    unittest.main()

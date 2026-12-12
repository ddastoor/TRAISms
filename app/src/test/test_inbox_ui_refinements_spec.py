import pathlib
import re
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and line comments while preserving single and triple-quoted strings."""
    pattern = re.compile(
        r'"""[\s\S]*?"""'
        r'|"(?:\\.|[^"\\])*"'
        r"|/\*[\s\S]*?\*/"
        r"|//[^\n]*"
    )
    return pattern.sub(
        lambda m: m.group(0) if m.group(0).startswith('"') else "",
        source,
    )


def read_text(rel_path: str) -> str:
    path = REPO_ROOT / rel_path
    if not path.is_file():
        raise AssertionError(f"Expected file does not exist: {rel_path}")
    return path.read_text(encoding="utf-8")


def srgb_channel_to_linear(c: float) -> float:
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4


def relative_luminance(rgb: tuple[int, int, int]) -> float:
    r, g, b = (v / 255.0 for v in rgb)
    return (
        0.2126 * srgb_channel_to_linear(r)
        + 0.7152 * srgb_channel_to_linear(g)
        + 0.0722 * srgb_channel_to_linear(b)
    )


def wcag_contrast_ratio(rgb1: tuple[int, int, int], rgb2: tuple[int, int, int]) -> float:
    l1 = max(relative_luminance(rgb1), relative_luminance(rgb2))
    l2 = min(relative_luminance(rgb1), relative_luminance(rgb2))
    return (l1 + 0.05) / (l2 + 0.05)


class InboxUiRefinementsSpecTest(unittest.TestCase):
    """Static source, XML, and security contract assertions for Inbox UI refinements (a)-(e)."""

    def test_a_auto_delete_otp_and_promo_removed_from_messages_and_exclusive_to_settings(self) -> None:
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        settings_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt")
        )
        main_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/MainActivity.kt")
        )
        strings_root = ET.parse(MAIN_DIR / "res" / "values" / "strings.xml").getroot()
        string_names = {el.attrib.get("name") for el in strings_root.findall("string")}

        # MessagesScreen must have zero auto-delete bars, chips, or AutoDelete icon
        for forbidden in (
            "inbox_auto_delete_bar",
            "inbox_otp_preset_",
            "inbox_promo_preset_",
            "Icons.Outlined.AutoDelete",
            "inbox_auto_delete_otp_label",
            "inbox_auto_delete_promo_label",
        ):
            self.assertNotIn(forbidden, messages_code, f"MessagesScreen must not contain {forbidden}")

        self.assertNotIn("inbox_auto_delete_otp_label", string_names)
        self.assertNotIn("inbox_auto_delete_promo_label", string_names)

        # MainActivity must not pass auto-delete callbacks or days into MessagesScreen(...)
        messages_call = re.search(r"MessagesScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code)
        self.assertIsNotNone(messages_call, "Expected MessagesScreen(...) call in MainActivity.kt")
        for omitted in (
            "promoAutoDeleteDays",
            "otpAutoDeleteDays",
            "onUpdatePromoAutoDelete",
            "onUpdateOtpAutoDelete",
            "activeRegionBadge",
        ):
            self.assertNotIn(
                omitted,
                messages_call.group(1),
                f"MainActivity should omit {omitted} from MessagesScreen(...)",
            )

        # SettingsScreen must expose the single consolidated Auto-Delete card with ALL + 8 section radios and 7 presets (0..90)
        self.assertIn('testTag("settings_consolidated_auto_delete_card")', settings_code)
        self.assertIn('testTag("auto_delete_section_radio_ALL")', settings_code)
        self.assertIn('testTag("auto_delete_section_radio_${category.name}")', settings_code)
        self.assertIn('testTag("auto_delete_preset_$days")', settings_code)
        self.assertNotIn("settings_promo_auto_delete_card", settings_code)
        self.assertNotIn("settings_otp_auto_delete_card", settings_code)
        self.assertNotIn("promo_preset_", settings_code)
        self.assertNotIn("otp_preset_", settings_code)
        # Personal / bank / service periods are confirmed first (they delete history for good), then applied.
        self.assertIn("onUpdateSectionAutoDelete(category, days)", settings_code)
        self.assertIn("auto_delete_confirm_button", settings_code)
        self.assertGreaterEqual(
            settings_code.count("snackbarHostState.currentSnackbarData?.dismiss()"),
            1,
        )
        for days, label in (
            (0, "Off"),
            (1, "1 day"),
            (3, "3 days"),
            (7, "7 days"),
            (15, "15 days"),
            (30, "30 days"),
            (90, "90 days"),
        ):
            self.assertIn(f'{days} to "{label}"', settings_code)

        # MainActivity wires consolidated section auto-delete handler to SettingsScreen
        settings_call = re.search(r"SettingsScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code)
        self.assertIsNotNone(settings_call, "Expected SettingsScreen(...) call in MainActivity.kt")
        self.assertIn("onUpdateSectionAutoDelete = viewModel::setSectionAutoDeleteDays", settings_call.group(1))

    def test_b_compose_fab_is_light_blue_icon_only_without_new_message_text(self) -> None:
        color_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/theme/Color.kt")
        )
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        compose_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt")
        )
        strings_root = ET.parse(MAIN_DIR / "res" / "values" / "strings.xml").getroot()
        strings_map = {el.attrib.get("name"): (el.text or "") for el in strings_root.findall("string")}

        bg_match = re.search(
            r"val\s+ComposeFabLightBlueBg\s*=\s*Color\(\s*0x([0-9A-Fa-f]{8})\s*\)",
            color_code,
        )
        fg_match = re.search(
            r"val\s+ComposeFabDarkBlueFg\s*=\s*Color\(\s*0x([0-9A-Fa-f]{8})\s*\)",
            color_code,
        )
        self.assertIsNotNone(bg_match, "Expected ComposeFabLightBlueBg hex Color in Color.kt")
        self.assertIsNotNone(fg_match, "Expected ComposeFabDarkBlueFg hex Color in Color.kt")

        bg_argb = bg_match.group(1).upper()
        fg_argb = fg_match.group(1).upper()
        self.assertTrue(bg_argb.startswith("FF"), "ComposeFabLightBlueBg must be opaque")
        bg_rgb = tuple(int(bg_argb[i : i + 2], 16) for i in (2, 4, 6))
        fg_rgb = tuple(int(fg_argb[i : i + 2], 16) for i in (2, 4, 6))

        self.assertGreater(bg_rgb[2], bg_rgb[0], "Light-blue FAB must have B > R")
        self.assertGreater(bg_rgb[2], bg_rgb[1], "Light-blue FAB must have B > G")
        self.assertGreaterEqual(bg_rgb[2], 0xD0, "Light-blue FAB must have high blue channel")
        self.assertGreaterEqual(relative_luminance(bg_rgb), 0.55, "FAB background must be high-luminance light blue")
        self.assertGreaterEqual(wcag_contrast_ratio(fg_rgb, bg_rgb), 7.0, "FAB icon contrast must be >= 7.0")

        # MessagesScreen must use compact FloatingActionButton (not ExtendedFloatingActionButton) with only Edit icon
        self.assertNotIn("ExtendedFloatingActionButton", messages_code)
        fab_block = re.search(
            r"floatingActionButton\s*=\s*\{([\s\S]*?)\n\s{8}\}",
            messages_code,
        )
        self.assertIsNotNone(fab_block, "Expected floatingActionButton block in MessagesScreen.kt")
        fab_body = fab_block.group(1)
        self.assertIn("FloatingActionButton(", fab_body)
        self.assertIn("onClick = onOpenCompose", fab_body)
        self.assertIn("containerColor = ComposeFabLightBlueBg", fab_body)
        self.assertIn("contentColor = ComposeFabDarkBlueFg", fab_body)
        self.assertIn('testTag("compose_sms_fab")', fab_body)
        self.assertIn("Icons.Filled.Edit", fab_body)
        self.assertIn("contentDescription = stringResource(R.string.compose_new_sms)", fab_body)
        self.assertNotIn("Text(", fab_body, "FAB must render only an icon with zero Text children")

        # ComposeSmsScreen keeps "New Message" TopAppBar title via R.string.compose_new_sms
        self.assertEqual("New Message", strings_map.get("compose_new_sms"))
        self.assertIn("stringResource(R.string.compose_new_sms)", compose_code)

    def test_c_category_labels_shortened_and_enum_names_preserved(self) -> None:
        cat_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/db/SmsCategory.kt")
        )
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        strings_root = ET.parse(MAIN_DIR / "res" / "values" / "strings.xml").getroot()
        strings_map = {el.attrib.get("name"): (el.text or "") for el in strings_root.findall("string")}

        expected_entries = [
            ("PERSONAL", "Personal", "Personal"),
            ("TRANSACTIONAL", "Txn", "Txn • -T"),
            ("SERVICE", "Svc", "Svc • -S"),
            ("OTP", "OTP", "OTP • 2FA"),
            ("PROMOTIONAL", "Promo", "Promo • -P"),
            ("GOVERNMENT", "Govt", "Govt • -G"),
            ("UNKNOWN", "Unknown", "Unknown"),
            ("OTHER", "Othr", "Othr"),
        ]
        parsed = re.findall(
            r'([A-Z_]+)\s*\(\s*title\s*=\s*"([^"]+)"\s*,\s*shortBadge\s*=\s*"([^"]+)"',
            cat_code,
        )
        self.assertEqual(expected_entries, parsed)

        expected_xml = {
            "cat_personal": "Personal",
            "cat_transactional": "Txn",
            "cat_service": "Svc",
            "cat_otp": "OTP",
            "cat_promotional": "Promo",
            "cat_government": "Govt",
            "cat_unknown": "Unknown",
            "cat_other": "Othr",
        }
        for key, expected_val in expected_xml.items():
            self.assertEqual(expected_val, strings_map.get(key), f"strings.xml {key} mismatch")

        self.assertIn('testTag("category_scrollable_tab_row")', messages_code)
        self.assertIn("val tabs = SmsCategory.orderedTabs", messages_code)
        self.assertIn("text = category.title", messages_code)
        self.assertIn('testTag("tab_${category.name.lowercase(Locale.ROOT)}")', messages_code)

    def test_d_and_e_bold_traisms_version_header_and_no_region_badge(self) -> None:
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        main_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/MainActivity.kt")
        )
        strings_root = ET.parse(MAIN_DIR / "res" / "values" / "strings.xml").getroot()
        strings_map = {el.attrib.get("name"): (el.text or "") for el in strings_root.findall("string")}

        self.assertEqual("MySms", strings_map.get("app_name"))
        self.assertIn("import com.example.BuildConfig", messages_code)
        self.assertIn("appVersion: String = BuildConfig.VERSION_NAME", messages_code)
        self.assertIn("internal fun formatInboxAppVersion(rawVersion: String)", messages_code)
        self.assertIn("internal fun formatInboxAppTitleText(appName: String, rawVersion: String)", messages_code)
        self.assertIn('testTag("inbox_app_title")', messages_code)
        self.assertIn("buildAnnotatedString", messages_code)
        self.assertIn("SpanStyle(fontWeight = FontWeight.Bold)", messages_code)
        self.assertIn("fontWeight = FontWeight.Normal", messages_code)
        self.assertIn('append(" ($normalizedVersion)")', messages_code)
        self.assertIn("maxLines = 1", messages_code)
        self.assertIn("softWrap = false", messages_code)
        self.assertIn("overflow = TextOverflow.Ellipsis", messages_code)

        # Region badge must never appear in MessagesScreen while SettingsScreen still receives detectedRegionLabel
        self.assertNotIn("inbox_region_badge", messages_code)
        self.assertIn("detectedRegionLabel = activeRegionBadge", main_code)

    def test_security_manifest_and_sql_invariants_preserved(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed_perms = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        self.assertIn("android.permission.INTERNET", removed_perms)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed_perms)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual("false", app_elem.attrib.get(f"{ANDROID_NS}allowBackup"))
        self.assertEqual(1, len(app_elem.findall("activity")))

        for kt_path in sorted(JAVA_DIR.rglob("*.kt")):
            code = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            self.assertNotIn("SecureFlagPolicy.SecureOn", code, f"Unexpected SecureOn in {kt_path}")
            self.assertIsNone(
                re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", code),
                f"Unexpected FLAG_SECURE flag call in {kt_path}",
            )
            for net_token in ("import okhttp3.", "import retrofit2.", "HttpURLConnection", "android.webkit.WebView"):
                self.assertNotIn(net_token, code, f"Unexpected network token {net_token} in {kt_path}")

        dao_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/db/SmsDao.kt")
        )
        search_query_match = re.search(
            r'@Query\s*\(\s*"""([\s\S]*?)"""\s*\)\s*fun\s+searchActiveThreads',
            dao_code,
        )
        self.assertIsNotNone(search_query_match, "Expected searchActiveThreads @Query in SmsDao.kt")
        self.assertEqual(10, search_query_match.group(1).count("ESCAPE '\\'"))


if __name__ == "__main__":
    unittest.main()

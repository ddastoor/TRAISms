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
    """Remove Kotlin block and line comments while preserving string literals."""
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


class SwipeDeleteConfirmationSpecTest(unittest.TestCase):
    """Spec-anchored contract checks for swipe-delete confirmation in MessagesScreen."""

    def test_messages_screen_swipe_delete_confirmation_contracts(self) -> None:
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        row_item_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/common/ThreadRowItem.kt")
        )
        trash_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/trash/TrashScreen.kt")
        )

        # 1. Both swipe directions route through executeInboxSwipeAction; DELETE moves immediately to Trash
        self.assertRegex(
            messages_code,
            r"onSwipeLeftAction\s*=\s*\{\s*swiped\s*->\s*executeInboxSwipeAction\s*\(\s*leftSwipeAction\s*,\s*swiped\s*\)\s*\}",
        )
        self.assertRegex(
            messages_code,
            r"onSwipeRightAction\s*=\s*\{\s*swiped\s*->\s*executeInboxSwipeAction\s*\(\s*rightSwipeAction\s*,\s*swiped\s*\)\s*\}",
        )

        exec_match = re.search(
            r"fun\s+executeInboxSwipeAction\s*\(\s*action:\s*LeftSwipeAction\s*,\s*swiped:\s*ThreadSummary\s*\)\s*\{([\s\S]*?)\n\s{4}\}",
            messages_code,
        )
        self.assertIsNotNone(exec_match, "Could not locate executeInboxSwipeAction in MessagesScreen.kt")
        exec_body = exec_match.group(1)

        delete_branch_match = re.search(
            r"LeftSwipeAction\.DELETE\s*->\s*\{([\s\S]*?)\}\s*LeftSwipeAction\.ASSIGN_CATEGORY\s*->",
            exec_body,
        )
        self.assertIsNotNone(delete_branch_match, "Could not locate LeftSwipeAction.DELETE branch")
        delete_branch = delete_branch_match.group(1)
        self.assertIn("onDeleteThread(swiped.threadKey)", delete_branch)
        self.assertIn('"Moved to Trash"', delete_branch)
        self.assertNotIn("pendingSwipeDeleteThread", messages_code)

        archive_branch_match = re.search(
            r"LeftSwipeAction\.ARCHIVE\s*->\s*\{([\s\S]*?)\}\s*LeftSwipeAction\.DELETE\s*->",
            exec_body,
        )
        self.assertIsNotNone(archive_branch_match, "Could not locate LeftSwipeAction.ARCHIVE branch")
        archive_branch = archive_branch_match.group(1)
        self.assertIn("onArchiveThread(swiped.threadKey, true)", archive_branch)
        self.assertIn('actionLabel = "Undo"', archive_branch)

        # 2. ThreadRowItem.confirmValueChange snaps back cleanly (returns false) and never deletes directly
        confirm_match = re.search(
            r"confirmValueChange\s*=\s*\{([\s\S]*?)\n\s{4}\)",
            row_item_code,
        )
        self.assertIsNotNone(confirm_match, "Could not locate confirmValueChange in ThreadRowItem.kt")
        confirm_body = confirm_match.group(1)
        self.assertIn("SwipeToDismissBoxValue.EndToStart", confirm_body)
        self.assertIn("SwipeToDismissBoxValue.StartToEnd", confirm_body)
        self.assertNotIn("deleteThread", confirm_body)
        self.assertNotIn("onDeleteThread", confirm_body)

        # 3. Permanent deletion confirmation lives strictly on Empty Trash in TrashScreen
        for token in (
            "AlertDialog(",
            'testTag("empty_trash_confirm_dialog")',
            'testTag("empty_trash_confirm_button")',
            'testTag("empty_trash_cancel_button")',
            "MaterialTheme.colorScheme.error",
        ):
            self.assertIn(token, trash_code, f"Missing Empty Trash dialog token {token!r}")

    def test_robolectric_swipe_delete_confirmation_suite_coverage(self) -> None:
        test_code = read_text("app/src/test/java/com/example/SwipeDeleteConfirmationRobolectricTest.kt")
        trash_test_code = read_text("app/src/test/java/com/example/TrashSystemRobolectricTest.kt")
        for token in (
            "Moved to Trash",
            "swipeLeft()",
            "swipeRight()",
            "LeftSwipeAction.ARCHIVE",
            "tab_transactional",
            "tab_promotional",
            "category_unread_state_badge",
            "smsProvider.rowsForAddress",
        ):
            self.assertIn(token, test_code, f"Expected Robolectric test coverage token {token!r}")
        for token in (
            "empty_trash_confirm_dialog",
            "empty_trash_confirm_button",
            "empty_trash_cancel_button",
            "auto_delete_section_radio_TRASH",
        ):
            self.assertIn(token, trash_test_code, f"Expected Trash Robolectric test coverage token {token!r}")

    def test_security_privacy_and_regression_invariants(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed_perms = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        granted_perms = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        self.assertIn("android.permission.INTERNET", removed_perms)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed_perms)
        self.assertNotIn("android.permission.INTERNET", granted_perms)
        self.assertNotIn("android.permission.ACCESS_NETWORK_STATE", granted_perms)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual(app_elem.attrib.get(f"{ANDROID_NS}allowBackup"), "false")
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)", main_code)
        self.assertIn(
            "LaunchedEffect(pendingExternalAction, isSettingsReady, settings.appLockEnabled, isSessionUnlocked)",
            main_code,
        )

        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        self.assertEqual(dao_code.count("ESCAPE '\\'"), 10)

        banned_patterns = (
            r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE",
            r"SecureFlagPolicy\s*\.\s*SecureOn",
            r"\.setSecure\s*\(\s*true\s*\)",
            r"\bHttpURLConnection\b",
            r"\bokhttp3\b",
            r"\bretrofit2\b",
            r"\bandroid\.webkit\.WebView\b",
        )
        for kt_path in sorted(JAVA_DIR.rglob("*.kt")):
            code = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for pattern in banned_patterns:
                self.assertIsNone(
                    re.search(pattern, code),
                    f"Forbidden pattern {pattern!r} found in {kt_path.relative_to(REPO_ROOT)}",
                )
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(len(re.findall(r"\bFLAG_MUTABLE\b", code)), 1)
            else:
                self.assertIsNone(
                    re.search(r"\bFLAG_MUTABLE\b", code),
                    f"Forbidden pattern FLAG_MUTABLE found in {kt_path.relative_to(REPO_ROOT)}",
                )


if __name__ == "__main__":
    unittest.main()

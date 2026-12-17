import pathlib
import re
import unittest


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
JAVA_DIR = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "example"
SAFE_DIALOG_FILE = JAVA_DIR / "ui" / "common" / "SafeDialogWindow.kt"
AUTO_SHRINK_FILE = JAVA_DIR / "ui" / "common" / "AutoShrinkText.kt"


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and line comments while preserving single and triple-quoted strings."""
    pattern = re.compile(
        r'"""[\s\S]*?"""'
        r'|"(?:\\.|[^"\\])*"'
        r"|/\*[\s\S]*?\*/"
        r"|//[^\n]*"
    )
    return pattern.sub(lambda m: m.group(0) if m.group(0).startswith('"') else "", source)


def kotlin_sources():
    for path in sorted(JAVA_DIR.rglob("*.kt")):
        yield path, strip_kotlin_comments(path.read_text(encoding="utf-8"))


def _balanced_end(code: str, i: int, open_ch: str, close_ch: str) -> int:
    """Index just past the bracket closing the one opened before [i] (strings skipped)."""
    depth = 1
    while depth and i < len(code):
        ch = code[i]
        if ch == '"':
            i += 1
            while i < len(code) and code[i] != '"':
                i += 2 if code[i] == "\\" else 1
        elif ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
        i += 1
    return i


def call_blocks(code: str, name_pattern: str):
    """
    Yields (text, line) for every call to [name_pattern]( ... ), with balanced parentheses and the trailing content
    lambda { ... } when there is one (a Dialog's content usually is).
    """
    for match in re.finditer(name_pattern + r"\(", code):
        end = _balanced_end(code, match.end(), "(", ")")
        after = end
        while after < len(code) and code[after] in " \t":
            after += 1
        if after < len(code) and code[after] == "{":
            end = _balanced_end(code, after + 1, "{", "}")
        yield code[match.start():end], code.count("\n", 0, match.start()) + 1


def top_level_param(block: str, name: str):
    """The text of the top-level [name] = ... argument of a call block, or None."""
    close = _balanced_end(block, block.index("(") + 1, "(", ")")
    body = block[block.index("(") + 1:close - 1]
    depth, start, params, i = 0, 0, [], 0
    while i < len(body):
        ch = body[i]
        if ch == '"':
            i += 1
            while i < len(body) and body[i] != '"':
                i += 2 if body[i] == "\\" else 1
        elif ch in "([{":
            depth += 1
        elif ch in ")]}":
            depth -= 1
        elif ch == "," and depth == 0:
            params.append(body[start:i])
            start = i + 1
        i += 1
    params.append(body[start:])
    for param in params:
        if re.match(r"\s*" + name + r"\s*=", param):
            return param
    return None


class DialogWindowSizingSpecTest(unittest.TestCase):
    """
    Dialogs must always fit on the screen. With DialogProperties(usePlatformDefaultWidth = false), Compose 1.7 measures
    a dialog against Configuration.screenHeightDp, which on Android 15+ includes the status and navigation bars, so a
    tall dialog (most dialogs at a large font size) ran off the bottom of the screen with its buttons under the gesture
    bar: the owner's Feedback dialog on a Pixel 7 / Android 17 at 1.3x font. Every dialog now keeps the platform's
    measuring and goes through SafeDialogWindow.kt.
    """

    def test_no_dialog_uses_full_display_measuring(self):
        offenders = [
            str(path.relative_to(REPO_ROOT))
            for path, code in kotlin_sources()
            if "usePlatformDefaultWidth = false" in code
        ]
        self.assertEqual([], offenders, "usePlatformDefaultWidth = false runs tall dialogs off-screen on Android 15+")

    def test_every_alert_dialog_goes_through_the_safe_wrapper(self):
        offenders = []
        for path, code in kotlin_sources():
            if path == SAFE_DIALOG_FILE:
                continue
            if "import androidx.compose.material3.AlertDialog\n" in code:
                offenders.append(f"{path.name}: imports material3.AlertDialog")
            for _, line in call_blocks(code, r"(?<![A-Za-z0-9_])AlertDialog"):
                offenders.append(f"{path.name}:{line}: raw AlertDialog(")
        self.assertEqual([], offenders, "Use FullWidthAlertDialog so every alert dialog fits on screen")

    def test_every_custom_dialog_window_is_sized_by_the_platform(self):
        offenders = []
        count = 0
        for path, code in kotlin_sources():
            for block, line in call_blocks(code, r"(?<![A-Za-z0-9_])Dialog"):
                if block.startswith("Dialog(onDismissRequest: "):
                    continue
                count += 1
                if "safeDialogProperties(" not in block or "SizeDialogWindow(" not in block:
                    offenders.append(f"{path.name}:{line}")
            for block, line in call_blocks(code, r"(?<![A-Za-z0-9_])DatePickerDialog"):
                count += 1
                if "safeDialogProperties(" not in block or "SizeDialogWindow(minWidth = 360.dp)" not in block:
                    offenders.append(f"{path.name}:{line} (date picker needs a 360dp window)")
        self.assertGreaterEqual(count, 6)
        self.assertEqual([], offenders, "Custom Dialog windows need safeDialogProperties() and SizeDialogWindow()")

    def test_every_alert_dialog_text_slot_scrolls(self):
        offenders = []
        dialogs = 0
        for path, code in kotlin_sources():
            if path == SAFE_DIALOG_FILE:
                continue
            for block, line in call_blocks(code, r"(?<![A-Za-z0-9_.])FullWidthAlertDialog"):
                dialogs += 1
                text = top_level_param(block, "text")
                if text is not None and "verticalScroll" not in text and "LazyColumn" not in text:
                    offenders.append(f"{path.name}:{line}")
        # 37 since v1.0.104 removed Money & Bills, Trips & Parcels and Automation & Digest with their dialogs.
        self.assertGreaterEqual(dialogs, 35)
        self.assertEqual([], offenders, "A dialog's text slot is height-limited; long content must scroll")

    def test_safe_dialog_window_contract(self):
        code = strip_kotlin_comments(SAFE_DIALOG_FILE.read_text(encoding="utf-8"))
        self.assertIn("usePlatformDefaultWidth = true", code)
        self.assertIn("(view.parent as? DialogWindowProvider)?.window", code)
        self.assertIn("window.setLayout(width, height)", code)
        self.assertIn("SOFT_INPUT_ADJUST_RESIZE", code)
        self.assertIn("modifier = modifier.safeDrawingPadding()", code)
        self.assertIn("DialogMaxWidth: Dp = 560.dp", code)
        self.assertIn("SizeDialogWindow()\n            confirmButton()", code)

    def test_auto_shrink_text_supports_intrinsics_and_baselines(self):
        code = strip_kotlin_comments(AUTO_SHRINK_FILE.read_text(encoding="utf-8"))
        # Tab rows ask their labels for intrinsic sizes: SubcomposeLayout (BoxWithConstraints) crashes there.
        self.assertNotIn("BoxWithConstraints", code)
        self.assertNotIn("SubcomposeLayout", code)
        for member in ("minIntrinsicWidth", "maxIntrinsicWidth", "minIntrinsicHeight", "maxIntrinsicHeight"):
            self.assertIn(member, code)
        self.assertIn("FirstBaseline to", code)
        self.assertIn("LastBaseline to", code)
        self.assertIn("this.text = AnnotatedString(text)", code)


if __name__ == "__main__":
    unittest.main()

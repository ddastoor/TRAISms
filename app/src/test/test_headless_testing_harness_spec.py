import os
import pathlib
import unittest


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]


def read_text(rel_path: str) -> str:
    return (REPO_ROOT / rel_path).read_text(encoding="utf-8")


class HeadlessTestingHarnessSpecTest(unittest.TestCase):
    def test_runner_and_e2e_scripts_exist_and_executable(self) -> None:
        for rel in (
            "scripts/android-headless-runner.sh",
            "scripts/run-e2e-regression.sh",
        ):
            path = REPO_ROOT / rel
            self.assertTrue(path.is_file(), f"Missing runner script: {rel}")
            self.assertTrue(os.access(path, os.X_OK), f"Script must be executable: {rel}")

        e2e_script = read_text("scripts/run-e2e-regression.sh")
        for expected in (
            "app-release.apk",
            "install -r -g",
            "android.app.role.SMS",
            "tools/trai_message_simulator.py",
            "dumpsys notification --noredact",
            "maestro --device",
            "--format=JUNIT",
            "android.intent.action.SEND",
            "logcat -d -b crash",
        ):
            self.assertIn(expected, e2e_script)

    def test_maestro_flows_cover_spec_journeys_and_reply_banner_fix(self) -> None:
        flow1 = read_text(".maestro/01_inbox_categories_and_search.yaml")
        flow2 = read_text(".maestro/02_thread_detail_smart_actions_send_to_and_export.yaml")
        flow3 = read_text(".maestro/03_compose_send_navigation_and_settings.yaml")

        for flow in (flow1, flow2, flow3):
            self.assertIn("appId: com.traisms.app", flow)
            self.assertNotIn("clearState: true", flow)

        for tag in ("tab_transactional", "tab_otp", "empty_unread_show_all_button", "tab_unknown", "inbox_search_input"):
            self.assertIn(tag, flow1)

        for tag in (
            "reply_msg_button_",
            "reply_context_banner",
            "cancel_reply_button",
            "quoted_reply_preview_",
            "send_to_action_",
            "send_to_dialog",
            "send_to_option_tasks",
            "send_to_option_keep",
            "export_options_dialog",
        ):
            self.assertIn(tag, flow2)

        for tag in ("compose_sms_fab", "compose_send_button", "settings_screen", "theme_option_dark"):
            self.assertIn(tag, flow3)

    def test_roborazzi_setup_and_golden_screenshots_present(self) -> None:
        toml_text = read_text("gradle/libs.versions.toml")
        gradle_text = read_text("app/build.gradle.kts")
        self.assertIn('roborazzi = "1.81.0"', toml_text)
        self.assertIn("roborazzi-compose", toml_text)
        self.assertIn("roborazzi.test.record", gradle_text)
        self.assertIn("roborazzi.test.verify", gradle_text)

        screenshots_dir = REPO_ROOT / "app/src/test/screenshots"
        pngs = sorted(p.name for p in screenshots_dir.glob("*.png"))
        self.assertGreaterEqual(len(pngs), 12, f"Expected >= 12 Roborazzi golden PNGs, found: {pngs}")
        for idx in range(1, 13):
            prefix = f"{idx:02d}_"
            matching = [screenshots_dir / name for name in pngs if name.startswith(prefix)]
            self.assertTrue(matching, f"Missing golden screenshot starting with {prefix}")
            self.assertGreater(matching[0].stat().st_size, 1024)

    def test_reply_banner_and_repo_concurrency_guards_present(self) -> None:
        thread_code = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        repo_code = read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")

        self.assertIn("testTagsAsResourceId = true", thread_code)
        self.assertIn("72.dp.toPx()", thread_code)
        self.assertNotIn("abs(totalDrag) > 56f", thread_code)
        self.assertIn("BackHandler(enabled = replyTarget != null", thread_code)
        self.assertIn("replyInputFocusRequester", thread_code)
        self.assertIn("livePersistMutex.withLock", repo_code)


if __name__ == "__main__":
    unittest.main()

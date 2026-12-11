import pathlib
import re
import unittest
from manifest_queries_invariant import assert_only_tts_queries


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_MAIN = REPO_ROOT / "app" / "src" / "main"
JAVA_ROOT = APP_MAIN / "java" / "com" / "example"
MANIFEST_PATH = APP_MAIN / "AndroidManifest.xml"


class FinanceAndFollowUpRelease2SpecTest(unittest.TestCase):
    def test_release2_engines_exist_and_stay_strictly_offline(self):
        engine_files = [
            JAVA_ROOT / "domain" / "finance" / "SubscriptionAndAutoPayEngine.kt",
            JAVA_ROOT / "domain" / "classifier" / "NeedsReplyRadarEngine.kt",
            JAVA_ROOT / "domain" / "finance" / "ExpensePackAndSplitEngine.kt",
        ]
        forbidden_net_tokens = [
            "java.net.HttpURLConnection",
            "okhttp3",
            "retrofit2",
            "ktor",
            "android.webkit.WebView",
        ]
        for path in engine_files:
            self.assertTrue(path.is_file(), f"Missing Release 2 engine: {path}")
            content = path.read_text(encoding="utf-8")
            for token in forbidden_net_tokens:
                self.assertNotIn(token, content, f"Forbidden network token {token} in {path}")

    def test_manifest_preserves_zero_network_zero_queries_and_single_activity(self):
        manifest = MANIFEST_PATH.read_text(encoding="utf-8")
        self.assertIn(
            '<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />',
            manifest,
        )
        self.assertIn(
            '<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove" />',
            manifest,
        )
        assert_only_tts_queries(self, manifest)
        activities = re.findall(r"<activity\b", manifest)
        self.assertEqual(len(activities), 1, f"Expected strictly 1 <activity>, found {len(activities)}")

    def test_zero_flag_secure_set_and_single_flag_mutable(self):
        flag_secure_set_hits = []
        flag_mutable_count = 0
        for kt in JAVA_ROOT.rglob("*.kt"):
            txt = kt.read_text(encoding="utf-8")
            if re.search(r"(?:addFlags|setFlags)\s*\([^)]*FLAG_SECURE", txt):
                flag_secure_set_hits.append(str(kt))
            flag_mutable_count += txt.count("FLAG_MUTABLE")
        self.assertEqual(flag_secure_set_hits, [], f"FLAG_SECURE must never be set: {flag_secure_set_hits}")
        self.assertEqual(flag_mutable_count, 1, f"Expected strictly 1 FLAG_MUTABLE, found {flag_mutable_count}")

    def test_datastore_backup_viewmodel_and_ui_wiring_for_release2(self):
        settings_kt = (JAVA_ROOT / "data" / "crypto" / "EncryptedSettingsStore.kt").read_text(encoding="utf-8")
        backup_kt = (JAVA_ROOT / "data" / "crypto" / "BackupCryptoEngine.kt").read_text(encoding="utf-8")
        repo_kt = (JAVA_ROOT / "data" / "sms" / "SmsRepository.kt").read_text(encoding="utf-8")
        vm_kt = (JAVA_ROOT / "ui" / "MainViewModel.kt").read_text(encoding="utf-8")
        money_ui_kt = (JAVA_ROOT / "ui" / "finance" / "MoneyAndBillsScreen.kt").read_text(encoding="utf-8")
        messages_ui_kt = (JAVA_ROOT / "ui" / "messages" / "MessagesScreen.kt").read_text(encoding="utf-8")
        main_act_kt = (JAVA_ROOT / "MainActivity.kt").read_text(encoding="utf-8")

        self.assertIn("needsReplyDismissedMessageIds", settings_kt)
        self.assertIn("needsReplyDismissedMessageIds", backup_kt)
        self.assertGreaterEqual(repo_kt.count("needsReplyDismissedMessageIds"), 2)

        self.assertIn("subscriptionRadarSnapshot", vm_kt)
        self.assertIn("needsReplyCandidates", vm_kt)
        self.assertIn("fun dismissNeedsReplyMessage(", vm_kt)

        self.assertIn("money_tab_subscriptions", money_ui_kt)
        self.assertIn("money_pack_split_action", money_ui_kt)
        self.assertIn("expense_pack_split_dialog", money_ui_kt)
        self.assertIn("pack_share_sms_button", money_ui_kt)

        self.assertIn("personal_needs_reply_filter_chip", messages_ui_kt)
        self.assertIn("needs_reply_dismiss_", messages_ui_kt)

        self.assertIn("subscriptionRadarSnapshot", main_act_kt)
        self.assertIn("needsReplyCandidates", main_act_kt)
        self.assertIn("onShareSplitSms", main_act_kt)
        self.assertIn("ComposeSmsRoute(initialBody = splitBody)", main_act_kt)


if __name__ == "__main__":
    unittest.main()

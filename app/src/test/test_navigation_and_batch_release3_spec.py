import pathlib
import re
import unittest
from manifest_queries_invariant import assert_only_tts_queries


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_MAIN = REPO_ROOT / "app" / "src" / "main"
JAVA_ROOT = APP_MAIN / "java" / "com" / "example"
MANIFEST_PATH = APP_MAIN / "AndroidManifest.xml"


class NavigationAndBatchRelease3SpecTest(unittest.TestCase):
    def test_release3_files_exist_and_stay_strictly_offline(self):
        files = [
            JAVA_ROOT / "domain" / "classifier" / "ThreadInsightsAndSearchEngine.kt",
            JAVA_ROOT / "ui" / "thread" / "ThreadSearchAndInfoComponents.kt",
        ]
        forbidden = ["java.net.HttpURLConnection", "okhttp3", "retrofit2", "ktor", "android.webkit.WebView"]
        for path in files:
            self.assertTrue(path.is_file(), f"Missing Release 3 file: {path}")
            txt = path.read_text(encoding="utf-8")
            for token in forbidden:
                self.assertNotIn(token, txt, f"Forbidden network token {token} in {path}")

    def test_manifest_and_security_invariants_preserved(self):
        manifest = MANIFEST_PATH.read_text(encoding="utf-8")
        self.assertIn('<uses-permission android:name="android.permission.INTERNET" tools:node="remove" />', manifest)
        self.assertIn('<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" tools:node="remove" />', manifest)
        assert_only_tts_queries(self, manifest)
        self.assertEqual(len(re.findall(r"<activity\b", manifest)), 1)

        flag_secure_set_hits = []
        flag_mutable_count = 0
        for kt in JAVA_ROOT.rglob("*.kt"):
            txt = kt.read_text(encoding="utf-8")
            if re.search(r"(?:addFlags|setFlags)\s*\([^)]*FLAG_SECURE", txt):
                flag_secure_set_hits.append(str(kt))
            flag_mutable_count += txt.count("FLAG_MUTABLE")
        self.assertEqual(flag_secure_set_hits, [])
        self.assertEqual(flag_mutable_count, 1)

    def test_release3_wiring_across_repo_viewmodel_ui_and_main_activity(self):
        repo_kt = (JAVA_ROOT / "data" / "sms" / "SmsRepository.kt").read_text(encoding="utf-8")
        vm_kt = (JAVA_ROOT / "ui" / "MainViewModel.kt").read_text(encoding="utf-8")
        row_kt = (JAVA_ROOT / "ui" / "common" / "ThreadRowItem.kt").read_text(encoding="utf-8")
        msgs_kt = (JAVA_ROOT / "ui" / "messages" / "MessagesScreen.kt").read_text(encoding="utf-8")
        thread_kt = (JAVA_ROOT / "ui" / "thread" / "ThreadDetailScreen.kt").read_text(encoding="utf-8")
        act_kt = (JAVA_ROOT / "MainActivity.kt").read_text(encoding="utf-8")

        self.assertIn("suspend fun starMessages(", repo_kt)
        self.assertIn("fun markThreadsRead(", vm_kt)
        self.assertIn("fun assignSendersCategory(", vm_kt)
        self.assertIn("fun deleteSingleMessages(", vm_kt)
        self.assertIn("fun starMessages(", vm_kt)

        self.assertIn("onAvatarClick", row_kt)
        self.assertIn("thread_avatar_", row_kt)

        self.assertIn("inbox_multi_select_bar", msgs_kt)
        self.assertIn("menu_inbox_multi_select", msgs_kt)
        self.assertIn("inbox_batch_category_dialog", msgs_kt)

        self.assertIn("thread_search_action", thread_kt)
        self.assertIn("thread_jump_date_action", thread_kt)
        self.assertIn("thread_info_drawer_action", thread_kt)
        self.assertIn("thread_multi_select_action", thread_kt)
        self.assertIn("thread_multi_select_bar", thread_kt)

        self.assertIn("onBatchArchiveThreads = viewModel::setThreadsArchived", act_kt)
        self.assertIn("onBatchMarkThreadsRead = viewModel::markThreadsRead", act_kt)
        self.assertIn("onDeleteMultipleMessages = viewModel::deleteSingleMessages", act_kt)
        self.assertIn("onStarMultipleMessages =", act_kt)


if __name__ == "__main__":
    unittest.main()

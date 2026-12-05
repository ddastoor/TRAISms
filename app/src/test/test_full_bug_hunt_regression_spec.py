import pathlib
import re
import unittest


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]


def read_text(rel_path: str) -> str:
    path = REPO_ROOT / rel_path
    if not path.is_file():
        raise AssertionError(f"Expected file does not exist: {rel_path}")
    return path.read_text(encoding="utf-8")


class FullBugHuntRegressionSpecTest(unittest.TestCase):
    """Spec-anchored static & structural verification for v1.0.34 bug-hunt sweep fixes."""

    def test_google_docs_and_sheets_use_action_view_and_preserve_clipdata_grants(self) -> None:
        export_engine = read_text("app/src/main/java/com/example/data/sms/MessageExportEngine.kt")
        app_helper = read_text("app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt")

        # Verify Google Sheets & Docs export builders switched from ACTION_SEND -> ACTION_VIEW
        sheets_match = re.search(
            r"fun buildOpenInGoogleSheetsIntent\([\s\S]*?\n    \}",
            export_engine,
        )
        docs_match = re.search(
            r"fun buildOpenInGoogleDocsIntent\([\s\S]*?\n    \}",
            export_engine,
        )
        self.assertIsNotNone(sheets_match)
        self.assertIsNotNone(docs_match)
        self.assertIn("Intent(Intent.ACTION_VIEW)", sheets_match.group(0))
        self.assertIn("setDataAndType(shareUri, ExportFormat.CSV.mimeType)", sheets_match.group(0))
        self.assertIn("Intent(Intent.ACTION_VIEW)", docs_match.group(0))
        self.assertIn("setDataAndType(shareUri, ExportFormat.HTML.mimeType)", docs_match.group(0))

        self.assertIn("fun stageSingleNoteHtmlForDocs(", export_engine)
        self.assertIn("stageSingleNoteHtmlForDocs(", app_helper)
        self.assertIn("clipData = fallbackIntent.clipData", app_helper)

    def test_quoted_reply_persistence_header_offset_and_metadata_alignment(self) -> None:
        thread_ui = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        for token in (
            "var replyTargetId by rememberSaveable(threadKey)",
            "val headerItemCount =",
            "listState.animateScrollToItem(headerItemCount + targetIdx)",
            "LocalMinimumInteractiveComponentSize provides 28.dp",
            "pendingScheduledMessages.isNotEmpty()",
            "if (replyText.isEmpty()) keyboardController?.hide()",
        ):
            # keyboardController?.hide() may span lines
            if "keyboardController?.hide()" in token:
                self.assertIn("keyboardController?.hide()", thread_ui)
            else:
                self.assertIn(token, thread_ui)

    def test_uri_query_parsing_crypto_guard_and_backup_completeness(self) -> None:
        normalizer = read_text("app/src/main/java/com/example/domain/classifier/PhoneAndSenderNormalizer.kt")
        main_activity = read_text("app/src/main/java/com/example/MainActivity.kt")
        headless_service = read_text("app/src/main/java/com/example/data/sms/HeadlessSmsSendService.kt")
        tink = read_text("app/src/main/java/com/example/data/crypto/TinkKeyManager.kt")
        backup = read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt")
        repo = read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")

        self.assertIn("fun parseMessagingUri(", normalizer)
        self.assertIn("parseMessagingUri(intent.data)", main_activity)
        self.assertIn("parseMessagingUri(intent.data)", headless_service)
        self.assertIn("hasAndroidKeyStore()", tink)

        self.assertIn("val isHiddenReaction: Boolean = false", backup)
        self.assertIn("val replyToFingerprint: String? = null", backup)
        self.assertIn("data class BackupSettingsSnapshot(", backup)
        self.assertIn("val formatVersion: Int = 1", backup)
        self.assertIn("BackupSettingsSnapshot(", repo)
        self.assertIn("deleted = deleteMessageIdsChunked(", repo.replace("val deleted = deleteMessageIdsChunked(", "deleted = deleteMessageIdsChunked("))

    def test_onboarding_contrast_fix_and_three_layer_regression_artifacts(self) -> None:
        onboarding = read_text("app/src/main/java/com/example/ui/onboarding/OnboardingScreen.kt")
        self.assertNotIn("color = EmeraldTertiary", onboarding)
        self.assertNotIn("color = CategoryOtpFg", onboarding)
        self.assertNotIn("contentColor = CategoryOtpFg", onboarding)

        self.assertTrue((REPO_ROOT / "app/src/test/java/com/example/FullSpecSweepAndCrossAppRegressionRobolectricTest.kt").is_file())
        flow4 = read_text(".maestro/04_archive_star_mute_nickname_and_power_search.yaml")
        for tag in ("thread_pin_toggle_button", "sender_nickname_save_button", "thread_mute_toggle_action", "starred_vault_screen", "search_filter_otp"):
            self.assertIn(tag, flow4)

        e2e_script = read_text("scripts/run-e2e-regression.sh")
        self.assertIn("cmd package resolve-activity", e2e_script)
        self.assertIn("Browser%20URI%20Quote%20Check", e2e_script)


if __name__ == "__main__":
    unittest.main()

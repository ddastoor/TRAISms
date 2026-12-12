import pathlib
import re
import unittest


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
JAVA_DIR = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "example"


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and line comments while preserving single and triple-quoted strings."""
    pattern = re.compile(
        r'"""[\s\S]*?"""'
        r'|"(?:\\.|[^"\\])*"'
        r"|/\*[\s\S]*?\*/"
        r"|//[^\n]*"
    )
    return pattern.sub(lambda m: m.group(0) if m.group(0).startswith('"') else "", source)


def code(rel: str) -> str:
    return strip_kotlin_comments((JAVA_DIR / rel).read_text(encoding="utf-8"))


class VaultRecoveryAndStartupGuardSpecTest(unittest.TestCase):
    """
    v1.0.101 hardening. A lost database key must show a recovery screen, never crash MySms at every launch, and
    nothing may be deleted without the owner's confirmation. WorkManager must not crash MySms when its own data
    store can't be opened. The Backup screen says what a backup holds.
    """

    def test_key_is_checked_before_anything_opens_the_database(self):
        main = code("MainActivity.kt")
        on_create = main[main.index("override fun onCreate(savedInstanceState: Bundle?)"):]
        check = on_create.index("VaultRecovery.check(appContainer)")
        view_model = on_create.index("MainViewModel.provideFactory(appContainer)")
        self.assertLess(check, view_model, "the key check must run before the view model opens the database")
        self.assertIn("if (databaseKey is DatabaseKeyState.Unavailable)", on_create)
        self.assertIn("showVaultRecovery(appContainer, databaseKey.failure)", on_create)

    def test_start_fresh_needs_confirmation_and_the_screen_lock(self):
        screen = code("ui/recovery/VaultRecoveryScreen.kt")
        self.assertIn("vault_recovery_confirm_dialog", screen)
        self.assertIn("confirming = true", screen)
        main = code("MainActivity.kt")
        recovery = main[main.index("private fun showVaultRecovery("):main.index("override fun onNewIntent(")]
        self.assertIn("isDeviceSecure", recovery)
        self.assertIn("launchLegacyDeviceCredentialConfirm(", recovery)
        self.assertIn("if (confirmed) startFresh()", recovery)

    def test_start_fresh_only_removes_what_can_no_longer_be_unlocked(self):
        recovery = code("data/crypto/VaultRecovery.kt")
        self.assertIn("deleteDatabase(TinkKeyManager.DB_FILE_NAME)", recovery)
        self.assertIn("if (failure == DatabaseKeyFailure.KEYSTORE)", recovery)
        # MMS attachment files (photos, voice notes) are never deleted by a fresh start.
        self.assertNotIn("mms", recovery.lower().replace("mms attachment files", ""))
        self.assertNotIn("deleteRecursively", recovery)
        self.assertNotIn("filesDir", recovery.replace("noBackupFilesDir", ""))

    def test_key_manager_reports_a_lost_key_precisely_and_checks_without_changing_data(self):
        tink = code("data/crypto/TinkKeyManager.kt")
        self.assertIn("class DatabaseKeyUnavailableException", tink)
        self.assertEqual(tink.count("throw IllegalStateException("), 0)
        check = tink[tink.index("fun checkDatabaseKey()"):tink.index("companion object")]
        self.assertNotIn("writeBytes", check)
        self.assertNotIn("delete", check)
        self.assertIn("passphrase.fill(0)", check)

    def test_work_manager_starts_on_demand_with_an_error_handler(self):
        app = code("TraiSmsApp.kt")
        self.assertIn("Configuration.Provider", app)
        self.assertIn("setInitializationExceptionHandler", app)
        manifest = (REPO_ROOT / "app" / "src" / "main" / "AndroidManifest.xml").read_text(encoding="utf-8")
        self.assertRegex(
            manifest,
            r'android:name="androidx\.work\.WorkManagerInitializer"\s+android:value="androidx\.startup"\s+'
            r'tools:node="remove"',
        )

    def test_backup_screen_says_attachments_are_not_included(self):
        backup = code("ui/backup/BackupScreen.kt")
        self.assertIn('testTag("backup_contents_note")', backup)
        self.assertIn("Not included: photos, videos, voice notes", backup)


if __name__ == "__main__":
    unittest.main()

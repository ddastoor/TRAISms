import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[3]


def read_text(rel_path: str) -> str:
    return (ROOT / rel_path).read_text(encoding="utf-8")


class ExhaustiveBugHuntV2SpecTest(unittest.TestCase):
    """Static & security regression contracts for the exhaustive bug-hunt sweep."""

    def test_main_activity_app_lock_relocks_and_guards_locked_vault(self):
        code = read_text("app/src/main/java/com/example/MainActivity.kt")
        self.assertNotIn("var isSessionUnlocked by rememberSaveable", code)
        self.assertIn("var isSessionUnlocked by remember { mutableStateOf(false) }", code)
        self.assertIn("isSessionUnlocked = false", code)
        self.assertIn("if (!isSettingsReady)", code)
        self.assertIn("createConfirmDeviceCredentialIntent", code)
        self.assertIn("if (activeLockMode != null && !isVaultUnlocked && unlockedSingleThreadKey != route.threadKey)", code)
        self.assertIn("if (deepLockMode == ChatLockMode.HIDDEN_VAULT && !isVaultUnlocked)", code)
        self.assertIn("unlockedSingleThreadKey = null", code)
        self.assertIn("val threadMessagesFlow = remember(route.threadKey)", code)

    def test_notifications_and_tiles_enforce_lockscreen_and_app_lock_privacy(self):
        notif = read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt")
        # Every notification MySms posts carries a redacted public version for the lock screen.
        self.assertEqual(notif.count(".setVisibility(NotificationCompat.VISIBILITY_PRIVATE)"), notif.count(".setPublicVersion("))
        self.assertGreaterEqual(notif.count(".setPublicVersion("), 3)
        self.assertIn("if (!redactPreviewForAppLock)", notif)

        quiet_tile = read_text("app/src/main/java/com/example/tile/QuietModeTileService.kt")
        self.assertIn("val locked = runCatching { isLocked }.getOrDefault(true)", quiet_tile)
        self.assertIn("unlockAndRun", quiet_tile)

        otp_tile = read_text("app/src/main/java/com/example/tile/CopyLatestOtpTileService.kt")
        self.assertIn(".getOrDefault(true)", otp_tile)
        self.assertIn("Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU", otp_tile)

        widget = read_text("app/src/main/java/com/example/widget/TraiSmsHomeWidgetProvider.kt")
        self.assertIn("AppSettings(appLockEnabled = true)", widget)
        self.assertIn("Intent.FLAG_ACTIVITY_SINGLE_TOP", widget)

    def test_app_integration_upi_fallback_and_proguard_keep_rules(self):
        helper = read_text("app/src/main/java/com/example/data/sms/AppIntegrationHelper.kt")
        self.assertNotIn("getLaunchIntentForPackage(PACKAGE_GPAY_INDIA)", helper)
        # A Pay chip needs a real UPI link: a bare "upi://pay" is rejected by every UPI app, and payments open the
        # user's own UPI app instead of forcing Google Pay.
        self.assertNotIn('Uri.parse("upi://pay")', helper)
        self.assertIn("if (pa.isNullOrBlank() || '@' !in pa) return null", helper)
        self.assertIn("buildUpiPayIntent(context, upiUriString, targetPackage = null) ?: return false", helper)

        proguard = read_text("app/proguard-rules.pro")
        self.assertIn("-keep @kotlinx.serialization.Serializable class com.example.**", proguard)
        self.assertIn("-keep class * extends androidx.work.ListenableWorker", proguard)

    def test_receivers_use_bounded_go_async_and_safe_finish(self):
        for rel in [
            "app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt",
            "app/src/main/java/com/example/data/sms/SmsReminderReceiver.kt",
            "app/src/main/java/com/example/data/sms/SmsReminderBootReceiver.kt",
            "app/src/main/java/com/example/data/sms/SmsMmsStatusReceiver.kt",
            "app/src/main/java/com/example/data/sms/SmsDeliverReceiver.kt",
            "app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt",
        ]:
            code = read_text(rel)
            self.assertIn("withTimeout(", code, f"Missing withTimeout in {rel}")
            self.assertIn("runCatching { pendingResult?.finish() }", code, f"Missing safe finish in {rel}")

    def test_thread_detail_moves_contact_resolution_off_main_thread(self):
        code = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        self.assertIn("val resolvedContactName by produceState<String?>", code)
        self.assertIn("sawPauseForContactRefresh", code)
        self.assertIn("onFocusMessageConsumed", code)
        self.assertFalse(
            re.search(r"val\s+resolvedContactName\s*=\s*remember\(", code),
            "resolvedContactName must not run synchronous contactCache IPC inside remember()",
        )


if __name__ == "__main__":
    unittest.main()

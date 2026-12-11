import pathlib
import re
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
MAIN_DIR = REPO_ROOT / "app" / "src" / "main"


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


class StackedNotificationsSpecTest(unittest.TestCase):
    def test_notification_helper_per_message_stacking_and_anti_bundling_contracts(self) -> None:
        helper_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt")
        )
        required_tokens = (
            "fun notificationIdForMessage(messageId: Long): Int",
            "private fun nextSyntheticNotificationId(): Int",
            "fun groupKeyForNotification(notificationId: Int): String",
            "fun requestCodeForSlot(notificationId: Int, slot: Int): Int",
            "fun findActiveNotificationIdsForThread(context: Context, threadKey: String): List<Int>",
            "fun findActiveNotificationIdsForMessage(context: Context, messageId: Long): List<Int>",
            "fun cancelNotificationsForThread(",
            ".setGroup(groupKey)",
            ".setGroupSummary(false)",
            ".setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)",
            ".setOngoing(false)",
            ".setPublicVersion(publicNotification)",
            "NotificationCompat.VISIBILITY_PUBLIC",
            "NotificationCompat.VISIBILITY_PRIVATE",
            "PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE",
            "Manifest.permission.POST_NOTIFICATIONS",
            "R.drawable.ic_stat_traisms",
            "applyStandardActions(newBaseBuilder())",
            "runCatching {",
            "!redactPreviewForAppLock",
            '"Unlock MySms to view encrypted message"',
            "PendingIntent.getActivity(",
            "ACTION_ASSIGN_CATEGORY",
            "buildExpandedOtpViews(maxBodyLines = 6)",
        )
        for token in required_tokens:
            self.assertIn(token, helper_code)

        self.assertEqual(helper_code.count("FLAG_MUTABLE"), 1)
        self.assertIn("setPackage(appContext.packageName)", helper_code)
        # Message notifications persist; the one timeout is an OTP's own stated expiry (v1.0.80 countdown).
        self.assertEqual(helper_code.count("setTimeoutAfter("), 1)
        self.assertIn("OtpDetector.expiresAtMillis(body, timestampMillis)", helper_code)
        for forbidden in (
            "setGroupSummary(true)",
            "InboxStyle",
        ):
            self.assertNotIn(forbidden, helper_code)
        # v1.0.90: replyable personal messages use MessagingStyle for Android Auto / Wear OS, but still exactly one
        # message per notification (never merged across a conversation).
        self.assertEqual(helper_code.count(".addMessage("), 1)
        self.assertIn("SEMANTIC_ACTION_REPLY", helper_code)
        self.assertIn("SEMANTIC_ACTION_MARK_AS_READ", helper_code)

    def test_expanded_otp_layout_and_receiver_isolation(self) -> None:
        expanded_xml = read_text("app/src/main/res/layout/notification_sms_otp_expanded.xml")
        self.assertIn('android:maxLines="6"', expanded_xml)
        for btn_id in (
            "@+id/notif_btn_copy_otp",
            "@+id/notif_btn_archive",
            "@+id/notif_btn_assign_category",
            "@+id/notif_btn_delete",
        ):
            self.assertIn(btn_id, expanded_xml)

        receiver_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt")
        )
        self.assertIn("archiveNotificationMessage(", receiver_code)
        self.assertIn("deleteNotificationMessage(", receiver_code)
        self.assertIn("runCatching { pendingResult?.finish() }", receiver_code)
        self.assertNotIn("cancelAll()", receiver_code)
        self.assertNotIn("startActivity(", receiver_code)

    def test_repository_dao_and_thread_detail_lockscreen_guard(self) -> None:
        dao_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/db/SmsDao.kt")
        )
        for method in (
            "getMessageIdsForThread(threadKey: String)",
            "getMessageIdsForThreads(threadKeys: List<String>)",
            "getMessageIdsInActiveCategory(category: SmsCategory)",
            "getUnreadMessageIdsInActiveCategory(category: SmsCategory)",
        ):
            self.assertIn(method, dao_code)

        repo_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")
        )
        self.assertIn('markNotificationDispatchedIfNew("msg:$insertedMessageId")', repo_code)
        self.assertIn("suspend fun archiveNotificationMessage(", repo_code)
        self.assertIn("SmsNotificationHelper.cancelNotificationsForThread(", repo_code)
        self.assertIn("SmsNotificationHelper.findActiveNotificationIdsForThread(", repo_code)
        self.assertIn("SmsNotificationHelper.findActiveNotificationIdsForMessage(", repo_code)

        detail_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        )
        self.assertIn("KeyguardManager", detail_code)
        self.assertIn("LocalLifecycleOwner", detail_code)
        self.assertIn("isLifecycleResumed && keyguardManager?.isKeyguardLocked != true", detail_code)


if __name__ == "__main__":
    unittest.main()

import pathlib
import re
import unittest
import xml.etree.ElementTree as ET

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
MAIN_DIR = REPO_ROOT / "app" / "src" / "main"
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


class StackedPersistentNotificationsSpecTest(unittest.TestCase):
    def test_notification_helper_unique_ids_anti_bundling_collapsed_expanded_and_persistence(self) -> None:
        helper_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt")
        )

        # Unique per-message & synthetic IDs + unique groupKey anti-bundling
        required_tokens = (
            "fun notificationIdForMessage(messageId: Long): Int",
            "private fun nextSyntheticNotificationId(): Int",
            "fun groupKeyForNotification(notificationId: Int): String",
            "fun requestCodeForSlot(notificationId: Int, slot: Int): Int",
            "requestCodeForSlot(notificationId, 0)",
            "requestCodeForSlot(notificationId, 1)",
            "requestCodeForSlot(notificationId, 2)",
            "requestCodeForSlot(notificationId, 3)",
            "requestCodeForSlot(notificationId, 4)",
            "fun findActiveNotificationIdsForThread(context: Context, threadKey: String): List<Int>",
            "fun findActiveNotificationIdsForMessage(context: Context, messageId: Long): List<Int>",
            "fun cancelNotificationsForThread(",
            ".setGroup(groupKey)",
            ".setGroupSummary(false)",
            ".setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_ALL)",
            ".setOngoing(false)",
            ".setAutoCancel(true)",
            ".setPublicVersion(publicNotification)",
            "NotificationCompat.VISIBILITY_PUBLIC",
            "NotificationCompat.VISIBILITY_PRIVATE",
            "NotificationCompat.BigTextStyle()",
            "NotificationCompat.DecoratedCustomViewStyle()",
            "setCustomContentView(collapsedViews)",
            "setCustomBigContentView(expandedViews)",
            "setCustomHeadsUpContentView(headsUpViews)",
            "buildExpandedOtpViews(maxBodyLines = 6)",
            "PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE",
            "Manifest.permission.POST_NOTIFICATIONS",
            "R.drawable.ic_stat_traisms",
            "applyStandardActions(newBaseBuilder())",
            "runCatching {",
            "!redactPreviewForAppLock",
            '"Unlock MySms to view encrypted message"',
            "PendingIntent.getActivity(",
            "ACTION_ASSIGN_CATEGORY",
        )
        for token in required_tokens:
            self.assertIn(token, helper_code)

        # No merging, timeout, mutable standard intents, or group summaries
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

        # Layouts: compact collapsed view (no buttons) + expanded OTP view with all 4 clickable buttons
        collapsed_xml = read_text("app/src/main/res/layout/notification_sms_otp_collapsed.xml")
        self.assertIn("@+id/notif_collapsed_title", collapsed_xml)
        self.assertIn("@+id/notif_collapsed_body", collapsed_xml)
        self.assertNotIn("notif_btn_", collapsed_xml)

        expanded_xml = read_text("app/src/main/res/layout/notification_sms_otp_expanded.xml")
        self.assertIn('android:maxLines="6"', expanded_xml)
        for btn_id in (
            "@+id/notif_btn_copy_otp",
            "@+id/notif_btn_archive",
            "@+id/notif_btn_assign_category",
            "@+id/notif_btn_delete",
        ):
            self.assertIn(btn_id, expanded_xml)

    def test_notification_action_receiver_per_message_isolation_without_activity_launch(self) -> None:
        receiver_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt")
        )
        required = (
            "intent.hasExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID)",
            "SmsNotificationHelper.cancelNotification(context, notificationId)",
            "SmsNotificationHelper.ACTION_COPY_OTP",
            "ClipDescription.EXTRA_IS_SENSITIVE",
            "archiveNotificationMessage(",
            "deleteNotificationMessage(",
            "SmsNotificationHelper.EXTRA_MESSAGE_ID",
            "runCatching { pendingResult?.finish() }",
        )
        for token in required:
            self.assertIn(token, receiver_code)

        for forbidden in ("cancelAll(", "startActivity(", "FLAG_MUTABLE"):
            self.assertNotIn(forbidden, receiver_code)

    def test_repository_dao_and_lockscreen_guard_preserve_unlock_persistence(self) -> None:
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
        self.assertEqual(dao_code.count("ESCAPE '\\'"), 10)

        repo_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")
        )
        self.assertIn('markNotificationDispatchedIfNew("msg:$insertedMessageId")', repo_code)
        self.assertIn("suspend fun archiveNotificationMessage(", repo_code)
        self.assertIn("suspend fun deleteNotificationMessage(", repo_code)
        self.assertIn("SmsNotificationHelper.cancelNotificationsForThread(", repo_code)
        self.assertIn("SmsNotificationHelper.findActiveNotificationIdsForThread(", repo_code)
        self.assertIn("SmsNotificationHelper.findActiveNotificationIdsForMessage(", repo_code)

        # syncDeviceSmsInChunks must never cancel notifications upon unlock/foreground sync
        sync_match = re.search(
            r"suspend\s+fun\s+syncDeviceSmsInChunks\s*\(\s*\)\s*=\s*withContext\(Dispatchers\.IO\)\s*\{([\s\S]*?)\n\s{4}\}",
            repo_code,
        )
        self.assertIsNotNone(sync_match)
        sync_body = sync_match.group(1)
        self.assertNotIn("cancelAll(", sync_body)
        self.assertNotIn("cancelNotification(", sync_body)

        detail_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        )
        self.assertIn("KeyguardManager", detail_code)
        self.assertIn("LocalLifecycleOwner", detail_code)
        self.assertIn("isLifecycleResumed && keyguardManager?.isKeyguardLocked != true", detail_code)

    def test_security_manifest_flag_secure_and_flag_mutable_invariants(self) -> None:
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
        self.assertEqual(len(app_elem.findall("activity")), 1)

        receivers = {
            el.attrib.get(f"{ANDROID_NS}name"): el
            for el in app_elem.findall("receiver")
        }
        self.assertIn(".data.sms.SmsNotificationActionReceiver", receivers)
        self.assertEqual(
            receivers[".data.sms.SmsNotificationActionReceiver"].attrib.get(f"{ANDROID_NS}exported"),
            "false",
        )
        self.assertNotIn("android.intent.action.USER_PRESENT", read_text("app/src/main/AndroidManifest.xml"))

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)", main_code)
        self.assertIn("intent.removeExtra(SmsNotificationHelper.EXTRA_NOTIFICATION_ID)", main_code)
        self.assertIn("intent.removeExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY)", main_code)

        for kt_path in MAIN_DIR.rglob("*.kt"):
            cleaned = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", cleaned, f"FLAG_MUTABLE forbidden in {kt_path}")
            if kt_path.name != "MainActivity.kt":
                self.assertNotIn("FLAG_SECURE", cleaned, f"FLAG_SECURE forbidden in {kt_path}")


if __name__ == "__main__":
    unittest.main()

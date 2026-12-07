import pathlib
import unittest

REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]


def read_text(rel_path: str) -> str:
    p = REPO_ROOT / rel_path
    if not p.exists():
        raise AssertionError(f"Expected file does not exist: {rel_path}")
    return p.read_text(encoding="utf-8")


class MarkUnreadTtsAndPolishSpecTest(unittest.TestCase):
    """Static, security, and wiring contracts for Mark as Unread, TTS Stop & UI Polish."""

    def test_mark_unread_data_layer_and_system_provider_sync(self) -> None:
        dao = read_text("app/src/main/java/com/example/data/db/SmsDao.kt")
        for token in (
            "fun markMessageUnreadById(",
            "fun markMessagesUnreadByIds(",
            "fun getLatestIncomingMessageForThread(",
            "fun getLatestIncomingMessagesInActiveCategory(",
        ):
            self.assertIn(token, dao)

        helper = read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt")
        for token in (
            "fun markSystemMessagesUnread(",
            "fun markSystemMmsUnread(",
            "fun markSingleMessageAsUnread(",
        ):
            self.assertIn(token, helper)

        repo = read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")
        for token in (
            "suspend fun markMessageAsUnread(",
            "suspend fun markMessagesAsUnread(",
            "suspend fun markThreadAsUnread(",
            "suspend fun markThreadsAsUnread(",
            "suspend fun markAllActiveInCategoryAsUnread(",
        ):
            self.assertIn(token, repo)

        settings = read_text("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt")
        self.assertIn('MARK_UNREAD("Mark Read / Unread")', settings)

    def test_mark_unread_ui_entry_points_and_auto_read_suppression(self) -> None:
        thread_ui = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        for token in (
            "suppressAutoMarkRead",
            'testTag("thread_mark_unread_action")',
            'testTag("thread_batch_mark_unread")',
            'testTag("thread_message_unread_badge_${msg.id}")',
            '"message_action_mark_unread"',
        ):
            self.assertIn(token, thread_ui)

        messages_ui = read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        for token in (
            "LeftSwipeAction.MARK_UNREAD ->",
            'testTag("inbox_batch_mark_unread")',
            'testTag("menu_mark_all_unread_in_tab")',
            'testTag("confirm_mark_all_unread_dialog")',
            'testTag("mark_thread_unread_action")',
        ):
            self.assertIn(token, messages_ui)

        settings_ui = read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt")
        self.assertIn('testTag("swipe_left_mark_unread_chip")', settings_ui)
        self.assertIn('testTag("swipe_right_mark_unread_chip")', settings_ui)

    def test_tts_speaker_main_thread_safety_speed_control_and_pinned_stop_bar(self) -> None:
        tts = read_text("app/src/main/java/com/example/data/sms/OfflineSmsTtsSpeaker.kt")
        for token in (
            "Handler(Looper.getMainLooper())",
            "activeUtteranceId",
            "fun cycleSpeechRate(): Float",
            "fun setSpeechRate(rate: Float): Float",
            "notifyStateOnMain(",
        ):
            self.assertIn(token, tts)
        for banned in ("java.net.", "okhttp3", "FLAG_SECURE"):
            self.assertNotIn(banned, tts)

        thread_ui = read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        self.assertIn('testTag("tts_reading_banner")', thread_ui)
        self.assertIn('testTag("tts_speed_button")', thread_ui)
        self.assertIn('testTag("tts_stop_button")', thread_ui)
        self.assertIn('testTag("bubble_stop_tts_${msg.id}")', thread_ui)
        # Ensure tts_reading_banner is placed BEFORE LazyColumn only inside topBar (never behind LazyColumn inside BoxWithConstraints)
        box_idx = thread_ui.find("BoxWithConstraints(")
        lazy_idx = thread_ui.find("LazyColumn(", box_idx)
        banner_idx = thread_ui.find('testTag("tts_reading_banner")')
        self.assertGreater(banner_idx, 0)
        self.assertLess(banner_idx, box_idx, "tts_reading_banner must be pinned in topBar, never buried behind LazyColumn")
        self.assertLess(box_idx, lazy_idx)


if __name__ == "__main__":
    unittest.main()

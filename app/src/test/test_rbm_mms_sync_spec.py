import pathlib
import re
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
MAIN_DIR = REPO_ROOT / "app" / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"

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


class RbmAndMmsSyncContractSpecTest(unittest.TestCase):
    """Spec-anchored checks for RBM/MMS sync, rich-card UI, offline guarantees, and live ContentObserver."""

    def test_normalizer_and_embedded_model_contracts(self) -> None:
        norm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/domain/classifier/PhoneAndSenderNormalizer.kt"))
        self.assertIn("rbm|bot", norm_code)
        self.assertIn("fun isPlaceholderSender(", norm_code)
        self.assertIn("fun normalizeEpochMillis(", norm_code)

        model_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/domain/classifier/EmbeddedKotlinSmsModel.kt"))
        self.assertIn("promoCampaignPhraseRegex", model_code)
        for token in ('"special"', '"grab"', '"combo"', '"fest"', '"menu"'):
            self.assertIn(token, model_code)

    def test_rcs_interop_codec_serializable_models_and_offline_parsers(self) -> None:
        rcs_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/RcsInteropCodec.kt"))
        for model in ("RbmSuggestionAction", "RbmRichCard", "ParsedRbmPayload"):
            self.assertRegex(rcs_code, rf"@Serializable\s+data\s+class\s+{model}\b")
        for fn_name in (
            "fun isRbmJsonContentType(",
            "fun isGsmaFtHttpContentType(",
            "fun isRbmDisplayAttachmentMime(",
            "fun parseRbmPayload(",
            "fun encodeRbmPayload(",
            "fun decodeRbmPayload(",
            "fun parseGsmaFtHttpXml(",
            "fun stripHtmlOffline(",
        ):
            self.assertIn(fn_name, rcs_code)
        self.assertIn("FEATURE_PROCESS_NAMESPACES", rcs_code)
        self.assertNotIn("HttpURLConnection", rcs_code)

    def test_system_sms_helper_dao_and_repository_sync_contracts(self) -> None:
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        for token in (
            "fun queryWithColumnFallback(",
            "fun buildThreadAddressIndex(",
            "fun lookupSmsThreadAddresses(",
            "fun decodeMmsSubject(",
            "fun resolveMmsSenderAddress(",
            "content://mms-sms/canonical-addresses",
            "content://mms-sms/conversations?simple=true",
            "val isPendingDownload: Boolean = false",
        ):
            self.assertIn(token, helper_code)

        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        self.assertIn("fun existsDuplicateForSync(", dao_code)
        self.assertIn("fun getIncompleteSystemMmsRows(", dao_code)

        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        for token in (
            "getIncompleteSystemMmsRows()",
            "existsDuplicateForSync(",
            "smsDao.getAttachmentsForMessage(msg.id).isEmpty()",
            'lower.startsWith("rbm:")',
            'lower.startsWith("bot:")',
        ):
            self.assertIn(token, repo_code)

    def test_ui_tags_live_observer_simulator_and_offline_invariants(self) -> None:
        messages_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn('testTag("show_read_threads_footer_button")', messages_code)
        self.assertIn('testTag("empty_unread_show_all_button")', messages_code)

        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        self.assertIn('testTag("rcs_business_chat_banner")', detail_code)
        self.assertIn("RbmRichCardCarousel(", detail_code)

        mms_ui_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt"))
        for tag in (
            "rbm_card_carousel_$messageId",
            "rbm_card_${messageId}_$cardIndex",
            "rbm_card_offline_media_${messageId}_$cardIndex",
            "rbm_card_title_${messageId}_$cardIndex",
            "rbm_card_description_${messageId}_$cardIndex",
            "rbm_card_action_${messageId}_${cardIndex}_$actionIndex",
            "rbm_standalone_suggestions_$messageId",
        ):
            self.assertIn(tag, mms_ui_code)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("Telephony.MmsSms.CONTENT_URI", main_code)
        self.assertIn("ContentObserver", main_code)
        self.assertIn("Lifecycle.Event.ON_START", main_code)
        self.assertIn("Lifecycle.Event.ON_STOP", main_code)

        sim_kt = read_text("app/src/main/java/com/example/data/sms/TraiMessageSimulator.kt")
        sim_py = read_text("tools/trai_message_simulator.py")
        self.assertIn('"rbm_burger_king_carousel"', sim_kt)
        self.assertIn('"rbm_burger_king_carousel"', sim_py)

        # Offline & security invariants across all Kotlin files and AndroidManifest
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)
        wap_code = read_text("app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt")
        self.assertIn("100% Offline Mode", wap_code)

        for kt_path in JAVA_DIR.rglob("*.kt"):
            src = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned, src, f"Banned token {banned} in {kt_path}")
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(src.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", src, f"Banned token FLAG_MUTABLE in {kt_path}")


if __name__ == "__main__":
    unittest.main()

import ast
import json
import pathlib
import re
import sqlite3
import subprocess
import sys
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"
SIMULATOR_PY = REPO_ROOT / "tools" / "trai_message_simulator.py"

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


def extract_dao_queries() -> dict[str, str]:
    """Extract @Query SQL strings keyed by SmsDao method name."""
    dao_code = strip_kotlin_comments(
        read_text("app/src/main/java/com/example/data/db/SmsDao.kt")
    )
    pattern = re.compile(
        r'@Query\s*\(\s*(?:"""([\s\S]*?)"""|"([^"]*)")\s*\)\s*'
        r"(?:suspend\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(",
        re.S,
    )
    queries: dict[str, str] = {}
    for match in pattern.finditer(dao_code):
        sql = match.group(1) if match.group(1) is not None else match.group(2)
        fn_name = match.group(3)
        queries[fn_name] = sql.strip()
    return queries


def create_in_memory_room_v2_db() -> sqlite3.Connection:
    """Create an in-memory SQLite database matching Room v2 sms_messages + mms_attachments."""
    conn = sqlite3.connect(":memory:")
    conn.row_factory = sqlite3.Row
    conn.executescript(
        """
        CREATE TABLE sms_messages (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            systemSmsId INTEGER,
            threadKey TEXT NOT NULL,
            rawAddress TEXT NOT NULL,
            contactName TEXT,
            body TEXT NOT NULL,
            bodySha256 TEXT NOT NULL,
            timestampMillis INTEGER NOT NULL,
            isIncoming INTEGER NOT NULL,
            isRead INTEGER NOT NULL,
            isArchived INTEGER NOT NULL,
            category TEXT NOT NULL,
            extractedOtp TEXT,
            confidenceScore REAL NOT NULL,
            classificationSource TEXT NOT NULL,
            transportType TEXT NOT NULL DEFAULT 'SMS',
            deliveryStatus TEXT NOT NULL DEFAULT 'NONE',
            systemMmsId INTEGER,
            mmsSubject TEXT,
            mmsContentLocation TEXT,
            mmsTransactionId TEXT,
            mmsSizeBytes INTEGER NOT NULL DEFAULT 0,
            groupRecipientsJson TEXT,
            replyToMessageId INTEGER,
            replyToSender TEXT,
            replyToSnippet TEXT,
            reactionsJson TEXT,
            isHiddenReaction INTEGER NOT NULL DEFAULT 0,
            isTrashed INTEGER NOT NULL DEFAULT 0,
            trashedAtMillis INTEGER,
            trashGroupId TEXT
        );
        CREATE TABLE mms_attachments (
            id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            messageId INTEGER NOT NULL,
            partIndex INTEGER NOT NULL,
            contentType TEXT NOT NULL,
            fileName TEXT,
            localFilePath TEXT,
            contentId TEXT,
            sizeBytes INTEGER NOT NULL,
            textContent TEXT
        );
        """
    )
    return conn


class RcsRbmAndMmsVisibilitySpecTest(unittest.TestCase):
    """Spec-anchored contract and SQLite tests for RBM/MMS provider sync, UI tags, simulator, and offline security."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.queries = extract_dao_queries()

    def test_provider_query_and_sender_resolution_contracts(self) -> None:
        helper_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt")
        )

        # Must query Telephony.Mms.CONTENT_URI with selection = null (no m_type IN (...) filter)
        mms_batch_match = re.search(
            r"suspend\s+fun\s+readSystemMmsInBatches\s*\(([\s\S]*?)^\s*private\s+fun\s+",
            helper_code,
            re.M,
        )
        self.assertIsNotNone(mms_batch_match, "Could not locate readSystemMmsInBatches")
        mms_batch_body = mms_batch_match.group(1)
        self.assertIn("uri = Telephony.Mms.CONTENT_URI", mms_batch_body)
        self.assertIn("selection = null", mms_batch_body)
        self.assertIn("queryWithColumnFallback(", mms_batch_body)
        self.assertIn("Telephony.Mms.DATE_SENT", mms_batch_body)
        self.assertIn("Telephony.Mms.MESSAGE_TYPE", mms_batch_body)
        self.assertIn("Telephony.Mms.SUBJECT_CHARSET", mms_batch_body)
        self.assertIn("Telephony.Mms.CONTENT_LOCATION", mms_batch_body)
        self.assertIn("Telephony.Mms.MESSAGE_SIZE", mms_batch_body)

        # Multi-tier sender & thread_id lookup + charset decoding + RBM/FT-HTTP/HTML part parsing
        for required in (
            "fun queryWithColumnFallback(",
            "fun buildThreadAddressIndex(",
            "fun lookupSmsThreadAddresses(",
            "fun decodeMmsSubject(",
            "fun resolveMmsSenderAddress(",
            "content://mms-sms/canonical-addresses",
            "content://mms-sms/conversations?simple=true",
            "Telephony.Mms.Part.CHARSET",
            "RcsInteropCodec.isRbmJsonContentType(",
            "RcsInteropCodec.isGsmaFtHttpContentType(",
            'baseCt.equals("text/html", ignoreCase = true)',
            "PhoneAndSenderNormalizer.isPlaceholderSender(",
            "PhoneAndSenderNormalizer.normalizeEpochMillis(",
        ):
            self.assertIn(required, helper_code)

    def test_dao_sql_execution_for_incomplete_healing_same_second_mms_and_unread_visibility(self) -> None:
        for required_q in (
            "existsDuplicateForSync",
            "getIncompleteSystemMmsRows",
            "observeCategoryThreads",
            "observeUnreadCategoryThreads",
            "searchActiveThreads",
        ):
            self.assertIn(required_q, self.queries, f"Missing SmsDao query: {required_q}")

        conn = create_in_memory_room_v2_db()
        try:
            # 1. Incomplete MMS rows (PENDING_DOWNLOAD, UNKNOWN, placeholder body)
            conn.execute(
                """
                INSERT INTO sms_messages (
                    systemMmsId, threadKey, rawAddress, body, bodySha256, timestampMillis,
                    isIncoming, isRead, isArchived, category, confidenceScore, classificationSource,
                    transportType, deliveryStatus, isHiddenReaction
                ) VALUES
                (101, 'MMS-GATEWAY', 'MMS-GATEWAY', 'Incoming MMS', 'sha1', 1732260000000, 1, 0, 0, 'OTHER', 0.0, 'PENDING_MMS_FALLBACK', 'MMS', 'PENDING_DOWNLOAD', 0),
                (102, 'UNKNOWN', 'UNKNOWN', 'Pending offer', 'sha2', 1732260010000, 1, 0, 0, 'OTHER', 0.5, 'LOW_CONF_FALLBACK', 'RCS', 'NONE', 0),
                (103, 'BURGER-KING-INDIA', 'Burger King India', '📎 Attachment', 'sha3', 1732260020000, 1, 1, 0, 'PROMOTIONAL', 0.9, 'EMBEDDED_MODEL', 'RCS', 'NONE', 0),
                (104, 'BURGER-KING-INDIA', 'Burger King India', 'BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤', 'sha4', 1732260030000, 1, 1, 0, 'PROMOTIONAL', 0.95, 'EMBEDDED_MODEL', 'RCS', 'NONE', 0),
                (NULL, 'JK-AXISMR-P', 'JK-AXISMR-P', 'Weekend Rewards', 'sha5', 1732350000000, 1, 0, 0, 'PROMOTIONAL', 0.98, 'TRAI_DLT_P', 'SMS', 'NONE', 0)
                """
            )
            conn.commit()

            incomplete_ids = sorted(
                r["systemMmsId"]
                for r in conn.execute(self.queries["getIncompleteSystemMmsRows"]).fetchall()
            )
            self.assertEqual(incomplete_ids, [101, 102, 103])

            # existsDuplicateForSync only matches systemMmsId IS NULL rows (never collides across distinct MMS IDs)
            dup_mms = conn.execute(
                self.queries["existsDuplicateForSync"],
                {
                    "threadKey": "BURGER-KING-INDIA",
                    "timestampMillis": 1732260030000,
                    "bodySha256": "sha4",
                },
            ).fetchone()[0]
            self.assertEqual(dup_mms, 0)

            dup_sms = conn.execute(
                self.queries["existsDuplicateForSync"],
                {
                    "threadKey": "JK-AXISMR-P",
                    "timestampMillis": 1732350000000,
                    "bodySha256": "sha5",
                },
            ).fetchone()[0]
            self.assertEqual(dup_sms, 1)

            # Unread Promotional tab contains JK-AXISMR-P; All Promotional tab contains both JK-AXISMR-P and Burger King India
            unread_promo = [
                r["threadKey"]
                for r in conn.execute(
                    self.queries["observeUnreadCategoryThreads"], {"category": "PROMOTIONAL"}
                ).fetchall()
            ]
            self.assertEqual(unread_promo, ["JK-AXISMR-P"])

            all_promo = [
                r["threadKey"]
                for r in conn.execute(
                    self.queries["observeCategoryThreads"], {"category": "PROMOTIONAL"}
                ).fetchall()
            ]
            self.assertEqual(all_promo, ["JK-AXISMR-P", "BURGER-KING-INDIA"])

            search_hits = [
                r["threadKey"]
                for r in conn.execute(
                    self.queries["searchActiveThreads"], {"query": "BLACK FRIDAY"}
                ).fetchall()
            ]
            self.assertEqual(search_hits, ["BURGER-KING-INDIA"])
        finally:
            conn.close()

    def test_repository_codec_normalizer_ui_and_observer_contracts(self) -> None:
        repo_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")
        )
        for token in (
            "getIncompleteSystemMmsRows()",
            "existsDuplicateForSync(",
            "smsDao.getAttachmentsForMessage(msg.id).isEmpty()",
            'lower.startsWith("rbm:")',
            'lower.startsWith("bot:")',
            "RcsInteropCodec.parseRbmPayload(",
        ):
            self.assertIn(token, repo_code)

        rcs_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/RcsInteropCodec.kt")
        )
        for model in ("RbmSuggestionAction", "RbmRichCard", "ParsedRbmPayload"):
            self.assertRegex(rcs_code, rf"@Serializable\s+data\s+class\s+{model}\b")
        self.assertIn("FEATURE_PROCESS_NAMESPACES", rcs_code)
        self.assertIn("fun stripHtmlOffline(", rcs_code)

        norm_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/domain/classifier/PhoneAndSenderNormalizer.kt")
        )
        self.assertIn("rbm|bot", norm_code)
        self.assertIn("fun isPlaceholderSender(", norm_code)
        self.assertIn("fun normalizeEpochMillis(", norm_code)

        model_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/domain/classifier/EmbeddedKotlinSmsModel.kt")
        )
        self.assertIn("promoCampaignPhraseRegex", model_code)

        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        self.assertIn('testTag("show_read_threads_footer_button")', messages_code)
        self.assertIn('testTag("empty_unread_show_all_button")', messages_code)

        detail_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        )
        self.assertIn('testTag("rcs_business_chat_banner")', detail_code)
        self.assertIn("RbmRichCardCarousel(", detail_code)

        mms_ui_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt")
        )
        for tag_prefix in (
            "rbm_card_carousel_",
            "rbm_card_",
            "rbm_card_offline_media_",
            "rbm_card_title_",
            "rbm_card_description_",
            "rbm_card_action_",
            "rbm_standalone_suggestions_",
            "mms_file_card_",
        ):
            self.assertIn(tag_prefix, mms_ui_code)

        main_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/MainActivity.kt")
        )
        self.assertIn("Telephony.MmsSms.CONTENT_URI", main_code)
        self.assertIn("ContentObserver", main_code)
        self.assertIn("Lifecycle.Event.ON_START", main_code)
        self.assertIn("Lifecycle.Event.ON_STOP", main_code)

    def test_simulator_rbm_scenario_and_cli_support(self) -> None:
        sim_kt = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/TraiMessageSimulator.kt")
        )
        self.assertIn('"rbm_burger_king_carousel"', sim_kt)
        self.assertIn('"Burger King India"', sim_kt)

        self_test = subprocess.run(
            [sys.executable, str(SIMULATOR_PY), "--self-test"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(self_test.returncode, 0, self_test.stderr)
        self.assertIn("PASSED", self_test.stdout)

        list_proc = subprocess.run(
            [sys.executable, str(SIMULATOR_PY), "--list-scenarios"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(list_proc.returncode, 0, list_proc.stderr)
        scenarios = {s["scenario_id"]: s for s in json.loads(list_proc.stdout)}
        self.assertIn("rbm_burger_king_carousel", scenarios)
        bk = scenarios["rbm_burger_king_carousel"]
        self.assertEqual(bk["address"], "Burger King India")
        self.assertEqual(bk["transport"], "RCS")
        self.assertEqual(bk["expected_category"], "PROMOTIONAL")
        self.assertTrue(bk["expected_read"])
        self.assertFalse(bk["adb_pdu_supported"])

        adb_proc = subprocess.run(
            [sys.executable, str(SIMULATOR_PY), "--send-adb", "--scenario", "rbm_burger_king_carousel"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(adb_proc.returncode, 2)
        self.assertIn("TraiMessageSimulator.kt", adb_proc.stderr)

    def test_zero_network_and_security_invariants(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual(app_elem.attrib.get(f"{ANDROID_NS}allowBackup"), "false")
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        wap_code = read_text("app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt")
        self.assertIn("100% Offline Mode", wap_code)

        for kt_path in JAVA_DIR.rglob("*.kt"):
            src = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned in (
                "HttpURLConnection",
                "okhttp3",
                "retrofit2",
                "android.webkit.WebView",
            ):
                self.assertNotIn(banned, src, f"Banned symbol {banned} in {kt_path}")
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(src.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", src, f"Banned symbol FLAG_MUTABLE in {kt_path}")
            self.assertIsNone(
                re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", src),
                f"Unexpected FLAG_SECURE set/add in {kt_path}",
            )
            self.assertNotIn("SecureFlagPolicy.SecureOn", src)

        sim_tree = ast.parse(read_text("tools/trai_message_simulator.py"))
        banned_mods = {"urllib", "http", "socket", "ssl", "ftplib", "smtplib", "requests", "httpx", "aiohttp", "websocket"}
        for node in ast.walk(sim_tree):
            if isinstance(node, ast.Import):
                for alias in node.names:
                    self.assertNotIn(alias.name.split(".")[0], banned_mods)
            elif isinstance(node, ast.ImportFrom) and node.module:
                self.assertNotIn(node.module.split(".")[0], banned_mods)


if __name__ == "__main__":
    unittest.main()

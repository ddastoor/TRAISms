import pathlib
import re
import sqlite3
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
MAIN_DIR = REPO_ROOT / "app" / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and line comments while preserving strings."""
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


def extract_search_active_threads_sql() -> str:
    dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
    pattern = re.compile(
        r'@Query\s*\(\s*(?:"""([\s\S]*?)"""|"([^"]*)")\s*\)\s*'
        r"(?:suspend\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(",
        re.S,
    )
    for match in pattern.finditer(dao_code):
        if match.group(3) == "searchActiveThreads":
            sql = match.group(1) if match.group(1) is not None else match.group(2)
            return sql.strip()
    raise AssertionError("searchActiveThreads query not found in SmsDao.kt")


class GsmaRbmCarouselAndSenderPolishSpecTest(unittest.TestCase):
    """Spec checks for GSMA UP 2.0 carousel, humanized RBM senders, search, external CTA validation & security."""

    def test_sender_humanizer_gsma_parser_and_part_fallback_contracts(self) -> None:
        norm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/domain/classifier/PhoneAndSenderNormalizer.kt"))
        self.assertIn("fun isRbmAgentAddress(", norm_code)
        self.assertIn("fun formatDisplaySender(", norm_code)

        rcs_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/RcsInteropCodec.kt"))
        for token in (
            "generalPurposeCardCarousel",
            "generalPurposeCard",
            "urlAction",
            "dialPhoneNumber",
            "mapAction",
            "fun synthesizeBridgedMultiImageCarousel(",
        ):
            self.assertIn(token, rcs_code)

        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        self.assertIn("application/octet-stream", helper_code)
        self.assertIn(".json", helper_code)

    def test_dao_space_normalized_rbm_search_preserves_ten_escape_clauses(self) -> None:
        sql = extract_search_active_threads_sql()
        self.assertEqual(sql.count("ESCAPE '\\'"), 10)
        self.assertIn("REPLACE(REPLACE(rawAddress, '_', ' '), '-', ' ')", sql)
        self.assertIn("REPLACE(REPLACE(m2.rawAddress, '_', ' '), '-', ' ')", sql)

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
        try:
            conn.execute(
                """
                INSERT INTO sms_messages (
                    threadKey, rawAddress, contactName, body, bodySha256, timestampMillis,
                    isIncoming, isRead, isArchived, category, confidenceScore, classificationSource, transportType
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                (
                    "BURGER_KING_INDIA_IXYEUOOE_AGENT@RBM.GOOG",
                    "burger_king_india_ixyeuooe_agent@rbm.goog",
                    None,
                    "4 Images",
                    "sha",
                    1_000_000,
                    1,
                    1,
                    0,
                    "PROMOTIONAL",
                    0.9,
                    "EMBEDDED_MODEL",
                    "RCS",
                ),
            )
            conn.commit()
            rows = conn.execute(sql, {"query": "Burger King"}).fetchall()
            self.assertEqual([r["threadKey"] for r in rows], ["BURGER_KING_INDIA_IXYEUOOE_AGENT@RBM.GOOG"])
        finally:
            conn.close()

    def test_ui_tags_safe_intent_schemes_zero_network_and_unblocked_screenshots(self) -> None:
        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        for token in (
            "fun launchRbmSuggestionAction(",
            'testTag("thread_header_rbm_badge")',
            'testTag("rcs_business_readonly_footer")',
            'setOf("https", "http")',
            "Intent.ACTION_VIEW",
            "Intent.ACTION_DIAL",
        ):
            self.assertIn(token, detail_code)

        row_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/ThreadRowItem.kt"))
        self.assertIn("PhoneAndSenderNormalizer.formatDisplaySender(", row_code)
        self.assertIn("thread_rbm_verified_badge_", row_code)

        mms_ui_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt"))
        self.assertIn("rbm_card_image_", mms_ui_code)
        self.assertIn("rbm_card_page_badge_", mms_ui_code)

        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)

        for kt_path in JAVA_DIR.rglob("*.kt"):
            src = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned, src, f"Forbidden token {banned} in {kt_path}")
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(src.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", src, f"Forbidden token FLAG_MUTABLE in {kt_path}")
            self.assertIsNone(re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", src))
            self.assertNotIn("SecureFlagPolicy.SecureOn", src)


if __name__ == "__main__":
    unittest.main()

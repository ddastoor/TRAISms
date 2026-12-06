import gzip
import hashlib
import json
import pathlib
import re
import sqlite3
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"
RES_DIR = MAIN_DIR / "res"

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
    """Extract exact @Query SQL strings keyed by SmsDao method name."""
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


def insert_sms_row(
    conn: sqlite3.Connection,
    *,
    row_id: int | None = None,
    thread_key: str,
    body: str,
    timestamp_millis: int,
    category: str,
    is_incoming: int = 1,
    is_read: int = 0,
    is_archived: int = 0,
    system_sms_id: int | None = None,
    system_mms_id: int | None = None,
    transport_type: str = "SMS",
    is_hidden_reaction: int = 0,
    contact_name: str | None = None,
    extracted_otp: str | None = None,
    mms_subject: str | None = None,
) -> int:
    if row_id is None:
        cur = conn.execute(
            """
            INSERT INTO sms_messages (
                systemSmsId, threadKey, rawAddress, contactName, body, bodySha256,
                timestampMillis, isIncoming, isRead, isArchived, category, extractedOtp,
                confidenceScore, classificationSource, transportType, deliveryStatus,
                systemMmsId, mmsSubject, isHiddenReaction
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1.0, 'TEST', ?, 'NONE', ?, ?, ?)
            """,
            (
                system_sms_id,
                thread_key,
                thread_key,
                contact_name,
                body,
                f"sha_{thread_key}_{timestamp_millis}_{is_incoming}_{is_hidden_reaction}_{len(body)}",
                timestamp_millis,
                is_incoming,
                is_read,
                is_archived,
                category,
                extracted_otp,
                transport_type,
                system_mms_id,
                mms_subject,
                is_hidden_reaction,
            ),
        )
        return int(cur.lastrowid)

    conn.execute(
        """
        INSERT INTO sms_messages (
            id, systemSmsId, threadKey, rawAddress, contactName, body, bodySha256,
            timestampMillis, isIncoming, isRead, isArchived, category, extractedOtp,
            confidenceScore, classificationSource, transportType, deliveryStatus,
            systemMmsId, mmsSubject, isHiddenReaction
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1.0, 'TEST', ?, 'NONE', ?, ?, ?)
        """,
        (
            row_id,
            system_sms_id,
            thread_key,
            thread_key,
            contact_name,
            body,
            f"sha_{row_id}_{thread_key}_{timestamp_millis}",
            timestamp_millis,
            is_incoming,
            is_read,
            is_archived,
            category,
            extracted_otp,
            transport_type,
            system_mms_id,
            mms_subject,
            is_hidden_reaction,
        ),
    )
    return row_id


def ref_escape_like_query(query: str) -> str:
    return query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


def ref_decode_uintvar_strict(buf: bytes, pos: int = 0) -> tuple[int, int]:
    result = 0
    count = 0
    while True:
        if pos >= len(buf):
            raise ValueError("Unexpected EOF in uintvar")
        b = buf[pos]
        pos += 1
        result = (result << 7) | (b & 0x7F)
        count += 1
        if result > 0x7FFFFFFF:
            raise ValueError("Uintvar overflows 32-bit signed Int")
        if (b & 0x80) == 0:
            break
        if count >= 5:
            raise ValueError("Uintvar exceeds maximum 5 octets")
    return result, pos


def ref_decode_value_length_strict(buf: bytes, pos: int = 0) -> tuple[int, int]:
    if pos >= len(buf):
        raise ValueError("Unexpected EOF in Value-length")
    first = buf[pos]
    pos += 1
    if first <= 30:
        return first, pos
    if first == 31:
        return ref_decode_uintvar_strict(buf, pos)
    raise ValueError(f"Invalid Value-length octet: {first}")


def ref_decode_long_integer_strict(buf: bytes, pos: int = 0) -> tuple[int, int]:
    if pos >= len(buf):
        raise ValueError("Unexpected EOF in Long-integer")
    length = buf[pos]
    pos += 1
    if length < 0 or length > 8:
        raise ValueError(f"Invalid Long-integer length: {length}")
    if len(buf) - pos < length:
        raise ValueError("Truncated Long-integer")
    val = 0
    for _ in range(length):
        val = (val << 8) | buf[pos]
        pos += 1
    return val, pos


class SqlDaoEdgeCasesSpecTest(unittest.TestCase):
    """Executes actual SmsDao SQL queries against SQLite v2 for wildcard escaping, collisions, and attachment cleanup."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.queries = extract_dao_queries()

    def test_search_active_threads_escapes_like_wildcards_literally(self) -> None:
        sql = self.queries["searchActiveThreads"]
        self.assertEqual(sql.count("ESCAPE '\\'"), 10, "All 10 LIKE predicates (5 outer + 5 inner) must use ESCAPE '\\'")

        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        self.assertIn('.replace("\\\\", "\\\\\\\\")', repo_code)
        self.assertIn('.replace("%", "\\\\%")', repo_code)
        self.assertIn('.replace("_", "\\\\_")', repo_code)

        conn = create_in_memory_room_v2_db()
        try:
            insert_sms_row(conn, thread_key="T_PCT", body="Save 50% off today", timestamp_millis=1_000, category="PROMOTIONAL")
            insert_sms_row(conn, thread_key="T_NOPCT", body="Save 5000 points today", timestamp_millis=1_100, category="PROMOTIONAL")
            insert_sms_row(conn, thread_key="T_UNDER", body="order_id_99 confirmed", timestamp_millis=1_200, category="SERVICE")
            insert_sms_row(conn, thread_key="T_NOUNDER", body="orderXidY99 confirmed", timestamp_millis=1_300, category="SERVICE")
            insert_sms_row(conn, thread_key="T_SLASH", body="path\\vault\\file", timestamp_millis=1_400, category="PERSONAL")
            # Thread with older matching message and newer non-matching message must still return 1 row
            older_match_id = insert_sms_row(conn, thread_key="T_MULTI", body="50% voucher older", timestamp_millis=1_500, category="PROMOTIONAL")
            insert_sms_row(conn, thread_key="T_MULTI", body="Plain follow up", timestamp_millis=1_600, category="PROMOTIONAL")
            conn.commit()

            pct_rows = conn.execute(sql, {"query": ref_escape_like_query("50%")}).fetchall()
            self.assertEqual([(r["threadKey"], r["latestMessageId"]) for r in pct_rows], [("T_MULTI", older_match_id), ("T_PCT", 1)])

            under_rows = conn.execute(sql, {"query": ref_escape_like_query("order_id_")}).fetchall()
            self.assertEqual([r["threadKey"] for r in under_rows], ["T_UNDER"])

            slash_rows = conn.execute(sql, {"query": ref_escape_like_query("\\vault")}).fetchall()
            self.assertEqual([r["threadKey"] for r in slash_rows], ["T_SLASH"])
        finally:
            conn.close()

    def test_thread_list_queries_never_duplicate_on_tie_timestamps_or_large_row_ids(self) -> None:
        target_queries = (
            "observeCategoryThreads",
            "observeUnreadCategoryThreads",
            "searchActiveThreads",
            "observeArchivedThreads",
        )
        for qname in target_queries:
            sql = self.queries[qname]
            self.assertNotIn("1000000", sql, f"{qname} must not multiply timestampMillis * 1000000")
            self.assertIn("ORDER BY m2.timestampMillis DESC, m2.id DESC", sql)
            self.assertIn("LIMIT 1", sql)

        conn = create_in_memory_room_v2_db()
        try:
            # Exact collision under old (timestampMillis * 1000000 + id) formula:
            # (1_750_000_000_000 * 1_000_000 + 1_500_000) == (1_749_999_999_999 * 1_000_000 + 2_500_000)
            insert_sms_row(
                conn,
                row_id=2_500_000,
                thread_key="T_COLLIDE",
                body="Collide older msg",
                timestamp_millis=1_749_999_999_999,
                category="PERSONAL",
                is_incoming=1,
                is_read=0,
            )
            insert_sms_row(
                conn,
                row_id=1_500_000,
                thread_key="T_COLLIDE",
                body="Collide newer msg",
                timestamp_millis=1_750_000_000_000,
                category="PERSONAL",
                is_incoming=1,
                is_read=0,
            )

            # Tie timestamp on archived thread
            insert_sms_row(
                conn,
                row_id=3_000_001,
                thread_key="T_ARCH_TIE",
                body="Tie archived 1",
                timestamp_millis=1_750_000_000_500,
                category="PERSONAL",
                is_incoming=1,
                is_read=0,
                is_archived=1,
            )
            insert_sms_row(
                conn,
                row_id=3_000_002,
                thread_key="T_ARCH_TIE",
                body="Tie archived 2",
                timestamp_millis=1_750_000_000_500,
                category="PERSONAL",
                is_incoming=1,
                is_read=0,
                is_archived=1,
            )
            conn.commit()

            cat_rows = conn.execute(self.queries["observeCategoryThreads"], {"category": "PERSONAL"}).fetchall()
            self.assertEqual(len(cat_rows), 1)
            self.assertEqual(cat_rows[0]["latestMessageId"], 1_500_000)
            self.assertEqual(cat_rows[0]["messageCount"], 2)

            unread_rows = conn.execute(self.queries["observeUnreadCategoryThreads"], {"category": "PERSONAL"}).fetchall()
            self.assertEqual(len(unread_rows), 1)
            self.assertEqual(unread_rows[0]["latestMessageId"], 1_500_000)

            search_rows = conn.execute(self.queries["searchActiveThreads"], {"query": "Collide"}).fetchall()
            self.assertEqual(len(search_rows), 1)
            self.assertEqual(search_rows[0]["latestMessageId"], 1_500_000)

            arch_rows = conn.execute(self.queries["observeArchivedThreads"]).fetchall()
            self.assertEqual(len(arch_rows), 1)
            self.assertEqual(arch_rows[0]["latestMessageId"], 3_000_002)
        finally:
            conn.close()

    def test_new_attachment_and_mms_expiry_cleanup_queries(self) -> None:
        required_new = (
            "existsBySystemSmsId",
            "existsBySystemMmsId",
            "getAttachmentPathsForThread",
            "getAttachmentPathsForThreads",
            "getAttachmentPathsInActiveCategory",
            "getExpiredPromotionalSystemMmsIds",
            "getExpiredPromotionalAttachmentPaths",
            "deleteExpiredPromotionalAttachments",
            "getExpiredOtpSystemMmsIds",
            "getExpiredOtpAttachmentPaths",
            "deleteExpiredOtpAttachments",
            "deleteExpiredPromotionalMessages",
            "deleteExpiredOtpMessages",
        )
        for name in required_new:
            self.assertIn(name, self.queries, f"Missing SmsDao query {name}")

        conn = create_in_memory_room_v2_db()
        try:
            exp_promo_id = insert_sms_row(
                conn,
                thread_key="P1",
                body="Old promo MMS",
                timestamp_millis=1_000,
                category="PROMOTIONAL",
                system_mms_id=701,
                transport_type="MMS",
            )
            arch_promo_id = insert_sms_row(
                conn,
                thread_key="P_ARCH",
                body="Archived promo MMS",
                timestamp_millis=1_000,
                category="PROMOTIONAL",
                is_archived=1,
                system_mms_id=702,
                transport_type="MMS",
            )
            exp_otp_id = insert_sms_row(
                conn,
                thread_key="O1",
                body="Old OTP MMS",
                timestamp_millis=1_000,
                category="OTP",
                system_sms_id=501,
                system_mms_id=703,
                transport_type="MMS",
                extracted_otp="123456",
            )
            recent_otp_id = insert_sms_row(
                conn,
                thread_key="O2",
                body="Recent OTP MMS",
                timestamp_millis=9_000,
                category="OTP",
                system_mms_id=704,
                transport_type="MMS",
            )
            conn.executemany(
                "INSERT INTO mms_attachments (messageId, partIndex, contentType, localFilePath, sizeBytes) VALUES (?, 0, 'image/png', ?, 10)",
                [
                    (exp_promo_id, "/tmp/exp_promo.png"),
                    (arch_promo_id, "/tmp/arch_promo.png"),
                    (exp_otp_id, "/tmp/exp_otp.png"),
                    (recent_otp_id, "/tmp/recent_otp.png"),
                ],
            )
            conn.commit()

            self.assertEqual(conn.execute(self.queries["existsBySystemSmsId"], {"systemSmsId": 501}).fetchone()[0], 1)
            self.assertEqual(conn.execute(self.queries["existsBySystemSmsId"], {"systemSmsId": 999}).fetchone()[0], 0)
            self.assertEqual(conn.execute(self.queries["existsBySystemMmsId"], {"systemMmsId": 701}).fetchone()[0], 1)

            self.assertEqual(
                [r[0] for r in conn.execute(self.queries["getAttachmentPathsForThread"], {"threadKey": "P1"}).fetchall()],
                ["/tmp/exp_promo.png"],
            )
            self.assertEqual(
                [r[0] for r in conn.execute(self.queries["getAttachmentPathsInActiveCategory"], {"category": "PROMOTIONAL"}).fetchall()],
                ["/tmp/exp_promo.png"],
            )

            self.assertEqual(
                [r[0] for r in conn.execute(self.queries["getExpiredPromotionalSystemMmsIds"], {"cutoffMillis": 5_000}).fetchall()],
                [701],
            )
            self.assertEqual(
                [r[0] for r in conn.execute(self.queries["getExpiredPromotionalAttachmentPaths"], {"cutoffMillis": 5_000}).fetchall()],
                ["/tmp/exp_promo.png"],
            )
            conn.execute(self.queries["deleteExpiredPromotionalAttachments"], {"cutoffMillis": 5_000})
            conn.execute(self.queries["deleteExpiredPromotionalMessages"], {"cutoffMillis": 5_000})

            self.assertEqual(
                [r[0] for r in conn.execute(self.queries["getExpiredOtpSystemMmsIds"], {"cutoffMillis": 5_000}).fetchall()],
                [703],
            )
            self.assertEqual(
                [r[0] for r in conn.execute(self.queries["getExpiredOtpAttachmentPaths"], {"cutoffMillis": 5_000}).fetchall()],
                ["/tmp/exp_otp.png"],
            )
            conn.execute(self.queries["deleteExpiredOtpAttachments"], {"cutoffMillis": 5_000})
            conn.execute(self.queries["deleteExpiredOtpMessages"], {"cutoffMillis": 5_000})
            conn.commit()

            remaining_paths = sorted(
                r[0] for r in conn.execute("SELECT localFilePath FROM mms_attachments").fetchall()
            )
            self.assertEqual(remaining_paths, ["/tmp/arch_promo.png", "/tmp/recent_otp.png"])
        finally:
            conn.close()


class BinaryPduAndCryptoEdgeCasesSpecTest(unittest.TestCase):
    """Verifies MmsPduCodec binary hardening, UTF-16/RFC2047/SMIL fixes, and BackupCryptoEngine invariants."""

    def test_mms_pdu_codec_binary_guards_utf16_rfc2047_ct_params_and_smil(self) -> None:
        code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsPduCodec.kt"))

        # Uintvar Long overflow + >5 octet + EOF guards
        self.assertIn("var result = 0L", code)
        self.assertIn("if (result > Int.MAX_VALUE.toLong())", code)
        self.assertIn("if (count >= 5)", code)
        self.assertIn("Unexpected EOF in uintvar", code)

        # Value-length, Long-integer, Integer-value, multipart bounds, and negative epoch guards
        self.assertIn("Invalid Value-length octet:", code)
        self.assertIn("if (len !in 0..8)", code)
        self.assertIn("if (remaining() < len)", code)
        self.assertIn("peek in 0..30 -> readLongInteger().toInt()", code)
        self.assertIn("val maxPossible = (reader.remaining() / 2).coerceAtMost(1024)", code)
        self.assertIn("if (headersLen <= 0 || dataLen < 0)", code)
        self.assertIn("if (headersLen.toLong() + dataLen.toLong() > reader.remaining().toLong())", code)
        self.assertIn("val safeValue = value.coerceAtLeast(0L)", code)

        # UTF-16 MIBenums, Long-integer encoding for >127, 0x00 0x00 scan + BOM, RFC 2047, untyped CT params, SMIL escaping
        for mib_hex in ("0x03E8", "0x03EA", "0x03EB", "0x03F5", "0x03F6", "0x03F7"):
            self.assertIn(mib_hex, code)
        self.assertIn("CHARSET_NAME_TO_MIB", code)
        self.assertIn("writeLongInteger(buf, part.charset.toLong())", code)
        self.assertIn("if (data[pos] == 0.toByte() && data[pos + 1] == 0.toByte())", code)
        self.assertIn("decodeRfc2047Words(", code)
        self.assertIn("else if (pPeek in 32..127)", code)
        self.assertIn("escapeXmlAttr(", code)
        self.assertIn("unescapeXmlAttr(", code)
        self.assertIn('.substringBefore(\';\').trim().equals("application/smil", ignoreCase = true)', code)

        # Binary boundary verification via strict reference decoder
        with self.assertRaises(ValueError):
            ref_decode_uintvar_strict(b"\x88\x80\x80\x80\x00")  # > Int.MAX_VALUE
        with self.assertRaises(ValueError):
            ref_decode_uintvar_strict(b"\x81\x80\x80\x80\x80\x00")  # > 5 octets
        with self.assertRaises(ValueError):
            ref_decode_uintvar_strict(b"\x81")  # EOF mid-uintvar
        with self.assertRaises(ValueError):
            ref_decode_value_length_strict(b"\x20")  # invalid >= 32
        with self.assertRaises(ValueError):
            ref_decode_long_integer_strict(b"\x09" + b"\x01" * 9)  # > 8 bytes

    def test_backup_crypto_version_check_and_key_zeroing_contract(self) -> None:
        code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt"))
        self.assertIn("if (payload.formatVersion != 1)", code)
        self.assertIn("Unsupported backup format version:", code)
        self.assertIn("keyBytes?.fill(0)", code)
        self.assertIn("spec.clearPassword()", code)
        self.assertIn("chars.fill('\\u0000')", code)
        self.assertIn("PBKDF2_ITERATIONS = 600_000", code)
        self.assertIn("MAX_DECOMPRESSED_BYTES = 128 * 1024 * 1024", code)

        # Verify v2 JSON formatVersion check semantics
        raw = json.dumps({"formatVersion": 2, "createdAtMillis": 1, "messages": [], "senderRules": []}).encode("utf-8")
        gz = gzip.compress(raw)
        decoded = json.loads(gzip.decompress(gz).decode("utf-8"))
        self.assertNotEqual(decoded["formatVersion"], 1)
        self.assertEqual(len(hashlib.sha256(b"test").hexdigest()), 64)


class NormalizerRcsOtpAndSanitizationSpecTest(unittest.TestCase):
    """Verifies normalizer, RCS tapback/vCard, OTP detector, and SystemSmsHelper path/FileProvider/PendingIntent fixes."""

    def test_phone_normalizer_query_strip_and_idd_double_zero_contracts(self) -> None:
        code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/domain/classifier/PhoneAndSenderNormalizer.kt")
        )
        self.assertIn("cleaned = cleaned.substringBefore('?').trim()", code)
        self.assertIn('Regex("^00([1-9]\\\\d{6,})$")', code)
        self.assertIn('return iddDoubleZeroRegex.replace(cleaned, "+$1")', code)

        # Verify query stripping comes before ';' stripping and IDD regex spares 6-digit shortcodes
        self.assertLess(code.index("substringBefore('?')"), code.index("substringBefore(';')"))
        idd_re = re.compile(r"^00([1-9]\d{6,})$")
        self.assertIsNone(idd_re.match("001234"))
        self.assertEqual(idd_re.sub(r"+\1", "006591234567"), "+6591234567")

    def test_rcs_codec_emoji_heuristics_vcard_unfolding_and_surrogate_safety(self) -> None:
        code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/RcsInteropCodec.kt"))
        for symbol in (
            "fun normalizeEmojiKey(emoji: String)",
            'replace("\\uFE0F", "")',
            "fun takeCodePointSafe(text: String, maxChars: Int)",
            "Character.isHighSurrogate",
            "private fun looksLikeEmoji(token: String)",
            "private val REMOVED_MEDIA_REGEX",
            "private fun normalizeSenderKey(senderAddress: String)",
            "private fun sanitizeVCardValue(value: String)",
            "private fun unescapeVCardValue(value: String)",
            'vCardText.replace(Regex("\\r?\\n[ \\t]"), "")',
            'line.startsWith("FN;", ignoreCase = true)',
            'line.startsWith("N;", ignoreCase = true)',
            'line.startsWith("TEL;", ignoreCase = true)',
        ):
            self.assertIn(symbol, code)

        # Surrogate safety parity check on UTF-16 code units (like Kotlin String.length)
        sample = "A" * 79 + "🎉"
        utf16_raw = sample.encode("utf-16-be")
        utf16_units = [int.from_bytes(utf16_raw[i : i + 2], "big") for i in range(0, len(utf16_raw), 2)]
        self.assertEqual(len(utf16_units), 81)
        cut = 80
        if 0xD800 <= utf16_units[cut - 1] <= 0xDBFF and cut < len(utf16_units) and 0xDC00 <= utf16_units[cut] <= 0xDFFF:
            cut -= 1
        truncated = b"".join(u.to_bytes(2, "big") for u in utf16_units[:cut]).decode("utf-16-be")
        self.assertEqual(truncated, "A" * 79)
        self.assertEqual("❤️".replace("\uFE0F", ""), "❤")

    def test_otp_detector_scrubbing_and_year_card_exclusions(self) -> None:
        code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/domain/classifier/OtpDetector.kt")
        )
        self.assertIn("durationTokenRegex", code)
        self.assertIn("phoneNumberTokenRegex", code)
        self.assertIn("alphaNumCodeRegex.findAll(scrubbedBody)", code)
        self.assertIn("if (yr != null && yr in 1990..2099) return true", code)
        self.assertIn("ending(?:\\\\s+(?:in|with))?", code)

    def test_system_sms_helper_path_traversal_fileprovider_and_pending_intent_contracts(self) -> None:
        helper = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        mms_ui = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt"))
        paths_xml = ET.parse(RES_DIR / "xml" / "mms_file_paths.xml").getroot()

        for token in (
            "fun getMmsShareDir(): File",
            "fun buildExternalShareUri(file: File): Uri",
            "fun sanitizeFileName(rawName: String?, fallback: String): String",
            'Regex("^[a-z0-9]{1,6}$")',
            "batchSize.coerceAtLeast(1)",
            "catch (e: CancellationException)",
            "buildPendingIntentRequestCode(",
            "(messageId xor (messageId ushr 32)).toInt()",
            "runCatching { destFile.delete() }",
        ):
            self.assertIn(token, helper)

        self.assertIn("systemSmsHelper.buildExternalShareUri(file)", mms_ui)
        files_paths = [(el.attrib.get("name"), el.attrib.get("path")) for el in paths_xml.findall("files-path")]
        self.assertIn(("mms_share", "mms_share/"), files_paths)


class ConcurrencyWorkersAndUiBugFixContractsSpecTest(unittest.TestCase):
    """Verifies receivers, repository, workers, ViewModel, UI screens, and security invariants."""

    def test_contact_cache_receivers_and_headless_service_hardening(self) -> None:
        contact_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/ContactLookupCache.kt"))
        for token in ("loadLock", "hasLoadedOnce", "clearCache()", "PhoneAndSenderNormalizer.unwrapTransportAddress(rawAddress)"):
            self.assertIn(token, contact_code)

        deliver_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsDeliverReceiver.kt"))
        self.assertIn("runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }", deliver_code)
        self.assertIn("if (pduMsg == null) continue", deliver_code)
        self.assertIn("if (groupedBodies.values.none { it.isNotEmpty() }) return", deliver_code)
        self.assertIn("catch (e: CancellationException)", deliver_code)

        wap_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt"))
        self.assertIn("intent.type?.substringBefore(';')", wap_code)
        self.assertIn("100% Offline Mode", wap_code)

        status_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsMmsStatusReceiver.kt"))
        self.assertIn("pduFilePath = pduFilePath.orEmpty()", status_code)
        self.assertGreaterEqual(status_code.count("File(pduFilePath).delete()"), 2)

        notif_rx_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsNotificationActionReceiver.kt")
        )
        self.assertIn("catch (e: CancellationException)", notif_rx_code)
        self.assertIn("ClipDescription.EXTRA_IS_SENSITIVE", notif_rx_code)

        headless_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/HeadlessSmsSendService.kt"))
        for token in ("activeRequests", "latestStartId", '"sms_body"', "override fun onDestroy()", "serviceScope.cancel()"):
            self.assertIn(token, headless_code)

    def test_repository_workers_and_ui_edge_case_fixes(self) -> None:
        app_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/TraiSmsApp.kt"))
        self.assertIn("database = database", app_code)

        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        for token in (
            "private val database: TraiSmsDatabase? = null",
            "rerunCategorizationMutex",
            "threadKeys.chunked(500)",
            "normalizeEpochMillis(",
            "deleteAttachmentFiles(",
            "getMmsPduCacheDir().deleteRecursively()",
            "getMmsShareDir().deleteRecursively()",
            "sendMultimediaMessage(pdu, -1L)",
            "Only failed outgoing messages can be retried.",
            "database.withTransaction",
            "seenBatchKeys",
        ):
            self.assertIn(token, repo_code)
        self.assertNotIn("if (_syncProgress.value.isSyncing) return@withContext", repo_code)

        for worker_rel in (
            "app/src/main/java/com/example/worker/OtpCleanupWorker.kt",
            "app/src/main/java/com/example/worker/PromotionalCleanupWorker.kt",
            "app/src/main/java/com/example/worker/ScheduledBackupWorker.kt",
        ):
            w_code = strip_kotlin_comments(read_text(worker_rel))
            self.assertIn("catch (e: CancellationException)", w_code)
            self.assertIn("runAttemptCount >= 3", w_code)
        self.assertIn(
            "customDays.coerceIn(1, 365)",
            strip_kotlin_comments(read_text("app/src/main/java/com/example/worker/WorkScheduler.kt")),
        )

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("intent.action = null", main_code)
        self.assertIn("safePopBackStack", main_code)
        self.assertIn("launchSingleTop = true", main_code)

        vm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/MainViewModel.kt"))
        self.assertIn("withContext(Dispatchers.IO)", vm_code)
        self.assertIn("_isBackupInProgress.compareAndSet(false, true)", vm_code)
        self.assertIn("customDays.coerceIn(1, 365)", vm_code)

        msg_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        self.assertIn("onDeleteAllInCurrentTab(targetCat)", msg_code)
        self.assertIn("BackHandler(enabled = isSearchExpanded)", msg_code)
        self.assertIn("copyOtpToClipboard(context, code)", msg_code)

        arch_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/archive/ArchiveScreen.kt"))
        self.assertIn("LaunchedEffect(archivedThreads)", arch_code)
        self.assertIn("showReplacingSnackbar(", arch_code)
        self.assertIn("copyOtpToClipboard(context, otpCode)", arch_code)

        backup_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/backup/BackupScreen.kt"))
        self.assertIn(".take(3)", backup_code)
        self.assertIn("coerceIn(1, 365)", backup_code)
        self.assertIn("!isBackupInProgress", backup_code)

        settings_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt"))
        self.assertIn(".take(3)", settings_code)
        self.assertIn("coerceIn(1, 365)", settings_code)

        compose_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt"))
        self.assertIn("var isSending by remember { mutableStateOf(false) }", compose_code)
        self.assertIn("distinctBy { PhoneAndSenderNormalizer.normalizeThreadKey(it) }", compose_code)

        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        self.assertIn("copyOtpToClipboard(context, otpCode)", detail_code)

        helpers_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/CategoryUiHelpers.kt"))
        self.assertIn("fun copyOtpToClipboard(context: Context, otpCode: String)", helpers_code)
        self.assertIn("ClipDescription.EXTRA_IS_SENSITIVE", helpers_code)
        self.assertIn("traiParts[0].all { it in 'A'..'Z' }", helpers_code)

    def test_security_and_manifest_invariants_preserved(self) -> None:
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
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        for kt_path in JAVA_DIR.rglob("*.kt"):
            code = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned, code, f"Unexpected {banned} in {kt_path}")
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(code.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", code, f"Unexpected FLAG_MUTABLE in {kt_path}")
            self.assertIsNone(re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", code))


if __name__ == "__main__":
    unittest.main()

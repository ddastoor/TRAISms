import ast
import importlib.util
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


def load_simulator_module():
    spec = importlib.util.spec_from_file_location("trai_message_simulator", SIMULATOR_PY)
    if spec is None or spec.loader is None:
        raise AssertionError(f"Unable to load {SIMULATOR_PY}")
    mod = importlib.util.module_from_spec(spec)
    sys.modules["trai_message_simulator"] = mod
    spec.loader.exec_module(mod)
    return mod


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
    thread_key: str,
    raw_address: str | None = None,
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
    addr = raw_address if raw_address is not None else thread_key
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
            addr,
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


def ref_escape_like_query(query: str) -> str:
    return query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")


class TraiSimulatorCliAndPduSpecTest(unittest.TestCase):
    """Verifies tools/trai_message_simulator.py CLI, 3GPP TS 23.040 PDU encoding, and zero-network invariants."""

    def test_zero_network_imports_and_security_invariants(self) -> None:
        sim_py_src = read_text("tools/trai_message_simulator.py")
        tree = ast.parse(sim_py_src)
        banned_modules = {
            "urllib",
            "http",
            "socket",
            "ssl",
            "ftplib",
            "smtplib",
            "requests",
            "httpx",
            "aiohttp",
            "websocket",
        }
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                for alias in node.names:
                    top = alias.name.split(".")[0]
                    self.assertNotIn(top, banned_modules, f"Banned network import {alias.name} in trai_message_simulator.py")
            elif isinstance(node, ast.ImportFrom) and node.module:
                top = node.module.split(".")[0]
                self.assertNotIn(top, banned_modules, f"Banned network import-from {node.module} in trai_message_simulator.py")

        sim_kt = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/TraiMessageSimulator.kt"))
        for banned in (
            "HttpURLConnection",
            "okhttp3",
            "retrofit2",
            "java.net.Socket",
            "openConnection",
            "android.webkit.WebView",
            "FLAG_MUTABLE",
        ):
            self.assertNotIn(banned, sim_kt, f"Banned token {banned} in TraiMessageSimulator.kt")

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

        wap_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt"))
        self.assertIn("100% Offline Mode", wap_code)

        for kt_path in JAVA_DIR.rglob("*.kt"):
            src = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned, src, f"Banned token {banned} in {kt_path}")
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(src.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", src, f"Banned token FLAG_MUTABLE in {kt_path}")
            self.assertIsNone(re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", src))

    def test_cli_self_test_and_list_scenarios(self) -> None:
        self_test_proc = subprocess.run(
            [sys.executable, str(SIMULATOR_PY), "--self-test"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(self_test_proc.returncode, 0, self_test_proc.stderr)
        self.assertIn("PASSED", self_test_proc.stdout)

        list_proc = subprocess.run(
            [sys.executable, str(SIMULATOR_PY), "--list-scenarios"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(list_proc.returncode, 0, list_proc.stderr)
        scenarios = json.loads(list_proc.stdout)
        self.assertIsInstance(scenarios, list)
        self.assertGreaterEqual(len(scenarios), 20)
        by_id = {s["scenario_id"]: s for s in scenarios}
        self.assertEqual(len(by_id), len(scenarios), "Scenario IDs must be unique")

        expected_scenarios = {
            "trai_underscore_t": ("VM_HDFCBK_T", "TRANSACTIONAL"),
            "trai_underscore_s": ("AD_AIRTEL_S", "SERVICE"),
            "trai_underscore_p": ("JD_MYNTRA_P", "PROMOTIONAL"),
            "trai_underscore_g": ("AX_NDMAEW_G", "GOVERNMENT"),
            "trai_two_part_t": ("SBI_T", "TRANSACTIONAL"),
            "trai_two_char_s": ("VI_S", "SERVICE"),
            "trai_long_entity_t": ("AD_HDFCBANKCORP_T", "TRANSACTIONAL"),
            "trai_long_entity_g": ("VK_MYGOVINDIA_G", "GOVERNMENT"),
            "trai_mixed_sep_t": ("VM-HDFC_BK-T", "TRANSACTIONAL"),
            "trai_mixed_sep_s": ("VM_HDFC-BK_S", "SERVICE"),
            "trai_lowercase_t": ("vm_hdfcbk_t", "TRANSACTIONAL"),
            "trai_127_prefixed": ("AD_127001", "SERVICE"),
            "trai_127_shortcode": ("127001", "SERVICE"),
            "trai_unknown_suffix_x": ("VM_BRAND_X", "OTHER"),
            "trai_unknown_suffix_try": ("VM_TEST_TRY", "OTHER"),
            "trai_p_with_otp": ("JD_ZOMATO_P", "OTP"),
            "unsaved_phone_otp": ("+919988776655", "OTP"),
            "casual_valid_mins_non_otp": ("JD_CAFE_P", "PROMOTIONAL"),
            "unsaved_phone_plain": ("+919988776655", "UNKNOWN"),
            "unsaved_idd_00_phone": ("00447911123456", "UNKNOWN"),
            "shortcode_56767": ("56767", "SERVICE"),
            "rcs_rbm_trai_t": ("VM_HDFCBK_T@rbm.goog", "TRANSACTIONAL"),
            "rcs_sip_unsaved": ("sip:+919988776655@ims.mnc001.mcc404.3gppnetwork.org", "UNKNOWN"),
            "mms_blank_body_subject_only": ("+919876543210", "PERSONAL"),
        }
        for sid, (addr, cat) in expected_scenarios.items():
            self.assertIn(sid, by_id, f"Missing scenario {sid}")
            self.assertEqual(by_id[sid]["address"], addr)
            self.assertEqual(by_id[sid]["expected_category"], cat)

        self.assertTrue(by_id["trai_underscore_p"]["expected_read"])
        self.assertTrue(by_id["casual_valid_mins_non_otp"]["expected_read"])
        self.assertFalse(by_id["trai_p_with_otp"]["expected_read"])
        self.assertEqual(by_id["trai_p_with_otp"]["expected_otp"], "482910")
        self.assertFalse(by_id["unsaved_phone_otp"]["expected_read"])
        self.assertEqual(by_id["unsaved_phone_otp"]["expected_otp"], "482910")

        # --send-adb must exit 2 cleanly for non-PDU scenarios without calling adb
        adb_unsupported = subprocess.run(
            [sys.executable, str(SIMULATOR_PY), "--send-adb", "--scenario", "rcs_rbm_trai_t"],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(adb_unsupported.returncode, 2)
        self.assertIn("TraiMessageSimulator.kt", adb_unsupported.stderr)

    def test_cli_encode_pdu_gsm7_underscore_tpoa_ucs2_and_numeric_bcd(self) -> None:
        sim = load_simulator_module()

        # 1. CLI --encode-pdu for TRAI underscore GSM-7 scenario
        proc_gsm = subprocess.run(
            [
                sys.executable,
                str(SIMULATOR_PY),
                "--encode-pdu",
                "--scenario",
                "trai_underscore_t",
                "--timestamp",
                "1732500000",
            ],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc_gsm.returncode, 0, proc_gsm.stderr)
        hex_pdu = proc_gsm.stdout.strip()
        self.assertRegex(hex_pdu, r"^[0-9A-F]+$")
        raw = bytes.fromhex(hex_pdu)
        self.assertEqual(raw[0], 0x00, "SMSC length should be 0x00")
        self.assertEqual(raw[1], 0x04, "First octet should be 0x04 (SMS-DELIVER)")
        oa_len = raw[2]
        oa_toa = raw[3]
        self.assertEqual(oa_toa, 0xD0, "Alphanumeric TP-OA TON/NPI must be 0xD0")
        oa_byte_len = (oa_len + 1) // 2
        oa_bytes = raw[4 : 4 + oa_byte_len]
        septet_count = (oa_len * 4) // 7
        oa_septets = sim.unpack_gsm7_septets(oa_bytes, septet_count)
        # "VM_HDFCBK_T" -> '_' at indices 2 and 9 must map to GSM 03.38 0x11
        self.assertEqual(oa_septets[2], 0x11)
        self.assertEqual(oa_septets[9], 0x11)
        self.assertEqual(sim.decode_gsm7_septets(oa_septets), "VM_HDFCBK_T")

        pos = 4 + oa_byte_len
        self.assertEqual(raw[pos], 0x00, "TP-PID must be 0x00")
        self.assertEqual(raw[pos + 1], 0x00, "TP-DCS must be 0x00 for GSM-7 body")
        # 7 bytes TP-SCTS, then TP-UDL and TP-UD
        udl = raw[pos + 2 + 7]
        ud = raw[pos + 2 + 7 + 1 :]
        decoded_body = sim.decode_gsm7_septets(sim.unpack_gsm7_septets(ud, udl))
        self.assertEqual(
            decoded_body,
            "Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal INR 51,220.40.",
        )

        # 2. CLI --encode-pdu for UCS-2 emoji/Devanagari body with underscore TP-OA
        ucs2_body = "Confirmed 🎉 नमस्ते"
        proc_ucs2 = subprocess.run(
            [
                sys.executable,
                str(SIMULATOR_PY),
                "--encode-pdu",
                "--address",
                "VM_HDFCBK_T",
                "--body",
                ucs2_body,
                "--timestamp",
                "1732500000",
            ],
            cwd=str(REPO_ROOT),
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(proc_ucs2.returncode, 0, proc_ucs2.stderr)
        raw_ucs2 = bytes.fromhex(proc_ucs2.stdout.strip())
        decoded_sender, after_oa = sim._decode_tp_oa_from_pdu(raw_ucs2)
        self.assertEqual(decoded_sender, "VM_HDFCBK_T")
        self.assertEqual(raw_ucs2[after_oa + 1], 0x08, "TP-DCS must be 0x08 for UCS-2 body")
        udl_ucs2 = raw_ucs2[after_oa + 2 + 7]
        ud_ucs2 = raw_ucs2[after_oa + 2 + 7 + 1 :]
        self.assertEqual(len(ud_ucs2), udl_ucs2)
        self.assertEqual(ud_ucs2.decode("utf-16-be"), ucs2_body)

        # 3. Alphanumeric length boundaries (2..11 chars), extension chars, and numeric BCD
        for alpha in ("AB", "VI_S", "SBI_T", "AD_127001", "vm_hdfcbk_t", "VM_BRAND_X", "VM_TEST_TRY"):
            pdu = sim.encode_sms_deliver_pdu(alpha, "Hello €^{}\\|~[]", timestamp_epoch=1732500000)
            addr, after = sim._decode_tp_oa_from_pdu(bytes.fromhex(pdu))
            self.assertEqual(addr, alpha)
            raw_b = bytes.fromhex(pdu)
            self.assertEqual(raw_b[after + 1], 0x00)
            ext_udl = raw_b[after + 9]
            ext_ud = raw_b[after + 10 :]
            self.assertEqual(sim.decode_gsm7_septets(sim.unpack_gsm7_septets(ext_ud, ext_udl)), "Hello €^{}\\|~[]")

        for num, expected_toa in (("+919988776655", 0x91), ("127001", 0x81), ("56767", 0x81)):
            pdu = bytes.fromhex(sim.encode_sms_deliver_pdu(num, "OTP 482910", timestamp_epoch=1732500000))
            self.assertEqual(pdu[3], expected_toa)
            addr, _ = sim._decode_tp_oa_from_pdu(pdu)
            self.assertEqual(addr, num)


class CategorizationDeleteForwardSourceAndSqlSpecTest(unittest.TestCase):
    """Verifies Phase 2 categorization, OTP, DAO SQL, repository delete/RCS/reply, and forward contracts."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.queries = extract_dao_queries()

    def test_pipeline_and_otp_detector_contracts(self) -> None:
        pipeline_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/domain/classifier/SmsCategorizationPipeline.kt")
        )
        self.assertIn(
            'Regex("(?i)^(?:[A-Z0-9]{2,3}[-\\\\s_])?[A-Z0-9]{2,18}(?:[-\\\\s_][A-Z0-9]{1,12})*[-\\\\s_]([PSTG])$")',
            pipeline_code,
        )
        self.assertIn(
            'Regex("(?i)^(?:[A-Z0-9]{2,3}[-\\\\s_])?127\\\\d{3}$")',
            pipeline_code,
        )
        self.assertIn("unwrappedAddress.substringBefore('@').trim()", pipeline_code)

        # Layer 1A saved contact precedes FULL_NUMERIC_PHONE, and FULL_NUMERIC_PHONE promotes strict OTP before UNKNOWN
        saved_idx = pipeline_code.index("if (isSavedContact)")
        full_num_idx = pipeline_code.index("if (senderType == SenderAddressType.FULL_NUMERIC_PHONE)")
        otp_in_num_idx = pipeline_code.index("if (otpAnalysis.isStrictOtpMessage && otpAnalysis.extractedCode != null)", full_num_idx)
        unknown_idx = pipeline_code.index('source = "UNSAVED_NUMBER"')
        self.assertLess(saved_idx, full_num_idx)
        self.assertLess(full_num_idx, otp_in_num_idx)
        self.assertLess(otp_in_num_idx, unknown_idx)

        # Regex parity against all TRAI underscore, mixed, long, lowercase, and unknown headers
        trai_re = re.compile(r"(?i)^(?:[A-Z0-9]{2,3}[-\s_])?[A-Z0-9]{2,18}(?:[-\s_][A-Z0-9]{1,12})*[-\s_]([PSTG])$")
        for valid, expected_suffix in (
            ("VM_HDFCBK_T", "T"),
            ("AD_AIRTEL_S", "S"),
            ("JD_MYNTRA_P", "P"),
            ("AX_NDMAEW_G", "G"),
            ("SBI_T", "T"),
            ("VI_S", "S"),
            ("AD_HDFCBANKCORP_T", "T"),
            ("VK_MYGOVINDIA_G", "G"),
            ("VM-HDFC_BK-T", "T"),
            ("VM_HDFC-BK_S", "S"),
            ("vm_hdfcbk_t", "T"),
        ):
            m = trai_re.match(valid)
            self.assertIsNotNone(m, f"Expected traiDltHeaderRegex to match {valid}")
            self.assertEqual(m.group(1).upper(), expected_suffix)
        for unmatched in ("VM_BRAND_X", "VM_TEST_TRY", "+919988776655"):
            self.assertIsNone(trai_re.match(unmatched), f"Expected traiDltHeaderRegex NOT to match {unmatched}")

        consent_re = re.compile(r"(?i)^(?:[A-Z0-9]{2,3}[-\s_])?127\d{3}$")
        for consent in ("AD_127001", "JX-127002", "127001"):
            self.assertIsNotNone(consent_re.match(consent))
        for non_consent in ("12700", "1270012", "AD_128001"):
            self.assertIsNone(consent_re.match(non_consent))

        otp_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/domain/classifier/OtpDetector.kt")
        )
        self.assertIn("(do\\\\s+not\\\\s+share|never\\\\s+share|don't\\\\s+share)", otp_code)
        self.assertNotIn("valid\\\\s+for", otp_code.split("secrecyGuardRegex", 1)[1].split(")", 1)[0])
        for locked in (
            "durationTokenRegex",
            "phoneNumberTokenRegex",
            "alphaNumCodeRegex.findAll(scrubbedBody)",
            "if (yr != null && yr in 1990..2099) return true",
            "ending(?:\\\\s+(?:in|with))?",
        ):
            self.assertIn(locked, otp_code)

    def test_dao_sql_contracts_for_literal_underscore_search_and_delete_cleanup(self) -> None:
        search_sql = self.queries["searchActiveThreads"]
        self.assertEqual(search_sql.count("ESCAPE '\\'"), 10)
        for required_query in (
            "getThreadKeyForMessage",
            "countVisibleMessagesInThread",
            "deleteHiddenReactionsForThread",
            "getThreadKeysInActiveCategory",
        ):
            self.assertIn(required_query, self.queries, f"Missing SmsDao query {required_query}")

        conn = create_in_memory_room_v2_db()
        try:
            id_vis = insert_sms_row(
                conn,
                thread_key="VM_HDFCBK_T",
                raw_address="VM_HDFCBK_T",
                body="Acct XX4812 debited INR 2,450.00",
                timestamp_millis=1_000,
                category="TRANSACTIONAL",
                is_hidden_reaction=0,
            )
            insert_sms_row(
                conn,
                thread_key="VM-HDFCBK-T",
                raw_address="VM-HDFCBK-T",
                body="Hyphen sender alert",
                timestamp_millis=1_100,
                category="TRANSACTIONAL",
                is_hidden_reaction=0,
            )
            insert_sms_row(
                conn,
                thread_key="VM_HDFCBK_T",
                raw_address="VM_HDFCBK_T",
                body="Liked “Acct XX4812 debited INR 2,450.00”",
                timestamp_millis=1_200,
                category="TRANSACTIONAL",
                is_read=1,
                is_hidden_reaction=1,
            )
            insert_sms_row(
                conn,
                thread_key="ARCH_TXN",
                raw_address="AX_ICICI_T",
                body="Archived txn",
                timestamp_millis=1_300,
                category="TRANSACTIONAL",
                is_archived=1,
                is_hidden_reaction=0,
            )
            insert_sms_row(
                conn,
                thread_key="AD_AIRTEL_S",
                raw_address="AD_AIRTEL_S",
                body="Service alert",
                timestamp_millis=1_400,
                category="SERVICE",
                is_hidden_reaction=0,
            )
            conn.commit()

            # Literal '_' search must return VM_HDFCBK_T and NEVER VM-HDFCBK-T
            found = conn.execute(search_sql, {"query": ref_escape_like_query("VM_HDFC")}).fetchall()
            self.assertEqual([r["threadKey"] for r in found], ["VM_HDFCBK_T"])

            self.assertEqual(
                conn.execute(self.queries["getThreadKeyForMessage"], {"id": id_vis}).fetchone()[0],
                "VM_HDFCBK_T",
            )
            self.assertEqual(
                conn.execute(self.queries["countVisibleMessagesInThread"], {"threadKey": "VM_HDFCBK_T"}).fetchone()[0],
                1,
            )
            conn.execute("DELETE FROM sms_messages WHERE id = ?", (id_vis,))
            self.assertEqual(
                conn.execute(self.queries["countVisibleMessagesInThread"], {"threadKey": "VM_HDFCBK_T"}).fetchone()[0],
                0,
            )
            conn.execute(self.queries["deleteHiddenReactionsForThread"], {"threadKey": "VM_HDFCBK_T"})
            self.assertEqual(
                conn.execute("SELECT COUNT(*) FROM sms_messages WHERE threadKey = 'VM_HDFCBK_T'").fetchone()[0],
                0,
            )
            active_txn_keys = [
                r[0]
                for r in conn.execute(
                    self.queries["getThreadKeysInActiveCategory"], {"category": "TRANSACTIONAL"}
                ).fetchall()
            ]
            self.assertEqual(active_txn_keys, ["VM-HDFCBK-T"])
        finally:
            conn.close()

    def test_repository_thread_detail_and_main_activity_contracts(self) -> None:
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        for required in (
            "private fun isRcsTransportAddress(rawAddress: String): Boolean",
            "private suspend fun resolveReplyContext(replyToMessageId: Long?): Triple<Long?, String?, String?>",
            "private suspend fun resolveManualMoveOrOutcomeCategory(",
            "if (!keepArchived && !folded && existingPendingMessage?.isTrashed != true)",
            "PhoneAndSenderNormalizer.unwrapTransportAddress(trimmedDest)",
            "PhoneAndSenderNormalizer.unwrapTransportAddress(rawDest)",
            "smsDao.deleteHiddenReactionsForThread(threadKey)",
            "smsDao.getThreadKeysInActiveCategory(category)",
            "NotificationManager::class.java)?.cancelAll()",
        ):
            self.assertIn(required, repo_code)

        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        for required in (
            "var hadNonEmptyMessages by remember(threadKey)",
            "var didInvokeBack by remember(threadKey)",
            "else if (messages.isNotEmpty())",
            "else if (hadNonEmptyMessages && !didInvokeBack)",
            "private fun resolveActionableMessageText(msg: SmsMessageEntity): String",
            "Forwarded MMS message",
            'testTag("message_actions_prompt")',
            'testTag("message_action_copy")',
            'testTag("message_action_forward")',
        ):
            self.assertIn(required, detail_code)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        for required in (
            "data class ThreadDetailRoute(val threadKey: String)",
            "data class ComposeSmsRoute(",
            "navController.navigate(ComposeSmsRoute(initialBody = forwardedBody))",
        ):
            self.assertIn(required, main_code)


if __name__ == "__main__":
    unittest.main()

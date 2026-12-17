import pathlib
import re
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def strip_kotlin_comments(source: str) -> str:
    """Remove block and single-line comments while preserving string literals."""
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


class MmsStuckSendingFailFastSpecTest(unittest.TestCase):
    """Spec-anchored static, security, and contract tests for Jio MMS fail-fast, watchdog recovery, and delivery integrity."""

    def test_part1_carrier_mms_classifier_and_ui_failfast_contracts(self) -> None:
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        sim_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SimSubscriptionHelper.kt"))
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        vm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/MainViewModel.kt"))
        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        compose_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt"))
        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))

        for token in (
            "data class CarrierMmsSupportStatus(",
            "class CarrierMmsUnsupportedException(",
            "var carrierMmsSupportOverrideForTesting:",
            "fun checkCarrierMmsSupport(subscriptionId: Int = -1): CarrierMmsSupportStatus",
            "fun evaluateCarrierMmsSupport(",
            "carrierConfig.containsKey(SmsManager.MMS_CONFIG_MMS_ENABLED)",
            'mcc == "405" && mnc in 840..874',
            "JIO_OPERATOR_REGEX",
            "does not support carrier MMS",
        ):
            self.assertIn(token, helper_code, f"Missing Part 1 contract token in SystemSmsHelper.kt: {token}")
        self.assertNotIn("READ_PHONE_STATE", helper_code)
        self.assertNotIn("READ_PHONE_STATE", sim_code)

        # Repository sendOutgoingMms and retryFailedMessage must check carrier support BEFORE sendMultimediaMessage
        send_mms_match = re.search(
            r"suspend\s+fun\s+sendOutgoingMms\s*\(([\s\S]*?)^\s{4}suspend\s+fun\s+handleSmsDeliveryStatusCallback",
            repo_code,
            re.M,
        )
        self.assertIsNotNone(send_mms_match)
        send_mms_body = send_mms_match.group(1)
        check_idx = send_mms_body.find("systemSmsHelper.checkCarrierMmsSupport(subscriptionId)")
        dispatch_idx = send_mms_body.find("systemSmsHelper.sendMultimediaMessage(")
        self.assertNotEqual(check_idx, -1)
        self.assertNotEqual(dispatch_idx, -1)
        self.assertLess(check_idx, dispatch_idx, "checkCarrierMmsSupport must execute before sendMultimediaMessage")
        self.assertIn("Telephony.Mms.MESSAGE_BOX_FAILED", send_mms_body)
        self.assertIn("CarrierMmsUnsupportedException(", send_mms_body)

        retry_match = re.search(
            r"suspend\s+fun\s+retryFailedMessage\s*\(([\s\S]*?)^\s{4}suspend\s+fun\s+sendReaction",
            repo_code,
            re.M,
        )
        self.assertIsNotNone(retry_match)
        retry_body = retry_match.group(1)
        r_check_idx = retry_body.find("systemSmsHelper.checkCarrierMmsSupport()")
        r_sending_idx = retry_body.find('smsDao.updateDeliveryStatus(messageId, "SENDING")')
        r_dispatch_idx = retry_body.find("systemSmsHelper.sendMultimediaMessage(")
        self.assertNotEqual(r_check_idx, -1)
        self.assertLess(r_check_idx, r_sending_idx)
        self.assertLess(r_check_idx, r_dispatch_idx)
        self.assertIn("CarrierMmsUnsupportedException(", retry_body)

        # ViewModel, MainActivity, ComposeSmsScreen, ThreadDetailScreen UI fail-fast wiring
        for token in (
            "val mmsStatusMessage: StateFlow<String?>",
            "fun postMmsStatusMessage(message: String)",
            "fun clearMmsStatusMessage()",
            "_mmsStatusMessage.value = msg",
        ):
            self.assertIn(token, vm_code)
        for token in (
            "CarrierMmsUnsupportedException",
            "mmsStatusMessage = mmsStatusMessage",
            "onConsumeMmsStatusMessage = viewModel::clearMmsStatusMessage",
        ):
            self.assertIn(token, main_code)
        for token in (
            "checkCarrierMmsSupport(selectedSubscriptionId)",
            'testTag("mms_carrier_unsupported_banner")',
            "var isSending by remember { mutableStateOf(false) }",
            ".windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))",
        ):
            self.assertIn(token, compose_code)
        self.assertNotIn(".imePadding()", compose_code)
        for token in (
            "mmsStatusMessage: String? = null",
            "onConsumeMmsStatusMessage: () -> Unit = {}",
            "LaunchedEffect(mmsStatusMessage)",
            'testTag("thread_mms_carrier_unsupported_banner")',
        ):
            self.assertIn(token, detail_code)

    def test_part2_watchdog_and_stale_sending_recovery_contracts(self) -> None:
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        app_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/TraiSmsApp.kt"))

        for token in (
            "const val DEFAULT_MMS_SEND_TIMEOUT_MS = 300_000L",
            "const val STALE_SENDING_RECOVERY_AGE_MS = 120_000L",
            "var mmsSendTimeoutMs: Long = DEFAULT_MMS_SEND_TIMEOUT_MS",
            "ConcurrentHashMap<Long, Job>()",
            "private fun scheduleMmsSendWatchdog(messageId: Long)",
            "private fun cancelMmsSendWatchdog(messageId: Long)",
            "suspend fun recoverStaleSendingMessages(",
            "recoverStaleSendingMessages()",
        ):
            self.assertIn(token, repo_code, f"Missing Part 2 token in SmsRepository.kt: {token}")

        self.assertIn("isIncoming = 0 AND deliveryStatus = 'SENDING' AND timestampMillis < :cutoffMillis", dao_code)
        self.assertIn("suspend fun getStaleSendingMessages(cutoffMillis: Long): List<SmsMessageEntity>", dao_code)
        self.assertIn("suspend fun findRecentOutgoingMmsForThread(threadKey: String): SmsMessageEntity?", dao_code)
        self.assertIn("suspend fun getRecentOutgoingMmsCandidates(limit: Int = 25): List<SmsMessageEntity>", dao_code)
        self.assertIn("container.smsRepository.recoverStaleSendingMessages()", app_code)

    def test_part3_delivery_ind_send_conf_and_pending_intent_contracts(self) -> None:
        codec_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsPduCodec.kt"))
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))

        for token in (
            "data class MmsDeliveryInd(",
            "const val DELIVERY_STATUS_EXPIRED = 0x80",
            "const val DELIVERY_STATUS_RETRIEVED = 0x81",
            "const val DELIVERY_STATUS_REJECTED = 0x82",
            "const val DELIVERY_STATUS_DEFERRED = 0x83",
            # OMA-TS-MMS_ENC X-Mms-Status: 0x84 Unrecognised, 0x85 Indeterminate, 0x86 Forwarded, 0x87 Unreachable
            "const val DELIVERY_STATUS_UNRECOGNIZED = 0x84",
            "const val DELIVERY_STATUS_INDETERMINATE = 0x85",
            "const val DELIVERY_STATUS_FORWARDED = 0x86",
            "const val DELIVERY_STATUS_UNREACHABLE = 0x87",
            "fun parseSendConfMessageId(pduBytes: ByteArray?): String?",
            "fun parseDeliveryInd(pduBytes: ByteArray): MmsDeliveryInd?",
        ):
            self.assertIn(token, codec_code, f"Missing Part 3 token in MmsPduCodec.kt: {token}")

        for token in (
            "setPackage(appContext.packageName)",
            "PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE",
            "fun updateSystemMmsBox(systemMmsId: Long, targetBox: Int)",
            "fun deleteSendPduFilesForMessage(messageId: Long)",
        ):
            self.assertIn(token, helper_code)
        self.assertNotIn("FLAG_MUTABLE", helper_code)

        for token in (
            "Telephony.Mms.MESSAGE_BOX_OUTBOX",
            "Telephony.Mms.MESSAGE_BOX_SENT",
            "Telephony.Mms.MESSAGE_BOX_FAILED",
            "MmsPduCodec.parseSendConfStatus(",
            "MmsPduCodec.parseSendConfMessageId(",
            "MmsPduCodec.parseDeliveryInd(pduBytes)",
            "if (!keepArchived && !folded && existingPendingMessage?.isTrashed != true)",
        ):
            self.assertIn(token, repo_code)

    def test_zero_internet_permissions_schema_and_security_invariants(self) -> None:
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
        for forbidden_perm in (
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE",
            "android.permission.READ_PHONE_STATE",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
        ):
            self.assertNotIn(forbidden_perm, granted_perms)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual(app_elem.attrib.get(f"{ANDROID_NS}allowBackup"), "false")
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        receivers = {el.attrib.get(f"{ANDROID_NS}name"): el for el in app_elem.findall("receiver")}
        self.assertEqual(receivers[".data.sms.SmsMmsStatusReceiver"].attrib.get(f"{ANDROID_NS}exported"), "false")
        self.assertEqual(
            receivers[".data.sms.MmsWapPushReceiver"].attrib.get(f"{ANDROID_NS}permission"),
            "android.permission.BROADCAST_WAP_PUSH",
        )

        # SmsMessageEntity strictly 31 columns & TraiSmsDatabase version 4
        entities_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsEntities.kt"))
        entity_match = re.search(r"data\s+class\s+SmsMessageEntity\s*\(([\s\S]*?)\n\)", entities_code)
        self.assertIsNotNone(entity_match)
        columns = re.findall(r"\bval\s+[A-Za-z0-9_]+\s*:", entity_match.group(1))
        self.assertEqual(len(columns), 32, f"SmsMessageEntity must remain strictly 32 columns (v11 added subscriptionId), got {len(columns)}")

        db_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/TraiSmsDatabase.kt"))
        self.assertRegex(db_code, r"version\s*=\s*12")
        self.assertIn(".addMigrations(*ALL_MIGRATIONS)", db_code)
        self.assertRegex(
            db_code,
            r"val ALL_MIGRATIONS: Array<Migration> = arrayOf\(\s*MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, "
            r"MIGRATION_5_6, MIGRATION_6_7,\s*MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12\s*\)",
        )
        self.assertNotIn("fallbackToDestructiveMigration", db_code)

        # SmsDao preserves exact 10 ESCAPE '\' clauses
        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        self.assertEqual(dao_code.count("ESCAPE '\\'"), 10)

        # MainActivity preserves 20-space closing indentation on MessagesScreen and SettingsScreen
        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIsNotNone(re.search(r"MessagesScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code))
        self.assertIsNotNone(re.search(r"SettingsScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code))

        # FLAG_MUTABLE strictly 1 in SmsNotificationHelper.kt and 0 everywhere else; 0 FLAG_SECURE; 0 network imports
        for kt_path in sorted(JAVA_DIR.rglob("*.kt")):
            cleaned = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 1, f"Expected strictly 1 FLAG_MUTABLE in {kt_path}")
            else:
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 0, f"Unexpected FLAG_MUTABLE in {kt_path}")
            self.assertNotIn("SecureFlagPolicy.SecureOn", cleaned)
            self.assertIsNone(re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", cleaned))
            self.assertIsNone(re.search(r"\bjava\.net\.URL\b", cleaned))
            for banned_net in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned_net, cleaned, f"Forbidden network API {banned_net} in {kt_path}")


if __name__ == "__main__":
    unittest.main()

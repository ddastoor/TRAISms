import pathlib
import re
import sqlite3
import unittest
import xml.etree.ElementTree as ET


REPO_ROOT = pathlib.Path(__file__).resolve().parents[3]
APP_DIR = REPO_ROOT / "app"
MAIN_DIR = APP_DIR / "src" / "main"
JAVA_DIR = MAIN_DIR / "java" / "com" / "example"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
TOOLS_NS = "{http://schemas.android.com/tools}"


def strip_kotlin_comments(source: str) -> str:
    """Remove Kotlin block and line comments while preserving string literals."""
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
        queries[match.group(3)] = sql.strip()
    return queries


def create_in_memory_sms_db() -> sqlite3.Connection:
    conn = sqlite3.connect(":memory:")
    conn.row_factory = sqlite3.Row
    conn.execute(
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
            isArchived INTEGER NOT NULL DEFAULT 0,
            category TEXT NOT NULL,
            extractedOtp TEXT,
            confidenceScore REAL NOT NULL DEFAULT 1.0,
            classificationSource TEXT NOT NULL DEFAULT 'TEST',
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
        )
        """
    )
    return conn


class IncomingMessageReceptionCohortSpecTest(unittest.TestCase):
    """Spec-anchored static & SQLite checks guarding the incoming message reception cohort."""

    def test_manifest_retains_role_sms_components_and_non_default_broadcast_filters(self) -> None:
        root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        declared_perms = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        for required_perm in (
            "android.permission.READ_SMS",
            "android.permission.SEND_SMS",
            "android.permission.RECEIVE_SMS",
            "android.permission.RECEIVE_MMS",
            "android.permission.RECEIVE_WAP_PUSH",
            "android.permission.READ_CONTACTS",
            "android.permission.POST_NOTIFICATIONS",
        ):
            self.assertIn(required_perm, declared_perms)

        app_elem = root.find("application")
        self.assertIsNotNone(app_elem)

        # .MainActivity with SEND, SENDTO, VIEW over sms/smsto/mms/mmsto
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        main_act = activities[0]
        self.assertEqual(main_act.attrib.get(f"{ANDROID_NS}name"), ".MainActivity")
        self.assertEqual(main_act.attrib.get(f"{ANDROID_NS}exported"), "true")
        act_actions = {
            a.attrib.get(f"{ANDROID_NS}name")
            for f in main_act.findall("intent-filter")
            for a in f.findall("action")
        }
        for expected_action in (
            "android.intent.action.MAIN",
            "android.intent.action.SEND",
            "android.intent.action.SENDTO",
            "android.intent.action.VIEW",
        ):
            self.assertIn(expected_action, act_actions)
        act_schemes = {
            d.attrib.get(f"{ANDROID_NS}scheme")
            for f in main_act.findall("intent-filter")
            for d in f.findall("data")
            if d.attrib.get(f"{ANDROID_NS}scheme")
        }
        self.assertTrue({"sms", "smsto", "mms", "mmsto"}.issubset(act_schemes))

        # HeadlessSmsSendService
        services = app_elem.findall("service")
        headless = next(
            (s for s in services if s.attrib.get(f"{ANDROID_NS}name") == ".data.sms.HeadlessSmsSendService"),
            None,
        )
        self.assertIsNotNone(headless)
        self.assertEqual(headless.attrib.get(f"{ANDROID_NS}exported"), "true")
        self.assertEqual(
            headless.attrib.get(f"{ANDROID_NS}permission"),
            "android.permission.SEND_RESPOND_VIA_MESSAGE",
        )
        headless_actions = {
            a.attrib.get(f"{ANDROID_NS}name")
            for f in headless.findall("intent-filter")
            for a in f.findall("action")
        }
        self.assertIn("android.intent.action.RESPOND_VIA_MESSAGE", headless_actions)

        # SmsDeliverReceiver: SMS_DELIVER + SMS_RECEIVED protected by BROADCAST_SMS
        receivers = {r.attrib.get(f"{ANDROID_NS}name"): r for r in app_elem.findall("receiver")}
        sms_rx = receivers.get(".data.sms.SmsDeliverReceiver")
        self.assertIsNotNone(sms_rx)
        self.assertEqual(sms_rx.attrib.get(f"{ANDROID_NS}exported"), "true")
        self.assertEqual(sms_rx.attrib.get(f"{ANDROID_NS}permission"), "android.permission.BROADCAST_SMS")
        sms_actions = {
            a.attrib.get(f"{ANDROID_NS}name")
            for f in sms_rx.findall("intent-filter")
            for a in f.findall("action")
        }
        self.assertIn("android.provider.Telephony.SMS_DELIVER", sms_actions)
        self.assertIn("android.provider.Telephony.SMS_RECEIVED", sms_actions)

        # MmsWapPushReceiver: WAP_PUSH_DELIVER (first filter) + WAP_PUSH_RECEIVED protected by BROADCAST_WAP_PUSH
        mms_rx = receivers.get(".data.sms.MmsWapPushReceiver")
        self.assertIsNotNone(mms_rx)
        self.assertEqual(mms_rx.attrib.get(f"{ANDROID_NS}exported"), "true")
        self.assertEqual(mms_rx.attrib.get(f"{ANDROID_NS}permission"), "android.permission.BROADCAST_WAP_PUSH")
        mms_filters = mms_rx.findall("intent-filter")
        self.assertGreaterEqual(len(mms_filters), 2)
        first_data = mms_filters[0].find("data")
        self.assertIsNotNone(first_data)
        self.assertEqual(first_data.attrib.get(f"{ANDROID_NS}mimeType"), "application/vnd.wap.mms-message")
        mms_actions = {
            a.attrib.get(f"{ANDROID_NS}name")
            for f in mms_filters
            for a in f.findall("action")
        }
        self.assertIn("android.provider.Telephony.WAP_PUSH_DELIVER", mms_actions)
        self.assertIn("android.provider.Telephony.WAP_PUSH_RECEIVED", mms_actions)
        for f in mms_filters:
            mimes = {d.attrib.get(f"{ANDROID_NS}mimeType") for d in f.findall("data")}
            self.assertIn("application/vnd.wap.mms-message", mimes)

    def test_repository_receivers_dao_helper_and_notification_contracts(self) -> None:
        # SmsRepository.kt: inbound mutex serialization, fault isolation, epoch normalization, non-duplicate linking
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        for token in (
            "private val importMutex = Mutex()",
            "private val livePersistMutex = Mutex()",
            "importMutex.withLock",
            "livePersistMutex.withLock",
            "notifiedMessageKeys",
            "markNotificationDispatchedIfNew(",
            "normalizeEpochMillis(timestampMillis, System.currentTimeMillis())",
            "RcsInteropCodec.parseRbmPayload(body)",
            "smsDao.findRecentSyncedIncomingSms(",
            "smsDao.findMatchingUnsyncedSms(",
            "smsDao.existsBySystemSmsId(",
            "smsDao.getMessageByTransactionId(",
            "MmsPduCodec.decodePdu(pduBytes)",
            "suspend fun refreshMissingContactNames(): Int",
            "catch (e: CancellationException)",
        ):
            self.assertIn(token, repo_code)

        # SmsDeliverReceiver.kt
        deliver_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsDeliverReceiver.kt"))
        for token in (
            "Telephony.Sms.Intents.SMS_DELIVER_ACTION",
            "Telephony.Sms.Intents.SMS_RECEIVED_ACTION",
            "isFallbackReceivedAction && app?.container?.systemSmsHelper?.isDefaultSmsApp() == true",
            "runCatching { Telephony.Sms.Intents.getMessagesFromIntent(intent) }",
            "if (pduMsg == null) continue",
            "if (groupedBodies.values.none { it.isNotEmpty() }) return",
            "PhoneAndSenderNormalizer.normalizeEpochMillis(",
            "catch (e: CancellationException)",
            "runCatching { pendingResult?.finish() }",
        ):
            self.assertIn(token, deliver_code)

        # MmsWapPushReceiver.kt
        wap_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt"))
        for token in (
            "Telephony.Sms.Intents.WAP_PUSH_DELIVER_ACTION",
            "Telephony.Sms.Intents.WAP_PUSH_RECEIVED_ACTION",
            'baseMime != "application/vnd.wap.mms-message"',
            "isFallbackReceivedAction && app?.container?.systemSmsHelper?.isDefaultSmsApp() == true",
            "SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX",
            "100% Offline Mode",
            "handleIncomingMmsWapPush(",
            "goAsync()",
            "catch (e: CancellationException)",
            "runCatching { pendingResult?.finish() }",
        ):
            self.assertIn(token, wap_code)

        # SystemSmsHelper.kt
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        for token in (
            "fun hasReceiveSmsPermission(): Boolean",
            "fun hasContactsPermission(): Boolean",
            "fun hasPostNotificationsPermission(): Boolean",
            "fun getMissingCompanionPermissions(): List<String>",
            "Manifest.permission.RECEIVE_MMS",
            "Telephony.Sms.DATE_SENT",
        ):
            self.assertIn(token, helper_code)

        # SmsNotificationHelper.kt
        notif_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt"))
        for token in (
            "Manifest.permission.POST_NOTIFICATIONS",
            "PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE",
            "NotificationCompat.VISIBILITY_PRIVATE",
            "R.drawable.ic_stat_traisms",
            "applyStandardActions(newBaseBuilder())",
            "runCatching {",
        ):
            self.assertIn(token, notif_code)

        # SmsDao.kt: preserve 10 ESCAPE '\' clauses + validate new queries in SQLite
        queries = extract_dao_queries()
        self.assertEqual(queries["searchActiveThreads"].count("ESCAPE '\\'"), 10)
        for qname in ("findMatchingUnsyncedSms", "findRecentSyncedIncomingSms", "getMessagesMissingContactName"):
            self.assertIn(qname, queries)

        conn = create_in_memory_sms_db()
        try:
            conn.execute(
                """
                INSERT INTO sms_messages (
                    id, systemSmsId, threadKey, rawAddress, contactName, body, bodySha256,
                    timestampMillis, isIncoming, isRead, category
                ) VALUES
                (1, NULL, 'NUM_9811112233', '+919811112233', NULL, 'Hi', 'sha_hi', 1000000, 1, 0, 'UNKNOWN'),
                (2, 7002, 'NUM_9833334455', '+919833334455', NULL, 'Synced', 'sha_sync', 2000000, 1, 0, 'UNKNOWN'),
                (3, NULL, 'NUM_9844445566', '+919844445566', 'Alice', 'Named', 'sha_named', 3000000, 1, 0, 'PERSONAL')
                """
            )
            conn.commit()

            unsynced = conn.execute(
                queries["findMatchingUnsyncedSms"],
                {
                    "threadKey": "NUM_9811112233",
                    "bodySha256": "sha_hi",
                    "isIncoming": 1,
                    "timestampMillis": 1000450,
                    "windowMillis": 15000,
                },
            ).fetchone()
            self.assertIsNotNone(unsynced)
            self.assertEqual(unsynced["id"], 1)

            out_of_window = conn.execute(
                queries["findMatchingUnsyncedSms"],
                {
                    "threadKey": "NUM_9811112233",
                    "bodySha256": "sha_hi",
                    "isIncoming": 1,
                    "timestampMillis": 1030000,
                    "windowMillis": 15000,
                },
            ).fetchone()
            self.assertIsNone(out_of_window)

            synced_recent = conn.execute(
                queries["findRecentSyncedIncomingSms"],
                {
                    "threadKey": "NUM_9833334455",
                    "bodySha256": "sha_sync",
                    "timestampMillis": 1999600,
                    "windowMillis": 15000,
                },
            ).fetchone()
            self.assertIsNotNone(synced_recent)
            self.assertEqual(synced_recent["id"], 2)

            missing_contacts = conn.execute(queries["getMessagesMissingContactName"]).fetchall()
            self.assertEqual([r["id"] for r in missing_contacts], [1, 2])
        finally:
            conn.close()

    def test_main_activity_and_ui_companion_permissions_observer_and_flag_secure_contracts(self) -> None:
        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        for token in (
            "LaunchedEffect(pendingExternalAction, isSettingsReady, settings.appLockEnabled, isSessionUnlocked)",
            "LaunchedEffect(isSettingsReady, settings.appLockEnabled, isSessionUnlocked, foregroundEpoch)",
            "LaunchedEffect(isSettingsReady, settings.appLockEnabled, isSessionUnlocked, isDefaultSmsApp)",
            "companionPermissionsLauncher",
            "maybePromptCompanionPermissions(",
            "onCompanionPermissionsReturned",
            "isRequestingCompanionPermissions",
            "promptedCompanionPermsThisSession",
            "ensureObserverRegistered()",
            "Telephony.MmsSms.CONTENT_URI",
            "Telephony.Sms.CONTENT_URI",
            "Telephony.Mms.CONTENT_URI",
            "Lifecycle.Event.ON_START",
            "Lifecycle.Event.ON_RESUME",
            "Lifecycle.Event.ON_STOP",
            "Intent.ACTION_VIEW",
            "window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)",
        ):
            self.assertIn(token, main_code)
        self.assertIsNone(re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", main_code))

        for ui_rel in (
            "app/src/main/java/com/example/ui/onboarding/OnboardingScreen.kt",
            "app/src/main/java/com/example/ui/messages/MessagesScreen.kt",
        ):
            self.assertIn("Manifest.permission.RECEIVE_MMS", strip_kotlin_comments(read_text(ui_rel)))

        settings_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt"))
        self.assertIn("permissionsLauncher", settings_code)
        self.assertIn("Manifest.permission.READ_CONTACTS", settings_code)
        self.assertIn("Manifest.permission.POST_NOTIFICATIONS", settings_code)

    def test_zero_network_permissions_clients_and_security_regressions(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        removed = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") == "remove"
        }
        granted = {
            el.attrib.get(f"{ANDROID_NS}name")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        self.assertIn("android.permission.INTERNET", removed)
        self.assertIn("android.permission.ACCESS_NETWORK_STATE", removed)
        self.assertNotIn("android.permission.INTERNET", granted)
        self.assertNotIn("android.permission.ACCESS_NETWORK_STATE", granted)

        banned_patterns = (
            r"\bHttpURLConnection\b",
            r"\bHttpsURLConnection\b",
            r"\bokhttp3\b",
            r"\bretrofit2\b",
            r"\bjava\.net\.Socket\b",
            r"\bjava\.net\.URL\b",
            r"\bandroid\.webkit\.WebView\b",
        )
        for kt_path in JAVA_DIR.rglob("*.kt"):
            code = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned_re in banned_patterns:
                self.assertIsNone(
                    re.search(banned_re, code),
                    f"Unexpected {banned_re} in {kt_path}",
                )
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(len(re.findall(r"\bFLAG_MUTABLE\b", code)), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertIsNone(re.search(r"\bFLAG_MUTABLE\b", code), f"Unexpected FLAG_MUTABLE in {kt_path}")
            self.assertIsNone(
                re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", code),
                f"Unexpected FLAG_SECURE flag call in {kt_path}",
            )


if __name__ == "__main__":
    unittest.main()

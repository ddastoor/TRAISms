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


class ShowUnreadToggleFixSpecTest(unittest.TestCase):
    """Spec-anchored contract checks for Show-Unread toggle fixes across UI, ViewModel, Repository, and security."""

    def test_messages_screen_remember_updated_state_switch_drag_badge_filter_and_footer_contracts(self) -> None:
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )

        # 1. rememberUpdatedState captures for selectedCategory, showUnreadOnly, and onToggleCategoryUnreadOnly
        self.assertRegex(
            messages_code,
            r"val\s+latestSelectedCategory\s+by\s+rememberUpdatedState\s*\(\s*selectedCategory\s*\)",
        )
        self.assertRegex(
            messages_code,
            r"val\s+latestShowUnreadOnly\s+by\s+rememberUpdatedState\s*\(\s*showUnreadOnly\s*\)",
        )
        self.assertRegex(
            messages_code,
            r"val\s+latestOnToggleCategoryUnreadOnly\s+by\s+rememberUpdatedState\s*\(\s*onToggleCategoryUnreadOnly\s*\)",
        )

        # Latest state callbacks are used on bar click, drag handler, empty CTA, and footer CTA
        self.assertIn(
            "latestOnToggleCategoryUnreadOnly(latestSelectedCategory, !latestShowUnreadOnly)",
            messages_code,
        )
        self.assertGreaterEqual(
            messages_code.count("latestOnToggleCategoryUnreadOnly(latestSelectedCategory, false)"),
            2,
            "Both empty_unread_show_all_button and show_read_threads_footer_button must invoke latestOnToggleCategoryUnreadOnly(latestSelectedCategory, false)",
        )

        # 2. Row.clickable uses Role.Switch without duplicating toggleable on Switch
        self.assertRegex(
            messages_code,
            r"\.clickable\s*\(\s*role\s*=\s*Role\.Switch\s*\)\s*\{\s*"
            r"latestOnToggleCategoryUnreadOnly\s*\(\s*latestSelectedCategory\s*,\s*!latestShowUnreadOnly\s*\)\s*\}",
        )
        self.assertNotIn(".toggleable(", messages_code)

        # 3. Switch preserves exact verbatim onCheckedChange, adds thumbContent + SwitchDefaults.colors + PointerEventPass.Initial horizontal drag
        self.assertIn(
            "onCheckedChange = { enabled -> onToggleCategoryUnreadOnly(selectedCategory, enabled) }",
            messages_code,
        )
        self.assertIn("thumbContent =", messages_code)
        self.assertIn("Icons.Filled.Check", messages_code)
        self.assertIn("Icons.Filled.Close", messages_code)
        self.assertIn("SwitchDefaults.IconSize", messages_code)
        self.assertIn("SwitchDefaults.colors(", messages_code)

        switch_idx = messages_code.find('testTag("category_unread_only_switch")')
        self.assertNotEqual(switch_idx, -1)
        switch_tail = messages_code[switch_idx : switch_idx + 2800]
        for token in (
            ".pointerInput(Unit)",
            "awaitEachGesture",
            "awaitFirstDown(",
            "PointerEventPass.Initial",
            "awaitPointerEvent(pass = PointerEventPass.Initial)",
            "abs(totalDx) > viewConfiguration.touchSlop",
            "abs(totalDx) > abs(totalDy)",
            "change.consume()",
            "val targetChecked = totalDx > 0f",
            "if (targetChecked != latestShowUnreadOnly)",
            "latestOnToggleCategoryUnreadOnly(",
        ):
            self.assertIn(token, switch_tail, f"Missing drag-handler contract token '{token}' near Switch")

        # 4. Clear ON/OFF state badge and bar container contrast while keeping exact summary text contract
        self.assertIn('testTag("category_unread_filter_bar")', messages_code)
        self.assertIn('testTag("category_unread_state_badge")', messages_code)
        self.assertIn('testTag("category_unread_filter_summary")', messages_code)
        self.assertIn('if (showUnreadOnly) "ON" else "OFF"', messages_code)
        self.assertIn(
            'if (showUnreadOnly) "Unread only ($unreadInTab)" else "All ($totalInTab)"',
            messages_code,
        )
        self.assertIn("MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f)", messages_code)
        self.assertIn("MaterialTheme.colorScheme.surfaceContainerLow", messages_code)

        # 5. Defensive displayedThreads filtering in MessagesScreen
        self.assertRegex(
            messages_code,
            r"val\s+displayedThreads\s*=\s*remember\s*\(\s*threads\s*,\s*selectedCategory\s*,\s*showUnreadOnly\s*,\s*searchQuery\s*\)\s*\{[\s\S]*?"
            r"if\s*\(\s*searchQuery\.isNotBlank\(\)\s*\)\s*\{\s*threads\s*\}\s*else\s*\{\s*"
            r"threads\.filter\s*\{\s*thread\s*->\s*thread\.category\s*==\s*selectedCategory\s*&&\s*\(\s*!showUnreadOnly\s*\|\|\s*thread\.unreadCount\s*>\s*0\s*\)\s*\}\s*\}\s*\}",
        )
        self.assertIn("if (displayedThreads.isEmpty())", messages_code)
        self.assertIn("items = displayedThreads,", messages_code)

        # 6. Accurate show_read_threads_footer_button condition comparing message totals (not thread count)
        self.assertIn(
            "if (searchQuery.isBlank() && showUnreadOnly && totalInTab > displayedThreads.sumOf { it.messageCount })",
            messages_code,
        )
        self.assertNotIn("totalInTab > threads.size", messages_code)

    def test_main_viewmodel_eager_settings_defensive_filtering_and_mutex_contracts(self) -> None:
        vm_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/MainViewModel.kt")
        )

        # 1. settings StateFlow uses SharingStarted.Eagerly
        self.assertRegex(
            vm_code,
            r"val\s+settings\s*:\s*StateFlow<AppSettings>\s*=\s*settingsStore\.settingsFlow[\s\S]*?"
            r"\.stateIn\s*\([\s\S]*?started\s*=\s*SharingStarted\.Eagerly",
        )

        # 2. activeThreads defensively filters repository emissions per (cat, unreadOnly) when query.isEmpty()
        self.assertRegex(
            vm_code,
            r"if\s*\(\s*query\.isEmpty\(\)\s*\)\s*\{\s*"
            r"repository\.observeCategoryThreads\s*\(\s*cat\s*,\s*unreadOnly\s*=\s*unreadOnly\s*\)\s*"
            r"\.map\s*\{\s*list\s*->\s*list\.filter\s*\{\s*it\.category\s*==\s*cat\s*&&\s*\(\s*!unreadOnly\s*\|\|\s*it\.unreadCount\s*>\s*0\s*\)\s*\}\s*\}",
        )

        # 3. unreadPersistMutex serializes updateCategoryUnreadOnly alongside optimistic override tokens
        self.assertIn("private val unreadOverrideSeq = AtomicLong(0L)", vm_code)
        self.assertIn("private val unreadPersistMutex = Mutex()", vm_code)
        self.assertIn("_pendingUnreadOverrides", vm_code)
        self.assertRegex(
            vm_code,
            r"fun\s+updateCategoryUnreadOnly\s*\(\s*category:\s*SmsCategory\s*,\s*unreadOnly:\s*Boolean\s*\)[\s\S]*?"
            r"unreadPersistMutex\.withLock\s*\{[\s\S]*?settingsStore\.updateSettings[\s\S]*?settings\.first\s*\{",
        )

    def test_sms_repository_post_initial_delta_sync_datastore_write_guard(self) -> None:
        repo_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt")
        )
        sync_match = re.search(
            r"suspend\s+fun\s+syncDeviceSmsInChunks\s*\(\s*\)\s*=\s*withContext\(Dispatchers\.IO\)\s*\{([\s\S]*?)\n\s{4}\}",
            repo_code,
        )
        self.assertIsNotNone(sync_match, "Could not locate SmsRepository.syncDeviceSmsInChunks")
        sync_body = sync_match.group(1)

        self.assertIn("val isPostInitialDeltaSync = settings.initialSyncCompleted", sync_body)
        self.assertRegex(
            sync_body,
            r"if\s*\(\s*!isPostInitialDeltaSync\s*\)\s*\{\s*"
            r"settingsStore\.updateSettings\s*\{\s*current\s*->\s*"
            r"if\s*\(\s*current\.initialSyncCompleted\s*\)\s*current\s+else\s+current\.copy\s*\(\s*initialSyncCompleted\s*=\s*true\s*\)\s*\}\s*\}",
        )

    def test_sms_dao_unread_sql_and_settings_store_default_true_preserved(self) -> None:
        dao_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/db/SmsDao.kt")
        )
        self.assertIn(
            "WHERE isArchived = 0 AND isTrashed = 0 AND category = :category AND isRead = 0 AND isIncoming = 1 AND isHiddenReaction = 0",
            dao_code,
        )
        self.assertEqual(
            dao_code.count("ESCAPE '\\'"),
            10,
            "SmsDao.searchActiveThreads must preserve all 10 ESCAPE '\\' clauses",
        )

        # Quick SQLite smoke check of observeUnreadCategoryThreads query
        queries = {}
        for match in re.finditer(
            r'@Query\s*\(\s*(?:"""([\s\S]*?)"""|"([^"]*)")\s*\)\s*'
            r"(?:suspend\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(",
            dao_code,
            re.S,
        ):
            sql = match.group(1) if match.group(1) is not None else match.group(2)
            queries[match.group(3)] = sql.strip()
        self.assertIn("observeUnreadCategoryThreads", queries)
        unread_sql = queries["observeUnreadCategoryThreads"]
        conn = sqlite3.connect(":memory:")
        try:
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
                INSERT INTO sms_messages (threadKey, rawAddress, body, bodySha256, timestampMillis, isIncoming, isRead, isArchived, category, confidenceScore, classificationSource, isHiddenReaction)
                VALUES
                    ('JX-HDFCBK-S', 'JX-HDFCBK-S', 'Unread service alert', 'h1', 1000, 1, 0, 0, 'SERVICE', 1.0, 'TEST', 0),
                    ('AX-OUT-S', 'AX-OUT-S', 'Outgoing unread-flagged', 'h2', 2000, 0, 0, 0, 'SERVICE', 1.0, 'TEST', 0),
                    ('JM-JIOINF-S', 'JM-JIOINF-S', 'Read service notice', 'h3', 3000, 1, 1, 0, 'SERVICE', 1.0, 'TEST', 0),
                    ('AX-ARCH-S', 'AX-ARCH-S', 'Archived unread', 'h4', 4000, 1, 0, 1, 'SERVICE', 1.0, 'TEST', 0),
                    ('AX-REACT-S', 'AX-REACT-S', 'Liked msg', 'h5', 5000, 1, 0, 0, 'SERVICE', 1.0, 'TEST', 1);
                """
            )
            rows = conn.execute(unread_sql, {"category": "SERVICE"}).fetchall()
            self.assertEqual([r[1] for r in rows], ["JX-HDFCBK-S"])
        finally:
            conn.close()

        store_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt")
        )
        self.assertIn("categoryShowUnreadOnly: Map<String, Boolean> = emptyMap()", store_code)
        self.assertIn("categoryShowUnreadOnly[category.name] ?: true", store_code)

    def test_zero_internet_access_network_state_and_flag_secure_regressions(self) -> None:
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

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn("window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)", main_code)

        banned_patterns = (
            r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE",
            r"SecureFlagPolicy\s*\.\s*SecureOn",
            r"\.setSecure\s*\(\s*true\s*\)",
            r"\bregisterScreenCaptureCallback\b",
            r"\bVIRTUAL_DISPLAY_FLAG_SECURE\b",
            r"\bHttpURLConnection\b",
            r"\bokhttp3\b",
            r"\bretrofit2\b",
            r"\bandroid\.webkit\.WebView\b",
        )
        for kt_path in sorted(JAVA_DIR.rglob("*.kt")):
            code = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for pattern in banned_patterns:
                self.assertIsNone(
                    re.search(pattern, code),
                    f"Forbidden pattern {pattern!r} found in {kt_path.relative_to(REPO_ROOT)}",
                )


if __name__ == "__main__":
    unittest.main()

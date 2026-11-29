import pathlib
import re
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


def ref_split_sms_fallback(text: str) -> list[str]:
    """Reference implementation matching SystemSmsHelper.splitSmsFallback."""
    if text == "":
        return [""]
    utf16_raw = text.encode("utf-16-be")
    units = [int.from_bytes(utf16_raw[i : i + 2], "big") for i in range(0, len(utf16_raw), 2)]
    is_gsm7 = all(u < 128 for u in units)
    single_max = 160 if is_gsm7 else 70
    if len(units) <= single_max:
        return [text]
    concat_max = 153 if is_gsm7 else 67
    chunks: list[str] = []
    start = 0
    while start < len(units):
        end = min(start + concat_max, len(units))
        if end < len(units) and end > start and 0xD800 <= units[end - 1] <= 0xDBFF:
            end -= 1
        chunk = b"".join(u.to_bytes(2, "big") for u in units[start:end]).decode("utf-16-be")
        chunks.append(chunk)
        start = end
    return chunks


class ProGuardAndSerializationContractSpecTest(unittest.TestCase):
    """Verifies ProGuard/R8 rules and @Serializable annotations on routes and encrypted/domain models."""

    def test_proguard_preserves_existing_rules_and_adds_serialization_object_enum_rules(self) -> None:
        proguard = read_text("app/proguard-rules.pro")

        baseline_rules = (
            "-keep class com.google.crypto.tink.** { *; }",
            "-dontwarn com.google.crypto.tink.**",
            "-keep class net.zetetic.database.** { *; }",
            "-keep class net.zetetic.database.sqlcipher.** { *; }",
            "native <methods>;",
            "-keep class * extends androidx.room.RoomDatabase { *; }",
            "-keep @androidx.room.Entity class * { *; }",
            "-keep @androidx.room.Dao interface * { *; }",
            "-keep,includedescriptorclasses class com.example.**$$serializer { *; }",
            "-keep class org.tensorflow.lite.** { *; }",
        )
        for rule in baseline_rules:
            self.assertIn(rule, proguard, f"Missing baseline ProGuard rule: {rule}")

        additive_rules = (
            "-keepattributes RuntimeVisibleAnnotations,AnnotationDefault",
            "@kotlinx.serialization.Serializable <fields>;",
            "-keepclassmembers @kotlinx.serialization.Serializable class *",
            "static ** INSTANCE;",
            "kotlin.Lazy $cachedSerializer$delegate;",
            "kotlinx.serialization.KSerializer serializer(...);",
            "-keepclassmembers enum *",
            "public static **[] values();",
            "public static ** valueOf(java.lang.String);",
        )
        for rule in additive_rules:
            self.assertIn(rule, proguard, f"Missing additive R8/Serialization rule: {rule}")

    def test_all_serializable_routes_and_models_retain_kotlinx_annotation(self) -> None:
        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        for route in (
            "object MessagesRoute",
            "object ArchiveRoute",
            "object BackupRoute",
            "object SettingsRoute",
            "object OnboardingRoute",
            "data class ThreadDetailRoute",
            "data class ComposeSmsRoute",
        ):
            self.assertRegex(
                main_code,
                rf"@Serializable\s+{re.escape(route)}\b",
                f"Expected @Serializable on {route}",
            )

        model_checks = (
            ("app/src/main/java/com/example/data/db/SmsCategory.kt", "enum class SmsCategory"),
            ("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt", "enum class LeftSwipeAction"),
            ("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt", "enum class SmsFontSize"),
            ("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt", "enum class BackupSchedule"),
            ("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt", "data class AppSettings"),
            ("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt", "data class EncryptedBackupPayload"),
            ("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt", "data class BackupMessageRecord"),
            ("app/src/main/java/com/example/data/crypto/BackupCryptoEngine.kt", "data class BackupSenderRuleRecord"),
            ("app/src/main/java/com/example/data/sms/RcsInteropCodec.kt", "data class MessageReaction"),
        )
        for rel_path, decl in model_checks:
            src = strip_kotlin_comments(read_text(rel_path))
            self.assertRegex(
                src,
                rf"@Serializable\s+{re.escape(decl)}\b",
                f"Expected @Serializable on {decl} in {rel_path}",
            )


class ManifestLintAndResourceIntegritySpecTest(unittest.TestCase):
    """Verifies notification vector icon integrity, manifest/XML well-formedness, and Lint contracts."""

    def test_notification_small_icon_vector_integrity_and_usage(self) -> None:
        icon_path = RES_DIR / "drawable" / "ic_stat_traisms.xml"
        self.assertTrue(icon_path.is_file(), "Missing monochrome notification icon ic_stat_traisms.xml")
        root = ET.parse(icon_path).getroot()
        self.assertEqual(root.tag, "vector", "Notification small icon must be a <vector> drawable")
        self.assertNotEqual(root.tag, "adaptive-icon")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}width"), "24dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}height"), "24dp")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportWidth"), "24")
        self.assertEqual(root.attrib.get(f"{ANDROID_NS}viewportHeight"), "24")

        paths = root.findall("path")
        self.assertGreaterEqual(len(paths), 1, "ic_stat_traisms.xml must define at least one vector <path>")
        for p in paths:
            self.assertEqual(p.attrib.get(f"{ANDROID_NS}fillColor"), "#FFFFFFFF")
            self.assertTrue((p.attrib.get(f"{ANDROID_NS}pathData") or "").strip())

        notif_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt")
        )
        self.assertIn(".setSmallIcon(R.drawable.ic_stat_traisms)", notif_code)
        self.assertNotIn("setSmallIcon(R.mipmap.ic_launcher", notif_code)
        self.assertEqual(notif_code.count("FLAG_MUTABLE"), 1)
        self.assertIn("setPackage(appContext.packageName)", notif_code)

        wap_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/data/sms/MmsWapPushReceiver.kt")
        )
        self.assertIn("100% Offline Mode", wap_code)

    def test_manifest_and_all_res_xml_well_formed_with_zero_network_permissions(self) -> None:
        manifest_path = MAIN_DIR / "AndroidManifest.xml"
        manifest_root = ET.parse(manifest_path).getroot()

        xml_files = sorted(RES_DIR.rglob("*.xml"))
        self.assertGreater(len(xml_files), 0)
        for xml_file in xml_files:
            ET.parse(xml_file)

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

        providers = app_elem.findall("provider")
        fp = next(
            (p for p in providers if p.attrib.get(f"{ANDROID_NS}name") == "androidx.core.content.FileProvider"),
            None,
        )
        self.assertIsNotNone(fp)
        self.assertEqual(fp.attrib.get(f"{ANDROID_NS}exported"), "false")

        paths_xml = ET.parse(RES_DIR / "xml" / "mms_file_paths.xml").getroot()
        files_paths = [(el.attrib.get("name"), el.attrib.get("path")) for el in paths_xml.findall("files-path")]
        self.assertIn(("mms_share", "mms_share/"), files_paths)

        gradle_code = strip_kotlin_comments(read_text("app/build.gradle.kts"))
        self.assertIn('create("debugConfig")', gradle_code)
        self.assertIn("debug.keystore", gradle_code)
        self.assertIn('noCompress += listOf("tflite", "lite")', gradle_code)
        self.assertIn("debug.keystore", read_text(".gitignore"))

    def test_lint_report_if_present_has_zero_errors_and_zero_notification_icon_issues(self) -> None:
        lint_xml = APP_DIR / "build" / "reports" / "lint-results-debug.xml"
        if not lint_xml.is_file():
            return
        root = ET.parse(lint_xml).getroot()
        issues = root.findall("issue")
        fatal_or_error = [
            (i.attrib.get("id"), i.attrib.get("severity"), i.attrib.get("message"))
            for i in issues
            if i.attrib.get("severity") in {"Error", "Fatal"}
        ]
        self.assertEqual(fatal_or_error, [], f"Unexpected Error/Fatal Lint issues: {fatal_or_error}")
        notif_icon_issues = [
            i.attrib.get("message")
            for i in issues
            if i.attrib.get("id") == "NotificationIconCompatibility"
        ]
        self.assertEqual(notif_icon_issues, [])


class RepositoryMimeSegmentationAndUiRegressionSpecTest(unittest.TestCase):
    """Verifies Phase 2 bug fixes across SmsRepository, SystemSmsHelper, MmsPduCodec, UI screens, and MainActivity."""

    def test_sms_repository_elvis_parentheses_chronological_reaction_folding_and_saf_wt_fallback(self) -> None:
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))

        # 1. Parenthesized if-else Elvis in tryFoldReactionIntoThread (Kotlin 2.x strict precedence)
        fold_match = re.search(
            r"private\s+suspend\s+fun\s+tryFoldReactionIntoThread\s*\(([\s\S]*?)^\s*private\s+fun\s+normalizeReactionSenderKey",
            repo_code,
            re.M,
        )
        self.assertIsNotNone(fold_match, "Could not locate tryFoldReactionIntoThread")
        fold_body = fold_match.group(1)
        self.assertIn("val matched = (if (!quoted.isNullOrEmpty())", fold_body)
        self.assertIn("}) ?: return false", fold_body)

        # 2. syncDeviceSmsInChunks defers reaction folding exclusively to chronological post-import pass
        sync_match = re.search(
            r"suspend\s+fun\s+syncDeviceSmsInChunks\s*\(\s*\)\s*=\s*withContext\(Dispatchers\.IO\)\s*\{([\s\S]*?)^\s*suspend\s+fun\s+rerunCategorization",
            repo_code,
            re.M,
        )
        self.assertIsNotNone(sync_match, "Could not locate syncDeviceSmsInChunks")
        sync_body = sync_match.group(1)
        post_import_marker = "if (runningImported > 0)"
        self.assertIn(post_import_marker, sync_body)
        desc_import_part, post_import_part = sync_body.split(post_import_marker, 1)
        self.assertNotIn(
            "tryFoldReactionIntoThread",
            desc_import_part,
            "DESC batch loops must not fold reactions before chronological ASC replay",
        )
        self.assertIn("val nonHidden = smsDao.getAllMessagesSnapshot().filter { !it.isHiddenReaction }", post_import_part)
        self.assertIn("tryFoldReactionIntoThread(", post_import_part)

        # 3. exportEncryptedBackupToUri wraps openOutputStream(targetUri, "wt") in runCatching
        export_match = re.search(
            r"suspend\s+fun\s+exportEncryptedBackupToUri\s*\(([\s\S]*?)^\s*suspend\s+fun\s+restoreEncryptedBackupFromUri",
            repo_code,
            re.M,
        )
        self.assertIsNotNone(export_match, "Could not locate exportEncryptedBackupToUri")
        export_body = export_match.group(1)
        self.assertRegex(
            export_body,
            r'runCatching\s*\{\s*appContext\.contentResolver\.openOutputStream\(targetUri,\s*"wt"\)\s*\}\s*\.getOrNull\(\)\s*\?:\s*appContext\.contentResolver\.openOutputStream\(targetUri\)',
        )

    def test_system_sms_helper_and_mms_pdu_codec_mime_normalization_and_split_sms_fallback(self) -> None:
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))

        # Parameterized MIME normalization in readMmsParts and insertMmsIntoSystemProvider
        self.assertIn("val baseCt = ct.substringBefore(';').trim()", helper_code)
        self.assertIn('baseCt.equals("application/smil", ignoreCase = true)', helper_code)
        self.assertIn('baseCt.equals("text/plain", ignoreCase = true)', helper_code)
        self.assertIn("val baseContentType = part.contentType.substringBefore(';').trim()", helper_code)
        self.assertIn('baseContentType.equals("application/smil", ignoreCase = true)', helper_code)
        self.assertIn('baseContentType.equals("text/plain", ignoreCase = true)', helper_code)

        # Fallback SMS segmentation at 153/67 concatenated bounds & surrogate safety
        split_match = re.search(
            r"private\s+fun\s+splitSmsFallback\s*\(text:\s*String\)\s*:\s*ArrayList<String>\s*\{([\s\S]*?)\n\s*\}",
            helper_code,
        )
        self.assertIsNotNone(split_match, "Could not locate splitSmsFallback")
        split_body = split_match.group(1)
        self.assertIn("val singleSegmentMax = if (isGsm7) 160 else 70", split_body)
        self.assertIn("val concatSegmentMax = if (isGsm7) 153 else 67", split_body)
        self.assertIn("text[end - 1].isHighSurrogate()", split_body)

        # Reference segmentation boundary parity checks
        self.assertEqual([len(c) for c in ref_split_sms_fallback("A" * 160)], [160])
        self.assertEqual([len(c) for c in ref_split_sms_fallback("A" * 161)], [153, 8])
        self.assertEqual([len(c) for c in ref_split_sms_fallback("अ" * 70)], [70])
        self.assertEqual([len(c) for c in ref_split_sms_fallback("अ" * 71)], [67, 4])
        emoji_boundary = ("अ" * 66) + "🎉" + ("अ" * 5)
        emoji_chunks = ref_split_sms_fallback(emoji_boundary)
        self.assertEqual(emoji_chunks[0], "अ" * 66)
        self.assertEqual(emoji_chunks[1], "🎉" + ("अ" * 5))
        self.assertEqual("".join(emoji_chunks), emoji_boundary)

        # MmsPduCodec parameterized application/smil normalization
        codec_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsPduCodec.kt"))
        self.assertGreaterEqual(
            codec_code.count('.substringBefore(\';\').trim().equals("application/smil", ignoreCase = true)'),
            4,
        )

    def test_ui_screens_saveable_bounds_guards_insets_and_main_activity_applock_nav_contracts(self) -> None:
        messages_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt")
        )
        self.assertIn("var isSearchExpanded by rememberSaveable { mutableStateOf(searchQuery.isNotEmpty()) }", messages_code)
        self.assertIn("LaunchedEffect(searchQuery)", messages_code)
        self.assertIn("BackHandler(enabled = isSearchExpanded)", messages_code)

        archive_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/archive/ArchiveScreen.kt")
        )
        self.assertIn('var searchQuery by rememberSaveable { mutableStateOf("") }', archive_code)
        self.assertIn("if (archivedThreads.isEmpty() && searchQuery.isNotEmpty())", archive_code)
        self.assertIn("(archivedThreads.isNotEmpty() || searchQuery.isNotEmpty()) && !isMultiSelect", archive_code)

        detail_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt")
        )
        self.assertIn('var replyText by rememberSaveable { mutableStateOf("") }', detail_code)
        self.assertIn('var mmsSubject by rememberSaveable { mutableStateOf("") }', detail_code)
        self.assertIn("var showSubjectInput by rememberSaveable { mutableStateOf(false) }", detail_code)
        self.assertIn('val isSyntheticThreadKey = rawAddress.startsWith("NUM_") || rawAddress.startsWith("GRP_")', detail_code)
        self.assertIn("isSyntheticThreadKey ||", detail_code)
        self.assertIn("else if (messages.isNotEmpty())", detail_code)
        self.assertIn("if (idx in pendingAttachments.indices)", detail_code)
        self.assertIn(".windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))", detail_code)
        self.assertNotIn(".imePadding()", detail_code)
        self.assertIn('sanitizeFileName("$baseVcfName.vcf", "contact.vcf")', detail_code)

        compose_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/thread/ComposeSmsScreen.kt")
        )
        self.assertIn(".windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))", compose_code)
        self.assertNotIn(".imePadding()", compose_code)
        self.assertIn("if (idx in pendingAttachments.indices)", compose_code)
        self.assertIn("if (index in groupRecipients.indices)", compose_code)
        self.assertIn('sanitizeFileName("$baseVcfName.vcf", "contact.vcf")', compose_code)

        backup_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/backup/BackupScreen.kt")
        )
        self.assertIn("var passphraseDraft by rememberSaveable(settings.backupPassphrase)", backup_code)
        self.assertIn("var customDaysInput by rememberSaveable(settings.customBackupDays)", backup_code)
        self.assertIn("var pendingRestoreUri by rememberSaveable { mutableStateOf<Uri?>(null) }", backup_code)
        self.assertIn('var restorePassphraseInput by rememberSaveable { mutableStateOf("") }', backup_code)
        self.assertIn("restorePassphraseInput.isNotBlank() && !isBackupInProgress", backup_code)
        self.assertIn(".take(3)", backup_code)
        self.assertIn("coerceIn(1, 365)", backup_code)

        settings_code = strip_kotlin_comments(
            read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt")
        )
        self.assertIn("var customBackupDaysDraft by rememberSaveable(settings.customBackupDays)", settings_code)
        self.assertIn(".take(3)", settings_code)
        self.assertIn("coerceIn(1, 365)", settings_code)

        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))
        self.assertIn(
            "LaunchedEffect(pendingExternalAction, isSettingsReady, settings.appLockEnabled, isSessionUnlocked)",
            main_code,
        )
        self.assertIn("if (!isSettingsReady) return@LaunchedEffect", main_code)
        self.assertIn("if (settings.appLockEnabled && !isSessionUnlocked) return@LaunchedEffect", main_code)
        self.assertIn("safePopBackStack", main_code)
        self.assertIn("launchSingleTop = true", main_code)
        self.assertIn("intent.action = null", main_code)
        self.assertIn("intent.data = null", main_code)
        self.assertIn('intent.removeExtra("sms_body")', main_code)
        self.assertIn("intent.removeExtra(Intent.EXTRA_TEXT)", main_code)

        for kt_path in JAVA_DIR.rglob("*.kt"):
            src = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            for banned in ("HttpURLConnection", "okhttp3", "retrofit2", "android.webkit.WebView"):
                self.assertNotIn(banned, src, f"Banned token {banned} in {kt_path}")
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(src.count("FLAG_MUTABLE"), 1, f"Expected single explicit RemoteInput FLAG_MUTABLE in {kt_path}")
            else:
                self.assertNotIn("FLAG_MUTABLE", src, f"Banned token FLAG_MUTABLE in {kt_path}")
            self.assertIsNone(re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", src))


if __name__ == "__main__":
    unittest.main()

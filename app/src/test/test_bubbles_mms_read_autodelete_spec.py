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
    """Remove Kotlin block and single-line comments while preserving string literals."""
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


def srgb_channel_to_linear(c: float) -> float:
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4


def relative_luminance(rgb: tuple[int, int, int]) -> float:
    r, g, b = (v / 255.0 for v in rgb)
    return (
        0.2126 * srgb_channel_to_linear(r)
        + 0.7152 * srgb_channel_to_linear(g)
        + 0.0722 * srgb_channel_to_linear(b)
    )


def wcag_contrast_ratio(rgb1: tuple[int, int, int], rgb2: tuple[int, int, int]) -> float:
    l1 = max(relative_luminance(rgb1), relative_luminance(rgb2))
    l2 = min(relative_luminance(rgb1), relative_luminance(rgb2))
    return (l1 + 0.05) / (l2 + 0.05)


def parse_argb_hex(source: str, token_name: str) -> tuple[int, int, int, int]:
    match = re.search(
        rf"\bval\s+{re.escape(token_name)}\s*=\s*Color\(\s*0x([0-9A-Fa-f]{{8}})\s*\)",
        source,
    )
    if not match:
        raise AssertionError(f"Missing ARGB Color token {token_name}")
    hex_str = match.group(1).upper()
    return tuple(int(hex_str[i : i + 2], 16) for i in (0, 2, 4, 6))  # type: ignore[return-value]


class BubblesMmsReadAutoDeleteSpecTest(unittest.TestCase):
    """Spec-anchored static & security contract suite for Items 1-6."""

    def test_01_iphone_blue_and_green_bubbles_and_theme_invariant_contrast(self) -> None:
        color_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/theme/Color.kt"))
        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        smart_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/common/SmartActionComponents.kt"))
        mms_ui_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt"))

        out_a, out_r, out_g, out_b = parse_argb_hex(color_code, "IphoneOutgoingBubbleBg")
        in_a, in_r, in_g, in_b = parse_argb_hex(color_code, "IphoneIncomingBubbleBg")
        txt_a, txt_r, txt_g, txt_b = parse_argb_hex(color_code, "IphoneBubbleTextBlack")
        meta_a, meta_r, meta_g, meta_b = parse_argb_hex(color_code, "IphoneBubbleMetadataDark")

        self.assertEqual(out_a, 0xFF)
        self.assertEqual(in_a, 0xFF)
        self.assertEqual((txt_a, txt_r, txt_g, txt_b), (0xFF, 0x00, 0x00, 0x00))
        self.assertEqual(meta_a, 0xFF)

        self.assertGreater(out_b, out_r, "Outgoing bubble must be Light Blue (B > R)")
        self.assertGreater(out_b, out_g, "Outgoing bubble must be Light Blue (B > G)")
        self.assertGreater(in_g, in_r, "Incoming bubble must be Light Green (G > R)")
        self.assertGreater(in_g, in_b, "Incoming bubble must be Light Green (G > B)")
        self.assertGreaterEqual(relative_luminance((out_r, out_g, out_b)), 0.65)
        self.assertGreaterEqual(relative_luminance((in_r, in_g, in_b)), 0.65)
        self.assertGreaterEqual(wcag_contrast_ratio((txt_r, txt_g, txt_b), (out_r, out_g, out_b)), 14.0)
        self.assertGreaterEqual(wcag_contrast_ratio((txt_r, txt_g, txt_b), (in_r, in_g, in_b)), 14.0)
        self.assertGreaterEqual(wcag_contrast_ratio((meta_r, meta_g, meta_b), (out_r, out_g, out_b)), 7.0)
        self.assertGreaterEqual(wcag_contrast_ratio((meta_r, meta_g, meta_b), (in_r, in_g, in_b)), 7.0)

        for token in (
            "IphoneOutgoingBubbleBorder",
            "IphoneIncomingBubbleBorder",
            "IphoneBubbleSubCardBg",
            "IphoneBubbleChipBg",
        ):
            self.assertIn(token, color_code)

        # ThreadDetailScreen preserves max-width formula, alignment, tail shape, and dark-ink overrides
        self.assertIn("(maxWidth * 0.85f).coerceIn(240.dp, 420.dp)", detail_code)
        self.assertIn("if (isIncoming) Alignment.Start else Alignment.End", detail_code)
        self.assertIn("if (isIncoming) IphoneIncomingBubbleBg else IphoneOutgoingBubbleBg", detail_code)
        self.assertIn("CompositionLocalProvider(LocalContentColor provides IphoneBubbleTextBlack)", detail_code)
        self.assertIn('testTag("msg_bubble_${msg.id}")', detail_code)
        self.assertIn('"msg_bubble_incoming_${msg.id}"', detail_code)
        self.assertIn('"msg_bubble_outgoing_${msg.id}"', detail_code)
        self.assertIn("color = IphoneBubbleTextBlack", detail_code)
        self.assertIn("containerColor = IphoneBubbleChipBg", detail_code)
        self.assertIn("contentColor = IphoneBubbleTextBlack", detail_code)

        # SmartActionChipPill and MmsUiComponents support bubble ink/surface overrides
        self.assertIn("containerColor: Color =", smart_code)
        self.assertIn("contentColor: Color =", smart_code)
        self.assertIn("borderColor: Color? = null", smart_code)
        self.assertIn("subCardBgColor: Color? = null", mms_ui_code)
        self.assertIn("subCardContentColor: Color? = null", mms_ui_code)
        self.assertIn("cardContainerColorOverride: Color? = null", mms_ui_code)
        self.assertIn("cardContentColorOverride: Color? = null", mms_ui_code)

        # message_actions_prompt preserves strictly Copy & Forward
        prompt_match = re.search(r'testTag\("message_actions_prompt"\)([\s\S]*?)sendToCandidate\?\.let', detail_code)
        self.assertIsNotNone(prompt_match)
        prompt_body = prompt_match.group(1)
        self.assertIn('testTag("message_action_copy")', prompt_body)
        self.assertIn('testTag("message_action_forward")', prompt_body)
        self.assertNotIn("mark_message_read", prompt_body)

    def test_02_save_incoming_mms_attachments_via_saf_without_storage_permissions(self) -> None:
        manifest_root = ET.parse(MAIN_DIR / "AndroidManifest.xml").getroot()
        granted_perms = {
            el.attrib.get(f"{ANDROID_NS}name", "")
            for el in manifest_root.findall("uses-permission")
            if el.attrib.get(f"{TOOLS_NS}node") != "remove"
        }
        for forbidden_perm in (
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_AUDIO",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
        ):
            self.assertNotIn(forbidden_perm, granted_perms)

        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))
        mms_ui_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/MmsUiComponents.kt"))
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        vm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/MainViewModel.kt"))

        self.assertIn("ActivityResultContracts.CreateDocument(", detail_code)
        self.assertIn("onSaveAttachmentToUri(", detail_code)
        self.assertIn("suggestedSaveFileName()", detail_code)
        self.assertIn("if (isIncoming && onSaveAttachment != null)", mms_ui_code)
        self.assertIn('testTag("save_mms_attachment_${messageId}_$attIndex")', mms_ui_code)
        self.assertIn("fun saveAttachmentToUri(", helper_code)
        self.assertIn("fun MmsAttachmentEntity.suggestedSaveFileName()", helper_code)
        self.assertIn("suspend fun saveAttachmentToUri(", repo_code)
        self.assertIn("fun saveMmsAttachment(", vm_code)

    def test_03_outgoing_mms_compression_exif_pdu_fileprovider_and_audit_contracts(self) -> None:
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        codec_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/MmsPduCodec.kt"))
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        file_paths_xml = read_text("app/src/main/res/xml/mms_file_paths.xml")
        plan_doc = read_text(".workflow/change-code-plan.md")

        self.assertIn("## Outgoing MMS Root-Cause Diagnosis", plan_doc)
        self.assertIn('path="mms_pdu/"', file_paths_xml)
        self.assertIn('path="mms_share/"', file_paths_xml)

        for helper_token in (
            "fun resolveMmsMaxMessageSizeBytes(",
            "CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT",
            "SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE",
            "DEFAULT_MMS_MAX_MESSAGE_SIZE_BYTES = 307_200",
            "MMS_PDU_OVERHEAD_RESERVE_BYTES = 24_576",
            "fun prepareOutgoingMmsAttachments(",
            "ExifInterface",
            "applyExifTransform(",
            "BitmapFactory.decodeFile(",
            "Bitmap.CompressFormat.JPEG",
            "SubscriptionManager.getDefaultSmsSubscriptionId()",
            "pruneStalePduCacheFiles(",
            "STALE_PDU_TTL_MILLIS = 900_000L",
            '"com.android.providers.telephony"',
            '"send_req_${messageId}_${now}_$suffix.pdu"',
        ):
            self.assertIn(helper_token, helper_code)

        # HEADER_MESSAGE_TYPE [0x8C, 0x80] remains at bytes [0..1] before HEADER_MESSAGE_CLASS
        msg_type_idx = codec_code.find("out.write(HEADER_MESSAGE_TYPE)")
        msg_class_idx = codec_code.find("out.write(HEADER_MESSAGE_CLASS)")
        self.assertNotEqual(msg_type_idx, -1)
        self.assertGreater(msg_class_idx, msg_type_idx)
        for codec_token in (
            "RESPONSE_STATUS_OK = 0x80",
            "fun parseSendConfStatus(",
            "fun normalizeRecipientForPlmn(",
            "fun sanitizeContentLocation(",
        ):
            self.assertIn(codec_token, codec_code)

        self.assertIn("prepareOutgoingMmsAttachments(", repo_code)
        self.assertIn("MmsPduCodec.parseSendConfStatus(", repo_code)

    def test_04_three_granularity_mark_as_read_and_lockscreen_guard(self) -> None:
        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        helper_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SystemSmsHelper.kt"))
        notif_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsNotificationHelper.kt"))
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        vm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/MainViewModel.kt"))
        messages_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/messages/MessagesScreen.kt"))
        detail_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/thread/ThreadDetailScreen.kt"))

        self.assertIn("suspend fun markMessageReadById(id: Long)", dao_code)
        self.assertIn("fun markSingleMessageAsRead(message: SmsMessageEntity)", helper_code)
        self.assertIn("fun markSystemMessagesRead(systemIds: List<Long>)", helper_code)
        self.assertIn("fun markSystemMmsRead(systemMmsIds: List<Long>)", helper_code)
        self.assertIn("fun cancelMessageNotification(context: Context, messageId: Long, threadId: String)", notif_code)
        self.assertIn("suspend fun markMessageAsRead(messageId: Long)", repo_code)
        self.assertIn("suspend fun markThreadAsRead(threadKey: String)", repo_code)
        self.assertIn("suspend fun markAllActiveInCategoryAsRead(category: SmsCategory)", repo_code)
        self.assertIn("fun markMessageAsRead(messageId: Long)", vm_code)
        self.assertIn("fun markThreadRead(threadKey: String)", vm_code)
        self.assertIn("fun markAllReadInCategory(category: SmsCategory", vm_code)

        self.assertIn('testTag("mark_thread_read_action")', messages_code)
        self.assertIn('testTag("menu_mark_all_read_in_tab")', messages_code)
        self.assertIn('testTag("mark_message_read_${msg.id}")', detail_code)
        self.assertIn('testTag("thread_mark_read_action")', detail_code)
        self.assertIn("isLifecycleResumed && keyguardManager?.isKeyguardLocked != true", detail_code)

    def test_05_and_06_consolidated_auto_delete_and_background_purge(self) -> None:
        store_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/crypto/EncryptedSettingsStore.kt"))
        settings_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/settings/SettingsScreen.kt"))
        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        repo_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/sms/SmsRepository.kt"))
        scheduler_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/worker/WorkScheduler.kt"))
        worker_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/worker/AutoDeleteCleanupWorker.kt"))
        app_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/TraiSmsApp.kt"))
        vm_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/ui/MainViewModel.kt"))
        main_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/MainActivity.kt"))

        self.assertIn("val promoAutoDeleteDays: Int = 0", store_code)
        self.assertIn("val otpAutoDeleteDays: Int = 0", store_code)
        self.assertIn("val sectionAutoDeleteDays: Map<String, Int> = emptyMap()", store_code)
        self.assertIn("VALID_AUTO_DELETE_DAYS: Set<Int> = setOf(0, 1, 3, 7, 15, 30, 90)", store_code)
        self.assertIn("fun autoDeleteDaysFor(category: SmsCategory)", store_code)
        self.assertIn("fun withSectionAutoDeleteDays(category: SmsCategory?, days: Int)", store_code)

        self.assertIn('testTag("settings_consolidated_auto_delete_card")', settings_code)
        self.assertIn('testTag("auto_delete_section_radio_ALL")', settings_code)
        self.assertIn('testTag("auto_delete_section_radio_${category.name}")', settings_code)
        self.assertIn('testTag("auto_delete_preset_$days")', settings_code)
        for legacy_tag in (
            "settings_promo_auto_delete_card",
            "settings_otp_auto_delete_card",
            "promo_preset_",
            "otp_preset_",
        ):
            self.assertNotIn(legacy_tag, settings_code)

        self.assertIn("getExpiredActiveUnstarredIdsByCategory(", dao_code)
        self.assertIn("isArchived = 0 AND isTrashed = 0 AND timestampMillis < :cutoffMillis AND id NOT IN (SELECT messageId FROM starred_messages)", dao_code)
        self.assertIn("suspend fun purgeExpiredMessagesForCategory(", repo_code)
        self.assertIn("suspend fun purgeAllConfiguredExpiredMessages(", repo_code)
        self.assertIn("fun syncAutoDeleteWork(", scheduler_code)
        self.assertIn("NetworkType.NOT_REQUIRED", scheduler_code)
        self.assertIn("purgeAllConfiguredExpiredMessages(settings)", worker_code)
        self.assertIn("syncAutoDeleteWork(settings)", app_code)
        self.assertIn("fun setSectionAutoDeleteDays(category: SmsCategory?, days: Int)", vm_code)

        # Preserve exact 20-space closing indentation on MessagesScreen(...) and SettingsScreen(...)
        self.assertIsNotNone(re.search(r"MessagesScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code))
        self.assertIsNotNone(re.search(r"SettingsScreen\s*\(([\s\S]*?)\n\s{20}\)", main_code))

    def test_security_schema_and_hard_invariants(self) -> None:
        entities_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsEntities.kt"))
        entity_match = re.search(r"data\s+class\s+SmsMessageEntity\s*\(([\s\S]*?)\n\)", entities_code)
        self.assertIsNotNone(entity_match)
        columns = re.findall(r"\bval\s+[A-Za-z0-9_]+\s*:", entity_match.group(1))
        self.assertEqual(len(columns), 31, f"SmsMessageEntity must stay strictly 31 columns, got {len(columns)}")

        dao_code = strip_kotlin_comments(read_text("app/src/main/java/com/example/data/db/SmsDao.kt"))
        search_match = re.search(r'@Query\s*\(\s*"""([\s\S]*?)"""\s*\)\s*fun\s+searchActiveThreads', dao_code)
        self.assertIsNotNone(search_match)
        self.assertEqual(search_match.group(1).count("ESCAPE '\\'"), 10)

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
        self.assertNotIn("android.permission.READ_PHONE_STATE", granted_perms)

        app_elem = manifest_root.find("application")
        self.assertIsNotNone(app_elem)
        self.assertEqual(app_elem.attrib.get(f"{ANDROID_NS}allowBackup"), "false")
        activities = app_elem.findall("activity")
        self.assertEqual(len(activities), 1)
        self.assertEqual(activities[0].attrib.get(f"{ANDROID_NS}name"), ".MainActivity")

        for kt_path in sorted(JAVA_DIR.rglob("*.kt")):
            cleaned = strip_kotlin_comments(kt_path.read_text(encoding="utf-8"))
            self.assertNotIn("SecureFlagPolicy.SecureOn", cleaned, f"Forbidden SecureOn in {kt_path}")
            self.assertIsNone(
                re.search(r"\b(setFlags|addFlags)\s*\([^)]*FLAG_SECURE", cleaned),
                f"Forbidden FLAG_SECURE set/add in {kt_path}",
            )
            if kt_path.name == "SmsNotificationHelper.kt":
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 1)
            else:
                self.assertEqual(cleaned.count("FLAG_MUTABLE"), 0, f"Unexpected FLAG_MUTABLE in {kt_path}")


if __name__ == "__main__":
    unittest.main()

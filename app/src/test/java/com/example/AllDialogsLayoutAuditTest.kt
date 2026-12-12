package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.db.SmsCategory
import com.example.data.sms.StorageCleanupSummary
import com.example.data.sms.StorageHeavyConversation
import com.example.domain.SafeDeviceDiagnostics
import com.example.domain.classifier.ThreadDateBucket
import com.example.domain.classifier.ThreadInfoSnapshot
import com.example.domain.classifier.ThreadLinkItem
import com.example.domain.classifier.ThreadOtpItem
import com.example.ui.common.BigScreenShowDialog
import com.example.ui.common.Dnd1909ConfirmDialog
import com.example.ui.common.ExportOptionsDialog
import com.example.ui.common.FeedbackAndGitHubDialog
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.common.GlobalDeleteAllMessagesDialog
import com.example.ui.common.MoveSenderCategoryBottomSheet
import com.example.ui.common.MuteForAWhileDialog
import com.example.ui.common.PartialTextSelectDialog
import com.example.ui.common.QrCodeDialog
import com.example.ui.common.QrContent
import com.example.ui.common.ReportFraudDialog
import com.example.ui.common.ScamLinkConfirmDialog
import com.example.ui.common.SendMessageToDialog
import com.example.ui.common.SenderNicknameDialog
import com.example.ui.common.SmsReminderDialog
import com.example.ui.common.SnoozedThreadEntry
import com.example.ui.common.SnoozedThreadsDialog
import com.example.ui.common.ThreadSnoozeDialog
import com.example.ui.common.WhatsAppFormatChoiceDialog
import com.example.ui.finance.SetBudgetsDialog
import com.example.ui.privacy.ChatLockPinVerifyDialog
import com.example.ui.privacy.LockConversationModeDialog
import com.example.ui.privacy.ManageChatLockPinDialog
import com.example.ui.settings.StorageCleanupDialog
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.AttachmentPickerBottomSheet
import com.example.ui.thread.ContactVCardPickerDialog
import com.example.ui.thread.OfflineLocationTextDialog
import com.example.ui.thread.ReplyQuoteModeDialog
import com.example.ui.thread.ThreadInfoAndMediaDialog
import com.example.ui.thread.ThreadJumpToDateDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

/**
 * Opens every dialog and bottom sheet in the app, one after another, at the owner's font size (1.3x) on a Pixel 7
 * sized screen and at Android's largest font (2x) on a narrow phone, and audits each one with [UiLayoutAudit]: no
 * text cut mid-glyph, nothing cut off outside a scroll container, nothing squeezed to nothing. Each dialog must also
 * fit on the screen. A render of each one is written to build/reports/dialog-audit/ for review.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
open class AllDialogsLayoutAuditTest {

    protected open val fontScale: Float = 1.3f
    protected open val profile: String = "pixel7_411x914_font1_3x"

    // Before the activity launches, so the font scale also reaches the dialog windows.
    @get:Rule(order = 0)
    val fontScaleRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                RuntimeEnvironment.setFontScale(fontScale)
                base.evaluate()
            }
        }
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private class Case(val name: String, val content: @Composable () -> Unit)

    private val now = 1_740_000_000_000L
    private val longSender = "HDFC Bank Credit Cards & Personal Loans (VM-HDFCBK-S)"
    private val longMessage = "Dear Customer, Rs. 24,580.00 has been debited from your HDFC Bank Credit Card XX4812 " +
        "at AMAZON PAY INDIA PRIVATE LIMITED on 12-12-2026 at 21:14:09. Available limit: Rs. 1,25,420.00. If this " +
        "was not you, call 1800-202-6161 or SMS BLOCK 4812 to 5676712 immediately. Ref 482910. " +
        "Track it at https://hdfcbank.com/cards/statement?ref=482910 or visit your nearest branch."

    private fun cases(): List<Case> = listOf(
        Case("feedback") {
            FeedbackAndGitHubDialog(
                isDefaultSmsApp = true,
                onDismiss = {},
                onShowMessage = {},
                diagnosticsOverride = SafeDeviceDiagnostics("1.0.100", 101, "17", 37, "Google Pixel 7", true)
            )
        },
        Case("global_delete_all") { GlobalDeleteAllMessagesDialog(totalCount = 12_480, onDismiss = {}, onConfirmDeleteAll = {}) },
        Case("thread_snooze") { ThreadSnoozeDialog(senderTitle = longSender, onDismiss = {}, onConfirmWakeUp = {}) },
        Case("snoozed_threads") {
            SnoozedThreadsDialog(
                entries = (1..6).map { SnoozedThreadEntry("k$it", "$longSender $it", longMessage, now + it * 3_600_000L) },
                onUnsnooze = {},
                onOpenThread = {},
                onDismiss = {}
            )
        },
        Case("partial_text_select") {
            PartialTextSelectDialog(senderTitle = longSender, messageText = longMessage.repeat(3), onCopyAll = {}, onDismiss = {})
        },
        Case("big_screen_show") {
            BigScreenShowDialog(senderTitle = longSender, messageText = longMessage, highlightedCode = "482910", onDismiss = {})
        },
        Case("mute_for_a_while") { MuteForAWhileDialog(onDismiss = {}, onPick = {}) },
        Case("qr_code") { QrCodeDialog(content = QrContent("upi://pay?pa=bescom@sbi&am=1890", "UPI payment link"), onDismiss = {}) },
        Case("report_fraud") { ReportFraudDialog(reportDetails = longMessage, onDismiss = {}) },
        Case("scam_link_confirm") {
            ScamLinkConfirmDialog(url = "https://hdfc-bank-kyc-update.verify-now.example.com/login?id=482910", onDismiss = {}, onProceed = {})
        },
        Case("sender_nickname") {
            SenderNicknameDialog(senderDisplay = longSender, initialNickname = "HDFC Salary A/c", onDismiss = {}, onSave = {}, onClear = {})
        },
        Case("dnd_1909") {
            Dnd1909ConfirmDialog(
                senderDisplay = longSender,
                rawAddress = "VM-HDFCBK-S",
                timestampMillis = now,
                initialDescription = "Unsolicited loan offer",
                onDismiss = {},
                onConfirmSend = { _, _ -> }
            )
        },
        Case("export_options") {
            ExportOptionsDialog(
                title = "Export $longSender",
                onDismiss = {},
                onSaveFormat = {},
                onShareFormat = {},
                onOpenInSheets = {},
                onCopyTsv = {},
                onOpenInDocs = {},
                onExportIcsCalendar = {},
                onPrint = {}
            )
        },
        Case("send_to") { SendMessageToDialog(messagePreview = longMessage, onDismiss = {}, onSelectDestination = {}, onReadAloud = {}) },
        Case("whatsapp_format") {
            WhatsAppFormatChoiceDialog(textOnlyPreview = longMessage, withSenderPreview = "$longSender:\n$longMessage", onDismiss = {}, onSelectFormat = {})
        },
        Case("sms_reminder") {
            SmsReminderDialog(senderDisplay = longSender, messagePreview = longMessage, onDismiss = {}, onConfirm = { _, _, _ -> })
        },
        Case("set_budgets") { SetBudgetsDialog(budgets = mapOf("FOOD" to 12_000.0), onDismiss = {}, onSave = {}) },
        Case("chat_lock_pin_verify") {
            ChatLockPinVerifyDialog(
                title = "Unlock $longSender",
                subtitle = "Enter your MySms lock PIN to open this conversation.",
                allowBiometricShortcut = true,
                canUseBiometric = true,
                onVerifyPin = { false },
                onRequestBiometricShortcut = {},
                onVerified = {},
                onDismiss = {}
            )
        },
        Case("lock_conversation_mode") {
            LockConversationModeDialog(conversationTitle = longSender, threadKey = "VM_HDFCBK_S", onSelectMode = {}, onDismiss = {})
        },
        Case("manage_chat_lock_pin") {
            ManageChatLockPinDialog(
                hasCustomPin = true,
                allowBiometric = true,
                isDeviceSecure = true,
                onVerifyCurrentPin = { true },
                onSaveNewPin = {},
                onClearCustomPin = {},
                onToggleAllowBiometric = {},
                onRequestDeviceLockReset = {},
                onDismiss = {}
            )
        },
        Case("storage_cleanup") {
            StorageCleanupDialog(
                summary = StorageCleanupSummary(
                    oldPromotionalCount = 1_284,
                    oldOtpCount = 316,
                    heavyConversations = (1..5).map { StorageHeavyConversation("k$it", "$longSender $it", it * 4_200_000L, it * 12) }
                ),
                onDismiss = {},
                onTrashOldPromotions = {},
                onTrashOldOtps = {},
                onOpenConversation = {}
            )
        },
        Case("contact_vcard_picker") { ContactVCardPickerDialog(contactCache = null, onDismiss = {}, onSelectContact = {}) },
        Case("offline_location") { OfflineLocationTextDialog(onDismiss = {}, onConfirmLocation = {}) },
        Case("reply_quote_mode") {
            ReplyQuoteModeDialog(
                originalSender = longSender,
                originalMessageBody = longMessage,
                initialMode = ReplyQuoteMode.PARTIAL,
                currentReplyDraft = "Thanks, I'll check the statement tonight.",
                onConfirm = {},
                onDismiss = {}
            )
        },
        Case("jump_to_date") {
            ThreadJumpToDateDialog(
                buckets = (1..14).map { ThreadDateBucket("d$it", "Friday, $it December 2026", it * 3, it.toLong(), 3) },
                onSelectBucket = {},
                onDismiss = {}
            )
        },
        Case("thread_info") {
            ThreadInfoAndMediaDialog(
                senderTitle = longSender,
                rawAddress = "VM-HDFCBK-S",
                snapshot = ThreadInfoSnapshot(
                    totalMessages = 482,
                    incomingCount = 470,
                    outgoingCount = 12,
                    firstMessageMillis = now - 400L * 86_400_000L,
                    lastMessageMillis = now,
                    mediaItems = emptyList(),
                    links = (1..4).map { ThreadLinkItem(it.toLong(), now, "https://hdfcbank.com/statement/$it?ref=482910", longMessage) },
                    amounts = emptyList(),
                    otps = (1..3).map { ThreadOtpItem(it.toLong(), now, "48291$it", longMessage) }
                ),
                onJumpToMessage = {},
                onNotice = {},
                onDismiss = {}
            )
        },
        Case("move_category_sheet") {
            MoveSenderCategoryBottomSheet(
                senderTitle = longSender,
                currentCategory = SmsCategory.TRANSACTIONAL,
                onDismiss = {},
                onConfirm = { _, _ -> }
            )
        },
        Case("attachment_picker_sheet") {
            AttachmentPickerBottomSheet(
                onDismiss = {},
                onPickMedia = {},
                onPickFile = {},
                onPickContact = {},
                onPickLocation = {},
                onTakePhoto = {},
                onRecordVoiceNote = {}
            )
        },
        Case("plain_alert_scrolling_text") {
            FullWidthAlertDialog(
                onDismissRequest = {},
                confirmButton = { TextButton(onClick = {}) { Text("Delete for good") } },
                dismissButton = { TextButton(onClick = {}) { Text("Cancel") } },
                title = { Text("Delete 1,284 old promotional messages?") },
                // The pattern every dialog with possibly long text follows: the text slot scrolls.
                text = { Column(modifier = Modifier.verticalScroll(rememberScrollState())) { Text(longMessage) } }
            )
        }
    )

    @Test
    fun everyDialogFitsOnScreenWithNothingCutOff() {
        val all = cases()
        var index by mutableIntStateOf(-1)
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (index in all.indices) all[index].content()
                }
            }
        }
        val reportDir = File("build/reports/dialog-audit/$profile").apply { mkdirs() }
        val screen = composeRule.activity.window.decorView
        val failures = mutableListOf<String>()
        all.forEachIndexed { i, case ->
            index = i
            composeRule.waitForIdle()
            val findings = UiLayoutAudit.collect(composeRule)
            UiLayoutAudit.report("dialogs_$profile", case.name, findings)
            val dialogView = ShadowDialog.getLatestDialog()?.window?.decorView
            if (dialogView == null || !dialogView.isAttachedToWindow) {
                failures += "${case.name}: no dialog window shown"
            } else {
                if (dialogView.height > screen.height || dialogView.width > screen.width) {
                    failures += "${case.name}: dialog window ${dialogView.width}x${dialogView.height}px is larger than " +
                        "the ${screen.width}x${screen.height}px screen"
                }
                saveRender(dialogView, File(reportDir, "${case.name}.png"))
            }
            if (findings.isNotEmpty()) failures += "${case.name}:\n  " + findings.joinToString("\n  ")
            index = -1
            composeRule.waitForIdle()
        }
        assertTrue("Dialog layout defects ($profile):\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    private fun saveRender(view: android.view.View, file: File) {
        val root = (view as? ViewGroup) ?: return
        if (root.width <= 0 || root.height <= 0) return
        val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Android's largest font size on a narrow 320dp phone: the hardest case for every dialog. */
@Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
class AllDialogsNarrowPhoneMaxFontAuditTest : AllDialogsLayoutAuditTest() {
    override val fontScale: Float = 2.0f
    override val profile: String = "narrow_320x568_font2x"
}

/** A phone on its side at 1.3x font: short height, so every long dialog has to scroll. */
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land-xxhdpi")
class AllDialogsLandscapeAuditTest : AllDialogsLayoutAuditTest() {
    override val fontScale: Float = 1.3f
    override val profile: String = "landscape_800x360_font1_3x"
}

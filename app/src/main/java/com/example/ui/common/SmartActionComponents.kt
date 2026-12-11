package com.example.ui.common

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SimCard
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ExportFormat
import com.example.data.sms.SendToDestination
import com.example.data.sms.SimSlotInfo
import com.example.data.sms.SmsReminderScheduler
import com.example.domain.classifier.SmartActionChip
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.classifier.TraiDndReporter
import com.example.domain.security.ScamAssessment
import com.example.ui.theme.JetBrainsMonoFamily
import java.util.Calendar
import java.util.Locale

fun copyPlainTextToClipboard(context: Context, label: String, value: String, sensitive: Boolean = false) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, value)
    if (sensitive) markClipSensitive(clip)
    runCatching { clipboard.setPrimaryClip(clip) }
}

/** Android 13+: hides the copied text in the clipboard preview overlay and keyboard clipboard history. */
fun markClipSensitive(clip: ClipData) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
}

fun launchLocalCalendarInsert(context: Context, chip: SmartActionChip): Boolean {
    val startMillis = chip.eventStartMillis ?: return false
    val endMillis = chip.eventEndMillis ?: (startMillis + 60L * 60L * 1000L)
    val intent = Intent(Intent.ACTION_INSERT).apply {
        data = CalendarContract.Events.CONTENT_URI
        putExtra(CalendarContract.Events.TITLE, chip.calendarTitle ?: chip.label)
        chip.calendarDescription?.let { putExtra(CalendarContract.Events.DESCRIPTION, it) }
        chip.eventLocation?.takeIf { it.isNotBlank() }?.let {
            putExtra(CalendarContract.Events.EVENT_LOCATION, it)
        }
        chip.reminderMinutes?.takeIf { it > 0 }?.let { mins ->
            putExtra(CalendarContract.Events.HAS_ALARM, 1)
            putExtra(CalendarContract.Reminders.MINUTES, mins)
        }
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
        putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, chip.allDay)
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    return runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

fun smartChipIconOverride(kind: SmartEntityKind): ImageVector? = when (kind) {
    SmartEntityKind.MEET_JOIN -> Icons.Outlined.Videocam
    SmartEntityKind.DIAL_NUMBER -> Icons.Outlined.Call
    SmartEntityKind.UPI_PAY -> Icons.Outlined.Payments
    SmartEntityKind.OPEN_MAPS -> Icons.Outlined.LocationOn
    SmartEntityKind.SET_ALARM -> Icons.Outlined.Alarm
    SmartEntityKind.SET_TIMER -> Icons.Outlined.Timer
    else -> null
}

/**
 * Executes a non-scam-gated [SmartActionChip] action and returns an optional user feedback string.
 */
fun executeSmartActionChip(context: Context, chip: SmartActionChip): String? {
    return when (chip.kind) {
        SmartEntityKind.MEET_JOIN -> {
            val url = chip.actionUri.orEmpty()
            if (AppIntegrationHelper.launchJoinMeeting(context, url)) null
            else "No meeting or browser app available"
        }
        SmartEntityKind.DIAL_NUMBER -> {
            val number = chip.actionUri.orEmpty()
            if (AppIntegrationHelper.launchDialer(context, number)) null
            else "No dialer app available"
        }
        SmartEntityKind.UPI_PAY -> {
            val upiUri = chip.actionUri.orEmpty()
            if (AppIntegrationHelper.launchUpiPay(context, upiUri)) null
            else "No UPI payment app installed"
        }
        SmartEntityKind.OPEN_MAPS -> {
            val geoUri = chip.actionUri.orEmpty()
            if (AppIntegrationHelper.launchOpenInMaps(context, geoUri)) null
            else "No maps app available"
        }
        SmartEntityKind.SET_ALARM -> {
            val at = chip.alarmAtMillis ?: return null
            if (SmsReminderScheduler.launchSystemClockAlarm(context, at, chip.calendarTitle ?: "MySms")) null
            else "No clock app available"
        }
        SmartEntityKind.SET_TIMER -> {
            val minutes = chip.reminderMinutes ?: return null
            val timer = Intent(android.provider.AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(android.provider.AlarmClock.EXTRA_LENGTH, minutes * 60)
                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, chip.calendarTitle ?: "MySms")
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(timer) }.isSuccess) null else "No clock app available"
        }
        else -> {
            when {
                chip.copyValue != null -> {
                    copyPlainTextToClipboard(context, chip.kind.name, chip.copyValue)
                    "Copied ${chip.copyValue}"
                }
                chip.eventStartMillis != null -> {
                    if (launchLocalCalendarInsert(context, chip)) null
                    else "No calendar app available"
                }
                else -> null
            }
        }
    }
}

@Composable
fun SmartActionChipPill(
    label: String,
    isCalendar: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    borderColor: Color? = null,
    iconOverride: ImageVector? = null
) {
    Surface(
        onClick = onClick,
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, borderColor ?: MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minHeight = 32.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = iconOverride ?: if (isCalendar) Icons.Outlined.Event else Icons.Outlined.ContentCopy,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScamShieldBanner(
    assessments: List<ScamAssessment>,
    modifier: Modifier = Modifier,
    onReportFraud: (() -> Unit)? = null
) {
    val reasons = remember(assessments) {
        assessments.flatMap { it.reasons }.distinct().take(3)
    }
    if (assessments.isEmpty()) return

    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("scam_shield_banner")
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Security,
                contentDescription = "Scam Shield Warning",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Scam Shield Alert • Unverified or Suspicious Message",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
                if (reasons.isNotEmpty()) {
                    reasons.forEach { reason ->
                        Text(
                            text = "• $reason",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                } else {
                    Text(
                        text = "• Treat links, urgent KYC requests, or download prompts with extreme caution.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                if (onReportFraud != null) {
                    TextButton(
                        onClick = onReportFraud,
                        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                        modifier = Modifier.testTag("scam_shield_report_fraud")
                    ) {
                        Text("Report fraud", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** Government fraud reporting: Chakshu (Sanchar Saathi) for suspected fraud SMS, 1930 if money was already lost. */
const val CHAKSHU_REPORT_URL = "https://sancharsaathi.gov.in/sfc/"
const val CYBER_FRAUD_HELPLINE = "1930"

/** Text to paste into the Chakshu form: who sent it, when, and the exact message. */
fun buildFraudReportDetails(sender: String, timestampMillis: Long, body: String): String {
    val time = java.text.SimpleDateFormat("dd MMM yyyy, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(timestampMillis))
    return "Sender: $sender\nReceived: $time\nMessage: $body"
}

/**
 * "Report fraud": copies the message details and opens Chakshu on the Sanchar Saathi portal in the browser (MySms
 * itself stays offline), or dials 1930 when money has already been lost.
 */
@Composable
fun ReportFraudDialog(
    reportDetails: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Security, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("Report fraud") },
        text = {
            Text(
                "Report this suspicious message to the government's Chakshu service (Sanchar Saathi). MySms copies the " +
                    "sender, time and text so you can paste them into the form.\n\nAlready lost money? Call the cyber " +
                    "fraud helpline $CYBER_FRAUD_HELPLINE right away."
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    copyPlainTextToClipboard(context, "Fraud report", reportDetails)
                    val opened = runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(CHAKSHU_REPORT_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.isSuccess
                    if (!opened) {
                        Toast.makeText(context, "No browser to open Chakshu. Details are copied.", Toast.LENGTH_LONG).show()
                    }
                    onDismiss()
                },
                modifier = Modifier.testTag("report_fraud_open_chakshu")
            ) { Text("Copy & open Chakshu") }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = {
                        AppIntegrationHelper.launchDialer(context, CYBER_FRAUD_HELPLINE)
                        onDismiss()
                    },
                    modifier = Modifier.testTag("report_fraud_call_1930")
                ) { Text("Call 1930") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
        modifier = Modifier.testTag("report_fraud_dialog")
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ScamLinkConfirmDialog(
    url: String,
    onDismiss: () -> Unit,
    onProceed: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Suspicious Link Warning") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "MySms Scam Shield flagged this message as potentially fraudulent. Only open this link if you trust the sender.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = url,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onProceed(url) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("scam_link_proceed_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Open Anyway")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("scam_link_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("scam_link_confirm_dialog")
    )
}

fun openVerifiedHttpUrl(context: Context, rawUrl: String): Boolean {
    val trimmed = rawUrl.trim()
    val uri = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    if (scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) {
        return false
    }
    val intent = Intent(Intent.ACTION_VIEW, uri).apply {
        addCategory(Intent.CATEGORY_BROWSABLE)
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    return runCatching {
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

@Composable
fun SimSelectorPill(
    simSlots: List<SimSlotInfo>,
    selectedSubscriptionId: Int,
    onSelectSubscription: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (simSlots.size < 2) return
    val activeSlot = simSlots.firstOrNull { it.subscriptionId == selectedSubscriptionId } ?: simSlots.first()
    var menuExpanded by remember { mutableStateOf(false) }

    Surface(
        onClick = {
            if (simSlots.size == 2) {
                val nextSlot = simSlots.first { it.subscriptionId != activeSlot.subscriptionId }
                onSelectSubscription(nextSlot.subscriptionId)
            } else {
                menuExpanded = true
            }
        },
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = modifier
            .defaultMinSize(minHeight = 32.dp)
            .testTag("sim_selector_pill")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.SimCard,
                contentDescription = "Active SIM",
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = activeSlot.pillLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            simSlots.forEach { slot ->
                DropdownMenuItem(
                    text = { Text(slot.pillLabel) },
                    leadingIcon = {
                        Icon(Icons.Outlined.SimCard, contentDescription = null)
                    },
                    onClick = {
                        menuExpanded = false
                        onSelectSubscription(slot.subscriptionId)
                    },
                    modifier = Modifier.testTag("sim_option_${slot.subscriptionId}")
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SenderNicknameDialog(
    senderDisplay: String,
    initialNickname: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit
) {
    var draft by remember(initialNickname) { mutableStateOf(initialNickname) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
        title = { Text("Local Sender Nickname") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Save a private local alias for $senderDisplay inside MySms without modifying phone Contacts.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.take(60) },
                    singleLine = true,
                    label = { Text("Nickname / Alias") },
                    placeholder = { Text("e.g. Mom, Landlord, HDFC Credit") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sender_nickname_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draft.trim()) },
                enabled = draft.trim().isNotEmpty(),
                modifier = Modifier.testTag("sender_nickname_save_button")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = onClear,
                    enabled = initialNickname.isNotBlank(),
                    modifier = Modifier.testTag("sender_nickname_clear_button")
                ) {
                    Text("Clear")
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("sender_nickname_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("sender_nickname_dialog")
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Dnd1909ConfirmDialog(
    senderDisplay: String,
    rawAddress: String,
    timestampMillis: Long,
    initialDescription: String,
    onDismiss: () -> Unit,
    onConfirmSend: (briefDescription: String, formattedSmsBody: String) -> Unit
) {
    var descriptionDraft by remember(initialDescription) { mutableStateOf(initialDescription) }
    val previewSms = remember(descriptionDraft, rawAddress, timestampMillis) {
        TraiDndReporter.formatComplaintSms(
            briefDescription = descriptionDraft,
            rawAddress = rawAddress,
            timestampMillis = timestampMillis
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Report,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error
            )
        },
        title = { Text("Report Spam to TRAI 1909") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Send an official UCC DND complaint SMS to 1909 for $senderDisplay:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = descriptionDraft,
                    onValueChange = { descriptionDraft = it.take(100) },
                    label = { Text("Brief category / description") },
                    maxLines = 2,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dnd_1909_description_input")
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(10.dp)
                    ) {
                        Text(
                            text = "SMS to 1909:",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = previewSms,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            modifier = Modifier.testTag("dnd_1909_preview_text")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirmSend(descriptionDraft, previewSms) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.testTag("dnd_1909_send_button")
            ) {
                Text("Send to 1909")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dnd_1909_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("dnd_1909_confirm_dialog")
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ExportOptionsDialog(
    title: String,
    includeTxt: Boolean = true,
    onDismiss: () -> Unit,
    onSaveFormat: (ExportFormat) -> Unit,
    onShareFormat: (ExportFormat) -> Unit,
    onOpenInSheets: (() -> Unit)? = null,
    onCopyTsv: (() -> Unit)? = null,
    onOpenInDocs: (() -> Unit)? = null,
    onExportIcsCalendar: (() -> Unit)? = null,
    onPrint: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Download, contentDescription = null) },
        title = { Text("Export $title") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "100% offline export. Save directly to device storage or share securely via FileProvider.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(
                    onClick = { onSaveFormat(ExportFormat.PDF) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_save_pdf_button")
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save PDF")
                }
                Button(
                    onClick = { onSaveFormat(ExportFormat.CSV) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_save_csv_button")
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save CSV")
                }
                if (includeTxt) {
                    OutlinedButton(
                        onClick = { onSaveFormat(ExportFormat.TXT) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_save_txt_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save TXT Transcript")
                    }
                }
                OutlinedButton(
                    onClick = { onSaveFormat(ExportFormat.HTML) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_save_html_button")
                ) {
                    Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Save HTML Dossier")
                }
                OutlinedButton(
                    onClick = { onShareFormat(ExportFormat.PDF) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_share_pdf_button")
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share PDF")
                }
                OutlinedButton(
                    onClick = { onShareFormat(ExportFormat.CSV) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("export_share_csv_button")
                ) {
                    Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share CSV")
                }
                if (onOpenInSheets != null) {
                    OutlinedButton(
                        onClick = onOpenInSheets,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_open_sheets_button")
                    ) {
                        Icon(Icons.Outlined.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Ledger as Spreadsheet")
                    }
                }
                if (onCopyTsv != null) {
                    OutlinedButton(
                        onClick = onCopyTsv,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_copy_tsv_button")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Ledger Table (TSV)")
                    }
                }
                if (onPrint != null) {
                    OutlinedButton(
                        onClick = onPrint,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_print_button")
                    ) {
                        Icon(Icons.Outlined.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Print")
                    }
                }
                if (onOpenInDocs != null) {
                    OutlinedButton(
                        onClick = onOpenInDocs,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_open_docs_button")
                    ) {
                        Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Dossier as Document")
                    }
                }
                if (onExportIcsCalendar != null) {
                    OutlinedButton(
                        onClick = onExportIcsCalendar,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("export_ics_calendar_button")
                    ) {
                        Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export Events to Calendar (.ics)")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("export_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("export_options_dialog")
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SendMessageToDialog(
    messagePreview: String,
    destinations: List<SendToDestination> = SendToDestination.entries,
    onDismiss: () -> Unit,
    onSelectDestination: (SendToDestination) -> Unit,
    onReadAloud: (() -> Unit)? = null
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        icon = { Icon(Icons.Outlined.Share, contentDescription = null) },
        title = { Text("Send To") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (messagePreview.isNotBlank()) {
                    Text(
                        text = messagePreview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                destinations.forEach { destination ->
                    val icon = when (destination) {
                        SendToDestination.WHATSAPP -> Icons.AutoMirrored.Outlined.Chat
                        SendToDestination.GOOGLE_TASKS -> Icons.Outlined.TaskAlt
                        SendToDestination.GOOGLE_KEEP -> Icons.Outlined.Edit
                        SendToDestination.GOOGLE_DOCS -> Icons.Outlined.Description
                        SendToDestination.GMAIL -> Icons.Outlined.Email
                        SendToDestination.GOOGLE_TRANSLATE -> Icons.Outlined.Translate
                        SendToDestination.OTHER_APP -> Icons.Outlined.Share
                    }
                    OutlinedButton(
                        onClick = { onSelectDestination(destination) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("send_to_option_${destination.id}")
                    ) {
                        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(destination.label)
                    }
                }
                if (onReadAloud != null && messagePreview.isNotBlank()) {
                    OutlinedButton(
                        onClick = onReadAloud,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("send_to_read_aloud_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.VolumeUp,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Read Aloud (Offline)")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("send_to_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .semantics { testTagsAsResourceId = true }
            .testTag("send_to_dialog")
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WhatsAppFormatChoiceDialog(
    textOnlyPreview: String,
    withSenderPreview: String,
    onDismiss: () -> Unit,
    onSelectFormat: (includeSenderHeader: Boolean) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        icon = { Icon(Icons.AutoMirrored.Outlined.Chat, contentDescription = null) },
        title = { Text("Send to WhatsApp") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Choose how to pre-fill the message before selecting a WhatsApp contact:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    onClick = { onSelectFormat(false) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("whatsapp_option_text_only")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = "Message text only",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (textOnlyPreview.isNotBlank()) {
                            Text(
                                text = textOnlyPreview,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                Surface(
                    onClick = { onSelectFormat(true) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("whatsapp_option_with_sender")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = "Include sender name",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (withSenderPreview.isNotBlank()) {
                            Text(
                                text = withSenderPreview,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("whatsapp_format_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .semantics { testTagsAsResourceId = true }
            .testTag("whatsapp_format_choice_dialog")
    )
}

package com.example.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ThreadSnoozePreset
import com.example.data.sms.ThreadSnoozeScheduler
import com.example.ui.theme.JetBrainsMonoFamily
import java.util.Calendar

data class SnoozedThreadEntry(
    val threadKey: String,
    val displayTitle: String,
    val previewSnippet: String,
    val wakeUpMillis: Long
)

/**
 * Feature #3: Snooze a conversation until a chosen preset or custom date/time.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun ThreadSnoozeDialog(
    senderTitle: String,
    onDismiss: () -> Unit,
    onConfirmWakeUp: (Long) -> Unit
) {
    val openedAtMillis = remember { System.currentTimeMillis() }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pendingUtcDateMillis by remember {
        mutableLongStateOf(localMillisToUtcMidnight(openedAtMillis + 3L * 60L * 60L * 1000L))
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Snooze,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Snooze Conversation",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "Hide \"$senderTitle\" from your Inbox and resurface it as unread at:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ThreadSnoozePreset.entries.forEach { preset ->
                    val wakeUp = remember(preset, openedAtMillis) {
                        ThreadSnoozeScheduler.computePresetWakeUpMillis(preset, openedAtMillis)
                    }
                    Surface(
                        onClick = { onConfirmWakeUp(wakeUp) },
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("snooze_preset_${preset.name.lowercase()}")
                    ) {
                        // Wraps the time under the label when both don't fit on one line (large fonts).
                        FlowRow(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .padding(end = 8.dp)
                            )
                            Text(
                                text = ThreadSnoozeScheduler.formatWakeUpLabel(wakeUp, openedAtMillis),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        validationError = null
                        showDatePicker = true
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("snooze_custom_datetime_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AccessTime,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Pick Custom Date & Time")
                }
                validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("snooze_dialog_cancel")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("thread_snooze_dialog")
    )

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = pendingUtcDateMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            properties = safeDialogProperties(),
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUtcDateMillis = datePickerState.selectedDateMillis ?: pendingUtcDateMillis
                        showDatePicker = false
                        showTimePicker = true
                    },
                    modifier = Modifier.testTag("snooze_datepicker_next")
                ) {
                    Text("Next")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            }
        ) {
            SizeDialogWindow(minWidth = 360.dp)
            DatePicker(state = datePickerState)
        }
    }

    if (showTimePicker) {
        val defaultCal = remember {
            Calendar.getInstance().apply {
                timeInMillis = System.currentTimeMillis() + 60L * 60L * 1000L
            }
        }
        val timePickerState = rememberTimePickerState(
            initialHour = defaultCal.get(Calendar.HOUR_OF_DAY),
            initialMinute = defaultCal.get(Calendar.MINUTE),
            is24Hour = false
        )
        FullWidthAlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Select Wake-Up Time") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TimePicker(state = timePickerState)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val picked = combineUtcDateWithLocalTime(
                            utcDateMillis = pendingUtcDateMillis,
                            hourOfDay = timePickerState.hour,
                            minute = timePickerState.minute
                        )
                        if (picked <= System.currentTimeMillis() + 60_000L) {
                            validationError = "Please choose a time at least 1 minute in the future."
                            showTimePicker = false
                        } else {
                            showTimePicker = false
                            onConfirmWakeUp(picked)
                        }
                    },
                    modifier = Modifier.testTag("snooze_timepicker_confirm")
                ) {
                    Text("Snooze")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) { Text("Cancel") }
            }
        )
    }
}

/**
 * Feature #3: Sheet/Dialog to inspect all snoozed threads and unsnooze any of them early.
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun SnoozedThreadsDialog(
    entries: List<SnoozedThreadEntry>,
    onUnsnooze: (String) -> Unit,
    onOpenThread: (String) -> Unit,
    onDismiss: () -> Unit
) {
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Snooze,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Snoozed Threads (${entries.size})",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            if (entries.isEmpty()) {
                Text(
                    text = "No snoozed conversations right now.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    entries.forEach { item ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onDismiss()
                                    onOpenThread(item.threadKey)
                                }
                                .testTag("snoozed_thread_card_${item.threadKey}")
                        ) {
                            // Name and preview get the full width; the wake-up time and Unsnooze share a row
                            // below that wraps at large font sizes, so the name is never squeezed to a few letters.
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Text(
                                    text = item.displayTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.previewSnippet.isNotBlank()) {
                                    Text(
                                        text = item.previewSnippet,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                FlowRow(
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp)
                                ) {
                                    Text(
                                        text = "Wakes ${ThreadSnoozeScheduler.formatWakeUpLabel(item.wakeUpMillis)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .align(Alignment.CenterVertically)
                                            .padding(end = 8.dp)
                                    )
                                    FilledTonalButton(
                                        onClick = { onUnsnooze(item.threadKey) },
                                        modifier = Modifier.testTag("unsnooze_thread_${item.threadKey}")
                                    ) {
                                        Text("Unsnooze")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("snoozed_threads_close")
            ) {
                Text("Done")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("snoozed_threads_dialog")
    )
}

/**
 * Feature #5: Selectable "Copy Partial Text" dialog so users can drag-select any substring effortlessly.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PartialTextSelectDialog(
    senderTitle: String,
    messageText: String,
    onCopyAll: () -> Unit,
    onDismiss: () -> Unit
) {
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Select Text to Copy",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Long-press and drag any words, numbers, or addresses below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
            ) {
                SelectionContainer(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp)
                        .testTag("partial_select_text_container")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = senderTitle,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = messageText,
                            style = MaterialTheme.typography.bodyLarge,
                            lineHeight = 26.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("partial_select_done_button")
            ) {
                Text("Done", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onCopyAll()
                    onDismiss()
                },
                modifier = Modifier.testTag("partial_select_copy_all_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy all")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("partial_text_select_dialog")
    )
}

/**
 * Feature #6: 1-Tap "Big Screen / Show Mode" for displaying PNRs, OTPs, gate codes, or addresses
 * in giant high-contrast text (adjustable font scale, selectable, screenshot-friendly).
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun BigScreenShowDialog(
    senderTitle: String,
    messageText: String,
    highlightedCode: String? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var fontSizeSp by remember { mutableFloatStateOf(26f) }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = senderTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Big Screen Show Mode",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { fontSizeSp = (fontSizeSp - 4f).coerceAtLeast(18f) },
                        modifier = Modifier.testTag("big_screen_font_smaller")
                    ) {
                        Icon(Icons.Outlined.Remove, contentDescription = "Smaller text")
                    }
                    IconButton(
                        onClick = { fontSizeSp = (fontSizeSp + 4f).coerceAtMost(42f) },
                        modifier = Modifier.testTag("big_screen_font_larger")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Larger text")
                    }
                }
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (!highlightedCode.isNullOrBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("big_screen_highlighted_code")
                    ) {
                        SelectionContainer(modifier = Modifier.padding(vertical = 14.dp, horizontal = 16.dp)) {
                            Text(
                                text = highlightedCode,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 36.sp,
                                lineHeight = 42.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer(
                        modifier = Modifier
                            .padding(16.dp)
                            .testTag("big_screen_message_body")
                    ) {
                        Text(
                            text = messageText,
                            fontSize = fontSizeSp.sp,
                            lineHeight = (fontSizeSp * 1.32f).sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("big_screen_close_button")
            ) {
                Text("Close", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    copyPlainTextToClipboard(
                        context,
                        label = "Message",
                        value = highlightedCode?.takeIf { it.isNotBlank() } ?: messageText,
                        // highlightedCode is the extracted OTP; keep it out of clipboard previews/history.
                        sensitive = !highlightedCode.isNullOrBlank()
                    )
                },
                modifier = Modifier.testTag("big_screen_copy_button")
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (!highlightedCode.isNullOrBlank()) "Copy code" else "Copy text")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("big_screen_show_dialog")
    )
}

/**
 * Feature #8: WhatsApp-style slim collapsible banner at the top of a conversation displaying
 * up to 2 pinned messages. Tapping jumps directly to the pinned message.
 */
@Composable
fun PinnedMessagesBanner(
    pinnedMessages: List<SmsMessageEntity>,
    onJumpToMessage: (Long) -> Unit,
    onUnpinMessage: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (pinnedMessages.isEmpty()) return
    var expanded by remember(pinnedMessages.size) { mutableStateOf(false) }
    val visibleItems = if (expanded) pinnedMessages else listOf(pinnedMessages.first())

    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.30f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("thread_pinned_messages_banner")
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            visibleItems.forEachIndexed { idx, msg ->
                if (idx > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onJumpToMessage(msg.id) }
                        .testTag("pinned_banner_item_${msg.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        val headerText = if (idx == 0 && pinnedMessages.size > 1 && !expanded) {
                            "Pinned message (${pinnedMessages.size})"
                        } else {
                            "Pinned message"
                        }
                        Text(
                            text = headerText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = msg.body.ifBlank { msg.mmsSubject ?: "(Attachment)" },
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (idx == 0 && pinnedMessages.size > 1) {
                        IconButton(
                            onClick = { expanded = !expanded },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("pinned_banner_toggle_expand")
                        ) {
                            Icon(
                                imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = if (expanded) "Collapse pinned messages" else "Show all pinned messages",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = { onUnpinMessage(msg.id) },
                        modifier = Modifier
                            .size(30.dp)
                            .testTag("pinned_banner_unpin_${msg.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Unpin message",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/** One "Mute for a while" choice: what the user reads and when the mute ends. */
data class TimedMuteOption(val label: String, val untilMillis: Long, val testTag: String)

/** 1 hour, 8 hours, or until the next 8 AM ("Until 8 AM" before 8 AM today, otherwise "Until 8 AM tomorrow"). */
fun timedMuteOptions(nowMillis: Long = System.currentTimeMillis()): List<TimedMuteOption> {
    val hour = 60L * 60L * 1000L
    val morning = java.util.Calendar.getInstance().apply {
        timeInMillis = nowMillis
        set(java.util.Calendar.HOUR_OF_DAY, 8)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    val morningIsToday = morning.timeInMillis > nowMillis
    if (!morningIsToday) morning.add(java.util.Calendar.DAY_OF_YEAR, 1)
    return listOf(
        TimedMuteOption("For 1 hour", nowMillis + hour, "timed_mute_1h"),
        TimedMuteOption("For 8 hours", nowMillis + 8 * hour, "timed_mute_8h"),
        TimedMuteOption(
            if (morningIsToday) "Until 8 AM" else "Until 8 AM tomorrow",
            morning.timeInMillis,
            "timed_mute_morning"
        )
    )
}

/** "Mute for a while" picker; the conversation unmutes by itself when the time is up. */
@Composable
fun MuteForAWhileDialog(
    onDismiss: () -> Unit,
    onPick: (Long) -> Unit
) {
    val options = remember { timedMuteOptions() }
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mute for a while") },
        text = {
            Column(
                modifier = Modifier
                    .testTag("timed_mute_dialog")
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = "No notifications from this conversation until then. It unmutes by itself.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                options.forEach { option ->
                    TextButton(
                        onClick = { onPick(option.untilMillis) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(option.testTag)
                    ) {
                        Text(
                            text = option.label,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("timed_mute_cancel")) { Text("Cancel") }
        }
    )
}

package com.example.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.data.crypto.ReminderDestination
import com.example.data.db.SmsReminderEntity
import com.example.data.sms.DueSmsReminderEvent
import com.example.data.sms.SmsReminderScheduler
import java.util.Calendar
import java.util.TimeZone

private enum class ReminderPresetChoice {
    MIN_15,
    HOUR_1,
    TONIGHT_8PM,
    CUSTOM
}

private const val MAX_CUSTOM_REMINDER_MINUTES = 10_080L // 7 days

@OptIn(
    ExperimentalLayoutApi::class,
    ExperimentalMaterial3Api::class,
    ExperimentalComposeUiApi::class
)
@Composable
fun SmsReminderDialog(
    senderDisplay: String,
    messagePreview: String,
    existingReminder: SmsReminderEntity? = null,
    defaultNote: String = "",
    initialDestination: ReminderDestination = ReminderDestination.IN_APP,
    onDestinationChanged: (ReminderDestination) -> Unit = {},
    onDismiss: () -> Unit,
    onConfirm: (remindAtMillis: Long, noteText: String, alsoSetClockAlarm: Boolean) -> Unit,
    onRemove: (() -> Unit)? = null,
    onAddToCalendar: ((remindAtMillis: Long, noteText: String) -> Boolean)? = null,
    /** A sensible default time (e.g. 2 days before a renewal); pre-selects that date and time. */
    suggestedRemindAtMillis: Long? = null
) {
    val context = LocalContext.current
    val openedAtMillis = remember { System.currentTimeMillis() }
    val cleanSnippet = remember(messagePreview) {
        SmsReminderScheduler.buildMessageSnippet(messagePreview, maxLength = 140)
    }
    val usableSuggestion = suggestedRemindAtMillis?.takeIf { existingReminder == null && it > openedAtMillis + 60_000L }
    val initialPreset = remember(existingReminder) {
        if (existingReminder != null || usableSuggestion != null) ReminderPresetChoice.CUSTOM else ReminderPresetChoice.MIN_15
    }
    val initialCustomTarget = remember(existingReminder, openedAtMillis) {
        val existingTime = existingReminder?.remindAtMillis
        if (existingTime != null && existingTime > openedAtMillis + 60_000L) {
            existingTime
        } else {
            usableSuggestion ?: (openedAtMillis + 30L * 60L * 1000L)
        }
    }
    val initialCustomMinutes = remember(initialCustomTarget, openedAtMillis) {
        ((initialCustomTarget - openedAtMillis) / 60_000L)
            .coerceIn(1L, MAX_CUSTOM_REMINDER_MINUTES)
            .toString()
    }

    var selectedPreset by remember(existingReminder?.id) { mutableStateOf(initialPreset) }
    var customMinutesText by remember(existingReminder?.id) { mutableStateOf(initialCustomMinutes) }
    var customPickedMillis by remember(existingReminder?.id) { mutableLongStateOf(initialCustomTarget) }
    var usingPickedDateTime by remember(existingReminder?.id) {
        mutableStateOf(
            (existingReminder != null && existingReminder.remindAtMillis > openedAtMillis) || usableSuggestion != null
        )
    }
    var selectedDestination by remember(existingReminder?.id, initialDestination) {
        mutableStateOf(
            if (existingReminder != null) ReminderDestination.IN_APP else initialDestination
        )
    }
    var noteText by remember(existingReminder?.id, defaultNote) {
        mutableStateOf(existingReminder?.noteText ?: defaultNote)
    }
    var alsoSetClockAlarm by remember(existingReminder?.id) { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pendingPickedDateUtcMillis by remember { mutableLongStateOf(customPickedMillis) }

    fun computeTargetMillis(now: Long = System.currentTimeMillis()): Long? {
        return when (selectedPreset) {
            ReminderPresetChoice.MIN_15 -> now + 15L * 60L * 1000L
            ReminderPresetChoice.HOUR_1 -> now + 60L * 60L * 1000L
            ReminderPresetChoice.TONIGHT_8PM -> SmsReminderScheduler.computeTonight8PmMillis(now)
            ReminderPresetChoice.CUSTOM -> {
                if (usingPickedDateTime) {
                    customPickedMillis
                } else {
                    val mins = customMinutesText.trim().toLongOrNull() ?: return null
                    if (mins !in 1L..MAX_CUSTOM_REMINDER_MINUTES) return null
                    now + mins * 60L * 1000L
                }
            }
        }
    }

    val previewTargetMillis = remember(
        selectedPreset,
        customMinutesText,
        customPickedMillis,
        usingPickedDateTime,
        openedAtMillis
    ) {
        computeTargetMillis(openedAtMillis)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = {
            Text(
                text = stringResource(R.string.remind_dialog_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = senderDisplay.ifBlank { "SMS Sender" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("remind_dialog_sender")
                    )
                    if (cleanSnippet.isNotBlank()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remind_dialog_sms_preview")
                        ) {
                            Text(
                                text = cleanSnippet,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.remind_dialog_where_label),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val destChipShape = RoundedCornerShape(12.dp)
                    val destChipColors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remind_destination_selector")
                    ) {
                        FilterChip(
                            selected = selectedDestination == ReminderDestination.IN_APP,
                            onClick = {
                                selectedDestination = ReminderDestination.IN_APP
                                validationError = null
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.NotificationsActive,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.remind_destination_in_app),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            shape = destChipShape,
                            colors = destChipColors,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("remind_destination_in_app")
                        )
                        FilterChip(
                            selected = selectedDestination == ReminderDestination.CALENDAR,
                            onClick = {
                                selectedDestination = ReminderDestination.CALENDAR
                                validationError = null
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Outlined.Event,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = stringResource(R.string.remind_destination_calendar),
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            shape = destChipShape,
                            colors = destChipColors,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("remind_destination_calendar")
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val chipShape = RoundedCornerShape(12.dp)
                    val chipColors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    FilterChip(
                        selected = selectedPreset == ReminderPresetChoice.MIN_15,
                        onClick = {
                            selectedPreset = ReminderPresetChoice.MIN_15
                            validationError = null
                        },
                        label = { Text("15 min", fontWeight = FontWeight.SemiBold) },
                        shape = chipShape,
                        colors = chipColors,
                        modifier = Modifier.testTag("remind_preset_15m")
                    )
                    FilterChip(
                        selected = selectedPreset == ReminderPresetChoice.HOUR_1,
                        onClick = {
                            selectedPreset = ReminderPresetChoice.HOUR_1
                            validationError = null
                        },
                        label = { Text("1 hour", fontWeight = FontWeight.SemiBold) },
                        shape = chipShape,
                        colors = chipColors,
                        modifier = Modifier.testTag("remind_preset_1h")
                    )
                    FilterChip(
                        selected = selectedPreset == ReminderPresetChoice.TONIGHT_8PM,
                        onClick = {
                            selectedPreset = ReminderPresetChoice.TONIGHT_8PM
                            validationError = null
                        },
                        label = { Text("Tonight 8 PM", fontWeight = FontWeight.SemiBold) },
                        shape = chipShape,
                        colors = chipColors,
                        modifier = Modifier.testTag("remind_preset_tonight_8pm")
                    )
                    FilterChip(
                        selected = selectedPreset == ReminderPresetChoice.CUSTOM,
                        onClick = {
                            selectedPreset = ReminderPresetChoice.CUSTOM
                            validationError = null
                        },
                        label = { Text("Custom", fontWeight = FontWeight.SemiBold) },
                        shape = chipShape,
                        colors = chipColors,
                        modifier = Modifier.testTag("remind_preset_custom")
                    )
                }

                if (selectedPreset == ReminderPresetChoice.CUSTOM) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = customMinutesText,
                            onValueChange = { input ->
                                val digits = input.filter { it.isDigit() }.take(5)
                                customMinutesText = digits
                                usingPickedDateTime = false
                                validationError = null
                                val mins = digits.toLongOrNull()
                                if (mins != null && mins in 1L..MAX_CUSTOM_REMINDER_MINUTES) {
                                    customPickedMillis = System.currentTimeMillis() + mins * 60L * 1000L
                                }
                            },
                            singleLine = true,
                            label = { Text("Minutes from now (1–10080)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remind_custom_minutes_input")
                        )

                        OutlinedButton(
                            onClick = {
                                validationError = null
                                showDatePicker = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("remind_custom_pick_datetime_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AccessTime,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pick Date & Time")
                        }
                    }
                }

                previewTargetMillis?.let { target ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remind_scheduled_time_summary")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = SmsReminderScheduler.formatFullReminderTime(target),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it.take(240) },
                    placeholder = { Text(stringResource(R.string.remind_dialog_note_hint)) },
                    minLines = 2,
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("remind_note_input")
                )

                if (selectedDestination == ReminderDestination.IN_APP) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.remind_dialog_clock_alarm),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        Switch(
                            checked = alsoSetClockAlarm,
                            onCheckedChange = { alsoSetClockAlarm = it },
                            modifier = Modifier.testTag("remind_clock_alarm_switch")
                        )
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("remind_calendar_mode_hint")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Event,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(
                                    if (existingReminder != null) {
                                        R.string.remind_dialog_calendar_move_hint
                                    } else {
                                        R.string.remind_dialog_calendar_hint
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }

                validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("remind_validation_error")
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val now = System.currentTimeMillis()
                    val target = computeTargetMillis(now)
                    if (target == null) {
                        validationError = "Enter between 1 and 10,080 minutes (7 days)."
                        return@TextButton
                    }
                    if (target <= now) {
                        validationError = "Reminder time must be in the future."
                        return@TextButton
                    }
                    val trimmedNote = noteText.trim()
                    if (selectedDestination == ReminderDestination.CALENDAR) {
                        val launched = if (onAddToCalendar != null) {
                            onAddToCalendar(target, trimmedNote)
                        } else {
                            val title = SmsReminderScheduler.buildReminderSummaryLabel(
                                senderDisplay = senderDisplay,
                                messageSnippet = cleanSnippet,
                                noteText = trimmedNote
                            )
                            val desc = SmsReminderScheduler.buildCalendarDescription(
                                senderDisplay = senderDisplay,
                                messageSnippet = cleanSnippet,
                                noteText = trimmedNote
                            )
                            SmsReminderScheduler.launchAddReminderToCalendar(
                                context = context,
                                title = title,
                                description = desc,
                                startMillis = target
                            )
                        }
                        if (launched) {
                            onDestinationChanged(ReminderDestination.CALENDAR)
                            if (onAddToCalendar == null) {
                                if (existingReminder != null) {
                                    onRemove?.invoke()
                                } else {
                                    onDismiss()
                                }
                            }
                        } else {
                            validationError = "No calendar app available on this device."
                        }
                    } else {
                        if (existingReminder == null) {
                            onDestinationChanged(ReminderDestination.IN_APP)
                        }
                        onConfirm(target, trimmedNote, alsoSetClockAlarm)
                    }
                },
                modifier = Modifier.testTag("remind_confirm_button")
            ) {
                Text(
                    text = when {
                        selectedDestination == ReminderDestination.CALENDAR && existingReminder != null ->
                            stringResource(R.string.remind_dialog_move_calendar)
                        selectedDestination == ReminderDestination.CALENDAR ->
                            stringResource(R.string.remind_dialog_add_calendar)
                        existingReminder != null ->
                            stringResource(R.string.remind_dialog_update)
                        else ->
                            stringResource(R.string.remind_dialog_set)
                    },
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (existingReminder != null && onRemove != null) {
                    TextButton(
                        onClick = onRemove,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier.testTag("remind_remove_button")
                    ) {
                        Text(stringResource(R.string.remind_dialog_remove))
                    }
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("remind_cancel_button")
                ) {
                    Text("Cancel")
                }
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .widthIn(max = 420.dp)
            .testTag("sms_reminder_dialog")
    )

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = localMillisToUtcMidnight(customPickedMillis)
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingPickedDateUtcMillis = datePickerState.selectedDateMillis
                            ?: localMillisToUtcMidnight(customPickedMillis)
                        showDatePicker = false
                        showTimePicker = true
                    },
                    modifier = Modifier.testTag("remind_datepicker_confirm")
                ) {
                    Text("Next")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDatePicker = false },
                    modifier = Modifier.testTag("remind_datepicker_cancel")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .testTag("remind_date_picker_dialog")
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showTimePicker) {
        val initialCal = remember(customPickedMillis) {
            Calendar.getInstance().apply { timeInMillis = customPickedMillis }
        }
        val timePickerState = rememberTimePickerState(
            initialHour = initialCal.get(Calendar.HOUR_OF_DAY),
            initialMinute = initialCal.get(Calendar.MINUTE),
            is24Hour = false
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text("Select Reminder Time") },
            text = {
                TimePicker(state = timePickerState)
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val pickedMillis = combineUtcDateWithLocalTime(
                            utcDateMillis = pendingPickedDateUtcMillis,
                            hourOfDay = timePickerState.hour,
                            minute = timePickerState.minute
                        )
                        customPickedMillis = pickedMillis
                        usingPickedDateTime = true
                        selectedPreset = ReminderPresetChoice.CUSTOM
                        val diffMins = ((pickedMillis - System.currentTimeMillis()) / 60_000L)
                            .coerceIn(1L, MAX_CUSTOM_REMINDER_MINUTES)
                        customMinutesText = diffMins.toString()
                        validationError = null
                        showTimePicker = false
                    },
                    modifier = Modifier.testTag("remind_timepicker_confirm")
                ) {
                    Text("OK")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showTimePicker = false },
                    modifier = Modifier.testTag("remind_timepicker_cancel")
                ) {
                    Text("Cancel")
                }
            },
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .testTag("remind_time_picker_dialog")
        )
    }
}

internal fun localMillisToUtcMidnight(localMillis: Long): Long {
    val localCal = Calendar.getInstance().apply { timeInMillis = localMillis }
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(
            localCal.get(Calendar.YEAR),
            localCal.get(Calendar.MONTH),
            localCal.get(Calendar.DAY_OF_MONTH),
            0,
            0,
            0
        )
    }
    return utcCal.timeInMillis
}

internal fun combineUtcDateWithLocalTime(
    utcDateMillis: Long,
    hourOfDay: Int,
    minute: Int
): Long {
    val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        timeInMillis = utcDateMillis
    }
    val localCal = Calendar.getInstance().apply {
        clear()
        set(
            utcCal.get(Calendar.YEAR),
            utcCal.get(Calendar.MONTH),
            utcCal.get(Calendar.DAY_OF_MONTH),
            hourOfDay,
            minute,
            0
        )
        set(Calendar.MILLISECOND, 0)
    }
    return localCal.timeInMillis
}

@Composable
fun ThreadActiveRemindersBanner(
    reminders: List<SmsReminderEntity>,
    onJumpToMessage: (Long) -> Unit,
    onSnooze15m: (Long) -> Unit,
    onMarkDone: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    if (reminders.isEmpty()) return
    val primary = reminders.first()
    val now = System.currentTimeMillis()
    val isOverdue = primary.remindAtMillis <= now
    val timeText = SmsReminderScheduler.formatCompactPillTime(primary.remindAtMillis, now)
    val containerColor = if (isOverdue) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    }
    val contentColor = if (isOverdue) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    val borderColor = if (isOverdue) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    }

    Surface(
        onClick = { onJumpToMessage(primary.messageId) },
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("thread_active_reminders_banner")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(
                imageVector = if (isOverdue) Icons.Outlined.NotificationsActive else Icons.Outlined.Alarm,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                val extraSuffix = if (reminders.size > 1) " (+${reminders.size - 1} more)" else ""
                Text(
                    text = if (isOverdue) "Reminder Overdue$extraSuffix" else "Reminder • $timeText$extraSuffix",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = primary.noteText.ifBlank { primary.messageSnippet }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(
                onClick = { onSnooze15m(primary.id) },
                modifier = Modifier.testTag("thread_banner_snooze_${primary.id}")
            ) {
                Text("+15m", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
            IconButton(
                onClick = { onMarkDone(primary.id) },
                modifier = Modifier
                    .size(32.dp)
                    .testTag("thread_banner_done_${primary.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = "Mark reminder done",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
fun InAppDueReminderBanner(
    event: DueSmsReminderEvent,
    onOpenThread: () -> Unit,
    onSnooze15m: () -> Unit,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("in_app_due_reminder_banner")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsActive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Reminder: ${event.senderDisplay}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(28.dp)
                        .testTag("due_banner_dismiss")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Dismiss banner",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            val bodyLine = buildString {
                if (event.noteText.isNotBlank()) {
                    append(event.noteText)
                    if (event.messageSnippet.isNotBlank()) {
                        append(" — ")
                        append(event.messageSnippet)
                    }
                } else {
                    append(event.messageSnippet)
                }
            }
            if (bodyLine.isNotBlank()) {
                Text(
                    text = bodyLine,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onSnooze15m,
                    modifier = Modifier.testTag("due_banner_snooze_15m")
                ) {
                    Text("Snooze 15m")
                }
                TextButton(
                    onClick = onDone,
                    modifier = Modifier.testTag("due_banner_done")
                ) {
                    Text("Done")
                }
                TextButton(
                    onClick = onOpenThread,
                    modifier = Modifier.testTag("due_banner_open_thread")
                ) {
                    Text("Open Thread", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

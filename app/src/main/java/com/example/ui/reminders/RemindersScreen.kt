package com.example.ui.reminders

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Snooze
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.crypto.ReminderDestination
import com.example.data.db.SmsReminderEntity
import com.example.data.sms.SmsReminderScheduler
import com.example.ui.common.SmsReminderDialog
import com.example.ui.common.twoLineTopAppBarHeight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemindersScreen(
    reminders: List<SmsReminderEntity>,
    onBack: () -> Unit,
    onOpenThreadMessage: (threadKey: String, messageId: Long) -> Unit,
    onSnooze15m: (Long) -> Unit,
    onMarkDone: (Long) -> Unit,
    onRescheduleReminder: (reminder: SmsReminderEntity, remindAtMillis: Long, noteText: String) -> Unit,
    onDeleteReminder: (Long) -> Unit,
    reminderDestination: ReminderDestination = ReminderDestination.IN_APP,
    onUpdateReminderDestination: (ReminderDestination) -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var editingReminder by remember { mutableStateOf<SmsReminderEntity?>(null) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    expandedHeight = twoLineTopAppBarHeight(),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.testTag("reminders_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.reminders_title),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (reminders.isEmpty()) {
                                    "Offline SMS follow-up alerts"
                                } else {
                                    "${reminders.size} active reminder${if (reminders.size == 1) "" else "s"}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .testTag("reminders_screen")
    ) { innerPadding ->
        if (reminders.isEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp)
                    .testTag("reminders_empty_state")
            ) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(56.dp)
                )
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.reminders_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.reminders_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            // Flip the next pending reminder to "overdue" when it comes due while the screen stays open.
            // One finite wait per upcoming reminder; `now` never moves backwards, so this cannot spin.
            LaunchedEffect(reminders, now) {
                val current = System.currentTimeMillis()
                // `now` only advances when a reminder comes due; refresh it first (e.g. a reminder added later).
                val nextDue = if (current - now > 1_000L) {
                    now = current
                    null
                } else {
                    reminders.asSequence().map { it.remindAtMillis }.filter { it > now }.minOrNull()
                }
                if (nextDue != null) {
                    delay(nextDue - now)
                    now = maxOf(System.currentTimeMillis(), nextDue)
                }
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .background(MaterialTheme.colorScheme.background)
                    .testTag("reminders_list")
            ) {
                items(reminders, key = { it.id }) { reminder ->
                    val isOverdue = reminder.remindAtMillis <= now
                    ReminderCardItem(
                        reminder = reminder,
                        isOverdue = isOverdue,
                        onOpen = { onOpenThreadMessage(reminder.threadKey, reminder.messageId) },
                        onSnooze = {
                            onSnooze15m(reminder.id)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Snoozed for 15 minutes")
                            }
                        },
                        onEdit = { editingReminder = reminder },
                        onMoveToCalendar = {
                            val currentNow = System.currentTimeMillis()
                            val calendarStartMillis = if (reminder.remindAtMillis > currentNow) {
                                reminder.remindAtMillis
                            } else {
                                currentNow + 15L * 60L * 1000L
                            }
                            val title = SmsReminderScheduler.buildReminderSummaryLabel(
                                senderDisplay = reminder.senderDisplay,
                                messageSnippet = reminder.messageSnippet,
                                noteText = reminder.noteText
                            )
                            val desc = SmsReminderScheduler.buildCalendarDescription(
                                senderDisplay = reminder.senderDisplay,
                                messageSnippet = reminder.messageSnippet,
                                noteText = reminder.noteText
                            )
                            val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                                context = context,
                                title = title,
                                description = desc,
                                startMillis = calendarStartMillis
                            )
                            if (launched) {
                                onDeleteReminder(reminder.id)
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar("Moved reminder to Calendar")
                                }
                            } else {
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar("No calendar app available on this device.")
                                }
                            }
                        },
                        onDone = {
                            onMarkDone(reminder.id)
                            scope.launch {
                                snackbarHostState.currentSnackbarData?.dismiss()
                                snackbarHostState.showSnackbar("Reminder marked done")
                            }
                        }
                    )
                }
            }
        }
    }

    editingReminder?.let { target ->
        SmsReminderDialog(
            senderDisplay = target.senderDisplay,
            messagePreview = target.messageSnippet,
            existingReminder = target,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { editingReminder = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                editingReminder = null
                onRescheduleReminder(target, remindAtMillis, noteText)
                if (alsoSetClockAlarm) {
                    val alarmLabel = SmsReminderScheduler.buildReminderSummaryLabel(
                        senderDisplay = target.senderDisplay,
                        messageSnippet = target.messageSnippet,
                        noteText = noteText
                    )
                    val launched = SmsReminderScheduler.launchSystemClockAlarm(
                        context = context,
                        triggerAtMillis = remindAtMillis,
                        label = alarmLabel
                    )
                    if (!launched) {
                        scope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar("Reminder updated; no Clock app available")
                        }
                        return@SmsReminderDialog
                    }
                }
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(
                        "Updated for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                    )
                }
            },
            onRemove = {
                editingReminder = null
                onDeleteReminder(target.id)
                scope.launch {
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar("Reminder removed")
                }
            },
            onAddToCalendar = { remindAtMillis, noteText ->
                val title = SmsReminderScheduler.buildReminderSummaryLabel(
                    senderDisplay = target.senderDisplay,
                    messageSnippet = target.messageSnippet,
                    noteText = noteText
                )
                val desc = SmsReminderScheduler.buildCalendarDescription(
                    senderDisplay = target.senderDisplay,
                    messageSnippet = target.messageSnippet,
                    noteText = noteText
                )
                val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                    context = context,
                    title = title,
                    description = desc,
                    startMillis = remindAtMillis
                )
                if (launched) {
                    editingReminder = null
                    onDeleteReminder(target.id)
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        snackbarHostState.showSnackbar("Moved reminder to Calendar")
                    }
                }
                launched
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReminderCardItem(
    reminder: SmsReminderEntity,
    isOverdue: Boolean,
    onOpen: () -> Unit,
    onSnooze: () -> Unit,
    onEdit: () -> Unit,
    onMoveToCalendar: () -> Unit,
    onDone: () -> Unit
) {
    val badgeBg = if (isOverdue) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val badgeFg = if (isOverdue) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (isOverdue) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("reminder_card_${reminder.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = reminder.senderDisplay.ifBlank { reminder.threadKey },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = badgeBg,
                    contentColor = badgeFg,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(
                            imageVector = if (isOverdue) Icons.Outlined.NotificationsActive else Icons.Outlined.Alarm,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isOverdue) {
                                "Overdue"
                            } else {
                                SmsReminderScheduler.formatCompactPillTime(reminder.remindAtMillis)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            if (reminder.noteText.isNotBlank()) {
                Text(
                    text = reminder.noteText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (reminder.messageSnippet.isNotBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = reminder.messageSnippet,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                    )
                }
            }

            Text(
                text = SmsReminderScheduler.formatFullReminderTime(reminder.remindAtMillis),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val compactPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                TextButton(
                    onClick = onOpen,
                    contentPadding = compactPadding,
                    modifier = Modifier.testTag("reminder_open_${reminder.id}")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Open")
                }
                TextButton(
                    onClick = onSnooze,
                    contentPadding = compactPadding,
                    modifier = Modifier.testTag("reminder_snooze_${reminder.id}")
                ) {
                    Icon(Icons.Outlined.Snooze, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("+15m")
                }
                TextButton(
                    onClick = onEdit,
                    contentPadding = compactPadding,
                    modifier = Modifier.testTag("reminder_edit_${reminder.id}")
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(
                    onClick = onMoveToCalendar,
                    contentPadding = compactPadding,
                    modifier = Modifier.testTag("reminder_calendar_${reminder.id}")
                ) {
                    Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Calendar")
                }
                TextButton(
                    onClick = onDone,
                    contentPadding = compactPadding,
                    modifier = Modifier.testTag("reminder_done_${reminder.id}")
                ) {
                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Done")
                }
            }
        }
    }
}

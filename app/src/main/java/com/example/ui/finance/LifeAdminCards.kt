package com.example.ui.finance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.EventRepeat
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.SupportAgent
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.SmsMessageEntity
import com.example.domain.finance.GasBookingStage
import com.example.domain.finance.GasCylinderStatus
import com.example.domain.finance.LifeAdminEngine
import com.example.domain.finance.RenewalItem
import com.example.domain.finance.ReturnWindowItem

/** What a "Remind" tap on a life-admin row asks for: the SMS, a title, a note and a suggested time. */
data class LifeAdminReminderRequest(
    val message: SmsMessageEntity,
    val title: String,
    val note: String,
    val suggestedRemindAtMillis: Long?
)

private const val DAY_MILLIS = 24L * 60L * 60L * 1000L
private const val RENEWAL_REMIND_DAYS_BEFORE = 2L
private const val RETURN_REMIND_DAYS_BEFORE = 1L

/** Renewals & expiries plus return windows, each with a one-tap reminder (2 days / 1 day before). */
@Composable
fun RenewalsAndReturnsCard(
    renewals: List<RenewalItem>,
    returnWindows: List<ReturnWindowItem>,
    onOpenMessage: (SmsMessageEntity) -> Unit,
    onRemind: (LifeAdminReminderRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    LifeAdminCardShell(
        title = "Renewals & returns",
        subtitle = "Plans, DTH, FASTag and policies that run out, and orders you can still return",
        icon = { Icon(Icons.Outlined.EventRepeat, contentDescription = null, modifier = Modifier.size(20.dp)) },
        modifier = modifier.testTag("money_renewals_card")
    ) {
        renewals.forEachIndexed { index, item ->
            LifeAdminRow(
                title = if (item.senderTitle.equals(item.kind.label, ignoreCase = true)) item.kind.label
                else "${item.kind.label} • ${item.senderTitle}",
                detail = item.detail,
                onOpen = { onOpenMessage(item.sourceMessage) },
                onRemind = {
                    onRemind(
                        LifeAdminReminderRequest(
                            message = item.sourceMessage,
                            title = item.senderTitle,
                            note = "Renew ${item.kind.label.lowercase()} (${item.senderTitle})",
                            suggestedRemindAtMillis = item.dueMillis?.let { morningOf(it - RENEWAL_REMIND_DAYS_BEFORE * DAY_MILLIS) }
                        )
                    )
                },
                testTag = "money_renewal_row_$index"
            )
        }
        returnWindows.forEachIndexed { index, item ->
            val closes = LifeAdminEngine.formatShortDate(item.closesMillis)
            LifeAdminRow(
                title = "Return • ${item.merchant}",
                detail = if (item.isEstimated) "Usually returnable till $closes" else "Returnable till $closes",
                onOpen = { onOpenMessage(item.sourceMessage) },
                onRemind = {
                    onRemind(
                        LifeAdminReminderRequest(
                            message = item.sourceMessage,
                            title = item.merchant,
                            note = "Return window for ${item.merchant} order closes $closes",
                            suggestedRemindAtMillis = morningOf(item.closesMillis - RETURN_REMIND_DAYS_BEFORE * DAY_MILLIS)
                        )
                    )
                },
                testTag = "money_return_row_$index"
            )
        }
    }
}

/** LPG cylinder: booked / delivered, booking number to copy, and the usual rebook date. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GasCylinderCard(
    status: GasCylinderStatus,
    onOpenMessage: (SmsMessageEntity) -> Unit,
    onCopyBookingNumber: (String) -> Unit,
    onRemind: (LifeAdminReminderRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val stageText = when (status.stage) {
        GasBookingStage.BOOKED -> "Booked ${LifeAdminEngine.formatShortDate(status.lastEventMillis)}, waiting for delivery"
        GasBookingStage.DELIVERED -> "Delivered ${LifeAdminEngine.formatShortDate(status.lastEventMillis)}"
    }
    LifeAdminCardShell(
        title = "Gas cylinder • ${status.provider}",
        subtitle = stageText,
        icon = { Icon(Icons.Outlined.LocalFireDepartment, contentDescription = null, modifier = Modifier.size(20.dp)) },
        modifier = modifier.testTag("money_gas_card")
    ) {
        status.nextRebookMillis?.let { next ->
            Text(
                text = "You usually rebook around ${LifeAdminEngine.formatShortDate(next)}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("money_gas_next_rebook")
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            status.bookingNumber?.let { number ->
                TextButton(
                    onClick = { onCopyBookingNumber(number) },
                    modifier = Modifier.testTag("money_gas_copy_booking")
                ) { Text("Copy no. $number", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            TextButton(onClick = { onOpenMessage(status.sourceMessage) }) { Text("Open", maxLines = 1, softWrap = false) }
            if (status.nextRebookMillis != null) {
                TextButton(
                    onClick = {
                        onRemind(
                            LifeAdminReminderRequest(
                                message = status.sourceMessage,
                                title = status.provider,
                                note = "Book ${status.provider} cylinder",
                                suggestedRemindAtMillis = morningOf(status.nextRebookMillis - 3 * DAY_MILLIS)
                            )
                        )
                    },
                    modifier = Modifier.testTag("money_gas_remind")
                ) { Text("Remind", maxLines = 1, softWrap = false) }
            }
        }
    }
}

@Composable
private fun LifeAdminCardShell(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                icon()
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            content()
        }
    }
}

@Composable
private fun LifeAdminRow(
    title: String,
    detail: String,
    onOpen: () -> Unit,
    onRemind: () -> Unit,
    testTag: String
) {
    val texts: @Composable (Modifier) -> Unit = { textModifier ->
        Column(modifier = textModifier) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
    val buttons: @Composable () -> Unit = {
        TextButton(onClick = onOpen) { Text("Open", maxLines = 1, softWrap = false) }
        TextButton(onClick = onRemind, modifier = Modifier.testTag("${testTag}_remind")) {
            Text("Remind", maxLines = 1, softWrap = false)
        }
    }
    // Large text: the buttons go under the title instead of squeezing it into a sliver.
    if (LocalDensity.current.fontScale > LARGE_FONT_SCALE) {
        Column(modifier = Modifier.fillMaxWidth().testTag(testTag)) {
            texts(Modifier.fillMaxWidth())
            Row { buttons() }
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        ) {
            texts(Modifier.weight(1f))
            buttons()
        }
    }
}

private const val LARGE_FONT_SCALE = 1.15f

/** 9 AM on the day of [millis] (a reminder at a sensible hour), never in the past. */
private fun morningOf(millis: Long): Long {
    val cal = java.util.Calendar.getInstance().apply {
        timeInMillis = millis
        set(java.util.Calendar.HOUR_OF_DAY, 9)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis.coerceAtLeast(System.currentTimeMillis() + 60L * 60L * 1000L)
}

/** Complaints, tickets and service requests in one list, with a follow-up nudge after 7 quiet days. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComplaintsCard(
    complaints: List<com.example.domain.finance.ComplaintTicket>,
    nowMillis: Long,
    onOpenMessage: (SmsMessageEntity) -> Unit,
    onCopyNumber: (String) -> Unit,
    onRemind: (LifeAdminReminderRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    LifeAdminCardShell(
        title = "Complaints & tickets",
        subtitle = "Complaint, ticket and service-request numbers from your bank, telecom and utility SMS",
        icon = { Icon(Icons.Outlined.SupportAgent, contentDescription = null, modifier = Modifier.size(20.dp)) },
        modifier = modifier.testTag("money_complaints_card")
    ) {
        complaints.forEachIndexed { index, ticket ->
            val status = when {
                ticket.isResolved -> "Resolved ${LifeAdminEngine.formatShortDate(ticket.lastUpdateMillis)}"
                ticket.needsFollowUp(nowMillis) -> {
                    val days = ((nowMillis - ticket.lastUpdateMillis) / DAY_MILLIS).toInt()
                    "No update for $days days • follow up"
                }
                else -> "Opened ${LifeAdminEngine.formatShortDate(ticket.openedMillis)} • " +
                    "last update ${LifeAdminEngine.formatShortDate(ticket.lastUpdateMillis)}"
            }
            Column(modifier = Modifier.testTag("money_complaint_row_$index")) {
                Text(
                    text = "${ticket.senderTitle} • ${ticket.number}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ticket.needsFollowUp(nowMillis)) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { onCopyNumber(ticket.number) },
                        modifier = Modifier.testTag("money_complaint_copy_$index")
                    ) { Text("Copy no.", maxLines = 1, softWrap = false) }
                    TextButton(onClick = { onOpenMessage(ticket.latestMessage) }) { Text("Open", maxLines = 1, softWrap = false) }
                    if (!ticket.isResolved) {
                        TextButton(
                            onClick = {
                                onRemind(
                                    LifeAdminReminderRequest(
                                        message = ticket.latestMessage,
                                        title = ticket.senderTitle,
                                        note = "Follow up on complaint ${ticket.number} (${ticket.senderTitle})",
                                        suggestedRemindAtMillis = null
                                    )
                                )
                            },
                            modifier = Modifier.testTag("money_complaint_remind_$index")
                        ) { Text("Remind", maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}

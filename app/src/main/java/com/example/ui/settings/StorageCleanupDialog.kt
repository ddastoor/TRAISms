package com.example.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.sms.STORAGE_OTP_AGE_DAYS
import com.example.data.sms.STORAGE_PROMO_AGE_DAYS
import com.example.data.sms.StorageCleanupSummary
import com.example.data.sms.formatStorageSize
import com.example.ui.common.FullWidthAlertDialog

/**
 * "Free up space": old promotions and old OTPs can be moved to Trash in one tap (restorable from Trash until it is
 * emptied); the conversations with the largest photos and files are listed so the user can open and tidy them.
 * Starred, archived and locked messages are never offered.
 */
@Composable
fun StorageCleanupDialog(
    summary: StorageCleanupSummary?,
    onDismiss: () -> Unit,
    onTrashOldPromotions: () -> Unit,
    onTrashOldOtps: () -> Unit,
    onOpenConversation: (String) -> Unit
) {
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Free up space") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState())
                    .testTag("storage_cleanup_dialog")
            ) {
                if (summary == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.padding(end = 12.dp))
                        Text("Checking your messages…")
                    }
                    return@Column
                }
                if (summary.isEmpty) {
                    Text(
                        text = "Nothing to clean up right now.",
                        modifier = Modifier.testTag("storage_cleanup_empty")
                    )
                    return@Column
                }
                CleanupRow(
                    title = "Promotions older than $STORAGE_PROMO_AGE_DAYS days",
                    detail = "${summary.oldPromotionalCount} messages",
                    actionLabel = "Move to Trash",
                    enabled = summary.oldPromotionalCount > 0,
                    onAction = onTrashOldPromotions,
                    testTag = "storage_cleanup_promos"
                )
                CleanupRow(
                    title = "OTPs older than $STORAGE_OTP_AGE_DAYS days",
                    detail = "${summary.oldOtpCount} messages",
                    actionLabel = "Move to Trash",
                    enabled = summary.oldOtpCount > 0,
                    onAction = onTrashOldOtps,
                    testTag = "storage_cleanup_otps"
                )
                if (summary.heavyConversations.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = "Largest photos & files",
                        style = MaterialTheme.typography.titleSmall
                    )
                    summary.heavyConversations.forEachIndexed { index, convo ->
                        CleanupRow(
                            title = convo.title,
                            detail = "${formatStorageSize(convo.attachmentBytes)} • ${convo.attachmentCount} files",
                            actionLabel = "Open",
                            enabled = true,
                            onAction = { onOpenConversation(convo.threadKey) },
                            testTag = "storage_cleanup_heavy_$index"
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Moved messages stay in Trash, where you can restore them. Starred, archived and locked messages are never included.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("storage_cleanup_done")) { Text("Done") }
        }
    )
}

@Composable
private fun CleanupRow(
    title: String,
    detail: String,
    actionLabel: String,
    enabled: Boolean,
    onAction: () -> Unit,
    testTag: String
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(modifier = Modifier.weight(1f)) {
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        TextButton(
            onClick = onAction,
            enabled = enabled,
            modifier = Modifier.testTag("${testTag}_action")
        ) {
            Text(actionLabel, maxLines = 1, softWrap = false)
        }
    }
}

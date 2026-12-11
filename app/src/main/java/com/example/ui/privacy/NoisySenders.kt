package com.example.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A promotional sender ranked by how many messages it sent in the last 30 days. */
data class NoisySender(
    val threadKey: String,
    val rawAddress: String,
    val title: String,
    val messageCount: Int,
    val isMuted: Boolean,
    /** What an auto-trash rule matches on (the sender's brand part, e.g. "offers" for VM-OFFERS-P). */
    val ruleSenderTerm: String
)

enum class NoisySenderAction { BLOCK, MUTE, AUTO_TRASH }

/** Noisiest senders this month with one-tap Block, Mute and Auto-trash. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoisySendersList(
    senders: List<NoisySender>,
    onAction: (NoisySender, NoisySenderAction) -> Unit,
    modifier: Modifier = Modifier
) {
    if (senders.isEmpty()) {
        Box(contentAlignment = Alignment.Center, modifier = modifier.fillMaxSize().padding(24.dp)) {
            Text(
                text = "No noisy senders in the last 30 days.",
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("noisy_senders_empty")
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("noisy_senders_list")
    ) {
        item {
            Text(
                text = "Senders who sent you the most promotions in the last 30 days.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        itemsIndexed(senders, key = { _, s -> s.threadKey }) { index, sender ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("noisy_sender_row_$index")
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(
                        text = sender.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${sender.rawAddress} • ${sender.messageCount} promotions",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onAction(sender, NoisySenderAction.BLOCK) },
                            modifier = Modifier.testTag("noisy_sender_block_$index")
                        ) { Text("Block", maxLines = 1) }
                        if (!sender.isMuted) {
                            OutlinedButton(
                                onClick = { onAction(sender, NoisySenderAction.MUTE) },
                                modifier = Modifier.testTag("noisy_sender_mute_$index")
                            ) { Text("Mute", maxLines = 1) }
                        }
                        OutlinedButton(
                            onClick = { onAction(sender, NoisySenderAction.AUTO_TRASH) },
                            modifier = Modifier.testTag("noisy_sender_autotrash_$index")
                        ) { Text("Auto-trash", maxLines = 1) }
                    }
                }
            }
        }
    }
}

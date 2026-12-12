package com.example.ui.recovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.crypto.DatabaseKeyFailure
import com.example.ui.common.FullWidthAlertDialog

/**
 * Shown instead of the inbox when MySms can't unlock its encrypted database (see VaultRecovery): rather than
 * crashing at every launch, it explains what happened and offers to try again or to start fresh. Starting fresh is
 * confirmed here and then with the phone's screen lock by the activity.
 */
@Composable
fun VaultRecoveryScreen(
    failure: DatabaseKeyFailure,
    stillLocked: Boolean,
    asksForScreenLock: Boolean,
    onTryAgain: () -> Unit,
    onStartFresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier
            .fillMaxSize()
            .testTag("vault_recovery_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp)
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.widthIn(max = 560.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = "MySms can't unlock its messages",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = when (failure) {
                        DatabaseKeyFailure.KEYSTORE ->
                            "Android's secure key storage on this phone no longer has the key that unlocks MySms' " +
                                "encrypted copy of your messages. This is rare: it can happen after a system update " +
                                "or a problem with the phone's secure storage."
                        DatabaseKeyFailure.KEY_FILE ->
                            "The key file that unlocks MySms' encrypted copy of your messages is missing or " +
                                "damaged, so that copy can't be opened."
                    },
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = "Your texts are safe: they're still in your phone's own SMS storage. MySms only keeps " +
                        "its own encrypted copy.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (stillLocked) {
                    Text(
                        text = "Still locked. If restarting the phone doesn't help, start fresh.",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("vault_recovery_still_locked")
                    )
                }
                Button(
                    onClick = onTryAgain,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("vault_recovery_try_again")
                ) {
                    Text("Try again")
                }
                OutlinedButton(
                    onClick = { confirming = true },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("vault_recovery_start_fresh")
                ) {
                    Text("Start fresh…")
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Starting fresh rebuilds MySms from your phone's SMS storage:",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        RecoveryPoint("Your texts come back: MySms reads them from the phone again.")
                        RecoveryPoint(lostItems(failure))
                        RecoveryPoint(
                            "Have a .trai backup? After starting fresh, open Backup › Restore from Backup and enter " +
                                "its passphrase to bring those back."
                        )
                    }
                }
            }
        }
    }

    if (confirming) {
        FullWidthAlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Start fresh?") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "MySms deletes its locked copy and rebuilds it from your phone's SMS storage. " +
                            lostItems(failure) + if (asksForScreenLock) " You'll be asked for your screen lock first." else ""
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onStartFresh()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("vault_recovery_confirm_start_fresh")
                ) {
                    Text("Start fresh")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) {
                    Text("Cancel")
                }
            },
            modifier = Modifier.testTag("vault_recovery_confirm_dialog")
        )
    }
}

private fun lostItems(failure: DatabaseKeyFailure): String =
    "What only MySms kept is lost: stars, notes, reminders, rules, locked chats, nicknames and the categories you " +
        "chose" + if (failure == DatabaseKeyFailure.KEYSTORE) ", and your MySms settings." else "."

@Composable
private fun RecoveryPoint(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•", style = MaterialTheme.typography.bodyMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

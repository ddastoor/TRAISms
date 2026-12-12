package com.example.ui.privacy

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.ChatLockPinEngine
import com.example.domain.classifier.BrandThreadMerger
import com.example.ui.common.FullWidthAlertDialog

/**
 * Prompts the user to verify their Custom 4-6 digit Conversation Lock PIN (with an optional
 * Biometric shortcut when enabled and available on device).
 */
@Composable
fun ChatLockPinVerifyDialog(
    title: String,
    subtitle: String,
    allowBiometricShortcut: Boolean,
    canUseBiometric: Boolean,
    onVerifyPin: (String) -> Boolean,
    onRequestBiometricShortcut: () -> Unit,
    onVerified: () -> Unit,
    onDismiss: () -> Unit,
    lockoutRemainingMillis: () -> Long = { 0L }
) {
    var pinInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val currentOnRequestBiometric by rememberUpdatedState(onRequestBiometricShortcut)

    LaunchedEffect(allowBiometricShortcut, canUseBiometric) {
        if (allowBiometricShortcut && canUseBiometric) {
            currentOnRequestBiometric()
        }
    }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = pinInput,
                    onValueChange = { raw ->
                        val digits = raw.filter { it in '0'..'9' }.take(ChatLockPinEngine.MAX_PIN_LENGTH)
                        pinInput = digits
                        errorMessage = null
                    },
                    label = { Text("4–6 digit Lock PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { msg ->
                        { Text(text = msg, color = MaterialTheme.colorScheme.error) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_lock_pin_verify_input")
                )
                if (allowBiometricShortcut && canUseBiometric) {
                    OutlinedButton(
                        onClick = onRequestBiometricShortcut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_lock_use_biometric_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fingerprint,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Use Biometric")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val waitMillis = lockoutRemainingMillis()
                    if (waitMillis > 0L) {
                        errorMessage = lockoutMessage(waitMillis)
                        pinInput = ""
                    } else if (!ChatLockPinEngine.isValidPinFormat(pinInput)) {
                        errorMessage = "Enter a 4–6 digit numeric PIN"
                    } else if (onVerifyPin(pinInput)) {
                        onVerified()
                    } else {
                        errorMessage = "Incorrect PIN. Try again."
                        pinInput = ""
                    }
                },
                enabled = pinInput.length >= ChatLockPinEngine.MIN_PIN_LENGTH,
                modifier = Modifier.testTag("chat_lock_pin_verify_confirm")
            ) {
                Text("Unlock")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("chat_lock_pin_verify_cancel")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier.testTag("chat_lock_pin_verify_dialog")
    )
}

/**
 * Lets the user choose between locking a conversation in-place in its Inbox tab
 * (`ChatLockMode.IN_INBOX`) or hiding it completely in Locked Vault (`ChatLockMode.HIDDEN_VAULT`).
 */
@Composable
fun LockConversationModeDialog(
    conversationTitle: String,
    threadKey: String,
    onSelectMode: (ChatLockMode) -> Unit,
    onDismiss: () -> Unit
) {
    val mergedSpec = remember(threadKey) { BrandThreadMerger.parseMergedBrandThreadKey(threadKey) }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Lock \"$conversationTitle\"",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                if (mergedSpec != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Brand Lock (${mergedSpec.category.title}): locks all ${mergedSpec.brandToken} IDs in ${mergedSpec.category.title} and auto-locks future carrier IDs in this tab only.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectMode(ChatLockMode.IN_INBOX) }
                        .testTag("lock_mode_in_inbox_option")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Lock in Inbox",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Stays in its tab with a lock badge and hidden preview. Prompts Biometric or PIN on tap.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelectMode(ChatLockMode.HIDDEN_VAULT) }
                        .testTag("lock_mode_hidden_vault_option")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.VisibilityOff,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Hide in Vault",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Completely invisible in Inbox. Open anytime from ⋮ → Locked Vault.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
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
                modifier = Modifier.testTag("lock_mode_dialog_cancel")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier.testTag("lock_conversation_mode_dialog")
    )
}

/**
 * Settings dialog for configuring, changing, removing, or offline-resetting the optional
 * 4-6 digit Custom Conversation Lock PIN.
 */
@Composable
fun ManageChatLockPinDialog(
    hasCustomPin: Boolean,
    allowBiometric: Boolean,
    isDeviceSecure: Boolean,
    onVerifyCurrentPin: (String) -> Boolean,
    onSaveNewPin: (String) -> Unit,
    onClearCustomPin: () -> Unit,
    onToggleAllowBiometric: (Boolean) -> Unit,
    onRequestDeviceLockReset: (onVerified: () -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onRequestDeviceLockForNewPin: ((onVerified: () -> Unit) -> Unit)? = null,
    lockoutRemainingMillis: () -> Long = { 0L }
) {
    var currentPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Pin,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = if (hasCustomPin) "Manage Lock PIN" else "Set Conversation Lock PIN",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = if (hasCustomPin) {
                        "Your custom 4–6 digit PIN is active for locked conversations (salted PBKDF2 hash stored in encrypted storage)."
                    } else {
                        "Optional: set a separate 4–6 digit PIN for locked conversations instead of your phone unlock PIN. Biometric shortcut stays available."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Allow Biometric shortcut",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Use fingerprint/face alongside your Lock PIN",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = allowBiometric,
                        onCheckedChange = { enable ->
                            // Re-enabling the biometric shortcut weakens the Lock PIN (any enrolled fingerprint opens
                            // locked chats), so it needs the current PIN just like changing the PIN does.
                            if (enable && hasCustomPin && !onVerifyCurrentPin(currentPin)) {
                                errorMessage = "Enter your current Lock PIN below to turn on the biometric shortcut."
                            } else {
                                errorMessage = null
                                onToggleAllowBiometric(enable)
                            }
                        },
                        modifier = Modifier.testTag("settings_chat_lock_biometric_toggle")
                    )
                }

                HorizontalDivider()

                if (hasCustomPin) {
                    OutlinedTextField(
                        value = currentPin,
                        onValueChange = { raw ->
                            currentPin = raw.filter { it in '0'..'9' }.take(ChatLockPinEngine.MAX_PIN_LENGTH)
                            errorMessage = null
                        },
                        label = { Text("Current Lock PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_lock_current_pin_input")
                    )
                }

                OutlinedTextField(
                    value = newPin,
                    onValueChange = { raw ->
                        newPin = raw.filter { it in '0'..'9' }.take(ChatLockPinEngine.MAX_PIN_LENGTH)
                        errorMessage = null
                    },
                    label = { Text(if (hasCustomPin) "New Lock PIN (4–6 digits)" else "Lock PIN (4–6 digits)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_lock_new_pin_input")
                )

                OutlinedTextField(
                    value = confirmPin,
                    onValueChange = { raw ->
                        confirmPin = raw.filter { it in '0'..'9' }.take(ChatLockPinEngine.MAX_PIN_LENGTH)
                        errorMessage = null
                    },
                    label = { Text("Confirm Lock PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_lock_confirm_pin_input")
                )

                if (errorMessage != null) {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                if (hasCustomPin) {
                    Spacer(modifier = Modifier.height(2.dp))
                    OutlinedButton(
                        onClick = {
                            if (!onVerifyCurrentPin(currentPin)) {
                                errorMessage = "Enter your current Lock PIN to remove it."
                            } else {
                                onClearCustomPin()
                                onDismiss()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chat_lock_remove_pin_button")
                    ) {
                        Text("Remove Custom PIN (Use Device Lock)")
                    }
                    if (isDeviceSecure) {
                        TextButton(
                            onClick = {
                                onRequestDeviceLockReset {
                                    onClearCustomPin()
                                    onDismiss()
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("chat_lock_reset_via_device_lock_button")
                        ) {
                            Text("Forgot PIN? Reset via Device Lock")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val waitMillis = if (hasCustomPin) lockoutRemainingMillis() else 0L
                    if (waitMillis > 0L) {
                        errorMessage = lockoutMessage(waitMillis)
                    } else if (hasCustomPin && !onVerifyCurrentPin(currentPin)) {
                        errorMessage = "Current PIN is incorrect."
                    } else if (!ChatLockPinEngine.isValidPinFormat(newPin)) {
                        errorMessage = "PIN must be 4–6 numeric digits."
                    } else if (newPin != confirmPin) {
                        errorMessage = "PINs do not match."
                    } else {
                        val pinToSave = newPin
                        val saveAndClose = {
                            onSaveNewPin(pinToSave)
                            onDismiss()
                        }
                        val requestDeviceLock = onRequestDeviceLockForNewPin
                        if (!hasCustomPin && isDeviceSecure && requestDeviceLock != null) {
                            // The first custom PIN replaces device-lock protection for locked chats and the vault,
                            // so whoever sets it must prove they own the device first.
                            // Stays visible only if the device-lock prompt is cancelled (on success the dialog closes).
                            errorMessage = "Confirm your screen lock to set a Lock PIN."
                            requestDeviceLock { saveAndClose() }
                        } else {
                            saveAndClose()
                        }
                    }
                },
                enabled = newPin.length >= ChatLockPinEngine.MIN_PIN_LENGTH &&
                    confirmPin.length >= ChatLockPinEngine.MIN_PIN_LENGTH,
                modifier = Modifier.testTag("chat_lock_save_pin_button")
            ) {
                Text(if (hasCustomPin) "Update PIN" else "Save PIN")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("chat_lock_manage_pin_cancel")
            ) {
                Text("Close")
            }
        },
        modifier = Modifier.testTag("manage_chat_lock_pin_dialog")
    )
}

private fun lockoutMessage(waitMillis: Long): String {
    val totalSeconds = ((waitMillis + 999L) / 1000L).coerceAtLeast(1L)
    val wait = if (totalSeconds < 60L) "${totalSeconds}s" else "${(totalSeconds + 59L) / 60L} min"
    return "Too many wrong PINs. Try again in $wait."
}

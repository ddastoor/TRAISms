package com.example.ui.settings

import android.Manifest
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoDelete
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Feedback
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Pin
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Quickreply
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.R
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupSchedule
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.ReminderDestination
import com.example.data.crypto.SmsFontSize
import com.example.data.db.SmsCategory
import com.example.data.sms.BatteryOptimizationHelper
import com.example.data.sms.BatteryOptimizationStatus
import com.example.data.sms.StorageCleanupSummary
import com.example.data.sms.SystemSmsHelper
import com.example.domain.FeedbackHelper
import com.example.domain.security.PrivacyAndFocusPolicy
import com.example.tile.AddTileRequestOutcome
import com.example.tile.QuickSettingsTileUpdater
import com.example.ui.common.AutoShrinkText
import com.example.ui.common.FeedbackAndGitHubDialog
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.common.GlobalDeleteAllMessagesDialog
import com.example.ui.onboarding.RestrictedSettingsGuidanceCard
import com.example.ui.privacy.ManageChatLockPinDialog
import com.example.ui.theme.EmeraldTertiary
import com.example.ui.theme.EmeraldTertiaryContainer
import com.example.ui.theme.smsMessageBodyStyle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    isDefaultSmsApp: Boolean,
    detectedRegionLabel: String,
    totalMessageCount: Int,
    systemSmsHelper: SystemSmsHelper,
    onRefreshRoleStatus: () -> Unit,
    onUpdatePromoAutoDelete: (Int) -> Unit,
    onUpdateLeftSwipeAction: (LeftSwipeAction) -> Unit,
    onUpdateRightSwipeAction: (LeftSwipeAction) -> Unit = {},
    onUpdateUnarchiveOnNewSms: (Boolean) -> Unit,
    onUpdateRegionOverride: (String) -> Unit,
    onUpdateBackupSchedule: (BackupSchedule, Int) -> Unit,
    onNavigateToBackupTab: () -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onToggleMoneyBillsLock: (Boolean) -> Unit = {},
    onUpdateReminderDestination: (ReminderDestination) -> Unit = {},
    onToggleBlockScreenshots: (Boolean) -> Unit = {},
    onRerunCategorization: ((Int) -> Unit) -> Unit,
    onDeleteAllMessagesInApp: () -> Unit,
    onUpdateSmsFontSize: (SmsFontSize) -> Unit = {},
    onUpdateSmsFontBold: (Boolean) -> Unit = {},
    onUpdateOtpAutoDelete: (Int) -> Unit = {},
    onUpdateRcsChatsEnabled: (Boolean) -> Unit = {},
    onUpdateAutoDownloadMms: (Boolean) -> Unit = {},
    onUpdateSendReadReceipts: (Boolean) -> Unit = {},
    onUpdateMergeBrandThreads: (Boolean) -> Unit = {},
    onUpdateSenderBuzzCooldown: (Boolean) -> Unit = {},
    onUpdateDuplicateSmsCollapse: (Boolean) -> Unit = {},
    themeMode: AppThemeMode = settings.themeMode,
    onUpdateThemeMode: (AppThemeMode) -> Unit = {},
    onUpdateSectionAutoDelete: (SmsCategory?, Int) -> Unit = { category, days ->
        when (category) {
            null -> {
                onUpdatePromoAutoDelete(days)
                onUpdateOtpAutoDelete(days)
            }
            SmsCategory.PROMOTIONAL -> onUpdatePromoAutoDelete(days)
            SmsCategory.OTP -> onUpdateOtpAutoDelete(days)
            else -> Unit
        }
    },
    onUpdateTrashAutoDelete: (Int) -> Unit = {},
    onUpdateMarkOtpReadOnCopy: (Boolean) -> Unit = {},
    onUpdateAutoClearOtpClipboard: (Boolean) -> Unit = {},
    onUpdateAutoMarkMutedRead: (Boolean) -> Unit = {},
    onUpdateNotificationSwipeMarksRead: (Boolean) -> Unit = {},
    onUpdateDeliveryDayCard: (Boolean) -> Unit = {},
    onUpdateTravelDayCard: (Boolean) -> Unit = {},
    onUpdateUndoSend: (Boolean) -> Unit = {},
    onUpdateBirthdayWishes: (Boolean) -> Unit = {},
    onUpdateAlsoBlockCalls: (Boolean) -> Unit = {},
    storageCleanupSummary: StorageCleanupSummary? = null,
    onRequestStorageCleanupSummary: () -> Unit = {},
    onTrashOldPromotions: () -> Unit = {},
    onTrashOldOtps: () -> Unit = {},
    onOpenConversation: (String) -> Unit = {},
    onAddQuickReplyTemplate: (String) -> Unit = {},
    onUpdateQuickReplyTemplate: (Int, String) -> Unit = { _, _ -> },
    onMoveQuickReplyTemplateUp: (Int) -> Unit = {},
    onDeleteQuickReplyTemplate: (Int) -> Unit = {},
    onResetQuickReplyTemplates: () -> Unit = {},
    lockedThreadCount: Int = 0,
    blockedSenderCount: Int = 0,
    vipSenderCount: Int = 0,
    onOpenLockedVault: () -> Unit = {},
    onOpenBlockedAndSpam: () -> Unit = {},
    onToggleManualQuietMode: (Boolean) -> Unit = {},
    onUpdateQuietHours: (enabled: Boolean, startHour: Int, startMinute: Int, endHour: Int, endMinute: Int) -> Unit = { _, _, _, _, _ -> },
    onUpdateQuietHoursAllowOtp: (Boolean) -> Unit = {},
    onVerifyChatLockPin: (String) -> Boolean = { false },
    onSaveChatLockPin: (String) -> Unit = {},
    onClearChatLockPin: () -> Unit = {},
    onToggleChatLockAllowBiometric: (Boolean) -> Unit = {},
    onRequestDeviceLockResetForChatPin: (onVerified: () -> Unit) -> Unit = {},
    onRequestDeviceLockForNewChatPin: ((onVerified: () -> Unit) -> Unit)? = null,
    chatLockPinLockoutRemainingMillis: () -> Long = { 0L },
    onUpdateAppLockGraceMinutes: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var showStorageCleanup by remember { mutableStateOf(false) }
    var showGlobalDeleteDialog by remember { mutableStateOf(false) }
    var showManageChatLockPinDialog by remember { mutableStateOf(false) }
    var showFeedbackDialog by remember { mutableStateOf(false) }
    var newQuickReplyDraft by rememberSaveable { mutableStateOf("") }
    var editingQuickReplyIndex by remember { mutableStateOf<Int?>(null) }
    var editingQuickReplyText by remember { mutableStateOf("") }
    var customBackupDaysDraft by rememberSaveable(settings.customBackupDays) {
        mutableStateOf(settings.customBackupDays.toString())
    }

    var showRestrictedSettingsGuide by rememberSaveable {
        mutableStateOf(systemSmsHelper.isSmsRoleRestricted())
    }
    var batteryOptStatus by remember(context) {
        mutableStateOf(BatteryOptimizationHelper.getStatus(context))
    }
    var isDeviceSecure by remember(context) {
        mutableStateOf(context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryOptStatus = BatteryOptimizationHelper.getStatus(context)
        isDeviceSecure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
    }

    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshRoleStatus()
    }

    val defaultRoleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = systemSmsHelper.isDefaultSmsApp()
        showRestrictedSettingsGuide = !granted
        if (granted) {
            val perms = buildList {
                if (!systemSmsHelper.hasContactsPermission()) {
                    add(Manifest.permission.READ_CONTACTS)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !systemSmsHelper.hasPostNotificationsPermission()
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            if (perms.isNotEmpty()) {
                permissionsLauncher.launch(perms)
            } else {
                onRefreshRoleStatus()
            }
        } else {
            onRefreshRoleStatus()
        }
    }

    val autoDeletePresets = listOf(
        0 to "Off",
        1 to "1 day",
        3 to "3 days",
        7 to "7 days",
        15 to "15 days",
        30 to "30 days",
        90 to "90 days"
    )
    var selectedAutoDeleteScope by rememberSaveable { mutableStateOf("ALL") }
    var pendingAutoDeleteChange by remember { mutableStateOf<PendingAutoDeleteChange?>(null) }
    fun applySectionAutoDelete(category: SmsCategory?, days: Int, label: String) {
        onUpdateSectionAutoDelete(category, days)
        val targetLabel = category?.title ?: "All sections"
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                if (days == 0) "$targetLabel auto-delete disabled"
                else "$targetLabel messages older than $label will auto-delete"
            )
        }
    }
    pendingAutoDeleteChange?.let { change ->
        FullWidthAlertDialog(
            onDismissRequest = { pendingAutoDeleteChange = null },
            title = { Text("Delete old messages for good?") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "${change.category?.let { "${it.title} messages" } ?: "Messages in every section, including your personal chats,"} " +
                            "older than ${change.label} will be permanently deleted from MySms and from your phone's SMS " +
                            "store, now and every day from now on. They don't go to Trash. Starred, archived and locked " +
                            "messages, pinned chats and messages with a reminder are kept."
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingAutoDeleteChange = null
                        applySectionAutoDelete(change.category, change.days, change.label)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.testTag("auto_delete_confirm_button")
                ) { Text("Delete older than ${change.label}") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAutoDeleteChange = null }) { Text("Cancel") }
            },
            modifier = Modifier.testTag("auto_delete_confirm_dialog")
        )
    }
    val isTrashAutoDeleteSelected = selectedAutoDeleteScope == "TRASH"
    val selectedAutoDeleteCategory = remember(selectedAutoDeleteScope) {
        if (selectedAutoDeleteScope == "ALL" || selectedAutoDeleteScope == "TRASH") null
        else runCatching { SmsCategory.valueOf(selectedAutoDeleteScope) }.getOrNull()
    }
    val activeAutoDeleteDays = remember(settings, selectedAutoDeleteScope, selectedAutoDeleteCategory) {
        when {
            selectedAutoDeleteScope == "TRASH" -> settings.effectiveTrashAutoDeleteDays()
            selectedAutoDeleteCategory == null -> settings.uniformAllSectionsAutoDeleteDaysOrNull()
            else -> settings.autoDeleteDaysFor(selectedAutoDeleteCategory)
        }
    }
    fun autoDeleteLabelFor(days: Int?): String = when (days) {
        null -> "Mixed"
        0 -> "Off"
        1 -> "1 day"
        else -> "$days days"
    }

    val regionOptions = listOf(
        "AUTO" to "Auto-Detect ($detectedRegionLabel)",
        "IN" to "India (TRAI DLT -P/-S/-T/-G + UPI)",
        "US" to "United States (Shortcodes + Zelle/IRS)",
        "GB" to "United Kingdom (NHS/HMRC/GOVUK)",
        "CA" to "Canada (Interac/CRA/ServiceCanada)",
        "EU_EN" to "Ireland & Europe (SEPA/HSE/GovIE)",
        "GLOBAL_EN" to "Universal English"
    )

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = { SnackbarHost(snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    title = {
                        AutoShrinkText(
                            text = stringResource(R.string.nav_settings),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    ) { innerPadding ->
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .testTag("settings_screen")
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            ) {
                // 1. DEFAULT SMS STATUS CARD
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (isDefaultSmsApp) MaterialTheme.colorScheme.tertiaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    border = BorderStroke(
                        1.dp,
                        if (isDefaultSmsApp) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)
                        else MaterialTheme.colorScheme.outlineVariant
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = if (isDefaultSmsApp) Icons.Outlined.CheckCircle else Icons.Outlined.Sms,
                                contentDescription = null,
                                tint = if (isDefaultSmsApp) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isDefaultSmsApp) {
                                        stringResource(R.string.settings_default_sms_active)
                                    } else {
                                        "Not Default SMS App"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (isDefaultSmsApp) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                                Text(
                                    text = if (isDefaultSmsApp) {
                                        "Full real-time SMS delivery, sending, and provider cleanup enabled."
                                    } else {
                                        "Set MySms as Default to receive, send, and auto-clean carrier SMS."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isDefaultSmsApp) {
                                        MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.88f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }

                        if (!isDefaultSmsApp) {
                            Button(
                                onClick = {
                                    val roleIntent = systemSmsHelper.createDefaultSmsRequestIntent()
                                    // No SMS role / default-apps screen on some builds (Wi-Fi tablets, trimmed OEM ROMs):
                                    // show the manual guide instead of crashing.
                                    val launched = roleIntent != null &&
                                        runCatching { defaultRoleLauncher.launch(roleIntent) }.isSuccess
                                    if (!launched) {
                                        showRestrictedSettingsGuide = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 44.dp)
                                    .testTag("settings_set_default_sms_button")
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_set_default_btn),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                if (!isDefaultSmsApp) {
                    if (showRestrictedSettingsGuide || systemSmsHelper.isSmsRoleRestricted()) {
                        RestrictedSettingsGuidanceCard(systemSmsHelper = systemSmsHelper)
                    } else {
                        TextButton(
                            onClick = { showRestrictedSettingsGuide = true },
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .testTag("settings_show_restricted_guide_button")
                        ) {
                            Text(
                                text = stringResource(R.string.restricted_settings_show_help),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }

                // SMS TEXT APPEARANCE CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.FormatSize,
                    title = stringResource(R.string.settings_sms_text_title),
                    subtitle = stringResource(R.string.settings_sms_text_subtitle)
                ) {
                    Text(
                        text = stringResource(R.string.settings_sms_font_size_label),
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SmsFontSize.entries.forEach { size ->
                            FilterChip(
                                selected = settings.smsFontSize == size,
                                onClick = { onUpdateSmsFontSize(size) },
                                label = { Text(size.label) },
                                modifier = Modifier.testTag("sms_font_size_${size.name.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsToggleRow(
                        title = stringResource(R.string.settings_sms_font_bold_title),
                        subtitle = stringResource(R.string.settings_sms_font_bold_subtitle),
                        checked = settings.smsFontBold,
                        onCheckedChange = onUpdateSmsFontBold,
                        testTag = "sms_font_bold_switch"
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sms_font_live_preview")
                    ) {
                        Text(
                            text = stringResource(R.string.settings_sms_font_preview_sample),
                            style = smsMessageBodyStyle(
                                MaterialTheme.typography.bodyLarge,
                                settings.smsFontSize,
                                settings.smsFontBold
                            ),
                            modifier = Modifier
                                .padding(12.dp)
                                .testTag("sms_font_preview_text")
                        )
                    }
                }

                // THEME & OLED BLACK APPEARANCE CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.Palette,
                    title = "Appearance & Theme",
                    subtitle = "Choose Light, standard Dark, System-adaptive, or pure #000000 OLED Black.",
                    modifier = Modifier.testTag("settings_theme_mode_card")
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { onUpdateThemeMode(mode) },
                                label = { Text(mode.label) },
                                modifier = Modifier.testTag("theme_option_${mode.name.lowercase()}")
                            )
                        }
                    }
                }

                // 2. CONSOLIDATED AUTO-DELETE CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.AutoDelete,
                    title = "Auto-Delete Old Messages",
                    subtitle = "Automatically delete unarchived, unstarred messages older than the selected retention period. Apply across all sections or configure each section individually.",
                    modifier = Modifier.testTag("settings_consolidated_auto_delete_card")
                ) {
                    Text(
                        text = "Target Section",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val allSelected = selectedAutoDeleteScope == "ALL"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .selectable(
                                    selected = allSelected,
                                    onClick = { selectedAutoDeleteScope = "ALL" },
                                    role = Role.RadioButton
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("auto_delete_section_radio_ALL")
                        ) {
                            RadioButton(
                                selected = allSelected,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "All Sections",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = autoDeleteLabelFor(settings.uniformAllSectionsAutoDeleteDaysOrNull()),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        SmsCategory.orderedTabs.forEach { category ->
                            val isCatSelected = selectedAutoDeleteScope == category.name
                            val catDays = settings.autoDeleteDaysFor(category)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .selectable(
                                        selected = isCatSelected,
                                        onClick = { selectedAutoDeleteScope = category.name },
                                        role = Role.RadioButton
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("auto_delete_section_radio_${category.name}")
                            ) {
                                RadioButton(
                                    selected = isCatSelected,
                                    onClick = null
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = category.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = autoDeleteLabelFor(catDays),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        val trashDays = settings.effectiveTrashAutoDeleteDays()
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .selectable(
                                    selected = isTrashAutoDeleteSelected,
                                    onClick = { selectedAutoDeleteScope = "TRASH" },
                                    role = Role.RadioButton
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("auto_delete_section_radio_TRASH")
                        ) {
                            RadioButton(
                                selected = isTrashAutoDeleteSelected,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.nav_trash),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = autoDeleteLabelFor(trashDays),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("auto_delete_trash_current_label")
                            )
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = when {
                            isTrashAutoDeleteSelected ->
                                "Retention Period (Trash: ${autoDeleteLabelFor(activeAutoDeleteDays)})"
                            selectedAutoDeleteCategory == null ->
                                "Retention Period (All Sections: ${autoDeleteLabelFor(activeAutoDeleteDays)})"
                            else ->
                                "Retention Period (${selectedAutoDeleteCategory.title}: ${autoDeleteLabelFor(activeAutoDeleteDays)})"
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                    if (isTrashAutoDeleteSelected) {
                        Text(
                            text = "Items in Trash are permanently deleted based on the date moved to Trash, not the original SMS date.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        autoDeletePresets.forEach { (days, label) ->
                            FilterChip(
                                selected = activeAutoDeleteDays == days,
                                onClick = {
                                    if (isTrashAutoDeleteSelected) {
                                        onUpdateTrashAutoDelete(days)
                                        scope.launch {
                                            snackbarHostState.currentSnackbarData?.dismiss()
                                            snackbarHostState.showSnackbar(
                                                if (days == 0) "Trash auto-cleanup disabled"
                                                else "Trash items older than $label will be permanently deleted"
                                            )
                                        }
                                    } else if (days > 0 && selectedAutoDeleteCategory !in ROUTINE_AUTO_DELETE_CATEGORIES) {
                                        // Personal, bank and service history is deleted for good: ask first.
                                        pendingAutoDeleteChange = PendingAutoDeleteChange(selectedAutoDeleteCategory, days, label)
                                    } else {
                                        applySectionAutoDelete(selectedAutoDeleteCategory, days, label)
                                    }
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("auto_delete_preset_$days")
                            )
                        }
                    }
                }

                // One-off cleanup (as opposed to the automatic rules above).
                SettingsGroupCard(
                    icon = Icons.Outlined.CleaningServices,
                    title = "Free Up Space",
                    subtitle = "Move old promotions and OTPs to Trash, and find the chats with the biggest photos and files.",
                    modifier = Modifier.testTag("settings_free_up_space_card")
                ) {
                    OutlinedButton(
                        onClick = {
                            onRequestStorageCleanupSummary()
                            showStorageCleanup = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_free_up_space_button")
                    ) {
                        Text("Free up space now…", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }

                if (showStorageCleanup) {
                    StorageCleanupDialog(
                        summary = storageCleanupSummary,
                        onDismiss = { showStorageCleanup = false },
                        onTrashOldPromotions = onTrashOldPromotions,
                        onTrashOldOtps = onTrashOldOtps,
                        onOpenConversation = { key ->
                            showStorageCleanup = false
                            onOpenConversation(key)
                        }
                    )
                }

                // 3. RCS & MULTIMEDIA MESSAGING (MMS) CARD
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rcs_mms_settings_card")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(
                                imageVector = Icons.Outlined.Sms,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = stringResource(R.string.rcs_mms_settings_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(R.string.rcs_mms_settings_subtitle),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        SettingsToggleRow(
                            title = "RCS Rich Messaging Interop",
                            subtitle = "Enable emoji tapbacks, inline quoted replies, and Google Messages reaction folding.",
                            checked = settings.rcsChatsEnabled,
                            onCheckedChange = onUpdateRcsChatsEnabled,
                            testTag = "rcs_chats_switch"
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingsToggleRow(
                            title = "Auto-download MMS",
                            subtitle = "Automatically fetch incoming carrier MMS via Android OS MMS service.",
                            checked = settings.autoDownloadMms,
                            onCheckedChange = onUpdateAutoDownloadMms,
                            testTag = "auto_download_mms_switch"
                        )

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        SettingsToggleRow(
                            title = "Send Read Receipts",
                            subtitle = "Send carrier MMS read confirmations when you open a requested MMS thread.",
                            checked = settings.sendReadReceipts,
                            onCheckedChange = onUpdateSendReadReceipts,
                            testTag = "send_read_receipts_switch"
                        )
                    }
                }

                // 3. SWIPE GESTURES & ARCHIVE BEHAVIOR CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.Swipe,
                    title = "Swipe Gestures & Archive",
                    subtitle = "Independently configure left and right swipe actions across Inbox and Archive, plus incoming archive behavior."
                ) {
                    Text(
                        text = "Left Swipe Action (Inbox & Archive)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = settings.leftSwipeAction == LeftSwipeAction.ARCHIVE,
                            onClick = { onUpdateLeftSwipeAction(LeftSwipeAction.ARCHIVE) },
                            label = { Text("Archive (Default)") },
                            modifier = Modifier.testTag("swipe_left_archive_chip")
                        )
                        FilterChip(
                            selected = settings.leftSwipeAction == LeftSwipeAction.DELETE,
                            onClick = { onUpdateLeftSwipeAction(LeftSwipeAction.DELETE) },
                            label = { Text("Delete") },
                            modifier = Modifier.testTag("swipe_left_delete_chip")
                        )
                        FilterChip(
                            selected = settings.leftSwipeAction == LeftSwipeAction.ASSIGN_CATEGORY,
                            onClick = { onUpdateLeftSwipeAction(LeftSwipeAction.ASSIGN_CATEGORY) },
                            label = { Text("Assign Category") },
                            modifier = Modifier.testTag("swipe_left_assign_category_chip")
                        )
                        FilterChip(
                            selected = settings.leftSwipeAction == LeftSwipeAction.MARK_UNREAD,
                            onClick = { onUpdateLeftSwipeAction(LeftSwipeAction.MARK_UNREAD) },
                            label = { Text("Mark Read / Unread") },
                            modifier = Modifier.testTag("swipe_left_mark_unread_chip")
                        )
                        FilterChip(
                            selected = settings.leftSwipeAction == LeftSwipeAction.SNOOZE,
                            onClick = { onUpdateLeftSwipeAction(LeftSwipeAction.SNOOZE) },
                            label = { Text("Snooze") },
                            modifier = Modifier.testTag("swipe_left_snooze_chip")
                        )
                        FilterChip(
                            selected = settings.leftSwipeAction == LeftSwipeAction.CALL,
                            onClick = { onUpdateLeftSwipeAction(LeftSwipeAction.CALL) },
                            label = { Text("Call") },
                            modifier = Modifier.testTag("swipe_left_call_chip")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Text(
                        text = "Right Swipe Action (Inbox & Archive)",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = settings.rightSwipeAction == LeftSwipeAction.ARCHIVE,
                            onClick = { onUpdateRightSwipeAction(LeftSwipeAction.ARCHIVE) },
                            label = { Text("Archive") },
                            modifier = Modifier.testTag("swipe_right_archive_chip")
                        )
                        FilterChip(
                            selected = settings.rightSwipeAction == LeftSwipeAction.DELETE,
                            onClick = { onUpdateRightSwipeAction(LeftSwipeAction.DELETE) },
                            label = { Text("Delete") },
                            modifier = Modifier.testTag("swipe_right_delete_chip")
                        )
                        FilterChip(
                            selected = settings.rightSwipeAction == LeftSwipeAction.ASSIGN_CATEGORY,
                            onClick = { onUpdateRightSwipeAction(LeftSwipeAction.ASSIGN_CATEGORY) },
                            label = { Text("Assign Category (Default)") },
                            modifier = Modifier.testTag("swipe_right_assign_category_chip")
                        )
                        FilterChip(
                            selected = settings.rightSwipeAction == LeftSwipeAction.MARK_UNREAD,
                            onClick = { onUpdateRightSwipeAction(LeftSwipeAction.MARK_UNREAD) },
                            label = { Text("Mark Read / Unread") },
                            modifier = Modifier.testTag("swipe_right_mark_unread_chip")
                        )
                        FilterChip(
                            selected = settings.rightSwipeAction == LeftSwipeAction.SNOOZE,
                            onClick = { onUpdateRightSwipeAction(LeftSwipeAction.SNOOZE) },
                            label = { Text("Snooze") },
                            modifier = Modifier.testTag("swipe_right_snooze_chip")
                        )
                        FilterChip(
                            selected = settings.rightSwipeAction == LeftSwipeAction.CALL,
                            onClick = { onUpdateRightSwipeAction(LeftSwipeAction.CALL) },
                            label = { Text("Call") },
                            modifier = Modifier.testTag("swipe_right_call_chip")
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsToggleRow(
                        title = "Unarchive thread on new incoming SMS",
                        subtitle = "Automatically return archived conversations to their category tab when a new message arrives.",
                        checked = settings.unarchiveOnNewSms,
                        onCheckedChange = onUpdateUnarchiveOnNewSms,
                        testTag = "unarchive_on_new_sms_switch"
                    )
                }

                // 3B. SMART INBOX & NOISE CONTROL CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.Tune,
                    title = "Smart Inbox & Noise Control",
                    subtitle = "100% offline decluttering for fragmented brand sender IDs, rapid-fire notifications, and duplicate SMS."
                ) {
                    SettingsToggleRow(
                        title = "Unified Brand View (Merge sender IDs)",
                        subtitle = "Group fragmented bank/brand headers (e.g., AD-HDFCBK, VM-HDFCBK) strictly inside the same category tab. Never crosses categories or merges phone numbers.",
                        checked = settings.mergeBrandThreadsEnabled,
                        onCheckedChange = onUpdateMergeBrandThreads,
                        testTag = "merge_brand_threads_switch"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsToggleRow(
                        title = "Rapid-fire sender buzz cooldown (2 min)",
                        subtitle = "Chime on the first message from a sender and deliver follow-ups within 2 minutes silently. OTP & Government alerts always chime.",
                        checked = settings.senderBuzzCooldownEnabled,
                        onCheckedChange = onUpdateSenderBuzzCooldown,
                        testTag = "sender_buzz_cooldown_switch"
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsToggleRow(
                        title = "Auto-collapse duplicate SMS",
                        subtitle = "Suppress duplicate alert buzzes and collapse identical back-to-back SMS from the same sender within 60 seconds into an expandable badge.",
                        checked = settings.duplicateSmsCollapseEnabled,
                        onCheckedChange = onUpdateDuplicateSmsCollapse,
                        testTag = "duplicate_sms_collapse_switch"
                    )
                }

                // 4. CATEGORIZATION REGION CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.Public,
                    title = "Categorization Region",
                    subtitle = "100% offline regional priors & TRAI header rules."
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        regionOptions.forEach { (code, label) ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onUpdateRegionOverride(code) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("region_option_${code.lowercase()}")
                            ) {
                                RadioButton(
                                    selected = settings.regionOverride == code,
                                    onClick = { onUpdateRegionOverride(code) }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // 5. BACKUP SCHEDULE CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.Backup,
                    title = "Backup Schedule",
                    subtitle = "Automatic AES-256-GCM encrypted snapshots to Google Drive or any folder you choose."
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        BackupSchedule.entries.forEach { schedule ->
                            FilterChip(
                                selected = settings.backupSchedule == schedule,
                                onClick = {
                                    onUpdateBackupSchedule(schedule, settings.customBackupDays)
                                },
                                label = { Text(schedule.label) }
                            )
                        }
                    }

                    if (settings.backupSchedule == BackupSchedule.CUSTOM) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = customBackupDaysDraft,
                                onValueChange = { customBackupDaysDraft = it.filter { c -> c.isDigit() }.take(3) },
                                singleLine = true,
                                label = { Text("Every N Days (1–365)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    val days = customBackupDaysDraft.toIntOrNull()?.coerceIn(1, 365) ?: 7
                                    customBackupDaysDraft = days.toString()
                                    onUpdateBackupSchedule(BackupSchedule.CUSTOM, days)
                                }
                            ) {
                                Text("Save")
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onNavigateToBackupTab,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_open_backup_tab_button")
                    ) {
                        Text("Open Backup & Restore")
                    }
                }

                // 6. SECURITY HARDENING CONTROLS
                SettingsGroupCard(
                    icon = Icons.Outlined.Security,
                    title = "Security Hardening",
                    subtitle = "SQLCipher 256-bit DB encryption & Tink Hardware Keystore are always active."
                ) {
                    SettingsToggleRow(
                        title = "App Lock (Biometric / Device PIN)",
                        subtitle = "Require fingerprint, face, or device PIN on launch and redact notification previews.",
                        checked = settings.appLockEnabled,
                        onCheckedChange = onToggleAppLock,
                        testTag = "app_lock_switch",
                        leadingIcon = Icons.Outlined.Fingerprint
                    )
                    if (settings.appLockEnabled) {
                        AppLockGraceSelector(
                            selectedMinutes = settings.appLockGraceMinutes,
                            onSelect = onUpdateAppLockGraceMinutes
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsToggleRow(
                        title = "Money & Bills Biometric Lock",
                        subtitle = if (isDeviceSecure) {
                            "Require fingerprint, face, or device PIN before opening Money & Bills and hide totals on the Txn banner."
                        } else {
                            "Require biometrics before opening Money & Bills. Set a device PIN or biometric lock in Android Settings to activate."
                        },
                        checked = settings.moneyBillsLockEnabled,
                        onCheckedChange = onToggleMoneyBillsLock,
                        testTag = "money_bills_lock_switch",
                        leadingIcon = Icons.Outlined.Lock
                    )
                }

                // DELIVERY & TRAVEL DAY CARDS
                SettingsGroupCard(
                    icon = Icons.Outlined.LocalShipping,
                    title = "Delivery, Travel & Birthday Cards",
                    subtitle = "A quiet card in your notifications with what you need on the day, built from your own SMS.",
                    modifier = Modifier.testTag("settings_day_cards_card")
                ) {
                    SettingsToggleRow(
                        title = "Delivery-day card",
                        subtitle = "When a parcel is out for delivery: the delivery OTP, agent's number and tracking ID. Clears when delivered.",
                        checked = settings.deliveryDayCardEnabled,
                        onCheckedChange = onUpdateDeliveryDayCard,
                        testTag = "toggle_delivery_day_card"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsToggleRow(
                        title = "Birthday wishes",
                        subtitle = "A morning note when a saved contact has a birthday, with a wish ready to review and send.",
                        checked = settings.birthdayWishesEnabled,
                        onCheckedChange = onUpdateBirthdayWishes,
                        testTag = "toggle_birthday_wishes"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsToggleRow(
                        title = "Travel-day card",
                        subtitle = "On the morning of a train, flight or show: PNR, seat and departure time.",
                        checked = settings.travelDayCardEnabled,
                        onCheckedChange = onUpdateTravelDayCard,
                        testTag = "toggle_travel_day_card"
                    )
                }

                // 6B. OTP WORKFLOW POLISH (FEATURE 1)
                SettingsGroupCard(
                    icon = Icons.Outlined.LockClock,
                    title = "One-Tap OTP Workflow",
                    subtitle = "Streamline OTP copying from Inbox, threads, and notification shades.",
                    modifier = Modifier.testTag("settings_otp_workflow_card")
                ) {
                    SettingsToggleRow(
                        title = "Mark OTP message read on copy",
                        subtitle = "Automatically mark an OTP as read across Inbox, thread, and notification shade when copied.",
                        checked = settings.markOtpReadOnCopy,
                        onCheckedChange = onUpdateMarkOtpReadOnCopy,
                        testTag = "toggle_mark_otp_read_on_copy"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsToggleRow(
                        title = "Auto-clear OTP from clipboard after 60s",
                        subtitle = "Safely clear the copied OTP after 60 seconds if nothing else replaced it.",
                        checked = settings.autoClearOtpClipboard,
                        onCheckedChange = onUpdateAutoClearOtpClipboard,
                        testTag = "toggle_auto_clear_otp_clipboard"
                    )
                }

                // 6C. QUICK-REPLY TEMPLATES (FEATURE 5)
                SettingsGroupCard(
                    icon = Icons.Outlined.Quickreply,
                    title = "1-Tap Quick-Reply Templates",
                    subtitle = "Customize delivery and busy reply chips displayed above the conversation composer.",
                    modifier = Modifier.testTag("settings_quick_replies_card")
                ) {
                    SettingsToggleRow(
                        title = "Undo Send (5 seconds)",
                        subtitle = "After you tap Send, a \"Sending… Undo\" bar gives you 5 seconds to take it back.",
                        checked = settings.undoSendEnabled,
                        onCheckedChange = onUpdateUndoSend,
                        testTag = "toggle_undo_send"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newQuickReplyDraft,
                            onValueChange = { newQuickReplyDraft = it.take(160) },
                            singleLine = true,
                            label = { Text("New template") },
                            placeholder = { Text("e.g. Call you in 10 mins") },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_reply_input")
                        )
                        Button(
                            onClick = {
                                val trimmed = newQuickReplyDraft.trim()
                                if (trimmed.isNotEmpty()) {
                                    onAddQuickReplyTemplate(trimmed)
                                    newQuickReplyDraft = ""
                                }
                            },
                            enabled = newQuickReplyDraft.trim().isNotEmpty(),
                            modifier = Modifier.testTag("quick_reply_add_button")
                        ) {
                            Text("Add")
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        settings.quickReplyTemplates.forEachIndexed { index, template ->
                            Surface(
                                color = MaterialTheme.colorScheme.surface,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quick_reply_item_$index")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = template,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(
                                        onClick = {
                                            editingQuickReplyIndex = index
                                            editingQuickReplyText = template
                                        },
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("quick_reply_edit_$index")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Edit template",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onMoveQuickReplyTemplateUp(index) },
                                        enabled = index > 0,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("quick_reply_move_up_$index")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.ArrowUpward,
                                            contentDescription = "Move up",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteQuickReplyTemplate(index) },
                                        modifier = Modifier
                                            .size(34.dp)
                                            .testTag("quick_reply_delete_$index")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete template",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onResetQuickReplyTemplates,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("quick_reply_reset_button")
                    ) {
                        Text("Reset Quick-Reply Defaults")
                    }
                }

                // 6D. MUTE & TRAI 1909 DND SETTINGS (FEATURE 7)
                SettingsGroupCard(
                    icon = Icons.Outlined.NotificationsOff,
                    title = "Muted Senders & TRAI 1909 DND",
                    subtitle = "Control how muted conversations behave when new messages arrive offline.",
                    modifier = Modifier.testTag("settings_mute_dnd_card")
                ) {
                    SettingsToggleRow(
                        title = "Auto-mark muted threads as read",
                        subtitle = "Automatically mark incoming SMS/MMS from muted senders as read while keeping full history.",
                        checked = settings.autoMarkMutedRead,
                        onCheckedChange = onUpdateAutoMarkMutedRead,
                        testTag = "toggle_auto_mark_muted_read"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsToggleRow(
                        title = "Blocking a number also blocks its calls",
                        subtitle = "Blocked phone numbers go on your phone's own block list too, so they can't call you either.",
                        checked = settings.alsoBlockCalls,
                        onCheckedChange = onUpdateAlsoBlockCalls,
                        testTag = "toggle_also_block_calls"
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsToggleRow(
                        title = "Swiping a notification away marks it read",
                        subtitle = "Dismiss a message notification to mark that message as read, without opening MySms.",
                        checked = settings.notificationSwipeMarksRead,
                        onCheckedChange = onUpdateNotificationSwipeMarksRead,
                        testTag = "toggle_notification_swipe_marks_read"
                    )
                }

                // PRIVACY VAULT, BLOCKLIST & VIP QUIET HOURS CARD (RELEASE 1)
                SettingsGroupCard(
                    icon = Icons.Outlined.Security,
                    title = "Quiet Hours, VIP & Privacy Vault",
                    subtitle = "Silence non-VIP alerts during Focus/Sleep hours, manage Locked Vault, and quarantine blocked spam headers.",
                    modifier = Modifier.testTag("settings_quiet_hours_card")
                ) {
                    SettingsToggleRow(
                        title = "Quiet Mode Now",
                        subtitle = "Instantly silence non-VIP notifications (VIP senders, Government alerts & OTPs still break through).",
                        checked = settings.manualQuietModeEnabled,
                        onCheckedChange = onToggleManualQuietMode,
                        testTag = "settings_manual_quiet_toggle"
                    )
                    SettingsToggleRow(
                        title = "Scheduled Quiet Hours",
                        subtitle = "Active window: ${
                            PrivacyAndFocusPolicy.formatQuietWindowLabel(
                                settings.quietHoursStartHour,
                                settings.quietHoursStartMinute,
                                settings.quietHoursEndHour,
                                settings.quietHoursEndMinute
                            )
                        } • $vipSenderCount VIP sender(s)",
                        checked = settings.quietHoursEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateQuietHours(
                                enabled,
                                settings.quietHoursStartHour,
                                settings.quietHoursStartMinute,
                                settings.quietHoursEndHour,
                                settings.quietHoursEndMinute
                            )
                        },
                        testTag = "settings_quiet_hours_toggle"
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PrivacyAndFocusPolicy.QUIET_WINDOW_PRESETS.forEach { preset ->
                            val selected = settings.quietHoursStartHour == preset.startHour &&
                                settings.quietHoursStartMinute == preset.startMinute &&
                                settings.quietHoursEndHour == preset.endHour &&
                                settings.quietHoursEndMinute == preset.endMinute
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    onUpdateQuietHours(
                                        true,
                                        preset.startHour,
                                        preset.startMinute,
                                        preset.endHour,
                                        preset.endMinute
                                    )
                                },
                                label = { Text(preset.label) },
                                modifier = Modifier.testTag("quiet_preset_${preset.id}")
                            )
                        }
                    }
                    SettingsToggleRow(
                        title = "Allow OTPs during Quiet Hours",
                        subtitle = "Let time-sensitive 2FA verification codes chime even while Quiet Hours are active.",
                        checked = settings.quietHoursAllowOtp,
                        onCheckedChange = onUpdateQuietHoursAllowOtp,
                        testTag = "settings_quiet_allow_otp_toggle"
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onOpenLockedVault,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_open_locked_vault_button")
                        ) {
                            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Vault ($lockedThreadCount)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onOpenBlockedAndSpam,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_open_blocked_spam_button")
                        ) {
                            Icon(Icons.Outlined.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Blocked ($blockedSenderCount)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    OutlinedButton(
                        onClick = { showManageChatLockPinDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_manage_chat_lock_pin_button")
                    ) {
                        Icon(Icons.Outlined.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (settings.hasCustomChatLockPin()) {
                                "Conversation Lock PIN: Custom PIN Active"
                            } else {
                                "Conversation Lock PIN: Device Biometric / PIN"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    Text(
                        text = "Android Quick Settings Tiles",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Pin 1-tap Quiet Mode and Copy Latest OTP tiles to your Android Quick Settings shade (100% offline).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = {
                                QuickSettingsTileUpdater.requestAddQuietModeTile(context) { outcome ->
                                    val msg = when (outcome) {
                                        AddTileRequestOutcome.ADDED -> "TRAI Quiet tile added to Quick Settings"
                                        AddTileRequestOutcome.ALREADY_ADDED -> "TRAI Quiet tile is already in Quick Settings"
                                        AddTileRequestOutcome.DENIED_OR_CANCELLED -> "Quick Settings tile request cancelled"
                                        AddTileRequestOutcome.UNSUPPORTED_API -> "Pull down Quick Settings → Edit to add TRAI Quiet tile"
                                    }
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_add_quiet_tile_button")
                        ) {
                            Text("Add Quiet Tile", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                QuickSettingsTileUpdater.requestAddCopyOtpTile(context) { outcome ->
                                    val msg = when (outcome) {
                                        AddTileRequestOutcome.ADDED -> "Copy OTP tile added to Quick Settings"
                                        AddTileRequestOutcome.ALREADY_ADDED -> "Copy OTP tile is already in Quick Settings"
                                        AddTileRequestOutcome.DENIED_OR_CANCELLED -> "Quick Settings tile request cancelled"
                                        AddTileRequestOutcome.UNSUPPORTED_API -> "Pull down Quick Settings → Edit to add Copy OTP tile"
                                    }
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar(msg)
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_add_otp_tile_button")
                        ) {
                            Text("Add OTP Tile", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // 6A-2. DEFAULT REMINDER DESTINATION
                SettingsGroupCard(
                    icon = Icons.Outlined.Event,
                    title = "Default Reminder Destination",
                    subtitle = "Choose where new SMS, bill, and trip reminders are saved by default. Also remembers your last choice in the reminder dialog.",
                    modifier = Modifier.testTag("settings_reminder_destination_card")
                ) {
                    val destinationOptions = listOf(
                        Triple(
                            ReminderDestination.IN_APP,
                            "In-App Reminder",
                            "Schedule an offline MySms alert in Reminders Center (with optional Clock alarm)."
                        ),
                        Triple(
                            ReminderDestination.CALENDAR,
                            "Default Calendar App",
                            "Open your default Calendar app pre-filled with the reminder time, note, and SMS snippet."
                        )
                    )
                    destinationOptions.forEachIndexed { idx, (dest, title, desc) ->
                        val selected = settings.reminderDestination == dest
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .selectable(
                                    selected = selected,
                                    onClick = { onUpdateReminderDestination(dest) },
                                    role = Role.RadioButton
                                )
                                .padding(horizontal = 4.dp, vertical = 6.dp)
                                .testTag("settings_reminder_dest_${dest.name.lowercase()}")
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (idx < destinationOptions.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }

                // 6B. BACKGROUND RELIABILITY & BATTERY OPTIMIZATION CARD
                val isBatteryUnrestricted = batteryOptStatus == BatteryOptimizationStatus.UNRESTRICTED
                SettingsGroupCard(
                    icon = Icons.Outlined.BatteryChargingFull,
                    title = "Background Reliability & Battery",
                    subtitle = "Doze-proof Reminders & Daily Digest",
                    modifier = Modifier.testTag("settings_battery_optimization_card")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Battery Usage Mode",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            color = if (isBatteryUnrestricted) EmeraldTertiaryContainer
                            else MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = if (isBatteryUnrestricted) EmeraldTertiary
                            else MaterialTheme.colorScheme.onSecondaryContainer,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier
                                .semantics(mergeDescendants = true) {}
                                .testTag("settings_battery_optimization_status_badge")
                        ) {
                            Text(
                                text = when (batteryOptStatus) {
                                    BatteryOptimizationStatus.UNRESTRICTED -> "Unrestricted"
                                    BatteryOptimizationStatus.OPTIMIZED_OR_RESTRICTED -> "Optimized / Restricted"
                                    BatteryOptimizationStatus.UNKNOWN -> "System Managed"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = if (isBatteryUnrestricted) {
                            "Unrestricted battery mode is active. Incoming SMS/MMS, per-SMS Reminders and Daily Digest run without Doze delays."
                        } else {
                            "Incoming SMS/MMS & per-SMS Reminders run reliably as your Default SMS App. Set MySms to Unrestricted in Android battery settings for exact-minute Reminders and Daily Digest on aggressive battery savers (Samsung, Xiaomi, OnePlus, Vivo)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = {
                            val opened = BatteryOptimizationHelper.openBatteryOptimizationSettings(context)
                            if (!opened) {
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    snackbarHostState.showSnackbar("Open Android Settings → Apps → MySms → Battery")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("settings_open_battery_optimization_button")
                    ) {
                        Icon(Icons.Outlined.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isBatteryUnrestricted) "Review Battery Settings" else "Open Battery Settings",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (BatteryOptimizationHelper.hasOemAutostartSetting()) {
                        Text(
                            text = "On ${android.os.Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} phones also " +
                                "allow Autostart (or background activity), or reminders and the Daily Digest stop " +
                                "after a restart.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                if (!BatteryOptimizationHelper.openOemAutostartSettings(context)) {
                                    scope.launch {
                                        snackbarHostState.currentSnackbarData?.dismiss()
                                        snackbarHostState.showSnackbar("Open Settings → Apps → MySms → Autostart")
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("settings_open_autostart_button")
                        ) {
                            Text(text = "Allow Autostart", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // 7. DANGER ZONE CARD
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.28f)
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = "Maintenance & Danger Zone",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Bold
                        )

                        OutlinedButton(
                            onClick = {
                                onRerunCategorization { updatedCount ->
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Re-categorized $updatedCount SMS messages")
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("rerun_categorization_button")
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Re-run Categorization on All Messages")
                        }

                        Button(
                            onClick = { showGlobalDeleteDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("danger_zone_delete_all_button")
                        ) {
                            Icon(Icons.Outlined.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.delete_all_in_app))
                        }
                    }
                }

                // 8. ABOUT & APP VERSION CARD
                SettingsGroupCard(
                    icon = Icons.Outlined.Info,
                    title = "About MySms",
                    subtitle = "App version, offline build details, source code & feedback",
                    modifier = Modifier.testTag("settings_about_card")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Version ${com.example.BuildConfig.VERSION_NAME} (Build ${com.example.BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("settings_app_version_text")
                        )
                        Text(
                            text = "Package: ${com.example.BuildConfig.APPLICATION_ID} • 100% Offline",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider()

                    Button(
                        onClick = { showFeedbackDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("settings_send_feedback_button")
                    ) {
                        Icon(Icons.Outlined.Feedback, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Send Feedback / Suggestions")
                    }

                    OutlinedButton(
                        onClick = {
                            if (FeedbackHelper.launchUrlSafely(context, FeedbackHelper.GITHUB_REPO_URL)) {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Opening MySms GitHub repository")
                                }
                            } else {
                                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                                    ClipData.newPlainText("MySms GitHub URL", FeedbackHelper.GITHUB_REPO_URL)
                                )
                                scope.launch {
                                    snackbarHostState.showSnackbar("No browser found — GitHub URL copied to clipboard")
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("settings_open_github_repo_button")
                    ) {
                        Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("View GitHub Repository")
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showManageChatLockPinDialog) {
        ManageChatLockPinDialog(
            hasCustomPin = settings.hasCustomChatLockPin(),
            allowBiometric = settings.chatLockAllowBiometric,
            isDeviceSecure = isDeviceSecure,
            onVerifyCurrentPin = onVerifyChatLockPin,
            onSaveNewPin = { pin ->
                onSaveChatLockPin(pin)
                scope.launch {
                    snackbarHostState.showSnackbar("Custom Conversation Lock PIN saved")
                }
            },
            onClearCustomPin = {
                onClearChatLockPin()
                scope.launch {
                    snackbarHostState.showSnackbar("Custom PIN removed (using Device Biometric / PIN)")
                }
            },
            onToggleAllowBiometric = onToggleChatLockAllowBiometric,
            onRequestDeviceLockReset = onRequestDeviceLockResetForChatPin,
            onDismiss = { showManageChatLockPinDialog = false },
            onRequestDeviceLockForNewPin = onRequestDeviceLockForNewChatPin,
            lockoutRemainingMillis = chatLockPinLockoutRemainingMillis
        )
    }

    if (showFeedbackDialog) {
        FeedbackAndGitHubDialog(
            isDefaultSmsApp = isDefaultSmsApp,
            onDismiss = { showFeedbackDialog = false },
            onShowMessage = { msg ->
                scope.launch {
                    snackbarHostState.showSnackbar(msg)
                }
            }
        )
    }

    if (showGlobalDeleteDialog) {
        GlobalDeleteAllMessagesDialog(
            totalCount = totalMessageCount,
            onDismiss = { showGlobalDeleteDialog = false },
            onConfirmDeleteAll = {
                showGlobalDeleteDialog = false
                onDeleteAllMessagesInApp()
                scope.launch {
                    snackbarHostState.showSnackbar("All SMS messages wiped permanently")
                }
            }
        )
    }

    editingQuickReplyIndex?.let { editIdx ->
        FullWidthAlertDialog(
            onDismissRequest = { editingQuickReplyIndex = null },
            title = { Text("Edit Quick Reply") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        value = editingQuickReplyText,
                        onValueChange = { editingQuickReplyText = it.take(160) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val updated = editingQuickReplyText.trim()
                        editingQuickReplyIndex = null
                        if (updated.isNotEmpty()) {
                            onUpdateQuickReplyTemplate(editIdx, updated)
                        }
                    },
                    enabled = editingQuickReplyText.trim().isNotEmpty()
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingQuickReplyIndex = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsGroupCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(text = title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            content()
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    leadingIcon: androidx.compose.ui.graphics.vector.ImageVector? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        if (leadingIcon != null) {
            Icon(
                imageVector = leadingIcon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            // TalkBack: give the switch its row title instead of a bare "On, switch".
            modifier = Modifier
                .testTag(testTag)
                .semantics { contentDescription = title }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppLockGraceSelector(
    selectedMinutes: Int,
    onSelect: (Int) -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, bottom = 4.dp)
            .testTag("app_lock_grace_selector")
    ) {
        Text(
            text = "Re-lock after leaving the app",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0 to "Immediately", 1 to "After 1 min", 5 to "After 5 min").forEach { (minutes, label) ->
                FilterChip(
                    selected = selectedMinutes == minutes,
                    onClick = { onSelect(minutes) },
                    label = { Text(label) },
                    modifier = Modifier.testTag("app_lock_grace_$minutes")
                )
            }
        }
    }
}

/** A section retention change waiting for the user's confirmation (it permanently deletes history). */
private data class PendingAutoDeleteChange(val category: SmsCategory?, val days: Int, val label: String)

/** Sections where auto-delete is routine (promotions, codes), so a period applies without a confirmation. */
private val ROUTINE_AUTO_DELETE_CATEGORIES: Set<SmsCategory?> = setOf(SmsCategory.PROMOTIONAL, SmsCategory.OTP)

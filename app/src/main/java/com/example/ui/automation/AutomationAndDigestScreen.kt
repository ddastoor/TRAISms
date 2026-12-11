package com.example.ui.automation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.LocalShipping
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.core.app.NotificationManagerCompat
import com.example.R
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.SmsCategory
import com.example.domain.automation.DailyDigestSummary
import com.example.domain.automation.InboxAutomationEngine
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.ui.common.twoLineTopAppBarHeight
import kotlinx.coroutines.launch

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalComposeUiApi::class
)
@Composable
fun AutomationAndDigestScreen(
    rules: List<AutomationRuleEntity>,
    digestSummary: DailyDigestSummary,
    dailyDigestEnabled: Boolean,
    dailyDigestHour: Int,
    dailyDigestMinute: Int = 0,
    appLockEnabled: Boolean = false,
    initialTabIndex: Int = 0,
    onBack: () -> Unit,
    onUpsertRule: (AutomationRuleEntity) -> Unit,
    onToggleRule: (ruleId: Long, enabled: Boolean) -> Unit,
    onDeleteRule: (ruleId: Long) -> Unit,
    onUpdateDailyDigest: (enabled: Boolean, hourOfDay: Int, minute: Int) -> Unit,
    onSendDigestNow: () -> Unit = {},
    onOpenMoneyAndBills: () -> Unit = {},
    onOpenTripsAndParcels: () -> Unit = {},
    onOpenReminders: () -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTabIndex.coerceIn(0, 1)) }
    var editingRule by remember { mutableStateOf<AutomationRuleEntity?>(null) }
    var showRuleEditor by remember { mutableStateOf(false) }

    val context = LocalContext.current
    fun notificationsEnabled(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    fun showNotice(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .semantics { testTagsAsResourceId = true }
            .testTag("automation_and_digest_screen"),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                expandedHeight = twoLineTopAppBarHeight(),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.automation_and_digest_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "100% offline • Local rules & evening summary",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("automation_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                modifier = Modifier.testTag("automation_tabs")
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "Rules (${rules.size})",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("automation_tab_rules")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "Daily Digest",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("automation_tab_digest")
                )
            }

            if (selectedTab == 0) {
                AutomationRulesTabContent(
                    rules = rules,
                    onAddCustomRule = {
                        editingRule = null
                        showRuleEditor = true
                    },
                    onAddTemplate = { template ->
                        // Template rules always carry id = 0 (autoGenerate), so every tap would insert another copy.
                        val alreadyAdded = rules.any {
                            it.name == template.rule.name && it.actionType == template.rule.actionType
                        }
                        if (alreadyAdded) {
                            showNotice("${template.title} is already added")
                        } else {
                            onUpsertRule(template.rule)
                            showNotice("Added rule: ${template.title}")
                        }
                    },
                    onToggleRule = onToggleRule,
                    onEditRule = { rule ->
                        editingRule = rule
                        showRuleEditor = true
                    },
                    onDeleteRule = { rule ->
                        onDeleteRule(rule.id)
                        showNotice("Deleted rule: ${rule.name}")
                    }
                )
            } else {
                DailyDigestTabContent(
                    summary = digestSummary,
                    enabled = dailyDigestEnabled,
                    hourOfDay = dailyDigestHour,
                    minute = dailyDigestMinute,
                    appLockEnabled = appLockEnabled,
                    onUpdateSchedule = { en, hr, min ->
                        onUpdateDailyDigest(en, hr, min)
                        showNotice(
                            when {
                                !en -> "Daily Digest paused"
                                !notificationsEnabled() ->
                                    "Daily Digest scheduled for ${formatHourLabel(hr, min)}, but notifications are off " +
                                        "for this app. Turn them on in system Settings to receive it."
                                else -> "Daily Digest scheduled for ${formatHourLabel(hr, min)}"
                            }
                        )
                    },
                    onSendNow = {
                        // postDailyDigestNotification() silently no-ops when notifications are blocked, so don't
                        // claim success in that case.
                        if (notificationsEnabled()) {
                            onSendDigestNow()
                            showNotice("Sent offline Daily Digest notification")
                        } else {
                            showNotice("Notifications are off for this app. Turn them on in system Settings to get the Daily Digest.")
                        }
                    },
                    onOpenMoneyAndBills = onOpenMoneyAndBills,
                    onOpenTripsAndParcels = onOpenTripsAndParcels,
                    onOpenReminders = onOpenReminders
                )
            }
        }
    }

    if (showRuleEditor) {
        RuleEditorDialog(
            initial = editingRule,
            onDismiss = { showRuleEditor = false },
            onSave = { savedRule ->
                showRuleEditor = false
                onUpsertRule(savedRule)
                showNotice("Saved rule: ${savedRule.name}")
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutomationRulesTabContent(
    rules: List<AutomationRuleEntity>,
    onAddCustomRule: () -> Unit,
    onAddTemplate: (com.example.domain.automation.AutomationTemplate) -> Unit,
    onToggleRule: (Long, Boolean) -> Unit,
    onEditRule: (AutomationRuleEntity) -> Unit,
    onDeleteRule: (AutomationRuleEntity) -> Unit
) {
    val templates = remember { InboxAutomationEngine.starterTemplates() }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("automation_rules_list"),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "add_rule_cta") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "On-Device Inbox Rules",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Runs locally on every incoming SMS (OTP messages are protected from accidental Trash/Archive).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onAddCustomRule,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.testTag("automation_add_rule_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("New Rule", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (rules.isEmpty()) {
            item(key = "rules_empty_card") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("automation_rules_empty")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "No automation rules yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Tap any 1-tap starter template below or create a custom \"If SMS matches → Do X\" rule.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(rules, key = { "rule_${it.id}" }) { rule ->
                AutomationRuleCard(
                    rule = rule,
                    onToggle = { enabled -> onToggleRule(rule.id, enabled) },
                    onEdit = { onEditRule(rule) },
                    onDelete = { onDeleteRule(rule) }
                )
            }
        }

        item(key = "starter_templates_header") {
            Text(
                text = "1-Tap Starter Templates",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        items(templates, key = { "tpl_${it.id}" }) { template ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("automation_template_${template.id}")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = template.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = template.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = { onAddTemplate(template) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("automation_add_template_${template.id}")
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutomationRuleCard(
    rule: AutomationRuleEntity,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = if (rule.enabled) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        } else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("automation_rule_card_${rule.id}")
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rule.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "IF ${InboxAutomationEngine.formatConditionSummary(rule)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("automation_rule_toggle_${rule.id}")
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "DO ${InboxAutomationEngine.formatActionLabel(rule)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "Matched ${rule.matchCount}×",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                TextButton(
                    onClick = onEdit,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("automation_rule_edit_${rule.id}")
                ) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Edit")
                }
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("automation_rule_delete_${rule.id}")
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Delete")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DailyDigestTabContent(
    summary: DailyDigestSummary,
    enabled: Boolean,
    hourOfDay: Int,
    minute: Int,
    appLockEnabled: Boolean,
    onUpdateSchedule: (Boolean, Int, Int) -> Unit,
    onSendNow: () -> Unit,
    onOpenMoneyAndBills: () -> Unit,
    onOpenTripsAndParcels: () -> Unit,
    onOpenReminders: () -> Unit
) {
    val timePresets = listOf(19 to "7:00 PM", 20 to "8:00 PM", 21 to "9:00 PM", 22 to "10:00 PM")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("daily_digest_list"),
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "digest_schedule_card") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Daily Evening Digest",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "One quiet offline notification summarizing today's spend, bills due, active parcels & reminders.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = enabled,
                            onCheckedChange = { onUpdateSchedule(it, hourOfDay, minute) },
                            modifier = Modifier.testTag("digest_enable_toggle")
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Delivery time: ${formatHourLabel(hourOfDay, minute)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        timePresets.forEach { (hr, label) ->
                            FilterChip(
                                selected = hourOfDay == hr,
                                onClick = { onUpdateSchedule(true, hr, 0) },
                                label = { Text(label) },
                                modifier = Modifier.testTag("digest_time_$hr")
                            )
                        }
                    }

                    if (appLockEnabled) {
                        Text(
                            text = "App Lock is active — notification text will stay redacted until you unlock MySms.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }
        }

        item(key = "digest_preview_card") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("digest_preview_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Text(
                        text = "Today's Digest Preview",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    DigestStatRow(
                        label = "Spend (last 24h)",
                        value = if (summary.todayDebitCount > 0) {
                            "${MoneyAndBillAnalyticsEngine.formatMoney(summary.todayDebitInr, "INR", "₹")} (${summary.todayDebitCount})"
                        } else "₹0"
                    )
                    DigestStatRow(
                        label = "Bills due / overdue",
                        value = if (summary.overdueBillCount > 0) {
                            "${summary.billsAttentionCount} (${summary.overdueBillCount} overdue)"
                        } else "${summary.billsAttentionCount}"
                    )
                    DigestStatRow(
                        label = "Active parcels",
                        value = if (summary.outForDeliveryCount > 0) {
                            "${summary.activeParcelCount} (${summary.outForDeliveryCount} out today)"
                        } else "${summary.activeParcelCount}"
                    )
                    DigestStatRow(
                        label = "Pending reminders",
                        value = "${summary.pendingReminderCount}"
                    )
                    DigestStatRow(
                        label = "Unread Personal SMS",
                        value = "${summary.unreadPersonalCount}"
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = onOpenMoneyAndBills,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("digest_open_money_button")
                        ) {
                            Icon(Icons.Outlined.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Money & Bills", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onOpenTripsAndParcels,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("digest_open_trips_button")
                        ) {
                            Icon(Icons.Outlined.LocalShipping, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Trips & Parcels", style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = onOpenReminders,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("digest_open_reminders_button")
                        ) {
                            Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reminders", style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    Button(
                        onClick = onSendNow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("digest_send_now_button")
                    ) {
                        Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Send Digest Notification Now")
                    }
                }
            }
        }
    }
}

@Composable
private fun DigestStatRow(
    label: String,
    value: String
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        // Let a long label wrap instead of squeezing the value into a sliver at large font scales.
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(end = 8.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun RuleEditorDialog(
    initial: AutomationRuleEntity?,
    onDismiss: () -> Unit,
    onSave: (AutomationRuleEntity) -> Unit
) {
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var senderContains by remember { mutableStateOf(initial?.senderContains.orEmpty()) }
    var bodyContains by remember { mutableStateOf(initial?.bodyContains.orEmpty()) }
    var selectedCategory by remember { mutableStateOf(initial?.categoryFilter) }
    var minAmountText by remember {
        // Show the stored threshold exactly (999.5 must not become "999" and be re-saved truncated).
        mutableStateOf(
            initial?.minAmountInr?.takeIf { it > 0.0 }
                ?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
                .orEmpty()
        )
    }
    var actionType by remember { mutableStateOf(initial?.actionType ?: AutomationRuleAction.STAR) }
    var targetCategory by remember { mutableStateOf(initial?.targetCategory ?: SmsCategory.TRANSACTIONAL.name) }
    var reminderDelayHours by remember { mutableIntStateOf(initial?.reminderDelayHours ?: 4) }

    val parsedAmount = minAmountText.trim().toDoubleOrNull()?.takeIf { it > 0.0 }
    val draft = AutomationRuleEntity(
        id = initial?.id ?: 0L,
        name = name.trim().ifEmpty { "Custom Rule" },
        enabled = initial?.enabled ?: true,
        senderContains = senderContains.trim(),
        bodyContains = bodyContains.trim(),
        categoryFilter = selectedCategory,
        minAmountInr = parsedAmount,
        actionType = actionType,
        targetCategory = if (actionType == AutomationRuleAction.MOVE_CATEGORY) targetCategory else null,
        reminderDelayHours = reminderDelayHours,
        matchCount = initial?.matchCount ?: 0,
        createdAtMillis = initial?.createdAtMillis ?: System.currentTimeMillis()
    )
    // A non-blank but unparseable amount (e.g. ".") must block saving instead of silently dropping the
    // condition and broadening the rule.
    val amountInvalid = minAmountText.isNotBlank() && parsedAmount == null
    val canSave = InboxAutomationEngine.hasValidCondition(draft) && !amountInvalid

    val actionOptions = listOf(
        AutomationRuleAction.STAR to "Star",
        AutomationRuleAction.CREATE_REMINDER to "Remind",
        AutomationRuleAction.MOVE_TO_TRASH to "Trash",
        AutomationRuleAction.ARCHIVE to "Archive",
        AutomationRuleAction.MARK_READ to "Mark Read",
        AutomationRuleAction.MOVE_CATEGORY to "Move Tab"
    )
    val filterCategories = listOf(
        null to "Any",
        SmsCategory.TRANSACTIONAL.name to "Txn",
        SmsCategory.SERVICE.name to "Svc",
        SmsCategory.PROMOTIONAL.name to "Promo",
        SmsCategory.PERSONAL.name to "Personal",
        SmsCategory.OTP.name to "OTP"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        title = { Text(if (initial == null) "New Automation Rule" else "Edit Automation Rule") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Rule Name") },
                    placeholder = { Text("e.g., Star Big Bank Receipts") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_editor_name_input")
                )
                OutlinedTextField(
                    value = senderContains,
                    onValueChange = { senderContains = it },
                    label = { Text("Sender contains (optional, comma-separated)") },
                    placeholder = { Text("e.g., HDFCBK, AMEX") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_editor_sender_input")
                )
                OutlinedTextField(
                    value = bodyContains,
                    onValueChange = { bodyContains = it },
                    label = { Text("Message text contains (optional, comma-separated)") },
                    placeholder = { Text("e.g., credit card, bill due") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_editor_body_input")
                )
                OutlinedTextField(
                    value = minAmountText,
                    onValueChange = { input ->
                        val cleaned = input.filter { ch -> ch.isDigit() || ch == '.' }
                        if (cleaned.count { it == '.' } <= 1) minAmountText = cleaned
                    },
                    isError = amountInvalid,
                    label = { Text("Minimum Amount ₹ (optional)") },
                    placeholder = { Text("e.g., 5000") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rule_editor_amount_input")
                )

                Text(
                    text = "Match Category",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    filterCategories.forEach { (catKey, label) ->
                        FilterChip(
                            selected = selectedCategory == catKey,
                            onClick = { selectedCategory = catKey },
                            label = { Text(label) }
                        )
                    }
                }

                Text(
                    text = "Then Do Action",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    actionOptions.forEach { (actKey, label) ->
                        FilterChip(
                            selected = actionType == actKey,
                            onClick = { actionType = actKey },
                            label = { Text(label) },
                            modifier = Modifier.testTag("rule_editor_action_$actKey")
                        )
                    }
                }

                if (actionType == AutomationRuleAction.CREATE_REMINDER) {
                    Text(
                        text = "Remind After",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(1, 4, 12, 24).forEach { hrs ->
                            FilterChip(
                                selected = reminderDelayHours == hrs,
                                onClick = { reminderDelayHours = hrs },
                                label = { Text("${hrs}h") }
                            )
                        }
                    }
                }

                if (actionType == AutomationRuleAction.MOVE_CATEGORY) {
                    Text(
                        text = "Target Category",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        SmsCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = targetCategory == cat.name,
                                onClick = { targetCategory = cat.name },
                                label = { Text(cat.title) }
                            )
                        }
                    }
                }

                if (!canSave) {
                    Text(
                        text = if (amountInvalid) {
                            "Enter a valid minimum amount (e.g., 5000), or clear the field."
                        } else {
                            "Add at least one condition (sender, text keyword, category, or minimum amount)."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draft) },
                enabled = canSave,
                modifier = Modifier.testTag("automation_rule_save_button")
            ) {
                Text("Save Rule")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("automation_rule_cancel_button")
            ) {
                Text("Cancel")
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .semantics { testTagsAsResourceId = true }
            .testTag("automation_rule_editor_dialog")
    )
}

private fun formatHourLabel(hourOfDay: Int, minute: Int): String {
    val safeHr = hourOfDay.coerceIn(0, 23)
    val amPm = if (safeHr < 12) "AM" else "PM"
    val hr12 = when {
        safeHr == 0 -> 12
        safeHr > 12 -> safeHr - 12
        else -> safeHr
    }
    val minPadded = minute.coerceIn(0, 59).toString().padStart(2, '0')
    return "$hr12:$minPadded $amPm"
}

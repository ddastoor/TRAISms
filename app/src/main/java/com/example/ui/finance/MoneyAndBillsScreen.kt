package com.example.ui.finance

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CurrencyExchange
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.crypto.NotABillRule
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.SmsReminderScheduler
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.finance.AccountBalanceSnapshot
import com.example.domain.finance.BillRadarItem
import com.example.domain.finance.BillRadarStatus
import com.example.domain.finance.CurrencyTotalSummary
import com.example.domain.finance.DetectedSubscriptionItem
import com.example.domain.finance.ExpensePackAndSplitEngine
import com.example.domain.finance.MerchantSpendSummary
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.MoneyRadarSnapshot
import com.example.domain.finance.MoneyTransactionItem
import com.example.domain.finance.PendingRefundItem
import com.example.domain.finance.PendingRefundSnapshot
import com.example.domain.finance.PendingRefundStatus
import com.example.domain.finance.PendingRefundTrackerEngine
import com.example.domain.finance.RecurringSubscriptionSummary
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.domain.finance.SubscriptionKind
import com.example.domain.finance.SubscriptionRadarSnapshot
import com.example.data.crypto.ReminderDestination
import com.example.ui.common.AutoShrinkText
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.common.SmsReminderDialog
import com.example.ui.common.copyPlainTextToClipboard
import com.example.ui.common.twoLineTopAppBarHeight
import com.example.ui.theme.JetBrainsMonoFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalLayoutApi::class,
    ExperimentalComposeUiApi::class
)
@Composable
fun MoneyAndBillsScreen(
    snapshot: MoneyRadarSnapshot,
    subscriptionSnapshot: SubscriptionRadarSnapshot = SubscriptionAndAutoPayEngine.analyze(emptyList()),
    refundSnapshot: PendingRefundSnapshot = PendingRefundTrackerEngine.analyze(emptyList()),
    nicknamesBySender: Map<String, String> = emptyMap(),
    initialTabIndex: Int = 0,
    initialShowPackDialog: Boolean = false,
    onBack: () -> Unit,
    onSelectPeriod: (MoneyPeriod) -> Unit,
    onSelectAccount: (String?) -> Unit,
    onOpenThreadMessage: (threadKey: String, messageId: Long) -> Unit,
    onMarkBillPaid: (messageId: Long, threadKey: String) -> Unit,
    onMarkBillUnpaid: (messageId: Long, threadKey: String) -> Unit,
    onClearBillOverride: (messageId: Long) -> Unit,
    onShareSplitSms: (String) -> Unit = {},
    onSetSmsReminder: (
        message: SmsMessageEntity,
        senderDisplay: String,
        noteText: String,
        remindAtMillis: Long,
        onComplete: (Result<SmsReminderEntity>) -> Unit
    ) -> Unit = { _, _, _, _, cb -> cb(Result.failure(UnsupportedOperationException("Reminders unavailable"))) },
    onWriteExportToUri: (Uri, ExportFormat, String, List<ExportableMessage>, (Result<Int>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(UnsupportedOperationException("Export unavailable")))
    },
    reminderDestination: ReminderDestination = ReminderDestination.IN_APP,
    onUpdateReminderDestination: (ReminderDestination) -> Unit = {},
    onMarkRefundCredited: (messageId: Long) -> Unit = {},
    onDismissRefund: (messageId: Long) -> Unit = {},
    onExcludeTransaction: ((messageId: Long) -> Unit)? = null,
    onRestoreExcludedTransaction: ((messageId: Long) -> Unit)? = null,
    confirmedUnusualDebitIds: Set<Long> = emptySet(),
    onConfirmUnusualDebit: (Long) -> Unit = {},
    monthlyBudgets: Map<String, Double> = emptyMap(),
    onSaveMonthlyBudgets: (Map<String, Double>) -> Unit = {},
    notABillRules: List<NotABillRule> = emptyList(),
    onMarkNotABill: ((BillRadarItem) -> NotABillRule)? = null,
    onForgetNotABill: (NotABillRule) -> Unit = {}
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTab by rememberSaveable { mutableIntStateOf(initialTabIndex.coerceIn(0, 3)) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showPackSplitDialog by remember { mutableStateOf(initialShowPackDialog) }
    var showExcludedDialog by remember { mutableStateOf(false) }
    var showNotABillDialog by remember { mutableStateOf(false) }
    // Saveable: rotating/theme change while the system "Save as" picker is open must not write an empty file.
    var pendingSaveFormat by rememberSaveable { mutableStateOf<ExportFormat?>(null) }
    var remindBillTarget by remember { mutableStateOf<BillRadarItem?>(null) }
    var remindSubscriptionTarget by remember { mutableStateOf<DetectedSubscriptionItem?>(null) }
    var remindLifeAdminTarget by remember { mutableStateOf<LifeAdminReminderRequest?>(null) }
    var showBudgetsDialog by remember { mutableStateOf(false) }
    var remindRefundTarget by remember { mutableStateOf<PendingRefundItem?>(null) }

    fun showNotice(message: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val exportablePeriodMessages = remember(snapshot.transactions, nicknamesBySender) {
        snapshot.transactions.map { tx ->
            val msg = tx.sourceMessage
            ExportableMessage(
                id = msg.id,
                timestampMillis = msg.timestampMillis,
                rawAddress = msg.rawAddress,
                contactName = msg.contactName,
                nickname = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
                    ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)],
                category = msg.category,
                isIncoming = msg.isIncoming,
                extractedOtp = msg.extractedOtp,
                body = msg.body,
                mmsSubject = msg.mmsSubject
            )
        }
    }

    val exportableUnpaidBillMessages = remember(snapshot.bills, nicknamesBySender) {
        snapshot.bills
            .filter { it.status == BillRadarStatus.OVERDUE || it.status == BillRadarStatus.UPCOMING }
            .map { bill ->
                val msg = bill.sourceMessage
                ExportableMessage(
                    id = msg.id,
                    timestampMillis = msg.timestampMillis,
                    rawAddress = msg.rawAddress,
                    contactName = msg.contactName,
                    nickname = nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.threadKey)]
                        ?: nicknamesBySender[PowerSearchMatcher.canonicalKey(msg.rawAddress)],
                    category = msg.category,
                    isIncoming = msg.isIncoming,
                    extractedOtp = msg.extractedOtp,
                    body = msg.body,
                    mmsSubject = msg.mmsSubject
                )
            }
    }

    val saveExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fmt = pendingSaveFormat
        pendingSaveFormat = null
        if (uri != null && fmt != null) {
            onWriteExportToUri(
                uri,
                fmt,
                "MySms Money Statement (${snapshot.period.label})",
                exportablePeriodMessages
            ) { res ->
                showNotice(
                    if (res.isSuccess) "Saved ${res.getOrDefault(0)} transaction(s)"
                    else res.exceptionOrNull()?.message ?: "Export failed"
                )
            }
        }
    }

    fun buildStatementSummaryText(): String {
        val primary = snapshot.primaryCurrencySummary
        return buildString {
            appendLine("MySms Offline Money & Bill Summary (${snapshot.period.label})")
            appendLine("Spent (${primary.currencyCode}): ${MoneyAndBillAnalyticsEngine.formatMoney(primary.totalDebit, primary.currencyCode, primary.symbol)} (${primary.debitCount} debits)")
            appendLine("Received (${primary.currencyCode}): ${MoneyAndBillAnalyticsEngine.formatMoney(primary.totalCredit, primary.currencyCode, primary.symbol)} (${primary.creditCount} credits)")
            appendLine("Net (${primary.currencyCode}): ${MoneyAndBillAnalyticsEngine.formatMoney(primary.net, primary.currencyCode, primary.symbol)}")
            if (snapshot.foreignCurrencySummaries.isNotEmpty()) {
                appendLine()
                appendLine("Other Currencies:")
                snapshot.foreignCurrencySummaries.forEach { fc ->
                    appendLine("- ${fc.currencyCode}: Spent ${MoneyAndBillAnalyticsEngine.formatMoney(fc.totalDebit, fc.currencyCode, fc.symbol)}, Received ${MoneyAndBillAnalyticsEngine.formatMoney(fc.totalCredit, fc.currencyCode, fc.symbol)}")
                }
            }
            val unpaid = snapshot.bills.filter { it.status == BillRadarStatus.OVERDUE || it.status == BillRadarStatus.UPCOMING }
            if (unpaid.isNotEmpty()) {
                appendLine()
                appendLine("Unpaid Bills (${unpaid.size}):")
                unpaid.take(10).forEach { b ->
                    val amtStr = b.amount?.let { MoneyAndBillAnalyticsEngine.formatMoney(it, b.currencyCode, b.currencySymbol) } ?: "Amount N/A"
                    appendLine("- ${b.billerTitle}: $amtStr (${b.status.name})")
                }
            }
        }.trim()
    }

    val unpaidCount = remember(snapshot.bills) {
        snapshot.bills.count { it.status == BillRadarStatus.OVERDUE || it.status == BillRadarStatus.UPCOMING }
    }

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
                            modifier = Modifier.testTag("money_bills_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    },
                    title = {
                        Column {
                            AutoShrinkText(
                                text = stringResource(R.string.money_and_bills_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "100% offline • SQLCipher vault",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showPackSplitDialog = true },
                            modifier = Modifier.testTag("money_pack_split_action")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ReceiptLong,
                                contentDescription = "Expense Pack & Bill Split"
                            )
                        }
                        IconButton(
                            onClick = { showExportDialog = true },
                            modifier = Modifier.testTag("money_export_action")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Download,
                                contentDescription = "Export & Google Suite Actions"
                            )
                        }
                    }
                )
                PrimaryScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    edgePadding = 12.dp
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = {
                            Text(
                                text = "Overview",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("money_tab_overview")
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = {
                            Text(
                                text = if (unpaidCount > 0) "Bills ($unpaidCount)" else "Bills",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("money_tab_bills")
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = {
                            Text(
                                text = if (subscriptionSnapshot.totalTrackedCount > 0) {
                                    "Subs (${subscriptionSnapshot.totalTrackedCount})"
                                } else {
                                    "Subs"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("money_tab_subscriptions")
                    )
                    Tab(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        text = {
                            Text(
                                text = if (refundSnapshot.activeCount > 0) {
                                    "Refunds (${refundSnapshot.activeCount})"
                                } else {
                                    "Refunds"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        modifier = Modifier.testTag("money_tab_refunds")
                    )
                }
            }
        },
        modifier = Modifier
            .fillMaxSize()
            .testTag("money_and_bills_screen")
    ) { innerPadding ->
        when (selectedTab) {
            0 -> MoneyOverviewTab(
                snapshot = snapshot,
                refundSnapshot = refundSnapshot,
                onOpenRefundsTab = { selectedTab = 3 },
                onSelectPeriod = onSelectPeriod,
                onSelectAccount = onSelectAccount,
                onOpenThreadMessage = onOpenThreadMessage,
                onRemindLifeAdmin = { remindLifeAdminTarget = it },
                confirmedUnusualDebitIds = confirmedUnusualDebitIds,
                onConfirmUnusualDebit = onConfirmUnusualDebit,
                monthlyBudgets = monthlyBudgets,
                onEditBudgets = { showBudgetsDialog = true },
                onCopyText = { value ->
                    copyPlainTextToClipboard(context, "MySms", value)
                    showNotice("Copied $value")
                },
                onOpenPackSplit = { showPackSplitDialog = true },
                onOpenGoogleSheets = {
                    val res = MessageExportEngine.launchOpenInGoogleSheets(
                        context = context,
                        fileNamePrefix = "mysms_money_${snapshot.period.name.lowercase(Locale.ROOT)}",
                        title = "MySms Money Statement (${snapshot.period.label})",
                        messages = exportablePeriodMessages
                    )
                    res.onFailure { err -> showNotice(err.message ?: "No transactional rows to open in Sheets") }
                },
                onEmailGmail = {
                    val res = MessageExportEngine.launchEmailMoneyStatementViaGmail(
                        context = context,
                        fileNamePrefix = "mysms_money_${snapshot.period.name.lowercase(Locale.ROOT)}",
                        subject = "MySms Money Statement — ${snapshot.period.label}",
                        summaryBody = buildStatementSummaryText(),
                        messages = exportablePeriodMessages
                    )
                    res.onFailure { err -> showNotice(err.message ?: "No email app available") }
                },
                onExcludeTransaction = onExcludeTransaction?.let { excludeHandler ->
                    { tx ->
                        excludeHandler(tx.messageId)
                        scope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val res = snackbarHostState.showSnackbar(
                                message = "Excluded \"${tx.merchant}\" from Spend",
                                actionLabel = if (onRestoreExcludedTransaction != null) "Undo" else null
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                onRestoreExcludedTransaction?.invoke(tx.messageId)
                            }
                        }
                    }
                },
                onOpenExcludedDialog = if (snapshot.excludedTransactions.isNotEmpty() && onRestoreExcludedTransaction != null) {
                    { showExcludedDialog = true }
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
            1 -> BillsAndSubscriptionsTab(
                bills = snapshot.bills,
                recurring = snapshot.recurringSubscriptions,
                onBatchExportCalendar = {
                    val res = MessageExportEngine.launchOpenInGoogleCalendar(
                        context = context,
                        fileNamePrefix = "mysms_upcoming_bills",
                        title = "MySms Upcoming Bills",
                        messages = exportableUnpaidBillMessages
                    )
                    res.onFailure { err -> showNotice(err.message ?: "No upcoming bill dates found for Calendar") }
                },
                onEmailBillsGmail = {
                    val res = MessageExportEngine.launchEmailMoneyStatementViaGmail(
                        context = context,
                        fileNamePrefix = "mysms_bills_summary",
                        subject = "MySms Upcoming Bills Summary",
                        summaryBody = buildStatementSummaryText(),
                        messages = exportableUnpaidBillMessages
                    )
                    res.onFailure { err -> showNotice(err.message ?: "No email app available") }
                },
                onPayUpi = { bill ->
                    if (!AppIntegrationHelper.launchBillUpiOrGpay(context, bill.upiPayUri)) {
                        showNotice("No UPI app available")
                    }
                },
                onRemindBill = { bill -> remindBillTarget = bill },
                onAddBillToCalendar = { bill ->
                    val startMillis = bill.dueDateMillis ?: (System.currentTimeMillis() + 24L * 60L * 60L * 1000L)
                    val amtStr = bill.amount?.let {
                        MoneyAndBillAnalyticsEngine.formatMoney(it, bill.currencyCode, bill.currencySymbol)
                    }.orEmpty()
                    val title = if (amtStr.isNotEmpty()) "Bill Due: ${bill.billerTitle} ($amtStr)" else "Bill Due: ${bill.billerTitle}"
                    val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                        context = context,
                        title = title,
                        description = bill.snippet,
                        startMillis = startMillis
                    )
                    if (!launched) {
                        showNotice("No calendar app available")
                    }
                },
                onMarkPaid = { bill ->
                    onMarkBillPaid(bill.messageId, bill.threadKey)
                    showNotice("Marked ${bill.billerTitle} as paid")
                },
                onMarkUnpaid = { bill ->
                    onMarkBillUnpaid(bill.messageId, bill.threadKey)
                    showNotice("Kept ${bill.billerTitle} as unpaid")
                },
                onClearOverride = { bill ->
                    onClearBillOverride(bill.messageId)
                    showNotice("Restored ${bill.billerTitle} to unpaid")
                },
                onNotABill = onMarkNotABill?.let { mark ->
                    { bill ->
                        val rule = mark(bill)
                        scope.launch {
                            snackbarHostState.currentSnackbarData?.dismiss()
                            val res = snackbarHostState.showSnackbar(
                                message = "Removed from Bills. Messages like this from ${bill.billerTitle} won't show as bills.",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long
                            )
                            if (res == SnackbarResult.ActionPerformed) onForgetNotABill(rule)
                        }
                    }
                },
                notABillCount = notABillRules.size,
                onOpenNotABillDialog = { showNotABillDialog = true },
                onOpenSms = onOpenThreadMessage,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
            2 -> MoneySubscriptionsTab(
                snapshot = subscriptionSnapshot,
                onRemindSub = { sub -> remindSubscriptionTarget = sub },
                onAddSubToCalendar = { sub ->
                    val startMillis = sub.nextExpectedMillis ?: (System.currentTimeMillis() + 24L * 60L * 60L * 1000L)
                    val amtStr = MoneyAndBillAnalyticsEngine.formatMoney(sub.latestAmount, sub.currencyCode, sub.symbol)
                    val title = "${sub.kind.label}: ${sub.billerTitle} ($amtStr)"
                    val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                        context = context,
                        title = title,
                        description = sub.snippet,
                        startMillis = startMillis
                    )
                    if (!launched) {
                        showNotice("No calendar app available")
                    }
                },
                onOpenSms = onOpenThreadMessage,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
            else -> MoneyRefundsTab(
                snapshot = refundSnapshot,
                onMarkCredited = { item ->
                    onMarkRefundCredited(item.sourceMessage.id)
                    showNotice("Marked ${item.merchantTitle} refund as credited")
                },
                onRemindRefund = { item -> remindRefundTarget = item },
                onDismissRefund = { item ->
                    onDismissRefund(item.sourceMessage.id)
                    showNotice("Dismissed ${item.merchantTitle} refund")
                },
                onOpenSms = onOpenThreadMessage,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            )
        }
    }

    if (showExportDialog) {
        FullWidthAlertDialog(
            onDismissRequest = { showExportDialog = false },
            icon = { Icon(Icons.Outlined.Download, contentDescription = null) },
            title = { Text("Export & Google Suite") },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = "100% offline actions for ${snapshot.period.label} (${exportablePeriodMessages.size} transaction(s)).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            showExportDialog = false
                            val res = MessageExportEngine.launchOpenInGoogleSheets(
                                context = context,
                                fileNamePrefix = "mysms_money_${snapshot.period.name.lowercase(Locale.ROOT)}",
                                title = "MySms Money Statement (${snapshot.period.label})",
                                messages = exportablePeriodMessages
                            )
                            res.onFailure { err -> showNotice(err.message ?: "No transactional rows found") }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_open_sheets_button")
                    ) {
                        Icon(Icons.Outlined.TableChart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Ledger as Spreadsheet")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            val res = MessageExportEngine.launchEmailMoneyStatementViaGmail(
                                context = context,
                                fileNamePrefix = "mysms_money_${snapshot.period.name.lowercase(Locale.ROOT)}",
                                subject = "MySms Money Statement — ${snapshot.period.label}",
                                summaryBody = buildStatementSummaryText(),
                                messages = exportablePeriodMessages
                            )
                            res.onFailure { err -> showNotice(err.message ?: "No email app available") }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_email_gmail_button")
                    ) {
                        Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Email Statement")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            val res = MessageExportEngine.launchOpenInGoogleCalendar(
                                context = context,
                                fileNamePrefix = "mysms_upcoming_bills",
                                title = "MySms Upcoming Bills",
                                messages = exportableUnpaidBillMessages
                            )
                            res.onFailure { err -> showNotice(err.message ?: "No upcoming bill due dates found") }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_export_bills_calendar_button")
                    ) {
                        Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export Upcoming Bills to Calendar")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            val copied = MessageExportEngine.copyLedgerTsvToClipboard(
                                context = context,
                                messages = exportablePeriodMessages,
                                includeHeader = true
                            )
                            showNotice(
                                when {
                                    copied > 0 -> "Copied $copied ledger row(s) as TSV"
                                    copied < 0 -> "Too many rows for the clipboard. Use Open in Sheets or CSV export."
                                    else -> "No transactional rows found to copy"
                                }
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_copy_tsv_button")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Ledger Table (TSV)")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            pendingSaveFormat = ExportFormat.CSV
                            saveExportLauncher.launch(
                                MessageExportEngine.buildSuggestedFileName("mysms_money_${snapshot.period.name.lowercase(Locale.ROOT)}", ExportFormat.CSV)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_save_csv_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save CSV Statement")
                    }
                    OutlinedButton(
                        onClick = {
                            showExportDialog = false
                            pendingSaveFormat = ExportFormat.PDF
                            saveExportLauncher.launch(
                                MessageExportEngine.buildSuggestedFileName("mysms_money_${snapshot.period.name.lowercase(Locale.ROOT)}", ExportFormat.PDF)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_save_pdf_button")
                    ) {
                        Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save PDF Statement")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showExportDialog = false },
                    modifier = Modifier.testTag("money_export_close_button")
                ) {
                    Text("Close")
                }
            },
            modifier = Modifier
                .semantics { testTagsAsResourceId = true }
                .testTag("money_export_dialog")
        )
    }

    if (showPackSplitDialog) {
        ExpensePackAndSplitDialog(
            transactions = snapshot.transactions,
            onDismiss = { showPackSplitDialog = false },
            onShareSplitSms = { formattedText ->
                showPackSplitDialog = false
                onShareSplitSms(formattedText)
            },
            onNotice = { msg -> showNotice(msg) }
        )
    }

    if (showBudgetsDialog) {
        SetBudgetsDialog(
            budgets = monthlyBudgets,
            onDismiss = { showBudgetsDialog = false },
            onSave = { budgets ->
                showBudgetsDialog = false
                onSaveMonthlyBudgets(budgets)
                showNotice(if (budgets.isEmpty()) "Budgets cleared" else "Budgets saved")
            }
        )
    }

    remindLifeAdminTarget?.let { request ->
        SmsReminderDialog(
            senderDisplay = request.title,
            messagePreview = request.message.body,
            existingReminder = null,
            defaultNote = request.note,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { remindLifeAdminTarget = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                remindLifeAdminTarget = null
                val finalNote = noteText.ifBlank { request.note }
                onSetSmsReminder(request.message, request.title, finalNote, remindAtMillis) { result ->
                    if (result.isSuccess && alsoSetClockAlarm) {
                        val label = SmsReminderScheduler.buildReminderSummaryLabel(request.title, request.message.body, finalNote)
                        SmsReminderScheduler.launchSystemClockAlarm(context, remindAtMillis, label)
                    }
                    showNotice(
                        if (result.isSuccess) "Reminder set for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                        else result.exceptionOrNull()?.message ?: "Could not save reminder"
                    )
                }
            },
            suggestedRemindAtMillis = request.suggestedRemindAtMillis
        )
    }

    remindSubscriptionTarget?.let { sub ->
        val amtStr = MoneyAndBillAnalyticsEngine.formatMoney(sub.latestAmount, sub.currencyCode, sub.symbol)
        val defaultSubNote = "Review ${sub.billerTitle} (${sub.kind.label} • $amtStr)"
        SmsReminderDialog(
            senderDisplay = sub.billerTitle,
            messagePreview = sub.snippet,
            existingReminder = null,
            defaultNote = defaultSubNote,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { remindSubscriptionTarget = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                remindSubscriptionTarget = null
                val finalNote = noteText.ifBlank { defaultSubNote }
                onSetSmsReminder(sub.sourceMessage, sub.billerTitle, finalNote, remindAtMillis) { result ->
                    if (result.isSuccess && alsoSetClockAlarm) {
                        val label = SmsReminderScheduler.buildReminderSummaryLabel(sub.billerTitle, sub.snippet, finalNote)
                        SmsReminderScheduler.launchSystemClockAlarm(context, remindAtMillis, label)
                    }
                    showNotice(
                        if (result.isSuccess) "Reminder set for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                        else result.exceptionOrNull()?.message ?: "Could not save reminder"
                    )
                }
            },
            onAddToCalendar = { remindAtMillis, noteText ->
                val finalNote = noteText.ifBlank { defaultSubNote }
                val title = SmsReminderScheduler.buildReminderSummaryLabel(sub.billerTitle, sub.snippet, finalNote)
                val desc = SmsReminderScheduler.buildCalendarDescription(sub.billerTitle, sub.snippet, finalNote)
                val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                    context = context,
                    title = title,
                    description = desc,
                    startMillis = remindAtMillis
                )
                if (launched) {
                    remindSubscriptionTarget = null
                    showNotice("Opening Calendar for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}")
                }
                launched
            }
        )
    }

    remindBillTarget?.let { bill ->
        val amtStr = bill.amount?.let {
            MoneyAndBillAnalyticsEngine.formatMoney(it, bill.currencyCode, bill.currencySymbol)
        }.orEmpty()
        val defaultBillNote = if (amtStr.isNotEmpty()) {
            "Pay ${bill.billerTitle} bill ($amtStr)"
        } else {
            "Pay ${bill.billerTitle} bill"
        }
        SmsReminderDialog(
            senderDisplay = bill.billerTitle,
            messagePreview = bill.snippet,
            existingReminder = null,
            defaultNote = defaultBillNote,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { remindBillTarget = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                remindBillTarget = null
                val finalNote = noteText.ifBlank { defaultBillNote }
                onSetSmsReminder(bill.sourceMessage, bill.billerTitle, finalNote, remindAtMillis) { result ->
                    if (result.isSuccess && alsoSetClockAlarm) {
                        val label = SmsReminderScheduler.buildReminderSummaryLabel(bill.billerTitle, bill.snippet, finalNote)
                        SmsReminderScheduler.launchSystemClockAlarm(context, remindAtMillis, label)
                    }
                    showNotice(
                        if (result.isSuccess) "Bill reminder set for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                        else result.exceptionOrNull()?.message ?: "Could not save reminder"
                    )
                }
            },
            onAddToCalendar = { remindAtMillis, noteText ->
                val finalNote = noteText.ifBlank { defaultBillNote }
                val title = SmsReminderScheduler.buildReminderSummaryLabel(bill.billerTitle, bill.snippet, finalNote)
                val desc = SmsReminderScheduler.buildCalendarDescription(bill.billerTitle, bill.snippet, finalNote)
                val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                    context = context,
                    title = title,
                    description = desc,
                    startMillis = remindAtMillis
                )
                if (launched) {
                    remindBillTarget = null
                    showNotice("Opening Calendar for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}")
                }
                launched
            }
        )
    }

    remindRefundTarget?.let { refund ->
        val amtStr = MoneyAndBillAnalyticsEngine.formatMoney(
            refund.amount,
            refund.currencyCode,
            refund.currencySymbol
        )
        val defaultRefundNote = "Check refund of $amtStr from ${refund.merchantTitle}"
        SmsReminderDialog(
            senderDisplay = refund.merchantTitle,
            messagePreview = refund.sourceMessage.body,
            existingReminder = null,
            defaultNote = defaultRefundNote,
            initialDestination = reminderDestination,
            onDestinationChanged = onUpdateReminderDestination,
            onDismiss = { remindRefundTarget = null },
            onConfirm = { remindAtMillis, noteText, alsoSetClockAlarm ->
                remindRefundTarget = null
                val finalNote = noteText.ifBlank { defaultRefundNote }
                onSetSmsReminder(refund.sourceMessage, refund.merchantTitle, finalNote, remindAtMillis) { result ->
                    if (result.isSuccess && alsoSetClockAlarm) {
                        val label = SmsReminderScheduler.buildReminderSummaryLabel(
                            refund.merchantTitle,
                            refund.sourceMessage.body,
                            finalNote
                        )
                        SmsReminderScheduler.launchSystemClockAlarm(context, remindAtMillis, label)
                    }
                    showNotice(
                        if (result.isSuccess) "Refund reminder set for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}"
                        else result.exceptionOrNull()?.message ?: "Could not save reminder"
                    )
                }
            },
            onAddToCalendar = { remindAtMillis, noteText ->
                val finalNote = noteText.ifBlank { defaultRefundNote }
                val title = SmsReminderScheduler.buildReminderSummaryLabel(
                    refund.merchantTitle,
                    refund.sourceMessage.body,
                    finalNote
                )
                val desc = SmsReminderScheduler.buildCalendarDescription(
                    refund.merchantTitle,
                    refund.sourceMessage.body,
                    finalNote
                )
                val launched = SmsReminderScheduler.launchAddReminderToCalendar(
                    context = context,
                    title = title,
                    description = desc,
                    startMillis = remindAtMillis
                )
                if (launched) {
                    remindRefundTarget = null
                    showNotice("Opening Calendar for ${SmsReminderScheduler.formatCompactPillTime(remindAtMillis)}")
                }
                launched
            }
        )
    }

    if (showExcludedDialog && onRestoreExcludedTransaction != null) {
        FullWidthAlertDialog(
            onDismissRequest = { showExcludedDialog = false },
            title = {
                Text(
                    text = "Excluded Transactions (${snapshot.excludedTransactions.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                if (snapshot.excludedTransactions.isEmpty()) {
                    Text(
                        text = "No excluded transactions.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        snapshot.excludedTransactions.forEach { ex ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.padding(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ex.merchant,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = MoneyAndBillAnalyticsEngine.formatMoney(
                                                ex.amount,
                                                ex.currencyCode,
                                                ex.currencySymbol
                                            ),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            onRestoreExcludedTransaction(ex.messageId)
                                            showNotice("Restored \"${ex.merchant}\"")
                                        },
                                        modifier = Modifier.testTag("money_tx_restore_${ex.messageId}")
                                    ) {
                                        Text("Restore")
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { showExcludedDialog = false },
                    modifier = Modifier.testTag("money_excluded_dialog_close")
                ) {
                    Text("Close")
                }
            },
            modifier = Modifier.testTag("money_excluded_dialog")
        )
    }

    if (showNotABillDialog) {
        NotABillDialog(
            rules = notABillRules,
            onForget = { rule ->
                onForgetNotABill(rule)
                showNotice("${rule.senderLabel} messages can show as bills again")
            },
            onDismiss = { showNotABillDialog = false }
        )
    }
}

/** The "Not a bill" choices, newest first, each with a way back. */
@Composable
private fun NotABillDialog(
    rules: List<NotABillRule>,
    onForget: (NotABillRule) -> Unit,
    onDismiss: () -> Unit
) {
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Not bills (${rules.size})",
                style = MaterialTheme.typography.titleMedium,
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
                    text = "Messages like these never show as bills. Bring one back if you removed it by mistake.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rules.isEmpty()) {
                    Text(
                        text = "Nothing here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("not_a_bill_dialog_empty")
                    )
                }
                rules.asReversed().forEachIndexed { index, rule ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(start = 10.dp, top = 8.dp, end = 4.dp, bottom = 2.dp)) {
                            Text(
                                text = rule.senderLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = rule.sample,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(
                                onClick = { onForget(rule) },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .testTag("not_a_bill_forget_$index")
                            ) {
                                Text("Show as bills again")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("not_a_bill_dialog_close")) {
                Text("Close")
            }
        },
        modifier = Modifier.testTag("not_a_bill_dialog")
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoneyOverviewTab(
    snapshot: MoneyRadarSnapshot,
    refundSnapshot: PendingRefundSnapshot,
    onOpenRefundsTab: () -> Unit,
    onSelectPeriod: (MoneyPeriod) -> Unit,
    onSelectAccount: (String?) -> Unit,
    onOpenThreadMessage: (threadKey: String, messageId: Long) -> Unit,
    onOpenPackSplit: () -> Unit,
    onOpenGoogleSheets: () -> Unit,
    onEmailGmail: () -> Unit,
    onExcludeTransaction: ((MoneyTransactionItem) -> Unit)? = null,
    onOpenExcludedDialog: (() -> Unit)? = null,
    onRemindLifeAdmin: (LifeAdminReminderRequest) -> Unit = {},
    onCopyText: (String) -> Unit = {},
    confirmedUnusualDebitIds: Set<Long> = emptySet(),
    onConfirmUnusualDebit: (Long) -> Unit = {},
    monthlyBudgets: Map<String, Double> = emptyMap(),
    onEditBudgets: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .testTag("money_overview_list")
    ) {
        item(key = "period_selector") {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(MoneyPeriod.entries) { period ->
                    FilterChip(
                        selected = snapshot.period == period,
                        onClick = { onSelectPeriod(period) },
                        label = { Text(period.label, maxLines = 1, softWrap = false) },
                        modifier = Modifier.testTag("money_period_${period.name}")
                    )
                }
            }
        }

        item(key = "primary_summary") {
            PrimaryCurrencySummaryCard(
                summary = snapshot.primaryCurrencySummary,
                periodLabel = snapshot.period.label,
                selectedAccount = snapshot.selectedAccountLast4
            )
        }

        if (snapshot.accountBalances.isNotEmpty()) {
            item(key = "account_balances") {
                AccountBalancesCard(
                    balances = snapshot.accountBalances,
                    onOpenBalanceMessage = { onOpenThreadMessage(it.threadKey, it.messageId) }
                )
            }
        }

        item(key = "monthly_budgets") {
            MonthlyBudgetsCard(
                budgets = monthlyBudgets,
                spend = snapshot.thisMonthBudgetSpend,
                onEdit = onEditBudgets
            )
        }

        val lifeAdmin = snapshot.lifeAdmin
        if (lifeAdmin.renewals.isNotEmpty() || lifeAdmin.returnWindows.isNotEmpty()) {
            item(key = "renewals_and_returns") {
                RenewalsAndReturnsCard(
                    renewals = lifeAdmin.renewals,
                    returnWindows = lifeAdmin.returnWindows,
                    onOpenMessage = { msg -> onOpenThreadMessage(msg.threadKey, msg.id) },
                    onRemind = onRemindLifeAdmin
                )
            }
        }
        if (lifeAdmin.complaints.isNotEmpty()) {
            item(key = "complaints_tickets") {
                ComplaintsCard(
                    complaints = lifeAdmin.complaints,
                    nowMillis = remember(lifeAdmin) { System.currentTimeMillis() },
                    onOpenMessage = { msg -> onOpenThreadMessage(msg.threadKey, msg.id) },
                    onCopyNumber = onCopyText,
                    onRemind = onRemindLifeAdmin
                )
            }
        }
        lifeAdmin.gasCylinder?.let { gas ->
            item(key = "gas_cylinder") {
                GasCylinderCard(
                    status = gas,
                    onOpenMessage = { msg -> onOpenThreadMessage(msg.threadKey, msg.id) },
                    onCopyBookingNumber = onCopyText,
                    onRemind = onRemindLifeAdmin
                )
            }
        }

        if (refundSnapshot.activeCount > 0) {
            item(key = "overview_refunds_summary") {
                val hasOverdue = refundSnapshot.overdueCount > 0
                Surface(
                    onClick = onOpenRefundsTab,
                    color = if (hasOverdue) {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f)
                    },
                    contentColor = if (hasOverdue) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("overview_refunds_summary_pill")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CurrencyExchange,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hasOverdue) {
                                    "${refundSnapshot.activeCount} pending refund${if (refundSnapshot.activeCount == 1) "" else "s"} (${refundSnapshot.overdueCount} overdue >7d)"
                                } else {
                                    "${refundSnapshot.activeCount} pending refund${if (refundSnapshot.activeCount == 1) "" else "s"} tracked"
                                },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                            if (refundSnapshot.totalPendingInr > 0.0) {
                                Text(
                                    text = "Expected: ${MoneyAndBillAnalyticsEngine.formatMoney(refundSnapshot.totalPendingInr, "INR", "₹")} • Tap to review",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        if (snapshot.foreignCurrencySummaries.isNotEmpty()) {
            item(key = "foreign_currencies") {
                ForeignCurrenciesCard(summaries = snapshot.foreignCurrencySummaries)
            }
        }

        // Keep the chip row (and its "All Accounts" reset) visible while a filter is active, even when the
        // selected account has no transactions in the current period; otherwise the filter cannot be cleared.
        if (snapshot.accountBreakdowns.isNotEmpty() || snapshot.selectedAccountLast4 != null) {
            item(key = "account_chips") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Filter by Account / Card",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("money_account_chips_row")
                    ) {
                        item(key = "all_accounts") {
                            FilterChip(
                                selected = snapshot.selectedAccountLast4 == null,
                                onClick = { onSelectAccount(null) },
                                label = { Text("All Accounts") },
                                modifier = Modifier.testTag("money_account_chip_all")
                            )
                        }
                        items(snapshot.accountBreakdowns, key = { "${it.accountLast4}_${it.currencyCode}" }) { acc ->
                            val spendLabel = MoneyAndBillAnalyticsEngine.formatMoney(
                                acc.totalDebit,
                                acc.currencyCode,
                                acc.symbol
                            )
                            FilterChip(
                                selected = snapshot.selectedAccountLast4 == acc.accountLast4,
                                onClick = { onSelectAccount(acc.accountLast4) },
                                label = { Text("••${acc.accountLast4} ($spendLabel)") },
                                modifier = Modifier.testTag("money_account_chip_${acc.accountLast4}")
                            )
                        }
                    }
                }
            }
        }

        item(key = "quick_workspace_actions") {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onOpenPackSplit,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("money_quick_pack_split_button")
                ) {
                    Icon(Icons.Outlined.ReceiptLong, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pack & Split", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onOpenGoogleSheets,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("money_quick_sheets_button")
                ) {
                    Icon(Icons.Outlined.TableChart, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Spreadsheet", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedButton(
                    onClick = onEmailGmail,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("money_quick_gmail_button")
                ) {
                    Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Email", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (snapshot.topMerchants.isNotEmpty()) {
            item(key = "top_merchants") {
                TopMerchantsCard(merchants = snapshot.topMerchants)
            }
        }

        if (snapshot.transactions.isEmpty()) {
            item(key = "empty_overview") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp, horizontal = 16.dp)
                        .testTag("money_overview_empty_state")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AccountBalanceWallet,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "No transactions in ${snapshot.period.label}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Switch period above or sync device bank/UPI SMS to inspect offline spend and credits.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (onOpenExcludedDialog != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = onOpenExcludedDialog,
                            modifier = Modifier.testTag("money_excluded_chip")
                        ) {
                            Text("Excluded (${snapshot.excludedTransactions.size})")
                        }
                    }
                }
            }
        } else {
            item(key = "tx_header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp)
                ) {
                    Text(
                        text = "Transactions (${snapshot.transactions.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    if (onOpenExcludedDialog != null) {
                        TextButton(
                            onClick = onOpenExcludedDialog,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("money_excluded_chip")
                        ) {
                            Text(
                                text = "Excluded (${snapshot.excludedTransactions.size})",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
            items(snapshot.transactions, key = { "tx_${it.messageId}" }) { tx ->
                TransactionRowCard(
                    tx = tx,
                    onClick = { onOpenThreadMessage(tx.threadKey, tx.messageId) },
                    onExclude = onExcludeTransaction?.let { handler -> { handler(tx) } },
                    showUnusualFlag = tx.messageId !in confirmedUnusualDebitIds,
                    onConfirmItWasMe = { onConfirmUnusualDebit(tx.messageId) }
                )
            }
        }
    }
}

@Composable
private fun PrimaryCurrencySummaryCard(
    summary: CurrencyTotalSummary,
    periodLabel: String,
    selectedAccount: String?
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("money_summary_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (selectedAccount != null) "$periodLabel • Card/A/c ••$selectedAccount" else "$periodLabel Summary (${summary.currencyCode})",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Spent",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = MoneyAndBillAnalyticsEngine.formatMoney(summary.totalDebit, summary.currencyCode, summary.symbol),
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFamily),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("money_total_debit_text")
                    )
                    Text(
                        text = "${summary.debitCount} debit${if (summary.debitCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Received",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = MoneyAndBillAnalyticsEngine.formatMoney(summary.totalCredit, summary.currencyCode, summary.symbol),
                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFamily),
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("money_total_credit_text")
                    )
                    Text(
                        text = "${summary.creditCount} credit${if (summary.creditCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Net Cashflow",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = MoneyAndBillAnalyticsEngine.formatMoney(summary.net, summary.currencyCode, summary.symbol),
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
                    fontWeight = FontWeight.Bold,
                    color = if (summary.net >= 0.0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@Composable
private fun ForeignCurrenciesCard(summaries: List<CurrencyTotalSummary>) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("money_foreign_currency_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = "Other Currencies (Tracked Separately)",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            summaries.forEach { fc ->
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = fc.currencyCode,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Spent ${MoneyAndBillAnalyticsEngine.formatMoney(fc.totalDebit, fc.currencyCode, fc.symbol)} • Recv ${MoneyAndBillAnalyticsEngine.formatMoney(fc.totalCredit, fc.currencyCode, fc.symbol)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TopMerchantsCard(merchants: List<MerchantSpendSummary>) {
    val maxSpend = remember(merchants) {
        merchants.maxOfOrNull { it.totalDebit }?.coerceAtLeast(1.0) ?: 1.0
    }
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("money_top_merchants_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp)
        ) {
            Text(
                text = "Top Merchants",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            merchants.forEach { m ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "${m.merchant} (${m.transactionCount})",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = MoneyAndBillAnalyticsEngine.formatMoney(m.totalDebit, m.currencyCode, m.symbol),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                            fontWeight = FontWeight.Bold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { (m.totalDebit / maxSpend).toFloat().coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(999.dp))
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionRowCard(
    tx: MoneyTransactionItem,
    onClick: () -> Unit,
    onExclude: (() -> Unit)? = null,
    showUnusualFlag: Boolean = false,
    onConfirmItWasMe: () -> Unit = {}
) {
    val context = LocalContext.current
    val dateStr = remember(tx.timestampMillis) {
        SimpleDateFormat("dd MMM, h:mm a", Locale.getDefault()).format(Date(tx.timestampMillis))
    }
    val isDebit = tx.direction == MoneyDirection.DEBIT
    val amtColor = if (isDebit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val amtPrefix = if (isDebit) "-" else "+"

    Card(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("money_tx_card_${tx.messageId}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tx.merchant,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    append(dateStr)
                    if (tx.accountLast4.isNotBlank()) append(" • ••${tx.accountLast4}")
                    if (tx.isArchived) append(" • Archived")
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "$amtPrefix${MoneyAndBillAnalyticsEngine.formatMoney(tx.amount, tx.currencyCode, tx.currencySymbol)}",
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
                fontWeight = FontWeight.Bold,
                color = amtColor
            )
            if (onExclude != null) {
                Spacer(modifier = Modifier.width(4.dp))
                IconButton(
                    onClick = onExclude,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("money_tx_exclude_${tx.messageId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VisibilityOff,
                        contentDescription = "Exclude from Spend",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        val unusualReason = tx.unusualReason
        if (showUnusualFlag && unusualReason != null) {
            // "Was this you?": one tap to call the bank's own number (from its SMS) or to clear the flag.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("money_tx_unusual_${tx.messageId}")
            ) {
                Text(
                    text = "Was this you? $unusualReason.",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Row {
                    tx.bankHelpline?.let { number ->
                        TextButton(
                            onClick = { AppIntegrationHelper.launchDialer(context, number) },
                            modifier = Modifier.testTag("money_tx_call_bank_${tx.messageId}")
                        ) { Text("Call bank $number", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    TextButton(
                        onClick = onConfirmItWasMe,
                        modifier = Modifier.testTag("money_tx_it_was_me_${tx.messageId}")
                    ) { Text("It was me", maxLines = 1) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BillsAndSubscriptionsTab(
    bills: List<BillRadarItem>,
    recurring: List<RecurringSubscriptionSummary>,
    onBatchExportCalendar: () -> Unit,
    onEmailBillsGmail: () -> Unit,
    onPayUpi: (BillRadarItem) -> Unit,
    onRemindBill: (BillRadarItem) -> Unit,
    onAddBillToCalendar: (BillRadarItem) -> Unit,
    onMarkPaid: (BillRadarItem) -> Unit,
    onMarkUnpaid: (BillRadarItem) -> Unit,
    onClearOverride: (BillRadarItem) -> Unit,
    onOpenSms: (threadKey: String, messageId: Long) -> Unit,
    modifier: Modifier = Modifier,
    onNotABill: ((BillRadarItem) -> Unit)? = null,
    notABillCount: Int = 0,
    onOpenNotABillDialog: () -> Unit = {}
) {
    if (bills.isEmpty() && recurring.isEmpty()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = modifier
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp)
                .testTag("money_bills_empty_state")
        ) {
            Icon(
                imageVector = Icons.Outlined.ReceiptLong,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(56.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "No bills or recurring payments detected",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Credit card statements, utility bills, broadband/postpaid dues, and EMIs will appear here automatically.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (notABillCount > 0) {
                Spacer(modifier = Modifier.height(8.dp))
                NotABillManageButton(count = notABillCount, onClick = onOpenNotABillDialog)
            }
        }
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .testTag("money_bills_list")
    ) {
        if (bills.isNotEmpty()) {
            item(key = "bills_batch_actions") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onBatchExportCalendar,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("bills_batch_calendar_button")
                    ) {
                        Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export Bills to Calendar", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        onClick = onEmailBillsGmail,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("bills_email_gmail_button")
                    ) {
                        Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Email Bills", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            items(bills, key = { "bill_${it.messageId}" }) { bill ->
                BillRadarCard(
                    bill = bill,
                    onPayUpi = { onPayUpi(bill) },
                    onRemind = { onRemindBill(bill) },
                    onCalendar = { onAddBillToCalendar(bill) },
                    onMarkPaid = { onMarkPaid(bill) },
                    onMarkUnpaid = { onMarkUnpaid(bill) },
                    onUndoPaid = { onClearOverride(bill) },
                    onOpenSms = { onOpenSms(bill.threadKey, bill.messageId) },
                    onNotABill = onNotABill?.let { handler -> { handler(bill) } }
                )
            }
        }

        if (notABillCount > 0) {
            item(key = "bills_not_a_bill_manage") {
                NotABillManageButton(count = notABillCount, onClick = onOpenNotABillDialog)
            }
        }

        if (recurring.isNotEmpty()) {
            item(key = "recurring_header") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Autorenew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Detected Recurring Subscriptions (${recurring.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            items(recurring, key = { "rec_${it.billerKey}" }) { sub ->
                RecurringSubscriptionCard(
                    sub = sub,
                    onClick = { onOpenSms(sub.latestThreadKey, sub.latestMessageId) }
                )
            }
        }
    }
}

/** "Not bills (3)": opens the list of messages the person said aren't bills. */
@Composable
private fun NotABillManageButton(count: Int, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.testTag("bills_not_a_bill_manage")
    ) {
        Icon(Icons.Outlined.DoNotDisturbOn, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Not bills ($count)")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BillRadarCard(
    bill: BillRadarItem,
    onPayUpi: () -> Unit,
    onRemind: () -> Unit,
    onCalendar: () -> Unit,
    onMarkPaid: () -> Unit,
    onMarkUnpaid: () -> Unit,
    onUndoPaid: () -> Unit,
    onOpenSms: () -> Unit,
    onNotABill: (() -> Unit)? = null
) {
    val (badgeBg, badgeFg, badgeLabel) = when (bill.status) {
        BillRadarStatus.OVERDUE -> Triple(
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer,
            "Overdue"
        )
        BillRadarStatus.UPCOMING -> Triple(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
            "Upcoming"
        )
        BillRadarStatus.LIKELY_PAID -> Triple(
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            "Likely Paid"
        )
        BillRadarStatus.PAID -> Triple(
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer,
            "Paid"
        )
    }

    val dueText = remember(bill.dueDateMillis) {
        bill.dueDateMillis?.let {
            "Due " + SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(it))
        } ?: "Bill notice"
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (bill.status == BillRadarStatus.OVERDUE) {
                MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("bill_card_${bill.messageId}")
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
                    text = bill.billerTitle,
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
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.testTag("bill_status_badge_${bill.messageId}")
                ) {
                    Text(
                        text = badgeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = bill.amount?.let {
                        MoneyAndBillAnalyticsEngine.formatMoney(it, bill.currencyCode, bill.currencySymbol)
                    } ?: "Amount in SMS",
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (bill.accountLast4.isNotBlank()) "$dueText • ••${bill.accountLast4}" else dueText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = bill.snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }

            if (bill.status == BillRadarStatus.LIKELY_PAID) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "Matching debit detected:",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        TextButton(
                            onClick = onMarkPaid,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("bill_confirm_paid_${bill.messageId}")
                        ) {
                            Text("Confirm Paid", style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(
                            onClick = onMarkUnpaid,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            modifier = Modifier.testTag("bill_keep_unpaid_${bill.messageId}")
                        ) {
                            Text("Keep Unpaid", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val compact = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                if (bill.status != BillRadarStatus.PAID) {
                    // Only when the SMS carries a UPI payment link: a bare "upi://pay" is rejected by every UPI app.
                    if (!bill.upiPayUri.isNullOrBlank()) {
                        TextButton(
                            onClick = onPayUpi,
                            contentPadding = compact,
                            modifier = Modifier.testTag("bill_pay_upi_${bill.messageId}")
                        ) {
                            Icon(Icons.Outlined.Payments, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Pay UPI")
                        }
                    }
                    TextButton(
                        onClick = onRemind,
                        contentPadding = compact,
                        modifier = Modifier.testTag("bill_remind_${bill.messageId}")
                    ) {
                        Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Remind")
                    }
                    TextButton(
                        onClick = onCalendar,
                        contentPadding = compact,
                        modifier = Modifier.testTag("bill_calendar_${bill.messageId}")
                    ) {
                        Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Calendar")
                    }
                    TextButton(
                        onClick = onMarkPaid,
                        contentPadding = compact,
                        modifier = Modifier.testTag("bill_toggle_paid_${bill.messageId}")
                    ) {
                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Mark Paid")
                    }
                } else {
                    TextButton(
                        onClick = onUndoPaid,
                        contentPadding = compact,
                        modifier = Modifier.testTag("bill_toggle_paid_${bill.messageId}")
                    ) {
                        Icon(Icons.Outlined.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Undo Paid")
                    }
                }
                TextButton(
                    onClick = onOpenSms,
                    contentPadding = compact,
                    modifier = Modifier.testTag("bill_open_sms_${bill.messageId}")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("SMS")
                }
                if (onNotABill != null) {
                    TextButton(
                        onClick = onNotABill,
                        contentPadding = compact,
                        modifier = Modifier.testTag("bill_not_a_bill_${bill.messageId}")
                    ) {
                        Icon(Icons.Outlined.DoNotDisturbOn, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Not a bill")
                    }
                }
            }
        }
    }
}

@Composable
private fun RecurringSubscriptionCard(
    sub: RecurringSubscriptionSummary,
    onClick: () -> Unit
) {
    val nextStr = remember(sub.nextExpectedMillis) {
        SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(sub.nextExpectedMillis))
    }
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recurring_sub_card_${sub.latestMessageId}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = sub.billerTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${sub.occurrenceCount}× every ~${sub.averageIntervalDays}d • Next est. $nextStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = MoneyAndBillAnalyticsEngine.formatMoney(sub.typicalAmount, sub.currencyCode, sub.symbol),
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoneySubscriptionsTab(
    snapshot: SubscriptionRadarSnapshot,
    onRemindSub: (DetectedSubscriptionItem) -> Unit,
    onAddSubToCalendar: (DetectedSubscriptionItem) -> Unit,
    onOpenSms: (threadKey: String, messageId: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .testTag("money_subscriptions_list")
    ) {
        item(key = "subs_summary_card") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                ),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("money_subs_summary_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        // weight(fill = false): the title wraps instead of squeezing the hike badge to zero width.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Autorenew,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Subscriptions, EMIs & AutoPay",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (snapshot.priceHikeCount > 0) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .padding(start = 8.dp)
                                    .testTag("money_subs_hike_count_badge")
                            ) {
                                Text(
                                    text = "${snapshot.priceHikeCount} hike${if (snapshot.priceHikeCount == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Est. Monthly Burn",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = MoneyAndBillAnalyticsEngine.formatMoney(
                                    snapshot.estimatedMonthlyBurn,
                                    snapshot.primaryCurrencyCode,
                                    snapshot.primaryCurrencySymbol
                                ),
                                style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMonoFamily),
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Annualized",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = MoneyAndBillAnalyticsEngine.formatMoney(
                                    snapshot.estimatedAnnualBurn,
                                    snapshot.primaryCurrencyCode,
                                    snapshot.primaryCurrencySymbol
                                ),
                                style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Text(
                        text = "${snapshot.totalTrackedCount} recurring detected • ${snapshot.upcomingMandates.size} upcoming RBI AutoPay alert${if (snapshot.upcomingMandates.size == 1) "" else "s"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (snapshot.upcomingMandates.isNotEmpty()) {
            item(key = "upcoming_mandates_header") {
                Text(
                    text = "Upcoming RBI UPI AutoPay / e-Mandates (${snapshot.upcomingMandates.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("money_upcoming_mandates_header")
                )
            }
            items(
                items = snapshot.upcomingMandates,
                key = { "mandate_${it.billerKey}_${it.latestMessageId}" }
            ) { item ->
                DetectedSubscriptionCard(
                    item = item,
                    highlightMandate = true,
                    onRemind = { onRemindSub(item) },
                    onCalendar = { onAddSubToCalendar(item) },
                    onOpenSms = { onOpenSms(item.latestThreadKey, item.latestMessageId) }
                )
            }
        }

        val regularItems = snapshot.subscriptions.filterNot { it.isUpcoming24hMandate }
        if (regularItems.isNotEmpty()) {
            item(key = "tracked_subs_header") {
                Text(
                    text = "Tracked Subscriptions & EMIs (${regularItems.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            items(
                items = regularItems,
                key = { "sub_${it.billerKey}_${it.latestMessageId}" }
            ) { item ->
                DetectedSubscriptionCard(
                    item = item,
                    highlightMandate = false,
                    onRemind = { onRemindSub(item) },
                    onCalendar = { onAddSubToCalendar(item) },
                    onOpenSms = { onOpenSms(item.latestThreadKey, item.latestMessageId) }
                )
            }
        }

        if (snapshot.subscriptions.isEmpty()) {
            item(key = "subs_empty_state") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp, horizontal = 16.dp)
                        .testTag("money_subs_empty_state")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Autorenew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "No subscriptions or AutoPay mandates yet",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Recurring OTT/SaaS charges, EMIs/SIPs, RBI 24-hour UPI AutoPay alerts, and silent price hikes appear here automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetectedSubscriptionCard(
    item: DetectedSubscriptionItem,
    highlightMandate: Boolean,
    onRemind: () -> Unit,
    onCalendar: () -> Unit,
    onOpenSms: () -> Unit
) {
    val nextStr = remember(item.nextExpectedMillis) {
        item.nextExpectedMillis?.let {
            SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(it))
        } ?: "Scheduled"
    }
    val borderColor = when {
        highlightMandate -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        item.hasPriceHike -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("sub_card_${item.billerKey}")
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
                    text = item.billerTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    color = when {
                        highlightMandate -> MaterialTheme.colorScheme.errorContainer
                        item.kind == SubscriptionKind.EMI_OR_SIP -> MaterialTheme.colorScheme.secondaryContainer
                        else -> MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = when {
                        highlightMandate -> MaterialTheme.colorScheme.onErrorContainer
                        item.kind == SubscriptionKind.EMI_OR_SIP -> MaterialTheme.colorScheme.onSecondaryContainer
                        else -> MaterialTheme.colorScheme.onPrimaryContainer
                    },
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = if (highlightMandate) "24h AutoPay" else "${item.kind.label} • ${item.cadence.label}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = MoneyAndBillAnalyticsEngine.formatMoney(item.latestAmount, item.currencyCode, item.symbol),
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${item.occurrenceCount}× • Next $nextStr",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (item.hasPriceHike && item.previousAmount != null) {
                val prevFmt = MoneyAndBillAnalyticsEngine.formatMoney(item.previousAmount, item.currencyCode, item.symbol)
                val currFmt = MoneyAndBillAnalyticsEngine.formatMoney(item.latestAmount, item.currencyCode, item.symbol)
                val pctSuffix = item.priceHikePercent?.let { " (+$it%)" }.orEmpty()
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sub_price_hike_${item.billerKey}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.TrendingUp,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Price hike detected: $prevFmt → $currFmt$pctSuffix",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = item.snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                val compact = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                TextButton(
                    onClick = onRemind,
                    contentPadding = compact,
                    modifier = Modifier.testTag("sub_remind_${item.billerKey}")
                ) {
                    Icon(Icons.Outlined.NotificationsActive, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Remind")
                }
                TextButton(
                    onClick = onCalendar,
                    contentPadding = compact,
                    modifier = Modifier.testTag("sub_calendar_${item.billerKey}")
                ) {
                    Icon(Icons.Outlined.Event, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Calendar")
                }
                TextButton(
                    onClick = onOpenSms,
                    contentPadding = compact,
                    modifier = Modifier.testTag("sub_open_sms_${item.billerKey}")
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("SMS")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun ExpensePackAndSplitDialog(
    transactions: List<MoneyTransactionItem>,
    onDismiss: () -> Unit,
    onShareSplitSms: (String) -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val selectableTransactions = remember(transactions) {
        val debits = transactions.filter { it.direction == MoneyDirection.DEBIT }
        if (debits.isNotEmpty()) debits else transactions
    }
    var selectedIds by remember {
        mutableStateOf(selectableTransactions.take(5).map { it.messageId }.toSet())
    }
    LaunchedEffect(selectableTransactions) {
        val validIds = selectableTransactions.mapTo(HashSet()) { it.messageId }
        val pruned = selectedIds.intersect(validIds)
        if (pruned.size != selectedIds.size) {
            selectedIds = pruned
        }
    }
    var packTitle by rememberSaveable { mutableStateOf("Trip / Expense Pack") }
    var splitWays by rememberSaveable { mutableIntStateOf(2) }

    val selectedTransactions = remember(selectableTransactions, selectedIds) {
        selectableTransactions.filter { it.messageId in selectedIds }
    }
    val packSummary = remember(selectedTransactions, packTitle, splitWays) {
        ExpensePackAndSplitEngine.fromTransactions(
            transactions = selectedTransactions,
            title = packTitle,
            splitWays = splitWays
        )
    }
    val exportablePackMessages = remember(packSummary) {
        ExpensePackAndSplitEngine.toExportableMessages(packSummary)
    }
    val formattedSplitText = remember(packSummary) {
        ExpensePackAndSplitEngine.formatSplitSmsText(packSummary)
    }
    val hasSelection = selectedTransactions.isNotEmpty()

    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.ReceiptLong,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Expense Pack & Bill Split", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                OutlinedTextField(
                    value = packTitle,
                    onValueChange = { packTitle = it.take(60) },
                    label = { Text("Pack title") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pack_title_input")
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Split ways",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (splitWays > 1) splitWays -= 1 },
                            enabled = splitWays > 1,
                            modifier = Modifier.testTag("pack_split_minus")
                        ) {
                            Icon(Icons.Outlined.Remove, contentDescription = "Decrease split ways")
                        }
                        Text(
                            text = "$splitWays",
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMonoFamily),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .testTag("pack_split_count")
                        )
                        IconButton(
                            onClick = { if (splitWays < 50) splitWays += 1 },
                            enabled = splitWays < 50,
                            modifier = Modifier.testTag("pack_split_plus")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "Increase split ways")
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pack_split_summary")
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        val totalFmt = MoneyAndBillAnalyticsEngine.formatMoney(
                            packSummary.totalPrimaryAmount,
                            packSummary.primaryCurrencyCode,
                            packSummary.primaryCurrencySymbol
                        )
                        val shareFmt = MoneyAndBillAnalyticsEngine.formatMoney(
                            packSummary.perPersonShare,
                            packSummary.primaryCurrencyCode,
                            packSummary.primaryCurrencySymbol
                        )
                        Text(
                            text = "Total: $totalFmt (${packSummary.items.size} item${if (packSummary.items.size == 1) "" else "s"})",
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (packSummary.splitWays > 1) {
                                "Split ${packSummary.splitWays} ways: $shareFmt each"
                            } else {
                                "Single payer (no split)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }

                if (selectableTransactions.isEmpty()) {
                    Text(
                        text = "No transactions in this period yet. Switch period on Overview to bundle older expenses.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Select transactions (${selectedIds.size}/${selectableTransactions.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            // Wraps at large font sizes instead of pushing the All / Clear buttons to zero width.
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Row {
                            TextButton(
                                onClick = { selectedIds = selectableTransactions.map { it.messageId }.toSet() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("pack_select_all_button")
                            ) {
                                Text("All", style = MaterialTheme.typography.labelSmall)
                            }
                            TextButton(
                                onClick = { selectedIds = emptySet() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.testTag("pack_clear_selection_button")
                            ) {
                                Text("Clear", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 128.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        selectableTransactions.forEach { tx ->
                            val isChecked = tx.messageId in selectedIds
                            Surface(
                                onClick = {
                                    selectedIds = if (isChecked) selectedIds - tx.messageId else selectedIds + tx.messageId
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isChecked) {
                                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerLow
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedIds = if (checked) selectedIds + tx.messageId else selectedIds - tx.messageId
                                        },
                                        modifier = Modifier.testTag("pack_tx_checkbox_${tx.messageId}")
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tx.merchant,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(tx.timestampMillis)),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = MoneyAndBillAnalyticsEngine.formatMoney(tx.amount, tx.currencyCode, tx.currencySymbol),
                                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider()

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        enabled = hasSelection,
                        onClick = { onShareSplitSms(formattedSplitText) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("pack_share_sms_button")
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Share via SMS")
                    }
                    OutlinedButton(
                        enabled = hasSelection,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText(packSummary.title, formattedSplitText))
                            onNotice("Copied expense split (${packSummary.items.size} items)")
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("pack_copy_split_button")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Copy Split")
                    }
                    OutlinedButton(
                        enabled = hasSelection,
                        onClick = {
                            val prefix = packSummary.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "expense_pack" }
                            val res = MessageExportEngine.launchOpenInGoogleSheets(
                                context = context,
                                fileNamePrefix = "mysms_$prefix",
                                title = packSummary.title,
                                messages = exportablePackMessages
                            )
                            res.onFailure { err -> onNotice(err.message ?: "Could not open in Sheets") }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("pack_open_sheets_button")
                    ) {
                        Icon(Icons.Outlined.TableChart, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Sheets")
                    }
                    OutlinedButton(
                        enabled = hasSelection,
                        onClick = {
                            val prefix = packSummary.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "expense_pack" }
                            val res = MessageExportEngine.launchEmailMoneyStatementViaGmail(
                                context = context,
                                fileNamePrefix = "mysms_$prefix",
                                subject = "${packSummary.title} — Expense Split",
                                summaryBody = formattedSplitText,
                                messages = exportablePackMessages
                            )
                            res.onFailure { err -> onNotice(err.message ?: "No email app available") }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("pack_email_gmail_button")
                    ) {
                        Icon(Icons.Outlined.Email, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Gmail")
                    }
                    OutlinedButton(
                        enabled = hasSelection,
                        onClick = {
                            val prefix = packSummary.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "expense_pack" }
                            scope.launch {
                                val staged = withContext(Dispatchers.IO) {
                                    MessageExportEngine.stageLedgerCsvForShare(
                                        context = context,
                                        fileNamePrefix = "mysms_$prefix",
                                        messages = exportablePackMessages
                                    )
                                }
                                staged.fold(
                                    onSuccess = { uri ->
                                        val launched = AppIntegrationHelper.launchSaveToGoogleDrive(
                                            context = context,
                                            contentUri = uri,
                                            mimeType = ExportFormat.CSV.mimeType,
                                            fileName = "${packSummary.title}.csv"
                                        )
                                        if (!launched) onNotice("No app available to save this file")
                                    },
                                    onFailure = { err -> onNotice(err.message ?: "Could not stage pack CSV") }
                                )
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("pack_save_drive_button")
                    ) {
                        Icon(Icons.Outlined.CloudUpload, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Drive")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pack_dialog_close_button")
            ) {
                Text("Close")
            }
        },
        modifier = Modifier
            .semantics { testTagsAsResourceId = true }
            .testTag("expense_pack_split_dialog")
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoneyRefundsTab(
    snapshot: PendingRefundSnapshot,
    onMarkCredited: (PendingRefundItem) -> Unit,
    onRemindRefund: (PendingRefundItem) -> Unit,
    onDismissRefund: (PendingRefundItem) -> Unit,
    onOpenSms: (threadKey: String, messageId: Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 84.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .testTag("money_refunds_list")
    ) {
        item(key = "refunds_summary_header") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("refunds_summary_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CurrencyExchange,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Pending Refund Tracker",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = "100% offline • Auto-matches bank/card credits within 14 days and flags unmatched refunds older than 7 days.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                                text = "Pending: ${snapshot.pendingCount}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = if (snapshot.overdueCount > 0) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (snapshot.overdueCount > 0) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "Overdue (>7d): ${snapshot.overdueCount}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text(
                                text = "Credited: ${snapshot.creditedCount}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        if (snapshot.items.isEmpty()) {
            item(key = "refunds_empty_state") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("refunds_empty_state")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CurrencyExchange,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "No refund SMS detected yet",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "When a merchant or bank sends a \"refund initiated\" SMS, it appears here automatically and marks itself Credited when the matching bank credit arrives.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(
                items = snapshot.items,
                key = { it.id }
            ) { item ->
                val msgId = item.sourceMessage.id
                val statusContainerColor = when (item.status) {
                    PendingRefundStatus.OVERDUE -> MaterialTheme.colorScheme.errorContainer
                    PendingRefundStatus.PENDING -> MaterialTheme.colorScheme.primaryContainer
                    PendingRefundStatus.CREDITED -> MaterialTheme.colorScheme.tertiaryContainer
                }
                val statusContentColor = when (item.status) {
                    PendingRefundStatus.OVERDUE -> MaterialTheme.colorScheme.onErrorContainer
                    PendingRefundStatus.PENDING -> MaterialTheme.colorScheme.onPrimaryContainer
                    PendingRefundStatus.CREDITED -> MaterialTheme.colorScheme.onTertiaryContainer
                }
                val amtStr = MoneyAndBillAnalyticsEngine.formatMoney(
                    item.amount,
                    item.currencyCode,
                    item.currencySymbol
                )

                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (item.status == PendingRefundStatus.OVERDUE) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("refund_card_$msgId")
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
                                    text = item.merchantTitle,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = buildString {
                                        append("Initiated ")
                                        append(dateFormat.format(Date(item.initiatedAtMillis)))
                                        append(" • ")
                                        append(if (item.daysElapsed == 0) "Today" else "${item.daysElapsed}d ago")
                                        if (!item.orderRef.isNullOrBlank()) {
                                            append(" • Ref ${item.orderRef}")
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = amtStr,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Surface(
                                    color = statusContainerColor,
                                    contentColor = statusContentColor,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier.testTag("refund_status_$msgId")
                                ) {
                                    Text(
                                        text = if (item.status == PendingRefundStatus.CREDITED) {
                                            "Credited ✓"
                                        } else {
                                            item.status.label
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = item.sourceMessage.body,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )

                        item.matchedCreditMessage?.let { creditMsg ->
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                                contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("refund_matched_credit_$msgId")
                            ) {
                                Text(
                                    text = "Auto-matched credit (${dateFormat.format(Date(creditMsg.timestampMillis))}): ${creditMsg.body.take(100)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (item.status != PendingRefundStatus.CREDITED) {
                                OutlinedButton(
                                    onClick = { onMarkCredited(item) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("refund_mark_credited_$msgId")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Mark Credited")
                                }
                                OutlinedButton(
                                    onClick = { onRemindRefund(item) },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("refund_remind_$msgId")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.NotificationsActive,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Remind")
                                }
                            }
                            TextButton(
                                onClick = { onOpenSms(item.sourceMessage.threadKey, msgId) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("refund_open_$msgId")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Open SMS")
                            }
                            TextButton(
                                onClick = { onDismissRefund(item) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("refund_dismiss_$msgId")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Dismiss")
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Latest balance per account from bank / wallet / FASTag SMS; each row opens the SMS it came from. */
@Composable
private fun AccountBalancesCard(
    balances: List<AccountBalanceSnapshot>,
    onOpenBalanceMessage: (AccountBalanceSnapshot) -> Unit,
    modifier: Modifier = Modifier
) {
    val nowMillis = remember(balances) { System.currentTimeMillis() }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("money_balances_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AccountBalance,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Balances",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "Latest available balance from your bank SMS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            balances.forEachIndexed { index, balance ->
                Surface(
                    onClick = { onOpenBalanceMessage(balance) },
                    color = Color.Transparent,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("money_balance_row_$index")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(vertical = 6.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = balance.bankLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val age = formatBalanceAge(balance.asOfMillis, nowMillis)
                            Text(
                                text = if (balance.accountLast4.isNotBlank()) "••${balance.accountLast4} • $age" else age,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = MoneyAndBillAnalyticsEngine.formatMoney(
                                balance.balance,
                                balance.currencyCode,
                                balance.currencySymbol
                            ),
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFamily),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.testTag("money_balance_amount_$index")
                        )
                    }
                }
            }
        }
    }
}

/** "just now", "25 min ago", "3 h ago", "yesterday", "4 days ago", then a date ("3 Dec"). */
internal fun formatBalanceAge(asOfMillis: Long, nowMillis: Long): String {
    val minutes = ((nowMillis - asOfMillis).coerceAtLeast(0L) / 60_000L)
    return when {
        minutes < 2 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        minutes < 2 * 24 * 60 -> "yesterday"
        minutes < 7 * 24 * 60 -> "${minutes / (24 * 60)} days ago"
        else -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(asOfMillis))
    }
}

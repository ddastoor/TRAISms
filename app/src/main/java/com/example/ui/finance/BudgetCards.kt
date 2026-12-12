package com.example.ui.finance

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
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.finance.BudgetCategory
import com.example.domain.finance.BudgetEngine
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.ui.common.FullWidthAlertDialog
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.WarningAmber
import com.example.ui.theme.WarningAmberDark

/**
 * Monthly budgets for food delivery, shopping and fuel, worked out from the bank SMS on the phone. A notification
 * fires at 80% and 100% (once each per month).
 */
@Composable
fun MonthlyBudgetsCard(
    budgets: Map<String, Double>,
    spend: Map<BudgetCategory, Double>,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("money_budgets_card")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Savings, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = "Monthly budgets", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = onEdit, modifier = Modifier.testTag("money_budgets_edit")) {
                    Text(if (budgets.isEmpty()) "Set budgets" else "Edit", maxLines = 1)
                }
            }
            if (budgets.isEmpty()) {
                Text(
                    text = "Set a monthly limit for food delivery, shopping or fuel. You'll get a heads-up at 80% and 100%.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val isDark = LocalIsDarkTheme.current
            BudgetCategory.entries.forEach { category ->
                val limit = budgets[category.name] ?: return@forEach
                val spent = spend[category] ?: 0.0
                val fraction = if (limit > 0.0) (spent / limit).toFloat() else 0f
                val over = BudgetEngine.thresholdReached(spent, limit) >= BudgetEngine.ALERT_FULL_PERCENT
                Column(modifier = Modifier.testTag("money_budget_row_${category.name}")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = category.label,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${MoneyAndBillAnalyticsEngine.formatMoney(spent, "INR", "₹")} of " +
                                MoneyAndBillAnalyticsEngine.formatMoney(limit, "INR", "₹"),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { fraction.coerceIn(0f, 1f) },
                        color = when {
                            over -> MaterialTheme.colorScheme.error
                            fraction >= BudgetEngine.ALERT_AT_PERCENT / 100f -> if (isDark) WarningAmberDark else WarningAmber
                            else -> MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/** Edit the three monthly limits (blank = no budget for that category). */
@Composable
fun SetBudgetsDialog(
    budgets: Map<String, Double>,
    onDismiss: () -> Unit,
    onSave: (Map<String, Double>) -> Unit
) {
    val values = remember {
        mutableStateMapOf<String, String>().apply {
            BudgetCategory.entries.forEach { put(it.name, budgets[it.name]?.toLong()?.toString().orEmpty()) }
        }
    }
    FullWidthAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Monthly budgets") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                BudgetCategory.entries.forEach { category ->
                    OutlinedTextField(
                        value = values[category.name].orEmpty(),
                        onValueChange = { text -> values[category.name] = text.filter { it.isDigit() }.take(8) },
                        label = { Text("${category.label} (₹ per month)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("budget_input_${category.name}")
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        values.mapNotNull { (name, text) -> text.toDoubleOrNull()?.takeIf { it > 0.0 }?.let { name to it } }.toMap()
                    )
                },
                modifier = Modifier.testTag("budget_save")
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

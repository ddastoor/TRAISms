package com.example.domain.automation

import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.SmartEntityExtractor
import java.util.Locale

data class AutomationTemplate(
    val id: String,
    val title: String,
    val subtitle: String,
    val rule: AutomationRuleEntity
)

/**
 * 100% offline deterministic "If SMS matches -> Do X" rule evaluation engine.
 * Includes safety guardrails preventing empty rules from matching everything and protecting
 * OTP messages from accidental Trash/Archive rules unless explicitly targeting OTP.
 */
object InboxAutomationEngine {

    private val numericAmountRegex = Regex("""([0-9][0-9,]*(?:\.[0-9]{1,2})?)""")

    fun hasValidCondition(rule: AutomationRuleEntity): Boolean {
        return rule.senderContains.trim().isNotEmpty() ||
            rule.bodyContains.trim().isNotEmpty() ||
            !rule.categoryFilter.isNullOrBlank() ||
            (rule.minAmountInr != null && rule.minAmountInr > 0.0)
    }

    fun evaluate(
        message: SmsMessageEntity,
        rules: List<AutomationRuleEntity>
    ): List<AutomationRuleEntity> {
        if (!message.isIncoming || message.isTrashed || message.isHiddenReaction) {
            return emptyList()
        }
        val matched = ArrayList<AutomationRuleEntity>()
        val senderHaystack = buildString {
            append(message.rawAddress)
            append(' ')
            append(message.threadKey)
            message.contactName?.let { append(' ').append(it) }
        }.lowercase(Locale.ROOT)
        val bodyLower = message.body.lowercase(Locale.ROOT)
        val detectedAmount = extractNumericAmount(message.body)

        for (rule in rules) {
            if (!rule.enabled) continue
            if (!hasValidCondition(rule)) continue

            // Safety guardrail: never let destructive/archive rules touch OTP unless explicitly filtered for OTP
            val isDestructiveOrArchive = rule.actionType == AutomationRuleAction.MOVE_TO_TRASH ||
                rule.actionType == AutomationRuleAction.ARCHIVE
            if (isDestructiveOrArchive &&
                message.category == SmsCategory.OTP &&
                rule.categoryFilter != SmsCategory.OTP.name
            ) {
                continue
            }

            // 1. Category filter
            if (!rule.categoryFilter.isNullOrBlank() &&
                !message.category.name.equals(rule.categoryFilter, ignoreCase = true)
            ) {
                continue
            }

            // 2. Sender contains (comma-separated OR)
            val senderTerms = splitTerms(rule.senderContains)
            if (senderTerms.isNotEmpty() && senderTerms.none { term -> senderHaystack.contains(term) }) {
                continue
            }

            // 3. Body contains (comma-separated OR)
            val bodyTerms = splitTerms(rule.bodyContains)
            if (bodyTerms.isNotEmpty() && bodyTerms.none { term -> bodyLower.contains(term) }) {
                continue
            }

            // 4. Minimum amount threshold
            val minAmt = rule.minAmountInr
            if (minAmt != null && minAmt > 0.0) {
                if (detectedAmount == null || detectedAmount < minAmt) {
                    continue
                }
            }

            matched.add(rule)
        }
        return matched
    }

    fun extractNumericAmount(body: String): Double? {
        val parsed = com.example.domain.finance.MoneyAndBillAnalyticsEngine.parsePrimaryAmount(body)
        if (parsed != null && parsed.currencyCode == "INR") {
            return parsed.amount
        }
        return null
    }

    fun formatConditionSummary(rule: AutomationRuleEntity): String {
        val parts = ArrayList<String>()
        rule.categoryFilter?.takeIf { it.isNotBlank() }?.let { cat ->
            val label = runCatching { SmsCategory.valueOf(cat).title }.getOrDefault(cat)
            parts.add("Category = $label")
        }
        rule.senderContains.trim().takeIf { it.isNotEmpty() }?.let { s ->
            parts.add("Sender has \"$s\"")
        }
        rule.bodyContains.trim().takeIf { it.isNotEmpty() }?.let { b ->
            parts.add("Text has \"$b\"")
        }
        rule.minAmountInr?.takeIf { it > 0.0 }?.let { amt ->
            parts.add("Amount ≥ ₹${amt.toLong()}")
        }
        return if (parts.isEmpty()) "No condition" else parts.joinToString(" • ")
    }

    fun formatActionLabel(rule: AutomationRuleEntity): String = when (rule.actionType) {
        AutomationRuleAction.STAR -> "Star in Vault"
        AutomationRuleAction.CREATE_REMINDER -> "Remind in ${rule.reminderDelayHours.coerceIn(1, 168)}h"
        AutomationRuleAction.MOVE_TO_TRASH -> "Move to Trash"
        AutomationRuleAction.ARCHIVE -> "Auto-Archive"
        AutomationRuleAction.MARK_READ -> "Mark as Read"
        AutomationRuleAction.MOVE_CATEGORY -> {
            val catTitle = rule.targetCategory
                ?.let { runCatching { SmsCategory.valueOf(it).title }.getOrNull() }
                ?: "Other"
            "Move to $catTitle"
        }
        else -> rule.actionType
    }

    fun starterTemplates(): List<AutomationTemplate> = listOf(
        AutomationTemplate(
            id = "remind_cc_bills",
            title = "Remind on Credit Card Bills",
            subtitle = "Auto-creates a 4h reminder when credit card or bill due SMS arrives",
            rule = AutomationRuleEntity(
                name = "Remind on Credit Card Bills",
                enabled = true,
                bodyContains = "credit card, bill due, minimum due, statement due",
                actionType = AutomationRuleAction.CREATE_REMINDER,
                reminderDelayHours = 4
            )
        ),
        AutomationTemplate(
            id = "star_high_value",
            title = "Star Receipts ≥ ₹5,000",
            subtitle = "Auto-stars Transactional SMS with amount ₹5,000 or higher",
            rule = AutomationRuleEntity(
                name = "Star Receipts ≥ ₹5,000",
                enabled = true,
                categoryFilter = SmsCategory.TRANSACTIONAL.name,
                minAmountInr = 5000.0,
                actionType = AutomationRuleAction.STAR
            )
        ),
        AutomationTemplate(
            id = "trash_keyword_spam",
            title = "Trash Loan & Gaming Spam",
            subtitle = "Auto-moves Promotional rummy/betting/instant-loan SMS to Trash",
            rule = AutomationRuleEntity(
                name = "Trash Loan & Gaming Spam",
                enabled = true,
                categoryFilter = SmsCategory.PROMOTIONAL.name,
                bodyContains = "rummy, teen patti, instant loan, pre-approved loan, dream11",
                actionType = AutomationRuleAction.MOVE_TO_TRASH
            )
        ),
        AutomationTemplate(
            id = "mark_delivery_otp_read",
            title = "Auto-Read Delivery OTPs",
            subtitle = "Keeps inbox clean by marking delivery verification OTPs as read",
            rule = AutomationRuleEntity(
                name = "Auto-Read Delivery OTPs",
                enabled = true,
                bodyContains = "delivery otp, share otp with delivery, delivery partner",
                actionType = AutomationRuleAction.MARK_READ
            )
        )
    )

    private fun splitTerms(raw: String): List<String> =
        raw.split(',')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
}

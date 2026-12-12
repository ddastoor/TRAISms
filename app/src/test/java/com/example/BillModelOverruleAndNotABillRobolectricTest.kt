package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.NotABillRule
import com.example.data.db.BillPaymentStateEntity
import com.example.data.db.BillPaymentStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.SmsRepository
import com.example.domain.automation.DailyDigestEngine
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmsSemanticIntent
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.NotABillMemory
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.theme.TraiSmsTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Money & Bills with the retrained on-device model and "Not a bill":
 * - the model never hides a real bill the rules find, and removes receipts the rules mistake for bills;
 * - "Not a bill" hides that message and next month's look-alike, but not other bills; it survives a backup.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class BillModelOverruleAndNotABillRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val now = 1_765_500_000_000L // 12 Dec 2025
    private val day = 24L * 60L * 60L * 1000L

    private fun sms(id: Long, address: String, body: String, at: Long = now - day) = SmsMessageEntity(
        id = id,
        threadKey = address,
        rawAddress = address,
        body = body,
        bodySha256 = "nab_$id",
        timestampMillis = at,
        isIncoming = true,
        isRead = true,
        category = SmsCategory.SERVICE
    )

    private fun billIds(
        messages: List<SmsMessageEntity>,
        rules: List<NotABillRule> = emptyList(),
        states: Map<Long, BillPaymentStateEntity> = emptyMap()
    ): Set<Long> = MoneyAndBillAnalyticsEngine.analyze(
        messages,
        states,
        period = MoneyPeriod.ALL,
        nowMillis = now,
        notABillRules = rules
    ).bills.map { it.messageId }.toSet()

    private fun <T> withoutModel(block: () -> T): T {
        val classifier = ApplicationProvider.getApplicationContext<TraiSmsApp>().container.intentClassifier
        MoneyAndBillAnalyticsEngine.attachIntentClassifier(null)
        SmartEntityExtractor.attachIntentClassifier(null)
        try {
            return block()
        } finally {
            MoneyAndBillAnalyticsEngine.attachIntentClassifier(classifier)
            SmartEntityExtractor.attachIntentClassifier(classifier)
        }
    }

    private fun heldOutMessages(): List<Pair<SmsMessageEntity, SmsSemanticIntent>> {
        val raw = requireNotNull(javaClass.classLoader?.getResource("sms_intent_parity_fixture.json")).readText()
        val arr = JSONObject(raw).getJSONArray("cases")
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.getString("split") == "eval" || it.getString("split") == "test" }
            .mapIndexed { i, c ->
                sms(1000L + i, c.getString("address").ifBlank { "UNKNOWN" }, c.getString("body")) to
                    SmsSemanticIntent.valueOf(c.getString("expected"))
            }
    }

    @Test
    fun modelNeverHidesARealBillTheRulesFind() {
        val realBills = heldOutMessages().filter { it.second in SmsSemanticIntent.BILL }.map { it.first }
        assertTrue(realBills.size >= 35)
        val byRules = realBills.flatMap { withoutModel { billIds(listOf(it)) } }.toSet()
        val withModel = realBills.flatMap { billIds(listOf(it)) }.toSet()
        assertTrue("the rules alone find most of these bills", byRules.size >= realBills.size * 3 / 4)
        assertTrue("bills the model hid: ${byRules - withModel}", withModel.containsAll(byRules))
    }

    private val cashbackOnBill = "Yay! You've won Rs 25 cashback on your electricity bill payment. It's in your PhonePe wallet."
    private val shopEBill =
        "Thank you for shopping at DMart Whitefield. Your bill of Rs 2,764.50 has been generated. View e-receipt: dmrt.in/r/88x"

    @Test
    fun modelRemovesReceiptsTheRulesMistakeForBills() {
        val messages = listOf(sms(1, "BZ-PHONPE-S", cashbackOnBill), sms(2, "VK-DMARTS-S", shopEBill))
        assertEquals(setOf(1L, 2L), withoutModel { billIds(messages) })
        assertTrue(billIds(messages).isEmpty())
    }

    @Test
    fun personsOwnPaidOrUnpaidChoiceBeatsTheModel() {
        val receipt = sms(2, "VK-DMARTS-S", shopEBill)
        val unpaid = BillPaymentStateEntity(messageId = 2, threadKey = receipt.threadKey, status = BillPaymentStatus.UNPAID)
        assertEquals(setOf(2L), billIds(listOf(receipt), states = mapOf(2L to unpaid)))
    }

    private val airtelBill = "Your Airtel bill of Rs 1,178.82 for 98XXXXXX21 is generated. Last date to pay 21-Dec. Pay now: i.airtel.in/pay"

    @Test
    fun notABillHidesThatMessageAndNextMonthsButNotOtherBills() {
        val thisMonth = sms(1, "VM-AIRTEL-S", airtelBill, now - 3 * day)
        val nextMonth = sms(
            2,
            "AD-AIRTEL",
            "Your Airtel bill of Rs 1,204.10 for 98XXXXXX21 is generated. Last date to pay 21-Jan. Pay now: i.airtel.in/pay",
            now - day
        )
        val otherBill = sms(
            3,
            "VM-AIRTEL-S",
            "Your Airtel Xstream Fiber bill of Rs 999 for account 30012 is due on 05-01-2026. Pay to avoid service interruption."
        )
        val otherSender = sms(4, "VM-VILTDS-S", airtelBill)
        val all = listOf(thisMonth, nextMonth, otherBill, otherSender)
        assertEquals(setOf(1L, 2L, 3L, 4L), billIds(all))

        val rule = NotABillMemory.ruleFor(thisMonth, "Airtel", now)
        assertEquals("AIRTEL", rule.senderKey)
        assertEquals(setOf(3L, 4L), billIds(all, listOf(rule)))

        val digest = DailyDigestEngine.buildDigest(
            messages = all,
            billStates = emptyMap(),
            parcelStates = emptyMap(),
            pendingReminders = emptyList(),
            nowMillis = now,
            notABillRules = listOf(rule)
        )
        assertEquals("the digest counts the same bills as the Bills tab", 2, digest.billsAttentionCount)
    }

    @Test
    fun notABillMemoryBasics() {
        assertEquals("QNTAMC", NotABillMemory.senderKey("VM-QNTAMC-S"))
        assertEquals("QNTAMC", NotABillMemory.senderKey("AD-QNTAMC"))
        assertEquals("QNTAMC", NotABillMemory.senderKey("QNTAMC"))
        assertEquals("NUM_9845012345", NotABillMemory.senderKey("+91 98450 12345"))
        assertEquals("NUM_9845012345", NotABillMemory.senderKey("09845012345"))
        assertEquals(
            "your sip in folio # for rs # is processed nav # units",
            NotABillMemory.wordingOf("Your SIP in Folio-XXXXXXX9784 for Rs. 4,999.75 is processed @NAV 159.77 / 31.293 units")
        )

        val a = NotABillRule("AIRTEL", "your bill of rs # is due", "Airtel", "s1", 1)
        val b = NotABillRule("JIO", "your bill of rs # is due", "Jio", "s2", 2)
        val aAgain = a.copy(createdAtMillis = 3, sample = "s3")
        assertEquals(listOf(b, aAgain), NotABillMemory.add(listOf(a, b), aAgain))
        assertEquals(listOf(b), NotABillMemory.remove(listOf(a, b), a))
        val many = (1..150).fold(emptyList<NotABillRule>()) { acc, i ->
            NotABillMemory.add(acc, NotABillRule("S$i", "w $i", createdAtMillis = i.toLong()))
        }
        assertEquals(NotABillMemory.MAX_RULES, many.size)
        assertEquals("S150", many.last().senderKey)
        assertEquals(listOf(a, b), NotABillMemory.merge(listOf(b), listOf(a, b.copy(sample = "older"))))
        assertNull(NotABillMemory.Matcher(emptyList()).matches("VM-AIRTEL-S", airtelBill))
        assertNotNull(NotABillMemory.Matcher(listOf(a)).matches("JD-AIRTEL-S", "Your bill of Rs 499 is due"))
    }

    @Test
    fun notABillChoicesSurviveBackupAndRestore(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java).allowMainThreadQueries().build()
        val container = (context as TraiSmsApp).container
        val repository = SmsRepository(
            context = context,
            smsDao = db.smsDao(),
            senderRuleDao = db.senderRuleDao(),
            settingsStore = container.settingsStore,
            regionDetector = container.regionDetector,
            pipeline = container.pipeline,
            contactCache = container.contactCache,
            systemSmsHelper = container.systemSmsHelper,
            notificationHelper = container.notificationHelper,
            database = db
        )
        val backupFile = File(context.cacheDir, "not_a_bill_backup_test.trai")
        try {
            val bill = sms(7, "VM-AIRTEL-S", airtelBill)
            db.smsDao().insertMessages(listOf(bill))
            val rule = NotABillMemory.ruleFor(bill, "Airtel", now)
            repository.addNotABillRule(rule)
            assertEquals(listOf(rule), container.settingsStore.getSettingsSnapshot().notABillRules)

            assertTrue(repository.exportEncryptedBackupToUri(Uri.fromFile(backupFile), "StrongPass!2025").isSuccess)
            repository.removeNotABillRule(rule)
            assertTrue(container.settingsStore.getSettingsSnapshot().notABillRules.isEmpty())

            assertTrue(repository.restoreEncryptedBackupFromUri(Uri.fromFile(backupFile), "StrongPass!2025").isSuccess)
            assertEquals(listOf(rule), container.settingsStore.getSettingsSnapshot().notABillRules)
        } finally {
            backupFile.delete()
            db.close()
        }
    }

    @Test
    fun notABillButtonRemovesTheBillWithUndoAndTheListBringsItBack() {
        val bill = sms(11, "VM-AIRTEL-S", airtelBill)
        var rules by mutableStateOf(emptyList<NotABillRule>())
        composeRule.setContent {
            val snapshot = MoneyAndBillAnalyticsEngine.analyze(
                messages = listOf(bill),
                paymentStates = emptyMap(),
                period = MoneyPeriod.ALL,
                nowMillis = now,
                notABillRules = rules
            )
            TraiSmsTheme {
                MoneyAndBillsScreen(
                    snapshot = snapshot,
                    initialTabIndex = 1,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {},
                    notABillRules = rules,
                    onMarkNotABill = { item ->
                        NotABillMemory.ruleFor(item.sourceMessage, item.billerTitle, now).also { rules = rules + it }
                    },
                    onForgetNotABill = { rule -> rules = rules - rule }
                )
            }
        }

        composeRule.onNodeWithTag("money_bills_list").performScrollToNode(hasTestTag("bill_not_a_bill_11"))
        composeRule.onNodeWithTag("bill_not_a_bill_11").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, rules.size)
        composeRule.onNodeWithTag("money_bills_empty_state").assertIsDisplayed()

        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()
        assertTrue(rules.isEmpty())
        composeRule.onNodeWithTag("money_bills_list").performScrollToNode(hasTestTag("bill_not_a_bill_11"))

        composeRule.onNodeWithTag("bill_not_a_bill_11").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("bills_not_a_bill_manage").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("not_a_bill_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("not_a_bill_forget_0").performClick()
        composeRule.waitForIdle()
        assertTrue(rules.isEmpty())
        composeRule.onNodeWithTag("not_a_bill_dialog_close").performClick()
        composeRule.onNodeWithTag("money_bills_list").performScrollToNode(hasTestTag("bill_not_a_bill_11"))
    }
}

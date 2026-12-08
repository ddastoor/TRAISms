package com.example

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.finance.BillRadarStatus
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.privacy.LockedVaultScreen
import com.example.ui.theme.TraiSmsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class MoneyBillsBugFixesAndTenseParserRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun sms(
        id: Long,
        rawAddress: String,
        body: String,
        timestampMillis: Long,
        category: SmsCategory = SmsCategory.TRANSACTIONAL
    ) = SmsMessageEntity(
        id = id,
        threadKey = rawAddress.replace('-', '_'),
        rawAddress = rawAddress,
        contactName = null,
        body = body,
        bodySha256 = BackupCryptoEngine.sha256Hex(body),
        timestampMillis = timestampMillis,
        isIncoming = true,
        isRead = false,
        category = category,
        extractedOtp = null,
        confidenceScore = 0.95f,
        classificationSource = "TRAI_HEADER"
    )

    private fun dateMillis(year: Int, month1Based: Int, day: Int): Long =
        Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month1Based - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, 10)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun test1_exactSipPreDebitSms_notCountedAsSpent_appearsInBillsAndSubsWithDueDateAndAccount() {
        val now = dateMillis(2026, 12, 8) // 2 days before 10-12-2026
        val sipBody = "SIP Installment amount of Rs. 75000.0 for 10 SIP(s) will be debited on 10-12-2026. Pls ensure sufficient fund in Ac X2001. Pls refer email for details."
        val sipMsg = sms(
            id = 101L,
            rawAddress = "VM-HDFCMF-T",
            body = sipBody,
            timestampMillis = now
        )

        val moneySnap = MoneyAndBillAnalyticsEngine.analyze(
            messages = listOf(sipMsg),
            paymentStates = emptyMap(),
            period = MoneyPeriod.ALL,
            nowMillis = now
        )

        assertEquals(0.0, moneySnap.primaryCurrencySummary.totalDebit, 0.01)
        assertTrue("Future SIP pre-debit must NOT appear as completed spend", moneySnap.transactions.isEmpty())
        assertEquals(0.0, moneySnap.thisMonthStrip.thisMonthDebit, 0.01)

        assertEquals("Future SIP pre-debit must appear in Bills tab", 1, moneySnap.bills.size)
        val bill = moneySnap.bills.first()
        assertEquals(75000.0, bill.amount ?: 0.0, 0.01)
        assertEquals("2001", bill.accountLast4)
        assertEquals(BillRadarStatus.UPCOMING, bill.status)
        assertNotNull("Due date 10-12-2026 must be parsed", bill.dueDateMillis)
        val dueCal = Calendar.getInstance().apply { timeInMillis = bill.dueDateMillis!! }
        assertEquals(2026, dueCal.get(Calendar.YEAR))
        assertEquals(Calendar.DECEMBER, dueCal.get(Calendar.MONTH))
        assertEquals(10, dueCal.get(Calendar.DAY_OF_MONTH))

        val subSnap = SubscriptionAndAutoPayEngine.analyze(
            messages = listOf(sipMsg),
            nowMillis = now
        )
        assertEquals(1, subSnap.upcomingMandates.size)
        assertEquals(75000.0, subSnap.upcomingMandates.first().latestAmount, 0.01)
    }

    @Test
    fun test2_tenseParser_distinguishesCompletedDebitsFromFuturePreDebitsCreditsAndMandates() {
        val now = dateMillis(2026, 12, 8)
        val messages = listOf(
            // Future pre-debits (must NOT count as spent)
            sms(1L, "AD-HDFCBK-T", "Your AutoPay of Rs. 2,500 will be debited from A/c XX1234 on 15-12-2026. Kindly maintain sufficient balance.", now),
            sms(2L, "VM-ICICIB-T", "Pre-debit alert: EMI of Rs. 15,000 is scheduled to be debited on 12-12-2026.", now),
            // Future credit (must NOT count as received yet)
            sms(3L, "AD-AMZNIN-S", "Your refund of Rs. 899 will be credited within 5-7 working days.", now),
            // Mandate setup only (must NOT count as spent)
            sms(4L, "VM-HDFCBK-T", "UPI AutoPay mandate for Spotify Rs. 119 created successfully on A/c XX1234.", now),
            // Actual completed debits (MUST count as spent)
            sms(5L, "AD-HDFCBK-T", "Rs. 4,500.00 debited from A/c XX1234 at Amazon on 08-12-2026.", now),
            sms(6L, "AD-HDFCBK-T", "Rs. 1,200 has been debited from A/c XX1234 for SIP. Next SIP will be debited on 10-01-2027.", now)
        )

        assertEquals(MoneyDirection.INFO, MoneyAndBillAnalyticsEngine.classifyDirection(messages[0].body))
        assertEquals(MoneyDirection.INFO, MoneyAndBillAnalyticsEngine.classifyDirection(messages[1].body))
        assertEquals(MoneyDirection.INFO, MoneyAndBillAnalyticsEngine.classifyDirection(messages[2].body))
        assertEquals(MoneyDirection.INFO, MoneyAndBillAnalyticsEngine.classifyDirection(messages[3].body))
        assertEquals(MoneyDirection.DEBIT, MoneyAndBillAnalyticsEngine.classifyDirection(messages[4].body))
        assertEquals(MoneyDirection.DEBIT, MoneyAndBillAnalyticsEngine.classifyDirection(messages[5].body))

        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = messages,
            paymentStates = emptyMap(),
            period = MoneyPeriod.ALL,
            nowMillis = now
        )
        assertEquals(5700.0, snap.primaryCurrencySummary.totalDebit, 0.01)
        assertEquals(0.0, snap.primaryCurrencySummary.totalCredit, 0.01)
        assertEquals(2, snap.transactions.size)
        assertEquals(2, snap.bills.size)
    }

    @Test
    fun test3_excludeFromSpendOverride_updatesTotalsAndRestoresInUi() {
        val now = dateMillis(2026, 12, 8)
        val msg = sms(42L, "AD-HDFCBK-T", "Rs. 3,200.00 debited from A/c XX4321 at ExampleStore.", now)

        var excludedIds by mutableStateOf(emptySet<Long>())
        composeRule.setContent {
            val snap = MoneyAndBillAnalyticsEngine.analyze(
                messages = listOf(msg),
                paymentStates = emptyMap(),
                period = MoneyPeriod.ALL,
                nowMillis = now,
                excludedMessageIds = excludedIds
            )
            TraiSmsTheme {
                MoneyAndBillsScreen(
                    snapshot = snap,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {},
                    onExcludeTransaction = { id -> excludedIds = excludedIds + id },
                    onRestoreExcludedTransaction = { id -> excludedIds = excludedIds - id }
                )
            }
        }

        // Initially counted as spend -> scroll to row & tap Exclude button
        composeRule.onNodeWithTag("money_overview_list").performScrollToNode(hasTestTag("money_tx_card_42"))
        composeRule.onNodeWithTag("money_tx_card_42").assertIsDisplayed()
        composeRule.onNodeWithTag("money_tx_exclude_42").performClick()
        composeRule.waitForIdle()
        assertTrue(42L in excludedIds)

        // Excluded chip appears even when 0 active transactions remain -> open and Restore
        composeRule.onNodeWithTag("money_overview_list").performScrollToNode(hasTestTag("money_excluded_chip"))
        composeRule.onNodeWithTag("money_excluded_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("money_excluded_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("money_tx_restore_42").performClick()
        composeRule.waitForIdle()
        assertTrue(excludedIds.isEmpty())
    }

    @Test
    fun test4_exitingLockedGate_doesNotTriggerBiometricWhenInactiveDestination() {
        var promptCount = 0
        var isActive by mutableStateOf(false)

        composeRule.setContent {
            TraiSmsTheme {
                LockedVaultScreen(
                    lockedThreads = emptyList(),
                    isUnlocked = false,
                    isDeviceSecure = true,
                    isActiveDestination = isActive,
                    onRequestUnlock = { promptCount++ },
                    onOpenThread = {},
                    onUnlockThread = {},
                    onBack = {}
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals("Inactive/exiting lock gate must NEVER trigger biometric prompt", 0, promptCount)

        isActive = true
        composeRule.waitForIdle()
        assertEquals("Active lock gate must trigger biometric prompt once on entry", 1, promptCount)
    }
}

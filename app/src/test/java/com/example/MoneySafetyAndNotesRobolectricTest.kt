package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.AutomationRuleAction
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.BudgetAlertNotifier
import com.example.domain.finance.BudgetCategory
import com.example.domain.finance.BudgetEngine
import com.example.domain.finance.LifeAdminEngine
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyTransactionItem
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Batch D: private notes, noisy senders, complaints, "was this you?", monthly budgets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MoneySafetyAndNotesRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private val day = 24L * 60L * 60L * 1000L

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(app as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.container.database.smsDao().deleteAllMessages()
        app.container.database.automationRuleDao().getAllRules().forEach { app.container.database.automationRuleDao().deleteById(it.id) }
        app.container.settingsStore.updateSettings { AppSettings(initialSyncCompleted = true, onboardingDismissed = true) }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    private fun sms(sender: String, body: String, category: SmsCategory, ageMillis: Long, id: Long = 0L) = SmsMessageEntity(
        id = id,
        threadKey = sender,
        rawAddress = sender,
        contactName = null,
        body = body,
        bodySha256 = "msn_${sender}_${body.hashCode()}_$ageMillis",
        timestampMillis = System.currentTimeMillis() - ageMillis,
        isIncoming = true,
        isRead = true,
        category = category
    )

    @Test
    fun privateNoteShowsInTheChatAndCanBeEdited() {
        val saved = mutableListOf<String>()
        val msg = sms("+919811001100", "Rent received?", SmsCategory.PERSONAL, day, id = 3L).copy(threadKey = "NUM_9811001100")
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = msg.threadKey,
                    messages = listOf(msg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    privateNote = "Landlord A/c 1234567890, IFSC HDFC0001",
                    onSavePrivateNote = { saved += it }
                )
            }
        }
        composeRule.onNodeWithTag("thread_private_note_banner").assertIsDisplayed()
            .assertTextContains("Landlord A/c 1234567890, IFSC HDFC0001")
        // Typing into a text field inside a dialog never settles under Robolectric (the nickname-dialog test drives its
        // dialog through the view hierarchy for the same reason), so the save path is checked through the ViewModel.
        runBlocking {
            val vm = com.example.ui.MainViewModel(app.container)
            vm.savePrivateNote("NUM_9811001100", "Rent due on 5th")
            waitFor { app.container.settingsStore.getSettingsSnapshot().conversationNotes["NUM_9811001100"] == "Rent due on 5th" }
            vm.savePrivateNote("NUM_9811001100", "   ")
            waitFor { app.container.settingsStore.getSettingsSnapshot().conversationNotes.isEmpty() }
        }
        assertTrue(saved.isEmpty())
    }




    @Test
    fun noisySendersAndPromotionOnlyAutoTrash(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        repeat(5) { dao.insertMessage(sms("VM-OFFERS-P", "Sale $it", SmsCategory.PROMOTIONAL, (it + 1) * day)) }
        repeat(2) { dao.insertMessage(sms("JD-DEALS-P", "Deal $it", SmsCategory.PROMOTIONAL, (it + 1) * day)) }
        dao.insertMessage(sms("AD-OLDSPAM-P", "Old", SmsCategory.PROMOTIONAL, 40 * day))
        val noisy = app.container.smsRepository.findNoisySenders()
        assertEquals(listOf("VM-OFFERS-P" to 5, "JD-DEALS-P" to 2), noisy.map { it.threadKey to it.messageCount })

        val vm = com.example.ui.MainViewModel(app.container)
        vm.applyNoisySenderAction(
            com.example.ui.privacy.NoisySender("VM-OFFERS-P", "VM-OFFERS-P", "VM-OFFERS-P", 5, false, "offers"),
            com.example.ui.privacy.NoisySenderAction.AUTO_TRASH
        )
        waitFor { app.container.database.automationRuleDao().getAllRules().isNotEmpty() }
        val rule = app.container.database.automationRuleDao().getAllRules().single()
        assertEquals("offers", rule.senderContains)
        assertEquals(SmsCategory.PROMOTIONAL.name, rule.categoryFilter)
        assertEquals(AutomationRuleAction.MOVE_TO_TRASH, rule.actionType)
    }

    @Test
    fun complaintsAreTrackedWithFollowUp() {
        val now = System.currentTimeMillis()
        val complaints = LifeAdminEngine.detectComplaints(
            listOf(
                sms("VM-BESCOM-S", "Your complaint no. 4589123 is registered. We will resolve soon.", SmsCategory.SERVICE, 12 * day),
                sms("VM-BESCOM-S", "Complaint 4589123: technician assigned.", SmsCategory.SERVICE, 10 * day),
                sms("AX-AIRTEL-S", "Service request SR778812 has been resolved. Thank you.", SmsCategory.SERVICE, 2 * day),
                sms("+919811001100", "My ticket no 123456 for the movie", SmsCategory.PERSONAL, day)
            ),
            nowMillis = now
        )
        assertEquals(listOf("SR778812", "4589123"), complaints.map { it.number })
        assertTrue(complaints[0].isResolved)
        assertTrue(complaints[1].needsFollowUp(now))
        assertFalse(complaints[0].needsFollowUp(now))
    }

    @Test
    fun unusualDebitsAreFlaggedWithTheBanksOwnHelpline() {
        val now = System.currentTimeMillis()
        val bankMsg = sms("VM-HDFCBK-T", "For queries call 1800-202-6161 (toll free).", SmsCategory.TRANSACTIONAL, 100 * day)
        fun debit(id: Long, merchant: String, amount: Double, ageDays: Long) = MoneyTransactionItem(
            messageId = id, threadKey = "VM-HDFCBK-T", rawAddress = "VM-HDFCBK-T", senderDisplay = "HDFC Bank",
            merchant = merchant, direction = MoneyDirection.DEBIT, currencyCode = "INR", currencySymbol = "₹",
            amount = amount, accountLast4 = "4812", referenceId = "", timestampMillis = now - ageDays * day,
            snippet = "debited", isArchived = false, sourceMessage = bankMsg
        )
        val history = (1..12).map { debit(it.toLong(), if (it % 2 == 0) "BLINKIT" else "SWIGGY", 300.0 + it, 30L + it) }
        val txs = history + listOf(
            debit(100, "SWIGGY", 320.0, 1),          // usual
            debit(101, "GOLDSHOP JEWELS", 25_000.0, 1), // large + new merchant
            debit(102, "BLINKIT", 4_000.0, 2),       // large, known merchant
            debit(103, "NEWCAFE", 1_200.0, 3)        // first payment, >= 1,000
        )
        val flags = MoneyAndBillAnalyticsEngine.flagUnusualDebits(txs, listOf(bankMsg), now)
        assertNull(flags[100])
        assertEquals("Large payment to a merchant you haven't paid before", flags[101]!!.first)
        assertEquals("1800-202-6161", flags[101]!!.second)
        assertEquals("Much larger than your usual payments", flags[102]!!.first)
        assertEquals("First payment to NEWCAFE", flags[103]!!.first)
        // Too little history -> nothing flagged.
        assertTrue(MoneyAndBillAnalyticsEngine.flagUnusualDebits(txs.takeLast(4), listOf(bankMsg), now).isEmpty())
    }

    @Test
    fun budgetsTrackSpendAndAlertOncePerThreshold(): Unit = runBlocking {
        assertEquals(0, BudgetEngine.thresholdReached(500.0, 1000.0))
        assertEquals(80, BudgetEngine.thresholdReached(850.0, 1000.0))
        assertEquals(100, BudgetEngine.thresholdReached(1000.0, 1000.0))

        val dao = app.container.database.smsDao()
        dao.insertMessage(
            sms("VM-HDFCBK-T", "Rs 1,700.00 debited from A/c XX4812 at SWIGGY on 01-12. Avl Bal Rs 50,000", SmsCategory.TRANSACTIONAL, 60_000L)
        )
        app.container.settingsStore.updateSettings { it.copy(monthlyBudgets = mapOf(BudgetCategory.FOOD_DELIVERY.name to 2000.0)) }
        app.container.smsRepository.checkBudgetAlerts()
        val manager = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        val alert = manager.allNotifications.firstOrNull { it.channelId == BudgetAlertNotifier.CHANNEL_BUDGETS }
        assertNotNull(alert)
        assertEquals("Food delivery budget 80% used", alert!!.extras.getString("android.title"))
        val sent = app.container.settingsStore.getSettingsSnapshot().budgetAlertsSent
        assertEquals(80, sent.values.single())

        // Same threshold again -> no second alert.
        context.getSystemService(NotificationManager::class.java).cancelAll()
        app.container.smsRepository.checkBudgetAlerts()
        assertTrue(manager.allNotifications.none { it.channelId == BudgetAlertNotifier.CHANNEL_BUDGETS })
    }

    private suspend fun waitFor(timeoutMillis: Long = 10_000L, predicate: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        assertTrue("Condition not met in ${timeoutMillis}ms", predicate())
    }
}

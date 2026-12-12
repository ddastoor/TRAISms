package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.LockedThreadEntity
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.ConversationShortcuts
import com.example.data.sms.TraiMessageSimulator
import com.example.domain.classifier.PhoneAndSenderNormalizer
import androidx.core.content.pm.ShortcutManagerCompat
import com.example.domain.finance.GasBookingStage
import com.example.domain.finance.LifeAdminEngine
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyDirection
import com.example.domain.finance.MoneyTransactionItem
import com.example.domain.security.ScamShieldDetector
import com.example.ui.common.QrContent
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Fixes from the review of the overnight batches (v1.0.83 – v1.0.90). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ReviewFixesRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: TraiSmsApp
    private val day = 24L * 60L * 60L * 1000L

    @Before
    fun setUp(): Unit = runBlocking {
        app = ApplicationProvider.getApplicationContext<Context>() as TraiSmsApp
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings { AppSettings(initialSyncCompleted = true, onboardingDismissed = true) }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    private fun sms(
        sender: String,
        body: String,
        ageMillis: Long = day,
        category: SmsCategory = SmsCategory.SERVICE,
        contactName: String? = null
    ) = SmsMessageEntity(
        id = 1L,
        threadKey = sender,
        rawAddress = sender,
        contactName = contactName,
        body = body,
        bodySha256 = "rf_${sender}_${body.hashCode()}",
        timestampMillis = System.currentTimeMillis() - ageMillis,
        isIncoming = true,
        isRead = true,
        category = category
    )

    @Test
    fun secondSendDuringUndoHoldSendsTheFirstInsteadOfDroppingIt() {
        val sent = mutableListOf<String>()
        val incoming = sms("+919811001100", "Where are you?", category = SmsCategory.PERSONAL, contactName = "Asha")
            .copy(threadKey = "NUM_9811001100", id = 7L)
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = incoming.threadKey,
                    messages = listOf(incoming),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, body, _ -> sent += body },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    undoSendEnabled = true,
                    findSharedOtpSource = { null }
                )
            }
        }
        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("thread_reply_input").performTextInput("ok")
        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.mainClock.advanceTimeBy(1_000)
        // The Undo bar says which message is on its way.
        composeRule.onNodeWithText("Sending “ok”").assertIsDisplayed()
        composeRule.onNodeWithTag("thread_reply_input").performTextInput("thanks 2")
        composeRule.onNodeWithTag("thread_send_button").performClick()
        composeRule.mainClock.advanceTimeBy(500)
        // The first message went out the moment the second was tapped; the second is still in its Undo window.
        assertEquals(listOf("ok"), sent)
        composeRule.mainClock.advanceTimeBy(5_500)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals(listOf("ok", "thanks 2"), sent)
    }

    @Test
    fun replySuggestionsSkipTheUsersOwnQuickReplies() {
        val incoming = sms("+919811001100", "Where are you?", category = SmsCategory.PERSONAL, contactName = "Asha")
            .copy(threadKey = "NUM_9811001100", id = 8L)
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = incoming.threadKey,
                    messages = listOf(incoming),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    quickReplyTemplates = listOf("On my way")
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_suggestion_strip").assertIsDisplayed()
        composeRule.onAllNodesWithText("On my way").assertCountEquals(1)
    }

    @Test
    fun fakeBankWarningNeedsANamedBankAndALure() {
        fun assess(body: String) = ScamShieldDetector.assess("+919876543210", body, false, SmsCategory.UNKNOWN)
        val reason = "Banks never send alerts from an ordinary 10-digit mobile number"
        assertFalse(assess("Send it to my bank account, I'll share the UPI link").reasons.contains(reason))
        assertFalse(assess("Bob here. Please update the account sheet and share the link").reasons.contains(reason))
        assertTrue(assess("SBI: your account is blocked. Verify now at sbi-kyc-help.in").reasons.contains(reason))
        assertTrue(assess("HDFC alert: your debit card will be blocked today. Call 9876501234 to verify").reasons.contains(reason))
    }

    @Test
    fun qrNeverTurnsAScamIntoAPaymentCode() {
        val scamBody = "Dear SBI customer, your YONO account will be blocked today. Verify now at sbi-yono.in and pay Rs 1 to verify.kyc@ybl"
        val scam = QrContent.forMessage(scamBody, sms("+919876543210", scamBody, category = SmsCategory.UNKNOWN))
        assertFalse(scam.payload, scam.payload.startsWith("upi:"))
        assertTrue(scam.caption, scam.caption.startsWith("Possible scam"))

        val friendBody = "Pay Rs 500 to rohan@okicici for dinner"
        val friend = QrContent.forMessage(friendBody, sms("VM-HDFCBK-T", friendBody))
        assertTrue(friend.payload, friend.payload.startsWith("upi://pay"))
    }

    @Test
    fun callBankButtonOnlyUsesARegisteredSendersNumber() {
        val now = System.currentTimeMillis()
        fun flagsFor(sender: String, body: String): Map<Long, Pair<String, String?>> {
            val bankMsg = sms(sender, body, ageMillis = 2 * day, category = SmsCategory.TRANSACTIONAL)
            fun debit(id: Long, merchant: String, amount: Double, ageDays: Long) = MoneyTransactionItem(
                messageId = id, threadKey = sender, rawAddress = sender, senderDisplay = sender,
                merchant = merchant, direction = MoneyDirection.DEBIT, currencyCode = "INR", currencySymbol = "₹",
                amount = amount, accountLast4 = "4812", referenceId = "", timestampMillis = now - ageDays * day,
                snippet = "debited", isArchived = false, sourceMessage = bankMsg
            )
            val history = (1..12).map { debit(it.toLong(), "SWIGGY", 300.0 + it, 30L + it) }
            return MoneyAndBillAnalyticsEngine.flagUnusualDebits(history + debit(101, "GOLDSHOP", 25_000.0, 1), listOf(bankMsg), now)
        }
        val fake = flagsFor("+919876543210", "Rs 25,000 debited from your HDFC a/c. Not you? Call 9876501234 now")
        assertTrue(fake.containsKey(101))
        assertNull(fake[101]!!.second)

        val real = flagsFor("VM-HDFCBK-T", "Rs 25,000 debited from a/c 4812. Not you? Call 1800-202-6161")
        assertEquals("1800-202-6161", real[101]!!.second)
    }

    @Test
    fun complaintFollowUpsAttachAndFutureGasDeliveryIsStillABooking() {
        val now = System.currentTimeMillis()
        val complaints = LifeAdminEngine.detectComplaints(
            listOf(
                sms("VM-BWSSB-S", "Your complaint ticket no 23456789 for low water pressure is registered.", ageMillis = 5 * day),
                sms("VM-BWSSB-S", "Your ticket no 23456789 has been closed.", ageMillis = day),
                sms("AX-SAMSNG-S", "Service request SR12345678 for screen replacement has been registered.", ageMillis = 2 * day)
            ),
            nowMillis = now
        )
        assertEquals(setOf("23456789", "SR12345678"), complaints.map { it.number }.toSet())
        assertTrue(complaints.first { it.number == "23456789" }.isResolved)

        val gas = LifeAdminEngine.analyzeGasCylinder(
            listOf(
                sms("VM-HPGAS-S", "Your HP Gas refill has been delivered. Cash memo 111222.", ageMillis = 50 * day),
                sms("VM-HPGAS-S", "HP Gas refill booking confirmed. Booking no. 4455667788. Cylinder will be delivered on or before 15-Dec.")
            ),
            now
        )
        assertEquals(GasBookingStage.BOOKED, gas!!.stage)
    }

    @Test
    fun startupRemovesLockedChatsFromDirectShareAndSeedsBlockTracking(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ConversationShortcuts.pushConversation(context, "+919811001100", "Asha")
        ConversationShortcuts.pushConversation(context, "+919822002200", "Ravi")
        assertEquals(2, ShortcutManagerCompat.getDynamicShortcuts(context).size)
        val lockedKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919811001100")
        app.container.database.lockedThreadDao().lockThread(LockedThreadEntity(threadKey = lockedKey, lockedAtMillis = 1L))

        app.container.smsRepository.reconcileSharingAndSystemBlocks()

        assertEquals(
            listOf(ConversationShortcuts.shortcutIdFor("+919822002200")),
            ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }
        )
        assertTrue(app.container.settingsStore.getSettingsSnapshot().systemBlockTrackingSeeded)

        app.container.settingsStore.updateSettings { it.copy(appLockEnabled = true) }
        app.container.smsRepository.reconcileSharingAndSystemBlocks()
        assertTrue(ShortcutManagerCompat.getDynamicShortcuts(context).isEmpty())
        app.container.database.lockedThreadDao().unlockThread(lockedKey)
    }

    @Test
    fun restoreMergesNotesAndBudgetsAndNeverSwitchesOnAutoDelete(): Unit = runBlocking {
        val repo = app.container.smsRepository
        val store = app.container.settingsStore
        app.container.database.smsDao().insertMessage(sms("+919811001100", "Hello", category = SmsCategory.PERSONAL))
        store.updateSettings {
            it.copy(
                conversationNotes = mapOf("NUM_A" to "from backup", "NUM_SHARED" to "old note"),
                monthlyBudgets = mapOf("FUEL" to 2000.0),
                promoAutoDeleteDays = 7
            ).withSectionAutoDeleteDays(SmsCategory.PERSONAL, 30)
        }
        val backupFile = java.io.File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "merge_test.trai")
        assertTrue(repo.exportEncryptedBackupToUri(android.net.Uri.fromFile(backupFile), "MergePass#1").isSuccess)

        // Later on the phone: new notes and budgets, and auto-delete switched off.
        store.updateSettings {
            AppSettings(
                initialSyncCompleted = true,
                onboardingDismissed = true,
                conversationNotes = mapOf("NUM_B" to "newer", "NUM_SHARED" to "current note"),
                monthlyBudgets = mapOf("SHOPPING" to 5000.0)
            )
        }
        repo.restoreEncryptedBackupFromUri(android.net.Uri.fromFile(backupFile), "MergePass#1").getOrThrow()

        val restored = store.getSettingsSnapshot()
        assertEquals(
            mapOf("NUM_A" to "from backup", "NUM_B" to "newer", "NUM_SHARED" to "current note"),
            restored.conversationNotes
        )
        assertEquals(mapOf("FUEL" to 2000.0, "SHOPPING" to 5000.0), restored.monthlyBudgets)
        assertEquals(0, restored.autoDeleteDaysFor(SmsCategory.PERSONAL))
        assertEquals(0, restored.autoDeleteDaysFor(SmsCategory.PROMOTIONAL))
        backupFile.delete()
    }

    @Test
    fun aRetriedIncomingSmsIsSavedOnceAndAnMmsNoticeIsLeftToTheDefaultApp(): Unit = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()
        // The receiver ran out of time after saving; the background retry must recognise the saved message.
        repo.handleIncomingSms("+919811001100", "Reached the station", 1_765_000_000_000L)
        repo.handleIncomingSms("+919811001100", "Reached the station", 1_765_000_000_000L, isRetry = true)
        assertEquals(1, dao.getMessagesInThreadSnapshot("NUM_9811001100").size)
        // A retry for a message the first attempt never saved still saves it.
        repo.handleIncomingSms("+919811001100", "Platform 4", 1_765_000_060_000L, isRetry = true)
        assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9811001100").size)

        // Not the default SMS app: an MMS notice is the default app's to download; MySms imports its copy on sync.
        val notice = TraiMessageSimulator.buildDefaultScenarios().first { it.id == "mms_wap_push_pending" }
        val before = dao.getTotalMessageCount()
        TraiMessageSimulator.simulateScenario(repo, dao, notice, 1_765_000_120_000L)
        assertEquals(before, dao.getTotalMessageCount())
    }

    @Test
    fun travelTicketsAreNotComplaintsAndGasBookingIsNotADelivery() {
        val complaints = LifeAdminEngine.detectComplaints(
            listOf(
                sms("VM-REDBUS-T", "Ticket No: TS1234567 for your bus journey Pune to Goa, seat 12A."),
                sms("AX-IRCTCI-T", "PNR 4521367890 ticket no 98765432 train 12123 coach B2"),
                sms("VM-BESCOM-S", "Your complaint no. 4589123 is registered. We will resolve soon.")
            ),
            nowMillis = System.currentTimeMillis()
        )
        assertEquals(listOf("4589123"), complaints.map { it.number })

        val gas = LifeAdminEngine.analyzeGasCylinder(
            listOf(
                sms("VM-INDANE-S", "Your Indane LPG refill has been delivered. Cash memo 556677.", ageMillis = 60 * day),
                sms("VM-INDANE-S", "Indane refill booking confirmed. Booking no. 778899002. Cash memo generated, will be delivered in 2 days.")
            ),
            System.currentTimeMillis()
        )
        assertEquals(GasBookingStage.BOOKED, gas!!.stage)
    }
}

package com.example

import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupSettingsSnapshot
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.NeedsReplyCandidate
import com.example.domain.classifier.NeedsReplyRadarEngine
import com.example.domain.finance.ExpensePackAndSplitEngine
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class FinanceAndFollowUpRelease2RobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val dayMs = 24L * 60L * 60L * 1000L
    private val fixedNow = 1_750_000_000_000L

    private fun sampleMsg(
        id: Long,
        threadKey: String,
        rawAddress: String,
        body: String,
        timestampMillis: Long,
        category: SmsCategory = SmsCategory.TRANSACTIONAL,
        isIncoming: Boolean = true,
        contactName: String? = null,
        extractedOtp: String? = null,
        isTrashed: Boolean = false
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = contactName,
        body = body,
        bodySha256 = "sha_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = true,
        isArchived = false,
        category = category,
        extractedOtp = extractedOtp,
        confidenceScore = 1.0f,
        classificationSource = "TEST",
        isTrashed = isTrashed
    )

    @Test
    fun needsReplyEngine_flagsRealPersonalFollowUps_andExcludesRepliesUrlsOtpsAndDismissed() {
        val messages = listOf(
            // 1. Incoming question -> SHOULD match
            sampleMsg(
                id = 10L,
                threadKey = "NUM_9892046247",
                rawAddress = "+919892046247",
                contactName = "Khushnaz",
                body = "Are we still on for dinner at 8 PM?",
                timestampMillis = fixedNow - 2L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            // 2. Incoming cue without '?' -> SHOULD match
            sampleMsg(
                id = 11L,
                threadKey = "NUM_9811122233",
                rawAddress = "+919811122233",
                contactName = "Rohan",
                body = "Please confirm the cab pickup time once you land.",
                timestampMillis = fixedNow - 5L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            // 3. Question followed by outgoing user reply -> SHOULD NOT match
            sampleMsg(
                id = 12L,
                threadKey = "NUM_9822233344",
                rawAddress = "+919822233344",
                contactName = "Asha",
                body = "Did you reach safely?",
                timestampMillis = fixedNow - 6L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            sampleMsg(
                id = 13L,
                threadKey = "NUM_9822233344",
                rawAddress = "+919822233344",
                contactName = "Asha",
                body = "Yes just landed!",
                timestampMillis = fixedNow - 5L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = false
            ),
            // 4. URL query string '?' only -> SHOULD NOT match
            sampleMsg(
                id = 14L,
                threadKey = "NUM_9833344455",
                rawAddress = "+919833344455",
                contactName = "LinkFriend",
                body = "Here is the itinerary https://maps.google.com/?q=Goa",
                timestampMillis = fixedNow - 3L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            // 5. Quoted earlier question whose actual reply is a statement -> SHOULD NOT match
            sampleMsg(
                id = 15L,
                threadKey = "NUM_9844455566",
                rawAddress = "+919844455566",
                contactName = "Vikram",
                body = "> \"Can you send the doc?\"\n---\nSent it on email just now.",
                timestampMillis = fixedNow - 1L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            // 6. Automated "do not reply" -> SHOULD NOT match
            sampleMsg(
                id = 16L,
                threadKey = "NUM_9855566677",
                rawAddress = "+919855566677",
                body = "Questions? Do not reply to this automated alert.",
                timestampMillis = fixedNow - 1L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            // 7. Older than 14 days -> SHOULD NOT match
            sampleMsg(
                id = 17L,
                threadKey = "NUM_9866677788",
                rawAddress = "+919866677788",
                contactName = "OldThread",
                body = "Hey are you free next week?",
                timestampMillis = fixedNow - 20L * dayMs,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            ),
            // 8. Dismissed message ID -> SHOULD NOT match
            sampleMsg(
                id = 18L,
                threadKey = "NUM_9877788899",
                rawAddress = "+919877788899",
                contactName = "DismissedPerson",
                body = "Can you call me back?",
                timestampMillis = fixedNow - 1L * 3_600_000L,
                category = SmsCategory.PERSONAL,
                isIncoming = true
            )
        )

        val candidates = NeedsReplyRadarEngine.detectNeedsReply(
            messages = messages,
            dismissedMessageIds = setOf(18L),
            nowMillis = fixedNow
        )

        assertEquals(2, candidates.size)
        assertEquals(listOf(10L, 11L), candidates.map { it.messageId })
        assertEquals("Khushnaz", candidates[0].senderDisplay)
        assertEquals("Question waiting for reply", candidates[0].reasonLabel)
        assertEquals("Rohan", candidates[1].senderDisplay)
        assertEquals("Needs confirmation", candidates[1].reasonLabel)
    }

    @Test
    fun expensePackEngine_computesExactSplit_andProducesGsm7SafeSmsText() {
        val msgs = listOf(
            sampleMsg(
                id = 21L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 3,000.00 debited from A/c XX4321 at Goa Resort on 10 Jun.",
                timestampMillis = fixedNow - 2L * dayMs
            ),
            sampleMsg(
                id = 22L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 1,800.00 debited from A/c XX4321 at Beach Shack Cafe on 11 Jun.",
                timestampMillis = fixedNow - 1L * dayMs
            )
        )

        val pack = ExpensePackAndSplitEngine.fromMessages(
            messages = msgs,
            title = "Goa Weekend",
            splitWays = 3
        )

        assertEquals(2, pack.items.size)
        assertEquals(4_800.0, pack.totalPrimaryAmount, 0.01)
        assertEquals(3, pack.splitWays)
        assertEquals(1_600.0, pack.perPersonShare, 0.01)

        val smsText = ExpensePackAndSplitEngine.formatSplitSmsText(pack)
        assertTrue(smsText.contains("Goa Weekend - Expense Split"))
        assertTrue(smsText.contains("Total: Rs.4,800 (2 items)"))
        assertTrue(smsText.contains("Split 3 ways: Rs.1,600 each"))
        assertFalse("SMS split text should stay GSM-7 safe without rupee symbol", smsText.contains('₹'))
    }

    @Test
    fun encryptedBackupPayload_preservesNeedsReplyDismissedIds() {
        val payload = EncryptedBackupPayload(
            createdAtMillis = fixedNow,
            messages = emptyList(),
            senderRules = emptyList(),
            settingsSnapshot = BackupSettingsSnapshot(
                needsReplyDismissedMessageIds = listOf(101L, 202L, 303L)
            )
        )
        val encrypted = BackupCryptoEngine.encryptPayload(payload, "StrongPass#2026")
        val decrypted = BackupCryptoEngine.decryptPayload(encrypted, "StrongPass#2026")
        assertEquals(
            listOf(101L, 202L, 303L),
            decrypted.settingsSnapshot?.needsReplyDismissedMessageIds
        )
    }

    @Test
    fun messagesScreen_needsReplyFilterChip_showsCandidatesAndDismissesCleanly() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val helper = SystemSmsHelper(context)
        val candidates = listOf(
            NeedsReplyCandidate(
                threadKey = "NUM_9892046247",
                messageId = 501L,
                senderDisplay = "Khushnaz",
                snippet = "Are we still on for dinner at 8 PM?",
                timestampMillis = fixedNow - 60_000L,
                reasonLabel = "Question waiting for reply"
            )
        )
        var dismissedId: Long? = null
        var openedThread: String? = null

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = listOf(
                        ThreadSummary(
                            latestMessageId = 501L,
                            threadKey = "NUM_9892046247",
                            rawAddress = "+919892046247",
                            contactName = "Khushnaz",
                            latestBody = "Are we still on for dinner at 8 PM?",
                            latestTimestampMillis = fixedNow - 60_000L,
                            category = SmsCategory.PERSONAL,
                            extractedOtp = null,
                            isArchived = false,
                            unreadCount = 1,
                            messageCount = 1,
                            classificationSource = "CONTACT"
                        )
                    ),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 1,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = helper,
                    onSelectCategory = {},
                    onSearchQueryChange = {},
                    onOpenThread = { openedThread = it },
                    onOpenCompose = {},
                    onOpenOnboardingGuide = {},
                    onDismissSetupBanner = {},
                    onArchiveThread = { _, _ -> },
                    onDeleteThread = {},
                    onAssignSenderCategory = { _, _, _, _ -> },
                    onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                    onRequestCountInCurrentTab = { 1 },
                    onDeleteAllInApp = {},
                    onTriggerDeviceSync = {},
                    onSeedDemoInbox = {},
                    needsReplyCandidates = candidates,
                    onDismissNeedsReply = { dismissedId = it }
                )
            }
        }

        composeRule.onNodeWithTag("personal_needs_reply_filter_chip").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("needs_reply_card_501").assertIsDisplayed()
        composeRule.onNodeWithTag("needs_reply_reply_501").performClick()
        assertEquals("NUM_9892046247", openedThread)

        composeRule.onNodeWithTag("needs_reply_dismiss_501").performClick()
        assertEquals(501L, dismissedId)
    }

    private fun createComposeSnapshotSyncRule(): TestRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                flushMainLooperAndSnapshots()
                val pendingApply = AtomicBoolean(false)
                val observerHandle: ObserverHandle = Snapshot.registerGlobalWriteObserver {
                    if (pendingApply.compareAndSet(false, true)) {
                        Handler(Looper.getMainLooper()).post {
                            pendingApply.set(false)
                            Snapshot.sendApplyNotifications()
                        }
                    }
                }
                try {
                    base.evaluate()
                } finally {
                    observerHandle.dispose()
                    runCatching { flushMainLooperAndSnapshots() }
                }
            }
        }
    }

    private fun flushMainLooperAndSnapshots() {
        runCatching {
            val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]
            if (dispatcher != null) {
                val callbackField = dispatcher.javaClass.getDeclaredField("dispatchCallback").apply {
                    isAccessible = true
                }
                (callbackField.get(dispatcher) as? Runnable)?.run()
            }
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Snapshot.sendApplyNotifications()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}

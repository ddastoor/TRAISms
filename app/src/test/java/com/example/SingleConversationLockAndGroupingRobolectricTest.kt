package com.example

import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.ChatLockMode
import com.example.data.crypto.ChatLockPinEngine
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.SmsRepository
import com.example.domain.classifier.BrandThreadMerger
import com.example.ui.common.ThreadRowItem
import com.example.ui.privacy.ChatLockPinVerifyDialog
import com.example.ui.privacy.LockConversationModeDialog
import com.example.ui.privacy.LockedVaultScreen
import com.example.ui.privacy.ManageChatLockPinDialog
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class SingleConversationLockAndGroupingRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase
    private lateinit var settingsStore: EncryptedSettingsStore
    private lateinit var repository: SmsRepository

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        val app = RuntimeEnvironment.getApplication() as TraiSmsApp
        db = app.container.database
        settingsStore = app.container.settingsStore
        repository = app.container.smsRepository
        db.smsDao().deleteAllMessages()
        db.lockedThreadDao().deleteAllLockedThreads()
        db.blockedSenderDao().deleteAllBlockedSenders()
        settingsStore.updateSettings { AppSettings() }
    }

    @After
    fun tearDown() = runBlocking {
        db.smsDao().deleteAllMessages()
        db.lockedThreadDao().deleteAllLockedThreads()
        db.blockedSenderDao().deleteAllBlockedSenders()
        settingsStore.updateSettings { AppSettings() }
    }

    private fun threadSummary(
        id: Long,
        threadKey: String,
        rawAddress: String,
        body: String,
        timestampMillis: Long,
        category: SmsCategory = SmsCategory.TRANSACTIONAL,
        otp: String? = null,
        isLockedInInbox: Boolean = false,
        unreadCount: Int = 1
    ) = ThreadSummary(
        latestMessageId = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = null,
        latestBody = body,
        latestTimestampMillis = timestampMillis,
        category = category,
        extractedOtp = otp,
        isArchived = false,
        unreadCount = unreadCount,
        messageCount = 1,
        classificationSource = "TRAI_HEADER",
        isLockedInInbox = isLockedInInbox
    )

    private fun smsEntity(
        id: Long = 0L,
        threadKey: String,
        rawAddress: String,
        contactName: String? = null,
        body: String,
        timestampMillis: Long,
        category: SmsCategory = SmsCategory.TRANSACTIONAL,
        isRead: Boolean = false
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = contactName,
        body = body,
        bodySha256 = BackupCryptoEngine.sha256Hex(body),
        timestampMillis = timestampMillis,
        isIncoming = true,
        isRead = isRead,
        category = category,
        extractedOtp = null,
        confidenceScore = 0.95f,
        classificationSource = "TRAI_HEADER"
    )

    @Test
    fun test1_chatLockPinEngine_hashingVerificationAndFormatGuards() {
        assertFalse(ChatLockPinEngine.isValidPinFormat("123"))
        assertFalse(ChatLockPinEngine.isValidPinFormat("1234567"))
        assertFalse(ChatLockPinEngine.isValidPinFormat("12a4"))
        assertTrue(ChatLockPinEngine.isValidPinFormat("1234"))
        assertTrue(ChatLockPinEngine.isValidPinFormat("123456"))

        val (salt1, hash1) = ChatLockPinEngine.hashPin("2580")
        val (salt2, hash2) = ChatLockPinEngine.hashPin("2580")
        assertNotEquals("Salts must be random per hash", salt1, salt2)
        assertNotEquals("Hashes with distinct salts must differ", hash1, hash2)

        assertTrue(ChatLockPinEngine.verifyPin("2580", salt1, hash1))
        assertTrue(ChatLockPinEngine.verifyPin("2580", salt2, hash2))
        assertFalse(ChatLockPinEngine.verifyPin("2581", salt1, hash1))
        assertFalse(ChatLockPinEngine.verifyPin("2580", "not_hex!", hash1))
        assertFalse(ChatLockPinEngine.verifyPin("2580", "", ""))
    }

    @Test
    fun test2_brandThreadMerger_strictIsolationAndCategoryStrictBrandLock() {
        val now = 1_740_000_000_000L
        val lockedSingle = threadSummary(
            id = 1L,
            threadKey = "AD_HDFCBK_T",
            rawAddress = "AD-HDFCBK-T",
            body = "Secret txn Rs 10,000",
            timestampMillis = now,
            category = SmsCategory.TRANSACTIONAL,
            otp = null,
            isLockedInInbox = true
        )
        val unlocked1 = threadSummary(
            id = 2L,
            threadKey = "VM_HDFCBK_T",
            rawAddress = "VM-HDFCBK-T",
            body = "Rs 500 debited",
            timestampMillis = now - 10_000L,
            category = SmsCategory.TRANSACTIONAL,
            isLockedInInbox = false
        )
        val unlocked2 = threadSummary(
            id = 3L,
            threadKey = "JX_HDFCBK_T",
            rawAddress = "JX-HDFCBK-T",
            body = "Rs 250 debited",
            timestampMillis = now - 20_000L,
            category = SmsCategory.TRANSACTIONAL,
            isLockedInInbox = false
        )

        // A) Strict Isolation: individually locked AD_HDFCBK_T (no brand rule) must NEVER merge into unlocked HDFCBK group
        val isolatedMerged = BrandThreadMerger.mergeThreadsWithinCategory(
            threads = listOf(lockedSingle, unlocked1, unlocked2),
            enabled = true,
            lockedBrandRules = emptyMap()
        )
        assertEquals(2, isolatedMerged.size)
        val isolatedLockedRow = isolatedMerged.first { it.threadKey == "AD_HDFCBK_T" }
        assertTrue(isolatedLockedRow.isLockedInInbox)
        val unlockedMergedRow = isolatedMerged.first { it.threadKey == "MERGED_BRAND|TRANSACTIONAL|HDFCBK" }
        assertFalse(unlockedMergedRow.isLockedInInbox)
        assertEquals(2, unlockedMergedRow.messageCount)

        // B) Category-Strict Brand Lock: locked HDFCBK members in Txn merge into ONE locked brand row,
        // while HDFCBK in OTP stays completely unlocked
        val locked2 = unlocked1.copy(isLockedInInbox = true, extractedOtp = "999888")
        val otpUnlocked = threadSummary(
            id = 4L,
            threadKey = "AD_HDFCBK_O",
            rawAddress = "AD-HDFCBK-T",
            body = "OTP 123456",
            timestampMillis = now - 5_000L,
            category = SmsCategory.OTP,
            otp = "123456",
            isLockedInInbox = false
        )
        val brandLockedMerged = BrandThreadMerger.mergeThreadsWithinCategory(
            threads = listOf(lockedSingle, locked2, otpUnlocked),
            enabled = true,
            lockedBrandRules = mapOf("TRANSACTIONAL|HDFCBK" to ChatLockMode.IN_INBOX)
        )
        val lockedBrandRow = brandLockedMerged.first { it.threadKey == "MERGED_BRAND|TRANSACTIONAL|HDFCBK" }
        assertTrue(lockedBrandRow.isLockedInInbox)
        assertNull("Locked merged brand row must redact extractedOtp", lockedBrandRow.extractedOtp)
        val otpRow = brandLockedMerged.first { it.threadKey == "AD_HDFCBK_O" }
        assertFalse("Category-strict brand lock must not lock OTP tab", otpRow.isLockedInInbox)
    }

    @Test
    fun test3_repository_inInboxVsVault_autoInheritFutureBrandId_andFullLockRemoval() = runBlocking {
        val now = System.currentTimeMillis()
        db.smsDao().insertMessage(
            smsEntity(
                threadKey = "AD_HDFCBK_T",
                rawAddress = "AD-HDFCBK-T",
                body = "Rs. 4,500 debited from HDFC A/c XX1234",
                timestampMillis = now - 30_000L
            )
        )
        db.smsDao().insertMessage(
            smsEntity(
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 1,200 debited from HDFC A/c XX1234",
                timestampMillis = now - 20_000L
            )
        )

        val mergedKey = BrandThreadMerger.buildMergedBrandThreadKey(SmsCategory.TRANSACTIONAL, "HDFCBK")
        repository.setConversationLock(mergedKey, ChatLockMode.IN_INBOX)

        // Both threads remain visible in Inbox marked isLockedInInbox = true
        val inInboxThreads = repository.observeCategoryThreads(SmsCategory.TRANSACTIONAL, unreadOnly = false).first()
        assertEquals(2, inInboxThreads.size)
        assertTrue(inInboxThreads.all { it.isLockedInInbox })

        // Excluded from Inbox search (zero snippet leak)
        val searchResults = repository.searchActiveThreads("4,500").first()
        assertTrue("Locked in-Inbox threads must not leak in Inbox search", searchResults.isEmpty())

        // New carrier sender ID BZ-HDFCBK-T arriving in TRANSACTIONAL auto-inherits IN_INBOX brand lock
        repository.handleIncomingSms(
            rawAddress = "BZ-HDFCBK-T",
            body = "Rs. 8,900 debited from HDFC A/c XX1234 at Merchant",
            timestampMillis = now - 5_000L
        )
        val lockedKeysAfterNew = repository.observeLockedThreadKeys().first()
        assertTrue(
            "Future carrier ID for locked brand in same category must auto-lock",
            lockedKeysAfterNew.any { it.contains("BZ", ignoreCase = true) && it.contains("HDFCBK", ignoreCase = true) }
        )

        // Switch merged brand to HIDDEN_VAULT -> disappears from Inbox tabs completely
        repository.setConversationLock(mergedKey, ChatLockMode.HIDDEN_VAULT)
        val inboxAfterVault = repository.observeCategoryThreads(SmsCategory.TRANSACTIONAL, unreadOnly = false).first()
        assertTrue("Hidden Vault threads must be invisible in Inbox", inboxAfterVault.isEmpty())
        val vaultRows = repository.observeLockedThreads().first()
        assertEquals(3, vaultRows.size)
        assertTrue(vaultRows.all { !it.isLockedInInbox })

        // Permanently Remove Lock -> all 3 members return to normal unlocked & brand rule removed
        repository.setConversationLock(mergedKey, null)
        val inboxAfterUnlock = repository.observeCategoryThreads(SmsCategory.TRANSACTIONAL, unreadOnly = false).first()
        assertEquals(3, inboxAfterUnlock.size)
        assertTrue(inboxAfterUnlock.all { !it.isLockedInInbox })
        assertTrue(settingsStore.getSettingsSnapshot().lockedBrandRules.isEmpty())
    }

    @Test
    fun test4_repository_singleSenderUnlockDropsBrandRuleAndIsolatesRemainingLockedMember() = runBlocking {
        val now = System.currentTimeMillis()
        db.smsDao().insertMessage(
            smsEntity(
                threadKey = "AD_HDFCBK_T",
                rawAddress = "AD-HDFCBK-T",
                body = "AD debit Rs 100",
                timestampMillis = now - 20_000L
            )
        )
        db.smsDao().insertMessage(
            smsEntity(
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "VM debit Rs 200",
                timestampMillis = now - 10_000L
            )
        )

        val mergedKey = BrandThreadMerger.buildMergedBrandThreadKey(SmsCategory.TRANSACTIONAL, "HDFCBK")
        repository.setConversationLock(mergedKey, ChatLockMode.IN_INBOX)

        // Unlock ONLY AD_HDFCBK_T individually
        repository.setConversationLock("AD_HDFCBK_T", null)

        val lockedKeys = repository.observeLockedThreadKeys().first()
        assertFalse("AD_HDFCBK_T must be unlocked", "AD_HDFCBK_T" in lockedKeys)
        assertTrue("VM_HDFCBK_T must remain locked", "VM_HDFCBK_T" in lockedKeys)
        assertFalse(
            "Brand auto-lock rule must be dropped when unlocking a single member",
            settingsStore.getSettingsSnapshot().lockedBrandRules.containsKey("TRANSACTIONAL|HDFCBK")
        )

        // Unlocked merged-brand observation must strictly exclude still-locked VM_HDFCBK_T
        val mergedMessages = repository.observeMergedBrandMessagesWithAttachments(mergedKey).first()
        assertEquals(listOf("AD_HDFCBK_T"), mergedMessages.map { it.message.threadKey })
    }

    @Test
    fun test5_ui_threadRowItem_redactsSnippetOtpAndSmartChipsWhenLockedInInbox() {
        val lockedRow = threadSummary(
            id = 55L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            body = "Secret bank OTP is 482910 visit https://bank.example.com",
            timestampMillis = 1_740_000_000_000L,
            category = SmsCategory.OTP,
            otp = "482910",
            isLockedInInbox = true
        )

        composeRule.setContent {
            TraiSmsTheme {
                ThreadRowItem(
                    thread = lockedRow,
                    isArchiveScreen = false,
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    showCategoryPill = false,
                    onClick = {},
                    onCopyOtp = {},
                    onSwipeLeftAction = {}
                )
            }
        }

        composeRule.onNodeWithTag("locked_indicator_NUM_9876543210", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("thread_row_body_NUM_9876543210", useUnmergedTree = true).assertTextContains("Locked conversation")
        assertTrue(composeRule.onAllNodesWithText("482910", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret bank", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun test6_ui_chatLockDialogs_pinVerify() {
        val (salt, hash) = ChatLockPinEngine.hashPin("7391")
        var verified = false

        composeRule.setContent {
            TraiSmsTheme {
                ChatLockPinVerifyDialog(
                    title = "Unlock conversation",
                    subtitle = "Enter your PIN",
                    allowBiometricShortcut = false,
                    canUseBiometric = false,
                    onVerifyPin = { ChatLockPinEngine.verifyPin(it, salt, hash) },
                    onRequestBiometricShortcut = {},
                    onVerified = { verified = true },
                    onDismiss = {}
                )
            }
        }

        // Wrong PIN rejected
        composeRule.onNodeWithTag("chat_lock_pin_verify_input").performTextInput("0000")
        composeRule.onNodeWithTag("chat_lock_pin_verify_confirm").performClick()
        assertFalse(verified)
        composeRule.onNodeWithText("Incorrect PIN. Try again.").assertIsDisplayed()

        // Correct PIN succeeds
        composeRule.onNodeWithTag("chat_lock_pin_verify_input").performTextInput("7391")
        composeRule.onNodeWithTag("chat_lock_pin_verify_confirm").performClick()
        assertTrue(verified)
    }

    @Test
    fun test7_ui_lockModeDialog_showsBrandLockInfoAndDeliversMode() {
        var pickedMode: ChatLockMode? = null

        composeRule.setContent {
            TraiSmsTheme {
                LockConversationModeDialog(
                    conversationTitle = "HDFCBK (2 IDs)",
                    threadKey = "MERGED_BRAND|TRANSACTIONAL|HDFCBK",
                    onSelectMode = { pickedMode = it },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithText("Brand Lock (Txn)", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("lock_mode_in_inbox_option").performClick()
        assertEquals(ChatLockMode.IN_INBOX, pickedMode)
    }

    @Test
    fun test8_ui_lockedVaultScreen_supportsDualModeAndCustomPinWithoutOsLock() {
        var switchedToMode: ChatLockMode? = null
        var unlockedKey: String? = null
        val lockedThreads = listOf(
            threadSummary(
                id = 71L,
                threadKey = "NUM_9911223344",
                rawAddress = "+919911223344",
                body = "Private note",
                timestampMillis = 1_740_000_000_000L,
                category = SmsCategory.PERSONAL,
                isLockedInInbox = true
            )
        )
        composeRule.setContent {
            TraiSmsTheme {
                LockedVaultScreen(
                    lockedThreads = lockedThreads,
                    isUnlocked = true,
                    isDeviceSecure = false,
                    hasCustomPin = true,
                    onRequestUnlock = {},
                    onOpenThread = {},
                    onUnlockThread = { unlockedKey = it },
                    onSwitchThreadLockMode = { _, m -> switchedToMode = m },
                    onBack = {}
                )
            }
        }
        composeRule.onNodeWithText("Locked in Inbox", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("switch_lock_mode_btn_NUM_9911223344").performClick()
        assertEquals(ChatLockMode.HIDDEN_VAULT, switchedToMode)
        composeRule.onNodeWithTag("unlock_thread_btn_NUM_9911223344").performClick()
        assertEquals("NUM_9911223344", unlockedKey)
    }

    @Test
    fun test9_ui_managePinDialog_triggersDeviceLockResetRecovery() {
        var resetRequested = false
        composeRule.setContent {
            TraiSmsTheme {
                ManageChatLockPinDialog(
                    hasCustomPin = true,
                    allowBiometric = true,
                    isDeviceSecure = true,
                    onVerifyCurrentPin = { it == "1234" },
                    onSaveNewPin = {},
                    onClearCustomPin = {},
                    onToggleAllowBiometric = {},
                    onRequestDeviceLockReset = { cb ->
                        resetRequested = true
                        cb()
                    },
                    onDismiss = {}
                )
            }
        }
        composeRule.onNodeWithTag("chat_lock_reset_via_device_lock_button").performScrollTo().performClick()
        assertTrue(resetRequested)
    }

    @Test
    fun test10_ui_threadDetailScreen_showsRemoveLockAndSwitchModeWhenLocked() {
        var threadActionMode: ChatLockMode? = ChatLockMode.IN_INBOX
        var removeLockCalled = false
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = "NUM_9911223344",
                    messages = listOf(
                        smsEntity(
                            id = 1L,
                            threadKey = "NUM_9911223344",
                            rawAddress = "+919911223344",
                            contactName = "Alex",
                            body = "Private message",
                            timestampMillis = 1_740_000_000_000L,
                            category = SmsCategory.PERSONAL,
                            isRead = true
                        )
                    ),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    conversationLockMode = ChatLockMode.IN_INBOX,
                    onSetConversationLockMode = { mode ->
                        if (mode == null) removeLockCalled = true
                        threadActionMode = mode
                    }
                )
            }
        }
        composeRule.onNodeWithTag("thread_more_options_button").performClick()
        // Person chats on phones fold Mark read / Move category into the top of this menu, so on a short window the
        // lock items sit below the menu's fold; the menu scrolls, as it does for the user.
        composeRule.onNodeWithTag("thread_switch_lock_mode_action").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("thread_lock_vault_action").performScrollTo().performClick()
        assertTrue(removeLockCalled)
        assertNull(threadActionMode)
    }
}

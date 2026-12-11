package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.example.data.crypto.AppSettings
import com.example.data.db.BlockedSenderEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.SmsNotificationHelper
import com.example.domain.classifier.PowerSearchFilter
import com.example.domain.security.IncomingNotificationDecision
import com.example.domain.security.PrivacyAndFocusPolicy
import com.example.ui.privacy.BlockedAndSpamScreen
import com.example.ui.privacy.LockedVaultScreen
import com.example.ui.theme.TraiSmsTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class PrivacyAndFocusRelease1RobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @After
    fun tearDown() = runBlocking {
        val app = RuntimeEnvironment.getApplication() as TraiSmsApp
        app.container.database.lockedThreadDao().deleteAllLockedThreads()
        app.container.database.blockedSenderDao().deleteAllBlockedSenders()
        app.container.database.vipSenderDao().deleteAllVipSenders()
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    // ── Pure Policy Unit Tests (#1, #2, #3) ──────────────────────────────────────────────

    @Test
    fun quietHoursPolicy_handlesOvernightAndSameDayWindows_andVipGovOtpBypass() {
        // Overnight 22:00 -> 07:00
        assertTrue(PrivacyAndFocusPolicy.isWithinQuietHours(23, 30, 22, 0, 7, 0))
        assertTrue(PrivacyAndFocusPolicy.isWithinQuietHours(2, 15, 22, 0, 7, 0))
        assertFalse(PrivacyAndFocusPolicy.isWithinQuietHours(7, 0, 22, 0, 7, 0))
        assertFalse(PrivacyAndFocusPolicy.isWithinQuietHours(14, 0, 22, 0, 7, 0))

        // Same-day Work 09:00 -> 18:00
        assertTrue(PrivacyAndFocusPolicy.isWithinQuietHours(12, 0, 9, 0, 18, 0))
        assertFalse(PrivacyAndFocusPolicy.isWithinQuietHours(18, 0, 9, 0, 18, 0))
        assertFalse(PrivacyAndFocusPolicy.isWithinQuietHours(8, 59, 9, 0, 18, 0))

        val calAt23 = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 15)
        }.timeInMillis

        val quietOnSettings = AppSettings(
            quietHoursEnabled = true,
            quietHoursStartHour = 22,
            quietHoursEndHour = 7,
            quietHoursAllowOtp = true
        )

        // Blocked always suppresses regardless of VIP/OTP
        assertEquals(
            IncomingNotificationDecision.SUPPRESS_BLOCKED,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.PERSONAL,
                extractedOtp = "123456",
                isBlocked = true,
                isLocked = false,
                isMuted = false,
                isVip = true,
                settings = quietOnSettings,
                nowMillis = calAt23
            )
        )

        // Non-VIP Personal silenced during Quiet Hours
        assertEquals(
            IncomingNotificationDecision.SUPPRESS_QUIET_HOURS,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.PERSONAL,
                extractedOtp = null,
                isBlocked = false,
                isLocked = false,
                isMuted = false,
                isVip = false,
                settings = quietOnSettings,
                nowMillis = calAt23
            )
        )

        // VIP breaks through Quiet Hours
        assertEquals(
            IncomingNotificationDecision.POST_VIP,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.PERSONAL,
                extractedOtp = null,
                isBlocked = false,
                isLocked = false,
                isMuted = false,
                isVip = true,
                settings = quietOnSettings,
                nowMillis = calAt23
            )
        )

        // Government alert always breaks through Quiet Hours
        assertEquals(
            IncomingNotificationDecision.POST_NORMAL,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.GOVERNMENT,
                extractedOtp = null,
                isBlocked = false,
                isLocked = false,
                isMuted = false,
                isVip = false,
                settings = quietOnSettings,
                nowMillis = calAt23
            )
        )

        // OTP breaks through when quietHoursAllowOtp = true, silenced when false
        assertEquals(
            IncomingNotificationDecision.POST_NORMAL,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.OTP,
                extractedOtp = "482910",
                isBlocked = false,
                isLocked = false,
                isMuted = false,
                isVip = false,
                settings = quietOnSettings,
                nowMillis = calAt23
            )
        )
        assertEquals(
            IncomingNotificationDecision.SUPPRESS_QUIET_HOURS,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.OTP,
                extractedOtp = "482910",
                isBlocked = false,
                isLocked = false,
                isMuted = false,
                isVip = false,
                settings = quietOnSettings.copy(quietHoursAllowOtp = false),
                nowMillis = calAt23
            )
        )

        // Locked thread outside Quiet Hours posts neutral redacted alert
        assertEquals(
            IncomingNotificationDecision.POST_LOCKED_REDACTED,
            PrivacyAndFocusPolicy.evaluateIncomingNotification(
                category = SmsCategory.PERSONAL,
                extractedOtp = null,
                isBlocked = false,
                isLocked = true,
                isMuted = false,
                isVip = false,
                settings = AppSettings(quietHoursEnabled = false),
                nowMillis = calAt23
            )
        )
    }

    @Test
    fun trai1909Eligibility_enforces7DayWindowAccurately() {
        // TRAI TCCCPR amendment (12 Feb 2025): UCC complaints are accepted within 7 days of receipt.
        val now = 1_750_000_000_000L
        val tenHoursAgo = now - (10L * 3_600_000L)
        val eightyHoursAgo = now - (80L * 3_600_000L)
        val eightDaysAgo = now - (8L * 24L * 3_600_000L)

        assertTrue(PrivacyAndFocusPolicy.isEligibleForTrai1909(tenHoursAgo, now))
        assertEquals(158, PrivacyAndFocusPolicy.remainingTraiWindowHours(tenHoursAgo, now))

        assertTrue(PrivacyAndFocusPolicy.isEligibleForTrai1909(eightyHoursAgo, now))
        assertEquals(88, PrivacyAndFocusPolicy.remainingTraiWindowHours(eightyHoursAgo, now))

        assertFalse(PrivacyAndFocusPolicy.isEligibleForTrai1909(eightDaysAgo, now))
        assertEquals(0, PrivacyAndFocusPolicy.remainingTraiWindowHours(eightDaysAgo, now))
    }

    // ── Repository, Isolation, Notification Redaction & VIP Channel Tests ────────────────

    @Test
    fun lockedAndBlockedThreads_areIsolatedFromInboxSearchCountsAndNotifyCorrectly() {
        val app = RuntimeEnvironment.getApplication() as TraiSmsApp
        Shadows.shadowOf(app as Application).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.READ_SMS,
            Manifest.permission.RECEIVE_SMS
        )
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)

        runBlocking {
            val repo = app.container.smsRepository
            val now = System.currentTimeMillis()

            // 1. Lock +919800001111 in Vault -> incoming SMS must hide from Inbox/Search/Unread and post redacted "New message"
            repo.setThreadLocked("NUM_9800001111", true)
            repo.handleIncomingSms(
                rawAddress = "+919800001111",
                body = "Super secret vault message",
                timestampMillis = now
            )
            assertTrue(repo.observeCategoryThreads(SmsCategory.UNKNOWN).first().none { it.threadKey == "NUM_9800001111" })
            assertTrue(repo.searchActiveThreads("secret").first().none { it.threadKey == "NUM_9800001111" })
            assertTrue(
                repo.searchActiveThreadsWithFilters("secret", PowerSearchFilter()).first()
                    .none { it.threadKey == "NUM_9800001111" }
            )
            assertTrue(repo.observeLockedThreads().first().any { it.threadKey == "NUM_9800001111" })

            val posted = shadowNm.allNotifications
            assertTrue("Expected neutral notification for locked thread", posted.isNotEmpty())
            val latestNotif = posted.last()
            assertEquals("New message", latestNotif.extras.getCharSequence("android.title")?.toString())
            val notifText = latestNotif.extras.getCharSequence("android.text")?.toString().orEmpty()
            assertFalse("Locked notification must never leak body", notifText.contains("Super secret"))

            // 2. Block spam sender -> incoming SMS is silently quarantined (zero notifications, marked read, hidden from Inbox)
            nm.cancelAll()
            repo.blockSender("JD-SPAMLOAN-P", "JD-SPAMLOAN-P", "Spam Loan")
            repo.handleIncomingSms(
                rawAddress = "JD-SPAMLOAN-P",
                body = "Instant pre-approved loan 5 lakh click now!",
                timestampMillis = now + 1_000L
            )
            assertEquals("Blocked sender must post zero notifications", 0, shadowNm.allNotifications.size)
            assertTrue(repo.observeCategoryThreads(SmsCategory.PROMOTIONAL).first().none { it.threadKey == "JD-SPAMLOAN-P" })
            assertTrue(repo.observeBlockedMessages().first().any { it.threadKey == "JD-SPAMLOAN-P" })
            assertTrue(repo.observeSpam1909Candidates().first().any { it.threadKey == "JD-SPAMLOAN-P" })

            // 3. VIP sender creates dedicated NotificationChannel and breaks through Manual Quiet Mode
            app.container.settingsStore.updateSettings { it.copy(manualQuietModeEnabled = true) }
            val isNowVip = repo.toggleVipSender("NUM_9877771234", "Mom")
            assertTrue(isNowVip)
            val expectedChannelId = SmsNotificationHelper.vipChannelIdFor("NUM_9877771234")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                assertNotNull(nm.getNotificationChannel(expectedChannelId))
            }

            nm.cancelAll()
            // Non-VIP silenced during Manual Quiet Mode
            repo.handleIncomingSms(
                rawAddress = "+919866661111",
                body = "Casual update during quiet mode",
                timestampMillis = now + 2_000L
            )
            assertEquals("Non-VIP must be silenced during manual Quiet Mode", 0, shadowNm.allNotifications.size)

            // VIP breaks through Manual Quiet Mode on dedicated VIP channel
            repo.handleIncomingSms(
                rawAddress = "+919877771234",
                body = "Urgent family call needed",
                timestampMillis = now + 3_000L
            )
            assertEquals("VIP must break through Quiet Mode", 1, shadowNm.allNotifications.size)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                assertEquals(expectedChannelId, shadowNm.allNotifications.first().channelId)
            }

            // Removing VIP deletes the custom channel
            val stillVip = repo.toggleVipSender("NUM_9877771234", "Mom")
            assertFalse(stillVip)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                assertNull(nm.getNotificationChannel(expectedChannelId))
            }
        }
    }

    // ── Compose UI Tests: LockedVaultScreen & BlockedAndSpamScreen ───────────────────────

    @Test
    fun lockedVaultScreen_enforcesDeviceLockAndGateBeforeShowingThreads() {
        var unlockClicks = 0
        composeRule.setContent {
            TraiSmsTheme {
                LockedVaultScreen(
                    lockedThreads = emptyList(),
                    isUnlocked = false,
                    isDeviceSecure = false,
                    onRequestUnlock = { unlockClicks++ },
                    onOpenThread = {},
                    onUnlockThread = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("locked_vault_no_device_lock").assertIsDisplayed()
        composeRule.onNodeWithTag("locked_vault_open_security_settings_button").assertIsDisplayed()
        assertEquals(0, unlockClicks)
    }

    @Test
    fun blockedAndSpamScreen_enforces7DayEligibility_andFiresBatch1909Complaints() {
        val now = 1_750_000_000_000L
        val eligibleSpam = SmsMessageEntity(
            id = 501L,
            threadKey = "JD_LOANSPAM_P",
            rawAddress = "JD-LOANSPAM-P",
            contactName = null,
            body = "Instant personal loan approved today!",
            bodySha256 = "sha_501",
            timestampMillis = now - (5L * 3_600_000L),
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            confidenceScore = 1.0f,
            classificationSource = "TRAI_HEADER"
        )
        val expiredSpam = eligibleSpam.copy(
            id = 502L,
            threadKey = "JD_OLDSPAM_P",
            rawAddress = "JD-OLDSPAM-P",
            timestampMillis = now - (8L * 24L * 3_600_000L)
        )
        val reportedBatches = mutableListOf<List<String>>()

        composeRule.setContent {
            TraiSmsTheme {
                BlockedAndSpamScreen(
                    blockedSenders = listOf(
                        BlockedSenderEntity(
                            threadKey = "JD_LOANSPAM_P",
                            rawAddress = "JD-LOANSPAM-P",
                            displayName = "JD-LOANSPAM-P",
                            blockedAtMillis = now
                        )
                    ),
                    blockedMessages = listOf(eligibleSpam),
                    spam1909Candidates = listOf(eligibleSpam, expiredSpam),
                    nowMillis = now,
                    onUnblockSender = {},
                    onOpenThread = {},
                    onDeleteBlockedThread = {},
                    onReportBatchTo1909 = { list, cb ->
                        reportedBatches.add(list)
                        cb(list.size, 0)
                    },
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Blocked tab displays quarantined sender
        composeRule.onNodeWithTag("blocked_sender_card_JD_LOANSPAM_P").assertIsDisplayed()

        // Switch to Batch 1909 tab
        composeRule.onNodeWithTag("blocked_tab_1909").performClick()
        composeRule.waitForIdle()

        // Expired (>7 days) checkbox is disabled; eligible (<=7 days) can be selected and reported
        composeRule.onNodeWithTag("batch_1909_checkbox_502", useUnmergedTree = true).assertIsNotEnabled()
        composeRule.onNodeWithTag("batch_1909_checkbox_501", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_1909_send_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_1909_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("batch_1909_confirm_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, reportedBatches.size)
        assertEquals(1, reportedBatches[0].size)
        assertTrue(reportedBatches[0][0].contains("JD-LOANSPAM-P"))
    }
}

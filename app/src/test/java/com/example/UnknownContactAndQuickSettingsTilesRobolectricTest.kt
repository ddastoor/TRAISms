package com.example

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.service.quicksettings.Tile
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.db.BlockedSenderEntity
import com.example.data.db.LockedThreadEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.domain.classifier.UnknownContactNameExtractor
import com.example.tile.QuickSettingsTileController
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class UnknownContactAndQuickSettingsTilesRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var app: TraiSmsApp
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        runBlocking {
            app.container.database.smsDao().deleteAllMessages()
            app.container.database.lockedThreadDao().deleteAllLockedThreads()
            app.container.database.blockedSenderDao().deleteAllBlockedSenders()
            app.container.settingsStore.updateSettings {
                AppSettings(onboardingDismissed = true)
            }
        }
    }

    private fun sampleMsg(
        id: Long,
        rawAddress: String = "+919820112233",
        body: String,
        contactName: String? = null,
        isIncoming: Boolean = true,
        category: SmsCategory = SmsCategory.PERSONAL,
        timestampMillis: Long = 1_765_000_000_000L + id * 1_000L,
        extractedOtp: String? = null
    ) = SmsMessageEntity(
        id = id,
        threadKey = "NUM_9820112233",
        rawAddress = rawAddress,
        contactName = contactName,
        body = body,
        bodySha256 = "hash_$id",
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = false,
        category = category,
        extractedOtp = extractedOtp
    )

    @Test
    fun `01 extractor detects self-intro with company, delivery partner, sign-offs and titles`() {
        val introOrg = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(1L, body = "Hi, this is Rahul Sharma from Urban Company calling regarding your AC service."))
        )
        assertNotNull(introOrg)
        assertEquals("Rahul Sharma", introOrg!!.displayName)
        assertEquals("Urban Company", introOrg.organization)

        val introOrgSentence = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(11L, body = "Hi, this is Rahul Sharma from Urban Company. Reaching your gate in 5 mins."))
        )
        assertNotNull(introOrgSentence)
        assertEquals("Rahul Sharma", introOrgSentence!!.displayName)
        assertEquals("Urban Company", introOrgSentence.organization)

        val introOnly = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(2L, body = "Hello! I'm priya patel, we met at the conference."))
        )
        assertNotNull(introOnly)
        assertEquals("Priya Patel", introOnly!!.displayName)
        assertNull(introOnly.organization)

        val brandedPartner = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(3L, body = "Your Swiggy delivery partner Arjun Kumar is arriving with your order."))
        )
        assertNotNull(brandedPartner)
        assertEquals("Arjun Kumar", brandedPartner!!.displayName)
        assertEquals("Swiggy", brandedPartner.organization)

        val nameHere = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(4L, body = "Vikram Joshi here, reached the main gate."))
        )
        assertNotNull(nameHere)
        assertEquals("Vikram Joshi", nameHere!!.displayName)

        val titleAndInitial = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(5L, body = "Good morning, my name is Dr. R. Mehta. Your lab reports are ready."))
        )
        assertNotNull(titleAndInitial)
        assertEquals("Dr. R. Mehta", titleAndInitial!!.displayName)

        val signOff = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(6L, body = "Please confirm appointment slot for 4 PM.\nRegards, Ananya Rao"))
        )
        assertNotNull(signOff)
        assertEquals("Ananya Rao", signOff!!.displayName)

        val dashSig = UnknownContactNameExtractor.extractSuggestion(
            rawAddress = "+919820112233",
            messages = listOf(sampleMsg(7L, body = "Left the keys with security.\n- Rohan Kapoor"))
        )
        assertNotNull(dashSig)
        assertEquals("Rohan Kapoor", dashSig!!.displayName)
    }

    @Test
    fun `02 extractor strictly rejects OTPs, banking alerts, URLs, stopwords, TRAI headers and saved contacts`() {
        val rejectedBodies = listOf(
            "Your OTP is 482910. Hi this is Rahul from HDFC.",
            "Acct XX1234 debited Rs. 1500. Regards, Bank Team",
            "Hi this is Priya, click https://bit.ly/free-prize now!",
            "Hi, I'm busy right now, will call back soon.",
            "I am sorry for the delay today.",
            "Thanks, Support Team",
            "Hello, I am reaching downstairs in 5 mins."
        )
        rejectedBodies.forEachIndexed { idx, body ->
            val result = UnknownContactNameExtractor.extractSuggestion(
                rawAddress = "+919820112233",
                messages = listOf(sampleMsg(10L + idx, body = body))
            )
            assertNull("Expected null for false-positive body: $body", result)
        }

        val validIntro = listOf(sampleMsg(20L, body = "Hi, this is Rahul Sharma from Urban Company."))
        // TRAI alphanumeric header
        assertNull(UnknownContactNameExtractor.extractSuggestion("VM-HDFCBK-S", validIntro))
        // Short code (< 7 digits)
        assertNull(UnknownContactNameExtractor.extractSuggestion("56789", validIntro))
        // Already saved contact
        assertNull(
            UnknownContactNameExtractor.extractSuggestion(
                rawAddress = "+919820112233",
                messages = validIntro,
                resolvedContactName = "Rahul Sharma"
            )
        )
        // Custom nickname already set
        assertNull(
            UnknownContactNameExtractor.extractSuggestion(
                rawAddress = "+919820112233",
                messages = validIntro,
                customNickname = "AC Technician"
            )
        )
        // Group thread or blocked sender
        assertNull(UnknownContactNameExtractor.extractSuggestion("+919820112233", validIntro, isGroupThread = true))
        assertNull(UnknownContactNameExtractor.extractSuggestion("+919820112233", validIntro, isBlockedSender = true))
    }

    @Test
    fun `03 quick settings quiet mode tile state and deterministic toggle handle manual and scheduled hours`() = runBlocking {
        val nightCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 15)
        }
        val nightMillis = nightCal.timeInMillis

        // Initial OFF -> STATE_INACTIVE
        val offState = QuickSettingsTileController.computeQuietModeState(AppSettings(), nightMillis)
        assertEquals(Tile.STATE_INACTIVE, offState.tileState)
        assertFalse(offState.isActive)
        assertEquals("Off", offState.subtitle)

        // Toggle OFF -> Manual ON
        val afterFirstToggle = QuickSettingsTileController.toggleQuietMode(app.container.settingsStore, nightMillis)
        assertTrue(afterFirstToggle.manualQuietModeEnabled)
        val manualOnState = QuickSettingsTileController.computeQuietModeState(afterFirstToggle, nightMillis)
        assertEquals(Tile.STATE_ACTIVE, manualOnState.tileState)
        assertEquals("Manual ON", manualOnState.subtitle)

        // Toggle Manual ON -> OFF
        val afterSecondToggle = QuickSettingsTileController.toggleQuietMode(app.container.settingsStore, nightMillis)
        assertFalse(afterSecondToggle.manualQuietModeEnabled)

        // Scheduled Quiet Hours currently active at 23:15 -> tapping tile pauses scheduled hours so tile turns OFF
        app.container.settingsStore.updateSettings {
            it.copy(
                manualQuietModeEnabled = false,
                quietHoursEnabled = true,
                quietHoursStartHour = 22,
                quietHoursStartMinute = 0,
                quietHoursEndHour = 7,
                quietHoursEndMinute = 0
            )
        }
        val scheduledBefore = app.container.settingsStore.getSettingsSnapshot()
        val scheduledState = QuickSettingsTileController.computeQuietModeState(scheduledBefore, nightMillis)
        assertEquals(Tile.STATE_ACTIVE, scheduledState.tileState)
        assertEquals("Scheduled ON", scheduledState.subtitle)

        val afterPause = QuickSettingsTileController.toggleQuietMode(app.container.settingsStore, nightMillis)
        assertFalse(afterPause.quietHoursEnabled)
        assertFalse(afterPause.manualQuietModeEnabled)
        assertEquals(
            Tile.STATE_INACTIVE,
            QuickSettingsTileController.computeQuietModeState(afterPause, nightMillis).tileState
        )
    }

    @Test
    fun `04 copy latest otp tile respects lockscreen, app lock, locked vault and blocked senders`() = runBlocking {
        val db = app.container.database
        db.smsDao().insertMessage(
            SmsMessageEntity(
                id = 501L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "482913 is your HDFC Bank login OTP.",
                bodySha256 = "otp_501",
                timestampMillis = 1_765_000_010_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.OTP,
                extractedOtp = "482913"
            )
        )

        // Unlocked + App Lock OFF -> active tile with OTP
        val openState = QuickSettingsTileController.loadCopyOtpTileState(
            database = db,
            settings = AppSettings(appLockEnabled = false),
            isDeviceLocked = false
        )
        assertEquals(Tile.STATE_ACTIVE, openState.tileState)
        assertEquals("482913", openState.otpCode)
        assertFalse(openState.isRedacted)
        assertTrue(openState.subtitle.contains("482913"))

        // Device lockscreen locked -> strictly redacted!
        val lockedDeviceState = QuickSettingsTileController.loadCopyOtpTileState(
            database = db,
            settings = AppSettings(appLockEnabled = false),
            isDeviceLocked = true
        )
        assertEquals(Tile.STATE_INACTIVE, lockedDeviceState.tileState)
        assertNull(lockedDeviceState.otpCode)
        assertTrue(lockedDeviceState.isRedacted)
        assertFalse(lockedDeviceState.subtitle.contains("482913"))

        // Biometric App Lock enabled -> strictly redacted!
        val appLockedState = QuickSettingsTileController.loadCopyOtpTileState(
            database = db,
            settings = AppSettings(appLockEnabled = true),
            isDeviceLocked = false
        )
        assertEquals(Tile.STATE_INACTIVE, appLockedState.tileState)
        assertNull(appLockedState.otpCode)
        assertTrue(appLockedState.isRedacted)
        assertFalse(appLockedState.subtitle.contains("482913"))

        // Locked Vault thread -> excluded from Quick Settings OTP tile!
        db.lockedThreadDao().lockThread(
            LockedThreadEntity(threadKey = "VM_HDFCBK_T", lockedAtMillis = 1_765_000_020_000L)
        )
        val vaultedState = QuickSettingsTileController.loadCopyOtpTileState(
            database = db,
            settings = AppSettings(appLockEnabled = false),
            isDeviceLocked = false
        )
        assertEquals(Tile.STATE_INACTIVE, vaultedState.tileState)
        assertNull(vaultedState.otpCode)

        // Unlock from vault, then block sender -> still excluded!
        db.lockedThreadDao().unlockThread("VM_HDFCBK_T")
        db.blockedSenderDao().blockSender(
            BlockedSenderEntity(
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                blockedAtMillis = 1_765_000_030_000L
            )
        )
        val blockedState = QuickSettingsTileController.loadCopyOtpTileState(
            database = db,
            settings = AppSettings(appLockEnabled = false),
            isDeviceLocked = false
        )
        assertEquals(Tile.STATE_INACTIVE, blockedState.tileState)
        assertNull(blockedState.otpCode)
    }

    @Test
    fun `05 thread detail renders suggested contact banner, launches prefilled Contacts intent and sets nickname`() {
        var appliedNickname: String? = null
        val unknownMsgs = listOf(
            sampleMsg(
                id = 701L,
                rawAddress = "+919820112233",
                body = "Hi, this is Rahul Sharma from Urban Company. Reached your apartment gate."
            )
        )

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9820112233",
                    messages = unknownMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    onSetSenderNickname = { appliedNickname = it }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("suggested_contact_name_banner").assertIsDisplayed()
        composeRule.onNodeWithText("Save as Rahul Sharma • Urban Company?", substring = true).assertIsDisplayed()

        // 1-tap Save to Contacts fires pre-filled ContactsContract.Intents.Insert intent
        composeRule.onNodeWithTag("suggested_contact_save_button").performClick()
        composeRule.waitForIdle()

        val launchedIntent: Intent? = Shadows.shadowOf(composeRule.activity).nextStartedActivity
        assertNotNull("Expected Contacts Insert intent to be launched", launchedIntent)
        assertEquals(ContactsContract.Intents.Insert.ACTION, launchedIntent!!.action)
        assertEquals("+919820112233", launchedIntent.getStringExtra(ContactsContract.Intents.Insert.PHONE))
        assertEquals("Rahul Sharma", launchedIntent.getStringExtra(ContactsContract.Intents.Insert.NAME))
        assertEquals("Urban Company", launchedIntent.getStringExtra(ContactsContract.Intents.Insert.COMPANY))

        // 1-tap Use as Nickname saves nickname offline and dismisses banner
        composeRule.onNodeWithTag("suggested_contact_nickname_button").performClick()
        composeRule.waitForIdle()

        assertEquals("Rahul Sharma (Urban Company)", appliedNickname)
        assertEquals(0, composeRule.onAllNodesWithTag("suggested_contact_name_banner").fetchSemanticsNodes().size)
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
        runCatching { Snapshot.sendApplyNotifications() }
        runCatching { Shadows.shadowOf(Looper.getMainLooper()).idle() }
    }
}

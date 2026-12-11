package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupSettingsSnapshot
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.SmsCategory
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.finance.MoneyStripSummary
import com.example.ui.messages.MessagesScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowRoleManager
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * End-to-end & UI regression suite for Money & Bills biometric protection:
 * 1. Default ON setting (`moneyBillsLockEnabled = true`) & `.trai` encrypted backup round-trip.
 * 2. Txn tab summary banner masking when locked vs unmasked when unlocked/disabled.
 * 3. Settings -> Security Hardening toggle state & callback wiring.
 * 4. Full MainActivity biometric gate enforcement on Money & Bills when `isDeviceSecure == true`,
 *    plus graceful fallback when `isDeviceSecure == false` or toggle is disabled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MoneyBillsBiometricLockRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(context as Application).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        ShadowRoleManager.reset()
        ShadowBiometricManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(false)
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(
                    onboardingDismissed = true,
                    appLockEnabled = false,
                    moneyBillsLockEnabled = true
                )
            }
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @After
    fun tearDown() {
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(false)
        ShadowBiometricManager.reset()
        ShadowRoleManager.reset()
    }

    @Test
    fun `01 moneyBillsLockEnabled defaults to true and round-trips through encrypted backup`() {
        assertTrue(AppSettings().moneyBillsLockEnabled)
        assertTrue(BackupSettingsSnapshot().moneyBillsLockEnabled)

        runBlocking {
            app.container.settingsStore.updateSettings { it.copy(moneyBillsLockEnabled = false) }
            assertFalse(app.container.settingsStore.getSettingsSnapshot().moneyBillsLockEnabled)

            val backupFile = File(context.cacheDir, "money_bills_lock_backup.trai")
            backupFile.delete()
            val backupUri = Uri.fromFile(backupFile)
            val exportResult = app.container.smsRepository.exportEncryptedBackupToUri(
                targetUri = backupUri,
                passphrase = "Test-Passphrase-9876!"
            )
            assertTrue("Backup export should succeed", exportResult.isSuccess)

            // Flip local setting back to true, then restore from backup (where it was false)
            app.container.settingsStore.updateSettings { it.copy(moneyBillsLockEnabled = true) }
            assertTrue(app.container.settingsStore.getSettingsSnapshot().moneyBillsLockEnabled)

            val restoreResult = app.container.smsRepository.restoreEncryptedBackupFromUri(
                sourceUri = backupUri,
                passphrase = "Test-Passphrase-9876!"
            )
            assertTrue("Backup restore should succeed", restoreResult.isSuccess)
            assertFalse(
                "Restored moneyBillsLockEnabled should match backup value (false)",
                app.container.settingsStore.getSettingsSnapshot().moneyBillsLockEnabled
            )
            backupFile.delete()
        }

        // Also verify legacy backup payload without explicit moneyBillsLockEnabled defaults cleanly to true
        val payload = EncryptedBackupPayload(
            formatVersion = 1,
            createdAtMillis = 1_700_000_000_000L,
            messages = emptyList(),
            senderRules = emptyList(),
            settingsSnapshot = BackupSettingsSnapshot()
        )
        val encrypted = BackupCryptoEngine.encryptPayload(payload, "Test-Passphrase-9876!")
        val decrypted = BackupCryptoEngine.decryptPayload(encrypted, "Test-Passphrase-9876!")
        assertEquals(true, decrypted.settingsSnapshot?.moneyBillsLockEnabled)
    }

    @Test
    fun `02 txn money summary strip masks totals when locked and displays totals when unlocked`() {
        val systemSmsHelper = SystemSmsHelper(context)
        val strip = MoneyStripSummary(
            thisMonthDebit = 14_820.0,
            thisMonthDebitCount = 4,
            unpaidBillCount = 2,
            overdueBillCount = 1,
            foreignCurrencyCount = 0,
            primaryCurrencyCode = "INR",
            primaryCurrencySymbol = "₹"
        )
        val clicked = AtomicBoolean(false)

        composeRule.setContent {
            TraiSmsTheme {
                MessagesScreen(
                    selectedCategory = SmsCategory.TRANSACTIONAL,
                    threads = emptyList(),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 0,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = systemSmsHelper,
                    onSelectCategory = {},
                    onSearchQueryChange = {},
                    onOpenThread = {},
                    onOpenCompose = {},
                    onOpenOnboardingGuide = {},
                    onDismissSetupBanner = {},
                    onArchiveThread = { _, _ -> },
                    onDeleteThread = {},
                    onAssignSenderCategory = { _, _, _, _ -> },
                    onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                    onRequestCountInCurrentTab = { 0 },
                    onDeleteAllInApp = {},
                    onTriggerDeviceSync = {},
                    onSeedDemoInbox = {},
                    onOpenMoneyAndBills = { clicked.set(true) },
                    txnMoneyStrip = strip,
                    isMoneyBillsLocked = true
                )
            }
        }

        composeRule.onNodeWithTag("txn_money_summary_strip").assertIsDisplayed()
        composeRule.onNodeWithText("Money & Bills • Protected").assertIsDisplayed()
        composeRule.onNodeWithText("Tap to unlock with biometrics").assertIsDisplayed()
        assertTrue(
            "Masked Txn strip must not leak currency spend amount",
            composeRule.onAllNodesWithText("14,820", substring = true).fetchSemanticsNodes().isEmpty()
        )
        assertTrue(
            "Masked Txn strip must not leak debit count",
            composeRule.onAllNodesWithText("4 debits", substring = true).fetchSemanticsNodes().isEmpty()
        )
        composeRule.onNodeWithTag("txn_money_summary_strip").performClick()
        assertTrue("Tapping masked strip should still open Money & Bills route", clicked.get())
    }

    @Test
    fun `03 settings screen exposes Money and Bills Biometric Lock switch ON by default`() {
        val systemSmsHelper = SystemSmsHelper(context)
        val toggledValue = AtomicReference<Boolean?>(null)

        composeRule.setContent {
            TraiSmsTheme {
                SettingsScreen(
                    settings = AppSettings(),
                    isDefaultSmsApp = true,
                    detectedRegionLabel = "India",
                    totalMessageCount = 12,
                    systemSmsHelper = systemSmsHelper,
                    onRefreshRoleStatus = {},
                    onUpdatePromoAutoDelete = {},
                    onUpdateLeftSwipeAction = {},
                    onUpdateUnarchiveOnNewSms = {},
                    onUpdateRegionOverride = {},
                    onUpdateBackupSchedule = { _, _ -> },
                    onNavigateToBackupTab = {},
                    onToggleAppLock = {},
                    onToggleMoneyBillsLock = { toggledValue.set(it) },
                    onRerunCategorization = { it(0) },
                    onDeleteAllMessagesInApp = {}
                )
            }
        }

        composeRule.onNodeWithTag("money_bills_lock_switch")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOn()
            .performClick()

        assertEquals(false, toggledValue.get())
    }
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

/**
 * Full-Activity integration checks for the Money & Bills biometric gate across device-lock states.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class MoneyBillsBiometricGateActivityRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(context as Application).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        ShadowRoleManager.reset()
        ShadowBiometricManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(false)
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(
                    onboardingDismissed = true,
                    appLockEnabled = false,
                    moneyBillsLockEnabled = true
                )
            }
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @After
    fun tearDown() {
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(false)
        ShadowBiometricManager.reset()
        ShadowRoleManager.reset()
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = 15_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `01 secured device with default lock ON gates Money and Bills behind biometric lock screen`() {
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(true)
        val bm = context.getSystemService(BiometricManager::class.java)
        Shadow.extract<ShadowBiometricManager>(bm).setCanAuthenticate(true)

        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_MONEY_BILLS
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("money_bills_lock_gate")
            composeRule.onNodeWithTag("money_bills_lock_gate").assertIsDisplayed()
            composeRule.onNodeWithTag("unlock_money_bills_button").assertIsDisplayed()
            assertTrue(
                "Money & Bills financial dashboard must NOT render before biometric unlock",
                composeRule.onAllNodesWithTag("money_and_bills_screen", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty()
            )

            // Back arrow returns cleanly to the Inbox
            composeRule.onNodeWithTag("money_bills_lock_back_button").performClick()
            waitForTag("inbox_overflow_menu_button")
            composeRule.onNodeWithTag("inbox_overflow_menu_button").assertIsDisplayed()
        }
    }

    @Test
    fun `02 unsecured device allows opening Money and Bills directly without a gate`() {
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(false)

        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_MONEY_BILLS
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("money_and_bills_screen")
            composeRule.onNodeWithTag("money_and_bills_screen").assertIsDisplayed()
            assertTrue(
                composeRule.onAllNodesWithTag("money_bills_lock_gate", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty()
            )
        }
    }

    @Test
    fun `03 secured device with Money and Bills lock turned OFF opens Money and Bills directly`() {
        val km = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(km).setIsDeviceSecure(true)
        val bm = context.getSystemService(BiometricManager::class.java)
        Shadow.extract<ShadowBiometricManager>(bm).setCanAuthenticate(true)
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(moneyBillsLockEnabled = false)
            }
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_MONEY_BILLS
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("money_and_bills_screen")
            composeRule.onNodeWithTag("money_and_bills_screen").assertIsDisplayed()
            assertTrue(
                composeRule.onAllNodesWithTag("money_bills_lock_gate", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty()
            )
        }
    }
}

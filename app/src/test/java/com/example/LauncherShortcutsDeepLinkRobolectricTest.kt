package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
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
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Verifies all 4 Android Launcher Shortcuts (`res/xml/shortcuts.xml`) route cleanly into
 * `MainActivity` AND strictly respect Biometric App Lock when enabled.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class LauncherShortcutsDeepLinkRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createEmptyComposeRule()

    private lateinit var app: TraiSmsApp
    private lateinit var context: Context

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
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(onboardingDismissed = true, appLockEnabled = false)
            }
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @After
    fun tearDown() {
        ShadowBiometricManager.reset()
        ShadowRoleManager.reset()
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = 15_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `01 new sms launcher shortcut opens compose screen`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_COMPOSE
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("compose_recipient_input")
            composeRule.onNodeWithTag("compose_recipient_input").assertIsDisplayed()
        }
    }

    @Test
    fun `02 a pinned shortcut to the removed Money and Bills screen just opens the inbox`() {
        // Money & Bills was removed in v1.0.104; a home-screen shortcut pinned before the update must not crash.
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "com.traisms.app.action.SHORTCUT_MONEY_BILLS"
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("inbox_overflow_menu_button")
            composeRule.onNodeWithTag("inbox_overflow_menu_button").assertIsDisplayed()
        }
    }

    @Test
    fun `03 reminders launcher shortcut opens reminders screen`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_REMINDERS
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("reminders_screen")
            composeRule.onNodeWithTag("reminders_screen").assertIsDisplayed()
        }
    }

    @Test
    fun `04 locked vault launcher shortcut opens locked vault screen`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_LOCKED_VAULT
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("locked_vault_screen")
            composeRule.onNodeWithTag("locked_vault_screen").assertIsDisplayed()
        }
    }

    @Test
    fun `05 launcher shortcuts strictly enforce biometric app lock gate when enabled`() {
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).setIsDeviceSecure(true)
        val biometricManager = context.getSystemService(BiometricManager::class.java)
        val shadowBiometric = Shadow.extract<ShadowBiometricManager>(biometricManager)
        shadowBiometric.setCanAuthenticate(true)
        shadowBiometric.setAuthenticatorType(BiometricManager.Authenticators.BIOMETRIC_STRONG)
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(onboardingDismissed = true, appLockEnabled = true)
            }
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = TraiSmsLauncherShortcuts.ACTION_SHORTCUT_REMINDERS
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("app_lock_gate_screen")
            composeRule.onNodeWithTag("app_lock_gate_screen").assertIsDisplayed()
            assert(composeRule.onAllNodesWithTag("reminders_screen").fetchSemanticsNodes().isEmpty())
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
}

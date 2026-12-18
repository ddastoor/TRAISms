package com.example

import android.content.Context
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import com.example.data.crypto.AppSettings
import com.example.data.crypto.DatabaseKeyFailure
import com.example.data.crypto.DatabaseKeyState
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.crypto.TinkKeyManager
import com.example.data.crypto.VaultRecovery
import com.example.ui.backup.BackupScreen
import com.example.ui.theme.TraiSmsTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * v1.0.101 hardening: the recovery screen shown instead of a crash when MySms' database key is lost, the
 * WorkManager start-up guard, and the Backup screen's note on what a backup holds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class VaultRecoveryAndHardeningRobolectricTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        VaultRecovery.checkOverride = null
    }

    @Test
    fun lostDatabaseKeyShowsTheRecoveryScreenInsteadOfOpeningTheInbox() {
        VaultRecovery.checkOverride = { DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEYSTORE, null) }
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("vault_recovery_screen").assertIsDisplayed()
            composeRule.onNodeWithText("MySms can't unlock its messages").assertIsDisplayed()
            composeRule.onNodeWithTag("vault_recovery_try_again").assertIsDisplayed()
            // The inbox (and the view model that opens the database) never started.
            assertTrue(composeRule.onAllNodesWithTagCount("bottom_navigation_bar") == 0)
        }
    }

    @Test
    fun tryAgainStaysOnTheRecoveryScreenWhileStillLockedAndOpensMySmsOnceTheKeyIsBack() {
        val state = AtomicReference<DatabaseKeyState>(DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEY_FILE, null))
        VaultRecovery.checkOverride = { state.get() }
        ActivityScenario.launch(MainActivity::class.java).use {
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("vault_recovery_try_again").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("vault_recovery_still_locked").assertIsDisplayed()

            state.set(DatabaseKeyState.Ok)
            composeRule.onNodeWithTag("vault_recovery_try_again").performClick()
            composeRule.waitForIdle()
            assertTrue(composeRule.onAllNodesWithTagCount("vault_recovery_screen") == 0)
        }
    }

    @Test
    fun startFreshAsksForConfirmationThenResetsAndRestarts() {
        VaultRecovery.checkOverride = { DatabaseKeyState.Unavailable(DatabaseKeyFailure.KEY_FILE, null) }
        val restarted = AtomicBoolean(false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.restartAfterVaultReset = { restarted.set(true) } }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("vault_recovery_start_fresh").performScrollTo().performClick()
            composeRule.waitForIdle()
            // Nothing happens until it's confirmed.
            assertFalse(restarted.get())
            composeRule.onNodeWithTag("vault_recovery_confirm_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("vault_recovery_confirm_start_fresh").performClick()
            composeRule.waitForIdle()
            // No screen lock on this test device, so no credential prompt: straight to the reset and restart.
            assertTrue(restarted.get())
        }
    }

    @Test
    fun startFreshForADamagedKeyFileKeepsTheKeysAndSettings() {
        val files = createVaultFiles()
        VaultRecovery.startFresh(context, DatabaseKeyFailure.KEY_FILE)
        assertFalse("database deleted", files.database.exists())
        assertFalse("database key file deleted", files.keyFile.exists())
        assertTrue("settings kept: the keystore key still reads them", files.settings.exists())
        assertTrue("keyset kept", keysetPreferencesExist())
        assertTrue("MMS attachments are never touched", files.attachment.exists())
    }

    @Test
    fun startFreshForALostKeystoreKeyAlsoRemovesTheKeysetAndTheSettingsItEncrypted() {
        val files = createVaultFiles()
        VaultRecovery.startFresh(context, DatabaseKeyFailure.KEYSTORE)
        assertFalse(files.database.exists())
        assertFalse(files.keyFile.exists())
        assertFalse(files.settings.exists())
        assertFalse(keysetPreferencesExist())
        assertTrue("MMS attachments are never touched", files.attachment.exists())
    }

    @Test
    fun theKeyCheckPassesWhereThereIsNoAndroidKeystore() {
        // Robolectric has no AndroidKeyStore: the check must never send tests (or such devices) to recovery.
        assertEquals(DatabaseKeyState.Ok, TinkKeyManager(context).checkDatabaseKey())
    }

    @Test
    fun workManagerStartsOnDemandWithAHandlerForADamagedDataStore() {
        val app = context.applicationContext
        assertTrue(app is Configuration.Provider)
        assertNotNull((app as Configuration.Provider).workManagerConfiguration.initializationExceptionHandler)
    }

    @Test
    fun backupScreenSaysAttachmentsAreNotInABackup() {
        ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    TraiSmsTheme {
                        BackupScreen(
                            settings = AppSettings(),
                            totalMessagesInDb = 120,
                            isBackupInProgress = false,
                            onSaveDriveDestination = { _, _ -> },
                            onSaveBackupPassphrase = {},
                            onUpdateBackupSchedule = { _, _ -> },
                            onRunManualBackupNow = {},
                            onRunRestoreFromUri = { _, _, _ -> }
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("backup_contents_note").assertIsDisplayed()
            composeRule.onNodeWithText("Not included: photos", substring = true).assertIsDisplayed()
        }
    }

    private class VaultFiles(val database: File, val keyFile: File, val settings: File, val attachment: File)

    private fun createVaultFiles(): VaultFiles {
        // The app's start-up housekeeping loads its Tink keyset on a background thread, and loading it writes the keyset
        // preferences. Load it now (it is cached after the first time), so that write can't land after the reset.
        (context as TraiSmsApp).container.tinkKeyManager.getAead()
        val database = context.getDatabasePath(TinkKeyManager.DB_FILE_NAME).apply {
            parentFile?.mkdirs()
            writeText("locked")
        }
        val keyFile = File(context.noBackupFilesDir, TinkKeyManager.DB_PASSPHRASE_FILE).apply { writeText("key") }
        val settings = File(context.noBackupFilesDir, EncryptedSettingsStore.SETTINGS_FILE_NAME).apply { writeText("s") }
        val attachment = File(context.filesDir, "mms_attachments/photo.jpg").apply {
            parentFile?.mkdirs()
            writeText("jpg")
        }
        context.getSharedPreferences(TinkKeyManager.KEYSET_PREFERENCES_FILE, Context.MODE_PRIVATE)
            .edit().putString("probe", "keyset").commit()
        return VaultFiles(database, keyFile, settings, attachment)
    }

    private fun keysetPreferencesExist(): Boolean =
        context.getSharedPreferences(TinkKeyManager.KEYSET_PREFERENCES_FILE, Context.MODE_PRIVATE).contains("probe")

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTagCount(tag: String): Int =
        onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().size
}

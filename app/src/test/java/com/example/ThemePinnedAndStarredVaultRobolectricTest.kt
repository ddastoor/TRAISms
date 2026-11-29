package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.BackupMessageRecord
import com.example.data.crypto.EncryptedBackupPayload
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.ui.settings.SettingsScreen
import com.example.ui.starred.StarredVaultScreen
import com.example.ui.theme.TraiSmsTheme
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ThemePinnedAndStarredVaultRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            app.container.database.smsDao().deleteAllMessages()
            app.container.database.pinnedThreadDao().deleteAllPinnedThreads()
            app.container.database.starredMessageDao().deleteAllStarredMessages()
        }
    }

    @Test
    fun `amoled black theme uses pure black surface and settings selector updates mode`() {
        var bgColor = Color.White
        var currentMode by mutableStateOf(AppThemeMode.AMOLED_BLACK)

        composeTestRule.setContent {
            TraiSmsTheme(themeMode = currentMode) {
                bgColor = MaterialTheme.colorScheme.background
                SettingsScreen(
                    settings = AppSettings(themeMode = currentMode),
                    isDefaultSmsApp = true,
                    detectedRegionLabel = "IN",
                    totalMessageCount = 0,
                    systemSmsHelper = app.container.systemSmsHelper,
                    onRefreshRoleStatus = {},
                    onUpdatePromoAutoDelete = {},
                    onUpdateLeftSwipeAction = {},
                    onUpdateUnarchiveOnNewSms = {},
                    onUpdateRegionOverride = {},
                    onUpdateBackupSchedule = { _, _ -> },
                    onNavigateToBackupTab = {},
                    onToggleAppLock = {},
                    onRerunCategorization = {},
                    onDeleteAllMessagesInApp = {},
                    themeMode = currentMode,
                    onUpdateThemeMode = { currentMode = it }
                )
            }
        }

        assertEquals(Color(0xFF000000), bgColor)
        composeTestRule.onNodeWithTag("settings_theme_mode_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("theme_option_dark").performClick()
        composeTestRule.waitForIdle()
        assertEquals(AppThemeMode.DARK, currentMode)
    }

    @Test
    fun `pinned threads sort first and starred messages survive promotional and otp auto delete`() = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        val oldPinnedId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_1111111111",
                rawAddress = "+911111111111",
                body = "Pinned older chat",
                bodySha256 = "p1",
                timestampMillis = 1000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )
        assertTrue(oldPinnedId > 0L)
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_2222222222",
                rawAddress = "+912222222222",
                body = "Unpinned newer chat",
                bodySha256 = "p2",
                timestampMillis = 5000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )
        repo.setThreadPinned("NUM_1111111111", true)

        val threads = repo.observeCategoryThreads(SmsCategory.PERSONAL, unreadOnly = false).first()
        assertEquals(2, threads.size)
        assertEquals("NUM_1111111111", threads[0].threadKey)
        assertTrue(threads[0].isPinned)

        val oldCutoff = System.currentTimeMillis() - 40L * 24L * 60L * 60L * 1000L
        val starredPromoId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "AX-DEAL-P",
                rawAddress = "AX-DEAL-P",
                body = "Starred voucher code SAVE50",
                bodySha256 = "sp1",
                timestampMillis = oldCutoff,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PROMOTIONAL
            )
        )
        val unstarredPromoId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "AX-SPAM-P",
                rawAddress = "AX-SPAM-P",
                body = "Spam offer",
                bodySha256 = "up1",
                timestampMillis = oldCutoff,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PROMOTIONAL
            )
        )
        val starredOtpId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-BANK-T",
                rawAddress = "VM-BANK-T",
                body = "998877 is your OTP",
                bodySha256 = "so1",
                timestampMillis = oldCutoff,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.OTP,
                extractedOtp = "998877"
            )
        )

        repo.toggleStarMessage(starredPromoId, "AX-DEAL-P")
        repo.toggleStarMessage(starredOtpId, "VM-BANK-T")

        repo.purgeExpiredPromotionalMessages(7)
        repo.purgeExpiredOtpMessages(7)
        repo.deleteAllActiveInCategory(SmsCategory.PROMOTIONAL)

        val remainingIds = dao.getAllMessagesSnapshot().map { it.id }.toSet()
        assertTrue(starredPromoId in remainingIds)
        assertTrue(starredOtpId in remainingIds)
        assertTrue(unstarredPromoId !in remainingIds)
    }

    @Test
    fun `starred vault ui and legacy backup compatibility restore work cleanly`() = runBlocking {
        val legacyPayload = EncryptedBackupPayload(
            formatVersion = 1,
            createdAtMillis = 1700000000000L,
            messages = listOf(
                BackupMessageRecord(
                    threadKey = "NUM_9988776655",
                    rawAddress = "+919988776655",
                    body = "Legacy backed up SMS",
                    bodySha256 = BackupCryptoEngine.sha256Hex("Legacy backed up SMS"),
                    timestampMillis = 1700000000000L,
                    isIncoming = true,
                    isRead = true,
                    isArchived = false,
                    category = SmsCategory.PERSONAL
                )
            ),
            senderRules = emptyList()
        )
        val tmpFile = File(context.cacheDir, "legacy_test_backup.trai")
        try {
            tmpFile.writeBytes(BackupCryptoEngine.encryptPayload(legacyPayload, "Passphrase123!"))
            val restoreResult = app.container.smsRepository.restoreEncryptedBackupFromUri(
                Uri.fromFile(tmpFile),
                "Passphrase123!"
            )
            assertTrue(restoreResult.isSuccess)
            assertEquals(1, restoreResult.getOrNull()?.insertedCount)
        } finally {
            tmpFile.delete()
        }

        val starredMsg = SmsMessageEntity(
            id = 99L,
            threadKey = "NUM_9988776655",
            rawAddress = "+919988776655",
            body = "Important receipt",
            bodySha256 = "r99",
            timestampMillis = 1700000000000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.PERSONAL
        )
        var unstarredId: Long? = null
        var openedThread: String? = null

        composeTestRule.setContent {
            TraiSmsTheme {
                StarredVaultScreen(
                    starredMessages = listOf(starredMsg),
                    onBack = {},
                    onOpenThread = { openedThread = it },
                    onUnstarMessage = { unstarredId = it.id }
                )
            }
        }

        composeTestRule.onNodeWithTag("starred_vault_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("starred_vault_item_99").performClick()
        assertEquals("NUM_9988776655", openedThread)
        composeTestRule.onNodeWithTag("unstar_message_button_99").performClick()
        assertEquals(99L, unstarredId)
    }
}

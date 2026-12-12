package com.example

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.EncryptedSettingsStore
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.TinkAppSettingsSerializer
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.ui.messages.MessagesScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.worker.OtpCleanupWorker
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class OtpAutoDeleteRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            systemSmsHelper = SystemSmsHelper(context)
            app.container.database.smsDao().deleteAllMessages()
            app.container.settingsStore.updateSettings {
                AppSettings(
                    promoAutoDeleteDays = 0,
                    otpAutoDeleteDays = 0,
                    initialSyncCompleted = true,
                    onboardingDismissed = true
                )
            }
        }
    }

    @After
    fun tearDown(): Unit {
        runBlocking {
            app.container.database.smsDao().deleteAllMessages()
            app.container.settingsStore.updateSettings {
                it.copy(
                    promoAutoDeleteDays = 0,
                    otpAutoDeleteDays = 0,
                    sectionAutoDeleteDays = emptyMap(),
                    initialSyncCompleted = true,
                    onboardingDismissed = true
                )
            }
            tempStorageDirs.forEach { dir -> dir.deleteRecursively() }
            tempStorageDirs.clear()
        }
    }

    @Test
    fun `purgeExpiredOtpMessages deletes strictly expired unarchived OTP messages while keeping recent OTP archived OTP and all 7 other categories`(): Unit {
        runBlocking {
        val smsDao = app.container.database.smsDao()
        val repository = app.container.smsRepository

        val now = System.currentTimeMillis()
        val tenDaysAgo = now - (10L * DAY_MILLIS)
        val oneHourAgo = now - HOUR_MILLIS

        // 2 expired unarchived OTP messages (10 days old)
        val expiredOtpId1 = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1001L,
                threadKey = "VM-HDFCBK-T",
                body = "482910 is your OTP for netbanking login.",
                timestampMillis = tenDaysAgo,
                category = SmsCategory.OTP,
                isArchived = false,
                extractedOtp = "482910"
            )
        )
        val expiredOtpId2 = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1002L,
                threadKey = "AD-ICICIB-T",
                body = "739104 is your One Time Password for card txn.",
                timestampMillis = tenDaysAgo - 60_000L,
                category = SmsCategory.OTP,
                isArchived = false,
                extractedOtp = "739104"
            )
        )

        // 1 recent unarchived OTP message (1 hour old)
        val recentOtpId = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1003L,
                threadKey = "VM-SBIBNK-T",
                body = "654321 is your SBI login verification code.",
                timestampMillis = oneHourAgo,
                category = SmsCategory.OTP,
                isArchived = false,
                extractedOtp = "654321"
            )
        )

        // 1 expired ARCHIVED OTP message (10 days old, isArchived = true)
        val archivedExpiredOtpId = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1004L,
                threadKey = "AX-AXISBK-T",
                body = "998877 is your archived OTP code.",
                timestampMillis = tenDaysAgo,
                category = SmsCategory.OTP,
                isArchived = true,
                extractedOtp = "998877"
            )
        )

        // Expired unarchived messages across all 7 non-OTP categories (all 10 days old)
        val nonOtpCategories = listOf(
            SmsCategory.PERSONAL,
            SmsCategory.TRANSACTIONAL,
            SmsCategory.SERVICE,
            SmsCategory.PROMOTIONAL,
            SmsCategory.GOVERNMENT,
            SmsCategory.UNKNOWN,
            SmsCategory.OTHER
        )
        assertEquals(7, nonOtpCategories.size)
        assertEquals(SmsCategory.entries.filter { it != SmsCategory.OTP }.toSet(), nonOtpCategories.toSet())

        val nonOtpSeededIds = nonOtpCategories.mapIndexed { index, category ->
            category to smsDao.insertMessage(
                buildSeededMessage(
                    systemSmsId = 2001L + index,
                    threadKey = "SENDER-${category.name}",
                    body = "Expired 10-day message in ${category.title}",
                    timestampMillis = tenDaysAgo,
                    category = category,
                    isArchived = false
                )
            )
        }.toMap()

        assertEquals(11, smsDao.getAllMessagesSnapshot().size)

        // 1. Disabled / non-positive retention (0 and negative) must delete 0 messages
        assertEquals(0, repository.purgeExpiredOtpMessages(0))
        assertEquals(0, repository.purgeExpiredOtpMessages(-1))
        assertEquals(11, smsDao.getAllMessagesSnapshot().size)

        // 2. Retention window wider than 10 days (15 days) must also delete 0 messages
        assertEquals(0, repository.purgeExpiredOtpMessages(15))
        assertEquals(11, smsDao.getAllMessagesSnapshot().size)

        // 3. DAO system-ID lookup for 7-day cutoff returns strictly the 2 expired unarchived OTP system IDs
        val sevenDayCutoff = System.currentTimeMillis() - (7L * DAY_MILLIS)
        assertEquals(
            setOf(1001L, 1002L),
            smsDao.getExpiredOtpSystemIds(sevenDayCutoff).toSet()
        )

        // 4. purgeExpiredOtpMessages(7) deletes strictly the 2 expired unarchived OTP messages
        val purgedCount = repository.purgeExpiredOtpMessages(7)
        assertEquals(2, purgedCount)

        val remainingMessages = smsDao.getAllMessagesSnapshot()
        assertEquals(9, remainingMessages.size)

        val remainingById = remainingMessages.associateBy { it.id }
        assertFalse("Expired unarchived OTP #1 must be deleted", expiredOtpId1 in remainingById)
        assertFalse("Expired unarchived OTP #2 must be deleted", expiredOtpId2 in remainingById)

        // Recent unarchived OTP is preserved
        val keptRecentOtp = remainingById[recentOtpId]
        assertTrue("Recent unarchived OTP must remain intact", keptRecentOtp != null)
        assertEquals(SmsCategory.OTP, keptRecentOtp!!.category)
        assertFalse(keptRecentOtp.isArchived)
        assertEquals("654321", keptRecentOtp.extractedOtp)

        // Expired ARCHIVED OTP is preserved
        val keptArchivedOtp = remainingById[archivedExpiredOtpId]
        assertTrue("Archived OTP must never be auto-deleted", keptArchivedOtp != null)
        assertEquals(SmsCategory.OTP, keptArchivedOtp!!.category)
        assertTrue(keptArchivedOtp.isArchived)
        assertEquals("998877", keptArchivedOtp.extractedOtp)

        // Every single message across all 7 non-OTP categories is 100% intact
        nonOtpSeededIds.forEach { (category, seededId) ->
            val keptNonOtp = remainingById[seededId]
            assertTrue("Expired message in $category must never be touched by OTP cleanup", keptNonOtp != null)
            assertEquals(category, keptNonOtp!!.category)
            assertFalse(keptNonOtp.isArchived)
        }

        // Verify WorkScheduler schedule sync & OtpCleanupWorker constant execute cleanly offline
        assertEquals("traisms_otp_auto_cleanup_work", OtpCleanupWorker.UNIQUE_WORK_NAME)
        app.container.workScheduler.syncOtpCleanupSchedule(7)
        app.container.workScheduler.syncOtpCleanupSchedule(0)
        }
    }

    @Test
    fun `MessagesScreen never displays in-tab auto-delete bar across any tab or search state`(): Unit {
        var selectedCategory by mutableStateOf(SmsCategory.PERSONAL)
        var searchQuery by mutableStateOf("")

        composeTestRule.setContent {
            TraiSmsTheme {
                Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                    MessagesScreen(
                        selectedCategory = selectedCategory,
                        threads = emptyList(),
                        categoryCounts = emptyMap(),
                        totalMessageCount = 0,
                        searchQuery = searchQuery,
                        leftSwipeAction = LeftSwipeAction.ARCHIVE,
                        activeRegionBadge = "IN • India",
                        syncProgress = SyncProgressState(),
                        isDefaultSmsApp = true,
                        showSetupBanner = false,
                        showEmulatorDemoBanner = false,
                        systemSmsHelper = systemSmsHelper,
                        onSelectCategory = { selectedCategory = it },
                        onSearchQueryChange = { searchQuery = it },
                        onOpenThread = {},
                        onOpenCompose = {},
                        onOpenOnboardingGuide = {},
                        onDismissSetupBanner = {},
                        onArchiveThread = { _, _ -> },
                        onDeleteThread = {},
                        onAssignSenderCategory = { _, _, _, _ -> },
                        onDeleteAllInCurrentTab = { _, _ -> },
                        onRequestCountInCurrentTab = { 0 },
                        onDeleteAllInApp = {},
                        onTriggerDeviceSync = {},
                        onSeedDemoInbox = {},
                        promoAutoDeleteDays = 7,
                        otpAutoDeleteDays = 3,
                        onUpdatePromoAutoDelete = {},
                        onUpdateOtpAutoDelete = {}
                    )
                }
            }
        }

        // Verify zero in-tab auto-delete nodes across all 8 tabs with empty and non-empty searchQuery
        for (query in listOf("", "482910")) {
            composeTestRule.runOnIdle { searchQuery = query }
            SmsCategory.entries.forEach { tab ->
                composeTestRule.runOnIdle { selectedCategory = tab }
                composeTestRule.waitForIdle()
                composeTestRule.onAllNodesWithTag("inbox_auto_delete_bar").assertCountEquals(0)
                composeTestRule.onAllNodesWithText("Auto-delete OTP:").assertCountEquals(0)
                composeTestRule.onAllNodesWithText("Auto-delete Promo:").assertCountEquals(0)
                PRESET_DAYS.forEach { days ->
                    composeTestRule.onAllNodesWithTag("inbox_otp_preset_$days").assertCountEquals(0)
                    composeTestRule.onAllNodesWithTag("inbox_promo_preset_$days").assertCountEquals(0)
                }
            }
        }
    }

    @Test
    fun `SettingsScreen renders consolidated Auto-Delete card with section radios and Off default and persists presets to EncryptedSettingsStore`(): Unit {
        runBlocking {
        val initialSnapshot = app.container.settingsStore.getSettingsSnapshot()
        assertEquals(0, initialSnapshot.otpAutoDeleteDays)
        assertEquals(0, initialSnapshot.promoAutoDeleteDays)
        SmsCategory.entries.forEach { cat ->
            assertEquals(0, initialSnapshot.autoDeleteDaysFor(cat))
        }

        var uiSettings by mutableStateOf(initialSnapshot)
        val recordedSelections = mutableListOf<Pair<SmsCategory?, Int>>()

        composeTestRule.setContent {
            TraiSmsTheme {
                Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                    SettingsScreen(
                        settings = uiSettings,
                        isDefaultSmsApp = true,
                        detectedRegionLabel = "IN • India",
                        totalMessageCount = 12,
                        systemSmsHelper = systemSmsHelper,
                        onRefreshRoleStatus = {},
                        onUpdatePromoAutoDelete = { newPromoDays ->
                            recordedSelections.add(SmsCategory.PROMOTIONAL to newPromoDays)
                            uiSettings = uiSettings.withSectionAutoDeleteDays(SmsCategory.PROMOTIONAL, newPromoDays)
                            runBlocking {
                                app.container.settingsStore.setSectionAutoDeleteDays(SmsCategory.PROMOTIONAL, newPromoDays)
                            }
                        },
                        onUpdateLeftSwipeAction = {},
                        onUpdateUnarchiveOnNewSms = {},
                        onUpdateRegionOverride = {},
                        onUpdateBackupSchedule = { _, _ -> },
                        onNavigateToBackupTab = {},
                        onToggleAppLock = {},
                        onToggleBlockScreenshots = {},
                        onRerunCategorization = {},
                        onDeleteAllMessagesInApp = {},
                        onUpdateSmsFontSize = {},
                        onUpdateSmsFontBold = {},
                        onUpdateOtpAutoDelete = { newOtpDays ->
                            recordedSelections.add(SmsCategory.OTP to newOtpDays)
                            uiSettings = uiSettings.withSectionAutoDeleteDays(SmsCategory.OTP, newOtpDays)
                            runBlocking {
                                app.container.settingsStore.setSectionAutoDeleteDays(SmsCategory.OTP, newOtpDays)
                            }
                        },
                        onUpdateSectionAutoDelete = { category, days ->
                            recordedSelections.add(category to days)
                            uiSettings = uiSettings.withSectionAutoDeleteDays(category, days)
                            runBlocking {
                                app.container.settingsStore.setSectionAutoDeleteDays(category, days)
                            }
                        }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("settings_consolidated_auto_delete_card")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Auto-Delete Old Messages")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("settings_promo_auto_delete_card").assertCountEquals(0)
        composeTestRule.onAllNodesWithTag("settings_otp_auto_delete_card").assertCountEquals(0)

        composeTestRule.onNodeWithTag("auto_delete_section_radio_ALL")
            .performScrollTo()
            .assertIsDisplayed()
        SmsCategory.orderedTabs.forEach { cat ->
            composeTestRule.onNodeWithTag("auto_delete_section_radio_${cat.name}")
                .performScrollTo()
                .assertIsDisplayed()
        }

        // Verify initial state: Off (0) selected across All Sections
        PRESET_DAYS.forEach { days ->
            val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$days")
            chip.performScrollTo().assertIsDisplayed()
            if (days == 0) chip.assertIsSelected() else chip.assertIsNotSelected()
        }

        // Select OTP radio and cycle through every preset: 1, 3, 7, 15, 30, 90, and back to 0 (Off)
        composeTestRule.onNodeWithTag("auto_delete_section_radio_OTP")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        listOf(1, 3, 7, 15, 30, 90, 0).forEach { targetDays ->
            composeTestRule.onNodeWithTag("auto_delete_preset_$targetDays")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeTestRule.mainClock.advanceTimeBy(5_000)
            composeTestRule.waitForIdle()

            PRESET_DAYS.forEach { days ->
                val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$days")
                if (days == targetDays) {
                    chip.assertIsSelected()
                } else {
                    chip.assertIsNotSelected()
                }
            }

            val snapshot = app.container.settingsStore.getSettingsSnapshot()
            assertEquals(targetDays, snapshot.otpAutoDeleteDays)
            assertEquals(targetDays, snapshot.autoDeleteDaysFor(SmsCategory.OTP))
            assertEquals(0, snapshot.promoAutoDeleteDays)
        }

        // Select Promotional radio and cycle presets: 15, 30, 90, 0, 3 without disturbing OTP (0)
        composeTestRule.onNodeWithTag("auto_delete_section_radio_PROMOTIONAL")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        listOf(15, 30, 90, 0, 3).forEach { targetDays ->
            composeTestRule.onNodeWithTag("auto_delete_preset_$targetDays")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeTestRule.mainClock.advanceTimeBy(5_000)
            composeTestRule.waitForIdle()

            PRESET_DAYS.forEach { days ->
                val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$days")
                if (days == targetDays) {
                    chip.assertIsSelected()
                } else {
                    chip.assertIsNotSelected()
                }
            }

            val snapshot = app.container.settingsStore.getSettingsSnapshot()
            assertEquals(targetDays, snapshot.promoAutoDeleteDays)
            assertEquals(targetDays, snapshot.autoDeleteDaysFor(SmsCategory.PROMOTIONAL))
            assertEquals(0, snapshot.otpAutoDeleteDays)
        }

        // Select All Sections radio -> 90 days sets all 8 sections, then reset to Off (0)
        composeTestRule.onNodeWithTag("auto_delete_section_radio_ALL")
            .performScrollTo()
            .performClick()
        composeTestRule.onNodeWithTag("auto_delete_preset_90")
            .performScrollTo()
            .performClick()
        // Personal / bank / service history is deleted for good, so the app asks first.
        composeTestRule.onNodeWithTag("auto_delete_confirm_button").performClick()
        composeTestRule.mainClock.advanceTimeBy(5_000)
        composeTestRule.waitForIdle()
        val all90Snapshot = app.container.settingsStore.getSettingsSnapshot()
        SmsCategory.entries.forEach { cat ->
            assertEquals(90, all90Snapshot.autoDeleteDaysFor(cat))
        }

        composeTestRule.onNodeWithTag("auto_delete_preset_0")
            .performScrollTo()
            .performClick()
        composeTestRule.mainClock.advanceTimeBy(5_000)
        composeTestRule.waitForIdle()
        val resetSnapshot = app.container.settingsStore.getSettingsSnapshot()
        SmsCategory.entries.forEach { cat ->
            assertEquals(0, resetSnapshot.autoDeleteDaysFor(cat))
        }

        assertTrue(recordedSelections.contains(SmsCategory.OTP to 90))
        assertTrue(recordedSelections.contains(SmsCategory.PROMOTIONAL to 3))
        assertTrue(recordedSelections.contains(null to 90))
        }
    }

    @Test
    fun `EncryptedSettingsStore persists otpAutoDeleteDays across cold reload and defaults legacy snapshots to Off`(): Unit {
        runBlocking {
        assertEquals(0, AppSettings().otpAutoDeleteDays)
        assertEquals(0, AppSettings().promoAutoDeleteDays)
        SmsCategory.entries.forEach { cat ->
            assertEquals(0, AppSettings().autoDeleteDaysFor(cat))
        }

        val writerDir = createIsolatedDir("otp_settings_writer")
        val writerStore = EncryptedSettingsStore(
            context = buildIsolatedStoreContext(context, writerDir),
            tinkKeyManager = app.container.tinkKeyManager
        )

        writerStore.updateSettings {
            it.copy(
                promoAutoDeleteDays = 3,
                otpAutoDeleteDays = 15
            )
        }
        val writtenSnapshot = writerStore.getSettingsSnapshot()
        assertEquals(15, writtenSnapshot.otpAutoDeleteDays)
        assertEquals(3, writtenSnapshot.promoAutoDeleteDays)

        val persistedFile = File(writerDir, "traisms_secure_settings.pb")
        assertTrue(
            "Expected encrypted DataStore file on disk",
            persistedFile.exists() && persistedFile.length() > 0L
        )
        assertFalse(
            "Ciphertext on disk must not expose plaintext field names",
            persistedFile.readBytes().decodeToString().contains("otpAutoDeleteDays")
        )

        // Copy ciphertext file to a cold directory and instantiate a fresh EncryptedSettingsStore
        val readerDir = createIsolatedDir("otp_settings_reader")
        persistedFile.copyTo(File(readerDir, "traisms_secure_settings.pb"), overwrite = true)

        val coldRestoredStore = EncryptedSettingsStore(
            context = buildIsolatedStoreContext(context, readerDir),
            tinkKeyManager = app.container.tinkKeyManager
        )
        val restoredSnapshot = coldRestoredStore.getSettingsSnapshot()
        assertEquals(15, restoredSnapshot.otpAutoDeleteDays)
        assertEquals(3, restoredSnapshot.promoAutoDeleteDays)

        // Legacy Tink-encrypted AppSettings payloads without otpAutoDeleteDays must default safely to 0 (Off)
        val legacyJson = """{"promoAutoDeleteDays":30,"onboardingDismissed":true}""".encodeToByteArray()
        val legacyCiphertext = app.container.tinkKeyManager.getAead().encrypt(
            legacyJson,
            "traisms_encrypted_datastore_v1".toByteArray(Charsets.UTF_8)
        )
        val serializer = TinkAppSettingsSerializer(app.container.tinkKeyManager)
        val migratedSettings = serializer.readFrom(ByteArrayInputStream(legacyCiphertext))
        assertEquals(0, migratedSettings.otpAutoDeleteDays)
        assertEquals(30, migratedSettings.promoAutoDeleteDays)
        assertTrue(migratedSettings.onboardingDismissed)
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

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
    }

    private fun buildIsolatedStoreContext(base: Context, storageDir: File): Context {
        return object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = storageDir
        }
    }

    private fun buildSeededMessage(
        systemSmsId: Long?,
        threadKey: String,
        body: String,
        timestampMillis: Long,
        category: SmsCategory,
        isArchived: Boolean = false,
        extractedOtp: String? = null
    ): SmsMessageEntity {
        return SmsMessageEntity(
            systemSmsId = systemSmsId,
            threadKey = threadKey,
            rawAddress = threadKey,
            contactName = null,
            body = body,
            bodySha256 = BackupCryptoEngine.sha256Hex(body),
            timestampMillis = timestampMillis,
            isIncoming = true,
            isRead = true,
            isArchived = isArchived,
            category = category,
            extractedOtp = extractedOtp,
            confidenceScore = 0.99f,
            classificationSource = "TEST"
        )
    }

    companion object {
        private const val HOUR_MILLIS = 60L * 60L * 1000L
        private const val DAY_MILLIS = 24L * HOUR_MILLIS
        private val PRESET_DAYS = listOf(0, 1, 3, 7, 15, 30, 90)
    }
}

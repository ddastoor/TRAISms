package com.example

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.DatabaseKeyFailure
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.ReplyQuoteMode
import com.example.data.crypto.SmsFontSize
import com.example.data.db.AutomationRuleAction
import com.example.data.db.AutomationRuleEntity
import com.example.data.db.BlockedSenderEntity
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.db.ThreadSummary
import com.example.data.db.TrashItem
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.ExportFormat
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.SendToDestination
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.ui.archive.ArchiveScreen
import com.example.ui.backup.BackupScreen
import com.example.ui.common.ExportOptionsDialog
import com.example.ui.common.SendMessageToDialog
import com.example.domain.automation.DailyDigestSummary
import com.example.domain.finance.MoneyAndBillAnalyticsEngine
import com.example.domain.finance.MoneyPeriod
import com.example.domain.finance.SubscriptionAndAutoPayEngine
import com.example.domain.travel.TripsAndParcelsEngine
import com.example.ui.common.SmsReminderDialog
import com.example.ui.finance.MoneyAndBillsScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.privacy.BlockedAndSpamScreen
import com.example.ui.privacy.LockedVaultScreen
import com.example.ui.recovery.VaultRecoveryScreen
import com.example.ui.reminders.RemindersScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.starred.StarredVaultScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.ui.thread.MmsAttachmentBubbleContent
import com.example.ui.thread.ReplyQuoteModeDialog
import com.example.ui.thread.ThreadDetailScreen
import com.example.ui.trash.TrashScreen
import com.example.ui.travel.TripsAndParcelsScreen
import com.example.ui.automation.AutomationAndDigestScreen
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowRoleManager
import java.io.File
import java.util.Locale
import java.util.TimeZone

/**
 * Native Robolectric + Roborazzi golden visual regression suite anchored to TRAISms SPEC.md
 * across tall 20:9, mid-width accessibility (1.3f font scale), and compact 360dp displays
 * in Light, Dark, and True OLED Black themes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
open class VisualRegressionScreenshotTest {

    /** Set by the stress-audit subclasses: re-run every scenario at a hostile size / font scale, audit only. */
    data class UiStressProfile(val name: String, val fontScale: Float)

    protected open val stressProfile: UiStressProfile? = null

    // Runs before the activity launches so the system font scale also reaches dialog windows.
    @get:Rule(order = 0)
    val stressFontScaleRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                stressProfile?.let { RuntimeEnvironment.setFontScale(it.fontScale) }
                base.evaluate()
            }
        }
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var originalLocale: Locale
    private lateinit var originalTimeZone: TimeZone

    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.02f)
    )

    private val fixedNowMillis = 1_740_000_000_000L

    @Before
    fun setUp() {
        originalLocale = Locale.getDefault()
        originalTimeZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))

        context = ApplicationProvider.getApplicationContext()
        systemSmsHelper = SystemSmsHelper(context)
        Shadows.shadowOf(context as Application).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.RECEIVE_MMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        ShadowRoleManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
    }

    @After
    fun tearDown() {
        ShadowRoleManager.reset()
        Locale.setDefault(originalLocale)
        TimeZone.setDefault(originalTimeZone)
    }

    /**
     * Audits the layout of everything on screen (see [UiLayoutAudit]) and, in the normal run, captures the golden.
     * Stress runs only audit: their renders are deliberately cramped and are not compared with goldens.
     */
    private fun captureAndAudit(node: SemanticsNodeInteraction, fileName: String) {
        val findings = UiLayoutAudit.collect(composeRule)
        UiLayoutAudit.report(stressProfile?.name ?: "goldens", fileName.removeSuffix(".png"), findings)
        val profile = stressProfile
        if (profile == null) {
            node.captureRoboImage(filePath = screenshotPath(fileName), roborazziOptions = roborazziOptions)
        } else {
            // Not compared with anything: written for a person to review under build/reports/ui-stress-renders/.
            saveReviewRender(File(File("build/reports/ui-stress-renders/${profile.name}").apply { mkdirs() }, fileName))
        }
        assertTrue(
            "Layout defects in ${fileName.removeSuffix(".png")} (${stressProfile?.name ?: "golden size"}):\n" +
                findings.joinToString("\n"),
            findings.isEmpty()
        )
    }

    /** The screen, with any open dialog drawn centred over a dimmed copy of it. */
    private fun saveReviewRender(target: File) {
        val screen = composeRule.activity.window.decorView
        if (screen.width <= 0 || screen.height <= 0) return
        val bitmap = android.graphics.Bitmap.createBitmap(screen.width, screen.height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        screen.draw(canvas)
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            ?.takeIf { it.isShowing }?.window?.decorView
        if (dialog != null && dialog.width > 0 && dialog.height > 0) {
            canvas.drawColor(android.graphics.Color.argb(128, 0, 0, 0))
            canvas.save()
            canvas.translate((screen.width - dialog.width) / 2f, (screen.height - dialog.height) / 2f)
            dialog.draw(canvas)
            canvas.restore()
        }
        target.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun screenshotPath(fileName: String): String {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val moduleDir = if (File(cwd, "src/test").isDirectory) cwd else File(cwd, "app")
        val target = File(moduleDir, "src/test/screenshots/$fileName")
        target.parentFile?.mkdirs()
        return target.path
    }

    private fun sampleTransactionalThreads(): List<ThreadSummary> = listOf(
        ThreadSummary(
            latestMessageId = 101L,
            threadKey = "VM_HDFCBK_T",
            rawAddress = "VM_HDFCBK_T",
            contactName = null,
            latestBody = "Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal INR 51,220.40.",
            latestTimestampMillis = fixedNowMillis - 120_000L,
            category = SmsCategory.TRANSACTIONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 2,
            messageCount = 5,
            classificationSource = "TRAI_SUFFIX",
            isPinned = true,
            customNickname = "HDFC Salary A/c",
            isMuted = false
        ),
        ThreadSummary(
            latestMessageId = 102L,
            threadKey = "AD_BESCOM_S",
            rawAddress = "AD_BESCOM_S",
            contactName = null,
            latestBody = "Pay Rs. 1,890 BESCOM Bill to bescom@sbi - Due 12 Dec. Meet helpdesk meet.google.com/abc-defg-hij",
            latestTimestampMillis = fixedNowMillis - 600_000L,
            category = SmsCategory.TRANSACTIONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 2,
            classificationSource = "RULE",
            isPinned = false,
            customNickname = null,
            isMuted = true
        )
    )

    private fun sampleOtpThreads(): List<ThreadSummary> = listOf(
        ThreadSummary(
            latestMessageId = 201L,
            threadKey = "VM_ICICIB_T",
            rawAddress = "VM_ICICIB_T",
            contactName = null,
            latestBody = "482910 is your OTP for online payment of INR 1,299.00. Do not share it.",
            latestTimestampMillis = fixedNowMillis - 60_000L,
            category = SmsCategory.OTP,
            extractedOtp = "482910",
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "OTP_RULE",
            isPinned = false,
            customNickname = "ICICI Cards"
        )
    )

    private fun sampleCounts(): Map<SmsCategory, CategoryUnreadCount> = mapOf(
        SmsCategory.PERSONAL to CategoryUnreadCount(SmsCategory.PERSONAL, 1, 4),
        SmsCategory.TRANSACTIONAL to CategoryUnreadCount(SmsCategory.TRANSACTIONAL, 3, 7),
        SmsCategory.SERVICE to CategoryUnreadCount(SmsCategory.SERVICE, 1, 2),
        SmsCategory.OTP to CategoryUnreadCount(SmsCategory.OTP, 1, 3),
        SmsCategory.PROMOTIONAL to CategoryUnreadCount(SmsCategory.PROMOTIONAL, 0, 5),
        SmsCategory.GOVERNMENT to CategoryUnreadCount(SmsCategory.GOVERNMENT, 1, 1)
    )

    private fun sampleThreadMessages(): List<SmsMessageEntity> = listOf(
        SmsMessageEntity(
            id = 301L,
            threadKey = "AD_BESCOM_S",
            rawAddress = "AD_BESCOM_S",
            body = "Pay Rs. 1,890 BESCOM Bill to bescom@sbi - Due 12 Dec. Support: meet.google.com/abc-defg-hij",
            bodySha256 = "vis_in_1",
            timestampMillis = fixedNowMillis - 900_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.TRANSACTIONAL,
            classificationSource = "RULE"
        ),
        SmsMessageEntity(
            id = 302L,
            threadKey = "AD_BESCOM_S",
            rawAddress = "AD_BESCOM_S",
            body = "482910 is your OTP to verify bill payment at 14 MG Road, Bengaluru 560001.",
            bodySha256 = "vis_in_2",
            timestampMillis = fixedNowMillis - 300_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.OTP,
            extractedOtp = "482910",
            classificationSource = "OTP_RULE"
        ),
        SmsMessageEntity(
            id = 303L,
            threadKey = "AD_BESCOM_S",
            rawAddress = "AD_BESCOM_S",
            body = "Paid Rs. 1,890 and confirmed!",
            bodySha256 = "vis_out_1",
            timestampMillis = fixedNowMillis - 60_000L,
            isIncoming = false,
            isRead = true,
            category = SmsCategory.TRANSACTIONAL,
            deliveryStatus = "DELIVERED",
            classificationSource = "RULE"
        )
    )

    @Test
    fun `01 inbox transactional light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MessagesScreen(
                    selectedCategory = SmsCategory.TRANSACTIONAL,
                    threads = sampleTransactionalThreads(),
                    categoryCounts = sampleCounts(),
                    totalMessageCount = 22,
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
                    showUnreadOnly = false,
                    appVersion = "1.0"
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "01_inbox_transactional_light_tall.png")
    }

    @Test
    fun `02 inbox transactional dark tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                MessagesScreen(
                    selectedCategory = SmsCategory.TRANSACTIONAL,
                    threads = sampleTransactionalThreads(),
                    categoryCounts = sampleCounts(),
                    totalMessageCount = 22,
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
                    showUnreadOnly = false,
                    appVersion = "1.0"
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "02_inbox_transactional_dark_tall.png")
    }

    @Test
    fun `03 thread detail bubbles light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "AD_BESCOM_S",
                    messages = sampleThreadMessages(),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("AD_BESCOM_S")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    customNickname = "Electricity Board",
                    quickReplyTemplates = listOf("Thanks!", "Received", "Call me")
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "03_thread_detail_bubbles_light_tall.png")
    }

    @Test
    fun `04 thread detail bubbles dark tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                ThreadDetailScreen(
                    threadKey = "AD_BESCOM_S",
                    messages = sampleThreadMessages(),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("AD_BESCOM_S")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    customNickname = "Electricity Board",
                    quickReplyTemplates = listOf("Thanks!", "Received")
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "04_thread_detail_bubbles_dark_tall.png")
    }

    @Test
    fun `05 thread detail bubbles amoled tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.AMOLED_BLACK) {
                ThreadDetailScreen(
                    threadKey = "AD_BESCOM_S",
                    messages = sampleThreadMessages(),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("AD_BESCOM_S")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    customNickname = "Electricity Board"
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "05_thread_detail_bubbles_amoled_tall.png")
    }

    @Test
    fun `06 send to dialog light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    SendMessageToDialog(
                        messagePreview = "Pay Rs. 1,890 BESCOM Bill to bescom@sbi - Due 12 Dec",
                        destinations = SendToDestination.entries,
                        onDismiss = {},
                        onSelectDestination = {},
                        onReadAloud = {}
                    )
                }
            }
        }
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithTag("send_to_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        captureAndAudit(composeRule.onNodeWithTag("send_to_dialog"), "06_send_to_dialog_light_tall.png")
    }

    @Test
    fun `07 export options dialog dark tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ExportOptionsDialog(
                        title = "Txn Messages",
                        onDismiss = {},
                        onSaveFormat = {},
                        onShareFormat = {},
                        onOpenInSheets = {},
                        onCopyTsv = {},
                        onOpenInDocs = {},
                        onExportIcsCalendar = {}
                    )
                }
            }
        }
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithTag("export_options_dialog").fetchSemanticsNodes().isNotEmpty()
        }
        captureAndAudit(composeRule.onNodeWithTag("export_options_dialog"), "07_export_options_dialog_dark_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w384dp-h854dp-xxhdpi")
    fun `08 inbox otp accessibility 1_3x light mid`() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)
            ) {
                TraiSmsTheme(themeMode = AppThemeMode.LIGHT, smsFontSize = SmsFontSize.LARGE) {
                    MessagesScreen(
                        selectedCategory = SmsCategory.OTP,
                        threads = sampleOtpThreads(),
                        categoryCounts = sampleCounts(),
                        totalMessageCount = 22,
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
                        showUnreadOnly = false,
                        appVersion = "1.0"
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "08_inbox_otp_a11y_light_mid.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w384dp-h854dp-xxhdpi")
    fun `09 settings top accessibility 1_3x dark mid`() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)
            ) {
                TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                    SettingsScreen(
                        settings = AppSettings(
                            themeMode = AppThemeMode.DARK,
                            smsFontSize = SmsFontSize.LARGE,
                            smsFontBold = true,
                            sectionAutoDeleteDays = mapOf(SmsCategory.PROMOTIONAL.name to 7)
                        ),
                        isDefaultSmsApp = true,
                        detectedRegionLabel = "India (IN)",
                        totalMessageCount = 22,
                        systemSmsHelper = systemSmsHelper,
                        onRefreshRoleStatus = {},
                        onUpdatePromoAutoDelete = {},
                        onUpdateLeftSwipeAction = {},
                        onUpdateUnarchiveOnNewSms = {},
                        onUpdateRegionOverride = {},
                        onUpdateBackupSchedule = { _, _ -> },
                        onNavigateToBackupTab = {},
                        onToggleAppLock = {},
                        onRerunCategorization = {},
                        onDeleteAllMessagesInApp = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "09_settings_top_a11y_dark_mid.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `10 thread detail compact 360dp light`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "+919876543210",
                    messages = listOf(
                        SmsMessageEntity(
                            id = 401L,
                            threadKey = "+919876543210",
                            rawAddress = "+919876543210",
                            contactName = "Alice Sharma",
                            body = "See you at Taj West End at 2:00 PM! Call +919811122233",
                            bodySha256 = "compact_1",
                            timestampMillis = fixedNowMillis - 120_000L,
                            isIncoming = true,
                            isRead = true,
                            category = SmsCategory.PERSONAL,
                            classificationSource = "RULE"
                        ),
                        SmsMessageEntity(
                            id = 402L,
                            threadKey = "+919876543210",
                            rawAddress = "+919876543210",
                            contactName = "Alice Sharma",
                            body = "On my way now",
                            bodySha256 = "compact_2",
                            timestampMillis = fixedNowMillis - 30_000L,
                            isIncoming = false,
                            isRead = true,
                            category = SmsCategory.PERSONAL,
                            deliveryStatus = "DELIVERED",
                            classificationSource = "RULE"
                        )
                    ),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("+919876543210")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    isPinned = true
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "10_thread_detail_compact_light.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `11 compose share target compact 360dp dark`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                ComposeSmsScreen(
                    initialRecipient = "",
                    initialBody = "Shared itinerary link from Google Docs",
                    contactCache = ContactLookupCache(context),
                    onBack = {},
                    onSendSms = { r, _, cb -> cb(Result.success(r)) },
                    systemSmsHelper = systemSmsHelper,
                    recentConversations = sampleTransactionalThreads(),
                    isFromShareTarget = true
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "11_compose_share_compact_dark.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `12 thread reply banner light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = listOf(
                        SmsMessageEntity(
                            id = 501L,
                            threadKey = "NUM_9892046247",
                            rawAddress = "+919892046247",
                            contactName = "Khushnaz",
                            body = "Are we still on for dinner at 8 PM?",
                            bodySha256 = "reply_banner_1",
                            timestampMillis = fixedNowMillis - 120_000L,
                            isIncoming = true,
                            isRead = true,
                            category = SmsCategory.PERSONAL,
                            classificationSource = "SAVED_CONTACT"
                        ),
                        SmsMessageEntity(
                            id = 502L,
                            threadKey = "NUM_9892046247",
                            rawAddress = "+919892046247",
                            contactName = "Khushnaz",
                            body = "Yes! Leaving work now.",
                            bodySha256 = "reply_banner_2",
                            timestampMillis = fixedNowMillis - 30_000L,
                            isIncoming = false,
                            isRead = true,
                            category = SmsCategory.PERSONAL,
                            deliveryStatus = "DELIVERED",
                            classificationSource = "SENT",
                            replyToMessageId = 501L,
                            replyToSender = "Khushnaz",
                            replyToSnippet = "Are we still on for dinner at 8 PM?"
                        )
                    ),
                    quickReplyTemplates = listOf("On my way!", "In a meeting, will call back"),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    isPinned = false
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_msg_button_501", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertExists()
        captureAndAudit(composeRule.onRoot(), "12_thread_reply_banner_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `13 onboarding restricted amoled tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.AMOLED_BLACK) {
                OnboardingScreen(
                    systemSmsHelper = systemSmsHelper,
                    isDefaultSmsApp = false,
                    showEmulatorDemoSeed = true,
                    onRoleOrPermissionsUpdated = {},
                    onSeedDemoInbox = {},
                    onSkipToInbox = {}
                )
            }
        }
        composeRule.waitForIdle()
        // performScrollTo is a no-op on the tall golden screen; on short / large-font screens the button and the
        // card are below the fold of the onboarding column, and a tap on an off-screen node never lands.
        composeRule.onNodeWithTag("onboarding_show_restricted_guide_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("restricted_settings_guidance_card").performScrollTo().assertExists()
        captureAndAudit(composeRule.onRoot(), "13_onboarding_restricted_amoled_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `14 starred vault dark compact`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                StarredVaultScreen(
                    starredMessages = listOf(
                        SmsMessageEntity(
                            id = 601L,
                            threadKey = "VM_HDFCBK_T",
                            rawAddress = "VM_HDFCBK_T",
                            body = "Acct XX4812 debited INR 2,450.00 at BLINKIT. Ref UTR99887766",
                            bodySha256 = "star_1",
                            timestampMillis = fixedNowMillis - 120_000L,
                            isIncoming = true,
                            isRead = true,
                            category = SmsCategory.TRANSACTIONAL
                        ),
                        SmsMessageEntity(
                            id = 602L,
                            threadKey = "JD_ZOMATO_P",
                            rawAddress = "JD_ZOMATO_P",
                            body = "482910 is your Zomato login OTP. Valid for 10 mins.",
                            bodySha256 = "star_2",
                            timestampMillis = fixedNowMillis - 60_000L,
                            isIncoming = true,
                            isRead = true,
                            category = SmsCategory.OTP,
                            extractedOtp = "482910"
                        )
                    ),
                    nicknamesBySender = mapOf("VM_HDFCBK_T" to "HDFC Salary A/c"),
                    onBack = {},
                    onOpenThread = {},
                    onUnstarMessage = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "14_starred_vault_dark_compact.png")
    }

    @Test
    fun `15 trash screen light tall`() {
        val sampleTrash = listOf(
            TrashItem.Conversation(
                trashGroupId = "CONV_VM_HDFCBK_T_1",
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM_HDFCBK_T",
                contactName = null,
                customNickname = "HDFC Salary A/c",
                category = SmsCategory.TRANSACTIONAL,
                trashedAtMillis = fixedNowMillis - 600_000L,
                originalTimestampMillis = fixedNowMillis - 7_200_000L,
                previewBody = "Acct XX4812 debited INR 2,450.00 at BLINKIT. Ref UTR99887766",
                messageCount = 4,
                unreadCount = 1,
                wasArchived = false,
                messageIds = listOf(701L, 702L, 703L, 704L)
            ),
            TrashItem.IndividualMessage(
                message = SmsMessageEntity(
                    id = 710L,
                    threadKey = "NUM_9811112222",
                    rawAddress = "+919811112222",
                    contactName = "Aarav Sharma",
                    body = "Running 10 mins late, will meet you near Gate 2!",
                    bodySha256 = "trash_msg_1",
                    timestampMillis = fixedNowMillis - 3_600_000L,
                    isIncoming = false,
                    isRead = true,
                    category = SmsCategory.PERSONAL,
                    isTrashed = true,
                    trashedAtMillis = fixedNowMillis - 120_000L
                )
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                TrashScreen(
                    trashItems = sampleTrash,
                    trashedMessageCount = 5,
                    trashRetentionDays = 30,
                    onRestoreMessage = { _, _ -> },
                    onRestoreConversation = { _, _ -> },
                    onEmptyTrash = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "15_trash_screen_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `16 trash screen dark compact`() {
        val sampleTrash = listOf(
            TrashItem.Conversation(
                trashGroupId = "CONV_AD_BESCOM_S_1",
                threadKey = "AD_BESCOM_S",
                rawAddress = "AD_BESCOM_S",
                contactName = null,
                customNickname = "Electricity Board",
                category = SmsCategory.SERVICE,
                trashedAtMillis = fixedNowMillis - 900_000L,
                originalTimestampMillis = fixedNowMillis - 10_800_000L,
                previewBody = "Your monthly power bill of Rs. 1,890 is due on 12 Dec.",
                messageCount = 2,
                unreadCount = 0,
                wasArchived = true,
                messageIds = listOf(801L, 802L)
            ),
            TrashItem.IndividualMessage(
                message = SmsMessageEntity(
                    id = 810L,
                    threadKey = "JD_ZOMATO_P",
                    rawAddress = "JD_ZOMATO_P",
                    body = "482910 is your Zomato login OTP. Valid for 10 mins.",
                    bodySha256 = "trash_msg_2",
                    timestampMillis = fixedNowMillis - 1_800_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.OTP,
                    extractedOtp = "482910",
                    isTrashed = true,
                    trashedAtMillis = fixedNowMillis - 60_000L
                )
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                TrashScreen(
                    trashItems = sampleTrash,
                    trashedMessageCount = 3,
                    trashRetentionDays = 30,
                    onRestoreMessage = { _, _ -> },
                    onRestoreConversation = { _, _ -> },
                    onEmptyTrash = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "16_trash_screen_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `17 trash empty state and five tab bottom nav light compact`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Column(modifier = Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.Box(modifier = Modifier.weight(1f)) {
                        TrashScreen(
                            trashItems = emptyList(),
                            trashedMessageCount = 0,
                            trashRetentionDays = 30,
                            onRestoreMessage = { _, _ -> },
                            onRestoreConversation = { _, _ -> },
                            onEmptyTrash = {}
                        )
                    }
                    BottomNavigationBar(
                        currentDestination = null,
                        totalUnreadCount = 4,
                        archivedCount = 2,
                        trashItemCount = 3,
                        onNavigate = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "17_trash_empty_and_nav_light_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w384dp-h854dp-xxhdpi")
    fun `18 settings trash auto delete a11y light mid`() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)
            ) {
                TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                    SettingsScreen(
                        settings = AppSettings(
                            promoAutoDeleteDays = 7,
                            otpAutoDeleteDays = 0,
                            trashAutoDeleteDays = 30
                        ),
                        isDefaultSmsApp = true,
                        detectedRegionLabel = "India (TRAI)",
                        totalMessageCount = 42,
                        systemSmsHelper = systemSmsHelper,
                        onRefreshRoleStatus = {},
                        onUpdatePromoAutoDelete = {},
                        onUpdateLeftSwipeAction = {},
                        onUpdateRightSwipeAction = {},
                        onUpdateUnarchiveOnNewSms = {},
                        onUpdateRegionOverride = {},
                        onUpdateBackupSchedule = { _, _ -> },
                        onNavigateToBackupTab = {},
                        onToggleAppLock = {},
                        onRerunCategorization = {},
                        onDeleteAllMessagesInApp = {},
                        onUpdateSmsFontSize = {},
                        onUpdateSmsFontBold = {},
                        onUpdateOtpAutoDelete = {},
                        onUpdateRcsChatsEnabled = {},
                        onUpdateAutoDownloadMms = {},
                        onUpdateSendReadReceipts = {},
                        themeMode = AppThemeMode.LIGHT,
                        onUpdateThemeMode = {},
                        onUpdateSectionAutoDelete = { _, _ -> },
                        onUpdateTrashAutoDelete = {}
                    )
                }
            }
        }
        composeRule.onNodeWithTag("auto_delete_section_radio_TRASH").performScrollTo().performClick()
        composeRule.onNodeWithTag("auto_delete_preset_30").performScrollTo()
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "18_settings_trash_autodelete_a11y_light_mid.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `19 sms reminder dialog light tall`() {
        val deterministicFutureMillis = java.util.Calendar.getInstance().apply {
            clear()
            set(2030, java.util.Calendar.JUNE, 15, 20, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                SmsReminderDialog(
                    senderDisplay = "Raju Car Washing Person (+919870600486)",
                    messagePreview = "Car wash scheduled for tomorrow 7:30 AM. Please confirm gate code.",
                    existingReminder = SmsReminderEntity(
                        id = 1L,
                        messageId = 501L,
                        threadKey = "NUM_9870600486",
                        senderDisplay = "Raju Car Washing Person (+919870600486)",
                        messageSnippet = "Car wash scheduled for tomorrow 7:30 AM. Please confirm gate code.",
                        noteText = "",
                        remindAtMillis = deterministicFutureMillis
                    ),
                    onDismiss = {},
                    onConfirm = { _, _, _ -> },
                    onRemove = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onNode(isDialog()), "19_sms_reminder_dialog_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `20 reminders screen dark compact`() {
        val deterministicPastMillis = java.util.Calendar.getInstance().apply {
            clear()
            set(2026, java.util.Calendar.JANUARY, 15, 9, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val deterministicFutureMillis = java.util.Calendar.getInstance().apply {
            clear()
            set(2030, java.util.Calendar.JUNE, 15, 20, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                RemindersScreen(
                    reminders = listOf(
                        SmsReminderEntity(
                            id = 11L,
                            messageId = 801L,
                            threadKey = "NUM_9870600486",
                            senderDisplay = "Raju Car Wash",
                            messageSnippet = "Car wash scheduled for tomorrow 7:30 AM. Please confirm gate code.",
                            noteText = "Reply with gate code before 8 PM",
                            remindAtMillis = deterministicPastMillis
                        ),
                        SmsReminderEntity(
                            id = 12L,
                            messageId = 802L,
                            threadKey = "VM_HDFCBK_T",
                            senderDisplay = "HDFC Salary A/c",
                            messageSnippet = "Credit card bill of INR 14,820 due on 18 Jun.",
                            noteText = "Pay statement in full",
                            remindAtMillis = deterministicFutureMillis
                        )
                    ),
                    onBack = {},
                    onOpenThreadMessage = { _, _ -> },
                    onSnooze15m = {},
                    onMarkDone = {},
                    onRescheduleReminder = { _, _, _ -> },
                    onDeleteReminder = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "20_reminders_screen_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `21 thread remind pill and banner light tall`() {
        val deterministicFutureMillis = java.util.Calendar.getInstance().apply {
            clear()
            set(2030, java.util.Calendar.JUNE, 15, 20, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9870600486",
                    messages = listOf(
                        SmsMessageEntity(
                            id = 901L,
                            threadKey = "NUM_9870600486",
                            rawAddress = "+919870600486",
                            contactName = "Raju Car Wash",
                            body = "Car wash scheduled for tomorrow 7:30 AM. Please confirm gate code.",
                            bodySha256 = "remind_pill_1",
                            timestampMillis = fixedNowMillis - 120_000L,
                            isIncoming = true,
                            isRead = true,
                            category = SmsCategory.PERSONAL,
                            classificationSource = "SAVED_CONTACT"
                        ),
                        SmsMessageEntity(
                            id = 902L,
                            threadKey = "NUM_9870600486",
                            rawAddress = "+919870600486",
                            contactName = "Raju Car Wash",
                            body = "Thanks, I will message the gate code tonight.",
                            bodySha256 = "remind_pill_2",
                            timestampMillis = fixedNowMillis - 30_000L,
                            isIncoming = false,
                            isRead = true,
                            category = SmsCategory.PERSONAL,
                            deliveryStatus = "DELIVERED",
                            classificationSource = "SENT"
                        )
                    ),
                    threadReminders = listOf(
                        SmsReminderEntity(
                            id = 21L,
                            messageId = 901L,
                            threadKey = "NUM_9870600486",
                            senderDisplay = "Raju Car Wash",
                            messageSnippet = "Car wash scheduled for tomorrow 7:30 AM. Please confirm gate code.",
                            noteText = "Send gate code before 8 PM",
                            remindAtMillis = deterministicFutureMillis
                        )
                    ),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9870600486")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "21_thread_remind_pill_and_banner_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w610dp-h900dp-xhdpi")
    fun `22 inbox navigation rail tablet medium light`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxSize()
                ) {
                    androidx.compose.material3.NavigationRail {
                        androidx.compose.material3.NavigationRailItem(
                            selected = true,
                            onClick = {},
                            icon = {
                                androidx.compose.material3.Icon(
                                    Icons.Filled.ChatBubble,
                                    contentDescription = "Messages"
                                )
                            },
                            label = { androidx.compose.material3.Text("Messages") }
                        )
                        androidx.compose.material3.NavigationRailItem(
                            selected = false,
                            onClick = {},
                            icon = {
                                androidx.compose.material3.Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Trash"
                                )
                            },
                            label = { androidx.compose.material3.Text("Trash") }
                        )
                    }
                    androidx.compose.material3.VerticalDivider()
                    androidx.compose.foundation.layout.Box(modifier = Modifier.weight(1f)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.TRANSACTIONAL,
                            threads = sampleTransactionalThreads(),
                            categoryCounts = sampleCounts(),
                            totalMessageCount = 12,
                            searchQuery = "",
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            rightSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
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
                            onRequestCountInCurrentTab = { 2 },
                            onDeleteAllInApp = {},
                            onTriggerDeviceSync = {},
                            onSeedDemoInbox = {},
                            showUnreadOnly = false,
                            appVersion = "1.0.38",
                            activeReminderCount = 2
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "22_inbox_navigation_rail_tablet_medium_light.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w900dp-h1000dp-xhdpi")
    fun `23 inbox navigation rail tablet expanded dark`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                androidx.compose.foundation.layout.Row(
                    modifier = Modifier.fillMaxSize()
                ) {
                    androidx.compose.material3.NavigationRail {
                        androidx.compose.material3.NavigationRailItem(
                            selected = true,
                            onClick = {},
                            icon = {
                                androidx.compose.material3.Icon(
                                    Icons.Filled.ChatBubble,
                                    contentDescription = "Messages"
                                )
                            },
                            label = { androidx.compose.material3.Text("Messages") }
                        )
                        androidx.compose.material3.NavigationRailItem(
                            selected = false,
                            onClick = {},
                            icon = {
                                androidx.compose.material3.Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = "Trash"
                                )
                            },
                            label = { androidx.compose.material3.Text("Trash") }
                        )
                    }
                    androidx.compose.material3.VerticalDivider()
                    androidx.compose.foundation.layout.Box(modifier = Modifier.weight(1f)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.TRANSACTIONAL,
                            threads = sampleTransactionalThreads(),
                            categoryCounts = sampleCounts(),
                            totalMessageCount = 12,
                            searchQuery = "",
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            rightSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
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
                            onRequestCountInCurrentTab = { 2 },
                            onDeleteAllInApp = {},
                            onTriggerDeviceSync = {},
                            onSeedDemoInbox = {},
                            showUnreadOnly = false,
                            appVersion = "1.0.38",
                            activeReminderCount = 2
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "23_inbox_navigation_rail_tablet_expanded_dark.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `24 thread detail 1_5x font scale light`() {
        val deterministicFutureMillis = java.util.Calendar.getInstance().apply {
            clear()
            set(2030, java.util.Calendar.JUNE, 15, 20, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
            ) {
                TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                    ThreadDetailScreen(
                        threadKey = "NUM_9870600486",
                        messages = listOf(
                            SmsMessageEntity(
                                id = 911L,
                                threadKey = "NUM_9870600486",
                                rawAddress = "+919870600486",
                                contactName = "Raju Car Wash",
                                body = "Car wash tomorrow 7:30 AM. Please share gate code.",
                                bodySha256 = "a11y_15x_1",
                                timestampMillis = fixedNowMillis - 120_000L,
                                isIncoming = true,
                                isRead = true,
                                category = SmsCategory.PERSONAL,
                                classificationSource = "SAVED_CONTACT"
                            ),
                            SmsMessageEntity(
                                id = 912L,
                                threadKey = "NUM_9870600486",
                                rawAddress = "+919870600486",
                                contactName = "Raju Car Wash",
                                body = "Will message the gate code tonight.",
                                bodySha256 = "a11y_15x_2",
                                timestampMillis = fixedNowMillis - 30_000L,
                                isIncoming = false,
                                isRead = true,
                                category = SmsCategory.PERSONAL,
                                deliveryStatus = "DELIVERED",
                                classificationSource = "SENT"
                            )
                        ),
                        threadReminders = listOf(
                            SmsReminderEntity(
                                id = 24L,
                                messageId = 911L,
                                threadKey = "NUM_9870600486",
                                senderDisplay = "Raju Car Wash",
                                messageSnippet = "Car wash tomorrow 7:30 AM. Please share gate code.",
                                noteText = "Reply before 8 PM",
                                remindAtMillis = deterministicFutureMillis
                            )
                        ),
                        onBack = {},
                        onMarkThreadRead = {},
                        onSendReply = { _, _, cb -> cb(Result.success("NUM_9870600486")) },
                        onDeleteSingleMessage = {},
                        onToggleArchive = { _, _ -> },
                        onAssignCategory = { _, _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "24_thread_detail_1_5x_font_scale_light.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `25 money and bills overview light tall`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 951L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM_HDFCBK_T",
                body = "Acct XX4812 debited INR 2,450.00 at BLINKIT. Avl Bal INR 51,220.40.",
                bodySha256 = "mb_1",
                timestampMillis = fixedNowMillis - 2L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL
            ),
            SmsMessageEntity(
                id = 952L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM_HDFCBK_T",
                body = "Salary credited Rs. 85,000.00 to A/c XX4812.",
                bodySha256 = "mb_2",
                timestampMillis = fixedNowMillis - 5L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL
            ),
            SmsMessageEntity(
                id = 953L,
                threadKey = "VM_AMEX_T",
                rawAddress = "VM_AMEX_T",
                body = "Card ending 9011 charged USD 49.99 at OPENAI.",
                bodySha256 = "mb_3",
                timestampMillis = fixedNowMillis - 3L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = sampleMsgs,
            paymentStates = emptyMap(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MoneyAndBillsScreen(
                    snapshot = snap,
                    initialTabIndex = 0,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "25_money_and_bills_overview_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `26 money and bills bills tab dark compact`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 961L,
                threadKey = "AD_BESCOM_S",
                rawAddress = "AD_BESCOM_S",
                body = "BESCOM electricity bill of Rs. 1,890 due on 10 Feb 2025. Pay to bescom@sbi.",
                bodySha256 = "mb_b1",
                timestampMillis = fixedNowMillis - 12L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            ),
            SmsMessageEntity(
                id = 962L,
                threadKey = "AD_AIRTEL_S",
                rawAddress = "AD_AIRTEL_S",
                body = "Airtel Broadband bill of Rs. 999 due on 28 Feb 2025.",
                bodySha256 = "mb_b2",
                timestampMillis = fixedNowMillis - 2L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            ),
            SmsMessageEntity(
                id = 963L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM_HDFCBK_T",
                body = "A/c XX4812 debited INR 999.00 to AIRTEL via UPI.",
                bodySha256 = "mb_b3",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        val snap = MoneyAndBillAnalyticsEngine.analyze(
            messages = sampleMsgs,
            paymentStates = emptyMap(),
            period = MoneyPeriod.THIS_MONTH,
            nowMillis = fixedNowMillis
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                MoneyAndBillsScreen(
                    snapshot = snap,
                    initialTabIndex = 1,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "26_money_and_bills_bills_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `27 trips and parcels parcels tab light tall`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 971L,
                threadKey = "AD_BLUDRT_S",
                rawAddress = "AD_BLUDRT_S",
                body = "Your BlueDart shipment AWB 78945612301 is out for delivery today. Share delivery OTP 4829 with agent Ramesh on +919876543210. Track at https://bluedart.com/track/78945612301",
                bodySha256 = "tp_p1",
                timestampMillis = fixedNowMillis - 2L * 3_600_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            ),
            SmsMessageEntity(
                id = 972L,
                threadKey = "AD_DELHIV_S",
                rawAddress = "AD_DELHIV_S",
                body = "Delhivery: Package AWB DLHV98234109 is out for delivery today. Delivery OTP: 6512.",
                bodySha256 = "tp_p2",
                timestampMillis = fixedNowMillis - 8L * 3_600_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            ),
            SmsMessageEntity(
                id = 973L,
                threadKey = "AD_DELHIV_S",
                rawAddress = "AD_DELHIV_S",
                body = "Delhivery: Package AWB DLHV98234109 has been delivered successfully.",
                bodySha256 = "tp_p3",
                timestampMillis = fixedNowMillis - 1L * 3_600_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            )
        )
        val snap = TripsAndParcelsEngine.analyze(
            messages = sampleMsgs,
            deliveryStates = emptyMap(),
            nowMillis = fixedNowMillis
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                TripsAndParcelsScreen(
                    snapshot = snap,
                    initialTabIndex = 0,
                    onBack = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkParcelDelivered = { _, _ -> },
                    onMarkParcelActive = { _, _ -> },
                    onClearParcelOverride = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "27_trips_and_parcels_parcels_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `28 trips and parcels trips tab dark compact`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 981L,
                threadKey = "AD_INDIGO_S",
                rawAddress = "AD_INDIGO_S",
                body = "IndiGo Flight 6E 2145 from BLR to DEL on 28 Feb 2025 at 07:15 AM confirmed. PNR: AB12CD. Gate 14.",
                bodySha256 = "tp_t1",
                timestampMillis = fixedNowMillis - 2L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            ),
            SmsMessageEntity(
                id = 982L,
                threadKey = "AD_IRCTC_S",
                rawAddress = "AD_IRCTC_S",
                body = "IRCTC Train 12951 Rajdhani Express on 02 Mar 2025 at 16:30. PNR: 4521897630 Coach B2 Berth 24 Confirmed.",
                bodySha256 = "tp_t2",
                timestampMillis = fixedNowMillis - 1L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            ),
            SmsMessageEntity(
                id = 983L,
                threadKey = "AD_TAJHTL_S",
                rawAddress = "AD_TAJHTL_S",
                body = "Taj West End Hotel booking confirmed! Check-in on 25 Feb 2025 at 2:00 PM. Booking ID: TAJ88412.",
                bodySha256 = "tp_t3",
                timestampMillis = fixedNowMillis - 3L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.SERVICE
            )
        )
        val snap = TripsAndParcelsEngine.analyze(
            messages = sampleMsgs,
            deliveryStates = emptyMap(),
            nowMillis = fixedNowMillis
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                TripsAndParcelsScreen(
                    snapshot = snap,
                    initialTabIndex = 1,
                    onBack = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkParcelDelivered = { _, _ -> },
                    onMarkParcelActive = { _, _ -> },
                    onClearParcelOverride = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "28_trips_and_parcels_trips_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `29 mms attachment photos and drive powerups dark compact`() {
        val tempPdf = java.io.File(context.cacheDir, "golden_mms_receipt.pdf").apply {
            writeText("%PDF-1.4\n%%EOF")
        }
        val tempImg = java.io.File(context.cacheDir, "golden_mms_photo.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        }
        try {
            val attImg = MmsAttachmentEntity(
                id = 991L,
                messageId = 990L,
                partIndex = 0,
                contentType = "image/jpeg",
                fileName = "invoice_photo.jpg",
                localFilePath = tempImg.absolutePath,
                sizeBytes = 142_000L
            )
            val attPdf = MmsAttachmentEntity(
                id = 992L,
                messageId = 990L,
                partIndex = 1,
                contentType = "application/pdf",
                fileName = "bescom_bill_jun.pdf",
                localFilePath = tempPdf.absolutePath,
                sizeBytes = 68_400L
            )
            composeRule.setContent {
                TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column {
                            MmsAttachmentBubbleContent(
                                attachment = attImg,
                                isIncoming = true,
                                messageId = 990L,
                                attIndex = 0,
                                systemSmsHelper = systemSmsHelper,
                                onSaveAttachment = {}
                            )
                            MmsAttachmentBubbleContent(
                                attachment = attPdf,
                                isIncoming = true,
                                messageId = 990L,
                                attIndex = 1,
                                systemSmsHelper = systemSmsHelper,
                                onSaveAttachment = {}
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()
            captureAndAudit(composeRule.onRoot(), "29_mms_attachment_powerups_dark_compact.png")
        } finally {
            tempPdf.delete()
            tempImg.delete()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `30 automation rules tab light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                AutomationAndDigestScreen(
                    rules = listOf(
                        AutomationRuleEntity(
                            id = 1L,
                            name = "Remind on Credit Card Bills",
                            bodyContains = "credit card, bill due, minimum due",
                            actionType = AutomationRuleAction.CREATE_REMINDER,
                            reminderDelayHours = 4,
                            matchCount = 5
                        ),
                        AutomationRuleEntity(
                            id = 2L,
                            name = "Star Receipts ≥ ₹5,000",
                            categoryFilter = SmsCategory.TRANSACTIONAL.name,
                            minAmountInr = 5000.0,
                            actionType = AutomationRuleAction.STAR,
                            matchCount = 12
                        )
                    ),
                    digestSummary = DailyDigestSummary(
                        todayDebitInr = 3450.0,
                        todayDebitCount = 2,
                        billsAttentionCount = 2,
                        overdueBillCount = 1,
                        activeParcelCount = 1,
                        outForDeliveryCount = 1,
                        upcomingTripCount = 2,
                        pendingReminderCount = 1,
                        unreadPersonalCount = 3
                    ),
                    dailyDigestEnabled = true,
                    dailyDigestHour = 20,
                    initialTabIndex = 0,
                    onBack = {},
                    onUpsertRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUpdateDailyDigest = { _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "30_automation_rules_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `31 daily digest tab dark compact`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                AutomationAndDigestScreen(
                    rules = emptyList(),
                    digestSummary = DailyDigestSummary(
                        todayDebitInr = 4890.0,
                        todayDebitCount = 3,
                        billsAttentionCount = 2,
                        overdueBillCount = 1,
                        activeParcelCount = 2,
                        outForDeliveryCount = 1,
                        upcomingTripCount = 1,
                        pendingReminderCount = 2,
                        unreadPersonalCount = 4
                    ),
                    dailyDigestEnabled = true,
                    dailyDigestHour = 20,
                    initialTabIndex = 1,
                    onBack = {},
                    onUpsertRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {},
                    onUpdateDailyDigest = { _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "31_daily_digest_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `32 reply quote mode dialog light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReplyQuoteModeDialog(
                        originalSender = "Khushnaz",
                        originalMessageBody = "Dear Customer, +919892046247 is now available to take calls. Please reach out before 7 PM.",
                        initialMode = ReplyQuoteMode.PARTIAL,
                        currentReplyDraft = "On my way!",
                        onConfirm = {},
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onNode(isDialog()), "32_reply_quote_mode_dialog_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `33 reply quote mode dialog dark compact`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ReplyQuoteModeDialog(
                        originalSender = "Khushnaz",
                        originalMessageBody = "Dear Customer, +919892046247 is now available to take calls. Please reach out before 7 PM.",
                        initialMode = ReplyQuoteMode.FULL,
                        currentReplyDraft = "Got it, thanks!",
                        onConfirm = {},
                        onDismiss = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onNode(isDialog()), "33_reply_quote_mode_dialog_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `34 locked vault light tall`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                LockedVaultScreen(
                    lockedThreads = listOf(
                        ThreadSummary(
                            latestMessageId = 901L,
                            threadKey = "NUM_9892046247",
                            rawAddress = "+919892046247",
                            contactName = "Khushnaz",
                            latestBody = "Flight confirmation & locker PIN inside",
                            latestTimestampMillis = 1_740_000_000_000L,
                            category = SmsCategory.PERSONAL,
                            extractedOtp = null,
                            isArchived = false,
                            unreadCount = 2,
                            messageCount = 12,
                            classificationSource = "CONTACT"
                        ),
                        ThreadSummary(
                            latestMessageId = 902L,
                            threadKey = "VM_HDFCBK_T",
                            rawAddress = "VM-HDFCBK-T",
                            contactName = null,
                            latestBody = "Portfolio statement password updated",
                            latestTimestampMillis = 1_739_990_000_000L,
                            category = SmsCategory.TRANSACTIONAL,
                            extractedOtp = null,
                            isArchived = false,
                            unreadCount = 0,
                            messageCount = 4,
                            classificationSource = "TRAI_HEADER"
                        )
                    ),
                    isUnlocked = true,
                    isDeviceSecure = true,
                    onRequestUnlock = {},
                    onOpenThread = {},
                    onUnlockThread = {},
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "34_locked_vault_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `35 blocked and spam 1909 dark compact`() {
        val now = 1_750_000_000_000L
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                BlockedAndSpamScreen(
                    blockedSenders = listOf(
                        BlockedSenderEntity(
                            threadKey = "JD_LOANSPAM_P",
                            rawAddress = "JD-LOANSPAM-P",
                            displayName = "JD-LOANSPAM-P",
                            blockedAtMillis = now - 3_600_000L
                        )
                    ),
                    blockedMessages = emptyList(),
                    spam1909Candidates = listOf(
                        SmsMessageEntity(
                            id = 910L,
                            threadKey = "JD_LOANSPAM_P",
                            rawAddress = "JD-LOANSPAM-P",
                            contactName = null,
                            body = "Pre-approved instant loan Rs. 5,00,000 today! Click now.",
                            bodySha256 = "sha_910",
                            timestampMillis = now - (8L * 3_600_000L),
                            isIncoming = true,
                            isRead = true,
                            isArchived = false,
                            category = SmsCategory.PROMOTIONAL,
                            confidenceScore = 1.0f,
                            classificationSource = "TRAI_HEADER"
                        ),
                        SmsMessageEntity(
                            id = 911L,
                            threadKey = "JD_OLDRUMMY_P",
                            rawAddress = "JD-OLDRUMMY-P",
                            contactName = null,
                            body = "Win Rs 10,000 bonus cash playing rummy tonight!",
                            bodySha256 = "sha_911",
                            timestampMillis = now - (8L * 24L * 3_600_000L),
                            isIncoming = true,
                            isRead = true,
                            isArchived = false,
                            category = SmsCategory.PROMOTIONAL,
                            confidenceScore = 1.0f,
                            classificationSource = "TRAI_HEADER"
                        )
                    ),
                    initialTabIndex = 1,
                    nowMillis = now,
                    onUnblockSender = {},
                    onOpenThread = {},
                    onDeleteBlockedThread = {},
                    onReportBatchTo1909 = { _, _ -> },
                    onBack = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "35_blocked_and_spam_1909_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `36 money subscriptions and autopay radar light tall`() {
        val dayMs = 24L * 60L * 60L * 1000L
        val now = fixedNowMillis
        val msgs = listOf(
            SmsMessageEntity(
                id = 921L,
                threadKey = "VM_ICICIB_T",
                rawAddress = "VM-ICICIB-T",
                body = "UPI AutoPay Pre-Debit alert: Rs. 649.00 for Netflix will be debited automatically in 24 hours.",
                bodySha256 = "sub_921",
                timestampMillis = now - 3L * 3_600_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            ),
            SmsMessageEntity(
                id = 922L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 119.00 debited from A/c XX4321 for Spotify recurring payment.",
                bodySha256 = "sub_922",
                timestampMillis = now - 31L * dayMs,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            ),
            SmsMessageEntity(
                id = 923L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 139.00 debited from A/c XX4321 for Spotify recurring payment.",
                bodySha256 = "sub_923",
                timestampMillis = now - 1L * dayMs,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            ),
            SmsMessageEntity(
                id = 924L,
                threadKey = "VM_SBIINB_T",
                rawAddress = "VM-SBIINB-T",
                body = "Your monthly EMI of Rs. 12,500.00 towards HDFC Home Loan has been debited from A/c XX9901.",
                bodySha256 = "sub_924",
                timestampMillis = now - 5L * dayMs,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            )
        )
        val moneySnap = MoneyAndBillAnalyticsEngine.analyze(msgs, emptyMap(), period = MoneyPeriod.ALL, nowMillis = now)
        val subSnap = SubscriptionAndAutoPayEngine.analyze(msgs, nowMillis = now)
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                MoneyAndBillsScreen(
                    snapshot = moneySnap,
                    subscriptionSnapshot = subSnap,
                    initialTabIndex = 2,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "36_money_subscriptions_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `37 expense pack and bill split dialog dark compact`() {
        val dayMs = 24L * 60L * 60L * 1000L
        val now = fixedNowMillis
        val msgs = listOf(
            SmsMessageEntity(
                id = 931L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 3,000.00 debited from A/c XX4321 at Goa Beach Resort.",
                bodySha256 = "pack_931",
                timestampMillis = now - 2L * dayMs,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            ),
            SmsMessageEntity(
                id = 932L,
                threadKey = "VM_HDFCBK_T",
                rawAddress = "VM-HDFCBK-T",
                body = "Rs. 1,800.00 debited from A/c XX4321 at Sunset Shack Dinner.",
                bodySha256 = "pack_932",
                timestampMillis = now - 1L * dayMs,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL,
                classificationSource = "TRAI_HEADER"
            )
        )
        val moneySnap = MoneyAndBillAnalyticsEngine.analyze(msgs, emptyMap(), period = MoneyPeriod.ALL, nowMillis = now)
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                MoneyAndBillsScreen(
                    snapshot = moneySnap,
                    initialTabIndex = 0,
                    initialShowPackDialog = true,
                    onBack = {},
                    onSelectPeriod = {},
                    onSelectAccount = {},
                    onOpenThreadMessage = { _, _ -> },
                    onMarkBillPaid = { _, _ -> },
                    onMarkBillUnpaid = { _, _ -> },
                    onClearBillOverride = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onNode(isDialog()), "37_expense_pack_split_dark_compact.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
    fun `38 thread info and media drawer light tall`() {
        val dayMs = 24L * 60L * 60L * 1000L
        val now = fixedNowMillis
        val msgs = listOf(
            SmsMessageEntity(
                id = 941L,
                threadKey = "NUM_9892046247",
                rawAddress = "+919892046247",
                contactName = "Khushnaz",
                body = "Paid Rs. 6,400.00 for Goa flights! https://airline.example.com/pnr/AB12CD",
                bodySha256 = "r3_941",
                timestampMillis = now - 2L * dayMs,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL,
                classificationSource = "CONTACT"
            ),
            SmsMessageEntity(
                id = 942L,
                threadKey = "NUM_9892046247",
                rawAddress = "+919892046247",
                contactName = "Khushnaz",
                body = "482910 is your resort check-in PIN.",
                bodySha256 = "r3_942",
                timestampMillis = now - 3_600_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL,
                extractedOtp = "482910",
                classificationSource = "CONTACT"
            ),
            SmsMessageEntity(
                id = 943L,
                threadKey = "NUM_9892046247",
                rawAddress = "+919892046247",
                contactName = "Khushnaz",
                body = "Paid Rs. 2,200.00 at Sunset Cafe.",
                bodySha256 = "r3_943",
                timestampMillis = now - 600_000L,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                classificationSource = "SENT"
            )
        )
        val atts = mapOf(
            941L to listOf(
                com.example.data.db.MmsAttachmentEntity(
                    id = 9401L,
                    messageId = 941L,
                    partIndex = 0,
                    contentType = "image/jpeg",
                    fileName = "goa_boarding_pass.jpg",
                    localFilePath = null,
                    sizeBytes = 84_210L
                )
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9892046247",
                    messages = msgs,
                    attachmentsByMessageId = atts,
                    initialShowInfoDrawer = true,
                    initialInfoDrawerTab = 2,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onNode(isDialog()), "38_thread_info_drawer_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `39 inbox multi select dark compact`() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = listOf(
                        ThreadSummary(
                            latestMessageId = 951L,
                            threadKey = "NUM_9892046247",
                            rawAddress = "+919892046247",
                            contactName = "Khushnaz",
                            latestBody = "Are we still on for dinner at 8 PM?",
                            latestTimestampMillis = fixedNowMillis - 60_000L,
                            category = SmsCategory.PERSONAL,
                            extractedOtp = null,
                            isArchived = false,
                            unreadCount = 2,
                            messageCount = 8,
                            classificationSource = "CONTACT"
                        ),
                        ThreadSummary(
                            latestMessageId = 952L,
                            threadKey = "NUM_9811122233",
                            rawAddress = "+919811122233",
                            contactName = "Rohan",
                            latestBody = "Sent the Goa split summary over SMS!",
                            latestTimestampMillis = fixedNowMillis - 300_000L,
                            category = SmsCategory.PERSONAL,
                            extractedOtp = null,
                            isArchived = false,
                            unreadCount = 1,
                            messageCount = 5,
                            classificationSource = "CONTACT"
                        ),
                        ThreadSummary(
                            latestMessageId = 953L,
                            threadKey = "NUM_9822233344",
                            rawAddress = "+919822233344",
                            contactName = "Asha",
                            latestBody = "Reached airport safely, boarding soon.",
                            latestTimestampMillis = fixedNowMillis - 900_000L,
                            category = SmsCategory.PERSONAL,
                            extractedOtp = null,
                            isArchived = false,
                            unreadCount = 0,
                            messageCount = 3,
                            classificationSource = "CONTACT"
                        )
                    ),
                    categoryCounts = sampleCounts(),
                    totalMessageCount = 16,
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
                    onRequestCountInCurrentTab = { 3 },
                    onDeleteAllInApp = {},
                    onTriggerDeviceSync = {},
                    onSeedDemoInbox = {},
                    showUnreadOnly = false,
                    initialSelectedThreadKeys = setOf("NUM_9892046247", "NUM_9811122233")
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "39_inbox_multi_select_dark_compact.png")
    }

    @Test
    fun `40 unknown contact auto name suggestion light tall`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 961L,
                threadKey = "NUM_9820112233",
                rawAddress = "+919820112233",
                contactName = null,
                body = "Hi, this is Rahul Sharma from Urban Company. Reaching your gate in 5 mins for the AC service.",
                bodySha256 = "unk_961",
                timestampMillis = fixedNowMillis - 120_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL
            ),
            SmsMessageEntity(
                id = 962L,
                threadKey = "NUM_9820112233",
                rawAddress = "+919820112233",
                contactName = null,
                body = "Great, I'll approve gate entry right away.",
                bodySha256 = "unk_962",
                timestampMillis = fixedNowMillis - 60_000L,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9820112233",
                    messages = sampleMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "40_unknown_contact_suggestion_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun `41 unknown contact auto name suggestion dark compact large font`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 963L,
                threadKey = "NUM_9820112244",
                rawAddress = "+919820112244",
                contactName = null,
                body = "Your Swiggy delivery partner Arjun Kumar is arriving with your order.",
                bodySha256 = "unk_963",
                timestampMillis = fixedNowMillis - 90_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                ThreadDetailScreen(
                    threadKey = "NUM_9820112244",
                    messages = sampleMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "41_unknown_contact_suggestion_dark_compact_largefont.png")
    }

    @Test
    fun `42 tts audio control bar and unread message badge light tall`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 971L,
                threadKey = "NUM_9820112255",
                rawAddress = "+919820112255",
                contactName = "Meera Nair",
                body = "Flight AI-680 gate changed to Gate 14B. Boarding begins at 6:15 PM sharp.",
                bodySha256 = "tts_971",
                timestampMillis = fixedNowMillis - 120_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL
            ),
            SmsMessageEntity(
                id = 972L,
                threadKey = "NUM_9820112255",
                rawAddress = "+919820112255",
                contactName = "Meera Nair",
                body = "Got it, heading to Gate 14B now!",
                bodySha256 = "tts_972",
                timestampMillis = fixedNowMillis - 60_000L,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ThreadDetailScreen(
                    threadKey = "NUM_9820112255",
                    messages = sampleMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    initialReadingMessageId = 971L
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "42_tts_audio_bar_and_unread_badge_light_tall.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
    fun `43 tts audio control bar dark compact`() {
        val sampleMsgs = listOf(
            SmsMessageEntity(
                id = 973L,
                threadKey = "NUM_9820112266",
                rawAddress = "+919820112266",
                contactName = "Rohan Kapoor",
                body = "Dinner reservation confirmed for 8:30 PM at Bombay Canteen.",
                bodySha256 = "tts_973",
                timestampMillis = fixedNowMillis - 90_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL
            )
        )
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                ThreadDetailScreen(
                    threadKey = "NUM_9820112266",
                    messages = sampleMsgs,
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success("OK")) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    initialReadingMessageId = 973L
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "43_tts_audio_bar_dark_compact.png")
    }

    @Test
    fun capture44_archiveScreen_light_tall() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                ArchiveScreen(
                    archivedThreads = sampleTransactionalThreads().map { it.copy(isArchived = true) } +
                        sampleOtpThreads().map { it.copy(isArchived = true) },
                    onOpenThread = {},
                    onSetThreadArchived = { _, _ -> },
                    onSetThreadsArchived = { _, _ -> },
                    onDeleteThreads = {},
                    onAssignSenderCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "44_archive_screen_light_tall.png")
    }

    @Test
    fun capture45_backupScreen_dark_tall() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                BackupScreen(
                    settings = AppSettings(),
                    totalMessagesInDb = 12_480,
                    isBackupInProgress = false,
                    onSaveDriveDestination = { _, _ -> },
                    onSaveBackupPassphrase = {},
                    onUpdateBackupSchedule = { _, _ -> },
                    onRunManualBackupNow = {},
                    onRunRestoreFromUri = { _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "45_backup_screen_dark_tall.png")
    }

    @Test
    fun capture46_vaultRecoveryScreen_light_tall() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                VaultRecoveryScreen(
                    failure = DatabaseKeyFailure.KEYSTORE,
                    stillLocked = true,
                    asksForScreenLock = true,
                    onTryAgain = {},
                    onStartFresh = {}
                )
            }
        }
        composeRule.waitForIdle()
        captureAndAudit(composeRule.onRoot(), "46_vault_recovery_screen_light_tall.png")
    }
}

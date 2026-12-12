package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.SmsFontSize
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.ui.MainViewModel
import com.example.ui.messages.MessagesScreen
import com.example.ui.messages.formatInboxAppTitleText
import com.example.ui.messages.formatInboxAppVersion
import com.example.ui.theme.CategoryTabSelectedBadgeBg
import com.example.ui.theme.CategoryTabSelectedPaleBlueBg
import com.example.ui.theme.CategoryTabSelectedPaleBlueBorder
import com.example.ui.theme.CategoryTabTextBlack
import com.example.ui.theme.CategoryTabUnselectedBadgeBg
import com.example.ui.theme.CategoryTabUnselectedDarkBg
import com.example.ui.theme.CategoryTabUnselectedLightBg
import com.example.ui.theme.ComposeFabDarkBlueFg
import com.example.ui.theme.ComposeFabLightBlueBg
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.TraiSmsTheme
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class InboxUiRefinementsRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var notificationManager: NotificationManager
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider()
        mmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms" })
        ShadowContentResolver.registerProviderInternal("mms", mmsProvider)

        contactsProvider = FakeContactsContentProvider()
        contactsProvider.attachInfo(
            context,
            ProviderInfo().apply { authority = ContactsContract.AUTHORITY }
        )
        ShadowContentResolver.registerProviderInternal(ContactsContract.AUTHORITY, contactsProvider)

        Shadows.shadowOf(app as Application).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.RECEIVE_MMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        ShadowRoleManager.reset()
        ShadowDialog.reset()
        resetFileProviderCache()
        app.container.contactCache.warmCache(forceRefresh = true)
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings {
            AppSettings(
                promoAutoDeleteDays = 0,
                otpAutoDeleteDays = 0,
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                categoryShowUnreadOnly = emptyMap(),
                smsFontSize = SmsFontSize.DEFAULT,
                smsFontBold = false
            )
        }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        ShadowDialog.reset()
        resetFileProviderCache()
        ShadowRoleManager.reset()
        notificationManager.cancelAll()
        smsProvider.clear()
        mmsProvider.clear()
        contactsProvider.setContacts(emptyList())
        app.container.contactCache.warmCache(forceRefresh = true)
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings {
            AppSettings(
                promoAutoDeleteDays = 0,
                otpAutoDeleteDays = 0,
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                categoryShowUnreadOnly = emptyMap(),
                smsFontSize = SmsFontSize.DEFAULT,
                smsFontBold = false
            )
        }
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    fun `MessagesScreen never renders auto-delete bar or OTP and Promo selectors across all 8 tabs even with threads search or non-zero settings`(): Unit {
        val sampleThreads = listOf(
            ThreadSummary(
                latestMessageId = 101L,
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                contactName = null,
                latestBody = "Your login code is 482910.",
                latestTimestampMillis = 1_700_600_050_000L,
                category = SmsCategory.OTP,
                extractedOtp = "482910",
                isArchived = false,
                unreadCount = 1,
                messageCount = 1,
                classificationSource = "TRAI_OTP",
                transportType = "SMS",
                hasAttachments = false
            ),
            ThreadSummary(
                latestMessageId = 102L,
                threadKey = "VM-DEALZZ-P",
                rawAddress = "VM-DEALZZ-P",
                contactName = null,
                latestBody = "Flat 40% cashback on weekend orders!",
                latestTimestampMillis = 1_700_600_040_000L,
                category = SmsCategory.PROMOTIONAL,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 2,
                messageCount = 2,
                classificationSource = "TRAI_P",
                transportType = "SMS",
                hasAttachments = false
            ),
            ThreadSummary(
                latestMessageId = 103L,
                threadKey = "AD-ICICIB-T",
                rawAddress = "AD-ICICIB-T",
                contactName = null,
                latestBody = "INR 1,250 debited via UPI.",
                latestTimestampMillis = 1_700_600_030_000L,
                category = SmsCategory.TRANSACTIONAL,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 1,
                messageCount = 1,
                classificationSource = "TRAI_T",
                transportType = "SMS",
                hasAttachments = false
            )
        )
        val counts = mapOf(
            SmsCategory.OTP to CategoryUnreadCount(SmsCategory.OTP, unreadCount = 1, totalCount = 1),
            SmsCategory.PROMOTIONAL to CategoryUnreadCount(SmsCategory.PROMOTIONAL, unreadCount = 2, totalCount = 2),
            SmsCategory.TRANSACTIONAL to CategoryUnreadCount(SmsCategory.TRANSACTIONAL, unreadCount = 1, totalCount = 1)
        )

        withHostActivity { host ->
            var selectedCategory by mutableStateOf(SmsCategory.OTP)
            var searchQuery by mutableStateOf("")
            var showUnread by mutableStateOf(true)
            var isDefaultSms by mutableStateOf(true)

            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        MessagesScreen(
                            selectedCategory = selectedCategory,
                            threads = sampleThreads,
                            categoryCounts = counts,
                            totalMessageCount = 4,
                            searchQuery = searchQuery,
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            activeRegionBadge = "IN • Network (IN)",
                            syncProgress = SyncProgressState(),
                            isDefaultSmsApp = isDefaultSms,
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
                            promoAutoDeleteDays = 15,
                            otpAutoDeleteDays = 3,
                            onUpdatePromoAutoDelete = {},
                            onUpdateOtpAutoDelete = {},
                            showUnreadOnly = showUnread,
                            onToggleCategoryUnreadOnly = { _, enabled -> showUnread = enabled }
                        )
                    }
                }
            }

            for (defaultFlag in listOf(true, false)) {
                for (query in listOf("", "482910")) {
                    for (unreadFlag in listOf(true, false)) {
                        composeTestRule.runOnIdle {
                            isDefaultSms = defaultFlag
                            searchQuery = query
                            showUnread = unreadFlag
                        }
                        SmsCategory.orderedTabs.forEach { tab ->
                            composeTestRule.runOnIdle { selectedCategory = tab }
                            composeTestRule.waitForIdle()

                            composeTestRule.onAllNodesWithTag("inbox_auto_delete_bar").assertCountEquals(0)
                            composeTestRule.onAllNodesWithText("Auto-delete OTP:", substring = true).assertCountEquals(0)
                            composeTestRule.onAllNodesWithText("Auto-delete Promo:", substring = true).assertCountEquals(0)
                            for (label in listOf("1 Day", "3 Days", "7 Days", "15 Days", "30 Days")) {
                                composeTestRule.onAllNodesWithText(label, substring = true).assertCountEquals(0)
                            }
                            for (days in PRESET_DAYS) {
                                composeTestRule.onAllNodesWithTag("inbox_otp_preset_$days").assertCountEquals(0)
                                composeTestRule.onAllNodesWithTag("inbox_promo_preset_$days").assertCountEquals(0)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `SettingsScreen renders and persists both Promotional and OTP Auto-Delete selectors across all presets via MainViewModel and EncryptedSettingsStore`(): Unit = runBlocking {
        grantDefaultSmsRole()
        val smsDao = app.container.database.smsDao()
        val now = System.currentTimeMillis()
        val tenDaysAgo = now - (10L * DAY_MILLIS)
        val oneHourAgo = now - HOUR_MILLIS

        val expiredOtpId = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1001L,
                threadKey = "VM-OLDBANK-T",
                body = "112233 is your expired OTP",
                timestampMillis = tenDaysAgo,
                category = SmsCategory.OTP,
                isRead = false,
                extractedOtp = "112233"
            )
        )
        val recentOtpId = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1002L,
                threadKey = "VM-NEWBANK-T",
                body = "445566 is your fresh OTP",
                timestampMillis = oneHourAgo,
                category = SmsCategory.OTP,
                isRead = false,
                extractedOtp = "445566"
            )
        )
        val expiredPromoId = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1003L,
                threadKey = "AD-SALE-P",
                body = "Expired clearance sale offer",
                timestampMillis = tenDaysAgo,
                category = SmsCategory.PROMOTIONAL,
                isRead = false
            )
        )
        val personalId = smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 1004L,
                threadKey = "+919800001111",
                body = "See you for lunch tomorrow",
                timestampMillis = tenDaysAgo,
                category = SmsCategory.PERSONAL,
                isRead = false
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(
            vmStore,
            MainViewModel.provideFactory(app.container)
        )[MainViewModel::class.java]

        try {
            withHostActivitySuspend { host ->
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                            TraiSmsPrimaryApp(
                                activity = host,
                                viewModel = viewModel,
                                pendingExternalAction = null,
                                onConsumeExternalAction = {},
                                onRequestDefaultSmsPopup = {}
                            )
                        }
                    }
                }

                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }

                // Messages tabs (OTP & Promo) must never display auto-delete controls
                for (tabTag in listOf("tab_otp", "tab_promotional")) {
                    composeTestRule.onNodeWithTag(tabTag).performScrollTo().performClick()
                    composeTestRule.waitForIdle()
                    composeTestRule.onAllNodesWithTag("inbox_auto_delete_bar").assertCountEquals(0)
                }

                // Navigate to SettingsScreen
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("settings_screen").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("settings_consolidated_auto_delete_card")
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

                // Verify all 7 presets exist with expected labels and Off (0) selected by default
                PRESET_LABELS.forEach { (days, label) ->
                    val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$days")
                    chip.performScrollTo()
                        .assertIsDisplayed()
                        .assertTextContains(label)
                    if (days == 0) chip.assertIsSelected() else chip.assertIsNotSelected()
                }

                // Cycle all OTP presets independently of Promotional (initially 0)
                composeTestRule.onNodeWithTag("auto_delete_section_radio_OTP")
                    .performScrollTo()
                    .performClick()
                composeTestRule.waitForIdle()
                for (targetDays in listOf(1, 3, 7, 15, 30, 90, 0)) {
                    composeTestRule.onNodeWithTag("auto_delete_preset_$targetDays")
                        .performScrollTo()
                        .performClick()
                    composeTestRule.mainClock.advanceTimeBy(5_000)
                    composeTestRule.waitForIdle()

                    waitForCondition {
                        app.container.settingsStore.getSettingsSnapshot().otpAutoDeleteDays == targetDays
                    }
                    val snap = app.container.settingsStore.getSettingsSnapshot()
                    assertEquals(targetDays, snap.otpAutoDeleteDays)
                    assertEquals(0, snap.promoAutoDeleteDays)

                    PRESET_DAYS.forEach { d ->
                        val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$d")
                        if (d == targetDays) chip.assertIsSelected() else chip.assertIsNotSelected()
                    }
                }

                // Cycle all Promotional presets independently of OTP (now 0), ending on 7 days
                composeTestRule.onNodeWithTag("auto_delete_section_radio_PROMOTIONAL")
                    .performScrollTo()
                    .performClick()
                composeTestRule.waitForIdle()
                for (targetDays in listOf(1, 3, 15, 30, 90, 0, 7)) {
                    composeTestRule.onNodeWithTag("auto_delete_preset_$targetDays")
                        .performScrollTo()
                        .performClick()
                    composeTestRule.mainClock.advanceTimeBy(5_000)
                    composeTestRule.waitForIdle()

                    waitForCondition {
                        app.container.settingsStore.getSettingsSnapshot().promoAutoDeleteDays == targetDays
                    }
                    val snap = app.container.settingsStore.getSettingsSnapshot()
                    assertEquals(targetDays, snap.promoAutoDeleteDays)
                    assertEquals(0, snap.otpAutoDeleteDays)

                    PRESET_DAYS.forEach { d ->
                        val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$d")
                        if (d == targetDays) chip.assertIsSelected() else chip.assertIsNotSelected()
                    }
                }

                // Rapid sequential taps on OTP must dismiss prior snackbars cleanly and persist final selection
                composeTestRule.onNodeWithTag("auto_delete_section_radio_OTP")
                    .performScrollTo()
                    .performClick()
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("auto_delete_preset_1").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_7").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_30").performScrollTo().performClick()
                composeTestRule.mainClock.advanceTimeBy(5_000)
                composeTestRule.waitForIdle()
                waitForCondition {
                    app.container.settingsStore.getSettingsSnapshot().otpAutoDeleteDays == 30
                }

                // Re-select 7 days for OTP so expired 10-day OTP & Promo are purged while recent OTP & Personal survive
                composeTestRule.onNodeWithTag("auto_delete_preset_7").performScrollTo().performClick()
                composeTestRule.mainClock.advanceTimeBy(5_000)
                composeTestRule.waitForIdle()
                waitForCondition {
                    val remaining = smsDao.getAllMessagesSnapshot().map { it.id }.toSet()
                    expiredOtpId !in remaining && expiredPromoId !in remaining
                }

                val remainingIds = smsDao.getAllMessagesSnapshot().map { it.id }.toSet()
                assertFalse("Expired unarchived OTP must be purged", expiredOtpId in remainingIds)
                assertFalse("Expired unarchived Promo must be purged", expiredPromoId in remainingIds)
                assertTrue("Recent OTP must be preserved", recentOtpId in remainingIds)
                assertTrue("Personal message must never be purged", personalId in remainingIds)

                // Select All Sections -> 90 days applies to all 8 categories, then return to Off (0)
                composeTestRule.onNodeWithTag("auto_delete_section_radio_ALL")
                    .performScrollTo()
                    .performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_90")
                    .performScrollTo()
                    .performClick()
                // All sections include personal chats: the app asks before deleting them for good.
                composeTestRule.onNodeWithTag("auto_delete_confirm_button").performClick()
                composeTestRule.mainClock.advanceTimeBy(5_000)
                composeTestRule.waitForIdle()
                waitForCondition {
                    val snap = app.container.settingsStore.getSettingsSnapshot()
                    SmsCategory.entries.all { snap.autoDeleteDaysFor(it) == 90 }
                }

                // Navigate back to Messages and confirm zero auto-delete bars
                composeTestRule.onNodeWithTag("bottom_nav_messages").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("inbox_auto_delete_bar").assertCountEquals(0)
            }
        } finally {
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `Inbox category pills use pale blue selected background with pure black bold text and WCAG AAA contrast across themes`(): Unit = runBlocking {
        // Selected pill background must be opaque pale blue (not black/dark navy)
        assertEquals(1f, CategoryTabSelectedPaleBlueBg.alpha, 0.001f)
        assertNotEquals(Color.Black, CategoryTabSelectedPaleBlueBg)
        assertTrue(
            "Expected blue > green > red on selected category pill",
            CategoryTabSelectedPaleBlueBg.blue > CategoryTabSelectedPaleBlueBg.green &&
                CategoryTabSelectedPaleBlueBg.green > CategoryTabSelectedPaleBlueBg.red
        )
        assertTrue(
            "Expected high blue channel on pale blue category pill",
            CategoryTabSelectedPaleBlueBg.blue >= 0.90f
        )
        assertTrue(
            "Expected pale high-luminance blue on selected category pill",
            CategoryTabSelectedPaleBlueBg.luminance() >= 0.60f
        )
        assertTrue(
            "Expected pale blue accent border to be blue-dominant",
            CategoryTabSelectedPaleBlueBorder.blue > CategoryTabSelectedPaleBlueBorder.red
        )

        // Foreground text must be pure black with WCAG AAA contrast (>= 7.0) on all pill & badge surfaces
        assertEquals(Color(0xFF000000), CategoryTabTextBlack)
        assertTrue(
            "Expected WCAG AAA contrast >= 7.0 on selected pale blue pill",
            wcagContrastRatio(CategoryTabTextBlack, CategoryTabSelectedPaleBlueBg) >= 7.0f
        )
        assertTrue(
            "Expected WCAG AAA contrast >= 7.0 on unselected light pill",
            wcagContrastRatio(CategoryTabTextBlack, CategoryTabUnselectedLightBg) >= 7.0f
        )
        assertTrue(
            "Expected WCAG AAA contrast >= 7.0 on unselected dark pill",
            wcagContrastRatio(CategoryTabTextBlack, CategoryTabUnselectedDarkBg) >= 7.0f
        )
        assertTrue(
            "Expected WCAG AAA contrast >= 7.0 on selected unread badge",
            wcagContrastRatio(CategoryTabTextBlack, CategoryTabSelectedBadgeBg) >= 7.0f
        )
        assertTrue(
            "Expected WCAG AAA contrast >= 7.0 on unselected unread badge",
            wcagContrastRatio(CategoryTabTextBlack, CategoryTabUnselectedBadgeBg) >= 7.0f
        )

        // Live Compose rendering & tab switching verification across Light & Dark themes
        withHostActivity { host ->
            var selected by mutableStateOf(SmsCategory.PERSONAL)
            var isDark by mutableStateOf(false)
            val counts = mapOf(
                SmsCategory.PERSONAL to CategoryUnreadCount(SmsCategory.PERSONAL, 1, 2),
                SmsCategory.SERVICE to CategoryUnreadCount(SmsCategory.SERVICE, 2, 5)
            )
            host.setContent {
                TraiSmsTheme(
                    themeMode = if (isDark) com.example.data.crypto.AppThemeMode.DARK
                    else com.example.data.crypto.AppThemeMode.LIGHT
                ) {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        MessagesScreen(
                            selectedCategory = selected,
                            threads = emptyList(),
                            categoryCounts = counts,
                            totalMessageCount = 7,
                            searchQuery = "",
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            syncProgress = SyncProgressState(),
                            isDefaultSmsApp = true,
                            showSetupBanner = false,
                            showEmulatorDemoBanner = false,
                            systemSmsHelper = systemSmsHelper,
                            onSelectCategory = { selected = it },
                            onSearchQueryChange = {},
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
                            onSeedDemoInbox = {}
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("tab_personal").assertIsDisplayed()
            composeTestRule.onNodeWithTag("tab_transactional").assertIsDisplayed().performClick()
            composeTestRule.waitForIdle()
            assertEquals(SmsCategory.TRANSACTIONAL, selected)
            composeTestRule.onNodeWithTag("tab_service").assertIsDisplayed()

            isDark = true
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("tab_transactional").assertIsDisplayed()
            composeTestRule.onNodeWithTag("tab_otp").assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h914dp-xxhdpi")
    fun `Compose FAB renders only edit icon with light-blue background accessibility label and zero overlap across themes and 360dp 840dp viewports`(): Unit = runBlocking {
        // Light-blue color & contrast verification
        assertEquals(1f, ComposeFabLightBlueBg.alpha, 0.001f)
        assertNotEquals(Color.Black, ComposeFabLightBlueBg)
        assertTrue("Expected blue > red on FAB container", ComposeFabLightBlueBg.blue > ComposeFabLightBlueBg.red)
        assertTrue("Expected blue > green on FAB container", ComposeFabLightBlueBg.blue > ComposeFabLightBlueBg.green)
        assertTrue("Expected high blue channel on FAB container", ComposeFabLightBlueBg.blue >= 0.85f)
        assertTrue("Expected high-luminance light blue on FAB container", ComposeFabLightBlueBg.luminance() >= 0.55f)
        assertTrue("Expected dark foreground icon tint", ComposeFabDarkBlueFg.luminance() < 0.05f)
        assertTrue(
            "Expected WCAG AAA contrast >= 7.0 between ComposeFabDarkBlueFg and ComposeFabLightBlueBg",
            wcagContrastRatio(ComposeFabDarkBlueFg, ComposeFabLightBlueBg) >= 7.0f
        )

        // 1. Direct MessagesScreen verification across Light Theme, Dark ColorScheme, and MyApplicationTheme(darkTheme = true)
        withHostActivity { host ->
            var themeMode by mutableIntStateOf(0)
            var composeClicks by mutableIntStateOf(0)

            host.setContent {
                val content: @androidx.compose.runtime.Composable () -> Unit = {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.PERSONAL,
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
                            onOpenCompose = { composeClicks += 1 },
                            onOpenOnboardingGuide = {},
                            onDismissSetupBanner = {},
                            onArchiveThread = { _, _ -> },
                            onDeleteThread = {},
                            onAssignSenderCategory = { _, _, _, _ -> },
                            onDeleteAllInCurrentTab = { _, _ -> },
                            onRequestCountInCurrentTab = { 0 },
                            onDeleteAllInApp = {},
                            onTriggerDeviceSync = {},
                            onSeedDemoInbox = {}
                        )
                    }
                }
                when (themeMode) {
                    0 -> TraiSmsTheme(content = content)
                    1 -> MaterialTheme(
                        colorScheme = darkColorScheme(
                            primary = Color.Black,
                            primaryContainer = Color.Black,
                            surface = Color.Black,
                            background = Color.Black
                        ),
                        content = content
                    )
                    else -> MyApplicationTheme(darkTheme = true, content = content)
                }
            }

            for (mode in listOf(0, 1, 2)) {
                composeTestRule.runOnIdle {
                    themeMode = mode
                    composeClicks = 0
                }
                composeTestRule.waitForIdle()

                // Zero "New Message" Text nodes in merged and unmerged trees
                composeTestRule.onAllNodesWithText("New Message", substring = true, ignoreCase = true, useUnmergedTree = false)
                    .assertCountEquals(0)
                composeTestRule.onAllNodesWithText("New Message", substring = true, ignoreCase = true, useUnmergedTree = true)
                    .assertCountEquals(0)

                val fab = composeTestRule.onNodeWithTag("compose_sms_fab")
                fab.assertIsDisplayed().assertHasClickAction()

                val fabBounds = fab.getUnclippedBoundsInRoot()
                assertTrue("Expected compact square FAB width in 48..64dp, got ${fabBounds.widthDp}", fabBounds.widthDp in 48.dp..64.dp)
                assertTrue("Expected compact square FAB height in 48..64dp, got ${fabBounds.heightDp}", fabBounds.heightDp in 48.dp..64.dp)
                assertTrue("Expected square FAB ratio, got ${fabBounds.widthDp}x${fabBounds.heightDp}", abs(fabBounds.widthDp.value - fabBounds.heightDp.value) <= 2f)

                // Verify semantics subtree of compose_sms_fab has zero Text nodes and exposes ContentDescription "New Message"
                val unmergedFabNode = composeTestRule.onNodeWithTag("compose_sms_fab", useUnmergedTree = true)
                    .fetchSemanticsNode()
                val subtreeNodes = collectSubtreeNodes(unmergedFabNode)
                subtreeNodes.forEach { node ->
                    val texts = node.config.getOrNull(SemanticsProperties.Text)
                    assertTrue(
                        "FAB subtree must contain only an icon without Text nodes; found $texts",
                        texts.isNullOrEmpty()
                    )
                }
                val cdDescriptions = subtreeNodes.flatMap {
                    it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                }
                assertTrue("Expected 'New Message' contentDescription on FAB icon", "New Message" in cdDescriptions)

                composeTestRule.onNodeWithContentDescription("New Message").assertIsDisplayed()
                fab.performClick()
                composeTestRule.waitForIdle()
                assertEquals(1, composeClicks)
            }
        }

        // 2. Full TraiSmsPrimaryApp geometry on 360dp phone & 840dp tablet with populated thread list
        grantDefaultSmsRole()
        val smsDao = app.container.database.smsDao()
        (1..12).forEach { idx ->
            smsDao.insertMessage(
                buildSeededMessage(
                    systemSmsId = 2000L + idx,
                    threadKey = "+9198000010$idx",
                    body = "Inbox message #$idx for FAB layout check",
                    timestampMillis = 1_700_610_000_000L + idx * 1_000L,
                    category = SmsCategory.PERSONAL,
                    isRead = false
                )
            )
        }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(
            vmStore,
            MainViewModel.provideFactory(app.container)
        )[MainViewModel::class.java]

        try {
            withHostActivity { host ->
                var vpWidth by mutableStateOf(360.dp)
                var vpHeight by mutableStateOf(740.dp)

                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = vpWidth, height = vpHeight)) {
                            TraiSmsPrimaryApp(
                                activity = host,
                                viewModel = viewModel,
                                pendingExternalAction = null,
                                onConsumeExternalAction = {},
                                onRequestDefaultSmsPopup = {}
                            )
                        }
                    }
                }

                // 360dp phone: FAB sits cleanly above bottom_navigation_bar and inside viewport
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("messages_lazy_column").fetchSemanticsNodes().isNotEmpty()
                }
                assertWithinViewport("compose_sms_fab", 360.dp, 740.dp)
                assertVerticallyOrdered("compose_sms_fab", "bottom_navigation_bar")

                // Scroll LazyColumn to bottom row; bottom padding keeps row visible within list
                composeTestRule.onNodeWithTag("messages_lazy_column").performScrollToIndex(11)
                composeTestRule.waitForIdle()
                assertWithinViewport("thread_row_+91980000101", 360.dp, 740.dp)

                // 840dp tablet: NavigationRail on left, FAB inside viewport and non-overlapping rail
                composeTestRule.runOnIdle {
                    vpWidth = 840.dp
                    vpHeight = 900.dp
                }
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("primary_navigation_rail").fetchSemanticsNodes().isNotEmpty()
                }
                assertWithinViewport("compose_sms_fab", 840.dp, 900.dp)
                assertHorizontallyOrdered("primary_navigation_rail", "compose_sms_fab")

                // Clicking FAB opens ComposeSmsScreen (whose TopAppBar title is "New Message")
                composeTestRule.onNodeWithTag("compose_sms_fab").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("compose_back_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("New Message").assertIsDisplayed()
            }
        } finally {
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h914dp-xxhdpi")
    fun `Category tab row renders exact shortened labels in order with zero legacy full names and fits unread badges at 360dp LARGER`(): Unit {
        val expectedOrder = listOf(
            SmsCategory.PERSONAL to "Personal",
            SmsCategory.TRANSACTIONAL to "Txn",
            SmsCategory.SERVICE to "Svc",
            SmsCategory.OTP to "OTP",
            SmsCategory.PROMOTIONAL to "Promo",
            SmsCategory.GOVERNMENT to "Govt",
            SmsCategory.UNKNOWN to "Unknown",
            SmsCategory.OTHER to "Othr"
        )
        assertEquals(expectedOrder.map { it.second }, SmsCategory.orderedTabs.map { it.title })

        val sampleThreads = listOf(
            ThreadSummary(
                latestMessageId = 301L,
                threadKey = "AD-PAYTM-T",
                rawAddress = "AD-PAYTM-T",
                contactName = null,
                latestBody = "Alert: Rs 500 spent on card",
                latestTimestampMillis = 1_700_620_050_000L,
                category = SmsCategory.TRANSACTIONAL,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 120,
                messageCount = 120,
                classificationSource = "TRAI_T"
            ),
            ThreadSummary(
                latestMessageId = 302L,
                threadKey = "JD-BLUEDART-S",
                rawAddress = "JD-BLUEDART-S",
                contactName = null,
                latestBody = "Alert: Shipment out for delivery",
                latestTimestampMillis = 1_700_620_040_000L,
                category = SmsCategory.SERVICE,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 11,
                messageCount = 11,
                classificationSource = "TRAI_S"
            ),
            ThreadSummary(
                latestMessageId = 303L,
                threadKey = "VM-MYGOV-G",
                rawAddress = "VM-MYGOV-G",
                contactName = null,
                latestBody = "Alert: Civic advisory bulletin",
                latestTimestampMillis = 1_700_620_030_000L,
                category = SmsCategory.GOVERNMENT,
                extractedOtp = null,
                isArchived = false,
                unreadCount = 1,
                messageCount = 1,
                classificationSource = "TRAI_G"
            )
        )
        val counts = mapOf(
            SmsCategory.TRANSACTIONAL to CategoryUnreadCount(SmsCategory.TRANSACTIONAL, unreadCount = 120, totalCount = 120),
            SmsCategory.SERVICE to CategoryUnreadCount(SmsCategory.SERVICE, unreadCount = 11, totalCount = 11),
            SmsCategory.OTP to CategoryUnreadCount(SmsCategory.OTP, unreadCount = 4, totalCount = 4),
            SmsCategory.GOVERNMENT to CategoryUnreadCount(SmsCategory.GOVERNMENT, unreadCount = 1, totalCount = 1)
        )

        withHostActivity { host ->
            var vpWidth by mutableStateOf(840.dp)
            var vpHeight by mutableStateOf(900.dp)
            var selectedCategory by mutableStateOf(SmsCategory.PERSONAL)
            var searchQuery by mutableStateOf("")
            val clickedCategories = mutableListOf<SmsCategory>()

            host.setContent {
                TraiSmsTheme(smsFontSize = SmsFontSize.LARGER, smsFontBold = true) {
                    Box(modifier = Modifier.size(width = vpWidth, height = vpHeight)) {
                        MessagesScreen(
                            selectedCategory = selectedCategory,
                            threads = sampleThreads,
                            categoryCounts = counts,
                            totalMessageCount = 132,
                            searchQuery = searchQuery,
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            syncProgress = SyncProgressState(),
                            isDefaultSmsApp = true,
                            showSetupBanner = false,
                            showEmulatorDemoBanner = false,
                            systemSmsHelper = systemSmsHelper,
                            onSelectCategory = {
                                clickedCategories.add(it)
                                selectedCategory = it
                            },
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
                            showUnreadOnly = true,
                            onToggleCategoryUnreadOnly = { _, _ -> }
                        )
                    }
                }
            }

            // 1. On 840dp tablet viewport: verify all 8 tabs visible simultaneously in exact left-to-right order
            composeTestRule.waitForIdle()
            expectedOrder.forEach { (cat, label) ->
                val tabTag = "tab_${cat.name.lowercase(Locale.ROOT)}"
                composeTestRule.onNodeWithTag(tabTag).assertIsDisplayed()
                composeTestRule.onNode(
                    hasText(label) and hasAnyAncestor(hasTestTag(tabTag)),
                    useUnmergedTree = true
                ).assertIsDisplayed()
            }
            for (i in 0 until expectedOrder.lastIndex) {
                val leftTag = "tab_${expectedOrder[i].first.name.lowercase(Locale.ROOT)}"
                val rightTag = "tab_${expectedOrder[i + 1].first.name.lowercase(Locale.ROOT)}"
                assertHorizontallyOrdered(leftTag, rightTag)
            }

            // Zero legacy full names anywhere in the tab row or MessagesScreen
            for (legacyName in listOf("Transactional", "Service", "Promotional", "Government", "Other")) {
                composeTestRule.onAllNodesWithText(legacyName, substring = true).assertCountEquals(0)
            }

            // 2. Switch to 360dp phone viewport with SmsFontSize.LARGER + bold
            composeTestRule.runOnIdle {
                vpWidth = 360.dp
                vpHeight = 740.dp
                selectedCategory = SmsCategory.PERSONAL
            }
            composeTestRule.waitForIdle()

            // Verify Svc + 11 and Txn + 99 (unread.coerceAtMost(99)) render cleanly inside their tabs
            composeTestRule.onNodeWithTag("tab_service").performScrollTo().assertIsDisplayed()
            assertWithinContainer("tab_service", "category_scrollable_tab_row")
            composeTestRule.onNode(
                hasText("Svc") and hasAnyAncestor(hasTestTag("tab_service")),
                useUnmergedTree = true
            ).assertIsDisplayed()
            composeTestRule.onNode(
                hasText("11") and hasAnyAncestor(hasTestTag("tab_service")),
                useUnmergedTree = true
            ).assertIsDisplayed()

            composeTestRule.onNodeWithTag("tab_transactional").performScrollTo().assertIsDisplayed()
            assertWithinContainer("tab_transactional", "category_scrollable_tab_row")
            composeTestRule.onNode(
                hasText("Txn") and hasAnyAncestor(hasTestTag("tab_transactional")),
                useUnmergedTree = true
            ).assertIsDisplayed()
            composeTestRule.onNode(
                hasText("99") and hasAnyAncestor(hasTestTag("tab_transactional")),
                useUnmergedTree = true
            ).assertIsDisplayed()

            // Click every shortened tab and verify selection + overflow menu labels use shortened titles
            expectedOrder.forEach { (cat, label) ->
                val tabTag = "tab_${cat.name.lowercase(Locale.ROOT)}"
                composeTestRule.onNodeWithTag(tabTag).performScrollTo().performClick()
                composeTestRule.waitForIdle()
                assertEquals(cat, selectedCategory)

                // Open overflow menu and verify shortened label in menu items
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("menu_mark_all_read_in_tab")
                    .assertTextContains("Mark all as read in $label")
                composeTestRule.onNodeWithTag("menu_delete_all_in_tab")
                    .assertTextContains("Delete all in $label")
                // Dismiss menu
                composeTestRule.onNodeWithTag("inbox_app_title").performClick()
                composeTestRule.waitForIdle()
            }
            assertEquals(expectedOrder.map { it.first }, clickedCategories)

            // 3. Search mode renders CategoryBadgePill with shortened titles
            composeTestRule.runOnIdle { searchQuery = "Alert" }
            composeTestRule.waitForIdle()
            composeTestRule.onNode(
                hasText("Txn") and hasAnyAncestor(hasTestTag("thread_row_AD-PAYTM-T")),
                useUnmergedTree = true
            ).assertIsDisplayed()
            composeTestRule.onNode(
                hasText("Svc") and hasAnyAncestor(hasTestTag("thread_row_JD-BLUEDART-S")),
                useUnmergedTree = true
            ).assertIsDisplayed()
            composeTestRule.onNode(
                hasText("Govt") and hasAnyAncestor(hasTestTag("thread_row_VM-MYGOV-G")),
                useUnmergedTree = true
            ).assertIsDisplayed()
        }
    }

    @Test
    fun `TopAppBar displays bold TRAISms with normalized app version never shows region badge and handles edge-case versions at 360dp`(): Unit {
        // Pure helper edge cases
        assertEquals("1.0.14", formatInboxAppVersion("1.0.14"))
        assertEquals("1.0.14", formatInboxAppVersion("v1.0.14"))
        assertEquals("2.0.0", formatInboxAppVersion("V2.0.0"))
        assertEquals("1.2.3-rc1", formatInboxAppVersion("  v1.2.3-rc1  "))
        assertEquals("", formatInboxAppVersion(""))
        assertEquals("", formatInboxAppVersion("   "))
        assertEquals("", formatInboxAppVersion("v"))
        assertEquals("", formatInboxAppVersion("V"))

        assertEquals("MySms (1.0.14)", formatInboxAppTitleText("MySms", "1.0.14"))
        assertEquals("MySms (1.0.14)", formatInboxAppTitleText("MySms", "v1.0.14"))
        assertEquals("MySms", formatInboxAppTitleText("MySms", ""))
        assertEquals("MySms", formatInboxAppTitleText("MySms", "v"))

        data class VersionTestCase(
            val rawVersion: String?,
            val expectedText: String,
            val expectVersionSpan: Boolean,
            val fontScale: Float,
            val usePlainMaterialTheme: Boolean,
            val expectNoOverflow: Boolean
        )

        val defaultExpectedVersion = formatInboxAppVersion(BuildConfig.VERSION_NAME)
        val defaultExpectedTitle = if (defaultExpectedVersion.isEmpty()) "MySms" else "MySms ($defaultExpectedVersion)"

        val cases = listOf(
            VersionTestCase(null, defaultExpectedTitle, defaultExpectedVersion.isNotEmpty(), 1.0f, false, true),
            VersionTestCase("1.0.14", "MySms (1.0.14)", true, 1.0f, false, true),
            VersionTestCase("v1.0.14", "MySms (1.0.14)", true, 1.0f, false, true),
            VersionTestCase("2.0.0-beta.12", "MySms (2.0.0-beta.12)", true, 1.3f, false, true),
            VersionTestCase("2.0.0-beta.1234567890-nightly.build99", "MySms (2.0.0-beta.1234567890-nightly.build99)", true, 1.3f, false, false),
            VersionTestCase("", "MySms", false, 1.0f, false, true),
            VersionTestCase("v", "MySms", false, 1.0f, false, true),
            VersionTestCase("1.0.14", "MySms (1.0.14)", true, 1.0f, true, true)
        )

        withHostActivity { host ->
            var activeCase by mutableStateOf(cases.first())

            host.setContent {
                val baseDensity = LocalDensity.current
                val content: @androidx.compose.runtime.Composable () -> Unit = {
                    CompositionLocalProvider(
                        LocalDensity provides Density(baseDensity.density, fontScale = activeCase.fontScale)
                    ) {
                        Box(modifier = Modifier.size(width = 360.dp, height = 740.dp)) {
                            val raw = activeCase.rawVersion
                            if (raw == null) {
                                MessagesScreen(
                                    selectedCategory = SmsCategory.PERSONAL,
                                    threads = emptyList(),
                                    categoryCounts = emptyMap(),
                                    totalMessageCount = 0,
                                    searchQuery = "",
                                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                    activeRegionBadge = "IN • Network (IN)",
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
                                    onDeleteAllInCurrentTab = { _, _ -> },
                                    onRequestCountInCurrentTab = { 0 },
                                    onDeleteAllInApp = {},
                                    onTriggerDeviceSync = {},
                                    onSeedDemoInbox = {}
                                )
                            } else {
                                MessagesScreen(
                                    selectedCategory = SmsCategory.PERSONAL,
                                    threads = emptyList(),
                                    categoryCounts = emptyMap(),
                                    totalMessageCount = 0,
                                    searchQuery = "",
                                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                    activeRegionBadge = "IN • Network (IN)",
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
                                    onDeleteAllInCurrentTab = { _, _ -> },
                                    onRequestCountInCurrentTab = { 0 },
                                    onDeleteAllInApp = {},
                                    onTriggerDeviceSync = {},
                                    onSeedDemoInbox = {},
                                    appVersion = raw
                                )
                            }
                        }
                    }
                }

                if (activeCase.usePlainMaterialTheme) {
                    MaterialTheme(typography = Typography(), content = content)
                } else {
                    TraiSmsTheme(smsFontSize = SmsFontSize.LARGER, smsFontBold = true, content = content)
                }
            }

            cases.forEach { tc ->
                composeTestRule.runOnIdle { activeCase = tc }
                composeTestRule.waitForIdle()

                // Never show region badge or region/network text even when activeRegionBadge is non-empty
                composeTestRule.onAllNodesWithTag("inbox_region_badge").assertCountEquals(0)
                composeTestRule.onAllNodesWithText("IN • Network (IN)", substring = true).assertCountEquals(0)
                composeTestRule.onAllNodesWithText("IN Network (IN)", substring = true).assertCountEquals(0)
                composeTestRule.onAllNodesWithText("Network (IN)", substring = true).assertCountEquals(0)

                val titleLayout = fetchTextLayoutResult("inbox_app_title")
                val annotated = titleLayout.layoutInput.text
                assertEquals(tc.expectedText, annotated.text)
                assertFalse("Version header must never contain 'vv'", annotated.text.contains("vv", ignoreCase = true))
                assertEquals("TopAppBar title must stay single-line", 1, titleLayout.lineCount)
                if (tc.expectNoOverflow) {
                    assertFalse("Expected no visual overflow for '${tc.expectedText}'", titleLayout.hasVisualOverflow)
                }

                val boldSpan = annotated.spanStyles.firstOrNull { it.start == 0 && it.end == "MySms".length }
                assertTrue("Expected bold SpanStyle covering 'MySms'", boldSpan != null && boldSpan.item.fontWeight == FontWeight.Bold)

                if (tc.expectVersionSpan) {
                    val versionSpan = annotated.spanStyles.firstOrNull {
                        it.start == "MySms".length && it.end == annotated.text.length
                    }
                    assertTrue(
                        "Expected FontWeight.Normal SpanStyle covering version suffix",
                        versionSpan != null && versionSpan.item.fontWeight == FontWeight.Normal
                    )
                }

                assertWithinViewport("inbox_app_title", 360.dp, 740.dp)
                assertWithinViewport("inbox_search_toggle", 360.dp, 740.dp)
                assertWithinViewport("inbox_overflow_menu_button", 360.dp, 740.dp)
                assertHorizontallyOrdered("inbox_app_title", "inbox_search_toggle")
                assertHorizontallyOrdered("inbox_search_toggle", "inbox_overflow_menu_button")
            }
        }
    }

    @Test
    fun `Show unread toggle still filters shortened tabs and manifest permissions and FLAG_SECURE remain disabled`(): Unit = runBlocking {
        grantDefaultSmsRole()

        // 1. PackageManager must have 0 INTERNET and 0 ACCESS_NETWORK_STATE permissions
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }
        val requestedPerms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse("INTERNET permission must never be requested", Manifest.permission.INTERNET in requestedPerms)
        assertFalse("ACCESS_NETWORK_STATE must never be requested", Manifest.permission.ACCESS_NETWORK_STATE in requestedPerms)

        // 2. Seed unread + read TRANSACTIONAL threads and launch real MainActivity
        val smsDao = app.container.database.smsDao()
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 8001L,
                threadKey = "VM-UNREADTXN-T",
                body = "Unread Txn alert Rs 999",
                timestampMillis = 1_700_700_010_000L,
                category = SmsCategory.TRANSACTIONAL,
                isRead = false
            )
        )
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 8002L,
                threadKey = "VM-READTXN-T",
                body = "Read Txn alert Rs 100",
                timestampMillis = 1_700_700_005_000L,
                category = SmsCategory.TRANSACTIONAL,
                isRead = true
            )
        )

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("inbox_app_title").fetchSemanticsNodes().isNotEmpty()
                }

                // Verify FLAG_SECURE is 0
                scenario.onActivity { activity ->
                    assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                }

                // Verify top bar, FAB, and zero region/auto-delete bars on real MainActivity
                val expectedVersion = formatInboxAppVersion(BuildConfig.VERSION_NAME)
                val expectedTitle = if (expectedVersion.isEmpty()) "MySms" else "MySms ($expectedVersion)"
                assertEquals(expectedTitle, fetchTextLayoutResult("inbox_app_title").layoutInput.text.text)
                composeTestRule.onAllNodesWithTag("inbox_region_badge").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("inbox_auto_delete_bar").assertCountEquals(0)
                composeTestRule.onAllNodesWithText("New Message").assertCountEquals(0)

                // Click shortened Txn tab and verify Show unread toggle filters read vs unread
                composeTestRule.onNodeWithTag("tab_transactional").performScrollTo().performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-UNREADTXN-T").fetchSemanticsNodes().isNotEmpty()
                }

                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onNodeWithTag("thread_row_VM-UNREADTXN-T").assertIsDisplayed()
                composeTestRule.onAllNodesWithTag("thread_row_VM-READTXN-T").assertCountEquals(0)

                // The switch writes the encrypted settings and the list re-queries off the main thread, so wait for
                // the rows rather than asserting on the very next frame.
                composeTestRule.onNodeWithTag("category_unread_only_switch").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-READTXN-T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
                composeTestRule.onNodeWithTag("thread_row_VM-UNREADTXN-T").assertIsDisplayed()
                composeTestRule.onNodeWithTag("thread_row_VM-READTXN-T").assertIsDisplayed()

                composeTestRule.onNodeWithTag("category_unread_only_switch").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-READTXN-T").fetchSemanticsNodes().isEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onAllNodesWithTag("thread_row_VM-READTXN-T").assertCountEquals(0)
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }
    }

    private fun withHostActivity(block: (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            try {
                block(host)
            } finally {
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
            }
        }
    }

    private suspend fun withHostActivitySuspend(block: suspend (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            try {
                block(host)
            } finally {
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
            }
        }
    }

    private fun collectSubtreeNodes(root: SemanticsNode): List<SemanticsNode> {
        val result = mutableListOf(root)
        root.children.forEach { child -> result.addAll(collectSubtreeNodes(child)) }
        return result
    }

    private fun wcagContrastRatio(a: Color, b: Color): Float {
        val l1 = maxOf(a.luminance(), b.luminance())
        val l2 = minOf(a.luminance(), b.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    private fun fetchTextLayoutResult(testTag: String, useUnmergedTree: Boolean = false): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        composeTestRule
            .onNodeWithTag(testTag, useUnmergedTree = useUnmergedTree)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                action(results)
            }
        assertTrue("Expected TextLayoutResult for tag=$testTag", results.isNotEmpty())
        return results.first()
    }

    private val DpRect.widthDp: Dp
        get() = right - left

    private val DpRect.heightDp: Dp
        get() = bottom - top

    private fun assertWithinViewport(
        tag: String,
        maxWidth: Dp,
        maxHeight: Dp,
        useUnmergedTree: Boolean = false
    ): DpRect {
        val node = composeTestRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$tag width <= 0 (${bounds.widthDp})", bounds.widthDp > 0.dp)
        assertTrue("$tag height <= 0 (${bounds.heightDp})", bounds.heightDp > 0.dp)
        assertTrue("$tag left clipped (${bounds.left})", bounds.left >= (-1).dp)
        assertTrue("$tag right clipped (${bounds.right} > $maxWidth)", bounds.right <= maxWidth + 1.dp)
        assertTrue("$tag top clipped (${bounds.top})", bounds.top >= (-1).dp)
        assertTrue("$tag bottom clipped (${bounds.bottom} > $maxHeight)", bounds.bottom <= maxHeight + 1.dp)
        return bounds
    }

    private fun assertWithinContainer(
        tag: String,
        containerTag: String,
        useUnmergedTree: Boolean = false
    ): DpRect {
        val container = composeTestRule.onNodeWithTag(containerTag).getUnclippedBoundsInRoot()
        val node = composeTestRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree)
        node.assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue("$tag width <= 0 (${bounds.widthDp})", bounds.widthDp > 0.dp)
        assertTrue("$tag height <= 0 (${bounds.heightDp})", bounds.heightDp > 0.dp)
        assertTrue("$tag left clipped (${bounds.left} < ${container.left})", bounds.left >= container.left - 1.dp)
        assertTrue("$tag right clipped (${bounds.right} > ${container.right})", bounds.right <= container.right + 1.dp)
        assertTrue("$tag top clipped (${bounds.top} < ${container.top})", bounds.top >= container.top - 1.dp)
        assertTrue("$tag bottom clipped (${bounds.bottom} > ${container.bottom})", bounds.bottom <= container.bottom + 1.dp)
        return bounds
    }

    private fun assertHorizontallyOrdered(
        leftTag: String,
        rightTag: String,
        useUnmergedTree: Boolean = false
    ) {
        val leftBounds = composeTestRule.onNodeWithTag(leftTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        val rightBounds = composeTestRule.onNodeWithTag(rightTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        assertTrue(
            "$leftTag (right=${leftBounds.right}) overlaps $rightTag (left=${rightBounds.left})",
            leftBounds.right <= rightBounds.left + 1.dp
        )
    }

    private fun assertVerticallyOrdered(
        topTag: String,
        bottomTag: String,
        useUnmergedTree: Boolean = false
    ) {
        val topBounds = composeTestRule.onNodeWithTag(topTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        val bottomBounds = composeTestRule.onNodeWithTag(bottomTag, useUnmergedTree = useUnmergedTree).getUnclippedBoundsInRoot()
        assertTrue(
            "$topTag (bottom=${topBounds.bottom}) overlaps $bottomTag (top=${bottomBounds.top})",
            topBounds.bottom <= bottomBounds.top + 1.dp
        )
    }

    private fun grantDefaultSmsRole() {
        ShadowRoleManager.addRoleHolder(
            RoleManager.ROLE_SMS,
            context.packageName,
            Process.myUserHandle()
        )
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {
                isAccessible = true
            }
            val cache = field.get(null) as? MutableMap<*, *>
            if (cache != null) {
                synchronized(cache) {
                    cache.clear()
                }
            }
        }
    }

    private fun buildSeededMessage(
        systemSmsId: Long?,
        threadKey: String,
        body: String,
        timestampMillis: Long,
        category: SmsCategory,
        isIncoming: Boolean = true,
        isRead: Boolean = false,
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
            isIncoming = isIncoming,
            isRead = isRead,
            isArchived = isArchived,
            category = category,
            extractedOtp = extractedOtp,
            confidenceScore = 0.99f,
            classificationSource = "TEST",
            transportType = "SMS",
            systemMmsId = null,
            mmsSubject = null,
            isHiddenReaction = false
        )
    }

    private suspend fun waitForCondition(
        timeoutMillis: Long = 15_000L,
        predicate: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not satisfied within ${timeoutMillis}ms", predicate())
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

    private class FakeSmsContentProvider : ContentProvider() {
        data class SmsRow(
            val id: Long,
            val address: String,
            val body: String,
            val dateMillis: Long,
            val type: Int,
            @Volatile var read: Int
        )

        private val nextId = AtomicLong(10_000L)
        private val rows = ConcurrentHashMap<Long, SmsRow>()

        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val c = MatrixCursor(
                arrayOf(
                    Telephony.Sms._ID,
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE,
                    Telephony.Sms.READ
                )
            )
            rows.values.sortedByDescending { it.dateMillis }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.address, it.body, it.dateMillis, it.type, it.read))
            }
            return c
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val v = values ?: ContentValues()
            val id = nextId.incrementAndGet()
            rows[id] = SmsRow(
                id = id,
                address = v.getAsString(Telephony.Sms.ADDRESS).orEmpty(),
                body = v.getAsString(Telephony.Sms.BODY).orEmpty(),
                dateMillis = v.getAsLong(Telephony.Sms.DATE) ?: 0L,
                type = v.getAsInteger(Telephony.Sms.TYPE) ?: Telephony.Sms.MESSAGE_TYPE_INBOX,
                read = v.getAsInteger(Telephony.Sms.READ) ?: 0
            )
            return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        fun clear() = Unit
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(
            arrayOf(
                Telephony.Mms._ID,
                Telephony.Mms.THREAD_ID,
                Telephony.Mms.DATE,
                Telephony.Mms.MESSAGE_BOX,
                Telephony.Mms.READ,
                Telephony.Mms.SUBJECT,
                Telephony.Mms.CREATOR
            )
        )

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        @Volatile
        private var contacts: List<Pair<String, String>> = emptyList()

        override fun onCreate(): Boolean = true
        fun setContacts(newContacts: List<Pair<String, String>>) {
            contacts = newContacts.toList()
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val c = MatrixCursor(
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
            )
            contacts.forEach { (name, number) -> c.addRow(arrayOf(name, number)) }
            return c
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    companion object {
        private const val HOUR_MILLIS = 3_600_000L
        private const val DAY_MILLIS = 86_400_000L
        private val PRESET_DAYS = listOf(0, 1, 3, 7, 15, 30, 90)
        private val PRESET_LABELS = listOf(
            0 to "Off",
            1 to "1 day",
            3 to "3 days",
            7 to "7 days",
            15 to "15 days",
            30 to "30 days",
            90 to "90 days"
        )
    }
}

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
import android.os.Handler
import android.os.Looper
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
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.example.ui.theme.MyApplicationTheme
import com.example.ui.theme.TraiSmsTheme
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ShowUnreadToggleComprehensiveRobolectricTest {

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
        app.container.contactCache.warmCache(forceRefresh = true)
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings {
            AppSettings(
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
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true,
                categoryShowUnreadOnly = emptyMap(),
                smsFontSize = SmsFontSize.DEFAULT,
                smsFontBold = false
            )
        }
    }

    @Test
    fun `single-tap filter row summary and switch repeatedly ON-OFF-ON-OFF and horizontal swipes never drop or double-toggle`(): Unit {
        val serviceThreads = listOf(
            buildThreadSummary(
                id = 101L,
                threadKey = "JX-HDFCBK-S",
                contactName = null,
                body = "HDFC card statement ready.",
                timestampMillis = 1_701_000_060_000L,
                category = SmsCategory.SERVICE,
                unreadCount = 1,
                messageCount = 2
            ),
            buildThreadSummary(
                id = 102L,
                threadKey = "AD-AXISBK-S",
                contactName = null,
                body = "Axis reward points credited.",
                timestampMillis = 1_701_000_050_000L,
                category = SmsCategory.SERVICE,
                unreadCount = 3,
                messageCount = 4
            ),
            buildThreadSummary(
                id = 103L,
                threadKey = "JM-JIOINF-S",
                contactName = null,
                body = "JioFiber invoice paid.",
                timestampMillis = 1_701_000_030_000L,
                category = SmsCategory.SERVICE,
                unreadCount = 0,
                messageCount = 2
            ),
            buildThreadSummary(
                id = 104L,
                threadKey = "JK-AXISBK-S",
                contactName = null,
                body = "Axis statement archived read.",
                timestampMillis = 1_701_000_020_000L,
                category = SmsCategory.SERVICE,
                unreadCount = 0,
                messageCount = 2
            )
        )
        val counts = mapOf(
            SmsCategory.SERVICE to CategoryUnreadCount(
                category = SmsCategory.SERVICE,
                unreadCount = 4,
                totalCount = 10
            )
        )

        withHostActivity { host ->
            var showUnread by mutableStateOf(true)
            val recordedToggles = mutableListOf<Pair<SmsCategory, Boolean>>()

            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.SERVICE,
                            threads = if (showUnread) serviceThreads.filter { it.unreadCount > 0 } else serviceThreads,
                            categoryCounts = counts,
                            totalMessageCount = 10,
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
                            showUnreadOnly = showUnread,
                            onToggleCategoryUnreadOnly = { cat, enabled ->
                                recordedToggles.add(cat to enabled)
                                showUnread = enabled
                            }
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()

            // Verify Role.Switch semantics on the clickable Row inside category_unread_filter_bar
            val rowNode = composeTestRule.onNodeWithTag("category_unread_filter_bar")
                .onChild()
                .fetchSemanticsNode()
            assertEquals(Role.Switch, rowNode.config.getOrNull(SemanticsProperties.Role))

            // Initial ON state
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
            composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                .onChild()
                .assertTextContains("ON")
            composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                .assertTextContains("Unread only (4)")
            composeTestRule.onNodeWithTag("thread_row_JX-HDFCBK-S").assertIsDisplayed()
            composeTestRule.onAllNodesWithTag("thread_row_JM-JIOINF-S").assertCountEquals(0)

            // 1. Tap left area of filter bar -> OFF (1st toggle)
            composeTestRule.onNodeWithTag("category_unread_filter_bar")
                .performTouchInput { click(Offset(width * 0.25f, centerY)) }
            composeTestRule.waitForIdle()
            assertEquals(listOf(SmsCategory.SERVICE to false), recordedToggles)
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
            composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                .onChild()
                .assertTextContains("OFF")
            composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                .assertTextContains("All (10)")
            composeTestRule.onNodeWithTag("thread_row_JM-JIOINF-S").assertIsDisplayed()
            composeTestRule.onNodeWithTag("thread_row_JK-AXISBK-S").assertIsDisplayed()

            // 2. Tap summary label area -> ON (2nd toggle)
            composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                .performTouchInput { click() }
            composeTestRule.waitForIdle()
            assertEquals(2, recordedToggles.size)
            assertEquals(SmsCategory.SERVICE to true, recordedToggles.last())
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
            composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                .onChild()
                .assertTextContains("ON")
            composeTestRule.onAllNodesWithTag("thread_row_JM-JIOINF-S").assertCountEquals(0)

            // 3-6. Repeatedly tap Switch ON -> OFF -> ON -> OFF -> ON (toggles 3, 4, 5, 6)
            val expectedStates = listOf(false, true, false, true)
            expectedStates.forEachIndexed { idx, expected ->
                composeTestRule.onNodeWithTag("category_unread_only_switch").performClick()
                composeTestRule.waitForIdle()
                assertEquals(3 + idx, recordedToggles.size)
                assertEquals(SmsCategory.SERVICE to expected, recordedToggles.last())
                if (expected) {
                    composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                    composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                        .onChild()
                        .assertTextContains("ON")
                    composeTestRule.onAllNodesWithTag("thread_row_JM-JIOINF-S").assertCountEquals(0)
                } else {
                    composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
                    composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                        .onChild()
                        .assertTextContains("OFF")
                    composeTestRule.onNodeWithTag("thread_row_JM-JIOINF-S").assertIsDisplayed()
                }
            }

            // 7. Horizontal swipeLeft() when ON -> single toggle OFF
            composeTestRule.onNodeWithTag("category_unread_only_switch").performTouchInput { swipeLeft() }
            composeTestRule.waitForIdle()
            assertEquals(7, recordedToggles.size)
            assertEquals(SmsCategory.SERVICE to false, recordedToggles.last())
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
            composeTestRule.onNodeWithTag("thread_row_JM-JIOINF-S").assertIsDisplayed()

            // Idempotent second swipeLeft() while OFF -> zero extra toggles
            composeTestRule.onNodeWithTag("category_unread_only_switch").performTouchInput { swipeLeft() }
            composeTestRule.waitForIdle()
            assertEquals(7, recordedToggles.size)
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()

            // 8. Horizontal swipeRight() when OFF -> single toggle ON
            composeTestRule.onNodeWithTag("category_unread_only_switch").performTouchInput { swipeRight() }
            composeTestRule.waitForIdle()
            assertEquals(8, recordedToggles.size)
            assertEquals(SmsCategory.SERVICE to true, recordedToggles.last())
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
            composeTestRule.onAllNodesWithTag("thread_row_JM-JIOINF-S").assertCountEquals(0)

            // Idempotent second swipeRight() + off-bounds vertical swipe on Switch while ON -> zero extra toggles
            composeTestRule.onNodeWithTag("category_unread_only_switch").performTouchInput { swipeRight() }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("category_unread_only_switch").performTouchInput {
                swipe(start = center, end = Offset(centerX, centerY - 250f))
            }
            composeTestRule.waitForIdle()
            assertEquals(8, recordedToggles.size)
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()

            // 9. Tapping clickable Row directly via semantics performClick() -> OFF -> ON
            composeTestRule.onNodeWithTag("category_unread_filter_bar").onChild().performClick()
            composeTestRule.waitForIdle()
            assertEquals(9, recordedToggles.size)
            assertEquals(SmsCategory.SERVICE to false, recordedToggles.last())
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()

            composeTestRule.onNodeWithTag("category_unread_filter_bar").onChild().performClick()
            composeTestRule.waitForIdle()
            assertEquals(10, recordedToggles.size)
            assertEquals(SmsCategory.SERVICE to true, recordedToggles.last())
            composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
        }
    }

    @Test
    fun `zero read-thread leakage across outgoing unread archived hidden reactions mixed threads markThreadRead markAllRead and sync guard`(): Unit = runBlocking {
        grantDefaultSmsRole()
        val smsDao = app.container.database.smsDao()
        val baseTime = 1_701_100_000_000L

        // 1. Outgoing message erroneously marked isRead = false, isIncoming = false -> MUST NOT appear in Show unread
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7101L,
                threadKey = "AX-OUTGOING-S",
                body = "Outgoing support reply with isRead=false",
                timestampMillis = baseTime + 9_000L,
                category = SmsCategory.SERVICE,
                isIncoming = false,
                isRead = false
            )
        )
        // 2. Archived unread incoming message -> MUST NOT appear in active unread or active all
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7102L,
                threadKey = "AX-ARCHIVED-S",
                body = "Archived unread service alert",
                timestampMillis = baseTime + 8_000L,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                isRead = false,
                isArchived = true
            )
        )
        // 3. Thread with a read normal message + an unread hidden reaction -> MUST NOT leak into Show unread
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7103L,
                threadKey = "AX-REACTED-S",
                body = "Order shipped via courier",
                timestampMillis = baseTime + 2_000L,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                isRead = true,
                isHiddenReaction = false
            )
        )
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7104L,
                threadKey = "AX-REACTED-S",
                body = "Liked \"Order shipped via courier\"",
                timestampMillis = baseTime + 7_000L,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                isRead = false,
                isHiddenReaction = true
            )
        )
        // 4. Mixed read + unread + outgoing inside single thread JX-HDFCBK-S -> visible while unreadCount > 0
        smsProvider.seedExistingMessage(7105L, "JX-HDFCBK-S", "Older read notice", baseTime + 1_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 1)
        smsProvider.seedExistingMessage(7106L, "JX-HDFCBK-S", "New unread alert", baseTime + 5_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7105L,
                threadKey = "JX-HDFCBK-S",
                body = "Older read notice",
                timestampMillis = baseTime + 1_000L,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                isRead = true
            )
        )
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7106L,
                threadKey = "JX-HDFCBK-S",
                body = "New unread alert",
                timestampMillis = baseTime + 5_000L,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                isRead = false
            )
        )
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7107L,
                threadKey = "JX-HDFCBK-S",
                body = "User reply sent",
                timestampMillis = baseTime + 6_000L,
                category = SmsCategory.SERVICE,
                isIncoming = false,
                isRead = true
            )
        )
        // 5. Second unread SERVICE thread AD-AXISBK-S
        smsProvider.seedExistingMessage(7108L, "AD-AXISBK-S", "Axis unread update", baseTime + 4_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, 0)
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7108L,
                threadKey = "AD-AXISBK-S",
                body = "Axis unread update",
                timestampMillis = baseTime + 4_000L,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                isRead = false
            )
        )
        // 6. PERSONAL unread + read threads (must stay isolated during SERVICE markAllReadInCategory)
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7109L,
                threadKey = "+919811112222",
                body = "Personal unread ping",
                timestampMillis = baseTime + 4_500L,
                category = SmsCategory.PERSONAL,
                isIncoming = true,
                isRead = false
            )
        )
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7110L,
                threadKey = "+919833334444",
                body = "Personal read ping",
                timestampMillis = baseTime + 3_500L,
                category = SmsCategory.PERSONAL,
                isIncoming = true,
                isRead = true
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val sub1 = launch(Dispatchers.Unconfined) { viewModel.activeThreads.collect {} }
        val sub2 = launch(Dispatchers.Unconfined) { viewModel.currentCategoryUnreadOnly.collect {} }
        val sub3 = launch(Dispatchers.Unconfined) { viewModel.categoryCounts.collect {} }

        try {
            viewModel.selectCategory(SmsCategory.SERVICE)
            waitForCondition {
                viewModel.currentCategoryUnreadOnly.value &&
                    viewModel.activeThreads.value.map { it.threadKey } == listOf("JX-HDFCBK-S", "AD-AXISBK-S") &&
                    viewModel.categoryCounts.value[SmsCategory.SERVICE]?.unreadCount == 2 &&
                    viewModel.categoryCounts.value[SmsCategory.SERVICE]?.totalCount == 6
            }

            withHostActivitySuspend { host ->
                host.setContent {
                    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    val totalCount by viewModel.totalMessageCount.collectAsStateWithLifecycle()
                    val showUnreadOnly by viewModel.currentCategoryUnreadOnly.collectAsStateWithLifecycle()

                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                            MessagesScreen(
                                selectedCategory = selectedCategory,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = totalCount,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                activeRegionBadge = "IN • Network (IN)",
                                syncProgress = SyncProgressState(),
                                isDefaultSmsApp = true,
                                showSetupBanner = false,
                                showEmulatorDemoBanner = false,
                                systemSmsHelper = systemSmsHelper,
                                onSelectCategory = viewModel::selectCategory,
                                onSearchQueryChange = {},
                                onOpenThread = {},
                                onOpenCompose = {},
                                onOpenOnboardingGuide = {},
                                onDismissSetupBanner = {},
                                onArchiveThread = viewModel::setThreadArchived,
                                onDeleteThread = viewModel::deleteThread,
                                onAssignSenderCategory = viewModel::assignSenderCategory,
                                onDeleteAllInCurrentTab = viewModel::deleteAllInCategory,
                                onRequestCountInCurrentTab = viewModel::countActiveMessagesInCategory,
                                onDeleteAllInApp = viewModel::deleteAllMessagesInApp,
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = showUnreadOnly,
                                onToggleCategoryUnreadOnly = viewModel::updateCategoryUnreadOnly,
                                onMarkAllReadInCurrentTab = viewModel::markAllReadInCategory
                            )
                        }
                    }
                }

                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithTag("thread_row_JX-HDFCBK-S").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_AD-AXISBK-S").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("Unread only (2)")
                // Outgoing unread-flagged, archived unread, and hidden-reaction unread never appear
                composeTestRule.onAllNodesWithTag("thread_row_AX-OUTGOING-S").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("thread_row_AX-ARCHIVED-S").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("thread_row_AX-REACTED-S").assertCountEquals(0)

                // Footer button accurately shows because totalInTab (6) > displayedThreads.sumOf { it.messageCount } (3 + 1 = 4)
                composeTestRule.onNodeWithTag("show_read_threads_footer_button").assertIsDisplayed()

                // markThreadRead removes mixed thread JX-HDFCBK-S immediately while AD-AXISBK-S remains
                viewModel.markThreadRead("JX-HDFCBK-S")
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithTag("thread_row_JX-HDFCBK-S").fetchSemanticsNodes().isEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_AD-AXISBK-S").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("Unread only (1)")

                // markAllReadInCategory clears remaining AD-AXISBK-S immediately and exposes empty_unread_show_all_button
                viewModel.markAllReadInCategory(SmsCategory.SERVICE)
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithTag("thread_row_AD-AXISBK-S").fetchSemanticsNodes().isEmpty() &&
                        composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("Unread only (0)")
                composeTestRule.onNodeWithTag("empty_unread_show_all_button").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithTag("thread_row_JX-HDFCBK-S").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_AX-OUTGOING-S").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_AX-REACTED-S").fetchSemanticsNodes().isNotEmpty()
                }
                // Archived unread remains strictly isolated even when Show unread is OFF
                composeTestRule.onAllNodesWithTag("thread_row_AX-ARCHIVED-S").assertCountEquals(0)
            }

            waitForCondition {
                !app.container.settingsStore.getSettingsSnapshot().isCategoryUnreadOnly(SmsCategory.SERVICE)
            }

            // PERSONAL unread remains untouched by SERVICE markAllReadInCategory
            viewModel.selectCategory(SmsCategory.PERSONAL)
            waitForCondition {
                viewModel.currentCategoryUnreadOnly.value &&
                    viewModel.activeThreads.value.map { it.threadKey } == listOf("+919811112222")
            }

            // Verify SmsRepository.syncDeviceSmsInChunks() skips DataStore write when isPostInitialDeltaSync == true
            val emissionsAfterSeed = CopyOnWriteArrayList<AppSettings>()
            val settingsObserver = launch(Dispatchers.Unconfined) {
                app.container.settingsStore.settingsFlow.collect { emissionsAfterSeed.add(it) }
            }
            try {
                waitForCondition { emissionsAfterSeed.isNotEmpty() }
                val countBeforeSync = emissionsAfterSeed.size
                app.container.smsRepository.syncDeviceSmsInChunks()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(
                    "Post-initial sync must not rewrite DataStore or emit redundant settingsFlow events",
                    countBeforeSync,
                    emissionsAfterSeed.size
                )
                assertFalse(app.container.settingsStore.getSettingsSnapshot().isCategoryUnreadOnly(SmsCategory.SERVICE))
                assertTrue(app.container.settingsStore.getSettingsSnapshot().isCategoryUnreadOnly(SmsCategory.PERSONAL))
            } finally {
                settingsObserver.cancel()
            }
        } finally {
            sub1.cancel()
            sub2.cancel()
            sub3.cancel()
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `defensive filtering blocks stale read or wrong-category rows and footer button uses sumOf messageCount`(): Unit {
        val multiMsgUnread = buildThreadSummary(
            id = 201L,
            threadKey = "AD-AXISBK-S",
            contactName = null,
            body = "Axis Bank multi-message unread thread",
            timestampMillis = 1_701_200_050_000L,
            category = SmsCategory.SERVICE,
            unreadCount = 2,
            messageCount = 4
        )
        val staleReadInService = buildThreadSummary(
            id = 202L,
            threadKey = "JM-JIOINF-S",
            contactName = null,
            body = "Stale read service thread",
            timestampMillis = 1_701_200_030_000L,
            category = SmsCategory.SERVICE,
            unreadCount = 0,
            messageCount = 2
        )
        val wrongCategoryUnread = buildThreadSummary(
            id = 203L,
            threadKey = "VM-HDFCBK-T",
            contactName = null,
            body = "Wrong category transactional thread",
            timestampMillis = 1_701_200_040_000L,
            category = SmsCategory.TRANSACTIONAL,
            unreadCount = 1,
            messageCount = 1
        )

        withHostActivity { host ->
            var showUnread by mutableStateOf(true)
            var totalInService by mutableIntStateOf(4)

            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.SERVICE,
                            threads = listOf(multiMsgUnread, staleReadInService, wrongCategoryUnread),
                            categoryCounts = mapOf(
                                SmsCategory.SERVICE to CategoryUnreadCount(
                                    category = SmsCategory.SERVICE,
                                    unreadCount = 2,
                                    totalCount = totalInService
                                )
                            ),
                            totalMessageCount = totalInService,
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
                            showUnreadOnly = showUnread,
                            onToggleCategoryUnreadOnly = { _, enabled -> showUnread = enabled }
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()

            // Defensive filter removes staleReadInService and wrongCategoryUnread
            composeTestRule.onNodeWithTag("thread_row_AD-AXISBK-S").assertIsDisplayed()
            composeTestRule.onAllNodesWithTag("thread_row_JM-JIOINF-S").assertCountEquals(0)
            composeTestRule.onAllNodesWithTag("thread_row_VM-HDFCBK-T").assertCountEquals(0)
            // totalInTab (4) == displayedThreads.sumOf { it.messageCount } (4) -> footer MUST NOT appear (even though 4 > threads.size)
            composeTestRule.onAllNodesWithTag("show_read_threads_footer_button").assertCountEquals(0)

            // When hidden read messages exist (totalInTab = 6 > 4), footer appears and turns Show unread OFF
            composeTestRule.runOnIdle { totalInService = 6 }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("show_read_threads_footer_button")
                .assertIsDisplayed()
                .performClick()
            composeTestRule.waitForIdle()
            assertFalse(showUnread)
            composeTestRule.onNodeWithTag("thread_row_JM-JIOINF-S").assertIsDisplayed()
            composeTestRule.onAllNodesWithTag("thread_row_VM-HDFCBK-T").assertCountEquals(0)
        }
    }

    @Test
    fun `empty_unread_show_all_button shows all read threads when totalInTab gt 0 and toggling back ON restores empty unread state`(): Unit = runBlocking {
        val smsDao = app.container.database.smsDao()
        val baseTime = 1_701_300_000_000L

        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7201L,
                threadKey = "GOV-TAX-G",
                body = "Income Tax filing acknowledgment",
                timestampMillis = baseTime + 2_000L,
                category = SmsCategory.GOVERNMENT,
                isIncoming = true,
                isRead = true
            )
        )
        smsDao.insertMessage(
            buildSeededMessage(
                systemSmsId = 7202L,
                threadKey = "GOV-UIDAI-G",
                body = "Aadhaar update completed",
                timestampMillis = baseTime + 1_000L,
                category = SmsCategory.GOVERNMENT,
                isIncoming = true,
                isRead = true
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            viewModel.selectCategory(SmsCategory.GOVERNMENT)

            withHostActivitySuspend { host ->
                host.setContent {
                    val selectedCategory by viewModel.selectedCategory.collectAsStateWithLifecycle()
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    val totalCount by viewModel.totalMessageCount.collectAsStateWithLifecycle()
                    val showUnreadOnly by viewModel.currentCategoryUnreadOnly.collectAsStateWithLifecycle()

                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                            MessagesScreen(
                                selectedCategory = selectedCategory,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = totalCount,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                activeRegionBadge = "IN • Network (IN)",
                                syncProgress = SyncProgressState(),
                                isDefaultSmsApp = true,
                                showSetupBanner = false,
                                showEmulatorDemoBanner = false,
                                systemSmsHelper = systemSmsHelper,
                                onSelectCategory = viewModel::selectCategory,
                                onSearchQueryChange = {},
                                onOpenThread = {},
                                onOpenCompose = {},
                                onOpenOnboardingGuide = {},
                                onDismissSetupBanner = {},
                                onArchiveThread = viewModel::setThreadArchived,
                                onDeleteThread = viewModel::deleteThread,
                                onAssignSenderCategory = viewModel::assignSenderCategory,
                                onDeleteAllInCurrentTab = viewModel::deleteAllInCategory,
                                onRequestCountInCurrentTab = viewModel::countActiveMessagesInCategory,
                                onDeleteAllInApp = viewModel::deleteAllMessagesInApp,
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = showUnreadOnly,
                                onToggleCategoryUnreadOnly = viewModel::updateCategoryUnreadOnly
                            )
                        }
                    }
                }

                // 1. GOVERNMENT has totalInTab = 2, unreadInTab = 0 -> empty_unread_show_all_button is shown
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    viewModel.categoryCounts.value[SmsCategory.GOVERNMENT]?.totalCount == 2 &&
                        composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("messages_empty_state").assertIsDisplayed()
                composeTestRule.onNodeWithText("No unread Govt messages").assertIsDisplayed()
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                    .onChild()
                    .assertTextContains("ON")
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("Unread only (0)")

                // 2. Empty category OTHER (totalInTab = 0, unreadInTab = 0) does NOT render empty_unread_show_all_button
                viewModel.selectCategory(SmsCategory.OTHER)
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithText("No unread Othr messages").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").assertCountEquals(0)

                // 3. Return to GOVERNMENT and click empty_unread_show_all_button -> OFF, reveals read threads
                viewModel.selectCategory(SmsCategory.GOVERNMENT)
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("empty_unread_show_all_button").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    !viewModel.currentCategoryUnreadOnly.value &&
                        composeTestRule.onAllNodesWithTag("thread_row_GOV-TAX-G").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_GOV-UIDAI-G").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                    .onChild()
                    .assertTextContains("OFF")
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("All (2)")
                composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").assertCountEquals(0)

                // 4. Toggle back ON -> returns cleanly to empty unread state with empty_unread_show_all_button
                composeTestRule.onNodeWithTag("category_unread_only_switch").performClick()
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    viewModel.currentCategoryUnreadOnly.value &&
                        composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                    .onChild()
                    .assertTextContains("ON")
                composeTestRule.onAllNodesWithTag("thread_row_GOV-TAX-G").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("thread_row_GOV-UIDAI-G").assertCountEquals(0)
                waitForCondition {
                    app.container.settingsStore.getSettingsSnapshot().isCategoryUnreadOnly(SmsCategory.GOVERNMENT)
                }
            }
        } finally {
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `all 8 TRAI categories persist independently across rapid tab switching with rememberUpdatedState and cold reload`(): Unit = runBlocking {
        val allCategories = SmsCategory.orderedTabs
        assertEquals(8, allCategories.size)
        assertEquals(
            setOf(
                SmsCategory.PERSONAL,
                SmsCategory.TRANSACTIONAL,
                SmsCategory.SERVICE,
                SmsCategory.OTP,
                SmsCategory.PROMOTIONAL,
                SmsCategory.GOVERNMENT,
                SmsCategory.UNKNOWN,
                SmsCategory.OTHER
            ),
            allCategories.toSet()
        )

        // Part 1: Compose UI + rememberUpdatedState isolation across rapid tab switches (including RCS transportType threads)
        val uiThreadsByCategory = allCategories.associateWith { cat ->
            val transport = if (cat == SmsCategory.SERVICE || cat == SmsCategory.PERSONAL) "RCS" else "SMS"
            listOf(
                buildThreadSummary(
                    id = 8000L + cat.ordinal * 2L,
                    threadKey = "UNREAD-${cat.name}",
                    contactName = null,
                    body = "Unread ${cat.title} message",
                    timestampMillis = 1_701_400_050_000L + cat.ordinal,
                    category = cat,
                    unreadCount = 1,
                    messageCount = 1,
                    transportType = transport
                ),
                buildThreadSummary(
                    id = 8001L + cat.ordinal * 2L,
                    threadKey = "READ-${cat.name}",
                    contactName = null,
                    body = "Read ${cat.title} message",
                    timestampMillis = 1_701_400_010_000L + cat.ordinal,
                    category = cat,
                    unreadCount = 0,
                    messageCount = 1,
                    transportType = transport
                )
            )
        }
        val uiCounts = allCategories.associateWith { cat ->
            CategoryUnreadCount(category = cat, unreadCount = 1, totalCount = 2)
        }

        withHostActivity { host ->
            var selectedCat by mutableStateOf(SmsCategory.PERSONAL)
            var showUnreadMap by mutableStateOf(allCategories.associateWith { true })
            val uiCallbackLog = mutableListOf<Pair<SmsCategory, Boolean>>()

            host.setContent {
                val activeShowUnread = showUnreadMap.getValue(selectedCat)
                val activeList = uiThreadsByCategory.getValue(selectedCat)
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 914.dp)) {
                        MessagesScreen(
                            selectedCategory = selectedCat,
                            threads = if (activeShowUnread) activeList.filter { it.unreadCount > 0 } else activeList,
                            categoryCounts = uiCounts,
                            totalMessageCount = 16,
                            searchQuery = "",
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            activeRegionBadge = "IN • Network (IN)",
                            syncProgress = SyncProgressState(),
                            isDefaultSmsApp = true,
                            showSetupBanner = false,
                            showEmulatorDemoBanner = false,
                            systemSmsHelper = systemSmsHelper,
                            onSelectCategory = { selectedCat = it },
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
                            showUnreadOnly = activeShowUnread,
                            onToggleCategoryUnreadOnly = { cat, enabled ->
                                uiCallbackLog.add(cat to enabled)
                                showUnreadMap = showUnreadMap + (cat to enabled)
                            }
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()

            // Rapid tab switching sequence without recreating MessagesScreen: PERSONAL -> SERVICE -> TRANSACTIONAL -> OTP -> UNKNOWN
            listOf(
                SmsCategory.SERVICE,
                SmsCategory.TRANSACTIONAL,
                SmsCategory.OTP,
                SmsCategory.UNKNOWN
            ).forEach { nextCat ->
                composeTestRule.runOnIdle { selectedCat = nextCat }
            }
            composeTestRule.waitForIdle()

            // Tap filter bar on UNKNOWN -> callback MUST target UNKNOWN, never PERSONAL or earlier tabs
            composeTestRule.onNodeWithTag("category_unread_filter_bar")
                .performTouchInput { click(Offset(width * 0.25f, centerY)) }
            composeTestRule.waitForIdle()
            assertEquals(listOf(SmsCategory.UNKNOWN to false), uiCallbackLog)
            assertFalse(showUnreadMap.getValue(SmsCategory.UNKNOWN))
            assertTrue(showUnreadMap.getValue(SmsCategory.PERSONAL))

            // Rapidly jump UNKNOWN -> SERVICE -> TRANSACTIONAL -> OTP -> SERVICE and swipeLeft Switch -> targets SERVICE
            composeTestRule.runOnIdle {
                selectedCat = SmsCategory.SERVICE
                selectedCat = SmsCategory.TRANSACTIONAL
                selectedCat = SmsCategory.OTP
                selectedCat = SmsCategory.SERVICE
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("category_unread_only_switch").performTouchInput { swipeLeft() }
            composeTestRule.waitForIdle()
            assertEquals(SmsCategory.SERVICE to false, uiCallbackLog.last())

            // Switch to PERSONAL and click footer button -> targets PERSONAL only
            composeTestRule.runOnIdle { selectedCat = SmsCategory.PERSONAL }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("show_read_threads_footer_button").performClick()
            composeTestRule.waitForIdle()
            assertEquals(SmsCategory.PERSONAL to false, uiCallbackLog.last())

            // Verify alternating state across all 8 tabs: PERSONAL=false, TRANSACTIONAL=true, SERVICE=false, OTP=true,
            // PROMOTIONAL=false, GOVERNMENT=true, UNKNOWN=false, OTHER=true
            composeTestRule.runOnIdle { selectedCat = SmsCategory.PROMOTIONAL }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("category_unread_only_switch").performClick()
            composeTestRule.waitForIdle()
            assertEquals(SmsCategory.PROMOTIONAL to false, uiCallbackLog.last())

            val expectedUiStates = mapOf(
                SmsCategory.PERSONAL to false,
                SmsCategory.TRANSACTIONAL to true,
                SmsCategory.SERVICE to false,
                SmsCategory.OTP to true,
                SmsCategory.PROMOTIONAL to false,
                SmsCategory.GOVERNMENT to true,
                SmsCategory.UNKNOWN to false,
                SmsCategory.OTHER to true
            )
            allCategories.forEach { cat ->
                composeTestRule.runOnIdle { selectedCat = cat }
                composeTestRule.waitForIdle()
                val expected = expectedUiStates.getValue(cat)
                if (expected) {
                    composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                    composeTestRule.onNodeWithTag("thread_row_UNREAD-${cat.name}").assertIsDisplayed()
                    composeTestRule.onAllNodesWithTag("thread_row_READ-${cat.name}").assertCountEquals(0)
                } else {
                    composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
                    composeTestRule.onNodeWithTag("thread_row_UNREAD-${cat.name}").assertIsDisplayed()
                    composeTestRule.onNodeWithTag("thread_row_READ-${cat.name}").assertIsDisplayed()
                }
            }
        }

        // Part 2: MainViewModel + Room + EncryptedSettingsStore persistence & cold ViewModelStore reload across ALL 8 categories
        val smsDao = app.container.database.smsDao()
        val baseTime = 1_701_500_000_000L
        allCategories.forEachIndexed { idx, cat ->
            val transport = if (cat == SmsCategory.SERVICE || cat == SmsCategory.PERSONAL) "RCS" else "SMS"
            smsDao.insertMessage(
                buildSeededMessage(
                    systemSmsId = 8500L + idx * 2L,
                    threadKey = "VM-UNREAD-${cat.name}",
                    body = "Unread ${cat.name}",
                    timestampMillis = baseTime + 10_000L + idx,
                    category = cat,
                    isIncoming = true,
                    isRead = false,
                    transportType = transport
                )
            )
            smsDao.insertMessage(
                buildSeededMessage(
                    systemSmsId = 8501L + idx * 2L,
                    threadKey = "VM-READ-${cat.name}",
                    body = "Read ${cat.name}",
                    timestampMillis = baseTime + idx.toLong(),
                    category = cat,
                    isIncoming = true,
                    isRead = true,
                    transportType = transport
                )
            )
        }

        val desiredStates = mapOf(
            SmsCategory.PERSONAL to false,
            SmsCategory.TRANSACTIONAL to true,
            SmsCategory.SERVICE to false,
            SmsCategory.OTP to true,
            SmsCategory.PROMOTIONAL to false,
            SmsCategory.GOVERNMENT to true,
            SmsCategory.UNKNOWN to false,
            SmsCategory.OTHER to true
        )

        val vmStore1 = ViewModelStore()
        var vmStore2: ViewModelStore? = null
        try {
            val viewModel1 = ViewModelProvider(vmStore1, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
            val sub1 = launch(Dispatchers.Unconfined) { viewModel1.currentCategoryUnreadOnly.collect {} }
            val sub2 = launch(Dispatchers.Unconfined) { viewModel1.activeThreads.collect {} }
            try {
                // Rapidly select and toggle categories across all 8 tabs
                for (cat in listOf(
                    SmsCategory.PERSONAL,
                    SmsCategory.SERVICE,
                    SmsCategory.TRANSACTIONAL,
                    SmsCategory.OTP,
                    SmsCategory.UNKNOWN,
                    SmsCategory.PROMOTIONAL,
                    SmsCategory.GOVERNMENT,
                    SmsCategory.OTHER
                )) {
                    viewModel1.selectCategory(cat)
                    viewModel1.updateCategoryUnreadOnly(cat, desiredStates.getValue(cat))
                }

                waitForCondition {
                    val snap = app.container.settingsStore.getSettingsSnapshot()
                    allCategories.all { snap.isCategoryUnreadOnly(it) == desiredStates.getValue(it) }
                }
            } finally {
                sub1.cancel()
                sub2.cancel()
            }

            // Cold ViewModelStore reload verifies persisted per-category filter states across all 8 categories
            val store2 = ViewModelStore()
            vmStore2 = store2
            val viewModel2 = ViewModelProvider(store2, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
            val vm2Sub1 = launch(Dispatchers.Unconfined) { viewModel2.currentCategoryUnreadOnly.collect {} }
            val vm2Sub2 = launch(Dispatchers.Unconfined) { viewModel2.activeThreads.collect {} }
            try {
                waitForCondition { viewModel2.isSettingsReady.value }
                for (cat in allCategories) {
                    val expectedUnreadOnly = desiredStates.getValue(cat)
                    viewModel2.selectCategory(cat)
                    val expectedThreads = if (expectedUnreadOnly) {
                        listOf("VM-UNREAD-${cat.name}")
                    } else {
                        listOf("VM-UNREAD-${cat.name}", "VM-READ-${cat.name}")
                    }
                    waitForCondition {
                        viewModel2.currentCategoryUnreadOnly.value == expectedUnreadOnly &&
                            viewModel2.activeThreads.value.map { it.threadKey } == expectedThreads
                    }
                }
            } finally {
                vm2Sub1.cancel()
                vm2Sub2.cancel()
            }
        } finally {
            vmStore2?.clear()
            vmStore1.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w840dp-h900dp-xxhdpi")
    fun `compact 360dp phone and 840dp tablet viewports and dark theme render filter bar cleanly with zero INTERNET and zero FLAG_SECURE`(): Unit {
        val sampleThreads = listOf(
            buildThreadSummary(
                id = 301L,
                threadKey = "JX-HDFCBK-S",
                contactName = null,
                body = "HDFC Bank service message.",
                timestampMillis = 1_701_600_050_000L,
                category = SmsCategory.SERVICE,
                unreadCount = 2,
                messageCount = 3,
                transportType = "RCS"
            ),
            buildThreadSummary(
                id = 302L,
                threadKey = "JM-JIOINF-S",
                contactName = null,
                body = "JioFiber read billing notice.",
                timestampMillis = 1_701_600_010_000L,
                category = SmsCategory.SERVICE,
                unreadCount = 0,
                messageCount = 1
            )
        )
        val counts = mapOf(
            SmsCategory.SERVICE to CategoryUnreadCount(SmsCategory.SERVICE, unreadCount = 2, totalCount = 4)
        )

        data class ViewportThemeCase(
            val width: Dp,
            val height: Dp,
            val useDarkScheme: Boolean,
            val useCompatDarkTheme: Boolean
        )

        val cases = listOf(
            ViewportThemeCase(360.dp, 740.dp, useDarkScheme = false, useCompatDarkTheme = false),
            ViewportThemeCase(360.dp, 740.dp, useDarkScheme = true, useCompatDarkTheme = false),
            ViewportThemeCase(360.dp, 740.dp, useDarkScheme = false, useCompatDarkTheme = true),
            ViewportThemeCase(840.dp, 900.dp, useDarkScheme = false, useCompatDarkTheme = false),
            ViewportThemeCase(840.dp, 900.dp, useDarkScheme = true, useCompatDarkTheme = false),
            ViewportThemeCase(840.dp, 900.dp, useDarkScheme = false, useCompatDarkTheme = true)
        )

        withHostActivity { host ->
            var activeCase by mutableStateOf(cases.first())
            var showUnread by mutableStateOf(true)

            host.setContent {
                val screenContent: @Composable () -> Unit = {
                    Box(modifier = Modifier.size(width = activeCase.width, height = activeCase.height)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.SERVICE,
                            threads = if (showUnread) sampleThreads.filter { it.unreadCount > 0 } else sampleThreads,
                            categoryCounts = counts,
                            totalMessageCount = 4,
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
                            showUnreadOnly = showUnread,
                            onToggleCategoryUnreadOnly = { _, enabled -> showUnread = enabled }
                        )
                    }
                }
                when {
                    activeCase.useDarkScheme -> MaterialTheme(
                        colorScheme = darkColorScheme(),
                        content = screenContent
                    )
                    activeCase.useCompatDarkTheme -> MyApplicationTheme(
                        darkTheme = true,
                        content = screenContent
                    )
                    else -> TraiSmsTheme(
                        smsFontSize = SmsFontSize.LARGE,
                        smsFontBold = true,
                        content = screenContent
                    )
                }
            }

            cases.forEach { testCase ->
                composeTestRule.runOnIdle {
                    activeCase = testCase
                    showUnread = true
                }
                composeTestRule.waitForIdle()

                // ON state geometry & badge check
                assertWithinViewport("category_unread_filter_bar", testCase.width, testCase.height)
                assertWithinViewport("category_unread_state_badge", testCase.width, testCase.height, useUnmergedTree = true)
                assertWithinViewport("category_unread_filter_summary", testCase.width, testCase.height, useUnmergedTree = true)
                assertWithinViewport("category_unread_only_switch", testCase.width, testCase.height)
                assertHorizontallyOrdered("category_unread_state_badge", "category_unread_only_switch", useUnmergedTree = true)
                assertHorizontallyOrdered("category_unread_filter_summary", "category_unread_only_switch", useUnmergedTree = true)

                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                    .onChild()
                    .assertTextContains("ON")
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("Unread only (2)")

                // Toggle OFF via Switch -> check OFF badge, summary, and non-overlapping geometry
                composeTestRule.onNodeWithTag("category_unread_only_switch").performClick()
                composeTestRule.waitForIdle()

                assertWithinViewport("category_unread_filter_bar", testCase.width, testCase.height)
                assertWithinViewport("category_unread_state_badge", testCase.width, testCase.height, useUnmergedTree = true)
                assertWithinViewport("category_unread_filter_summary", testCase.width, testCase.height, useUnmergedTree = true)
                assertWithinViewport("category_unread_only_switch", testCase.width, testCase.height)
                assertHorizontallyOrdered("category_unread_state_badge", "category_unread_only_switch", useUnmergedTree = true)
                assertHorizontallyOrdered("category_unread_filter_summary", "category_unread_only_switch", useUnmergedTree = true)

                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOff()
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                    .onChild()
                    .assertTextContains("OFF")
                composeTestRule.onNodeWithTag("category_unread_filter_summary", useUnmergedTree = true)
                    .assertTextContains("All (4)")
            }

            // Host window must have 0 FLAG_SECURE
            assertEquals(0, host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
        }

        // Verify merged manifest permissions contain 0 INTERNET and 0 ACCESS_NETWORK_STATE
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val grantedOrRequested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(grantedOrRequested.contains(Manifest.permission.INTERNET))
        assertFalse(grantedOrRequested.contains(Manifest.permission.ACCESS_NETWORK_STATE))

        // Launch MainActivity directly and verify 0 FLAG_SECURE + filter bar works on live activity
        grantDefaultSmsRole()
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            try {
                assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                composeTestRule.waitUntil(timeoutMillis = 15_000) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    composeTestRule.onAllNodesWithTag("category_unread_filter_bar").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_only_switch").assertIsOn()
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true)
                    .onChild()
                    .assertTextContains("ON")
            } finally {
                activity.setContentView(View(activity))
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

    private fun grantDefaultSmsRole() {
        ShadowRoleManager.addRoleHolder(
            RoleManager.ROLE_SMS,
            context.packageName,
            Process.myUserHandle()
        )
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
        transportType: String = "SMS",
        isHiddenReaction: Boolean = false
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
            extractedOtp = null,
            confidenceScore = 0.99f,
            classificationSource = "TEST",
            transportType = transportType,
            isHiddenReaction = isHiddenReaction
        )
    }

    private fun buildThreadSummary(
        id: Long,
        threadKey: String,
        contactName: String?,
        body: String,
        timestampMillis: Long,
        category: SmsCategory,
        unreadCount: Int,
        messageCount: Int,
        transportType: String = "SMS"
    ): ThreadSummary {
        return ThreadSummary(
            latestMessageId = id,
            threadKey = threadKey,
            rawAddress = threadKey,
            contactName = contactName,
            latestBody = body,
            latestTimestampMillis = timestampMillis,
            category = category,
            extractedOtp = null,
            isArchived = false,
            unreadCount = unreadCount,
            messageCount = messageCount,
            classificationSource = "TEST",
            transportType = transportType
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

        private val nextId = AtomicLong(20_000L)
        private val rows = ConcurrentHashMap<Long, SmsRow>()

        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()

        fun seedExistingMessage(id: Long, address: String, body: String, dateMillis: Long, type: Int, read: Int) {
            rows[id] = SmsRow(id, address, body, dateMillis, type, read)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val c = MatrixCursor(arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ))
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

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val newRead = values?.getAsInteger(Telephony.Sms.READ) ?: return 0
            var updated = 0
            if (selection != null && selection.contains(Telephony.Sms._ID) && selectionArgs != null) {
                for (arg in selectionArgs) {
                    val id = arg.toLongOrNull() ?: continue
                    val row = rows[id] ?: continue
                    row.read = newRead
                    updated++
                }
            }
            return updated
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider : ContentProvider() {
        override fun onCreate(): Boolean = true
        fun clear() {}
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            return MatrixCursor(arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ, Telephony.Mms.SUBJECT, Telephony.Mms.CREATOR))
        }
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

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER))
            contacts.forEach { (name, number) -> c.addRow(arrayOf(name, number)) }
            return c
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}

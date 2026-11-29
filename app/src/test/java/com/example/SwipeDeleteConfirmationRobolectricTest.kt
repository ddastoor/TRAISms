package com.example

import android.Manifest
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.SmsFontSize
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.ui.MainViewModel
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class SwipeDeleteConfirmationRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private lateinit var notificationManager: NotificationManager
    private lateinit var shadowNotif: ShadowNotificationManager
    private val tempDirs = mutableListOf<File>()

    @Before
    fun setUp() {
        runBlocking {
            resetFileProviderCache()
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            systemSmsHelper = app.container.systemSmsHelper

            smsProvider = FakeSmsContentProvider()
            smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
            ShadowContentResolver.registerProviderInternal("sms", smsProvider)

            mmsProvider = FakeMmsContentProvider(createTempDir("swipe_del_mms_blobs"))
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
            ShadowBiometricManager.reset()
            ShadowDialog.reset()
            val keyguard = context.getSystemService(KeyguardManager::class.java)
            Shadows.shadowOf(keyguard).setIsDeviceSecure(false)
            notificationManager = context.getSystemService(NotificationManager::class.java)
            notificationManager.cancelAll()
            shadowNotif = Shadows.shadowOf(notificationManager)

            resetDbAndSettings()
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
            ShadowDialog.reset()
            ShadowRoleManager.reset()
            ShadowBiometricManager.reset()
            resetFileProviderCache()
            notificationManager.cancelAll()
            smsProvider.clear()
            mmsProvider.clear()
            contactsProvider.setContacts(emptyList())
            resetDbAndSettings()
            tempDirs.forEach { it.deleteRecursively() }
            tempDirs.clear()
        }
    }

    @Test
    fun `test_01_swipe_delete_prompts_confirmation_first_cancel_and_back_preserve_conversation_and_confirm_deletes_entire_thread`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        contactsProvider.setContacts(
            listOf(
                "Alice" to "+919811112222",
                "Bob" to "+919822223333",
                "Charlie" to "+919833334444"
            )
        )
        app.container.contactCache.warmCache(forceRefresh = true)

        // Seed 3 visible incoming messages + 1 hidden reaction for Alice (NUM_9811112222)
        repo.handleIncomingSms("+919811112222", "Alice msg 1", 1_733_500_001_000L)
        repo.handleIncomingSms("+919811112222", "Alice msg 2", 1_733_500_002_000L)
        repo.handleIncomingSms("+919811112222", "Alice msg 3", 1_733_500_003_000L)
        repo.handleIncomingSms("+919811112222", "Liked “Alice msg 1”", 1_733_500_004_000L)

        // Seed Bob (NUM_9822223333, 2 messages) & Charlie (NUM_9833334444, 2 messages)
        repo.handleIncomingSms("+919822223333", "Bob msg 1", 1_733_500_005_000L)
        repo.handleIncomingSms("+919822223333", "Bob msg 2", 1_733_500_006_000L)
        repo.handleIncomingSms("+919833334444", "Charlie msg 1", 1_733_500_007_000L)
        repo.handleIncomingSms("+919833334444", "Charlie msg 2", 1_733_500_008_000L)

        val aliceVisibleMsgs = dao.getMessagesInThreadSnapshot("NUM_9811112222")
        assertEquals(3, aliceVisibleMsgs.size)
        assertEquals(4, dao.getAllMessagesSnapshot().count { it.threadKey == "NUM_9811112222" })
        assertEquals(4, smsProvider.rowsForAddress("+919811112222").size)
        val aliceNotifIds = aliceVisibleMsgs.map { SmsNotificationHelper.notificationIdForMessage(it.id) }
        aliceNotifIds.forEach { assertNotNull("Alice notification $it must be active", shadowNotif.getNotification(it)) }

        val bobMsgs = dao.getMessagesInThreadSnapshot("NUM_9822223333")
        assertEquals(2, bobMsgs.size)
        val bobNotifIds = bobMsgs.map { SmsNotificationHelper.notificationIdForMessage(it.id) }
        bobNotifIds.forEach { assertNotNull("Bob notification $it must be active", shadowNotif.getNotification(it)) }

        app.container.settingsStore.updateSettings {
            it.copy(
                leftSwipeAction = LeftSwipeAction.DELETE,
                rightSwipeAction = LeftSwipeAction.ARCHIVE,
                categoryShowUnreadOnly = mapOf(SmsCategory.PERSONAL.name to false)
            )
        }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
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

                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9811112222").fetchSemanticsNodes().isNotEmpty()
                }
                val initialAliceBounds = composeTestRule.onNodeWithTag("thread_row_NUM_9811112222").getUnclippedBoundsInRoot()

                // a) Swipe-Delete shows confirmation first & does NOT delete prematurely
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9811112222").performTouchInput { swipeLeft() }
                val dlg1 = awaitLatestShadowDialog()

                assertNotNull(findDialogNodeByTag(dlg1, "swipe_delete_confirm_dialog"))
                assertNotNull(findDialogNodeByTag(dlg1, "swipe_delete_confirm_button"))
                assertNotNull(findDialogNodeByTag(dlg1, "swipe_delete_cancel_button"))
                assertEquals(0, host.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                assertEquals(0, (dlg1.window?.attributes?.flags ?: 0) and WindowManager.LayoutParams.FLAG_SECURE)

                val dlg1Text = collectDialogTexts(dlg1).joinToString("\n")
                assertTrue("Dialog should show sender name Alice, got: $dlg1Text", dlg1Text.contains("Alice"))
                assertTrue("Dialog should show message count, got: $dlg1Text", dlg1Text.contains("3 message(s)"))
                assertTrue("Dialog should warn permanent deletion, got: $dlg1Text", dlg1Text.contains("cannot be undone"))

                // Assert zero premature deletion across Room, Telephony.Sms, and notifications
                assertEquals(3, dao.getMessagesInThreadSnapshot("NUM_9811112222").size)
                assertEquals(4, dao.getAllMessagesSnapshot().count { it.threadKey == "NUM_9811112222" })
                assertEquals(4, smsProvider.rowsForAddress("+919811112222").size)
                aliceNotifIds.forEach { assertNotNull(shadowNotif.getNotification(it)) }

                // b1) Cancel via swipe_delete_cancel_button -> closes dialog, preserves data, row settled
                clickDialogNodeByTag(host, dlg1, "swipe_delete_cancel_button")
                awaitDialogDismissed(dlg1)
                advanceFramesAndFlush()
                composeTestRule.onAllNodesWithTag("swipe_delete_confirm_dialog").assertCountEquals(0)
                assertEquals(4, dao.getAllMessagesSnapshot().count { it.threadKey == "NUM_9811112222" })
                assertEquals(4, smsProvider.rowsForAddress("+919811112222").size)
                aliceNotifIds.forEach { assertNotNull(shadowNotif.getNotification(it)) }
                assertRowSettledNear("thread_row_NUM_9811112222", initialAliceBounds)

                // b2) Re-swipe and dismiss via Back press / onDismissRequest -> closes dialog, preserves data, row settled
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9811112222").performTouchInput { swipeLeft() }
                val dlg2 = awaitLatestShadowDialog()
                assertNotNull(findDialogNodeByTag(dlg2, "swipe_delete_confirm_dialog"))
                assertTrue("Compose AlertDialog must be a ComponentDialog", dlg2 is ComponentDialog)
                host.runOnUiThread { (dlg2 as ComponentDialog).onBackPressedDispatcher.onBackPressed() }
                awaitDialogDismissed(dlg2)
                advanceFramesAndFlush()
                composeTestRule.onAllNodesWithTag("swipe_delete_confirm_dialog").assertCountEquals(0)
                assertEquals(4, dao.getAllMessagesSnapshot().count { it.threadKey == "NUM_9811112222" })
                assertEquals(4, smsProvider.rowsForAddress("+919811112222").size)
                aliceNotifIds.forEach { assertNotNull(shadowNotif.getNotification(it)) }
                assertRowSettledNear("thread_row_NUM_9811112222", initialAliceBounds)

                // b3) Verify row remains clickable -> opens ThreadDetailScreen with all 3 messages -> back to category pane
                composeTestRule.onNodeWithTag("thread_row_NUM_9811112222").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_messages_list").fetchSemanticsNodes().isNotEmpty()
                }
                aliceVisibleMsgs.forEach { msg ->
                    composeTestRule.onNodeWithTag("thread_message_bubble_${msg.id}").assertIsDisplayed()
                }
                composeTestRule.onNodeWithTag("thread_back_button").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("category_scrollable_tab_row").fetchSemanticsNodes().isNotEmpty() &&
                        composeTestRule.onAllNodesWithTag("thread_row_NUM_9811112222").fetchSemanticsNodes().isNotEmpty()
                }
                assertRowSettledNear("thread_row_NUM_9811112222", initialAliceBounds)

                // c1) Re-swipe Alice and confirm via swipe_delete_confirm_button -> deletes entire conversation
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9811112222").performTouchInput { swipeLeft() }
                val dlg3 = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, dlg3, "swipe_delete_confirm_button")
                awaitDialogDismissed(dlg3)

                waitForCondition {
                    dao.getAllMessagesSnapshot().none { it.threadKey == "NUM_9811112222" }
                }
                assertTrue(smsProvider.rowsForAddress("+919811112222").isEmpty())
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9811112222").fetchSemanticsNodes().isEmpty()
                }
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithText("Deleted conversation with Alice", substring = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }

                // c2) Swipe-delete unread Bob (has active notifications) -> confirm cancels notifications & leaves Charlie untouched
                bobNotifIds.forEach { assertNotNull(shadowNotif.getNotification(it)) }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9822223333").performTouchInput { swipeLeft() }
                val bobDlg = awaitLatestShadowDialog()
                assertTrue(collectDialogTexts(bobDlg).joinToString("\n").contains("Bob"))
                clickDialogNodeByTag(host, bobDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(bobDlg)

                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9822223333").isEmpty()
                }
                assertTrue(smsProvider.rowsForAddress("+919822223333").isEmpty())
                bobNotifIds.forEach { assertNull("Bob notification $it must be cancelled", shadowNotif.getNotification(it)) }

                // Verify Charlie (3rd conversation) was completely untouched
                assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9833334444").size)
                assertEquals(2, smsProvider.rowsForAddress("+919833334444").size)
                composeTestRule.onNodeWithTag("thread_row_NUM_9833334444").assertIsDisplayed()
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    fun `test_02_both_swipe_directions_via_settings_and_archive_immediate_with_undo`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        repo.handleIncomingSms("+919844445555", "Thread 1 msg 1", 1_733_501_001_000L)
        repo.handleIncomingSms("+919844445555", "Thread 1 msg 2", 1_733_501_002_000L)
        repo.handleIncomingSms("+919855556666", "Thread 2 msg 1", 1_733_501_003_000L)
        repo.handleIncomingSms("+919855556666", "Thread 2 msg 2", 1_733_501_004_000L)

        // Note: UNKNOWN category is where unsaved phone numbers go!
        app.container.settingsStore.updateSettings {
            it.copy(
                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                rightSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
                categoryShowUnreadOnly = mapOf(SmsCategory.UNKNOWN.name to false)
            )
        }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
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

                // 1. Configure Settings: Left = DELETE, Right = ARCHIVE
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("bottom_nav_settings").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("swipe_left_delete_chip").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("swipe_left_delete_chip").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("swipe_right_archive_chip").performScrollTo().performClick()
                waitForCondition {
                    viewModel.settings.value.leftSwipeAction == LeftSwipeAction.DELETE &&
                        viewModel.settings.value.rightSwipeAction == LeftSwipeAction.ARCHIVE
                }

                // Return to Messages -> switch to Unknown tab
                composeTestRule.onNodeWithTag("bottom_nav_messages").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("tab_unknown").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("tab_unknown").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9844445555").fetchSemanticsNodes().isNotEmpty()
                }

                // EndToStart (swipeLeft) -> opens confirmation dialog, Cancel preserves
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9844445555").performTouchInput { swipeLeft() }
                val leftDelDlg = awaitLatestShadowDialog()
                assertNotNull(findDialogNodeByTag(leftDelDlg, "swipe_delete_confirm_dialog"))
                assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9844445555").size)
                clickDialogNodeByTag(host, leftDelDlg, "swipe_delete_cancel_button")
                awaitDialogDismissed(leftDelDlg)
                advanceFramesAndFlush()
                assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9844445555").size)

                // StartToEnd (swipeRight = ARCHIVE) -> immediate archive with Undo snackbar, NO dialog
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9844445555").performTouchInput { swipeRight() }
                flushMainLooperAndSnapshots()
                assertNull("ARCHIVE swipe must NOT open swipe_delete_confirm_dialog", ShadowDialog.getLatestDialog())
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9844445555").all { it.isArchived }
                }
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Undo").performClick()
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9844445555").all { !it.isArchived }
                }
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9844445555").fetchSemanticsNodes().isNotEmpty()
                }

                // 2. Reconfigure Settings: Right = DELETE, Left = ARCHIVE
                composeTestRule.onNodeWithTag("bottom_nav_settings").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("swipe_right_delete_chip").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("swipe_left_archive_chip").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("swipe_right_delete_chip").performScrollTo().performClick()
                waitForCondition {
                    viewModel.settings.value.leftSwipeAction == LeftSwipeAction.ARCHIVE &&
                        viewModel.settings.value.rightSwipeAction == LeftSwipeAction.DELETE
                }

                composeTestRule.onNodeWithTag("bottom_nav_messages").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9844445555").fetchSemanticsNodes().isNotEmpty()
                }

                // StartToEnd (swipeRight = DELETE) -> prompts confirmation first, then deletes on Confirm
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9844445555").performTouchInput { swipeRight() }
                val rightDelDlg = awaitLatestShadowDialog()
                assertNotNull(findDialogNodeByTag(rightDelDlg, "swipe_delete_confirm_dialog"))
                assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9844445555").size)
                assertEquals(2, smsProvider.rowsForAddress("+919844445555").size)

                clickDialogNodeByTag(host, rightDelDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(rightDelDlg)
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9844445555").isEmpty()
                }
                assertTrue(smsProvider.rowsForAddress("+919844445555").isEmpty())
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9844445555").fetchSemanticsNodes().isEmpty()
                }

                // EndToStart (swipeLeft = ARCHIVE) on sibling thread -> immediate archive with Undo, NO dialog
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9855556666").performTouchInput { swipeLeft() }
                flushMainLooperAndSnapshots()
                assertNull("ARCHIVE swipe must NOT open swipe_delete_confirm_dialog", ShadowDialog.getLatestDialog())
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9855556666").all { it.isArchived }
                }
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithText("Undo").fetchSemanticsNodes().isNotEmpty()
                }
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    fun `test_03_non_default_category_tabs_txn_promo_show_unread_filter_and_search_rbm_sender`() = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        contactsProvider.setContacts(listOf("Diana" to "+919866667777"))
        app.container.contactCache.warmCache(forceRefresh = true)

        // Unread PERSONAL thread (2 msgs), Unread TXN thread (2 msgs), PROMO thread (2 msgs, auto-read), Unread RBM thread (2 msgs)
        repo.handleIncomingSms("+919866667777", "Diana msg 1", 1_733_502_001_000L)
        repo.handleIncomingSms("+919866667777", "Diana msg 2", 1_733_502_002_000L)
        repo.handleIncomingSms("VM-HDFCBK-T", "Acct XX1234 credited INR 500", 1_733_502_003_000L)
        repo.handleIncomingSms("VM-HDFCBK-T", "Acct XX1234 debited INR 100", 1_733_502_004_000L)
        repo.handleIncomingSms("AX-SWIGGY-P", "50% off dinner order today!", 1_733_502_005_000L)
        repo.handleIncomingSms("AX-SWIGGY-P", "Extra coupon SWIGGY50", 1_733_502_006_000L)
        repo.handleIncomingSms("rbm:burger_king_india_ixyeuooe_agent@rbm.goog", "Combo meal unlocked", 1_733_502_007_000L)
        repo.handleIncomingSms("rbm:burger_king_india_ixyeuooe_agent@rbm.goog", "Claim at store", 1_733_502_008_000L)

        // Default categoryShowUnreadOnly = emptyMap() -> Show unread ON across all 8 tabs
        app.container.settingsStore.updateSettings {
            it.copy(
                leftSwipeAction = LeftSwipeAction.DELETE,
                rightSwipeAction = LeftSwipeAction.DELETE,
                categoryShowUnreadOnly = emptyMap()
            )
        }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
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

                // 1. PERSONAL with Show unread ON
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9866667777").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("category_unread_state_badge", useUnmergedTree = true).assertIsDisplayed()
                composeTestRule.onNodeWithText("ON", useUnmergedTree = true).assertIsDisplayed()

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9866667777").performTouchInput { swipeLeft() }
                val personalDlg = awaitLatestShadowDialog()
                assertTrue(collectDialogTexts(personalDlg).joinToString("\n").contains("Diana"))
                clickDialogNodeByTag(host, personalDlg, "swipe_delete_cancel_button")
                awaitDialogDismissed(personalDlg)
                advanceFramesAndFlush()
                composeTestRule.onNodeWithTag("thread_row_NUM_9866667777").assertIsDisplayed()
                assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9866667777").size)

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9866667777").performTouchInput { swipeLeft() }
                val personalConfirmDlg = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, personalConfirmDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(personalConfirmDlg)
                waitForCondition { dao.getMessagesInThreadSnapshot("NUM_9866667777").isEmpty() }

                // 2. Non-default Txn tab (Show unread ON) using swipeRight()
                composeTestRule.onNodeWithTag("tab_transactional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-HDFCBK-T").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_VM-HDFCBK-T").performTouchInput { swipeRight() }
                val txnDlg = awaitLatestShadowDialog()
                val txnText = collectDialogTexts(txnDlg).joinToString("\n")
                assertTrue("Expected VM-HDFCBK-T in dialog: $txnText", txnText.contains("VM-HDFCBK-T"))
                assertTrue("Expected (2 message(s)) in dialog: $txnText", txnText.contains("2 message(s)"))
                assertEquals(2, dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").size)

                clickDialogNodeByTag(host, txnDlg, "swipe_delete_cancel_button")
                awaitDialogDismissed(txnDlg)
                advanceFramesAndFlush()
                assertEquals(2, dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").size)
                assertEquals(2, smsProvider.rowsForAddress("VM-HDFCBK-T").size)

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_VM-HDFCBK-T").performTouchInput { swipeRight() }
                val txnConfirmDlg = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, txnConfirmDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(txnConfirmDlg)
                waitForCondition { dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").isEmpty() }
                assertTrue(smsProvider.rowsForAddress("VM-HDFCBK-T").isEmpty())

                // 3. Non-default Promo tab (toggle Show unread OFF via empty_unread_show_all_button)
                composeTestRule.onNodeWithTag("tab_promotional").performSemanticsAction(SemanticsActions.OnClick)
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("empty_unread_show_all_button").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("empty_unread_show_all_button").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_AX-SWIGGY-P").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_AX-SWIGGY-P").performTouchInput { swipeLeft() }
                val promoDlg = awaitLatestShadowDialog()
                assertTrue(collectDialogTexts(promoDlg).joinToString("\n").contains("AX-SWIGGY-P"))
                clickDialogNodeByTag(host, promoDlg, "swipe_delete_cancel_button")
                awaitDialogDismissed(promoDlg)
                advanceFramesAndFlush()
                assertEquals(2, dao.getMessagesInThreadSnapshot("AX-SWIGGY-P").size)

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_AX-SWIGGY-P").performTouchInput { swipeLeft() }
                val promoConfirmDlg = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, promoConfirmDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(promoConfirmDlg)
                waitForCondition { dao.getMessagesInThreadSnapshot("AX-SWIGGY-P").isEmpty() }

                // 4. Active search mode with formatted RBM sender title ("Burger King India")
                val rbmKey = PhoneAndSenderNormalizer.normalizeThreadKey("rbm:burger_king_india_ixyeuooe_agent@rbm.goog")
                composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("inbox_search_input").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("inbox_search_input").performTextInput("Burger")
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_$rbmKey").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_$rbmKey").performTouchInput { swipeLeft() }
                val rbmDlg = awaitLatestShadowDialog()
                val rbmDlgText = collectDialogTexts(rbmDlg).joinToString("\n")
                assertTrue("Expected formatted RBM title Burger King India, got: $rbmDlgText", rbmDlgText.contains("Burger King India"))
                clickDialogNodeByTag(host, rbmDlg, "swipe_delete_cancel_button")
                awaitDialogDismissed(rbmDlg)
                advanceFramesAndFlush()
                assertEquals(2, dao.getMessagesInThreadSnapshot(rbmKey).size)

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_$rbmKey").performTouchInput { swipeLeft() }
                val rbmConfirmDlg = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, rbmConfirmDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(rbmConfirmDlg)
                waitForCondition { dao.getMessagesInThreadSnapshot(rbmKey).isEmpty() }
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xxhdpi")
    fun `test_04_edge_cases_compact_large_font_assign_category_and_non_default_sms_app`() = runBlocking {
        // Part A: Compact 360dp viewport + SmsFontSize.LARGER + long sender + ASSIGN_CATEGORY non-delete check
        val longThreadA = ThreadSummary(
            latestMessageId = 501L,
            threadKey = "LONG_THREAD_A",
            rawAddress = "+919800001111",
            contactName = "Dr. Bartholomew Alexander-Montgomery III",
            latestBody = "Very important multi-message conversation payload.",
            latestTimestampMillis = 1_733_503_001_000L,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 3,
            messageCount = 15,
            classificationSource = "TEST"
        )
        val threadB = ThreadSummary(
            latestMessageId = 502L,
            threadKey = "THREAD_B",
            rawAddress = "+919800002222",
            contactName = "Sibling Sender",
            latestBody = "Keep me untouched.",
            latestTimestampMillis = 1_733_503_000_000L,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "TEST"
        )
        val deletedKeys = CopyOnWriteArrayList<String>()
        val assignedCalls = CopyOnWriteArrayList<String>()

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme(smsFontSize = SmsFontSize.LARGER, smsFontBold = true) {
                        Box(modifier = Modifier.size(360.dp, 640.dp)) {
                            MessagesScreen(
                                selectedCategory = SmsCategory.PERSONAL,
                                threads = listOf(longThreadA, threadB),
                                categoryCounts = mapOf(
                                    SmsCategory.PERSONAL to CategoryUnreadCount(
                                        category = SmsCategory.PERSONAL,
                                        unreadCount = 4,
                                        totalCount = 16
                                    )
                                ),
                                totalMessageCount = 16,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.DELETE,
                                rightSwipeAction = LeftSwipeAction.ASSIGN_CATEGORY,
                                syncProgress = SyncProgressState(),
                                isDefaultSmsApp = false,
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
                                onDeleteThread = { key -> deletedKeys.add(key) },
                                onAssignSenderCategory = { key, _, _, _ -> assignedCalls.add(key) },
                                onDeleteAllInCurrentTab = { _, _ -> },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = false
                            )
                        }
                    }
                }

                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_LONG_THREAD_A").fetchSemanticsNodes().isNotEmpty()
                }

                // 1. Swipe left -> compact large-font dialog mounts cleanly with 0 FLAG_SECURE & clickable confirm
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_LONG_THREAD_A").performTouchInput { swipeLeft() }
                val dlg = awaitLatestShadowDialog()
                val dialogWindow = dlg.window
                assertNotNull(dialogWindow)
                assertTrue(dialogWindow!!.decorView.width > 0)
                assertEquals(0, dialogWindow.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
                val dlgText = collectDialogTexts(dlg).joinToString("\n")
                assertTrue(dlgText.contains("Dr. Bartholomew Alexander-Montgomery III"))
                assertTrue(dlgText.contains("15 message(s)"))
                assertTrue("onDeleteThread must not be called before confirmation", deletedKeys.isEmpty())

                clickDialogNodeByTag(host, dlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(dlg)
                assertEquals(listOf("LONG_THREAD_A"), deletedKeys.toList())

                // 2. ASSIGN_CATEGORY swipe opens move_category_bottom_sheet, NOT swipe_delete_confirm_dialog
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_THREAD_B").performTouchInput { swipeRight() }
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("move_category_bottom_sheet").fetchSemanticsNodes().isNotEmpty()
                }
                val sheetDialog = ShadowDialog.getLatestDialog()
                if (sheetDialog != null) {
                    assertNull(findDialogNodeByTag(sheetDialog, "swipe_delete_confirm_dialog"))
                }
                composeTestRule.onNodeWithTag("move_category_bottom_sheet").assertIsDisplayed()
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
            }
        }

        // Part B: Non-Default SMS App fallback (ROLE_SMS NOT held) with Room + NotificationManager
        ShadowRoleManager.reset()
        val dao = app.container.database.smsDao()
        val notifHelper = SmsNotificationHelper(context)
        val id1 = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9877778888",
                rawAddress = "+919877778888",
                contactName = "Fallback Contact",
                body = "Non-default msg 1",
                bodySha256 = "sha_nd_1",
                timestampMillis = 1_733_504_001_000L,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.PERSONAL
            )
        )
        val id2 = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9877778888",
                rawAddress = "+919877778888",
                contactName = "Fallback Contact",
                body = "Non-default msg 2",
                bodySha256 = "sha_nd_2",
                timestampMillis = 1_733_504_002_000L,
                isIncoming = true,
                isRead = false,
                isArchived = false,
                category = SmsCategory.PERSONAL
            )
        )
        notifHelper.postIncomingSmsNotification(
            messageId = id1,
            threadKey = "NUM_9877778888",
            rawAddress = "+919877778888",
            senderTitle = "Fallback Contact",
            body = "Non-default msg 1",
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            redactPreviewForAppLock = false
        )
        val nId1 = SmsNotificationHelper.notificationIdForMessage(id1)
        assertNotNull(shadowNotif.getNotification(nId1))

        app.container.settingsStore.updateSettings {
            it.copy(
                leftSwipeAction = LeftSwipeAction.DELETE,
                categoryShowUnreadOnly = mapOf(SmsCategory.PERSONAL.name to false)
            )
        }
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        withHostActivitySuspend { host ->
            try {
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(360.dp, 640.dp)) {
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
                composeTestRule.waitUntil(5_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9877778888").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9877778888").performTouchInput { swipeLeft() }
                val ndDlg = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, ndDlg, "swipe_delete_cancel_button")
                awaitDialogDismissed(ndDlg)
                advanceFramesAndFlush()
                assertEquals(2, dao.getMessagesInThreadSnapshot("NUM_9877778888").size)
                assertNotNull(shadowNotif.getNotification(nId1))

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_row_NUM_9877778888").performTouchInput { swipeLeft() }
                val ndConfirmDlg = awaitLatestShadowDialog()
                clickDialogNodeByTag(host, ndConfirmDlg, "swipe_delete_confirm_button")
                awaitDialogDismissed(ndConfirmDlg)
                waitForCondition {
                    dao.getMessagesInThreadSnapshot("NUM_9877778888").isEmpty() &&
                        dao.getMessageById(id2) == null
                }
                assertNull(shadowNotif.getNotification(nId1))
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
                vmStore.clear()
            }
        }
    }

    private suspend fun resetDbAndSettings() {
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

    private suspend fun withHostActivitySuspend(block: suspend (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            block(host)
        }
    }

    private suspend fun awaitLatestShadowDialog(timeoutMillis: Long = 5_000L): Dialog {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            composeTestRule.mainClock.advanceTimeByFrame()
            flushMainLooperAndSnapshots()
            val dlg = ShadowDialog.getLatestDialog()
            if (dlg != null && dlg.isShowing) return dlg
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for ShadowDialog.getLatestDialog()")
    }

    private suspend fun awaitDialogDismissed(dialog: Dialog, timeoutMillis: Long = 5_000L) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            composeTestRule.mainClock.advanceTimeByFrame()
            flushMainLooperAndSnapshots()
            if (!dialog.isShowing) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for dialog dismissal")
    }

    private fun advanceFramesAndFlush(frames: Int = 25) {
        repeat(frames) {
            composeTestRule.mainClock.advanceTimeBy(16)
            flushMainLooperAndSnapshots()
        }
    }

    private fun assertRowSettledNear(tag: String, initialBounds: DpRect) {
        composeTestRule.onNodeWithTag(tag).assertIsDisplayed()
        val settledBounds = composeTestRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected row $tag left bound to settle near ${initialBounds.left}, was ${settledBounds.left}",
            abs(settledBounds.left.value - initialBounds.left.value) <= 1f
        )
        assertTrue(
            "Expected row $tag right bound to settle near ${initialBounds.right}, was ${settledBounds.right}",
            abs(settledBounds.right.value - initialBounds.right.value) <= 1f
        )
    }

    private fun findViewRoots(view: View): List<ViewRootForTest> {
        val roots = mutableListOf<ViewRootForTest>()
        if (view is ViewRootForTest) roots.add(view)
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                roots.addAll(findViewRoots(view.getChildAt(i)))
            }
        }
        return roots
    }

    private fun collectSemanticsNodes(node: SemanticsNode, out: MutableList<SemanticsNode>) {
        out.add(node)
        node.children.forEach { collectSemanticsNodes(it, out) }
    }

    private fun findDialogNodeByTag(dialog: Dialog, tag: String): SemanticsNode? {
        val decor = dialog.window?.decorView ?: return null
        for (root in findViewRoots(decor)) {
            val all = mutableListOf<SemanticsNode>()
            collectSemanticsNodes(root.semanticsOwner.rootSemanticsNode, all)
            collectSemanticsNodes(root.semanticsOwner.unmergedRootSemanticsNode, all)
            val hit = all.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            if (hit != null) return hit
        }
        return null
    }

    private fun collectDialogTexts(dialog: Dialog): List<String> {
        val decor = dialog.window?.decorView ?: return emptyList()
        val texts = mutableListOf<String>()
        for (root in findViewRoots(decor)) {
            val all = mutableListOf<SemanticsNode>()
            collectSemanticsNodes(root.semanticsOwner.rootSemanticsNode, all)
            collectSemanticsNodes(root.semanticsOwner.unmergedRootSemanticsNode, all)
            all.forEach { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.forEach { item ->
                    texts.add(item.text)
                }
            }
        }
        return texts
    }

    private fun clickDialogNodeByTag(host: ComponentActivity, dialog: Dialog, tag: String) {
        val node = findDialogNodeByTag(dialog, tag)
            ?: throw AssertionError("Dialog node with tag '$tag' not found")
        val action = node.config.getOrNull(SemanticsActions.OnClick)?.action
            ?: throw AssertionError("Dialog node '$tag' has no OnClick action")
        host.runOnUiThread { action.invoke() }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
    }

    private suspend fun waitForCondition(
        timeoutMillis: Long = 5_000L,
        predicate: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            flushMainLooperAndSnapshots()
            if (predicate()) return
            Thread.sleep(25)
        }
        flushMainLooperAndSnapshots()
        assertTrue("Condition was not satisfied within ${timeoutMillis}ms", predicate())
    }

    private fun createTempDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempDirs.add(dir)
        return dir
    }

    private fun resetFileProviderCache() {
        runCatching {
            val cacheField = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            val cache = cacheField.get(null) as? MutableMap<*, *>
            if (cache != null) {
                synchronized(cache) {
                    cache.clear()
                }
            }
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

    private class FakeSmsContentProvider : ContentProvider() {
        data class Row(
            val id: Long,
            val address: String,
            val body: String,
            val dateMillis: Long,
            val type: Int,
            var read: Int
        )

        private val nextId = AtomicLong(1000L)
        private val rows = ConcurrentHashMap<Long, Row>()

        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()
        fun rowCount(): Int = rows.size
        fun rowsForAddress(address: String): List<Row> {
            val targetKey = PhoneAndSenderNormalizer.contactMatchKey(address)
            return rows.values.filter { row ->
                row.address == address ||
                    (targetKey != null && PhoneAndSenderNormalizer.contactMatchKey(row.address) == targetKey)
            }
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
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId.incrementAndGet()
            val v = values ?: ContentValues()
            rows[id] = Row(
                id,
                v.getAsString(Telephony.Sms.ADDRESS).orEmpty(),
                v.getAsString(Telephony.Sms.BODY).orEmpty(),
                v.getAsLong(Telephony.Sms.DATE) ?: 0L,
                v.getAsInteger(Telephony.Sms.TYPE) ?: Telephony.Sms.MESSAGE_TYPE_INBOX,
                v.getAsInteger(Telephony.Sms.READ) ?: 0
            )
            return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = rows.size
                rows.clear()
                return n
            }
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    if (rows.remove(id) != null) count++
                }
            }
            return count
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int {
            val readVal = values?.getAsInteger(Telephony.Sms.READ) ?: return 0
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    rows[id]?.let {
                        it.read = readVal
                        count++
                    }
                }
            }
            return count
        }
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        data class MmsRow(
            val id: Long,
            val threadId: Long,
            val dateSec: Long,
            val box: Int,
            var read: Int,
            val subject: String?,
            val creator: String
        )

        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(
            val partId: Long,
            val mmsId: Long,
            val ct: String,
            val name: String?,
            val text: String?,
            val blobFile: File?
        )

        private val nextMmsId = AtomicLong(2000L)
        private val nextPartId = AtomicLong(3000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()
        private val addrRows = CopyOnWriteArrayList<AddrRow>()
        private val partRows = ConcurrentHashMap<Long, PartRow>()

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[1] == "addr") {
                val mmsId = segs[0].toLongOrNull() ?: -1L
                val c = MatrixCursor(arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE))
                addrRows.filter { it.mmsId == mmsId }.forEach { c.addRow(arrayOf<Any?>(it.address, it.type)) }
                return c
            }
            if (segs.size == 1 && segs[0] == "part") {
                val mmsId = selectionArgs?.firstOrNull()?.toLongOrNull() ?: -1L
                val c = MatrixCursor(
                    arrayOf(
                        Telephony.Mms.Part._ID,
                        Telephony.Mms.Part.CONTENT_TYPE,
                        Telephony.Mms.Part.NAME,
                        Telephony.Mms.Part.CONTENT_LOCATION,
                        Telephony.Mms.Part.CONTENT_ID,
                        Telephony.Mms.Part.TEXT
                    )
                )
                partRows.values.filter { it.mmsId == mmsId }.forEach {
                    c.addRow(arrayOf<Any?>(it.partId, it.ct, it.name, it.name, null, it.text))
                }
                return c
            }
            val c = MatrixCursor(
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
            mmsRows.values.sortedByDescending { it.dateSec }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.threadId, it.dateSec, it.box, it.read, it.subject, it.creator))
            }
            return c
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[0] == "part") {
                val pId = segs[1].toLongOrNull() ?: return null
                val file = partRows[pId]?.blobFile ?: File(blobDir, "part_$pId.bin").also {
                    if (!it.exists()) it.createNewFile()
                }
                val pfdMode = if (mode.contains("w")) {
                    ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
                } else {
                    ParcelFileDescriptor.MODE_READ_ONLY
                }
                return ParcelFileDescriptor.open(file, pfdMode)
            }
            return null
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val segs = uri.pathSegments
            val v = values ?: ContentValues()
            if (segs.size == 2 && segs[1] == "addr") {
                val mmsId = segs[0].toLongOrNull() ?: return null
                addrRows.add(
                    AddrRow(
                        mmsId,
                        v.getAsString(Telephony.Mms.Addr.ADDRESS).orEmpty(),
                        v.getAsInteger(Telephony.Mms.Addr.TYPE) ?: 151
                    )
                )
                return uri
            }
            if (segs.size == 2 && segs[1] == "part") {
                val mmsId = segs[0].toLongOrNull() ?: return null
                val pId = nextPartId.incrementAndGet()
                val f = File(blobDir, "part_$pId.bin").apply { createNewFile() }
                partRows[pId] = PartRow(
                    pId,
                    mmsId,
                    v.getAsString(Telephony.Mms.Part.CONTENT_TYPE).orEmpty(),
                    v.getAsString(Telephony.Mms.Part.NAME),
                    v.getAsString(Telephony.Mms.Part.TEXT),
                    f
                )
                return Uri.parse("content://mms/part/$pId")
            }
            val id = nextMmsId.incrementAndGet()
            mmsRows[id] = MmsRow(
                id,
                0L,
                v.getAsLong(Telephony.Mms.DATE) ?: 0L,
                v.getAsInteger(Telephony.Mms.MESSAGE_BOX) ?: Telephony.Mms.MESSAGE_BOX_INBOX,
                v.getAsInteger(Telephony.Mms.READ) ?: 0,
                v.getAsString(Telephony.Mms.SUBJECT),
                "com.traisms.app"
            )
            return ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = mmsRows.size
                mmsRows.clear()
                return n
            }
            var count = 0
            selectionArgs?.forEach { arg ->
                arg.toLongOrNull()?.let { id ->
                    if (mmsRows.remove(id) != null) count++
                }
            }
            return count
        }

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) {
            list = items
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            if (uri.toString().contains("phone_lookup")) {
                val lookupKey = PhoneAndSenderNormalizer.contactMatchKey(Uri.decode(uri.lastPathSegment.orEmpty()))
                val c = MatrixCursor(arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME))
                list.forEach { (n, p) ->
                    if (lookupKey != null && PhoneAndSenderNormalizer.contactMatchKey(p) == lookupKey) {
                        c.addRow(arrayOf(n))
                    }
                }
                return c
            }
            val c = MatrixCursor(
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
            )
            list.forEach { (n, p) -> c.addRow(arrayOf(n, p)) }
            return c
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0
    }
}

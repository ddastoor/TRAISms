package com.example

import android.Manifest
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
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
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.TinkKeyManager
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.MutedThreadEntity
import com.example.data.db.PinnedThreadEntity
import com.example.data.db.ScheduledSmsEntity
import com.example.data.db.SenderCategoryRuleEntity
import com.example.data.db.SenderNicknameEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.StarredMessageEntity
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.MmsPduType
import com.example.data.sms.OtpClipboardHelper
import com.example.data.sms.SmsNotificationActionReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchFilter
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.SearchDateRange
import com.example.domain.classifier.TraiDndReporter
import com.example.ui.MainViewModel
import com.example.ui.archive.ArchiveScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.starred.StarredVaultScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.After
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
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ProductivityConvenienceSuiteRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var notificationManager: NotificationManager
    private lateinit var notificationHelper: SmsNotificationHelper
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit = runBlocking {
        resetFileProviderCache()
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()
        notificationHelper = SmsNotificationHelper(context)

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("prod_mms_blobs"))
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
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        ShadowDialog.reset()

        val keyguard = context.getSystemService(KeyguardManager::class.java)
        Shadows.shadowOf(keyguard).apply {
            setKeyguardLocked(false)
            setIsDeviceLocked(false)
            setIsDeviceSecure(false)
        }

        clearAllState()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        ShadowDialog.reset()
        ShadowRoleManager.reset()
        resetFileProviderCache()
        notificationManager.cancelAll()
        clearClipboardSafely()
        smsProvider.clear()
        mmsProvider.clear()
        contactsProvider.reset()
        clearAllState()
        runCatching { File(context.cacheDir, "exports").deleteRecursively() }
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    private suspend fun clearAllState() {
        val db = app.container.database
        db.smsDao().deleteAllAttachments()
        db.smsDao().deleteAllMessages()
        db.pinnedThreadDao().deleteAllPinnedThreads()
        db.starredMessageDao().deleteAllStarredMessages()
        db.scheduledSmsDao().deleteAllScheduledMessages()
        db.senderNicknameDao().deleteAllNicknames()
        db.mutedThreadDao().deleteAllMutedThreads()
        db.senderRuleDao().getAllRules().forEach { db.senderRuleDao().deleteRule(it.normalizedSender) }
        app.container.settingsStore.updateSettings {
            AppSettings(
                appLockEnabled = false,
                initialSyncCompleted = true,
                onboardingDismissed = true
            )
        }
        clearClipboardSafely()
    }

    private fun clearClipboardSafely() {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        runCatching { cm.clearPrimaryClip() }
            .onFailure { cm.setPrimaryClip(ClipData.newPlainText("", "")) }
    }

    private fun readClipboardTextOrEmpty(): String {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return ""
        val clip = cm.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }

    // -------------------------------------------------------------------------
    // FEATURE 1: One-Tap OTP Workflow Polish ("Mark Read on Copy" + Auto-Clear)
    // -------------------------------------------------------------------------

    @Test
    fun `feature 1 otp copy marks read across thread row, detail bubble, and notification action while respecting setting and 60s auto-clear`(): Unit = runBlocking {
        val defaults = AppSettings()
        assertTrue(defaults.markOtpReadOnCopy)
        assertFalse(defaults.autoClearOtpClipboard)
        assertEquals(60_000L, OtpClipboardHelper.DEFAULT_AUTO_CLEAR_DELAY_MS)

        val dao = app.container.database.smsDao()
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]

        try {
            // 1. SettingsScreen toggles persist markOtpReadOnCopy & autoClearOtpClipboard in EncryptedSettingsStore
            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 0,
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
                            onDeleteAllMessagesInApp = {},
                            onUpdateMarkOtpReadOnCopy = viewModel::updateMarkOtpReadOnCopy,
                            onUpdateAutoClearOtpClipboard = viewModel::updateAutoClearOtpClipboard
                        )
                    }
                }
                composeTestRule.onNodeWithTag("settings_otp_workflow_card").performScrollTo().assertIsDisplayed()
                composeTestRule.onNodeWithTag("toggle_auto_clear_otp_clipboard").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("toggle_mark_otp_read_on_copy").performScrollTo().performClick()
            }
            waitForCondition {
                val snap = app.container.settingsStore.getSettingsSnapshot()
                snap.autoClearOtpClipboard && !snap.markOtpReadOnCopy
            }

            // Reset markOtpReadOnCopy = true, autoClearOtpClipboard = false for mark-read tests
            app.container.settingsStore.updateSettings {
                it.copy(markOtpReadOnCopy = true, autoClearOtpClipboard = false)
            }
            waitForCondition { app.container.settingsStore.getSettingsSnapshot().markOtpReadOnCopy }

            // 2. ThreadRowItem copy_otp_chip_<threadKey> marks thread read in Room + Telephony.Sms + cancels notification
            val rowSender = "VM-HDFCBK-T"
            val rowTs = 1_740_000_100_000L
            val rowSysUri = smsProvider.insert(
                Telephony.Sms.CONTENT_URI,
                ContentValues().apply {
                    put(Telephony.Sms.ADDRESS, rowSender)
                    put(Telephony.Sms.BODY, "482910 is your HDFC OTP")
                    put(Telephony.Sms.DATE, rowTs)
                    put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                    put(Telephony.Sms.READ, 0)
                }
            )
            val rowSysId = ContentUris.parseId(rowSysUri)
            val rowMsgId = dao.insertMessage(
                SmsMessageEntity(
                    systemSmsId = rowSysId,
                    threadKey = rowSender,
                    rawAddress = rowSender,
                    body = "482910 is your HDFC OTP",
                    bodySha256 = BackupCryptoEngine.sha256Hex("482910 is your HDFC OTP"),
                    timestampMillis = rowTs,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.OTP,
                    extractedOtp = "482910",
                    classificationSource = "TRAI_OTP"
                )
            )
            notificationHelper.postIncomingSmsNotification(
                messageId = rowMsgId,
                threadKey = rowSender,
                rawAddress = rowSender,
                senderTitle = "HDFC Bank",
                body = "482910 is your HDFC OTP",
                category = SmsCategory.OTP,
                extractedOtp = "482910",
                redactPreviewForAppLock = false
            )
            val rowNotifId = SmsNotificationHelper.notificationIdForMessage(rowMsgId)
            assertNotNull(Shadows.shadowOf(notificationManager).getNotification(rowNotifId))

            withHostActivity { host ->
                var markEnabled by mutableStateOf(true)
                var disabledClicks = 0
                host.setContent {
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            MessagesScreen(
                                selectedCategory = SmsCategory.OTP,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = 1,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                syncProgress = com.example.data.sms.SyncProgressState(),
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
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = false,
                                markOtpReadOnCopy = markEnabled,
                                onMarkThreadRead = { key ->
                                    if (markEnabled) viewModel.markThreadRead(key) else disabledClicks++
                                }
                            )
                        }
                    }
                }
                viewModel.selectCategory(SmsCategory.OTP)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("copy_otp_chip_$rowSender", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
                // First verify markOtpReadOnCopy = false copies OTP without invoking onMarkThreadRead
                composeTestRule.runOnUiThread { markEnabled = false }
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("copy_otp_chip_$rowSender", useUnmergedTree = true).performClick()
                composeTestRule.waitForIdle()
                assertEquals("482910", readClipboardTextOrEmpty())
                assertEquals(0, disabledClicks)

                // Now enable markOtpReadOnCopy = true and tap copy_otp_chip_<threadKey>
                composeTestRule.runOnUiThread { markEnabled = true }
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("copy_otp_chip_$rowSender", useUnmergedTree = true).performClick()
                composeTestRule.waitForIdle()
                assertEquals("482910", readClipboardTextOrEmpty())
                val clipDesc = context.getSystemService(ClipboardManager::class.java).primaryClip?.description
                assertEquals(true, clipDesc?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
            }

            waitForCondition {
                dao.getMessageById(rowMsgId)?.isRead == true &&
                    smsProvider.getReadFlag(rowSysId) == 1 &&
                    Shadows.shadowOf(notificationManager).getNotification(rowNotifId) == null
            }

            // 3. ThreadDetailScreen bubble_copy_otp_<msgId> marks single message read + Telephony.Sms + cancels notif
            val detailSender = "AD-ICICIB-T"
            val detailTs = 1_740_000_200_000L
            val detailSysId = ContentUris.parseId(
                smsProvider.insert(
                    Telephony.Sms.CONTENT_URI,
                    ContentValues().apply {
                        put(Telephony.Sms.ADDRESS, detailSender)
                        put(Telephony.Sms.BODY, "654321 is your ICICI OTP")
                        put(Telephony.Sms.DATE, detailTs)
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                        put(Telephony.Sms.READ, 0)
                    }
                )
            )
            val detailMsg = SmsMessageEntity(
                systemSmsId = detailSysId,
                threadKey = detailSender,
                rawAddress = detailSender,
                body = "654321 is your ICICI OTP",
                bodySha256 = BackupCryptoEngine.sha256Hex("654321 is your ICICI OTP"),
                timestampMillis = detailTs,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.OTP,
                extractedOtp = "654321",
                classificationSource = "TRAI_OTP"
            )
            val detailMsgId = dao.insertMessage(detailMsg)
            val persistedDetailMsg = dao.getMessageById(detailMsgId)!!
            notificationHelper.postIncomingSmsNotification(
                messageId = detailMsgId,
                threadKey = detailSender,
                rawAddress = detailSender,
                senderTitle = "ICICI",
                body = persistedDetailMsg.body,
                category = SmsCategory.OTP,
                extractedOtp = "654321",
                redactPreviewForAppLock = false
            )
            val detailNotifId = SmsNotificationHelper.notificationIdForMessage(detailMsgId)
            assertNotNull(Shadows.shadowOf(notificationManager).getNotification(detailNotifId))

            withHostActivity { host ->
                var bubbleMarkRead = false
                var disabledBubbleMarkCalls = 0
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = detailSender,
                                messages = listOf(persistedDetailMsg),
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success(detailSender)) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                markOtpReadOnCopy = false,
                                onMarkMessageRead = { disabledBubbleMarkCalls++ }
                            )
                        }
                    }
                }
                composeTestRule.onNodeWithTag("bubble_copy_otp_$detailMsgId", useUnmergedTree = true).performClick()
                composeTestRule.waitForIdle()
                assertEquals("654321", readClipboardTextOrEmpty())
                assertEquals(0, disabledBubbleMarkCalls)
                assertFalse(bubbleMarkRead)
            }
            assertFalse(dao.getMessageById(detailMsgId)!!.isRead)

            withHostActivity { host ->
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = detailSender,
                                messages = listOf(persistedDetailMsg),
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success(detailSender)) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                markOtpReadOnCopy = true,
                                onMarkMessageRead = viewModel::markMessageAsRead
                            )
                        }
                    }
                }
                composeTestRule.onNodeWithTag("bubble_copy_otp_$detailMsgId", useUnmergedTree = true).performClick()
            }
            waitForCondition {
                dao.getMessageById(detailMsgId)?.isRead == true &&
                    smsProvider.getReadFlag(detailSysId) == 1 &&
                    Shadows.shadowOf(notificationManager).getNotification(detailNotifId) == null
            }

            // 4. SmsNotificationActionReceiver ACTION_COPY_OTP marks ONLY target messageId read & preserves sibling
            val sameSender = "VM-AXISBK-T"
            val sysId1 = ContentUris.parseId(
                smsProvider.insert(
                    Telephony.Sms.CONTENT_URI,
                    ContentValues().apply {
                        put(Telephony.Sms.ADDRESS, sameSender)
                        put(Telephony.Sms.BODY, "112233 is OTP #1")
                        put(Telephony.Sms.DATE, detailTs + 10_000L)
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                        put(Telephony.Sms.READ, 0)
                    }
                )
            )
            val sysId2 = ContentUris.parseId(
                smsProvider.insert(
                    Telephony.Sms.CONTENT_URI,
                    ContentValues().apply {
                        put(Telephony.Sms.ADDRESS, sameSender)
                        put(Telephony.Sms.BODY, "445566 is OTP #2")
                        put(Telephony.Sms.DATE, detailTs + 20_000L)
                        put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                        put(Telephony.Sms.READ, 0)
                    }
                )
            )
            val msg1Id = dao.insertMessage(
                SmsMessageEntity(
                    systemSmsId = sysId1,
                    threadKey = sameSender,
                    rawAddress = sameSender,
                    body = "112233 is OTP #1",
                    bodySha256 = BackupCryptoEngine.sha256Hex("112233 is OTP #1"),
                    timestampMillis = detailTs + 10_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.OTP,
                    extractedOtp = "112233",
                    classificationSource = "TRAI_OTP"
                )
            )
            val msg2Id = dao.insertMessage(
                SmsMessageEntity(
                    systemSmsId = sysId2,
                    threadKey = sameSender,
                    rawAddress = sameSender,
                    body = "445566 is OTP #2",
                    bodySha256 = BackupCryptoEngine.sha256Hex("445566 is OTP #2"),
                    timestampMillis = detailTs + 20_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.OTP,
                    extractedOtp = "445566",
                    classificationSource = "TRAI_OTP"
                )
            )
            notificationHelper.postIncomingSmsNotification(
                messageId = msg1Id,
                threadKey = sameSender,
                rawAddress = sameSender,
                senderTitle = "Axis Bank",
                body = "112233 is OTP #1",
                category = SmsCategory.OTP,
                extractedOtp = "112233",
                redactPreviewForAppLock = false
            )
            notificationHelper.postIncomingSmsNotification(
                messageId = msg2Id,
                threadKey = sameSender,
                rawAddress = sameSender,
                senderTitle = "Axis Bank",
                body = "445566 is OTP #2",
                category = SmsCategory.OTP,
                extractedOtp = "445566",
                redactPreviewForAppLock = false
            )
            val nid1 = SmsNotificationHelper.notificationIdForMessage(msg1Id)
            val nid2 = SmsNotificationHelper.notificationIdForMessage(msg2Id)
            val notif1 = Shadows.shadowOf(notificationManager).getNotification(nid1)!!
            val notif2 = Shadows.shadowOf(notificationManager).getNotification(nid2)!!

            val shadowApp = Shadows.shadowOf(app as Application)
            shadowApp.clearBroadcastIntents()
            notif1.bigContentView.apply(context, FrameLayout(context))
                .findViewById<TextView>(R.id.notif_btn_copy_otp).performClick()
            val copyIntent1 = shadowApp.broadcastIntents.single { it.action == SmsNotificationHelper.ACTION_COPY_OTP }

            SmsNotificationActionReceiver().onReceive(context, copyIntent1)
            assertEquals("112233", readClipboardTextOrEmpty())
            assertNull(Shadows.shadowOf(notificationManager).getNotification(nid1))
            assertNotNull(Shadows.shadowOf(notificationManager).getNotification(nid2))
            waitForCondition {
                dao.getMessageById(msg1Id)?.isRead == true && smsProvider.getReadFlag(sysId1) == 1
            }
            assertFalse("Sibling OTP #2 must remain unread", dao.getMessageById(msg2Id)!!.isRead)
            assertEquals(0, smsProvider.getReadFlag(sysId2))

            // Disable markOtpReadOnCopy and copy OTP #2 from notification
            app.container.settingsStore.updateSettings { it.copy(markOtpReadOnCopy = false) }
            waitForCondition { !app.container.settingsStore.getSettingsSnapshot().markOtpReadOnCopy }
            shadowApp.clearBroadcastIntents()
            notif2.bigContentView.apply(context, FrameLayout(context))
                .findViewById<TextView>(R.id.notif_btn_copy_otp).performClick()
            val copyIntent2 = shadowApp.broadcastIntents.single { it.action == SmsNotificationHelper.ACTION_COPY_OTP }
            SmsNotificationActionReceiver().onReceive(context, copyIntent2)
            assertEquals("445566", readClipboardTextOrEmpty())
            assertNull(Shadows.shadowOf(notificationManager).getNotification(nid2))
            // Allow receiver goAsync coroutine to settle and verify msg2 remains unread
            Thread.sleep(150)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse(dao.getMessageById(msg2Id)!!.isRead)

            // 5. 60-second clipboard auto-clear (deterministic TestScope + real short-delay path)
            val dispatcher = StandardTestDispatcher()
            val testScope = TestScope(dispatcher)
            OtpClipboardHelper.copyOtpToClipboard(
                context = context,
                otpCode = "918273",
                autoClear = true,
                scopeOverride = testScope
            )
            assertEquals("918273", readClipboardTextOrEmpty())
            testScope.advanceTimeBy(59_000L)
            testScope.runCurrent()
            assertEquals("OTP must remain in clipboard before 60s", "918273", readClipboardTextOrEmpty())
            testScope.advanceTimeBy(1_500L)
            testScope.runCurrent()
            assertTrue("OTP must auto-clear at 60s when unchanged", readClipboardTextOrEmpty().isEmpty())

            // Replacing clipboard before 60s prevents clearing user's newer clip
            val testScope2 = TestScope(StandardTestDispatcher())
            OtpClipboardHelper.copyOtpToClipboard(
                context = context,
                otpCode = "778899",
                autoClear = true,
                scopeOverride = testScope2
            )
            testScope2.advanceTimeBy(30_000L)
            testScope2.runCurrent()
            context.getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("Note", "DO_NOT_CLEAR_ME"))
            testScope2.advanceTimeBy(35_000L)
            testScope2.runCurrent()
            assertEquals("DO_NOT_CLEAR_ME", readClipboardTextOrEmpty())

            // Real coroutine timer sanity check
            OtpClipboardHelper.copyOtpToClipboard(
                context = context,
                otpCode = "554433",
                autoClear = true,
                clearDelayMs = 60L
            )
            assertEquals("554433", readClipboardTextOrEmpty())
            waitForCondition { readClipboardTextOrEmpty().isEmpty() }
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // FEATURE 4: Local Sender Nicknames, MIGRATION_3_4, .trai Backup, All UIs
    // -------------------------------------------------------------------------

    @Test
    fun `feature 4 room MIGRATION_3_4 upgrades v3 vault cleanly and nicknames persist, backup, render, and search without touching Contacts`(): Unit = runBlocking {
        // 1. Room MIGRATION_3_4 from populated v3 schema
        val dbDir = createIsolatedDir("room_mig_3_4")
        val dbPath = File(dbDir, "v3_to_v4.db").absolutePath
        val v3Helper = createV3OpenHelper(dbPath)
        v3Helper.writableDatabase.use { sqlDb ->
            sqlDb.execSQL(
                """
                INSERT INTO sms_messages (
                    id, systemSmsId, threadKey, rawAddress, contactName, body, bodySha256,
                    timestampMillis, isIncoming, isRead, isArchived, category, extractedOtp,
                    confidenceScore, classificationSource, transportType, deliveryStatus, mmsSizeBytes, isHiddenReaction
                ) VALUES (
                    10, 501, 'VM-HDFCBK-T', 'VM-HDFCBK-T', NULL, 'Salary credited INR 85000', 'sha10',
                    1740000000000, 1, 0, 0, 'TRANSACTIONAL', NULL, 0.99, 'TRAI_HEADER', 'SMS', 'NONE', 0, 0
                )
                """.trimIndent()
            )
            sqlDb.execSQL("INSERT INTO pinned_threads (threadKey, pinnedAtMillis) VALUES ('VM-HDFCBK-T', 1740000000000)")
            sqlDb.execSQL("INSERT INTO starred_messages (messageId, threadKey, starredAtMillis) VALUES (10, 'VM-HDFCBK-T', 1740000000000)")
        }
        v3Helper.close()

        val v4Db = Room.databaseBuilder(context, TraiSmsDatabase::class.java, dbPath)
            .openHelperFactory(FrameworkSQLiteOpenHelperFactory())
            .addMigrations(TraiSmsDatabase.MIGRATION_1_2, TraiSmsDatabase.MIGRATION_2_3, TraiSmsDatabase.MIGRATION_3_4, TraiSmsDatabase.MIGRATION_4_5, TraiSmsDatabase.MIGRATION_5_6, TraiSmsDatabase.MIGRATION_6_7, TraiSmsDatabase.MIGRATION_7_8, TraiSmsDatabase.MIGRATION_8_9, TraiSmsDatabase.MIGRATION_9_10, TraiSmsDatabase.MIGRATION_10_11)
            .allowMainThreadQueries()
            .build()
        try {
            val msgs = v4Db.smsDao().getAllMessagesSnapshot()
            assertEquals(1, msgs.size)
            assertEquals("Salary credited INR 85000", msgs.single().body)
            assertTrue(v4Db.pinnedThreadDao().isPinned("VM-HDFCBK-T"))
            assertTrue(v4Db.starredMessageDao().isStarred(10L))

            v4Db.senderNicknameDao().upsertNickname(SenderNicknameEntity("VM-HDFCBK-T", "HDFC Salary A/c", 1740000001000L))
            v4Db.mutedThreadDao().muteThread(MutedThreadEntity("VM-HDFCBK-T", autoMarkRead = true, mutedAtMillis = 1740000002000L))
            assertEquals("HDFC Salary A/c", v4Db.senderNicknameDao().getNickname("VM-HDFCBK-T")?.nickname)
            assertTrue(v4Db.mutedThreadDao().isMuted("VM-HDFCBK-T"))
        } finally {
            v4Db.close()
        }

        // 2. Repository nickname CRUD + zero Contacts writes + .trai backup round-trip & legacy compatibility
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()
        val hdfcId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                body = "Acct XX1234 credited INR 50000",
                bodySha256 = BackupCryptoEngine.sha256Hex("Acct XX1234 credited INR 50000"),
                timestampMillis = 1_740_000_001_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "JD-BESCOM-S",
                rawAddress = "JD-BESCOM-S",
                body = "Bill generated for meter 9911",
                bodySha256 = BackupCryptoEngine.sha256Hex("Bill generated for meter 9911"),
                timestampMillis = 1_740_000_002_000L,
                isIncoming = true,
                isRead = true,
                isArchived = true,
                category = SmsCategory.SERVICE
            )
        )
        val numKey = PhoneAndSenderNormalizer.normalizeThreadKey("+919876543210")
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = numKey,
                rawAddress = "+919876543210",
                body = "Gate parcel left at lobby",
                bodySha256 = BackupCryptoEngine.sha256Hex("Gate parcel left at lobby"),
                timestampMillis = 1_740_000_003_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL
            )
        )
        repo.toggleStarMessage(hdfcId, "VM-HDFCBK-T")
        repo.setSenderNickname("VM-HDFCBK-T", "HDFC Salary A/c")
        repo.setSenderNickname("JD-BESCOM-S", "Home Electricity")
        repo.setSenderNickname("+919876543210", "Building Security / Delivery")
        repo.setThreadMuted(numKey, muted = true, autoMarkRead = false)

        // Verify zero Contacts writes
        assertEquals(0, contactsProvider.insertCount.get())
        assertEquals(0, contactsProvider.updateCount.get())
        assertEquals(0, contactsProvider.deleteCount.get())

        // Verify searchActiveThreads matches nickname when body lacks search word
        val salaryMatches = repo.searchActiveThreads("Salary").first()
        assertEquals(listOf("VM-HDFCBK-T"), salaryMatches.map { it.threadKey })
        assertEquals("HDFC Salary A/c", salaryMatches.single().customNickname)

        // Backup & restore round-trip preserving formatVersion = 1, nicknames, and muted threads
        val backupFile = File(createIsolatedDir("trai_backup_v4"), "vault.trai")
        val exportRes = repo.exportEncryptedBackupToUri(Uri.fromFile(backupFile), "StrongVault#2026")
        assertTrue(exportRes.isSuccess)
        val decryptedPayload = BackupCryptoEngine.decryptPayload(backupFile.readBytes(), "StrongVault#2026")
        assertEquals(1, decryptedPayload.formatVersion)
        assertEquals(3, decryptedPayload.senderNicknames.size)
        assertEquals(1, decryptedPayload.mutedThreads.size)

        repo.deleteAllMessagesInApp()
        assertTrue(app.container.database.senderNicknameDao().getAllNicknames().isEmpty())
        assertTrue(app.container.database.mutedThreadDao().getAllMutedThreads().isEmpty())

        val restoreRes = repo.restoreEncryptedBackupFromUri(Uri.fromFile(backupFile), "StrongVault#2026")
        assertTrue(restoreRes.isSuccess)
        assertEquals("HDFC Salary A/c", app.container.database.senderNicknameDao().getNickname("VM-HDFCBK-T")?.nickname)
        assertEquals("Home Electricity", app.container.database.senderNicknameDao().getNickname("JD-BESCOM-S")?.nickname)
        assertEquals("Building Security / Delivery", app.container.database.senderNicknameDao().getNickname(numKey)?.nickname)
        assertTrue(app.container.database.mutedThreadDao().isMuted(numKey))

        // Verify legacy v1/v2/v3 .trai backup payload (no senderNicknames/mutedThreads fields) still restores cleanly
        val legacyJson = """
            {
              "formatVersion": 1,
              "createdAtMillis": 1700000000000,
              "messages": [
                {
                  "threadKey": "AX-OLDMSG-S",
                  "rawAddress": "AX-OLDMSG-S",
                  "body": "Legacy v1 backup message",
                  "bodySha256": "${BackupCryptoEngine.sha256Hex("Legacy v1 backup message")}",
                  "timestampMillis": 1700000000000,
                  "isIncoming": true,
                  "isRead": true,
                  "isArchived": false,
                  "category": "SERVICE"
                }
              ],
              "senderRules": []
            }
        """.trimIndent()
        val legacyDecoded = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
            .decodeFromString(com.example.data.crypto.EncryptedBackupPayload.serializer(), legacyJson)
        val legacyFile = File(createIsolatedDir("trai_legacy"), "legacy.trai")
        legacyFile.writeBytes(BackupCryptoEngine.encryptPayload(legacyDecoded, "LegacyPass!1"))
        val legacyRestore = repo.restoreEncryptedBackupFromUri(Uri.fromFile(legacyFile), "LegacyPass!1")
        assertTrue(legacyRestore.isSuccess)
        assertEquals(1, legacyRestore.getOrNull()?.insertedCount)

        // 3. UI rendering across ThreadRowItem (MessagesScreen), ThreadDetailScreen, ArchiveScreen, StarredVaultScreen
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            // MessagesScreen: ThreadRowItem shows nickname + raw subtitle + long-press Edit Nickname dialog
            withHostActivity { host ->
                host.setContent {
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            MessagesScreen(
                                selectedCategory = SmsCategory.TRANSACTIONAL,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = 3,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                syncProgress = com.example.data.sms.SyncProgressState(),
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
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = false,
                                onSetSenderNickname = viewModel::setSenderNickname,
                                onClearSenderNickname = viewModel::clearSenderNickname
                            )
                        }
                    }
                }
                viewModel.selectCategory(SmsCategory.TRANSACTIONAL)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("HDFC Salary A/c").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("HDFC Salary A/c").assertIsDisplayed()
                composeTestRule.onNodeWithTag("thread_nickname_subtitle_VM-HDFCBK-T", useUnmergedTree = true).assertIsDisplayed()

                composeTestRule.onNodeWithTag("thread_row_VM-HDFCBK-T").onChild()
                    .performSemanticsAction(SemanticsActions.OnLongClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("edit_nickname_thread_action").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("edit_nickname_thread_action")
                    .performSemanticsAction(SemanticsActions.OnClick)
                val nickDlg = awaitLatestShadowDialog("sender_nickname_dialog")
                try {
                    assertNotNull(findDialogNodeByTag(nickDlg, "sender_nickname_dialog"))
                    setDialogTextByTag(host, nickDlg, "sender_nickname_input", "HDFC Primary Salary")
                    clickDialogNodeByTag(host, nickDlg, "sender_nickname_save_button")
                    awaitDialogDismissed(nickDlg)
                } finally {
                    runCatching { if (nickDlg.isShowing) nickDlg.dismiss() }
                    ShadowDialog.reset()
                }
            }
            waitForCondition {
                app.container.database.senderNicknameDao().getNickname("VM-HDFCBK-T")?.nickname == "HDFC Primary Salary"
            }

            // ThreadDetailScreen: shows nickname + subtitle, overflow -> edit nickname -> clear
            withHostActivity { host ->
                host.setContent {
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    val threadMsgs by viewModel.observeThreadMessages("VM-HDFCBK-T").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "VM-HDFCBK-T",
                                messages = threadMsgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("VM-HDFCBK-T")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                customNickname = nicknames["VM-HDFCBK-T"],
                                onSetSenderNickname = { nick -> viewModel.setSenderNickname("VM-HDFCBK-T", nick) },
                                onClearSenderNickname = { viewModel.clearSenderNickname("VM-HDFCBK-T") }
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_detail_nickname_subtitle").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("HDFC Primary Salary").assertIsDisplayed()
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_edit_nickname_action").fetchSemanticsNodes().isNotEmpty()
                }
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("thread_edit_nickname_action")
                    .performSemanticsAction(SemanticsActions.OnClick)
                val clearNickDlg = awaitLatestShadowDialog("sender_nickname_dialog")
                try {
                    assertNotNull(findDialogNodeByTag(clearNickDlg, "sender_nickname_dialog"))
                    clickDialogNodeByTag(host, clearNickDlg, "sender_nickname_clear_button")
                    awaitDialogDismissed(clearNickDlg)
                } finally {
                    runCatching { if (clearNickDlg.isShowing) clearNickDlg.dismiss() }
                    ShadowDialog.reset()
                }
            }
            waitForCondition {
                app.container.database.senderNicknameDao().getNickname("VM-HDFCBK-T") == null
            }

            // Re-set nickname for StarredVaultScreen check + test ArchiveScreen nickname display & search
            repo.setSenderNickname("VM-HDFCBK-T", "HDFC Vault Alias")
            withHostActivity { host ->
                host.setContent {
                    val archived by viewModel.archivedThreads.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ArchiveScreen(
                                archivedThreads = archived,
                                onOpenThread = {},
                                onSetThreadArchived = { _, _ -> },
                                onSetThreadsArchived = { _, _ -> },
                                onDeleteThreads = {},
                                onAssignSenderCategory = { _, _, _, _ -> }
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Home Electricity").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_nickname_subtitle_JD-BESCOM-S", useUnmergedTree = true).assertIsDisplayed()
                composeTestRule.onNodeWithTag("archive_search_input").performTextInput("Electricity")
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithText("Home Electricity").assertIsDisplayed()
            }

            val restoredHdfcId = dao.getMessagesInThreadSnapshot("VM-HDFCBK-T").first().id
            withHostActivity { host ->
                host.setContent {
                    val starred by viewModel.starredMessages.collectAsStateWithLifecycle()
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            StarredVaultScreen(
                                starredMessages = starred,
                                onBack = {},
                                onOpenThread = {},
                                onUnstarMessage = {},
                                nicknamesBySender = nicknames
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("HDFC Vault Alias").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("starred_nickname_subtitle_$restoredHdfcId", useUnmergedTree = true).assertIsDisplayed()
            }

            assertEquals(0, contactsProvider.insertCount.get())
            assertEquals(0, contactsProvider.updateCount.get())
            assertEquals(0, contactsProvider.deleteCount.get())
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // FEATURE 5: 1-Tap Quick-Reply Templates & Delivery/Busy Chips
    // -------------------------------------------------------------------------

    @Test
    fun `feature 5 quick-reply templates render in reply-capable threads and support add edit reorder delete reset in SettingsScreen`(): Unit = runBlocking {
        assertEquals(
            listOf(
                "Leave parcel at the door",
                "In a meeting, will call back",
                "On my way",
                "Thanks!"
            ),
            AppSettings.DEFAULT_QUICK_REPLY_TEMPLATES
        )

        val personalMsg = SmsMessageEntity(
            id = 501L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            body = "At your gate with parcel",
            bodySha256 = "p501",
            timestampMillis = 1_740_000_000_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.PERSONAL
        )
        val promoHeaderMsg = SmsMessageEntity(
            id = 502L,
            threadKey = "VM-HDFCBK-T",
            rawAddress = "VM-HDFCBK-T",
            body = "Automated bank alert",
            bodySha256 = "p502",
            timestampMillis = 1_740_000_000_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.TRANSACTIONAL
        )

        val sentBodies = mutableListOf<String>()
        withHostActivity { host ->
            var activeThreadMsgs by mutableStateOf(listOf(personalMsg))
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = activeThreadMsgs.first().threadKey,
                            messages = activeThreadMsgs,
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, text, cb ->
                                sentBodies.add(text)
                                cb(Result.success(activeThreadMsgs.first().threadKey))
                            },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            quickReplyTemplates = AppSettings.DEFAULT_QUICK_REPLY_TEMPLATES
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("quick_reply_strip").assertIsDisplayed()
            composeTestRule.onNodeWithTag("quick_reply_chip_0")
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_reply_input").assertTextContains("Leave parcel at the door")
            assertTrue("Tapping chip body should populate composer without sending yet", sentBodies.isEmpty())

            // Schedule button remains functional alongside quick-reply chip population
            composeTestRule.onNodeWithTag("schedule_sms_button").performClick()
            composeTestRule.onNodeWithTag("schedule_sms_dialog").assertIsDisplayed()
            composeTestRule.onNodeWithTag("schedule_cancel_button").performClick()

            // Standard send button still sends populated replyText
            composeTestRule.onNodeWithTag("thread_send_button").performClick()
            composeTestRule.waitForIdle()
            assertEquals(listOf("Leave parcel at the door"), sentBodies)

            // 1-tap send icon sends template immediately
            composeTestRule.onNodeWithTag("quick_reply_strip").performScrollToNode(hasTestTag("quick_reply_chip_2"))
            composeTestRule.onNodeWithTag("quick_reply_send_2", useUnmergedTree = true).performClick()
            composeTestRule.waitForIdle()
            assertEquals(listOf("Leave parcel at the door", "On my way"), sentBodies)

            // Alphanumeric one-way header hides quick_reply_strip
            composeTestRule.runOnUiThread { activeThreadMsgs = listOf(promoHeaderMsg) }
            composeTestRule.waitForIdle()
            composeTestRule.onAllNodesWithTag("quick_reply_strip").assertCountEquals(0)
        }

        // SettingsScreen CRUD + EncryptedSettingsStore persistence
        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 0,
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
                            onDeleteAllMessagesInApp = {},
                            onAddQuickReplyTemplate = viewModel::addQuickReplyTemplate,
                            onUpdateQuickReplyTemplate = viewModel::updateQuickReplyTemplate,
                            onMoveQuickReplyTemplateUp = viewModel::moveQuickReplyTemplateUp,
                            onDeleteQuickReplyTemplate = viewModel::deleteQuickReplyTemplate,
                            onResetQuickReplyTemplates = viewModel::resetQuickReplyTemplates
                        )
                    }
                }
                composeTestRule.onNodeWithTag("settings_quick_replies_card").performScrollTo().assertIsDisplayed()
                composeTestRule.onNodeWithTag("quick_reply_input").performScrollTo().performTextInput("Call you in 5 mins")
                composeTestRule.onNodeWithTag("quick_reply_add_button").performScrollTo().performClick()
            }
            waitForCondition {
                app.container.settingsStore.getSettingsSnapshot().quickReplyTemplates.lastOrNull() == "Call you in 5 mins"
            }

            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 0,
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
                            onDeleteAllMessagesInApp = {},
                            onAddQuickReplyTemplate = viewModel::addQuickReplyTemplate,
                            onUpdateQuickReplyTemplate = viewModel::updateQuickReplyTemplate,
                            onMoveQuickReplyTemplateUp = viewModel::moveQuickReplyTemplateUp,
                            onDeleteQuickReplyTemplate = viewModel::deleteQuickReplyTemplate,
                            onResetQuickReplyTemplates = viewModel::resetQuickReplyTemplates
                        )
                    }
                }
                // Move index 1 up -> swaps item 1 and item 0
                composeTestRule.onNodeWithTag("quick_reply_move_up_1").performScrollTo().performClick()
                composeTestRule.waitForIdle()
            }
            waitForCondition {
                app.container.settingsStore.getSettingsSnapshot().quickReplyTemplates.firstOrNull() == "In a meeting, will call back"
            }

            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 0,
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
                            onDeleteAllMessagesInApp = {},
                            onAddQuickReplyTemplate = viewModel::addQuickReplyTemplate,
                            onUpdateQuickReplyTemplate = viewModel::updateQuickReplyTemplate,
                            onMoveQuickReplyTemplateUp = viewModel::moveQuickReplyTemplateUp,
                            onDeleteQuickReplyTemplate = viewModel::deleteQuickReplyTemplate,
                            onResetQuickReplyTemplates = viewModel::resetQuickReplyTemplates
                        )
                    }
                }
                // Edit item 0
                composeTestRule.onNodeWithTag("quick_reply_edit_0").performScrollTo()
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("quick_reply_edit_0")
                    .performSemanticsAction(SemanticsActions.OnClick)
                val editQuickReplyDlg = awaitLatestShadowDialog()
                try {
                    val dlgTexts = collectDialogTexts(editQuickReplyDlg)
                    assertTrue("Expected 'Edit Quick Reply' title, got: $dlgTexts", dlgTexts.any { it == "Edit Quick Reply" })
                    val editableNode = findDialogEditableNode(editQuickReplyDlg)
                        ?: throw AssertionError("Expected OutlinedTextField in Edit Quick Reply dialog")
                    val initialEditText = editableNode.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
                    assertEquals("In a meeting, will call back", initialEditText)
                    setDialogNodeText(host, editableNode, "In a call now")
                    clickDialogClickableByText(host, editQuickReplyDlg, "Save")
                    awaitDialogDismissed(editQuickReplyDlg)
                } finally {
                    runCatching { if (editQuickReplyDlg.isShowing) editQuickReplyDlg.dismiss() }
                    ShadowDialog.reset()
                }
            }
            waitForCondition {
                app.container.settingsStore.getSettingsSnapshot().quickReplyTemplates.firstOrNull() == "In a call now"
            }

            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 0,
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
                            onDeleteAllMessagesInApp = {},
                            onAddQuickReplyTemplate = viewModel::addQuickReplyTemplate,
                            onUpdateQuickReplyTemplate = viewModel::updateQuickReplyTemplate,
                            onMoveQuickReplyTemplateUp = viewModel::moveQuickReplyTemplateUp,
                            onDeleteQuickReplyTemplate = viewModel::deleteQuickReplyTemplate,
                            onResetQuickReplyTemplates = viewModel::resetQuickReplyTemplates
                        )
                    }
                }
                composeTestRule.onNodeWithTag("quick_reply_delete_0").performScrollTo().performClick()
            }
            waitForCondition {
                "In a call now" !in app.container.settingsStore.getSettingsSnapshot().quickReplyTemplates
            }

            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 0,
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
                            onDeleteAllMessagesInApp = {},
                            onAddQuickReplyTemplate = viewModel::addQuickReplyTemplate,
                            onUpdateQuickReplyTemplate = viewModel::updateQuickReplyTemplate,
                            onMoveQuickReplyTemplateUp = viewModel::moveQuickReplyTemplateUp,
                            onDeleteQuickReplyTemplate = viewModel::deleteQuickReplyTemplate,
                            onResetQuickReplyTemplates = viewModel::resetQuickReplyTemplates
                        )
                    }
                }
                composeTestRule.onNodeWithTag("quick_reply_reset_button").performScrollTo().performClick()
            }
            waitForCondition {
                app.container.settingsStore.getSettingsSnapshot().quickReplyTemplates == AppSettings.DEFAULT_QUICK_REPLY_TEMPLATES
            }
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // FEATURE 6: Power Search Filter Pills
    // -------------------------------------------------------------------------

    @Test
    fun `feature 6 power search filter pills support chip-only and combined query filtering across all criteria`(): Unit = runBlocking {
        // 1. Deterministic date range unit check with fixed mid-month timestamp (2026-11-18 14:00 UTC)
        val nov18Cal = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.NOVEMBER, 18, 14, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val fixedNow = nov18Cal.timeInMillis
        val todayMsg = SmsMessageEntity(
            id = 1L, threadKey = "T_TODAY", rawAddress = "+919800000001",
            body = "Paid ₹499 today", bodySha256 = "1", timestampMillis = fixedNow - 3_600_000L,
            isIncoming = true, isRead = false, category = SmsCategory.TRANSACTIONAL
        )
        val threeDaysAgoMsg = SmsMessageEntity(
            id = 2L, threadKey = "T_7D", rawAddress = "+919800000002",
            body = "Order link https://shop.example.com/1", bodySha256 = "2", timestampMillis = fixedNow - 3L * 86_400_000L,
            isIncoming = true, isRead = true, category = SmsCategory.SERVICE
        )
        val tenDaysAgoMsg = SmsMessageEntity(
            id = 3L, threadKey = "T_MONTH", rawAddress = "+919800000003",
            body = "Receipt from Nov 8", bodySha256 = "3", timestampMillis = fixedNow - 10L * 86_400_000L,
            isIncoming = true, isRead = true, category = SmsCategory.TRANSACTIONAL
        )
        val lastMonthMsg = SmsMessageEntity(
            id = 4L, threadKey = "T_OLD", rawAddress = "+919800000004",
            body = "Old Oct message", bodySha256 = "4", timestampMillis = fixedNow - 30L * 86_400_000L,
            isIncoming = true, isRead = true, category = SmsCategory.PERSONAL
        )
        val allUnitMsgs = listOf(todayMsg, threeDaysAgoMsg, tenDaysAgoMsg, lastMonthMsg)
        assertEquals(
            listOf("T_TODAY"),
            PowerSearchMatcher.filterActiveThreads(
                allUnitMsgs, emptySet(), emptySet(), emptyMap(), emptySet(), emptySet(),
                "", PowerSearchFilter(dateRange = SearchDateRange.TODAY), fixedNow
            ).map { it.threadKey }
        )
        assertEquals(
            setOf("T_TODAY", "T_7D"),
            PowerSearchMatcher.filterActiveThreads(
                allUnitMsgs, emptySet(), emptySet(), emptyMap(), emptySet(), emptySet(),
                "", PowerSearchFilter(dateRange = SearchDateRange.LAST_7_DAYS), fixedNow
            ).map { it.threadKey }.toSet()
        )
        assertEquals(
            setOf("T_TODAY", "T_7D", "T_MONTH"),
            PowerSearchMatcher.filterActiveThreads(
                allUnitMsgs, emptySet(), emptySet(), emptyMap(), emptySet(), emptySet(),
                "", PowerSearchFilter(dateRange = SearchDateRange.THIS_MONTH), fixedNow
            ).map { it.threadKey }.toSet()
        )

        // 2. End-to-end Compose + MainViewModel + Room + SmsRepository power search
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val now = System.currentTimeMillis()
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-OTP-T",
                rawAddress = "VM-OTP-T",
                body = "774411 is your OTP",
                bodySha256 = "s_otp",
                timestampMillis = now - 60_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.OTP,
                extractedOtp = "774411"
            )
        )
        val txnMsgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "AD-BANK-T",
                rawAddress = "AD-BANK-T",
                body = "Spent ₹1,250.00 at Coffee Store",
                bodySha256 = "s_txn",
                timestampMillis = now - 120_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        repo.toggleStarMessage(txnMsgId, "AD-BANK-T")
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "JD-LINK-S",
                rawAddress = "JD-LINK-S",
                body = "Track parcel at https://track.example.com/pkg",
                bodySha256 = "s_link",
                timestampMillis = now - 2L * 86_400_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.SERVICE
            )
        )
        val attMsgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9812345678",
                rawAddress = "+919812345678",
                body = "Old photo attached",
                bodySha256 = "s_att",
                timestampMillis = now - 35L * 86_400_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL,
                transportType = "MMS"
            )
        )
        dao.insertAttachments(
            listOf(
                MmsAttachmentEntity(
                    messageId = attMsgId,
                    partIndex = 0,
                    contentType = "image/jpeg",
                    fileName = "receipt.jpg",
                    sizeBytes = 1024L
                )
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            withHostActivity { host ->
                host.setContent {
                    val selectedCat by viewModel.selectedCategory.collectAsStateWithLifecycle()
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val powerThreads by viewModel.powerSearchThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    val query by viewModel.searchQuery.collectAsStateWithLifecycle()
                    val filter by viewModel.searchFilter.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            MessagesScreen(
                                selectedCategory = selectedCat,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = 4,
                                searchQuery = query,
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                syncProgress = com.example.data.sms.SyncProgressState(),
                                isDefaultSmsApp = true,
                                showSetupBanner = false,
                                showEmulatorDemoBanner = false,
                                systemSmsHelper = systemSmsHelper,
                                onSelectCategory = viewModel::selectCategory,
                                onSearchQueryChange = viewModel::updateSearchQuery,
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
                                searchFilter = filter,
                                onSearchFilterChange = viewModel::updateSearchFilter,
                                powerSearchThreads = powerThreads
                            )
                        }
                    }
                }

                // Expand search -> verify all 10 pills exist
                composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
                composeTestRule.onNodeWithTag("inbox_search_input").assertIsDisplayed()
                composeTestRule.onNodeWithTag("search_filter_pills_row").assertIsDisplayed()
                listOf(
                    "search_filter_unread",
                    "search_filter_otp",
                    "search_filter_amount",
                    "search_filter_link",
                    "search_filter_attachments",
                    "search_filter_starred",
                    "search_filter_date_ALL",
                    "search_filter_date_TODAY",
                    "search_filter_date_7D",
                    "search_filter_date_MONTH"
                ).forEach { tag ->
                    composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag(tag))
                    composeTestRule.onNodeWithTag(tag).assertIsDisplayed()
                }

                // Chip-only: Has OTP (empty query)
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_otp"))
                composeTestRule.onNodeWithTag("search_filter_otp").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_VM-OTP-T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("thread_row_AD-BANK-T").assertCountEquals(0)
                composeTestRule.onNodeWithTag("search_filter_otp").performClick()

                // Chip-only: ₹ Amounts + Starred
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_amount"))
                composeTestRule.onNodeWithTag("search_filter_amount").performClick()
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_starred"))
                composeTestRule.onNodeWithTag("search_filter_starred").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_AD-BANK-T").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("thread_row_VM-OTP-T").assertCountEquals(0)
                composeTestRule.onNodeWithTag("search_filter_starred").performClick()
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_amount"))
                composeTestRule.onNodeWithTag("search_filter_amount").performClick()

                // Chip-only: Attachments
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_attachments"))
                composeTestRule.onNodeWithTag("search_filter_attachments").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9812345678").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("search_filter_attachments").performClick()

                // Combined: Unread + Has Link + text query "parcel" -> matches JD-LINK-S, while "Store" -> empty
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_unread"))
                composeTestRule.onNodeWithTag("search_filter_unread").performClick()
                composeTestRule.onNodeWithTag("search_filter_pills_row").performScrollToNode(hasTestTag("search_filter_link"))
                composeTestRule.onNodeWithTag("search_filter_link").performClick()
                composeTestRule.onNodeWithTag("inbox_search_input").performTextReplacement("parcel")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_JD-LINK-S").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("inbox_search_input").performTextReplacement("Store")
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_JD-LINK-S").fetchSemanticsNodes().isEmpty()
                }

                // Collapsing search clears both query and active filters
                composeTestRule.onNodeWithTag("inbox_search_toggle").performClick()
                composeTestRule.waitForIdle()
            }
            waitForCondition {
                viewModel.searchQuery.value.isEmpty() && !viewModel.searchFilter.value.hasActiveFilters()
            }
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // FEATURE 7: Sender Mute & One-Tap TRAI 1909 DND Spam Reporter
    // -------------------------------------------------------------------------

    @Test
    fun `feature 7 sender mute suppresses notifications and supports auto-read while 1909 DND reporter confirms before sending`(): Unit = runBlocking {
        val repo = app.container.smsRepository
        val dao = app.container.database.smsDao()

        // 1. TraiDndReporter offline format verification
        val tsReport = 1_740_000_000_000L
        val expectedDate = TraiDndReporter.formatDateDdMmYy(tsReport)
        assertEquals(
            "Unsolicited loan or credit offer SMS, VM-LOANSP-P, $expectedDate",
            TraiDndReporter.formatComplaintSms("Unsolicited loan or credit offer SMS", "VM-LOANSP-P", tsReport)
        )
        assertEquals(
            "Spam call back; prize, 9811223344, $expectedDate",
            TraiDndReporter.formatComplaintSms("Spam call back, prize", "+919811223344", tsReport)
        )

        // 2. Seed muted personal sender + incoming promo & unknown messages
        val mutedSender = "+919855001122"
        val mutedKey = PhoneAndSenderNormalizer.normalizeThreadKey(mutedSender)
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = mutedKey,
                rawAddress = mutedSender,
                body = "Initial chat",
                bodySha256 = "m_init",
                timestampMillis = 1_740_000_000_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            // Mute from MessagesScreen long-press -> verifies thread_muted_badge_<threadKey>
            withHostActivity { host ->
                host.setContent {
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            MessagesScreen(
                                selectedCategory = SmsCategory.PERSONAL,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = 1,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                syncProgress = com.example.data.sms.SyncProgressState(),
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
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = false,
                                onToggleMuteThread = viewModel::toggleMuteThread
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_row_$mutedKey").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_$mutedKey").onChild()
                    .performSemanticsAction(SemanticsActions.OnLongClick)
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("mute_thread_action").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("mute_thread_action").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_muted_badge_$mutedKey", useUnmergedTree = true)
                        .fetchSemanticsNodes().isNotEmpty()
                }
            }
            assertTrue(app.container.database.mutedThreadDao().isMuted(mutedKey))

            // Incoming SMS & MMS while muted -> persisted in Room, ZERO notifications posted
            notificationManager.cancelAll()
            repo.handleIncomingSms(mutedSender, "Muted SMS #1", 1_740_000_050_000L)
            val mutedMsgs1 = dao.getMessagesInThreadSnapshot(mutedKey)
            assertTrue(mutedMsgs1.any { it.body == "Muted SMS #1" && !it.isRead })
            assertEquals(0, notificationManager.activeNotifications.size)

            app.container.settingsStore.updateSettings { it.copy(autoDownloadMms = false) }
            val mutedMmsPdu = buildBinaryNotificationIndPdu(
                transactionId = "tx_muted_mms",
                fromAddress = mutedSender,
                subject = "Muted MMS",
                sizeBytes = 2048L,
                epochSeconds = 1_740_000_060L
            )
            repo.handleIncomingMmsWapPush(mutedMmsPdu, timestampMillis = 1_740_000_060_000L)
            assertNotNull(dao.getMessageByTransactionId("tx_muted_mms"))
            assertEquals(0, notificationManager.activeNotifications.size)

            // Toggle autoMarkMutedRead in SettingsScreen -> incoming SMS from muted sender is auto-marked read & silent
            withHostActivity { host ->
                host.setContent {
                    val settings by viewModel.settings.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        SettingsScreen(
                            settings = settings,
                            isDefaultSmsApp = true,
                            detectedRegionLabel = "IN",
                            totalMessageCount = 1,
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
                            onDeleteAllMessagesInApp = {},
                            onUpdateAutoMarkMutedRead = viewModel::updateAutoMarkMutedRead
                        )
                    }
                }
                composeTestRule.onNodeWithTag("settings_mute_dnd_card").performScrollTo().assertIsDisplayed()
                composeTestRule.onNodeWithTag("toggle_auto_mark_muted_read").performScrollTo().performClick()
            }
            waitForCondition { app.container.settingsStore.getSettingsSnapshot().autoMarkMutedRead }

            repo.handleIncomingSms(mutedSender, "Muted SMS #2 auto-read", 1_740_000_070_000L)
            val autoReadMsg = dao.getMessagesInThreadSnapshot(mutedKey).first { it.body == "Muted SMS #2 auto-read" }
            assertTrue(autoReadMsg.isRead)
            assertEquals(0, notificationManager.activeNotifications.size)

            // Unmute from ThreadDetailScreen overflow -> new incoming SMS posts notification again
            withHostActivity { host ->
                host.setContent {
                    val mutedKeys by viewModel.mutedThreadKeys.collectAsStateWithLifecycle()
                    val msgs by viewModel.observeThreadMessages(mutedKey).collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = mutedKey,
                                messages = msgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success(mutedKey)) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                isMuted = mutedKey in mutedKeys,
                                onToggleMute = { viewModel.toggleMuteThread(mutedKey) }
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_detail_muted_badge").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_mute_toggle_action").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_detail_muted_badge").fetchSemanticsNodes().isEmpty()
                }
            }
            assertFalse(app.container.database.mutedThreadDao().isMuted(mutedKey))
            repo.handleIncomingSms(mutedSender, "Unmuted SMS notification", 1_740_000_080_000L)
            assertEquals(1, notificationManager.activeNotifications.size)

            // 3. One-Tap TRAI 1909 DND Reporter UI flow
            val promoMsgId = dao.insertMessage(
                SmsMessageEntity(
                    threadKey = "VM-LOANSP-P",
                    rawAddress = "VM-LOANSP-P",
                    body = "Pre-approved instant personal loan at 0% fee!",
                    bodySha256 = "dnd_promo",
                    timestampMillis = tsReport,
                    isIncoming = true,
                    isRead = true,
                    category = SmsCategory.PROMOTIONAL
                )
            )
            val unknownMsgId = dao.insertMessage(
                SmsMessageEntity(
                    threadKey = "NUM_9811223344",
                    rawAddress = "+919811223344",
                    body = "Win cash jackpot now!",
                    bodySha256 = "dnd_unk",
                    timestampMillis = tsReport,
                    isIncoming = true,
                    isRead = true,
                    category = SmsCategory.UNKNOWN
                )
            )
            val personalMsgId = dao.insertMessage(
                SmsMessageEntity(
                    threadKey = "NUM_9811223344",
                    rawAddress = "+919811223344",
                    body = "Outgoing hello",
                    bodySha256 = "dnd_out",
                    timestampMillis = tsReport + 1000L,
                    isIncoming = false,
                    isRead = true,
                    category = SmsCategory.PERSONAL
                )
            )

            withHostActivity { host ->
                host.setContent {
                    val promoMsgs by viewModel.observeThreadMessages("VM-LOANSP-P").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "VM-LOANSP-P",
                                messages = promoMsgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("VM-LOANSP-P")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                onReportDnd1909 = { body, onResult ->
                                    viewModel.sendSms(TraiDndReporter.TRAI_DND_SHORTCODE, body, onResult)
                                }
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("report_dnd_1909_$promoMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                // Cancel in dialog MUST NOT send SMS to 1909
                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("report_dnd_1909_$promoMsgId")
                    .performSemanticsAction(SemanticsActions.OnClick)
                val promoDndDlg = awaitLatestShadowDialog("dnd_1909_confirm_dialog")
                try {
                    assertNotNull(findDialogNodeByTag(promoDndDlg, "dnd_1909_confirm_dialog"))
                    val previewText = getDialogNodeText(promoDndDlg, "dnd_1909_preview_text")
                    assertTrue("Expected preview to contain VM-LOANSP-P, got: $previewText", previewText.contains("VM-LOANSP-P"))
                    clickDialogNodeByTag(host, promoDndDlg, "dnd_1909_cancel_button")
                    awaitDialogDismissed(promoDndDlg)
                } finally {
                    runCatching { if (promoDndDlg.isShowing) promoDndDlg.dismiss() }
                    ShadowDialog.reset()
                }
                flushMainLooperAndSnapshots()
            }
            assertTrue(dao.getMessagesInThreadSnapshot("1909").isEmpty())

            // Unknown thread: confirm send -> sends complaint SMS to 1909
            withHostActivity { host ->
                host.setContent {
                    val unkMsgs by viewModel.observeThreadMessages("NUM_9811223344").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "NUM_9811223344",
                                messages = unkMsgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("NUM_9811223344")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                onReportDnd1909 = { body, onResult ->
                                    viewModel.sendSms(TraiDndReporter.TRAI_DND_SHORTCODE, body, onResult)
                                }
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("report_dnd_1909_$unknownMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                // Outgoing PERSONAL message must NOT expose report_dnd_1909
                composeTestRule.onAllNodesWithTag("report_dnd_1909_$personalMsgId").assertCountEquals(0)

                ShadowDialog.reset()
                composeTestRule.onNodeWithTag("report_dnd_1909_$unknownMsgId")
                    .performSemanticsAction(SemanticsActions.OnClick)
                val unkDndDlg = awaitLatestShadowDialog("dnd_1909_confirm_dialog")
                try {
                    assertNotNull(findDialogNodeByTag(unkDndDlg, "dnd_1909_confirm_dialog"))
                    setDialogTextByTag(host, unkDndDlg, "dnd_1909_description_input", "Spam lottery SMS")
                    val previewText = getDialogNodeText(unkDndDlg, "dnd_1909_preview_text")
                    assertTrue(
                        "Expected preview to contain 'Spam lottery SMS, 9811223344, $expectedDate', got: $previewText",
                        previewText.contains("Spam lottery SMS, 9811223344, $expectedDate")
                    )
                    clickDialogNodeByTag(host, unkDndDlg, "dnd_1909_send_button")
                    awaitDialogDismissed(unkDndDlg)
                } finally {
                    runCatching { if (unkDndDlg.isShowing) unkDndDlg.dismiss() }
                    ShadowDialog.reset()
                }
            }
            waitForCondition {
                dao.getMessagesInThreadSnapshot("1909").any {
                    !it.isIncoming && it.rawAddress == "1909" &&
                        it.body == "Spam lottery SMS, 9811223344, $expectedDate"
                }
            }
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // FEATURE 8: Offline PDF & CSV Export (Expense Receipts & Transcripts)
    // -------------------------------------------------------------------------

    @Test
    fun `feature 8 offline PDF CSV TXT export, CSV injection neutralization, FileProvider share, and SAF flows work end-to-end`(): Unit = runBlocking {
        // 1. Direct MessageExportEngine multi-page PDF, RFC-4180 CSV + formula neutralization, TXT, and FileProvider share
        val multiPageMsgs = (1..65).map { idx ->
            ExportableMessage(
                id = idx.toLong(),
                timestampMillis = 1_740_000_000_000L + idx * 60_000L,
                rawAddress = if (idx == 1) "+919876543210" else "VM-HDFCBK-T",
                contactName = null,
                nickname = if (idx == 1) "Security" else "HDFC Salary A/c",
                category = SmsCategory.TRANSACTIONAL,
                isIncoming = idx % 2 == 1,
                extractedOtp = if (idx == 2) "482910" else null,
                body = when (idx) {
                    1 -> "=SUM(A1:A2) paid ₹1,499.00, \"quoted\""
                    2 -> "@cmd|'/C calc'!A0 OTP 482910"
                    3 -> "+1+1 INR 2500.50"
                    4 -> "-2+3 debit"
                    else -> "Txn #$idx Rs. ${100 + idx}.00"
                }
            )
        }
        val pdfOut = ByteArrayOutputStream()
        MessageExportEngine.exportToPdf("TRAISms Expense Report", multiPageMsgs, pdfOut)
        val pdfText = String(pdfOut.toByteArray(), Charsets.ISO_8859_1)
        assertTrue(pdfText.startsWith("%PDF-"))
        assertTrue(pdfText.contains("%%EOF"))
        assertTrue(pdfText.contains("xref"))
        assertTrue(pdfText.contains("startxref"))
        assertTrue(pdfText.contains("INR 1,499.00"))
        assertTrue(Regex("/Count ([2-9]|\\d{2,})").containsMatchIn(pdfText))

        val csvOut = ByteArrayOutputStream()
        MessageExportEngine.exportToCsv(multiPageMsgs.take(4), csvOut)
        val csvText = csvOut.toString(Charsets.UTF_8.name())
        val csvLines = csvText.trimEnd().split("\r\n")
        assertEquals(
            "timestamp_millis,iso_datetime,sender,nickname,category,direction,extracted_amount,extracted_otp,body",
            csvLines.first()
        )
        assertTrue("Valid E.164 sender phone must remain unprefixed", csvLines[1].contains(",+919876543210,"))
        assertTrue("Leading = formula must be neutralized", csvLines[1].contains("\"'=SUM(A1:A2) paid ₹1,499.00, \"\"quoted\"\"\""))
        assertTrue("Extracted amount must be populated", csvLines[1].contains(",\"₹1,499.00\","))
        assertTrue("Leading @ must be neutralized", csvLines[2].contains(",'@cmd|'/C calc'!A0 OTP 482910"))
        assertTrue("Leading + formula must be neutralized", csvLines[3].contains(",'+1+1 INR 2500.50"))
        assertTrue("Leading - formula must be neutralized", csvLines[4].contains(",'-2+3 debit"))

        val txtOut = ByteArrayOutputStream()
        MessageExportEngine.exportToTxt("Transcript", multiPageMsgs.take(1), txtOut)
        val txtText = txtOut.toString(Charsets.UTF_8.name())
        assertTrue(txtText.contains("Security (+919876543210)"))
        assertTrue(txtText.contains("Amount: ₹1,499.00"))

        val shareRes = MessageExportEngine.stageExportForShare(
            context = context,
            format = ExportFormat.PDF,
            fileNamePrefix = "receipts",
            title = "TRAISms Receipts",
            messages = multiPageMsgs.take(3)
        )
        assertTrue(shareRes.isSuccess)
        val shareUri = shareRes.getOrThrow()
        assertEquals("content", shareUri.scheme)
        assertEquals("com.traisms.app.mmsfileprovider", shareUri.authority)
        val readBackPdf = context.contentResolver.openInputStream(shareUri)!!.use { it.readBytes() }
        assertTrue(String(readBackPdf, Charsets.ISO_8859_1).startsWith("%PDF-"))

        // 2. End-to-end UI SAF + Share export from ThreadDetailScreen, StarredVaultScreen, and MessagesScreen (Txn)
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val txnMsgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                body = "Debited Rs. 1,499.00 at Grocery Mart",
                bodySha256 = "exp_txn",
                timestampMillis = 1_740_000_000_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        repo.toggleStarMessage(txnMsgId, "VM-HDFCBK-T")
        repo.setSenderNickname("VM-HDFCBK-T", "HDFC Expense Card")

        val exportOutDir = createIsolatedDir("saf_exports")
        var nextSafTargetFile = File(exportOutDir, "thread_export.pdf")
        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, Uri.fromFile(nextSafTargetFile) as O)
                }
            }
        }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val shadowApp = Shadows.shadowOf(app as Application)
        try {
            // 2a. ThreadDetailScreen: Save PDF + Share CSV
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("VM-HDFCBK-T").collectAsStateWithLifecycle(emptyList())
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                            Box(modifier = Modifier.size(411.dp, 914.dp)) {
                                ThreadDetailScreen(
                                    threadKey = "VM-HDFCBK-T",
                                    messages = msgs,
                                    onBack = {},
                                    onMarkThreadRead = {},
                                    onSendReply = { _, _, cb -> cb(Result.success("VM-HDFCBK-T")) },
                                    onDeleteSingleMessage = {},
                                    onToggleArchive = { _, _ -> },
                                    onAssignCategory = { _, _, _, _ -> },
                                    customNickname = nicknames["VM-HDFCBK-T"],
                                    onWriteExportToUri = viewModel::writeExportToUri,
                                    onShareExport = viewModel::shareExport
                                )
                            }
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$txnMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_options_dialog").assertIsDisplayed()
                composeTestRule.onNodeWithTag("export_save_txt_button").performScrollTo().assertIsDisplayed()
                composeTestRule.onNodeWithTag("export_save_pdf_button").performScrollTo().performClick()
            }
            waitForCondition { nextSafTargetFile.exists() && nextSafTargetFile.length() > 64L }
            assertTrue(String(nextSafTargetFile.readBytes(), Charsets.ISO_8859_1).startsWith("%PDF-"))

            // ThreadDetailScreen Share PDF -> Intent.ACTION_CHOOSER wrapping ACTION_SEND
            while (shadowApp.nextStartedActivity != null) { /* drain */ }
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("VM-HDFCBK-T").collectAsStateWithLifecycle(emptyList())
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                            Box(modifier = Modifier.size(411.dp, 914.dp)) {
                                ThreadDetailScreen(
                                    threadKey = "VM-HDFCBK-T",
                                    messages = msgs,
                                    onBack = {},
                                    onMarkThreadRead = {},
                                    onSendReply = { _, _, cb -> cb(Result.success("VM-HDFCBK-T")) },
                                    onDeleteSingleMessage = {},
                                    onToggleArchive = { _, _ -> },
                                    onAssignCategory = { _, _, _, _ -> },
                                    customNickname = nicknames["VM-HDFCBK-T"],
                                    onWriteExportToUri = viewModel::writeExportToUri,
                                    onShareExport = viewModel::shareExport
                                )
                            }
                        }
                    }
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_share_pdf_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val chooserIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
            @Suppress("DEPRECATION")
            val wrappedSend = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            assertNotNull(wrappedSend)
            assertEquals(Intent.ACTION_SEND, wrappedSend!!.action)
            assertEquals("application/pdf", wrappedSend.type)
            assertTrue((wrappedSend.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            // 2b. StarredVaultScreen: Save CSV (no TXT option)
            nextSafTargetFile = File(exportOutDir, "starred_export.csv")
            withHostActivity { host ->
                host.setContent {
                    val starred by viewModel.starredMessages.collectAsStateWithLifecycle()
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                            Box(modifier = Modifier.size(411.dp, 914.dp)) {
                                StarredVaultScreen(
                                    starredMessages = starred,
                                    onBack = {},
                                    onOpenThread = {},
                                    onUnstarMessage = {},
                                    nicknamesBySender = nicknames,
                                    onWriteExportToUri = viewModel::writeExportToUri,
                                    onShareExport = viewModel::shareExport
                                )
                            }
                        }
                    }
                }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("starred_vault_item_$txnMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("starred_export_action").performClick()
                composeTestRule.onNodeWithTag("export_options_dialog").assertIsDisplayed()
                composeTestRule.onAllNodesWithTag("export_save_txt_button").assertCountEquals(0)
                composeTestRule.onNodeWithTag("export_save_csv_button").performScrollTo().performClick()
            }
            waitForCondition { nextSafTargetFile.exists() && nextSafTargetFile.length() > 0L }
            val starredCsv = nextSafTargetFile.readText(Charsets.UTF_8)
            assertTrue(starredCsv.contains("HDFC Expense Card"))
            assertTrue(starredCsv.contains("Rs. 1,499.00"))

            // 2c. MessagesScreen Txn tab overflow -> menu_export_category -> CSV with parsed amount
            nextSafTargetFile = File(exportOutDir, "txn_receipts.csv")
            withHostActivity { host ->
                host.setContent {
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                            Box(modifier = Modifier.size(411.dp, 914.dp)) {
                                MessagesScreen(
                                    selectedCategory = SmsCategory.TRANSACTIONAL,
                                    threads = threads,
                                    categoryCounts = counts,
                                    totalMessageCount = 1,
                                    searchQuery = "",
                                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                    syncProgress = com.example.data.sms.SyncProgressState(),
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
                                    onArchiveThread = { _, _ -> },
                                    onDeleteThread = {},
                                    onAssignSenderCategory = { _, _, _, _ -> },
                                    onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                    onRequestCountInCurrentTab = { 0 },
                                    onDeleteAllInApp = {},
                                    onTriggerDeviceSync = {},
                                    onSeedDemoInbox = {},
                                    showUnreadOnly = false,
                                    onRequestExportCategory = viewModel::getExportableMessagesForCategory,
                                    onWriteExportToUri = viewModel::writeExportToUri,
                                    onShareExport = viewModel::shareExport
                                )
                            }
                        }
                    }
                }
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.onNodeWithTag("menu_export_category").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("export_options_dialog").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("export_save_csv_button").performScrollTo().performClick()
            }
            waitForCondition { nextSafTargetFile.exists() && nextSafTargetFile.length() > 0L }
            val txnCsv = nextSafTargetFile.readText(Charsets.UTF_8)
            assertTrue(txnCsv.contains("TRANSACTIONAL"))
            assertTrue(txnCsv.contains("Rs. 1,499.00"))
            assertTrue(txnCsv.contains("Grocery Mart"))
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // Helpers, Compose Sync Rule & Isolated ContentProviders
    // -------------------------------------------------------------------------

    private fun withHostActivity(block: (ComponentActivity) -> Unit) {
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        try {
            scenario.onActivity { activity ->
                block(activity)
            }
        } finally {
            scenario.close()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun createComposeSnapshotSyncRule(): TestRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                flushMainLooperAndSnapshots()
                val mainHandler = Handler(Looper.getMainLooper())
                val applyScheduled = AtomicBoolean(false)
                val observerHandle: ObserverHandle = Snapshot.registerGlobalWriteObserver {
                    if (applyScheduled.compareAndSet(false, true)) {
                        mainHandler.post {
                            applyScheduled.set(false)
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

    private fun awaitLatestShadowDialog(requiredTag: String? = null, timeoutMillis: Long = 15_000L): Dialog {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            composeTestRule.mainClock.advanceTimeByFrame()
            flushMainLooperAndSnapshots()
            val dlg = ShadowDialog.getLatestDialog()
            if (dlg != null && dlg.isShowing) {
                val decor = dlg.window?.decorView
                val rootsReady = decor != null && findViewRoots(decor).isNotEmpty()
                val tagReady = requiredTag == null || findDialogNodeByTag(dlg, requiredTag) != null
                if (rootsReady && tagReady) return dlg
            }
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for ShadowDialog.getLatestDialog(requiredTag=$requiredTag)")
    }

    private fun awaitDialogDismissed(dialog: Dialog, timeoutMillis: Long = 15_000L) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            composeTestRule.mainClock.advanceTimeByFrame()
            flushMainLooperAndSnapshots()
            if (!dialog.isShowing) return
            Thread.sleep(20)
        }
        throw AssertionError("Timed out waiting for dialog dismissal")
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

    private fun findDialogEditableNode(dialog: Dialog): SemanticsNode? {
        val decor = dialog.window?.decorView ?: return null
        for (root in findViewRoots(decor)) {
            val all = mutableListOf<SemanticsNode>()
            collectSemanticsNodes(root.semanticsOwner.rootSemanticsNode, all)
            collectSemanticsNodes(root.semanticsOwner.unmergedRootSemanticsNode, all)
            val hit = all.firstOrNull { SemanticsActions.SetText in it.config }
            if (hit != null) return hit
        }
        return null
    }

    private fun findDialogClickableByText(dialog: Dialog, text: String): SemanticsNode? {
        val decor = dialog.window?.decorView ?: return null
        for (root in findViewRoots(decor)) {
            val all = mutableListOf<SemanticsNode>()
            collectSemanticsNodes(root.semanticsOwner.rootSemanticsNode, all)
            val hit = all.firstOrNull { node ->
                SemanticsActions.OnClick in node.config &&
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
            }
            if (hit != null) return hit
        }
        return null
    }

    private fun getDialogNodeText(dialog: Dialog, tag: String): String {
        val node = findDialogNodeByTag(dialog, tag)
            ?: throw AssertionError("Dialog node with tag '$tag' not found")
        return node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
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

    private fun clickDialogClickableByText(host: ComponentActivity, dialog: Dialog, text: String) {
        val node = findDialogClickableByText(dialog, text)
            ?: throw AssertionError("Dialog clickable node with text '$text' not found")
        val action = node.config.getOrNull(SemanticsActions.OnClick)?.action
            ?: throw AssertionError("Dialog text '$text' has no OnClick action")
        host.runOnUiThread { action.invoke() }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
    }

    private fun setDialogTextByTag(host: ComponentActivity, dialog: Dialog, tag: String, text: String) {
        val node = findDialogNodeByTag(dialog, tag)
            ?: throw AssertionError("Dialog input node with tag '$tag' not found")
        setDialogNodeText(host, node, text)
    }

    private fun setDialogNodeText(host: ComponentActivity, node: SemanticsNode, text: String) {
        val action = node.config.getOrNull(SemanticsActions.SetText)?.action
            ?: throw AssertionError("Dialog input node has no SetText action")
        host.runOnUiThread { action.invoke(AnnotatedString(text)) }
        composeTestRule.mainClock.advanceTimeByFrame()
        flushMainLooperAndSnapshots()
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

    private suspend fun waitForCondition(
        timeoutMillis: Long = 15_000L,
        predicate: suspend () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            runCatching {
                val dispatcher = AndroidUiDispatcher.Main[ContinuationInterceptor]
                if (dispatcher != null) {
                    val callbackField = dispatcher.javaClass.getDeclaredField("dispatchCallback").apply {
                        isAccessible = true
                    }
                    (callbackField.get(dispatcher) as? Runnable)?.run()
                }
            }
            Snapshot.sendApplyNotifications()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not satisfied within ${timeoutMillis}ms", predicate())
    }

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
            val cache = field.get(null) as? MutableMap<*, *>
            if (cache != null) {
                synchronized(cache) { cache.clear() }
            }
        }
    }

    private fun createV3OpenHelper(dbPath: String): SupportSQLiteOpenHelper {
        return FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbPath)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `sms_messages` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `systemSmsId` INTEGER,
                                `threadKey` TEXT NOT NULL,
                                `rawAddress` TEXT NOT NULL,
                                `contactName` TEXT,
                                `body` TEXT NOT NULL,
                                `bodySha256` TEXT NOT NULL,
                                `timestampMillis` INTEGER NOT NULL,
                                `isIncoming` INTEGER NOT NULL,
                                `isRead` INTEGER NOT NULL,
                                `isArchived` INTEGER NOT NULL,
                                `category` TEXT NOT NULL,
                                `extractedOtp` TEXT,
                                `confidenceScore` REAL NOT NULL,
                                `classificationSource` TEXT NOT NULL,
                                `transportType` TEXT NOT NULL,
                                `deliveryStatus` TEXT NOT NULL,
                                `systemMmsId` INTEGER,
                                `mmsSubject` TEXT,
                                `mmsContentLocation` TEXT,
                                `mmsTransactionId` TEXT,
                                `mmsSizeBytes` INTEGER NOT NULL,
                                `groupRecipientsJson` TEXT,
                                `replyToMessageId` INTEGER,
                                `replyToSender` TEXT,
                                `replyToSnippet` TEXT,
                                `reactionsJson` TEXT,
                                `isHiddenReaction` INTEGER NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_threadKey_isArchived_timestampMillis` ON `sms_messages` (`threadKey`, `isArchived`, `timestampMillis`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_category_isArchived_timestampMillis` ON `sms_messages` (`category`, `isArchived`, `timestampMillis`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_systemSmsId` ON `sms_messages` (`systemSmsId`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_sms_messages_threadKey_timestampMillis_bodySha256` ON `sms_messages` (`threadKey`, `timestampMillis`, `bodySha256`)")
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `sender_category_rules` (
                                `normalizedSender` TEXT NOT NULL,
                                `displaySender` TEXT NOT NULL,
                                `category` TEXT NOT NULL,
                                `updatedAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`normalizedSender`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `mms_attachments` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `messageId` INTEGER NOT NULL,
                                `partIndex` INTEGER NOT NULL,
                                `contentType` TEXT NOT NULL,
                                `fileName` TEXT,
                                `localFilePath` TEXT,
                                `contentId` TEXT,
                                `sizeBytes` INTEGER NOT NULL,
                                `textContent` TEXT
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_mms_attachments_messageId` ON `mms_attachments` (`messageId`)")
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `pinned_threads` (
                                `threadKey` TEXT NOT NULL,
                                `pinnedAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`threadKey`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `starred_messages` (
                                `messageId` INTEGER NOT NULL,
                                `threadKey` TEXT NOT NULL,
                                `starredAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`messageId`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_starred_messages_threadKey` ON `starred_messages` (`threadKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_starred_messages_starredAtMillis` ON `starred_messages` (`starredAtMillis`)")
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `scheduled_messages` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `threadKey` TEXT NOT NULL,
                                `recipientsJson` TEXT NOT NULL,
                                `body` TEXT NOT NULL,
                                `subscriptionId` INTEGER NOT NULL,
                                `scheduledAtMillis` INTEGER NOT NULL,
                                `status` TEXT NOT NULL,
                                `createdAtMillis` INTEGER NOT NULL,
                                `failureReason` TEXT
                            )
                            """.trimIndent()
                        )
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduled_messages_threadKey` ON `scheduled_messages` (`threadKey`)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_scheduled_messages_status_scheduledAtMillis` ON `scheduled_messages` (`status`, `scheduledAtMillis`)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
    }

    private fun buildBinaryNotificationIndPdu(
        transactionId: String,
        fromAddress: String,
        subject: String,
        sizeBytes: Long,
        epochSeconds: Long
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(MmsPduType.NOTIFICATION_IND.code)
        out.write(0x98); out.write(transactionId.toByteArray(Charsets.US_ASCII)); out.write(0x00)
        out.write(0x8D); out.write(0x92)
        out.write(0x89)
        val fromToken = "$fromAddress/TYPE=PLMN".toByteArray(Charsets.UTF_8)
        out.write(fromToken.size + 2); out.write(0x80); out.write(fromToken); out.write(0x00)
        out.write(0x96); out.write(subject.toByteArray(Charsets.UTF_8)); out.write(0x00)
        out.write(0x85); out.write(0x04)
        for (shift in 24 downTo 0 step 8) out.write(((epochSeconds ushr shift) and 0xFF).toInt())
        out.write(0x8E); out.write(0x04)
        for (shift in 24 downTo 0 step 8) out.write(((sizeBytes ushr shift) and 0xFF).toInt())
        out.write(0x83); out.write("http://mmsc.local/$transactionId".toByteArray(Charsets.US_ASCII)); out.write(0x00)
        return out.toByteArray()
    }

    private class FakeSmsContentProvider : ContentProvider() {
        data class SmsRow(
            val id: Long,
            val address: String,
            val body: String,
            val dateMillis: Long,
            val type: Int,
            @Volatile var read: Int,
            @Volatile var seen: Int = 1
        )
        private val nextId = AtomicLong(10_000L)
        private val rows = ConcurrentHashMap<Long, SmsRow>()
        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()
        fun getReadFlag(id: Long): Int? = rows[id]?.read
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ))
            rows.values.sortedByDescending { it.dateMillis }.forEach {
                c.addRow(arrayOf<Any?>(it.id, it.address, it.body, it.dateMillis, it.type, it.read))
            }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId.incrementAndGet()
            val v = values ?: ContentValues()
            rows[id] = SmsRow(
                id = id,
                address = v.getAsString(Telephony.Sms.ADDRESS).orEmpty(),
                body = v.getAsString(Telephony.Sms.BODY).orEmpty(),
                dateMillis = v.getAsLong(Telephony.Sms.DATE) ?: 0L,
                type = v.getAsInteger(Telephony.Sms.TYPE) ?: Telephony.Sms.MESSAGE_TYPE_INBOX,
                read = v.getAsInteger(Telephony.Sms.READ) ?: 0,
                seen = v.getAsInteger(Telephony.Sms.SEEN) ?: 1
            )
            return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val v = values ?: return 0
            val newRead = v.getAsInteger(Telephony.Sms.READ)
            val newSeen = v.getAsInteger(Telephony.Sms.SEEN)
            var count = 0
            if (selection != null && selection.contains(Telephony.Sms._ID) && selectionArgs != null) {
                selectionArgs.forEach { arg ->
                    val row = arg.toLongOrNull()?.let { rows[it] } ?: return@forEach
                    if (newRead != null) row.read = newRead
                    if (newSeen != null) row.seen = newSeen
                    count++
                }
            } else if (selection != null && selection.contains(Telephony.Sms.ADDRESS) && selectionArgs != null && selectionArgs.size >= 2) {
                val addr = selectionArgs[0]
                val ts = selectionArgs[1].toLongOrNull()
                rows.values.filter { it.address == addr && it.dateMillis == ts }.forEach { row ->
                    if (newRead != null) row.read = newRead
                    if (newSeen != null) row.seen = newSeen
                    count++
                }
            }
            return count
        }
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        override fun onCreate(): Boolean = true
        fun clear() = blobDir.listFiles()?.forEach { it.delete() }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ, Telephony.Mms.SUBJECT, Telephony.Mms.CREATOR))
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        val insertCount = AtomicInteger(0)
        val updateCount = AtomicInteger(0)
        val deleteCount = AtomicInteger(0)
        override fun onCreate(): Boolean = true
        fun reset() {
            list = emptyList()
            insertCount.set(0)
            updateCount.set(0)
            deleteCount.set(0)
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor =
            MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)).apply {
                list.forEach { (n, p) -> addRow(arrayOf(n, p)) }
            }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            insertCount.incrementAndGet()
            return null
        }
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            deleteCount.incrementAndGet()
            return 0
        }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            updateCount.incrementAndGet()
            return 0
        }
    }
}

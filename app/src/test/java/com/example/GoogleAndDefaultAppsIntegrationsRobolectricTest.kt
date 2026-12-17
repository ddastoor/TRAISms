package com.example

import android.Manifest
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Telephony
import android.view.View
import android.view.ViewGroup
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
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.IncomingShareHandler
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.SendToDestination
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.VcfCardParser
import com.example.domain.classifier.SmartEntityExtractor
import com.example.domain.classifier.SmartEntityKind
import com.example.domain.security.ScamShieldDetector
import com.example.ui.MainViewModel
import com.example.ui.common.ThreadRowItem
import com.example.ui.messages.MessagesScreen
import com.example.ui.starred.StarredVaultScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.ui.thread.ThreadDetailScreen
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class GoogleAndDefaultAppsIntegrationsRobolectricTest {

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
        resetFileProviderCache()
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("gws_mms_blobs"))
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
        drainStartedActivities()
    }

    @After
    fun tearDown(): Unit = runBlocking {
        drainStartedActivities()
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

    // -------------------------------------------------------------------------
    // Item 1: Google Sheets — 1-Tap Expense Ledger & TSV Clipboard Table
    // -------------------------------------------------------------------------

    @Test
    fun `item 1 expense ledger parsing formula neutralization tsv clipboard and Google Sheets FileProvider intent`(): Unit = runBlocking {
        val ledgerMsgs = listOf(
            ExportableMessage(
                id = 1L,
                timestampMillis = 1_740_000_000_000L,
                rawAddress = "VM-HDFCBK-T",
                contactName = null,
                nickname = "HDFC Card",
                category = SmsCategory.TRANSACTIONAL,
                isIncoming = true,
                extractedOtp = null,
                body = "Spent Rs. 1,450.00 at =Acme Corp on 12-Nov-26 via Card XX1234. Ref UTR99887766"
            ),
            ExportableMessage(
                id = 2L,
                timestampMillis = 1_740_000_100_000L,
                rawAddress = "AD-ICICIB-S",
                contactName = null,
                nickname = null,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                extractedOtp = null,
                body = "Credited INR 2,500.00 to a/c XX9876 towards Salary Refund Ref RRN44556677"
            ),
            ExportableMessage(
                id = 3L,
                timestampMillis = 1_740_000_200_000L,
                rawAddress = "AX-PROMO-P",
                contactName = null,
                nickname = null,
                category = SmsCategory.PROMOTIONAL,
                isIncoming = true,
                extractedOtp = null,
                body = "Flat 50% off on shoes today!"
            )
        )

        val rows = MessageExportEngine.parseExpenseLedgerRows(ledgerMsgs)
        assertEquals(2, rows.size)

        val debitRow = rows[0]
        assertEquals("Debit", debitRow.direction)
        assertEquals("Rs. 1,450.00", debitRow.amount)
        assertEquals("=Acme Corp", debitRow.merchantOrCounterparty)
        assertEquals("1234", debitRow.accountLast4)
        assertEquals("UTR99887766", debitRow.referenceId)
        assertEquals("HDFC Card", debitRow.nickname)

        val creditRow = rows[1]
        assertEquals("Credit", creditRow.direction)
        assertEquals("INR 2,500.00", creditRow.amount)
        assertEquals("Salary Refund", creditRow.merchantOrCounterparty)
        assertEquals("9876", creditRow.accountLast4)
        assertEquals("RRN44556677", creditRow.referenceId)

        val csv = MessageExportEngine.formatLedgerCsv(rows)
        assertTrue(csv.contains("Date,ISO Timestamp,Sender,Nickname,Merchant / Counterparty,Direction,Amount,Account / Card Last-4,Reference / UTR,Category,Message Snippet"))
        assertTrue("Formula-prefixed merchant must be neutralized in CSV", csv.contains("'=Acme Corp"))

        val tsv = MessageExportEngine.formatLedgerTsv(rows, includeHeader = true)
        val tsvLines = tsv.lines()
        assertEquals(3, tsvLines.size)
        assertEquals(11, tsvLines[0].split('\t').size)
        assertEquals(11, tsvLines[1].split('\t').size)
        assertTrue("Formula-prefixed merchant must be neutralized in TSV", tsvLines[1].contains("'=Acme Corp"))

        val stagedUri = MessageExportEngine.stageLedgerCsvForShare(context, "unit_ledger", ledgerMsgs).getOrThrow()
        assertEquals("content", stagedUri.scheme)
        assertEquals("${context.packageName}.mmsfileprovider", stagedUri.authority)

        // "Send to → Gmail" targets Gmail with the subject, the body and the staged CSV attached.
        val gmailIntent = AppIntegrationHelper.buildEmailStatementIntent(
            context = context,
            subject = "Expense Ledger",
            bodyText = "2 messages",
            attachmentUri = stagedUri,
            attachmentMimeType = "text/csv"
        )
        assertEquals(Intent.ACTION_SEND, gmailIntent.action)
        assertEquals(AppIntegrationHelper.PACKAGE_GMAIL, gmailIntent.`package`)
        assertEquals("text/csv", gmailIntent.type)
        assertEquals("Expense Ledger", gmailIntent.getStringExtra(Intent.EXTRA_SUBJECT))
        assertEquals("2 messages", gmailIntent.getStringExtra(Intent.EXTRA_TEXT))
        @Suppress("DEPRECATION")
        assertEquals(stagedUri, gmailIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertTrue((gmailIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        // Verify direct Google Sheets intent & ActivityNotFoundException chooser fallback
        val directCtx = CapturingContextWrapper(context) { pkg -> false }
        val directRes = MessageExportEngine.launchOpenInGoogleSheets(directCtx, "sheets_direct", "Expense Ledger", ledgerMsgs)
        assertTrue(directRes.isSuccess)
        assertEquals(1, directCtx.startedIntents.size)
        val directIntent = directCtx.startedIntents.first()
        assertEquals(Intent.ACTION_VIEW, directIntent.action)
        assertEquals("text/csv", directIntent.type)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS, directIntent.`package`)
        assertTrue((directIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val fallbackCtx = CapturingContextWrapper(context) { pkg -> pkg == AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS }
        val fallbackRes = MessageExportEngine.launchOpenInGoogleSheets(fallbackCtx, "sheets_fallback", "Expense Ledger", ledgerMsgs)
        assertTrue(fallbackRes.isSuccess)
        val chooserIntent = fallbackCtx.startedIntents.last()
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        @Suppress("DEPRECATION")
        val wrapped = chooserIntent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(wrapped)
        assertEquals("text/csv", wrapped!!.type)
        assertNull(wrapped.`package`)

        // UI End-to-End: ThreadDetailScreen (copy_ledger_row + export_copy_tsv + export_open_sheets) & MessagesScreen Txn export
        val dao = app.container.database.smsDao()
        val txnMsgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                body = "Debited Rs. 2,150.00 via Card XX4321 at =Acme Corp Ref UTR55443322",
                bodySha256 = "item1_txn_sha",
                timestampMillis = 1_740_000_300_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "AD-BESCOM-S",
                rawAddress = "AD-BESCOM-S",
                body = "Paid Rs. 1,890.00 to BESCOM Utility via UPI Ref UTR77665544",
                bodySha256 = "item1_svc_sha",
                timestampMillis = 1_740_000_310_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.SERVICE
            )
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val shadowApp = Shadows.shadowOf(app as Application)
        try {
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("VM-HDFCBK-T").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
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
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("copy_ledger_row_$txnMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("copy_ledger_row_$txnMsgId").performClick()
                composeTestRule.waitForIdle()
                val singleRowTsv = readClipboardTextOrEmpty()
                assertFalse("Single-row copy must omit header", singleRowTsv.startsWith("Date\t"))
                assertTrue(singleRowTsv.contains("'=Acme Corp"))
                assertTrue(singleRowTsv.contains("4321"))
                assertTrue(singleRowTsv.contains("UTR55443322"))
                assertEquals(11, singleRowTsv.split('\t').size)

                // Dialog TSV Copy
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_options_dialog").assertIsDisplayed()
                composeTestRule.onNodeWithTag("export_copy_tsv_button").performScrollTo().performClick()
                composeTestRule.waitForIdle()
                val tableTsv = readClipboardTextOrEmpty()
                assertTrue(tableTsv.startsWith("Date\tISO Timestamp\t"))
                assertTrue(tableTsv.contains("'=Acme Corp"))

                // Open in Google Sheets
                drainStartedActivities()
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_open_sheets_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val sheetsIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, sheetsIntent.action)
            assertEquals("text/csv", sheetsIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS, sheetsIntent.`package`)
            assertTrue((sheetsIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
            val streamUri = sheetsIntent.data
            assertNotNull(streamUri)
            assertEquals("${context.packageName}.mmsfileprovider", streamUri!!.authority)

            // MessagesScreen Txn category export -> Sheets & TSV
            drainStartedActivities()
            clearClipboardSafely()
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
                                totalMessageCount = 2,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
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
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = true,
                                onRequestExportCategory = viewModel::getExportableMessagesForCategory,
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.onNodeWithTag("menu_export_category").performClick()
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("export_options_dialog").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("export_copy_tsv_button").performScrollTo().performClick()
                composeTestRule.waitForIdle()
                assertTrue(readClipboardTextOrEmpty().contains("UTR55443322"))

                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.onNodeWithTag("menu_export_category").performClick()
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("export_options_dialog").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("export_open_sheets_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val msgSheetsIntent = shadowApp.nextStartedActivity
            assertEquals("text/csv", msgSheetsIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS, msgSheetsIntent.`package`)
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // Item 2: Google Docs — Formatted Thread Dossier & HTML SAF/Share
    // -------------------------------------------------------------------------

    @Test
    fun `item 2 google docs HTML dossier generation escaping FileProvider share and SAF export across screens`(): Unit = runBlocking {
        val rawMsgs = listOf(
            ExportableMessage(
                id = 11L,
                timestampMillis = 1_740_000_000_000L,
                rawAddress = "VM-HDFCBK-T",
                contactName = null,
                nickname = "HDFC Bank",
                category = SmsCategory.TRANSACTIONAL,
                isIncoming = true,
                extractedOtp = "445566",
                body = "Paid Rs. 1,299.00 at <script>alert(1)</script> & Store"
            )
        )
        val htmlOut = ByteArrayOutputStream()
        MessageExportEngine.exportToHtml("TRAISms Receipt Dossier", rawMsgs, htmlOut, nowMillis = 1_740_000_010_000L)
        val html = htmlOut.toString(Charsets.UTF_8.name())
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        assertTrue(html.contains("TRAISms Receipt Dossier"))
        assertTrue(html.contains("Total messages: 1"))
        assertTrue(html.contains("Rs. 1,299.00"))
        assertTrue(html.contains("HDFC Bank"))
        assertTrue(html.contains("VM-HDFCBK-T"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt; &amp; Store"))
        assertFalse(html.contains("<script>alert(1)</script>"))

        val fallbackCtx = CapturingContextWrapper(context) { pkg -> pkg == AppIntegrationHelper.PACKAGE_GOOGLE_DOCS }
        assertTrue(MessageExportEngine.launchOpenInGoogleDocs(fallbackCtx, "dossier_fb", "Dossier", rawMsgs).isSuccess)
        assertEquals(Intent.ACTION_CHOOSER, fallbackCtx.startedIntents.last().action)

        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val msgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "VM-HDFCBK-T",
                rawAddress = "VM-HDFCBK-T",
                body = "Paid Rs. 3,450.00 at <Medical> & Pharmacy",
                bodySha256 = "item2_doc_sha",
                timestampMillis = 1_740_000_400_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.TRANSACTIONAL
            )
        )
        repo.toggleStarMessage(msgId, "VM-HDFCBK-T")

        val exportOutDir = createIsolatedDir("html_saf")
        var nextSafFile = File(exportOutDir, "thread_dossier.html")
        val fakeRegistryOwner = createFakeCreateDocumentRegistry { nextSafFile }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val shadowApp = Shadows.shadowOf(app as Application)
        try {
            // ThreadDetailScreen: Open in Docs + Save HTML
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("VM-HDFCBK-T").collectAsStateWithLifecycle(emptyList())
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
                                    onWriteExportToUri = viewModel::writeExportToUri,
                                    onShareExport = viewModel::shareExport
                                )
                            }
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$msgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_save_html_button").performScrollTo().performClick()
            }
            waitForCondition { nextSafFile.exists() && nextSafFile.length() > 0L }
            val savedThreadHtml = nextSafFile.readText(Charsets.UTF_8)
            assertTrue(savedThreadHtml.contains("&lt;Medical&gt; &amp; Pharmacy"))
            assertTrue(savedThreadHtml.contains("Rs. 3,450.00"))

            drainStartedActivities()
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("VM-HDFCBK-T").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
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
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_open_docs_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val docsIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, docsIntent.action)
            assertEquals("text/html", docsIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_DOCS, docsIntent.`package`)
            assertNotNull(docsIntent.data)
            assertTrue((docsIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            // StarredVaultScreen: Open in Docs
            drainStartedActivities()
            withHostActivity { host ->
                host.setContent {
                    val starred by viewModel.starredMessages.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            StarredVaultScreen(
                                starredMessages = starred,
                                onBack = {},
                                onOpenThread = {},
                                onUnstarMessage = {},
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("starred_vault_item_$msgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("starred_export_action").performClick()
                composeTestRule.onNodeWithTag("export_open_docs_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val starredDocsIntent = shadowApp.nextStartedActivity
            assertEquals("text/html", starredDocsIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_DOCS, starredDocsIntent.`package`)

            // MessagesScreen category export: Save HTML
            nextSafFile = File(exportOutDir, "category_dossier.html")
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
                                    onArchiveThread = { _, _ -> },
                                    onDeleteThread = {},
                                    onAssignSenderCategory = { _, _, _, _ -> },
                                    onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                    onRequestCountInCurrentTab = { 0 },
                                    onDeleteAllInApp = {},
                                    onTriggerDeviceSync = {},
                                    onSeedDemoInbox = {},
                                    showUnreadOnly = true,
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
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("export_options_dialog").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("export_save_html_button").performScrollTo().performClick()
            }
            waitForCondition { nextSafFile.exists() && nextSafFile.length() > 0L }
            assertTrue(nextSafFile.readText(Charsets.UTF_8).contains("MySms Txn Messages"))
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // Item 3: Extensible "Send To" Popup (Tasks, Keep, Docs, Other App...)
    // -------------------------------------------------------------------------

    @Test
    fun `item 3 Send To popup allows explicit Google Tasks, Google Keep, Google Docs, and Other App selection`(): Unit = runBlocking {
        val tasksCtx = CapturingContextWrapper(context) { false }
        assertTrue(AppIntegrationHelper.launchSendToDestination(tasksCtx, SendToDestination.GOOGLE_TASKS, "BESCOM Bill", "Pay Rs. 1,890"))
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_TASKS, tasksCtx.startedIntents.last().`package`)

        val keepCtx = CapturingContextWrapper(context) { false }
        assertTrue(AppIntegrationHelper.launchSendToDestination(keepCtx, SendToDestination.GOOGLE_KEEP, "BESCOM Bill", "Pay Rs. 1,890"))
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_KEEP, keepCtx.startedIntents.last().`package`)

        val docsCtx = CapturingContextWrapper(context) { false }
        assertTrue(AppIntegrationHelper.launchSendToDestination(docsCtx, SendToDestination.GOOGLE_DOCS, "BESCOM Bill", "Pay Rs. 1,890"))
        assertEquals(Intent.ACTION_VIEW, docsCtx.startedIntents.last().action)
        assertEquals("text/html", docsCtx.startedIntents.last().type)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_DOCS, docsCtx.startedIntents.last().`package`)

        val missingFallbackCtx = CapturingContextWrapper(context) { pkg -> pkg == AppIntegrationHelper.PACKAGE_GOOGLE_KEEP }
        assertTrue(AppIntegrationHelper.launchSendToDestination(missingFallbackCtx, SendToDestination.GOOGLE_KEEP, "BESCOM Bill", "Pay Rs. 1,890"))
        assertEquals(Intent.ACTION_CHOOSER, missingFallbackCtx.startedIntents.last().action)

        val otherAppCtx = CapturingContextWrapper(context) { false }
        assertTrue(AppIntegrationHelper.launchSendToDestination(otherAppCtx, SendToDestination.OTHER_APP, "BESCOM Bill", "Pay Rs. 1,890"))
        assertEquals(Intent.ACTION_CHOOSER, otherAppCtx.startedIntents.last().action)

        val billMsg = SmsMessageEntity(
            id = 301L,
            threadKey = "AD-BESCOM-S",
            rawAddress = "AD-BESCOM-S",
            body = "Pay Rs. 1,890 BESCOM Bill - Due 12 Dec",
            bodySha256 = "item3_todo_sha",
            timestampMillis = 1_740_000_500_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.SERVICE
        )
        val shadowApp = Shadows.shadowOf(app as Application)
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = "AD-BESCOM-S",
                            messages = listOf(billMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("AD-BESCOM-S")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                composeTestRule.onAllNodesWithTag("send_to_action_301").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("send_to_action_301").assertTextContains("Send To").performClick()
            composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                composeTestRule.onAllNodesWithTag("send_to_dialog").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("send_to_option_tasks").assertIsDisplayed()
            composeTestRule.onNodeWithTag("send_to_option_keep").assertIsDisplayed()
            composeTestRule.onNodeWithTag("send_to_option_docs").assertIsDisplayed()
            composeTestRule.onNodeWithTag("send_to_option_other").assertIsDisplayed()
            composeTestRule.onNodeWithTag("send_to_option_tasks").performClick()

            composeTestRule.waitUntil(UI_WAIT_MILLIS) { shadowApp.peekNextStartedActivity() != null }
            val tasksIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_SEND, tasksIntent.action)
            assertEquals("text/plain", tasksIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_TASKS, tasksIntent.`package`)
            val subject = tasksIntent.getStringExtra(Intent.EXTRA_SUBJECT)
            val text = tasksIntent.getStringExtra(Intent.EXTRA_TEXT)
            assertFalse(subject.isNullOrBlank())
            assertTrue(subject!!.length <= 100)
            assertNotNull(text)
            assertTrue(text!!.contains("Pay Rs. 1,890 BESCOM Bill - Due 12 Dec"))

            composeTestRule.onNodeWithTag("send_to_action_301").performClick()
            composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                composeTestRule.onAllNodesWithTag("send_to_option_keep").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("send_to_option_keep").performClick()

            composeTestRule.waitUntil(UI_WAIT_MILLIS) { shadowApp.peekNextStartedActivity() != null }
            val keepIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_SEND, keepIntent.action)
            assertEquals("text/plain", keepIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_KEEP, keepIntent.`package`)
            assertTrue(keepIntent.getStringExtra(Intent.EXTRA_TEXT)!!.contains("Pay Rs. 1,890 BESCOM Bill - Due 12 Dec"))

            composeTestRule.onNodeWithTag("send_to_action_301").performClick()
            composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                composeTestRule.onAllNodesWithTag("send_to_option_other").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("send_to_option_other").performClick()

            composeTestRule.waitUntil(UI_WAIT_MILLIS) { shadowApp.peekNextStartedActivity() != null }
            val chooserIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        }
    }

    // -------------------------------------------------------------------------
    // Item 4: Google Meet — Smart Join Chip, Scam Shield Gate & Overflow Meet Launch
    // -------------------------------------------------------------------------

    @Test
    fun `item 4 Google Meet smart chip Scam Shield gating and overflow video call on 360dp TopAppBar`(): Unit = runBlocking {
        val meetChips = SmartEntityExtractor.extract(
            rawAddress = "+919876543210",
            body = "Join standup at meet.google.com/abc-defg-hij now",
            category = SmsCategory.PERSONAL
        )
        assertTrue(meetChips.any {
            it.kind == SmartEntityKind.MEET_JOIN &&
                it.label == "Join Meet" &&
                it.actionUri == "https://meet.google.com/abc-defg-hij" &&
                !it.requiresScamConfirmation
        })
        val zoomChips = SmartEntityExtractor.extract(
            rawAddress = "+919876543210",
            body = "Zoom room: https://us04web.zoom.us/j/1234567890",
            category = SmsCategory.PERSONAL
        )
        assertTrue(zoomChips.any { it.kind == SmartEntityKind.MEET_JOIN && it.label == "Join Zoom" })

        val teamsChips = SmartEntityExtractor.extract(
            rawAddress = "+919876543210",
            body = "Teams sync: https://teams.microsoft.com/l/meetup-join/19%3ameeting_abc",
            category = SmsCategory.PERSONAL
        )
        assertTrue(teamsChips.any { it.kind == SmartEntityKind.MEET_JOIN && it.label == "Join Teams" })

        val noMeetHandlerCtx = CapturingContextWrapper(context) { true }
        assertFalse(AppIntegrationHelper.launchStartGoogleMeet(noMeetHandlerCtx))

        val scamMeetBody = "URGENT: Your PAN KYC is suspended today! Verify at https://meet.google.com/abc-defg-hij immediately"
        val legitMeetThread = ThreadSummary(
            latestMessageId = 401L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            contactName = "Alice Sharma",
            latestBody = "Standup at meet.google.com/abc-defg-hij",
            latestTimestampMillis = 1_740_000_600_000L,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "SAVED_CONTACT"
        )
        val scamMeetThread = ThreadSummary(
            latestMessageId = 402L,
            threadKey = "NUM_9911002233",
            rawAddress = "+919911002233",
            contactName = null,
            latestBody = scamMeetBody,
            latestTimestampMillis = 1_740_000_610_000L,
            category = SmsCategory.UNKNOWN,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "UNSAVED_NUMBER"
        )
        val legitMsg = SmsMessageEntity(
            id = 401L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            contactName = "Alice Sharma",
            body = "Standup at meet.google.com/abc-defg-hij",
            bodySha256 = "item4_legit_sha",
            timestampMillis = 1_740_000_600_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.PERSONAL
        )
        val scamMsg = SmsMessageEntity(
            id = 402L,
            threadKey = "NUM_9911002233",
            rawAddress = "+919911002233",
            contactName = null,
            body = scamMeetBody,
            bodySha256 = "item4_scam_sha",
            timestampMillis = 1_740_000_610_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.UNKNOWN
        )

        val shadowApp = Shadows.shadowOf(app as Application)
        // 1. ThreadRowItem: Legit Meet chip + Scam-gated Meet chip
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 400.dp)) {
                        ThreadRowItem(
                            thread = legitMeetThread,
                            isArchiveScreen = false,
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            showCategoryPill = false,
                            onClick = {},
                            onCopyOtp = {},
                            onSwipeLeftAction = {}
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("smart_row_chip_NUM_9876543210_0").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val rowMeetIntent = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, rowMeetIntent.action)
        assertEquals("https://meet.google.com/abc-defg-hij", rowMeetIntent.dataString)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_MEET, rowMeetIntent.`package`)

        drainStartedActivities()
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 400.dp)) {
                        ThreadRowItem(
                            thread = scamMeetThread,
                            isArchiveScreen = false,
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            showCategoryPill = false,
                            onClick = {},
                            onCopyOtp = {},
                            onSwipeLeftAction = {}
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("scam_warning_badge_NUM_9911002233", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("smart_row_chip_NUM_9911002233_0").performClick()
            composeTestRule.onNodeWithTag("scam_link_confirm_dialog").assertIsDisplayed()
            assertNull("Scam Shield must block Meet launch before user confirms", shadowApp.peekNextStartedActivity())
            composeTestRule.onNodeWithTag("scam_link_cancel_button").performClick()
            composeTestRule.onAllNodesWithTag("scam_link_confirm_dialog").assertCountEquals(0)
            assertNull(shadowApp.peekNextStartedActivity())
        }

        // 2. ThreadDetailScreen at 360.dp: TopAppBar compactness, smart_meet_chip & overflow thread_start_meet_action
        drainStartedActivities()
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(360.dp, 760.dp)) {
                        ThreadDetailScreen(
                            threadKey = "NUM_9911002233",
                            messages = listOf(scamMsg, legitMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("NUM_9911002233")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            // Person chat on a 360dp phone: Call + WhatsApp + Archive + More stay <= 144.dp, and Mark read / Move
            // category fold into the ⋮ menu so the contact's name keeps its room.
            val firstActionLeft = composeTestRule.onNodeWithTag("thread_header_call_button").getUnclippedBoundsInRoot().left
            val lastActionRight = composeTestRule.onNodeWithTag("thread_more_options_button").getUnclippedBoundsInRoot().right
            assertTrue("TopAppBar actions must stay <= 144.dp on 360.dp", (lastActionRight - firstActionLeft) <= 144.5.dp)
            composeTestRule.onAllNodesWithTag("thread_mark_read_action").assertCountEquals(0)
            composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
            composeTestRule.onNodeWithTag("thread_menu_mark_read_action").assertExists()
            composeTestRule.onNodeWithTag("thread_menu_move_category_action").assertExists()

            // Scam-gated Meet chip in bubble
            composeTestRule.onNodeWithTag("smart_meet_chip_402_0").performClick()
            composeTestRule.onNodeWithTag("scam_link_confirm_dialog").assertIsDisplayed()
            assertNull(shadowApp.peekNextStartedActivity())
            composeTestRule.onNodeWithTag("scam_link_proceed_button").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val proceededMeetIntent = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, proceededMeetIntent.action)
        assertEquals("https://meet.google.com/abc-defg-hij", proceededMeetIntent.dataString)

        // Overflow menu -> Start Google Meet / Video Call
        drainStartedActivities()
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(360.dp, 760.dp)) {
                        ThreadDetailScreen(
                            threadKey = "NUM_9876543210",
                            messages = listOf(legitMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("NUM_9876543210")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
            composeTestRule.onNodeWithTag("thread_start_meet_action").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val startMeetIntent = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, startMeetIntent.action)
        assertEquals("https://meet.google.com/new", startMeetIntent.dataString)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_MEET, startMeetIntent.`package`)
    }

    // -------------------------------------------------------------------------
    // Item 5: Google Calendar — Multi-Event .ics Export & Rich Venue/Ticket Parsing
    // -------------------------------------------------------------------------

    @Test
    fun `item 5 rich calendar venue appointment hotel flight extraction CalendarContract extras and multi-event ics export`(): Unit = runBlocking {
        val refTime = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 1, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val movieChips = SmartEntityExtractor.extract(
            rawAddress = "AD-BMSHOW-S",
            body = "PVR Cinemas: Ticket booked for Dune 2 at PVR Orion Mall, Screen 4 Seat F12 on 18 Dec 2026 at 7:15 PM",
            category = SmsCategory.SERVICE,
            messageTimestampMillis = refTime
        )
        val movieChip = movieChips.firstOrNull { it.kind == SmartEntityKind.MOVIE_EVENT }
        assertNotNull(movieChip)
        assertEquals("PVR Orion Mall", movieChip!!.eventLocation)
        assertNotNull(movieChip.eventStartMillis)
        assertTrue(movieChip.eventEndMillis!! > movieChip.eventStartMillis!!)
        assertEquals(60, movieChip.reminderMinutes)

        val apptChips = SmartEntityExtractor.extract(
            rawAddress = "AD-APOLLO-S",
            body = "Appointment confirmed with Dr. Priya Nair at Apollo Clinic on 20 Dec 2026 at 10:30 AM",
            category = SmsCategory.SERVICE,
            messageTimestampMillis = refTime
        )
        val apptChip = apptChips.firstOrNull { it.kind == SmartEntityKind.APPOINTMENT }
        assertNotNull(apptChip)
        assertEquals("Appointment with Dr. Priya Nair", apptChip!!.calendarTitle)
        assertEquals("Apollo Clinic", apptChip.eventLocation)
        assertEquals(30, apptChip.reminderMinutes)

        val hotelChips = SmartEntityExtractor.extract(
            rawAddress = "AD-TAJHOT-S",
            body = "Hotel booking check-in at Taj West End on 15 Dec at 2:00 PM",
            category = SmsCategory.SERVICE,
            messageTimestampMillis = refTime
        )
        val hotelChip = hotelChips.firstOrNull { it.kind == SmartEntityKind.HOTEL_BOOKING }
        assertNotNull(hotelChip)
        assertEquals("Taj West End", hotelChip!!.eventLocation)
        assertEquals(120, hotelChip.reminderMinutes)

        val flightChips = SmartEntityExtractor.extract(
            rawAddress = "AD-INDIGO-S",
            body = "IndiGo Flight 6E-204 PNR: XY78ZQ from Mumbai to Delhi terminal 3 departing 28 Dec 2026 at 09:30.",
            category = SmsCategory.SERVICE,
            messageTimestampMillis = refTime
        )
        val flightCalendar = flightChips.firstOrNull { it.kind == SmartEntityKind.FLIGHT_TRAVEL && it.eventStartMillis != null }
        assertNotNull(flightCalendar)
        assertEquals("Mumbai to Delhi", flightCalendar!!.eventLocation)

        val trainChips = SmartEntityExtractor.extract(
            rawAddress = "AD-IRCTC-S",
            body = "IRCTC Train 12951 PNR: 2456789012 from Mumbai to Delhi departing 25 Dec 2026 at 16:40",
            category = SmsCategory.SERVICE,
            messageTimestampMillis = refTime
        )
        val trainCal = trainChips.firstOrNull { it.kind == SmartEntityKind.TRAIN_IRCTC && it.eventStartMillis != null }
        assertNotNull(trainCal)
        assertEquals("Mumbai to Delhi", trainCal!!.eventLocation)
        assertEquals(60, trainCal.reminderMinutes)

        val exportMsgs = listOf(
            ExportableMessage(
                id = 501L,
                timestampMillis = refTime,
                rawAddress = "AD-TAJHOT-S",
                contactName = null,
                nickname = null,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                extractedOtp = null,
                body = "Hotel booking check-in at Taj West End on 15 Dec 2026 at 2:00 PM"
            ),
            ExportableMessage(
                id = 502L,
                timestampMillis = refTime,
                rawAddress = "AD-INDIGO-S",
                contactName = null,
                nickname = null,
                category = SmsCategory.SERVICE,
                isIncoming = true,
                extractedOtp = null,
                body = "IndiGo Flight 6E-204 PNR: XY78ZQ from Mumbai to Delhi terminal 3 departing 28 Dec 2026 at 09:30."
            )
        )
        val icsOut = ByteArrayOutputStream()
        val eventCount = MessageExportEngine.exportToIcs("Travel Events", exportMsgs, icsOut, nowMillis = refTime)
        assertEquals(2, eventCount)
        val icsText = icsOut.toString(Charsets.UTF_8.name())
        assertTrue(icsText.contains("BEGIN:VCALENDAR"))
        assertTrue(icsText.contains("VERSION:2.0"))
        assertEquals(2, Regex("BEGIN:VEVENT").findAll(icsText).count())
        assertTrue(icsText.contains("LOCATION:Taj West End"))
        assertTrue(icsText.contains("LOCATION:Mumbai to Delhi"))
        assertTrue(icsText.contains("BEGIN:VALARM"))
        assertTrue(icsText.contains("END:VCALENDAR"))

        val calFallbackCtx = CapturingContextWrapper(context) { pkg -> pkg == AppIntegrationHelper.PACKAGE_GOOGLE_CALENDAR }
        assertTrue(MessageExportEngine.launchOpenInGoogleCalendar(calFallbackCtx, "ics_fb", "Travel Events", exportMsgs).isSuccess)
        assertEquals(Intent.ACTION_CHOOSER, calFallbackCtx.startedIntents.last().action)

        // UI Test: Smart Calendar Chip CalendarContract extras & export_ics_calendar_button across ThreadDetail, StarredVault, Messages
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val hotelMsgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "AD-TAJHOT-S",
                rawAddress = "AD-TAJHOT-S",
                body = "Hotel booking check-in at Taj West End on 15 Dec 2026 at 2:00 PM",
                bodySha256 = "item5_hotel_sha",
                timestampMillis = refTime,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.SERVICE
            )
        )
        repo.toggleStarMessage(hotelMsgId, "AD-TAJHOT-S")

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val shadowApp = Shadows.shadowOf(app as Application)
        try {
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("AD-TAJHOT-S").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "AD-TAJHOT-S",
                                messages = msgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("AD-TAJHOT-S")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("smart_calendar_chip_${hotelMsgId}_0").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("smart_calendar_chip_${hotelMsgId}_0").performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val calInsert = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_INSERT, calInsert.action)
            assertEquals(CalendarContract.Events.CONTENT_URI, calInsert.data)
            assertEquals("Taj West End", calInsert.getStringExtra(CalendarContract.Events.EVENT_LOCATION))
            assertEquals(1, calInsert.getIntExtra(CalendarContract.Events.HAS_ALARM, 0))
            assertEquals(120, calInsert.getIntExtra(CalendarContract.Reminders.MINUTES, 0))
            assertTrue(calInsert.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0L) > 0L)
            assertTrue(calInsert.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0L) > 0L)

            // ThreadDetailScreen export_ics_calendar_button
            drainStartedActivities()
            withHostActivity { host ->
                host.setContent {
                    val msgs by viewModel.observeThreadMessages("AD-TAJHOT-S").collectAsStateWithLifecycle(emptyList())
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "AD-TAJHOT-S",
                                messages = msgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("AD-TAJHOT-S")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_export_action").performClick()
                composeTestRule.onNodeWithTag("export_ics_calendar_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val icsIntent = shadowApp.nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, icsIntent.action)
            assertEquals("text/calendar", icsIntent.type)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_CALENDAR, icsIntent.`package`)
            assertTrue((icsIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            // StarredVaultScreen export_ics_calendar_button
            drainStartedActivities()
            withHostActivity { host ->
                host.setContent {
                    val starred by viewModel.starredMessages.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            StarredVaultScreen(
                                starredMessages = starred,
                                onBack = {},
                                onOpenThread = {},
                                onUnstarMessage = {},
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("starred_vault_item_$hotelMsgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("starred_export_action").performClick()
                composeTestRule.onNodeWithTag("export_ics_calendar_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            assertEquals("text/calendar", shadowApp.nextStartedActivity.type)

            // MessagesScreen Service export_ics_calendar_button
            drainStartedActivities()
            withHostActivity { host ->
                host.setContent {
                    val threads by viewModel.activeThreads.collectAsStateWithLifecycle()
                    val counts by viewModel.categoryCounts.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            MessagesScreen(
                                selectedCategory = SmsCategory.SERVICE,
                                threads = threads,
                                categoryCounts = counts,
                                totalMessageCount = 1,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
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
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = true,
                                onRequestExportCategory = viewModel::getExportableMessagesForCategory,
                                onWriteExportToUri = viewModel::writeExportToUri,
                                onShareExport = viewModel::shareExport
                            )
                        }
                    }
                }
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.onNodeWithTag("menu_export_category").performClick()
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("export_options_dialog").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("export_ics_calendar_button").performScrollTo().performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            assertEquals("text/calendar", shadowApp.nextStartedActivity.type)
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // Item 6: Default Phone Dialer — 1-Tap Call Sender & In-Body Phone Chips
    // -------------------------------------------------------------------------

    @Test
    fun `item 6 phone dialer sender menu and in-body phone smart chip ignore OTPs PNRs and UTRs`(): Unit = runBlocking {
        assertTrue(AppIntegrationHelper.isCallableSender("+919876543210"))
        assertFalse(AppIntegrationHelper.isCallableSender("VM-HDFCBK-T"))
        assertFalse(AppIntegrationHelper.isCallableSender("NUM_9876543210", listOf("+919876543210", "+919811223344")))

        val dialChips = SmartEntityExtractor.extract(
            rawAddress = "AD-DELHIV-S",
            body = "Call delivery partner at +919811223344 or helpline 1800-123-4567",
            category = SmsCategory.SERVICE
        ).filter { it.kind == SmartEntityKind.DIAL_NUMBER }
        assertEquals(2, dialChips.size)
        assertEquals("+919811223344", dialChips[0].actionUri)
        assertEquals("18001234567", dialChips[1].actionUri)

        // Must NOT treat OTP, PNR, UTR, or A/c numbers as callable phone numbers
        val nonPhoneChips = SmartEntityExtractor.extract(
            rawAddress = "VM-HDFCBK-T",
            body = "OTP is 987654. PNR: 2456789012. UTR: 987654321012. A/c 9876543210.",
            category = SmsCategory.TRANSACTIONAL
        ).filter { it.kind == SmartEntityKind.DIAL_NUMBER }
        assertTrue(nonPhoneChips.isEmpty())

        val personalMsg = SmsMessageEntity(
            id = 601L,
            threadKey = "NUM_9876543210",
            rawAddress = "+919876543210",
            body = "Call courier at +919811223344 when outside",
            bodySha256 = "item6_dial_sha",
            timestampMillis = 1_740_000_700_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.PERSONAL
        )
        val shadowApp = Shadows.shadowOf(app as Application)
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(360.dp, 760.dp)) {
                        ThreadDetailScreen(
                            threadKey = "NUM_9876543210",
                            messages = listOf(personalMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("NUM_9876543210")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
            composeTestRule.onNodeWithTag("thread_dial_sender_action").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val senderDial = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, senderDial.action)
        assertEquals("tel:+919876543210", senderDial.dataString)

        drainStartedActivities()
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(360.dp, 760.dp)) {
                        ThreadDetailScreen(
                            threadKey = "NUM_9876543210",
                            messages = listOf(personalMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("NUM_9876543210")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("smart_dial_chip_601_0").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val inBodyDial = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_DIAL, inBodyDial.action)
        assertEquals("tel:+919811223344", inBodyDial.dataString)

        // Alphanumeric sender must NOT show Call Sender
        val dltMsg = SmsMessageEntity(
            id = 602L,
            threadKey = "VM-BESCOM-S",
            rawAddress = "VM-BESCOM-S",
            body = "Power restoration scheduled.",
            bodySha256 = "item6_dlt_sha",
            timestampMillis = 1_740_000_710_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.SERVICE
        )
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(360.dp, 760.dp)) {
                        ThreadDetailScreen(
                            threadKey = "VM-BESCOM-S",
                            messages = listOf(dltMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("VM-BESCOM-S")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
            composeTestRule.onAllNodesWithTag("thread_dial_sender_action").assertCountEquals(0)
        }
    }

    // -------------------------------------------------------------------------
    // Item 7: UPI Payment Apps — Smart Bill Pay Chip & Scam Shield Gating
    // -------------------------------------------------------------------------

    @Test
    fun `item 7 UPI VPA extraction ignores email domains and gates suspicious pay links behind Scam Shield`(): Unit = runBlocking {
        val vpaChips = SmartEntityExtractor.extract(
            rawAddress = "AD-BESCOM-S",
            body = "BESCOM bill Rs. 1,890 due. Pay to bescom@sbi",
            category = SmsCategory.SERVICE
        ).filter { it.kind == SmartEntityKind.UPI_PAY }
        assertEquals(1, vpaChips.size)
        assertEquals("upi://pay?pa=bescom@sbi&am=1890&cu=INR", vpaChips.first().actionUri)

        val uriChips = SmartEntityExtractor.extract(
            rawAddress = "AD-SHOPPY-S",
            body = "Complete order: upi://pay?pa=shop@okicici&am=450.00&cu=INR",
            category = SmsCategory.SERVICE
        ).filter { it.kind == SmartEntityKind.UPI_PAY }
        assertEquals(1, uriChips.size)
        assertEquals("upi://pay?pa=shop@okicici&am=450.00&cu=INR", uriChips.first().actionUri)

        // Regular email addresses must never match UPI
        val emailOnly = SmartEntityExtractor.extract(
            rawAddress = "AD-SUPPORT-S",
            body = "Write to helpdesk@gmail.com or care@yahoo.com with order ID.",
            category = SmsCategory.SERVICE
        ).filter { it.kind == SmartEntityKind.UPI_PAY }
        assertTrue(emailOnly.isEmpty())

        val legitUpiMsg = SmsMessageEntity(
            id = 701L,
            threadKey = "AD-BESCOM-S",
            rawAddress = "AD-BESCOM-S",
            body = "BESCOM bill Rs. 1,890 due. Pay to bescom@sbi",
            bodySha256 = "item7_legit_sha",
            timestampMillis = 1_740_000_800_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.SERVICE
        )
        val scamUpiMsg = SmsMessageEntity(
            id = 702L,
            threadKey = "NUM_9922001133",
            rawAddress = "+919922001133",
            body = "URGENT: Your PAN KYC is suspended today! Pay Rs. 499 to fraudster@okicici immediately",
            bodySha256 = "item7_scam_sha",
            timestampMillis = 1_740_000_810_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.UNKNOWN
        )

        val shadowApp = Shadows.shadowOf(app as Application)
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = "AD-BESCOM-S",
                            messages = listOf(legitUpiMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("AD-BESCOM-S")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("smart_upi_chip_701_0").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val upiIntent = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, upiIntent.action)
        assertEquals("upi://pay?pa=bescom@sbi&am=1890&cu=INR", upiIntent.dataString)
        // Opens the user's own UPI app (default or Android's picker); no app is forced.
        assertNull(upiIntent.`package`)

        drainStartedActivities()
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = "NUM_9922001133",
                            messages = listOf(scamUpiMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("NUM_9922001133")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("smart_upi_chip_702_0").performClick()
            composeTestRule.onNodeWithTag("scam_link_confirm_dialog").assertIsDisplayed()
            assertNull(shadowApp.peekNextStartedActivity())
            composeTestRule.onNodeWithTag("scam_link_proceed_button").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val proceededUpi = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, proceededUpi.action)
        assertEquals("upi://pay?pa=fraudster@okicici&am=499&cu=INR", proceededUpi.dataString)
    }

    // -------------------------------------------------------------------------
    // Item 8: Google Maps / Default Navigation — URL, Coords & PIN Code Chips
    // -------------------------------------------------------------------------

    @Test
    fun `item 8 Google Maps URL coords and contextual PIN extraction ignore bare OTPs and gate suspicious links`(): Unit = runBlocking {
        val urlMapChips = SmartEntityExtractor.extract(
            rawAddress = "AD-BLUDRT-S",
            body = "Track delivery point: https://maps.app.goo.gl/xyz123",
            category = SmsCategory.SERVICE
        ).filter { it.kind == SmartEntityKind.OPEN_MAPS }
        assertEquals(1, urlMapChips.size)
        assertEquals("https://maps.app.goo.gl/xyz123", urlMapChips.first().actionUri)

        val coordChips = SmartEntityExtractor.extract(
            rawAddress = "+919876543210",
            body = "Meet me at 12.9716, 77.5946",
            category = SmsCategory.PERSONAL
        ).filter { it.kind == SmartEntityKind.OPEN_MAPS }
        assertEquals(1, coordChips.size)
        assertEquals("geo:12.9716,77.5946?q=12.9716,77.5946", coordChips.first().actionUri)

        val pinChips = SmartEntityExtractor.extract(
            rawAddress = "AD-DELHIV-S",
            body = "Delivery address: Indiranagar 100 Feet Road, Bengaluru 560038",
            category = SmsCategory.SERVICE
        ).filter { it.kind == SmartEntityKind.OPEN_MAPS }
        assertEquals(1, pinChips.size)
        assertTrue(pinChips.first().actionUri!!.startsWith("geo:0,0?q="))
        assertTrue(pinChips.first().actionUri!!.contains("560038"))

        // Bare 6-digit OTP must NOT trigger Maps chip
        val otpNonMap = SmartEntityExtractor.extract(
            rawAddress = "VM-HDFCBK-T",
            body = "Your OTP is 560038 for card payment at Road Store.",
            category = SmsCategory.TRANSACTIONAL
        ).filter { it.kind == SmartEntityKind.OPEN_MAPS }
        assertTrue(otpNonMap.isEmpty())

        // Leading 6-digit OTP must be skipped in favor of the actual street PIN code
        val otpLeadingPinMap = SmartEntityExtractor.extract(
            rawAddress = "AD_BESCOM_S",
            body = "482910 is your OTP to verify bill payment at 14 MG Road, Bengaluru 560001.",
            category = SmsCategory.OTP
        ).filter { it.kind == SmartEntityKind.OPEN_MAPS }
        assertEquals(1, otpLeadingPinMap.size)
        assertEquals("Maps: 560001", otpLeadingPinMap.first().label)
        assertTrue(otpLeadingPinMap.first().actionUri!!.contains("560001"))
        assertFalse(otpLeadingPinMap.first().actionUri!!.contains("482910"))

        val legitPinMsg = SmsMessageEntity(
            id = 801L,
            threadKey = "AD-DELHIV-S",
            rawAddress = "AD-DELHIV-S",
            body = "Pickup at Koramangala 4th Block Road, Bengaluru 560034",
            bodySha256 = "item8_pin_sha",
            timestampMillis = 1_740_000_900_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.SERVICE
        )
        val scamMapsMsg = SmsMessageEntity(
            id = 802L,
            threadKey = "NUM_9933004455",
            rawAddress = "+919933004455",
            body = "URGENT: Your PAN KYC is suspended today! Verify office at https://maps.app.goo.gl/fake99",
            bodySha256 = "item8_scam_sha",
            timestampMillis = 1_740_000_910_000L,
            isIncoming = true,
            isRead = false,
            category = SmsCategory.UNKNOWN
        )

        val shadowApp = Shadows.shadowOf(app as Application)
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = "AD-DELHIV-S",
                            messages = listOf(legitPinMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("AD-DELHIV-S")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("smart_maps_chip_801_0").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val mapsIntent = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, mapsIntent.action)
        assertTrue(mapsIntent.dataString!!.startsWith("geo:0,0?q="))
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_MAPS, mapsIntent.`package`)

        drainStartedActivities()
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ThreadDetailScreen(
                            threadKey = "NUM_9933004455",
                            messages = listOf(scamMapsMsg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, cb -> cb(Result.success("NUM_9933004455")) },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.onNodeWithTag("smart_maps_chip_802_0").performClick()
            composeTestRule.onNodeWithTag("scam_link_confirm_dialog").assertIsDisplayed()
            assertNull(shadowApp.peekNextStartedActivity())
            composeTestRule.onNodeWithTag("scam_link_proceed_button").performClick()
        }
        waitForCondition { shadowApp.peekNextStartedActivity() != null }
        val proceededMaps = shadowApp.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, proceededMaps.action)
        assertEquals("https://maps.app.goo.gl/fake99", proceededMaps.dataString)
    }

    // -------------------------------------------------------------------------
    // Item 9: Default Contacts App & Inline .vcf vCard Support
    // -------------------------------------------------------------------------

    @Test
    fun `item 9 Save to Contacts intents and inline VcfCardParser card with Import Contact without ContactsProvider writes`(): Unit = runBlocking {
        val parsed30 = VcfCardParser.parse(
            "BEGIN:VCARD\nVERSION:3.0\nFN:Anita Rao\nORG:TRAI Labs;Research\nTEL;TYPE=CELL:tel:+919811122233\nEMAIL:mailto:anita@example.org\nEND:VCARD"
        )
        assertNotNull(parsed30)
        assertEquals("Anita Rao", parsed30!!.fullName)
        assertEquals("+919811122233", parsed30.phone)
        assertEquals("anita@example.org", parsed30.email)
        assertEquals("TRAI Labs, Research", parsed30.organization)

        val parsed21 = VcfCardParser.parse(
            "BEGIN:VCARD\nVERSION:2.1\nN:Sharma;Dr.;Rohan;;\nTEL;CELL:+919822334455\nEND:VCARD"
        )
        assertNotNull(parsed21)
        assertEquals("+919822334455", parsed21!!.phone)
        assertNull(VcfCardParser.parse("   "))

        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val msgId = dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9876543210",
                rawAddress = "+919876543210",
                body = "Sharing Anita's contact card",
                bodySha256 = "item9_vcf_sha",
                timestampMillis = 1_740_001_000_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL,
                transportType = "MMS"
            )
        )
        val vcfPayload = "BEGIN:VCARD\nVERSION:3.0\nFN:Anita Rao\nORG:TRAI Labs\nTEL:+919811122233\nEMAIL:anita@example.org\nEND:VCARD"
        dao.insertAttachments(
            listOf(
                MmsAttachmentEntity(
                    messageId = msgId,
                    partIndex = 0,
                    contentType = "text/x-vcard",
                    fileName = "anita.vcf",
                    sizeBytes = vcfPayload.length.toLong(),
                    textContent = vcfPayload
                )
            )
        )
        repo.setSenderNickname("NUM_9876543210", "Landlord Raj")

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val shadowApp = Shadows.shadowOf(app as Application)
        try {
            // 1. ThreadDetailScreen: Overflow Add to Contacts (with custom nickname) + inline .vcf card & Import Contact
            withHostActivity { host ->
                host.setContent {
                    val threadMsgs by viewModel.observeThreadMessagesWithAttachments("NUM_9876543210").collectAsStateWithLifecycle(emptyList())
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    val msgs = threadMsgs.map { it.message }
                    val attMap = threadMsgs.associate { it.message.id to it.attachments }
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "NUM_9876543210",
                                messages = msgs,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("NUM_9876543210")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                attachmentsByMessageId = attMap,
                                customNickname = nicknames["NUM_9876543210"],
                                onSaveAttachmentToUri = { _, _, cb -> cb(Result.success(0L)) }
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("vcf_contact_card_${msgId}_0", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("vcf_contact_card_${msgId}_0", useUnmergedTree = true).assertIsDisplayed()
                composeTestRule.onNodeWithText("Anita Rao").assertIsDisplayed()
                composeTestRule.onNodeWithText("+919811122233").assertIsDisplayed()
                composeTestRule.onNodeWithTag("save_mms_attachment_${msgId}_0").assertIsDisplayed()
                composeTestRule.onNodeWithTag("import_vcf_attachment_${msgId}_0").performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val vcfInsertIntent = shadowApp.nextStartedActivity
            assertEquals(ContactsContract.Intents.Insert.ACTION, vcfInsertIntent.action)
            assertEquals(ContactsContract.RawContacts.CONTENT_TYPE, vcfInsertIntent.type)
            assertEquals("+919811122233", vcfInsertIntent.getStringExtra(ContactsContract.Intents.Insert.PHONE))
            assertEquals("Anita Rao", vcfInsertIntent.getStringExtra(ContactsContract.Intents.Insert.NAME))
            assertEquals("anita@example.org", vcfInsertIntent.getStringExtra(ContactsContract.Intents.Insert.EMAIL))
            assertEquals("TRAI Labs", vcfInsertIntent.getStringExtra(ContactsContract.Intents.Insert.COMPANY))

            // ThreadDetail overflow Add to Contacts -> pre-fills phone & custom nickname
            drainStartedActivities()
            withHostActivity { host ->
                host.setContent {
                    val threadMsgs by viewModel.observeThreadMessagesWithAttachments("NUM_9876543210").collectAsStateWithLifecycle(emptyList())
                    val nicknames by viewModel.senderNicknames.collectAsStateWithLifecycle()
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(411.dp, 914.dp)) {
                            ThreadDetailScreen(
                                threadKey = "NUM_9876543210",
                                messages = threadMsgs.map { it.message },
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, cb -> cb(Result.success("NUM_9876543210")) },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                customNickname = nicknames["NUM_9876543210"]
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("thread_message_bubble_$msgId").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_more_options_button").performClick()
                composeTestRule.onNodeWithTag("thread_add_contact_action").performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val threadAddIntent = shadowApp.nextStartedActivity
            assertEquals(ContactsContract.Intents.Insert.ACTION, threadAddIntent.action)
            assertEquals("+919876543210", threadAddIntent.getStringExtra(ContactsContract.Intents.Insert.PHONE))
            assertEquals("Landlord Raj", threadAddIntent.getStringExtra(ContactsContract.Intents.Insert.NAME))

            // 2. MessagesScreen long-press menu -> add_contact_thread_action (unread thread visible immediately)
            drainStartedActivities()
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
                                onArchiveThread = { _, _ -> },
                                onDeleteThread = {},
                                onAssignSenderCategory = { _, _, _, _ -> },
                                onDeleteAllInCurrentTab = { _, cb -> cb(0) },
                                onRequestCountInCurrentTab = { 0 },
                                onDeleteAllInApp = {},
                                onTriggerDeviceSync = {},
                                onSeedDemoInbox = {},
                                showUnreadOnly = true
                            )
                        }
                    }
                }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("thread_row_NUM_9876543210").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("thread_row_NUM_9876543210").performTouchInput { longClick() }
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("add_contact_thread_action").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("add_contact_thread_action").performClick()
            }
            waitForCondition { shadowApp.peekNextStartedActivity() != null }
            val rowAddIntent = shadowApp.nextStartedActivity
            assertEquals(ContactsContract.Intents.Insert.ACTION, rowAddIntent.action)
            assertEquals("+919876543210", rowAddIntent.getStringExtra(ContactsContract.Intents.Insert.PHONE))
            assertEquals("Landlord Raj", rowAddIntent.getStringExtra(ContactsContract.Intents.Insert.NAME))

            // Strict 0 ContactsProvider writes
            assertEquals(0, contactsProvider.insertCount.get())
            assertEquals(0, contactsProvider.updateCount.get())
            assertEquals(0, contactsProvider.deleteCount.get())
        } finally {
            vmStore.clear()
        }
    }

    // -------------------------------------------------------------------------
    // Item 10: Two-Way Android Share Target (Text, Single/Multiple Images, Recreate, onNewIntent & No Forwarding Duplication)
    // -------------------------------------------------------------------------

    @Test
    fun `item 10 external Share Target handles SEND and SEND_MULTIPLE persists attachments across recreate and avoids forwarding duplication`(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "NUM_9811001100",
                rawAddress = "+919811001100",
                contactName = "Alice Sharma",
                body = "Hey, read thread here",
                bodySha256 = "item10_alice_sha",
                timestampMillis = 1_740_002_000_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PERSONAL
            )
        )
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "AD-BESCOM-S",
                rawAddress = "AD-BESCOM-S",
                body = "Unread service update",
                bodySha256 = "item10_bescom_sha",
                timestampMillis = 1_740_002_010_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.SERVICE
            )
        )
        contactsProvider.setContacts(listOf("Alice Sharma" to "+919811001100"))
        app.container.contactCache.warmCache(forceRefresh = true)
        app.container.settingsStore.updateSettings {
            it.copy(appLockEnabled = false, initialSyncCompleted = true, onboardingDismissed = true)
        }

        // Shared files come from another app, so they must live outside MySms' private storage (the share
        // target rejects URIs into its own data dir to prevent private-file exfiltration via MMS drafts).
        val imgDir = createForeignShareSourceDir("share_target_imgs")
        val img1 = createTempJpegFile(imgDir, "receipt_1.jpg")
        val img2 = createTempJpegFile(imgDir, "receipt_2.jpg")

        // 1. ACTION_SEND text/plain -> opens ComposeSmsScreen with text + recentConversations row (read & unread across categories)
        val textShareIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Expense Notes")
            putExtra(Intent.EXTRA_TEXT, "Shared note from Google Docs")
        }
        ActivityScenario.launch<MainActivity>(textShareIntent).use { scenario ->
            try {
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("compose_recent_conversations_row").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("compose_body_input").assertTextContains("Shared note from Google Docs")
                composeTestRule.onNodeWithTag("compose_recent_thread_NUM_9811001100").assertIsDisplayed()
                composeTestRule.onNodeWithTag("compose_recent_thread_AD-BESCOM-S").assertIsDisplayed()
                composeTestRule.onNodeWithTag("compose_recent_thread_NUM_9811001100").performClick()
                composeTestRule.onNodeWithTag("compose_recipient_input").assertTextContains("+919811001100")
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }

        // 2. ACTION_SEND image/* -> stages attachment and renders compose_pending_attachments_strip
        val singleImgIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(img1))
            putExtra(Intent.EXTRA_TEXT, "Single receipt photo")
        }
        ActivityScenario.launch<MainActivity>(singleImgIntent).use { scenario ->
            try {
                waitForPendingAttachmentsStrip()
                composeTestRule.onNodeWithTag("compose_body_input").assertTextContains("Single receipt photo")
                composeTestRule.onNodeWithText("receipt_1.jpg").assertIsDisplayed()
                composeTestRule.onNodeWithTag("compose_recent_conversations_row").assertIsDisplayed()
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }

        // 3. ACTION_SEND_MULTIPLE image/* -> survives scenario.recreate() via PendingAttachmentsStateSaver without duplicate re-consumption
        val multiImgIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND_MULTIPLE
            type = "image/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.fromFile(img1), Uri.fromFile(img2)))
            putExtra(Intent.EXTRA_SUBJECT, "Batch Photos")
        }
        ActivityScenario.launch<MainActivity>(multiImgIntent).use { scenario ->
            try {
                waitForPendingAttachmentsStrip()
                composeTestRule.onNodeWithTag("compose_body_input").assertTextContains("Batch Photos")
                composeTestRule.onNodeWithText("receipt_1.jpg").assertIsDisplayed()
                composeTestRule.onNodeWithText("receipt_2.jpg").assertIsDisplayed()
                composeTestRule.onAllNodesWithText("receipt_1.jpg").assertCountEquals(1)
                composeTestRule.onAllNodesWithText("receipt_2.jpg").assertCountEquals(1)

                scenario.recreate()
                waitForPendingAttachmentsStrip()
                composeTestRule.onNodeWithTag("compose_body_input").assertTextContains("Batch Photos")
                composeTestRule.onNodeWithTag("compose_recent_conversations_row").assertIsDisplayed()
                composeTestRule.onAllNodesWithText("receipt_1.jpg").assertCountEquals(1)
                composeTestRule.onAllNodesWithText("receipt_2.jpg").assertCountEquals(1)

                composeTestRule.onNodeWithTag("compose_back_button").performClick()
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty()
                }
                scenario.recreate()
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onAllNodesWithTag("compose_recipient_input").assertCountEquals(0)
            } finally {
                scenario.onActivity { it.setContentView(View(it)) }
                flushMainLooperAndSnapshots()
            }
        }

        // 4. MainActivity.onNewIntent while app is already open
        Robolectric.buildActivity(MainActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            try {
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("bottom_navigation_bar").fetchSemanticsNodes().isNotEmpty()
                }
                val newShare = Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "Delivered via onNewIntent")
                }
                controller.newIntent(newShare)
                composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                    composeTestRule.onAllNodesWithTag("compose_recent_conversations_row").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("compose_body_input").assertTextContains("Delivered via onNewIntent")
                assertTrue(newShare.getBooleanExtra(IncomingShareHandler.EXTRA_SHARE_CONSUMED, false))
            } finally {
                activity.setContentView(View(activity))
                flushMainLooperAndSnapshots()
            }
        }

        // 5. Negative guardrail: internal forwarding (isFromShareTarget = false) must NEVER show compose_recent_conversations_row or duplicate "Alice Sharma"
        val aliceSummary = ThreadSummary(
            latestMessageId = 901L,
            threadKey = "NUM_9811001100",
            rawAddress = "+919811001100",
            contactName = "Alice Sharma",
            latestBody = "Hey, read thread here",
            latestTimestampMillis = 1_740_002_000_000L,
            category = SmsCategory.PERSONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 0,
            messageCount = 1,
            classificationSource = "SAVED_CONTACT"
        )
        withHostActivity { host ->
            host.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(411.dp, 914.dp)) {
                        ComposeSmsScreen(
                            initialRecipient = "",
                            initialBody = "Forwarded SMS body",
                            contactCache = app.container.contactCache,
                            onBack = {},
                            onSendSms = { _, _, cb -> cb(Result.success("")) },
                            recentConversations = listOf(aliceSummary),
                            isFromShareTarget = false
                        )
                    }
                }
            }
            composeTestRule.waitUntil(UI_WAIT_MILLIS) {
                composeTestRule.onAllNodesWithTag("compose_contacts_list").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onAllNodesWithTag("compose_recent_conversations_row").assertCountEquals(0)
            composeTestRule.onAllNodesWithText("Alice Sharma").assertCountEquals(1)
        }
    }

    // -------------------------------------------------------------------------
    // Helpers, ContextWrapper, Sync Rule & Fake ContentProviders
    // -------------------------------------------------------------------------

    private class CapturingContextWrapper(
        base: Context,
        private val throwOnPackage: (String?) -> Boolean
    ) : ContextWrapper(base) {
        val startedIntents = mutableListOf<Intent>()
        override fun startActivity(intent: Intent?) {
            if (intent != null && throwOnPackage(intent.`package`)) {
                throw ActivityNotFoundException("Simulated missing package ${intent.`package`}")
            }
            if (intent != null) {
                startedIntents.add(intent)
            }
        }
    }

    private fun createFakeCreateDocumentRegistry(fileSupplier: () -> File): ActivityResultRegistryOwner {
        return object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, Uri.fromFile(fileSupplier()) as O)
                }
            }
        }
    }

    private fun createTempJpegFile(dir: File, fileName: String): File {
        val outFile = File(dir, fileName)
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        FileOutputStream(outFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, fos)
        }
        bmp.recycle()
        return outFile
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
    }

    private fun drainStartedActivities() {
        val shadowApp = Shadows.shadowOf(app as Application)
        while (shadowApp.nextStartedActivity != null) {
            // Drain queue
        }
    }

    private fun clearClipboardSafely() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        runCatching { clipboard.clearPrimaryClip() }
    }

    private fun readClipboardTextOrEmpty(): String {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
        val clip = clipboard.primaryClip ?: return ""
        if (clip.itemCount <= 0) return ""
        return clip.getItemAt(0).coerceToText(context)?.toString().orEmpty()
    }

    private fun withHostActivity(block: (ComponentActivity) -> Unit) {
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val host = controller.get()
            try {
                block(host)
            } finally {
                runCatching { ShadowDialog.getLatestDialog()?.dismiss() }
                ShadowDialog.reset()
                host.setContentView(View(host))
                flushMainLooperAndSnapshots()
            }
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

    /**
     * Shared files are copied off the main thread (real I/O that Compose idling can't see). On a timeout, dump the
     * coroutine worker threads so an intermittent full-suite failure shows what the copy was waiting on.
     */
    private fun waitForStrip(timeoutMillis: Long) {
        composeTestRule.waitUntil(timeoutMillis) {
            // A freshly launched activity's window can miss Choreographer frames under Robolectric's paused looper
            // (the dump showed MainViewModel ready while the screen never redrew), so pump frames ourselves.
            flushMainLooperAndSnapshots()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(FRAME_PUMP_MILLIS))
            composeTestRule.onAllNodesWithTag("compose_pending_attachments_strip").fetchSemanticsNodes().isNotEmpty()
        }
    }

    /**
     * Waits for the shared attachments to reach the composer. This used to fail intermittently: the staged share was
     * wiped by MainActivity's own `pendingExternalAction = null` when a small file's copy finished before the staging
     * coroutine suspended (fixed in v1.0.93). The dump records the pending action, staging job, main looper and the
     * debug navigation trail in case it ever comes back.
     */
    private fun waitForPendingAttachmentsStrip() {
        try {
            waitForStrip(UI_WAIT_MILLIS)
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            val workers = Thread.getAllStackTraces().filterKeys { it.name.startsWith("DefaultDispatcher-worker") }
            val screen = runCatching {
                composeTestRule.onAllNodes(androidx.compose.ui.test.isRoot())
                    .fetchSemanticsNodes()
                    .joinToString("\n") { root -> root.config.toString().take(200) } +
                    "\ncompose_body_input present=" +
                    composeTestRule.onAllNodesWithTag("compose_body_input").fetchSemanticsNodes().isNotEmpty() +
                    ", messages list present=" +
                    composeTestRule.onAllNodesWithTag("messages_lazy_column").fetchSemanticsNodes().isNotEmpty()
            }.getOrElse { "screen dump failed: $it" }
            val settingsProbe = runCatching {
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(2_000L) { app.container.settingsStore.getSettingsSnapshot() }
                }?.let { "read ok (onboardingDismissed=${it.onboardingDismissed}, appLock=${it.appLockEnabled})" }
                    ?: "TIMED OUT after 2 s"
            }.getOrElse { "threw $it" }
            val activities = runCatching {
                val registry = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                androidx.test.runner.lifecycle.Stage.values().mapNotNull { stage ->
                    registry.getActivitiesInStage(stage).takeIf { it.isNotEmpty() }
                        ?.let { list -> "$stage=" + list.joinToString { it.javaClass.simpleName } }
                }.joinToString("; ")
            }.getOrElse { "lifecycle dump failed: $it" }
            val vmProbe = runCatching {
                val registry = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                val resumed = registry.getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<MainActivity>().firstOrNull() ?: return@runCatching "no resumed MainActivity"
                val store = resumed.viewModelStore
                val keys = store.keys()
                val vm = keys.mapNotNull { store[it] }.filterIsInstance<com.example.ui.MainViewModel>().firstOrNull()
                    ?: return@runCatching "no MainViewModel (keys=$keys)"
                val holder = keys.mapNotNull { store[it] }.filterIsInstance<PendingExternalActionHolder>().firstOrNull()
                val holderJob = holder?.viewModelScope?.coroutineContext?.get(kotlinx.coroutines.Job)
                val looper = Shadows.shadowOf(Looper.getMainLooper())
                "isSettingsReady=${vm.isSettingsReady.value}, onboardingDismissed=${vm.settings.value.onboardingDismissed}; " +
                    "pendingAction=${holder?.actionState?.value?.let { a -> "body=${a.composeBody} atts=${a.sharedAttachments.size} share=${a.isShareTarget}" }}; " +
                    "holderJob active=${holderJob?.isActive} children=${holderJob?.children?.count()}; " +
                    "mainLooper idle=${looper.isIdle} next=${looper.nextScheduledTaskTime}"
            }.getOrElse { "vm probe failed: $it" }
            val staged = runCatching {
                java.io.File(context.noBackupFilesDir, "mms_media").listFiles()?.map { "${it.name}:${it.length()}" }
            }.getOrNull()
            val dump = buildString {
                appendLine("Screen: $screen")
                appendLine("Tree: ${semanticsTreeDump()}")
                appendLine("Staged MMS files: $staged")
                appendLine("Settings read: $settingsProbe")
                appendLine("Activities: $activities")
                appendLine("MainViewModel: $vmProbe")
                appendLine(
                    "Navigation trail: " + org.robolectric.shadows.ShadowLog.getLogsForTag(NAV_LOG_TAG)
                        .takeLast(30).joinToString(" | ") { it.msg }
                )
                appendLine("DefaultDispatcher workers: ${workers.size}")
                workers.entries
                    .filterNot { (_, frames) -> frames.any { it.methodName == "tryPark" } }
                    .sortedBy { it.key.name }
                    .forEach { (thread, frames) ->
                    appendLine("${thread.name} ${thread.state}")
                    frames.take(12).forEach { appendLine("    at $it") }
                }
            }
            System.err.println(dump)
            throw AssertionError("Shared attachments never reached the composer.\n$dump", timeout)
        }
    }

    private fun semanticsTreeDump(): String = runCatching {
        val out = StringBuilder()
        composeTestRule.onAllNodes(androidx.compose.ui.test.isRoot(), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .forEach { root -> appendSemanticsNode(out, root, 0) }
        out.toString().ifBlank { "(no tagged or text nodes)" }
    }.getOrElse { "tree dump failed: $it" }

    private fun appendSemanticsNode(out: StringBuilder, node: androidx.compose.ui.semantics.SemanticsNode, depth: Int) {
        if (out.length > TREE_DUMP_MAX_CHARS) return
        val tag = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.TestTag)
        val text = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text)?.joinToString { it.text.take(40) }
        if (tag != null || text != null) out.append("  ".repeat(depth)).append("tag=").append(tag).append(" text=").append(text).append('\n')
        for (child in node.children) appendSemanticsNode(out, child, depth + 1)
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

    private suspend fun waitForCondition(
        timeoutMillis: Long = 15_000L,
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

    private fun createForeignShareSourceDir(prefix: String): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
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

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection?.takeIf { it.isNotEmpty() }
                ?: arrayOf(
                    Telephony.Sms._ID,
                    Telephony.Sms.ADDRESS,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE,
                    Telephony.Sms.READ
                )
            val c = MatrixCursor(cols)
            rows.values.sortedByDescending { it.dateMillis }.forEach { sms ->
                val row = Array<Any?>(cols.size) { idx ->
                    when (cols[idx]) {
                        Telephony.Sms._ID -> sms.id
                        Telephony.Sms.ADDRESS -> sms.address
                        Telephony.Sms.BODY -> sms.body
                        Telephony.Sms.DATE -> sms.dateMillis
                        Telephony.Sms.TYPE -> sms.type
                        Telephony.Sms.READ -> sms.read
                        else -> null
                    }
                }
                c.addRow(row)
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
                read = v.getAsInteger(Telephony.Sms.READ) ?: 0
            )
            return ContentUris.withAppendedId(Telephony.Sms.CONTENT_URI, id)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        override fun onCreate(): Boolean = true
        fun clear() = blobDir.listFiles()?.forEach { it.delete() }
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection?.takeIf { it.isNotEmpty() }
                ?: arrayOf(
                    Telephony.Mms._ID,
                    Telephony.Mms.THREAD_ID,
                    Telephony.Mms.DATE,
                    Telephony.Mms.MESSAGE_BOX,
                    Telephony.Mms.READ,
                    Telephony.Mms.SUBJECT,
                    Telephony.Mms.CREATOR
                )
            return MatrixCursor(cols)
        }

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
        fun setContacts(items: List<Pair<String, String>>) {
            list = items
        }

        fun reset() {
            list = emptyList()
            insertCount.set(0)
            updateCount.set(0)
            deleteCount.set(0)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection?.takeIf { it.isNotEmpty() }
                ?: arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
            return MatrixCursor(cols).apply {
                list.forEach { (name, phone) ->
                    val row = Array<Any?>(cols.size) { idx ->
                        when (cols[idx]) {
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME -> name
                            ContactsContract.CommonDataKinds.Phone.NUMBER -> phone
                            else -> null
                        }
                    }
                    addRow(row)
                }
            }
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

private const val FRAME_PUMP_MILLIS = 20L

// Wall-clock waits: generous because a loaded CI runner can take many seconds per frame; a real hang still fails.
private const val UI_WAIT_MILLIS = 45_000L
private const val TREE_DUMP_MAX_CHARS = 4_000

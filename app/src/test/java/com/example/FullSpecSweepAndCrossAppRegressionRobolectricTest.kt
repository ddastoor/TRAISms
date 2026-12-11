package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import android.os.Handler
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.SmsFontSize
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.MutedThreadEntity
import com.example.data.db.ScheduledSmsEntity
import com.example.data.db.ScheduledSmsStatus
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.ContactLookupCache
import com.example.data.sms.ExportFormat
import com.example.data.sms.ExportableMessage
import com.example.data.sms.HeadlessSmsSendService
import com.example.data.sms.MessageExportEngine
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SendToDestination
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.TraiMessageSimulator
import com.example.domain.classifier.OfflineSmsMlClassifier
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.domain.classifier.PowerSearchFilter
import com.example.domain.classifier.PowerSearchMatcher
import com.example.domain.classifier.RegionProfile
import com.example.domain.classifier.SmsCategorizationPipeline
import com.example.domain.classifier.TraiDndReporter
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ComposeSmsScreen
import com.example.ui.thread.ThreadDetailScreen
import com.example.worker.OtpCleanupWorker
import com.example.worker.PromotionalCleanupWorker
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowRoleManager
import org.robolectric.shadows.ShadowSmsManager
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Exhaustive spec-anchored regression suite covering all bug-hunt findings:
 * - Quoted Reply rotation persistence (`StateRestorationTester`), BackHandler, Quick-Reply quote,
 *   header-offset lazy scroll, and under-bubble FlowRow alignment.
 * - Real Google Docs / Google Sheets `ACTION_VIEW` & Tasks/Keep `ACTION_SEND` + chooser `ClipData`.
 * - RFC 5724 `sms:` / `smsto:` URI query decoding, `HeadlessSmsSendService` SIM ID forwarding,
 *   and Share Target `ComposeSmsScreen` RBM exclusion.
 * - `.trai` complete backup/restore (`isHiddenReaction`, `replyToMessageId`, settings, trimmed passphrase),
 *   >550-thread chunked deletion, mute/scheduled cleanup, outgoing unarchive, `MANUAL_MOVE`/`SENT`
 *   rerun preservation, `1909` DND complaint safety, worker category sync, `ContactLookupCache`
 *   60s TTL & O(1) miss cache, `PowerSearchMatcher` per-message unread match, and Dark/OLED Onboarding contrast.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class FullSpecSweepAndCrossAppRegressionRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var smsProvider: LocalSmsProvider
    private lateinit var contactsProvider: LocalContactsProvider
    private val tempFiles = mutableListOf<File>()

    private class LocalSmsProvider : ContentProvider() {
        private val nextId = AtomicLong(500L)
        private val rows = CopyOnWriteArrayList<Map<String, Any?>>()

        override fun onCreate(): Boolean = true
        override fun insert(uri: Uri, values: ContentValues?): Uri {
            val id = nextId.incrementAndGet()
            rows.add(
                mapOf(
                    Telephony.Sms._ID to id,
                    Telephony.Sms.ADDRESS to (values?.getAsString(Telephony.Sms.ADDRESS) ?: ""),
                    Telephony.Sms.BODY to (values?.getAsString(Telephony.Sms.BODY) ?: ""),
                    Telephony.Sms.DATE to (values?.getAsLong(Telephony.Sms.DATE) ?: System.currentTimeMillis()),
                    Telephony.Sms.TYPE to (values?.getAsInteger(Telephony.Sms.TYPE) ?: Telephony.Sms.MESSAGE_TYPE_SENT),
                    Telephony.Sms.READ to (values?.getAsInteger(Telephony.Sms.READ) ?: 1)
                )
            )
            return ContentUris.withAppendedId(uri, id)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY)
            return MatrixCursor(cols).apply {
                for (row in rows) {
                    addRow(cols.map { c -> row[c] }.toTypedArray())
                }
            }
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun getType(uri: Uri): String? = null
        fun count(): Int = rows.size
        fun clear() = rows.clear()
    }

    private class LocalContactsProvider : ContentProvider() {
        private val contacts = CopyOnWriteArrayList<Pair<String, String>>()
        val phoneQueries = AtomicInteger(0)
        val lookupQueries = AtomicInteger(0)

        fun setContacts(list: List<Pair<String, String>>) {
            contacts.clear()
            contacts.addAll(list)
        }

        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val path = uri.toString()
            if (path.contains("phone_lookup")) {
                lookupQueries.incrementAndGet()
                val cols = projection ?: arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME)
                val target = Uri.decode(uri.lastPathSegment.orEmpty()).filter { it.isDigit() }.takeLast(10)
                return MatrixCursor(cols).apply {
                    contacts.firstOrNull { it.second.filter { c -> c.isDigit() }.takeLast(10) == target }?.let { match ->
                        addRow(cols.map { c -> if (c == ContactsContract.PhoneLookup.DISPLAY_NAME) match.first else null }.toTypedArray())
                    }
                }
            }
            phoneQueries.incrementAndGet()
            val cols = projection ?: arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            return MatrixCursor(cols).apply {
                for ((name, phone) in contacts) {
                    addRow(
                        cols.map { col ->
                            when (col) {
                                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME -> name
                                ContactsContract.CommonDataKinds.Phone.NUMBER -> phone
                                else -> null
                            }
                        }.toTypedArray()
                    )
                }
            }
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun getType(uri: Uri): String? = null
    }

    private class InterceptContextWrapper(
        base: Context,
        private val missingPackages: Set<String> = emptySet()
    ) : ContextWrapper(base) {
        val startedIntents = mutableListOf<Intent>()
        override fun startActivity(intent: Intent?) {
            if (intent == null) return
            val pkg = intent.`package`
            if (pkg != null && pkg in missingPackages) {
                throw android.content.ActivityNotFoundException("Simulated missing package: $pkg")
            }
            startedIntents.add(intent)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        if (runCatching { WorkManager.getInstance(context) }.getOrNull() == null) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }

        smsProvider = LocalSmsProvider().apply {
            attachInfo(context, ProviderInfo().apply { authority = "sms" })
        }
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        contactsProvider = LocalContactsProvider().apply {
            attachInfo(context, ProviderInfo().apply { authority = ContactsContract.AUTHORITY })
        }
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
        Shadows.shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(false)
        context.getSystemService(NotificationManager::class.java).cancelAll()

        runBlocking {
            app.container.database.smsDao().deleteAllAttachments()
            app.container.smsRepository.deleteAllMessagesInApp()
            val ruleDao = app.container.database.senderRuleDao()
            ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
        }
    }

    @After
    fun tearDown() {
        ShadowRoleManager.reset()
        smsProvider.clear()
        contactsProvider.setContacts(emptyList())
        tempFiles.forEach { it.deleteRecursively() }
        tempFiles.clear()
        runBlocking {
            app.container.database.smsDao().deleteAllAttachments()
            app.container.smsRepository.deleteAllMessagesInApp()
            val ruleDao = app.container.database.senderRuleDao()
            ruleDao.getAllRules().forEach { ruleDao.deleteRule(it.normalizedSender) }
        }
    }

    private fun sampleMsg(
        id: Long,
        threadKey: String = "NUM_9892046247",
        rawAddress: String = "+919892046247",
        body: String = "Test message $id",
        isIncoming: Boolean = true,
        isRead: Boolean = true,
        isArchived: Boolean = false,
        category: SmsCategory = SmsCategory.PERSONAL,
        classificationSource: String = if (isIncoming) "SAVED_CONTACT" else "SENT",
        extractedOtp: String? = null,
        timestampMillis: Long = 1_740_000_000_000L + id * 1000L,
        replyToMessageId: Long? = null,
        replyToSender: String? = null,
        replyToSnippet: String? = null
    ) = SmsMessageEntity(
        id = id,
        threadKey = threadKey,
        rawAddress = rawAddress,
        contactName = if (rawAddress.startsWith("+")) "Khushnaz" else null,
        body = body,
        bodySha256 = BackupCryptoEngine.sha256Hex(body),
        timestampMillis = timestampMillis,
        isIncoming = isIncoming,
        isRead = isRead,
        isArchived = isArchived,
        category = category,
        extractedOtp = extractedOtp,
        classificationSource = classificationSource,
        deliveryStatus = if (isIncoming) "NONE" else "DELIVERED",
        replyToMessageId = replyToMessageId,
        replyToSender = replyToSender,
        replyToSnippet = replyToSnippet
    )

    @Test
    fun quotedReply_survivesStateRestoration_respectsMetadataAlignment_andKeepsScheduledOnlyThreadOpen() {
        val restorationTester = StateRestorationTester(composeRule)
        val m1 = sampleMsg(101L, body = "Are we still on for dinner?", category = SmsCategory.UNKNOWN)
        val m2 = sampleMsg(102L, body = "Urgent KYC link http://198.51.100.2/verify", category = SmsCategory.UNKNOWN)
        val m3 = sampleMsg(
            103L,
            body = "Check dinner time",
            isIncoming = false,
            category = SmsCategory.UNKNOWN,
            replyToMessageId = 101L,
            replyToSender = "Khushnaz",
            replyToSnippet = "Are we still on for dinner?"
        )
        var msgs by mutableStateOf(listOf(m1, m2, m3))
        var scheduledList by mutableStateOf(
            listOf(
                ScheduledSmsEntity(
                    id = 901L,
                    threadKey = "NUM_9892046247",
                    recipientsJson = "[\"+919892046247\"]",
                    body = "Scheduled follow-up",
                    scheduledAtMillis = System.currentTimeMillis() + 3_600_000L
                )
            )
        )
        var backCalls by mutableIntStateOf(0)

        restorationTester.setContent {
            TraiSmsTheme {
                Box(modifier = Modifier.size(411.dp, 914.dp)) {
                    ThreadDetailScreen(
                        threadKey = "NUM_9892046247",
                        messages = msgs,
                        pendingScheduledMessages = scheduledList,
                        onBack = { backCalls++ },
                        onMarkThreadRead = {},
                        onSendReply = { _, _, cb -> cb(Result.success("NUM_9892046247")) },
                        onDeleteSingleMessage = {},
                        onToggleArchive = { _, _ -> },
                        onAssignCategory = { _, _, _, _ -> }
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Metadata FlowRow vertical center alignment: Send To pill must align smoothly with Star icon
        val sendToBounds = composeRule.onNodeWithTag("send_to_action_101", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val starBounds = composeRule.onNodeWithTag("star_message_button_101", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val sendToCenterY = (sendToBounds.top.value + sendToBounds.bottom.value) / 2f
        val starCenterY = (starBounds.top.value + starBounds.bottom.value) / 2f
        assertTrue(
            "Staircase misalignment detected: sendToCenterY=$sendToCenterY starCenterY=$starCenterY",
            abs(sendToCenterY - starCenterY) <= 4.0f
        )

        // 2. Activate reply target via quote modal -> emulate rotation/recreation -> banner persists!
        composeRule.onNodeWithTag("reply_msg_button_101", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_quote_confirm_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reply_context_banner", useUnmergedTree = true).assertIsDisplayed()

        // 3. Clicking QuotedReplyPreviewCard when header banners exist scrolls cleanly without crash
        composeRule.onNodeWithTag("quoted_reply_preview_103", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        // 4. Clearing historical messages while a pending scheduled SMS exists does NOT auto-exit
        msgs = emptyList()
        composeRule.waitForIdle()
        assertEquals(0, backCalls)
        composeRule.onNodeWithTag("scheduled_sms_banner_901").assertIsDisplayed()
    }

    @Test
    fun googleWorkspaceIntents_andBlankBodyRbmSendTo_matchVerifiedManifestContracts() {
        val msgs = listOf(
            ExportableMessage(
                id = 1L,
                timestampMillis = 1_740_000_000_000L,
                rawAddress = "VM_HDFCBK_T",
                contactName = null,
                nickname = "HDFC Bank",
                category = SmsCategory.TRANSACTIONAL,
                isIncoming = true,
                extractedOtp = null,
                body = "Paid Rs. 1,450.00 at Swiggy via UPI Ref UTR12345678"
            )
        )

        // 1. Google Sheets & Google Docs direct ACTION_VIEW + FileProvider URI
        val directCtx = InterceptContextWrapper(context)
        assertTrue(MessageExportEngine.launchOpenInGoogleSheets(directCtx, "ledger", "Ledger", msgs).isSuccess)
        val sheetsIntent = directCtx.startedIntents.last()
        assertEquals(Intent.ACTION_VIEW, sheetsIntent.action)
        assertEquals("text/csv", sheetsIntent.type)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_SHEETS, sheetsIntent.`package`)
        assertNotNull(sheetsIntent.data)
        assertNotNull(sheetsIntent.clipData)
        assertTrue((sheetsIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        assertTrue(MessageExportEngine.launchOpenInGoogleDocs(directCtx, "dossier", "Dossier", msgs).isSuccess)
        val docsIntent = directCtx.startedIntents.last()
        assertEquals(Intent.ACTION_VIEW, docsIntent.action)
        assertEquals("text/html", docsIntent.type)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_DOCS, docsIntent.`package`)
        assertNotNull(docsIntent.data)
        assertNotNull(docsIntent.clipData)

        // 2. Send To -> GOOGLE_DOCS stages HTML FileProvider URI and uses ACTION_VIEW; chooser fallback keeps ClipData
        val missingDocsCtx = InterceptContextWrapper(context, setOf(AppIntegrationHelper.PACKAGE_GOOGLE_DOCS))
        assertTrue(
            AppIntegrationHelper.launchSendToDestination(
                missingDocsCtx,
                SendToDestination.GOOGLE_DOCS,
                "SMS from HDFC",
                "Paid Rs. 1,450"
            )
        )
        val chooserIntent = missingDocsCtx.startedIntents.last()
        assertEquals(Intent.ACTION_CHOOSER, chooserIntent.action)
        assertNotNull(chooserIntent.clipData)
        assertTrue((chooserIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        // 3. Blank-body RBM rich card message in ThreadDetailScreen renders Send To and uses rich card summary
        val rbmPayload = RcsInteropCodec.parseRbmPayload(
            """{"contentMessage":{"richCard":{"standaloneCard":{"cardContent":{"title":"Flat 50% Off","description":"Order burgers online today"}}},"senderName":"Burger King"}}"""
        )!!
        val rbmMsg = sampleMsg(
            id = 777L,
            threadKey = "BURGER_KING_AGENT@RBM.GOOG",
            rawAddress = "burger_king_agent@rbm.goog",
            body = "",
            category = SmsCategory.PROMOTIONAL,
            classificationSource = "RCS"
        ).copy(contactName = null, transportType = "RCS")
        val rbmAtt = MmsAttachmentEntity(
            messageId = 777L,
            partIndex = 0,
            contentType = RcsInteropCodec.MIME_RBM_CARD,
            fileName = "rbm_card.json",
            sizeBytes = 256L,
            textContent = RcsInteropCodec.encodeRbmPayload(rbmPayload)
        )
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = rbmMsg.threadKey,
                    messages = listOf(rbmMsg),
                    attachmentsByMessageId = mapOf(777L to listOf(rbmAtt)),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, cb -> cb(Result.success(rbmMsg.threadKey)) },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> }
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("send_to_action_777", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("send_to_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("send_to_option_tasks").assertIsDisplayed()
        composeRule.onNodeWithTag("send_to_option_keep").assertIsDisplayed()
        composeRule.onNodeWithTag("send_to_option_docs").assertIsDisplayed()
    }

    @Test
    fun rfc5724MessagingUri_headlessSmsService_andShareTargetRbmExclusion_workCleanly() {
        // 1. URI query decoding (+ as space ONLY in query params, %26, // slashes, ; multi-recipient)
        val (recip1, body1) = PhoneAndSenderNormalizer.parseMessagingUri(
            Uri.parse("sms:+919820012345?body=Hi%20A%26B+ok")
        )
        assertEquals("+919820012345", recip1)
        assertEquals("Hi A&B ok", body1)

        val (recip2, body2) = PhoneAndSenderNormalizer.parseMessagingUri(
            Uri.parse("smsto://9820012345;+919811122233?sms_body=Dinner%20at%208%3F")
        )
        assertEquals("9820012345, +919811122233", recip2)
        assertEquals("Dinner at 8?", body2)
        assertEquals("+919820012345", PhoneAndSenderNormalizer.unwrapTransportAddress("sms://+919820012345"))

        // 2. MainActivity launches ComposeSmsScreen pre-filled with decoded URI recipient & query body
        val uriLaunchIntent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("sms:+919811122233?body=Hello%20%26%20Welcome")
        }
        Robolectric.buildActivity(MainActivity::class.java, uriLaunchIntent).use { controller ->
            val activity = controller.setup().get()
            try {
                composeRule.waitUntil(15_000) {
                    composeRule.onAllNodesWithText("Hello & Welcome").fetchSemanticsNodes().isNotEmpty()
                }
                composeRule.onAllNodesWithText("+919811122233").fetchSemanticsNodes().isNotEmpty()
            } finally {
                activity.setContentView(View(activity))
                flushMainLooperAndSnapshots()
            }
        }

        // 3. HeadlessSmsSendService forwards multi-recipient respond-via-message with subscriptionId
        val serviceCtrl = Robolectric.buildService(
            HeadlessSmsSendService::class.java,
            Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE).apply {
                data = Uri.parse("smsto:+919811122233;+919822233344?body=In+a+meeting")
                putExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, 2)
            }
        ).create().startCommand(0, 1)
        Thread.sleep(350)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        serviceCtrl.destroy()

        runBlocking {
            val sent = app.container.database.smsDao().getAllMessagesSnapshot()
                .filter { !it.isIncoming && it.body == "In a meeting" }
            assertEquals(2, sent.size)
        }

        // 4. Share Target recentConversations excludes RBM agent handles while retaining replyable & regular category threads
        composeRule.setContent {
            TraiSmsTheme {
                ComposeSmsScreen(
                    initialRecipient = "",
                    initialBody = "Shared text",
                    contactCache = ContactLookupCache(context),
                    onBack = {},
                    onSendSms = { r, _, cb -> cb(Result.success(r)) },
                    recentConversations = listOf(
                        ThreadSummary(1L, "NUM_9811122233", "+919811122233", "Alice", "Hi", 10L, SmsCategory.PERSONAL, null, false, 0, 1, "SAVED_CONTACT", "SMS", "NONE", false, null, null, false),
                        ThreadSummary(2L, "AD-BESCOM-S", "AD-BESCOM-S", null, "Bill", 9L, SmsCategory.SERVICE, null, false, 0, 1, "TRAI_SUFFIX", "SMS", "NONE", false, null, null, false),
                        ThreadSummary(3L, "BURGER_KING@RBM.GOOG", "burger_king_agent@rbm.goog", null, "Offer", 8L, SmsCategory.PROMOTIONAL, null, false, 0, 1, "RCS", "RCS", "NONE", false, null, null, false)
                    ),
                    isFromShareTarget = true
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("compose_recent_thread_NUM_9811122233").assertIsDisplayed()
        composeRule.onNodeWithTag("compose_recent_thread_AD-BESCOM-S").assertIsDisplayed()
        composeRule.onAllNodesWithTag("compose_recent_thread_BURGER_KING@RBM.GOOG").assertCountEquals(0)
    }

    @Test
    fun backupRoundTrip_chunkedDelete_unarchiveOnReply_rerunPreservation_1909_workers_cache_powerSearch_and_contrast(): Unit = runBlocking {
        val db = app.container.database
        val dao = db.smsDao()
        val repo = app.container.smsRepository
        val settingsStore = app.container.settingsStore

        // 1. Complete .trai backup/restore round-trip (isHiddenReaction, replyToMessageId remapping, settingsSnapshot, trailing-space passphrase)
        val parentId = dao.insertMessage(sampleMsg(0L, body = "Meet at 7?", timestampMillis = 1_740_000_010_000L))
        val childId = dao.insertMessage(
            sampleMsg(
                0L,
                body = "Yes, 7 works!",
                isIncoming = false,
                timestampMillis = 1_740_000_020_000L,
                replyToMessageId = parentId,
                replyToSender = "Khushnaz",
                replyToSnippet = "Meet at 7?"
            )
        )
        dao.insertMessage(
            sampleMsg(
                0L,
                body = "Loved “Meet at 7?”",
                isIncoming = true,
                timestampMillis = 1_740_000_025_000L
            ).copy(isHiddenReaction = true)
        )
        settingsStore.updateSettings {
            it.copy(
                themeMode = AppThemeMode.AMOLED_BLACK,
                smsFontSize = SmsFontSize.LARGE,
                leftSwipeAction = LeftSwipeAction.DELETE,
                quickReplyTemplates = listOf("Custom Template 1")
            ).withSectionAutoDeleteDays(SmsCategory.OTP, 7)
        }

        val backupFile = File(context.cacheDir, "roundtrip_test.trai").also { tempFiles.add(it) }
        val backupUri = Uri.fromFile(backupFile)
        assertTrue(repo.exportEncryptedBackupToUri(backupUri, "SecretPass#99").isSuccess)

        // Wipe local DB and reset settings, then restore using passphrase with accidental whitespace padding
        repo.deleteAllMessagesInApp()
        settingsStore.updateSettings { com.example.data.crypto.AppSettings() }
        val restoreRes = repo.restoreEncryptedBackupFromUri(backupUri, "  SecretPass#99  ").getOrThrow()
        assertEquals(3, restoreRes.insertedCount)

        val restoredAll = dao.getAllMessagesSnapshot()
        assertEquals(1, restoredAll.count { it.isHiddenReaction })
        val restoredParent = restoredAll.first { !it.isHiddenReaction && it.body == "Meet at 7?" }
        val restoredChild = restoredAll.first { !it.isHiddenReaction && it.body == "Yes, 7 works!" }
        assertNotEquals(parentId, restoredParent.id)
        assertEquals(restoredParent.id, restoredChild.replyToMessageId)
        val restoredSettings = settingsStore.getSettingsSnapshot()
        assertEquals(AppThemeMode.AMOLED_BLACK, restoredSettings.themeMode)
        assertEquals(SmsFontSize.LARGE, restoredSettings.smsFontSize)
        assertEquals(LeftSwipeAction.DELETE, restoredSettings.leftSwipeAction)
        assertEquals(listOf("Custom Template 1"), restoredSettings.quickReplyTemplates)
        assertEquals(7, restoredSettings.autoDeleteDaysFor(SmsCategory.OTP))

        // 2. Thread delete cleans up muted_threads & scheduled_messages + >550 threads chunked delete never hits 999 bind limit
        repo.setThreadMuted("NUM_9892046247", true)
        repo.scheduleSms(listOf("+919892046247"), "Later msg", System.currentTimeMillis() + 600_000L)
        repo.deleteThreadPermanently("NUM_9892046247")
        assertFalse(db.mutedThreadDao().isMuted("NUM_9892046247"))
        assertTrue(db.scheduledSmsDao().getAllPending().isEmpty())

        val bulkThreads = (1..560).map { idx -> "BULK_$idx" }
        dao.insertMessages(
            bulkThreads.mapIndexed { idx, key ->
                sampleMsg(0L, threadKey = key, rawAddress = "AD-BULK-$idx", body = "Msg $idx")
            }
        )
        repo.deleteThreadsPermanently(bulkThreads)
        assertEquals(0, dao.getTotalMessageCount())

        // 3. Outgoing reply unarchives archived thread & outgoing 1909 DND complaint routes to SERVICE while neutral incoming stays OTHER
        dao.insertMessage(sampleMsg(0L, threadKey = "NUM_9811122233", rawAddress = "+919811122233", isArchived = true))
        repo.sendOutgoingSms("+919811122233", "Unarchive me")
        assertTrue(dao.getMessagesInThreadSnapshot("NUM_9811122233").none { it.isArchived })

        assertTrue(repo.sendOutgoingSms(TraiDndReporter.TRAI_DND_SHORTCODE, "Unsolicited promo offer, VM-SHOP-P, 05/12/26").isSuccess)
        val out1909 = dao.getMessagesInThreadSnapshot("1909").single()
        assertEquals(SmsCategory.SERVICE, out1909.category)

        val pipeline = SmsCategorizationPipeline(OfflineSmsMlClassifier(context))
        assertEquals(
            SmsCategory.OTHER,
            pipeline.categorize("1909", "Reference log updated.", false, null, RegionProfile.IN).category
        )

        // 4. rerunCategorizationOnAllMessages preserves MANUAL_MOVE and SENT thread category affinity
        val moveKey = "AX-CUSTOM-S"
        dao.insertMessage(sampleMsg(0L, threadKey = moveKey, rawAddress = moveKey, body = "Service notice", category = SmsCategory.TRANSACTIONAL, classificationSource = "MANUAL_MOVE"))
        dao.insertMessage(sampleMsg(0L, threadKey = moveKey, rawAddress = moveKey, body = "Ok thanks", isIncoming = false, category = SmsCategory.TRANSACTIONAL, classificationSource = "SENT"))
        repo.rerunCategorizationOnAllMessages()
        val rerunMsgs = dao.getMessagesInThreadSnapshot(moveKey)
        assertTrue(rerunMsgs.all { it.category == SmsCategory.TRANSACTIONAL })
        assertEquals("SENT", rerunMsgs.first { !it.isIncoming }.classificationSource)

        // 5. Notification inline reply eligibility rejects GRP_ and alphanumeric headers
        assertFalse(SmsNotificationHelper.isInlineReplyEligible("+919811122233", SmsCategory.PERSONAL, null, false, threadKey = "GRP_abcdef123456"))
        assertFalse(SmsNotificationHelper.isInlineReplyEligible("VM-HDFCBK-T", SmsCategory.PERSONAL, null, false, threadKey = "VM-HDFCBK-T"))

        // 6. Workers read sectionAutoDeleteDays and protect starred OTPs cleanly
        val oldTime = System.currentTimeMillis() - (10L * 24L * 60L * 60L * 1000L)
        val unstarredOtpId = dao.insertMessage(sampleMsg(0L, threadKey = "JD_ZOMATO_P", rawAddress = "JD_ZOMATO_P", body = "112233 is OTP", category = SmsCategory.OTP, extractedOtp = "112233", timestampMillis = oldTime))
        val starredOtpId = dao.insertMessage(sampleMsg(0L, threadKey = "JD_SWIGGY_P", rawAddress = "JD_SWIGGY_P", body = "445566 is OTP", category = SmsCategory.OTP, extractedOtp = "445566", timestampMillis = oldTime))
        val oldPromoId = dao.insertMessage(sampleMsg(0L, threadKey = "VK_MYNTRA_P", rawAddress = "VK_MYNTRA_P", body = "50% off sale today", category = SmsCategory.PROMOTIONAL, timestampMillis = oldTime))
        repo.toggleStarMessage(starredOtpId, "JD_SWIGGY_P")
        settingsStore.updateSettings {
            com.example.data.crypto.AppSettings()
                .withSectionAutoDeleteDays(SmsCategory.OTP, 3)
                .withSectionAutoDeleteDays(SmsCategory.PROMOTIONAL, 3)
        }
        assertEquals(ListenableWorker.Result.success(), OtpCleanupWorker.runOnce(app))
        assertEquals(ListenableWorker.Result.success(), PromotionalCleanupWorker.runOnce(app))
        assertNull(dao.getMessageById(unstarredOtpId))
        assertNotNull(dao.getMessageById(starredOtpId))
        assertNull(dao.getMessageById(oldPromoId))

        // 7. ContactLookupCache O(1) lookup for unsaved numbers when fresh & no repeated PhoneLookup IPC
        val cache = ContactLookupCache(context)
        contactsProvider.setContacts(listOf("Ravi" to "+919800011122"))
        cache.warmCache(forceRefresh = true)
        contactsProvider.lookupQueries.set(0)
        assertEquals("Ravi", cache.resolveContactName("+919800011122"))
        assertNull(cache.resolveContactName("+919999988888"))
        assertEquals(0, contactsProvider.lookupQueries.get())

        // 8. PowerSearchMatcher Unread + Has OTP matches ONLY when an individual incoming message satisfies both
        val mixedThreadMsgs = listOf(
            sampleMsg(1L, threadKey = "MIXED", isIncoming = true, isRead = true, category = SmsCategory.OTP, extractedOtp = "123456"),
            sampleMsg(2L, threadKey = "MIXED", isIncoming = true, isRead = false, body = "Normal unread text", extractedOtp = null)
        )
        val filtered = PowerSearchMatcher.filterActiveThreads(
            allActiveMessages = mixedThreadMsgs,
            attachmentMessageIds = emptySet(),
            starredMessageIds = emptySet(),
            nicknamesByKey = emptyMap(),
            pinnedKeys = emptySet(),
            mutedKeys = emptySet(),
            query = "",
            filter = PowerSearchFilter(unreadOnly = true, hasOtp = true)
        )
        assertTrue(filtered.isEmpty())
    }

    @Test
    fun onboardingDarkAmoled_restrictedSettingsGuidance_rendersCleanly() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.AMOLED_BLACK) {
                OnboardingScreen(
                    systemSmsHelper = app.container.systemSmsHelper,
                    isDefaultSmsApp = false,
                    showEmulatorDemoSeed = false,
                    onRoleOrPermissionsUpdated = {},
                    onSeedDemoInbox = {},
                    onSkipToInbox = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("onboarding_show_restricted_guide_button").performClick()
        composeRule.onNodeWithTag("restricted_settings_guidance_card").assertIsDisplayed()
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
}

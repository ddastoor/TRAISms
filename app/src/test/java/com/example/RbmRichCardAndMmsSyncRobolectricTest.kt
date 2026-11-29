package com.example

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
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
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.TraiMessageSimulator
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.flow.first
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
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class RbmRichCardAndMmsSyncRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private lateinit var smsProvider: FakeSmsContentProvider
    private lateinit var mmsProvider: FakeMmsContentProvider
    private lateinit var mmsSmsProvider: FakeMmsSmsContentProvider
    private lateinit var contactsProvider: FakeContactsContentProvider
    private val tempStorageDirs = mutableListOf<File>()

    @Before
    fun setUp(): Unit {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            app = context as TraiSmsApp
            systemSmsHelper = SystemSmsHelper(context)

            smsProvider = FakeSmsContentProvider()
            smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
            ShadowContentResolver.registerProviderInternal("sms", smsProvider)

            mmsProvider = FakeMmsContentProvider(createIsolatedDir("rbm_mms_blobs"))
            mmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms" })
            ShadowContentResolver.registerProviderInternal("mms", mmsProvider)

            mmsSmsProvider = FakeMmsSmsContentProvider()
            mmsSmsProvider.attachInfo(context, ProviderInfo().apply { authority = "mms-sms" })
            ShadowContentResolver.registerProviderInternal("mms-sms", mmsSmsProvider)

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
            context.getSystemService(NotificationManager::class.java).cancelAll()

            app.container.database.smsDao().deleteAllAttachments()
            app.container.database.smsDao().deleteAllMessages()
            app.container.settingsStore.updateSettings {
                AppSettings(
                    appLockEnabled = false,
                    initialSyncCompleted = false,
                    onboardingDismissed = true,
                    rcsChatsEnabled = true,
                    autoDownloadMms = true,
                    sendReadReceipts = true
                )
            }
        }
    }

    @After
    fun tearDown(): Unit {
        runBlocking {
            ShadowDialog.reset()
            ShadowRoleManager.reset()
            ShadowBiometricManager.reset()
            smsProvider.clear()
            mmsProvider.clear()
            mmsSmsProvider.clear()
            contactsProvider.setContacts(emptyList())
            app.container.database.smsDao().deleteAllAttachments()
            app.container.database.smsDao().deleteAllMessages()
            tempStorageDirs.forEach { it.deleteRecursively() }
            tempStorageDirs.clear()
        }
    }

    @Test
    fun `PhoneAndSenderNormalizer handles rbm bot prefixes business display names and placeholders`(): Unit {
        assertEquals(
            "burgerkingindia@rbm.goog",
            PhoneAndSenderNormalizer.unwrapTransportAddress("rbm:burgerkingindia@rbm.goog")
        )
        assertEquals(
            "burgerkingindia@rbm.goog",
            PhoneAndSenderNormalizer.unwrapTransportAddress("bot:burgerkingindia@rbm.goog")
        )
        assertEquals(
            "BURGER-KING-INDIA",
            PhoneAndSenderNormalizer.normalizeThreadKey("Burger King India")
        )
        assertNull(PhoneAndSenderNormalizer.contactMatchKey("Burger King India"))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender(""))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender("insert-address-token"))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender("unknown"))
        assertTrue(PhoneAndSenderNormalizer.isPlaceholderSender("rbm:UNKNOWN_SENDER"))
        assertFalse(PhoneAndSenderNormalizer.isPlaceholderSender("Burger King India"))
        assertEquals(1_732_500_000_000L, PhoneAndSenderNormalizer.normalizeEpochMillis(1_732_500_000L, 999L))
        assertEquals(999L, PhoneAndSenderNormalizer.normalizeEpochMillis(0L, 999L))
    }

    @Test
    fun `RcsInteropCodec parses RBM carousel JSON GSMA FT-HTTP XML and HTML strictly offline`(): Unit {
        val burgerKingJson = """
            {
              "message": {
                "contentMessage": {
                  "richCard": {
                    "carouselCard": {
                      "cardWidth": "MEDIUM",
                      "cardContents": [
                        {
                          "title": "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
                          "description": "Grab the Avengers Doomsday Whopper Deals with Limited-Edition Tumbler starting at just ₹549*. Visit Burger King India before Black Friday ends!",
                          "media": { "contentInfo": { "fileUrl": "https://cdn.example/bk1.jpg", "mimeType": "image/jpeg", "altText": "Black Friday Whopper Deal" } },
                          "suggestions": [{ "action": { "displayText": "Order Now", "openUrlAction": { "url": "https://bk.example/order" } } }]
                        },
                        {
                          "title": "Two Whoppers Black Friday Deal",
                          "description": "Grab 2 Veg Whoppers starting at ₹159*! Visit Burger King now! 👑",
                          "suggestions": [{ "action": { "displayText": "Order Now", "openUrlAction": { "url": "https://bk.example/two" } } }]
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = RcsInteropCodec.parseRbmPayload(burgerKingJson)
        assertNotNull(parsed)
        assertTrue(parsed!!.isCarousel)
        assertEquals(2, parsed.cards.size)
        assertEquals("BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤", parsed.cards[0].title)
        assertEquals("Order Now", parsed.cards[0].suggestions[0].label)
        assertEquals("OPEN_URL", parsed.cards[0].suggestions[0].kind)
        assertTrue(parsed.summaryText.contains("BLACK FRIDAY MEETS AVENGERS DOOMSDAY"))

        val encoded = RcsInteropCodec.encodeRbmPayload(parsed)
        val decoded = RcsInteropCodec.decodeRbmPayload(encoded)
        assertEquals(parsed, decoded)

        val ftXml = """
            <file xmlns="urn:gsma:params:xml:ns:rcs:rcs:fthttp">
              <file-info type="thumbnail"><file-size>1024</file-size><content-type>image/jpeg</content-type></file-info>
              <file-info type="file">
                <file-size>204800</file-size>
                <file-name>voucher_menu.pdf</file-name>
                <content-type>application/pdf</content-type>
                <data url="https://ft.example/voucher_menu.pdf" until="2026-12-31T23:59:59Z"/>
              </file-info>
            </file>
        """.trimIndent()
        val ftInfo = RcsInteropCodec.parseGsmaFtHttpXml(ftXml)
        assertNotNull(ftInfo)
        assertEquals("voucher_menu.pdf", ftInfo!!.fileName)
        assertEquals("application/pdf", ftInfo.contentType)
        assertEquals(204800L, ftInfo.fileSizeBytes)
        assertTrue(ftInfo.summaryText.contains("voucher_menu.pdf"))

        val cleanedHtml = RcsInteropCodec.stripHtmlOffline("<p>Hello&nbsp;<b>Burger King</b> &amp; Co.<br/>Order &gt; ₹549</p>")
        assertTrue(cleanedHtml.contains("Hello Burger King & Co."))
        assertTrue(cleanedHtml.contains("Order > ₹549"))
    }

    @Test
    fun `syncDeviceSmsInChunks recovers Burger King RBM carousel with OEM projection failure missing addr 137 and ISO-8859-1 UTF-8 subject`(): Unit = runBlocking {
        // Simulate OEM provider rejecting extended projection (throws IllegalArgumentException on m_type/sub_cs)
        mmsProvider.rejectExtendedProjection = true

        // Seed canonical address & conversation mapping for thread_id = 77
        mmsSmsProvider.seedThread(threadId = 77L, canonicalId = 501L, address = "Burger King India")

        // Seed Sat SMS in Promotional tab (unread)
        smsProvider.seedExistingMessage(
            id = 10L,
            threadId = 11L,
            address = "JK-AXISMR-P",
            body = "Axis Bank Weekend Dining Offer: 20% off",
            dateMillis = 1_732_350_000_000L,
            type = Telephony.Sms.MESSAGE_TYPE_INBOX,
            read = 0
        )

        // Seed Fri Burger King RBM MMS with missing addr 137 (only insert-address-token) and UTF-8 bytes wrapped in ISO-8859-1 subject
        val isoWrappedSubject = String("BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤".toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        val rbmJson = """{"message":{"contentMessage":{"richCard":{"carouselCard":{"cardContents":[{"title":"BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤","description":"Grab the Avengers Doomsday Whopper Deals with Limited-Edition Tumbler starting at just ₹549*. Visit Burger King India before Black Friday ends!","suggestions":[{"action":{"displayText":"Order Now","openUrlAction":{"url":"https://bk.example/order"}}}]},{"title":"Two Whoppers Deal","description":"Grab 2 Veg Whoppers starting at ₹159*! Visit Burger King now!","suggestions":[{"action":{"displayText":"Order Now"}}]}]}}}}}"""

        mmsProvider.seedCustomMms(
            id = 2001L,
            threadId = 77L,
            dateSec = 1_732_260_000L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 1,
            subject = isoWrappedSubject,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("insert-address-token" to 137, "+919800001111" to 151),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "rbm.json",
                    inlineText = rbmJson,
                    blobBytes = null
                )
            )
        )

        val repo = app.container.smsRepository
        repo.syncDeviceSmsInChunks()

        val allMsgs = app.container.database.smsDao().getAllMessagesSnapshot()
        val bkMsg = allMsgs.firstOrNull { it.systemMmsId == 2001L }
        assertNotNull("Burger King RBM MMS should have been imported despite OEM projection rejection and missing addr 137", bkMsg)
        assertEquals("Burger King India", bkMsg!!.rawAddress)
        assertEquals("BURGER-KING-INDIA", bkMsg.threadKey)
        assertEquals(SmsCategory.PROMOTIONAL, bkMsg.category)
        assertEquals("RCS", bkMsg.transportType)
        assertEquals("BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤", bkMsg.mmsSubject)
        assertTrue(bkMsg.body.contains("BLACK FRIDAY MEETS AVENGERS DOOMSDAY"))
        assertFalse(bkMsg.isHiddenReaction)

        val attachments = app.container.database.smsDao().getAttachmentsForMessage(bkMsg.id)
        assertEquals(1, attachments.size)
        assertEquals(RcsInteropCodec.MIME_RBM_CARD, attachments[0].contentType)

        // Search must locate Burger King India
        val searchHits = repo.searchActiveThreads("Burger King").first()
        assertEquals(listOf("BURGER-KING-INDIA"), searchHits.map { it.threadKey })
    }

    @Test
    fun `syncDeviceSmsInChunks handles same-second distinct MMS ids heals incomplete rows and runs TraiMessageSimulator RBM scenario`(): Unit = runBlocking {
        mmsProvider.rejectExtendedProjection = false

        // Two distinct MMS messages arriving in the exact same second with identical text fallback
        val sameSec = 1_732_400_000L
        mmsProvider.seedCustomMms(
            id = 3001L,
            threadId = 81L,
            dateSec = sameSec,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 0,
            subject = null,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart("image/png", "deal1.png", null, byteArrayOf(1, 2, 3, 4))
            )
        )
        mmsProvider.seedCustomMms(
            id = 3002L,
            threadId = 81L,
            dateSec = sameSec,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 0,
            subject = null,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart("image/png", "deal2.png", null, byteArrayOf(5, 6, 7, 8, 9))
            )
        )

        // Seed an incomplete m_type=130 notification MMS that later materializes parts & sender
        mmsProvider.seedCustomMms(
            id = 3003L,
            threadId = 82L,
            dateSec = sameSec + 10L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 0,
            subject = null,
            creator = "com.google.android.apps.messaging",
            addrs = listOf("insert-address-token" to 137),
            parts = emptyList(),
            messageType = 130,
            contentLocation = "http://localhost/mms/3003",
            messageSize = 4096L
        )

        val repo = app.container.smsRepository
        repo.syncDeviceSmsInChunks()

        val dao = app.container.database.smsDao()
        val synced = dao.getAllMessagesSnapshot()
        assertNotNull(synced.firstOrNull { it.systemMmsId == 3001L })
        assertNotNull(synced.firstOrNull { it.systemMmsId == 3002L })
        val pendingRow = synced.firstOrNull { it.systemMmsId == 3003L }
        assertNotNull(pendingRow)
        assertEquals("PENDING_DOWNLOAD", pendingRow!!.deliveryStatus)

        // Now materialize sender & RBM part on 3003L and verify healing on next sync
        mmsProvider.seedCustomMms(
            id = 3003L,
            threadId = 82L,
            dateSec = sameSec + 10L,
            box = Telephony.Mms.MESSAGE_BOX_INBOX,
            read = 1,
            subject = "Black Friday Deals",
            creator = "com.google.android.apps.messaging",
            addrs = listOf("Burger King India" to 137),
            parts = listOf(
                FakeMmsContentProvider.SeedPart(
                    ct = "application/vnd.gsma.botmessage.v1.0+json",
                    name = "rbm.json",
                    inlineText = """{"text":"Grab 2 Veg Whoppers starting at ₹159*! Order now!"}""",
                    blobBytes = null
                )
            ),
            messageType = 132
        )
        repo.syncDeviceSmsInChunks()

        val healed = dao.getMessageById(pendingRow.id)!!
        assertEquals("NONE", healed.deliveryStatus)
        assertEquals("Burger King India", healed.rawAddress)
        assertEquals(SmsCategory.PROMOTIONAL, healed.category)
        assertTrue(healed.body.contains("Whoppers"))

        // Run TraiMessageSimulator RBM scenario
        val rbmScenario = TraiMessageSimulator.buildDefaultScenarios().first { it.id == "rbm_burger_king_carousel" }
        val simRes = TraiMessageSimulator.simulateScenario(repo, dao, rbmScenario)
        assertTrue("Expected RBM simulator scenario to pass: ${simRes.detail}", simRes.passed)
    }

    @Test
    fun `MessagesScreen shows inline footer to reveal read Burger King thread alongside unread thread`(): Unit {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        var showUnreadOnly by mutableStateOf(true)
        val unreadThread = ThreadSummary(
            latestMessageId = 1L,
            threadKey = "JK-AXISMR-P",
            rawAddress = "JK-AXISMR-P",
            contactName = null,
            latestBody = "Axis Bank Weekend Offer",
            latestTimestampMillis = 1_732_500_000_000L,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 1,
            messageCount = 1,
            classificationSource = "TRAI_DLT_P"
        )
        val readBkThread = ThreadSummary(
            latestMessageId = 2L,
            threadKey = "BURGER-KING-INDIA",
            rawAddress = "Burger King India",
            contactName = null,
            latestBody = "BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤",
            latestTimestampMillis = 1_732_400_000_000L,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            isArchived = false,
            unreadCount = 0,
            messageCount = 1,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS"
        )

        activity.setContent {
            val visibleThreads = if (showUnreadOnly) listOf(unreadThread) else listOf(unreadThread, readBkThread)
            TraiSmsTheme {
                MessagesScreen(
                    selectedCategory = SmsCategory.PROMOTIONAL,
                    threads = visibleThreads,
                    categoryCounts = mapOf(
                        SmsCategory.PROMOTIONAL to CategoryUnreadCount(
                            category = SmsCategory.PROMOTIONAL,
                            unreadCount = 1,
                            totalCount = 2
                        )
                    ),
                    totalMessageCount = 2,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    activeRegionBadge = "IN (Auto)",
                    syncProgress = com.example.data.sms.SyncProgressState(),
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
                    showUnreadOnly = showUnreadOnly,
                    onToggleCategoryUnreadOnly = { _, unread -> showUnreadOnly = unread }
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("thread_row_JK-AXISMR-P").assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithTag("thread_row_BURGER-KING-INDIA").fetchSemanticsNodes().size)
        composeTestRule.onNodeWithTag("show_read_threads_footer_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertFalse(showUnreadOnly)
        composeTestRule.onNodeWithTag("thread_row_BURGER-KING-INDIA").assertIsDisplayed()
    }

    @Test
    fun `ThreadDetailScreen renders RCS Business banner and RBM carousel cards with offline CTA feedback`(): Unit {
        val payload = RcsInteropCodec.parseRbmPayload(
            """{"message":{"contentMessage":{"richCard":{"carouselCard":{"cardContents":[{"title":"BLACK FRIDAY MEETS AVENGERS DOOMSDAY 💚🖤","description":"Grab the Avengers Doomsday Whopper Deals starting at ₹549*!","media":{"contentInfo":{"mimeType":"image/png","altText":"Black Friday Banner"}},"suggestions":[{"action":{"displayText":"Order Now","openUrlAction":{"url":"https://bk.example/order"}}}]},{"title":"Two Whoppers Deal","description":"Grab 2 Veg Whoppers starting at ₹159*!","suggestions":[{"action":{"displayText":"Order Now"}}]}]}}}}}"""
        )!!
        val msg = SmsMessageEntity(
            id = 42L,
            threadKey = "BURGER-KING-INDIA",
            rawAddress = "Burger King India",
            contactName = null,
            body = payload.summaryText,
            bodySha256 = "sha_bk",
            timestampMillis = 1_732_500_000_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            confidenceScore = 0.95f,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS"
        )
        val rbmAtt = MmsAttachmentEntity(
            id = 99L,
            messageId = 42L,
            partIndex = 0,
            contentType = RcsInteropCodec.MIME_RBM_CARD,
            fileName = "rbm_card.json",
            localFilePath = null,
            contentId = null,
            sizeBytes = 512L,
            textContent = RcsInteropCodec.encodeRbmPayload(payload)
        )

        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        ThreadDetailScreen(
                            threadKey = "BURGER-KING-INDIA",
                            messages = listOf(msg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            attachmentsByMessageId = mapOf(42L to listOf(rbmAtt)),
                            systemSmsHelper = systemSmsHelper
                        )
                    }
                }
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rcs_business_chat_banner", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("thread_messages_list").performScrollToIndex(1)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rbm_card_carousel_42", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_42_0", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_title_42_0", useUnmergedTree = true)
                .assertTextContains("BLACK FRIDAY MEETS AVENGERS DOOMSDAY", substring = true)
            composeTestRule.onNodeWithTag("rbm_card_action_42_0_0", useUnmergedTree = true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            val launched = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull("Expected browser VIEW intent for https Order Now CTA", launched)
            assertEquals(android.content.Intent.ACTION_VIEW, launched!!.action)
            assertEquals("https://bk.example/order", launched.dataString)
            composeTestRule.onNodeWithText("Opening in browser: Order Now").assertIsDisplayed()
        }
    }

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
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
        data class SmsRow(val id: Long, val threadId: Long, val address: String, val body: String, val dateMillis: Long, val type: Int, var read: Int)
        private val nextId = AtomicLong(1000L)
        private val rows = ConcurrentHashMap<Long, SmsRow>()
        override fun onCreate(): Boolean = true
        fun clear() = rows.clear()
        fun seedExistingMessage(id: Long, threadId: Long, address: String, body: String, dateMillis: Long, type: Int, read: Int) {
            rows[id] = SmsRow(id, threadId, address, body, dateMillis, type, read)
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(Telephony.Sms._ID, Telephony.Sms.THREAD_ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ))
            val targetTid = if (selection?.contains("thread_id") == true) selectionArgs?.firstOrNull()?.toLongOrNull() else null
            rows.values
                .filter { targetTid == null || it.threadId == targetTid }
                .sortedByDescending { it.dateMillis }
                .forEach {
                    c.addRow(arrayOf<Any?>(it.id, it.threadId, it.address, it.body, it.dateMillis, it.type, it.read))
                }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsSmsContentProvider : ContentProvider() {
        private val canonical = ConcurrentHashMap<Long, String>()
        private val threads = ConcurrentHashMap<Long, String>()
        override fun onCreate(): Boolean = true
        fun clear() {
            canonical.clear()
            threads.clear()
        }
        fun seedThread(threadId: Long, canonicalId: Long, address: String) {
            canonical[canonicalId] = address
            threads[threadId] = canonicalId.toString()
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
            val lastSeg = uri.lastPathSegment
            if (lastSeg == "canonical-addresses") {
                val c = MatrixCursor(arrayOf("_id", "address"))
                canonical.forEach { (id, addr) -> c.addRow(arrayOf<Any?>(id, addr)) }
                return c
            }
            if (lastSeg == "conversations") {
                val c = MatrixCursor(arrayOf("_id", "recipient_ids"))
                threads.forEach { (tid, recIds) -> c.addRow(arrayOf<Any?>(tid, recIds)) }
                return c
            }
            return null
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeMmsContentProvider(private val blobDir: File) : ContentProvider() {
        data class SeedPart(val ct: String, val name: String?, val inlineText: String?, val blobBytes: ByteArray?)
        data class MmsRow(
            val id: Long,
            val threadId: Long,
            val dateSec: Long,
            val box: Int,
            val read: Int,
            val subject: String?,
            val creator: String,
            val messageType: Int,
            val contentLocation: String?,
            val messageSize: Long
        )
        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(val partId: Long, val mmsId: Long, val ct: String, val name: String?, val text: String?, val blobFile: File?)

        var rejectExtendedProjection: Boolean = false
        private val nextPartId = AtomicLong(4000L)
        private val mmsRows = ConcurrentHashMap<Long, MmsRow>()
        private val addrRows = mutableListOf<AddrRow>()
        private val partRows = ConcurrentHashMap<Long, PartRow>()

        override fun onCreate(): Boolean = true
        fun clear() {
            mmsRows.clear()
            addrRows.clear()
            partRows.clear()
            rejectExtendedProjection = false
        }

        fun seedCustomMms(
            id: Long,
            threadId: Long,
            dateSec: Long,
            box: Int,
            read: Int,
            subject: String?,
            creator: String,
            addrs: List<Pair<String, Int>>,
            parts: List<SeedPart>,
            messageType: Int = 132,
            contentLocation: String? = null,
            messageSize: Long = 0L
        ) {
            mmsRows[id] = MmsRow(id, threadId, dateSec, box, read, subject, creator, messageType, contentLocation, messageSize)
            addrRows.removeAll { it.mmsId == id }
            addrs.forEach { (addr, type) -> addrRows.add(AddrRow(id, addr, type)) }
            partRows.entries.removeIf { it.value.mmsId == id }
            parts.forEach { p ->
                val pId = nextPartId.incrementAndGet()
                val f = p.blobBytes?.let { bytes -> File(blobDir, "part_$pId.bin").apply { writeBytes(bytes) } }
                partRows[pId] = PartRow(pId, id, p.ct, p.name, p.inlineText, f)
            }
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[1] == "addr") {
                val mmsId = segs[0].toLongOrNull() ?: -1L
                val c = MatrixCursor(arrayOf(Telephony.Mms.Addr.ADDRESS, Telephony.Mms.Addr.TYPE))
                addrRows.filter { it.mmsId == mmsId }.forEach { c.addRow(arrayOf<Any?>(it.address, it.type)) }
                return c
            }
            if (segs.size == 1 && segs[0] == "part") {
                val mmsId = selectionArgs?.firstOrNull()?.toLongOrNull() ?: -1L
                val c = MatrixCursor(arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME, Telephony.Mms.Part.CONTENT_LOCATION, Telephony.Mms.Part.CONTENT_ID, Telephony.Mms.Part.TEXT, Telephony.Mms.Part.CHARSET))
                partRows.values.filter { it.mmsId == mmsId }.forEach {
                    c.addRow(arrayOf<Any?>(it.partId, it.ct, it.name, it.name, null, it.text, 106))
                }
                return c
            }
            if (rejectExtendedProjection && projection != null && projection.contains(Telephony.Mms.MESSAGE_TYPE)) {
                throw IllegalArgumentException("Invalid column m_type on OEM provider")
            }
            val c = MatrixCursor(
                arrayOf(
                    Telephony.Mms._ID,
                    Telephony.Mms.THREAD_ID,
                    Telephony.Mms.DATE,
                    Telephony.Mms.DATE_SENT,
                    Telephony.Mms.MESSAGE_BOX,
                    Telephony.Mms.MESSAGE_TYPE,
                    Telephony.Mms.READ,
                    Telephony.Mms.SUBJECT,
                    Telephony.Mms.SUBJECT_CHARSET,
                    Telephony.Mms.CREATOR,
                    Telephony.Mms.TRANSACTION_ID,
                    Telephony.Mms.CONTENT_LOCATION,
                    Telephony.Mms.MESSAGE_SIZE
                )
            )
            mmsRows.values.sortedByDescending { it.dateSec }.forEach {
                c.addRow(
                    arrayOf<Any?>(
                        it.id,
                        it.threadId,
                        it.dateSec,
                        it.dateSec,
                        it.box,
                        it.messageType,
                        it.read,
                        it.subject,
                        106,
                        it.creator,
                        "tx_${it.id}",
                        it.contentLocation,
                        it.messageSize
                    )
                )
            }
            return c
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val segs = uri.pathSegments
            if (segs.size == 2 && segs[0] == "part") {
                val pId = segs[1].toLongOrNull() ?: return null
                val file = partRows[pId]?.blobFile ?: return null
                return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return null
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, 9999L)
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private class FakeContactsContentProvider : ContentProvider() {
        private var list: List<Pair<String, String>> = emptyList()
        override fun onCreate(): Boolean = true
        fun setContacts(items: List<Pair<String, String>>) { list = items }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val c = MatrixCursor(arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER))
            list.forEach { (n, p) -> c.addRow(arrayOf(n, p)) }
            return c
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}

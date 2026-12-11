package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.RbmSuggestionAction
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SystemSmsHelper
import com.example.domain.classifier.PhoneAndSenderNormalizer
import com.example.ui.archive.ArchiveScreen
import com.example.ui.messages.MessagesScreen
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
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
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class GsmaRbmCarouselAndSenderPolishRobolectricTest {

    @get:Rule(order = 0)
    val snapshotSyncRule: TestRule = createComposeSnapshotSyncRule()

    @get:Rule(order = 1)
    val composeTestRule = createEmptyComposeRule()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private lateinit var systemSmsHelper: SystemSmsHelper
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)
        runBlocking {
            app.container.database.smsDao().deleteAllAttachments()
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @After
    fun tearDown() {
        tempFiles.forEach { it.delete() }
        tempFiles.clear()
        runBlocking {
            app.container.database.smsDao().deleteAllAttachments()
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @Test
    fun `formatDisplaySender and isRbmAgentAddress humanize RBM handles and leave TRAI or phones intact`() {
        assertTrue(PhoneAndSenderNormalizer.isRbmAgentAddress("burger_king_india_ixyeuooe_agent@rbm.goog"))
        assertTrue(PhoneAndSenderNormalizer.isRbmAgentAddress("rbm:sbi_card_9f8a7b6c_agent@rbm.goog"))
        assertTrue(PhoneAndSenderNormalizer.isRbmAgentAddress("bot:flipkart_a1b2c3d4_bot@botplatform.com"))
        assertFalse(PhoneAndSenderNormalizer.isRbmAgentAddress("VM-HDFCBK-T"))
        assertFalse(PhoneAndSenderNormalizer.isRbmAgentAddress("+919876543210"))
        assertFalse(PhoneAndSenderNormalizer.isRbmAgentAddress("alice@example.com"))

        assertEquals(
            "Burger King India",
            PhoneAndSenderNormalizer.formatDisplaySender("burger_king_india_ixyeuooe_agent@rbm.goog")
        )
        assertEquals(
            "SBI Card",
            PhoneAndSenderNormalizer.formatDisplaySender("rbm:sbi_card_9f8a7b6c_agent@rbm.goog")
        )
        assertEquals(
            "HDFC Bank Official",
            PhoneAndSenderNormalizer.formatDisplaySender("hdfc_bank_official_agent@rbm.goog")
        )
        assertEquals(
            "Axis Bank Services",
            PhoneAndSenderNormalizer.formatDisplaySender("axis_bank_services_agent@rbm.goog")
        )
        assertEquals(
            "IRCTC India",
            PhoneAndSenderNormalizer.formatDisplaySender("irctc_india_ab12cd34_agent@rbm.goog")
        )
        assertEquals("VM-HDFCBK-T", PhoneAndSenderNormalizer.formatDisplaySender("VM-HDFCBK-T"))
        assertEquals("JK-AXISMR-P", PhoneAndSenderNormalizer.formatDisplaySender("JK-AXISMR-P"))
        assertEquals("+919876543210", PhoneAndSenderNormalizer.formatDisplaySender("+919876543210"))
        assertEquals("56767", PhoneAndSenderNormalizer.formatDisplaySender("56767"))
        assertEquals("Burger King India", PhoneAndSenderNormalizer.formatDisplaySender("Burger King India"))
    }

    @Test
    fun `RcsInteropCodec parses GSMA UP 2_0 generalPurposeCardCarousel generalPurposeCard and actions offline`() {
        val gsmaCarouselJson = """
            {
              "generalPurposeCardCarousel": {
                "layout": { "cardWidth": "MEDIUM" },
                "content": [
                  {
                    "media": {
                      "mediaUrl": "https://cdn.example.invalid/fries.jpg",
                      "mediaContentType": "image/jpeg",
                      "contentDescription": "Regular Fries 39 Offer"
                    },
                    "title": "BLACK FRIDAY FRIES DEAL",
                    "description": "Regular Fries at just ₹39!",
                    "suggestions": [
                      {
                        "action": {
                          "displayText": "Order Now",
                          "urlAction": {
                            "openUrl": { "url": "https://burgerking.in/order-fries" }
                          }
                        }
                      },
                      {
                        "action": {
                          "displayText": "Find Store",
                          "mapAction": {
                            "showLocation": {
                              "location": {
                                "latitude": "19.0760",
                                "longitude": "72.8777",
                                "label": "Burger King Mumbai"
                              }
                            }
                          }
                        }
                      }
                    ]
                  },
                  {
                    "media": {
                      "mediaUrl": "https://cdn.example.invalid/softie.jpg",
                      "thumbnailContentType": "image/png"
                    },
                    "title": "VANILLA SOFTIE",
                    "description": "Deal at ₹19",
                    "suggestions": [
                      {
                        "action": {
                          "displayText": "Call Outlet",
                          "dialerAction": {
                            "dialPhoneNumber": { "phoneNumber": "+911800123456" }
                          }
                        }
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val parsed = RcsInteropCodec.parseRbmPayload(gsmaCarouselJson)
        assertNotNull(parsed)
        assertTrue(parsed!!.isCarousel)
        assertEquals(2, parsed.cards.size)
        assertEquals("BLACK FRIDAY FRIES DEAL", parsed.cards[0].title)
        assertEquals("Regular Fries 39 Offer", parsed.cards[0].mediaAltText)
        assertEquals("image/jpeg", parsed.cards[0].mediaMimeType)
        assertEquals("Order Now", parsed.cards[0].suggestions[0].label)
        assertEquals("OPEN_URL", parsed.cards[0].suggestions[0].kind)
        assertEquals("https://burgerking.in/order-fries", parsed.cards[0].suggestions[0].url)
        assertEquals("OPEN_MAP", parsed.cards[0].suggestions[1].kind)
        assertTrue(parsed.cards[0].suggestions[1].url!!.startsWith("geo:19.0760,72.8777"))

        assertEquals("DIAL", parsed.cards[1].suggestions[0].kind)
        assertEquals("+911800123456", parsed.cards[1].suggestions[0].phoneNumber)

        val singleCardJson = """
            {
              "generalPurposeCard": {
                "content": {
                  "media": { "mediaUrl": "https://cdn.example.invalid/single.jpg" },
                  "title": "SINGLE WHOPPER DEAL",
                  "description": "Valid today only"
                }
              }
            }
        """.trimIndent()
        val parsedSingle = RcsInteropCodec.parseRbmPayload(singleCardJson)
        assertNotNull(parsedSingle)
        assertFalse(parsedSingle!!.isCarousel)
        assertEquals(1, parsedSingle.cards.size)
        assertEquals("image/*", parsedSingle.cards[0].mediaMimeType)
    }

    @Test
    fun `already-imported Burger King 4-image MMS without JSON upgrades to horizontal carousel and readable header on 360dp viewport`() {
        val rawHandle = "burger_king_india_ixyeuooe_agent@rbm.goog"
        val body = "Grab the Avengers Doomsday Whopper Deals starting at just ₹549*."
        val msg = SmsMessageEntity(
            id = 701L,
            threadKey = "BURGER_KING_INDIA_IXYEUOOE_AGENT@RBM.GOOG",
            rawAddress = rawHandle,
            contactName = null,
            body = body,
            bodySha256 = BackupCryptoEngine.sha256Hex(body),
            timestampMillis = 1_732_260_000_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            confidenceScore = 0.94f,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS",
            systemMmsId = 9001L
        )
        val imgs = (0 until 4).map { idx ->
            val f = createTinyImageFile("bk_banner_$idx.jpg")
            MmsAttachmentEntity(
                id = 800L + idx,
                messageId = 701L,
                partIndex = idx,
                contentType = "image/jpeg",
                fileName = f.name,
                localFilePath = f.absolutePath,
                contentId = null,
                sizeBytes = f.length(),
                textContent = null
            )
        }

        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 360.dp, height = 780.dp)) {
                        ThreadDetailScreen(
                            threadKey = msg.threadKey,
                            messages = listOf(msg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            attachmentsByMessageId = mapOf(701L to imgs),
                            systemSmsHelper = systemSmsHelper
                        )
                    }
                }
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Burger King India", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("thread_header_rbm_badge", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rcs_business_chat_banner", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rcs_business_readonly_footer", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertTextContains("Burger King India", substring = true)

            composeTestRule.onNodeWithTag("thread_messages_list").performScrollToIndex(1)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("rbm_card_carousel_701", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_701_0", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.waitUntil(timeoutMillis = 15_000L) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                composeTestRule.onAllNodesWithTag("rbm_card_image_701_0", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.onNodeWithTag("rbm_card_image_701_0", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("rbm_card_page_badge_701_0", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertTextContains("1/4", substring = true)

            // Caption still renders cleanly below image-only carousel
            composeTestRule.onNodeWithTag("thread_message_text_701", useUnmergedTree = true)
                .assertIsDisplayed()
                .assertTextContains("Avengers Doomsday Whopper Deals", substring = true)

            // Tapping carousel image opens full-screen image preview dialog
            composeTestRule.onNodeWithTag("rbm_card_image_701_0", useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("mms_image_fullscreen_dialog").assertIsDisplayed()
        }
    }

    @Test
    fun `RBM CTA intent validation blocks unsafe schemes and dispatches valid browser dialer and map intents`() {
        val jsPayload = RcsInteropCodec.encodeRbmPayload(
            com.example.data.sms.ParsedRbmPayload(
                isCarousel = false,
                cards = listOf(
                    com.example.data.sms.RbmRichCard(
                        title = "Security Test Offer",
                        description = "Tap buttons below",
                        suggestions = listOf(
                            RbmSuggestionAction(label = "Bad JS", kind = "OPEN_URL", url = "javascript:alert(1)"),
                            RbmSuggestionAction(label = "Bad File", kind = "OPEN_URL", url = "file:///etc/passwd"),
                            RbmSuggestionAction(label = "Call Support", kind = "DIAL", phoneNumber = "+911800123456"),
                            RbmSuggestionAction(label = "Store Map", kind = "OPEN_MAP", url = "geo:19.0760,72.8777")
                        )
                    )
                ),
                summaryText = "Security Test Offer"
            )
        )
        val msg = SmsMessageEntity(
            id = 702L,
            threadKey = "BURGER_KING_INDIA_IXYEUOOE_AGENT@RBM.GOOG",
            rawAddress = "burger_king_india_ixyeuooe_agent@rbm.goog",
            contactName = null,
            body = "Security Test Offer",
            bodySha256 = BackupCryptoEngine.sha256Hex("Security Test Offer"),
            timestampMillis = 1_732_260_000_000L,
            isIncoming = true,
            isRead = true,
            isArchived = false,
            category = SmsCategory.PROMOTIONAL,
            extractedOtp = null,
            confidenceScore = 0.9f,
            classificationSource = "EMBEDDED_MODEL",
            transportType = "RCS"
        )
        val att = MmsAttachmentEntity(
            id = 810L,
            messageId = 702L,
            partIndex = 0,
            contentType = RcsInteropCodec.MIME_RBM_CARD,
            fileName = "card.json",
            localFilePath = null,
            contentId = null,
            sizeBytes = jsPayload.length.toLong(),
            textContent = jsPayload
        )

        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                        ThreadDetailScreen(
                            threadKey = msg.threadKey,
                            messages = listOf(msg),
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            attachmentsByMessageId = mapOf(702L to listOf(att)),
                            systemSmsHelper = systemSmsHelper
                        )
                    }
                }
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_messages_list").performScrollToIndex(1)
            composeTestRule.waitForIdle()

            // Unsafe schemes must NEVER dispatch an Android Activity intent
            composeTestRule.onNodeWithTag("rbm_card_action_702_0_0", useUnmergedTree = true).performClick()
            composeTestRule.waitForIdle()
            assertNull(Shadows.shadowOf(activity).nextStartedActivity)
            composeTestRule.onNodeWithText("Blocked unsafe link scheme").assertIsDisplayed()

            composeTestRule.onNodeWithTag("rbm_card_action_702_0_1", useUnmergedTree = true).performClick()
            composeTestRule.waitForIdle()
            assertNull(Shadows.shadowOf(activity).nextStartedActivity)

            // Safe DIAL intent
            composeTestRule.onNodeWithTag("rbm_card_action_702_0_2", useUnmergedTree = true).performClick()
            composeTestRule.waitForIdle()
            val dialIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull(dialIntent)
            assertEquals(Intent.ACTION_DIAL, dialIntent!!.action)
            assertEquals("tel", dialIntent.data?.scheme)
            assertEquals("+911800123456", dialIntent.data?.schemeSpecificPart)

            // Safe GEO map intent
            composeTestRule.onNodeWithTag("rbm_card_action_702_0_3", useUnmergedTree = true).performClick()
            composeTestRule.waitForIdle()
            val mapIntent = Shadows.shadowOf(activity).nextStartedActivity
            assertNotNull(mapIntent)
            assertEquals(Intent.ACTION_VIEW, mapIntent!!.action)
            assertEquals("geo:19.0760,72.8777", mapIntent.dataString)
        }
    }

    @Test
    fun `inbox and archive display humanized RBM sender and searchActiveThreads matches spaces against underscores`(): Unit = runBlocking {
        val rawHandle = "burger_king_india_ixyeuooe_agent@rbm.goog"
        val dao = app.container.database.smsDao()
        dao.insertMessage(
            SmsMessageEntity(
                threadKey = "BURGER_KING_INDIA_IXYEUOOE_AGENT@RBM.GOOG",
                rawAddress = rawHandle,
                contactName = null,
                body = "📎 4 Images",
                bodySha256 = BackupCryptoEngine.sha256Hex("4imgs"),
                timestampMillis = 1_732_260_000_000L,
                isIncoming = true,
                isRead = true,
                isArchived = false,
                category = SmsCategory.PROMOTIONAL,
                extractedOtp = null,
                confidenceScore = 0.9f,
                classificationSource = "EMBEDDED_MODEL",
                transportType = "RCS"
            )
        )

        val hits = app.container.smsRepository.searchActiveThreads("Burger King").first()
        assertEquals(listOf("BURGER_KING_INDIA_IXYEUOOE_AGENT@RBM.GOOG"), hits.map { it.threadKey })

        val bkSummary = hits.first()
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 360.dp, height = 780.dp)) {
                        MessagesScreen(
                            selectedCategory = SmsCategory.PROMOTIONAL,
                            threads = listOf(bkSummary),
                            categoryCounts = mapOf(SmsCategory.PROMOTIONAL to com.example.data.db.CategoryUnreadCount(SmsCategory.PROMOTIONAL, 0, 1)),
                            totalMessageCount = 1,
                            searchQuery = "",
                            leftSwipeAction = LeftSwipeAction.ARCHIVE,
                            activeRegionBadge = "IN (TRAI)",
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
                            showUnreadOnly = false
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Burger King India", useUnmergedTree = true).assertIsDisplayed()
            composeTestRule.onNodeWithTag("thread_rbm_verified_badge_${bkSummary.threadKey}", useUnmergedTree = true)
                .assertIsDisplayed()
        }

        val archivedSummary = bkSummary.copy(isArchived = true)
        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            controller.setup()
            val activity = controller.get()
            activity.setContent {
                TraiSmsTheme {
                    Box(modifier = Modifier.size(width = 360.dp, height = 780.dp)) {
                        ArchiveScreen(
                            archivedThreads = listOf(archivedSummary),
                            onOpenThread = {},
                            onSetThreadArchived = { _, _ -> },
                            onSetThreadsArchived = { _, _ -> },
                            onDeleteThreads = {},
                            onAssignSenderCategory = { _, _, _, _ -> }
                        )
                    }
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Burger King India", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    private fun createTinyImageFile(name: String): File {
        val file = File(context.cacheDir, "${System.nanoTime()}_$name")
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        tempFiles.add(file)
        return file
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

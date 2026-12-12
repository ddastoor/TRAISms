package com.example

import android.Manifest
import android.app.Activity
import android.app.Application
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
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PersistableBundle
import android.os.Process
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.CarrierConfigManager
import android.telephony.SmsManager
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.crypto.LeftSwipeAction
import com.example.data.crypto.SmsFontSize
import com.example.data.db.CategoryUnreadCount
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.StarredMessageEntity
import com.example.data.db.ThreadSummary
import com.example.data.sms.MmsPart
import com.example.data.sms.MmsPduCodec
import com.example.data.sms.MmsPduType
import com.example.data.sms.MmsSendReqInput
import com.example.data.sms.ParsedRbmPayload
import com.example.data.sms.PendingMmsAttachment
import com.example.data.sms.RbmRichCard
import com.example.data.sms.RbmSuggestionAction
import com.example.data.sms.RcsInteropCodec
import com.example.data.sms.SmsMmsStatusReceiver
import com.example.data.sms.SmsNotificationHelper
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.data.sms.suggestedSaveFileName
import com.example.ui.MainViewModel
import com.example.ui.messages.MessagesScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.CategoryOtpBg
import com.example.ui.theme.CategoryOtpFg
import com.example.ui.theme.ErrorContainerRose
import com.example.ui.theme.ErrorCrimson
import com.example.ui.theme.IphoneBubbleChipBg
import com.example.ui.theme.IphoneBubbleMetadataDark
import com.example.ui.theme.IphoneBubbleSubCardBg
import com.example.ui.theme.IphoneBubbleTextBlack
import com.example.ui.theme.IphoneIncomingBubbleBg
import com.example.ui.theme.IphoneIncomingBubbleBorder
import com.example.ui.theme.IphoneOutgoingBubbleBg
import com.example.ui.theme.IphoneOutgoingBubbleBorder
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import com.example.worker.AutoDeleteCleanupWorker
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowCarrierConfigManager
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowRoleManager
import org.robolectric.shadows.ShadowSubscriptionManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class BubblesMmsReadAutoDeleteRobolectricTest {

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
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        systemSmsHelper = SystemSmsHelper(context)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        notificationManager.cancelAll()
        notificationHelper = SmsNotificationHelper(context)

        smsProvider = FakeSmsContentProvider()
        smsProvider.attachInfo(context, ProviderInfo().apply { authority = "sms" })
        ShadowContentResolver.registerProviderInternal("sms", smsProvider)

        mmsProvider = FakeMmsContentProvider(createIsolatedDir("bubbles_mms_blobs"))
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
        ShadowSubscriptionManager.reset()
        ShadowCarrierConfigManager.reset()
        resetFileProviderCache()

        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.database.pinnedThreadDao().deleteAllPinnedThreads()
        app.container.database.starredMessageDao().deleteAllStarredMessages()
        app.container.settingsStore.updateSettings {
            AppSettings(
                promoAutoDeleteDays = 0,
                otpAutoDeleteDays = 0,
                sectionAutoDeleteDays = emptyMap(),
                initialSyncCompleted = true,
                onboardingDismissed = true,
                categoryShowUnreadOnly = emptyMap()
            )
        }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        ShadowDialog.reset()
        ShadowRoleManager.reset()
        ShadowSubscriptionManager.reset()
        ShadowCarrierConfigManager.reset()
        resetFileProviderCache()
        notificationManager.cancelAll()
        smsProvider.clear()
        mmsProvider.clear()
        contactsProvider.setContacts(emptyList())
        app.container.database.smsDao().deleteAllAttachments()
        app.container.database.smsDao().deleteAllMessages()
        app.container.database.pinnedThreadDao().deleteAllPinnedThreads()
        app.container.database.starredMessageDao().deleteAllStarredMessages()
        app.container.settingsStore.updateSettings {
            AppSettings(
                promoAutoDeleteDays = 0,
                otpAutoDeleteDays = 0,
                sectionAutoDeleteDays = emptyMap(),
                initialSyncCompleted = true,
                onboardingDismissed = true,
                categoryShowUnreadOnly = emptyMap()
            )
        }
        tempStorageDirs.forEach { it.deleteRecursively() }
        tempStorageDirs.clear()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h960dp-xxhdpi")
    fun `item 1 iphone blue outgoing and green incoming bubbles maintain black contrast and alignment across themes and screen widths`() {
        // Verify bubble color tokens and WCAG AAA contrast
        assertEquals(1f, IphoneOutgoingBubbleBg.alpha, 0.001f)
        assertEquals(1f, IphoneIncomingBubbleBg.alpha, 0.001f)
        assertTrue("Outgoing bubble must be Light Blue (B > R)", IphoneOutgoingBubbleBg.blue > IphoneOutgoingBubbleBg.red)
        assertTrue("Outgoing bubble must be Light Blue (B > G)", IphoneOutgoingBubbleBg.blue > IphoneOutgoingBubbleBg.green)
        assertTrue("Incoming bubble must be Light Green (G > R)", IphoneIncomingBubbleBg.green > IphoneIncomingBubbleBg.red)
        assertTrue("Incoming bubble must be Light Green (G > B)", IphoneIncomingBubbleBg.green > IphoneIncomingBubbleBg.blue)
        assertTrue("Outgoing bubble must be light", IphoneOutgoingBubbleBg.luminance() >= 0.65f)
        assertTrue("Incoming bubble must be light", IphoneIncomingBubbleBg.luminance() >= 0.65f)
        assertEquals(Color(0xFF000000), IphoneBubbleTextBlack)
        assertTrue(wcagContrast(IphoneBubbleTextBlack, IphoneOutgoingBubbleBg) >= 14.0f)
        assertTrue(wcagContrast(IphoneBubbleTextBlack, IphoneIncomingBubbleBg) >= 14.0f)
        assertTrue(wcagContrast(IphoneBubbleMetadataDark, IphoneOutgoingBubbleBg) >= 7.0f)
        assertTrue(wcagContrast(IphoneBubbleMetadataDark, IphoneIncomingBubbleBg) >= 7.0f)

        val subCardOverOutgoing = IphoneBubbleSubCardBg.compositeOver(IphoneOutgoingBubbleBg)
        val subCardOverIncoming = IphoneBubbleSubCardBg.compositeOver(IphoneIncomingBubbleBg)
        assertTrue(wcagContrast(IphoneBubbleTextBlack, subCardOverOutgoing) >= 14.0f)
        assertTrue(wcagContrast(IphoneBubbleTextBlack, subCardOverIncoming) >= 14.0f)
        assertTrue(wcagContrast(CategoryOtpFg, CategoryOtpBg) >= 4.5f)
        assertTrue(wcagContrast(ErrorCrimson, ErrorContainerRose) >= 4.5f)

        val threadKey = "+919876543210"
        val incomingOtpId = 101L
        val outgoingId = 102L
        val incomingScamId = 103L
        val incomingRbmId = 104L
        val baseTime = 1_733_000_000_000L

        val messages = listOf(
            buildMessage(
                id = incomingOtpId,
                threadKey = threadKey,
                rawAddress = threadKey,
                body = "IRCTC Train 12951 PNR 8234561234 OTP 482910.",
                timestampMillis = baseTime,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.OTP,
                extractedOtp = "482910"
            ),
            buildMessage(
                id = outgoingId,
                threadKey = threadKey,
                rawAddress = threadKey,
                body = "Thanks, received the ticket confirmation!",
                timestampMillis = baseTime + 5_000L,
                isIncoming = false,
                isRead = true,
                category = SmsCategory.PERSONAL,
                deliveryStatus = "DELIVERED",
                mmsSubject = "Booking Check",
                replyToMessageId = incomingOtpId,
                replyToSender = threadKey,
                replyToSnippet = "IRCTC Train 12951 PNR 8234561234 OTP 482910."
            ),
            buildMessage(
                id = incomingScamId,
                threadKey = threadKey,
                rawAddress = "+919999000111",
                body = "URGENT: Your bank account KYC is blocked! Click http://bit.ly/kyc-verify-now to update immediately.",
                timestampMillis = baseTime + 10_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.UNKNOWN
            ),
            buildMessage(
                id = incomingRbmId,
                threadKey = threadKey,
                rawAddress = threadKey,
                body = "Check our new menu",
                timestampMillis = baseTime + 15_000L,
                isIncoming = true,
                isRead = true,
                category = SmsCategory.PROMOTIONAL,
                transportType = "RCS"
            )
        )

        val rbmJson = RcsInteropCodec.encodeRbmPayload(
            ParsedRbmPayload(
                isCarousel = false,
                cards = listOf(
                    RbmRichCard(
                        title = "Weekend Offer",
                        description = "20% off dine-in",
                        suggestions = listOf(RbmSuggestionAction(label = "Order Now", kind = "OPEN_URL", url = "https://example.com/order"))
                    )
                ),
                summaryText = "Weekend Offer"
            )
        )
        val attachmentsByMsg = mapOf(
            incomingRbmId to listOf(
                MmsAttachmentEntity(
                    id = 501L,
                    messageId = incomingRbmId,
                    partIndex = 0,
                    contentType = RcsInteropCodec.MIME_RBM_CARD,
                    textContent = rbmJson
                )
            )
        )

        withHostActivity { host ->
            var activeTheme by mutableStateOf(AppThemeMode.LIGHT)
            var vpWidth by mutableStateOf(360.dp)
            var vpHeight by mutableStateOf(780.dp)

            host.setContent {
                TraiSmsTheme(themeMode = activeTheme) {
                    Box(modifier = Modifier.size(width = vpWidth, height = vpHeight)) {
                        ThreadDetailScreen(
                            threadKey = threadKey,
                            messages = messages,
                            onBack = {},
                            onMarkThreadRead = {},
                            onSendReply = { _, _, _ -> },
                            onDeleteSingleMessage = {},
                            onToggleArchive = { _, _ -> },
                            onAssignCategory = { _, _, _, _ -> },
                            attachmentsByMessageId = attachmentsByMsg,
                            systemSmsHelper = systemSmsHelper
                        )
                    }
                }
            }

            for (mode in listOf(AppThemeMode.LIGHT, AppThemeMode.DARK, AppThemeMode.AMOLED_BLACK)) {
                for ((w, h) in listOf(360.dp to 780.dp, 800.dp to 900.dp)) {
                    composeTestRule.runOnIdle {
                        activeTheme = mode
                        vpWidth = w
                        vpHeight = h
                    }
                    composeTestRule.waitForIdle()

                    // Ensure Scam Shield, OTP chip, and RBM card render without breaking
                    composeTestRule.onNodeWithTag("thread_messages_list")
                        .performScrollToNode(hasTestTag("scam_shield_banner"))
                    composeTestRule.onNodeWithTag("scam_shield_banner").assertIsDisplayed()

                    composeTestRule.onNodeWithTag("thread_messages_list")
                        .performScrollToNode(hasTestTag("thread_message_bubble_$incomingOtpId"))
                    val inBounds = composeTestRule.onNodeWithTag("thread_message_bubble_$incomingOtpId").getUnclippedBoundsInRoot()
                    composeTestRule.onNodeWithTag("msg_bubble_incoming_$incomingOtpId", useUnmergedTree = true).assertIsDisplayed()
                    composeTestRule.onNodeWithTag("bubble_copy_otp_$incomingOtpId", useUnmergedTree = true).assertIsDisplayed()
                    composeTestRule.onNodeWithTag("smart_copy_chip_${incomingOtpId}_0", useUnmergedTree = true).assertIsDisplayed()

                    composeTestRule.onNodeWithTag("thread_messages_list")
                        .performScrollToNode(hasTestTag("thread_message_bubble_$outgoingId"))
                    val outBounds = composeTestRule.onNodeWithTag("thread_message_bubble_$outgoingId").getUnclippedBoundsInRoot()
                    composeTestRule.onNodeWithTag("msg_bubble_outgoing_$outgoingId", useUnmergedTree = true).assertIsDisplayed()
                    composeTestRule.onNodeWithTag("quoted_reply_preview_$outgoingId", useUnmergedTree = true).assertIsDisplayed()
                    composeTestRule.onNodeWithTag("mms_subject_header_$outgoingId", useUnmergedTree = true).assertIsDisplayed()
                    composeTestRule.onNodeWithTag("thread_metadata_row_$outgoingId").assertIsDisplayed()

                    // Alignment & max width assertions
                    val expectedMaxBubble = (w * 0.85f).coerceIn(240.dp, 420.dp)
                    assertTrue("Incoming bubble should align left (left=${inBounds.left}) in $mode/$w", inBounds.left <= 24.dp)
                    assertTrue("Outgoing bubble should align right (right=${outBounds.right}) in $mode/$w", outBounds.right >= w - 24.dp)
                    assertTrue("Outgoing bubble should sit right of incoming bubble in $mode/$w", outBounds.left > inBounds.left)
                    assertTrue("Incoming bubble width ${inBounds.width} exceeded $expectedMaxBubble", inBounds.width <= expectedMaxBubble + 1.dp)
                    assertTrue("Outgoing bubble width ${outBounds.width} exceeded $expectedMaxBubble", outBounds.width <= expectedMaxBubble + 1.dp)

                    // Text color MUST stay crisp black/dark inside bubbles even in DARK and AMOLED_BLACK
                    val inTextStyle = fetchTextStyle("thread_message_text_$incomingOtpId")
                    val outTextStyle = fetchTextStyle("thread_message_text_$outgoingId")
                    val subjTextStyle = fetchTextStyle("mms_subject_header_$outgoingId")
                    assertEquals("Incoming bubble text must remain black in $mode", IphoneBubbleTextBlack, inTextStyle.color)
                    assertEquals("Outgoing bubble text must remain black in $mode", IphoneBubbleTextBlack, outTextStyle.color)
                    assertEquals("MMS subject text must remain dark in $mode", IphoneBubbleMetadataDark, subjTextStyle.color)

                    composeTestRule.onNodeWithTag("thread_messages_list")
                        .performScrollToNode(hasTestTag("thread_message_bubble_$incomingScamId"))
                    composeTestRule.onNodeWithTag("scam_link_chip_${incomingScamId}_0", useUnmergedTree = true).assertIsDisplayed()

                    composeTestRule.onNodeWithTag("thread_messages_list")
                        .performScrollToNode(hasTestTag("thread_message_bubble_$incomingRbmId"))
                    composeTestRule.onNodeWithTag("rbm_card_carousel_$incomingRbmId", useUnmergedTree = true).assertIsDisplayed()
                    composeTestRule.onNodeWithTag("rbm_card_${incomingRbmId}_0", useUnmergedTree = true).assertIsDisplayed()
                }
            }

            // Long press message bubble displays Copy, Select partial text, Show large, Pin message & Forward
            composeTestRule.onNodeWithTag("thread_messages_list")
                .performScrollToNode(hasTestTag("thread_message_bubble_$outgoingId"))
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("thread_message_bubble_$outgoingId")
                .performSemanticsAction(SemanticsActions.OnLongClick)
            composeTestRule.waitUntil(15_000) {
                composeTestRule.onAllNodesWithTag("message_actions_prompt").fetchSemanticsNodes().isNotEmpty()
            }
            val actionNodes = collectClickableTextNodes(composeTestRule.onNodeWithTag("message_actions_prompt").fetchSemanticsNode())
            // Copy, Select text, Show as QR code, Big Screen, Pin, Forward.
            assertEquals(6, actionNodes.size)
            composeTestRule.onNodeWithTag("message_action_copy").performClick()
            composeTestRule.waitForIdle()
        }
    }

    @Test
    fun `item 2 incoming mms attachments save to SAF destination uri with snackbar confirmation while outgoing omits save button`(): Unit = runBlocking {
        val repository = app.container.smsRepository
        val outDir = createIsolatedDir("saf_dest")
        val imgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4, 5, 6)
        val pdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\n".toByteArray(Charsets.UTF_8)
        val vcardText = "BEGIN:VCARD\nVERSION:3.0\nFN:Alice\nTEL:+919876543210\nEND:VCARD"

        val srcImgFile = File(outDir, "incoming_photo.png").apply { writeBytes(imgBytes) }
        val srcPdfFile = File(outDir, "statement.pdf").apply { writeBytes(pdfBytes) }

        val incomingAttImg = MmsAttachmentEntity(
            id = 11L,
            messageId = 201L,
            partIndex = 0,
            contentType = "image/png",
            fileName = "incoming_photo.png",
            localFilePath = srcImgFile.absolutePath,
            sizeBytes = imgBytes.size.toLong()
        )
        val incomingAttPdf = MmsAttachmentEntity(
            id = 12L,
            messageId = 201L,
            partIndex = 1,
            contentType = "application/pdf",
            fileName = "statement.pdf",
            localFilePath = srcPdfFile.absolutePath,
            sizeBytes = pdfBytes.size.toLong()
        )
        val vcardAtt = MmsAttachmentEntity(
            id = 13L,
            messageId = 201L,
            partIndex = 2,
            contentType = "text/x-vcard",
            fileName = "alice.vcf",
            localFilePath = null,
            sizeBytes = vcardText.length.toLong(),
            textContent = vcardText
        )

        // Direct saveAttachmentToUri checks (file source, textContent fallback, missing source failure)
        val pdfDestFile = File(outDir, "saved_statement.pdf")
        val pdfRes = repository.saveAttachmentToUri(incomingAttPdf, Uri.fromFile(pdfDestFile))
        assertTrue(pdfRes.isSuccess)
        assertEquals(pdfBytes.size.toLong(), pdfRes.getOrThrow())
        assertArrayEquals(pdfBytes, pdfDestFile.readBytes())

        val vcfDestFile = File(outDir, "saved_alice.vcf")
        val vcfRes = systemSmsHelper.saveAttachmentToUri(vcardAtt, Uri.fromFile(vcfDestFile))
        assertTrue(vcfRes.isSuccess)
        assertArrayEquals(vcardText.toByteArray(Charsets.UTF_8), vcfDestFile.readBytes())

        val missingDestFile = File(outDir, "should_not_exist.bin")
        val missingRes = systemSmsHelper.saveAttachmentToUri(
            MmsAttachmentEntity(id = 14L, messageId = 201L, partIndex = 3, contentType = "image/jpeg", localFilePath = File(outDir, "missing.jpg").absolutePath),
            Uri.fromFile(missingDestFile)
        )
        assertTrue(missingRes.isFailure)
        assertFalse(missingDestFile.exists())

        // Compose UI + SAF ActivityResultContracts.CreateDocument + MainViewModel + Snackbar test
        val outgoingAttImg = MmsAttachmentEntity(
            id = 15L,
            messageId = 202L,
            partIndex = 0,
            contentType = "image/png",
            fileName = "sent_photo.png",
            localFilePath = srcImgFile.absolutePath,
            sizeBytes = imgBytes.size.toLong()
        )
        val incomingMsg = buildMessage(
            id = 201L,
            threadKey = "+919876543210",
            rawAddress = "+919876543210",
            body = "Receipt & photo attached",
            timestampMillis = 1_733_000_000_000L,
            isIncoming = true,
            isRead = true,
            category = SmsCategory.PERSONAL,
            transportType = "MMS"
        )
        val outgoingMsg = buildMessage(
            id = 202L,
            threadKey = "+919876543210",
            rawAddress = "+919876543210",
            body = "My photo",
            timestampMillis = 1_733_000_005_000L,
            isIncoming = false,
            isRead = true,
            category = SmsCategory.PERSONAL,
            transportType = "MMS",
            deliveryStatus = "SENT"
        )

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        val uiSavedDestFile = File(outDir, "saf_saved_photo.png")
        val launchedSuggestedNames = mutableListOf<String>()

        val fakeRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    launchedSuggestedNames.add(input.toString())
                    @Suppress("UNCHECKED_CAST")
                    dispatchResult(requestCode, Uri.fromFile(uiSavedDestFile) as O)
                }
            }
        }

        try {
            withHostActivity { host ->
                host.setContent {
                    TraiSmsTheme {
                        CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeRegistryOwner) {
                            Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                                ThreadDetailScreen(
                                    threadKey = "+919876543210",
                                    messages = listOf(incomingMsg, outgoingMsg),
                                    onBack = {},
                                    onMarkThreadRead = {},
                                    onSendReply = { _, _, _ -> },
                                    onDeleteSingleMessage = {},
                                    onToggleArchive = { _, _ -> },
                                    onAssignCategory = { _, _, _, _ -> },
                                    attachmentsByMessageId = mapOf(
                                        201L to listOf(incomingAttImg, incomingAttPdf),
                                        202L to listOf(outgoingAttImg)
                                    ),
                                    systemSmsHelper = systemSmsHelper,
                                    onSaveAttachmentToUri = viewModel::saveMmsAttachment
                                )
                            }
                        }
                    }
                }

                composeTestRule.waitForIdle()
                // Outgoing MMS attachment must NOT show Save button
                composeTestRule.onAllNodesWithTag("save_mms_attachment_202_0", useUnmergedTree = true).assertCountEquals(0)

                // Incoming MMS attachments must expose Save buttons
                composeTestRule.onNodeWithTag("thread_messages_list")
                    .performScrollToNode(hasTestTag("save_mms_attachment_201_1"))
                composeTestRule.onNodeWithTag("save_mms_attachment_201_1", useUnmergedTree = true).assertIsDisplayed()

                composeTestRule.onNodeWithTag("thread_messages_list")
                    .performScrollToNode(hasTestTag("save_mms_attachment_201_0"))
                composeTestRule.onNodeWithTag("save_mms_attachment_201_0", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .performClick()

                composeTestRule.waitUntil(15_000) {
                    uiSavedDestFile.exists() && uiSavedDestFile.length() == imgBytes.size.toLong()
                }
                assertEquals(listOf(incomingAttImg.suggestedSaveFileName()), launchedSuggestedNames)
                assertArrayEquals(imgBytes, uiSavedDestFile.readBytes())

                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithText("Saved ${incomingAttImg.suggestedSaveFileName()}").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithText("Saved ${incomingAttImg.suggestedSaveFileName()}").assertIsDisplayed()
            }
        } finally {
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `item 3 outgoing image mms compresses oversized exif rotated photos under carrier cap encodes valid send req pdu and preserves pdu for carrier delivery`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val dao = app.container.database.smsDao()
        val workDir = createIsolatedDir("mms_compress")

        // 1. Create a noisy 2400x1800 PNG strictly > 1.5 MB
        val largePng = File(workDir, "Holiday Photo (1) [final].png")
        writeNoisyBitmapFile(largePng, width = 2400, height = 1800, format = Bitmap.CompressFormat.PNG, quality = 100)
        assertTrue("Expected raw PNG > 1.5 MB, got ${largePng.length()}", largePng.length() > 1_500_000L)

        // 2. Create a 1600x800 landscape JPEG tagged with EXIF ORIENTATION_ROTATE_90
        val exifJpg = File(workDir, "rotated_landscape.jpg")
        writeNoisyBitmapFile(exifJpg, width = 1600, height = 800, format = Bitmap.CompressFormat.JPEG, quality = 95)
        ExifInterface(exifJpg.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }

        // 3. Prepare large PNG + EXIF-rotated JPEG under default carrier cap (< 282,624 total media budget)
        val preparedSingle = systemSmsHelper.prepareOutgoingMmsAttachments(
            listOf(
                PendingMmsAttachment(
                    contentType = "application/octet-stream",
                    fileName = largePng.name,
                    localFilePath = largePng.absolutePath,
                    sizeBytes = largePng.length()
                )
            )
        ).single()
        assertEquals("image/jpeg", preparedSingle.contentType)
        assertTrue(preparedSingle.fileName.endsWith(".jpg"))
        assertTrue("Expected compressed image <= 282624, got ${preparedSingle.sizeBytes}", preparedSingle.sizeBytes <= 282_624L)
        assertTrue(File(preparedSingle.localFilePath!!).length() <= 282_624L)

        val preparedExif = systemSmsHelper.prepareOutgoingMmsAttachments(
            listOf(
                PendingMmsAttachment(
                    contentType = "image/jpeg",
                    fileName = exifJpg.name,
                    localFilePath = exifJpg.absolutePath,
                    sizeBytes = exifJpg.length()
                )
            )
        ).single()
        val rotatedBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(preparedExif.localFilePath, rotatedBounds)
        assertTrue(
            "EXIF ORIENTATION_ROTATE_90 landscape image must become portrait (w=${rotatedBounds.outWidth}, h=${rotatedBounds.outHeight})",
            rotatedBounds.outHeight > rotatedBounds.outWidth
        )

        // 4. Verify CarrierConfigManager custom lower cap (200 KB) is honored proportionally across 2 images
        ShadowSubscriptionManager.setDefaultSmsSubscriptionId(7)
        val ccm = context.getSystemService(CarrierConfigManager::class.java)
        val shadowCcm = Shadow.extract<ShadowCarrierConfigManager>(ccm)
        shadowCcm.setConfigForSubId(
            7,
            PersistableBundle().apply {
                putInt(CarrierConfigManager.KEY_MMS_MAX_MESSAGE_SIZE_INT, 200_000)
            }
        )
        assertEquals(200_000, systemSmsHelper.resolveMmsMaxMessageSizeBytes(-1))
        val twoPrepared = systemSmsHelper.prepareOutgoingMmsAttachments(
            listOf(
                PendingMmsAttachment(contentType = "image/png", fileName = "a.png", localFilePath = largePng.absolutePath, sizeBytes = largePng.length()),
                PendingMmsAttachment(contentType = "image/jpeg", fileName = "b.jpg", localFilePath = exifJpg.absolutePath, sizeBytes = exifJpg.length())
            )
        )
        assertEquals(2, twoPrepared.size)
        assertTrue(
            "Combined media bytes ${twoPrepared.sumOf { it.sizeBytes }} must fit within 200KB - overhead",
            twoPrepared.sumOf { it.sizeBytes } <= 200_000L - 20_000L
        )
        ShadowCarrierConfigManager.reset()
        ShadowSubscriptionManager.reset()

        // 5. Verify grantCarrierUriPermissions includes com.android.providers.telephony & stale vs recent .pdu pruning
        val pduCacheDir = systemSmsHelper.getMmsPduCacheDir()
        pduCacheDir.listFiles()?.forEach { it.delete() }
        val stalePdu = File(pduCacheDir, "send_req_999_stale.pdu").apply {
            writeBytes(byteArrayOf(1, 2, 3))
            setLastModified(System.currentTimeMillis() - 960_000L) // 16 minutes ago
        }
        val recentPdu = File(pduCacheDir, "send_req_998_recent.pdu").apply {
            writeBytes(byteArrayOf(4, 5, 6))
            setLastModified(System.currentTimeMillis() - 120_000L) // 2 minutes ago
        }
        val grantedPackages = CopyOnWriteArrayList<String>()
        val spyContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun grantUriPermission(toPackage: String?, uri: Uri?, modeFlags: Int) {
                if (toPackage != null && (modeFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
                    grantedPackages.add(toPackage)
                }
                super.grantUriPermission(toPackage, uri, modeFlags)
            }
        }
        val spyHelper = SystemSmsHelper(spyContext)
        val spyPdu = spyHelper.sendMultimediaMessage(byteArrayOf(0x8C.toByte(), 0x80.toByte()), 555L).getOrThrow()
        assertTrue(spyPdu.exists())
        assertTrue(spyPdu.name.startsWith("send_req_555_"))
        assertFalse("Stale >=15m .pdu must be pruned", stalePdu.exists())
        assertTrue("Recent 2m .pdu must remain intact", recentPdu.exists())
        assertTrue("Must grant URI read permission to com.android.providers.telephony", "com.android.providers.telephony" in grantedPackages)
        assertTrue("Must grant URI read permission to com.android.mms.service", "com.android.mms.service" in grantedPackages)

        // 6. Full end-to-end SmsRepository.sendOutgoingMms with >1.5MB PNG + dirty recipient + dirty filename
        val sendResult = app.container.smsRepository.sendOutgoingMms(
            recipients = listOf("tel: +91 987-654-3210"),
            body = "Compressed holiday snap",
            subject = "Vacation",
            attachments = listOf(
                PendingMmsAttachment(
                    contentType = "image/png",
                    fileName = largePng.name,
                    localFilePath = largePng.absolutePath,
                    sizeBytes = largePng.length()
                )
            )
        )
        assertTrue("sendOutgoingMms should succeed: ${sendResult.exceptionOrNull()}", sendResult.isSuccess)
        val threadKey = sendResult.getOrThrow()
        val sentEntity = dao.getMessagesInThreadSnapshot(threadKey).single()
        assertEquals("MMS", sentEntity.transportType)
        assertEquals("SENDING", sentEntity.deliveryStatus)
        assertNotNull("Expected systemMmsId recorded in Telephony.Mms", sentEntity.systemMmsId)
        assertTrue("mmsProvider must contain sent MMS row", mmsProvider.rowCount() >= 1)

        val smsManager = @Suppress("DEPRECATION") SmsManager.getDefault()
        val mmsParams = Shadows.shadowOf(smsManager).lastSentMultimediaMessageParams
        assertNotNull("Expected SmsManager.sendMultimediaMessage call", mmsParams)
        val stagedContentUri = mmsParams.contentUri
        assertNotNull(stagedContentUri)
        val stagedPduBytes = context.contentResolver.openInputStream(stagedContentUri)!!.use { it.readBytes() }
        assertTrue("Encoded MMS PDU must stay strictly < 300 KB, got ${stagedPduBytes.size}", stagedPduBytes.size < 307_200)
        assertEquals(0x8C, stagedPduBytes[0].toInt() and 0xFF)
        assertEquals(0x80, stagedPduBytes[1].toInt() and 0xFF)

        val decoded = MmsPduCodec.decodePdu(stagedPduBytes)
        assertNotNull(decoded)
        decoded!!
        assertEquals(MmsPduType.SEND_REQ, decoded.messageType)
        assertEquals(listOf("+919876543210"), decoded.toAddresses)
        val imagePart = decoded.parts.firstOrNull { it.contentType.startsWith("image/") }
        assertNotNull("Expected compressed image part in decoded PDU", imagePart)
        assertEquals("image/jpeg", imagePart!!.contentType)
        assertTrue("Content-Location must be ASCII-safe without spaces", imagePart.contentLocation?.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-' } == true)

        // 7. handleMmsSentResult MUST fail when M-Send.conf returns non-0x80 even if resultCode == Activity.RESULT_OK
        val sentExtraPduPath = Shadows.shadowOf(mmsParams.sentIntent).savedIntent.getStringExtra(SmsMmsStatusReceiver.EXTRA_PDU_FILE_PATH)
        assertNotNull(sentExtraPduPath)
        assertTrue("PDU file must still exist for MmsService before callback", File(sentExtraPduPath!!).exists())

        val errorConfPdu = buildSendConfPdu(responseStatus = 0x84, messageId = "err_1")
        app.container.smsRepository.handleMmsSentResult(
            messageId = sentEntity.id,
            pduFilePath = sentExtraPduPath,
            resultCode = Activity.RESULT_OK,
            responsePduBytes = errorConfPdu
        )
        assertFalse("PDU temp file should be cleaned after sent callback", File(sentExtraPduPath).exists())
        assertEquals("FAILED", dao.getMessageById(sentEntity.id)?.deliveryStatus)

        // Verify valid 0x80 M-Send.conf transitions to SENT
        val okConfPdu = buildSendConfPdu(responseStatus = MmsPduCodec.RESPONSE_STATUS_OK, messageId = "ok_1")
        assertEquals(MmsPduCodec.RESPONSE_STATUS_OK, MmsPduCodec.parseSendConfStatus(okConfPdu))
        dao.updateDeliveryStatus(sentEntity.id, "SENDING")
        app.container.smsRepository.handleMmsSentResult(
            messageId = sentEntity.id,
            pduFilePath = null,
            resultCode = Activity.RESULT_OK,
            responsePduBytes = okConfPdu
        )
        assertEquals("SENT", dao.getMessageById(sentEntity.id)?.deliveryStatus)
    }

    @Test
    fun `item 4 mark as read works across single message whole conversation and all conversations in tab`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository
        val baseTime = 1_733_100_000_000L

        // --- GRANULARITY 1: Single unread message ---
        val t1 = "NUM_9811112222"
        val addr1 = "+919811112222"
        smsProvider.seedExistingMessage(7001L, addr1, "First unread SMS", baseTime + 1_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, read = 0)
        val smsMsg1Id = dao.insertMessage(
            buildMessage(
                systemSmsId = 7001L,
                threadKey = t1,
                rawAddress = addr1,
                body = "First unread SMS",
                timestampMillis = baseTime + 1_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL
            )
        )
        mmsProvider.seedMms(8001L, 11L, (baseTime + 2_000L) / 1000L, Telephony.Mms.MESSAGE_BOX_INBOX, 0, null, "sys", addr1, listOf("self"), "Second unread MMS")
        val mmsMsg2Id = dao.insertMessage(
            buildMessage(
                systemMmsId = 8001L,
                threadKey = t1,
                rawAddress = addr1,
                body = "Second unread MMS",
                timestampMillis = baseTime + 2_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL,
                transportType = "MMS"
            )
        )
        notificationHelper.postIncomingSmsNotification(smsMsg1Id, t1, addr1, addr1, "First unread SMS", SmsCategory.PERSONAL, null, false, baseTime + 1_000L)
        notificationHelper.postIncomingSmsNotification(mmsMsg2Id, t1, addr1, addr1, "Second unread MMS", SmsCategory.PERSONAL, null, false, baseTime + 2_000L)
        assertTrue(activeNotifIds().containsAll(listOf(SmsNotificationHelper.notificationIdForMessage(smsMsg1Id), SmsNotificationHelper.notificationIdForMessage(mmsMsg2Id))))

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            withHostActivity { host ->
                var detailMessages by mutableStateOf(runBlocking { dao.getMessagesInThreadSnapshot(t1) })
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 360.dp, height = 780.dp)) {
                            ThreadDetailScreen(
                                threadKey = t1,
                                messages = detailMessages,
                                onBack = {},
                                onMarkThreadRead = {},
                                onSendReply = { _, _, _ -> },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> },
                                onMarkMessageRead = { msgId ->
                                    viewModel.markMessageAsRead(msgId)
                                    detailMessages = detailMessages.map { if (it.id == msgId) it.copy(isRead = true) else it }
                                }
                            )
                        }
                    }
                }

                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("mark_message_read_$smsMsg1Id").assertIsDisplayed()
                composeTestRule.onNodeWithTag("mark_message_read_$mmsMsg2Id").assertIsDisplayed()
                composeTestRule.onNodeWithTag("mark_message_read_$smsMsg1Id").performClick()

                runBlocking {
                    waitForCondition {
                        dao.getMessageById(smsMsg1Id)?.isRead == true &&
                            smsProvider.getReadFlag(7001L) == 1 &&
                            smsProvider.getSeenFlag(7001L) == 1
                    }
                }
                composeTestRule.waitForIdle()
                composeTestRule.onAllNodesWithTag("mark_message_read_$smsMsg1Id").assertCountEquals(0)
                composeTestRule.onNodeWithTag("mark_message_read_$mmsMsg2Id").assertIsDisplayed()
                runBlocking {
                    assertFalse("Sibling unread MMS in same thread must remain unread", dao.getMessageById(mmsMsg2Id)!!.isRead)
                }
                assertEquals(0, mmsProvider.getReadFlag(8001L))
                assertFalse(SmsNotificationHelper.notificationIdForMessage(smsMsg1Id) in activeNotifIds())
                assertTrue(SmsNotificationHelper.notificationIdForMessage(mmsMsg2Id) in activeNotifIds())

                // Mark single MMS message read directly via repository
                runBlocking {
                    repo.markMessageAsRead(mmsMsg2Id)
                    assertTrue(dao.getMessageById(mmsMsg2Id)!!.isRead)
                }
                assertEquals(1, mmsProvider.getReadFlag(8001L))
                assertEquals(1, mmsProvider.getSeenFlag(8001L))
                assertFalse(SmsNotificationHelper.notificationIdForMessage(mmsMsg2Id) in activeNotifIds())
            }

            // --- GRANULARITY 2: Entire conversation from MessagesScreen long-press + ThreadDetailScreen TopAppBar ---
            val t2 = "NUM_9822223333"
            val addr2 = "+919822223333"
            val t3 = "NUM_9833334444"
            val addr3 = "+919833334444"
            smsProvider.seedExistingMessage(7011L, addr2, "Thread 2 SMS", baseTime + 3_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, read = 0)
            val t2SmsId = dao.insertMessage(
                buildMessage(systemSmsId = 7011L, threadKey = t2, rawAddress = addr2, body = "Thread 2 SMS", timestampMillis = baseTime + 3_000L, isIncoming = true, isRead = false, category = SmsCategory.PERSONAL)
            )
            mmsProvider.seedMms(8011L, 12L, (baseTime + 4_000L) / 1000L, Telephony.Mms.MESSAGE_BOX_INBOX, 0, null, "sys", addr2, listOf("self"), "Thread 2 MMS")
            val t2MmsId = dao.insertMessage(
                buildMessage(systemMmsId = 8011L, threadKey = t2, rawAddress = addr2, body = "Thread 2 MMS", timestampMillis = baseTime + 4_000L, isIncoming = true, isRead = false, category = SmsCategory.PERSONAL, transportType = "MMS")
            )
            smsProvider.seedExistingMessage(7012L, addr3, "Thread 3 unread", baseTime + 5_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, read = 0)
            val t3SmsId = dao.insertMessage(
                buildMessage(systemSmsId = 7012L, threadKey = t3, rawAddress = addr3, body = "Thread 3 unread", timestampMillis = baseTime + 5_000L, isIncoming = true, isRead = false, category = SmsCategory.PERSONAL)
            )
            notificationHelper.postIncomingSmsNotification(t2SmsId, t2, addr2, addr2, "Thread 2 SMS", SmsCategory.PERSONAL, null, false, baseTime + 3_000L)
            notificationHelper.postIncomingSmsNotification(t2MmsId, t2, addr2, addr2, "Thread 2 MMS", SmsCategory.PERSONAL, null, false, baseTime + 4_000L)
            notificationHelper.postIncomingSmsNotification(t3SmsId, t3, addr3, addr3, "Thread 3 unread", SmsCategory.PERSONAL, null, false, baseTime + 5_000L)

            // --- GRANULARITY 3: Mark all as read in a tab (PROMOTIONAL vs TRANSACTIONAL) ---
            val promo1 = "AD-SHOP1-P"
            val promo2 = "AD-SHOP2-P"
            val promoArchived = "AD-ARCH-P"
            val txn1 = "VM-BANK1-T"
            smsProvider.seedExistingMessage(7021L, promo1, "Promo 1 offer", baseTime + 6_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, read = 0)
            val p1Id = dao.insertMessage(
                buildMessage(systemSmsId = 7021L, threadKey = promo1, rawAddress = promo1, body = "Promo 1 offer", timestampMillis = baseTime + 6_000L, isIncoming = true, isRead = false, category = SmsCategory.PROMOTIONAL)
            )
            mmsProvider.seedMms(8021L, 13L, (baseTime + 7_000L) / 1000L, Telephony.Mms.MESSAGE_BOX_INBOX, 0, null, "sys", promo2, listOf("self"), "Promo 2 MMS")
            val p2Id = dao.insertMessage(
                buildMessage(systemMmsId = 8021L, threadKey = promo2, rawAddress = promo2, body = "Promo 2 MMS", timestampMillis = baseTime + 7_000L, isIncoming = true, isRead = false, category = SmsCategory.PROMOTIONAL, transportType = "MMS")
            )
            smsProvider.seedExistingMessage(7022L, promoArchived, "Archived promo", baseTime + 8_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, read = 0)
            val pArchId = dao.insertMessage(
                buildMessage(systemSmsId = 7022L, threadKey = promoArchived, rawAddress = promoArchived, body = "Archived promo", timestampMillis = baseTime + 8_000L, isIncoming = true, isRead = false, isArchived = true, category = SmsCategory.PROMOTIONAL)
            )
            smsProvider.seedExistingMessage(7023L, txn1, "Txn alert unread", baseTime + 9_000L, Telephony.Sms.MESSAGE_TYPE_INBOX, read = 0)
            val txnId = dao.insertMessage(
                buildMessage(systemSmsId = 7023L, threadKey = txn1, rawAddress = txn1, body = "Txn alert unread", timestampMillis = baseTime + 9_000L, isIncoming = true, isRead = false, category = SmsCategory.TRANSACTIONAL)
            )
            notificationHelper.postIncomingSmsNotification(p1Id, promo1, promo1, promo1, "Promo 1 offer", SmsCategory.PROMOTIONAL, null, false, baseTime + 6_000L)
            notificationHelper.postIncomingSmsNotification(p2Id, promo2, promo2, promo2, "Promo 2 MMS", SmsCategory.PROMOTIONAL, null, false, baseTime + 7_000L)
            notificationHelper.postIncomingSmsNotification(txnId, txn1, txn1, txn1, "Txn alert unread", SmsCategory.TRANSACTIONAL, null, false, baseTime + 9_000L)

            withHostActivity { host ->
                var selectedTab by mutableStateOf(SmsCategory.PERSONAL)
                val allSummaries = listOf(
                    ThreadSummary(t2MmsId, t2, addr2, null, "Thread 2 MMS", baseTime + 4_000L, SmsCategory.PERSONAL, null, false, unreadCount = 2, messageCount = 2, "TEST"),
                    ThreadSummary(t3SmsId, t3, addr3, null, "Thread 3 unread", baseTime + 5_000L, SmsCategory.PERSONAL, null, false, unreadCount = 1, messageCount = 1, "TEST"),
                    ThreadSummary(p1Id, promo1, promo1, null, "Promo 1 offer", baseTime + 6_000L, SmsCategory.PROMOTIONAL, null, false, unreadCount = 1, messageCount = 1, "TRAI_P"),
                    ThreadSummary(p2Id, promo2, promo2, null, "Promo 2 MMS", baseTime + 7_000L, SmsCategory.PROMOTIONAL, null, false, unreadCount = 1, messageCount = 1, "TRAI_P", transportType = "MMS")
                )
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                            MessagesScreen(
                                selectedCategory = selectedTab,
                                threads = allSummaries.filter { it.category == selectedTab },
                                categoryCounts = mapOf(
                                    SmsCategory.PERSONAL to CategoryUnreadCount(SmsCategory.PERSONAL, 3, 3),
                                    SmsCategory.PROMOTIONAL to CategoryUnreadCount(SmsCategory.PROMOTIONAL, 2, 2)
                                ),
                                totalMessageCount = 7,
                                searchQuery = "",
                                leftSwipeAction = LeftSwipeAction.ARCHIVE,
                                syncProgress = SyncProgressState(),
                                isDefaultSmsApp = true,
                                showSetupBanner = false,
                                showEmulatorDemoBanner = false,
                                systemSmsHelper = systemSmsHelper,
                                onSelectCategory = { selectedTab = it },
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
                                onMarkAllReadInCurrentTab = viewModel::markAllReadInCategory,
                                onMarkThreadRead = viewModel::markThreadRead
                            )
                        }
                    }
                }

                // Long-press T2 in MessagesScreen -> click mark_thread_read_action
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("thread_row_$t2").performTouchInput { longClick() }
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("mark_thread_read_action").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("mark_thread_read_action").performClick()
                runBlocking {
                    waitForCondition {
                        dao.getMessagesInThreadSnapshot(t2).all { it.isRead } &&
                            smsProvider.getReadFlag(7011L) == 1 &&
                            mmsProvider.getReadFlag(8011L) == 1
                    }
                }
                assertEquals(1, smsProvider.getSeenFlag(7011L))
                assertEquals(1, mmsProvider.getSeenFlag(8011L))
                assertFalse(SmsNotificationHelper.notificationIdForMessage(t2SmsId) in activeNotifIds())
                assertFalse(SmsNotificationHelper.notificationIdForMessage(t2MmsId) in activeNotifIds())
                runBlocking {
                    assertFalse("Other thread T3 must remain unread", dao.getMessageById(t3SmsId)!!.isRead)
                }
                assertEquals(0, smsProvider.getReadFlag(7012L))
                assertTrue(SmsNotificationHelper.notificationIdForMessage(t3SmsId) in activeNotifIds())

                // Switch to PROMOTIONAL tab -> overflow -> menu_mark_all_read_in_tab
                composeTestRule.runOnIdle { selectedTab = SmsCategory.PROMOTIONAL }
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
                composeTestRule.waitUntil(15_000) {
                    composeTestRule.onAllNodesWithTag("menu_mark_all_read_in_tab").fetchSemanticsNodes().isNotEmpty()
                }
                composeTestRule.onNodeWithTag("menu_mark_all_read_in_tab").performClick()
                runBlocking {
                    waitForCondition {
                        dao.getMessageById(p1Id)?.isRead == true &&
                            dao.getMessageById(p2Id)?.isRead == true &&
                            smsProvider.getReadFlag(7021L) == 1 &&
                            mmsProvider.getReadFlag(8021L) == 1
                    }
                    assertFalse("Archived promo must remain untouched", dao.getMessageById(pArchId)!!.isRead)
                    assertFalse("Other category TRANSACTIONAL must remain unread", dao.getMessageById(txnId)!!.isRead)
                }
                assertFalse(SmsNotificationHelper.notificationIdForMessage(p1Id) in activeNotifIds())
                assertFalse(SmsNotificationHelper.notificationIdForMessage(p2Id) in activeNotifIds())
                assertEquals(0, smsProvider.getReadFlag(7023L))
                assertTrue(SmsNotificationHelper.notificationIdForMessage(txnId) in activeNotifIds())
            }

            // ThreadDetailScreen TopAppBar mark-read button at 360dp LARGER bold preserves group participants label
            val groupMsg = buildMessage(
                id = 901L,
                threadKey = "GRP_TEST_1",
                rawAddress = "+919800000001",
                body = "Group message",
                timestampMillis = baseTime + 10_000L,
                isIncoming = true,
                isRead = false,
                category = SmsCategory.PERSONAL,
                groupRecipientsJson = """["+919800000001","+919800000002"]"""
            )
            var topBarThreadMarked: String? = null
            withHostActivity { host ->
                host.setContent {
                    TraiSmsTheme(smsFontSize = SmsFontSize.LARGER, smsFontBold = true) {
                        Box(modifier = Modifier.size(width = 360.dp, height = 740.dp)) {
                            ThreadDetailScreen(
                                threadKey = "GRP_TEST_1",
                                messages = listOf(groupMsg),
                                onBack = {},
                                onMarkThreadRead = { topBarThreadMarked = it },
                                onSendReply = { _, _, _ -> },
                                onDeleteSingleMessage = {},
                                onToggleArchive = { _, _ -> },
                                onAssignCategory = { _, _, _, _ -> }
                            )
                        }
                    }
                }
                composeTestRule.waitForIdle()
                val labelBounds = composeTestRule.onNodeWithTag("thread_group_participants_label").assertIsDisplayed().getUnclippedBoundsInRoot()
                val markReadBtnBounds = composeTestRule.onNodeWithTag("thread_mark_read_action").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "Group participants label must render within viewport (width=${labelBounds.width})",
                    labelBounds.width > 0.dp && labelBounds.height > 0.dp && labelBounds.left >= 0.dp
                )
                assertTrue("Label and TopAppBar action must not overlap", labelBounds.right <= markReadBtnBounds.left + 1.dp)

                topBarThreadMarked = null
                composeTestRule.onNodeWithTag("thread_mark_read_action").performClick()
                composeTestRule.waitUntil(15_000) {
                    topBarThreadMarked == "GRP_TEST_1" &&
                        composeTestRule.onAllNodesWithText("Conversation marked as read").fetchSemanticsNodes().isNotEmpty()
                }
            }
        } finally {
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `items 5 and 6 consolidated auto delete card defaults all sections to Off supports 90 days and purges configured sections while protecting archived and starred`(): Unit = runBlocking {
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        val dao = app.container.database.smsDao()
        val repo = app.container.smsRepository

        // 1. Default AppSettings() must set Off (0) across ALL 8 sections
        val defaultSettings = AppSettings()
        assertEquals(0, defaultSettings.promoAutoDeleteDays)
        assertEquals(0, defaultSettings.otpAutoDeleteDays)
        assertEquals(0, defaultSettings.uniformAllSectionsAutoDeleteDaysOrNull())
        assertEquals(setOf(0, 1, 3, 7, 15, 30, 90), AppSettings.VALID_AUTO_DELETE_DAYS)
        SmsCategory.entries.forEach { cat ->
            assertEquals("Expected default Off (0) for $cat", 0, defaultSettings.autoDeleteDaysFor(cat))
        }

        val wm = runCatching { WorkManager.getInstance(context) }.getOrNull()
            ?: run {
                WorkManager.initialize(context, Configuration.Builder().build())
                WorkManager.getInstance(context)
            }

        val vmStore = ViewModelStore()
        val viewModel = ViewModelProvider(vmStore, MainViewModel.provideFactory(app.container))[MainViewModel::class.java]
        try {
            withHostActivity { host ->
                var uiSettings by mutableStateOf(defaultSettings)
                host.setContent {
                    TraiSmsTheme {
                        Box(modifier = Modifier.size(width = 411.dp, height = 890.dp)) {
                            SettingsScreen(
                                settings = uiSettings,
                                isDefaultSmsApp = true,
                                detectedRegionLabel = "IN • India",
                                totalMessageCount = 10,
                                systemSmsHelper = systemSmsHelper,
                                onRefreshRoleStatus = {},
                                onUpdatePromoAutoDelete = {},
                                onUpdateLeftSwipeAction = {},
                                onUpdateUnarchiveOnNewSms = {},
                                onUpdateRegionOverride = {},
                                onUpdateBackupSchedule = { _, _ -> },
                                onNavigateToBackupTab = {},
                                onToggleAppLock = {},
                                onToggleBlockScreenshots = {},
                                onRerunCategorization = {},
                                onDeleteAllMessagesInApp = {},
                                onUpdateSectionAutoDelete = { cat, days ->
                                    uiSettings = uiSettings.withSectionAutoDeleteDays(cat, days)
                                    viewModel.setSectionAutoDeleteDays(cat, days)
                                }
                            )
                        }
                    }
                }

                // Single consolidated card present, dual legacy cards absent
                composeTestRule.onNodeWithTag("settings_consolidated_auto_delete_card").performScrollTo().assertIsDisplayed()
                composeTestRule.onAllNodesWithTag("settings_promo_auto_delete_card").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("settings_otp_auto_delete_card").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("promo_preset_7").assertCountEquals(0)
                composeTestRule.onAllNodesWithTag("otp_preset_0").assertCountEquals(0)

                // All Sections + 8 section radio buttons + 7 presets (0..90)
                composeTestRule.onNodeWithTag("auto_delete_section_radio_ALL").performScrollTo().assertIsDisplayed()
                SmsCategory.orderedTabs.forEach { cat ->
                    composeTestRule.onNodeWithTag("auto_delete_section_radio_${cat.name}").performScrollTo().assertIsDisplayed()
                }
                listOf(0 to "Off", 1 to "1 day", 3 to "3 days", 7 to "7 days", 15 to "15 days", 30 to "30 days", 90 to "90 days").forEach { (d, lbl) ->
                    val chip = composeTestRule.onNodeWithTag("auto_delete_preset_$d")
                    chip.performScrollTo().assertIsDisplayed().assertTextContains(lbl)
                    if (d == 0) chip.assertIsSelected() else chip.assertIsNotSelected()
                }

                // Select All Sections -> 90 days sets all 8 sections and enqueues offline WorkManager job
                composeTestRule.onNodeWithTag("auto_delete_section_radio_ALL").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_90").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_confirm_button").performClick()
                composeTestRule.mainClock.advanceTimeBy(5_000)
                composeTestRule.waitForIdle()
                runBlocking {
                    waitForCondition {
                        val snap = app.container.settingsStore.getSettingsSnapshot()
                        val workReady = wm.getWorkInfosForUniqueWork(AutoDeleteCleanupWorker.UNIQUE_WORK_NAME).get()
                            .any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
                        SmsCategory.entries.all { snap.autoDeleteDaysFor(it) == 90 } && workReady
                    }
                }
                val activeInfos = wm.getWorkInfosForUniqueWork(AutoDeleteCleanupWorker.UNIQUE_WORK_NAME).get()
                assertTrue(activeInfos.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })
                assertEquals(NetworkType.NOT_REQUIRED, activeInfos.first().constraints.requiredNetworkType)

                // Select TRANSACTIONAL -> 15 days, PERSONAL -> Off (0) => Mixed across All Sections
                composeTestRule.onNodeWithTag("auto_delete_section_radio_TRANSACTIONAL").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_15").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_confirm_button").performClick()
                composeTestRule.onNodeWithTag("auto_delete_section_radio_PERSONAL").performScrollTo().performClick()
                composeTestRule.onNodeWithTag("auto_delete_preset_0").performScrollTo().performClick()
                composeTestRule.mainClock.advanceTimeBy(5_000)
                composeTestRule.waitForIdle()
                runBlocking {
                    waitForCondition {
                        val snap = app.container.settingsStore.getSettingsSnapshot()
                        snap.autoDeleteDaysFor(SmsCategory.TRANSACTIONAL) == 15 &&
                            snap.autoDeleteDaysFor(SmsCategory.PERSONAL) == 0 &&
                            snap.autoDeleteDaysFor(SmsCategory.GOVERNMENT) == 90
                    }
                }
                composeTestRule.onNodeWithTag("auto_delete_section_radio_ALL").performScrollTo().performClick()
                composeTestRule.waitForIdle()
                composeTestRule.onNodeWithTag("auto_delete_preset_0").assertIsNotSelected()
                composeTestRule.onNodeWithTag("auto_delete_preset_90").assertIsNotSelected()
            }

            // 2. Background cleanup test with mixed retention: TRANSACTIONAL=15, GOVERNMENT=90, others=0
            val now = System.currentTimeMillis()
            val twentyDaysAgo = now - (20L * DAY_MILLIS)
            val ninetyFiveDaysAgo = now - (95L * DAY_MILLIS)
            val oneDayAgo = now - DAY_MILLIS

            smsProvider.seedExistingMessage(9101L, "VM-BANK-T", "Expired 20d Txn", twentyDaysAgo, Telephony.Sms.MESSAGE_TYPE_INBOX, 1)
            val expiredTxnId = dao.insertMessage(buildMessage(systemSmsId = 9101L, threadKey = "VM-BANK-T", rawAddress = "VM-BANK-T", body = "Expired 20d Txn", timestampMillis = twentyDaysAgo, isIncoming = true, isRead = true, category = SmsCategory.TRANSACTIONAL))

            val freshTxnId = dao.insertMessage(buildMessage(systemSmsId = 9102L, threadKey = "VM-BANK2-T", rawAddress = "VM-BANK2-T", body = "Fresh 1d Txn", timestampMillis = oneDayAgo, isIncoming = true, isRead = true, category = SmsCategory.TRANSACTIONAL))

            val archivedTxnId = dao.insertMessage(buildMessage(systemSmsId = 9103L, threadKey = "VM-ARCH-T", rawAddress = "VM-ARCH-T", body = "Archived 20d Txn", timestampMillis = twentyDaysAgo, isIncoming = true, isRead = true, isArchived = true, category = SmsCategory.TRANSACTIONAL))

            val starredTxnId = dao.insertMessage(buildMessage(systemSmsId = 9104L, threadKey = "VM-STAR-T", rawAddress = "VM-STAR-T", body = "Starred 20d Txn", timestampMillis = twentyDaysAgo, isIncoming = true, isRead = true, category = SmsCategory.TRANSACTIONAL))
            app.container.database.starredMessageDao().starMessage(StarredMessageEntity(messageId = starredTxnId, threadKey = "VM-STAR-T"))

            smsProvider.seedExistingMessage(9105L, "AX-GOVT-G", "Expired 95d Govt", ninetyFiveDaysAgo, Telephony.Sms.MESSAGE_TYPE_INBOX, 1)
            val expiredGovtId = dao.insertMessage(buildMessage(systemSmsId = 9105L, threadKey = "AX-GOVT-G", rawAddress = "AX-GOVT-G", body = "Expired 95d Govt", timestampMillis = ninetyFiveDaysAgo, isIncoming = true, isRead = true, category = SmsCategory.GOVERNMENT))

            val keptGovt20dId = dao.insertMessage(buildMessage(systemSmsId = 9106L, threadKey = "AX-GOVT2-G", rawAddress = "AX-GOVT2-G", body = "20d Govt under 90d cap", timestampMillis = twentyDaysAgo, isIncoming = true, isRead = true, category = SmsCategory.GOVERNMENT))

            val personal95dId = dao.insertMessage(buildMessage(systemSmsId = 9107L, threadKey = "+919899990000", rawAddress = "+919899990000", body = "95d Personal Off", timestampMillis = ninetyFiveDaysAgo, isIncoming = true, isRead = true, category = SmsCategory.PERSONAL))

            val runSettings = AppSettings()
                .withSectionAutoDeleteDays(SmsCategory.TRANSACTIONAL, 15)
                .withSectionAutoDeleteDays(SmsCategory.GOVERNMENT, 90)
                .withSectionAutoDeleteDays(SmsCategory.PERSONAL, 0)

            val purgedCount = repo.purgeAllConfiguredExpiredMessages(runSettings)
            assertEquals(2, purgedCount)

            val remainingIds = dao.getAllMessagesSnapshot().map { it.id }.toSet()
            assertFalse("Expired unarchived unstarred Txn must purge", expiredTxnId in remainingIds)
            assertFalse("Expired 95d unarchived unstarred Govt must purge", expiredGovtId in remainingIds)
            assertFalse("System provider row 9101 must be deleted", smsProvider.exists(9101L))
            assertFalse("System provider row 9105 must be deleted", smsProvider.exists(9105L))
            assertTrue("Fresh 1d Txn must survive", freshTxnId in remainingIds)
            assertTrue("Archived Txn must survive", archivedTxnId in remainingIds)
            assertTrue("Starred Txn must survive", starredTxnId in remainingIds)
            assertTrue("20d Govt under 90d threshold must survive", keptGovt20dId in remainingIds)
            assertTrue("Off (0) Personal message must survive", personal95dId in remainingIds)

            // Turning ALL sections back to Off cancels consolidated periodic work
            app.container.workScheduler.syncAutoDeleteWork(AppSettings())
            val cancelledInfos = wm.getWorkInfosForUniqueWork(AutoDeleteCleanupWorker.UNIQUE_WORK_NAME).get()
            assertTrue(cancelledInfos.isEmpty() || cancelledInfos.all { it.state == WorkInfo.State.CANCELLED })
        } finally {
            vmStore.clear()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun activeNotifIds(): Set<Int> =
        notificationManager.activeNotifications.map { it.id }.toSet()

    private fun writeNoisyBitmapFile(
        target: File,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
        quality: Int
    ) {
        val pixels = IntArray(width * height)
        var seed = 0x12345678
        for (i in pixels.indices) {
            seed = seed * 1664525 + 1013904223
            val r = (seed ushr 16) and 0xFF
            val g = (seed ushr 8) and 0xFF
            val b = seed and 0xFF
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        target.outputStream().use { out ->
            bmp.compress(format, quality, out)
        }
        bmp.recycle()
    }

    private fun buildSendConfPdu(responseStatus: Int, messageId: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x8C); out.write(0x81) // M-Send.conf
        out.write(0x98); out.write("tx_conf".toByteArray(Charsets.UTF_8)); out.write(0)
        out.write(0x8D); out.write(0x90)
        out.write(0x92); out.write(responseStatus and 0xFF)
        out.write(0x8B); out.write(messageId.toByteArray(Charsets.UTF_8)); out.write(0)
        return out.toByteArray()
    }

    private fun wcagContrast(fg: Color, bg: Color): Float {
        val l1 = max(fg.luminance(), bg.luminance())
        val l2 = min(fg.luminance(), bg.luminance())
        return (l1 + 0.05f) / (l2 + 0.05f)
    }

    private fun fetchTextStyle(testTag: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        composeTestRule
            .onNodeWithTag(testTag, useUnmergedTree = true)
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action ->
                action(results)
            }
        assertTrue("Expected TextLayoutResult for $testTag", results.isNotEmpty())
        return results.first().layoutInput.style
    }

    private fun collectClickableTextNodes(root: SemanticsNode): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            if (node.config.contains(SemanticsActions.OnClick) &&
                node.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true
            ) {
                out.add(node)
            }
            node.children.forEach(::walk)
        }
        walk(root)
        return out
    }

    private fun buildMessage(
        id: Long = 0L,
        systemSmsId: Long? = null,
        systemMmsId: Long? = null,
        threadKey: String,
        rawAddress: String,
        body: String,
        timestampMillis: Long,
        isIncoming: Boolean,
        isRead: Boolean,
        isArchived: Boolean = false,
        category: SmsCategory,
        extractedOtp: String? = null,
        transportType: String = "SMS",
        deliveryStatus: String = "NONE",
        mmsSubject: String? = null,
        groupRecipientsJson: String? = null,
        replyToMessageId: Long? = null,
        replyToSender: String? = null,
        replyToSnippet: String? = null
    ): SmsMessageEntity = SmsMessageEntity(
        id = id,
        systemSmsId = systemSmsId,
        systemMmsId = systemMmsId,
        threadKey = threadKey,
        rawAddress = rawAddress,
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
        transportType = transportType,
        deliveryStatus = deliveryStatus,
        mmsSubject = mmsSubject,
        groupRecipientsJson = groupRecipientsJson,
        replyToMessageId = replyToMessageId,
        replyToSender = replyToSender,
        replyToSnippet = replyToSnippet
    )

    private fun withHostActivity(block: (ComponentActivity) -> Unit) {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                block(activity)
            }
        }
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

    private fun createIsolatedDir(prefix: String): File {
        val dir = File(context.cacheDir, "${prefix}_${System.nanoTime()}").apply { mkdirs() }
        tempStorageDirs.add(dir)
        return dir
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {
                isAccessible = true
            }
            (field.get(null) as? MutableMap<*, *>)?.clear()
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
        fun exists(id: Long): Boolean = rows.containsKey(id)
        fun getReadFlag(id: Long): Int? = rows[id]?.read
        fun getSeenFlag(id: Long): Int? = rows[id]?.seen

        fun seedExistingMessage(id: Long, address: String, body: String, dateMillis: Long, type: Int, read: Int) {
            rows[id] = SmsRow(id, address, body, dateMillis, type, read, seen = if (read == 1) 1 else 0)
        }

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

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = rows.size
                rows.clear()
                return n
            }
            var count = 0
            if (selection.contains(Telephony.Sms._ID) && selectionArgs != null) {
                selectionArgs.forEach { arg ->
                    if (arg.toLongOrNull()?.let { rows.remove(it) } != null) count++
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
            @Volatile var read: Int,
            @Volatile var seen: Int,
            val subject: String?,
            val creator: String
        )
        data class AddrRow(val mmsId: Long, val address: String, val type: Int)
        data class PartRow(val partId: Long, val mmsId: Long, val ct: String, val name: String?, val text: String?, val blobFile: File?)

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
        fun rowCount(): Int = mmsRows.size
        fun getReadFlag(id: Long): Int? = mmsRows[id]?.read
        fun getSeenFlag(id: Long): Int? = mmsRows[id]?.seen

        fun seedMms(
            id: Long,
            threadId: Long,
            dateSec: Long,
            box: Int,
            read: Int,
            subject: String?,
            creator: String,
            fromAddress: String,
            toAddresses: List<String>,
            textBody: String
        ) {
            mmsRows[id] = MmsRow(id, threadId, dateSec, box, read, seen = if (read == 1) 1 else 0, subject, creator)
            addrRows.add(AddrRow(id, fromAddress, 137))
            toAddresses.forEach { addrRows.add(AddrRow(id, it, 151)) }
            val pId = nextPartId.incrementAndGet()
            partRows[pId] = PartRow(pId, id, "text/plain", "body.txt", textBody, null)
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
                val c = MatrixCursor(arrayOf(Telephony.Mms.Part._ID, Telephony.Mms.Part.CONTENT_TYPE, Telephony.Mms.Part.NAME, Telephony.Mms.Part.CONTENT_LOCATION, Telephony.Mms.Part.CONTENT_ID, Telephony.Mms.Part.TEXT))
                partRows.values.filter { it.mmsId == mmsId }.forEach {
                    c.addRow(arrayOf<Any?>(it.partId, it.ct, it.name, it.name, null, it.text))
                }
                return c
            }
            val c = MatrixCursor(arrayOf(Telephony.Mms._ID, Telephony.Mms.THREAD_ID, Telephony.Mms.DATE, Telephony.Mms.MESSAGE_BOX, Telephony.Mms.READ, Telephony.Mms.SUBJECT, Telephony.Mms.CREATOR))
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
                    partRows[pId] = partRows[pId]?.copy(blobFile = it) ?: PartRow(pId, 0L, "application/octet-stream", null, null, it)
                }
                val pfdMode = if (mode.contains("w")) ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE else ParcelFileDescriptor.MODE_READ_ONLY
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
                addrRows.add(AddrRow(mmsId, v.getAsString(Telephony.Mms.Addr.ADDRESS).orEmpty(), v.getAsInteger(Telephony.Mms.Addr.TYPE) ?: 151))
                return uri
            }
            if (segs.size == 2 && segs[1] == "part") {
                val mmsId = segs[0].toLongOrNull() ?: return null
                val pId = nextPartId.incrementAndGet()
                val f = File(blobDir, "part_$pId.bin").apply { createNewFile() }
                partRows[pId] = PartRow(pId, mmsId, v.getAsString(Telephony.Mms.Part.CONTENT_TYPE).orEmpty(), v.getAsString(Telephony.Mms.Part.NAME), v.getAsString(Telephony.Mms.Part.TEXT), f)
                return Uri.parse("content://mms/part/$pId")
            }
            val id = nextMmsId.incrementAndGet()
            mmsRows[id] = MmsRow(
                id = id,
                threadId = 0L,
                dateSec = v.getAsLong(Telephony.Mms.DATE) ?: 0L,
                box = v.getAsInteger(Telephony.Mms.MESSAGE_BOX) ?: Telephony.Mms.MESSAGE_BOX_INBOX,
                read = v.getAsInteger(Telephony.Mms.READ) ?: 0,
                seen = v.getAsInteger(Telephony.Mms.SEEN) ?: 1,
                subject = v.getAsString(Telephony.Mms.SUBJECT),
                creator = "com.traisms.app"
            )
            return ContentUris.withAppendedId(Telephony.Mms.CONTENT_URI, id)
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
            val v = values ?: return 0
            val newRead = v.getAsInteger(Telephony.Mms.READ)
            val newSeen = v.getAsInteger(Telephony.Mms.SEEN)
            var count = 0
            if (selection != null && selection.contains(Telephony.Mms._ID) && selectionArgs != null) {
                selectionArgs.forEach { arg ->
                    val row = arg.toLongOrNull()?.let { mmsRows[it] } ?: return@forEach
                    if (newRead != null) row.read = newRead
                    if (newSeen != null) row.seen = newSeen
                    count++
                }
            }
            return count
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
            if (selection == null) {
                val n = mmsRows.size
                mmsRows.clear()
                return n
            }
            var count = 0
            if (selection.contains(Telephony.Mms._ID) && selectionArgs != null) {
                selectionArgs.forEach { arg ->
                    if (arg.toLongOrNull()?.let { mmsRows.remove(it) } != null) count++
                }
            }
            return count
        }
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

    companion object {
        private const val DAY_MILLIS = 86_400_000L
    }
}

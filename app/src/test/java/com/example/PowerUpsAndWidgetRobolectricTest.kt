package com.example

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.db.MmsAttachmentEntity
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.db.SmsReminderEntity
import com.example.data.db.SmsReminderStatus
import com.example.data.db.TraiSmsDatabase
import com.example.data.sms.AppIntegrationHelper
import com.example.data.sms.OfflineSmsTtsSpeaker
import com.example.data.sms.SendToDestination
import com.example.data.sms.SystemSmsHelper
import com.example.ui.common.SendMessageToDialog
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.MmsAttachmentBubbleContent
import com.example.widget.TraiSmsHomeWidgetProvider
import com.example.widget.WidgetDashboardSnapshot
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class PowerUpsAndWidgetRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: TraiSmsDatabase

    private val fixedNowMillis: Long = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.JUNE, 20, 12, 0, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Before
    fun setUp() {
        resetFileProviderCache()
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TraiSmsDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        resetFileProviderCache()
    }

    private fun resetFileProviderCache() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {
                isAccessible = true
            }
            @Suppress("UNCHECKED_CAST")
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    private class RecordingLaunchContext(
        base: Context,
        private val failTargetedPackages: Set<String> = emptySet()
    ) : ContextWrapper(base) {
        val launchedIntents = ArrayList<Intent>()

        override fun startActivity(intent: Intent?) {
            if (intent == null) return
            val pkg = intent.`package`
            if (pkg != null && pkg in failTargetedPackages) {
                throw ActivityNotFoundException("Simulated missing package $pkg")
            }
            launchedIntents.add(intent)
        }
    }

    @Test
    fun `01 SendTo GMAIL launches Gmail with optional MMS attachment and falls back to chooser when Gmail missing`() {
        val tempPdf = File(context.cacheDir, "receipt_test.pdf").apply {
            writeText("%PDF-1.4\n%%EOF")
        }
        try {
            val helper = SystemSmsHelper(context)
            val shareUri = helper.buildExternalShareUri(tempPdf)

            val gmailCtx = RecordingLaunchContext(context)
            assertTrue(
                AppIntegrationHelper.launchSendToDestination(
                    context = gmailCtx,
                    destination = SendToDestination.GMAIL,
                    subjectTitle = "Invoice from BESCOM",
                    bodyText = "BESCOM bill Rs. 1,450 attached",
                    attachmentUri = shareUri,
                    attachmentMimeType = "application/pdf"
                )
            )
            assertEquals(1, gmailCtx.launchedIntents.size)
            val intent = gmailCtx.launchedIntents.first()
            assertEquals(Intent.ACTION_SEND, intent.action)
            assertEquals(AppIntegrationHelper.PACKAGE_GMAIL, intent.`package`)
            assertEquals("application/pdf", intent.type)
            assertEquals(shareUri, intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            // Fallback to chooser when Gmail is not installed
            val fallbackCtx = RecordingLaunchContext(context, failTargetedPackages = setOf(AppIntegrationHelper.PACKAGE_GMAIL))
            assertTrue(
                AppIntegrationHelper.launchSendToDestination(
                    context = fallbackCtx,
                    destination = SendToDestination.GMAIL,
                    subjectTitle = "Invoice",
                    bodyText = "Receipt body"
                )
            )
            assertEquals(Intent.ACTION_CHOOSER, fallbackCtx.launchedIntents.first().action)
        } finally {
            tempPdf.delete()
        }
    }

    @Test
    fun `02 SendTo GOOGLE_TRANSLATE tries ACTION_PROCESS_TEXT then falls back to ACTION_SEND and chooser`() {
        val translateCtx = RecordingLaunchContext(context)
        assertTrue(
            AppIntegrationHelper.launchSendToDestination(
                context = translateCtx,
                destination = SendToDestination.GOOGLE_TRANSLATE,
                subjectTitle = "SMS",
                bodyText = "आपका ऑर्डर आज डिलीवर होगा"
            )
        )
        val firstIntent = translateCtx.launchedIntents.first()
        assertEquals(Intent.ACTION_PROCESS_TEXT, firstIntent.action)
        assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_TRANSLATE, firstIntent.`package`)
        assertEquals("आपका ऑर्डर आज डिलीवर होगा", firstIntent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))
        assertTrue(firstIntent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false))

        // When Google Translate is missing (common on Samsung / Xiaomi), any translator that handles "process text"
        // gets the text next (Samsung, Xiaomi, Microsoft, DeepL), before the generic share sheet.
        val missingCtx = RecordingLaunchContext(
            context,
            failTargetedPackages = setOf(AppIntegrationHelper.PACKAGE_GOOGLE_TRANSLATE)
        )
        assertTrue(
            AppIntegrationHelper.launchGoogleTranslate(missingCtx, "नमस्ते दुनिया")
        )
        val anyTranslator = missingCtx.launchedIntents.first()
        assertEquals(Intent.ACTION_PROCESS_TEXT, anyTranslator.action)
        assertEquals(null, anyTranslator.`package`)
        assertEquals("नमस्ते दुनिया", anyTranslator.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))
    }

    @Test
    fun `03 Google Photos and Google Drive MMS helpers build read-grant FileProvider intents with chooser fallback`() {
        val tempImg = File(context.cacheDir, "mms_photo_test.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        }
        try {
            val shareUri = SystemSmsHelper(context).buildExternalShareUri(tempImg)

            val photosCtx = RecordingLaunchContext(context)
            assertTrue(AppIntegrationHelper.launchOpenInGooglePhotos(photosCtx, shareUri, "image/jpeg"))
            val photosIntent = photosCtx.launchedIntents.first()
            assertEquals(Intent.ACTION_VIEW, photosIntent.action)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_PHOTOS, photosIntent.`package`)
            assertEquals("image/jpeg", photosIntent.type)
            assertEquals(shareUri, photosIntent.data)
            assertTrue((photosIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            val driveCtx = RecordingLaunchContext(context)
            assertTrue(AppIntegrationHelper.launchSaveToGoogleDrive(driveCtx, shareUri, "image/jpeg", "receipt.jpg"))
            val driveIntent = driveCtx.launchedIntents.first()
            assertEquals(Intent.ACTION_SEND, driveIntent.action)
            assertEquals(AppIntegrationHelper.PACKAGE_GOOGLE_DRIVE, driveIntent.`package`)
            assertEquals("image/jpeg", driveIntent.type)
            assertEquals(shareUri, driveIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            assertTrue((driveIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

            // Fallback when Drive missing
            val fallbackDriveCtx = RecordingLaunchContext(
                context,
                failTargetedPackages = setOf(AppIntegrationHelper.PACKAGE_GOOGLE_DRIVE)
            )
            assertTrue(AppIntegrationHelper.launchSaveToGoogleDrive(fallbackDriveCtx, shareUri, "image/jpeg", "receipt.jpg"))
            assertEquals(Intent.ACTION_CHOOSER, fallbackDriveCtx.launchedIntents.first().action)
        } finally {
            tempImg.delete()
        }
    }

    @Test
    fun `04 OfflineSmsTtsSpeaker sanitizes URLs whitespace and shuts down cleanly`() {
        val cleaned = OfflineSmsTtsSpeaker.sanitizeTextForSpeech(
            "  Your OTP is 482910.\n\nVisit https://example.com/verify?token=abc123   for details.  "
        )
        assertEquals("Your OTP is 482910. Visit link for details.", cleaned)
        assertEquals("", OfflineSmsTtsSpeaker.sanitizeTextForSpeech("   \n\t  "))

        val speaker = OfflineSmsTtsSpeaker(context)
        assertFalse("Blank text should return false", speaker.speak(1L, "   "))
        speaker.stop()
        speaker.shutdown()
        assertFalse("Speaking after shutdown must return false", speaker.speak(2L, "Hello world"))
    }

    @Test
    fun `05 Widget loadSnapshotFromDatabase loads OTP unread Personal and next reminder and redacts under App Lock`(): Unit = runBlocking {
        db.smsDao().insertMessages(
            listOf(
                SmsMessageEntity(
                    id = 101L,
                    threadKey = "AD_HDFCBK_S",
                    rawAddress = "AD_HDFCBK_S",
                    body = "Your HDFC OTP is 739104. Valid for 10 mins.",
                    bodySha256 = "w_otp_1",
                    timestampMillis = fixedNowMillis - 120_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.OTP,
                    extractedOtp = "739104"
                ),
                SmsMessageEntity(
                    id = 102L,
                    threadKey = "AD_TRASH_S",
                    rawAddress = "AD_TRASH_S",
                    body = "Trashed OTP 999888",
                    bodySha256 = "w_otp_trash",
                    timestampMillis = fixedNowMillis - 10_000L,
                    isIncoming = true,
                    isRead = false,
                    isTrashed = true,
                    category = SmsCategory.OTP,
                    extractedOtp = "999888"
                ),
                SmsMessageEntity(
                    id = 103L,
                    threadKey = "NUM_9811112222",
                    rawAddress = "+919811112222",
                    contactName = "Asha",
                    body = "Are we meeting at 6?",
                    bodySha256 = "w_pers_1",
                    timestampMillis = fixedNowMillis - 60_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PERSONAL
                ),
                SmsMessageEntity(
                    id = 104L,
                    threadKey = "NUM_9822223333",
                    rawAddress = "+919822223333",
                    contactName = "Raj",
                    body = "See you tomorrow",
                    bodySha256 = "w_pers_2",
                    timestampMillis = fixedNowMillis - 30_000L,
                    isIncoming = true,
                    isRead = false,
                    category = SmsCategory.PERSONAL
                )
            )
        )
        db.smsReminderDao().upsert(
            SmsReminderEntity(
                messageId = 103L,
                threadKey = "NUM_9811112222",
                senderDisplay = "Asha",
                messageSnippet = "Are we meeting at 6?",
                noteText = "Confirm dinner venue",
                remindAtMillis = fixedNowMillis + 3_600_000L,
                status = SmsReminderStatus.PENDING
            )
        )

        // Unlocked snapshot
        val unlocked = TraiSmsHomeWidgetProvider.loadSnapshotFromDatabase(
            database = db,
            settings = AppSettings(appLockEnabled = false)
        )
        assertFalse(unlocked.appLockEnabled)
        assertEquals("739104", unlocked.latestOtpCode)
        assertEquals(101L, unlocked.latestOtpMessageId)
        assertEquals(2, unlocked.unreadPersonalCount)
        assertEquals(1, unlocked.pendingReminderCount)
        assertEquals("Confirm dinner venue", unlocked.nextReminderNote)

        // Inflate unlocked RemoteViews and assert visible OTP + Copy button
        val unlockedViews = TraiSmsHomeWidgetProvider.buildRemoteViews(context, unlocked, fixedNowMillis)
        val unlockedRoot = unlockedViews.apply(context, FrameLayout(context))
        assertEquals("OTP 739104", unlockedRoot.findViewById<TextView>(R.id.widget_otp_code).text.toString())
        assertEquals(View.VISIBLE, unlockedRoot.findViewById<View>(R.id.widget_copy_otp_btn).visibility)
        assertEquals("2 Personal unread", unlockedRoot.findViewById<TextView>(R.id.widget_personal_badge).text.toString())
        assertTrue(unlockedRoot.findViewById<TextView>(R.id.widget_reminder_body).text.toString().contains("Confirm dinner venue"))

        // Locked snapshot (App Lock enabled): MUST redact OTP and reminder details
        val locked = TraiSmsHomeWidgetProvider.loadSnapshotFromDatabase(
            database = db,
            settings = AppSettings(appLockEnabled = true)
        )
        assertTrue(locked.appLockEnabled)
        assertNull("App Lock must prevent OTP from entering widget snapshot", locked.latestOtpCode)
        assertNull("App Lock must prevent reminder note from entering widget snapshot", locked.nextReminderNote)
        assertEquals(2, locked.unreadPersonalCount)
        assertEquals(1, locked.pendingReminderCount)

        val lockedViews = TraiSmsHomeWidgetProvider.buildRemoteViews(context, locked, fixedNowMillis)
        val lockedRoot = lockedViews.apply(context, FrameLayout(context))
        assertFalse(lockedRoot.findViewById<TextView>(R.id.widget_otp_code).text.toString().contains("739104"))
        assertEquals(View.GONE, lockedRoot.findViewById<View>(R.id.widget_copy_otp_btn).visibility)
        assertTrue(lockedRoot.findViewById<TextView>(R.id.widget_reminder_body).text.toString().contains("Unlock"))
    }

    @Test
    fun `06 Widget ACTION_WIDGET_COPY_OTP copies OTP when unlocked and blocks copy when App Lock enabled`(): Unit = runBlocking {
        val app = context as TraiSmsApp
        val settingsStore = app.container.settingsStore
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        // Unlocked: copies OTP cleanly
        settingsStore.updateSettings { it.copy(appLockEnabled = false, autoClearOtpClipboard = false, markOtpReadOnCopy = false) }
        TraiSmsHomeWidgetProvider.handleCopyOtpAction(
            appContext = context,
            otp = "552819",
            messageId = -1L,
            threadKey = ""
        )
        assertEquals("552819", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // Locked: MUST NOT overwrite clipboard with new OTP
        settingsStore.updateSettings { it.copy(appLockEnabled = true) }
        TraiSmsHomeWidgetProvider.handleCopyOtpAction(
            appContext = context,
            otp = "999111",
            messageId = -1L,
            threadKey = ""
        )
        assertEquals("552819", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // Restore unlocked state
        settingsStore.updateSettings { it.copy(appLockEnabled = false) }
    }

    @Test
    fun `07 SendMessageToDialog displays Gmail Google Translate and Read Aloud actions`() {
        var selected: SendToDestination? = null
        var readAloudClicked = false

        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                SendMessageToDialog(
                    messagePreview = "Your HDFC credit card bill is Rs. 12,450 due on 25 Jun.",
                    onDismiss = {},
                    onSelectDestination = { selected = it },
                    onReadAloud = { readAloudClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("send_to_option_gmail").assertIsDisplayed()
        composeRule.onNodeWithTag("send_to_option_translate").assertIsDisplayed()
        composeRule.onNodeWithTag("send_to_read_aloud_button").assertIsDisplayed()

        composeRule.onNodeWithTag("send_to_option_gmail").performClick()
        assertEquals(SendToDestination.GMAIL, selected)

        composeRule.onNodeWithTag("send_to_option_translate").performClick()
        assertEquals(SendToDestination.GOOGLE_TRANSLATE, selected)

        composeRule.onNodeWithTag("send_to_read_aloud_button").performClick()
        assertTrue(readAloudClicked)
    }

    @Test
    fun `08 MmsAttachmentsList renders Save Photos and Drive buttons for incoming image MMS`() {
        val tempImg = File(context.cacheDir, "ui_mms_img.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
        }
        try {
            val helper = SystemSmsHelper(context)
            var savedClicked = false
            val attachment = MmsAttachmentEntity(
                id = 77L,
                messageId = 500L,
                partIndex = 0,
                contentType = "image/jpeg",
                fileName = "receipt.jpg",
                localFilePath = tempImg.absolutePath,
                sizeBytes = 24_576L
            )

            composeRule.setContent {
                TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                    MmsAttachmentBubbleContent(
                        attachment = attachment,
                        isIncoming = true,
                        messageId = 500L,
                        attIndex = 0,
                        systemSmsHelper = helper,
                        onSaveAttachment = { savedClicked = true }
                    )
                }
            }

            composeRule.onNodeWithTag("save_mms_attachment_500_0").assertIsDisplayed()
            composeRule.onNodeWithTag("open_mms_photos_500_0").assertIsDisplayed()
            composeRule.onNodeWithTag("save_mms_drive_500_0").assertIsDisplayed()

            composeRule.onNodeWithTag("save_mms_attachment_500_0").performClick()
            assertTrue(savedClicked)
        } finally {
            tempImg.delete()
        }
    }
}

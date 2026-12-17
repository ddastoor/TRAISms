package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.ui.theme.TraiSmsTheme
import com.example.ui.thread.ThreadDetailScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/** Batch D: private notes and noisy senders. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class NotesAndNoisySendersRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var context: Context
    private lateinit var app: TraiSmsApp
    private val day = 24L * 60L * 60L * 1000L

    @Before
    fun setUp(): Unit = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(app as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.container.database.smsDao().deleteAllMessages()
        app.container.settingsStore.updateSettings { AppSettings(initialSyncCompleted = true, onboardingDismissed = true) }
    }

    @After
    fun tearDown(): Unit = runBlocking {
        app.container.settingsStore.updateSettings { AppSettings() }
    }

    private fun sms(sender: String, body: String, category: SmsCategory, ageMillis: Long, id: Long = 0L) = SmsMessageEntity(
        id = id,
        threadKey = sender,
        rawAddress = sender,
        contactName = null,
        body = body,
        bodySha256 = "msn_${sender}_${body.hashCode()}_$ageMillis",
        timestampMillis = System.currentTimeMillis() - ageMillis,
        isIncoming = true,
        isRead = true,
        category = category
    )

    @Test
    fun privateNoteShowsInTheChatAndCanBeEdited() {
        val saved = mutableListOf<String>()
        val msg = sms("+919811001100", "Rent received?", SmsCategory.PERSONAL, day, id = 3L).copy(threadKey = "NUM_9811001100")
        composeRule.setContent {
            TraiSmsTheme {
                ThreadDetailScreen(
                    threadKey = msg.threadKey,
                    messages = listOf(msg),
                    onBack = {},
                    onMarkThreadRead = {},
                    onSendReply = { _, _, _ -> },
                    onDeleteSingleMessage = {},
                    onToggleArchive = { _, _ -> },
                    onAssignCategory = { _, _, _, _ -> },
                    privateNote = "Landlord A/c 1234567890, IFSC HDFC0001",
                    onSavePrivateNote = { saved += it }
                )
            }
        }
        composeRule.onNodeWithTag("thread_private_note_banner").assertIsDisplayed()
            .assertTextContains("Landlord A/c 1234567890, IFSC HDFC0001")
        // Typing into a text field inside a dialog never settles under Robolectric (the nickname-dialog test drives its
        // dialog through the view hierarchy for the same reason), so the save path is checked through the ViewModel.
        runBlocking {
            val vm = com.example.ui.MainViewModel(app.container)
            vm.savePrivateNote("NUM_9811001100", "Rent due on 5th")
            waitFor { app.container.settingsStore.getSettingsSnapshot().conversationNotes["NUM_9811001100"] == "Rent due on 5th" }
            vm.savePrivateNote("NUM_9811001100", "   ")
            waitFor { app.container.settingsStore.getSettingsSnapshot().conversationNotes.isEmpty() }
        }
        assertTrue(saved.isEmpty())
    }




    @Test
    fun noisySendersAreFoundAndMutedInOneTap(): Unit = runBlocking {
        val dao = app.container.database.smsDao()
        repeat(5) { dao.insertMessage(sms("VM-OFFERS-P", "Sale $it", SmsCategory.PROMOTIONAL, (it + 1) * day)) }
        repeat(2) { dao.insertMessage(sms("JD-DEALS-P", "Deal $it", SmsCategory.PROMOTIONAL, (it + 1) * day)) }
        dao.insertMessage(sms("AD-OLDSPAM-P", "Old", SmsCategory.PROMOTIONAL, 40 * day))
        val noisy = app.container.smsRepository.findNoisySenders()
        assertEquals(listOf("VM-OFFERS-P" to 5, "JD-DEALS-P" to 2), noisy.map { it.threadKey to it.messageCount })

        val vm = com.example.ui.MainViewModel(app.container)
        vm.applyNoisySenderAction(
            com.example.ui.privacy.NoisySender("VM-OFFERS-P", "VM-OFFERS-P", "VM-OFFERS-P", 5, false),
            com.example.ui.privacy.NoisySenderAction.MUTE
        )
        val muted = app.container.database.mutedThreadDao()
        waitFor { muted.isMuted("VM-OFFERS-P") }
        assertFalse(muted.isMuted("JD-DEALS-P"))
    }

    private suspend fun waitFor(timeoutMillis: Long = 10_000L, predicate: suspend () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (predicate()) return
            Thread.sleep(25)
        }
        assertTrue("Condition not met in ${timeoutMillis}ms", predicate())
    }
}

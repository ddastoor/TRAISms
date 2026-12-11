package com.example

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.BackupCryptoEngine
import com.example.data.db.SmsCategory
import com.example.data.db.SmsMessageEntity
import com.example.data.sms.SmsNotificationHelper
import com.example.widget.TraiSmsHomeWidgetProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowRoleManager

/**
 * Dedicated Navigation & Deep-Link test suite covering:
 * - 5-tab top-level bottom navigation & back-stack restoration
 * - Sub-screen back handling (Reminders, Starred Vault, Compose SMS)
 * - Deep-links (`smsto:` URI, `ACTION_SEND` share intent, notification thread + focusMessageId,
 *   and `ACTION_ASSIGN_CATEGORY` bottom sheet)
 * - Adaptive `NavigationRail` rendering on expanded tablet widths (`>= 600dp`)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class NavigationAndDeepLinksRobolectricTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var app: TraiSmsApp
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as TraiSmsApp
        Shadows.shadowOf(context as Application).grantPermissions(
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.POST_NOTIFICATIONS
        )
        ShadowRoleManager.reset()
        ShadowRoleManager.addRoleHolder(RoleManager.ROLE_SMS, context.packageName, Process.myUserHandle())
        runBlocking {
            app.container.settingsStore.updateSettings {
                it.copy(onboardingDismissed = true, appLockEnabled = false)
            }
            app.container.database.smsReminderDao().deleteAllReminders()
            app.container.database.smsDao().deleteAllMessages()
        }
    }

    @After
    fun tearDown() {
        ShadowRoleManager.reset()
    }

    private fun waitForTag(tag: String, timeoutMillis: Long = 15_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun waitForText(text: String, timeoutMillis: Long = 15_000L) {
        composeRule.waitUntil(timeoutMillis) {
            composeRule.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `01 five-tab bottom navigation switches cleanly and preserves Messages root`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            waitForTag("bottom_navigation_bar")
            composeRule.onNodeWithTag("bottom_nav_archive").performClick()
            waitForText("Archive is clean")

            composeRule.onNodeWithTag("bottom_nav_trash").performClick()
            waitForTag("trash_screen")

            composeRule.onNodeWithTag("bottom_nav_backup").performClick()
            waitForTag("backup_screen")

            composeRule.onNodeWithTag("bottom_nav_settings").performClick()
            waitForTag("settings_screen")

            composeRule.onNodeWithTag("bottom_nav_messages").performClick()
            waitForTag("inbox_overflow_menu_button")

            scenario.onActivity { activity ->
                assertEquals(
                    0,
                    activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE
                )
            }
        }
    }

    @Test
    fun `02 sub-screen navigation and back handling work for Reminders, Starred Vault, and Compose`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForTag("inbox_overflow_menu_button")

            // Messages -> Reminders -> Back -> Messages
            composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
            waitForTag("menu_reminders")
            composeRule.onNodeWithTag("menu_reminders").performClick()
            waitForTag("reminders_screen")
            composeRule.onNodeWithTag("reminders_back_button").performClick()
            waitForTag("inbox_overflow_menu_button")

            // Messages -> Starred Vault -> Back -> Messages
            composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
            waitForTag("menu_starred_vault")
            composeRule.onNodeWithTag("menu_starred_vault").performClick()
            waitForTag("starred_vault_screen")
            composeRule.onNodeWithTag("starred_vault_back_button").performClick()
            waitForTag("inbox_overflow_menu_button")

            // Messages -> Compose FAB -> Back -> Messages
            composeRule.onNodeWithTag("compose_sms_fab").performClick()
            waitForTag("compose_recipient_input")
            composeRule.onNodeWithTag("compose_back_button").performClick()
            waitForTag("inbox_overflow_menu_button")
        }
    }

    @Test
    fun `03 deep-link smsto URI opens ComposeSmsScreen with pre-populated recipient and body`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SENDTO
            data = Uri.parse("smsto:+919876543210")
            putExtra("sms_body", "Hello via deep link")
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("compose_recipient_input")
            composeRule.onNodeWithTag("compose_recipient_input").assertIsDisplayed()
            composeRule.onNodeWithTag("compose_body_input").assertIsDisplayed()
        }
    }

    @Test
    fun `04 deep-link ACTION_SEND text share intent opens ComposeSmsScreen`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Shared note from another app")
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("compose_body_input")
            composeRule.onNodeWithTag("compose_body_input").assertIsDisplayed()
        }
    }

    @Test
    fun `05 deep-link reminder notification intent opens ThreadDetailScreen focused on target SMS`() {
        val msgId = runBlocking {
            app.container.database.smsDao().insertMessage(
                SmsMessageEntity(
                    threadKey = "NUM_9870600486",
                    rawAddress = "+919870600486",
                    contactName = "Raju Car Wash",
                    body = "Car wash tomorrow 7:30 AM. Share gate code.",
                    bodySha256 = BackupCryptoEngine.sha256Hex("Car wash tomorrow 7:30 AM. Share gate code."),
                    timestampMillis = 1_740_000_000_000L,
                    isIncoming = true,
                    isRead = true,
                    category = SmsCategory.PERSONAL,
                    confidenceScore = 1.0f,
                    classificationSource = "SAVED_CONTACT"
                )
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(SmsNotificationHelper.EXTRA_OPEN_THREAD_KEY, "NUM_9870600486")
            putExtra(SmsNotificationHelper.EXTRA_FOCUS_MESSAGE_ID, msgId)
            putExtra(SmsNotificationHelper.EXTRA_COMPLETE_REMINDER_ID, 99L)
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("thread_messages_list")
            composeRule.onNodeWithTag("remind_action_$msgId", useUnmergedTree = true).assertIsDisplayed()
            composeRule.onNodeWithTag("send_to_action_$msgId", useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun `06 deep-link ACTION_ASSIGN_CATEGORY opens MoveSenderCategoryBottomSheet`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = SmsNotificationHelper.ACTION_ASSIGN_CATEGORY
            putExtra(SmsNotificationHelper.EXTRA_THREAD_KEY, "VM_HDFCBK_T")
            putExtra(SmsNotificationHelper.EXTRA_RAW_ADDRESS, "VM-HDFCBK-T")
            putExtra(SmsNotificationHelper.EXTRA_SENDER_TITLE, "HDFC Bank")
            putExtra(SmsNotificationHelper.EXTRA_CURRENT_CATEGORY, SmsCategory.TRANSACTIONAL.name)
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("move_category_bottom_sheet")
            composeRule.onNodeWithTag("move_category_bottom_sheet").assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w900dp-h1000dp-xhdpi")
    fun `07 expanded tablet width switches from BottomNavigationBar to primary NavigationRail`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForTag("primary_navigation_rail")
            composeRule.onNodeWithTag("primary_navigation_rail").assertIsDisplayed()
            composeRule.onNodeWithTag("bottom_nav_trash").performClick()
            waitForTag("trash_screen")
            composeRule.onNodeWithTag("bottom_nav_messages").performClick()
            waitForTag("inbox_overflow_menu_button")
        }
    }

    @Test
    fun `08 deep-link Home-Screen Widget Reminders intent opens RemindersScreen`() {
        val intent = Intent(context, MainActivity::class.java).apply {
            putExtra(
                TraiSmsHomeWidgetProvider.EXTRA_WIDGET_DESTINATION,
                TraiSmsHomeWidgetProvider.WIDGET_DEST_REMINDERS
            )
        }
        ActivityScenario.launch<MainActivity>(intent).use {
            waitForTag("reminders_screen")
            composeRule.onNodeWithTag("reminders_screen").assertIsDisplayed()
        }
    }
}

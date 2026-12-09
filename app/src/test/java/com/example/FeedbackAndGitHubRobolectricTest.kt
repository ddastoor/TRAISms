package com.example

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.LeftSwipeAction
import com.example.data.db.SmsCategory
import com.example.data.sms.SyncProgressState
import com.example.data.sms.SystemSmsHelper
import com.example.domain.FeedbackHelper
import com.example.domain.FeedbackType
import com.example.domain.SafeDeviceDiagnostics
import com.example.ui.common.FeedbackAndGitHubDialog
import com.example.ui.messages.MessagesScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class FeedbackAndGitHubRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleDiagnostics = SafeDeviceDiagnostics(
        appVersionName = "1.0.71",
        appVersionCode = 72,
        androidRelease = "16",
        sdkInt = 36,
        deviceModel = "Google Pixel 9",
        isDefaultSmsApp = true
    )

    @Test
    fun test1_percentEncodeAndGitHubIssueUrl_handlesUnicodeSpecialCharsAndDiagnosticsToggle() {
        val encoded = FeedbackHelper.percentEncodeQueryComponent("Rs. ₹500 & 100% ok?\nLine 2")
        assertFalse(encoded.contains(" "))
        assertFalse(encoded.contains("&"))
        assertFalse(encoded.contains("?"))
        assertTrue(encoded.contains("%E2%82%B9")) // ₹ UTF-8
        assertTrue(encoded.contains("%0A"))

        val withDiag = FeedbackHelper.buildGitHubNewIssueUrl(
            type = FeedbackType.BUG,
            rawTitle = "SIP alert marked spent",
            rawDescription = "Amount ₹75,000 will be debited tomorrow",
            includeDiagnostics = true,
            diagnostics = sampleDiagnostics
        )
        assertFalse(withDiag.wasBodyTruncated)
        assertTrue(withDiag.url.startsWith("${FeedbackHelper.GITHUB_ISSUES_NEW_URL}?labels=bug&title="))
        assertTrue(withDiag.fullMarkdownReport.contains("MySms v1.0.71 (build 72)"))
        assertTrue(withDiag.fullMarkdownReport.contains("Google Pixel 9"))

        val withoutDiag = FeedbackHelper.buildGitHubNewIssueUrl(
            type = FeedbackType.SUGGESTION,
            rawTitle = "[Suggestion] Custom swipe",
            rawDescription = "Allow tuning swipe distance",
            includeDiagnostics = false,
            diagnostics = sampleDiagnostics
        )
        assertTrue(withoutDiag.url.contains("labels=enhancement"))
        assertFalse(withoutDiag.fullMarkdownReport.contains("Environment (Safe Diagnostics)"))
        // Must not double-prefix a title that already starts with '['
        val parsedUri = Uri.parse(withoutDiag.url)
        assertEquals("[Suggestion] Custom swipe", parsedUri.getQueryParameter("title"))
    }

    @Test
    fun test2_longDescriptionTruncatesUrlSafelyWithoutSplittingUtf8AndPreservesFullReport() {
        val longUnicodeBody = "नमस्ते ₹500 feedback details. ".repeat(180)
        val result = FeedbackHelper.buildGitHubNewIssueUrl(
            type = FeedbackType.FEEDBACK,
            rawTitle = "Long feedback essay",
            rawDescription = longUnicodeBody,
            includeDiagnostics = true,
            diagnostics = sampleDiagnostics,
            maxUrlLength = 1200
        )

        assertTrue("Expected URL body truncation flag", result.wasBodyTruncated)
        assertTrue("Expected URL <= maxUrlLength (was ${result.url.length})", result.url.length <= 1200)
        assertTrue("Full report must stay complete for clipboard copy", result.fullMarkdownReport.contains(longUnicodeBody.trim()))
        // Parsed body must decode cleanly with zero broken escape sequences
        val decodedBody = Uri.parse(result.url).getQueryParameter("body")
        assertNotNull(decodedBody)
        assertTrue(decodedBody!!.contains("copied to clipboard"))
    }

    @Test
    fun test3_intentBuilders_useActionViewForGitHubAndAttachScreenshotUriForShare() {
        val urlIntent = FeedbackHelper.buildOpenUrlIntent(FeedbackHelper.GITHUB_REPO_URL)
        assertEquals(Intent.ACTION_VIEW, urlIntent.action)
        assertEquals(FeedbackHelper.GITHUB_REPO_URL, urlIntent.dataString)
        assertTrue(urlIntent.categories.contains(Intent.CATEGORY_BROWSABLE))

        val textShareChooser = FeedbackHelper.buildShareFeedbackIntent(
            subject = "[Suggestion] Export filter",
            body = "Please add date export filter",
            screenshotUri = null
        )
        assertEquals(Intent.ACTION_CHOOSER, textShareChooser.action)
        @Suppress("DEPRECATION")
        val textTarget = textShareChooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(textTarget)
        assertEquals(Intent.ACTION_SEND, textTarget!!.action)
        assertEquals("text/plain", textTarget.type)

        val shotUri = Uri.parse("content://media/picker/0/photopicker/media/42")
        val imageShareChooser = FeedbackHelper.buildShareFeedbackIntent(
            subject = "[Bug] UI overlap",
            body = "Overlap on compact phone",
            screenshotUri = shotUri
        )
        assertTrue((imageShareChooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        @Suppress("DEPRECATION")
        val imgTarget = imageShareChooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        assertNotNull(imgTarget)
        assertEquals("image/*", imgTarget!!.type)
        @Suppress("DEPRECATION")
        assertEquals(shotUri, imgTarget.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertNotNull(imgTarget.clipData)
        assertEquals(shotUri, imgTarget.clipData!!.getItemAt(0).uri)
    }

    @Test
    fun test4_feedbackDialog_submitsPreFilledGitHubUrlCopiesAndShares() {
        val launchedUrls = mutableListOf<String>()
        val sharedCalls = mutableListOf<Triple<String, String, Uri?>>()
        val messages = mutableListOf<String>()
        var dismissed = false

        composeRule.setContent {
            TraiSmsTheme {
                FeedbackAndGitHubDialog(
                    isDefaultSmsApp = true,
                    onDismiss = { dismissed = true },
                    onShowMessage = { messages.add(it) },
                    diagnosticsOverride = sampleDiagnostics,
                    onLaunchUrl = { url ->
                        launchedUrls.add(url)
                        true
                    },
                    onShareFeedback = { subject, body, uri ->
                        sharedCalls.add(Triple(subject, body, uri))
                        true
                    }
                )
            }
        }

        // Safe diagnostics preview is visible by default (scroll inside dialog for compact viewports)
        composeRule.onNodeWithTag("feedback_diagnostics_preview").performScrollTo().assertIsDisplayed()

        // Switch to Bug Report, type title & details
        composeRule.onNodeWithTag("feedback_type_bug").performScrollTo().performClick()
        composeRule.onNodeWithTag("feedback_title_input").performScrollTo().performTextInput("Badge count mismatch")
        composeRule.onNodeWithTag("feedback_description_input").performScrollTo().performTextInput("Unread badge stayed at 1")

        // Copy report puts formatted text on Clipboard
        composeRule.onNodeWithTag("feedback_copy_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val cm = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSystemService(ClipboardManager::class.java)
        val copied = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertTrue(copied.contains("[Bug] Badge count mismatch"))
        assertTrue(copied.contains("Unread badge stayed at 1"))
        assertTrue(copied.contains("MySms v1.0.71 (build 72)"))

        // Open GitHub Repo button launches repo URL directly
        composeRule.onNodeWithTag("feedback_open_repo_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(FeedbackHelper.GITHUB_REPO_URL, launchedUrls.lastOrNull())

        // Uncheck diagnostics -> preview hides and is omitted from GitHub URL
        composeRule.onNodeWithTag("feedback_include_diagnostics_checkbox").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("feedback_diagnostics_preview").fetchSemanticsNodes().isEmpty())

        // Submit on GitHub launches pre-filled issue URL without diagnostics and dismisses
        composeRule.onNodeWithTag("feedback_submit_github_button").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
        val issueUrl = launchedUrls.last()
        assertTrue(issueUrl.startsWith(FeedbackHelper.GITHUB_ISSUES_NEW_URL))
        val parsed = Uri.parse(issueUrl)
        assertEquals("bug", parsed.getQueryParameter("labels"))
        assertEquals("[Bug] Badge count mismatch", parsed.getQueryParameter("title"))
        val bodyParam = parsed.getQueryParameter("body").orEmpty()
        assertTrue(bodyParam.contains("Unread badge stayed at 1"))
        assertFalse(bodyParam.contains("Environment (Safe Diagnostics)"))
        assertTrue(sharedCalls.isEmpty())
    }

    @Test
    fun test5_inboxOverflowMenuAndSettingsAboutCard_exposeFeedbackAndGitHub() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val helper = SystemSmsHelper(context)

        // Part A: Inbox ⋮ overflow menu opens Feedback & GitHub dialog
        composeRule.setContent {
            TraiSmsTheme {
                MessagesScreen(
                    selectedCategory = SmsCategory.PERSONAL,
                    threads = emptyList(),
                    categoryCounts = emptyMap(),
                    totalMessageCount = 0,
                    searchQuery = "",
                    leftSwipeAction = LeftSwipeAction.ARCHIVE,
                    syncProgress = SyncProgressState(),
                    isDefaultSmsApp = true,
                    showSetupBanner = false,
                    showEmulatorDemoBanner = false,
                    systemSmsHelper = helper,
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
                    onSeedDemoInbox = {}
                )
            }
        }

        composeRule.onNodeWithTag("inbox_overflow_menu_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_send_feedback").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("feedback_github_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("feedback_cancel_button").performClick()
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("feedback_github_dialog").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun test6_settingsAboutCard_showsGitHubRepoAndFeedbackButtonsAndOpensDialog() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val helper = SystemSmsHelper(context)

        composeRule.setContent {
            TraiSmsTheme {
                SettingsScreen(
                    settings = AppSettings(),
                    isDefaultSmsApp = true,
                    detectedRegionLabel = "India (IN)",
                    totalMessageCount = 5,
                    systemSmsHelper = helper,
                    onRefreshRoleStatus = {},
                    onUpdatePromoAutoDelete = {},
                    onUpdateLeftSwipeAction = {},
                    onUpdateUnarchiveOnNewSms = {},
                    onUpdateRegionOverride = {},
                    onUpdateBackupSchedule = { _, _ -> },
                    onNavigateToBackupTab = {},
                    onToggleAppLock = {},
                    onRerunCategorization = {},
                    onDeleteAllMessagesInApp = {}
                )
            }
        }

        composeRule.onNode(hasTestTag("settings_open_github_repo_button")).performScrollTo().assertIsDisplayed()
        composeRule.onNode(hasTestTag("settings_send_feedback_button")).performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("feedback_github_dialog").assertIsDisplayed()
    }
}

package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import com.example.data.crypto.AppSettings
import com.example.data.crypto.AppThemeMode
import com.example.data.sms.SystemSmsHelper
import com.example.domain.SafeDeviceDiagnostics
import com.example.ui.common.FeedbackAndGitHubDialog
import com.example.ui.common.ScreenshotRedactorDialog
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.TraiSmsTheme
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Native Skia Roborazzi visual verification & visual stress-test suite for
 * Feedback & GitHub, the built-in Screenshot Redactor, and Settings → About MySms.
 *
 * Exercises standard phones (411x914dp), Pixel-like large font (384x854dp @ 1.35x),
 * and extreme compact short screens (360x640dp @ 1.3x) across Light and Dark themes,
 * asserting zero clipping of pinned header/footer controls in addition to golden PNGs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class FeedbackAndRedactorVisualStressTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.02f)
    )

    private val sampleDiagnostics = SafeDeviceDiagnostics(
        appVersionName = "1.0.74",
        appVersionCode = 75,
        androidRelease = "17",
        sdkInt = 37,
        deviceModel = "Google Pixel 7",
        isDefaultSmsApp = true
    )

    private fun screenshotPath(fileName: String): String {
        val cwd = File(System.getProperty("user.dir") ?: ".")
        val moduleDir = if (File(cwd, "src/test").isDirectory) cwd else File(cwd, "app")
        val target = File(moduleDir, "src/test/screenshots/$fileName")
        target.parentFile?.mkdirs()
        return target.path
    }

    private fun assertDialogHeaderAndFooterFitWithinViewport(maxViewportHeightDp: Float) {
        val dialogBounds = composeRule.onNodeWithTag("feedback_github_dialog").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("feedback_cancel_button").getUnclippedBoundsInRoot()
        val submitBounds = composeRule.onNodeWithTag("feedback_submit_github_button").getUnclippedBoundsInRoot()
        val bugChipBounds = composeRule.onNodeWithTag("feedback_type_bug").getUnclippedBoundsInRoot()

        assertTrue(
            "Dialog top (${dialogBounds.top}) must not clip above viewport",
            dialogBounds.top.value >= 0f
        )
        assertTrue(
            "Dialog bottom (${dialogBounds.bottom}) must stay within ${maxViewportHeightDp}dp viewport",
            dialogBounds.bottom.value <= maxViewportHeightDp
        )
        assertTrue(
            "Close button bottom (${closeBounds.bottom}) must fit inside dialog (${dialogBounds.bottom})",
            closeBounds.bottom.value <= dialogBounds.bottom.value + 1f
        )
        assertTrue(
            "Submit button bottom (${submitBounds.bottom}) must fit inside dialog (${dialogBounds.bottom})",
            submitBounds.bottom.value <= dialogBounds.bottom.value + 1f
        )
        assertTrue(
            "Category Bug chip top (${bugChipBounds.top}) must be visible below dialog top (${dialogBounds.top})",
            bugChipBounds.top.value >= dialogBounds.top.value
        )
        composeRule.onNodeWithTag("feedback_cancel_button").assertIsDisplayed()
        composeRule.onNodeWithTag("feedback_submit_github_button").assertIsDisplayed()
        composeRule.onNodeWithTag("feedback_type_bug").assertIsDisplayed()
    }

    private fun createMockSmsScreenshotBitmap(): Bitmap {
        val bmp = Bitmap.createBitmap(480, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.rgb(245, 247, 250))
        val headerPaint = Paint().apply { color = Color.rgb(25, 45, 78) }
        canvas.drawRect(0f, 0f, 480f, 96f, headerPaint)
        val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(24f, 130f, 420f, 300f, 24f, 24f, bubblePaint)
        canvas.drawRoundRect(24f, 330f, 440f, 490f, 24f, 24f, bubblePaint)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(30, 35, 45)
            textSize = 26f
        }
        canvas.drawText("HDFC Bank Alert", 44f, 180f, textPaint)
        canvas.drawText("OTP: 849201 for Acct XX2001", 44f, 230f, textPaint)
        canvas.drawText("Phone: +91 98765 43210", 44f, 390f, textPaint)
        canvas.drawText("Balance: Rs. 75,000.00", 44f, 440f, textPaint)
        return bmp
    }

    @Test
    fun capture01_feedbackDialog_standardPhoneLight() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FeedbackAndGitHubDialog(
                            isDefaultSmsApp = true,
                            onDismiss = {},
                            onShowMessage = {},
                            diagnosticsOverride = sampleDiagnostics
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertDialogHeaderAndFooterFitWithinViewport(maxViewportHeightDp = 914f)
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "feedback_dialog_standard_light", found)
            org.junit.Assert.assertTrue("Layout defects in feedback_dialog_standard_light:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = screenshotPath("feedback_dialog_standard_light.png"),
            roborazziOptions = roborazziOptions
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w384dp-h854dp-xxhdpi", fontScale = 1.35f)
    fun capture02_feedbackDialog_pixelLargeFont135Light() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FeedbackAndGitHubDialog(
                        isDefaultSmsApp = true,
                        onDismiss = {},
                        onShowMessage = {},
                        diagnosticsOverride = sampleDiagnostics
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertDialogHeaderAndFooterFitWithinViewport(maxViewportHeightDp = 854f)
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "feedback_dialog_pixel_large_font_1_35_light", found)
            org.junit.Assert.assertTrue("Layout defects in feedback_dialog_pixel_large_font_1_35_light:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = screenshotPath("feedback_dialog_pixel_large_font_1_35_light.png"),
            roborazziOptions = roborazziOptions
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun capture03_feedbackDialog_compactShortScreenLargeFontDark() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FeedbackAndGitHubDialog(
                        isDefaultSmsApp = true,
                        onDismiss = {},
                        onShowMessage = {},
                        diagnosticsOverride = sampleDiagnostics
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertDialogHeaderAndFooterFitWithinViewport(maxViewportHeightDp = 640f)
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "feedback_dialog_compact_360x640_font_1_3_dark", found)
            org.junit.Assert.assertTrue("Layout defects in feedback_dialog_compact_360x640_font_1_3_dark:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = screenshotPath("feedback_dialog_compact_360x640_font_1_3_dark.png"),
            roborazziOptions = roborazziOptions
        )
    }

    @Test
    fun capture04_feedbackDialog_attachedScreenshotLight() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.2f)
            ) {
                TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        FeedbackAndGitHubDialog(
                            isDefaultSmsApp = true,
                            onDismiss = {},
                            onShowMessage = {},
                            diagnosticsOverride = sampleDiagnostics,
                            initialScreenshotUriOverride = Uri.parse("content://media/picker/0/Screenshot_20261210_1031.png"),
                            redactorBitmapOverride = createMockSmsScreenshotBitmap()
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertDialogHeaderAndFooterFitWithinViewport(maxViewportHeightDp = 914f)
        composeRule.onNodeWithTag("feedback_redact_screenshot_button").performScrollTo().assertIsDisplayed()
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "feedback_dialog_attached_screenshot_light", found)
            org.junit.Assert.assertTrue("Layout defects in feedback_dialog_attached_screenshot_light:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = screenshotPath("feedback_dialog_attached_screenshot_light.png"),
            roborazziOptions = roborazziOptions
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun capture05_screenshotRedactor_compactLargeFont() {
        val mockShot = createMockSmsScreenshotBitmap()
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.DARK) {
                ScreenshotRedactorDialog(
                    sourceUri = Uri.parse("content://media/picker/0/mock_sms.png"),
                    onDismiss = {},
                    onRedactionApplied = { _, _ -> },
                    onShowMessage = {},
                    initialBitmapOverride = mockShot
                )
            }
        }
        composeRule.waitForIdle()
        // Draw two blackout boxes over the OTP and Phone rows
        composeRule.onNodeWithTag("redactor_canvas").performTouchInput {
            swipe(
                start = Offset(width * 0.15f, height * 0.25f),
                end = Offset(width * 0.85f, height * 0.34f)
            )
            swipe(
                start = Offset(width * 0.15f, height * 0.45f),
                end = Offset(width * 0.85f, height * 0.56f)
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("redactor_save_photos_button").assertIsDisplayed()
        composeRule.onNodeWithTag("redactor_apply_button").assertIsDisplayed()
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "screenshot_redactor_compact_large_font", found)
            org.junit.Assert.assertTrue("Layout defects in screenshot_redactor_compact_large_font:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = screenshotPath("screenshot_redactor_compact_large_font.png"),
            roborazziOptions = roborazziOptions
        )
    }

    @Test
    fun capture06_settingsAboutCard_feedbackAndGitHubButtons() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val helper = SystemSmsHelper(context)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.2f)
            ) {
                TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                    SettingsScreen(
                        settings = AppSettings(),
                        isDefaultSmsApp = true,
                        detectedRegionLabel = "India (IN)",
                        totalMessageCount = 42,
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
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_open_github_repo_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_send_feedback_button").performScrollTo().assertIsDisplayed()
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "settings_about_card_feedback_light", found)
            org.junit.Assert.assertTrue("Layout defects in settings_about_card_feedback_light:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onRoot().captureRoboImage(
            filePath = screenshotPath("settings_about_card_feedback_light.png"),
            roborazziOptions = roborazziOptions
        )
    }

    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.5f)
    fun capture07_feedbackDialog_extremeFontScale150ShortScreenLight() {
        composeRule.setContent {
            TraiSmsTheme(themeMode = AppThemeMode.LIGHT) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FeedbackAndGitHubDialog(
                        isDefaultSmsApp = true,
                        onDismiss = {},
                        onShowMessage = {},
                        diagnosticsOverride = sampleDiagnostics
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertDialogHeaderAndFooterFitWithinViewport(maxViewportHeightDp = 640f)
        UiLayoutAudit.collect(composeRule).let { found ->
            UiLayoutAudit.report("feedback_goldens", "feedback_dialog_extreme_360x640_font_1_5_light", found)
            org.junit.Assert.assertTrue("Layout defects in feedback_dialog_extreme_360x640_font_1_5_light:\n" + found.joinToString("\n"), found.isEmpty())
        }
        composeRule.onNode(isDialog()).captureRoboImage(
            filePath = screenshotPath("feedback_dialog_extreme_360x640_font_1_5_light.png"),
            roborazziOptions = roborazziOptions
        )
    }
}

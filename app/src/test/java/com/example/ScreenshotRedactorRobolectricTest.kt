package com.example

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import com.example.domain.FeedbackHelper
import com.example.domain.NormalizedRedactionRect
import com.example.domain.SafeDeviceDiagnostics
import com.example.domain.ScreenshotRedactorEngine
import com.example.ui.common.FeedbackAndGitHubDialog
import com.example.ui.common.ScreenshotRedactorDialog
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
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi")
class ScreenshotRedactorRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleDiagnostics = SafeDeviceDiagnostics(
        appVersionName = "1.0.72",
        appVersionCode = 73,
        androidRelease = "16",
        sdkInt = 36,
        deviceModel = "Google Pixel 9",
        isDefaultSmsApp = true
    )

    @Test
    fun test1_normalizedRectAndSampleSize_clampOrderAndRejectTinyTaps() {
        val reversed = NormalizedRedactionRect(left = 0.8f, top = 0.9f, right = -0.2f, bottom = 0.2f).normalized()
        assertEquals(0f, reversed.left, 0.0001f)
        assertEquals(0.2f, reversed.top, 0.0001f)
        assertEquals(0.8f, reversed.right, 0.0001f)
        assertEquals(0.9f, reversed.bottom, 0.0001f)
        assertTrue(reversed.isMeaningful())

        val tinyTap = NormalizedRedactionRect(0.5f, 0.5f, 0.502f, 0.502f)
        assertFalse(tinyTap.isMeaningful())

        assertEquals(1, ScreenshotRedactorEngine.computeInSampleSize(1080, 1920, 2048))
        assertEquals(2, ScreenshotRedactorEngine.computeInSampleSize(4096, 3072, 2048))
        assertEquals(4, ScreenshotRedactorEngine.computeInSampleSize(8192, 6144, 2048))
    }

    @Test
    fun test2_renderRedactedBitmap_paintsIrreversibleBlackoutWithoutMutatingSource() {
        val source = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        source.eraseColor(Color.WHITE)

        val redacted = ScreenshotRedactorEngine.renderRedactedBitmap(
            source = source,
            rects = listOf(NormalizedRedactionRect(0.2f, 0.2f, 0.6f, 0.6f))
        )

        // Center of blackout box must be solid opaque black
        assertEquals(Color.BLACK, redacted.getPixel(40, 40))
        // Corner outside blackout box must remain untouched white
        assertEquals(Color.WHITE, redacted.getPixel(5, 5))
        // Original source bitmap must NEVER be mutated
        assertEquals(Color.WHITE, source.getPixel(40, 40))

        // Saving to FileProvider exports cache produces a valid content:// URI
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val cachedUri = ScreenshotRedactorEngine.saveRedactedPngToCache(context, redacted, nowMillis = 123456789L)
        assertNotNull(cachedUri)
        assertEquals("content", cachedUri!!.scheme)
        assertTrue(cachedUri.authority!!.endsWith(".mmsfileprovider"))
    }

    @Test
    fun test3_redactorDialog_dragUndoClearAndSaveToPhotos() {
        val source = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        var appliedCacheUri: Uri? = null
        var appliedSavedToPhotos = false
        var lastSavedBitmap: Bitmap? = null

        composeRule.setContent {
            TraiSmsTheme {
                ScreenshotRedactorDialog(
                    sourceUri = Uri.parse("content://media/picker/0/sample.png"),
                    onDismiss = {},
                    onRedactionApplied = { uri, saved ->
                        appliedCacheUri = uri
                        appliedSavedToPhotos = saved
                    },
                    onShowMessage = {},
                    initialBitmapOverride = source,
                    onSaveToCacheOverride = { bmp ->
                        lastSavedBitmap = bmp
                        Uri.parse("content://com.traisms.app.mmsfileprovider/exports_cache/redacted_1.png")
                    },
                    onSaveToGalleryOverride = {
                        Uri.parse("content://media/external/images/media/99")
                    }
                )
            }
        }

        composeRule.onNodeWithTag("screenshot_redactor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("redactor_count_text").assertTextContains("Drag on the screenshot", substring = true)

        // Draw one blackout box via drag gesture
        composeRule.onNodeWithTag("redactor_canvas").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(width * 0.2f, height * 0.2f),
                end = androidx.compose.ui.geometry.Offset(width * 0.7f, height * 0.7f)
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("redactor_count_text").assertTextContains("1 area blacked out", substring = true)

        // Undo removes the blackout box
        composeRule.onNodeWithTag("redactor_undo_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("redactor_count_text").assertTextContains("Drag on the screenshot", substring = true)

        // Draw two blackout boxes, clear removes both, then draw one and Save to Photos
        composeRule.onNodeWithTag("redactor_canvas").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(width * 0.15f, height * 0.15f),
                end = androidx.compose.ui.geometry.Offset(width * 0.5f, height * 0.5f)
            )
        }
        composeRule.onNodeWithTag("redactor_canvas").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(width * 0.55f, height * 0.55f),
                end = androidx.compose.ui.geometry.Offset(width * 0.85f, height * 0.85f)
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("redactor_count_text").assertTextContains("2 areas blacked out", substring = true)

        composeRule.onNodeWithTag("redactor_clear_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("redactor_count_text").assertTextContains("Drag on the screenshot", substring = true)

        composeRule.onNodeWithTag("redactor_canvas").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(width * 0.25f, height * 0.25f),
                end = androidx.compose.ui.geometry.Offset(width * 0.75f, height * 0.75f)
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("redactor_save_photos_button").performClick()
        // The redacted bitmap is written on Dispatchers.IO, which waitForIdle() does not track: under a loaded
        // full-suite run the result arrived after the assertion. Wait for the callback instead.
        composeRule.waitUntil(15_000) { appliedCacheUri != null }

        assertNotNull(appliedCacheUri)
        assertTrue(appliedSavedToPhotos)
        assertNotNull(lastSavedBitmap)
        assertEquals(Color.BLACK, lastSavedBitmap!!.getPixel(100, 100))
    }

    @Test
    fun test4_githubIssuesFlowWithAttachedScreenshot_promptsToRedactThenLaunchesGitHub() {
        val sampleBitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val launchedUrls = mutableListOf<String>()
        val messages = mutableListOf<String>()
        var savedGalleryCount = 0

        composeRule.setContent {
            TraiSmsTheme {
                FeedbackAndGitHubDialog(
                    isDefaultSmsApp = true,
                    onDismiss = {},
                    onShowMessage = { messages.add(it) },
                    diagnosticsOverride = sampleDiagnostics,
                    initialScreenshotUriOverride = Uri.parse("content://media/picker/0/raw_shot.png"),
                    redactorBitmapOverride = sampleBitmap,
                    onSaveRedactedToCacheOverride = {
                        Uri.parse("content://com.traisms.app.mmsfileprovider/exports_cache/redacted_2.png")
                    },
                    onSaveRedactedToGalleryOverride = {
                        savedGalleryCount++
                        Uri.parse("content://media/external/images/media/101")
                    },
                    onLaunchUrl = { url ->
                        launchedUrls.add(url)
                        true
                    }
                )
            }
        }

        // Attached screenshot shows "Not redacted yet" and "Redact Sensitive Info" button
        composeRule.onNodeWithTag("feedback_redact_screenshot_button").performScrollTo().assertIsDisplayed()

        // Tapping "Submit on GitHub" while screenshot is unredacted shows safety prompt first
        composeRule.onNodeWithTag("feedback_submit_github_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Must not open GitHub yet before user chooses on unredacted warning", launchedUrls.isEmpty())
        composeRule.onNodeWithTag("feedback_unredacted_warning_dialog").assertIsDisplayed()

        // Tapping "Redact Screenshot" in the warning opens the redactor
        composeRule.onNodeWithTag("feedback_warning_redact_first_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screenshot_redactor_dialog").assertIsDisplayed()

        // Drag a blackout box and tap Apply (does not save to gallery yet)
        composeRule.onNodeWithTag("redactor_canvas").performTouchInput {
            swipe(
                start = androidx.compose.ui.geometry.Offset(width * 0.2f, height * 0.2f),
                end = androidx.compose.ui.geometry.Offset(width * 0.8f, height * 0.8f)
            )
        }
        composeRule.onNodeWithTag("redactor_apply_button").performClick()
        // Apply renders the redacted bitmap off the main thread before the dialog closes: wait for it under load.
        composeRule.waitUntil(15_000) {
            composeRule.onAllNodesWithTag("screenshot_redactor_dialog").fetchSemanticsNodes().isEmpty()
        }

        // Now tapping "Submit on GitHub" auto-saves the redacted copy to Photos/MySms and opens GitHub directly
        composeRule.onNodeWithTag("feedback_submit_github_button").performClick()
        composeRule.waitUntil(15_000) { launchedUrls.isNotEmpty() }
        composeRule.waitForIdle()
        assertEquals(1, savedGalleryCount)
        assertEquals(1, launchedUrls.size)
        assertTrue(launchedUrls.first().startsWith(FeedbackHelper.GITHUB_ISSUES_NEW_URL))
        assertTrue(messages.any { it.contains("Photos/MySms") })
    }
}

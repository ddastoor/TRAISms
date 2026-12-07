package com.example

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.VectorDrawable
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppLauncherIconRobolectricTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `packageManager exposes valid icon and roundIcon and all launcher drawables inflate cleanly`() {
        val appInfo: ApplicationInfo = context.packageManager.getApplicationInfo(context.packageName, 0)

        assertTrue("Expected non-zero ApplicationInfo.icon", appInfo.icon != 0)
        assertTrue(
            "Expected ApplicationInfo.icon to reference ic_launcher or ic_launcher_round",
            appInfo.icon in setOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)
        )

        val iconRes = ReflectionHelpers.getField<Int>(appInfo, "iconRes")
        val roundIconRes = ReflectionHelpers.getField<Int>(appInfo, "roundIconRes")
        assertEquals(R.mipmap.ic_launcher, iconRes)
        assertEquals(R.mipmap.ic_launcher_round, roundIconRes)

        val allResourceIds = listOf(
            R.mipmap.ic_launcher,
            R.mipmap.ic_launcher_round,
            R.drawable.ic_launcher_background,
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_monochrome,
            R.drawable.ic_stat_traisms
        )

        for (resId in allResourceIds) {
            val viaContext = context.getDrawable(resId)
            val viaCompat = ContextCompat.getDrawable(context, resId)
            val viaResources = context.resources.getDrawable(resId, context.theme)
            assertNotNull("context.getDrawable failed for $resId", viaContext)
            assertNotNull("ContextCompat.getDrawable failed for $resId", viaCompat)
            assertNotNull("resources.getDrawable failed for $resId", viaResources)
        }

        val vectorIds = listOf(
            R.drawable.ic_launcher_background,
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_launcher_monochrome,
            R.drawable.ic_stat_traisms
        )
        for (vectorId in vectorIds) {
            val drawable = context.getDrawable(vectorId)
            assertTrue("Expected VectorDrawable for $vectorId", drawable is VectorDrawable)
            val vector = drawable as VectorDrawable
            assertTrue("Expected positive intrinsicWidth for $vectorId", vector.intrinsicWidth > 0)
            assertTrue("Expected positive intrinsicHeight for $vectorId", vector.intrinsicHeight > 0)
        }
    }

    @Test
    fun `ic_launcher and ic_launcher_round resolve as AdaptiveIconDrawable with background foreground and monochrome layers on API 34`() {
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, 0)
        val launcherDrawables = listOf(
            "ic_launcher" to context.getDrawable(R.mipmap.ic_launcher),
            "ic_launcher_round" to context.getDrawable(R.mipmap.ic_launcher_round),
            "applicationInfo.loadIcon" to appInfo.loadIcon(context.packageManager),
            "packageManager.getDrawable(ic_launcher)" to context.packageManager.getDrawable(context.packageName, R.mipmap.ic_launcher, appInfo),
            "packageManager.getDrawable(ic_launcher_round)" to context.packageManager.getDrawable(context.packageName, R.mipmap.ic_launcher_round, appInfo)
        )

        for ((label, drawable) in launcherDrawables) {
            assertTrue("Expected AdaptiveIconDrawable for $label", drawable is AdaptiveIconDrawable)
            val adaptive = drawable as AdaptiveIconDrawable
            adaptive.setBounds(0, 0, 192, 192)

            assertNotNull("Expected non-null background layer for $label", adaptive.background)
            assertTrue("Expected VectorDrawable background for $label", adaptive.background is VectorDrawable)

            assertNotNull("Expected non-null foreground layer for $label", adaptive.foreground)
            assertTrue("Expected VectorDrawable foreground for $label", adaptive.foreground is VectorDrawable)

            assertNotNull("Expected non-null monochrome layer for $label", adaptive.monochrome)
            assertTrue("Expected VectorDrawable monochrome for $label", adaptive.monochrome is VectorDrawable)

            assertNotNull("Expected non-null iconMask for $label", adaptive.iconMask)
            assertFalse("Expected non-empty iconMask for $label", adaptive.iconMask.isEmpty)
        }
    }

    @Test
    fun `ic_launcher ic_launcher_round and monochrome layer render onto 192x192 Bitmap Canvas with expected Arctic Glass pixels`() {
        for (resId in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val adaptive = context.getDrawable(resId) as AdaptiveIconDrawable
            val bitmap = renderToBitmap(adaptive, 192)
            val pixels = IntArray(192 * 192)
            bitmap.getPixels(pixels, 0, 192, 0, 0, 192, 192)

            var opaqueCount = 0
            var bgCount = 0
            var whiteCount = 0
            var amberCount = 0

            var topLeftBgRedSum = 0L
            var topLeftBgGreenSum = 0L
            var topLeftBgCount = 0
            var bottomRightBgRedSum = 0L
            var bottomRightBgGreenSum = 0L
            var bottomRightBgCount = 0

            for (y in 0 until 192) {
                for (x in 0 until 192) {
                    val p = pixels[y * 192 + x]
                    val a = Color.alpha(p)
                    val r = Color.red(p)
                    val g = Color.green(p)
                    val b = Color.blue(p)

                    if (a >= 240) {
                        opaqueCount++

                        // Sky (#0EA5E9) -> Indigo (#4338CA) diagonal background pixels
                        if (r in 10..95 && g in 45..180 && b in 185..245 && b > r + 100) {
                            bgCount++
                            if (x + y < 140) {
                                topLeftBgRedSum += r
                                topLeftBgGreenSum += g
                                topLeftBgCount++
                            } else if (x + y > 245) {
                                bottomRightBgRedSum += r
                                bottomRightBgGreenSum += g
                                bottomRightBgCount++
                            }
                        }

                        if (r >= 245 && g >= 245 && b >= 245) {
                            whiteCount++
                        }

                        if (r >= 220 && g in 140..185 && b <= 45) {
                            amberCount++
                        }
                    }
                }
            }

            assertTrue("Expected >= 10000 opaque pixels for $resId, got $opaqueCount", opaqueCount >= 10_000)
            assertTrue("Expected >= 1000 Sky/Indigo background pixels for $resId, got $bgCount", bgCount >= 1_000)
            assertTrue("Expected top-left background pixels for gradient check ($resId)", topLeftBgCount > 0)
            assertTrue("Expected bottom-right background pixels for gradient check ($resId)", bottomRightBgCount > 0)

            val topLeftAvgGreen = topLeftBgGreenSum.toDouble() / topLeftBgCount
            val bottomRightAvgGreen = bottomRightBgGreenSum.toDouble() / bottomRightBgCount
            val topLeftAvgRed = topLeftBgRedSum.toDouble() / topLeftBgCount
            val bottomRightAvgRed = bottomRightBgRedSum.toDouble() / bottomRightBgCount

            assertTrue(
                "Expected diagonal gradient green shift from sky top-left ($topLeftAvgGreen) to indigo bottom-right ($bottomRightAvgGreen)",
                topLeftAvgGreen > bottomRightAvgGreen + 35.0
            )
            assertTrue(
                "Expected diagonal gradient red increase from sky top-left ($topLeftAvgRed) to indigo bottom-right ($bottomRightAvgRed)",
                bottomRightAvgRed > topLeftAvgRed + 15.0
            )

            assertTrue("Expected >= 500 white bubble pixels for $resId, got $whiteCount", whiteCount >= 500)
            assertTrue("Expected >= 40 amber accent dot pixels for $resId, got $amberCount", amberCount >= 40)

            // Sample front white bubble interior: adaptive dp=(45, 38) -> px=(72, 53)
            val cardSample = bitmap.getPixel(72, 53)
            assertTrue("Expected opaque white at front bubble (72, 53)", Color.alpha(cardSample) >= 240)
            assertTrue("Expected white R at (72, 53)", Color.red(cardSample) >= 245)
            assertTrue("Expected white G at (72, 53)", Color.green(cardSample) >= 245)
            assertTrue("Expected white B at (72, 53)", Color.blue(cardSample) >= 245)

            // Sample cobalt primary bar (#1D4ED8): adaptive dp=(45, 43.7) -> px=(72, 68)
            val headerSample = bitmap.getPixel(72, 68)
            assertTrue("Expected opaque cobalt bar at (72, 68)", Color.alpha(headerSample) >= 240)
            assertTrue(
                "Expected #1D4ED8-like RGB at (72, 68), got (${Color.red(headerSample)}, ${Color.green(headerSample)}, ${Color.blue(headerSample)})",
                Color.red(headerSample) <= 60 && Color.green(headerSample) in 55..110 && Color.blue(headerSample) >= 185
            )

            // Sample sky secondary bar (#38BDF8): adaptive dp=(42, 50.1) -> px=(64, 85)
            val subtitleSample = bitmap.getPixel(64, 85)
            assertTrue("Expected opaque sky bar at (64, 85)", Color.alpha(subtitleSample) >= 240)
            assertTrue(
                "Expected #38BDF8-like RGB at (64, 85), got (${Color.red(subtitleSample)}, ${Color.green(subtitleSample)}, ${Color.blue(subtitleSample)})",
                Color.red(subtitleSample) in 35..95 && Color.green(subtitleSample) in 165..220 && Color.blue(subtitleSample) >= 220
            )
        }

        // Render standalone monochrome VectorDrawable (108dp -> 192px)
        val monochromeDrawable = context.getDrawable(R.drawable.ic_launcher_monochrome)!!
        val monoBitmap = renderToBitmap(monochromeDrawable, 192)
        val monoPixels = IntArray(192 * 192)
        monoBitmap.getPixels(monoPixels, 0, 192, 0, 0, 192, 192)

        var monoWhiteCount = 0
        for (p in monoPixels) {
            val a = Color.alpha(p)
            if (a > 0) {
                val r = Color.red(p)
                val g = Color.green(p)
                val b = Color.blue(p)
                assertTrue(
                    "Monochrome drawable must only emit #FFFFFF pixels when non-transparent, got ($r, $g, $b, $a)",
                    r >= 245 && g >= 245 && b >= 245
                )
                if (a >= 240) {
                    monoWhiteCount++
                }
            }
        }
        assertTrue("Expected >= 500 opaque white pixels in monochrome icon, got $monoWhiteCount", monoWhiteCount >= 500)

        // Verify evenOdd cutouts in standalone 108dp -> 192px coordinates
        assertEquals("Primary bar cutout at (80, 78) should be transparent", 0, Color.alpha(monoBitmap.getPixel(80, 78)))
        assertEquals("Secondary bar cutout at (70, 89) should be transparent", 0, Color.alpha(monoBitmap.getPixel(70, 89)))
        assertTrue(
            "Amber dot cutout at (108, 83) should expose translucent back bubble rather than opaque front bubble",
            Color.alpha(monoBitmap.getPixel(108, 83)) in 100..180
        )
        assertTrue("Front bubble body at (80, 68) should be opaque white", Color.alpha(monoBitmap.getPixel(80, 68)) >= 240)
        assertTrue("Back bubble body at (110, 114) should be translucent white", Color.alpha(monoBitmap.getPixel(110, 114)) in 100..180)
    }

    private fun renderToBitmap(drawable: Drawable, size: Int = 192): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bitmap
    }
}

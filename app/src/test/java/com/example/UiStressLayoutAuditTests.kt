package com.example

import org.robolectric.annotation.Config

/**
 * Re-runs all 43 screenshot scenarios on a narrow phone at 2x font size (Android's largest setting) and audits the
 * layout for clipped text, cut-off elements and missing scrolling (see [UiLayoutAudit]). No goldens are compared.
 * Scenarios with their own @Config size keep it but still get the 2x font.
 */
@Config(sdk = [34], qualifiers = "w320dp-h568dp-xhdpi")
class UiStressNarrowPhoneLargeFontAuditTest : VisualRegressionScreenshotTest() {
    override val stressProfile = UiStressProfile(name = "narrow_320x568_font2x", fontScale = 2.0f)
}

/** Same scenarios in a short landscape window (phone on its side, keyboard-like height) at 1.3x font. */
@Config(sdk = [34], qualifiers = "w640dp-h360dp-land-xhdpi")
class UiStressLandscapeAuditTest : VisualRegressionScreenshotTest() {
    override val stressProfile = UiStressProfile(name = "landscape_640x360_font1_3x", fontScale = 1.3f)
}

package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.crypto.SmsFontSize

// Each weight maps to its own static font file. Earlier builds mapped the single Regular file to every weight, so
// Compose treated it as genuinely bold and never emboldened it: every "Bold" / "SemiBold" heading rendered Regular.
val PlusJakartaFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans_medium, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans_bold, FontWeight.Bold)
)

/** Monospace for codes only (OTPs, reference / tracking numbers), where 0/O and 1/l must be unmistakable. */
val JetBrainsMonoFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_semibold, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold)
)

// Material 3's own default: centre the glyphs in the line box so text sits optically centred in chips and pills.
private val CenteredLineHeight = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

/** Tabular (fixed-width) figures so amounts, times and counts line up in lists. */
private const val TABULAR_FIGURES = "tnum"

private fun jakarta(
    weight: FontWeight,
    size: TextUnit,
    lineHeight: TextUnit,
    tracking: TextUnit,
    tabularFigures: Boolean = false
): TextStyle = TextStyle(
    fontFamily = PlusJakartaFamily,
    fontWeight = weight,
    fontSize = size,
    lineHeight = lineHeight,
    letterSpacing = tracking,
    lineHeightStyle = CenteredLineHeight,
    fontFeatureSettings = if (tabularFigures) TABULAR_FIGURES else null
)

val TraiSmsTypography = Typography(
    // Display sizes: the Material time picker's clock digits and the date picker's headline use these.
    displayLarge = jakarta(FontWeight.Normal, 52.sp, 60.sp, (-1).sp, tabularFigures = true),
    displayMedium = jakarta(FontWeight.Normal, 42.sp, 50.sp, (-0.75).sp, tabularFigures = true),
    displaySmall = jakarta(FontWeight.Normal, 34.sp, 42.sp, (-0.5).sp, tabularFigures = true),
    headlineLarge = jakarta(FontWeight.Bold, 28.sp, 34.sp, (-0.5).sp),
    headlineMedium = jakarta(FontWeight.Bold, 22.sp, 28.sp, (-0.3).sp),
    // AlertDialog titles default to headlineSmall; without this ~18 dialogs fell back to 24sp Roboto.
    headlineSmall = jakarta(FontWeight.SemiBold, 20.sp, 26.sp, (-0.2).sp),
    titleLarge = jakarta(FontWeight.Bold, 19.sp, 25.sp, (-0.2).sp, tabularFigures = true),
    titleMedium = jakarta(FontWeight.SemiBold, 15.5.sp, 21.sp, (-0.1).sp, tabularFigures = true),
    titleSmall = jakarta(FontWeight.SemiBold, 13.5.sp, 18.sp, 0.1.sp, tabularFigures = true),
    // Reading text: Jakarta is already open-spaced, so body copy runs at neutral tracking for a tighter, calmer line.
    bodyLarge = jakarta(FontWeight.Normal, 15.sp, 22.sp, 0.sp),
    bodyMedium = jakarta(FontWeight.Normal, 14.sp, 20.sp, 0.sp),
    bodySmall = jakarta(FontWeight.Normal, 12.sp, 16.sp, 0.2.sp),
    labelLarge = jakarta(FontWeight.SemiBold, 13.5.sp, 18.sp, 0.1.sp, tabularFigures = true),
    labelMedium = jakarta(FontWeight.Medium, 12.sp, 16.sp, 0.2.sp, tabularFigures = true),
    // Timestamps, counts and badges: proportional Jakarta (it was monospace, which made every label read like code)
    // at 11sp, the Material minimum, instead of 10.5sp.
    labelSmall = jakarta(FontWeight.Medium, 11.sp, 15.sp, 0.2.sp, tabularFigures = true)
)

data class SmsTextStylePreferences(
    val fontSize: SmsFontSize = SmsFontSize.DEFAULT,
    val bold: Boolean = false
)

val LocalSmsTextPreferences = compositionLocalOf { SmsTextStylePreferences() }

fun smsMessageBodyStyle(
    base: TextStyle,
    size: SmsFontSize,
    bold: Boolean
): TextStyle {
    val (fontSp, lineSp) = when (size) {
        SmsFontSize.DEFAULT -> 15.sp to 22.sp
        SmsFontSize.LARGE -> 18.sp to 26.sp
        SmsFontSize.LARGER -> 21.sp to 30.sp
    }
    return base.copy(
        fontSize = fontSp,
        lineHeight = lineSp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal
    )
}

fun smsSnippetBodyStyle(
    base: TextStyle,
    size: SmsFontSize,
    bold: Boolean,
    hasUnread: Boolean
): TextStyle {
    val (fontSp, lineSp) = when (size) {
        SmsFontSize.DEFAULT -> 14.sp to 20.sp
        SmsFontSize.LARGE -> 16.5.sp to 23.sp
        SmsFontSize.LARGER -> 19.sp to 26.sp
    }
    return base.copy(
        fontSize = fontSp,
        lineHeight = lineSp,
        fontWeight = when {
            bold -> FontWeight.Bold
            hasUnread -> FontWeight.Medium
            else -> FontWeight.Normal
        }
    )
}

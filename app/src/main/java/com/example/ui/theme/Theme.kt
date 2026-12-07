package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.data.crypto.AppThemeMode
import com.example.data.crypto.SmsFontSize

val LocalIsDarkTheme = compositionLocalOf { false }
val LocalIsAmoledTheme = compositionLocalOf { false }

private val TraiSmsLightColorScheme = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = OnCobaltPrimary,
    primaryContainer = CobaltPrimaryContainer,
    onPrimaryContainer = OnCobaltPrimaryContainer,
    secondary = RoyalSecondary,
    onSecondary = OnRoyalSecondary,
    secondaryContainer = RoyalSecondaryContainer,
    onSecondaryContainer = OnRoyalSecondaryContainer,
    tertiary = EmeraldTertiary,
    onTertiary = OnEmeraldTertiary,
    tertiaryContainer = EmeraldTertiaryContainer,
    onTertiaryContainer = OnEmeraldTertiaryContainer,
    background = LightCanvasBackground,
    onBackground = InkOnSurface,
    surface = SlateSurface,
    onSurface = InkOnSurface,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = MutedOnSurfaceVariant,
    surfaceContainerLowest = PureWhiteBackground,
    surfaceContainerLow = SlateSurfaceContainerLow,
    surfaceContainer = SlateSurfaceContainer,
    surfaceContainerHigh = SlateSurfaceContainerHigh,
    surfaceContainerHighest = SubtleOutlineVariant,
    outline = CrispOutline,
    outlineVariant = SubtleOutlineVariant,
    error = ErrorCrimson,
    onError = OnErrorCrimson,
    errorContainer = ErrorContainerRose,
    onErrorContainer = OnErrorContainerRose
)

private val TraiSmsDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = OnDarkPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = OnDarkPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = OnDarkSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = OnDarkSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = OnDarkTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = OnDarkTertiaryContainer,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = DarkSurfaceContainerLowest,
    surfaceContainerLow = DarkSurfaceContainerLow,
    surfaceContainer = DarkSurfaceContainer,
    surfaceContainerHigh = DarkSurfaceContainerHigh,
    surfaceContainerHighest = DarkSurfaceContainerHighest,
    outline = DarkOutline,
    outlineVariant = DarkOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer
)

private val TraiSmsAmoledColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = OnDarkPrimary,
    primaryContainer = DarkPrimaryContainer,
    onPrimaryContainer = OnDarkPrimaryContainer,
    secondary = DarkSecondary,
    onSecondary = OnDarkSecondary,
    secondaryContainer = DarkSecondaryContainer,
    onSecondaryContainer = OnDarkSecondaryContainer,
    tertiary = DarkTertiary,
    onTertiary = OnDarkTertiary,
    tertiaryContainer = DarkTertiaryContainer,
    onTertiaryContainer = OnDarkTertiaryContainer,
    background = AmoledBlack,
    onBackground = DarkOnSurface,
    surface = AmoledBlack,
    onSurface = DarkOnSurface,
    surfaceVariant = AmoledSurfaceContainer,
    onSurfaceVariant = DarkOnSurfaceVariant,
    surfaceContainerLowest = AmoledBlack,
    surfaceContainerLow = AmoledSurfaceLow,
    surfaceContainer = AmoledSurfaceContainer,
    surfaceContainerHigh = AmoledSurfaceContainerHigh,
    surfaceContainerHighest = AmoledSurfaceContainerHighest,
    outline = AmoledOutline,
    outlineVariant = AmoledOutlineVariant,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = DarkErrorContainer,
    onErrorContainer = DarkOnErrorContainer
)

val TraiSmsShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun TraiSmsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    themeMode: AppThemeMode? = null,
    smsFontSize: SmsFontSize = SmsFontSize.DEFAULT,
    smsFontBold: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        null -> darkTheme
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK, AppThemeMode.AMOLED_BLACK -> true
        AppThemeMode.SYSTEM -> systemDark
    }
    val useAmoled = themeMode == AppThemeMode.AMOLED_BLACK
    val colorScheme = when {
        useAmoled -> TraiSmsAmoledColorScheme
        useDark -> TraiSmsDarkColorScheme
        else -> TraiSmsLightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !useDark
                insetsController.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    CompositionLocalProvider(
        LocalIsDarkTheme provides useDark,
        LocalIsAmoledTheme provides useAmoled,
        LocalSmsTextPreferences provides SmsTextStylePreferences(
            fontSize = smsFontSize,
            bold = smsFontBold
        )
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TraiSmsTypography,
            shapes = TraiSmsShapes,
            content = content
        )
    }
}

// Alias kept for compatibility with existing starter test references
@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    TraiSmsTheme(darkTheme = darkTheme, content = content)
}

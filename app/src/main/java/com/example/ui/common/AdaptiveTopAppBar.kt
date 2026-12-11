package com.example.ui.common

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Height for a top app bar whose title slot holds a title plus a one-line subtitle.
 *
 * Material's bar is a fixed 64dp: at large font sizes (Android allows up to 200%) the title was clipped and the
 * subtitle squeezed to nothing. This keeps 64dp at normal sizes and grows the bar just enough for both lines above
 * roughly 115%.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun twoLineTopAppBarHeight(): Dp {
    val typography = MaterialTheme.typography
    val textHeight = with(LocalDensity.current) {
        typography.titleLarge.lineHeight.toDp() + typography.labelSmall.lineHeight.toDp()
    }
    return maxOf(TopAppBarDefaults.TopAppBarExpandedHeight, textHeight + 16.dp)
}

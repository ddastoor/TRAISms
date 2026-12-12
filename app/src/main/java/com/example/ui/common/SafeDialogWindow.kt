package com.example.ui.common

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/*
 * Dialog windows that always fit on the screen.
 *
 * Never use `DialogProperties(usePlatformDefaultWidth = false)`: with it, Compose 1.7 measures a dialog against
 * `Configuration.screenHeightDp`, which on Android 15 and later (target SDK 35+) includes the status and navigation
 * bars. A tall dialog — and at a large font size most dialogs are tall — then gets a window as tall as the whole
 * display, so its bottom (usually the buttons) ends up under the gesture bar or past the edge of the screen.
 *
 * Keeping the platform's own measuring (`usePlatformDefaultWidth = true`) gives the dialog the real room between the
 * system bars and above the keyboard, as Material's AlertDialog relies on. The platform would also cap the width at
 * its preferred dialog width (about 320dp), which is cramped at large font sizes, so [SizeDialogWindow] sets the
 * window width itself.
 */

/** Gap between a full-width dialog and each side of the screen. */
val DialogScreenMargin: Dp = 20.dp

/** Widest a full-width dialog gets (Material's maximum dialog width), so tablets and landscape stay readable. */
val DialogMaxWidth: Dp = 560.dp

/** How much of the screen a dialog window takes. */
enum class DialogWindowSize {
    /** Screen width minus [DialogScreenMargin] on each side, at most [DialogMaxWidth]; as tall as its content. */
    FullWidth,

    /** All the room between the system bars (and above the keyboard). */
    FullScreen
}

/** Dialog properties to pair with [SizeDialogWindow]. */
fun safeDialogProperties(
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true
): DialogProperties = DialogProperties(
    dismissOnBackPress = dismissOnBackPress,
    dismissOnClickOutside = dismissOnClickOutside,
    usePlatformDefaultWidth = true
)

/**
 * Sizes the dialog window it is composed in (call it anywhere inside a `Dialog`'s content) and lets the keyboard
 * resize that window, so a dialog with a text field shrinks above the keyboard instead of hiding its buttons behind
 * it. The dialog's height stays measured by the platform, so it never runs past the system bars; pair it with
 * [safeDialogProperties] and a scrollable body. [minWidth] is for content with a fixed width (Material's date picker
 * needs 360dp): the margins give way to it on narrow screens, but the window never gets wider than the screen.
 */
@Composable
fun SizeDialogWindow(size: DialogWindowSize = DialogWindowSize.FullWidth, minWidth: Dp = 0.dp) {
    val view = LocalView.current
    val density = LocalDensity.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        val width = when (size) {
            DialogWindowSize.FullWidth -> with(density) {
                val screen = screenWidthDp.dp
                (screen - DialogScreenMargin * 2)
                    .coerceIn(0.dp, DialogMaxWidth)
                    .coerceAtLeast(minOf(minWidth, screen))
                    .roundToPx()
            }
            DialogWindowSize.FullScreen -> MATCH_PARENT
        }
        val height = if (size == DialogWindowSize.FullScreen) MATCH_PARENT else WRAP_CONTENT
        val attrs = window.attributes
        if (attrs.width != width || attrs.height != height) {
            window.setLayout(width, height)
        }
        @Suppress("DEPRECATION")
        val resize = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        val adjustMask = WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST
        if (attrs.softInputMode and adjustMask != resize) {
            window.setSoftInputMode((attrs.softInputMode and adjustMask.inv()) or resize)
        }
    }
}

/**
 * Material's [AlertDialog], sized to always fit on the screen: [DialogWindowSize.FullWidth], kept clear of the system
 * bars, the display cutout and the keyboard. Same parameters as [AlertDialog]; the [text] slot is height-limited by
 * the dialog, so give it a `verticalScroll` (or a lazy list) whenever its content can be long.
 */
@Composable
fun FullWidthAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = AlertDialogDefaults.containerColor,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties()
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            SizeDialogWindow()
            confirmButton()
        },
        modifier = modifier.safeDrawingPadding(),
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text,
        shape = shape,
        containerColor = containerColor,
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = DialogProperties(
            dismissOnBackPress = properties.dismissOnBackPress,
            dismissOnClickOutside = properties.dismissOnClickOutside,
            securePolicy = properties.securePolicy,
            usePlatformDefaultWidth = true
        )
    )
}

package com.example.ui.common

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.times
import kotlin.math.roundToInt

/** Smallest a shrunk label gets, relative to its style's size; below this it is ellipsised instead. */
private const val MIN_SHRINK_SCALE = 0.6f
private const val SHRINK_STEP = 0.05f

/**
 * One line of text that shrinks to fit its width instead of being cut off with "…", for short labels in a fixed slot
 * (bottom navigation, tabs, chips, a screen title): at large font sizes "Messages" no longer fits a fifth of a phone
 * screen. It shrinks only as far as needed, never below [minScale] of [style]'s size; past that it is ellipsised.
 *
 * A single layout node that draws its own text, so it supports intrinsic measurement (tab rows ask for it) and
 * reports text baselines (tabs align their labels by baseline); the text is exposed to accessibility and tests.
 */
@Composable
fun AutoShrinkText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    minScale: Float = MIN_SHRINK_SCALE
) {
    val measurer = rememberTextMeasurer()
    val baseStyle = if (fontWeight != null) style.copy(fontWeight = fontWeight) else style
    val textColor = color.takeOrElse { baseStyle.color.takeOrElse { LocalContentColor.current } }
    val policy = remember(measurer, text, baseStyle, minScale) { AutoShrinkMeasurePolicy(measurer, text, baseStyle, minScale) }
    Layout(
        modifier = modifier
            .semantics { this.text = AnnotatedString(text) }
            .drawBehind { policy.lastLayout?.let { drawText(it, color = textColor) } },
        measurePolicy = policy
    )
}

private class AutoShrinkMeasurePolicy(
    private val measurer: TextMeasurer,
    private val text: String,
    private val style: TextStyle,
    private val minScale: Float
) : MeasurePolicy {

    /** The layout chosen by the last measure pass; drawn by the node. */
    var lastLayout: TextLayoutResult? = null
        private set

    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val result = fit(if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity)
        lastLayout = result
        return layout(
            width = constraints.constrainWidth(result.size.width),
            height = constraints.constrainHeight(result.size.height),
            alignmentLines = mapOf(
                FirstBaseline to result.firstBaseline.roundToInt(),
                LastBaseline to result.lastBaseline.roundToInt()
            )
        ) {}
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        layoutAt(minScale, Constraints.Infinity).size.width

    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
        layoutAt(1f, Constraints.Infinity).size.width

    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        fit(width).size.height

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
        fit(width).size.height

    /** The largest scale (1, 0.95, …, [minScale]) at which the text fits [maxWidth]; ellipsised at [minScale]. */
    private fun fit(maxWidth: Int): TextLayoutResult {
        if (maxWidth == Constraints.Infinity || !style.fontSize.isSp) return layoutAt(1f, maxWidth)
        var scale = 1f
        while (true) {
            val result = layoutAt(scale, maxWidth)
            val fits = !result.didOverflowWidth && !result.isLineEllipsized(0)
            if (fits || scale - SHRINK_STEP < minScale) return result
            scale -= SHRINK_STEP
        }
    }

    private fun layoutAt(scale: Float, maxWidth: Int): TextLayoutResult = measurer.measure(
        text = text,
        style = scaled(scale),
        overflow = TextOverflow.Ellipsis,
        softWrap = false,
        maxLines = 1,
        constraints = if (maxWidth == Constraints.Infinity) Constraints() else Constraints(maxWidth = maxWidth)
    )

    private fun scaled(scale: Float): TextStyle =
        if (scale == 1f) {
            style
        } else {
            style.copy(
                fontSize = scale * style.fontSize,
                lineHeight = if (style.lineHeight.isSp) scale * style.lineHeight else style.lineHeight
            )
        }
}

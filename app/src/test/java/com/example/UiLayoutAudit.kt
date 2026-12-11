package com.example

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.toSize
import java.io.File

/**
 * Walks every Compose root (screens and dialog windows) after layout and reports layout defects a user would see:
 *
 * - [Kind.CLIPPED_TEXT]: text cut mid-glyph. Text that overflows with `TextOverflow.Clip` (the default) and no
 *   ellipsis, e.g. a one-line chip label that is too wide, or a fixed-height box that is too short.
 * - [Kind.CUT_OFF]: an element (text, icon, button) partly or wholly outside the bounds of its non-scrolling
 *   ancestors or the window, so it cannot be seen or reached: a row/column that needed horizontal or vertical
 *   scrolling but has none.
 * - [Kind.SQUEEZED_OUT]: text or an icon measured to zero width or height (pushed out by its siblings).
 *
 * Content inside a scrollable container (verticalScroll / horizontalScroll / lazy lists / scrollable tab rows) may
 * legitimately extend past the viewport, so it is not reported as cut off.
 */
object UiLayoutAudit {

    enum class Kind { CLIPPED_TEXT, CUT_OFF, SQUEEZED_OUT }

    data class Finding(val kind: Kind, val element: String, val detail: String) {
        override fun toString(): String = "$kind  $element  ($detail)"
    }

    /**
     * Elements that may legitimately collapse to nothing when there is no room, with the reason. Keep this short:
     * everything else must fit, wrap, ellipsize or scroll.
     */
    private val allowedToCollapse = mapOf(
        "thread_header_address_subtitle" to
            "secondary phone-number line under a contact's name; hidden (not cut) when a narrow, large-font header " +
            "has no room, and shown in the conversation info drawer"
    )

    /** Pixels of tolerance for sub-pixel rounding and 1px borders. */
    private const val TOLERANCE_PX = 2f

    fun collect(rule: ComposeTestRule): List<Finding> {
        rule.waitForIdle()
        val findings = LinkedHashSet<Finding>()
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { root ->
            visit(root, findings)
        }
        return findings.toList()
    }

    /** Appends this scenario's findings to a per-profile report under build/reports/ui-layout-audit/. */
    fun report(profile: String, scenario: String, findings: List<Finding>) {
        val dir = File("build/reports/ui-layout-audit").apply { mkdirs() }
        val file = File(dir, "$profile.txt")
        file.appendText(
            buildString {
                append("== ").append(scenario).append(" : ").append(findings.size).append(" finding(s)\n")
                findings.forEach { append("   ").append(it).append('\n') }
            }
        )
    }

    private fun visit(node: SemanticsNode, out: MutableSet<Finding>) {
        if (!isHidden(node)) {
            checkText(node, out)
            checkCutOff(node, out)
            checkSqueezed(node, out)
        }
        node.children.forEach { visit(it, out) }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun isHidden(node: SemanticsNode): Boolean {
        var n: SemanticsNode? = node
        while (n != null) {
            @Suppress("DEPRECATION")
            if (n.config.contains(SemanticsProperties.InvisibleToUser)) return true
            n = n.parent
        }
        return false
    }

    private fun hasContent(node: SemanticsNode): Boolean =
        !node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() ||
            !node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty() ||
            node.config.contains(SemanticsActions.OnClick)

    private fun isScrollContainer(node: SemanticsNode): Boolean =
        node.config.contains(SemanticsProperties.VerticalScrollAxisRange) ||
            node.config.contains(SemanticsProperties.HorizontalScrollAxisRange) ||
            node.config.contains(SemanticsActions.ScrollBy)

    private fun insideScrollContainer(node: SemanticsNode): Boolean {
        var p = node.parent
        while (p != null) {
            if (isScrollContainer(p)) return true
            p = p.parent
        }
        return false
    }

    private fun label(node: SemanticsNode): String {
        val tag = node.config.getOrNull(SemanticsProperties.TestTag)
        val text = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
        val desc = node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
        var p = node.parent
        var parentTag: String? = null
        while (p != null && parentTag == null) {
            parentTag = p.config.getOrNull(SemanticsProperties.TestTag)
            p = p.parent
        }
        return listOfNotNull(
            text?.let { "\"${it.replace('\n', ' ').take(70)}\"" },
            desc?.let { "desc=\"${it.take(50)}\"" },
            tag?.let { "tag=$it" },
            parentTag?.takeIf { tag == null }?.let { "in=$it" }
        ).joinToString(" ").ifEmpty { "node#${node.id}" }
    }

    private fun checkText(node: SemanticsNode, out: MutableSet<Finding>) {
        if (node.config.contains(SemanticsProperties.EditableText)) return
        if (node.config.getOrNull(SemanticsProperties.TestTag) in allowedToCollapse) return
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return
        val results = mutableListOf<TextLayoutResult>()
        runCatching { action(results) }
        results.forEach { layout ->
            if (layout.layoutInput.overflow != TextOverflow.Clip || layout.lineCount == 0) return@forEach
            // Geometry, not didOverflowWidth: the semantics layout result is re-laid out at the parent's max width,
            // so its overflow flags fire for any text narrower than the space it was allowed.
            val boxWidth = node.size.width.toFloat()
            val boxHeight = node.size.height.toFloat()
            // Line extent (right - left), not right edge: centred / end-aligned text sits further right in the
            // wider re-layout without being any wider.
            val widestRight = (0 until layout.lineCount).maxOf { layout.getLineRight(it) - layout.getLineLeft(it) }
            val lowestBottom = layout.getLineBottom(layout.lineCount - 1)
            val cutWide = widestRight > boxWidth + TOLERANCE_PX
            val cutTall = lowestBottom > boxHeight + TOLERANCE_PX
            if (cutWide || cutTall) {
                val how = when {
                    cutWide && cutTall -> "too wide and too tall"
                    cutWide -> "too wide: ${widestRight.toInt()}px text in ${boxWidth.toInt()}px"
                    else -> "too tall: ${lowestBottom.toInt()}px text in ${boxHeight.toInt()}px"
                }
                out += Finding(Kind.CLIPPED_TEXT, label(node), "$how, no ellipsis")
            }
        }
    }

    private fun checkCutOff(node: SemanticsNode, out: MutableSet<Finding>) {
        if (!hasContent(node) || node.parent == null || insideScrollContainer(node)) return
        val size = node.size.toSize()
        if (size.width <= 0f || size.height <= 0f) return
        val unclipped = Rect(node.positionInRoot, size)
        val visible = node.boundsInRoot
        val lostW = unclipped.width - visible.width
        val lostH = unclipped.height - visible.height
        if (lostW > TOLERANCE_PX || lostH > TOLERANCE_PX) {
            val shownPct = if (unclipped.width * unclipped.height > 0f) {
                (100f * (visible.width * visible.height) / (unclipped.width * unclipped.height)).toInt()
            } else {
                0
            }
            val axis = when {
                lostW > TOLERANCE_PX && lostH > TOLERANCE_PX -> "both axes"
                lostW > TOLERANCE_PX -> "horizontally"
                else -> "vertically"
            }
            out += Finding(Kind.CUT_OFF, label(node), "cut $axis, $shownPct% visible, no scroll container")
        }
    }

    private fun checkSqueezed(node: SemanticsNode, out: MutableSet<Finding>) {
        val hasText = !node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty()
        val hasDesc = !node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty()
        if (!hasText && !hasDesc) return
        if (node.config.getOrNull(SemanticsProperties.TestTag) in allowedToCollapse) return
        if (node.size.width == 0 || node.size.height == 0) {
            out += Finding(Kind.SQUEEZED_OUT, label(node), "measured ${node.size.width}x${node.size.height}px")
        }
    }
}

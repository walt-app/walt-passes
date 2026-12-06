package `is`.walt.passes.ui.internal

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints

/**
 * The tallest `PassFront` is laid out: many screens more than a face needs. Compose can hand a height under 32,767 px
 * to a child as a fixed size beside any width a screen has, and a host's own layout around the face has room left.
 */
internal const val MAX_FACE_HEIGHT_PX: Int = 32_766

/**
 * The tallest `PassBack` is laid out: half the tallest fixed size Compose can hand a child, so that a host's layout
 * around a back, with a face and rows of its own in it, still has a size Compose can hand on.
 */
internal const val MAX_BACK_HEIGHT_PX: Int = 131_071

/**
 * Holds the column of a pass's rows to [maxHeightPx] where the host leaves the height open, as a vertical scroll
 * does, so a pass's text cannot make a surface taller than Compose can lay out. A smaller height from the host stands.
 */
internal fun Modifier.noTallerThan(maxHeightPx: Int): Modifier = this then NoTallerThanElement(maxHeightPx)

/** These constraints with the height held to [maxHeightPx], or to less where Compose cannot pair it with the width. */
internal fun Constraints.noTallerThan(maxHeightPx: Int): Constraints {
    val maxHeight = minOf(maxHeight, maxHeightPx)
    return Constraints.fitPrioritizingWidth(minWidth, maxWidth, minOf(minHeight, maxHeight), maxHeight)
}

/** [maxHeightPx], or less where Compose cannot pair it with [width]: what an intrinsic height is held to. */
internal fun tallestBeside(width: Int, maxHeightPx: Int): Int =
    Constraints.fitPrioritizingWidth(0, width, 0, maxHeightPx).maxHeight

/** A column's sum of its rows' heights, held to [tallest]. A sum past the largest Int comes back negative. */
internal fun heldSum(sum: Int, tallest: Int): Int = if (sum < 0) tallest else minOf(sum, tallest)

private data class NoTallerThanElement(val maxHeightPx: Int) : ModifierNodeElement<NoTallerThanNode>() {
    override fun create(): NoTallerThanNode = NoTallerThanNode(maxHeightPx)

    override fun update(node: NoTallerThanNode) {
        node.maxHeightPx = maxHeightPx
    }
}

private class NoTallerThanNode(var maxHeightPx: Int) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints.noTallerThan(maxHeightPx))
        return layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    // A host that sizes a row by what it holds asks for these, and a column answers with the sum of its rows.
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        heldSum(measurable.minIntrinsicHeight(width), tallestBeside(width, maxHeightPx))

    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int): Int =
        heldSum(measurable.maxIntrinsicHeight(width), tallestBeside(width, maxHeightPx))
}

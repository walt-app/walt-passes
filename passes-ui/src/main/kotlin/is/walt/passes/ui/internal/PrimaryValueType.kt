package `is`.walt.passes.ui.internal

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified

/** The type a primary value is drawn in: [style], at the size [autoSize] picks when it is not null. */
internal data class PrimaryValueType(val style: TextStyle, val autoSize: LargestOnOneLine?)

/**
 * [display] for a primary value, stepping down through the host scale's own sizes to `headlineSmall`'s when the value
 * does not sit on one line. A scale not in sp gives [display] as it is.
 */
@Composable
internal fun primaryValueType(display: TextStyle): PrimaryValueType {
    val typography = MaterialTheme.typography
    return remember(display, typography) { primaryValueType(display, typography) }
}

internal fun primaryValueType(display: TextStyle, typography: Typography): PrimaryValueType {
    val floor = typography.headlineSmall.fontSize
    val largest = display.fontSize
    if (!largest.isSp || !floor.isSp || largest <= floor) return PrimaryValueType(display, autoSize = null)
    val sizes =
        with(typography) { listOf(displayLarge, displayMedium, displaySmall, headlineLarge, headlineMedium) }
            .map { it.fontSize }
            .filter { it.isSp && it > floor && it < largest }
            .plus(listOf(largest, floor))
            .distinct()
            .sortedByDescending { it.value }
    return PrimaryValueType(display.withLineHeightInEm(), LargestOnOneLine(sizes))
}

/** Draws the text at [largestOnOneLine] of [sizes], which run from the largest down. */
internal data class LargestOnOneLine(val sizes: List<TextUnit>) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit =
        largestOnOneLine(sizes) { size -> performLayout(constraints, text, size).sitsOnOneLine() }
}

/** A text to size with the style it is drawn in. */
internal data class StyledText(val text: String, val style: TextStyle)

/**
 * Draws each of [texts] at one size: [largestOnOneLine] of [sizes] at which every one sits on a line of the width on
 * offer. Laid out with [measurer], since the scope lays out only the text it sizes; equal widths give equal sizes.
 */
internal data class LargestOnOneLineEach(
    val sizes: List<TextUnit>,
    val texts: List<StyledText>,
    val measurer: TextMeasurer,
) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val width = Constraints(maxWidth = constraints.maxWidth)
        return largestOnOneLine(sizes) { size ->
            texts.all { (text, style) ->
                measurer.measure(text, style.copy(fontSize = size), constraints = width, density = this).sitsOnOneLine()
            }
        }
    }
}

private fun TextLayoutResult.sitsOnOneLine(): Boolean = lineCount <= 1 && !didOverflowWidth

/**
 * The largest of [sizes] at which the text sits on one line, or the smallest, where it wraps, when it does at none.
 * The smallest is asked first: a value that wraps there, however long, is laid out that once and no further.
 */
internal fun largestOnOneLine(sizes: List<TextUnit>, fits: (TextUnit) -> Boolean): TextUnit {
    val smallest = sizes.last()
    if (!fits(smallest)) return smallest
    return sizes.first { it == smallest || fits(it) }
}

/** A line height in sp stays as tall when the size steps down, so it is restated as a share of the size. */
private fun TextStyle.withLineHeightInEm(): TextStyle =
    if (lineHeight.isSpecified && lineHeight.isSp) copy(lineHeight = (lineHeight.value / fontSize.value).em) else this

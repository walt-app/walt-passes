package `is`.walt.passes.ui

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlin.math.abs

/** A node's painted pixels as the window shows them, whatever is drawn over the node included. */
internal class Capture(val width: Int, val height: Int, val pixels: IntArray) {
    fun at(x: Int, y: Int): Int = pixels[y * width + x]

    fun corners(): List<Int> = listOf(at(0, 0), at(width - 1, 0), at(0, height - 1), at(width - 1, height - 1))

    /** The band of [rows] alone, to compare one part of two captures. */
    fun rows(rows: IntRange): Capture =
        Capture(width, rows.count(), pixels.copyOfRange(rows.first * width, (rows.last + 1) * width))
}

internal fun captured(node: SemanticsNodeInteraction): Capture {
    val image = node.captureToImage()
    return Capture(image.width, image.height, IntArray(image.width * image.height).also(image::readPixels))
}

/**
 * Fails when a channel moves by more than [RESAMPLING]. Ink from these fixtures moves one by 24 or more, in whole
 * rows; a long run of marks drawn nearby moves the resampled edges of a code's bitmap by a level or two.
 */
internal fun assertNoInkAdded(actual: Capture, expected: Capture) {
    assertThat(listOf(actual.width, actual.height)).isEqualTo(listOf(expected.width, expected.height))
    val moved = actual.pixels.indices.maxOf { index ->
        actual.pixels[index].channels().zip(expected.pixels[index].channels()).maxOf { (a, b) -> abs(a - b) }
    }
    assertWithMessage("largest change to a pixel's channel").that(moved).isAtMost(RESAMPLING)
}

internal fun Int.channels(): List<Int> = listOf(this shr 16 and 0xFF, this shr 8 and 0xFF, this and 0xFF)

internal fun Int.isNear(other: Int, tolerance: Int = GLYPH_TOLERANCE): Boolean =
    channels().zip(other.channels()).all { (mine, theirs) -> abs(mine - theirs) <= tolerance }

internal fun Int.isGrey(): Boolean =
    channels().let { (red, green, blue) -> abs(red - green) <= 2 && abs(green - blue) <= 2 }

/**
 * Whether this pixel is [ground] with some share of [ink] laid over it, as text in one ink is. Unlike a test of each
 * channel's span, a colour of its own between the two, an emoji's green, fails it.
 */
internal fun Int.isABlendOf(ground: Int, ink: Int): Boolean {
    val (from, to, mine) = listOf(ground, ink, this).map { it.channels() }
    // The share is read from the channel the two differ most in, then held against the other two.
    val widest = from.indices.maxBy { abs(to[it] - from[it]) }
    val share = (mine[widest] - from[widest]).toFloat() / (to[widest] - from[widest])
    return share in -BLEND_SLACK..1f + BLEND_SLACK &&
        from.indices.all { abs(mine[it] - (from[it] + share * (to[it] - from[it]))) <= GLYPH_TOLERANCE }
}

private const val BLEND_SLACK = 0.05f

internal const val GLYPH_TOLERANCE = 8
private const val RESAMPLING = 8

private const val STACKED_MARKS = 80

/** Acute accents, which stack upward from a letter, and grave accents below, which stack downward. */
internal val MARKS_ABOVE = "\u0301".repeat(STACKED_MARKS)
internal val MARKS_BELOW = "\u0316".repeat(STACKED_MARKS)

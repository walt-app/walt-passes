package `is`.walt.passes.ui.internal

import android.icu.lang.UCharacter
import android.icu.lang.UCharacterCategory
import android.icu.lang.UProperty
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas

/** What a washed face's images are drawn through: their own greys, no colour of the issuer's. */
internal val WASHED_IMAGE: ColorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })

/** The colour text is drawn in under [inOneInk], which turns black into the whole ink. */
internal val INK_MASK_SOURCE: Color = Color.Black

/**
 * Draws what follows in [ink] alone, each pixel taking as much of it as the pixel is dark: text drawn black comes out
 * in the ink exactly, and a colour glyph, which takes no text colour, in tones of it. Reaches as far as the slot's cut.
 */
internal fun Modifier.inOneInk(ink: Color): Modifier =
    drawWithCache {
        val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(inkMask(ink)) }
        val side = SLOT_SIDE.roundToPx().toFloat()
        val rise = SLOT_RISE.roundToPx().toFloat()
        val reach = Rect(-side, -rise, size.width + side, size.height + rise)
        onDrawWithContent {
            drawIntoCanvas { canvas ->
                canvas.saveLayer(reach, paint)
                drawContent()
                canvas.restore()
            }
        }
    }

/** Every pixel becomes [ink], as opaque as it was less its lightness: black keeps its alpha and white goes clear. */
internal fun inkMask(ink: Color): ColorMatrix =
    ColorMatrix(
        floatArrayOf(
            0f, 0f, 0f, 0f, ink.red * CHANNEL_MAX,
            0f, 0f, 0f, 0f, ink.green * CHANNEL_MAX,
            0f, 0f, 0f, 0f, ink.blue * CHANNEL_MAX,
            -LUMA_RED, -LUMA_GREEN, -LUMA_BLUE, 1f, 0f,
        ),
    )

/**
 * Whether [text] may draw a glyph in colours of its own: a code point past ASCII that Unicode lists as an emoji or a
 * part of one, or one this platform's Unicode does not know, as an emoji newer than the platform is.
 */
internal fun mayDrawInColour(text: String): Boolean {
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        if (codePoint >= ASCII_END && codePoint.mayBeAColourGlyph()) return true
        index += Character.charCount(codePoint)
    }
    return false
}

private fun Int.mayBeAColourGlyph(): Boolean =
    UCharacter.hasBinaryProperty(this, UProperty.EMOJI) ||
        UCharacter.hasBinaryProperty(this, UProperty.EMOJI_COMPONENT) ||
        UCharacter.getType(this).let { it == UNASSIGNED || it == PRIVATE_USE }

private val UNASSIGNED = UCharacterCategory.UNASSIGNED.toInt()
private val PRIVATE_USE = UCharacterCategory.PRIVATE_USE.toInt()
private const val ASCII_END = 0x80
private const val CHANNEL_MAX = 255f
private const val LUMA_RED = 0.2126f
private const val LUMA_GREEN = 0.7152f
private const val LUMA_BLUE = 0.0722f

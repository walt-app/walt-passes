package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import `is`.walt.passes.core.ColorValue
import `is`.walt.passes.core.PassColors
import `is`.walt.passes.ui.theme.ExpiredBadgeStyle
import `is`.walt.passes.ui.theme.toComposeColor

/**
 * Every colour the pass face paints its ground and issuer text with; the code panel and the badge take none.
 * [washed] says they are the host's wash and not the pass's, which also strips the colour from images and emoji.
 */
internal data class PassFaceColors(val ground: Color, val ink: Color, val label: Color, val washed: Boolean) {
    /** The letter tile's ground: the face's ink thinned over its ground, never a colour of the tile's own. */
    val tileGround: Color get() = ink.copy(alpha = TILE_GROUND_ALPHA)
}

/** An expired or voided pass's face (ADR 0003, face amendment): the host's wash pair, one ink for every string. */
internal fun washedFaceColors(wash: ExpiredBadgeStyle): PassFaceColors {
    val ink = wash.washInk.toComposeColor()
    return PassFaceColors(ground = wash.washGround.toComposeColor(), ink = ink, label = ink, washed = true)
}

/** The pass file's colours (ADR 0003 D4), each falling back to the host theme's when the file states none. */
internal fun passFaceColors(colors: PassColors, surface: Color, onSurface: Color): PassFaceColors {
    val ink = colors.foreground?.toOpaqueColor() ?: onSurface
    return PassFaceColors(
        ground = colors.background?.toOpaqueColor() ?: surface,
        ink = ink,
        label = colors.label?.toOpaqueColor() ?: ink.copy(alpha = UNSTATED_LABEL_ALPHA),
        washed = false,
    )
}

// Masked to 24 bits: the parser's contract is RGB, but the type is an Int.
private fun ColorValue.toOpaqueColor(): Color = Color(OPAQUE or (rgb and RGB_MASK))

private const val OPAQUE = 0xFF000000.toInt()
private const val RGB_MASK = 0xFFFFFF
private const val UNSTATED_LABEL_ALPHA = 0.7f
private const val TILE_GROUND_ALPHA = 0.16f

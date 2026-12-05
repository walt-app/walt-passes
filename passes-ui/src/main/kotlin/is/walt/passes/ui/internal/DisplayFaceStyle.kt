package `is`.walt.passes.ui.internal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import `is`.walt.passes.ui.theme.DisplayFace

/**
 * The host's display face, or null when it gave none; only `PassesTheme` provides it. Not static: when a host hands
 * a new one, only the strings that read it are composed again.
 */
internal val LocalDisplayFace = compositionLocalOf<DisplayFace?> { null }

/** [regular] in the host's display face when that draws all of [text]: the string as drawn, before its isolates. */
@Composable
internal fun displayFaceOr(regular: TextStyle, text: String): TextStyle {
    val face = LocalDisplayFace.current ?: return regular
    return remember(face, regular, text) { face.styleFor(text, regular) }
}

/**
 * [regular] with the family, weight and letter spacing this face's style states, when the face draws every code
 * point of [text]; else [regular] as it is. The predicate picks one style for the string, never which characters draw.
 */
internal fun DisplayFace.styleFor(text: String, regular: TextStyle): TextStyle {
    // A line feed ends a line and reaches no font. Every other code point is the host's to judge.
    val drawsAll = text.codePoints().allMatch { it == LINE_FEED || draws(it) }
    if (!drawsAll) return regular
    return regular.merge(
        fontFamily = style.fontFamily,
        fontWeight = style.fontWeight,
        letterSpacing = style.letterSpacing,
    )
}

private const val LINE_FEED = '\n'.code

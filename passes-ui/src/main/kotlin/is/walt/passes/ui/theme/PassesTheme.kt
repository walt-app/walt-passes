package `is`.walt.passes.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import `is`.walt.passes.ui.core.ArgbColor as CoreArgbColor
import `is`.walt.passes.ui.core.toComposeColor as coreToComposeColor
import `is`.walt.passes.ui.internal.LocalDisplayFace

/**
 * The host's entry point: every passes-ui composable is called inside it, within the host's own `MaterialTheme`
 * (ADR 0003 D1, D3). [displayFace] is for a pass face's `logoText` and primary values; without one they draw as before.
 */
@Composable
public fun PassesTheme(
    semantics: PassesSemantics,
    displayFace: DisplayFace? = null,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalPassesSemantics provides semantics,
        LocalDisplayFace provides displayFace,
        content = content,
    )
}

/** The host's [PassesSemantics]. Reading it outside a [PassesTheme] throws, so no surface draws a default badge. */
public val LocalPassesSemantics: ProvidableCompositionLocal<PassesSemantics> =
    staticCompositionLocalOf {
        error(
            "LocalPassesSemantics not provided. Wrap pass-rendering composables in " +
                "PassesTheme(semantics = ...) at the host root (typically inside the " +
                "host's MaterialTheme scope).",
        )
    }

/** `passes-ui-core`'s `ArgbColor` under the import path it had before it moved there. */
public typealias ArgbColor = CoreArgbColor

/** A packed-ARGB [ArgbColor] as a Compose [Color]; forwards to `passes-ui-core`. */
public fun ArgbColor.toComposeColor(): Color = coreToComposeColor()

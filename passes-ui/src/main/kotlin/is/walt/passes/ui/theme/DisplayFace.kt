package `is`.walt.passes.ui.theme

import androidx.compose.ui.text.TextStyle

/**
 * The host's display face for a pass face's `logoText` and primary values: [style]'s font family, weight and letter
 * spacing, on a string only when [draws] accepts every code point in it. ADR 0003 holds the rules.
 */
public data class DisplayFace(
    public val style: TextStyle,
    public val draws: (codePoint: Int) -> Boolean,
)

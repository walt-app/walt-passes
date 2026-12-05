package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.ui.internal.clipToOwnSlot

/**
 * A pkpass's identity as ADR 0007 D6 draws it: the signed name, or [userLabel] with the signed name under it. A row
 * that cannot stack them draws [resolvePassDisplayIdentity]'s pair; a host's name row beside `PassFront`, its primary.
 */
@Suppress("LongParameterList")
@Composable
public fun PassIdentityBlock(
    pass: Pass,
    userLabel: String?,
    modifier: Modifier = Modifier,
    locale: PassLocale = PassLocale("en"),
    primaryColor: Color = Color.Unspecified,
    eyebrowColor: Color = Color.Unspecified,
) {
    // Keyed on what the resolver reads: Pass.equals compares every image's bytes.
    val identity = remember(pass.organizationName, pass.locales, userLabel, locale) {
        resolvePassDisplayIdentity(pass, userLabel, locale)
    }

    val resolvedPrimary = if (primaryColor == Color.Unspecified) LocalContentColor.current else primaryColor
    val resolvedEyebrow = when {
        eyebrowColor != Color.Unspecified -> eyebrowColor
        else -> resolvedPrimary.copy(alpha = 0.7f)
    }

    if (identity.eyebrow == null) {
        Text(
            text = identity.primary,
            style = MaterialTheme.typography.labelLarge,
            color = resolvedPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
        return
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(LINE_GAP),
    ) {
        // Each line is cut at the gap between the two, so marks stacked on one are never drawn over the other.
        Text(
            text = identity.primary,
            style = MaterialTheme.typography.labelLarge,
            color = resolvedPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clipToOwnSlot(above = UNCUT, below = LINE_GAP, beside = UNCUT),
        )
        // The signed name: one unwrapped line, never ellipsized; whatever clips the block ends it.
        Text(
            text = identity.eyebrow,
            style = MaterialTheme.typography.labelSmall,
            color = resolvedEyebrow,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Visible,
            modifier = Modifier.clipToOwnSlot(above = LINE_GAP, below = UNCUT, beside = UNCUT),
        )
    }
}

private val LINE_GAP = 2.dp

// Past any screen's edge: the block's outer sides are left as they were.
private val UNCUT = 10_000.dp

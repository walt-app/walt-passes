package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.ui.internal.expiredWords
import `is`.walt.passes.ui.theme.LocalPassesSemantics
import `is`.walt.passes.ui.theme.toComposeColor
import java.util.TimeZone

/**
 * The expired / voided scrim and pill for [state], over the parent; [ExpiredOverlayState.None] draws nothing. The
 * pill reads "Expired" with the date as [locale] writes it, or "Voided". No parameter hides it (ADR 0003 D5).
 */
@Composable
public fun ExpiredOverlay(
    state: ExpiredOverlayState,
    modifier: Modifier = Modifier,
    locale: PassLocale = PassLocale("en"),
) {
    val zone = TimeZone.getDefault().id
    val words = remember(state, locale, zone) { expiredWords(state, locale, zone) } ?: return

    val style = LocalPassesSemantics.current.expiredBadge
    // Black in every theme, so that no theme colour turns the dim into a tint.
    val scrim = Color.Black.copy(alpha = style.scrimAlpha.coerceIn(0, 255) / 255f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scrim),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = words.onOneLine,
            color = style.pillForeground.toComposeColor(),
            modifier = Modifier
                .clip(RoundedCornerShape(100.dp))
                .background(style.pillBackground.toComposeColor())
                .padding(PaddingValues(horizontal = 24.dp, vertical = 8.dp)),
        )
    }
}

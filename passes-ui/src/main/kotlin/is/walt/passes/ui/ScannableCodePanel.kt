package `is`.walt.passes.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import `is`.walt.passes.core.ScannableCard
import `is`.walt.passes.ui.internal.CodePanel
import `is`.walt.passes.ui.internal.spokenName

/**
 * [card]'s code on a literally white panel, its payload read back under it unless [showReadback] is off: no card,
 * margin or label. The code is drawn at [ScannableCardView]'s minimum sizes, narrower only where the panel is.
 */
@Composable
public fun ScannableCodePanel(
    card: ScannableCard,
    modifier: Modifier = Modifier,
    showReadback: Boolean = true,
) {
    val spokenName = stringResource(card.format.spokenName())
    CodePanel(
        codeSizeDp = card.format.minRenderSizeDp(),
        text = card.payload.takeIf { showReadback },
        textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Monospace),
        modifier = modifier,
    ) { codeSize ->
        // Described by what it is, never by the card's label: the host draws the name beside the panel.
        ScannableCodeImage(card, imageDescription = spokenName, modifier = codeSize)
    }
}

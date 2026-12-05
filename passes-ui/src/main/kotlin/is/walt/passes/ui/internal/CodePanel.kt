package `is`.walt.passes.ui.internal

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.ScannableFormat
import `is`.walt.passes.ui.R
import `is`.walt.passes.ui.SCAN_CODE_PANEL
import `is`.walt.passes.ui.core.isolated

/**
 * A code on a literally white panel as wide as it is given, with [text] under it in [CODE_PANEL_INK]. [code] draws
 * in a slot of [codeSizeDp], narrower only where the panel is; no pass colour and no theme paint reaches the panel.
 */
@Composable
internal fun CodePanel(
    codeSizeDp: Pair<Int, Int>,
    text: String?,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    code: @Composable (Modifier) -> Unit,
) {
    val (widthDp, heightDp) = codeSizeDp
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Also cuts the text at the panel's edge, so marks stacked on it draw on nothing around the panel.
            .clip(RoundedCornerShape(PANEL_RADIUS))
            .background(SCAN_CODE_PANEL)
            // One node: TalkBack reads what the code is, then the text under it.
            .semantics(mergeDescendants = true) {}
            .padding(top = PANEL_INSET, bottom = if (text == null) PANEL_INSET else PANEL_TEXT_FOOT),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CODE_TO_TEXT_GAP),
    ) {
        code(Modifier.width(widthDp.dp).aspectRatio(widthDp.toFloat() / heightDp))
        if (text != null) {
            // Under a host's SelectionContainer a selection would paint the theme's highlight on the panel.
            DisableSelection {
                Text(
                    text = isolated(text),
                    style = textStyle.plainIn(CODE_PANEL_INK),
                    textAlign = TextAlign.Center,
                    // Cut short of the code above it: a mark stacked on this text must not add ink to the symbol.
                    modifier = Modifier.padding(horizontal = TEXT_INSET).clipToOwnSlot(above = TEXT_RISE),
                )
            }
        }
    }
}

@StringRes
internal fun BarcodeFormat.spokenName(): Int =
    when (this) {
        BarcodeFormat.QR -> R.string.pass_code_qr
        BarcodeFormat.Aztec -> R.string.pass_code_aztec
        BarcodeFormat.PDF417, BarcodeFormat.Code128 -> R.string.pass_code_barcode
    }

@StringRes
internal fun ScannableFormat.spokenName(): Int =
    when (this) {
        ScannableFormat.Qr -> R.string.pass_code_qr
        ScannableFormat.Aztec -> R.string.pass_code_aztec
        ScannableFormat.Pdf417,
        ScannableFormat.Code128,
        ScannableFormat.Ean13,
        ScannableFormat.UpcA,
        ScannableFormat.Code39,
        -> R.string.pass_code_barcode
    }

/** The host's type in [ink] alone and plainly drawn, whatever paint or marking the style itself carries. */
internal fun TextStyle.plainIn(ink: Color): TextStyle =
    copy(
        color = ink,
        background = Color.Unspecified,
        shadow = null,
        textDecoration = TextDecoration.None,
        drawStyle = Fill,
    )

/** The ink of the text on the white panel: fixed, never a pass colour or a theme token. */
private val CODE_PANEL_INK: Color = Color.Black

private val PANEL_RADIUS = 12.dp
private val PANEL_INSET = 14.dp
private val PANEL_TEXT_FOOT = 10.dp
private val CODE_TO_TEXT_GAP = 6.dp
private val TEXT_RISE = 4.dp
private val TEXT_INSET = 12.dp

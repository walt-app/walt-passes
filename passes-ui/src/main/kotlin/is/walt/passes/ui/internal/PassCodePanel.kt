package `is`.walt.passes.ui.internal

import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.ui.R
import `is`.walt.passes.ui.SCAN_CODE_PANEL
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.minSizeDp
import `is`.walt.passes.ui.rememberPassBarcodeBitmap

/**
 * A pass's code on the face: the symbol at `BarcodeView`'s minimum size, narrower only where the face is, on a
 * literally white panel with its `altText` under it in [CODE_PANEL_INK]. No pass colour reaches the panel.
 */
@Composable
internal fun PassCodePanel(barcode: Barcode, modifier: Modifier = Modifier) {
    val bitmap = rememberPassBarcodeBitmap(barcode)
    val (widthDp, heightDp) = barcode.format.minSizeDp()
    val codeSize = Modifier.width(widthDp.dp).aspectRatio(widthDp.toFloat() / heightDp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PANEL_RADIUS))
            .background(SCAN_CODE_PANEL)
            // One node: TalkBack reads what the code is, then the text under it.
            .semantics(mergeDescendants = true) {}
            .testTag(PassFaceTags.CODE_PANEL)
            .padding(top = PANEL_TOP_PADDING, bottom = PANEL_BOTTOM_PADDING),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(CODE_TO_TEXT_GAP),
    ) {
        if (bitmap != null) {
            Image(
                painter = BitmapPainter(bitmap.asImageBitmap()),
                contentDescription = stringResource(barcode.format.spokenName()),
                modifier = codeSize,
            )
        } else {
            // Same size as the code, and described, so a code that cannot be drawn is not a silent blank.
            Spacer(codeSize.semantics { contentDescription = BARCODE_RENDER_FAILURE_DESCRIPTION })
        }
        barcode.altText?.takeIf { it.isNotBlank() }?.let { altText ->
            Text(
                text = isolated(altText),
                style = MaterialTheme.typography.labelSmall,
                color = CODE_PANEL_INK,
                textAlign = TextAlign.Center,
                // Cut short of the code above it: a mark stacked on this text must not add ink to the symbol.
                modifier = Modifier.padding(horizontal = ALT_TEXT_INSET).clipToOwnSlot(above = ALT_TEXT_RISE),
            )
        }
    }
}

@StringRes
private fun BarcodeFormat.spokenName(): Int =
    when (this) {
        BarcodeFormat.QR -> R.string.pass_code_qr
        BarcodeFormat.Aztec -> R.string.pass_code_aztec
        BarcodeFormat.PDF417, BarcodeFormat.Code128 -> R.string.pass_code_barcode
    }

/** The ink of a code's `altText` on the white panel: fixed, never a pass colour or a theme token. */
internal val CODE_PANEL_INK: Color = Color.Black

private val PANEL_RADIUS = 12.dp
private val PANEL_TOP_PADDING = 14.dp
private val PANEL_BOTTOM_PADDING = 10.dp
private val CODE_TO_TEXT_GAP = 6.dp
private val ALT_TEXT_RISE = 4.dp
private val ALT_TEXT_INSET = 12.dp

package `is`.walt.passes.ui.internal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.ui.minSizeDp
import `is`.walt.passes.ui.rememberPassBarcodeBitmap

/** A pass's code on the face: the symbol at `BarcodeView`'s minimum size on [CodePanel], its `altText` under it. */
@Composable
internal fun PassCodePanel(barcode: Barcode, modifier: Modifier = Modifier) {
    val bitmap = rememberPassBarcodeBitmap(barcode)
    CodePanel(
        codeSizeDp = barcode.format.minSizeDp(),
        text = barcode.altText?.takeIf { it.isNotBlank() },
        textStyle = MaterialTheme.typography.labelSmall,
        modifier = modifier.testTag(PassFaceTags.CODE_PANEL),
    ) { codeSize ->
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
    }
}

package `is`.walt.passes.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat as ZxingFormat
import com.google.zxing.common.BitMatrix
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.ui.internal.encodePassBarcodeMatrix

/**
 * [barcode]'s symbol at no less than 240 x 240 dp (QR, Aztec) or 320 x 96 dp (PDF417, Code 128), with its `altText`
 * under it. A message that cannot be encoded as declared draws a blank of that size, never an altered payload.
 */
@Composable
public fun BarcodeView(
    barcode: Barcode,
    modifier: Modifier = Modifier,
) {
    val (minWidthDp, minHeightDp) = barcode.format.minSizeDp()
    val bitmap = rememberPassBarcodeBitmap(barcode)

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (bitmap != null) {
            Image(
                painter = BitmapPainter(bitmap.asImageBitmap()),
                contentDescription = barcode.altText,
                modifier = Modifier.defaultMinSize(
                    minWidth = minWidthDp.dp,
                    minHeight = minHeightDp.dp,
                ),
            )
        } else {
            Spacer(Modifier.defaultMinSize(minWidth = minWidthDp.dp, minHeight = minHeightDp.dp))
        }

        if (!barcode.altText.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = barcode.altText!!,
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/** The smallest size, in dp, a symbol of this format is drawn at: wide enough to scan at gate distance. */
internal fun BarcodeFormat.minSizeDp(): Pair<Int, Int> =
    when (this) {
        BarcodeFormat.QR, BarcodeFormat.Aztec -> 240 to 240
        BarcodeFormat.PDF417, BarcodeFormat.Code128 -> 320 to 96
    }

/** [barcode]'s symbol, three pixels to the dp of its minimum size, or null when its message cannot be encoded. */
@Composable
internal fun rememberPassBarcodeBitmap(barcode: Barcode): Bitmap? {
    val zxingFormat = barcode.format.toZxing()
    val (minWidthDp, minHeightDp) = barcode.format.minSizeDp()
    return remember(barcode.message, barcode.messageEncoding, zxingFormat) {
        encodePassBarcodeMatrix(
            message = barcode.message,
            messageEncoding = barcode.messageEncoding,
            format = zxingFormat,
            widthPx = minWidthDp * BITMAP_PIXELS_PER_DP,
            heightPx = minHeightDp * BITMAP_PIXELS_PER_DP,
        )?.toBitmap()
    }
}

private const val BITMAP_PIXELS_PER_DP = 3

private fun BitMatrix.toBitmap(): Bitmap {
    val width = this.width
    val height = this.height
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val rowOffset = y * width
        for (x in 0 until width) {
            pixels[rowOffset + x] = if (get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
}

private fun BarcodeFormat.toZxing(): ZxingFormat = when (this) {
    BarcodeFormat.QR -> ZxingFormat.QR_CODE
    BarcodeFormat.PDF417 -> ZxingFormat.PDF_417
    BarcodeFormat.Aztec -> ZxingFormat.AZTEC
    BarcodeFormat.Code128 -> ZxingFormat.CODE_128
}

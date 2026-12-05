package `is`.walt.passes.ui.internal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import `is`.walt.passes.ui.ImageRenderBounds
import `is`.walt.passes.ui.PassImage

/**
 * What `rememberPassImage` gave, in the slot [modifier] sizes: fitted, or under [ContentScale.Crop] filling it, clipped
 * to it, with no description. A pending or refused image draws nothing at the same size.
 */
@Composable
internal fun PassFaceImage(
    image: PassImage?,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val bitmap = (image as? PassImage.Decoded)?.bitmap
    if (bitmap == null) {
        Spacer(modifier)
        return
    }
    Image(
        painter = remember(bitmap) { BitmapPainter(bitmap.asImageBitmap()) },
        contentDescription = null,
        modifier = modifier.clipToBounds(),
        alignment = alignment,
        contentScale = contentScale,
    )
}

/**
 * Decode bounds for a slot of [width] by [height] on this screen: twice its pixels, so that an image decoded at a
 * whole-number division still covers the slot, and never over [ImageRenderBounds.Default].
 */
internal fun faceImageBounds(width: Dp, height: Dp, density: Density): ImageRenderBounds {
    val default = ImageRenderBounds.Default
    return with(density) {
        ImageRenderBounds(
            maxWidthPx = (width.toPx() * DECODE_OVERSAMPLE).toInt().coerceIn(1, default.maxWidthPx),
            maxHeightPx = (height.toPx() * DECODE_OVERSAMPLE).toInt().coerceIn(1, default.maxHeightPx),
        )
    }
}

private const val DECODE_OVERSAMPLE = 2

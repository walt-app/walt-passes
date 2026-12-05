package `is`.walt.passes.ui.internal

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.pickImage
import `is`.walt.passes.ui.ImageRenderBounds
import `is`.walt.passes.ui.PassImage

/**
 * What `rememberPassImage` gave, in the slot [modifier] sizes: fitted, or under [ContentScale.Crop] filling it, clipped
 * to it, with no description, and without its colours on a [washed] face. A pending or refused image draws nothing.
 */
@Composable
internal fun PassFaceImage(
    image: PassImage?,
    washed: Boolean,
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
        // Filtered, stated here because drawing a small decode scaled up with filtering is the background's blur.
        painter = remember(bitmap) { BitmapPainter(bitmap.asImageBitmap(), filterQuality = FilterQuality.Low) },
        contentDescription = null,
        modifier = modifier.sizedByItsSlotAlone().clipToBounds(),
        alignment = alignment,
        contentScale = contentScale,
        // Applied as the decoded bitmap is drawn, so the cache holds the decode alone.
        colorFilter = if (washed) WASHED_IMAGE else null,
    )
}

/**
 * Gives what follows the size the slot's modifiers fixed, and none on an axis they left open, as an empty slot has.
 * An image left to size itself takes its picture's, which under a crop can be wider than a layout can hold.
 */
private fun Modifier.sizedByItsSlotAlone(): Modifier =
    layout { measurable, constraints ->
        val width = if (constraints.hasFixedWidth) constraints.maxWidth else 0
        val height = if (constraints.hasFixedHeight) constraints.maxHeight else 0
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(width, height) { placeable.place(0, 0) }
    }

/**
 * The image of [kind] this pass's face draws, or null when it has none or its style draws none: the one table of
 * the roles each style draws. A strip rules out an event ticket's background and thumbnail, drawn or refused.
 */
internal fun Pass.faceImage(kind: ImageKind, locale: PassLocale, density: Float): ImageBytes? {
    fun insteadOfAStrip() = type == PassType.EventTicket && pickImage(ImageKind.Strip, locale, density) == null
    val drawn =
        when (kind) {
            ImageKind.Logo, ImageKind.Icon -> true
            ImageKind.Footer -> type == PassType.BoardingPass
            ImageKind.Strip -> type == PassType.EventTicket || type == PassType.StoreCard || type == PassType.Coupon
            ImageKind.Thumbnail -> type == PassType.Generic || insteadOfAStrip()
            ImageKind.Background -> insteadOfAStrip()
        }
    return if (drawn) pickImage(kind, locale, density)?.bytes else null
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

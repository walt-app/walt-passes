package `is`.walt.passes.ui

import android.graphics.Bitmap
import android.graphics.ColorSpace
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.PngColorSpace
import `is`.walt.passes.core.PngDecodeResult
import `is`.walt.passes.core.PngDecoder
import `is`.walt.passes.core.PngRefusal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer

/**
 * A host's one path from pass image bytes, or a document's stored thumbnail, to pixels: a PNG decoded in Kotlin to at
 * most [bounds], kept in [cache] if given. A refusal draws nothing and reports to [telemetry].
 */
@Composable
@Suppress("LongParameterList")
public fun BoundedImage(
    bytes: ImageBytes,
    contentDescription: String?,
    telemetry: UiTelemetryGuard,
    modifier: Modifier = Modifier,
    bounds: ImageRenderBounds = ImageRenderBounds.Default,
    cache: PassImageCache? = null,
) {
    val bitmap = (rememberPassImage(bytes, bounds, cache, telemetry) as? PassImage.Decoded)?.bitmap
    if (bitmap != null) {
        Image(
            painter = BitmapPainter(bitmap.asImageBitmap()),
            contentDescription = contentDescription,
            modifier = modifier,
        )
    } else {
        Spacer(modifier)
    }
}

/**
 * The load behind every pass image the kernel draws, [BoundedImage]'s and the pass face's: null while it decodes,
 * then the bitmap or the refusal, which is reported to [telemetry] each time this enters composition with it.
 */
@Composable
internal fun rememberPassImage(
    bytes: ImageBytes,
    bounds: ImageRenderBounds,
    cache: PassImageCache?,
    telemetry: UiTelemetryGuard,
): PassImage? {
    // Read during composition, so a cached image draws in the first frame.
    val lookup = remember(bytes, bounds, cache) { cache?.lookup(bytes, bounds) }
    val cached = remember(lookup) { lookup?.cached() }
    var image by remember(bytes, bounds, cache) { mutableStateOf(cached) }

    LaunchedEffect(bytes, bounds, cache) {
        val loaded = cached ?: loadPassImage(bytes, bounds, lookup)
        image = loaded
        if (loaded is PassImage.Refused) telemetry.onImageDecodeRejected(loaded.reason)
    }
    return image
}

/**
 * Pass image decodes running at once in the process. Each holds its output twice while it builds the
 * bitmap, so the first show of a list would otherwise hold that for every visible image.
 */
internal const val DECODE_PARALLELISM: Int = 2

internal val passImageDecodeDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(DECODE_PARALLELISM)

/**
 * Decodes off the caller's thread and keeps the result there, so a decode that has started is kept
 * when its caller leaves. One still queued when its caller leaves never runs.
 */
internal suspend fun loadPassImage(
    bytes: ImageBytes,
    bounds: ImageRenderBounds,
    lookup: PassImageCache.Lookup?,
    dispatcher: CoroutineDispatcher = passImageDecodeDispatcher,
    decode: (ByteArray, ImageRenderBounds) -> PassImage = ::decodePassImage,
): PassImage =
    withContext(dispatcher) {
        // Again here: a decode of the same image queued ahead of this one may have kept it.
        lookup?.cached() ?: decode(bytes.bytes, bounds).let { lookup?.keep(it) ?: it }
    }

/**
 * Source pixel count above which an image is refused from its header, before anything is allocated.
 * Equal to the parser's default cap, so a PNG a default import admits can render.
 */
internal const val MAX_SOURCE_PIXELS: Long = 4096L * 4096L

/** The decode behind [BoundedImage], split out so tests can drive it without a composition. */
internal fun decodePassImage(
    rawBytes: ByteArray,
    bounds: ImageRenderBounds,
): PassImage =
    try {
        when (val result = PngDecoder.decode(rawBytes, bounds.maxWidthPx, bounds.maxHeightPx, MAX_SOURCE_PIXELS)) {
            is PngDecodeResult.Decoded -> PassImage.Decoded(result.toBitmap())
            is PngDecodeResult.Refused -> PassImage.Refused(result.reason.toRejection())
        }
    } catch (_: RuntimeException) {
        PassImage.Refused(ImageDecodeRejection.Other)
    }

private fun PngDecodeResult.Decoded.toBitmap(): Bitmap {
    val bitmap =
        try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, hasAlpha, colorSpace.toPlatform())
        } catch (_: IllegalArgumentException) {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888, hasAlpha, ColorSpace.get(ColorSpace.Named.SRGB))
        }
    // A copy, not a conversion: the pixels stay in the colour space the bitmap is tagged with.
    return bitmap.apply { copyPixelsFromBuffer(ByteBuffer.wrap(premultipliedRgba)) }
}

/** The platform's named space when the numbers match one, as its own decode reports; sRGB for numbers it refuses. */
internal fun PngColorSpace.toPlatform(): ColorSpace {
    val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
    return when (this) {
        PngColorSpace.Srgb -> srgb
        is PngColorSpace.Rgb ->
            try {
                val t = transfer
                val parameters = ColorSpace.Rgb.TransferParameters(t.a, t.b, t.c, t.d, t.e, t.f, t.g)
                ColorSpace.match(toXyzD50, parameters) ?: ColorSpace.Rgb(UNNAMED_SPACE, toXyzD50, parameters)
            } catch (_: IllegalArgumentException) {
                srgb
            }
    }
}

private fun PngRefusal.toRejection(): ImageDecodeRejection =
    when (this) {
        PngRefusal.NotPng -> ImageDecodeRejection.NotPng
        PngRefusal.ExceedsArea -> ImageDecodeRejection.ExceedsArea
        PngRefusal.Malformed -> ImageDecodeRejection.Malformed
    }

private const val UNNAMED_SPACE = "PNG"

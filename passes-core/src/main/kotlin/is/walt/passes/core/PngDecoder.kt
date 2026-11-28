package `is`.walt.passes.core

import `is`.walt.passes.core.internal.png.Sampling
import `is`.walt.passes.core.internal.png.decodeImage

/**
 * A PNG decoder written in Kotlin, so that no native image codec reads the bytes. Every input ends
 * in pixels or a [PngRefusal]. The platform's zlib, behind [java.util.zip.Inflater], inflates the data.
 */
public object PngDecoder {
    /** The longest side decoded. A longer one is refused as [PngRefusal.ExceedsArea], which bounds a row's buffer. */
    public const val MAX_SIDE_PX: Int = 65_535

    /**
     * Decodes [bytes] at their size divided by the smallest whole number that fits [maxWidthPx] x
     * [maxHeightPx], keeping the middle pixel of each block. More than [maxSourcePixels] is refused from the header.
     */
    public fun decode(
        bytes: ByteArray,
        maxWidthPx: Int,
        maxHeightPx: Int,
        maxSourcePixels: Long,
    ): PngDecodeResult {
        require(maxWidthPx > 0 && maxHeightPx > 0) { "The box must be positive" }
        val header = PngHeader.read(bytes)
        return when {
            header == null -> PngDecodeResult.Refused(PngRefusal.NotPng)
            header.exceedsCaps(maxWidthPx, maxHeightPx, maxSourcePixels) ->
                PngDecodeResult.Refused(PngRefusal.ExceedsArea)
            else -> decodeImage(bytes, maxWidthPx, maxHeightPx) ?: PngDecodeResult.Refused(PngRefusal.Malformed)
        }
    }

    // The output is held in one array, so its size is capped as well, for a caller that passes large limits.
    private fun PngHeader.exceedsCaps(
        maxWidthPx: Int,
        maxHeightPx: Int,
        maxSourcePixels: Long,
    ): Boolean {
        val sidesFit = width <= MAX_SIDE_PX && height <= MAX_SIDE_PX && !exceedsPixelCount(maxSourcePixels)
        val output = if (sidesFit) Sampling(width.toInt(), height.toInt(), maxWidthPx, maxHeightPx) else null
        return output == null || output.outWidth.toLong() * output.outHeight * BYTES_PER_PIXEL > Int.MAX_VALUE
    }

    private const val BYTES_PER_PIXEL = 4
}

public sealed interface PngDecodeResult {
    /** [premultipliedRgba] holds 4 bytes a pixel, R G B A with the colour premultiplied by alpha, row by row. */
    public class Decoded internal constructor(
        public val width: Int,
        public val height: Int,
        public val hasAlpha: Boolean,
        public val colorSpace: PngColorSpace,
        public val premultipliedRgba: ByteArray,
    ) : PngDecodeResult

    public data class Refused(public val reason: PngRefusal) : PngDecodeResult
}

/** Not a PNG signature and header; over the pixel ceiling or the side cap; anything else wrong in the file. */
public enum class PngRefusal {
    NotPng,
    ExceedsArea,
    Malformed,
}

/** The colour space a PNG declares, as numbers: no native code parses a profile. */
public sealed interface PngColorSpace {
    public data object Srgb : PngColorSpace

    /** [toXyzD50] maps linear RGB to CIE XYZ under D50, as a 3 x 3 matrix in column-major order. */
    public class Rgb(
        toXyzD50: FloatArray,
        public val transfer: PngTransfer,
    ) : PngColorSpace {
        private val matrix = toXyzD50.copyOf().also { require(it.size == 9) { "A 3 x 3 matrix has 9 values" } }

        public val toXyzD50: FloatArray get() = matrix.copyOf()
    }
}

/** The curve from encoded to linear: Y = (aX + b)^g + e for X >= d, and Y = cX + f below d. */
public data class PngTransfer(
    val a: Double,
    val b: Double,
    val c: Double,
    val d: Double,
    val e: Double,
    val f: Double,
    val g: Double,
)

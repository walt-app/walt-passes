package `is`.walt.passes.core.internal.png

import `is`.walt.passes.core.PngColorSpace
import `is`.walt.passes.core.PngTransfer
import `is`.walt.passes.core.readU32BigEndian

/**
 * The colour space a PNG declares: sRGB when it says so, else a readable profile, else gAMA and
 * cHRM, else sRGB. Nothing here can refuse the image; what cannot be read is passed over.
 */
internal fun colorSpaceOf(
    bytes: ByteArray,
    chunks: PngChunks,
): PngColorSpace =
    if (chunks.srgb != null) {
        PngColorSpace.Srgb
    } else {
        chunks.profile?.let { profileColorSpace(bytes, it) }
            ?: chromaticColorSpace(bytes, chunks.gamma, chunks.chromaticities)
            ?: PngColorSpace.Srgb
    }

/** From gAMA and cHRM; the one missing takes sRGB's value. Null without either, or with values that make no space. */
private fun chromaticColorSpace(
    bytes: ByteArray,
    gamma: Span?,
    chromaticities: Span?,
): PngColorSpace.Rgb? {
    if (gamma == null && chromaticities == null) return null
    val encodingGamma = gamma?.let { readU32BigEndian(bytes, it.start) }
    val transfer =
        when {
            encodingGamma == null -> SRGB_TRANSFER
            encodingGamma == 0L -> null
            else -> pureGamma(PNG_UNIT / encodingGamma)
        }
    val points = chromaticities?.let { span -> DoubleArray(CHRM_VALUES) { pngUnits(bytes, span.start + it * 4) } }
    val matrix = toXyzD50(points ?: SRGB_CHROMATICITIES)
    return if (transfer == null || matrix == null) null else PngColorSpace.Rgb(matrix, transfer)
}

/**
 * RGB to XYZ under D50 from cHRM's order: white x, y, then red, green and blue x, y. Bradford
 * adapts the white point, as the platform's colour spaces do. Null for a point at y = 0 or a singular matrix.
 */
internal fun toXyzD50(points: DoubleArray): FloatArray? {
    val white = xyzOf(points[0], points[1])
    val primaries = (1..3).mapNotNull { xyzOf(points[it * 2], points[it * 2 + 1]) }
    val toXyz = if (white == null || primaries.size < 3) null else scaledToWhite(Matrix3.ofColumns(primaries), white)
    val matrix = white?.let { toXyz?.let { m -> (bradfordToD50(white) * m).toColumnMajorFloats() } }
    return matrix?.takeIf { values -> values.all { it.isFinite() } }
}

/** [primaries] as columns, each scaled so that equal RGB gives [white]. */
private fun scaledToWhite(
    primaries: Matrix3,
    white: DoubleArray,
): Matrix3? = primaries.inverse()?.let { primaries * Matrix3.diagonal(it * white) }

private fun bradfordToD50(white: DoubleArray): Matrix3 =
    BRADFORD_INVERSE * Matrix3.diagonal(ratio(BRADFORD * D50, BRADFORD * white)) * BRADFORD

private fun pngUnits(
    bytes: ByteArray,
    offset: Int,
): Double = readU32BigEndian(bytes, offset) / PNG_UNIT

private fun xyzOf(
    x: Double,
    y: Double,
): DoubleArray? = if (y <= 0.0) null else doubleArrayOf(x / y, 1.0, (1.0 - x - y) / y)

private fun ratio(
    top: DoubleArray,
    bottom: DoubleArray,
): DoubleArray = DoubleArray(3) { top[it] / bottom[it] }

internal fun pureGamma(g: Double): PngTransfer = PngTransfer(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, g)

/** sRGB's piecewise curve, as the platform states it. */
internal val SRGB_TRANSFER =
    PngTransfer(a = 1 / 1.055, b = 0.055 / 1.055, c = 1 / 12.92, d = 0.04045, e = 0.0, f = 0.0, g = 2.4)

// White D65, then red, green and blue, as cHRM orders them.
private val SRGB_CHROMATICITIES = doubleArrayOf(0.3127, 0.3290, 0.64, 0.33, 0.30, 0.60, 0.15, 0.06)

// The platform's D50 white, from x = 0.345704, y = 0.358540.
private val D50 = doubleArrayOf(0.345704 / 0.358540, 1.0, (1.0 - 0.345704 - 0.358540) / 0.358540)

private val BRADFORD =
    Matrix3(
        doubleArrayOf(
            0.8951, 0.2664, -0.1614,
            -0.7502, 1.7135, 0.0367,
            0.0389, -0.0685, 1.0296,
        ),
    )

private val BRADFORD_INVERSE = requireNotNull(BRADFORD.inverse())

private const val PNG_UNIT = 100_000.0
private const val CHRM_VALUES = 8

/** A 3 x 3 matrix held row by row. */
internal class Matrix3(
    private val m: DoubleArray,
) {
    operator fun times(other: Matrix3): Matrix3 =
        Matrix3(DoubleArray(9) { i -> (0 until 3).sumOf { k -> m[i / 3 * 3 + k] * other.m[k * 3 + i % 3] } })

    operator fun times(v: DoubleArray): DoubleArray {
        val rows = 0 until 3
        return DoubleArray(3) { r -> rows.sumOf { m[r * 3 + it] * v[it] } }
    }

    fun inverse(): Matrix3? {
        val cofactors =
            DoubleArray(9) { i ->
                val r = i / 3
                val c = i % 3
                val (top, bottom) = (0 until 3).filter { it != r }.map { it * 3 }
                val (left, right) = (0 until 3).filter { it != c }
                val minor = m[top + left] * m[bottom + right] - m[top + right] * m[bottom + left]
                if ((r + c) % 2 == 0) minor else -minor
            }
        val determinant = (0 until 3).sumOf { m[it] * cofactors[it] }
        val invertible = kotlin.math.abs(determinant) > SINGULAR && determinant.isFinite()
        // The inverse is the transposed cofactor matrix over the determinant.
        return if (invertible) Matrix3(DoubleArray(9) { i -> cofactors[i % 3 * 3 + i / 3] / determinant }) else null
    }

    fun toColumnMajorFloats(): FloatArray = FloatArray(9) { i -> m[i % 3 * 3 + i / 3].toFloat() }

    companion object {
        fun ofColumns(columns: List<DoubleArray>): Matrix3 = Matrix3(DoubleArray(9) { i -> columns[i % 3][i / 3] })

        fun diagonal(v: DoubleArray): Matrix3 = Matrix3(doubleArrayOf(v[0], 0.0, 0.0, 0.0, v[1], 0.0, 0.0, 0.0, v[2]))

        private const val SINGULAR = 1e-12
    }
}

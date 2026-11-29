package `is`.walt.passes.core.internal.png

import `is`.walt.passes.core.PngColorSpace
import `is`.walt.passes.core.PngTransfer
import `is`.walt.passes.core.readU32BigEndian

/**
 * The colour space a PNG declares, in the format's order: a readable profile, else an sRGB chunk, else gAMA and
 * cHRM, else sRGB. Nothing here can refuse the image; what cannot be read is passed over.
 */
internal fun colorSpaceOf(
    bytes: ByteArray,
    chunks: PngChunks,
): PngColorSpace =
    chunks.profile?.let { profileColorSpace(bytes, it) }
        ?: chunks.srgb?.let { PngColorSpace.Srgb }
        ?: chromaticColorSpace(bytes, chunks.gamma, chunks.chromaticities)
        ?: PngColorSpace.Srgb

/** From gAMA and cHRM, each taking sRGB's value when missing or unusable. Null when neither is usable. */
private fun chromaticColorSpace(
    bytes: ByteArray,
    gamma: Span?,
    chromaticities: Span?,
): PngColorSpace.Rgb? {
    val transfer = gamma?.let { readU32BigEndian(bytes, it.start) }?.takeIf { it > 0 }?.let { pureGamma(PNG_UNIT / it) }
    val points = chromaticities?.let { span -> DoubleArray(CHRM_VALUES) { pngUnits(bytes, span.start + it * 4) } }
    val matrix = points?.let(::toXyzD50)?.takeIf { plausibleRgb(it, SRGB_TRANSFER) != null }
    return if (transfer == null && matrix == null) null else plausibleRgb(matrix ?: SRGB_D50, transfer ?: SRGB_TRANSFER)
}

/**
 * A space only when its numbers could be a display's: a finite, invertible matrix that maps white to D50, as ICC
 * and cHRM spaces do, and an increasing curve. Anything else stays away from the platform's colour code.
 */
internal fun plausibleRgb(
    matrix: FloatArray,
    transfer: PngTransfer,
): PngColorSpace.Rgb? {
    val values = matrix.map { it.toDouble() }
    val bounded = values.all { it.isFinite() && kotlin.math.abs(it) <= MAX_COLORANT }
    val white = (0 until 3).map { row -> values[row] + values[row + 3] + values[row + 6] }
    val whiteIsD50 = (0 until 3).all { kotlin.math.abs(white[it] - D50[it]) <= WHITE_TOLERANCE }
    val columns = (0 until 3).map { values.subList(it * 3, it * 3 + 3).toDoubleArray() }
    // A colorant with no luminance has no chromaticity, which the platform divides by.
    val luminous = columns.all { it[1] > 0.0 && it.sum() > 0.0 }
    val invertible = bounded && whiteIsD50 && luminous && Matrix3.ofColumns(columns).inverse() != null
    return if (invertible && transfer.isIncreasing()) PngColorSpace.Rgb(matrix, transfer) else null
}

/** The platform's own checks on a curve, and a gamma above 0, which also keeps out the values it reads as HDR. */
private fun PngTransfer.isIncreasing(): Boolean {
    val finite = listOf(a, b, c, d, e, f, g).all { it.isFinite() }
    val constant = d == 0.0 && a == 0.0 || d >= 1.0 && c == 0.0 || a == 0.0 && c == 0.0
    return finite && d in 0.0..1.0 && !constant && a >= 0.0 && c >= 0.0 && g > 0.0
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

private val SRGB_D50 = requireNotNull(toXyzD50(SRGB_CHROMATICITIES))

// Display colorants sit well inside this; white may differ from D50 by rounding in a profile.
private const val MAX_COLORANT = 2.0
private const val WHITE_TOLERANCE = 0.05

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

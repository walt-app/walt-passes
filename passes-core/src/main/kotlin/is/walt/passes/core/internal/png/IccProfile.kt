package `is`.walt.passes.core.internal.png

import `is`.walt.passes.core.PngColorSpace
import `is`.walt.passes.core.PngTransfer
import `is`.walt.passes.core.U32_BYTES
import `is`.walt.passes.core.readU32BigEndian
import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * An iCCP chunk's profile read as a matrix and one tone curve, the shape of RGB display profiles.
 * Null for anything else, which the decode then passes over. A sampled curve is read as sRGB's.
 */
internal fun profileColorSpace(
    bytes: ByteArray,
    chunk: Span,
): PngColorSpace.Rgb? = inflatedProfile(bytes, chunk)?.let(::matrixAndCurve)

/** The profile of an iCCP chunk: a name, its terminator, method 0, then one whole stream within the cap. */
private fun inflatedProfile(
    bytes: ByteArray,
    chunk: Span,
): ByteArray? {
    val nameEnd =
        (0 until minOf(chunk.length, MAX_PROFILE_NAME_BYTES + 1)).firstOrNull { bytes[chunk.start + it] == NUL }
    val streamStart = nameEnd?.plus(2)?.takeIf { it <= chunk.length && bytes[chunk.start + nameEnd + 1] == DEFLATE }
    val profile = streamStart?.let { inflateWhole(bytes, chunk.start + it, chunk.length - it) }
    // A profile opens with its own length; one that declares another is not a profile.
    return profile?.takeIf { it.size >= U32_BYTES && readU32BigEndian(it, 0) == it.size.toLong() }
}

/** One whole stream with nothing after it, inflating to at most [MAX_PROFILE_BYTES]; null otherwise. */
private fun inflateWhole(
    bytes: ByteArray,
    start: Int,
    length: Int,
): ByteArray? {
    val inflater = Inflater()
    return try {
        inflater.setInput(bytes, start, length)
        val out = ByteArrayOutputStream()
        val scratch = ByteArray(INFLATE_SCRATCH_BYTES)
        var count = inflater.inflate(scratch)
        // Zero means the stream ended, was cut short, or asks for a dictionary.
        while (count > 0 && out.size() <= MAX_PROFILE_BYTES) {
            out.write(scratch, 0, count)
            count = inflater.inflate(scratch)
        }
        out.takeIf { inflater.finished() && inflater.remaining == 0 && it.size() <= MAX_PROFILE_BYTES }?.toByteArray()
    } catch (_: DataFormatException) {
        null
    } finally {
        inflater.end()
    }
}

private fun matrixAndCurve(profile: ByteArray): PngColorSpace.Rgb? {
    val isRgbToXyz =
        profile.size >= TAG_TABLE_OFFSET &&
            readU32BigEndian(profile, COLOUR_SPACE_OFFSET) == RGB_SPACE &&
            readU32BigEndian(profile, PCS_OFFSET) == XYZ_TYPE
    val tags = if (isRgbToXyz) tagTable(profile) else null
    val columns = tags?.let { found -> COLUMN_TAGS.mapNotNull { found[it]?.let { tag -> xyzOf(profile, tag) } } }
    val curves = tags?.let { found -> CURVE_TAGS.mapNotNull { found[it] } }
    val curve = curves?.takeIf { it.size == CURVE_TAGS.size && sameData(profile, it) }?.let { curveOf(profile, it[0]) }
    return if (columns?.size != COLUMN_TAGS.size || curve == null) {
        null
    } else {
        plausibleRgb(FloatArray(9) { i -> columns[i / 3][i % 3].toFloat() }, curve)
    }
}

/** Each tag's first entry, kept only when it lies inside the profile. Null for a table that does not fit. */
private fun tagTable(profile: ByteArray): Map<Int, Span>? {
    val count = readU32BigEndian(profile, TAG_TABLE_OFFSET - U32_BYTES)
    val fits = count <= (profile.size - TAG_TABLE_OFFSET) / TAG_ENTRY_BYTES
    return if (!fits) {
        null
    } else {
        val tags = HashMap<Int, Span>()
        for (entry in 0 until count.toInt()) {
            val at = TAG_TABLE_OFFSET + entry * TAG_ENTRY_BYTES
            val offset = readU32BigEndian(profile, at + U32_BYTES)
            val size = readU32BigEndian(profile, at + 2 * U32_BYTES)
            val inside = offset + size <= profile.size
            if (inside) tags.putIfAbsent(readU32BigEndian(profile, at).toInt(), Span(offset.toInt(), size.toInt()))
        }
        tags
    }
}

private fun xyzOf(
    profile: ByteArray,
    tag: Span,
): DoubleArray? =
    if (tag.length < XYZ_TAG_BYTES || readU32BigEndian(profile, tag.start) != XYZ_TYPE) {
        null
    } else {
        DoubleArray(3) { s15Fixed16(profile, tag.start + TAG_DATA_OFFSET + it * U32_BYTES) }
    }

private fun sameData(
    profile: ByteArray,
    tags: List<Span>,
): Boolean {
    val first = tags[0]
    return tags.all { tag ->
        tag.length == first.length && (0 until tag.length).all { profile[tag.start + it] == profile[first.start + it] }
    }
}

private fun curveOf(
    profile: ByteArray,
    tag: Span,
): PngTransfer? {
    val type = if (tag.length >= TAG_DATA_OFFSET + U32_BYTES) readU32BigEndian(profile, tag.start) else null
    val curve =
        when (type) {
            CURVE_TYPE -> sampledCurve(profile, tag)
            PARAMETRIC_TYPE -> parametricCurve(profile, tag)
            else -> null
        }
    return curve?.takeIf { listOf(it.a, it.b, it.c, it.d, it.e, it.f, it.g).all(Double::isFinite) }
}

/** A curv tag: no entries is the identity, one is a gamma in u8.8, more is a table read as sRGB's curve. */
private fun sampledCurve(
    profile: ByteArray,
    tag: Span,
): PngTransfer? {
    val entries = readU32BigEndian(profile, tag.start + TAG_DATA_OFFSET)
    val fits = entries <= (tag.length - TAG_DATA_OFFSET - U32_BYTES) / 2
    return when {
        !fits -> null
        entries == 0L -> pureGamma(1.0)
        entries == 1L -> pureGamma(u16(profile, tag.start + TAG_DATA_OFFSET + U32_BYTES) / U8_FIXED_8_UNIT)
        else -> SRGB_TRANSFER
    }
}

/** A para tag, functions 0 to 4, in the form Y = (aX + b)^g + e for X >= d, cX + f below. */
private fun parametricCurve(
    profile: ByteArray,
    tag: Span,
): PngTransfer? {
    val function = u16(profile, tag.start + TAG_DATA_OFFSET)
    val count = PARAMETER_COUNTS.getOrNull(function)
    val fits = count != null && tag.length >= TAG_DATA_OFFSET + U32_BYTES + count * U32_BYTES
    val start = tag.start + PARAMETERS_OFFSET
    val p = if (fits) DoubleArray(requireNotNull(count)) { s15Fixed16(profile, start + it * U32_BYTES) } else null
    return p?.let {
        // The linear part is never reached when the break is below 0.
        val breakPoint = if (function == 1 || function == 2) maxOf(0.0, -it[2] / it[1]) else 0.0
        when (function) {
            0 -> pureGamma(it[0])
            1 -> PngTransfer(a = it[1], b = it[2], c = 0.0, d = breakPoint, e = 0.0, f = 0.0, g = it[0])
            2 -> PngTransfer(a = it[1], b = it[2], c = 0.0, d = breakPoint, e = it[3], f = it[3], g = it[0])
            3 -> PngTransfer(a = it[1], b = it[2], c = it[3], d = it[4], e = 0.0, f = 0.0, g = it[0])
            else -> PngTransfer(a = it[1], b = it[2], c = it[3], d = it[4], e = it[5], f = it[6], g = it[0])
        }
    }
}

private fun s15Fixed16(
    bytes: ByteArray,
    offset: Int,
): Double = readU32BigEndian(bytes, offset).toInt() / S15_FIXED_16_UNIT

private fun u16(
    bytes: ByteArray,
    offset: Int,
): Int = bytes[offset].unsigned() shl Byte.SIZE_BITS or bytes[offset + 1].unsigned()

private fun signature(name: String): Long = readU32BigEndian(name.toByteArray(Charsets.US_ASCII), 0)

/** The most a kept profile inflates to. A larger one is passed over. */
internal const val MAX_PROFILE_BYTES: Int = 256 * 1024

// The cap, with room for the name, the stream's framing and a profile stored uncompressed.
internal const val MAX_PROFILE_CHUNK_BYTES: Int = MAX_PROFILE_BYTES + 1024

private val RGB_SPACE = signature("RGB ")
private val XYZ_TYPE = signature("XYZ ")
private val CURVE_TYPE = signature("curv")
private val PARAMETRIC_TYPE = signature("para")
private val COLUMN_TAGS = listOf("rXYZ", "gXYZ", "bXYZ").map { signature(it).toInt() }
private val CURVE_TAGS = listOf("rTRC", "gTRC", "bTRC").map { signature(it).toInt() }
private val PARAMETER_COUNTS = listOf(1, 3, 4, 5, 7)

private const val COLOUR_SPACE_OFFSET = 16
private const val PCS_OFFSET = 20
private const val TAG_TABLE_OFFSET = 132
private const val TAG_ENTRY_BYTES = 12
private const val TAG_DATA_OFFSET = 8
private const val PARAMETERS_OFFSET = 12
private const val XYZ_TAG_BYTES = 20
private const val S15_FIXED_16_UNIT = 65_536.0
private const val U8_FIXED_8_UNIT = 256.0
private const val MAX_PROFILE_NAME_BYTES = 79
private const val INFLATE_SCRATCH_BYTES = 8 * 1024
private const val NUL: Byte = 0
private const val DEFLATE: Byte = 0

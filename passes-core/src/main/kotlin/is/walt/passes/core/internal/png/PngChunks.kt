package `is`.walt.passes.core.internal.png

import `is`.walt.passes.core.U32_BYTES
import `is`.walt.passes.core.readU32BigEndian

/** Where one chunk's data sits in the file. */
internal class Span(
    val start: Int,
    val length: Int,
)

/** The IHDR fields the decode reads. Sides are already held to the side cap, so they fit an [Int]. */
internal class Ihdr(
    val width: Int,
    val height: Int,
    val bitDepth: Int,
    val colourType: Int,
    val interlaced: Boolean,
) {
    val channels: Int get() = CHANNELS.getValue(colourType)
    val bitsPerPixel: Int get() = channels * bitDepth

    companion object {
        /** Null for a colour type, bit depth, compression, filter or interlace method the format does not define. */
        fun read(bytes: ByteArray): Ihdr? {
            val colourType = bytes[COLOUR_TYPE_OFFSET].toInt()
            val bitDepth = bytes[BIT_DEPTH_OFFSET].toInt()
            val interlace = bytes[INTERLACE_OFFSET].toInt()
            val defined =
                ALLOWED_DEPTHS[colourType]?.contains(bitDepth) == true &&
                    bytes[COMPRESSION_OFFSET].toInt() == 0 &&
                    bytes[FILTER_OFFSET].toInt() == 0 &&
                    interlace in 0..1
            return if (!defined) {
                null
            } else {
                Ihdr(
                    width = readU32BigEndian(bytes, WIDTH_OFFSET).toInt(),
                    height = readU32BigEndian(bytes, HEIGHT_OFFSET).toInt(),
                    bitDepth = bitDepth,
                    colourType = colourType,
                    interlaced = interlace == 1,
                )
            }
        }
    }
}

/** What the decode needs from the chunks ahead of a PNG's image data, and where its first IDAT chunk starts. */
internal class PngChunks(
    val header: Ihdr,
    private val kept: Map<Int, Span>,
    val imageDataStart: Int,
) {
    val palette: Span? get() = kept[PLTE]
    val transparency: Span? get() = kept[TRNS]
    val srgb: Span? get() = kept[SRGB]
    val gamma: Span? get() = kept[GAMA]
    val chromaticities: Span? get() = kept[CHRM]
    val profile: Span? get() = kept[ICCP]
}

/**
 * Walks [bytes] from the chunk after IHDR to the first IDAT chunk. Each kept kind is decided by its first chunk
 * alone, and other kinds are not remembered. Null without image data or with an undefined header.
 */
internal fun readChunks(bytes: ByteArray): PngChunks? {
    val header = Ihdr.read(bytes) ?: return null
    val decided = HashSet<Int>()
    val kept = HashMap<Int, Span>()
    var offset: Int? = FIRST_CHUNK_OFFSET
    var imageDataStart: Int? = null
    while (offset != null && imageDataStart == null) {
        val chunk = chunkAt(bytes, offset)
        when {
            chunk == null || chunk.type == IEND -> offset = null
            chunk.type == IDAT -> imageDataStart = offset
            else -> {
                val lengths = KEPT_LENGTHS[chunk.type]
                val first = lengths != null && decided.add(chunk.type)
                if (first && chunk.data.length in requireNotNull(lengths)) kept[chunk.type] = chunk.data
                offset = chunk.end
            }
        }
    }
    return imageDataStart?.let { PngChunks(header, kept, it) }
}

/** The IDAT chunk at [offset], or null for another kind, or bytes that end inside it. */
internal fun imageDataChunkAt(
    bytes: ByteArray,
    offset: Int,
): Chunk? = chunkAt(bytes, offset)?.takeIf { it.type == IDAT }

internal class Chunk(
    val type: Int,
    val data: Span,
) {
    val end: Int get() = data.start + data.length + U32_BYTES
}

/** The chunk at [offset], or null when [bytes] end before its declared end. Its CRC is never read. */
private fun chunkAt(
    bytes: ByteArray,
    offset: Int,
): Chunk? {
    val room = bytes.size.toLong() - offset - CHUNK_HEADER_BYTES - U32_BYTES
    // The length is an unsigned 32-bit value, compared as a Long so that it cannot wrap.
    val length = if (room < 0) null else readU32BigEndian(bytes, offset).takeIf { it <= room }
    return length?.let {
        Chunk(
            type = readU32BigEndian(bytes, offset + U32_BYTES).toInt(),
            data = Span(offset + CHUNK_HEADER_BYTES, it.toInt()),
        )
    }
}

internal fun chunkType(name: String): Int = readU32BigEndian(name.toByteArray(Charsets.US_ASCII), 0).toInt()

internal const val GREY = 0
internal const val RGB = 2
internal const val PALETTE = 3
internal const val GREY_ALPHA = 4
internal const val RGBA = 6

private val CHANNELS = mapOf(GREY to 1, RGB to 3, PALETTE to 1, GREY_ALPHA to 2, RGBA to 4)
private val ALLOWED_DEPTHS =
    mapOf(
        GREY to setOf(1, 2, 4, 8, 16),
        RGB to setOf(8, 16),
        PALETTE to setOf(1, 2, 4, 8),
        GREY_ALPHA to setOf(8, 16),
        RGBA to setOf(8, 16),
    )

private val IDAT = chunkType("IDAT")
private val IEND = chunkType("IEND")
private val PLTE = chunkType("PLTE")
private val TRNS = chunkType("tRNS")
private val SRGB = chunkType("sRGB")
private val GAMA = chunkType("gAMA")
private val CHRM = chunkType("cHRM")
private val ICCP = chunkType("iCCP")

// The data lengths the format sets each kind; a profile chunk is capped at the profile cap plus framing.
private val KEPT_LENGTHS: Map<Int, IntRange> =
    mapOf(
        PLTE to 3..768,
        TRNS to 1..256,
        SRGB to 1..1,
        GAMA to 4..4,
        CHRM to 32..32,
        ICCP to 0..MAX_PROFILE_CHUNK_BYTES,
    )

private const val CHUNK_HEADER_BYTES = 2 * U32_BYTES
private const val WIDTH_OFFSET = 16
private const val HEIGHT_OFFSET = 20
private const val BIT_DEPTH_OFFSET = 24
private const val COLOUR_TYPE_OFFSET = 25
private const val COMPRESSION_OFFSET = 26
private const val FILTER_OFFSET = 27
private const val INTERLACE_OFFSET = 28

// Signature, then the IHDR chunk's length, type, 13 bytes of data and CRC.
private const val FIRST_CHUNK_OFFSET = 33

package `is`.walt.passes.core.internal.png

/** Turns one pixel of an unfiltered row into 8-bit premultiplied RGBA, by colour type and bit depth. */
internal class PixelFormat private constructor(
    private val header: Ihdr,
    // Premultiplied RGBA for each of 256 indices; an index past the palette is opaque black.
    private val palette: ByteArray,
    // The raw sample, or samples packed 16 bits apart, that tRNS makes transparent; -1 for none.
    private val transparentKey: Long,
    val hasAlpha: Boolean,
) {
    private val depth = header.bitDepth
    private val channels = header.channels
    private val opaque8 = depth == EIGHT && transparentKey == NO_KEY

    /** Writes each kept pixel of [row]: output column then pass column, in pairs, in [columns]. */
    fun writeRow(
        row: ByteArray,
        columns: IntArray,
        out: ByteArray,
        outRowStart: Int,
    ) {
        when {
            depth == EIGHT && header.colourType == RGBA -> writeRgba8Row(row, columns, out, outRowStart)
            depth == EIGHT && header.colourType == PALETTE -> writePalette8Row(row, columns, out, outRowStart, palette)
            opaque8 && header.colourType == RGB -> writeRgb8Row(row, columns, out, outRowStart)
            opaque8 && header.colourType == GREY -> writeGrey8Row(row, columns, out, outRowStart)
            else -> forEachKept(columns) { outColumn, column -> write(row, column, out, outRowStart + outColumn) }
        }
    }

    /** Writes pixel [column] of [row] to output pixel [outPixel]. */
    private fun write(
        row: ByteArray,
        column: Int,
        out: ByteArray,
        outPixel: Int,
    ) {
        val at = outPixel * RGBA_BYTES
        when (header.colourType) {
            GREY -> writeGrey(row, column, out, at)
            RGB -> writeRgb(row, column, out, at)
            PALETTE -> {
                val entry = sample(row, column) * RGBA_BYTES
                palette.copyInto(out, at, entry, entry + RGBA_BYTES)
            }
            GREY_ALPHA -> {
                val grey = to8(sample(row, column * 2))
                out.putPremultiplied(at, grey, grey, grey, to8(sample(row, column * 2 + 1)))
            }
            else -> {
                val first = column * channels
                val red = to8(sample(row, first))
                val green = to8(sample(row, first + 1))
                out.putPremultiplied(at, red, green, to8(sample(row, first + 2)), to8(sample(row, first + 3)))
            }
        }
    }

    private fun writeGrey(
        row: ByteArray,
        column: Int,
        out: ByteArray,
        at: Int,
    ) {
        val raw = sample(row, column)
        val grey = to8(raw)
        out.putPremultiplied(at, grey, grey, grey, if (raw.toLong() == transparentKey) 0 else OPAQUE)
    }

    private fun writeRgb(
        row: ByteArray,
        column: Int,
        out: ByteArray,
        at: Int,
    ) {
        val first = column * channels
        val red = sample(row, first)
        val green = sample(row, first + 1)
        val blue = sample(row, first + 2)
        val alpha = if (packed(red, green, blue) == transparentKey) 0 else OPAQUE
        out.putPremultiplied(at, to8(red), to8(green), to8(blue), alpha)
    }

    /** The [index]th sample of [row], at the image's bit depth. Row byte 0 is the filter type. */
    private fun sample(
        row: ByteArray,
        index: Int,
    ): Int =
        when (depth) {
            SIXTEEN -> row[1 + index * 2].unsigned() shl Byte.SIZE_BITS or row[2 + index * 2].unsigned()
            EIGHT -> row[1 + index].unsigned()
            else -> {
                val bit = index * depth
                val shift = Byte.SIZE_BITS - depth - bit % Byte.SIZE_BITS
                row[1 + bit / Byte.SIZE_BITS].unsigned() ushr shift and (1 shl depth) - 1
            }
        }

    private fun to8(raw: Int): Int =
        when (depth) {
            SIXTEEN -> (raw * OPAQUE + MAX_16 / 2) / MAX_16
            EIGHT -> raw
            else -> raw * OPAQUE / ((1 shl depth) - 1)
        }

    companion object {
        /** Null when a palette image has no well-formed palette. */
        fun of(
            bytes: ByteArray,
            chunks: PngChunks,
        ): PixelFormat? {
            val header = chunks.header
            val transparency = chunks.transparency?.let { bytes.copyOfRange(it.start, it.start + it.length) }
            val palette = chunks.palette?.takeIf { it.length % 3 == 0 }
            return if (header.colourType == PALETTE && palette == null) {
                null
            } else {
                PixelFormat(
                    header = header,
                    palette = paletteOf(bytes, palette, transparency),
                    transparentKey = keyOf(header.colourType, transparency),
                    hasAlpha = header.colourType == GREY_ALPHA || header.colourType == RGBA || transparency != null,
                )
            }
        }
    }
}

private fun paletteOf(
    bytes: ByteArray,
    palette: Span?,
    alphas: ByteArray?,
): ByteArray {
    val rgba = ByteArray(PALETTE_ENTRIES * RGBA_BYTES)
    for (index in 0 until PALETTE_ENTRIES) rgba.putPremultiplied(index * RGBA_BYTES, 0, 0, 0, OPAQUE)
    palette?.let { span ->
        for (index in 0 until span.length / 3) {
            val start = span.start + index * 3
            val alpha = alphas?.getOrNull(index)?.unsigned() ?: OPAQUE
            val (red, green, blue) = (0 until 3).map { bytes[start + it].unsigned() }
            rgba.putPremultiplied(index * RGBA_BYTES, red, green, blue, alpha)
        }
    }
    return rgba
}

/** The tRNS key of a grey or RGB image, read whole at 16 bits a sample; -1 for none or a chunk of the wrong length. */
private fun keyOf(
    colourType: Int,
    transparency: ByteArray?,
): Long =
    when {
        transparency == null -> NO_KEY
        colourType == GREY && transparency.size == 2 -> u16(transparency, 0).toLong()
        colourType == RGB && transparency.size == 6 ->
            packed(u16(transparency, 0), u16(transparency, 2), u16(transparency, 4))
        else -> NO_KEY
    }

private fun packed(
    red: Int,
    green: Int,
    blue: Int,
): Long = red.toLong() shl 32 or (green.toLong() shl 16) or blue.toLong()

private fun u16(
    bytes: ByteArray,
    offset: Int,
): Int = bytes[offset].unsigned() shl Byte.SIZE_BITS or bytes[offset + 1].unsigned()

/** Writes [red], [green] and [blue] premultiplied by [alpha], rounded as the platform rounds, then [alpha]. */
private fun ByteArray.putPremultiplied(
    at: Int,
    red: Int,
    green: Int,
    blue: Int,
    alpha: Int,
) {
    this[at] = mulDiv255Round(red, alpha).toByte()
    this[at + 1] = mulDiv255Round(green, alpha).toByte()
    this[at + 2] = mulDiv255Round(blue, alpha).toByte()
    this[at + 3] = alpha.toByte()
}

private inline fun forEachKept(
    columns: IntArray,
    action: (outColumn: Int, column: Int) -> Unit,
) {
    var i = 0
    while (i < columns.size) {
        action(columns[i], columns[i + 1])
        i += 2
    }
}

internal fun mulDiv255Round(
    value: Int,
    alpha: Int,
): Int {
    val product = value * alpha + HALF
    return product + (product ushr Byte.SIZE_BITS) ushr Byte.SIZE_BITS
}

private const val OPAQUE = 255
private const val HALF = 128
private const val MAX_16 = 65_535
private const val SIXTEEN = 16
private const val EIGHT = 8
private const val PALETTE_ENTRIES = 256
private const val NO_KEY = -1L

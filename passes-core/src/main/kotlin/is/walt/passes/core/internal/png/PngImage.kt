package `is`.walt.passes.core.internal.png

import `is`.walt.passes.core.PngDecodeResult
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** The decode behind [is.walt.passes.core.PngDecoder] once the header is within its caps. Null when malformed. */
internal fun decodeImage(
    bytes: ByteArray,
    maxWidthPx: Int,
    maxHeightPx: Int,
): PngDecodeResult.Decoded? {
    val chunks = readChunks(bytes)
    val pixels = chunks?.let { PixelFormat.of(bytes, it) }
    return if (chunks == null || pixels == null) null else decodeRows(bytes, chunks, pixels, maxWidthPx, maxHeightPx)
}

private fun decodeRows(
    bytes: ByteArray,
    chunks: PngChunks,
    pixels: PixelFormat,
    maxWidthPx: Int,
    maxHeightPx: Int,
): PngDecodeResult.Decoded? {
    val header = chunks.header
    val sampling = Sampling(header.width, header.height, maxWidthPx, maxHeightPx)
    val out = ByteArray(sampling.outWidth * sampling.outHeight * RGBA_BYTES)
    val complete = ImageData(bytes, chunks.imageData).use { data -> readPasses(header, sampling, data, pixels, out) }
    return if (!complete) {
        null
    } else {
        PngDecodeResult.Decoded(
            width = sampling.outWidth,
            height = sampling.outHeight,
            hasAlpha = pixels.hasAlpha,
            colorSpace = colorSpaceOf(bytes, chunks),
            premultipliedRgba = out,
        )
    }
}

/** The output size, and which source pixels it keeps: the middle one of each block of divisor x divisor. */
internal class Sampling(
    width: Int,
    height: Int,
    maxWidthPx: Int,
    maxHeightPx: Int,
) {
    val divisor: Int = maxOf(ceilDiv(width, maxWidthPx), ceilDiv(height, maxHeightPx))
    val outWidth: Int = maxOf(1, width / divisor)
    val outHeight: Int = maxOf(1, height / divisor)

    // A side shorter than the divisor keeps its last pixel.
    val xStart: Int = minOf(divisor / 2, width - 1)
    val yStart: Int = minOf(divisor / 2, height - 1)

    /** The output row that source row [y] fills, or -1. */
    fun outRow(y: Int): Int = outIndex(y, yStart, outHeight)

    fun outColumn(x: Int): Int = outIndex(x, xStart, outWidth)

    private fun outIndex(
        source: Int,
        start: Int,
        count: Int,
    ): Int {
        val offset = source - start
        val index = if (offset >= 0 && offset % divisor == 0) offset / divisor else -1
        return if (index < count) index else -1
    }
}

/** One pass over the image: the whole of it, or one of Adam7's seven. */
private class Pass(
    val xStart: Int,
    val yStart: Int,
    val xStep: Int,
    val yStep: Int,
)

private val WHOLE = listOf(Pass(0, 0, 1, 1))
private val ADAM7 =
    listOf(
        Pass(0, 0, 8, 8),
        Pass(4, 0, 8, 8),
        Pass(0, 4, 4, 8),
        Pass(2, 0, 4, 4),
        Pass(0, 2, 2, 4),
        Pass(1, 0, 2, 2),
        Pass(0, 1, 1, 2),
    )

/** Reads every row of every pass and writes the kept pixels into [out]. False when the image data runs short. */
private fun readPasses(
    header: Ihdr,
    sampling: Sampling,
    data: ImageData,
    pixels: PixelFormat,
    out: ByteArray,
): Boolean {
    val filterBytes = maxOf(1, header.bitsPerPixel / Byte.SIZE_BITS)
    var complete = true
    for (pass in if (header.interlaced) ADAM7 else WHOLE) {
        val width = passSide(header.width, pass.xStart, pass.xStep)
        val height = passSide(header.height, pass.yStart, pass.yStep)
        if (complete && width > 0 && height > 0) {
            val rows = Rows(width, header.bitsPerPixel, filterBytes)
            val columns = keptColumns(sampling, pass, width)
            complete =
                readPass(pass, height, rows, data) { y, row ->
                    val outRow = sampling.outRow(y)
                    if (outRow >= 0) writeRow(pixels, row, columns, out, outRow * sampling.outWidth)
                }
        }
    }
    return complete
}

private inline fun readPass(
    pass: Pass,
    height: Int,
    rows: Rows,
    data: ImageData,
    onRow: (y: Int, row: ByteArray) -> Unit,
): Boolean {
    var row = 0
    var complete = true
    while (complete && row < height) {
        complete = rows.next(data)
        if (complete) onRow(pass.yStart + row * pass.yStep, rows.current)
        row++
    }
    return complete
}

private fun passSide(
    side: Int,
    start: Int,
    step: Int,
): Int = if (side > start) ceilDiv(side - start, step) else 0

/** Output column and pass column of each kept pixel this pass holds, as pairs in one array. */
private fun keptColumns(
    sampling: Sampling,
    pass: Pass,
    passWidth: Int,
): IntArray {
    val pairs = ArrayList<Int>()
    for (column in 0 until passWidth) {
        val outColumn = sampling.outColumn(pass.xStart + column * pass.xStep)
        if (outColumn >= 0) {
            pairs += outColumn
            pairs += column
        }
    }
    return pairs.toIntArray()
}

private fun writeRow(
    pixels: PixelFormat,
    row: ByteArray,
    columns: IntArray,
    out: ByteArray,
    outRowStart: Int,
) {
    var i = 0
    while (i < columns.size) {
        pixels.write(row, columns[i + 1], out, (outRowStart + columns[i]) * RGBA_BYTES)
        i += 2
    }
}

/** The current and previous row of a pass, unfiltered in place. Index 0 holds the filter type. */
private class Rows(
    width: Int,
    bitsPerPixel: Int,
    private val filterBytes: Int,
) {
    private val length = 1 + ceilDiv(width * bitsPerPixel, Byte.SIZE_BITS)
    var current = ByteArray(length)
        private set
    private var previous = ByteArray(length)

    /** Inflates and unfilters the next row. False when the data runs short or names an undefined filter. */
    fun next(data: ImageData): Boolean {
        val swap = previous
        previous = current
        current = swap
        return data.readFully(current) && unfilter(current, previous, filterBytes)
    }
}

/** The image data run across its IDAT chunks, inflated only as far as it is read. */
private class ImageData(
    private val bytes: ByteArray,
    private val spans: List<Span>,
) : AutoCloseable {
    private val inflater = Inflater()
    private var nextSpan = 0

    /** Fills [buffer], or returns false when the stream ends first, is corrupt or asks for a dictionary. */
    fun readFully(buffer: ByteArray): Boolean {
        var filled = 0
        var open = true
        while (open && filled < buffer.size) {
            val count = inflate(buffer, filled)
            when {
                count > 0 -> filled += count
                count < 0 -> open = false
                else -> open = feed()
            }
        }
        return filled == buffer.size
    }

    private fun inflate(
        buffer: ByteArray,
        offset: Int,
    ): Int =
        try {
            inflater.inflate(buffer, offset, buffer.size - offset)
        } catch (_: DataFormatException) {
            -1
        }

    private fun feed(): Boolean {
        val more = inflater.needsInput() && !inflater.finished() && !inflater.needsDictionary() && nextSpan < spans.size
        if (more) {
            val span = spans[nextSpan++]
            inflater.setInput(bytes, span.start, span.length)
        }
        return more
    }

    override fun close() = inflater.end()
}

internal fun ceilDiv(
    dividend: Int,
    divisor: Int,
): Int = (dividend - 1) / divisor + 1

internal const val RGBA_BYTES = 4

package `is`.walt.passes.core

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream
import kotlin.random.Random

/**
 * A PNG for the decoder's tests, written here from [samples] (row by row, each channel at
 * [bitDepth]) with every filter type in turn, so that the decoder's reading can be held to them.
 */
@Suppress("LongParameterList")
internal class TestPng(
    val width: Int,
    val height: Int,
    val bitDepth: Int,
    val colourType: Int,
    val interlaced: Boolean = false,
    val samples: IntArray = IntArray(width * height * channelsOf(colourType)),
    val palette: ByteArray? = null,
    val transparency: ByteArray? = null,
    val beforeData: List<Pair<String, ByteArray>> = emptyList(),
    val afterData: List<Pair<String, ByteArray>> = emptyList(),
    val imageDataChunkBytes: Int = Int.MAX_VALUE,
) {
    val channels: Int get() = channelsOf(colourType)

    fun sample(
        x: Int,
        y: Int,
        channel: Int,
    ): Int = samples[(y * width + x) * channels + channel]

    fun bytes(): ByteArray =
        ByteArrayOutputStream().also { out ->
            out.write(SIGNATURE)
            out.chunk("IHDR", header())
            for ((type, data) in beforeData) out.chunk(type, data)
            palette?.let { out.chunk("PLTE", it) }
            transparency?.let { out.chunk("tRNS", it) }
            imageData().asList().chunked(imageDataChunkBytes).forEach { out.chunk("IDAT", it.toByteArray()) }
            for ((type, data) in afterData) out.chunk(type, data)
            out.chunk("IEND", ByteArray(0))
        }.toByteArray()

    fun header(): ByteArray =
        ByteArrayOutputStream().also {
            DataOutputStream(it).apply {
                writeInt(width)
                writeInt(height)
                write(byteArrayOf(bitDepth.toByte(), colourType.toByte(), 0, 0, if (interlaced) 1 else 0))
            }
        }.toByteArray()

    /** The zlib stream of every pass's filtered rows. */
    fun imageData(): ByteArray = deflate(filteredRows())

    fun filteredRows(): ByteArray {
        val out = ByteArrayOutputStream()
        var rowNumber = 0
        for (pass in if (interlaced) ADAM7 else listOf(listOf(0, 0, 1, 1))) {
            val columns = (pass[0] until width step pass[2]).toList()
            val rows = (pass[1] until height step pass[3]).toList()
            if (columns.isEmpty()) continue
            var previous = ByteArray(packedRow(columns, rows.firstOrNull() ?: 0).size)
            for (y in rows) {
                val raw = packedRow(columns, y)
                val filter = rowNumber++ % 5
                out.write(filter)
                out.write(filtered(filter, raw, previous))
                previous = raw
            }
        }
        return out.toByteArray()
    }

    private fun packedRow(
        columns: List<Int>,
        y: Int,
    ): ByteArray {
        val bits = ArrayList<Int>()
        for (x in columns) {
            for (c in 0 until channels) {
                val value = sample(x, y, c)
                for (bit in bitDepth - 1 downTo 0) bits += value ushr bit and 1
            }
        }
        while (bits.size % 8 != 0) bits += 0
        return ByteArray(bits.size / 8) { byte ->
            (0 until 8).fold(0) { acc, i -> acc shl 1 or bits[byte * 8 + i] }.toByte()
        }
    }

    private fun filtered(
        filter: Int,
        raw: ByteArray,
        previous: ByteArray,
    ): ByteArray {
        val left = maxOf(1, channels * bitDepth / 8)
        return ByteArray(raw.size) { i ->
            val a = if (i >= left) raw[i - left].toInt() and 0xFF else 0
            val b = previous[i].toInt() and 0xFF
            val c = if (i >= left) previous[i - left].toInt() and 0xFF else 0
            val predictor =
                when (filter) {
                    0 -> 0
                    1 -> a
                    2 -> b
                    3 -> (a + b) / 2
                    else -> {
                        val p = a + b - c
                        val pa = kotlin.math.abs(p - a)
                        val pb = kotlin.math.abs(p - b)
                        val pc = kotlin.math.abs(p - c)
                        if (pa <= pb && pa <= pc) {
                            a
                        } else if (pb <= pc) {
                            b
                        } else {
                            c
                        }
                    }
                }
            ((raw[i].toInt() and 0xFF) - predictor).toByte()
        }
    }

    companion object {
        val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val ADAM7 =
            listOf(
                listOf(0, 0, 8, 8),
                listOf(4, 0, 8, 8),
                listOf(0, 4, 4, 8),
                listOf(2, 0, 4, 4),
                listOf(0, 2, 2, 4),
                listOf(1, 0, 2, 2),
                listOf(0, 1, 1, 2),
            )

        fun channelsOf(colourType: Int): Int = mapOf(0 to 1, 2 to 3, 3 to 1, 4 to 2, 6 to 4).getValue(colourType)

        /** Random samples, each below 2 to the [bitDepth], or below the palette's size for an index. */
        @Suppress("LongParameterList")
        fun random(
            width: Int,
            height: Int,
            bitDepth: Int,
            colourType: Int,
            interlaced: Boolean,
            seed: Int,
        ): TestPng {
            val random = Random(seed)
            val entries = if (colourType == 3) minOf(1 shl bitDepth, 256) else 0
            val limit = if (colourType == 3) entries else 1 shl bitDepth
            val samples = IntArray(width * height * channelsOf(colourType)) { random.nextInt(limit) }
            val palette = if (colourType == 3) random.nextBytes(entries * 3) else null
            return TestPng(width, height, bitDepth, colourType, interlaced, samples, palette)
        }

        fun deflate(bytes: ByteArray): ByteArray =
            ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(bytes) } }.toByteArray()

        fun ByteArrayOutputStream.chunk(
            type: String,
            data: ByteArray,
        ) {
            val typed = type.toByteArray(Charsets.US_ASCII) + data
            DataOutputStream(this).apply {
                writeInt(data.size)
                write(typed)
                writeInt(CRC32().apply { update(typed) }.value.toInt())
            }
        }
    }
}

package `is`.walt.passes.core

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.TestPng.Companion.chunk
import `is`.walt.passes.core.internal.png.mulDiv255Round
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.DeflaterOutputStream
import javax.imageio.ImageIO
import kotlin.random.Random

class PngDecoderTest {
    @Test
    fun everyColourTypeBitDepthAndInterlaceDecodesToItsSamples() {
        val formats = DEPTHS.flatMap { (colourType, depths) -> depths.map { colourType to it } }
        val layouts = listOf(false, true).flatMap { interlaced -> SIZES.map { interlaced to it } }
        val cases = formats.flatMap { format -> layouts.map { (interlaced, size) -> Triple(format, interlaced, size) } }
        for ((seed, case) in cases.withIndex()) {
            val (format, interlaced, size) = case
            val png = TestPng.random(size.first, size.second, format.second, format.first, interlaced, seed)

            assertImageIoReadsTheSamples(png)
            assertDecodesToTheSamples(png)
        }
    }

    @Test
    fun imageDataSplitAcrossChunksOfOneByteDecodes() {
        val png = TestPng.random(13, 11, 8, RGBA, interlaced = true, seed = 7)
        val split = TestPng(png.width, png.height, 8, RGBA, true, png.samples, imageDataChunkBytes = 1)

        assertDecodesToTheSamples(split)
    }

    @Test
    fun emptyImageDataChunksBetweenTheOthersAreSkipped() {
        val png = TestPng.random(9, 5, 8, RGB, interlaced = false, seed = 3)
        val data = png.imageData()
        val bytes =
            withBody(png) {
                chunk("IDAT", ByteArray(0))
                chunk("IDAT", data.copyOf(4))
                chunk("IDAT", ByteArray(0))
                chunk("IDAT", data.copyOfRange(4, data.size))
            }

        assertThat(rgbaOf(decode(bytes))).isEqualTo(expectedRgba(png))
    }

    @Test
    fun aGreyKeyInTransparencyClearsThatGreyOnly() {
        for ((bitDepth, key) in listOf(2 to 2, 8 to 77, 16 to 40_000)) {
            val samples = intArrayOf(key, key + 1, 0, key)
            val png = TestPng(4, 1, bitDepth, GREY, samples = samples, transparency = u16s(key))

            val decoded = decode(png.bytes())

            assertThat(decoded.hasAlpha).isTrue()
            assertThat(alphas(decoded)).isEqualTo(listOf(0, 255, 255, 0))
        }
    }

    @Test
    fun anRgbKeyInTransparencyClearsThatColourOnly() {
        for ((bitDepth, key) in listOf(8 to intArrayOf(10, 20, 30), 16 to intArrayOf(1000, 2000, 3000))) {
            val samples = key + intArrayOf(key[0], key[1], key[2] + 1) + key
            val png = TestPng(3, 1, bitDepth, RGB, samples = samples, transparency = u16s(*key))

            assertThat(alphas(decode(png.bytes()))).isEqualTo(listOf(0, 255, 0))
        }
    }

    @Test
    fun paletteTransparencyCoversItsEntriesAndTheRestAreOpaque() {
        val palette = byteArrayOf(10, 20, 30, 40, 50, 60, 70, 80, 90)
        val alphas = byteArrayOf(0, 128.toByte())
        val png = TestPng(3, 1, 8, PALETTE, samples = intArrayOf(0, 1, 2), palette = palette, transparency = alphas)

        val decoded = decode(png.bytes())

        assertThat(decoded.hasAlpha).isTrue()
        assertThat(rgbaOf(decoded)).isEqualTo(listOf(0, 0, 0, 0, 20, 25, 30, 128, 70, 80, 90, 255))
    }

    @Test
    fun anIndexPastThePaletteIsOpaqueBlack() {
        val png = TestPng(2, 1, 8, PALETTE, samples = intArrayOf(0, 200), palette = byteArrayOf(1, 2, 3))

        assertThat(rgbaOf(decode(png.bytes()))).isEqualTo(listOf(1, 2, 3, 255, 0, 0, 0, 255))
    }

    @Test
    fun anOpaqueImageWithoutTransparencyHasNoAlpha() {
        assertThat(decode(TestPng.random(4, 4, 8, RGB, false, 1).bytes()).hasAlpha).isFalse()
        assertThat(decode(TestPng.random(4, 4, 8, GREY, false, 1).bytes()).hasAlpha).isFalse()
        assertThat(decode(TestPng.random(4, 4, 8, RGBA, false, 1).bytes()).hasAlpha).isTrue()
    }

    @Test
    fun aLargerSourceKeepsTheMiddlePixelOfEachBlock() {
        for (interlaced in listOf(false, true)) {
            val png = TestPng.random(37, 23, 8, RGBA, interlaced, seed = 11)

            val decoded = decode(png.bytes(), maxWidth = 10, maxHeight = 10)

            // Divided by 4 to fit: 9 x 5, from source pixels 2, 6, 10 and on.
            assertThat(decoded.width to decoded.height).isEqualTo(9 to 5)
            val full = expectedRgba(png)
            val kept =
                (0 until 5).flatMap { oy ->
                    (0 until 9).flatMap { ox -> pixel(full, png.width, 2 + ox * 4, 2 + oy * 4) }
                }
            assertThat(rgbaOf(decoded)).isEqualTo(kept)
        }
    }

    @Test
    fun theOutputSizeMatchesThePlatformsDivision() {
        val cases =
            listOf(
                Triple(2000 to 100, 1920 to 1920, 1000 to 50),
                Triple(360 to 220, 1920 to 1920, 360 to 220),
                Triple(1000 to 500, 200 to 300, 200 to 100),
                Triple(4000 to 1, 1920 to 1920, 1333 to 1),
                Triple(1 to 1, 1 to 1, 1 to 1),
            )
        for ((source, box, out) in cases) {
            val decoded = decode(zeroPng(source.first, source.second), box.first, box.second)

            assertThat(decoded.width to decoded.height).isEqualTo(out)
        }
    }

    @Test
    fun aSourceAtTheCeilingDecodesIntoTheBox() {
        for (interlaced in listOf(false, true)) {
            val decoded = decode(zeroPng(4096, 4096, interlaced), 1920, 1920)

            assertThat(decoded.width to decoded.height).isEqualTo(1365 to 1365)
        }
    }

    @Test
    fun bytesThatAreNotAPngAreRefused() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64)
        val gif = "GIF89a".toByteArray(Charsets.US_ASCII) + ByteArray(64)
        val webp = "RIFF".toByteArray(Charsets.US_ASCII) + ByteArray(4) + "WEBPVP8 ".toByteArray(Charsets.US_ASCII)
        val png = TestPng.random(2, 2, 8, RGB, false, 1).bytes()

        for (bytes in listOf(jpeg, gif, webp, ByteArray(64), ByteArray(0), png.copyOf(28))) {
            assertThat(refusal(bytes)).isEqualTo(PngRefusal.NotPng)
        }
    }

    @Test
    fun aSourceOverTheCeilingOrTheSideCapIsRefusedFromItsHeader() {
        assertThat(refusal(headerOnly(4097, 4096))).isEqualTo(PngRefusal.ExceedsArea)
        assertThat(refusal(headerOnly(-1, -1))).isEqualTo(PngRefusal.ExceedsArea)
        assertThat(refusal(headerOnly(65_536, 1))).isEqualTo(PngRefusal.ExceedsArea)
        assertThat(refusal(headerOnly(1, 65_536))).isEqualTo(PngRefusal.ExceedsArea)
        assertThat(PngDecoder.MAX_SIDE_PX).isEqualTo(65_535)
    }

    @Test
    fun anOutputTooLargeForOneArrayIsRefusedFromItsHeader() {
        val result = PngDecoder.decode(headerOnly(65_535, 65_535), 65_535, 65_535, Long.MAX_VALUE)

        assertThat(result).isEqualTo(PngDecodeResult.Refused(PngRefusal.ExceedsArea))
    }

    @Test
    fun manyChunksOfOtherKindsAheadOfTheImageDataAreWalkedPast() {
        val png = TestPng.random(3, 3, 8, RGB, false, 6)
        val names = (0 until 10_000).map { "x" + ('a' + it % 26) + ('a' + it / 26 % 26) + "Z" }
        val bytes = TestPng(3, 3, 8, RGB, false, png.samples, beforeData = names.map { it to ByteArray(0) }).bytes()

        assertThat(rgbaOf(decode(bytes))).isEqualTo(expectedRgba(png))
    }

    @Test
    fun aSourceAtTheSideCapDecodes() {
        val decoded = decode(zeroPng(65_535, 2), 1920, 1920)

        assertThat(decoded.width to decoded.height).isEqualTo(1872 to 1)
    }

    @Test
    fun aHeaderTheFormatDoesNotDefineIsMalformed() {
        val undefined =
            listOf(
                byteArrayOf(3, GREY.toByte(), 0, 0, 0),
                byteArrayOf(8, 5, 0, 0, 0),
                byteArrayOf(16, PALETTE.toByte(), 0, 0, 0),
                byteArrayOf(4, RGB.toByte(), 0, 0, 0),
                byteArrayOf(8, RGB.toByte(), 1, 0, 0),
                byteArrayOf(8, RGB.toByte(), 0, 1, 0),
                byteArrayOf(8, RGB.toByte(), 0, 0, 2),
            )
        for (fields in undefined) {
            val png = TestPng.random(2, 2, 8, RGB, false, 1).bytes()
            fields.copyInto(png, 24)

            assertThat(refusal(png)).isEqualTo(PngRefusal.Malformed)
        }
    }

    @Test
    fun aPaletteImageWithoutAWholePaletteIsMalformed() {
        val noPalette = TestPng(2, 1, 8, PALETTE, samples = intArrayOf(0, 0))
        val ragged = TestPng(2, 1, 8, PALETTE, samples = intArrayOf(0, 0), palette = ByteArray(4))

        assertThat(refusal(noPalette.bytes())).isEqualTo(PngRefusal.Malformed)
        assertThat(refusal(ragged.bytes())).isEqualTo(PngRefusal.Malformed)
    }

    @Test
    fun anUndefinedFilterTypeIsMalformed() {
        val png = TestPng.random(4, 2, 8, GREY, false, 1)
        val rows = png.filteredRows().also { it[0] = 5 }

        assertThat(refusal(withBody(png) { chunk("IDAT", TestPng.deflate(rows)) })).isEqualTo(PngRefusal.Malformed)
    }

    @Test
    fun imageDataThatEndsShortIsMalformed() {
        val png = TestPng.random(8, 8, 8, RGBA, false, 1)
        val rows = png.filteredRows()

        val short = withBody(png) { chunk("IDAT", TestPng.deflate(rows.copyOf(rows.size - 1))) }
        val cut = png.bytes().let { it.copyOf(it.size - 30) }
        val none = withBody(png) {}

        for (bytes in listOf(short, cut, none)) assertThat(refusal(bytes)).isEqualTo(PngRefusal.Malformed)
    }

    @Test
    fun aCorruptOrDictionaryStreamIsMalformed() {
        val png = TestPng.random(4, 4, 8, GREY, false, 1)
        // A zlib header that fails its check.
        val corrupt = png.imageData().also { it[1] = 0 }
        // A zlib header with FDICT set, then a dictionary id.
        val dictionary = byteArrayOf(0x78, 0xBB.toByte(), 0, 0, 0, 1) + png.imageData().copyOfRange(2, 10)

        for (data in listOf(corrupt, dictionary)) {
            assertThat(refusal(withBody(png) { chunk("IDAT", data) })).isEqualTo(PngRefusal.Malformed)
        }
    }

    @Test
    fun aChunkCutShortBeforeTheImageDataIsMalformed() {
        val png = TestPng.random(4, 4, 8, GREY, false, 1)
        val bytes =
            ByteArrayOutputStream().also { out ->
                out.write(png.bytes(), 0, 33)
                DataOutputStream(out).apply {
                    writeInt(100)
                    write("tEXt".toByteArray(Charsets.US_ASCII))
                    write(ByteArray(10))
                }
            }.toByteArray()

        assertThat(refusal(bytes)).isEqualTo(PngRefusal.Malformed)
    }

    @Test
    fun nothingAfterTheImageDataIsRead() {
        val png = TestPng.random(5, 5, 8, RGBA, false, 2)
        val withoutEnd = withBody(png, end = false) { chunk("IDAT", png.imageData()) }
        val cutAfter = withoutEnd + byteArrayOf(0x7F, 0, 0, 0) + "tEXt".toByteArray(Charsets.US_ASCII)
        val garbage = png.bytes() + Random(1).nextBytes(64)

        for (bytes in listOf(withoutEnd, cutAfter, garbage)) {
            assertThat(rgbaOf(decode(bytes))).isEqualTo(expectedRgba(png))
        }
    }

    @Test
    fun metadataChunksAreSkipped() {
        val text = byteArrayOf('k'.code.toByte(), 0, 0) + TestPng.deflate(ByteArray(1 shl 20) { 'a'.code.toByte() })
        val metadata = listOf("zTXt" to text, "tEXt" to ByteArray(64), "eXIf" to ByteArray(64), "acTL" to ByteArray(8))
        val plain = TestPng.random(6, 6, 8, RGBA, false, 4)
        val png = TestPng(6, 6, 8, RGBA, false, plain.samples, beforeData = metadata, afterData = metadata)

        assertThat(rgbaOf(decode(png.bytes()))).isEqualTo(expectedRgba(plain))
    }

    @Test
    fun imageDataPastWhatTheImageNeedsIsLeftUnread() {
        val png = TestPng.random(2, 2, 8, GREY, false, 5)
        val longer = TestPng.deflate(png.filteredRows() + ByteArray(8 shl 20))

        val decoded = decode(withBody(png) { chunk("IDAT", longer) })

        assertThat(rgbaOf(decoded)).isEqualTo(expectedRgba(png))
    }

    @Test
    fun everyCutOfAFileEndsInAResult() {
        val png = TestPng.random(13, 11, 8, RGBA, interlaced = true, seed = 9).bytes()

        // Passes by not throwing: each cut ends in pixels or a refusal.
        for (length in 0..png.size) PngDecoder.decode(png.copyOf(length), 1920, 1920, CEILING)
    }

    @Test
    fun corruptedFilesEndInAResult() {
        val sources =
            listOf(
                TestPng.random(13, 11, 4, PALETTE, interlaced = true, seed = 1).bytes(),
                TestPng.random(9, 7, 16, RGBA, interlaced = false, seed = 2).bytes(),
                TestPng.random(17, 3, 1, GREY, interlaced = true, seed = 3).bytes(),
            )
        val random = Random(42)
        repeat(3000) {
            val bytes = sources[it % sources.size].copyOf()
            repeat(1 + random.nextInt(4)) { bytes[random.nextInt(bytes.size)] = random.nextInt(256).toByte() }

            // Passes by not throwing.
            PngDecoder.decode(bytes, 8, 8, CEILING)
        }
    }

    @Test
    fun premultiplyingRoundsToTheNearestValue() {
        for (value in 0..255) {
            for (alpha in 0..255) {
                assertThat(mulDiv255Round(value, alpha)).isEqualTo((value * alpha + 127) / 255)
            }
        }
    }

    private fun assertImageIoReadsTheSamples(png: TestPng) {
        val image = ImageIO.read(ByteArrayInputStream(png.bytes()))
        for (y in 0 until png.height) {
            for (x in 0 until png.width) {
                val pixel = image.raster.getPixel(x, y, null as IntArray?)
                for (c in 0 until png.channels) assertThat(pixel[c]).isEqualTo(png.sample(x, y, c))
            }
        }
    }

    private fun assertDecodesToTheSamples(png: TestPng) {
        val decoded = decode(png.bytes())

        assertThat(decoded.width to decoded.height).isEqualTo(png.width to png.height)
        assertThat(rgbaOf(decoded)).isEqualTo(expectedRgba(png))
    }

    /** Premultiplied RGBA from the samples, by the format's rules alone. */
    private fun expectedRgba(png: TestPng): List<Int> =
        (0 until png.height).flatMap { y ->
            (0 until png.width).flatMap { x ->
                val rgba = straightRgba(png, x, y)
                rgba.take(3).map { (it * rgba[3] + 127) / 255 } + rgba[3]
            }
        }

    private fun straightRgba(
        png: TestPng,
        x: Int,
        y: Int,
    ): List<Int> {
        val to8 = { v: Int ->
            when (png.bitDepth) {
                16 -> Math.round(v * 255.0 / 65_535).toInt()
                8 -> v
                else -> v * 255 / ((1 shl png.bitDepth) - 1)
            }
        }
        val s = { c: Int -> to8(png.sample(x, y, c)) }
        return when (png.colourType) {
            GREY -> listOf(s(0), s(0), s(0), 255)
            RGB -> listOf(s(0), s(1), s(2), 255)
            PALETTE -> {
                val i = png.sample(x, y, 0) * 3
                val p = requireNotNull(png.palette)
                listOf(p[i], p[i + 1], p[i + 2]).map { it.toInt() and 0xFF } + 255
            }
            GREY_ALPHA -> listOf(s(0), s(0), s(0), s(1))
            else -> listOf(s(0), s(1), s(2), s(3))
        }
    }

    private fun pixel(
        rgba: List<Int>,
        width: Int,
        x: Int,
        y: Int,
    ): List<Int> = rgba.subList((y * width + x) * 4, (y * width + x) * 4 + 4)

    private fun decode(
        bytes: ByteArray,
        maxWidth: Int = 4096,
        maxHeight: Int = 4096,
    ): PngDecodeResult.Decoded {
        val result = PngDecoder.decode(bytes, maxWidth, maxHeight, CEILING)
        assertThat(result).isInstanceOf(PngDecodeResult.Decoded::class.java)
        return result as PngDecodeResult.Decoded
    }

    private fun refusal(bytes: ByteArray): PngRefusal? {
        val result = PngDecoder.decode(bytes, 1920, 1920, CEILING)
        return (result as? PngDecodeResult.Refused)?.reason
    }

    private fun rgbaOf(decoded: PngDecodeResult.Decoded): List<Int> = decoded.premultipliedRgba.map { it.unsigned() }

    private fun Byte.unsigned(): Int = toInt() and 0xFF

    private fun alphas(decoded: PngDecodeResult.Decoded): List<Int> = rgbaOf(decoded).chunked(4).map { it[3] }

    private fun u16s(vararg values: Int): ByteArray {
        val bytes = values.flatMap { listOf((it ushr 8).toByte(), it.toByte()) }
        return bytes.toByteArray()
    }

    /** [png]'s signature and header, then [body], then IEND unless [end] is false. */
    private fun withBody(
        png: TestPng,
        end: Boolean = true,
        body: ByteArrayOutputStream.() -> Unit,
    ): ByteArray =
        ByteArrayOutputStream().also { out ->
            out.write(TestPng.SIGNATURE)
            out.chunk("IHDR", png.header())
            png.palette?.let { out.chunk("PLTE", it) }
            out.body()
            if (end) out.chunk("IEND", ByteArray(0))
        }.toByteArray()

    /** A PNG signature and an IHDR chunk cut before its CRC: all the header check reads. */
    private fun headerOnly(
        width: Int,
        height: Int,
    ): ByteArray =
        TestPng(1, 1, 8, GREY).bytes().copyOf(29).also { png ->
            for ((i, side) in listOf(width, height).withIndex()) {
                for (b in 0 until 4) png[16 + i * 4 + b] = (side ushr 24 - b * 8).toByte()
            }
        }

    /** An all-black greyscale PNG, streamed so a 16 MP one costs a few kilobytes. */
    private fun zeroPng(
        width: Int,
        height: Int,
        interlaced: Boolean = false,
    ): ByteArray {
        val header = TestPng(width, height, 8, GREY, interlaced, samples = IntArray(0))
        val data =
            ByteArrayOutputStream().also { out ->
                DeflaterOutputStream(out).use { deflater ->
                    val passes = if (interlaced) TestPng.ADAM7 else listOf(listOf(0, 0, 1, 1))
                    for (pass in passes) {
                        val columns = if (width > pass[0]) (width - pass[0] + pass[2] - 1) / pass[2] else 0
                        val rows = if (height > pass[1]) (height - pass[1] + pass[3] - 1) / pass[3] else 0
                        if (columns > 0) repeat(rows) { deflater.write(ByteArray(columns + 1)) }
                    }
                }
            }.toByteArray()
        return ByteArrayOutputStream().also { out ->
            out.write(TestPng.SIGNATURE)
            out.chunk("IHDR", header.header())
            out.chunk("IDAT", data)
            out.chunk("IEND", ByteArray(0))
        }.toByteArray()
    }

    private companion object {
        const val GREY = 0
        const val RGB = 2
        const val PALETTE = 3
        const val GREY_ALPHA = 4
        const val RGBA = 6
        const val CEILING = 4096L * 4096L

        val DEPTHS =
            listOf(
                GREY to listOf(1, 2, 4, 8, 16),
                RGB to listOf(8, 16),
                PALETTE to listOf(1, 2, 4, 8),
                GREY_ALPHA to listOf(8, 16),
                RGBA to listOf(8, 16),
            )
        val SIZES = listOf(1 to 1, 13 to 11, 33 to 7, 3 to 17)
    }
}

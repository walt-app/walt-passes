package `is`.walt.passes.core

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import kotlin.math.roundToInt

class PngColorSpaceTest {
    @Test
    fun aPngWithoutColourChunksIsSrgb() {
        assertThat(colorSpaceOf()).isEqualTo(PngColorSpace.Srgb)
    }

    @Test
    fun aReadableProfileWinsOverAnSrgbChunkAsTheFormatOrdersThem() {
        val chunks = listOf("sRGB" to byteArrayOf(0), "iCCP" to iccp(displayP3Profile()))

        assertMatrix(rgb(colorSpaceOf(chunks)).toXyzD50, DISPLAY_P3_D50, tolerance = 1e-4)
    }

    @Test
    fun anSrgbChunkWinsOverGammaAndChromaticitiesAndAnUnreadableProfile() {
        val p3 = u32s(31_270, 32_900, 68_000, 32_000, 26_500, 69_000, 15_000, 6_000)
        val chunks = listOf("sRGB" to byteArrayOf(0), "iCCP" to ByteArray(4), "cHRM" to p3, "gAMA" to u32s(100_000))

        assertThat(colorSpaceOf(chunks)).isEqualTo(PngColorSpace.Srgb)
    }

    @Test
    fun anUnusableGammaOrChromaticitiesLeavesTheOtherInForce() {
        val p3 = u32s(31_270, 32_900, 68_000, 32_000, 26_500, 69_000, 15_000, 6_000)
        val flat = u32s(31_270, 0, 64_000, 33_000, 30_000, 60_000, 15_000, 6_000)

        val chromatic = rgb(colorSpaceOf(listOf("cHRM" to p3, "gAMA" to u32s(0))))
        val gamma = rgb(colorSpaceOf(listOf("cHRM" to flat, "gAMA" to u32s(50_000))))

        assertMatrix(chromatic.toXyzD50, DISPLAY_P3_D50)
        assertThat(chromatic.transfer).isEqualTo(SRGB_TRANSFER)
        assertMatrix(gamma.toXyzD50, SRGB_D50)
        assertThat(gamma.transfer.g).isEqualTo(2.0)
    }

    @Test
    fun chromaticitiesOutsideAnyDisplayArePassedOver() {
        // Red and green almost the same point: the matrix needs coefficients no display has.
        val wild = u32s(31_270, 32_900, 64_000, 33_000, 63_900, 33_100, 15_000, 6_000)

        assertThat(rgb(colorSpaceOf(listOf("cHRM" to wild, "gAMA" to u32s(50_000)))).toXyzD50.toList())
            .isEqualTo(rgb(colorSpaceOf(listOf("gAMA" to u32s(50_000)))).toXyzD50.toList())
    }

    @Test
    fun gammaAloneKeepsSrgbPrimariesWithItsCurve() {
        val space = rgb(colorSpaceOf(listOf("gAMA" to u32s(45_455))))

        assertThat(space.transfer).isEqualTo(PngTransfer(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 100_000.0 / 45_455))
        assertMatrix(space.toXyzD50, SRGB_D50)
    }

    @Test
    fun chromaticitiesAreAdaptedToD50() {
        val p3 = u32s(31_270, 32_900, 68_000, 32_000, 26_500, 69_000, 15_000, 6_000)
        val space = rgb(colorSpaceOf(listOf("cHRM" to p3, "gAMA" to u32s(45_455))))

        assertMatrix(space.toXyzD50, DISPLAY_P3_D50)
    }

    @Test
    fun chromaticitiesWithoutGammaTakeTheSrgbCurve() {
        val srgb = u32s(31_270, 32_900, 64_000, 33_000, 30_000, 60_000, 15_000, 6_000)
        val space = rgb(colorSpaceOf(listOf("cHRM" to srgb)))

        assertThat(space.transfer).isEqualTo(SRGB_TRANSFER)
        assertMatrix(space.toXyzD50, SRGB_D50)
    }

    @Test
    fun aZeroGammaOrAPointAtZeroYIsPassedOver() {
        val flat = u32s(31_270, 0, 64_000, 33_000, 30_000, 60_000, 15_000, 6_000)

        assertThat(colorSpaceOf(listOf("gAMA" to u32s(0)))).isEqualTo(PngColorSpace.Srgb)
        assertThat(colorSpaceOf(listOf("cHRM" to flat))).isEqualTo(PngColorSpace.Srgb)
    }

    @Test
    fun aMatrixProfileIsReadWithItsParametricCurve() {
        val space = rgb(colorSpaceOf(listOf("iCCP" to iccp(displayP3Profile()))))

        assertMatrix(space.toXyzD50, DISPLAY_P3_D50, tolerance = 1e-4)
        val t = space.transfer
        assertThat(doubleArrayOf(t.a, t.b, t.c, t.d, t.e, t.f, t.g).map { (it * 1000).roundToInt() })
            .isEqualTo(listOf(948, 52, 77, 40, 0, 0, 2400))
    }

    @Test
    fun everyParametricFunctionMapsToTheGeneralForm() {
        val cases =
            mapOf(
                0 to listOf(2.0) to PngTransfer(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 2.0),
                // A break below 0 is never reached, so it is read as 0; one inside the range is kept.
                1 to listOf(2.0, 0.5, 0.25) to PngTransfer(0.5, 0.25, 0.0, 0.0, 0.0, 0.0, 2.0),
                2 to listOf(2.0, 0.5, -0.25, 0.125) to PngTransfer(0.5, -0.25, 0.0, 0.5, 0.125, 0.125, 2.0),
                4 to listOf(2.0, 0.5, 0.25, 0.125, 0.5, 0.0625, 0.03125) to
                    PngTransfer(0.5, 0.25, 0.125, 0.5, 0.0625, 0.03125, 2.0),
            )
        for ((function, expected) in cases) {
            val curve = parametric(function.first, *function.second.toDoubleArray())

            assertThat(rgb(colorSpaceOf(listOf("iCCP" to iccp(profile(curve = curve))))).transfer).isEqualTo(expected)
        }
    }

    @Test
    fun aCurveTagIsAGammaTheIdentityOrReadAsSrgb() {
        val cases =
            listOf(
                curve(563) to PngTransfer(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 563 / 256.0),
                curve() to PngTransfer(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0),
                curve(0, 1000, 30_000, 65_535) to SRGB_TRANSFER,
            )
        for ((tag, expected) in cases) {
            assertThat(rgb(colorSpaceOf(listOf("iCCP" to iccp(profile(curve = tag))))).transfer).isEqualTo(expected)
        }
    }

    @Test
    fun aProfileThatIsNotAnRgbMatrixWithOneCurveIsPassedOver() {
        val gamma = "gAMA" to u32s(100_000)
        val cases =
            listOf(
                profile(colourSpace = "GRAY"),
                profile(connection = "Lab "),
                profile(omit = "bTRC"),
                profile(omit = "gXYZ"),
                profile(blueCurve = curve(300)),
                profile(curve = parametric(5, 1.0)),
                profile(curve = parametric(1, 2.0, 0.0, 0.25)),
                profile(curve = byteArrayOf(1, 2, 3)),
                profile(badOffset = true),
                // The platform reads gammas of -2 and -3 as HDR curves; no gamma at or below 0 is passed on.
                profile(curve = parametric(0, -2.0)),
                profile(curve = parametric(0, 0.0)),
                profile(columns = DoubleArray(9)),
                profile(columns = doubleArrayOf(0.48, 0.5, 0.41, 0.48, 0.5, 0.41, 0.0042, 0.0, 0.0049)),
                // Red with no luminance: no chromaticity for the platform to divide by.
                profile(columns = doubleArrayOf(0.0001, 0.0, 0.0, 0.5, 0.7, 0.1, 0.4641, 0.3, 0.7251)),
                // sRGB's colorants left at D65, not adapted to D50.
                profile(columns = SRGB_AT_D65),
                profile(columns = DISPLAY_P3_D50.map { it * 3 }.toDoubleArray()),
            )
        for (each in cases) {
            // The gamma beside the profile is used instead, so a passed-over profile shows as a pure gamma of 1.
            assertThat(rgb(colorSpaceOf(listOf("iCCP" to iccp(each), gamma))).transfer.g).isEqualTo(1.0)
        }
    }

    @Test
    fun aProfileThatCannotBeInflatedWholeIsPassedOver() {
        val profile = displayP3Profile()
        val wrongLength = profile.copyOf().also { it[3] = (it[3] + 1).toByte() }
        val cases =
            listOf(
                iccp(wrongLength),
                iccp(profile) + byteArrayOf(0),
                iccp(profile).copyOf(iccp(profile).size - 2),
                byteArrayOf('n'.code.toByte(), 0, 1) + TestPng.deflate(profile),
                ByteArray(90) { 'n'.code.toByte() },
                iccp(profile.copyOf(256 * 1024 + 1).also { setU32(it, 0, it.size.toLong()) }),
            )
        for (each in cases) assertThat(colorSpaceOf(listOf("iCCP" to each))).isEqualTo(PngColorSpace.Srgb)
    }

    @Test
    fun aProfileAtTheCapIsRead() {
        val atCap = displayP3Profile().copyOf(256 * 1024).also { setU32(it, 0, it.size.toLong()) }

        assertThat(colorSpaceOf(listOf("iCCP" to iccp(atCap)))).isInstanceOf(PngColorSpace.Rgb::class.java)
    }

    @Test
    fun corruptedProfilesEndInAColourSpace() {
        val random = kotlin.random.Random(7)
        val profile = displayP3Profile()
        repeat(3000) {
            val mutated = profile.copyOf()
            repeat(1 + random.nextInt(4)) { mutated[random.nextInt(mutated.size)] = random.nextInt(256).toByte() }

            // Passes by not throwing: every corrupted profile is read or passed over.
            colorSpaceOf(listOf("iCCP" to iccp(mutated)))
        }
    }

    @Test
    fun onlyTheFirstChunkOfAKindIsRead() {
        val chunks = listOf("gAMA" to u32s(0), "gAMA" to u32s(45_455))

        assertThat(colorSpaceOf(chunks)).isEqualTo(PngColorSpace.Srgb)
    }

    private fun colorSpaceOf(chunks: List<Pair<String, ByteArray>> = emptyList()): PngColorSpace {
        val png = TestPng(1, 1, 8, 2, beforeData = chunks).bytes()
        return (PngDecoder.decode(png, 1, 1, 1) as PngDecodeResult.Decoded).colorSpace
    }

    private fun rgb(space: PngColorSpace): PngColorSpace.Rgb {
        assertThat(space).isInstanceOf(PngColorSpace.Rgb::class.java)
        return space as PngColorSpace.Rgb
    }

    private fun assertMatrix(
        actual: FloatArray,
        expected: DoubleArray,
        tolerance: Double = 2e-3,
    ) {
        for (i in 0 until 9) assertThat(actual[i].toDouble()).isWithin(tolerance).of(expected[i])
    }

    private fun displayP3Profile(): ByteArray {
        val srgbCurve = parametric(3, 2.4, 1 / 1.055, 0.055 / 1.055, 1 / 12.92, 0.04045)
        return profile(curve = srgbCurve)
    }

    /** A minimal ICC profile: header, tag table, three XYZ columns and one curve shared by red, green and blue. */
    @Suppress("LongParameterList")
    private fun profile(
        colourSpace: String = "RGB ",
        connection: String = "XYZ ",
        curve: ByteArray = curve(563),
        blueCurve: ByteArray? = null,
        omit: String? = null,
        badOffset: Boolean = false,
        columns: DoubleArray = DISPLAY_P3_D50,
    ): ByteArray {
        val xyzColumns = (0 until 3).map { c -> xyz(*columns.copyOfRange(c * 3, c * 3 + 3)) }
        val tags =
            listOf(
                "rXYZ" to xyzColumns[0],
                "gXYZ" to xyzColumns[1],
                "bXYZ" to xyzColumns[2],
                "rTRC" to curve,
                "gTRC" to curve,
                "bTRC" to (blueCurve ?: curve),
            )
                .filter { it.first != omit }
        val dataStart = 132 + tags.size * 12
        val body = ByteArrayOutputStream()
        val table = ByteArrayOutputStream()
        for ((name, data) in tags) {
            val offset = if (badOffset && name == "rXYZ") 1_000_000 else dataStart + body.size()
            DataOutputStream(table).apply {
                write(name.toByteArray(Charsets.US_ASCII))
                writeInt(offset)
                writeInt(data.size)
            }
            body.write(data)
            while (body.size() % 4 != 0) body.write(0)
        }
        val header = ByteArray(128)
        colourSpace.toByteArray(Charsets.US_ASCII).copyInto(header, 16)
        connection.toByteArray(Charsets.US_ASCII).copyInto(header, 20)
        "acsp".toByteArray(Charsets.US_ASCII).copyInto(header, 36)
        val profile = header + u32s(tags.size.toLong()) + table.toByteArray() + body.toByteArray()
        setU32(profile, 0, profile.size.toLong())
        return profile
    }

    private fun xyz(vararg values: Double): ByteArray = ascii("XYZ ") + ByteArray(4) + fixed(*values)

    private fun parametric(
        function: Int,
        vararg parameters: Double,
    ): ByteArray = ascii("para") + ByteArray(4) + byteArrayOf(0, function.toByte(), 0, 0) + fixed(*parameters)

    private fun ascii(text: String): ByteArray = text.toByteArray(Charsets.US_ASCII)

    private fun curve(vararg entries: Int): ByteArray =
        "curv".toByteArray(Charsets.US_ASCII) + ByteArray(4) + u32s(entries.size.toLong()) +
            entries.flatMap { listOf((it ushr 8).toByte(), it.toByte()) }.toByteArray()

    private fun fixed(vararg values: Double): ByteArray =
        u32s(
            *values.map {
                (it * 65_536).roundToInt().toLong() and 0xFFFF_FFFFL
            }.toLongArray(),
        )

    private fun iccp(profile: ByteArray): ByteArray =
        "Profile".toByteArray(Charsets.US_ASCII) + byteArrayOf(0, 0) + TestPng.deflate(profile)

    private fun u32s(vararg values: Long): ByteArray =
        ByteArrayOutputStream()
            .also { out -> DataOutputStream(out).apply { values.forEach { writeInt(it.toInt()) } } }
            .toByteArray()

    private fun u32s(vararg values: Int): ByteArray = u32s(*values.map { it.toLong() }.toLongArray())

    private fun setU32(
        bytes: ByteArray,
        offset: Int,
        value: Long,
    ) {
        for (i in 0 until 4) bytes[offset + i] = (value ushr 24 - i * 8).toByte()
    }

    private companion object {
        // Column-major, Bradford-adapted to D50.
        val SRGB_D50 =
            doubleArrayOf(
                0.4360747, 0.2225045, 0.0139322,
                0.3850649, 0.7168786, 0.0971045,
                0.1430804, 0.0606169, 0.7141733,
            )
        val DISPLAY_P3_D50 =
            doubleArrayOf(0.515102, 0.241182, -0.001050, 0.291965, 0.692236, 0.041882, 0.157153, 0.066582, 0.784378)
        val SRGB_AT_D65 = doubleArrayOf(0.4124, 0.2126, 0.0193, 0.3576, 0.7152, 0.1192, 0.1805, 0.0722, 0.9505)
        val SRGB_TRANSFER = PngTransfer(1 / 1.055, 0.055 / 1.055, 1 / 12.92, 0.04045, 0.0, 0.0, 2.4)
    }
}

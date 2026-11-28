package `is`.walt.passes.ui

import android.graphics.ColorSpace
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.ParserConfig
import `is`.walt.passes.core.PngColorSpace
import `is`.walt.passes.core.PngTransfer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** The refusals of the display decode and the colour space it tags. The decode itself is `passes-core`'s. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BoundedImageDecodeTest {

    @Test
    fun sourceCeilingIs4096SquareAndMatchesTheParserDefault() {
        assertThat(MAX_SOURCE_PIXELS).isEqualTo(16_777_216L)
        assertThat(MAX_SOURCE_PIXELS).isEqualTo(ParserConfig.DEFAULT_MAX_IMAGE_PIXEL_COUNT.toLong())
    }

    @Test
    fun bytesThatAreNotAPngAreRefused() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(64)
        val gif = "GIF89a".toByteArray(Charsets.US_ASCII) + ByteArray(64)
        val webp = "RIFF".toByteArray(Charsets.US_ASCII) + ByteArray(4) + "WEBPVP8 ".toByteArray(Charsets.US_ASCII)
        val heif = ByteArray(4) + "ftypheic".toByteArray(Charsets.US_ASCII) + ByteArray(64)

        for (bytes in listOf(jpeg, gif, webp, heif, ByteArray(64), ByteArray(0), pngHeader(8, 8).copyOf(16))) {
            assertThat(refusal(bytes)).isEqualTo(ImageDecodeRejection.NotPng)
        }
    }

    @Test
    fun pngOverTheCeilingIsRefusedFromItsHeaderWhateverItsInterlace() {
        val over = ImageDecodeRejection.ExceedsArea
        for (interlaced in listOf(false, true)) {
            assertThat(refusal(pngHeader(width = 4097, height = 4096, interlaced))).isEqualTo(over)
            // Sides are unsigned 32-bit: -1 reads as 4294967295.
            assertThat(refusal(pngHeader(width = -1, height = -1, interlaced))).isEqualTo(over)
        }
        assertThat(refusal(pngHeader(width = 65_536, height = 1))).isEqualTo(over)
    }

    @Test
    fun aPngThatEndsInsideItsHeaderIsMalformed() {
        val interlaced = pngHeader(width = 1921, height = 1920, interlaced = true)
        for (png in listOf(pngHeader(width = 8, height = 8), interlaced)) {
            assertThat(refusal(png)).isEqualTo(ImageDecodeRejection.Malformed)
        }
    }

    @Test
    fun srgbAndMatchingNumbersTagTheNamedSpace() {
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)
        val p3 = ColorSpace.get(ColorSpace.Named.DISPLAY_P3)

        assertThat(PngColorSpace.Srgb.toPlatform()).isEqualTo(srgb)
        assertThat(PngColorSpace.Rgb(SRGB_D50, SRGB_CURVE).toPlatform()).isEqualTo(srgb)
        assertThat(PngColorSpace.Rgb(DISPLAY_P3_D50, SRGB_CURVE).toPlatform()).isEqualTo(p3)
    }

    @Test
    fun otherNumbersTagASpaceOfTheirOwn() {
        val space = PngColorSpace.Rgb(DISPLAY_P3_D50, PngTransfer(1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.8)).toPlatform()

        assertThat(space).isInstanceOf(ColorSpace.Rgb::class.java)
        assertThat((space as ColorSpace.Rgb).transferParameters?.g).isEqualTo(1.8)
    }

    @Test
    fun numbersThePlatformRefusesTagSrgb() {
        // d past 1 and a falling curve are both refused by the platform's own checks.
        val pastOne = PngTransfer(1.0, 0.0, 0.0, 2.0, 0.0, 0.0, 2.2)
        val falling = PngTransfer(-1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 2.2)
        val refused = listOf(pastOne, falling)
        val srgb = ColorSpace.get(ColorSpace.Named.SRGB)

        for (transfer in refused) assertThat(PngColorSpace.Rgb(DISPLAY_P3_D50, transfer).toPlatform()).isEqualTo(srgb)
    }

    private fun refusal(png: ByteArray): ImageDecodeRejection? =
        (decodePassImage(png, ImageRenderBounds.Default) as? PassImage.Refused)?.reason

    // A PNG signature and an IHDR chunk cut before its CRC: all the header check reads.
    private fun pngHeader(
        width: Int,
        height: Int,
        interlaced: Boolean = false,
    ): ByteArray =
        ByteArrayOutputStream().also { out ->
            DataOutputStream(out).apply {
                write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
                writeInt(13)
                write("IHDR".toByteArray(Charsets.US_ASCII))
                writeInt(width)
                writeInt(height)
                write(byteArrayOf(8, 0, 0, 0, if (interlaced) 1 else 0))
            }
        }.toByteArray()

    private companion object {
        // Column-major, Bradford-adapted to D50.
        val SRGB_D50 =
            floatArrayOf(
                0.4360747f, 0.2225045f, 0.0139322f,
                0.3850649f, 0.7168786f, 0.0971045f,
                0.1430804f, 0.0606169f, 0.7141733f,
            )
        val DISPLAY_P3_D50 =
            floatArrayOf(
                0.515102f, 0.241182f, -0.001050f,
                0.291965f, 0.692236f, 0.041882f,
                0.157153f, 0.066582f, 0.784378f,
            )
        val SRGB_CURVE = PngTransfer(1 / 1.055, 0.055 / 1.055, 1 / 12.92, 0.04045, 0.0, 0.0, 2.4)
    }
}

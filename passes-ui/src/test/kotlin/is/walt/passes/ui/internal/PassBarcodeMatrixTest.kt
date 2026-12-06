package `is`.walt.passes.ui.internal

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.MultiFormatWriter
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import org.junit.Test

class PassBarcodeMatrixTest {
    @Test
    fun declaredUtf8PayloadRoundTripsInEveryTwoDimensionalFormat() {
        for (format in TWO_DIMENSIONAL) {
            val matrix = encode("Ticket-東京-123", "utf-8", format)
            assertWithMessage("$format").that(matrix).isNotNull()
            assertWithMessage("$format").that(decode(matrix!!)).isEqualTo("Ticket-東京-123")
        }
    }

    @Test
    fun aCharsetOffTheKernelAllowlistIsRefusedEvenForAsciiText() {
        for (format in TWO_DIMENSIONAL + BarcodeFormat.CODE_128) {
            for (declared in listOf("windows-1251", "KOI8-R", "Shift_JIS", "GB18030")) {
                assertWithMessage("$format $declared").that(encode("ABC-42", declared, format)).isNull()
            }
        }
    }

    @Test
    fun latin1TextDeclaredUtf8IsEncodedAsUtf8AndRoundTrips() {
        for (format in TWO_DIMENSIONAL) {
            val matrix = encode("café-123", "utf-8", format)
            val latin1Symbol = MultiFormatWriter().encode("café-123", format, SIZE, SIZE)
            assertWithMessage("$format").that(matrix).isNotEqualTo(latin1Symbol)
            assertWithMessage("$format").that(decode(matrix!!)).isEqualTo("café-123")
        }
    }

    @Test
    fun charsetWithNoEciAssignmentIsRefusedWhenItsBytesDifferFromLatin1() {
        for (format in TWO_DIMENSIONAL) {
            assertWithMessage("$format").that(encode("abc", "UTF-16", format)).isNull()
        }
    }

    @Test
    fun latin1PayloadIsTheSameSymbolAsAnUnhintedEncode() {
        for (format in TWO_DIMENSIONAL) {
            for (declared in listOf("iso-8859-1", "ISO-8859-1", "utf-8")) {
                val message = if (declared == "utf-8") "PLAIN-ASCII-123" else "café-123"
                val expected = MultiFormatWriter().encode(message, format, SIZE, SIZE)
                assertWithMessage("$format $declared").that(encode(message, declared, format)).isEqualTo(expected)
            }
        }
    }

    @Test
    fun payloadTheDeclaredCharsetCannotRepresentIsRefused() {
        for (format in TWO_DIMENSIONAL) {
            assertWithMessage("$format").that(encode("Ticket-東京-123", "iso-8859-1", format)).isNull()
        }
    }

    @Test
    fun unknownOrMalformedCharsetNameIsRefused() {
        assertThat(encode("abc", "no-such-charset", BarcodeFormat.QR_CODE)).isNull()
        assertThat(encode("abc", "", BarcodeFormat.QR_CODE)).isNull()
        assertThat(encode("abc", "utf 8!", BarcodeFormat.QR_CODE)).isNull()
    }

    @Test
    fun code128AsciiRoundTripsAndNonAsciiIsRefused() {
        val matrix = encodePassBarcodeMatrix("ABC-123", "utf-8", BarcodeFormat.CODE_128, 960, 288)
        assertThat(decode(matrix!!)).isEqualTo("ABC-123")
        assertThat(encodePassBarcodeMatrix("東京", "utf-8", BarcodeFormat.CODE_128, 960, 288)).isNull()
    }

    @Test
    fun aCode128SymbolOverThePixelBudgetIsRefused() {
        val messages = listOf("A".repeat(340), SWITCHING, "A".repeat(8192), "\u0001a".repeat(100) + " ".repeat(7992))
        for (message in messages) {
            val unbounded = unboundedCode128(message)
            assertWithMessage("${message.length} characters, unbounded").that(unbounded.pixels()).isGreaterThan(BUDGET)
            assertWithMessage("${message.length} characters").that(code128(message)).isNull()
        }
    }

    @Test
    fun aCode128SymbolWithinThePixelBudgetIsEncodedWhole() {
        val message = "A".repeat(300)
        val matrix = code128(message)

        assertThat(matrix).isEqualTo(unboundedCode128(message))
        assertThat(matrix!!.width).isGreaterThan(WIDE_WIDTH)
        assertThat(matrix.pixels()).isAtMost(BUDGET)
    }

    @Test
    fun theBudgetRefusesNoSymbolOfAFormatWhoseWriterBoundsItself() {
        val sized = mapOf(
            BarcodeFormat.QR_CODE to (SIZE to SIZE),
            BarcodeFormat.AZTEC to (SIZE to SIZE),
            BarcodeFormat.PDF_417 to (WIDE_WIDTH to WIDE_HEIGHT),
        )
        for ((format, size) in sized) {
            val (width, height) = size
            for (chars in listOf(1, 10, 60, 150, 300, 600, 1000, 1500, 2000, 4000, 8192)) {
                val message = "7".repeat(chars)
                val unbounded = runCatching { MultiFormatWriter().encode(message, format, width, height) }.getOrNull()
                val bounded = encodePassBarcodeMatrix(message, "iso-8859-1", format, width, height)
                assertWithMessage("$format $chars").that(bounded).isEqualTo(unbounded)
            }
        }
    }

    @Test
    fun aCode128MessageIsRefusedUnencodedOnlyWhenNoSymbolOfItCouldFit() {
        // Digits pack two to a symbol, the tightest Code 128 gets, so their symbol is the smallest of its length.
        for (chars in 1..1400) {
            if (code128CanFit(chars, WIDE_HEIGHT)) continue
            assertWithMessage("$chars digits").that(unboundedCode128("7".repeat(chars)).pixels()).isGreaterThan(BUDGET)
        }
        assertThat(code128CanFit(652, WIDE_HEIGHT)).isTrue()
        assertThat(code128CanFit(700, WIDE_HEIGHT)).isFalse()
        assertThat(code128CanFit(8192, WIDE_HEIGHT)).isFalse()
    }

    /** Short enough to be encoded, so it is the matrix the writer returns that is refused. */
    @Test
    fun aMessageThatIsEncodedAndComesBackOverTheBudgetIsRefused() {
        for (message in listOf("A".repeat(340), SWITCHING)) {
            assertThat(code128CanFit(message.length, WIDE_HEIGHT)).isTrue()
            assertThat(unboundedCode128(message).pixels()).isGreaterThan(BUDGET)
            assertThat(code128(message)).isNull()
        }
    }

    private fun code128(message: String): BitMatrix? =
        encodePassBarcodeMatrix(message, "iso-8859-1", BarcodeFormat.CODE_128, WIDE_WIDTH, WIDE_HEIGHT)

    private fun unboundedCode128(message: String): BitMatrix =
        MultiFormatWriter().encode(message, BarcodeFormat.CODE_128, WIDE_WIDTH, WIDE_HEIGHT)

    private fun BitMatrix.pixels(): Long = width.toLong() * height

    private fun encode(
        message: String,
        declared: String,
        format: BarcodeFormat,
    ): BitMatrix? = encodePassBarcodeMatrix(message, declared, format, SIZE, SIZE)

    private fun decode(matrix: BitMatrix): String {
        val pixels = IntArray(matrix.width * matrix.height)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                pixels[y * matrix.width + x] = if (matrix.get(x, y)) BLACK else WHITE
            }
        }
        val source = RGBLuminanceSource(matrix.width, matrix.height, pixels)
        return MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    }

    private companion object {
        const val SIZE = 720

        // What the face asks a wide code at: 320 x 96 dp at three pixels to the dp.
        const val WIDE_WIDTH = 960
        const val WIDE_HEIGHT = 288
        const val BUDGET = MAX_CODE_MATRIX_PIXELS

        /** A control character then a lower-case letter, over and over: the writer changes code set at each one. */
        val SWITCHING = "\u0001a".repeat(330)
        const val BLACK = 0xFF000000.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        val TWO_DIMENSIONAL = listOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417)
    }
}

package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** What decides how a washed face draws issuer text; runs on Robolectric's ICU, which holds the emoji properties. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PassFaceWashHelpersTest {

    @Test
    fun textThatCanOnlyTakeItsInkIsNotSentThroughTheMask() {
        val plain =
            listOf(
                "",
                "Gate 12, seat 4A: #1 * 20% off",
                "Z\u00FCrich \u2192 K\u00F8benhavn", // an arrow that is no emoji
                "\u0645\u0631\u062D\u0628\u0627 \u05E9\u05DC\u05D5\u05DD \u6771\u4EAC",
                "A\u0301\u0316", // marks stacked on a letter
                "\u202E\u2068\u2069", // bidi controls
            )
        for (text in plain) assertWithMessage(text).that(mayDrawInColour(text)).isFalse()
    }

    @Test
    fun anEmojiAPartOfOneOrACodePointThePlatformDoesNotKnowIsSentThroughTheMask() {
        val coloured =
            listOf(
                "\u2705 Valid", // a tick
                "Valid \uD83D\uDFE2", // a green circle, past the BMP
                "1\uFE0F\u20E3", // a keycap, built on an ASCII digit
                "\uD83C\uDDE9\uD83C\uDDF0", // a flag, two regional indicators
                "\u00A9 Acme", // a sign that is an emoji when a selector says so
                "\u2764\uFE0F", // a heart with its emoji selector
                "\uD83D\uDC69\u200D\uD83D\uDE80", // a joined sequence
                "\uE000", // private use
                "\uD83F\uDFFD", // U+1FFFD, unassigned: an emoji newer than the platform
            )
        for (text in coloured) assertWithMessage(text).that(mayDrawInColour(text)).isTrue()
    }

    /** Text is drawn black under the mask, so black must come out as the whole ink and white as none of it. */
    @Test
    fun theMaskTurnsBlackIntoTheInkAndWhiteIntoNothing() {
        val ink = Color(0xFF2B2440)
        val mask = inkMask(ink).values

        fun through(red: Int, green: Int, blue: Int, alpha: Int): List<Int> =
            (0 until 4).map { row ->
                val of = mask.slice(row * 5 until row * 5 + 5)
                (of[0] * red + of[1] * green + of[2] * blue + of[3] * alpha + of[4]).toInt().coerceIn(0, 255)
            }

        assertThat(through(0, 0, 0, 255)).isEqualTo(listOf(0x2B, 0x24, 0x40, 255))
        assertThat(through(0, 0, 0, 128)).isEqualTo(listOf(0x2B, 0x24, 0x40, 128))
        assertThat(through(0, 0, 0, 0)).isEqualTo(listOf(0x2B, 0x24, 0x40, 0))
        assertThat(through(255, 255, 255, 255).last()).isEqualTo(0)
        // A saturated green, as a tick's ground is: the ink's own colour, part of its strength.
        assertThat(through(0, 200, 0, 255).take(3)).isEqualTo(listOf(0x2B, 0x24, 0x40))
        assertThat(through(0, 200, 0, 255).last()).isIn(100..125)
    }
}

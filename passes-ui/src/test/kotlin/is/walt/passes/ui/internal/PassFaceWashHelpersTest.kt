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
                "Zürich → København", // an arrow that is no emoji
                "مرحبا שלום 東京",
                "Á̖", // marks stacked on a letter
                "‮⁨⁩", // bidi controls
            )
        for (text in plain) assertWithMessage(text).that(mayDrawInColour(text)).isFalse()
    }

    @Test
    fun anEmojiAPartOfOneOrACodePointThePlatformDoesNotKnowIsSentThroughTheMask() {
        val coloured =
            listOf(
                "✅ Valid", // a tick
                "Valid 🟢", // a green circle, past the BMP
                "1️⃣", // a keycap, built on an ASCII digit
                "🇩🇰", // a flag, two regional indicators
                "© Acme", // a sign that is an emoji when a selector says so
                "❤️", // a heart with its emoji selector
                "👩‍🚀", // a joined sequence
                "", // private use
                "🿽", // U+1FFFD, unassigned: an emoji newer than the platform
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
                val at = row * 5
                val sum = mask[at] * red + mask[at + 1] * green + mask[at + 2] * blue + mask[at + 3] * alpha + mask[at + 4]
                sum.toInt().coerceIn(0, 255)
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

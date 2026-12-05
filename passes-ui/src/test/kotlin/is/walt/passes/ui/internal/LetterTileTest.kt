package `is`.walt.passes.ui.internal

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Runs on Robolectric's ICU, which holds the emoji property the tile's letter is tested against. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class LetterTileTest {
    @Test
    fun theLetterIsTheFirstLetterOrDigitOfTheName() {
        assertThat(tileLetter("Acme Rail")).isEqualTo("A")
        assertThat(tileLetter("\u00F8rsted")).isEqualTo("\u00F8")
        assertThat(tileLetter("7 Rivers")).isEqualTo("7")
        assertThat(tileLetter("\uD835\uDD38 Maths")).isEqualTo("\uD835\uDD38")
    }

    @Test
    fun whitespaceFormatControlAndPunctuationAheadOfItAreSkipped() {
        // A right-to-left override, a zero-width space, a no-break space, a tab, a BOM and a quote, then the name.
        assertThat(tileLetter("\u202E\u200B\u00A0\t\uFEFF\u00ABZebra\u00BB")).isEqualTo("Z")
    }

    /** An emoji draws in its own colours, so the tile never shows one: a tick, a lock, a flag, a keycap. */
    @Test
    fun anEmojiOrSymbolIsNeverTheLetter() {
        assertThat(tileLetter("\u2705 Bank")).isEqualTo("B")
        assertThat(tileLetter("\uD83D\uDD12Acme")).isEqualTo("A")
        assertThat(tileLetter("\uD83C\uDDE9\uD83C\uDDF0 Rail")).isEqualTo("R")
        assertThat(tileLetter("\u2605\u2122 Star")).isEqualTo("S")
        // U+2139 is a letter by category and an emoji by property.
        assertThat(tileLetter("\u2139 Desk")).isEqualTo("D")
        // The base of a keycap is a plain digit once its variation selector and its cap are dropped.
        assertThat(tileLetter("1\uFE0F\u20E3 Stop")).isEqualTo("1")
    }

    @Test
    fun aNameWithNoLetterOrDigitGivesAnEmptyTile() {
        for (name in listOf("", " \u200B\u202E", "\u2605\u2605\u2605", "\u2705", "\uD83C\uDDE9\uD83C\uDDF0")) {
            assertThat(tileLetter(name)).isEmpty()
        }
    }

    @Test
    fun aLetterTakesTheAccentThatComposesWithItAndNoMarksBeyond() {
        assertThat(tileLetter("e\u0301cole")).isEqualTo("\u00E9")
        assertThat(tileLetter("a" + "\u0301".repeat(4_000) + "b")).isEqualTo("\u00E1")
        assertThat(tileLetter("x" + "\u0316".repeat(4_000))).isEqualTo("x")
    }
}

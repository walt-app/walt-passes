package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.theme.DisplayFace
import org.junit.Test

/** Which style a string on the face takes from the host's display face (ADR 0003, display face). */
class DisplayFaceStyleTest {

    private val base =
        TextStyle(
            color = Color.Red,
            fontSize = 36.sp,
            fontWeight = FontWeight.Normal,
            fontFamily = FontFamily.SansSerif,
            letterSpacing = 0.5.sp,
            lineHeight = 44.sp,
        )
    private val asked = mutableListOf<Int>()
    private val latin = face { it in 0x20..0x7E }

    @Test
    fun aStringTheFaceDrawsWholeTakesItsFamilyWeightAndLetterSpacing() {
        val style = latin.styleFor("Gate 12", base)

        assertThat(style.fontFamily).isEqualTo(FontFamily.Serif)
        assertThat(style.fontWeight).isEqualTo(FontWeight.Black)
        assertThat(style.letterSpacing).isEqualTo(0.05.em)
    }

    @Test
    fun aStringTheFaceDrawsNoneOfKeepsTheRegularStyle() {
        assertThat(latin.styleFor("東京", base)).isEqualTo(base)
    }

    @Test
    fun oneCodePointTheFaceDoesNotDrawSendsTheWholeStringToTheRegularStyle() {
        assertThat(latin.styleFor("Café", base)).isEqualTo(base)
        assertThat(latin.styleFor("Gate 12 東", base)).isEqualTo(base)
    }

    @Test
    fun aRightToLeftStringIsJudgedAsAnyOther() {
        val hebrew = face { it in 0x05D0..0x05EA || it == ' '.code }

        assertThat(hebrew.styleFor("תל אביב", base).fontFamily).isEqualTo(FontFamily.Serif)
        assertThat(hebrew.styleFor("תל אביב A", base)).isEqualTo(base)
        assertThat(latin.styleFor("תל אביב", base)).isEqualTo(base)
    }

    @Test
    fun aLineFeedIsNotAskedAbout() {
        val style = latin.styleFor("Gate\n12", base)

        assertThat(style.fontFamily).isEqualTo(FontFamily.Serif)
        assertThat(asked).doesNotContain('\n'.code)
    }

    @Test
    fun everyOtherControlIsTheHostsToJudge() {
        // A carriage return and a bidi control inside the string reach the predicate, which here refuses them.
        assertThat(latin.styleFor("Gate\r\n12", base)).isEqualTo(base)
        assertThat(latin.styleFor("Gate ‮12", base)).isEqualTo(base)
        assertThat(asked).containsAtLeast('\r'.code, 0x202E)
    }

    @Test
    fun theIsolatesTheFaceAddsAreNotPartOfTheStringJudged() {
        // The pick is made on the bare string; a caller that judged the wrapped one would lose the face.
        assertThat(latin.styleFor("LIS", base).fontFamily).isEqualTo(FontFamily.Serif)
        assertThat(latin.styleFor(isolated("LIS"), base)).isEqualTo(base)
    }

    @Test
    fun aCodePointPastTheBasicPlaneIsAskedAboutWhole() {
        latin.styleFor("A😀", base)

        assertThat(asked).containsExactly('A'.code, 0x1F600).inOrder()
    }

    @Test
    fun nothingElseTheHostsStyleStatesCrosses() {
        val loud =
            DisplayFace(
                style =
                    TextStyle(
                        color = Color.Green,
                        fontSize = 96.sp,
                        fontWeight = FontWeight.Black,
                        fontStyle = FontStyle.Italic,
                        fontFamily = FontFamily.Serif,
                        letterSpacing = 0.05.em,
                        background = Color.Yellow,
                        textDecoration = TextDecoration.Underline,
                        lineHeight = 120.sp,
                    ),
                draws = { true },
            )

        val expected = base.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, letterSpacing = 0.05.em)
        assertThat(loud.styleFor("Gate 12", base)).isEqualTo(expected)
    }

    @Test
    fun whatTheHostsStyleLeavesUnstatedStaysTheFacesOwn() {
        val familyAlone = DisplayFace(TextStyle(fontFamily = FontFamily.Serif), draws = { true })

        assertThat(familyAlone.styleFor("Gate 12", base)).isEqualTo(base.copy(fontFamily = FontFamily.Serif))
    }

    private fun face(draws: (Int) -> Boolean) =
        DisplayFace(
            style = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Black, letterSpacing = 0.05.em),
            draws = { codePoint -> asked += codePoint; draws(codePoint) },
        )
}

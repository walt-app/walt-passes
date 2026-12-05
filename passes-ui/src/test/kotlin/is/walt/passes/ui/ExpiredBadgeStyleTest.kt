package `is`.walt.passes.ui

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.ui.theme.ArgbColor
import `is`.walt.passes.ui.theme.ExpiredBadgeStyle
import `is`.walt.passes.ui.theme.wcagContrast
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.reflect.full.primaryConstructor

/** The wash pair a host hands `PassFront`: refused unless a washed face is readable in it (ADR 0003 D2, D7). */
class ExpiredBadgeStyleTest {

    @Test
    fun aWashPairAtFourAndAHalfToOneOrBetterIsTaken() {
        // #767676 on white is the darkest grey WCAG AA admits, 4.54 to one, in either order.
        assertThat(style(ground = WHITE, ink = GREY_AA).washInk).isEqualTo(ArgbColor(GREY_AA))
        assertThat(style(ground = GREY_AA, ink = WHITE).washGround).isEqualTo(ArgbColor(GREY_AA))
        assertThat(style(ground = BLACK, ink = WHITE).washGround).isEqualTo(ArgbColor(BLACK))
    }

    @Test
    fun aWashPairUnderFourAndAHalfToOneIsRefused() {
        // One step lighter than the grey above: 4.48 to one.
        assertThrows(IllegalArgumentException::class.java) { style(ground = WHITE, ink = GREY_JUST_UNDER) }
        assertThrows(IllegalArgumentException::class.java) { style(ground = GREY_JUST_UNDER, ink = WHITE) }
        assertThrows(IllegalArgumentException::class.java) { style(ground = WHITE, ink = WHITE) }
    }

    @Test
    fun aWashColourThatIsNotOpaqueIsRefused() {
        val nearlyOpaque = 0xFE000000.toInt()
        assertThrows(IllegalArgumentException::class.java) { style(ground = WHITE, ink = nearlyOpaque) }
        assertThrows(IllegalArgumentException::class.java) { style(ground = nearlyOpaque, ink = WHITE) }
        assertThrows(IllegalArgumentException::class.java) { style(ground = 0x00FFFFFF, ink = BLACK) }
    }

    @Test
    fun aCopyIsHeldToTheSameRule() {
        val taken = style(ground = WHITE, ink = BLACK)

        assertThrows(IllegalArgumentException::class.java) { taken.copy(washInk = ArgbColor(WHITE)) }
        assertThrows(IllegalArgumentException::class.java) { taken.copy(washGround = ArgbColor(0x80FFFFFF.toInt())) }
    }

    /** A host whose theme is refused reads which pair failed and by how much. */
    @Test
    fun aRefusalNamesThePairAndItsRatio() {
        val tooClose = assertThrows(IllegalArgumentException::class.java) { style(WHITE, GREY_JUST_UNDER) }
        val notOpaque = assertThrows(IllegalArgumentException::class.java) { style(WHITE, 0x80000000.toInt()) }

        assertThat(tooClose).hasMessageThat().contains("wash ground FFFFFFFF, wash ink FF777777 is 4.48")
        assertThat(notOpaque).hasMessageThat().contains("wash ground FFFFFFFF, wash ink 80000000")
    }

    /** A default would draw a washed face in colours the host never chose (ADR 0003 D3). */
    @Test
    fun theWashPairHasNoDefault() {
        val parameters = checkNotNull(ExpiredBadgeStyle::class.primaryConstructor).parameters

        assertThat(parameters.map { it.name }).containsAtLeast("washGround", "washInk")
        assertThat(parameters.filter { it.isOptional }).isEmpty()
    }

    @Test
    fun contrastIsWcagsRatioWhicheverColourComesFirst() {
        assertThat(wcagContrast(ArgbColor(BLACK), ArgbColor(WHITE))).isWithin(0.001).of(21.0)
        assertThat(wcagContrast(ArgbColor(WHITE), ArgbColor(BLACK))).isWithin(0.001).of(21.0)
        assertThat(wcagContrast(ArgbColor(WHITE), ArgbColor(WHITE))).isWithin(0.001).of(1.0)
        assertThat(wcagContrast(ArgbColor(WHITE), ArgbColor(GREY_AA))).isWithin(0.01).of(4.54)
        // Pure green against pure blue, where the three channels weigh most unlike each other.
        assertThat(wcagContrast(ArgbColor(0xFF00FF00.toInt()), ArgbColor(0xFF0000FF.toInt()))).isWithin(0.01).of(6.26)
    }

    private fun style(ground: Int, ink: Int) =
        ExpiredBadgeStyle(
            pillBackground = ArgbColor(BLACK),
            pillForeground = ArgbColor(WHITE),
            scrimAlpha = 96,
            washGround = ArgbColor(ground),
            washInk = ArgbColor(ink),
        )

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
        const val GREY_AA = 0xFF767676.toInt()
        const val GREY_JUST_UNDER = 0xFF777777.toInt()
    }
}

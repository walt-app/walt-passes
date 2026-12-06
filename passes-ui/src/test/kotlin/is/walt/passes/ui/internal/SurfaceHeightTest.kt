package `is`.walt.passes.ui.internal

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrain
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class SurfaceHeightTest {
    /** A fixed size is what a layout hands a child that fills it, as the face's background does. */
    @Test
    fun composeHoldsEachBoundAsAFixedSizeBesideAnyWidthAScreenHas() {
        Constraints.fixed(WIDEST_BESIDE_A_FACE, MAX_FACE_HEIGHT_PX)
        Constraints.fixed(WIDEST_BESIDE_A_BACK, MAX_BACK_HEIGHT_PX)
    }

    @Test
    fun aBackLeavesAsMuchAgainForWhatAHostLaysOutAroundIt() {
        Constraints.fixed(WIDEST_BESIDE_A_BACK, MAX_BACK_HEIGHT_PX * 2)
        assertThrows(IllegalArgumentException::class.java) {
            Constraints.fixed(WIDEST_BESIDE_A_BACK, MAX_BACK_HEIGHT_PX * 2 + 1)
        }
    }

    @Test
    fun anOpenHeightIsHeldToTheBound() {
        val held = Constraints(maxWidth = 1080).noTallerThan(MAX_BACK_HEIGHT_PX)

        assertThat(held.maxHeight).isEqualTo(MAX_BACK_HEIGHT_PX)
        assertThat(held.maxWidth).isEqualTo(1080)
    }

    @Test
    fun aHostsSmallerHeightStandsAndALargerLeastHeightIsHeldToo() {
        val short = Constraints(maxWidth = 1080, maxHeight = 500)
        assertThat(short.noTallerThan(MAX_FACE_HEIGHT_PX).maxHeight).isEqualTo(500)

        val tall = Constraints(minWidth = 1080, maxWidth = 1080, minHeight = 60_000, maxHeight = 60_000)
        val held = tall.noTallerThan(MAX_FACE_HEIGHT_PX)
        assertThat(held.minHeight).isEqualTo(MAX_FACE_HEIGHT_PX)
        assertThat(held.maxHeight).isEqualTo(MAX_FACE_HEIGHT_PX)
    }

    /** Compose pairs a height this tall only with a narrow width, so beside a wider one the height is held lower. */
    @Test
    fun besideAWidthNoScreenHasTheHeightIsOneComposeCanStillPairWithIt() {
        for (width in listOf(WIDEST_BESIDE_A_BACK + 1, 40_000, 100_000)) {
            val held = Constraints(minWidth = width, maxWidth = width).noTallerThan(MAX_BACK_HEIGHT_PX)

            assertThat(held.maxHeight).isLessThan(MAX_BACK_HEIGHT_PX)
            Constraints.fixed(held.maxWidth, held.maxHeight)
        }
    }

    /** What a host that asks for an intrinsic height is told, given only a width. */
    @Test
    fun theTallestBesideAWidthIsTheBoundOrLessWhereComposeCannotPairThem() {
        assertThat(tallestBeside(1080, MAX_BACK_HEIGHT_PX)).isEqualTo(MAX_BACK_HEIGHT_PX)
        assertThat(tallestBeside(Constraints.Infinity, MAX_BACK_HEIGHT_PX)).isEqualTo(MAX_BACK_HEIGHT_PX)
        for (width in listOf(WIDEST_BESIDE_A_BACK + 1, 40_000, 300_000)) {
            val tallest = tallestBeside(width, MAX_BACK_HEIGHT_PX)

            assertThat(tallest).isLessThan(MAX_BACK_HEIGHT_PX)
            Constraints.fixedHeight(tallest).constrain(Constraints.fitPrioritizingWidth(width, width, 0, tallest))
        }
    }

    @Test
    fun aSumOfRowsIsHeldToTheTallestEvenWhenItWrapsPastTheLargestInt() {
        assertThat(heldSum(500, MAX_FACE_HEIGHT_PX)).isEqualTo(500)
        assertThat(heldSum(40_000, MAX_FACE_HEIGHT_PX)).isEqualTo(MAX_FACE_HEIGHT_PX)
        assertThat(heldSum(Int.MAX_VALUE + 1, MAX_FACE_HEIGHT_PX)).isEqualTo(MAX_FACE_HEIGHT_PX)
    }

    @Test
    fun anOpenWidthIsLeftOpen() {
        val held = Constraints().noTallerThan(MAX_FACE_HEIGHT_PX)

        assertThat(held.hasBoundedWidth).isFalse()
        assertThat(held.maxHeight).isEqualTo(MAX_FACE_HEIGHT_PX)
    }

    private companion object {
        const val WIDEST_BESIDE_A_FACE = 65_534
        const val WIDEST_BESIDE_A_BACK = 8_190
    }
}

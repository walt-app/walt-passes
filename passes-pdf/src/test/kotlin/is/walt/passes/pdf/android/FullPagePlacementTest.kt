package `is`.walt.passes.pdf.android

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Where a full-page render puts the page in its slot: the rect painted white, the rest left clear. */
class FullPagePlacementTest {

    @Test
    fun landscapePageInPortraitSlotFillsTheWidthWithBarsAboveAndBelow() {
        // 400x200 at scale 0.75 is 300x150, centred in 300x600: bars of 225 px top and bottom.
        val placement = fullPagePlacement(pageWidth = 400, pageHeight = 200, slotWidth = 300, slotHeight = 600)
        assertThat(placement.scale).isWithin(1e-6f).of(0.75f)
        assertThat(placement.pageRect).isEqualTo(PixelRect(left = 0, top = 225, right = 300, bottom = 375))
    }

    @Test
    fun portraitPageInLandscapeSlotFillsTheHeightWithBarsAtTheSides() {
        val placement = fullPagePlacement(pageWidth = 200, pageHeight = 400, slotWidth = 600, slotHeight = 300)
        assertThat(placement.pageRect).isEqualTo(PixelRect(left = 225, top = 0, right = 375, bottom = 300))
    }

    @Test
    fun pageOfTheSlotsAspectFillsTheWholeSlot() {
        val placement = fullPagePlacement(pageWidth = 612, pageHeight = 792, slotWidth = 612 * 2, slotHeight = 792 * 2)
        assertThat(placement.pageRect).isEqualTo(PixelRect(0, 0, 612 * 2, 792 * 2))
    }

    @Test
    fun theRectIsTheTransformedPageRoundedToWholePixels() {
        // Letter into the stored-thumbnail box: 600 wide, 776.47 tall, centred at 11.76 px.
        val placement = fullPagePlacement(pageWidth = 612, pageHeight = 792, slotWidth = 600, slotHeight = 800)
        assertThat(placement.dx).isWithin(1e-3f).of(0f)
        assertThat(placement.dy).isWithin(1e-3f).of(11.765f)
        assertThat(placement.pageRect).isEqualTo(PixelRect(left = 0, top = 12, right = 600, bottom = 788))
    }

    @Test
    fun theRectNeverLeavesTheSlot() {
        for ((pageW, pageH) in listOf(1 to 14_400, 14_400 to 1, 3 to 7, 595 to 842, 842 to 595)) {
            for ((slotW, slotH) in listOf(1 to 1, 7 to 3, 1080 to 1920, 2048 to 2048)) {
                val rect = fullPagePlacement(pageW, pageH, slotW, slotH).pageRect
                assertThat(rect.left).isAtLeast(0)
                assertThat(rect.top).isAtLeast(0)
                assertThat(rect.right).isAtMost(slotW)
                assertThat(rect.bottom).isAtMost(slotH)
                assertThat(rect.right).isAtLeast(rect.left)
                assertThat(rect.bottom).isAtLeast(rect.top)
            }
        }
    }
}

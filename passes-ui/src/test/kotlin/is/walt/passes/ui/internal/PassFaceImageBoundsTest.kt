package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.ui.ImageRenderBounds
import `is`.walt.passes.ui.PassFaceFixtures
import org.junit.Test

class PassFaceImageBoundsTest {
    @Test
    fun aSlotDecodesAtTwiceItsPixels() {
        val bounds = faceImageBounds(109.dp, 34.dp, Density(3f))

        assertThat(bounds).isEqualTo(ImageRenderBounds(maxWidthPx = 654, maxHeightPx = 204))
    }

    @Test
    fun noSlotOrDensityDecodesOverTheDefaultBounds() {
        val default = ImageRenderBounds.Default

        assertThat(faceImageBounds(4_000.dp, 4_000.dp, Density(4f))).isEqualTo(default)
        assertThat(faceImageBounds(109.dp, 34.dp, Density(Float.POSITIVE_INFINITY))).isEqualTo(default)
    }

    @Test
    fun aDensityThatIsNotANumberStillGivesBounds() {
        val one = ImageRenderBounds(maxWidthPx = 1, maxHeightPx = 1)

        assertThat(faceImageBounds(109.dp, 34.dp, Density(Float.NaN))).isEqualTo(one)
        assertThat(faceImageBounds(109.dp, 34.dp, Density(0f))).isEqualTo(one)
        assertThat(faceImageBounds(109.dp, 34.dp, Density(-2f))).isEqualTo(one)
    }

    @Test
    fun theLogoSlotTakesTheImagesShapeWithinItsLimits() {
        assertThat(logoSlotWidth(PassFaceFixtures.solidPng(58, 58, Color.Red))).isEqualTo(LOGO_HEIGHT)
        assertThat(logoSlotWidth(PassFaceFixtures.solidPng(68, 34, Color.Red))).isEqualTo(68.dp)
        assertThat(logoSlotWidth(PassFaceFixtures.headerOnlyPng(4_096, 1))).isEqualTo(LOGO_MAX_WIDTH)
        assertThat(logoSlotWidth(PassFaceFixtures.headerOnlyPng(1, 4_096))).isEqualTo(LOGO_HEIGHT / 2)
    }

    @Test
    fun bytesWithNoPngHeaderGetTheTilesSquare() {
        assertThat(logoSlotWidth(PassFaceFixtures.notAPng())).isEqualTo(LOGO_HEIGHT)
        assertThat(logoSlotWidth(ImageBytes(ByteArray(0)))).isEqualTo(LOGO_HEIGHT)
    }

    @Test
    fun theThumbnailSlotTakesTheImagesShapeAsLargeAsItsBoxHolds() {
        fun slotOf(width: Int, height: Int) = thumbnailSlotSize(PassFaceFixtures.headerOnlyPng(width, height))

        assertThat(slotOf(80, 100)).isEqualTo(DpSize(80.dp, 100.dp))
        assertThat(slotOf(270, 270)).isEqualTo(DpSize(80.dp, 80.dp))
        assertThat(slotOf(50, 75)).isEqualTo(DpSize(100.dp * (2f / 3f), 100.dp))
        assertThat(slotOf(90, 60)).isEqualTo(DpSize(80.dp, 80.dp / 1.5f))
    }

    /** PassKit crops a thumbnail outside 2:3 to 3:2, so no header can ask for a sliver of a slot. */
    @Test
    fun aThumbnailOfAnyShapeGetsASlotBetweenTwoToThreeAndThreeToTwo() {
        assertThat(thumbnailSlotSize(PassFaceFixtures.headerOnlyPng(4_096, 1))).isEqualTo(DpSize(80.dp, 80.dp / 1.5f))
        assertThat(thumbnailSlotSize(PassFaceFixtures.headerOnlyPng(1, 4_096)))
            .isEqualTo(DpSize(100.dp * (2f / 3f), 100.dp))
    }

    @Test
    fun aThumbnailWithNoPngHeaderGetsTheWholeBox() {
        assertThat(thumbnailSlotSize(PassFaceFixtures.notAPng())).isEqualTo(DpSize(80.dp, 100.dp))
        assertThat(thumbnailSlotSize(ImageBytes(ByteArray(0)))).isEqualTo(DpSize(80.dp, 100.dp))
    }

    @Test
    fun theFooterAndTheThumbnailDecodeAtTwiceTheirBoxes() {
        val density = Density(2f)

        assertThat(faceImageBounds(FOOTER_WIDTH, FOOTER_HEIGHT, density)).isEqualTo(ImageRenderBounds(1_144, 60))
        assertThat(faceImageBounds(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT, density)).isEqualTo(ImageRenderBounds(320, 400))
    }

    @Test
    fun aStripDecodesAtTwiceItsStylesBox() {
        val density = Density(2f)

        assertThat(faceImageBounds(STRIP_WIDTH, STRIP_HEIGHT, density)).isEqualTo(ImageRenderBounds(1_500, 576))
        assertThat(faceImageBounds(STRIP_WIDTH, EVENT_STRIP_HEIGHT, density)).isEqualTo(ImageRenderBounds(1_500, 392))
    }

    /** Small is the blur: a tenth of PassKit's 180 x 220 box, in pixels, whatever the screen's density. */
    @Test
    fun theBackgroundDecodesInAFixedBoxFarUnderAnySlot() {
        assertThat(BACKGROUND_DECODE_BOUNDS).isEqualTo(ImageRenderBounds(maxWidthPx = 18, maxHeightPx = 22))
    }
}

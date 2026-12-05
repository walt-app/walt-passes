package `is`.walt.passes.ui.internal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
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
}

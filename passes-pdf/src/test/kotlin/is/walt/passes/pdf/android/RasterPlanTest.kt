package `is`.walt.passes.pdf.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The rect `rasterise` paints white and clips PDFium to: the letterboxed page for FullPage, the
 * whole bitmap for SubRect, so a zoomed region is never left clear (GitHub #92).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RasterPlanTest {

    @Test
    fun fullPageKeepsTheRequestedSizeAndMapsThePageOntoItsRect() {
        val plan = rasterPlan(RenderSourceRect.FullPage, 400, 200, widthPx = 300, heightPx = 600)
        assertThat(plan.widthPx).isEqualTo(300)
        assertThat(plan.heightPx).isEqualTo(600)
        assertThat(plan.pageRect).isEqualTo(PixelRect(0, 225, 300, 375))
        assertThat(plan.map(0f, 0f, 400f, 200f)).usingTolerance(1e-3)
            .containsExactly(floatArrayOf(0f, 225f, 300f, 375f)).inOrder()
    }

    @Test
    fun subRectFillsItsWholeBitmapWithTheRegion() {
        val region = RenderSourceRect.SubRect(0.4f, 0.4f, 0.6f, 0.6f)
        val plan = rasterPlan(region, 400, 200, widthPx = 300, heightPx = 600)
        // The region is 80x40 pt, so one scale of 3.75 gives 300x150.
        assertThat(plan.widthPx).isEqualTo(300)
        assertThat(plan.heightPx).isEqualTo(150)
        assertThat(plan.pageRect).isEqualTo(PixelRect(0, 0, 300, 150))
        assertThat(plan.map(160f, 80f, 240f, 120f)).usingTolerance(1e-3)
            .containsExactly(floatArrayOf(0f, 0f, 300f, 150f)).inOrder()
    }

    private fun RasterPlan.map(vararg points: Float): FloatArray =
        points.copyOf().also(transform::mapPoints)
}

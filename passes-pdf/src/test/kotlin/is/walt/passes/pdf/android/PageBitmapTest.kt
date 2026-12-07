package `is`.walt.passes.pdf.android

import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The bitmap PDFium draws onto: white inside the page (GitHub #92) and transparent in the letterbox
 * bars, so the host's frame colour shows around the page.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageBitmapTest {

    @Test
    fun barsAreTransparentAndThePageIsWhiteToTheEdgePixel() {
        val bitmap = pageBitmap(300, 600, PixelRect(left = 0, top = 225, right = 300, bottom = 375))
        try {
            for (x in listOf(0, 150, 299)) {
                assertThat(bitmap.getPixel(x, 0)).isEqualTo(Color.TRANSPARENT)
                assertThat(bitmap.getPixel(x, 224)).isEqualTo(Color.TRANSPARENT)
                assertThat(bitmap.getPixel(x, 225)).isEqualTo(Color.WHITE)
                assertThat(bitmap.getPixel(x, 374)).isEqualTo(Color.WHITE)
                assertThat(bitmap.getPixel(x, 375)).isEqualTo(Color.TRANSPARENT)
                assertThat(bitmap.getPixel(x, 599)).isEqualTo(Color.TRANSPARENT)
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun aRectCoveringTheBitmapLeavesNoPixelClear() {
        val bitmap = pageBitmap(40, 30, PixelRect(0, 0, 40, 30))
        try {
            val pixels = IntArray(40 * 30)
            bitmap.getPixels(pixels, 0, 40, 0, 0, 40, 30)
            assertThat(pixels.distinct()).containsExactly(Color.WHITE)
        } finally {
            bitmap.recycle()
        }
    }
}

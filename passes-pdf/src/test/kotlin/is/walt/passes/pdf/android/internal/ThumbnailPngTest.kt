package `is`.walt.passes.pdf.android.internal

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The stored thumbnail is the whole box on white, though the renderer leaves its letterbox bars clear. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThumbnailPngTest {

    @Test
    fun transparentBarsAreStoredWhiteAndThePageIsUnchanged() {
        val render = Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888)
        // A page band across the middle rows, its ink black, bars above and below left clear.
        for (y in 30 until 50) for (x in 0 until 60) render.setPixel(x, y, Color.WHITE)
        render.setPixel(30, 40, Color.BLACK)

        val png = try {
            thumbnailPng(render)
        } finally {
            render.recycle()
        }
        val stored = BitmapFactory.decodeByteArray(png, 0, png.size)
        try {
            assertThat(stored.width).isEqualTo(60)
            assertThat(stored.height).isEqualTo(80)
            assertThat(stored.getPixel(0, 0)).isEqualTo(Color.WHITE)
            assertThat(stored.getPixel(59, 79)).isEqualTo(Color.WHITE)
            assertThat(stored.getPixel(0, 35)).isEqualTo(Color.WHITE)
            assertThat(stored.getPixel(30, 40)).isEqualTo(Color.BLACK)
        } finally {
            stored.recycle()
        }
    }
}

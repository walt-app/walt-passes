package `is`.walt.passes.pdf.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.ParcelFileDescriptor
import android.os.SharedMemory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.pdf.android.internal.PngThumbnailEncoder
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Renders through the device's PDFium: the page white (GitHub #92), a full page's letterbox bars
 * transparent, and the stored thumbnail the whole box on white.
 */
@RunWith(AndroidJUnit4::class)
class FullPageRasterInstrumentedTest {
    private lateinit var pdf: File

    @Before
    fun writeLandscapePdf() {
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        pdf = File.createTempFile("landscape", ".pdf", cacheDir)
        // A 400x200 pt page with no background drawn and a black square at its centre.
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, 1).create())
            page.canvas.drawRect(190f, 90f, 210f, 110f, Paint().apply { color = Color.BLACK })
            document.finishPage(page)
            pdf.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
    }

    @After
    fun deletePdf() {
        pdf.delete()
    }

    @Test
    fun landscapePageInPortraitSlotLeavesTheBarsTransparentAndThePageWhite() {
        val bitmap = render().toBitmap()
        try {
            // Scale 0.75: the page is 300x150 at rows 225 until 375, its square at the centre.
            for (x in listOf(0, 150, 299)) {
                assertThat(bitmap.getPixel(x, 0)).isEqualTo(Color.TRANSPARENT)
                assertThat(bitmap.getPixel(x, 223)).isEqualTo(Color.TRANSPARENT)
                assertThat(bitmap.getPixel(x, 376)).isEqualTo(Color.TRANSPARENT)
                assertThat(bitmap.getPixel(x, 599)).isEqualTo(Color.TRANSPARENT)
            }
            assertThat(bitmap.getPixel(2, 227)).isEqualTo(Color.WHITE)
            assertThat(bitmap.getPixel(297, 372)).isEqualTo(Color.WHITE)
            assertThat(bitmap.getPixel(150, 300)).isEqualTo(Color.BLACK)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun zoomedRegionIsWhiteToItsEdges() {
        // The region is 80x40 pt at scale 3.75, so 300x150 with the square at its centre.
        val bitmap = render(RenderSourceRect.SubRect(0.4f, 0.4f, 0.6f, 0.6f)).toBitmap()
        try {
            assertThat(bitmap.width).isEqualTo(300)
            assertThat(bitmap.height).isEqualTo(150)
            assertThat(bitmap.getPixel(0, 0)).isEqualTo(Color.WHITE)
            assertThat(bitmap.getPixel(299, 149)).isEqualTo(Color.WHITE)
            assertThat(bitmap.getPixel(150, 75)).isEqualTo(Color.BLACK)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun storedThumbnailOfTheSameRenderIsWhiteToTheBoxEdges() {
        val png = PngThumbnailEncoder.encode(render())
        val stored = BitmapFactory.decodeByteArray(png, 0, png.size)
        try {
            assertThat(stored.getPixel(0, 0)).isEqualTo(Color.WHITE)
            assertThat(stored.getPixel(299, 599)).isEqualTo(Color.WHITE)
            assertThat(stored.getPixel(150, 300)).isEqualTo(Color.BLACK)
        } finally {
            stored.recycle()
        }
    }

    private fun render(sourceRect: RenderSourceRect = RenderSourceRect.FullPage): RenderResult.Ok {
        val result = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            runBlocking { doRender(pfd, 0, SLOT_W, SLOT_H, sourceRect, RenderWatchdog(TIMEOUT_MS, NoKill)) }
        }
        assertThat(result).isInstanceOf(RenderResult.Ok::class.java)
        return result as RenderResult.Ok
    }

    private fun RenderResult.Ok.toBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val buffer = sharedMemory.mapReadOnly()
        try {
            bitmap.copyPixelsFromBuffer(buffer)
        } finally {
            SharedMemory.unmap(buffer)
            sharedMemory.close()
        }
        return bitmap
    }

    private object NoKill : ProcessKiller {
        override fun killSelf() = Unit
    }

    private companion object {
        const val PAGE_W = 400
        const val PAGE_H = 200
        const val SLOT_W = 300
        const val SLOT_H = 600
        const val TIMEOUT_MS = 10_000L
    }
}

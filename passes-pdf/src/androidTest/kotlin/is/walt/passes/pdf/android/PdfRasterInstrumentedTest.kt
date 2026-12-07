package `is`.walt.passes.pdf.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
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
class PdfRasterInstrumentedTest {
    private val written = mutableListOf<File>()
    private val black = Paint().apply { color = Color.BLACK }
    private lateinit var pdf: File

    @Before
    fun writeLandscapePdf() {
        // A 400x200 pt page with no background drawn and a black square at its centre.
        pdf = writePdf(PAGE_W, PAGE_H) { drawRect(190f, 90f, 210f, 110f, black) }
    }

    @After
    fun deletePdfs() {
        written.forEach(File::delete)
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
    fun inkPastThePageEdgeStaysOutOfTheBars() {
        // Hand-written, since PdfDocument keeps ink inside the page: a bar from 100 pt below the
        // page to 100 pt above it, across its centre column.
        pdf = writeRawPdf("0 g 190 -100 20 400 re f")
        val bitmap = render().toBitmap()
        try {
            assertThat(bitmap.getPixel(150, 200)).isEqualTo(Color.TRANSPARENT)
            assertThat(bitmap.getPixel(150, 400)).isEqualTo(Color.TRANSPARENT)
            assertThat(bitmap.getPixel(150, 300)).isEqualTo(Color.BLACK)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun pageTooThinForAPixelRendersClear() {
        pdf = writePdf(3, 14_400) { drawRect(0f, 0f, 3f, 14_400f, black) }
        val bitmap = render().toBitmap()
        try {
            val pixels = IntArray(SLOT_W * SLOT_H)
            bitmap.getPixels(pixels, 0, SLOT_W, 0, 0, SLOT_W, SLOT_H)
            assertThat(pixels.distinct()).containsExactly(Color.TRANSPARENT)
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

    private fun writePdf(width: Int, height: Int, draw: Canvas.() -> Unit): File {
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("page", ".pdf", cacheDir).also(written::add)
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, 1).create())
            page.canvas.draw()
            document.finishPage(page)
            file.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }
        return file
    }

    // One page of PAGE_W x PAGE_H pt whose content stream is [content], with an exact xref.
    private fun writeRawPdf(content: String): File {
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $PAGE_W $PAGE_H] /Resources << >> /Contents 4 0 R >>",
            "<< /Length ${content.length} >>\nstream\n$content\nendstream",
        )
        val pdfText = StringBuilder("%PDF-1.4\n")
        val offsets = objects.mapIndexed { i, body ->
            pdfText.length.also { pdfText.append("${i + 1} 0 obj\n$body\nendobj\n") }
        }
        val xref = pdfText.length
        pdfText.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { pdfText.append("${it.toString().padStart(10, '0')} 00000 n \n") }
        pdfText.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        val cacheDir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        return File.createTempFile("raw", ".pdf", cacheDir).also(written::add).apply { writeText(pdfText.toString()) }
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

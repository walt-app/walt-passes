package `is`.walt.passes.pdf.android.internal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SharedMemory
import `is`.walt.passes.pdf.android.RenderResult
import java.io.ByteArrayOutputStream

/**
 * Reconstructs a [Bitmap] from a [RenderResult.Ok]'s [SharedMemory] buffer and encodes
 * it as PNG bytes for the storage thumbnail BLOB.
 *
 * Lifted to an internal seam so unit tests can plug in a deterministic fake. The
 * production [PngThumbnailEncoder] maps the buffer and hands the pixels to [thumbnailPng].
 */
internal interface ThumbnailEncoder {
    fun encode(render: RenderResult.Ok): ByteArray
}

internal object PngThumbnailEncoder : ThumbnailEncoder {
    override fun encode(render: RenderResult.Ok): ByteArray {
        // Outer try/finally ensures `sharedMemory.close()` runs even if `mapReadOnly()`
        // itself throws — otherwise the SharedMemory handle leaks across the IPC
        // ownership boundary, which is exactly the surface this module spends most of
        // its energy locking down.
        try {
            val buffer = render.sharedMemory.mapReadOnly()
            try {
                val bitmap = Bitmap.createBitmap(render.widthPx, render.heightPx, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.copyPixelsFromBuffer(buffer)
                    return thumbnailPng(bitmap)
                } finally {
                    bitmap.recycle()
                }
            } finally {
                SharedMemory.unmap(buffer)
            }
        } finally {
            render.sharedMemory.close()
        }
    }
}

/**
 * [render] laid on white and encoded as PNG: the renderer leaves letterbox bars transparent, and a
 * stored thumbnail is the page centred on white in the whole `DocumentThumbnailBounds` box.
 */
internal fun thumbnailPng(render: Bitmap): ByteArray {
    val opaque = Bitmap.createBitmap(render.width, render.height, Bitmap.Config.ARGB_8888)
    try {
        opaque.eraseColor(Color.WHITE)
        Canvas(opaque).drawBitmap(render, 0f, 0f, null)
        val baos = ByteArrayOutputStream()
        // PNG is lossless and ignores the quality argument.
        opaque.compress(Bitmap.CompressFormat.PNG, 100, baos)
        return baos.toByteArray()
    } finally {
        opaque.recycle()
    }
}

package `is`.walt.passes.pdf.android

import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SharedMemory
import `is`.walt.passes.document.DocumentRejectedKind
import `is`.walt.passes.isolation.rasterReplyFits
import `is`.walt.passes.pdf.android.PdfRendererBinderProxy.Companion.CODE_PROBE
import `is`.walt.passes.pdf.android.PdfRendererBinderProxy.Companion.CODE_RENDER
import `is`.walt.passes.pdf.android.PdfRendererBinderProxy.Companion.TAG_OK
import `is`.walt.passes.pdf.android.PdfRendererBinderProxy.Companion.TAG_REJECTED
import `is`.walt.passes.pdf.android.PdfRendererBinderProxy.Companion.TAG_SOURCE_RECT_FULL_PAGE
import `is`.walt.passes.pdf.android.PdfRendererBinderProxy.Companion.TAG_SOURCE_RECT_SUB_RECT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Host side of [PdfRendererBinderProxy]. The reply is untrusted: a dead binder, an unhandled transact or a reply
 * that fails any check folds to [DocumentRejectedKind.RendererFailed]. Only a session's deadline ends a hung call.
 */
public class PdfRendererClient(
    private val binder: IBinder,
) : PdfRendererBinder {
    override suspend fun probe(pdf: ParcelFileDescriptor): ProbeResult =
        withContext(Dispatchers.IO) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeTypedObject(pdf, 0)
                val accepted =
                    try {
                        binder.transact(CODE_PROBE, data, reply, 0)
                    } catch (_: RemoteException) {
                        return@withContext ProbeResult.Rejected(DocumentRejectedKind.RendererFailed)
                    }
                if (!accepted) {
                    return@withContext ProbeResult.Rejected(DocumentRejectedKind.RendererFailed)
                }
                runCatching { parseProbeReply(reply) }
                    .getOrElse { ProbeResult.Rejected(DocumentRejectedKind.RendererFailed) }
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

    override suspend fun render(
        pdf: ParcelFileDescriptor,
        page: Int,
        widthPx: Int,
        heightPx: Int,
        sourceRect: RenderSourceRect,
    ): RenderResult =
        withContext(Dispatchers.IO) {
            val data = Parcel.obtain()
            val reply = Parcel.obtain()
            try {
                data.writeTypedObject(pdf, 0)
                data.writeInt(page)
                data.writeInt(widthPx)
                data.writeInt(heightPx)
                writeSourceRect(data, sourceRect)
                val accepted =
                    try {
                        binder.transact(CODE_RENDER, data, reply, 0)
                    } catch (_: RemoteException) {
                        return@withContext RenderResult.Rejected(DocumentRejectedKind.RendererFailed)
                    }
                if (!accepted) {
                    return@withContext RenderResult.Rejected(DocumentRejectedKind.RendererFailed)
                }
                runCatching { parseRenderReply(reply, widthPx, heightPx) }
                    .getOrElse { RenderResult.Rejected(DocumentRejectedKind.RendererFailed) }
            } finally {
                reply.recycle()
                data.recycle()
            }
        }

    private fun parseProbeReply(reply: Parcel): ProbeResult =
        when (val tag = reply.readInt()) {
            TAG_OK -> {
                val pages = reply.readInt()
                check(pages in 1..PdfRendererService.MAX_PAGES) { "Probe reply page count out of range" }
                ProbeResult.Ok(pages)
            }
            TAG_REJECTED -> ProbeResult.Rejected(RejectedKindWire.decode(reply.readInt()))
            else -> error("Unknown probe reply tag: $tag")
        }

    private fun parseRenderReply(
        reply: Parcel,
        widthPx: Int,
        heightPx: Int,
    ): RenderResult =
        when (val tag = reply.readInt()) {
            TAG_OK -> {
                val sm = reply.readTypedObject(SharedMemory.CREATOR) ?: error("Render reply missing SharedMemory")
                val w = reply.readInt()
                val h = reply.readInt()
                val pageAspect = reply.readFloat()
                val fits = rasterReplyFits(w, h, widthPx, heightPx, PdfRendererService.MAX_PIXELS, sm.size.toLong())
                // Never hand on dims outside the request or the buffer, or an aspect the UI cannot lay out.
                if (fits && pageAspect.isFinite() && pageAspect > 0f) {
                    RenderResult.Ok(sm, w, h, pageAspect)
                } else {
                    runCatching { sm.close() }
                    RenderResult.Rejected(DocumentRejectedKind.RendererFailed)
                }
            }
            TAG_REJECTED -> RenderResult.Rejected(RejectedKindWire.decode(reply.readInt()))
            else -> error("Unknown render reply tag: $tag")
        }

    private fun writeSourceRect(data: Parcel, sourceRect: RenderSourceRect) {
        when (sourceRect) {
            is RenderSourceRect.FullPage -> data.writeInt(TAG_SOURCE_RECT_FULL_PAGE)
            is RenderSourceRect.SubRect -> {
                data.writeInt(TAG_SOURCE_RECT_SUB_RECT)
                data.writeFloat(sourceRect.left)
                data.writeFloat(sourceRect.top)
                data.writeFloat(sourceRect.right)
                data.writeFloat(sourceRect.bottom)
            }
        }
    }
}

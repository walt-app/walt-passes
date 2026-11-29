package `is`.walt.passes.isolation

/**
 * True when a sandbox's ARGB_8888 raster claim is safe to map and copy: positive dims within the request, at most
 * [maxPixels], and a buffer of [bufferBytes] that holds every pixel and ends in the page the raster ends in.
 */
@Suppress("LongParameterList")
public fun rasterReplyFits(
    widthPx: Int,
    heightPx: Int,
    maxWidthPx: Int,
    maxHeightPx: Int,
    maxPixels: Long,
    bufferBytes: Long,
): Boolean {
    val pixels = widthPx.toLong() * heightPx.toLong()
    return widthPx in 1..maxWidthPx &&
        heightPx in 1..maxHeightPx &&
        pixels <= maxPixels &&
        // Divide first: pixels * 4 can overflow for a hostile claim. Past this line it is at most bufferBytes.
        bufferBytes / ARGB_8888_BYTES_PER_PIXEL >= pixels &&
        bufferBytes - pixels * ARGB_8888_BYTES_PER_PIXEL <= bytesToPageEnd(pixels * ARGB_8888_BYTES_PER_PIXEL)
}

private fun bytesToPageEnd(rasterBytes: Long): Long = (PAGE_BYTES - rasterBytes % PAGE_BYTES) % PAGE_BYTES

private const val ARGB_8888_BYTES_PER_PIXEL = 4L

// The largest page Android runs with. A worker sizes its buffer to the raster, so the slack is only tolerance.
private const val PAGE_BYTES = 16L * 1024

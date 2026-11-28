package `is`.walt.passes.core.internal.png

/*
 * Row writers for the 8-bit layouts nearly every pass image uses, so the common case skips the
 * per-pixel dispatch of [PixelFormat.write]. Each writes what that would, byte for byte.
 * [columns] holds output column then pass column for each kept pixel; row byte 0 is the filter type.
 */

internal fun writeRgba8Row(
    row: ByteArray,
    columns: IntArray,
    out: ByteArray,
    outRowStart: Int,
) {
    var i = 0
    while (i < columns.size) {
        val source = 1 + columns[i + 1] * RGBA_BYTES
        val target = (outRowStart + columns[i]) * RGBA_BYTES
        val alpha = row[source + 3].toInt() and 0xFF
        if (alpha == OPAQUE) {
            out[target] = row[source]
            out[target + 1] = row[source + 1]
            out[target + 2] = row[source + 2]
        } else {
            out[target] = mulDiv255Round(row[source].toInt() and 0xFF, alpha).toByte()
            out[target + 1] = mulDiv255Round(row[source + 1].toInt() and 0xFF, alpha).toByte()
            out[target + 2] = mulDiv255Round(row[source + 2].toInt() and 0xFF, alpha).toByte()
        }
        out[target + 3] = alpha.toByte()
        i += 2
    }
}

/** For an RGB image without a transparent colour: every pixel is opaque. */
internal fun writeRgb8Row(
    row: ByteArray,
    columns: IntArray,
    out: ByteArray,
    outRowStart: Int,
) {
    var i = 0
    while (i < columns.size) {
        val source = 1 + columns[i + 1] * 3
        val target = (outRowStart + columns[i]) * RGBA_BYTES
        out[target] = row[source]
        out[target + 1] = row[source + 1]
        out[target + 2] = row[source + 2]
        out[target + 3] = OPAQUE_BYTE
        i += 2
    }
}

/** For a grey image without a transparent grey: every pixel is opaque. */
internal fun writeGrey8Row(
    row: ByteArray,
    columns: IntArray,
    out: ByteArray,
    outRowStart: Int,
) {
    var i = 0
    while (i < columns.size) {
        val grey = row[1 + columns[i + 1]]
        val target = (outRowStart + columns[i]) * RGBA_BYTES
        out[target] = grey
        out[target + 1] = grey
        out[target + 2] = grey
        out[target + 3] = OPAQUE_BYTE
        i += 2
    }
}

/** [palette] holds premultiplied RGBA for each of 256 indices. */
internal fun writePalette8Row(
    row: ByteArray,
    columns: IntArray,
    out: ByteArray,
    outRowStart: Int,
    palette: ByteArray,
) {
    var i = 0
    while (i < columns.size) {
        val entry = (row[1 + columns[i + 1]].toInt() and 0xFF) * RGBA_BYTES
        val target = (outRowStart + columns[i]) * RGBA_BYTES
        out[target] = palette[entry]
        out[target + 1] = palette[entry + 1]
        out[target + 2] = palette[entry + 2]
        out[target + 3] = palette[entry + 3]
        i += 2
    }
}

private const val OPAQUE = 255
private const val OPAQUE_BYTE: Byte = -1

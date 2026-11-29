package `is`.walt.passes.core.internal.png

/**
 * Reverses the filter named in [row]'s first byte, in place, against [previous] (zeros above the
 * first row). [filterBytes] is the distance to the byte on the left. False for an undefined filter.
 */
internal fun unfilter(
    row: ByteArray,
    previous: ByteArray,
    filterBytes: Int,
): Boolean {
    val type = row[0].toInt()
    when (type) {
        SUB -> unfilterSub(row, filterBytes)
        UP -> unfilterUp(row, previous)
        AVERAGE -> unfilterAverage(row, previous, filterBytes)
        PAETH -> unfilterPaeth(row, previous, filterBytes)
    }
    return type in NONE..PAETH
}

private fun unfilterSub(
    row: ByteArray,
    filterBytes: Int,
) {
    for (i in 1 + filterBytes until row.size) row[i] = (row[i] + row[i - filterBytes]).toByte()
}

private fun unfilterUp(
    row: ByteArray,
    previous: ByteArray,
) {
    for (i in 1 until row.size) row[i] = (row[i] + previous[i]).toByte()
}

private fun unfilterAverage(
    row: ByteArray,
    previous: ByteArray,
    filterBytes: Int,
) {
    val firstLeft = minOf(1 + filterBytes, row.size)
    for (i in 1 until firstLeft) row[i] = (row[i] + (previous[i].unsigned() ushr 1)).toByte()
    for (i in firstLeft until row.size) {
        row[i] = (row[i] + (row[i - filterBytes].unsigned() + previous[i].unsigned() ushr 1)).toByte()
    }
}

private fun unfilterPaeth(
    row: ByteArray,
    previous: ByteArray,
    filterBytes: Int,
) {
    val firstLeft = minOf(1 + filterBytes, row.size)
    // With nothing on the left, the predictor is the byte above.
    for (i in 1 until firstLeft) row[i] = (row[i] + previous[i]).toByte()
    for (i in firstLeft until row.size) {
        val left = row[i - filterBytes].toInt() and 0xFF
        val above = previous[i].toInt() and 0xFF
        val aboveLeft = previous[i - filterBytes].toInt() and 0xFF
        row[i] = (row[i] + paeth(left, above, aboveLeft)).toByte()
    }
}

private fun paeth(
    left: Int,
    above: Int,
    aboveLeft: Int,
): Int {
    // The distances from left + above - aboveLeft to each, without forming it.
    val toLeft = kotlin.math.abs(above - aboveLeft)
    val toAbove = kotlin.math.abs(left - aboveLeft)
    val toAboveLeft = kotlin.math.abs(above - aboveLeft + left - aboveLeft)
    return when {
        toLeft <= toAbove && toLeft <= toAboveLeft -> left
        toAbove <= toAboveLeft -> above
        else -> aboveLeft
    }
}

internal fun Byte.unsigned(): Int = toInt() and 0xFF

private const val NONE = 0
private const val SUB = 1
private const val UP = 2
private const val AVERAGE = 3
private const val PAETH = 4

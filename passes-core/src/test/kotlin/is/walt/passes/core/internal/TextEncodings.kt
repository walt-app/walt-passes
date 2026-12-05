package `is`.walt.passes.core.internal

internal val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
private val UTF16LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
private val UTF16BE_BOM = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
private val UTF32LE_BOM = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)
private val UTF32BE_BOM = byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte())

internal fun String.utf8WithBom(): ByteArray = UTF8_BOM + toByteArray()

internal fun String.utf16LeWithBom(): ByteArray = UTF16LE_BOM + toByteArray(Charsets.UTF_16LE)

internal fun String.utf16BeWithBom(): ByteArray = UTF16BE_BOM + toByteArray(Charsets.UTF_16BE)

internal fun String.utf32LeWithBom(): ByteArray = UTF32LE_BOM + toByteArray(Charsets.UTF_32LE)

internal fun String.utf32BeWithBom(): ByteArray = UTF32BE_BOM + toByteArray(Charsets.UTF_32BE)

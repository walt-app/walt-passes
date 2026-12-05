package `is`.walt.passes.core.internal

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * The text of a pass's `manifest.json`, `pass.json` or `.strings` file: the charset its BOM names, else UTF-16 where
 * its NUL-byte pattern shows and decodes, else UTF-8. Null if the bytes do not decode; none is replaced with U+FFFD.
 */
internal fun decodeText(bytes: ByteArray): String? {
    val bom = BOMS.firstOrNull { (prefix, _) -> hasPrefix(bytes, prefix) }
    return if (bom != null) {
        // The BOM is skipped here: Java's explicit-endian charsets would decode it as a leading U+FEFF.
        decodeStrict(bytes, bom.second, bom.first.size)
    } else {
        sniffBomlessUtf16(bytes)?.let { decodeStrict(bytes, it, 0) }
            ?: decodeStrict(bytes, StandardCharsets.UTF_8, 0)
    }
}

private fun decodeStrict(
    bytes: ByteArray,
    charset: Charset,
    skip: Int,
): String? {
    val decoder =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    // The JDK's UTF-32 decoder passes surrogate code points through even under REPORT.
    return runCatching {
        decoder.decode(ByteBuffer.wrap(bytes, skip, bytes.size - skip)).toString()
    }.getOrNull()?.takeUnless { it.hasUnpairedSurrogate() }
}

private fun String.hasUnpairedSurrogate(): Boolean {
    var i = 0
    while (i < length) {
        val c = this[i]
        when {
            c.isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate() -> i += 2
            c.isSurrogate() -> return true
            else -> i++
        }
    }
    return false
}

/**
 * ASCII-heavy UTF-16 puts a NUL in every other byte. Requiring that on at least half the
 * sampled units, and none at the other parity, keeps UTF-8 with a stray U+0000 as UTF-8.
 */
private fun sniffBomlessUtf16(bytes: ByteArray): Charset? {
    if (bytes.size < 2 || bytes.size % 2 != 0) return null
    val sample = minOf(bytes.size, UTF16_SNIFF_BYTES)
    var evenNuls = 0
    var oddNuls = 0
    for (i in 0 until sample) {
        when {
            bytes[i] != ZERO_BYTE -> Unit
            i % 2 == 0 -> evenNuls++
            else -> oddNuls++
        }
    }
    val units = sample / 2
    return when {
        evenNuls == 0 && oddNuls * 2 >= units -> StandardCharsets.UTF_16LE
        oddNuls == 0 && evenNuls * 2 >= units -> StandardCharsets.UTF_16BE
        else -> null
    }
}

private fun hasPrefix(
    bytes: ByteArray,
    prefix: ByteArray,
): Boolean {
    if (bytes.size < prefix.size) return false
    return prefix.indices.all { bytes[it] == prefix[it] }
}

private const val UTF16_SNIFF_BYTES = 64
private const val ZERO_BYTE: Byte = 0

private val BOM_UTF8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
private val BOM_UTF16BE = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
private val BOM_UTF16LE = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
private val BOM_UTF32BE = byteArrayOf(0, 0, 0xFE.toByte(), 0xFF.toByte())
private val BOM_UTF32LE = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0)

// UTF-32LE before UTF-16LE: their BOMs share a two-byte prefix.
private val BOMS: List<Pair<ByteArray, Charset>> =
    listOf(
        BOM_UTF32BE to Charset.forName("UTF-32BE"),
        BOM_UTF32LE to Charset.forName("UTF-32LE"),
        BOM_UTF8 to StandardCharsets.UTF_8,
        BOM_UTF16BE to StandardCharsets.UTF_16BE,
        BOM_UTF16LE to StandardCharsets.UTF_16LE,
    )

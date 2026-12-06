package `is`.walt.passes.ui.internal

import com.google.zxing.BarcodeFormat as ZxingFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.CharacterSetECI
import `is`.walt.passes.core.BarcodeMessageEncoding
import java.nio.charset.Charset

/**
 * An issuer barcode's symbol, carrying [message] in the pass's declared [messageEncoding]. Null, never an altered
 * payload, when the charset is refused or cannot carry [message], the writer refuses it, or it is over the budget.
 */
internal fun encodePassBarcodeMatrix(
    message: String,
    messageEncoding: String,
    format: ZxingFormat,
    widthPx: Int,
    heightPx: Int,
): BitMatrix? {
    val charset = BarcodeMessageEncoding.of(messageEncoding)?.charset() ?: return null
    val hint = charsetHint(message, charset, format)
    val encodable = runCatching { charset.newEncoder().canEncode(message) }.getOrDefault(false)
    // Without an ECI a scanner cannot know the charset, so the symbol would decode to other text.
    val announceable = hint == null || CharacterSetECI.getCharacterSetECI(charset) != null
    val hints = hint?.let { mapOf(EncodeHintType.CHARACTER_SET to it) }
    val canFit = format != ZxingFormat.CODE_128 || code128CanFit(message.length, heightPx)
    // ZXing writers also throw unchecked exceptions on edge inputs; none may reach composition.
    return if (encodable && announceable && canFit) {
        runCatching { MultiFormatWriter().encode(message, format, widthPx, heightPx, hints) }
            .getOrNull()
            ?.takeIf { it.width.toLong() * it.height <= MAX_CODE_MATRIX_PIXELS }
    } else {
        null
    }
}

/**
 * ZXing's writers assume ISO-8859-1 and a CHARACTER_SET hint adds an ECI header. The hint
 * is set only when the declared bytes differ from that default, so Latin-1 symbols are unchanged.
 * User-created cards (passes-core `needsUtf8Eci`) have no declared encoding and follow their own rule.
 */
private fun charsetHint(
    message: String,
    charset: Charset,
    format: ZxingFormat,
): String? {
    val sameAsDefault =
        Charsets.ISO_8859_1.newEncoder().canEncode(message) &&
            message.toByteArray(charset).contentEquals(message.toByteArray(Charsets.ISO_8859_1))
    // Code 128 encodes characters, not charset bytes, and takes no charset hint.
    val unhinted = sameAsDefault || format == ZxingFormat.CODE_128
    return if (unhinted) null else charset.name()
}

/**
 * Whether some Code 128 symbol of [chars] characters could fit the budget at [heightPx]: a symbol is 11 modules wide
 * and holds two characters at most. A message that cannot is never encoded, so the writer builds no matrix for it.
 */
internal fun code128CanFit(chars: Int, heightPx: Int): Boolean =
    CODE_128_SYMBOL_MODULES * ((chars + 1L) / 2) * maxOf(heightPx, 1) <= MAX_CODE_MATRIX_PIXELS

/**
 * The most pixels a matrix may have to be made into a bitmap, about twice the largest size the face asks for. ZXing's
 * QR, Aztec and PDF417 writers refuse a message before they reach it; its Code 128 writer widens with the message.
 */
internal const val MAX_CODE_MATRIX_PIXELS: Long = 1L shl 20

private const val CODE_128_SYMBOL_MODULES = 11L

private fun BarcodeMessageEncoding.charset(): Charset =
    when (this) {
        BarcodeMessageEncoding.Utf8 -> Charsets.UTF_8
        BarcodeMessageEncoding.Iso88591 -> Charsets.ISO_8859_1
        BarcodeMessageEncoding.UsAscii -> Charsets.US_ASCII
        BarcodeMessageEncoding.Utf16 -> Charsets.UTF_16
    }

package `is`.walt.passes.core

/**
 * The charsets a pass barcode may declare. Android serves any other from native ICU code, so a
 * barcode naming one is dropped at parse and never encoded; resolve names with [of], not `Charset.forName`.
 */
public enum class BarcodeMessageEncoding {
    Utf8,
    Iso88591,
    UsAscii,
    Utf16,
    ;

    public companion object {
        /** The encoding a `messageEncoding` value names, in any case, or null. */
        public fun of(messageEncoding: String): BarcodeMessageEncoding? = BY_NAME[messageEncoding.lowercase()]

        private val BY_NAME: Map<String, BarcodeMessageEncoding> =
            mapOf("utf-8" to Utf8, "iso-8859-1" to Iso88591, "us-ascii" to UsAscii, "utf-16" to Utf16)
    }
}

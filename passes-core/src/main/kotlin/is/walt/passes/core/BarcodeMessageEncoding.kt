package `is`.walt.passes.core

/**
 * The charsets a pass barcode may declare, so pass input cannot pick any other of the platform's native ICU
 * converters. A barcode naming another is dropped at parse; resolve names with [of], not `Charset.forName`.
 */
public enum class BarcodeMessageEncoding {
    Utf8,
    Iso88591,
    UsAscii,
    Utf16,
    ;

    public companion object {
        /** The encoding a `messageEncoding` value names, by its name or a common alias, in any case, or null. */
        public fun of(messageEncoding: String): BarcodeMessageEncoding? = BY_NAME[messageEncoding.lowercase()]

        private val BY_NAME: Map<String, BarcodeMessageEncoding> =
            listOf("utf-8", "utf8").associateWith { Utf8 } +
                listOf("iso-8859-1", "iso8859-1", "iso_8859-1", "iso8859_1", "latin1", "l1", "cp819")
                    .associateWith { Iso88591 } +
                listOf("us-ascii", "ascii", "us_ascii", "iso646-us").associateWith { UsAscii } +
                listOf("utf-16", "utf16", "utf_16").associateWith { Utf16 }
    }
}

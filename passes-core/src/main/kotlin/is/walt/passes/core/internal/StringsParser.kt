package `is`.walt.passes.core.internal

import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.ParserConfig

/**
 * One `<locale>.lproj/pass.strings` as a [LocalizedStrings], in source order, a repeated key keeping its last value:
 * a strict decode ([decodeText]), then a lexer that checks the caps mid-read. Grammar: ADR 0001, `.strings` addendum.
 */
internal fun parseStrings(
    bytes: ByteArray,
    config: ParserConfig,
): StringsResult {
    val text =
        decodeText(bytes)
            ?: return StringsResult.Failed(StringsFailure.InvalidEncoding)
    return try {
        StringsResult.Ok(StringsLexer(text, config).parse())
    } catch (e: StringsParseException) {
        StringsResult.Failed(e.failure)
    }
}

/**
 * Conservative UTF-8 byte count for a single [Char] (BMP code unit). Surrogate halves
 * count as 3 bytes each — a real surrogate-pair codepoint encodes to 4 UTF-8 bytes,
 * so this overcounts by 2 for any supplementary-plane character. That overcount is
 * deliberate: the function is a guard against "is this string under the cap", and a
 * conservative upper bound never lets an over-budget string through. Not suitable
 * for serialization sizing.
 */
internal fun Char.utf8Bytes(): Int =
    when {
        code < UTF8_TWO_BYTE_THRESHOLD -> 1
        code < UTF8_THREE_BYTE_THRESHOLD -> 2
        else -> 3
    }

private class StringsLexer(
    private val text: String,
    config: ParserConfig,
) {
    private val maxValueBytes = config.maxJsonStringBytes
    private val maxTokenChars = config.maxValueChars
    private val maxEntries = config.maxStringsEntries
    private var pos = 0

    fun parse(): LocalizedStrings {
        val map = LinkedHashMap<String, String>()
        skipWhitespaceAndComments()
        val braced = peek() == '{'
        if (braced) pos++
        while (true) {
            skipWhitespaceAndComments()
            if (pos >= text.length || braced && peek() == '}') break
            val key = readToken(maxBytes = Int.MAX_VALUE)
            skipWhitespaceAndComments()
            val value =
                when (peek()) {
                    ';' -> key.also { checkValueCap(it, maxValueBytes) }
                    '=' -> {
                        pos++
                        readToken(maxBytes = maxValueBytes)
                    }
                    else -> stringsFail(StringsFailure.BadStructure)
                }
            consumeAfterWhitespace(';')
            map[key] = value
            if (map.size > maxEntries) stringsFail(StringsFailure.TooManyEntries)
        }
        if (braced) {
            consumeAfterWhitespace('}')
            skipWhitespaceAndComments()
            if (pos < text.length) stringsFail(StringsFailure.BadStructure)
        }
        return LocalizedStrings(map)
    }

    private fun peek(): Char? = text.getOrNull(pos)

    private fun skipWhitespaceAndComments() {
        while (pos < text.length) {
            val c = text[pos]
            val next = if (pos + 1 < text.length) text[pos + 1] else null
            when {
                c.isWhitespace() -> pos++
                c == '/' && next == '/' -> skipLineComment()
                c == '/' && next == '*' -> skipBlockComment()
                else -> return
            }
        }
    }

    private fun skipLineComment() {
        pos += 2
        while (pos < text.length && text[pos] !in LINE_TERMINATORS) pos++
        if (pos < text.length) pos++
    }

    private fun skipBlockComment() {
        pos += 2
        var found = false
        while (!found && pos + 1 < text.length) {
            if (text[pos] == '*' && text[pos + 1] == '/') {
                pos += 2
                found = true
            } else {
                pos++
            }
        }
        if (!found) stringsFail(StringsFailure.UnterminatedComment)
    }

    private fun readToken(maxBytes: Int): String {
        skipWhitespaceAndComments()
        val c = peek()
        return when {
            c == '"' || c == '\'' -> readQuotedString(c, maxBytes)
            c != null && c.isUnquotedTokenChar() -> readUnquotedString(maxBytes)
            else -> stringsFail(StringsFailure.BadStructure)
        }
    }

    // Apple's unquoted set includes '/', so "//" inside a token is literal, not a comment.
    private fun readUnquotedString(maxBytes: Int): String {
        val start = pos
        while (pos < text.length && text[pos].isUnquotedTokenChar()) pos++
        if (pos - start > maxTokenChars) stringsFail(StringsFailure.TextTooLong)
        if (pos - start > maxBytes) stringsFail(StringsFailure.ValueTooLong)
        return text.substring(start, pos)
    }

    private fun readQuotedString(
        quote: Char,
        maxBytes: Int,
    ): String {
        pos++
        val sb = StringBuilder()
        var byteCount = 0
        while (pos < text.length) {
            val c = text[pos]
            when (c) {
                quote -> {
                    pos++
                    return sb.toString()
                }
                '\\' -> {
                    val escaped = readEscape()
                    for (e in escaped) byteCount = bumpByteCount(byteCount, e.utf8Bytes(), maxBytes)
                    sb.append(escaped)
                }
                else -> {
                    pos++
                    byteCount = bumpByteCount(byteCount, c.utf8Bytes(), maxBytes)
                    sb.append(c)
                }
            }
            if (sb.length > maxTokenChars) stringsFail(StringsFailure.TextTooLong)
        }
        stringsFail(StringsFailure.UnterminatedString)
    }

    private fun consumeAfterWhitespace(expected: Char) {
        skipWhitespaceAndComments()
        if (pos >= text.length || text[pos] != expected) stringsFail(StringsFailure.BadStructure)
        pos++
    }

    /**
     * Returns the decoded escape as a [String]: a single Char for the bare escapes,
     * or a two-Char surrogate pair for `\Uxxxx\Uxxxx`. Returning a String (not a
     * Char) is what lets [readUnicodeEscape] emit a surrogate pair atomically — the
     * caller appends and counts both halves without having to learn that surrogate
     * pairs are a thing.
     */
    private fun readEscape(): String {
        pos++
        val c = peek() ?: stringsFail(StringsFailure.BadEscape)
        val simple = SIMPLE_ESCAPES[c]
        return when {
            simple != null -> {
                pos++
                simple.toString()
            }
            c in '0'..'7' -> readOctalEscape()
            c == 'U' -> readUnicodeEscape()
            else -> stringsFail(StringsFailure.BadEscape)
        }
    }

    /** One to three octal digits, as Apple reads them; only the ASCII range is accepted. */
    private fun readOctalEscape(): String {
        var value = 0
        var digits = 0
        while (digits < MAX_OCTAL_DIGITS && pos < text.length && text[pos] in '0'..'7') {
            value = value * OCTAL_RADIX + (text[pos] - '0')
            pos++
            digits++
        }
        if (value > MAX_ASCII) stringsFail(StringsFailure.BadEscape)
        return value.toChar().toString()
    }

    /**
     * Decodes one or two `\Uxxxx` escapes. Apple writes supplementary-plane
     * codepoints as paired `\U<high>\U<low>` UTF-16 surrogates; the BMP path stops
     * after one. Lone surrogates (high without partner, low without preceding high)
     * are [StringsFailure.BadEscape] — emitting them would produce a malformed
     * UTF-16 String that surfaces unpredictably at any downstream UTF-8 re-encoding.
     */
    private fun readUnicodeEscape(): String {
        pos++
        val first = readUnicodeCodeUnit()
        if (first.isLowSurrogate()) stringsFail(StringsFailure.BadEscape)
        if (!first.isHighSurrogate()) return first.toString()
        val partnerOk =
            pos + SURROGATE_PARTNER_PREFIX_LEN <= text.length &&
                text[pos] == '\\' &&
                text[pos + 1] == 'U'
        if (!partnerOk) stringsFail(StringsFailure.BadEscape)
        pos += SURROGATE_PARTNER_PREFIX_LEN
        val low = readUnicodeCodeUnit()
        if (!low.isLowSurrogate()) stringsFail(StringsFailure.BadEscape)
        return "$first$low"
    }

    private fun readUnicodeCodeUnit(): Char {
        if (pos + UNICODE_ESCAPE_HEX_DIGITS > text.length) stringsFail(StringsFailure.BadEscape)
        val hex = text.substring(pos, pos + UNICODE_ESCAPE_HEX_DIGITS)
        val code = hex.toIntOrNull(HEX_RADIX) ?: stringsFail(StringsFailure.BadEscape)
        pos += UNICODE_ESCAPE_HEX_DIGITS
        return code.toChar()
    }
}

private fun stringsFail(failure: StringsFailure): Nothing = throw StringsParseException(failure)

private fun bumpByteCount(
    current: Int,
    delta: Int,
    max: Int,
): Int {
    val next = current + delta
    if (next > max) stringsFail(StringsFailure.ValueTooLong)
    return next
}

private fun checkValueCap(
    value: String,
    max: Int,
) {
    value.fold(0) { acc, c -> bumpByteCount(acc, c.utf8Bytes(), max) }
}

private fun Char.isUnquotedTokenChar(): Boolean = isAsciiLetterOrDigit() || this in UNQUOTED_PUNCTUATION

private fun Char.isAsciiLetterOrDigit(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

/**
 * Internal control-flow vehicle for short-circuiting deeply-nested lexer helpers.
 * Caught only at the [parseStrings] boundary; never leaks across the public API.
 *
 * The project convention favors `Result<T>` over exceptions, but that convention is
 * about API surface. Hand-rolled lexers benefit from a non-local escape because
 * threading a nullable failure through every helper would force every method to
 * return a `StringsFailure?` and every caller to check it before advancing — for a
 * parser whose helpers are 5-15 lines apiece, the bookkeeping outweighs the benefit.
 * This is a deliberate, file-local carve-out; see [PassJsonDecoder] for the
 * alternative pattern (sealed-result returns) where helpers are larger and the
 * failure can be lifted at each boundary.
 */
private class StringsParseException(val failure: StringsFailure) : RuntimeException()

private const val HEX_RADIX = 16
private const val OCTAL_RADIX = 8
private const val MAX_OCTAL_DIGITS = 3
private const val MAX_ASCII = 0x7F
private const val UNICODE_ESCAPE_HEX_DIGITS = 4
private const val SURROGATE_PARTNER_PREFIX_LEN = 2
private const val UTF8_TWO_BYTE_THRESHOLD = 0x80
private const val UTF8_THREE_BYTE_THRESHOLD = 0x800
private const val UNQUOTED_PUNCTUATION = "_$/:.-"
private const val LINE_TERMINATORS = "\n\r\u2028\u2029"

// A backslash before CR or LF yields that character, as in Apple's parser.
private val SIMPLE_ESCAPES: Map<Char, Char> =
    mapOf(
        '\\' to '\\',
        '"' to '"',
        '\'' to '\'',
        'n' to '\n',
        'r' to '\r',
        't' to '\t',
        'a' to '\u0007',
        'b' to '\b',
        'f' to '\u000C',
        'v' to '\u000B',
        '\n' to '\n',
        '\r' to '\r',
    )

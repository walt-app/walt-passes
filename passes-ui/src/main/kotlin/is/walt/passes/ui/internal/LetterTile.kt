package `is`.walt.passes.ui.internal

import android.icu.lang.UCharacter
import android.icu.lang.UProperty
import java.text.Normalizer

/**
 * The letter a pass's tile shows for [name]: its first letter or digit, composed with an accent that follows it, or
 * empty. Never a symbol or an emoji, which would draw in colours of its own.
 */
internal fun tileLetter(name: String): String {
    var index = 0
    while (index < name.length) {
        val codePoint = name.codePointAt(index)
        if (codePoint.isTileLetter()) {
            val withMarks = name.substring(index, minOf(name.length, index + COMPOSING_WINDOW))
            return String(Character.toChars(Normalizer.normalize(withMarks, Normalizer.Form.NFC).codePointAt(0)))
        }
        index += Character.charCount(codePoint)
    }
    return ""
}

// A letter such as U+2139 is also an emoji; an ASCII digit is one only as a keycap's base.
private fun Int.isTileLetter(): Boolean =
    Character.isLetterOrDigit(this) && (this < ASCII_END || !UCharacter.hasBinaryProperty(this, UProperty.EMOJI))

// The letter and the few marks that can compose with it.
private const val COMPOSING_WINDOW = 8
private const val ASCII_END = 0x80

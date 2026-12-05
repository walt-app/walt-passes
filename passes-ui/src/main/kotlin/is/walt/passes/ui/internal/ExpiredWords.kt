package `is`.walt.passes.ui.internal

import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.ui.ExpiredOverlayState

/**
 * The kernel's words for an expired or voided pass: [word], and for an expired one the day it expired. The face
 * draws the word over the date in a header field's slot; the overlay's pill draws them [onOneLine].
 */
internal data class ExpiredWords(val word: String, val date: String?) {
    val onOneLine: String get() = if (date == null) word else "$word $date"
}

/**
 * The words for [state], or null for a current pass: "Expired" with its day as [locale] writes a date in the zone
 * [timeZoneId], or "Voided", which the format gives no date. Never throws; a date ICU cannot give is left out.
 */
internal fun expiredWords(state: ExpiredOverlayState, locale: PassLocale, timeZoneId: String): ExpiredWords? =
    when (state) {
        ExpiredOverlayState.None -> null
        ExpiredOverlayState.Voided -> ExpiredWords("Voided", date = null)
        is ExpiredOverlayState.Expired -> {
            val date = formatMediumDate(state.expiredAt.epochMillis, locale, timeZoneId)
            ExpiredWords("Expired", date?.takeIf { it.length <= MAX_DATE_CHARS })
        }
    }

// Far past any locale's medium date; an instant whose date runs longer is stated without one.
private const val MAX_DATE_CHARS = 32

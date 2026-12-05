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
            val at = state.expiredAt.epochMillis
            // Before 1970 no pass existed, and a medium date prints a year before year 1 with no era, as one to come.
            expiredOn(if (at >= 0) formatMediumDate(at, locale, timeZoneId) else null)
        }
    }

/** "Expired" with [date], or alone when there is none or it runs past [MAX_EXPIRED_DATE_CHARS]. */
internal fun expiredOn(date: String?): ExpiredWords =
    ExpiredWords("Expired", date?.takeIf { it.length <= MAX_EXPIRED_DATE_CHARS })

/** Far past any locale's medium date, so no instant makes the label long. */
internal const val MAX_EXPIRED_DATE_CHARS = 32

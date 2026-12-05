package `is`.walt.passes.ui.internal

import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.ui.ExpiredOverlayState

/**
 * The kernel's words for [state]: "Expired" with the day it expired, as [locale] writes a date in the zone
 * [timeZoneId], or "Voided", which the format gives no date; null for a current pass. Never throws.
 */
internal fun expiredLabel(state: ExpiredOverlayState, locale: PassLocale, timeZoneId: String): String? =
    when (state) {
        ExpiredOverlayState.None -> null
        ExpiredOverlayState.Voided -> "Voided"
        is ExpiredOverlayState.Expired -> {
            val date = formatMediumDate(state.expiredAt.epochMillis, locale, timeZoneId)
            if (date != null && date.length <= MAX_DATE_CHARS) "Expired $date" else "Expired"
        }
    }

// Far past any locale's medium date; an instant whose date runs longer is stated without one.
private const val MAX_DATE_CHARS = 32

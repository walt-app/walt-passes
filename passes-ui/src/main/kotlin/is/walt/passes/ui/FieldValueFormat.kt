package `is`.walt.passes.ui

import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.ui.internal.formatStyledValue

/**
 * The text [field]'s value prints as on [PassFront], [PassBack] and a host's rows: formatted by its style on Android's
 * ICU, else looked up in [strings]; never throws. `COMPOSABLE_SIGNATURES.md` sets the rules and arguments.
 */
public fun formatFieldValue(
    field: PassField,
    strings: LocalizedStrings,
    locale: PassLocale,
    timeZoneId: String,
    nowEpochMillis: Long,
): String =
    formatStyledValue(field.value, field.valueStyle, locale, timeZoneId, nowEpochMillis)
        ?: strings.lookupOrSelf(field.value)

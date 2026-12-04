package `is`.walt.passes.ui

import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.lookupOrSelf
import `is`.walt.passes.ui.internal.formatStyledValue

/**
 * The text a field's value shows. [PassFront] and [PassBack] draw this text; a host that lists a pass's fields calls
 * it with the same arguments, so its rows print what the face prints.
 *
 * - The date keys of [FieldValueStyle] apply to an ISO 8601 date-time with an offset, such as `2026-12-04T19:30-05:00`.
 *   A date alone, or a time with no offset, stays as the file states it.
 * - The number keys apply to a value written as a JSON number, quoted or not. `currencyCode` wins over `numberStyle`.
 *   A number past 34 digits either side of the point stays as stated.
 * - A value no key formats is looked up in [strings], as [lookupOrSelf] does. A formatted value is not.
 *
 * Formatting is Android's ICU, the library behind PassKit's own formatters, so the words follow [locale] and the
 * device's ICU version. Never throws: a value that cannot be formatted is looked up like an unstyled one. A host that
 * also links back-field values takes the text from [FieldLinkScanner.scanFieldValue] instead.
 *
 * @param strings the pass's strings for [locale], from `Pass.resolveLocalizedStrings`.
 * @param locale the device locale, as passed to [PassFront].
 * @param timeZoneId the device's zone as an IANA id, such as `java.util.TimeZone.getDefault().id`. A date shows in it
 *   unless the field ignores time zones; an id the platform does not know shows the value's own offset.
 * @param nowEpochMillis the current time, which a relative date ("Today") counts from; [PassFront] uses its own
 *   `nowEpochMillis`.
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

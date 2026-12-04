package `is`.walt.passes.ui.internal

import android.icu.text.DateFormat
import android.icu.text.DateTimePatternGenerator
import android.icu.text.DisplayContext
import android.icu.text.MessageFormat as IcuMessageFormat
import android.icu.text.NumberFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.Calendar
import android.icu.util.Currency
import android.icu.util.TimeZone
import android.icu.util.ULocale
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import java.math.BigDecimal
import java.text.MessageFormat
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale

/**
 * [value] as [style] formats it, or null when the style sets no key or the value does not read as the keys need.
 * Every input is bounded before ICU sees it, and nothing here throws.
 */
internal fun formatStyledValue(
    value: String,
    style: FieldValueStyle,
    locale: PassLocale,
    timeZoneId: String,
    nowEpochMillis: Long,
): String? {
    if (style == FieldValueStyle.None || value.length > MAX_STYLED_VALUE_CHARS) return null
    val uLocale = ULocale.forLanguageTag(locale.tag.replace('_', '-'))
    return runCatching {
        formatDate(value, style, uLocale, timeZoneId, nowEpochMillis) ?: formatNumber(value, style, uLocale)
    }.getOrNull()
}

private fun formatDate(
    value: String,
    style: FieldValueStyle,
    locale: ULocale,
    timeZoneId: String,
    nowEpochMillis: Long,
): String? {
    val dated = style.dateStyle != DateStyle.None || style.timeStyle != DateStyle.None
    // An offset is required, as PassKit requires a time zone; a date alone or a naked local time stays raw.
    val parsed = (if (dated) runCatching { OffsetDateTime.parse(value) }.getOrNull() else null) ?: return null
    val calendar = Calendar.getInstance(displayZone(style.ignoresTimeZone, timeZoneId, parsed.offset), locale)
    calendar.timeInMillis = parsed.toInstant().toEpochMilli()
    val relativeDay = if (style.isRelative && style.dateStyle != DateStyle.None) {
        relativeDayName(calendar, nowEpochMillis, locale)
    } else {
        null
    }
    val time = calendar.time
    return when {
        relativeDay == null ->
            DateFormat.getDateTimeInstance(calendar, style.dateStyle.icu, style.timeStyle.icu, locale).format(time)
        style.timeStyle == DateStyle.None -> relativeDay
        else -> {
            val timeText = DateFormat.getTimeInstance(calendar, style.timeStyle.icu, locale).format(time)
            // CLDR's date-time glue, e.g. "{1}, {0}", quoted as a date pattern is: 'at' is literal text.
            val glue = DateTimePatternGenerator.getInstance(locale).dateTimeFormat
            MessageFormat(glue, Locale.ROOT).format(arrayOf(timeText, relativeDay))
        }
    }
}

/** The device's zone, or the value's own offset when the field ignores time zones or the id is unknown. */
private fun displayZone(
    ignoresTimeZone: Boolean,
    timeZoneId: String,
    offset: ZoneOffset,
): TimeZone {
    val device = if (ignoresTimeZone) null else TimeZone.getTimeZone(timeZoneId)
    return device?.takeUnless { it.id == TimeZone.UNKNOWN_ZONE_ID }
        ?: TimeZone.getTimeZone(if (offset == ZoneOffset.UTC) "GMT" else "GMT${offset.id}")
}

/** "Today", "Tomorrow" and the like, counted in [target]'s zone and calendar; null past the locale's words. */
private fun relativeDayName(
    target: Calendar,
    nowEpochMillis: Long,
    locale: ULocale,
): String? {
    val today = (target.clone() as Calendar).apply { timeInMillis = nowEpochMillis }
    val direction = RELATIVE_DAYS[target.get(Calendar.JULIAN_DAY) - today.get(Calendar.JULIAN_DAY)] ?: return null
    val formatter = RelativeDateTimeFormatter.getInstance(
        locale,
        null,
        RelativeDateTimeFormatter.Style.LONG,
        DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE,
    )
    return formatter.format(direction, RelativeDateTimeFormatter.AbsoluteUnit.DAY)?.takeIf { it.isNotEmpty() }
}

/** A currency code wins over a number style, so an amount never loses its currency. */
private fun formatNumber(
    value: String,
    style: FieldValueStyle,
    locale: ULocale,
): String? {
    val currencyCode = style.currencyCode
    val numberStyle = style.numberStyle
    val format: (BigDecimal) -> String = when {
        currencyCode != null -> {
            val currency = NumberFormat.getInstance(locale, NumberFormat.CURRENCYSTYLE)
            currency.currency = Currency.getInstance(currencyCode)
            currency::format
        }
        numberStyle != null -> numberFormat(numberStyle, locale)
        else -> return null
    }
    return boundedNumber(value)?.let(format)
}

private fun numberFormat(
    style: NumberStyle,
    locale: ULocale,
): (BigDecimal) -> String =
    when (style) {
        NumberStyle.Decimal -> NumberFormat.getInstance(locale, NumberFormat.NUMBERSTYLE)::format
        NumberStyle.Percent -> NumberFormat.getInstance(locale, NumberFormat.PERCENTSTYLE)::format
        NumberStyle.Scientific -> NumberFormat.getInstance(locale, NumberFormat.SCIENTIFICSTYLE)::format
        // Android does not publish ICU's rule-based format; the spellout argument type is that format.
        NumberStyle.SpellOut -> { number -> IcuMessageFormat("{0,spellout}", locale).format(arrayOf(number)) }
    }

/**
 * A JSON number with at most [MAX_NUMBER_DIGITS] digits each side of the point. Twelve characters such as
 * `1e999999999` would otherwise print a billion digits.
 */
private fun boundedNumber(value: String): BigDecimal? {
    if (!JSON_NUMBER.matches(value)) return null
    val number = BigDecimal(value)
    val integerDigits = number.precision().toLong() - number.scale()
    return number.takeIf { integerDigits <= MAX_NUMBER_DIGITS && it.scale() <= MAX_NUMBER_DIGITS }
}

private val DateStyle.icu: Int
    get() = when (this) {
        DateStyle.None -> DateFormat.NONE
        DateStyle.Short -> DateFormat.SHORT
        DateStyle.Medium -> DateFormat.MEDIUM
        DateStyle.Long -> DateFormat.LONG
        DateStyle.Full -> DateFormat.FULL
    }

private val RELATIVE_DAYS: Map<Int, RelativeDateTimeFormatter.Direction> =
    mapOf(
        -2 to RelativeDateTimeFormatter.Direction.LAST_2,
        -1 to RelativeDateTimeFormatter.Direction.LAST,
        0 to RelativeDateTimeFormatter.Direction.THIS,
        1 to RelativeDateTimeFormatter.Direction.NEXT,
        2 to RelativeDateTimeFormatter.Direction.NEXT_2,
    )

private val JSON_NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

/** Longer than any ISO 8601 date-time or bounded number; a longer value stays raw. */
internal const val MAX_STYLED_VALUE_CHARS = 64
private const val MAX_NUMBER_DIGITS = 34

/** What `PassFront` and `PassBack` format field values with: the arguments a host passes to `formatFieldValue`. */
internal data class FieldValueContext(
    val locale: PassLocale,
    val timeZoneId: String,
    val nowEpochMillis: Long,
) {
    fun styled(field: PassField): String? =
        formatStyledValue(field.value, field.valueStyle, locale, timeZoneId, nowEpochMillis)
}

/** Provided by `PassFront` and `PassBack`; read by their field rows. */
internal val LocalFieldValueContext: ProvidableCompositionLocal<FieldValueContext> =
    staticCompositionLocalOf { error("PassFront and PassBack provide the field value context") }

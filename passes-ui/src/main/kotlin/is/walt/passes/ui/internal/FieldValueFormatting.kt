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
import androidx.compose.runtime.compositionLocalOf
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.PassLocale
import java.math.BigDecimal
import java.text.MessageFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale

/**
 * [value] as [style] formats it, or null when the style sets no key or the value does not read as the keys need.
 * A value is bounded in length and digits before ICU sees it, and nothing here throws.
 */
internal fun formatStyledValue(
    value: String,
    style: FieldValueStyle,
    locale: PassLocale,
    timeZoneId: String,
    nowEpochMillis: Long,
): String? {
    if (style == FieldValueStyle.None || value.length > MAX_STYLED_VALUE_CHARS) return null
    return runCatching {
        val uLocale = ULocale.forLanguageTag(locale.tag.replace('_', '-'))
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
    // The value's own offset is drawn as its wall time in GMT, so no zone a pass names becomes a cache key.
    val ownOffset = style.ignoresTimeZone || !isKnownZone(timeZoneId)
    val zone = if (ownOffset) GMT else timeZoneId
    val shift = if (ownOffset) parsed.offset.totalSeconds * MILLIS_PER_SECOND else 0L
    val time = Date(Math.addExact(parsed.toInstant().toEpochMilli(), shift))
    // GMT is not the value's zone, so a long or full time drops the zone name it would print.
    val timeStyle = if (ownOffset) style.timeStyle.withoutZoneName() else style.timeStyle
    val format = dateFormat(locale, style.dateStyle, timeStyle, zone)
    val relativeDay = if (style.isRelative && style.dateStyle != DateStyle.None) {
        relativeDayName(time, format.calendar, Math.addExact(nowEpochMillis, shift), locale)
    } else {
        null
    }
    return when {
        relativeDay == null -> format.format(time)
        timeStyle == DateStyle.None -> relativeDay
        else -> {
            val timeText = dateFormat(locale, DateStyle.None, timeStyle, zone).format(time)
            cached(FormatterKey.Glue(locale)) {
                // CLDR's date-time glue, e.g. "{1}, {0}", quoted as a date pattern is: 'at' is literal text.
                MessageFormat(DateTimePatternGenerator.getInstance(locale).dateTimeFormat, Locale.ROOT)
            }.format(arrayOf(timeText, relativeDay))
        }
    }
}

/**
 * The day of [epochMillis] as [locale] writes a medium date, in the zone [timeZoneId] names or in GMT when it names
 * none; null when ICU gives no text. Never throws.
 */
internal fun formatMediumDate(epochMillis: Long, locale: PassLocale, timeZoneId: String): String? =
    runCatching {
        val uLocale = ULocale.forLanguageTag(locale.tag.replace('_', '-'))
        val zone = if (isKnownZone(timeZoneId)) timeZoneId else GMT
        dateFormat(uLocale, DateStyle.Medium, DateStyle.None, zone).format(Date(epochMillis))
    }.getOrNull()?.takeIf { it.isNotBlank() }

private fun DateStyle.withoutZoneName(): DateStyle =
    if (this == DateStyle.Long || this == DateStyle.Full) DateStyle.Medium else this

/** Keyed by zone too: resetting a format's zone costs more than a format call. */
private fun dateFormat(
    locale: ULocale,
    dateStyle: DateStyle,
    timeStyle: DateStyle,
    zoneId: String,
): DateFormat =
    cached(FormatterKey.DateTime(locale, dateStyle, timeStyle, zoneId)) {
        val zone = TimeZone.getTimeZone(zoneId)
        DateFormat.getDateTimeInstance(Calendar.getInstance(zone, locale), dateStyle.icu, timeStyle.icu, locale)
            .apply { timeZone = zone }
    }

private fun isKnownZone(timeZoneId: String): Boolean =
    cached(FormatterKey.KnownZone(timeZoneId)) { TimeZone.getTimeZone(timeZoneId).id != TimeZone.UNKNOWN_ZONE_ID }

/** "Today", "Tomorrow" and the like, counted in [zoned]'s zone and calendar; null past the locale's words. */
private fun relativeDayName(
    time: Date,
    zoned: Calendar,
    nowEpochMillis: Long,
    locale: ULocale,
): String? {
    val calendar = zoned.clone() as Calendar
    calendar.time = time
    val day = calendar.get(Calendar.JULIAN_DAY)
    calendar.timeInMillis = nowEpochMillis
    val direction = RELATIVE_DAYS[day - calendar.get(Calendar.JULIAN_DAY)] ?: return null
    val formatter = cached(FormatterKey.Relative(locale)) {
        RelativeDateTimeFormatter.getInstance(
            locale,
            null,
            RelativeDateTimeFormatter.Style.LONG,
            DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE,
        )
    }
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
    val styled = currencyCode != null || numberStyle != null
    val number = (if (styled) boundedNumber(value) else null) ?: return null
    return when {
        currencyCode != null -> {
            // Refuses a code that is not three letters before anything is built, for a style the parser did not make.
            val currency = Currency.getInstance(currencyCode)
            cached(FormatterKey.CurrencyFormat(locale, currencyCode)) {
                NumberFormat.getInstance(locale, NumberFormat.CURRENCYSTYLE).apply { this.currency = currency }
            }.format(number)
        }
        numberStyle == NumberStyle.SpellOut ->
            // Android does not publish ICU's rule-based format; the spellout argument type is that format.
            cached(FormatterKey.SpellOut(locale)) { IcuMessageFormat("{0,spellout}", locale) }.format(arrayOf(number))
        else ->
            cached(FormatterKey.NumberStyleFormat(locale, numberStyle)) { numberFormat(numberStyle, locale) }
                .format(number)
    }
}

private fun numberFormat(
    style: NumberStyle?,
    locale: ULocale,
): NumberFormat =
    when (style) {
        NumberStyle.Percent -> NumberFormat.getInstance(locale, NumberFormat.PERCENTSTYLE)
        NumberStyle.Scientific -> NumberFormat.getInstance(locale, NumberFormat.SCIENTIFICSTYLE)
        else -> NumberFormat.getInstance(locale, NumberFormat.NUMBERSTYLE)
    }

/** ICU formatters take milliseconds to build and are not thread-safe, so each thread keeps its last 64. */
private class FormatterCache : LinkedHashMap<FormatterKey, Any>(MAX_CACHED_FORMATTERS, LOAD_FACTOR, true) {
    var builds: Int = 0

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FormatterKey, Any>) =
        size > MAX_CACHED_FORMATTERS
}

private val FORMATTERS: ThreadLocal<FormatterCache> = ThreadLocal.withInitial { FormatterCache() }

/** Formatters built on this thread so far; tests use it to show what a pass can make the cache build. */
internal fun formatterBuildsOnThisThread(): Int = FORMATTERS.get().builds

@Suppress("UNCHECKED_CAST")
private fun <T : Any> cached(
    key: FormatterKey,
    build: () -> T,
): T {
    val cache = FORMATTERS.get()
    return cache.getOrPut(key) { build().also { cache.builds++ } } as T
}

private sealed interface FormatterKey {
    data class DateTime(
        val locale: ULocale,
        val dateStyle: DateStyle,
        val timeStyle: DateStyle,
        val zoneId: String,
    ) : FormatterKey

    data class KnownZone(val id: String) : FormatterKey

    data class Glue(val locale: ULocale) : FormatterKey

    data class Relative(val locale: ULocale) : FormatterKey

    data class NumberStyleFormat(val locale: ULocale, val style: NumberStyle?) : FormatterKey

    data class SpellOut(val locale: ULocale) : FormatterKey

    data class CurrencyFormat(val locale: ULocale, val code: String) : FormatterKey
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

/** Room for any ISO 8601 date-time and most bounded numbers; a longer value stays raw. */
internal const val MAX_STYLED_VALUE_CHARS = 64
private const val MAX_NUMBER_DIGITS = 34

/** Every format one locale can need, in the device zone and GMT, so a pass's styles alone cannot evict one. */
private const val MAX_CACHED_FORMATTERS = 64
private const val MILLIS_PER_SECOND = 1000L
private const val GMT = "GMT"
private const val LOAD_FACTOR = 0.75f

/** What `PassFront` and `PassBack` format field values with: the arguments a host passes to `formatFieldValue`. */
internal data class FieldValueContext(
    val locale: PassLocale,
    val timeZoneId: String,
    val nowEpochMillis: Long,
)

/** Provided by `PassFront` and `PassBack`; read by their field rows. */
internal val LocalFieldValueContext: ProvidableCompositionLocal<FieldValueContext> =
    compositionLocalOf { error("PassFront and PassBack provide the field value context") }

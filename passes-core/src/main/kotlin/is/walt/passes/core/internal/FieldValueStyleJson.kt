package `is`.walt.passes.core.internal

import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.put

/** A field's formatting keys in `pass.json`; a key missing, of the wrong type or an unknown name reads as absent. */
internal fun parseValueStyle(obj: JsonObject): FieldValueStyle =
    FieldValueStyle(
        dateStyle = obj.stringFieldOrNull(FIELD_DATE_STYLE)?.let(DATE_STYLE_MAP::get) ?: DateStyle.None,
        timeStyle = obj.stringFieldOrNull(FIELD_TIME_STYLE)?.let(DATE_STYLE_MAP::get) ?: DateStyle.None,
        isRelative = obj.booleanFieldOrFalse(FIELD_IS_RELATIVE),
        ignoresTimeZone = obj.booleanFieldOrFalse(FIELD_IGNORES_TIME_ZONE),
        numberStyle = obj.stringFieldOrNull(FIELD_NUMBER_STYLE)?.let(NUMBER_STYLE_MAP::get),
        currencyCode = currencyCodeOrNull(obj.stringFieldOrNull(FIELD_CURRENCY_CODE)),
    )

/** An ISO 4217 code in upper case, or null for anything but three ASCII letters. Shared with the encoder. */
internal fun currencyCodeOrNull(raw: String?): String? = raw?.takeIf(CURRENCY_CODE_REGEX::matches)?.uppercase()

private fun JsonObject.booleanFieldOrFalse(name: String): Boolean =
    (this[name] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: false

/**
 * The pass with its first [MAX_CURRENCY_CODES] distinct currency codes, in field order; a later field's reads as
 * absent. Each code a pass names builds a formatter on screen, so a pass cannot make every field build one.
 */
internal fun Pass.withBoundedCurrencyCodes(): Pass {
    val kept = HashSet<String>()

    fun PassField.bounded(): PassField {
        val code = valueStyle.currencyCode
        val keep = code == null || code in kept || kept.size < MAX_CURRENCY_CODES && kept.add(code)
        return if (keep) this else copy(valueStyle = valueStyle.copy(currencyCode = null))
    }
    val front =
        frontFields.run {
            PassFields(
                header.map { it.bounded() },
                primary.map { it.bounded() },
                secondary.map { it.bounded() },
                auxiliary.map { it.bounded() },
            )
        }
    return copy(frontFields = front, backFields = backFields.map { it.bounded() })
}

/** Only keys the decoder would keep, so a re-parse reads back the same style. */
internal fun JsonObjectBuilder.putValueStyle(style: FieldValueStyle) {
    if (style.dateStyle != DateStyle.None) put(FIELD_DATE_STYLE, DATE_STYLE_NAME_BY_VALUE.getValue(style.dateStyle))
    if (style.timeStyle != DateStyle.None) put(FIELD_TIME_STYLE, DATE_STYLE_NAME_BY_VALUE.getValue(style.timeStyle))
    if (style.isRelative) put(FIELD_IS_RELATIVE, true)
    if (style.ignoresTimeZone) put(FIELD_IGNORES_TIME_ZONE, true)
    style.numberStyle?.let { put(FIELD_NUMBER_STYLE, NUMBER_STYLE_NAME_BY_VALUE.getValue(it)) }
    currencyCodeOrNull(style.currencyCode)?.let { put(FIELD_CURRENCY_CODE, it) }
}

internal val DATE_STYLE_MAP: Map<String, DateStyle> =
    mapOf(
        "PKDateStyleNone" to DateStyle.None,
        "PKDateStyleShort" to DateStyle.Short,
        "PKDateStyleMedium" to DateStyle.Medium,
        "PKDateStyleLong" to DateStyle.Long,
        "PKDateStyleFull" to DateStyle.Full,
    )

internal val NUMBER_STYLE_MAP: Map<String, NumberStyle> =
    mapOf(
        "PKNumberStyleDecimal" to NumberStyle.Decimal,
        "PKNumberStylePercent" to NumberStyle.Percent,
        "PKNumberStyleScientific" to NumberStyle.Scientific,
        "PKNumberStyleSpellOut" to NumberStyle.SpellOut,
    )

private val CURRENCY_CODE_REGEX = Regex("[A-Za-z]{3}")

internal val DATE_STYLE_NAME_BY_VALUE = DATE_STYLE_MAP.entries.associate { it.value to it.key }
internal val NUMBER_STYLE_NAME_BY_VALUE = NUMBER_STYLE_MAP.entries.associate { it.value to it.key }

internal const val MAX_CURRENCY_CODES = 4
internal const val FIELD_DATE_STYLE = "dateStyle"
internal const val FIELD_TIME_STYLE = "timeStyle"
internal const val FIELD_IS_RELATIVE = "isRelative"
internal const val FIELD_IGNORES_TIME_ZONE = "ignoresTimeZone"
internal const val FIELD_NUMBER_STYLE = "numberStyle"
internal const val FIELD_CURRENCY_CODE = "currencyCode"

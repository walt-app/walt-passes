package `is`.walt.passes.core.internal

import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.ParserConfig
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.ResourceLimit

/** The first text cap that a string from `pass.json` kept in [pass] breaks, or null. Shared by parser and encoder. */
internal fun passTextLimit(
    pass: Pass,
    config: ParserConfig,
): ResourceLimit? {
    val fields = pass.frontFields.run { header + primary + secondary + auxiliary } + pass.backFields
    val names =
        listOf(pass.serialNumber, pass.description, pass.organizationName, pass.logoText, pass.barcode?.altText) +
            fields.flatMap { listOf(it.key, it.label) }
    val values = fields.map(PassField::value) + pass.barcode?.message
    return when {
        names.any { it != null && it.length > config.maxNameChars } -> ResourceLimit.NameLength
        values.any { it != null && it.length > config.maxValueChars } -> ResourceLimit.ValueLength
        else -> null
    }
}

/** The first `.strings` cap that [locales] break, or null. The parser enforces the same caps as it parses. */
internal fun stringsTextLimit(
    locales: Map<PassLocale, LocalizedStrings>,
    config: ParserConfig,
): ResourceLimit? {
    val tables = locales.values.map { it.entries }
    val tokens = tables.flatMap { it.keys + it.values }
    return when {
        locales.keys.any { it.tag.length > config.maxNameChars } -> ResourceLimit.NameLength
        tables.any { it.size > config.maxStringsEntries } -> ResourceLimit.StringsEntryCount
        tokens.any { it.length > config.maxValueChars } -> ResourceLimit.ValueLength
        locales.values.sumOf { it.textChars() } > config.maxStringsChars -> ResourceLimit.StringsSize
        else -> null
    }
}

/** Chars a table keeps: every key and every value. */
internal fun LocalizedStrings.textChars(): Long = entries.entries.sumOf { (k, v) -> k.length.toLong() + v.length }

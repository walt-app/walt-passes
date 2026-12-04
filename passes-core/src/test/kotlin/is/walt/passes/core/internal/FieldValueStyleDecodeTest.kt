package `is`.walt.passes.core.internal

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.DateStyle
import `is`.walt.passes.core.FieldValueStyle
import `is`.walt.passes.core.NumberStyle
import `is`.walt.passes.core.ParserConfig
import `is`.walt.passes.core.PassField
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

/** The value-formatting keys on a field: each read as the file states it, anything else as absent. */
class FieldValueStyleDecodeTest {
    @Test
    fun aFieldWithNoFormattingKeyHasNoStyle() {
        assertThat(decodeField {}.valueStyle).isEqualTo(FieldValueStyle.None)
    }

    @Test
    fun everyDateStyleNameIsReadForDateAndTime() {
        val names =
            mapOf(
                "PKDateStyleNone" to DateStyle.None,
                "PKDateStyleShort" to DateStyle.Short,
                "PKDateStyleMedium" to DateStyle.Medium,
                "PKDateStyleLong" to DateStyle.Long,
                "PKDateStyleFull" to DateStyle.Full,
            )
        assertThat(names.values.toSet()).containsExactlyElementsIn(DateStyle.entries)
        for ((name, style) in names) {
            val field =
                decodeField {
                    put("dateStyle", name)
                    put("timeStyle", name)
                }
            assertWithMessage(name).that(field.valueStyle.dateStyle).isEqualTo(style)
            assertWithMessage(name).that(field.valueStyle.timeStyle).isEqualTo(style)
        }
    }

    @Test
    fun everyNumberStyleNameIsRead() {
        val names =
            mapOf(
                "PKNumberStyleDecimal" to NumberStyle.Decimal,
                "PKNumberStylePercent" to NumberStyle.Percent,
                "PKNumberStyleScientific" to NumberStyle.Scientific,
                "PKNumberStyleSpellOut" to NumberStyle.SpellOut,
            )
        assertThat(names.values.toSet()).containsExactlyElementsIn(NumberStyle.entries)
        for ((name, style) in names) {
            val field = decodeField { put("numberStyle", name) }
            assertWithMessage(name).that(field.valueStyle.numberStyle).isEqualTo(style)
        }
    }

    @Test
    fun theTwoFlagsAndACurrencyCodeAreRead() {
        val field =
            decodeField {
                put("dateStyle", "PKDateStyleShort")
                put("isRelative", true)
                put("ignoresTimeZone", true)
                put("currencyCode", "NOK")
            }
        assertThat(field.valueStyle)
            .isEqualTo(
                FieldValueStyle(
                    dateStyle = DateStyle.Short,
                    isRelative = true,
                    ignoresTimeZone = true,
                    currencyCode = "NOK",
                ),
            )
    }

    @Test
    fun aCurrencyCodeInLowerCaseIsKeptInUpperCase() {
        assertThat(decodeField { put("currencyCode", "eUr") }.valueStyle.currencyCode).isEqualTo("EUR")
    }

    @Test
    fun aCurrencyCodeThatIsNotThreeAsciiLettersReadsAsAbsent() {
        val refused: List<JsonElement> =
            listOf(
                JsonPrimitive("EURO"),
                JsonPrimitive("EU"),
                JsonPrimitive("E1R"),
                JsonPrimitive("€UR"),
                JsonPrimitive(" EUR"),
                // U+0131 dotless i upper-cases to an ASCII I; it is not an ASCII letter.
                JsonPrimitive("\u0131QD"),
                JsonPrimitive(""),
                JsonPrimitive(978),
                JsonPrimitive("A".repeat(10_000)),
            )
        for (code in refused) {
            val field = decodeField { put("currencyCode", code) }
            assertWithMessage("$code").that(field.valueStyle.currencyCode).isNull()
        }
    }

    /** Each code builds a formatter on screen, so a pass keeps its first four distinct ones in field order. */
    @Test
    fun aPassKeepsItsFirstFourDistinctCurrencyCodes() {
        val codes = listOf("EUR", "USD", "EUR", "NOK", "SEK", "DKK", "USD", "GBP")
        val style =
            buildJsonObject {
                put(
                    "auxiliaryFields",
                    buildJsonArray {
                        addJsonObject {
                            put("key", "a")
                            put("value", "1")
                            put("currencyCode", "CHF")
                        }
                    },
                )
                put(
                    "backFields",
                    buildJsonArray {
                        codes.forEachIndexed { i, code ->
                            addJsonObject {
                                put("key", "b$i")
                                put("value", "1")
                                put("currencyCode", code)
                            }
                        }
                    },
                )
            }
        val pass = decode(style)
        assertThat(pass.frontFields.auxiliary.single().valueStyle.currencyCode).isEqualTo("CHF")
        assertThat(pass.backFields.map { it.valueStyle.currencyCode })
            .containsExactly("EUR", "USD", "EUR", "NOK", null, null, "USD", null)
            .inOrder()
    }

    @Test
    fun anUnknownStyleNameOrANonStringReadsAsAbsent() {
        val field =
            decodeField {
                put("dateStyle", "PKDateStyleHuge")
                put("timeStyle", 2)
                put("numberStyle", "PKNumberStyleRoman")
            }
        assertThat(field.valueStyle).isEqualTo(FieldValueStyle.None)
        val objectValued = decodeField { put("numberStyle", JsonObject(emptyMap())) }
        assertThat(objectValued.valueStyle).isEqualTo(FieldValueStyle.None)
    }

    @Test
    fun aFlagThatIsNotABooleanReadsAsFalse() {
        val field =
            decodeField {
                put("isRelative", 1)
                put("ignoresTimeZone", "true")
            }
        assertThat(field.valueStyle).isEqualTo(FieldValueStyle.None)
    }

    @Test
    fun aNumberValueIsKeptAsItsJsonText() {
        val json =
            """{"formatVersion":1,"serialNumber":"S1","description":"D1","organizationName":"Example",""" +
                """"generic":{"primaryFields":[{"key":"k","value":12.50,"currencyCode":"USD"}]}}"""
        val result = decodePassJson(mapOf("pass.json" to json.toByteArray()), ParserConfig())
        val field = (result as PassJsonDecodeResult.Ok).pass.frontFields.primary.single()
        assertThat(field.value).isEqualTo("12.50")
        assertThat(field.valueStyle.currencyCode).isEqualTo("USD")
    }

    @Test
    fun stylesAreReadOnBackFieldsToo() {
        val style =
            buildJsonObject {
                put(
                    "backFields",
                    buildJsonArray {
                        addJsonObject {
                            put("key", "k")
                            put("value", "2026-12-04T19:30:00Z")
                            put("dateStyle", "PKDateStyleLong")
                        }
                    },
                )
            }
        val pass = decode(style)
        assertThat(pass.backFields.single().valueStyle.dateStyle).isEqualTo(DateStyle.Long)
    }

    private fun decodeField(
        value: JsonElement = JsonPrimitive("v"),
        keys: JsonObjectBuilder.() -> Unit,
    ): PassField {
        val style =
            buildJsonObject {
                put(
                    "primaryFields",
                    buildJsonArray {
                        addJsonObject {
                            put("key", "k")
                            put("value", value)
                            keys()
                        }
                    },
                )
            }
        return decode(style).frontFields.primary.single()
    }

    private fun decode(styleNode: JsonObject) =
        buildJsonObject {
            put("formatVersion", 1)
            put("serialNumber", "S1")
            put("description", "D1")
            put("organizationName", "Example")
            put("generic", styleNode)
        }.let { root ->
            val bytes = Json.encodeToString(JsonObject.serializer(), root).toByteArray()
            (decodePassJson(mapOf("pass.json" to bytes), ParserConfig()) as PassJsonDecodeResult.Ok).pass
        }
}

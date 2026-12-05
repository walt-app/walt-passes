package `is`.walt.passes.core.internal

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ParserConfig
import `is`.walt.passes.core.PassType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

/** The encodings [decodePassJson] reads `pass.json` in, and that its limits hold in each. */
class PassJsonEncodingTest {
    @Test
    fun utf8BomIsSkipped() {
        val ok = decode(passJsonText().utf8WithBom()).asOk()
        assertThat(ok.pass.type).isEqualTo(PassType.EventTicket)
        assertThat(ok.pass.organizationName).isEqualTo("Example Air")
    }

    @Test
    fun utf16AndUtf32AreReadByTheirBom() {
        val logoText = "caf\u00E9 \uD83C\uDFAB"
        val text = passJsonText { put("logoText", logoText) }
        val encodings =
            mapOf(
                "UTF-16LE" to text.utf16LeWithBom(),
                "UTF-16BE" to text.utf16BeWithBom(),
                "UTF-32LE" to text.utf32LeWithBom(),
                "UTF-32BE" to text.utf32BeWithBom(),
            )
        for ((name, bytes) in encodings) {
            assertWithMessage(name).that(decode(bytes).asOk().pass.logoText).isEqualTo(logoText)
        }
    }

    @Test
    fun utf16WithoutABomIsReadByItsNulPattern() {
        for (charset in listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val ok = decode(passJsonText().toByteArray(charset)).asOk()
            assertWithMessage(charset.name()).that(ok.pass.organizationName).isEqualTo("Example Air")
        }
    }

    @Test
    fun utf32WithoutABomIsInvalidJson() {
        for (charset in listOf(Charsets.UTF_32LE, Charsets.UTF_32BE)) {
            val result = decode(passJsonText().toByteArray(charset))
            assertFailedWith(result, PassJsonFailure.InvalidJson)
        }
    }

    @Test
    fun utf16TextWhoseCodeUnitsHoldStructuralBytesKeepsItsText() {
        // These four hold the byte of a quote, a backslash, a bracket and a brace.
        val name = "\u2022\u5C71\u5B50\u7B11"
        val text = passJsonText { put("logoText", name) }
        for (bytes in listOf(text.utf16LeWithBom(), text.utf16BeWithBom())) {
            assertThat(decode(bytes).asOk().pass.logoText).isEqualTo(name)
        }
    }

    @Test
    fun depthLimitHoldsInEveryEncodingBehindAQuoteByteInsideACodeUnit() {
        // U+2022 is 22 20 in UTF-16LE. A scan of the raw bytes reads a quote there and takes the nesting for a string.
        val depth = ParserConfig.DEFAULT_MAX_JSON_DEPTH + 1
        val nested = "[".repeat(depth) + "]".repeat(depth)
        val text = passJsonText { put("logoText", "\u2022") }.dropLast(1) + ",\"deep\":$nested}"
        val encodings =
            mapOf(
                "UTF-16LE" to text.utf16LeWithBom(),
                "UTF-16BE" to text.utf16BeWithBom(),
                "UTF-32LE" to text.utf32LeWithBom(),
                "UTF-32BE" to text.utf32BeWithBom(),
                "UTF-16LE, no BOM" to text.toByteArray(Charsets.UTF_16LE),
            )
        for ((name, bytes) in encodings) {
            val failure = (decode(bytes) as PassJsonDecodeResult.Failed).failure
            assertWithMessage(name).that(failure).isEqualTo(PassJsonFailure.JsonDepthExceeded)
        }
    }

    @Test
    fun stringLimitCountsUtf8BytesWhateverTheEncoding() {
        val cfg = ParserConfig(maxJsonStringBytes = 24)
        // Twenty ASCII letters: 40 bytes as UTF-16, 20 as UTF-8.
        decode(passJsonText { put("logoText", "x".repeat(20)) }.utf16LeWithBom(), cfg).asOk()
        // Ten CJK letters: 20 bytes as UTF-16, 30 as UTF-8.
        val over = passJsonText { put("logoText", "\u5C71".repeat(10)) }.utf16LeWithBom()
        assertFailedWith(decode(over, cfg), PassJsonFailure.JsonStringTooLong)
    }

    @Test
    fun depthLimitStillFiresBehindAUtf8Bom() {
        val depth = ParserConfig.DEFAULT_MAX_JSON_DEPTH + 1
        val nested = "[".repeat(depth) + "]".repeat(depth)
        assertFailedWith(decode(nested.utf8WithBom()), PassJsonFailure.JsonDepthExceeded)
    }

    @Test
    fun malformedUtf8IsInvalidJson() {
        // 0xC3 0x28 is not UTF-8. The file fails; no byte is read as U+FFFD.
        val text = passJsonText()
        val at = text.indexOf("Example Air")
        val notUtf8 = byteArrayOf(0xC3.toByte(), 0x28)
        val bytes = text.substring(0, at).toByteArray() + notUtf8 + text.substring(at).toByteArray()
        assertFailedWith(decode(bytes), PassJsonFailure.InvalidJson)
    }

    @Test
    fun truncatedUtf16IsInvalidJson() {
        val bytes = passJsonText().utf16LeWithBom().dropLast(1).toByteArray()
        assertFailedWith(decode(bytes), PassJsonFailure.InvalidJson)
    }

    private fun decode(
        bytes: ByteArray,
        config: ParserConfig = ParserConfig(),
    ): PassJsonDecodeResult = decodePassJson(mapOf("pass.json" to bytes), config)

    private fun passJsonText(extra: JsonObjectBuilder.() -> Unit = {}): String =
        Json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("formatVersion", 1)
                put("serialNumber", "S1")
                put("description", "D1")
                put("organizationName", "Example Air")
                put("eventTicket", buildJsonObject {})
                extra()
            },
        )

    private fun PassJsonDecodeResult.asOk(): PassJsonDecodeResult.Ok {
        assertThat(this).isInstanceOf(PassJsonDecodeResult.Ok::class.java)
        return this as PassJsonDecodeResult.Ok
    }

    private fun assertFailedWith(
        actual: PassJsonDecodeResult,
        expected: PassJsonFailure,
    ) {
        assertThat(actual).isInstanceOf(PassJsonDecodeResult.Failed::class.java)
        assertThat((actual as PassJsonDecodeResult.Failed).failure).isEqualTo(expected)
    }
}

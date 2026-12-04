package `is`.walt.passes.core

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.internal.SyntheticPkpass
import `is`.walt.passes.core.internal.cmsDetachedSignature
import `is`.walt.passes.core.internal.newEcKeyPair
import `is`.walt.passes.core.internal.newRsaKeyPair
import `is`.walt.passes.core.internal.selfSignedCertificate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test
import java.io.InputStream

/**
 * What one pass may keep after parse: text caps on everything [Pass] holds, `.strings` entry
 * and size caps, a certificate cap, the barcode charset allowlist, and the never-throw boundary.
 */
class PassContentBoundsTest {
    private val parser = PassParser.create()

    @Test
    fun namesAtTheCapParse() {
        val name = "n".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS)
        val text =
            PassText(serial = name, organization = name, description = name, label = name, key = name, logoText = name)
        val pass = parseOk(text.json())
        assertThat(pass.serialNumber).isEqualTo(name)
        assertThat(pass.logoText).isEqualTo(name)
        assertThat(pass.backFields.single().label).isEqualTo(name)
    }

    @Test
    fun everyNameOverTheCapFailsThePass() {
        val long = "n".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS + 1)
        val shapes =
            listOf(
                PassText(serial = long).json(),
                PassText(organization = long).json(),
                PassText(description = long).json(),
                PassText(key = long).json(),
                PassText(label = long).json(),
                PassText(altText = long).json(),
                PassText(logoText = long).json(),
            )
        for (json in shapes) assertThat(parse(json)).isEqualTo(limit(ResourceLimit.NameLength))
    }

    @Test
    fun frontFieldsAreCappedLikeBackFields() {
        val long = "n".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS + 1)
        for (row in listOf("headerFields", "primaryFields", "secondaryFields", "auxiliaryFields")) {
            val json = PassText(label = long).json().replace("backFields", row)
            assertThat(parse(json)).isEqualTo(limit(ResourceLimit.NameLength))
        }
    }

    @Test
    fun aLocaleTagOverTheNameCapFailsThePass() {
        val atCap = "t".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS)
        val ok = parseWithStrings(mapOf(atCap to "k = v;")) as ParseResult.Success
        assertThat(ok.pass.locales.keys).containsExactly(PassLocale(atCap))

        val over = "t".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS + 1)
        assertThat(parseWithStrings(mapOf(over to ""))).isEqualTo(limit(ResourceLimit.NameLength))
    }

    @Test
    fun aLocaleTagOnAnImageIsCappedLikeOneOnStrings() {
        val png = SyntheticPkpass.fakePng()
        val json = SyntheticPkpass.minimalPassJson("generic")
        val atCap = "t".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS)
        val ok = parser.parse(PassSource.Bytes(SyntheticPkpass.unsigned(json, mapOf("$atCap.lproj/logo.png" to png))))
        assertThat((ok as ParseResult.Success).pass.localizedImages.keys).containsExactly(PassLocale(atCap))

        val over = SyntheticPkpass.unsigned(json, mapOf("t$atCap.lproj/logo.png" to png))
        assertThat(parser.parse(PassSource.Bytes(over))).isEqualTo(limit(ResourceLimit.NameLength))
    }

    @Test
    fun aPassAtEveryCapEncodesAndParsesBackUnchanged() {
        val name = "n".repeat(ParserConfig.DEFAULT_MAX_NAME_CHARS)
        val value = "v".repeat(ParserConfig.DEFAULT_MAX_VALUE_CHARS)
        val perEntry = ParserConfig.DEFAULT_MAX_STRINGS_CHARS / ParserConfig.DEFAULT_MAX_STRINGS_ENTRIES
        val strings =
            (0 until ParserConfig.DEFAULT_MAX_STRINGS_ENTRIES).joinToString("\n") {
                "\"k%04d\" = \"%s\";".format(it, "x".repeat(perEntry - 5))
            }
        val text =
            PassText(serial = name, label = name, altText = name, value = value, message = value, logoText = name)
        val entries =
            mapOf(
                "$name.lproj/pass.strings" to strings.toByteArray(),
                "$name.lproj/logo.png" to SyntheticPkpass.fakePng(),
            )
        val archive = SyntheticPkpass.unsigned(text.json(), entries)
        val pass = (parser.parse(PassSource.Bytes(archive)) as ParseResult.Success).pass

        val encoded = (PassEncoder.encode(pass) as PassEncodeResult.Success).bytes
        val reparsed = parser.parse(PassSource.Bytes(encoded)) as ParseResult.Success
        assertThat(reparsed.pass).isEqualTo(pass)
    }

    @Test
    fun valuesAtTheCapParse() {
        val value = "v".repeat(ParserConfig.DEFAULT_MAX_VALUE_CHARS)
        val pass = parseOk(PassText(value = value, message = value).json())
        assertThat(pass.backFields.single().value).isEqualTo(value)
        assertThat(pass.barcode?.message).isEqualTo(value)
    }

    @Test
    fun aFieldValueOrBarcodeMessageOverTheCapFailsThePass() {
        val long = "v".repeat(ParserConfig.DEFAULT_MAX_VALUE_CHARS + 1)
        assertThat(parse(PassText(value = long).json())).isEqualTo(limit(ResourceLimit.ValueLength))
        assertThat(parse(PassText(message = long).json())).isEqualTo(limit(ResourceLimit.ValueLength))
    }

    @Test
    fun aNumericFieldValueIsCappedLikeAString() {
        // A number literal is no JSON string token, so only the value cap bounds it.
        val digits = "9".repeat(ParserConfig.DEFAULT_MAX_VALUE_CHARS + 1)
        val json = PassText().json().replace("\"value\":\"v\"", "\"value\":$digits")
        assertThat(parse(json)).isEqualTo(limit(ResourceLimit.ValueLength))
    }

    @Test
    fun aStringsKeyOrValueOverTheCapFailsThePass() {
        val long = "x".repeat(ParserConfig.DEFAULT_MAX_VALUE_CHARS + 1)
        assertThat(parseWithStrings(mapOf("en" to "\"$long\" = \"v\";"))).isEqualTo(limit(ResourceLimit.ValueLength))
        assertThat(parseWithStrings(mapOf("en" to "\"k\" = \"$long\";"))).isEqualTo(limit(ResourceLimit.ValueLength))
        assertThat(parseWithStrings(mapOf("en" to "$long;"))).isEqualTo(limit(ResourceLimit.ValueLength))
    }

    @Test
    fun stringsEntriesAtTheCapParseAndOneMoreFailsThePass() {
        val atCap = entries(ParserConfig.DEFAULT_MAX_STRINGS_ENTRIES)
        val ok = parseWithStrings(mapOf("en" to atCap)) as ParseResult.Success
        assertThat(ok.pass.locales.getValue(PassLocale("en")).entries).hasSize(ParserConfig.DEFAULT_MAX_STRINGS_ENTRIES)

        val over = entries(ParserConfig.DEFAULT_MAX_STRINGS_ENTRIES + 1)
        assertThat(parseWithStrings(mapOf("en" to over))).isEqualTo(limit(ResourceLimit.StringsEntryCount))
    }

    @Test
    fun duplicateStringsKeysDoNotCountAsEntries() {
        val repeated = "k = v;\n".repeat(ParserConfig.DEFAULT_MAX_STRINGS_ENTRIES * 2)
        val ok = parseWithStrings(mapOf("en" to repeated)) as ParseResult.Success
        assertThat(ok.pass.locales.getValue(PassLocale("en")).entries).hasSize(1)
    }

    @Test
    fun stringsTextIsBudgetedAcrossEveryLocale() {
        // Keys and values count; each locale alone is under the budget, together they are over it.
        val config = ParserConfig(maxStringsChars = 10)
        val strings = mapOf("de" to "\"ab\" = \"cd\";", "en" to "\"ef\" = \"gh\";", "fr" to "\"ij\" = \"kl\";")
        val result = PassParser.create(config).parse(PassSource.Bytes(archiveWithStrings(strings)))
        assertThat(result).isEqualTo(limit(ResourceLimit.StringsSize))

        val atBudget = mapOf("de" to "\"ab\" = \"cd\";", "en" to "\"e\" = \"fghij\";")
        assertThat(PassParser.create(config).parse(PassSource.Bytes(archiveWithStrings(atBudget))))
            .isInstanceOf(ParseResult.Success::class.java)
    }

    @Test
    fun controlCharacterStringsThatWouldStoreAsHundredsOfMegabytesAreRefused() {
        // Seven such files fit a 30 KB archive and would store as 166 MB of JSON.
        val value = "\u0001".repeat(1_040_000)
        val file = (1..4).joinToString("\n") { "\"k$it\" = \"$value\";" }
        val result = parseWithStrings((1..7).associate { "l$it" to file })
        assertThat(result).isEqualTo(limit(ResourceLimit.ValueLength))
    }

    @Test
    fun aStringsFileFloodedWithShortKeysIsRefused() {
        // About 706,000 entries per file; seven such files would retain 452 MB.
        val sb = StringBuilder()
        var i = 0
        while (sb.length < 4_000_000) sb.append(Integer.toString(i++, 36)).append(";\n")
        val result = parseWithStrings((1..7).associate { "l$it" to sb.toString() })
        assertThat(result).isEqualTo(limit(ResourceLimit.StringsEntryCount))
    }

    @Test
    fun certificatesAtTheCapVerifyAndOneMoreFailsThePass() {
        val atCap = parse(PassText().json(), signatureCertificates = ParserConfig.DEFAULT_MAX_CERTIFICATES)
        assertThat((atCap as ParseResult.Success).signatureStatus).isEqualTo(SignatureStatus.CertChainIncomplete)

        val over = parse(PassText().json(), signatureCertificates = ParserConfig.DEFAULT_MAX_CERTIFICATES + 1)
        assertThat(over).isEqualTo(limit(ResourceLimit.CertificateCount))
    }

    @Test
    fun theFourAllowlistedBarcodeEncodingsAreKeptByNameOrAliasInAnyCase() {
        val names = listOf("iso-8859-1", "ISO-8859-1", "latin1", "utf-8", "UTF8", "us-ascii", "ASCII", "UTF-16")
        for (encoding in names) {
            assertThat(parseOk(PassText(encoding = encoding).json()).barcode?.messageEncoding).isEqualTo(encoding)
        }
    }

    @Test
    fun aBarcodeWithAnyOtherEncodingIsDropped() {
        for (encoding in listOf("Shift_JIS", "GB18030", "windows-1252", "x-IBM930", "", "utf-8 ")) {
            assertThat(parseOk(PassText(encoding = encoding).json()).barcode).isNull()
        }
    }

    @Test
    fun aDroppedBarcodeFallsBackToTheNextAllowlistedOne() {
        val json =
            buildJsonObject {
                put("formatVersion", 1)
                put("serialNumber", "S-1")
                put("organizationName", "Org")
                put("description", "Desc")
                val barcodes = listOf(barcodeJson("first", "Shift_JIS"), barcodeJson("second", "iso-8859-1"))
                put("barcodes", JsonArray(barcodes))
                put("generic", JsonObject(emptyMap()))
            }.toString()
        assertThat(parseOk(json).barcode?.message).isEqualTo("second")
    }

    @Test
    fun barcodeMessageEncodingNamesOnlyTheAllowlist() {
        assertThat(BarcodeMessageEncoding.of("ISO-8859-1")).isEqualTo(BarcodeMessageEncoding.Iso88591)
        assertThat(BarcodeMessageEncoding.of("utf-8")).isEqualTo(BarcodeMessageEncoding.Utf8)
        assertThat(BarcodeMessageEncoding.of("US-ASCII")).isEqualTo(BarcodeMessageEncoding.UsAscii)
        assertThat(BarcodeMessageEncoding.of("utf-16")).isEqualTo(BarcodeMessageEncoding.Utf16)
        assertThat(BarcodeMessageEncoding.of("Shift_JIS")).isNull()
        assertThat(BarcodeMessageEncoding.of("UTF-32")).isNull()
        assertThat(BarcodeMessageEncoding.of("Latin1")).isEqualTo(BarcodeMessageEncoding.Iso88591)
    }

    @Test
    fun anErrorRaisedWhileParsingEndsInMalformedNotAThrow() {
        val recorder = RecordingTelemetryGuard()
        val source = PassSource.Stream(ThrowingStream(OutOfMemoryError("synthetic")))
        val result = PassParser.create(ParserConfig(telemetryGuard = recorder)).parse(source)
        assertThat(result).isEqualTo(ParseResult.Malformed(MalformedReason.InvalidPassJson))
        assertThat(recorder.failures.map { it.reason }).containsExactly(ParseFailureReason.InvalidPassJson)
    }

    private fun parse(
        passJson: String,
        signatureCertificates: Int = 0,
    ): ParseResult {
        val archive =
            if (signatureCertificates == 0) {
                SyntheticPkpass.unsigned(passJson)
            } else {
                SyntheticPkpass.signedBy(passJson) { signatureWithCertificates(it, signatureCertificates) }
            }
        return parser.parse(PassSource.Bytes(archive))
    }

    private fun parseOk(passJson: String): Pass = (parse(passJson) as ParseResult.Success).pass

    private fun parseWithStrings(strings: Map<String, String>): ParseResult {
        return parser.parse(PassSource.Bytes(archiveWithStrings(strings)))
    }

    private fun archiveWithStrings(strings: Map<String, String>): ByteArray =
        SyntheticPkpass.unsigned(
            SyntheticPkpass.minimalPassJson("generic"),
            strings.entries.associate { (tag, body) -> "$tag.lproj/pass.strings" to body.toByteArray(Charsets.UTF_8) },
        )

    /** The leaf plus `count - 1` same-name certificates, the shape a stuffed signature takes. */
    private fun signatureWithCertificates(
        manifest: ByteArray,
        count: Int,
    ): ByteArray {
        val leafKeys = newRsaKeyPair()
        val leaf = selfSignedCertificate(leafKeys, "CN=Stuffed")
        val extra = List(count - 1) { selfSignedCertificate(newEcKeyPair(), "CN=Stuffed") }
        return cmsDetachedSignature(manifest, leaf, leafKeys.private, listOf(leaf) + extra)
    }

    private fun entries(count: Int): String = (0 until count).joinToString("\n") { "k$it = v;" }

    private fun limit(limit: ResourceLimit): ParseResult {
        return ParseResult.Malformed(MalformedReason.ResourceLimitExceeded(limit))
    }

    private fun barcodeJson(
        message: String,
        encoding: String,
    ): JsonObject =
        buildJsonObject {
            put("format", "PKBarcodeFormatQR")
            put("message", message)
            put("messageEncoding", encoding)
        }

    /** The strings of a one-field, one-barcode pass; each defaults to something short. */
    private data class PassText(
        val serial: String = "S-1",
        val organization: String = "Org",
        val description: String = "Desc",
        val key: String = "k",
        val label: String = "Label",
        val value: String = "v",
        val message: String = "M",
        val encoding: String = "iso-8859-1",
        val altText: String = "Alt",
        val logoText: String? = null,
    ) {
        fun json(): String =
            buildJsonObject {
                put("formatVersion", 1)
                put("serialNumber", serial)
                put("organizationName", organization)
                put("description", description)
                logoText?.let { put("logoText", it) }
                put(
                    "barcode",
                    buildJsonObject {
                        put("format", "PKBarcodeFormatQR")
                        put("message", message)
                        put("messageEncoding", encoding)
                        put("altText", altText)
                    },
                )
                val field =
                    buildJsonObject {
                        put("key", key)
                        put("label", label)
                        put("value", value)
                    }
                put("generic", JsonObject(mapOf("backFields" to buildJsonArray { add(field) })))
            }.toString()
    }

    private class ThrowingStream(private val error: Throwable) : InputStream() {
        override fun read(): Int = throw error

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int = throw error
    }

    private class RecordingTelemetryGuard : TelemetryGuard {
        val failures: MutableList<ParseFailedEvent> = mutableListOf()

        override fun onParseStarted() = Unit

        override fun onParseSucceeded(event: ParseSucceededEvent) = Unit

        override fun onParseFailed(event: ParseFailedEvent) {
            failures += event
        }
    }
}

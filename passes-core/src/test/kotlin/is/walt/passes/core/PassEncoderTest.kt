package `is`.walt.passes.core

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.internal.ALIGNMENT_NAME_BY_VALUE
import `is`.walt.passes.core.internal.BASENAME_BY_ROLE
import `is`.walt.passes.core.internal.DATE_STYLE_NAME_BY_VALUE
import `is`.walt.passes.core.internal.FORMAT_NAME_BY_VALUE
import `is`.walt.passes.core.internal.NUMBER_STYLE_NAME_BY_VALUE
import `is`.walt.passes.core.internal.STYLE_KEY_BY_TYPE
import `is`.walt.passes.core.internal.SyntheticPkpass
import `is`.walt.passes.core.internal.TRANSIT_NAME_BY_VALUE
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.TimeZone
import java.util.zip.ZipInputStream

/**
 * Behavior tests for [PassEncoder]. The contract under test is "Walt's own parser accepts
 * the output and reads back the same [Pass]": every fixture goes parse -> encode -> parse
 * through the public entrypoints, so the encoder is pinned to the reader, not to Apple's
 * format document.
 */
class PassEncoderTest {
    @Test
    fun roundTripPreservesEveryModelFieldTheKernelKeeps() {
        val original = parse(richArchive())
        assertThat(original.pass.barcode?.altText).isEqualTo("ALT 42")
        assertThat(original.pass.images).hasSize(3)
        assertThat(original.pass.locales).hasSize(2)
        assertThat(original.pass.logoText).isEqualTo("Walt Rail")
        assertThat(original.pass.transitType).isEqualTo(TransitType.Train)
        assertThat(original.pass.frontFields.auxiliary.map { it.valueStyle })
            .containsExactly(
                FieldValueStyle.None,
                FieldValueStyle(currencyCode = "NOK"),
                FieldValueStyle(numberStyle = NumberStyle.Percent),
            ).inOrder()
        assertThat(original.pass.backFields.last().valueStyle)
            .isEqualTo(
                FieldValueStyle(
                    dateStyle = DateStyle.Medium,
                    timeStyle = DateStyle.Short,
                    isRelative = true,
                    ignoresTimeZone = true,
                ),
            )
        assertThat(original.pass.localizedImages.mapValues { it.value.keys })
            .containsExactly(
                PassLocale("de"),
                setOf(ImageRole.Thumbnail),
                PassLocale("en"),
                setOf(ImageRole.Thumbnail, ImageRole.ThumbnailRetina),
            )

        val reparsed = parse(encode(original.pass))

        assertThat(reparsed.pass).isEqualTo(original.pass)
        assertThat(reparsed.signatureStatus).isEqualTo(SignatureStatus.Unsigned)
    }

    @Test
    fun roundTripHoldsForEveryPassStyle() {
        for (type in PassType.entries) {
            val style = STYLE_KEY_BY_TYPE.getValue(type)
            val original = parse(SyntheticPkpass.unsigned(SyntheticPkpass.minimalPassJson(style))).pass
            assertThat(original.type).isEqualTo(type)
            assertThat(parse(encode(original)).pass).isEqualTo(original)
        }
    }

    /** Drift detector: every enum value the writer may meet has a name in the inverted reader table. */
    @Test
    fun invertedNameTablesCoverEveryEnumValue() {
        assertThat(BASENAME_BY_ROLE.keys).containsExactlyElementsIn(ImageRole.entries)
        assertThat(STYLE_KEY_BY_TYPE.keys).containsExactlyElementsIn(PassType.entries)
        assertThat(FORMAT_NAME_BY_VALUE.keys).containsExactlyElementsIn(BarcodeFormat.entries)
        assertThat(ALIGNMENT_NAME_BY_VALUE.keys).containsExactlyElementsIn(TextAlignment.entries)
        assertThat(TRANSIT_NAME_BY_VALUE.keys).containsExactlyElementsIn(TransitType.entries)
        assertThat(DATE_STYLE_NAME_BY_VALUE.keys).containsExactlyElementsIn(DateStyle.entries)
        assertThat(NUMBER_STYLE_NAME_BY_VALUE.keys).containsExactlyElementsIn(NumberStyle.entries)
    }

    @Test
    fun aFieldWithNoStyleWritesNoFormattingKey() {
        val passJson = passJsonOf(encode(parse(richArchive()).pass))
        val aux = (passJson["boardingPass"] as JsonObject)["auxiliaryFields"] as JsonArray
        assertThat((aux[0] as JsonObject).keys).containsExactly("key", "label", "value", "textAlignment")
    }

    /** The encoder writes a currency code only as the parser keeps one, so a re-parse reads back the same style. */
    @Test
    fun aCurrencyCodeIsWrittenInUpperCaseAndOneOfAnotherShapeIsNotWritten() {
        val base = parse(SyntheticPkpass.unsigned(SyntheticPkpass.minimalPassJson("generic"))).pass

        fun writtenCode(code: String): JsonElement? {
            val field = PassField("k", null, "1", valueStyle = FieldValueStyle(currencyCode = code))
            val passJson = passJsonOf(encode(base.copy(backFields = listOf(field))))
            val back = (passJson["generic"] as JsonObject)["backFields"] as JsonArray
            return (back.single() as JsonObject)["currencyCode"]
        }
        assertThat(writtenCode("usd")).isEqualTo(JsonPrimitive("USD"))
        val many =
            listOf("AAA", "BBB", "CCC", "DDD", "EEE").map { code ->
                PassField(code, null, "1", valueStyle = FieldValueStyle(currencyCode = code))
            }
        val passJson = passJsonOf(encode(base.copy(backFields = many)))
        val back = (passJson["generic"] as JsonObject)["backFields"] as JsonArray
        val written = back.map { (it as JsonObject)["currencyCode"] }
        val expected = listOf("AAA", "BBB", "CCC", "DDD").map(::JsonPrimitive) + null
        assertThat(written).isEqualTo(expected)
        assertThat(writtenCode("DOLLAR")).isNull()
        assertThat(writtenCode("\u0131QD")).isNull()
    }

    @Test
    fun logoTextIsWrittenAtTheRootAndTransitTypeInsideTheBoardingPassNode() {
        val passJson = passJsonOf(encode(parse(richArchive()).pass))
        assertThat(passJson["logoText"]).isEqualTo(JsonPrimitive("Walt Rail"))
        assertThat(passJson).doesNotContainKey("transitType")
        val boardingPass = passJson["boardingPass"] as JsonObject
        assertThat(boardingPass["transitType"]).isEqualTo(JsonPrimitive("PKTransitTypeTrain"))
    }

    /** The parser reads a transit type on a boarding pass only, so no other style is given one. */
    @Test
    fun transitTypeIsNotWrittenOffABoardingPass() {
        val generic = parse(SyntheticPkpass.unsigned(SyntheticPkpass.minimalPassJson("generic"))).pass
        val passJson = passJsonOf(encode(generic.copy(transitType = TransitType.Air)))
        assertThat(passJson["generic"] as JsonObject).doesNotContainKey("transitType")
    }

    /**
     * The first local file header must carry no extra field: an extended timestamp
     * (0x5455) would embed UTC seconds and make the bytes zone-dependent on API 28-33.
     */
    @Test
    fun localHeadersCarryNoExtraFieldAndAFixedDosTimestamp() {
        val bytes = encode(parse(richArchive()).pass)
        assertThat(bytes.copyOfRange(0, 4)).isEqualTo(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
        val dosTime = bytes.u16(LOCAL_HEADER_TIME_OFFSET)
        val dosDate = bytes.u16(LOCAL_HEADER_DATE_OFFSET)
        val extraLength = bytes.u16(LOCAL_HEADER_EXTRA_LENGTH_OFFSET)
        assertThat(dosTime).isEqualTo(DOS_TIME_NOON)
        assertThat(dosDate).isEqualTo(DOS_DATE_1980_01_02)
        assertThat(extraLength).isEqualTo(0)
    }

    @Test
    fun outputCarriesNoSignatureAndStrictModeRefusesIt() {
        val bytes = encode(parse(richArchive()).pass)
        assertThat(entryNames(bytes)).doesNotContain("signature")
        val strict = PassParser.create(ParserConfig.Strict).parse(PassSource.Bytes(bytes))
        assertThat(strict).isEqualTo(ParseResult.Tampered(TamperReason.SignatureCryptoFailure))
    }

    /** Pins that the parser needs neither identifier, so their absence from the output is not a defect. */
    @Test
    fun outputOmitsIssuerIdentifiersAndTheParserDoesNotRequireThem() {
        val bytes = encode(parse(richArchive()).pass)
        val passJson = passJsonOf(bytes)
        assertThat(passJson.keys).containsNoneOf("passTypeIdentifier", "teamIdentifier", "authenticationToken")
        assertThat(passJson.keys).containsAtLeast("barcode", "barcodes")
        assertThat(parse(bytes).pass.serialNumber).isEqualTo("SN-42")
    }

    @Test
    fun entryOrderIsFixed() {
        val names = entryNames(encode(parse(richArchive()).pass))
        assertThat(names)
            .containsExactly(
                "pass.json",
                "manifest.json",
                "logo.png",
                "icon@2x.png",
                "strip.png",
                "de.lproj/pass.strings",
                "en.lproj/pass.strings",
                "de.lproj/thumbnail.png",
                "en.lproj/thumbnail.png",
                "en.lproj/thumbnail@2x.png",
            ).inOrder()
    }

    @Test
    fun encodeIsByteIdenticalForEqualPassesRegardlessOfMapOrderOrTimeZone() {
        val pass = parse(richArchive()).pass
        val reordered =
            pass.copy(
                images = pass.images.entries.reversed().associate { it.key to it.value },
                locales = pass.locales.entries.reversed().associate { it.key to it.value },
                localizedImages =
                    pass.localizedImages.entries.reversed().associate { (locale, images) ->
                        locale to images.entries.reversed().associate { it.key to it.value }
                    },
            )
        assertThat(reordered).isEqualTo(pass)
        val first = encode(pass)
        assertThat(encode(reordered)).isEqualTo(first)

        val saved = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT+12"))
            val west = encode(pass)
            TimeZone.setDefault(TimeZone.getTimeZone("Etc/GMT-14"))
            val east = encode(pass)
            assertThat(west).isEqualTo(first)
            assertThat(east).isEqualTo(first)
        } finally {
            TimeZone.setDefault(saved)
        }
    }

    @Test
    fun stringsEscapesRoundTrip() {
        val strings =
            LocalizedStrings(
                mapOf(
                    "quote \"q\"" to "back\\slash",
                    "multi" to "line one\nline two\r\ttabbed",
                    "emoji" to "Fahrt 🚀 los",
                    "empty" to "",
                ),
            )
        val pass = parse(richArchive()).pass.copy(locales = mapOf(PassLocale("zh-Hant") to strings))
        assertThat(parse(encode(pass)).pass.locales).containsExactly(PassLocale("zh-Hant"), strings)
    }

    @Test
    fun controlCharactersRoundTripAndNeverWriteANulByte() {
        // A raw NUL could make the reader's BOM-less UTF-16 sniff misread the file.
        val strings = LocalizedStrings(mapOf("\u0000k" to "a\u0000\u0007b", "\u0001" to "\u001F"))
        val pass = parse(richArchive()).pass.copy(locales = mapOf(PassLocale("en") to strings))
        val bytes = encode(pass)
        assertThat(entryBytes(bytes, "en.lproj/pass.strings").contains(0.toByte())).isFalse()
        assertThat(parse(bytes).pass.locales).containsExactly(PassLocale("en"), strings)
    }

    @Test
    fun invalidLocaleTagIsRefusedNotWritten() {
        val pass = parse(richArchive()).pass
        for (tag in listOf("", "en/US", "en\\US", "C:", "en\uD83D")) {
            val result = PassEncoder.encode(pass.copy(locales = mapOf(PassLocale(tag) to LocalizedStrings.Empty)))
            assertThat(result).isEqualTo(PassEncodeResult.InvalidLocaleTag)
            // A tag on localized images becomes an entry name the same way.
            val withImage = pass.copy(localizedImages = mapOf(PassLocale(tag) to pass.images))
            assertThat(PassEncoder.encode(withImage)).isEqualTo(PassEncodeResult.InvalidLocaleTag)
        }
    }

    @Test
    fun aLocaleHoldingNoImagesIsNeitherWrittenNorCounted() {
        val pass = parse(richArchive()).pass
        val empty = pass.localizedImages + mapOf(PassLocale("fr") to emptyMap(), PassLocale("") to emptyMap())
        val bytes = PassEncoder.encode(pass.copy(localizedImages = empty), ParserConfig(maxLocaleCount = 2))
        assertThat(bytes).isInstanceOf(PassEncodeResult.Success::class.java)
        assertThat(entryNames((bytes as PassEncodeResult.Success).bytes).filter { it.startsWith("fr") }).isEmpty()
    }

    @Test
    fun aLocalizedImageThatIsNotAPngIsWrittenAndLeftOutAgainOnParse() {
        val pass = parse(richArchive()).pass
        val notPng = mapOf(PassLocale("fr") to mapOf(ImageRole.Logo to ImageBytes(byteArrayOf(1, 2, 3))))
        val bytes = encode(pass.copy(localizedImages = notPng))
        assertThat(entryNames(bytes)).contains("fr.lproj/logo.png")
        assertThat(parse(bytes).pass.localizedImages).isEmpty()
    }

    @Test
    fun everyParserLimitIsHonouredBeforeBytesAreReturned() {
        val pass = parse(richArchive()).pass
        val giant = SyntheticPkpass.fakePng(widthDeclared = 4_097, heightDeclared = 4_096)
        val tiny = SyntheticPkpass.fakePng()
        val shortStrings = ParserConfig(maxJsonStringBytes = 32)
        val twoLocales = ParserConfig(maxLocaleCount = 2)
        assertThat(PassEncoder.encode(pass, twoLocales)).isInstanceOf(PassEncodeResult.Success::class.java)
        val cases =
            listOf(
                ResourceLimit.ArchiveSize to (pass to ParserConfig(maxArchiveBytes = 64)),
                ResourceLimit.EntryCount to (pass to ParserConfig(maxEntries = 9)),
                ResourceLimit.EntrySize to (pass to ParserConfig(maxEntryBytes = 32)),
                ResourceLimit.JsonDepth to (pass to ParserConfig(maxJsonDepth = 2)),
                ResourceLimit.JsonStringSize to (pass.copy(description = "x".repeat(33)) to shortStrings),
                ResourceLimit.JsonStringSize to (withStringsValue(pass, "y".repeat(33)) to shortStrings),
                ResourceLimit.ImagePixelCount to (withImage(pass, giant) to ParserConfig()),
                ResourceLimit.ImagePixelCount to (withLocalizedImage(pass, giant) to ParserConfig()),
                ResourceLimit.LocaleCount to (pass to ParserConfig(maxLocaleCount = 1)),
                // `de` and `en` hold strings; a third locale holding only an image counts too.
                ResourceLimit.LocaleCount to (withLocalizedImage(pass, tiny, tag = "fr") to twoLocales),
                ResourceLimit.InflatedSize to (pass to ParserConfig(maxInflatedBytes = 64)),
                ResourceLimit.NameLength to (pass.copy(organizationName = "x".repeat(257)) to ParserConfig()),
                ResourceLimit.NameLength to (pass.copy(logoText = "x".repeat(257)) to ParserConfig()),
                ResourceLimit.NameLength to (withStringsValue(pass, "y", tag = "t".repeat(257)) to ParserConfig()),
                ResourceLimit.NameLength to (withLocalizedImage(pass, tiny, tag = "t".repeat(257)) to ParserConfig()),
                ResourceLimit.ValueLength to (withBackValue(pass, "v".repeat(8 * 1024 + 1)) to ParserConfig()),
                ResourceLimit.ValueLength to (withStringsValue(pass, "y".repeat(8 * 1024 + 1)) to ParserConfig()),
                ResourceLimit.StringsEntryCount to (withStringsValue(pass, "y") to ParserConfig(maxStringsEntries = 0)),
                ResourceLimit.StringsSize to
                    (withStringsValue(pass, "y".repeat(10)) to ParserConfig(maxStringsChars = 10)),
            )
        for ((limit, input) in cases) {
            val (candidate, config) = input
            assertThat(PassEncoder.encode(candidate, config)).isEqualTo(PassEncodeResult.LimitExceeded(limit))
        }
        // No signature is written, so the certificate cap cannot trip here.
        assertThat(ResourceLimit.entries - ResourceLimit.CertificateCount)
            .containsExactlyElementsIn(cases.map { it.first }.toSet())
    }

    @Test
    fun outputAtTheDefaultConfigIsAcceptedAtTheSameConfig() {
        val pass = parse(richArchive()).pass
        val config = ParserConfig(maxEntries = 10, maxLocaleCount = 2)
        val bytes = (PassEncoder.encode(pass, config) as PassEncodeResult.Success).bytes
        val result = PassParser.create(config).parse(PassSource.Bytes(bytes))
        assertThat(result).isInstanceOf(ParseResult.Success::class.java)
    }

    private fun withBackValue(
        pass: Pass,
        value: String,
    ): Pass = pass.copy(backFields = listOf(PassField(key = "k", label = null, value = value)))

    private fun withStringsValue(
        pass: Pass,
        value: String,
        tag: String = "en",
    ): Pass = pass.copy(locales = mapOf(PassLocale(tag) to LocalizedStrings(mapOf("k" to value))))

    private fun withImage(
        pass: Pass,
        png: ByteArray,
    ): Pass = pass.copy(images = mapOf(ImageRole.Background to ImageBytes(png)))

    private fun withLocalizedImage(
        pass: Pass,
        png: ByteArray,
        tag: String = "en",
    ): Pass = pass.copy(localizedImages = mapOf(PassLocale(tag) to mapOf(ImageRole.Background to ImageBytes(png))))

    private fun passJsonOf(zip: ByteArray): JsonObject =
        Json.parseToJsonElement(entryBytes(zip, "pass.json").decodeToString()) as JsonObject

    private fun encode(pass: Pass): ByteArray = (PassEncoder.encode(pass) as PassEncodeResult.Success).bytes

    private fun parse(bytes: ByteArray): ParseResult.Success {
        val result = PassParser.create().parse(PassSource.Bytes(bytes))
        assertThat(result).isInstanceOf(ParseResult.Success::class.java)
        return result as ParseResult.Success
    }

    private fun ByteArray.u16(offset: Int): Int {
        val low = this[offset].toInt() and 0xFF
        val high = this[offset + 1].toInt() and 0xFF
        return low or (high shl 8)
    }

    private fun entryNames(zip: ByteArray): List<String> =
        ZipInputStream(ByteArrayInputStream(zip)).use { zis ->
            generateSequence { zis.nextEntry }.map { it.name }.toList()
        }

    private fun entryBytes(
        zip: ByteArray,
        name: String,
    ): ByteArray =
        ZipInputStream(ByteArrayInputStream(zip)).use { zis ->
            generateSequence { zis.nextEntry }.first { it.name == name }
            zis.readBytes()
        }

    /**
     * Every field the model keeps, plus keys the parser drops (identifiers, token, a
     * second barcode) so the round trip proves they are neither needed nor resurrected.
     */
    private fun richArchive(): ByteArray {
        val passJson =
            """
            {
              "formatVersion": 1,
              "passTypeIdentifier": "pass.is.walt.test",
              "teamIdentifier": "TEAM123",
              "serialNumber": "SN-42",
              "description": "Round trip fixture",
              "organizationName": "Walt Test Rail",
              "logoText": "Walt Rail",
              "authenticationToken": "secret-token",
              "webServiceURL": "https://example.invalid/",
              "expirationDate": "2027-03-04T05:06:07.089+02:00",
              "voided": true,
              "foregroundColor": "rgb(255, 254, 253)",
              "backgroundColor": "#010203",
              "labelColor": "rgb(0,128,0)",
              "barcodes": [
                {"format": "PKBarcodeFormatAztec", "message": "AZ-42", "messageEncoding": "utf-8", "altText": "ALT 42"},
                {"format": "PKBarcodeFormatQR", "message": "ignored second", "messageEncoding": "iso-8859-1"}
              ],
              "boardingPass": {
                "transitType": "PKTransitTypeTrain",
                "headerFields": [{"key": "h", "label": "Header", "value": "H1", "textAlignment": "PKTextAlignmentRight"}],
                "primaryFields": [{"key": "from", "value": "OSL"}, {"key": "to", "label": "To", "value": "BGO"}],
                "secondaryFields": [{"key": "s", "label": "Seat \"12A\"", "value": "12A", "textAlignment": "PKTextAlignmentLeft"}],
                "auxiliaryFields": [
                  {"key": "a", "label": "Aux", "value": "42", "textAlignment": "PKTextAlignmentCenter"},
                  {"key": "fare", "value": 12.50, "currencyCode": "nok"},
                  {"key": "share", "value": 0.25, "numberStyle": "PKNumberStylePercent"}
                ],
                "backFields": [
                  {"key": "terms", "label": "Terms", "value": "Line one\nLine two"},
                  {"key": "departs", "value": "2027-03-04T05:06+02:00", "dateStyle": "PKDateStyleMedium",
                   "timeStyle": "PKDateStyleShort", "isRelative": true, "ignoresTimeZone": true}
                ]
              }
            }
            """.trimIndent()
        val extras =
            mapOf(
                "logo.png" to SyntheticPkpass.fakePng(2, 2),
                "icon@2x.png" to SyntheticPkpass.fakePng(4, 4),
                "strip.png" to SyntheticPkpass.fakePng(8, 2),
                "en.lproj/pass.strings" to "\"Header\" = \"Header\";\n\"To\" = \"To\";".toByteArray(),
                "de.lproj/pass.strings" to "\"Header\" = \"Kopf\";\n\"To\" = \"Nach\";".toByteArray(),
                "en.lproj/thumbnail@2x.png" to SyntheticPkpass.fakePng(6, 6),
                "en.lproj/thumbnail.png" to SyntheticPkpass.fakePng(3, 3),
                "de.lproj/thumbnail.png" to SyntheticPkpass.fakePng(3, 3),
            )
        return SyntheticPkpass.unsigned(passJson, extras)
    }
}

private const val LOCAL_HEADER_TIME_OFFSET = 10
private const val LOCAL_HEADER_DATE_OFFSET = 12
private const val LOCAL_HEADER_EXTRA_LENGTH_OFFSET = 28

/** DOS time bits: hour shl 11, minute shl 5, second / 2. */
private const val DOS_TIME_NOON = 12 shl 11

/** DOS date bits: (year - 1980) shl 9, month shl 5, day. */
private const val DOS_DATE_1980_01_02 = 1 shl 5 or 2

package `is`.walt.passes.core

import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.internal.SyntheticPkpass
import org.junit.Test

/** What the parser reads for a pass's face: `logoText`, `transitType`, event auxiliary fields and localized images. */
class PassParserFaceTest {
    @Test
    fun localizedImagesAreBoundByLocaleAndRole() {
        val png = SyntheticPkpass.fakePng(widthDeclared = 1, heightDeclared = 1)
        val zip =
            SyntheticPkpass.unsigned(
                passJson = SyntheticPkpass.minimalPassJson("generic"),
                extraEntries =
                    mapOf(
                        "icon.png" to png,
                        "en.lproj/logo.png" to png,
                        "en.lproj/Logo@2x.PNG" to png,
                        "zh-Hans.lproj/logo.png" to png,
                        // None of these is a pass image: unknown name, wrong depth, no locale, no `.lproj`.
                        "de.lproj/stranger.png" to png,
                        "nested/en.lproj/strip.png" to png,
                        "en.lproj/nested/strip.png" to png,
                        ".lproj/strip.png" to png,
                        "en/strip.png" to png,
                        "en.LPROJ/strip.png" to png,
                    ),
            )
        val pass = (PassParser.create().parse(PassSource.Bytes(zip)) as ParseResult.Success).pass

        assertThat(pass.images.keys).containsExactly(ImageRole.Icon)
        assertThat(pass.localizedImages.keys).containsExactly(PassLocale("en"), PassLocale("zh-Hans"))
        assertThat(pass.localizedImages[PassLocale("en")]?.keys)
            .containsExactly(ImageRole.Logo, ImageRole.LogoRetina)
        assertThat(pass.localizedImages[PassLocale("zh-Hans")]).containsExactly(ImageRole.Logo, ImageBytes(png))
    }

    @Test
    fun imageNamesFoldAsciiCaseOnly() {
        val png = SyntheticPkpass.fakePng(widthDeclared = 1, heightDeclared = 1)
        val zip =
            SyntheticPkpass.unsigned(
                passJson = SyntheticPkpass.minimalPassJson("generic"),
                extraEntries =
                    mapOf(
                        "STRIP.PNG" to png,
                        "en.lproj/Thumbnail@2X.png" to png,
                        // U+212A KELVIN SIGN lowercases to `k` under Unicode rules; it names no image here.
                        "bac\u212Aground.png" to png,
                        "en.lproj/bac\u212Aground.png" to png,
                    ),
            )
        val pass = (PassParser.create().parse(PassSource.Bytes(zip)) as ParseResult.Success).pass
        assertThat(pass.images.keys).containsExactly(ImageRole.Strip)
        assertThat(pass.localizedImages[PassLocale("en")]?.keys).containsExactly(ImageRole.ThumbnailRetina)
    }

    @Test
    fun localizedImageThatIsNotAPngIsLeftOutAndCounted() {
        val png = SyntheticPkpass.fakePng(widthDeclared = 1, heightDeclared = 1)
        val recorder = SucceededEvents()
        val zip =
            SyntheticPkpass.signedSelfSigned(
                passJson = SyntheticPkpass.minimalPassJson("generic"),
                extraEntries =
                    mapOf(
                        "icon.png" to png,
                        "en.lproj/logo.png" to png,
                        "en.lproj/strip.png" to png.copyOf(16),
                        "de.lproj/logo.png" to ByteArray(0),
                    ),
            )
        val result = PassParser.create(ParserConfig(telemetryGuard = recorder)).parse(PassSource.Bytes(zip))

        val pass = (result as ParseResult.Success).pass
        // `de` kept nothing, so it is no key of the map.
        assertThat(pass.localizedImages).containsExactly(PassLocale("en"), mapOf(ImageRole.Logo to ImageBytes(png)))
        val event = recorder.events.single()
        assertThat(event.imageCount).isEqualTo(2)
        assertThat(event.droppedImageCount).isEqualTo(2)
    }

    @Test
    fun localizedImageOverThePixelCapFailsThePass() {
        val giantPng = SyntheticPkpass.fakePng(widthDeclared = 4_096, heightDeclared = 4_097)
        val zip =
            SyntheticPkpass.unsigned(
                passJson = SyntheticPkpass.minimalPassJson("generic"),
                extraEntries = mapOf("en.lproj/background.png" to giantPng),
            )
        assertThat(PassParser.create().parse(PassSource.Bytes(zip)))
            .isEqualTo(
                ParseResult.Malformed(MalformedReason.ResourceLimitExceeded(ResourceLimit.ImagePixelCount)),
            )
    }

    @Test
    fun localeCountCapCountsLocalesThatHoldOnlyImages() {
        val png = SyntheticPkpass.fakePng(widthDeclared = 1, heightDeclared = 1)
        val strings = "\"k\" = \"v\";".toByteArray(Charsets.UTF_8)
        val twoLocales =
            mapOf(
                "en.lproj/pass.strings" to strings,
                "en.lproj/logo.png" to png,
                "en.lproj/logo@2x.png" to png,
                "de.lproj/logo.png" to png,
            )
        val parser = PassParser.create(ParserConfig(maxLocaleCount = 2))
        val passJson = SyntheticPkpass.minimalPassJson("generic")

        val atCap = parser.parse(PassSource.Bytes(SyntheticPkpass.unsigned(passJson, twoLocales)))
        assertThat(atCap).isInstanceOf(ParseResult.Success::class.java)

        // Not a PNG: the cap counts entries under an image name before any PNG test.
        val over = twoLocales + ("fr.lproj/icon.png" to ByteArray(0))
        assertThat(parser.parse(PassSource.Bytes(SyntheticPkpass.unsigned(passJson, over))))
            .isEqualTo(ParseResult.Malformed(MalformedReason.ResourceLimitExceeded(ResourceLimit.LocaleCount)))
    }

    @Test
    fun tamperedLocalizedImageStillFailsIntegrity() {
        val png = SyntheticPkpass.fakePng(widthDeclared = 1, heightDeclared = 1)
        val zip =
            SyntheticPkpass.signedSelfSignedWithReplacedEntry(
                passJson = SyntheticPkpass.minimalPassJson("generic"),
                extraEntries = mapOf("en.lproj/logo.png" to png),
                replacedName = "en.lproj/logo.png",
                replacement = SyntheticPkpass.fakePng(widthDeclared = 2, heightDeclared = 2),
            )
        assertThat(PassParser.create().parse(PassSource.Bytes(zip)))
            .isEqualTo(ParseResult.Tampered(TamperReason.FileHashMismatch))
    }

    @Test
    fun logoTextIsReadFromThePassJsonRoot() {
        val json = SyntheticPkpass.minimalPassJson("generic")
        assertThat(parsed(json.replaceFirst("{", "{ \"logoText\": \"Example Air\",")).logoText).isEqualTo("Example Air")
        assertThat(parsed(json).logoText).isNull()
        assertThat(parsed(json.replaceFirst("{", "{ \"logoText\": 7,")).logoText).isNull()
    }

    @Test
    fun transitTypeIsReadFromTheBoardingPassNode() {
        val names =
            mapOf(
                "PKTransitTypeAir" to TransitType.Air,
                "PKTransitTypeBoat" to TransitType.Boat,
                "PKTransitTypeBus" to TransitType.Bus,
                "PKTransitTypeTrain" to TransitType.Train,
                "PKTransitTypeGeneric" to TransitType.Generic,
                // A name this kernel does not know reads as a generic one.
                "PKTransitTypeRocket" to TransitType.Generic,
            )
        for ((name, expected) in names) {
            assertThat(parsed(styled("boardingPass", "\"transitType\": \"$name\"")).transitType).isEqualTo(expected)
        }
        assertThat(parsed(styled("boardingPass", "")).transitType).isEqualTo(TransitType.Generic)
        assertThat(parsed(styled("boardingPass", "\"transitType\": 7")).transitType).isEqualTo(TransitType.Generic)
        assertThat(TransitType.entries).containsExactlyElementsIn(names.values.toSet())
    }

    @Test
    fun transitTypeIsNullOffABoardingPass() {
        for (style in listOf("eventTicket", "coupon", "storeCard", "generic")) {
            assertThat(parsed(styled(style, "\"transitType\": \"PKTransitTypeAir\"")).transitType).isNull()
        }
        // The key belongs to the style node: at the root it is not read.
        val json = SyntheticPkpass.minimalPassJson("generic")
        assertThat(parsed(json.replaceFirst("{", "{ \"transitType\": \"PKTransitTypeAir\",")).transitType).isNull()
    }

    @Test
    fun eventTicketAuxiliaryFieldsReachThePassInOrder() {
        val fields =
            """
            "auxiliaryFields": [
              {"key": "gate", "label": "Gate", "value": "B", "row": 0},
              {"key": "seat", "label": "Seat", "value": "12", "row": 1}
            ]
            """.trimIndent()
        val auxiliary = parsed(styled("eventTicket", fields)).frontFields.auxiliary
        assertThat(auxiliary.map { it.key to it.value }).containsExactly("gate" to "B", "seat" to "12").inOrder()
    }

    private fun parsed(passJson: String): Pass {
        val result = PassParser.create().parse(PassSource.Bytes(SyntheticPkpass.unsigned(passJson)))
        return (result as ParseResult.Success).pass
    }

    /** A minimal pass whose style node holds [body]. */
    private fun styled(
        style: String,
        body: String,
    ): String = SyntheticPkpass.minimalPassJson(style).replace("\"$style\": {}", "\"$style\": { $body }")

    private class SucceededEvents : TelemetryGuard {
        val events: MutableList<ParseSucceededEvent> = mutableListOf()

        override fun onParseStarted() = Unit

        override fun onParseSucceeded(event: ParseSucceededEvent) {
            events += event
        }

        override fun onParseFailed(event: ParseFailedEvent) = Unit
    }
}

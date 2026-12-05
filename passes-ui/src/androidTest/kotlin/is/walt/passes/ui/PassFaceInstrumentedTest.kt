package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.core.TransitType
import `is`.walt.passes.ui.PassFaceFixtures.GROUND
import `is`.walt.passes.ui.PassFaceFixtures.HOST_SURFACE
import `is`.walt.passes.ui.PassFaceFixtures.INK
import `is`.walt.passes.ui.PassFaceFixtures.LABEL
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.FACE_ROW_GAP
import `is`.walt.passes.ui.internal.FOOTER_HEIGHT
import `is`.walt.passes.ui.internal.FOOTER_WIDTH
import `is`.walt.passes.ui.internal.LOGO_HEIGHT
import `is`.walt.passes.ui.internal.LOGO_MAX_WIDTH
import `is`.walt.passes.ui.internal.PassFaceColors
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.THUMBNAIL_HEIGHT
import `is`.walt.passes.ui.internal.THUMBNAIL_WIDTH
import `is`.walt.passes.ui.internal.faceImageBounds
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What [PassFront] paints, read from pixels on a device: Robolectric cannot capture a node (see
 * `ScannableCardFaceTintInstrumentedTest`), and a composition assertion cannot tell one colour from another.
 */
@RunWith(AndroidJUnit4::class)
class PassFaceInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var shown by mutableStateOf(pass())
    private var label by mutableStateOf<String?>(null)
    private val cache = PassImageCache()

    @Test
    fun everyStylesFaceIsCutToItsRoundedShape() {
        for (type in PassType.entries) {
            show(pass(type = type))

            val face = captured(composeRule.onNodeWithTag(FACE))

            for (corner in face.corners()) assertWithMessage(type.name).that(corner).isEqualTo(HOST_SURFACE.toArgb())
            assertWithMessage(type.name).that(face.at(face.width / 2, 2)).isEqualTo(GROUND.toArgb())
        }
    }

    @Test
    fun theExpiredOverlayDimsTheFaceAndNothingOutsideItsShape() {
        show(pass(expirationDate = PassInstant(-1L)))

        val face = captured(composeRule.onNodeWithTag(FACE))
        val dimmed = Color.Black.copy(alpha = SCRIM_ALPHA / 255f).compositeOver(GROUND)

        for (corner in face.corners()) assertThat(corner).isEqualTo(HOST_SURFACE.toArgb())
        assertNear(face.at(face.width / 2, 2), dimmed)
    }

    @Test
    fun everyStyleDrawsTheLogosOwnPixelsInsideItsSlot() {
        val logo = PassFaceFixtures.solidPng(120, 30, LOGO_RED)
        show(pass(images = mapOf(ImageRole.Logo to logo)))
        val bounds = faceImageBounds(LOGO_MAX_WIDTH, LOGO_HEIGHT, composeRule.density)
        composeRule.waitUntil(WAIT_MS) { cache.lookup(logo, bounds).cached() is PassImage.Decoded }

        for (type in PassType.entries) {
            show(pass(type = type, images = mapOf(ImageRole.Logo to logo)))

            val slot = captured(composeRule.onNodeWithTag(PassFaceTags.LOGO))

            // Four to one in a slot of 3.2 to one: the image spans the width and the face shows above and below it.
            assertWithMessage(type.name).that(slot.at(slot.width / 2, slot.height / 2)).isEqualTo(LOGO_RED.toArgb())
            assertWithMessage(type.name).that(slot.at(slot.width / 4, slot.height / 2)).isEqualTo(LOGO_RED.toArgb())
            assertWithMessage(type.name).that(slot.at(slot.width / 2, 0)).isEqualTo(GROUND.toArgb())
            assertWithMessage(type.name).that(slot.at(slot.width / 2, slot.height - 1)).isEqualTo(GROUND.toArgb())
        }
    }

    @Test
    fun theLetterTileIsPaintedInTheFacesColoursWhateverTheNameOrStyle() {
        val tileGround = PassFaceColors(GROUND, INK, LABEL).tileGround.compositeOver(GROUND)
        // The last name would show a green tick if the tile took an emoji.
        val names = listOf("Acme Rail", "Zebra Lines", "\u00D8rsted", "\u2705 Bank")
        val faces = names.map { pass(organizationName = it) } + PassType.entries.map { pass(type = it) }

        for (face in faces) {
            show(face)

            val tile = captured(composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE))
            val which = "${face.type} ${face.organizationName}"

            assertNear(tile.at(tile.width / 2, 2), tileGround)
            assertWithMessage(which).that(tile.pixels.any { it.isNear(INK.toArgb()) }).isTrue()
            assertWithMessage(which).that(tile.pixels.all { it.liesBetween(listOf(tileGround, INK, GROUND)) }).isTrue()
        }
    }

    /** Marks stacked on a letter are drawn past its line, so each text is cut near its own bounds. */
    @Test
    fun marksStackedOnIssuerTextReachNeitherTheBadgeNorTheNameLine() {
        // A generic pass draws its first primary field in display type, a boarding pass its first two.
        for (type in listOf(PassType.Generic, PassType.BoardingPass)) {
            fun face(above: String, below: String) =
                pass(
                    type = type,
                    logoText = "Ha${below}rbour Line",
                    fields =
                        PassFields(
                            header = listOf(field("gate", "Ga${below}te", "A${below}12")),
                            primary =
                                listOf(
                                    field("from", "Li${above}sbon", "L${above}IS"),
                                    field("to", "Po${above}rto", "O${above}PO"),
                                ),
                        ),
                )
            show(face(above = "", below = ""))
            assertMarksLeaveALineNothingCuts()
            val plainBadge = captured(composeRule.onNodeWithTag(PassFaceTags.BADGE))
            val plainName = captured(composeRule.onNodeWithTag(PassFaceTags.NAME))

            show(face(above = MARKS_ABOVE, below = MARKS_BELOW))

            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.BADGE)), plainBadge)
            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.NAME)), plainName)

            // The signed name is the issuer's string too: its own marks stop short of the badge under it.
            show(shown.copy(organizationName = "Ac${MARKS_BELOW}me Rail"))

            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.BADGE)), plainBadge)
        }
    }

    @Test
    fun marksStackedOnACodesAltTextDoNotReachTheCode() {
        show(pass(barcode = qr(altText = "ALT 123")))
        assertMarksLeaveALineNothingCuts()
        val plain = captured(composeRule.onNodeWithContentDescription("QR code", useUnmergedTree = true))

        show(pass(barcode = qr(altText = "A${MARKS_ABOVE}LT 123")))

        assertNoInkAdded(captured(composeRule.onNodeWithContentDescription("QR code", useUnmergedTree = true)), plain)
    }

    /** ADR 0007 has the label and the signed name both legible: neither's marks are drawn over the other. */
    @Test
    fun marksStackedOnAUserLabelOrTheSignedNameDoNotReachTheOther() {
        label = "Trip home"
        show(pass())
        assertMarksLeaveALineNothingCuts()
        val plain = captured(composeRule.onNodeWithText(isolated("Acme Rail"), useUnmergedTree = true))

        val plainLabel = captured(composeRule.onNodeWithText(isolated("Trip home"), useUnmergedTree = true))

        label = "Trip$MARKS_BELOW home"
        composeRule.waitForIdle()
        assertNoInkAdded(captured(composeRule.onNodeWithText(isolated("Acme Rail"), useUnmergedTree = true)), plain)

        // The other way: the signed name is the issuer's, and its marks stop short of the user's label.
        label = "Trip home"
        show(shown.copy(organizationName = "Ac${MARKS_ABOVE}me Rail"))
        val labelUnderMarks = captured(composeRule.onNodeWithText(isolated("Trip home"), useUnmergedTree = true))
        assertNoInkAdded(labelUnderMarks, plainLabel)
    }

    @Test
    fun everyStylesCodePanelIsWhiteWithBlackInkWhateverThePassColours() {
        // The rows the rounded corners do not cut, less the edge columns, which blend with the face.
        val radius = with(composeRule.density) { 12.dp.roundToPx() }

        for (type in PassType.entries) {
            show(pass(type = type, barcode = qr(altText = "ALT 123")))

            val panel = captured(composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL))
            val altText = captured(composeRule.onNodeWithText(isolated("ALT 123"), useUnmergedTree = true))
            val rows = radius until panel.height - radius
            val body = rows.flatMap { y -> (2 until panel.width - 2).map { x -> panel.at(x, y) } }

            assertWithMessage(type.name).that(panel.at(panel.width / 2, 3)).isEqualTo(Color.White.toArgb())
            assertWithMessage(type.name).that(body.all { it.isGrey() }).isTrue()
            assertWithMessage(type.name).that(body.any { it == Color.Black.toArgb() }).isTrue()
            assertWithMessage(type.name).that(altText.at(0, 0)).isEqualTo(Color.White.toArgb())
            assertWithMessage(type.name).that(altText.pixels.all { it.isGrey() }).isTrue()
            assertWithMessage(type.name).that(altText.pixels.any { it.isNear(Color.Black.toArgb()) }).isTrue()
        }
    }

    @Test
    fun everyStyleWithNoCodeEndsInAFootOfTheFacesGround() {
        for (type in PassType.entries) {
            show(pass(type = type, barcode = null))

            val foot = captured(composeRule.onNodeWithTag(PassFaceTags.FOOT))
            val height = with(composeRule.density) { 18.dp.toPx() }

            assertWithMessage(type.name).that(foot.height.toFloat()).isWithin(1f).of(height)
            assertWithMessage(type.name).that(foot.at(foot.width / 2, foot.height / 2)).isEqualTo(GROUND.toArgb())
            assertWithMessage(type.name).that(foot.at(0, foot.height - 1)).isEqualTo(HOST_SURFACE.toArgb())
        }
    }

    @Test
    fun everyStylesFieldsTakeThePassLabelColourOverItsInk() {
        val fields =
            PassFields(
                header = listOf(field("gate", label = "Gate", value = "A12")),
                secondary = listOf(field("seat", label = "Seat", value = "14C")),
                auxiliary = listOf(field("zone", label = "Zone", value = "2")),
            )

        for (type in PassType.entries) {
            show(pass(type = type, fields = fields))

            for ((labelText, valueText) in listOf("Gate" to "A12", "Seat" to "14C", "Zone" to "2")) {
                val label = captured(composeRule.onNodeWithText(isolated(labelText), useUnmergedTree = true))
                val value = captured(composeRule.onNodeWithText(isolated(valueText), useUnmergedTree = true))
                val which = "${type.name} $labelText"

                assertWithMessage(which).that(label.pixels.any { it.isNear(LABEL.toArgb()) }).isTrue()
                assertWithMessage(which).that(label.pixels.all { it.liesBetween(listOf(GROUND, LABEL)) }).isTrue()
                assertWithMessage(which).that(value.pixels.any { it.isNear(INK.toArgb()) }).isTrue()
                assertWithMessage(which).that(value.pixels.all { it.liesBetween(listOf(GROUND, INK)) }).isTrue()
            }
        }
    }

    // -- A boarding pass's route line and footer, a generic pass's thumbnail -------------------

    @Test
    fun theRouteLineIsPaintedInThePassLabelColourARuleEitherSideOfItsPictogram() {
        show(boarding())

        val line = captured(composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE))
        val middle = line.height / 2
        val pictogram = with(composeRule.density) { 10.dp.roundToPx() }.let { line.width / 2 - it..line.width / 2 + it }

        assertThat(line.pixels.all { it.liesBetween(listOf(GROUND, LABEL)) }).isTrue()
        for (x in listOf(line.width / 4, line.width * 3 / 4)) {
            assertThat(line.at(x, middle).isNear(LABEL.toArgb())).isTrue()
            assertThat(line.at(x, 2)).isEqualTo(GROUND.toArgb())
            assertThat(line.at(x, line.height - 3)).isEqualTo(GROUND.toArgb())
        }
        assertThat(pictogram.any { x -> (0 until line.height).any { y -> line.at(x, y).isNear(LABEL.toArgb()) } })
            .isTrue()
    }

    @Test
    fun everyTransitTypeDrawsAPictogramOfItsOwnAndABoardingPassThatStatesNoneTheGenericOne() {
        val lines =
            TransitType.entries.associateWith { transit ->
                show(boarding(transit = transit))
                captured(composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE))
            }

        for ((transit, line) in lines) {
            for ((other, otherLine) in lines.filterKeys { it != transit }) {
                assertWithMessage("$transit and $other").that(line.pixelsApartFrom(otherLine)).isAtLeast(DISTINCT)
            }
        }
        show(boarding(transit = null))
        val unstated = captured(composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE))
        assertThat(unstated.pixelsApartFrom(lines.getValue(TransitType.Generic))).isEqualTo(0)
    }

    /** The pictogram faces the destination: mirrored with the row, where an image or a code never is. */
    @Test
    fun inARightToLeftLayoutThePictogramFacesTheOtherWay() {
        show(boarding(transit = TransitType.Air))
        val leftToRight = captured(composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE))

        direction = LayoutDirection.Rtl
        show(boarding(transit = TransitType.Air))
        val rightToLeft = captured(composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE))

        assertThat(leftToRight.pixelsApartFrom(leftToRight.mirrored())).isAtLeast(DISTINCT)
        assertThat(rightToLeft.pixelsApartFrom(leftToRight.mirrored())).isEqualTo(0)
    }

    @Test
    fun theFooterIsFittedInItsSlotOnTheFacesGroundAndTheCodePanelUnderItStaysWhite() {
        // The first has the slot's own shape, 286 to 15; the second is square, so it is as high as the slot.
        for (footer in listOf(PassFaceFixtures.solidPng(286, 15, IMAGE_RED), PassFaceFixtures.solidPng(60, 60, IMAGE_RED))) {
            show(boarding(images = mapOf(ImageRole.Footer to footer), barcode = qr()))
            awaitDecodeOf(footer, FOOTER_WIDTH, FOOTER_HEIGHT)

            val slot = captured(composeRule.onNodeWithTag(PassFaceTags.FOOTER))
            val panel = captured(composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL))

            assertThat(slot.at(slot.width / 2, slot.height / 2)).isEqualTo(IMAGE_RED.toArgb())
            assertThat(slot.at(slot.width / 2, 1)).isEqualTo(IMAGE_RED.toArgb())
            assertThat(slot.at(2, slot.height / 2)).isEqualTo(GROUND.toArgb())
            assertThat(slot.at(slot.width - 3, slot.height / 2)).isEqualTo(GROUND.toArgb())
            assertThat(panel.at(panel.width / 2, 3)).isEqualTo(Color.White.toArgb())
        }
        val square = captured(composeRule.onNodeWithTag(PassFaceTags.FOOTER))
        assertThat(square.at(square.width / 4, square.height / 2)).isEqualTo(GROUND.toArgb())
    }

    /** Three to one, wider than a slot may be: the slot is three to two and shows the middle half, unstretched. */
    @Test
    fun aThumbnailWiderThanItsSlotIsCroppedToItsRoundedShapeAndNeverStretched() {
        val bands = listOf(IMAGE_RED, IMAGE_GREEN, IMAGE_BLUE)
        val thumbnail = PassFaceFixtures.bandedPng(300, 100, bands)
        show(pass(images = mapOf(ImageRole.Thumbnail to thumbnail)))
        awaitDecodeOf(thumbnail, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.THUMBNAIL))
        val middle = slot.height / 2

        assertThat(slot.width.toFloat() / slot.height).isWithin(0.05f).of(1.5f)
        // A sixth of the slot is the first band, four sixths the second: stretched to fit, each would take a third.
        assertThat(slot.at(slot.width / 12, middle)).isEqualTo(IMAGE_RED.toArgb())
        assertThat(slot.at(slot.width / 4, middle)).isEqualTo(IMAGE_GREEN.toArgb())
        assertThat(slot.at(slot.width / 2, middle)).isEqualTo(IMAGE_GREEN.toArgb())
        assertThat(slot.at(slot.width * 3 / 4, middle)).isEqualTo(IMAGE_GREEN.toArgb())
        assertThat(slot.at(slot.width - slot.width / 12, middle)).isEqualTo(IMAGE_BLUE.toArgb())
        for (corner in slot.corners()) assertThat(corner).isEqualTo(GROUND.toArgb())
    }

    @Test
    fun aThumbnailOfTheSlotsOwnShapeFillsItAndAPassWithNoneLeavesTheGround() {
        val thumbnail = PassFaceFixtures.solidPng(80, 100, IMAGE_BLUE)
        show(pass(images = mapOf(ImageRole.Thumbnail to thumbnail)))
        awaitDecodeOf(thumbnail, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.THUMBNAIL))
        for (x in listOf(1, slot.width / 2, slot.width - 2)) {
            assertThat(slot.at(x, slot.height / 2)).isEqualTo(IMAGE_BLUE.toArgb())
        }
        assertThat(slot.at(slot.width / 2, 1)).isEqualTo(IMAGE_BLUE.toArgb())
        assertThat(slot.at(slot.width / 2, slot.height - 2)).isEqualTo(IMAGE_BLUE.toArgb())

        show(pass())
        composeRule.onNodeWithTag(PassFaceTags.THUMBNAIL).assertDoesNotExist()
        val face = captured(composeRule.onNodeWithTag(FACE))
        assertThat(face.pixels.none { it.isNear(IMAGE_BLUE.toArgb()) }).isTrue()
    }

    // -- helpers -------------------------------------------------------------------------------

    private var direction by mutableStateOf(LayoutDirection.Ltr)

    private fun boarding(
        transit: TransitType? = TransitType.Train,
        images: Map<ImageRole, ImageBytes> = emptyMap(),
        barcode: Barcode? = null,
    ) = pass(
        type = PassType.BoardingPass,
        fields = PassFields(primary = listOf(field("from", "Lisbon", "LIS"), field("to", "Porto", "OPO"))),
        barcode = barcode,
        images = images,
        transitType = transit,
    )

    private fun awaitDecodeOf(image: ImageBytes, slotWidth: Dp, slotHeight: Dp) {
        val bounds = faceImageBounds(slotWidth, slotHeight, composeRule.density)
        composeRule.waitUntil(WAIT_MS) { cache.lookup(image, bounds).cached() is PassImage.Decoded }
        composeRule.waitForIdle()
    }

    /** How many pixels differ by more than an antialiased edge's rounding. */
    private fun Capture.pixelsApartFrom(other: Capture): Int {
        assertThat(listOf(width, height)).isEqualTo(listOf(other.width, other.height))
        return pixels.indices.count { !pixels[it].isNear(other.pixels[it]) }
    }

    private fun Capture.mirrored(): Capture =
        Capture(width, height, IntArray(pixels.size) { pixels[it - it % width + (width - 1 - it % width)] })

    private var composed = false

    private fun show(pass: Pass) {
        shown = pass
        if (!composed) {
            composed = true
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides direction) { PassFaceHost { Screen() } }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun Screen() {
        Column(Modifier.background(HOST_SURFACE).padding(12.dp).width(361.dp)) {
            // The control: the marks under test on a line nothing cuts.
            Box(Modifier.testTag(CONTROL).padding(CONTROL_MARGIN)) {
                val marked = "A${MARKS_ABOVE}B$MARKS_BELOW"
                Text(marked, color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            PassFront(
                pass = shown,
                signatureStatus = SignatureStatus.Unsigned,
                telemetry = NoopUiTelemetryGuard,
                modifier = Modifier.testTag(FACE),
                userLabel = label,
                nowEpochMillis = 0L,
                imageCache = cache,
            )
        }
    }

    /**
     * Holds only if this device stacks the marks further from their line than any part these tests guard; without
     * it, a font that piled them in place would pass every test of the clip.
     */
    private fun assertMarksLeaveALineNothingCuts() {
        val control = captured(composeRule.onNodeWithTag(CONTROL))
        // Past a whole row gap: the badge and the name line are that far from the text around them.
        val beyond = with(composeRule.density) { (CONTROL_MARGIN - FACE_ROW_GAP).roundToPx() }
        fun inked(rows: IntRange) =
            rows.any { y -> (0 until control.width).any { x -> !control.at(x, y).isNear(HOST_SURFACE.toArgb()) } }

        assertWithMessage("marks above a line nothing cuts").that(inked(0 until beyond)).isTrue()
        assertWithMessage("marks below it").that(inked(control.height - beyond until control.height)).isTrue()
    }

    /** A blend rounds each channel on its own, so flat blended paint is held to [BLEND_TOLERANCE] a channel. */
    private fun assertNear(pixel: Int, expected: Color) {
        assertWithMessage("%08X is not %08X".format(pixel, expected.toArgb()))
            .that(pixel.isNear(expected.toArgb(), BLEND_TOLERANCE))
            .isTrue()
    }

    /** Whether each channel is within the span of [colors]: an antialiased edge blends the colours it joins. */
    private fun Int.liesBetween(colors: List<Color>): Boolean {
        val spans = colors.map { it.toArgb().channels() }
        return channels().withIndex().all { (index, channel) ->
            channel in spans.minOf { it[index] } - GLYPH_TOLERANCE..spans.maxOf { it[index] } + GLYPH_TOLERANCE
        }
    }

    private companion object {
        const val FACE = "face"
        const val CONTROL = "control"
        val CONTROL_MARGIN = 24.dp
        const val WAIT_MS = 10_000L
        const val SCRIM_ALPHA = 96
        const val BLEND_TOLERANCE = 2
        // In no fixture colour and no Material default.
        val LOGO_RED = Color(0xFFD8102A)
        val IMAGE_RED = Color(0xFFC81E5A)
        val IMAGE_GREEN = Color(0xFF2AA05A)
        val IMAGE_BLUE = Color(0xFF2A4BD8)

        // More pixels than antialiasing moves between two captures of one drawing.
        const val DISTINCT = 24
    }
}

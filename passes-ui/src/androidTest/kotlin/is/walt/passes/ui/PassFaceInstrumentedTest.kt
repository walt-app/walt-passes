package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.PassFaceFixtures.GROUND
import `is`.walt.passes.ui.PassFaceFixtures.HOST_SURFACE
import `is`.walt.passes.ui.PassFaceFixtures.INK
import `is`.walt.passes.ui.PassFaceFixtures.LABEL
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.FACE_ROW_GAP
import `is`.walt.passes.ui.internal.LOGO_HEIGHT
import `is`.walt.passes.ui.internal.LOGO_MAX_WIDTH
import `is`.walt.passes.ui.internal.PassFaceColors
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.faceImageBounds
import kotlin.math.abs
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
        fun face(above: String, below: String) =
            pass(
                logoText = "Ha${below}rbour Line",
                fields =
                    PassFields(
                        header = listOf(field("gate", "Ga${below}te", "A${below}12")),
                        primary = listOf(field("primary", "Li${above}sbon", "L${above}IS")),
                    ),
            )
        show(face(above = "", below = ""))
        assertMarksLeaveALineNothingCuts()
        val plainBadge = captured(composeRule.onNodeWithTag(PassFaceTags.BADGE))
        val plainName = captured(composeRule.onNodeWithTag(PassFaceTags.NAME))

        show(face(above = ABOVE, below = BELOW))

        assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.BADGE)), plainBadge)
        assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.NAME)), plainName)

        // The signed name is the issuer's string too: its own marks stop short of the badge under it.
        show(shown.copy(organizationName = "Ac${BELOW}me Rail"))

        assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.BADGE)), plainBadge)
    }

    @Test
    fun marksStackedOnACodesAltTextDoNotReachTheCode() {
        show(pass(barcode = qr(altText = "ALT 123")))
        assertMarksLeaveALineNothingCuts()
        val plain = captured(composeRule.onNodeWithContentDescription("QR code", useUnmergedTree = true))

        show(pass(barcode = qr(altText = "A${ABOVE}LT 123")))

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

        label = "Trip$BELOW home"
        composeRule.waitForIdle()
        assertNoInkAdded(captured(composeRule.onNodeWithText(isolated("Acme Rail"), useUnmergedTree = true)), plain)

        // The other way: the signed name is the issuer's, and its marks stop short of the user's label.
        label = "Trip home"
        show(shown.copy(organizationName = "Ac${ABOVE}me Rail"))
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

    // -- helpers -------------------------------------------------------------------------------

    private var composed = false

    private fun show(pass: Pass) {
        shown = pass
        if (!composed) {
            composed = true
            composeRule.setContent {
                PassFaceHost {
                    Column(Modifier.background(HOST_SURFACE).padding(12.dp).width(361.dp)) {
                        // The control: the marks under test on a line nothing cuts.
                        Box(Modifier.testTag(CONTROL).padding(CONTROL_MARGIN)) {
                            Text("A${ABOVE}B$BELOW", color = Color.White, style = MaterialTheme.typography.labelSmall)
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
            }
        }
        composeRule.waitForIdle()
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

    private class Capture(val width: Int, val height: Int, val pixels: IntArray) {
        fun at(x: Int, y: Int): Int = pixels[y * width + x]

        fun corners(): List<Int> = listOf(at(0, 0), at(width - 1, 0), at(0, height - 1), at(width - 1, height - 1))
    }

    private fun captured(node: SemanticsNodeInteraction): Capture {
        val image = node.captureToImage()
        return Capture(image.width, image.height, IntArray(image.width * image.height).also(image::readPixels))
    }

    /**
     * Fails when a channel moves by more than [RESAMPLING]. Ink from these fixtures moves one by 24 or more, in whole
     * rows; a long run of marks drawn nearby moves the resampled edges of the code's bitmap by a level or two.
     */
    private fun assertNoInkAdded(actual: Capture, expected: Capture) {
        assertThat(listOf(actual.width, actual.height)).isEqualTo(listOf(expected.width, expected.height))
        val moved = actual.pixels.indices.maxOf { index ->
            actual.pixels[index].channels().zip(expected.pixels[index].channels()).maxOf { (a, b) -> abs(a - b) }
        }
        assertWithMessage("largest change to a pixel's channel").that(moved).isAtMost(RESAMPLING)
    }

    /** A blend rounds each channel on its own, so flat blended paint is held to [BLEND_TOLERANCE] a channel. */
    private fun assertNear(pixel: Int, expected: Color) {
        assertWithMessage("%08X is not %08X".format(pixel, expected.toArgb()))
            .that(pixel.isNear(expected.toArgb(), BLEND_TOLERANCE))
            .isTrue()
    }

    private fun Int.channels(): List<Int> = listOf(this shr 16 and 0xFF, this shr 8 and 0xFF, this and 0xFF)

    private fun Int.isNear(other: Int, tolerance: Int = GLYPH_TOLERANCE): Boolean =
        channels().zip(other.channels()).all { (mine, theirs) -> abs(mine - theirs) <= tolerance }

    private fun Int.isGrey(): Boolean =
        channels().let { (red, green, blue) -> abs(red - green) <= 2 && abs(green - blue) <= 2 }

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
        const val GLYPH_TOLERANCE = 8
        const val RESAMPLING = 8
        const val STACKED_MARKS = 80

        // Acute accents stack upward from a letter, grave accents below stack downward.
        val ABOVE = "\u0301".repeat(STACKED_MARKS)
        val BELOW = "\u0316".repeat(STACKED_MARKS)

        // In no fixture colour and no Material default.
        val LOGO_RED = Color(0xFFD8102A)
    }
}

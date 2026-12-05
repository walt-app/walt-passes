package `is`.walt.passes.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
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
import `is`.walt.passes.ui.internal.BACKGROUND_DECODE_BOUNDS
import `is`.walt.passes.ui.internal.EVENT_STRIP_HEIGHT
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.STRIP_HEIGHT
import `is`.walt.passes.ui.internal.STRIP_WIDTH
import `is`.walt.passes.ui.internal.THUMBNAIL_HEIGHT
import `is`.walt.passes.ui.internal.THUMBNAIL_WIDTH
import `is`.walt.passes.ui.theme.toComposeColor
import org.junit.Test
import org.junit.runner.RunWith

/** What [PassFront] paints for an event ticket, a store card and a coupon, read from pixels on a device. */
@RunWith(AndroidJUnit4::class)
class PassFaceStripInstrumentedTest : PassFaceDeviceTestBase() {

    // -- The strip and the primary field over it -----------------------------------------------

    @Test
    fun everyStripStyleDrawsItsStripFromEdgeToEdgeWithThePrimaryFieldOverItInThePassColours() {
        for ((type, height) in STRIP_STYLES) {
            val strip = PassFaceFixtures.solidPng(375, height.value.toInt(), IMAGE_BLUE)
            show(striped(type, strip))
            awaitDecodeOf(strip, STRIP_WIDTH, height)

            val slot = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP))
            val face = captured(composeRule.onNodeWithTag(FACE))
            val label = captured(composeRule.onNodeWithText(isolated("Deal"), useUnmergedTree = true))
            val value = captured(composeRule.onNodeWithText(isolated("20% off"), useUnmergedTree = true))

            // The slot is as wide as the face, and the image reaches both of its edges above the text.
            assertWithMessage(type.name).that(slot.width).isEqualTo(face.width)
            for (x in listOf(1, slot.width / 2, slot.width - 2)) {
                assertWithMessage(type.name).that(slot.at(x, slot.height / 8)).isEqualTo(IMAGE_BLUE.toArgb())
            }
            // No shade is laid between the strip and the text: every pixel is the strip's or the pass's own.
            assertWithMessage(type.name).that(label.pixels.any { it.isNear(LABEL.toArgb()) }).isTrue()
            assertWithMessage(type.name).that(label.pixels.all { it.liesBetween(listOf(IMAGE_BLUE, LABEL)) }).isTrue()
            assertWithMessage(type.name).that(value.pixels.any { it.isNear(INK.toArgb()) }).isTrue()
            assertWithMessage(type.name).that(value.pixels.all { it.liesBetween(listOf(IMAGE_BLUE, INK)) }).isTrue()
        }
    }

    /** Six to one, far wider than the slot: it shows the image's middle at its own shape, not all three bands. */
    @Test
    fun aStripWiderThanItsSlotIsCroppedToItAndNeverStretched() {
        val strip = PassFaceFixtures.bandedPng(600, 100, listOf(IMAGE_RED, IMAGE_GREEN, IMAGE_BLUE))
        show(striped(PassType.StoreCard, strip))
        awaitDecodeOf(strip, STRIP_WIDTH, STRIP_HEIGHT)

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP))
        val row = slot.height / 8

        // About a tenth of the slot is the first band and a tenth the last: stretched, each would take a third.
        assertThat(slot.at(slot.width / 25, row)).isEqualTo(IMAGE_RED.toArgb())
        for (x in listOf(slot.width / 4, slot.width / 2, slot.width * 3 / 4)) {
            assertThat(slot.at(x, row)).isEqualTo(IMAGE_GREEN.toArgb())
        }
        assertThat(slot.at(slot.width - slot.width / 25, row)).isEqualTo(IMAGE_BLUE.toArgb())
    }

    /** The row runs from the right, so the field stands at the strip's right; the picture is drawn as it is. */
    @Test
    fun inARightToLeftLayoutAStripIsNotMirrored() {
        val strip = PassFaceFixtures.bandedPng(600, 100, listOf(IMAGE_RED, IMAGE_GREEN, IMAGE_BLUE))
        direction = LayoutDirection.Rtl
        show(striped(PassType.Coupon, strip))
        awaitDecodeOf(strip, STRIP_WIDTH, STRIP_HEIGHT)

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP))
        val row = slot.height / 8

        assertThat(slot.at(slot.width / 25, row)).isEqualTo(IMAGE_RED.toArgb())
        assertThat(slot.at(slot.width - slot.width / 25, row)).isEqualTo(IMAGE_BLUE.toArgb())
    }

    @Test
    fun aRefusedStripLeavesItsSlotInTheFacesGroundWithThePrimaryFieldStillOverIt() {
        show(striped(PassType.Coupon, PassFaceFixtures.headerOnlyPng(375, 144)))

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP))
        val value = captured(composeRule.onNodeWithText(isolated("20% off"), useUnmergedTree = true))

        for (x in listOf(1, slot.width / 2, slot.width - 2)) {
            assertThat(slot.at(x, slot.height / 8)).isEqualTo(GROUND.toArgb())
        }
        assertThat(value.pixels.any { it.isNear(INK.toArgb()) }).isTrue()
    }

    /**
     * The field stands 10 dp inside the strip's top and is cut 8 dp above itself, so marks the control shows rising
     * past 12 dp add no ink to the strip's top edge, nor to the badge and the name line above it.
     */
    @Test
    fun marksStackedOnAPrimaryFieldThatFillsItsStripStayInsideTheStrip() {
        for ((type, height) in STRIP_STYLES) {
            val strip = PassFaceFixtures.solidPng(375, height.value.toInt(), IMAGE_BLUE)
            fun face(marks: String) =
                PassFields(primary = listOf(field("deal", "De${marks}al", "T${marks}wenty $LONG")))
                    .let { striped(type, strip, it) }
            val topEdge = 0 until with(composeRule.density) { 1.dp.roundToPx() }
            show(face(marks = ""))
            awaitDecodeOf(strip, STRIP_WIDTH, height)
            assertMarksLeaveALineNothingCuts()
            // The label starts at the strip's top inset: nearer the badge than this, no field over a strip stands.
            val label = composeRule.onNodeWithText(isolated("Deal"), useUnmergedTree = true).fetchSemanticsNode()
            val slot = composeRule.onNodeWithTag(PassFaceTags.STRIP).fetchSemanticsNode()
            assertWithMessage(type.name)
                .that(label.boundsInRoot.top - slot.boundsInRoot.top)
                .isWithin(1f).of(with(composeRule.density) { 10.dp.toPx() })
            val plainBadge = captured(composeRule.onNodeWithTag(PassFaceTags.BADGE))
            val plainName = captured(composeRule.onNodeWithTag(PassFaceTags.NAME))
            val plainEdge = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP)).rows(topEdge)

            show(face(MARKS_ABOVE))

            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.STRIP)).rows(topEdge), plainEdge)
            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.BADGE)), plainBadge)
            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.NAME)), plainName)
        }
    }

    // -- An event ticket with no strip: its background and its thumbnail -----------------------

    /**
     * Two upright bands decode to an 18 x 22 picture with one hard edge. Scaled up across the face, that edge is a
     * ramp as wide as one of its pixels is drawn: the blur. An image drawn at its own sharpness would step.
     */
    @Test
    fun anEventTicketsBackgroundIsDrawnSoftAcrossTheWholeFaceInsideItsRoundedShape() {
        val background = PassFaceFixtures.bandedPng(180, 220, listOf(IMAGE_RED, IMAGE_BLUE))
        show(eventTicket(mapOf(ImageRole.Background to background), barcode = qr()))
        awaitDecodeOf(background, BACKGROUND_DECODE_BOUNDS)

        val face = captured(composeRule.onNodeWithTag(FACE))
        // A row in the face's top inset: above the header, under the corners' curve only at its two ends.
        val row = with(composeRule.density) { 8.dp.roundToPx() }
        val across = (face.width / 5 until face.width * 4 / 5).map { face.at(it, row) }
        val ramp = across.count { !it.isNear(IMAGE_RED.toArgb()) && !it.isNear(IMAGE_BLUE.toArgb()) }
        val decoded = BACKGROUND_DECODE_BOUNDS
        val onePixelDrawn =
            maxOf(face.width.toFloat() / decoded.maxWidthPx, face.height.toFloat() / decoded.maxHeightPx)

        for (corner in face.corners()) assertThat(corner).isEqualTo(HOST_SURFACE.toArgb())
        assertThat(across.first().isNear(IMAGE_RED.toArgb())).isTrue()
        assertThat(across.last().isNear(IMAGE_BLUE.toArgb())).isTrue()
        assertThat(across.all { it.liesBetween(listOf(IMAGE_RED, IMAGE_BLUE)) }).isTrue()
        assertThat(ramp.toFloat()).isAtLeast(onePixelDrawn / 2)
        assertThat(face.at(face.width / 4, face.height - row).isNear(IMAGE_RED.toArgb())).isTrue()
    }

    /** The background lies under the whole face, so the kernel's parts are what is painted over it. */
    @Test
    fun overAnEventTicketsBackgroundTheBadgeAndTheCodePanelKeepTheirOwnPaintAndTheNameItsInk() {
        val background = PassFaceFixtures.solidPng(180, 220, IMAGE_GREEN)
        show(eventTicket(mapOf(ImageRole.Background to background), barcode = qr(altText = "ALT 123")))
        awaitDecodeOf(background, BACKGROUND_DECODE_BOUNDS)

        val badge = captured(composeRule.onNodeWithTag(PassFaceTags.BADGE))
        val panel = captured(composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL))
        val name = captured(composeRule.onNodeWithTag(PassFaceTags.NAME))
        // Clear of the pill's round ends and of the panel's corners, where the face shows.
        val pill = (badge.height / 2 until badge.width - badge.height / 2).flatMap { x ->
            (1 until badge.height - 1).map { y -> badge.at(x, y) }
        }
        val radius = with(composeRule.density) { 12.dp.roundToPx() }
        val body = (radius until panel.height - radius).flatMap { y ->
            (2 until panel.width - 2).map { x -> panel.at(x, y) }
        }

        assertThat(pill.all { it.liesBetween(listOf(BADGE_GROUND, BADGE_INK)) }).isTrue()
        assertThat(pill.any { it == BADGE_GROUND.toArgb() }).isTrue()
        assertThat(panel.at(panel.width / 2, 3)).isEqualTo(Color.White.toArgb())
        assertThat(body.all { it.isGrey() }).isTrue()
        assertThat(name.pixels.any { it.isNear(LABEL.toArgb()) }).isTrue()
        assertThat(name.pixels.all { it.liesBetween(listOf(IMAGE_GREEN, LABEL)) }).isTrue()
        assertThat(name.at(name.width - 1, 0)).isEqualTo(IMAGE_GREEN.toArgb())
    }

    @Test
    fun aRefusedBackgroundLeavesTheFaceInItsGround() {
        show(eventTicket(mapOf(ImageRole.Background to PassFaceFixtures.headerOnlyPng(180, 220))))

        val face = captured(composeRule.onNodeWithTag(FACE))

        assertThat(face.at(face.width / 2, 2)).isEqualTo(GROUND.toArgb())
        assertThat(face.at(face.width / 2, face.height - 3)).isEqualTo(GROUND.toArgb())
    }

    @Test
    fun anEventTicketWithNoStripDrawsItsThumbnailsOwnPixelsOverItsBackground() {
        val thumbnail = PassFaceFixtures.solidPng(80, 100, IMAGE_BLUE)
        val background = PassFaceFixtures.solidPng(180, 220, IMAGE_GREEN)
        show(eventTicket(mapOf(ImageRole.Thumbnail to thumbnail, ImageRole.Background to background)))
        awaitDecodeOf(thumbnail, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
        awaitDecodeOf(background, BACKGROUND_DECODE_BOUNDS)

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.THUMBNAIL))

        assertThat(slot.at(slot.width / 2, slot.height / 2)).isEqualTo(IMAGE_BLUE.toArgb())
        for (corner in slot.corners()) assertThat(corner).isEqualTo(IMAGE_GREEN.toArgb())
    }

    @Test
    fun aStripOnAnEventTicketKeepsItsBackgroundOffTheFace() {
        val strip = PassFaceFixtures.solidPng(375, 98, IMAGE_BLUE)
        val background = PassFaceFixtures.solidPng(180, 220, IMAGE_GREEN)
        show(eventTicket(mapOf(ImageRole.Strip to strip, ImageRole.Background to background)))
        awaitDecodeOf(strip, STRIP_WIDTH, EVENT_STRIP_HEIGHT)

        val face = captured(composeRule.onNodeWithTag(FACE))

        assertThat(face.at(face.width / 2, 2)).isEqualTo(GROUND.toArgb())
        assertThat(face.pixels.none { it.isNear(IMAGE_GREEN.toArgb()) }).isTrue()
    }

    // -- Both: every signature status, and the expired overlay ----------------------------------

    /** Layout tests cannot tell a drawn image from an empty slot of its size, so this reads the pixels. */
    @Test
    fun aStripAndABackgroundArePaintedTheSameAtEverySignatureStatus() {
        val bands = listOf(IMAGE_RED, IMAGE_GREEN, IMAGE_BLUE)
        val strip = PassFaceFixtures.bandedPng(600, 100, bands)
        show(striped(PassType.StoreCard, strip))
        awaitDecodeOf(strip, STRIP_WIDTH, STRIP_HEIGHT)
        val unsignedStrip = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP))
        assertThat(unsignedStrip.at(unsignedStrip.width / 2, unsignedStrip.height / 8)).isEqualTo(IMAGE_GREEN.toArgb())
        for (next in PassFaceFixtures.STATUSES) {
            status = next
            composeRule.waitForIdle()
            assertNoInkAdded(captured(composeRule.onNodeWithTag(PassFaceTags.STRIP)), unsignedStrip)
        }

        // Under the badge, whose words and width are the one part of the face a status changes.
        fun underTheBadge() =
            captured(composeRule.onNodeWithTag(FACE)).let { it.rows(it.height * 2 / 3 until it.height) }
        val background = PassFaceFixtures.bandedPng(180, 220, bands)
        status = SignatureStatus.Unsigned
        show(eventTicket(mapOf(ImageRole.Background to background)))
        awaitDecodeOf(background, BACKGROUND_DECODE_BOUNDS)
        val unsignedFace = underTheBadge()
        assertThat(unsignedFace.pixels.any { it.isNear(IMAGE_GREEN.toArgb()) }).isTrue()
        for (next in PassFaceFixtures.STATUSES) {
            status = next
            composeRule.waitForIdle()
            assertNoInkAdded(underTheBadge(), unsignedFace)
        }
    }

    @Test
    fun theExpiredOverlayDimsAStripAndABackgroundWithTheRestOfTheFace() {
        fun dimmed(colour: Color) = Color.Black.copy(alpha = SCRIM_ALPHA / 255f).compositeOver(colour)
        val strip = PassFaceFixtures.solidPng(375, 144, IMAGE_BLUE)
        show(striped(PassType.Coupon, strip).copy(expirationDate = PassInstant(-1L)))
        awaitDecodeOf(strip, STRIP_WIDTH, STRIP_HEIGHT)

        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.STRIP))
        assertNear(slot.at(2, slot.height / 8), dimmed(IMAGE_BLUE))
        composeRule.onNodeWithText("Expired").assertExists()

        val background = PassFaceFixtures.solidPng(180, 220, IMAGE_GREEN)
        show(eventTicket(mapOf(ImageRole.Background to background)).copy(expirationDate = PassInstant(-1L)))
        awaitDecodeOf(background, BACKGROUND_DECODE_BOUNDS)

        val face = captured(composeRule.onNodeWithTag(FACE))
        assertNear(face.at(face.width / 2, 2), dimmed(IMAGE_GREEN))
        composeRule.onNodeWithText("Expired").assertExists()
    }

    // -- helpers -------------------------------------------------------------------------------

    private fun striped(
        type: PassType,
        strip: ImageBytes,
        fields: PassFields = PassFields(primary = listOf(DEAL)),
    ) = pass(type, fields = fields, images = mapOf(ImageRole.Strip to strip))

    private fun eventTicket(images: Map<ImageRole, ImageBytes>, barcode: Barcode? = null) =
        pass(PassType.EventTicket, fields = PassFields(primary = listOf(DEAL)), barcode = barcode, images = images)

    private companion object {
        val STRIP_STYLES: List<Pair<PassType, Dp>> =
            listOf(
                PassType.EventTicket to EVENT_STRIP_HEIGHT,
                PassType.StoreCard to STRIP_HEIGHT,
                PassType.Coupon to STRIP_HEIGHT,
            )

        val DEAL = field("deal", "Deal", "20% off")

        // Long enough to wrap until its field starts at the strip's top inset and runs on under the strip.
        const val LONG =
            "percent off everything in the autumn collection, this week and the next, in every shop " +
                "and at the market stall on Sundays"

        val BADGE_GROUND = PassFaceFixtures.semantics.signatureBadge.unsignedBackground.toComposeColor()
        val BADGE_INK = PassFaceFixtures.semantics.signatureBadge.unsignedForeground.toComposeColor()
        val SCRIM_ALPHA = PassFaceFixtures.semantics.expiredBadge.scrimAlpha
    }
}

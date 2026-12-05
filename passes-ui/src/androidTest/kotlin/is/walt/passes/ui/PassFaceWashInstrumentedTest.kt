package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import `is`.walt.passes.core.TransitType
import `is`.walt.passes.ui.PassFaceFixtures.GROUND
import `is`.walt.passes.ui.PassFaceFixtures.HOST_SURFACE
import `is`.walt.passes.ui.PassFaceFixtures.INK
import `is`.walt.passes.ui.PassFaceFixtures.LABEL
import `is`.walt.passes.ui.PassFaceFixtures.WASH_GROUND
import `is`.walt.passes.ui.PassFaceFixtures.WASH_INK
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.BACKGROUND_DECODE_BOUNDS
import `is`.walt.passes.ui.internal.FOOTER_HEIGHT
import `is`.walt.passes.ui.internal.FOOTER_WIDTH
import `is`.walt.passes.ui.internal.LOGO_HEIGHT
import `is`.walt.passes.ui.internal.LOGO_MAX_WIDTH
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.STRIP_HEIGHT
import `is`.walt.passes.ui.internal.STRIP_WIDTH
import `is`.walt.passes.ui.internal.THUMBNAIL_HEIGHT
import `is`.walt.passes.ui.internal.THUMBNAIL_WIDTH
import `is`.walt.passes.ui.theme.toComposeColor
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the wash paints on an expired or voided [PassFront], read from pixels on a device: the host's wash in place
 * of every pass colour, images without their colours, and the code panel and the badge as on any face.
 */
@RunWith(AndroidJUnit4::class)
class PassFaceWashInstrumentedTest : PassFaceDeviceTestBase() {

    @Test
    fun aWashedFaceIsPaintedInTheHostsWashAndNoPassColourIsLeftOnIt() {
        for (type in PassType.entries) for (washed in listOf(expired(type), expired(type).copy(voided = true))) {
            show(washed)

            val face = captured(composeRule.onNodeWithTag(FACE))
            val which = "${type.name} voided=${washed.voided}"

            for (corner in face.corners()) assertWithMessage(which).that(corner).isEqualTo(HOST_SURFACE.toArgb())
            assertWithMessage(which).that(face.at(face.width / 2, 2)).isEqualTo(WASH_GROUND.toArgb())
            for (passColour in listOf(GROUND, INK, LABEL)) {
                assertWithMessage(which).that(face.pixels.none { it.isNear(passColour.toArgb()) }).isTrue()
            }
        }
    }

    /** The control: the same face unwashed is in the pass's colours, so the test above reads a wash and not a blank. */
    @Test
    fun showExpiredOverlayOffDrawsAnExpiredPassInItsOwnColours() {
        showExpired = false
        show(expired(PassType.Generic))

        val face = captured(composeRule.onNodeWithTag(FACE))

        assertThat(face.at(face.width / 2, 2)).isEqualTo(GROUND.toArgb())
        assertThat(face.pixels.any { it.isNear(INK.toArgb()) }).isTrue()
        assertThat(face.pixels.any { it.isNear(LABEL.toArgb()) }).isTrue()
        composeRule.onNodeWithTag(PassFaceTags.EXPIRED_LABEL).assertDoesNotExist()
    }

    @Test
    fun everyStringOnAWashedFaceIsInTheWashInk() {
        show(expired(PassType.BoardingPass).copy(transitType = TransitType.Train), userLabel = "Trip home")

        val texts = listOf("Harbour Line", "seat value", "Seat", "LIS", "Lisbon", "OPO", "14C", "Place", "Acme Rail")
        val strings = texts.map { it to captured(composeRule.onNodeWithText(isolated(it), useUnmergedTree = true)) }
        val parts =
            strings +
                PassFaceTags.run { listOf(EXPIRED_LABEL, NAME, LETTER_TILE, ROUTE_LINE) }
                    .map { it to captured(composeRule.onNodeWithTag(it, useUnmergedTree = true)) }

        for ((which, part) in parts) {
            assertWithMessage(which).that(part.pixels.all { it.isWashInkOnItsGround() }).isTrue()
        }
        // The signed name under a user label is in the whole ink too, not a thinned one.
        for ((which, part) in strings + parts.filter { it.first == PassFaceTags.EXPIRED_LABEL }) {
            assertWithMessage(which).that(part.pixels.any { it.isNear(WASH_INK.toArgb()) }).isTrue()
        }
    }

    /** A colour glyph takes no text colour, so issuer text that may hold one is drawn through the ink. */
    @Test
    fun anEmojiInIssuerTextOrInTheNameLineKeepsNoColourOfItsOwnUnderTheWash() {
        val marked =
            pass(
                organizationName = "$RED_CIRCLE Acme",
                logoText = "$RED_CIRCLE Line",
                fields =
                    PassFields(
                        header = listOf(field("gate"), field("seat", "$RED_CIRCLE Seat", "$RED_CIRCLE 14C")),
                        primary = listOf(field("primary", "Status", "$RED_CIRCLE Valid")),
                    ),
                expirationDate = EXPIRED,
            )
        val issuerTexts = listOf("$RED_CIRCLE Line", "$RED_CIRCLE Seat", "$RED_CIRCLE 14C", "$RED_CIRCLE Valid")
        fun parts() =
            issuerTexts.map { captured(composeRule.onNodeWithText(isolated(it), useUnmergedTree = true)) } +
                captured(composeRule.onNodeWithTag(PassFaceTags.NAME, useUnmergedTree = true))

        // The control: unwashed, this device draws the glyph in a red of its own in every one of them.
        showExpired = false
        show(marked, userLabel = "$RED_CIRCLE Mine")
        for (part in parts()) assertThat(part.pixels.any { it.isEmojiRed() }).isTrue()

        showExpired = true
        composeRule.waitForIdle()
        for (part in parts()) {
            assertThat(part.pixels.none { it.isEmojiRed() }).isTrue()
            assertThat(part.pixels.all { it.isWashInkOnItsGround() }).isTrue()
            // The letters beside the glyph are still in the whole ink.
            assertThat(part.pixels.any { it.isNear(WASH_INK.toArgb()) }).isTrue()
        }
    }

    @Test
    fun aWashedFacesImagesAreDrawnWithoutTheirColoursInTheirSlots() {
        val logo = PassFaceFixtures.solidPng(120, 30, IMAGE_RED)
        val strip = PassFaceFixtures.solidPng(375, 144, IMAGE_BLUE)
        val thumbnail = PassFaceFixtures.solidPng(80, 100, IMAGE_GREEN)
        val footer = PassFaceFixtures.solidPng(286, 15, IMAGE_RED)
        val cases =
            listOf(
                Triple(PassType.Coupon, ImageRole.Strip to strip, PassFaceTags.STRIP),
                Triple(PassType.Generic, ImageRole.Thumbnail to thumbnail, PassFaceTags.THUMBNAIL),
                Triple(PassType.BoardingPass, ImageRole.Footer to footer, PassFaceTags.FOOTER),
            )
        show(pass(images = mapOf(ImageRole.Logo to logo)))
        awaitDecodeOf(logo, LOGO_MAX_WIDTH, LOGO_HEIGHT)
        show(pass(PassType.Coupon, images = mapOf(ImageRole.Strip to strip)))
        awaitDecodeOf(strip, STRIP_WIDTH, STRIP_HEIGHT)
        show(pass(images = mapOf(ImageRole.Thumbnail to thumbnail)))
        awaitDecodeOf(thumbnail, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
        show(pass(PassType.BoardingPass, images = mapOf(ImageRole.Footer to footer)))
        awaitDecodeOf(footer, FOOTER_WIDTH, FOOTER_HEIGHT)

        for ((type, image, tag) in cases) {
            // No field: a primary field would stand over the strip.
            val images = mapOf(ImageRole.Logo to logo, image)
            val coloured = pass(type, fields = PassFields(), images = images, expirationDate = EXPIRED)
            for (slotTag in listOf(PassFaceTags.LOGO, tag)) {
                showExpired = false
                show(coloured)
                val unwashed = captured(composeRule.onNodeWithTag(slotTag))
                showExpired = true
                composeRule.waitForIdle()
                val washed = captured(composeRule.onNodeWithTag(slotTag))
                val which = "${type.name} $slotTag"
                val middle = washed.at(washed.width / 2, washed.height / 2)

                assertWithMessage(which).that(unwashed.at(unwashed.width / 2, unwashed.height / 2).isGrey()).isFalse()
                assertWithMessage(which).that(middle.isGrey()).isTrue()
                assertWithMessage(which).that(middle.isNear(WASH_GROUND.toArgb())).isFalse()
                // Every pixel of the slot is the image's grey or the wash ground beside it: none kept a colour.
                assertWithMessage(which)
                    .that(washed.pixels.all { it.isGrey() || it.isABlendOf(WASH_GROUND.toArgb(), middle) })
                    .isTrue()
            }
        }
    }

    @Test
    fun aWashedEventTicketDrawsNoBackgroundAndItsThumbnailWithoutColour() {
        val background = PassFaceFixtures.solidPng(180, 220, IMAGE_GREEN)
        val thumbnail = PassFaceFixtures.solidPng(80, 100, IMAGE_BLUE)
        val images = mapOf(ImageRole.Background to background, ImageRole.Thumbnail to thumbnail)
        val ticket = pass(PassType.EventTicket, images = images, expirationDate = EXPIRED)
        showExpired = false
        show(ticket)
        awaitDecodeOf(background, BACKGROUND_DECODE_BOUNDS)
        awaitDecodeOf(thumbnail, THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT)
        assertThat(captured(composeRule.onNodeWithTag(FACE)).pixels.any { it.isNear(IMAGE_GREEN.toArgb()) }).isTrue()

        showExpired = true
        composeRule.waitForIdle()
        val face = captured(composeRule.onNodeWithTag(FACE))
        val slot = captured(composeRule.onNodeWithTag(PassFaceTags.THUMBNAIL))

        composeRule.onNodeWithTag(PassFaceTags.BACKGROUND).assertDoesNotExist()
        assertThat(face.at(face.width / 2, 2)).isEqualTo(WASH_GROUND.toArgb())
        assertThat(face.pixels.none { it.isNear(IMAGE_GREEN.toArgb()) || it.isNear(IMAGE_BLUE.toArgb()) }).isTrue()
        assertThat(slot.at(slot.width / 2, slot.height / 2).isGrey()).isTrue()
    }

    @Test
    fun onAWashedFaceTheCodePanelIsWhiteWithBlackInkAndTheBadgeKeepsItsColours() {
        show(expired(PassType.Generic).copy(barcode = qr(altText = "ALT 123")))

        val panel = captured(composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL))
        val altText = captured(composeRule.onNodeWithText(isolated("ALT 123"), useUnmergedTree = true))
        val badge = captured(composeRule.onNodeWithTag(PassFaceTags.BADGE))

        assertThat(panel.at(panel.width / 2, 3)).isEqualTo(Color.White.toArgb())
        assertThat(panel.pixels.any { it == Color.Black.toArgb() }).isTrue()
        assertThat(altText.pixels.any { it.isNear(Color.Black.toArgb()) }).isTrue()
        assertThat(badge.at(badge.width / 2, 2)).isEqualTo(BADGE_GROUND.toArgb())
        assertThat(badge.pixels.any { it.isNear(BADGE_INK.toArgb()) }).isTrue()
    }

    private fun expired(type: PassType) =
        pass(
            type = type,
            logoText = "Harbour Line",
            fields =
                PassFields(
                    header = listOf(field("gate"), field("seat")),
                    primary = listOf(field("from", "Lisbon", "LIS"), field("to", "Porto", "OPO")),
                    secondary = listOf(field("place", "Place", "14C")),
                    auxiliary = listOf(field("coach", "Coach", "7")),
                ),
            expirationDate = EXPIRED,
        )

    private fun show(pass: Pass, userLabel: String?) {
        label = userLabel
        show(pass)
    }

    /** The red a colour font fills its red circle with, which no fixture colour and no wash blend comes near. */
    private fun Int.isEmojiRed(): Boolean =
        channels().let { (red, green, blue) -> red > 170 && green < 110 && blue < 110 }

    private fun Int.isWashInkOnItsGround(): Boolean = isABlendOf(WASH_GROUND.toArgb(), WASH_INK.toArgb())

    private companion object {
        // U+1F534, a red circle: in every emoji font since the first, and one flat colour.
        const val RED_CIRCLE = "\uD83D\uDD34"

        // Before the fixed now of these tests.
        val EXPIRED = PassInstant(-1L)

        val BADGE_GROUND = PassFaceFixtures.semantics.signatureBadge.unsignedBackground.toComposeColor()
        val BADGE_INK = PassFaceFixtures.semantics.signatureBadge.unsignedForeground.toComposeColor()
    }
}

/** The standalone overlay's scrim, which stays black in every theme, read from pixels on a device. */
@RunWith(AndroidJUnit4::class)
class ExpiredOverlayInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun theOverlayDimsWhatItCoversWithBlackAtTheHostsStrength() {
        composeRule.setContent {
            PassFaceHost {
                Box(Modifier.size(240.dp).background(GROUND).testTag(COVERED)) {
                    ExpiredOverlay(ExpiredOverlayState.Expired(PassInstant(0L)))
                }
            }
        }

        val covered = captured(composeRule.onNodeWithTag(COVERED))
        val strength = PassFaceFixtures.semantics.expiredBadge.scrimAlpha / 255f
        val dimmed = Color.Black.copy(alpha = strength).compositeOver(GROUND).toArgb()

        for (corner in covered.corners()) assertThat(corner.isNear(dimmed, tolerance = 2)).isTrue()
        // The pill, in the host's pill colours, at the middle.
        val pill = PassFaceFixtures.semantics.expiredBadge.pillBackground.toComposeColor().toArgb()
        assertThat(covered.pixels.any { it == pill }).isTrue()
    }

    private companion object {
        const val COVERED = "covered"
    }
}

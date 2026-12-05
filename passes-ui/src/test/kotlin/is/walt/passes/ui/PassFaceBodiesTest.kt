package `is`.walt.passes.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.TextAlignment
import `is`.walt.passes.core.TransitType
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.FOOTER_HEIGHT
import `is`.walt.passes.ui.internal.FOOTER_WIDTH
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.ROUTE_LINE_MIN_WIDTH
import `is`.walt.passes.ui.internal.THUMBNAIL_HEIGHT
import `is`.walt.passes.ui.internal.THUMBNAIL_WIDTH
import `is`.walt.passes.ui.internal.faceImageBounds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What [PassFront] draws for a boarding pass and a generic pass, as ADR 0003's face amendment sets them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Suppress("LargeClass")
class PassFaceBodiesTest : PassFaceTestBase() {

    override val cache = PassImageCache()

    // -- A boarding pass's route ---------------------------------------------------------------

    @Test
    fun originAndDestinationSitAtTheRowsEndsUnderTheirLabelsWithTheLineBetween() {
        show(boarding())

        val content = boundsOf(PassFaceTags.NAME)
        val origin = boundsOfText("LIS")
        val destination = boundsOfText("OPO")
        val line = boundsOf(PassFaceTags.ROUTE_LINE)

        assertThat(origin.left).isWithin(1f).of(content.left)
        assertThat(destination.right).isWithin(1f).of(content.right)
        assertThat(boundsOfText("Lisbon").left).isWithin(1f).of(content.left)
        assertThat(boundsOfText("Lisbon").bottom).isAtMost(origin.top)
        assertThat(boundsOfText("Porto").right).isWithin(1f).of(content.right)
        assertThat(boundsOfText("Porto").bottom).isAtMost(destination.top)
        assertThat(line.left).isAtLeast(origin.right - 1f)
        assertThat(line.right).isAtMost(destination.left + 1f)
        assertThat(line.width).isAtLeast(px(ROUTE_LINE_MIN_WIDTH) - 1f)
    }

    @Test
    fun originAndDestinationAreDrawnInTheHostsDisplaySize() {
        show(boarding(route().copy(secondary = listOf(field("seat", value = "14C")))))

        assertThat(lineHeightOf("LIS")).isAtLeast(px(DISPLAY_LARGE))
        assertThat(lineHeightOf("OPO")).isEqualTo(lineHeightOf("LIS"))
        assertThat(lineHeightOf("14C")).isLessThan(px(DISPLAY_LARGE) / 2)
    }

    @Test
    fun originAndDestinationShareTheLargestSizeThatHoldsBothOnOneLine() {
        show(boarding())
        val display = lineHeightOf("LIS")

        shown = boarding(route(origin = "Lisboa"))
        composeRule.waitForIdle()

        for (value in listOf("Lisboa", "OPO")) {
            assertWithMessage(value).that(layoutOfText(value).lineCount).isEqualTo(1)
            assertWithMessage(value).that(layoutOfText(value).isCut()).isFalse()
        }
        assertThat(lineHeightOf("Lisboa")).isLessThan(display)
        assertThat(lineHeightOf("OPO")).isEqualTo(lineHeightOf("Lisboa"))
    }

    @Test
    fun valuesTooLongForAnySizeWrapInTheirHalvesAndAreNotCut() {
        show(boarding(route("Lisboa Santa Apolónia", "Porto Campanhã"), barcode = qr()))

        val content = boundsOf(PassFaceTags.NAME)
        val half = (content.width - px(ROUTE_LINE_MIN_WIDTH)) / 2

        for (value in listOf("Lisboa Santa Apolónia", "Porto Campanhã")) {
            assertWithMessage(value).that(layoutOfText(value).lineCount).isGreaterThan(1)
            assertWithMessage(value).that(layoutOfText(value).isCut()).isFalse()
            assertWithMessage(value).that(boundsOfText(value).width).isAtMost(half + 1f)
        }
        assertThat(boundsOf(PassFaceTags.ROUTE_LINE).width).isAtLeast(px(ROUTE_LINE_MIN_WIDTH) - 1f)
        assertNothingLeavesTheFace()
    }

    /** The line's place follows from the values alone: on the baseline their last lines share. */
    @Test
    fun whenOneValueWrapsBothTakeTheSmallestSizeOnOneBaselineAndTheLineSitsOnIt() {
        show(boarding(route(destination = "Vila Nova de Gaia")))

        val origin = baselineOf("LIS")

        assertThat(layoutOfText("Vila Nova de Gaia").lineCount).isGreaterThan(1)
        assertThat(lineHeightOf("LIS")).isWithin(2f).of(lineHeightOf("Vila Nova de Gaia"))
        assertThat(lineHeightOf("LIS")).isWithin(1f).of(px(HEADLINE_SMALL_NATURAL_LINE))
        assertThat(baselineOf("Vila Nova de Gaia")).isWithin(1f).of(origin)
        assertThat(boundsOf(PassFaceTags.ROUTE_LINE).bottom).isWithin(1f).of(origin)
    }

    /** A host may cap the face's height: the route is cut to the space it is given, as every other field is. */
    @Test
    fun inAFaceOfCappedHeightTheRouteStaysUnderTheBadge() {
        val long = "Lisboa Santa Apolónia ".repeat(60).trim()

        show(boarding(route(origin = long)), height = 420.dp)

        val badge = boundsOf(PassFaceTags.BADGE)
        for (part in listOf(boundsOfText(long), boundsOfText("Lisbon"), boundsOfText("OPO"))) {
            assertThat(part.top).isAtLeast(badge.bottom)
        }
        assertThat(boundsOf(PassFaceTags.ROUTE_LINE).top).isAtLeast(badge.bottom)
    }

    /** The route hands each cell its value: the text `pass.strings` gives, which is also the text it is sized from. */
    @Test
    fun theRouteDrawsAndSizesEachValueAsPassStringsGivesIt() {
        val keys = route("THE_ORIGIN_OF_THIS_JOURNEY", "THE_DESTINATION_OF_THIS_JOURNEY")
        val strings = mapOf("THE_ORIGIN_OF_THIS_JOURNEY" to "LIS", "THE_DESTINATION_OF_THIS_JOURNEY" to "OPO")

        show(boarding(keys).copy(locales = mapOf(PassLocale("en") to LocalizedStrings(strings))))

        for (key in strings.keys) composeRule.onNodeWithText(isolated(key)).assertDoesNotExist()
        for (value in strings.values) {
            assertWithMessage(value).that(layoutOfText(value).lineCount).isEqualTo(1)
            assertWithMessage(value).that(lineHeightOf(value)).isAtLeast(px(DISPLAY_LARGE))
        }
    }

    /** The shared size is measured apart from the two texts, so it must follow the font scale as they do. */
    @Test
    fun atTwiceTheFontScaleOriginAndDestinationStillShareOneSizeUncut() {
        show(boarding(route(origin = "Lisboa"), barcode = qr()), width = 320.dp, fontScale = 2f)

        assertThat(lineHeightOf("OPO")).isWithin(2f).of(lineHeightOf("Lisboa"))
        assertThat(layoutOfText("OPO").lineCount).isEqualTo(1)
        for (value in listOf("Lisboa", "OPO")) assertWithMessage(value).that(layoutOfText(value).isCut()).isFalse()
        assertNothingLeavesTheFace()
    }

    @Test
    fun withOnePrimaryFieldABoardingPassDrawsItAloneWithNoLine() {
        show(boarding(PassFields(primary = listOf(field("from", "Lisbon", "LIS")))))

        composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE).assertDoesNotExist()
        assertThat(boundsOfText("LIS").left).isWithin(1f).of(boundsOf(PassFaceTags.NAME).left)
        assertThat(lineHeightOf("LIS")).isAtLeast(px(DISPLAY_LARGE))
    }

    @Test
    fun aBoardingPassDrawsItsFirstTwoPrimaryFieldsAndNoMore() {
        val third = field("via", "Via", "MAD")

        show(boarding(route().let { it.copy(primary = it.primary + third) }))

        composeRule.onNodeWithText(isolated("OPO")).assertExists()
        composeRule.onNodeWithText(isolated("MAD")).assertDoesNotExist()
    }

    @Test
    fun everyTransitTypeDrawsTheLineAndSoDoesABoardingPassThatStatesNone() {
        show(boarding())

        for (transit in TransitType.entries + null) {
            shown = boarding(transit = transit)
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE).assertExists()
        }
    }

    @Test
    fun theLineSaysNothingToTalkBack() {
        show(boarding())

        val line = composeRule.onNodeWithTag(PassFaceTags.ROUTE_LINE, useUnmergedTree = true).fetchSemanticsNode()

        assertThat(line.config.getOrNull(SemanticsProperties.ContentDescription)).isNull()
        assertThat(line.texts()).isEmpty()
    }

    @Test
    fun inARightToLeftLayoutTheRouteRunsFromTheRight() {
        show(boarding(), direction = LayoutDirection.Rtl)

        val content = boundsOf(PassFaceTags.NAME)
        val line = boundsOf(PassFaceTags.ROUTE_LINE)

        assertThat(boundsOfText("LIS").right).isWithin(1f).of(content.right)
        assertThat(boundsOfText("OPO").left).isWithin(1f).of(content.left)
        assertThat(line.left).isAtLeast(boundsOfText("OPO").right - 1f)
        assertThat(line.right).isAtMost(boundsOfText("LIS").left + 1f)
    }

    // -- A boarding pass's footer --------------------------------------------------------------

    @Test
    fun theFooterSitsUnderTheFieldsAndAboveTheCodeInsideTheFacesInsets() {
        val fields = route().copy(auxiliary = listOf(field("seat")))
        show(boarding(fields, images = mapOf(ImageRole.Footer to FOOTER), barcode = qr()))
        awaitDecodeOf(FOOTER, cache, footerBounds())

        val content = boundsOf(PassFaceTags.NAME)
        val footer = boundsOf(PassFaceTags.FOOTER)

        assertThat(footer.height).isWithin(1f).of(px(FOOTER_HEIGHT))
        assertThat(footer.top).isAtLeast(boundsOfText("seat value").bottom)
        assertThat(footer.bottom).isAtMost(boundsOf(PassFaceTags.CODE_PANEL).top)
        assertThat(footer.left).isAtLeast(content.left - 1f)
        assertThat(footer.right).isAtMost(content.right + 1f)
        assertThat(telemetry.refusals).isEmpty()
    }

    @Test
    fun aBoardingPassWithNoCodeDrawsItsFooterAboveTheFoot() {
        show(boarding(images = mapOf(ImageRole.Footer to FOOTER), barcode = null))

        val footer = boundsOf(PassFaceTags.FOOTER)

        assertThat(footer.bottom).isAtMost(boundsOf(PassFaceTags.FOOT).top)
    }

    /** Its width is the face's: with none to fill it takes none from its picture, and lays out as a refused one. */
    @Test
    fun inAHostThatGivesNoWidthBoundAFooterTakesNoSizeFromItsPicture() {
        var footer by mutableStateOf(PassFaceFixtures.notAPng())
        composeRule.setContent {
            PassFaceHost {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    val shown = boarding(images = mapOf(ImageRole.Footer to footer), barcode = qr())
                    PassFront(shown, status, telemetry, Modifier.testTag(FACE), nowEpochMillis = 0L, imageCache = cache)
                }
            }
        }
        awaitRefusals(1)
        val refused = allNodes().map { it.describe() }

        footer = FOOTER
        awaitDecodeOf(FOOTER, cache, footerBounds())

        assertThat(allNodes().map { it.describe() }).isEqualTo(refused)
        assertThat(boundsOf(PassFaceTags.FOOTER).width).isEqualTo(0f)
    }

    @Test
    fun aBoardingPassWithNoFooterKeepsNoSlotForOne() {
        show(boarding(barcode = qr()))

        composeRule.onNodeWithTag(PassFaceTags.FOOTER).assertDoesNotExist()
    }

    // -- A generic pass's primary field and thumbnail ------------------------------------------

    @Test
    fun theThumbnailSitsAtTheEndOfTheFirstPrimaryFieldWhichEndsLevelWithIt() {
        show(generic(images = mapOf(ImageRole.Thumbnail to THUMBNAIL)))
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())

        val content = boundsOf(PassFaceTags.NAME)
        val thumbnail = boundsOf(PassFaceTags.THUMBNAIL)
        val value = boundsOfText("Sam Reyes")

        assertThat(thumbnail.width).isWithin(1f).of(px(THUMBNAIL_WIDTH))
        assertThat(thumbnail.height).isWithin(1f).of(px(THUMBNAIL_HEIGHT))
        assertThat(thumbnail.right).isWithin(1f).of(content.right)
        assertThat(thumbnail.top).isAtLeast(boundsOf(PassFaceTags.BADGE).bottom)
        assertThat(value.bottom).isWithin(1f).of(thumbnail.bottom)
        assertThat(value.right).isAtMost(thumbnail.left)
        assertThat(value.left).isWithin(1f).of(content.left)
        assertThat(telemetry.refusals).isEmpty()
    }

    @Test
    fun theFirstPrimaryFieldIsInTheDisplaySizeAndLaterOnesStackUnderItInTheRegularOne() {
        val primary = listOf(field("holder", "Holder", "Sam Reyes"), field("plan", "Plan", "Annual"))
        val fields = PassFields(primary = primary)
        show(generic(fields, images = mapOf(ImageRole.Thumbnail to THUMBNAIL)))

        val content = boundsOf(PassFaceTags.NAME)

        assertThat(lineHeightOf("Sam Reyes")).isAtLeast(px(HEADLINE_LARGE))
        assertThat(lineHeightOf("Annual")).isLessThan(lineHeightOf("Sam Reyes"))
        assertThat(boundsOfText("Plan").top).isAtLeast(boundsOf(PassFaceTags.THUMBNAIL).bottom)
        assertThat(boundsOfText("Annual").left).isWithin(1f).of(content.left)
    }

    @Test
    fun withNoThumbnailThePrimaryFieldHasTheWholeRow() {
        val stated = PassField("holder", "Holder", "Sam Reyes", TextAlignment.Right)
        show(generic(PassFields(primary = listOf(stated))))

        composeRule.onNodeWithTag(PassFaceTags.THUMBNAIL).assertDoesNotExist()
        assertThat(boundsOfText("Sam Reyes").right)
            .isWithin(1f).of(boundsOf(PassFaceTags.NAME).right)
    }

    @Test
    fun aThumbnailWithNoPrimaryFieldStillSitsAtTheRowsEnd() {
        show(generic(PassFields(), images = mapOf(ImageRole.Thumbnail to THUMBNAIL)))

        assertThat(boundsOf(PassFaceTags.THUMBNAIL).right)
            .isWithin(1f).of(boundsOf(PassFaceTags.NAME).right)
    }

    @Test
    fun aLongPrimaryValueWrapsBesideTheThumbnailAndIsNotCut() {
        val long = "Samantha Reyes-Villanueva of the Harbour Line"
        show(generic(PassFields(primary = listOf(field("holder", "Holder", long))), barcode = qr(), images = THUMB))

        val value = layoutOfText(long)

        assertThat(value.lineCount).isGreaterThan(1)
        assertThat(value.isCut()).isFalse()
        assertThat(boundsOfText(long).right).isAtMost(boundsOf(PassFaceTags.THUMBNAIL).left)
        assertNothingLeavesTheFace()
    }

    @Test
    fun inARightToLeftLayoutTheThumbnailIsOnTheLeft() {
        show(generic(images = THUMB), direction = LayoutDirection.Rtl)

        val content = boundsOf(PassFaceTags.NAME)

        assertThat(boundsOf(PassFaceTags.THUMBNAIL).left).isWithin(1f).of(content.left)
        assertThat(boundsOfText("Sam Reyes").right).isWithin(1f).of(content.right)
    }

    @Test
    fun atTwiceTheFontScaleAGenericFaceWithAThumbnailCutsNoTextAndStaysInItsShape() {
        val fields =
            PassFields(
                header = listOf(field("branch", "Branch", "Harbour")),
                primary = listOf(field("holder", "Holder", "Sam Reyes")),
                secondary = listOf("Card" to "0417", "Joined" to "2021", "Plan" to "Annual")
                    .map { (label, value) -> field(label, label, value) },
            )

        show(generic(fields, barcode = qr(), images = THUMB), width = 320.dp, fontScale = 2f)

        assertNothingLeavesTheFace()
        for (layout in allNodes().mapNotNull { it.textLayout() }) {
            assertWithMessage(layout.layoutInput.text.text).that(layout.isCut()).isFalse()
        }
    }

    // -- Both images: which style, what a refusal leaves, what they may not cover --------------

    /** An event ticket's thumbnail is drawn only without a strip, which `PassFaceStripTest` holds. */
    @Test
    fun onlyABoardingPassHasAFooterSlotAndOnlyAGenericPassOrAnEventTicketAThumbnailSlot() {
        val images = mapOf(ImageRole.Footer to FOOTER, ImageRole.Thumbnail to THUMBNAIL)
        show(pass(images = images))

        for (type in PassType.entries) {
            shown = pass(type = type, fields = route(), images = images)
            composeRule.waitForIdle()

            val drawn = PassFaceTags.run { listOf(FOOTER, THUMBNAIL, ROUTE_LINE) }.filter(::isDrawn)
            val expected =
                when (type) {
                    PassType.BoardingPass -> listOf(PassFaceTags.FOOTER, PassFaceTags.ROUTE_LINE)
                    PassType.Generic, PassType.EventTicket -> listOf(PassFaceTags.THUMBNAIL)
                    else -> emptyList()
                }
            assertWithMessage(type.name).that(drawn).isEqualTo(expected)
        }
    }

    @Test
    fun aFooterOrThumbnailItsStyleDrawsIsDecoded() {
        show(boarding(images = mapOf(ImageRole.Footer to PassFaceFixtures.notAPng(1))))
        awaitDecodesAskedFor()
        assertThat(telemetry.refusals).containsExactly(ImageDecodeRejection.NotPng)

        shown = generic(images = mapOf(ImageRole.Thumbnail to PassFaceFixtures.notAPng(2)))
        awaitDecodesAskedFor()
        assertThat(telemetry.refusals).hasSize(2)
    }

    /** Each second image has the first one's header and no picture: its slot is sized the same, then it is refused. */
    @Test
    fun aRefusedFooterOrThumbnailLeavesItsSlotEmptyAndMovesNothing() {
        val faces =
            listOf<(ImageBytes) -> Pass>(
                { boarding(route().copy(auxiliary = listOf(field("seat"))), mapOf(ImageRole.Footer to it), qr()) },
                { generic(images = mapOf(ImageRole.Thumbnail to it), barcode = qr()) },
            )
        val images = listOf(FOOTER to footerBounds(), THUMBNAIL to thumbnailBounds())
        val refused = listOf(PassFaceFixtures.headerOnlyPng(286, 15), PassFaceFixtures.headerOnlyPng(80, 100))
        show(pass())

        faces.forEachIndexed { index, face ->
            val (drawn, bounds) = images[index]
            shown = face(drawn)
            awaitDecodeOf(drawn, cache, bounds)
            val withImage = allNodes().map { it.describe() }

            shown = face(refused[index])
            awaitRefusals(index + 1)

            assertThat(allNodes().map { it.describe() }).isEqualTo(withImage)
        }
        assertThat(telemetry.refusals.distinct()).containsExactly(ImageDecodeRejection.Malformed)
    }

    @Test
    fun anImageDeclaringMoreThanTheCeilingIsRefusedAndTheFaceStaysInItsShape() {
        val oversized = PassFaceFixtures.headerOnlyPng(16_000, 5_000)
        show(boarding(images = mapOf(ImageRole.Footer to oversized), barcode = qr()))
        awaitRefusals(1)
        assertNothingLeavesTheFace()

        shown = generic(images = mapOf(ImageRole.Thumbnail to oversized), barcode = qr())
        awaitRefusals(2)
        assertNothingLeavesTheFace()

        assertThat(telemetry.refusals.distinct()).containsExactly(ImageDecodeRejection.ExceedsArea)
    }

    @Test
    fun neitherImageSlotOverlapsTheNameLineTheBadgeOrTheCodePanel() {
        show(boarding(images = mapOf(ImageRole.Footer to FOOTER), barcode = qr()))
        assertNoOverlapWithTheKernelsSlots(PassFaceTags.FOOTER)

        shown = generic(images = THUMB, barcode = qr())
        composeRule.waitForIdle()
        assertNoOverlapWithTheKernelsSlots(PassFaceTags.THUMBNAIL)
    }

    @Test
    fun theFooterAndTheThumbnailAreSilentToTalkBack() {
        show(boarding(images = mapOf(ImageRole.Footer to FOOTER)))
        awaitDecodeOf(FOOTER, cache, footerBounds())
        assertThat(contentDescriptions()).isEmpty()

        shown = generic(images = THUMB)
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())
        assertThat(contentDescriptions()).isEmpty()
    }

    @Test
    fun aFaceWithAFooterOrAThumbnailIsTheSameAtEverySignatureStatus() {
        show(boarding(images = mapOf(ImageRole.Footer to FOOTER), barcode = qr()))
        awaitDecodeOf(FOOTER, cache, footerBounds())
        assertOneFaceAtEveryStatus()

        shown = generic(images = THUMB, barcode = qr())
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())
        assertOneFaceAtEveryStatus()

        assertThat(telemetry.refusals).isEmpty()
    }

    // -- helpers -------------------------------------------------------------------------------

    private fun route(origin: String = "LIS", destination: String = "OPO") =
        PassFields(primary = listOf(field("from", "Lisbon", origin), field("to", "Porto", destination)))

    private fun boarding(
        fields: PassFields = route(),
        images: Map<ImageRole, ImageBytes> = emptyMap(),
        barcode: Barcode? = null,
        transit: TransitType? = TransitType.Train,
    ) = pass(PassType.BoardingPass, fields = fields, barcode = barcode, images = images, transitType = transit)

    private fun generic(
        fields: PassFields = PassFields(primary = listOf(field("holder", "Holder", "Sam Reyes"))),
        images: Map<ImageRole, ImageBytes> = emptyMap(),
        barcode: Barcode? = null,
    ) = pass(PassType.Generic, fields = fields, barcode = barcode, images = images)

    private fun footerBounds() = faceImageBounds(FOOTER_WIDTH, FOOTER_HEIGHT, composeRule.density)

    private fun thumbnailBounds() = faceImageBounds(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT, composeRule.density)

    /** Where the baseline of [text]'s last line lies on the screen. */
    private fun baselineOf(text: String): Float =
        boundsOfText(text).top + layoutOfText(text).lastBaseline

    private companion object {
        // Sizes of the default Material scale, which PassFaceHost leaves as it is.
        val DISPLAY_LARGE = 57.dp
        val HEADLINE_LARGE = 32.dp

        // A line of the display style drawn at headlineSmall's 24 sp: as tall as the font asks, 28.5 dp.
        val HEADLINE_SMALL_NATURAL_LINE = 28.5.dp

        val FOOTER = PassFaceFixtures.solidPng(286, 15, Color.Magenta)
        val THUMBNAIL = PassFaceFixtures.solidPng(80, 100, Color.Cyan)
        val THUMB = mapOf(ImageRole.Thumbnail to THUMBNAIL)
    }
}

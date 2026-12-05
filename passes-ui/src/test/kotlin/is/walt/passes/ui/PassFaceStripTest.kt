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
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.TextAlignment
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.BACKGROUND_DECODE_BOUNDS
import `is`.walt.passes.ui.internal.EVENT_STRIP_HEIGHT
import `is`.walt.passes.ui.internal.FACE_ROW_GAP
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.STRIP_HEIGHT
import `is`.walt.passes.ui.internal.STRIP_WIDTH
import `is`.walt.passes.ui.internal.THUMBNAIL_HEIGHT
import `is`.walt.passes.ui.internal.THUMBNAIL_WIDTH
import `is`.walt.passes.ui.internal.faceImageBounds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What [PassFront] draws for an event ticket, a store card and a coupon, as ADR 0003's face amendment sets them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Suppress("LargeClass")
class PassFaceStripTest : PassFaceTestBase() {

    override val cache = PassImageCache()

    // -- The strip and the primary field over it -----------------------------------------------

    @Test
    fun theStripRunsFromEdgeToEdgeOfTheFaceUnderTheBadgeAsHighAsItsStylesBox() {
        show(pass())

        for ((type, height) in STRIP_STYLES) {
            shown = striped(type)
            composeRule.waitForIdle()

            val face = boundsOf(FACE)
            val strip = boundsOf(PassFaceTags.STRIP)

            assertWithMessage(type.name).that(strip.left).isWithin(1f).of(face.left)
            assertWithMessage(type.name).that(strip.right).isWithin(1f).of(face.right)
            assertWithMessage(type.name).that(strip.height).isWithin(1f).of(px(height))
            // The badge's bounds are its text's, inside its pill, so the gap reads a little over a row's.
            assertWithMessage(type.name)
                .that(strip.top - boundsOf(PassFaceTags.BADGE).bottom)
                .isAtLeast(px(FACE_ROW_GAP))
        }
    }

    @Test
    fun theFirstPrimaryFieldStandsOverTheStripsFootInDisplayTypeInsideTheFacesInsets() {
        show(pass())

        for ((type, _) in STRIP_STYLES) {
            shown = striped(type)
            composeRule.waitForIdle()

            val content = boundsOf(PassFaceTags.NAME)
            val strip = boundsOf(PassFaceTags.STRIP)
            val value = boundsOfText("20% off")

            assertWithMessage(type.name).that(value.left).isWithin(1f).of(content.left)
            assertWithMessage(type.name).that(strip.bottom - value.bottom).isWithin(1f).of(px(TEXT_INSET))
            assertWithMessage(type.name).that(boundsOfText("Deal").bottom).isAtMost(value.top)
            assertWithMessage(type.name).that(boundsOfText("Deal").top).isAtLeast(strip.top)
            assertWithMessage(type.name).that(lineHeightOf("20% off")).isWithin(1f).of(px(DISPLAY_SMALL_LINE))
        }
    }

    @Test
    fun aPrimaryFieldOverAStripIsOneItemForTalkBackItsLabelThenItsValue() {
        show(striped(PassType.Coupon))

        val cell = composeRule.onNodeWithText(isolated("20% off")).fetchSemanticsNode()

        assertThat(cell.texts()).containsExactly(isolated("Deal"), isolated("20% off")).inOrder()
    }

    @Test
    fun aPrimaryFieldOverAStripTakesTheAlignmentItStates() {
        val stated = PassField("deal", "Deal", "20% off", TextAlignment.Right)
        show(striped(PassType.StoreCard, PassFields(primary = listOf(stated))))

        assertThat(boundsOfText("20% off").right).isWithin(1f).of(boundsOf(PassFaceTags.NAME).right)
    }

    @Test
    fun primaryFieldsAfterTheFirstStackUnderTheStripInTheRegularSize() {
        show(pass())

        for ((type, height) in STRIP_STYLES) {
            shown = striped(type, PassFields(primary = listOf(DEAL, field("until", "Until", "Friday"))))
            composeRule.waitForIdle()

            val strip = boundsOf(PassFaceTags.STRIP)

            assertWithMessage(type.name).that(strip.height).isWithin(1f).of(px(height))
            assertWithMessage(type.name).that(boundsOfText("Until").top).isAtLeast(strip.bottom)
            assertWithMessage(type.name).that(lineHeightOf("Friday")).isWithin(1f).of(px(HEADLINE_SMALL_LINE))
            assertWithMessage(type.name)
                .that(boundsOfText("Friday").left)
                .isWithin(1f).of(boundsOf(PassFaceTags.NAME).left)
        }
    }

    @Test
    fun aStripWithNoPrimaryFieldStillTakesItsSlotAboveTheOtherFields() {
        show(striped(PassType.Coupon, PassFields(secondary = listOf(field("shop")))))

        val strip = boundsOf(PassFaceTags.STRIP)

        assertThat(strip.height).isWithin(1f).of(px(STRIP_HEIGHT))
        assertThat(boundsOfText("Shop").top).isAtLeast(strip.bottom)
    }

    /** The strip keeps its box whatever stands over it: a pass cannot buy a taller picture with more text. */
    @Test
    fun aPrimaryValueTooLongForTheStripRunsOnUnderItAndTheStripKeepsItsHeight() {
        val fields = PassFields(primary = listOf(field("deal", "Deal", LONG)), secondary = listOf(field("shop")))
        show(pass())

        for ((type, height) in STRIP_STYLES) {
            shown = striped(type, fields, barcode = qr())
            composeRule.waitForIdle()

            val strip = boundsOf(PassFaceTags.STRIP)
            val value = boundsOfText(LONG)

            assertWithMessage(type.name).that(layoutOfText(LONG).isCut()).isFalse()
            assertWithMessage(type.name).that(strip.height).isWithin(1f).of(px(height))
            assertWithMessage(type.name).that(boundsOfText("Deal").top - strip.top).isWithin(1f).of(px(TEXT_INSET))
            assertWithMessage(type.name).that(value.bottom).isGreaterThan(strip.bottom)
            assertWithMessage(type.name).that(boundsOfText("Shop").top).isAtLeast(value.bottom + px(TEXT_INSET) - 1f)
            assertWithMessage(type.name).that(strip.top).isAtLeast(boundsOf(PassFaceTags.BADGE).bottom)
            assertNothingLeavesTheFace()
        }
    }

    /** The slot is set by the style and the face's width alone: an image's header or its refusal moves nothing. */
    @Test
    fun aRefusedStripOrOneOfAnotherShapeLeavesItsSlotAndTheRestOfTheFaceWhereTheyWere() {
        show(pass())
        var refusals = 0

        for ((type, height) in STRIP_STYLES) {
            val drawn = PassFaceFixtures.solidPng(375, height.value.toInt(), Color.Magenta)
            shown = striped(type, strip = drawn, barcode = qr())
            awaitDecodeOf(drawn, cache, stripBounds(height))
            val withImage = allNodes().map { it.describe() }

            val others = listOf(PassFaceFixtures.headerOnlyPng(100, 1_000), PassFaceFixtures.notAPng(type.ordinal))
            for (refused in others) {
                shown = striped(type, strip = refused, barcode = qr())
                awaitRefusals(++refusals)

                assertWithMessage(type.name).that(allNodes().map { it.describe() }).isEqualTo(withImage)
            }
        }
    }

    @Test
    fun inARightToLeftLayoutThePrimaryFieldStandsAtTheStripsRightAndTheStripStillSpansTheFace() {
        show(striped(PassType.Coupon), direction = LayoutDirection.Rtl)

        val face = boundsOf(FACE)
        val strip = boundsOf(PassFaceTags.STRIP)

        assertThat(strip.left).isWithin(1f).of(face.left)
        assertThat(strip.right).isWithin(1f).of(face.right)
        assertThat(boundsOfText("20% off").right).isWithin(1f).of(boundsOf(PassFaceTags.NAME).right)
        assertThat(boundsOfText("Deal").right).isWithin(1f).of(boundsOf(PassFaceTags.NAME).right)
    }

    /** A host may cap the face's height: the strip is cut to the space it is given, as every other row is. */
    @Test
    fun inAFaceOfCappedHeightTheStripAndItsFieldStayUnderTheBadge() {
        val long = "Twenty percent off ".repeat(60).trim()

        show(striped(PassType.StoreCard, PassFields(primary = listOf(field("deal", "Deal", long)))), height = 300.dp)

        val badge = boundsOf(PassFaceTags.BADGE)
        for (part in listOf(boundsOf(PassFaceTags.STRIP), boundsOfText("Deal"), boundsOfText(long))) {
            assertThat(part.top).isAtLeast(badge.bottom)
        }
    }

    /** A sliver one pixel high, cropped to the slot's height, would ask for a width no layout can hold. */
    @Test
    fun inAHostThatGivesNoWidthBoundAStripTakesNoSizeFromItsPicture() {
        val sliver = PassFaceFixtures.solidPng(1_920, 1, Color.Magenta)
        var strip by mutableStateOf(PassFaceFixtures.notAPng())
        composeRule.setContent {
            PassFaceHost {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    val shown = striped(PassType.StoreCard, strip = strip, barcode = qr())
                    PassFront(shown, status, telemetry, Modifier.testTag(FACE), nowEpochMillis = 0L, imageCache = cache)
                }
            }
        }
        awaitRefusals(1)
        val refused = allNodes().map { it.describe() }

        strip = sliver
        awaitDecodeOf(sliver, cache, stripBounds(STRIP_HEIGHT))

        assertThat(allNodes().map { it.describe() }).isEqualTo(refused)
        assertThat(boundsOf(PassFaceTags.STRIP).width).isEqualTo(0f)
    }

    @Test
    fun atTwiceTheFontScaleAFaceWithAStripCutsNoTextAndStaysInItsShape() {
        val fields =
            PassFields(
                header = listOf(field("until", "Until", "31 Dec")),
                primary = listOf(DEAL),
                secondary = listOf(field("item", "Item", "Tea"), field("shop", "Shop", "Harbour")),
            )
        show(pass(), width = 320.dp, fontScale = 2f)

        for ((type, _) in STRIP_STYLES) {
            shown = striped(type, fields, barcode = qr())
            composeRule.waitForIdle()

            assertNothingLeavesTheFace()
            for (layout in allNodes().mapNotNull { it.textLayout() }) {
                assertWithMessage("${type.name} ${layout.layoutInput.text.text}").that(layout.isCut()).isFalse()
            }
        }
    }

    // -- With no strip -------------------------------------------------------------------------

    @Test
    fun withNoStripTheFirstPrimaryFieldIsAloneInDisplayTypeAndLaterOnesStackUnderIt() {
        show(pass())

        for ((type, _) in STRIP_STYLES) {
            shown = pass(type, fields = PassFields(primary = listOf(DEAL, field("until", "Until", "Friday"))))
            composeRule.waitForIdle()

            val content = boundsOf(PassFaceTags.NAME)

            assertWithMessage(type.name).that(isDrawn(PassFaceTags.STRIP)).isFalse()
            assertWithMessage(type.name).that(lineHeightOf("20% off")).isWithin(1f).of(px(DISPLAY_SMALL_LINE))
            assertWithMessage(type.name).that(boundsOfText("20% off").left).isWithin(1f).of(content.left)
            assertWithMessage(type.name).that(boundsOfText("Deal").top).isAtLeast(boundsOf(PassFaceTags.BADGE).bottom)
            assertWithMessage(type.name).that(boundsOfText("Until").top).isAtLeast(boundsOfText("20% off").bottom)
            assertWithMessage(type.name).that(lineHeightOf("Friday")).isWithin(1f).of(px(HEADLINE_SMALL_LINE))
        }
    }

    @Test
    fun anEventTicketWithNoStripDrawsItsBackgroundAcrossTheWholeFace() {
        show(pass(PassType.EventTicket, barcode = qr(), images = mapOf(ImageRole.Background to BACKGROUND)))
        awaitDecodeOf(BACKGROUND, cache, BACKGROUND_DECODE_BOUNDS)

        assertThat(boundsOf(FACE).holds(boundsOf(PassFaceTags.BACKGROUND))).isTrue()
        assertThat(boundsOf(PassFaceTags.BACKGROUND).holds(boundsOf(FACE))).isTrue()
        assertThat(telemetry.refusals).isEmpty()
    }

    @Test
    fun anEventTicketWithNoStripDrawsItsThumbnailAtTheEndOfItsFirstPrimaryField() {
        show(pass(PassType.EventTicket, fields = PassFields(primary = listOf(DEAL)), images = THUMB))
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())

        val content = boundsOf(PassFaceTags.NAME)
        val thumbnail = boundsOf(PassFaceTags.THUMBNAIL)
        val value = boundsOfText("20% off")

        assertThat(thumbnail.right).isWithin(1f).of(content.right)
        assertThat(thumbnail.top).isAtLeast(boundsOf(PassFaceTags.BADGE).bottom)
        assertThat(value.bottom).isWithin(1f).of(thumbnail.bottom)
        assertThat(value.right).isAtMost(thumbnail.left)
        assertThat(lineHeightOf("20% off")).isWithin(1f).of(px(DISPLAY_SMALL_LINE))
        assertThat(telemetry.refusals).isEmpty()
    }

    @Test
    fun inARightToLeftLayoutAnEventTicketsThumbnailIsOnTheLeft() {
        val fields = PassFields(primary = listOf(DEAL))
        show(pass(PassType.EventTicket, fields = fields, images = THUMB), direction = LayoutDirection.Rtl)

        val content = boundsOf(PassFaceTags.NAME)

        assertThat(boundsOf(PassFaceTags.THUMBNAIL).left).isWithin(1f).of(content.left)
        assertThat(boundsOfText("20% off").right).isWithin(1f).of(content.right)
    }

    // -- Which style draws which image, what a refusal leaves, what they may not cover ---------

    @Test
    fun eachStyleKeepsASlotOnlyForTheImagesItDraws() {
        val all = mapOf(ImageRole.Strip to STRIP, ImageRole.Background to BACKGROUND, ImageRole.Thumbnail to THUMBNAIL)
        val tags = PassFaceTags.run { listOf(STRIP, BACKGROUND, THUMBNAIL) }
        show(pass())

        for (type in PassType.entries) {
            shown = pass(type, images = all)
            composeRule.waitForIdle()
            val withStrip =
                when (type) {
                    PassType.EventTicket, PassType.StoreCard, PassType.Coupon -> listOf(PassFaceTags.STRIP)
                    PassType.Generic -> listOf(PassFaceTags.THUMBNAIL)
                    PassType.BoardingPass -> emptyList()
                }
            assertWithMessage("${type.name} with a strip").that(tags.filter(::isDrawn)).isEqualTo(withStrip)

            shown = pass(type, images = all - ImageRole.Strip)
            composeRule.waitForIdle()
            val withNone =
                when (type) {
                    PassType.EventTicket -> listOf(PassFaceTags.BACKGROUND, PassFaceTags.THUMBNAIL)
                    PassType.Generic -> listOf(PassFaceTags.THUMBNAIL)
                    else -> emptyList()
                }
            assertWithMessage("${type.name} with no strip").that(tags.filter(::isDrawn)).isEqualTo(withNone)
        }
    }

    /** A refusal is the one trace a decode leaves, so the roles a strip rules out hold bytes every decode refuses. */
    @Test
    fun besideAStripDrawnOrRefusedAnEventTicketsBackgroundAndThumbnailAreNeverDecoded() {
        val ruledOut =
            mapOf(
                ImageRole.Background to PassFaceFixtures.notAPng(1),
                ImageRole.Thumbnail to PassFaceFixtures.notAPng(2),
            )
        show(pass(PassType.EventTicket, images = ruledOut + (ImageRole.Strip to EVENT_STRIP)))
        awaitDecodeOf(EVENT_STRIP, cache, stripBounds(EVENT_STRIP_HEIGHT))
        awaitDecodesAskedFor()

        assertThat(telemetry.refusals).isEmpty()

        shown = shown.copy(images = ruledOut + (ImageRole.Strip to PassFaceFixtures.headerOnlyPng(375, 98)))
        awaitRefusals(1)
        awaitDecodesAskedFor()

        assertThat(telemetry.refusals).containsExactly(ImageDecodeRejection.Malformed)
        assertThat(isDrawn(PassFaceTags.BACKGROUND) || isDrawn(PassFaceTags.THUMBNAIL)).isFalse()
    }

    @Test
    fun aStripABackgroundOrAnEventTicketsThumbnailIsDecodedWhereItsStyleDrawsIt() {
        show(pass(PassType.Coupon, images = mapOf(ImageRole.Strip to PassFaceFixtures.notAPng(1))))
        awaitRefusals(1)

        val images =
            mapOf(
                ImageRole.Background to PassFaceFixtures.notAPng(2),
                ImageRole.Thumbnail to PassFaceFixtures.notAPng(3),
            )
        shown = pass(PassType.EventTicket, images = images)
        awaitRefusals(3)
        awaitDecodesAskedFor()

        assertThat(telemetry.refusals.distinct()).containsExactly(ImageDecodeRejection.NotPng)
        assertThat(telemetry.refusals).hasSize(3)
    }

    /** Each second image has a header and no picture: it is refused, and its slot is where the drawn one's was. */
    @Test
    fun aRefusedBackgroundOrThumbnailLeavesAnEventTicketsFaceWhereItWas() {
        val fields = PassFields(primary = listOf(DEAL), secondary = listOf(field("seat")))
        val drawn = mapOf(ImageRole.Background to BACKGROUND, ImageRole.Thumbnail to THUMBNAIL)
        show(pass(PassType.EventTicket, fields = fields, barcode = qr(), images = drawn))
        awaitDecodeOf(BACKGROUND, cache, BACKGROUND_DECODE_BOUNDS)
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())
        val withImages = allNodes().map { it.describe() }

        val refused =
            mapOf(
                ImageRole.Background to PassFaceFixtures.headerOnlyPng(180, 220),
                ImageRole.Thumbnail to PassFaceFixtures.headerOnlyPng(80, 100),
            )
        shown = shown.copy(images = refused)
        awaitRefusals(2)

        assertThat(allNodes().map { it.describe() }).isEqualTo(withImages)
        assertThat(telemetry.refusals.distinct()).containsExactly(ImageDecodeRejection.Malformed)
    }

    @Test
    fun aStripOrABackgroundDeclaringMoreThanTheCeilingIsRefusedAndTheFaceStaysInItsShape() {
        val oversized = PassFaceFixtures.headerOnlyPng(16_000, 5_000)
        show(striped(PassType.StoreCard, strip = oversized, barcode = qr()))
        awaitRefusals(1)
        assertNothingLeavesTheFace()

        shown = pass(PassType.EventTicket, barcode = qr(), images = mapOf(ImageRole.Background to oversized))
        awaitRefusals(2)
        assertNothingLeavesTheFace()

        assertThat(telemetry.refusals.distinct()).containsExactly(ImageDecodeRejection.ExceedsArea)
    }

    /** The background is left out: it lies under the whole face by design, and the device tests hold what covers it. */
    @Test
    fun neitherTheStripNorAnEventTicketsThumbnailOverlapsTheNameLineTheBadgeOrTheCodePanel() {
        show(pass())

        for ((type, _) in STRIP_STYLES) {
            shown = striped(type, barcode = qr())
            composeRule.waitForIdle()
            assertNoOverlapWithTheKernelsSlots(PassFaceTags.STRIP)
        }
        shown = pass(PassType.EventTicket, barcode = qr(), images = THUMB)
        composeRule.waitForIdle()
        assertNoOverlapWithTheKernelsSlots(PassFaceTags.THUMBNAIL)
    }

    @Test
    fun theStripTheBackgroundAndAnEventTicketsThumbnailAreSilentToTalkBack() {
        show(striped(PassType.Coupon))
        awaitDecodeOf(STRIP, cache, stripBounds(STRIP_HEIGHT))
        assertThat(contentDescriptions()).isEmpty()

        shown = pass(PassType.EventTicket, images = THUMB + (ImageRole.Background to BACKGROUND))
        awaitDecodeOf(BACKGROUND, cache, BACKGROUND_DECODE_BOUNDS)
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())
        assertThat(contentDescriptions()).isEmpty()
    }

    @Test
    fun aFaceWithAStripOrWithABackgroundAndAThumbnailIsTheSameAtEverySignatureStatus() {
        show(striped(PassType.StoreCard, barcode = qr()))
        awaitDecodeOf(STRIP, cache, stripBounds(STRIP_HEIGHT))
        assertOneFaceAtEveryStatus()

        shown = pass(PassType.EventTicket, barcode = qr(), images = THUMB + (ImageRole.Background to BACKGROUND))
        awaitDecodeOf(BACKGROUND, cache, BACKGROUND_DECODE_BOUNDS)
        awaitDecodeOf(THUMBNAIL, cache, thumbnailBounds())
        assertOneFaceAtEveryStatus()

        assertThat(telemetry.refusals).isEmpty()
    }

    // -- helpers -------------------------------------------------------------------------------

    private fun striped(
        type: PassType,
        fields: PassFields = PassFields(primary = listOf(DEAL)),
        strip: ImageBytes = if (type == PassType.EventTicket) EVENT_STRIP else STRIP,
        barcode: Barcode? = null,
    ) = pass(type, fields = fields, barcode = barcode, images = mapOf(ImageRole.Strip to strip))

    private fun stripBounds(height: Dp) = faceImageBounds(STRIP_WIDTH, height, composeRule.density)

    private fun thumbnailBounds() = faceImageBounds(THUMBNAIL_WIDTH, THUMBNAIL_HEIGHT, composeRule.density)

    private companion object {
        // Line heights of the default Material scale, which PassFaceHost leaves as it is.
        val DISPLAY_SMALL_LINE = 44.dp
        val HEADLINE_SMALL_LINE = 32.dp

        // More than the 8 dp past its bounds at which issuer text is cut, so the cut stays inside the strip.
        val TEXT_INSET = 10.dp

        val STRIP_STYLES =
            listOf(
                PassType.EventTicket to EVENT_STRIP_HEIGHT,
                PassType.StoreCard to STRIP_HEIGHT,
                PassType.Coupon to STRIP_HEIGHT,
            )

        val DEAL = field("deal", "Deal", "20% off")

        // More lines at the smallest display size than either strip box holds.
        const val LONG =
            "Twenty percent off everything in the autumn collection, this week and the next, in every shop " +
                "and at the market stall on Sundays"
        val STRIP = PassFaceFixtures.solidPng(375, 144, Color.Magenta)
        val EVENT_STRIP = PassFaceFixtures.solidPng(375, 98, Color.Yellow)
        val BACKGROUND = PassFaceFixtures.solidPng(180, 220, Color.Green)
        val THUMBNAIL = PassFaceFixtures.solidPng(80, 100, Color.Cyan)
        val THUMB = mapOf(ImageRole.Thumbnail to THUMBNAIL)
    }
}

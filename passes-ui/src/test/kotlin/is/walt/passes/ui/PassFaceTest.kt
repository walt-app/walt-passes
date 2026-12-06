package `is`.walt.passes.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassLocale
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.core.TextAlignment
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.BARCODE_RENDER_FAILURE_DESCRIPTION
import `is`.walt.passes.ui.internal.LOGO_HEIGHT
import `is`.walt.passes.ui.internal.LOGO_MAX_WIDTH
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.internal.faceImageBounds
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The parts of [PassFront] every pass style shares, as ADR 0003's face amendment sets them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Suppress("LargeClass")
class PassFaceTest : PassFaceTestBase() {

    // -- The signed name and logoText ----------------------------------------------------------

    @Test
    fun theSignedNameHasTheFullWidthOfALineUnderTheHeader() {
        show(pass(logoText = "Harbour Line", fields = PassFields(header = listOf(field("gate")))))

        val name = boundsOf(PassFaceTags.NAME)
        assertThat(name.width).isWithin(1f).of(px(FACE_WIDTH - CARD_INSET * 2))
        for (above in listOf(boundsOf(PassFaceTags.LETTER_TILE), boundsOfText("Harbour Line"), boundsOfText("Gate"))) {
            assertThat(above.bottom).isAtMost(name.top)
        }
        assertThat(boundsOf(PassFaceTags.BADGE).top).isAtLeast(name.bottom)
    }

    @Test
    fun logoTextAndTheSignedNameBothShowWhenTheyDiffer() {
        show(pass(organizationName = "Acme Rail", logoText = "Harbour Line"))

        composeRule.onNodeWithText(isolated("Harbour Line")).assertExists()
        composeRule.onNodeWithText(isolated("Acme Rail")).assertExists()
    }

    @Test
    fun logoTextThatOnlyRepeatsTheSignedNameIsDrawnOnce() {
        show(pass(organizationName = "Acme Rail", logoText = " ACME rail "))

        composeRule.onAllNodesWithText("acme rail", substring = true, ignoreCase = true).assertCountEquals(1)
        composeRule.onNodeWithText(isolated("Acme Rail")).assertExists()
    }

    @Test
    fun logoTextIsComparedAfterPassStrings() {
        val strings = mapOf(PassLocale("en") to LocalizedStrings(mapOf("LOGO" to "Acme Rail", "ORG" to "acme rail")))

        show(pass(organizationName = "ORG", logoText = "LOGO", locales = strings))

        composeRule.onAllNodesWithText("acme rail", substring = true, ignoreCase = true).assertCountEquals(1)
        composeRule.onNodeWithText(isolated("acme rail")).assertExists()
    }

    @Test
    fun underAUserLabelTheLogoTextStaysAndTheSignedNameIsItsOwnLine() {
        show(pass(organizationName = "Acme Rail", logoText = "Acme Rail"), userLabel = "Trip home")

        composeRule.onNodeWithText(isolated("Trip home")).assertExists()
        composeRule.onAllNodesWithText(isolated("Acme Rail")).assertCountEquals(2)
    }

    @Test
    fun everyIssuerStringTheFaceDrawsIsBidiIsolated() {
        val fields =
            PassFields(
                header = listOf(field("gate")),
                primary = listOf(field("primary")),
                secondary = listOf(field("secondary")),
                auxiliary = listOf(field("auxiliary")),
            )

        show(pass(logoText = "Harbour Line", fields = fields, barcode = qr(altText = "ALT 123")))

        val texts = allNodes().flatMap { it.texts() }
        val issuer = texts - "Unsigned"
        assertThat(issuer.filterNot { it.startsWith(FSI) && it.endsWith(PDI) }).isEmpty()
        assertThat(issuer.map { it.removeSurrounding(FSI, PDI) }).containsExactly(
            "A", "Harbour Line", "Gate", "gate value", "Acme Rail", "Primary", "primary value",
            "Secondary", "secondary value", "Auxiliary", "auxiliary value", "ALT 123",
        )
    }

    // -- The logo slot -------------------------------------------------------------------------

    @Test
    fun withNoLogoOrIconTheLetterTileTakesTheSlot() {
        show(pass())

        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE)
            .assertWidthIsEqualTo(LOGO_HEIGHT)
            .assertHeightIsEqualTo(LOGO_HEIGHT)
        composeRule.onNodeWithTag(PassFaceTags.LOGO).assertDoesNotExist()
        assertThat(telemetry.refusals).isEmpty()
    }

    @Test
    fun theLogoDrawsInASlotOfItsOwnShape() {
        val cache = PassImageCache()

        show(pass(images = mapOf(ImageRole.Logo to WIDE_LOGO)), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)

        composeRule.onNodeWithTag(PassFaceTags.LOGO)
            .assertWidthIsEqualTo(LOGO_MAX_WIDTH)
            .assertHeightIsEqualTo(LOGO_HEIGHT)
        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).assertDoesNotExist()
        assertThat(telemetry.refusals).isEmpty()
    }

    @Test
    fun theIconStandsInForAMissingLogo() {
        val cache = PassImageCache()

        show(pass(images = mapOf(ImageRole.Icon to SQUARE_ICON)), cache = cache)
        awaitDecodeOf(SQUARE_ICON, cache)

        composeRule.onNodeWithTag(PassFaceTags.LOGO).assertWidthIsEqualTo(LOGO_HEIGHT)
        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).assertDoesNotExist()
    }

    @Test
    fun aRefusedLogoGivesTheSlotToTheIcon() {
        val cache = PassImageCache()

        val images = mapOf(ImageRole.Logo to PassFaceFixtures.notAPng(), ImageRole.Icon to SQUARE_ICON)

        show(pass(images = images), cache = cache)
        awaitDecodeOf(SQUARE_ICON, cache)

        composeRule.onNodeWithTag(PassFaceTags.LOGO).assertWidthIsEqualTo(LOGO_HEIGHT)
        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).assertDoesNotExist()
        assertThat(telemetry.refusals).containsExactly(ImageDecodeRejection.NotPng)
    }

    @Test
    fun aRefusedLogoAndIconLeaveTheLetterTile() {
        val images = mapOf(ImageRole.Logo to PassFaceFixtures.notAPng(1), ImageRole.Icon to PassFaceFixtures.notAPng(2))

        show(pass(images = images))
        composeRule.waitUntil(WAIT_MS) { telemetry.refusals.size == 2 }

        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).assertExists()
        composeRule.onNodeWithTag(PassFaceTags.LOGO).assertDoesNotExist()
    }

    @Test
    fun aCachedRefusalFallsBackInTheFirstFrameAndIsStillReported() {
        val logo = PassFaceFixtures.notAPng()
        val cache = PassImageCache()
        cache.lookup(logo, logoBounds()).keep(PassImage.Refused(ImageDecodeRejection.ExceedsArea))
        composeRule.mainClock.autoAdvance = false

        show(pass(images = mapOf(ImageRole.Logo to logo)), cache = cache)

        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).assertExists()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitUntil(WAIT_MS) { telemetry.refusals.isNotEmpty() }
        assertThat(telemetry.refusals).containsExactly(ImageDecodeRejection.ExceedsArea)
    }

    @Test
    fun theIconIsNotDecodedWhenTheLogoDraws() {
        val cache = PassImageCache()

        val images = mapOf(ImageRole.Logo to WIDE_LOGO, ImageRole.Icon to PassFaceFixtures.notAPng())

        show(pass(images = images), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)
        awaitDecodesAskedFor()

        assertThat(telemetry.refusals).isEmpty()
    }

    /** A refusal is the one trace a decode leaves, so undrawn roles hold bytes that every decode refuses. */
    @Test
    fun rolesAStyleDoesNotDrawAreNeverDecoded() {
        val cache = PassImageCache()
        show(pass(images = mapOf(ImageRole.Logo to WIDE_LOGO)), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)

        for (type in PassType.entries) {
            // The logo draws, so the icon does not; the roles left out are the ones this style draws when it has them.
            // What an event ticket's strip rules out is `PassFaceStripTest`'s.
            val drawn =
                when (type) {
                    PassType.BoardingPass -> setOf(ImageKind.Logo, ImageKind.Footer)
                    PassType.Generic -> setOf(ImageKind.Logo, ImageKind.Thumbnail)
                    PassType.StoreCard, PassType.Coupon -> setOf(ImageKind.Logo, ImageKind.Strip)
                    PassType.EventTicket ->
                        setOf(ImageKind.Logo, ImageKind.Strip, ImageKind.Background, ImageKind.Thumbnail)
                }
            val undrawn =
                ImageRole.entries.filterNot { it.kind in drawn }.associateWith { PassFaceFixtures.notAPng(it.ordinal) }
            shown = pass(type = type, images = undrawn + (ImageRole.Logo to WIDE_LOGO))
            awaitDecodesAskedFor()

            assertWithMessage(type.name).that(telemetry.refusals).isEmpty()
        }
    }

    @Test
    fun aFaceWhoseLogoIsRefusedLaysOutAsThatOfAPassWithNoLogo() {
        val fields = PassFields(header = listOf(field("gate")), secondary = listOf(field("seat")))
        show(pass(logoText = "Harbour Line", fields = fields, barcode = qr()))
        val without = layoutOfTexts()

        // Each declares more pixels than the ceiling: sized from its header, refused before anything is allocated.
        val oversized = listOf(5_000 to 5_000, 16_000 to 5_000).map { (w, h) -> PassFaceFixtures.headerOnlyPng(w, h) }
        oversized.forEachIndexed { index, logo ->
            shown = shown.copy(images = mapOf(ImageRole.Logo to logo))
            composeRule.waitForIdle()
            composeRule.waitUntil(WAIT_MS) { telemetry.refusals.size == index + 1 }
            composeRule.waitForIdle()

            assertThat(layoutOfTexts()).isEqualTo(without)
        }
        assertThat(telemetry.refusals.distinct()).containsExactly(ImageDecodeRejection.ExceedsArea)
    }

    @Test
    fun noImageSlotOverlapsTheNameLineTheBadgeOrTheCodePanel() {
        val cache = PassImageCache()
        show(pass(images = mapOf(ImageRole.Logo to WIDE_LOGO), barcode = qr()), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)
        val logo = boundsOf(PassFaceTags.LOGO)

        for (kernelSlot in listOf(PassFaceTags.NAME, PassFaceTags.BADGE, PassFaceTags.CODE_PANEL)) {
            assertWithMessage(kernelSlot).that(logo.overlaps(boundsOf(kernelSlot))).isFalse()
        }
    }

    @Test
    fun theFacesImagesAreSilentToTalkBack() {
        val cache = PassImageCache()
        show(pass(images = mapOf(ImageRole.Logo to WIDE_LOGO)), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)

        val logo = composeRule.onNodeWithTag(PassFaceTags.LOGO, useUnmergedTree = true).fetchSemanticsNode()

        assertThat(logo.config.getOrNull(SemanticsProperties.ContentDescription)).isNull()
        assertThat(allNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription) }).isEmpty()
    }

    @Test
    fun theLetterTileIsSilentToTalkBack() {
        show(pass(organizationName = "Zebra"))

        // The merged tree is what TalkBack reads: the tile is there and says nothing.
        assertThat(composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).fetchSemanticsNode().texts()).isEmpty()
        composeRule.onAllNodesWithText(isolated("Z")).assertCountEquals(0)
        composeRule.onAllNodesWithText(isolated("Z"), useUnmergedTree = true).assertCountEquals(1)
    }

    // -- One face for every signature status ---------------------------------------------------

    @Test
    fun onePassDrawsTheSameFaceAtEverySignatureStatus() {
        val cache = PassImageCache()
        val fields = PassFields(header = listOf(field("gate")), secondary = listOf(field("seat")))
        val images = mapOf(ImageRole.Logo to WIDE_LOGO)
        show(pass(logoText = "Harbour Line", fields = fields, barcode = qr(), images = images), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)

        assertOneFaceAtEveryStatus()
        assertThat(telemetry.refusals).isEmpty()
    }

    // -- Field rows ----------------------------------------------------------------------------

    @Test
    fun aFieldsLabelAndValueAreOneItemForTalkBack() {
        show(pass(fields = PassFields(secondary = listOf(field("seat", label = "Seat", value = "14C")))))

        val cell = composeRule.onNodeWithText(isolated("14C")).fetchSemanticsNode()

        assertThat(cell.texts()).containsExactly(isolated("Seat"), isolated("14C")).inOrder()
    }

    @Test
    fun theFaceReadsHeaderThenNameThenFieldsThenCode() {
        val fields =
            PassFields(
                header = listOf(field("gate")),
                primary = listOf(field("primary")),
                secondary = listOf(field("secondary")),
                auxiliary = listOf(field("auxiliary")),
            )
        show(pass(logoText = "Harbour Line", fields = fields, barcode = qr()))

        val order =
            listOf("Harbour Line", "Acme Rail", "primary value", "secondary value", "auxiliary value", "ALT 123")
                .map { boundsOfText(it) }

        assertThat(boundsOfText("gate value").top).isLessThan(order[1].top)
        order.zipWithNext { above, below -> assertThat(above.bottom).isAtMost(below.top) }
    }

    @Test
    fun theHeaderDrawsAtMostThreeFields() {
        show(pass(fields = PassFields(header = (1..5).map { field("h$it", label = null, value = "H$it") })))

        for (drawn in 1..3) composeRule.onNodeWithText(isolated("H$drawn")).assertExists()
        for (dropped in 4..5) composeRule.onNodeWithText(isolated("H$dropped")).assertDoesNotExist()
    }

    /** The signed name and the badge sit under the header, so no header text may make it taller. */
    @Test
    fun headerTextOfAnyLengthLeavesTheSignedNameWhereItWas() {
        show(pass(logoText = "Harbour Line", fields = PassFields(header = listOf(field("gate", "Gate", "A12")))))
        val name = boundsOf(PassFaceTags.NAME)
        val long = "W".repeat(8_192)

        shown = shown.copy(frontFields = PassFields(header = (1..3).map { field("h$it", long, long) }))
        composeRule.waitForIdle()
        assertThat(boundsOf(PassFaceTags.NAME)).isEqualTo(name)

        // A logo text may take a second line and no more.
        shown = shown.copy(logoText = long)
        composeRule.waitForIdle()
        assertThat(boundsOf(PassFaceTags.NAME).top).isAtMost(name.top + px(ONE_LINE))
    }

    @Test
    fun withNoLogoTextTheHeaderFieldsStillSitAtTheRowsEnd() {
        show(pass(fields = PassFields(header = listOf(field("gate", "Gate", "A12")))))

        val content = boundsOf(PassFaceTags.NAME)

        assertThat(boundsOfText("A12").right).isWithin(1f).of(content.right)
        assertThat(boundsOfText("Gate").right).isWithin(1f).of(content.right)
    }

    @Test
    fun headerFieldsLeaveTheLogoTextHalfTheRow() {
        val long = field("gate", value = "A header value far longer than any header slot has room for")
        show(pass(logoText = "Harbour Line Express Services", fields = PassFields(header = listOf(long))))

        val row = px(FACE_WIDTH - CARD_INSET * 2 - LOGO_HEIGHT)

        assertThat(boundsOfText("Harbour Line Express Services").width).isAtLeast(row / 2 - px(LOGO_TEXT_GAPS))
    }

    @Test
    fun aRowHoldsFourFieldsAndTheFifthStartsTheNext() {
        show(pass(fields = PassFields(secondary = (1..5).map { field("s$it", label = null, value = "S$it") })))

        val tops = (1..5).map { boundsOfText("S$it") }

        assertThat(tops.take(4).map { it.top }.distinct()).hasSize(1)
        assertThat(tops.take(4).map { it.left }).isInStrictOrder()
        assertThat(tops[4].top).isAtLeast(tops[0].bottom)
        assertThat(tops[4].left).isEqualTo(tops[0].left)
    }

    @Test
    fun everyStyleDrawsItsSecondaryAndAuxiliaryFields() {
        val fields = PassFields(secondary = listOf(field("secondary")), auxiliary = listOf(field("auxiliary")))
        show(pass(fields = fields))

        for (type in PassType.entries) {
            shown = pass(type = type, fields = fields)
            composeRule.waitForIdle()

            composeRule.onNodeWithText(isolated("secondary value")).assertExists()
            composeRule.onNodeWithText(isolated("auxiliary value")).assertExists()
        }
    }

    @Test
    fun aFieldTakesTheAlignmentItStates() {
        fun aligned(alignment: TextAlignment) = PassField(alignment.name, null, alignment.name, alignment)
        val right = listOf(aligned(TextAlignment.Right))
        show(pass(fields = PassFields(secondary = right, auxiliary = listOf(aligned(TextAlignment.Natural)))))

        val content = boundsOf(PassFaceTags.NAME)

        assertThat(boundsOfText("Right").right).isWithin(1f).of(content.right)
        assertThat(boundsOfText("Natural").left).isWithin(1f).of(content.left)
    }

    // -- The code panel and the foot -----------------------------------------------------------

    @Test
    fun theCodeIsDescribedOnceWithItsAltTextUnderIt() {
        show(pass(barcode = qr(altText = "ALT 123")))

        val panel = composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL).fetchSemanticsNode()

        assertThat(panel.config.getOrNull(SemanticsProperties.ContentDescription)).containsExactly("QR code")
        assertThat(panel.texts()).containsExactly(isolated("ALT 123"))
        composeRule.onNodeWithTag(PassFaceTags.FOOT).assertDoesNotExist()
    }

    @Test
    fun aSquareCodeIsDrawnAtBarcodeViewsMinimumSize() {
        show(pass(barcode = qr()))

        composeRule.onNodeWithContentDescription("QR code", useUnmergedTree = true)
            .assertWidthIsEqualTo(240.dp)
            .assertHeightIsEqualTo(240.dp)
    }

    @Test
    fun aWideCodeIsDrawnAtBarcodeViewsMinimumSize() {
        show(pass(barcode = Barcode(BarcodeFormat.Code128, "0041 2775 9310", "iso-8859-1", altText = null)))

        composeRule.onNodeWithContentDescription("Barcode", useUnmergedTree = true)
            .assertWidthIsEqualTo(320.dp)
            .assertHeightIsEqualTo(96.dp)
    }

    @Test
    fun onANarrowFaceAWideCodeShrinksInsideThePanelAndKeepsItsShape() {
        show(pass(barcode = Barcode(BarcodeFormat.PDF417, "message", "iso-8859-1", altText = null)), width = 300.dp)

        val code = composeRule.onNodeWithContentDescription("Barcode", useUnmergedTree = true).bounds()
        val panel = boundsOf(PassFaceTags.CODE_PANEL)

        assertThat(code.width).isWithin(1f).of(panel.width)
        assertThat(code.width / code.height).isWithin(0.05f).of(320f / 96f)
        assertThat(panel.right).isAtMost(px(300.dp))
    }

    @Test
    fun aCodeWithNoAltTextSitsBetweenEqualInsets() {
        show(pass(barcode = qr(altText = null)))

        val code = composeRule.onNodeWithContentDescription("QR code", useUnmergedTree = true).bounds()
        val panel = composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL).fetchSemanticsNode().boundsInRoot

        assertThat(code.top - panel.top).isWithin(1f).of(px(14.dp))
        assertThat(panel.bottom - code.bottom).isWithin(1f).of(px(14.dp))
    }

    @Test
    fun aCodeThatCannotBeEncodedLeavesADescribedBlankOfItsSize() {
        show(pass(barcode = Barcode(BarcodeFormat.QR, "message", "x-no-such-charset", altText = null)))

        composeRule.onNodeWithContentDescription(BARCODE_RENDER_FAILURE_DESCRIPTION, useUnmergedTree = true)
            .assertWidthIsEqualTo(240.dp)
            .assertHeightIsEqualTo(240.dp)
    }

    @Test
    fun aCodeTooLargeToDrawLeavesADescribedBlankOfItsSize() {
        show(pass(barcode = Barcode(BarcodeFormat.Code128, "A".repeat(8192), "iso-8859-1", altText = null)))

        composeRule.onNodeWithContentDescription(BARCODE_RENDER_FAILURE_DESCRIPTION, useUnmergedTree = true)
            .assertWidthIsEqualTo(320.dp)
            .assertHeightIsEqualTo(96.dp)
    }

    @Test
    fun aPassWithNoCodeEndsInAFoot() {
        show(pass(barcode = null))

        val face = boundsOf(FACE)
        val foot = boundsOf(PassFaceTags.FOOT)

        composeRule.onNodeWithTag(PassFaceTags.CODE_PANEL).assertDoesNotExist()
        assertThat(foot.bottom).isWithin(1f).of(face.bottom)
        assertThat(foot.height).isWithin(1f).of(px(CARD_INSET))
    }

    // -- Bounds --------------------------------------------------------------------------------

    @Test
    fun atTwiceTheFontScaleNoTextIsCutAndNothingLeavesTheFace() {
        val fields =
            PassFields(
                header = listOf(field("gate", label = "Gate", value = "A12")),
                primary = listOf(field("from", "Lisbon", "LIS"), field("to", "Porto", "OPO")),
                secondary = listOf(field("passenger", value = "Sam Reyes"), field("train", value = "IC 524")),
                auxiliary = listOf("Date" to "3 Mar", "Departs" to "09:10", "Seat" to "21A", "Coach" to "4")
                    .map { (label, value) -> field(label, label, value) },
            )

        val boarding = pass(PassType.BoardingPass, logoText = "Harbour Line", fields = fields, barcode = qr())
        show(boarding, width = 320.dp, fontScale = 2f)

        val face = boundsOf(FACE)
        for (node in allNodes()) {
            assertWithMessage("${node.describe()} inside the face").that(face.holds(node.laidOut())).isTrue()
            val layout = node.textLayout() ?: continue
            assertWithMessage("${node.texts()} is cut").that(layout.isCut()).isFalse()
        }
    }

    /** A refusal can only come from a decode, so the confirm runs the face's decode on a file not yet saved. */
    @Test
    fun theImportConfirmDecodesTheFacesImages() {
        composeRule.setContent {
            PassFaceHost {
                val unsaved = pass(images = mapOf(ImageRole.Icon to PassFaceFixtures.notAPng()))
                PassImportConfirm(unsaved, SignatureStatus.Unsigned, telemetry, onConfirm = {}, onDismiss = {})
            }
        }
        // The only wait here, so this also holds that the helper waits for a decode to report.
        awaitDecodesAskedFor()

        assertThat(telemetry.refusals).containsExactly(ImageDecodeRejection.NotPng)
        composeRule.onNodeWithTag(PassFaceTags.LETTER_TILE).assertExists()
    }

    // -- helpers -------------------------------------------------------------------------------

    private fun awaitDecodeOf(image: ImageBytes, cache: PassImageCache) = awaitDecodeOf(image, cache, logoBounds())

    private fun logoBounds() = faceImageBounds(LOGO_MAX_WIDTH, LOGO_HEIGHT, composeRule.density)

    private companion object {
        const val FSI = "⁨"
        const val PDI = "⁩"
        val ONE_LINE = 24.dp
        val CARD_INSET = 18.dp

        // The gap after the logo, and the gap before the header fields.
        val LOGO_TEXT_GAPS = 20.dp

        // Wider than PassKit's logo box of 3.2 to 1, so the slot is at its widest.
        val WIDE_LOGO = PassFaceFixtures.solidPng(120, 30, Color.Red)
        val SQUARE_ICON = PassFaceFixtures.solidPng(58, 58, Color.Blue)
    }
}

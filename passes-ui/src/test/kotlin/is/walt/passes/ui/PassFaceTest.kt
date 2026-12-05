package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.LocalizedStrings
import `is`.walt.passes.core.Pass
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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

/** The parts of [PassFront] every pass style shares, as ADR 0003's face amendment sets them. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Suppress("LargeClass")
class PassFaceTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val telemetry = RefusalRecorder()
    private var shown by mutableStateOf(pass())
    private var status by mutableStateOf<SignatureStatus>(SignatureStatus.Unsigned)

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
    fun rolesTheFaceDoesNotDrawAreNeverDecoded() {
        val undrawn =
            ImageRole.entries
                .filterNot { it.name.startsWith("Logo") }
                .associateWith { PassFaceFixtures.notAPng(it.ordinal) }
        val cache = PassImageCache()
        show(pass(images = undrawn + (ImageRole.Logo to WIDE_LOGO)), cache = cache)
        awaitDecodeOf(WIDE_LOGO, cache)

        for (type in PassType.entries) {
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

        val faces =
            STATUSES.map { next ->
                status = next
                composeRule.waitForIdle()
                allNodes().filterNot { it.tag() == PassFaceTags.BADGE }.map { it.describe() }
            }

        assertThat(faces.distinct()).hasSize(1)
        assertThat(faces.first()).isNotEmpty()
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
            assertWithMessage("${node.describe()} inside the face").that(face.contains(node.laidOut())).isTrue()
            val layout = node.textLayout() ?: continue
            // Not hasVisualOverflow: for a plain string its width test compares with the width on offer.
            val cut = layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized)
            assertWithMessage("${node.texts()} is cut").that(cut).isFalse()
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

    private fun show(
        pass: Pass,
        userLabel: String? = null,
        cache: PassImageCache? = null,
        width: Dp = FACE_WIDTH,
        fontScale: Float = 1f,
    ) {
        shown = pass
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                PassFaceHost {
                    Box(Modifier.width(width)) {
                        PassFront(
                            pass = shown,
                            signatureStatus = status,
                            telemetry = telemetry,
                            modifier = Modifier.testTag(FACE),
                            userLabel = userLabel,
                            nowEpochMillis = 0L,
                            imageCache = cache,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun awaitDecodeOf(image: ImageBytes, cache: PassImageCache) {
        composeRule.waitUntil(WAIT_MS) { cache.lookup(image, logoBounds()).cached() is PassImage.Decoded }
        composeRule.waitForIdle()
    }

    /**
     * Lets every decode asked for so far finish and report. Both decode slots are held at once, which their queue
     * allows only once all that was ahead of them has run; a decode still on its thread would otherwise go unseen.
     */
    private fun awaitDecodesAskedFor() {
        composeRule.waitForIdle()
        val bothSlots = CyclicBarrier(DECODE_PARALLELISM)
        runBlocking {
            List(DECODE_PARALLELISM) {
                async(passImageDecodeDispatcher) { bothSlots.await(WAIT_MS, TimeUnit.MILLISECONDS) }
            }.awaitAll()
        }
        composeRule.waitForIdle()
    }

    private fun logoBounds() = faceImageBounds(LOGO_MAX_WIDTH, LOGO_HEIGHT, composeRule.density)

    private fun px(dp: Dp): Float = with(composeRule.density) { dp.toPx() }

    private fun allNodes(): List<SemanticsNode> {
        fun SemanticsNode.withDescendants(): List<SemanticsNode> =
            listOf(this) + children.flatMap { it.withDescendants() }
        return composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode().withDescendants()
    }

    private fun boundsOf(tag: String): Rect = composeRule.onNodeWithTag(tag, useUnmergedTree = true).bounds()

    private fun boundsOfText(text: String): Rect =
        composeRule.onNodeWithText(isolated(text), useUnmergedTree = true).bounds()

    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().laidOut()

    /** Where a node is laid out. `boundsInRoot` is cut to the face's clip, so it cannot show a node leaving it. */
    private fun SemanticsNode.laidOut(): Rect =
        layoutInfo.coordinates.let { it.findRootCoordinates().localBoundingBoxOf(it, clipBounds = false) }

    /** Every text on the face with where it sits, which is what a refused image must not move. */
    private fun layoutOfTexts(): List<String> = allNodes().filter { it.texts().isNotEmpty() }.map { it.describe() }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.tag(): String? = config.getOrNull(SemanticsProperties.TestTag)

    private fun SemanticsNode.describe(): String =
        "${tag()} ${texts()} ${config.getOrNull(SemanticsProperties.ContentDescription)} ${laidOut()}"

    private fun SemanticsNode.textLayout(): TextLayoutResult? {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.firstOrNull()
    }

    private fun Rect.contains(other: Rect): Boolean =
        other.left >= left - 1f && other.top >= top - 1f && other.right <= right + 1f && other.bottom <= bottom + 1f

    private companion object {
        const val FACE = "face"
        const val WAIT_MS = 5_000L
        const val FSI = "⁨"
        const val PDI = "⁩"
        val FACE_WIDTH = 361.dp
        val ONE_LINE = 24.dp
        val CARD_INSET = 18.dp

        // The gap after the logo, and the gap before the header fields.
        val LOGO_TEXT_GAPS = 20.dp

        val STATUSES =
            listOf(
                SignatureStatus.Unsigned,
                SignatureStatus.SelfSigned,
                SignatureStatus.CertChainIncomplete,
                SignatureStatus.AppleVerified,
            )

        // Wider than PassKit's logo box of 3.2 to 1, so the slot is at its widest.
        val WIDE_LOGO = PassFaceFixtures.solidPng(120, 30, Color.Red)
        val SQUARE_ICON = PassFaceFixtures.solidPng(58, 58, Color.Blue)
    }
}

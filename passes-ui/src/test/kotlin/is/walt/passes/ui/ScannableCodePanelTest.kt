package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ScannableCard
import `is`.walt.passes.core.ScannableFormat
import `is`.walt.passes.ui.ScannableFixtures.LABEL
import `is`.walt.passes.ui.ScannableFixtures.card
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.BARCODE_RENDER_FAILURE_DESCRIPTION
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** [ScannableCodePanel]: a card's code and its readback on the white panel, for a face the host draws around it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScannableCodePanelTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var shown by mutableStateOf(card())
    private var readback by mutableStateOf(true)
    private var hostWidth by mutableStateOf(HOST_WIDTH)
    private var fontScale by mutableStateOf(1f)

    // -- What it draws and says ----------------------------------------------------------------

    @Test
    fun thePayloadIsReadBackUnderTheCodeInsideBidiIsolates() {
        show(card(payload = "WALT-MEMBER-12345"))

        val code = boundsOfCode("QR code")
        val text = boundsOfText("WALT-MEMBER-12345")

        assertThat(text.top).isAtLeast(code.bottom)
        composeRule.onAllNodesWithText("WALT-MEMBER-12345").assertCountEquals(0)
    }

    @Test
    fun theReadbackShowsUnlessTheHostTurnsItOff() {
        composeRule.setContent { MaterialTheme { ScannableCodePanel(card(payload = "WALT-MEMBER-12345")) } }

        composeRule.onNodeWithText(isolated("WALT-MEMBER-12345"), useUnmergedTree = true).assertExists()
    }

    @Test
    fun withTheReadbackOffTheCodeStillDrawsAndIsStillDescribed() {
        show(card(payload = "WALT-MEMBER-12345"), showReadback = false)

        composeRule.onNodeWithText(isolated("WALT-MEMBER-12345"), useUnmergedTree = true).assertDoesNotExist()
        assertThat(boundsOfCode("QR code").size()).isEqualTo(sizeOf(ScannableFormat.Qr))
        assertThat(panel().texts()).isEmpty()
    }

    @Test
    fun theCardsLabelIsNeitherDrawnNorSpoken() {
        for (showReadback in listOf(true, false)) {
            show(card(label = LABEL), showReadback)

            for (form in listOf(LABEL, isolated(LABEL))) {
                composeRule.onAllNodesWithText(form, substring = true, useUnmergedTree = true).assertCountEquals(0)
                composeRule.onAllNodesWithContentDescription(form, substring = true, useUnmergedTree = true)
                    .assertCountEquals(0)
            }
        }
    }

    @Test
    fun talkBackReadsThePanelAsOneItemHoldingTheCodesNameAndThePayload() {
        show(card(payload = "WALT-MEMBER-12345"))

        val panel = panel()

        assertThat(panel.config.getOrNull(SemanticsProperties.ContentDescription)).containsExactly("QR code")
        assertThat(panel.texts()).containsExactly(isolated("WALT-MEMBER-12345"))
    }

    @Test
    fun everyFormatsCodeIsDescribedByWhatItIs() {
        for (format in ScannableFormat.entries) {
            show(card(format))

            val spoken = panel().config.getOrNull(SemanticsProperties.ContentDescription)

            assertWithMessage(format.name).that(spoken).containsExactly(SPOKEN.getValue(format))
        }
    }

    @Test
    fun aCodeThatCannotBeEncodedLeavesADescribedBlankOfItsSizeAndIsStillReadBack() {
        show(encoderRejectedEan13Card())

        val blank = composeRule.onNodeWithContentDescription(BARCODE_RENDER_FAILURE_DESCRIPTION, useUnmergedTree = true)

        assertThat(blank.bounds().size()).isEqualTo(sizeOf(ScannableFormat.Ean13))
        assertThat(panel().texts()).containsExactly(isolated("12345678901"))
    }

    // -- Size and bounds -----------------------------------------------------------------------

    @Test
    fun everyFormatsCodeIsDrawnAtScannableCardViewsMinimumSize() {
        for (format in ScannableFormat.entries) {
            show(card(format))

            val code = boundsOfCode(SPOKEN.getValue(format))

            assertWithMessage(format.name).that(code.size()).isEqualTo(sizeOf(format))
        }
    }

    @Test
    fun onANarrowFaceAWideCodeNarrowsWithThePanelAndKeepsItsShape() {
        show(card(ScannableFormat.Code128), width = 280.dp)

        val code = boundsOfCode("Barcode")
        val panel = panelBounds()

        assertThat(code.width).isWithin(1f).of(px(280.dp))
        assertThat(code.width / code.height).isWithin(0.05f).of(320f / 96f)
        assertThat(panel.width).isWithin(1f).of(px(280.dp))
    }

    /** No card and no margin: the panel is the width it is given and as tall as the code, the text and its insets. */
    @Test
    fun thePanelFillsTheWidthItIsGivenAndIsOnlyAsTallAsWhatItHolds() {
        show(card())
        val panel = panelBounds()
        val code = boundsOfCode("QR code")
        val text = boundsOfText(shown.payload)

        assertThat(panel.left).isWithin(1f).of(0f)
        assertThat(panel.width).isWithin(1f).of(px(HOST_WIDTH))
        assertThat(code.top - panel.top).isWithin(1f).of(px(PANEL_INSET))
        assertThat(text.top - code.bottom).isWithin(1f).of(px(CODE_TO_TEXT))
        assertThat(panel.bottom - text.bottom).isWithin(1f).of(px(TEXT_FOOT))

        readback = false
        composeRule.waitForIdle()

        // With no text under it, the code sits centred between equal insets.
        assertThat(panelBounds().height).isWithin(1f).of(code.height + 2 * px(PANEL_INSET))
    }

    @Test
    fun atTwiceTheFontScaleOnANarrowFaceTheReadbackIsWholeAndInsideThePanel() {
        show(card(ScannableFormat.Code128, payload = LONG_LINEAR_PAYLOAD), width = 280.dp, scale = 2f)

        assertReadbackWhole()
    }

    @Test
    fun aPayloadAtAFormatsCapIsReadBackWhole() {
        show(card(ScannableFormat.Qr, payload = "0123456789".repeat(200)))

        assertReadbackWhole()
    }

    // -- helpers -------------------------------------------------------------------------------

    private var composed = false

    private fun show(card: ScannableCard, showReadback: Boolean = true, width: Dp = HOST_WIDTH, scale: Float = 1f) {
        shown = card
        readback = showReadback
        hostWidth = width
        fontScale = scale
        if (!composed) {
            composed = true
            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    MaterialTheme {
                        Box(Modifier.width(hostWidth)) {
                            ScannableCodePanel(shown, Modifier.testTag(PANEL), showReadback = readback)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** The readback is not cut, starts under the code and ends inside the panel. */
    private fun assertReadbackWhole() {
        val text = composeRule.onNodeWithText(isolated(shown.payload), useUnmergedTree = true).fetchSemanticsNode()
        val layout = text.textLayout()
        val cut = layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized)

        assertThat(cut).isFalse()
        assertThat(layout.lineCount).isGreaterThan(1)
        assertThat(text.laidOut().top).isAtLeast(boundsOfCode(SPOKEN.getValue(shown.format)).bottom)
        assertThat(text.laidOut().bottom).isAtMost(panelBounds().bottom - px(TEXT_FOOT) + 1f)
    }

    private fun panel(): SemanticsNode = composeRule.onNodeWithTag(PANEL).fetchSemanticsNode()

    /** The panel's outer edge, insets included; nothing in these hosts clips it. */
    private fun panelBounds(): Rect = panel().boundsInRoot

    private fun boundsOfCode(description: String): Rect =
        composeRule.onNodeWithContentDescription(description, useUnmergedTree = true).bounds()

    private fun boundsOfText(text: String): Rect =
        composeRule.onNodeWithText(isolated(text), useUnmergedTree = true).bounds()

    private fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().laidOut()

    /** Where a node's content is laid out. `boundsInRoot` is cut to the panel's clip, so it hides text leaving it. */
    private fun SemanticsNode.laidOut(): Rect =
        layoutInfo.coordinates.let { it.findRootCoordinates().localBoundingBoxOf(it, clipBounds = false) }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.textLayout(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    private fun px(dp: Dp): Float = with(composeRule.density) { dp.toPx() }

    private fun Rect.size(): Pair<Float, Float> = width to height

    private fun sizeOf(format: ScannableFormat): Pair<Float, Float> =
        SIZES_DP.getValue(format).let { (width, height) -> px(width.dp) to px(height.dp) }

    private companion object {
        const val PANEL = "panel"
        const val LONG_LINEAR_PAYLOAD = "LIBRARY-CARD-2900-1234-5678-9012"
        val HOST_WIDTH = 361.dp
        val PANEL_INSET = 14.dp
        val CODE_TO_TEXT = 6.dp
        val TEXT_FOOT = 10.dp

        // Stated here and not read from the code under test: ScannableCardView's minimums, per format.
        val SIZES_DP: Map<ScannableFormat, Pair<Int, Int>> =
            mapOf(
                ScannableFormat.Qr to (240 to 240),
                ScannableFormat.Aztec to (240 to 240),
                ScannableFormat.Pdf417 to (320 to 80),
                ScannableFormat.Code128 to (320 to 96),
                ScannableFormat.Code39 to (320 to 96),
                ScannableFormat.Ean13 to (320 to 96),
                ScannableFormat.UpcA to (320 to 96),
            )

        val SPOKEN: Map<ScannableFormat, String> =
            ScannableFormat.entries.associateWith { format ->
                when (format) {
                    ScannableFormat.Qr -> "QR code"
                    ScannableFormat.Aztec -> "Aztec code"
                    ScannableFormat.Pdf417,
                    ScannableFormat.Code128,
                    ScannableFormat.Code39,
                    ScannableFormat.Ean13,
                    ScannableFormat.UpcA,
                    -> "Barcode"
                }
            }
    }
}

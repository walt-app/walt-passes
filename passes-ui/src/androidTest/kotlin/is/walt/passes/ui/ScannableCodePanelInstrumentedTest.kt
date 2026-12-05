package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ScannableCard
import `is`.walt.passes.core.ScannableFormat
import `is`.walt.passes.ui.ScannableFixtures.card
import `is`.walt.passes.ui.core.isolated
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What [ScannableCodePanel] paints, read from pixels on a device, inside a dark face under a dark theme: a
 * composition assertion cannot tell white from a theme colour, and Robolectric cannot capture a node.
 */
@RunWith(AndroidJUnit4::class)
class ScannableCodePanelInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var shown by mutableStateOf(card())
    private var readback by mutableStateOf(true)
    private var control by mutableStateOf(false)
    private var hostWidth by mutableStateOf(361.dp)
    private var fontScale by mutableStateOf(1f)
    private var paintedType by mutableStateOf(true)

    @Test
    fun thePanelIsWhiteWithBlackInkWhateverTheThemeAndTheFaceAroundIt() {
        // The rows the rounded corners do not cut, less the edge columns, which blend with the face.
        val radius = with(composeRule.density) { 12.dp.roundToPx() }

        for (format in listOf(ScannableFormat.Qr, ScannableFormat.Code128)) {
            show(card(format))

            val panel = captured(composeRule.onNodeWithTag(PANEL))
            val text = captured(readback())
            val rows = radius until panel.height - radius
            val body = rows.flatMap { y -> (2 until panel.width - 2).map { x -> panel.at(x, y) } }

            for (corner in panel.corners()) assertWithMessage(format.name).that(corner).isEqualTo(FACE.toArgb())
            assertWithMessage(format.name).that(panel.at(panel.width / 2, 3)).isEqualTo(Color.White.toArgb())
            assertWithMessage(format.name).that(body.all { it.isGrey() }).isTrue()
            assertWithMessage(format.name).that(body.any { it == Color.Black.toArgb() }).isTrue()
            assertWithMessage(format.name).that(text.at(0, 0)).isEqualTo(Color.White.toArgb())
            assertWithMessage(format.name).that(text.pixels.all { it.isGrey() }).isTrue()
            assertWithMessage(format.name).that(text.pixels.any { it.isNear(Color.Black.toArgb()) }).isTrue()
        }
    }

    @Test
    fun theReadbackIsDrawnTheSameWhateverTheHostsTypeCarries() {
        show(card())
        val underPaintedType = captured(readback())

        paintedType = false
        composeRule.waitForIdle()

        // Colour aside, the painted type also strikes the text through and draws it in outline.
        assertNoInkAdded(underPaintedType, captured(readback()))
    }

    @Test
    fun aLongPressUnderAHostsSelectionContainerPaintsNothingOnThePanel() {
        show(card())
        val before = captured(readback())

        readback().performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertNoInkAdded(captured(readback()), before)
    }

    /** A payload may hold combining marks, which stack past their line: the readback is cut near its own bounds. */
    @Test
    fun marksStackedOnTheReadbackReachNeitherTheCodeNorTheFaceAroundThePanel() {
        show(card(payload = "A${MARKS_ABOVE}B$MARKS_BELOW"), showReadback = false)
        assertMarksLeaveALineNothingCuts()
        val codeAlone = captured(code())

        show(shown, showReadback = true)

        assertNoInkAdded(captured(code()), codeAlone)
        for (strip in listOf(OVER_PANEL, UNDER_PANEL)) {
            val face = captured(composeRule.onNodeWithTag(strip))
            assertWithMessage(strip).that(face.pixels.all { it == FACE.toArgb() }).isTrue()
        }
    }

    @Test
    fun atTwiceTheFontScaleOnANarrowFaceTheLastLineOfTheReadbackIsInked() {
        show(card(ScannableFormat.Code128, payload = LONG_LINEAR_PAYLOAD), width = 280.dp, scale = 2f)

        val text = captured(readback())
        val lastLine =
            (text.height * 3 / 4 until text.height).flatMap { y -> (0 until text.width).map { text.at(it, y) } }
        val inked = lastLine.any { it.isNear(Color.Black.toArgb()) }

        assertWithMessage("ink in the readback's last line").that(inked).isTrue()
    }

    // -- helpers -------------------------------------------------------------------------------

    private var composed = false

    private fun show(card: ScannableCard, showReadback: Boolean = true, width: Dp = 361.dp, scale: Float = 1f) {
        shown = card
        readback = showReadback
        hostWidth = width
        fontScale = scale
        if (!composed) {
            composed = true
            composeRule.setContent { Host() }
        }
        composeRule.waitForIdle()
    }

    /**
     * A dark face in a theme whose colours, content colour, selection highlight and type all paint in [THEME_INK],
     * inside a selection container as a host may wrap a screen in one: whatever of that reaches the panel shows.
     */
    @Composable
    private fun Host() {
        val colors = darkColorScheme(primary = THEME_INK, surface = FACE, onSurface = THEME_INK)
        CompositionLocalProvider(
            LocalDensity provides Density(LocalDensity.current.density, fontScale),
            LocalContentColor provides THEME_INK,
        ) {
            MaterialTheme(colors, typography = if (paintedType) PAINTED_TYPE else Typography()) {
                SelectionContainer {
                    Column(Modifier.background(FACE).padding(12.dp).width(hostWidth)) {
                        if (control) {
                            // The marks under test, in the readback's type, on a line nothing cuts.
                            Box(Modifier.testTag(CONTROL).padding(CONTROL_MARGIN)) {
                                Text("A${MARKS_ABOVE}B$MARKS_BELOW", style = controlStyle())
                            }
                        } else {
                            // Unpainted, so anything the panel draws past its own edge shows on them.
                            Box(Modifier.testTag(OVER_PANEL).fillMaxWidth().height(STRIP))
                            ScannableCodePanel(shown, Modifier.testTag(PANEL), showReadback = readback)
                            Box(Modifier.testTag(UNDER_PANEL).fillMaxWidth().height(STRIP))
                        }
                    }
                }
            }
        }
    }

    /** The readback's type, plain and white, so that only the marks ink the control's margin. */
    @Composable
    private fun controlStyle() =
        MaterialTheme.typography.titleMedium.copy(
            color = Color.White,
            background = Color.Unspecified,
            shadow = null,
            textDecoration = TextDecoration.None,
            drawStyle = Fill,
            fontFamily = FontFamily.Monospace,
        )

    private fun code() = composeRule.onNodeWithContentDescription("QR code", useUnmergedTree = true)

    private fun readback() = composeRule.onNodeWithText(isolated(shown.payload), useUnmergedTree = true)

    /**
     * Holds only if this device stacks the marks further from their line than the panel's foot is deep; without it,
     * a font that piled them in place would pass the test of the cut.
     */
    private fun assertMarksLeaveALineNothingCuts() {
        // Shown in the panel's place: left beside it, the control's own marks would be drawn over what is measured.
        control = true
        composeRule.waitForIdle()
        val line = captured(composeRule.onNodeWithTag(CONTROL))
        val beyond = with(composeRule.density) { (CONTROL_MARGIN - PANEL_FOOT).roundToPx() }
        fun inked(rows: IntRange) =
            rows.any { y -> (0 until line.width).any { x -> !line.at(x, y).isNear(FACE.toArgb()) } }

        assertWithMessage("marks above a line nothing cuts").that(inked(0 until beyond)).isTrue()
        assertWithMessage("marks below it").that(inked(line.height - beyond until line.height)).isTrue()
        control = false
        composeRule.waitForIdle()
    }

    private companion object {
        const val PANEL = "panel"
        const val LONG_LINEAR_PAYLOAD = "LIBRARY-CARD-2900-1234-5678-9012"
        const val CONTROL = "control"
        const val OVER_PANEL = "face over the panel"
        const val UNDER_PANEL = "face under the panel"
        val CONTROL_MARGIN = 24.dp
        val STRIP = 24.dp

        // The readback's line ends this far above the panel's lower edge, and less far below the code.
        val PANEL_FOOT = 10.dp

        // In no Material default, and neither white, black nor grey.
        val FACE = Color(0xFF3B2E57)
        val THEME_INK = Color(0xFFE08A3C)

        // The role the readback takes its type from, carrying all a text style can paint or mark with. The brush
        // is a gradient: a text style keeps one over a colour set later, where a solid brush is only a colour.
        val PAINTED_TYPE =
            Typography().run {
                copy(
                    titleMedium =
                        titleMedium.copy(
                            brush = Brush.linearGradient(listOf(THEME_INK, FACE)),
                            background = THEME_INK,
                            shadow = Shadow(THEME_INK, Offset(4f, 4f), blurRadius = 4f),
                            textDecoration = TextDecoration.LineThrough,
                            drawStyle = Stroke(width = 3f),
                        ),
                )
            }
    }
}

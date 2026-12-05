package `is`.walt.passes.ui.internal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.ui.core.isolated
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The size a primary value is drawn at: the host's display size, a smaller one of its scale, or the floor, wrapped. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrimaryValueTypeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val scale = Typography()
    private val type = primaryValueType(scale.displayLarge, scale)

    @Test
    fun aValueThatFitsKeepsTheDisplaySize() {
        val layout = layoutOf("CPH", width = 200.dp)

        assertThat(sizeOf(layout)).isEqualTo(57.sp)
        assertThat(layout.lineCount).isEqualTo(1)
    }

    @Test
    fun aValueTooWideTakesTheLargestSizeOfTheScaleThatHoldsItOnOneLine() {
        val drawn =
            listOf(240.dp, 160.dp, 130.dp, 110.dp, 90.dp).associateWith { width ->
                val layout = layoutOf("Lisboa", width)
                assertWithMessage("$width").that(layout.lineCount).isEqualTo(1)
                assertWithMessage("$width").that(layout.isLineEllipsized(0)).isFalse()
                sizeOf(layout)
            }

        assertThat(drawn.values.map { it.value }).isInOrder(Comparator.reverseOrder<Float>())
        assertThat(drawn.values.toSet().size).isAtLeast(4)
        for ((width, size) in drawn) {
            val larger = SCALE.lastOrNull { it.value > size.value } ?: continue
            assertWithMessage("$width holds $larger").that(widthAt("Lisboa", larger)).isGreaterThan(px(width))
        }
    }

    @Test
    fun aValueNoSizeHoldsOnOneLineWrapsAtTheSmallestUncut() {
        val layout = layoutOf("Copenhagen Central Station", width = 130.dp)

        assertThat(sizeOf(layout)).isEqualTo(24.sp)
        assertThat(layout.lineCount).isGreaterThan(1)
        assertThat((0 until layout.lineCount).any(layout::isLineEllipsized)).isFalse()
        assertThat(layout.didOverflowHeight).isFalse()
    }

    /** The host's line height is in sp: left so, a value drawn at 24 sp would stand in a line made for 57. */
    @Test
    fun aLineIsAsTallAsItsOwnSizeAsks() {
        val wrapped = layoutOf("Copenhagen Central Station", width = 130.dp)

        assertThat(wrapped.lineHeightPx()).isAtMost(px(24.dp) * 1.25f)
    }

    @Test
    fun atTwiceTheFontScaleAValueStillShrinksToOneLine() {
        // Android scales large type by less than the font scale, so the display size is well under 114 dp here.
        val layout = layoutOf("CPH", width = 100.dp, fontScale = 2f)

        assertThat(layout.lineCount).isEqualTo(1)
        assertThat(layout.isLineEllipsized(0)).isFalse()
        assertThat(sizeOf(layout, fontScale = 2f).value).isLessThan(57f)
    }

    @Test
    fun aHostThatAsksTheValueForItsIntrinsicHeightGetsOne() {
        composeRule.setContent {
            MaterialTheme(typography = scale) {
                Row(Modifier.width(200.dp).height(IntrinsicSize.Min)) {
                    IssuerText("CPH", type.style, Color.Black, washed = false, autoSize = type.autoSize)
                }
            }
        }

        assertThat(composeRule.onNodeWithText(isolated("CPH")).fetchSemanticsNode().size.height).isGreaterThan(0)
    }

    /** A pass can hold thousands of characters in a value: one that wraps is laid out once to find that out. */
    @Test
    fun aValueThatWrapsAtTheSmallestIsTriedAtNoOtherSize() {
        val tried = mutableListOf<TextUnit>()

        val wrapped = largestOnOneLine(SCALE) { size -> false.also { tried += size } }

        assertThat(wrapped).isEqualTo(24.sp)
        assertThat(tried).containsExactly(24.sp)
    }

    @Test
    fun aValueThatFitsIsTriedFromTheLargestSizeDown() {
        val tried = mutableListOf<TextUnit>()

        val fitted = largestOnOneLine(SCALE) { size -> (size.value <= 36f).also { tried += size } }

        assertThat(fitted).isEqualTo(36.sp)
        assertThat(tried).containsExactly(24.sp, 57.sp, 45.sp, 36.sp).inOrder()
    }

    @Test
    fun theSizesAreTheHostScalesOwnFromTheDisplaySizeDownToTheFloor() {
        val generic = primaryValueType(scale.headlineLarge, scale).autoSize

        assertThat((type.autoSize as LargestOnOneLine).sizes).containsExactlyElementsIn(SCALE).inOrder()
        assertThat((generic as LargestOnOneLine).sizes).containsExactly(32.sp, 28.sp, 24.sp).inOrder()
    }

    @Test
    fun aScaleNotInSpOrADisplaySizeAtTheFloorIsDrawnAsItIs() {
        val relative = TextStyle(fontSize = 2.em)

        assertThat(primaryValueType(relative, scale)).isEqualTo(PrimaryValueType(relative, autoSize = null))
        assertThat(primaryValueType(scale.headlineSmall, scale).autoSize).isNull()
        assertThat(primaryValueType(TextStyle.Default, scale).autoSize).isNull()
    }

    // -- helpers -------------------------------------------------------------------------------

    private var shownWidth by mutableStateOf(0.dp)
    private var shownText by mutableStateOf("")
    private var shownFontScale by mutableStateOf(1f)
    private var shownStyle by mutableStateOf(type.style)
    private var shownSizing by mutableStateOf<TextAutoSize?>(null)
    private var sizing = type.autoSize
    private var composed = false

    private fun layoutOf(text: String, width: Dp, fontScale: Float = 1f): TextLayoutResult =
        layout(text, width, fontScale, type.style, sizing)

    /** How wide [text] is on one line at [size], with nothing choosing the size. */
    private fun widthAt(text: String, size: TextUnit): Float =
        layout(text, WIDE, fontScale = 1f, type.style.copy(fontSize = size), sizing = null).getLineRight(0)

    /** The size of the scale a layout was drawn at, told by how tall a line of that size is. */
    private fun sizeOf(layout: TextLayoutResult, fontScale: Float = 1f): TextUnit {
        val heights =
            SCALE.associateWith { layout("X", WIDE, fontScale, type.style.copy(fontSize = it), null).lineHeightPx() }
        assertThat(heights.values.toSet()).hasSize(SCALE.size)
        // The nearest: a line of a wrapped value is a pixel off a lone line's height.
        return heights.entries.minBy { abs(it.value - layout.lineHeightPx()) }.key
    }

    private fun layout(
        text: String,
        width: Dp,
        fontScale: Float,
        style: TextStyle,
        sizing: TextAutoSize?,
    ): TextLayoutResult {
        shownText = text
        shownWidth = width
        shownFontScale = fontScale
        shownStyle = style
        shownSizing = sizing
        if (!composed) {
            composed = true
            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, shownFontScale)) {
                    MaterialTheme(typography = scale) {
                        Box(Modifier.width(shownWidth)) {
                            IssuerText(shownText, shownStyle, Color.Black, washed = false, autoSize = shownSizing)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val results = mutableListOf<TextLayoutResult>()
        val node = composeRule.onNodeWithText(isolated(text)).fetchSemanticsNode()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        return results.single()
    }

    private fun TextLayoutResult.lineHeightPx(): Float = getLineBottom(0) - getLineTop(0)

    private fun px(dp: Dp): Float = with(composeRule.density) { dp.toPx() }

    private companion object {
        val SCALE = listOf(57.sp, 45.sp, 36.sp, 32.sp, 28.sp, 24.sp)
        val WIDE = 4_000.dp
    }
}

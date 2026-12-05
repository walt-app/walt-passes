package `is`.walt.passes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.PassFaceFixtures.HOST_SURFACE
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.internal.FACE_ROW_GAP
import `is`.walt.passes.ui.internal.faceImageBounds
import org.junit.Rule

/** A [PassFront] on a device's screen, and what the pixel tests of the pass face read from it. */
abstract class PassFaceDeviceTestBase {

    @get:Rule
    val composeRule = createComposeRule()

    protected var shown by mutableStateOf(pass())
    protected var label by mutableStateOf<String?>(null)
    protected var direction by mutableStateOf(LayoutDirection.Ltr)
    protected var status by mutableStateOf<SignatureStatus>(SignatureStatus.Unsigned)
    protected var showExpired by mutableStateOf(true)
    protected val cache = PassImageCache()

    private var composed = false

    protected fun show(pass: Pass) {
        shown = pass
        if (!composed) {
            composed = true
            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides direction) { PassFaceHost { Screen() } }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun Screen() {
        Column(Modifier.background(HOST_SURFACE).padding(12.dp).width(361.dp)) {
            // The control: the marks under test on a line nothing cuts.
            Box(Modifier.testTag(CONTROL).padding(CONTROL_MARGIN)) {
                val marked = "A${MARKS_ABOVE}B$MARKS_BELOW"
                Text(marked, color = Color.White, style = MaterialTheme.typography.labelSmall)
            }
            PassFront(
                pass = shown,
                signatureStatus = status,
                telemetry = NoopUiTelemetryGuard,
                modifier = Modifier.testTag(FACE),
                userLabel = label,
                nowEpochMillis = 0L,
                showExpiredOverlay = showExpired,
                imageCache = cache,
            )
        }
    }

    protected fun awaitDecodeOf(image: ImageBytes, slotWidth: Dp, slotHeight: Dp) =
        awaitDecodeOf(image, faceImageBounds(slotWidth, slotHeight, composeRule.density))

    protected fun awaitDecodeOf(image: ImageBytes, bounds: ImageRenderBounds) {
        composeRule.waitUntil(WAIT_MS) { cache.lookup(image, bounds).cached() is PassImage.Decoded }
        composeRule.waitForIdle()
    }

    /**
     * Holds only if this device stacks the marks further from their line than any part these tests guard; without
     * it, a font that piled them in place would pass every test of the clip.
     */
    protected fun assertMarksLeaveALineNothingCuts() {
        val control = captured(composeRule.onNodeWithTag(CONTROL))
        // Past a whole row gap: the badge and the name line are that far from the text around them.
        val beyond = with(composeRule.density) { (CONTROL_MARGIN - FACE_ROW_GAP).roundToPx() }
        fun inked(rows: IntRange) =
            rows.any { y -> (0 until control.width).any { x -> !control.at(x, y).isNear(HOST_SURFACE.toArgb()) } }

        assertWithMessage("marks above a line nothing cuts").that(inked(0 until beyond)).isTrue()
        assertWithMessage("marks below it").that(inked(control.height - beyond until control.height)).isTrue()
    }

    /** A blend rounds each channel on its own, so flat blended paint is held to [BLEND_TOLERANCE] a channel. */
    protected fun assertNear(pixel: Int, expected: Color) {
        assertWithMessage("%08X is not %08X".format(pixel, expected.toArgb()))
            .that(pixel.isNear(expected.toArgb(), BLEND_TOLERANCE))
            .isTrue()
    }

    /** Whether each channel is within the span of [colors]: an antialiased edge blends the colours it joins. */
    protected fun Int.liesBetween(colors: List<Color>): Boolean {
        val spans = colors.map { it.toArgb().channels() }
        return channels().withIndex().all { (index, channel) ->
            channel in spans.minOf { it[index] } - GLYPH_TOLERANCE..spans.maxOf { it[index] } + GLYPH_TOLERANCE
        }
    }

    protected companion object {
        const val FACE = "face"
        const val CONTROL = "control"
        val CONTROL_MARGIN = 24.dp
        const val WAIT_MS = 10_000L
        const val BLEND_TOLERANCE = 2

        // In no fixture colour and no Material default.
        val IMAGE_RED = Color(0xFFC81E5A)
        val IMAGE_GREEN = Color(0xFF2AA05A)
        val IMAGE_BLUE = Color(0xFF2A4BD8)
    }
}

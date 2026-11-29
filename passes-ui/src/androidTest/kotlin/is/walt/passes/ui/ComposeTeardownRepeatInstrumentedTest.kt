package `is`.walt.passes.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.ImageRole
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import java.io.ByteArrayOutputStream

// Temporary: repeats the two decoded-image composition tests, each in its own activity, to show the teardown
// crash is gone on every API leg. Removed before merge.
@RunWith(Parameterized::class)
class ComposeTeardownRepeatInstrumentedTest(
    @Suppress("unused") private val run: Int,
) {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun decodedImageDraws() {
        composeRule.setContent { TestImage(png(width = 2000, height = 100), cache = null) }

        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithContentDescription(DESCRIPTION).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun cachedImageDrawsInTheFirstFrame() {
        val cache = PassImageCache()
        val png = png(width = 64, height = 64)
        var shown by mutableStateOf(true)
        composeRule.setContent { if (shown) TestImage(png, cache) }
        composeRule.waitUntil(TIMEOUT_MS) {
            composeRule.onAllNodesWithContentDescription(DESCRIPTION).fetchSemanticsNodes().isNotEmpty()
        }
        shown = false
        composeRule.waitForIdle()

        composeRule.mainClock.autoAdvance = false
        shown = true
        composeRule.mainClock.advanceTimeByFrame()

        assertThat(composeRule.onAllNodesWithContentDescription(DESCRIPTION).fetchSemanticsNodes()).hasSize(1)
    }

    @Composable
    private fun TestImage(
        png: ByteArray,
        cache: PassImageCache?,
    ) {
        BoundedImage(
            bytes = ImageBytes(png),
            role = ImageRole.Logo,
            contentDescription = DESCRIPTION,
            telemetry = NoopUiTelemetryGuard,
            modifier = Modifier.size(48.dp),
            cache = cache,
        )
    }

    private fun png(
        width: Int,
        height: Int,
    ): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            bitmap.recycle()
            out.toByteArray()
        }
    }

    companion object {
        private const val DESCRIPTION = "logo"
        private const val TIMEOUT_MS = 10_000L

        @JvmStatic
        @Parameterized.Parameters(name = "run {0}")
        fun runs(): List<Int> = (1..200).toList()
    }
}

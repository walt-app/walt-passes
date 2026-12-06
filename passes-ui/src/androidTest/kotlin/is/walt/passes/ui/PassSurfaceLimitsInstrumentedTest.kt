package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.Barcode
import `is`.walt.passes.core.BarcodeFormat
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.internal.BARCODE_RENDER_FAILURE_DESCRIPTION
import `is`.walt.passes.ui.internal.MAX_BACK_HEIGHT_PX
import `is`.walt.passes.ui.internal.MAX_FACE_HEIGHT_PX
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a device, where the platform refuses to draw a bitmap that is too large and Compose refuses a layout that is
 * too tall: the cases here reach neither limit, and the screen that shows them draws.
 */
@RunWith(AndroidJUnit4::class)
class PassSurfaceLimitsInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aCode128OfTheLongestMessageIsABlankAndTheFaceDraws() {
        showAndDraw { Face(pass(barcode = code128("A".repeat(8192)))) }

        assertTheCodeIsADescribedBlank()
    }

    /** This one is short enough to be encoded, so the matrix the writer returns is what is refused. */
    @Test
    fun aCode128ThatChangesCodeSetAtEveryCharacterIsABlankAndTheFaceDraws() {
        showAndDraw { Face(pass(barcode = code128(SWITCHING))) }

        assertTheCodeIsADescribedBlank()
    }

    @Test
    fun barcodeViewDrawsABlankForACodeOverItsPixelBudget() {
        showAndDraw { BarcodeView(code128(SWITCHING), Modifier.testTag(CODE)) }

        // The blank alone: a symbol would take the whole width it is given, and there is no altText under it.
        composeRule.onNodeWithTag(CODE).assertWidthIsEqualTo(320.dp).assertHeightIsEqualTo(96.dp)
    }

    @Test
    fun aFaceAtItsTallestOverABackgroundDraws() {
        val ticket = pass(PassType.EventTicket, fields = PassFields(secondary = tallFields(4)), images = BACKGROUND)

        showAndDraw { Face(ticket) }

        assertThat(heightOf(FACE)).isIn(MAX_FACE_HEIGHT_PX - lineSlack()..MAX_FACE_HEIGHT_PX)
    }

    @Test
    fun aBackAtItsTallestDraws() {
        // Two such fields are taller than the back's bound on any phone's screen; more are left to the JVM tests.
        val back = pass().copy(backFields = tallFields(2))

        showAndDraw {
            PassBack(
                pass = back,
                onUrlIntent = {},
                onPhoneIntent = {},
                onEmailIntent = {},
                telemetry = telemetry,
                modifier = Modifier.testTag(BACK),
            )
        }

        assertThat(heightOf(BACK)).isIn(MAX_BACK_HEIGHT_PX - lineSlack()..MAX_BACK_HEIGHT_PX)
    }

    private val telemetry = RefusalRecorder()

    @Composable
    private fun Face(pass: Pass) {
        PassFront(pass, SignatureStatus.Unsigned, telemetry, Modifier.testTag(FACE))
    }

    /** Shows [content] in a vertical scroll, as a host does, and draws a frame of it. */
    private fun showAndDraw(content: @Composable () -> Unit) {
        composeRule.setContent {
            PassFaceHost {
                Column(Modifier.width(361.dp).verticalScroll(rememberScrollState())) { content() }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureToImage()
    }

    private fun assertTheCodeIsADescribedBlank() {
        composeRule.onNodeWithContentDescription(BARCODE_RENDER_FAILURE_DESCRIPTION, useUnmergedTree = true)
            .assertExists()
    }

    private fun heightOf(tag: String): Int = composeRule.onNodeWithTag(tag).fetchSemanticsNode().size.height

    /** A surface cut at its tallest ends short of it by less than the line of text that did not fit whole. */
    private fun lineSlack(): Int = with(composeRule.density) { 48.dp.roundToPx() }

    private fun code128(message: String) = Barcode(BarcodeFormat.Code128, message, "iso-8859-1", altText = null)

    private companion object {
        const val FACE = "face"
        const val BACK = "back"
        const val CODE = "code"

        /** A control character then a lower-case letter, over and over: the writer changes code set at each one. */
        val SWITCHING = "\u0001a".repeat(330)
        val BACKGROUND = mapOf(ImageRole.Background to PassFaceFixtures.solidPng(4, 4, Color.Red))

        fun tallFields(count: Int): List<PassField> = (1..count).map { field("tall$it", value = "\n".repeat(8192)) }
    }
}

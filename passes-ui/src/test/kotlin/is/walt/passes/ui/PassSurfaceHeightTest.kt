package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ImageKind
import `is`.walt.passes.core.ImageRole
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.PassField
import `is`.walt.passes.core.PassFields
import `is`.walt.passes.core.PassInstant
import `is`.walt.passes.core.PassType
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.PassFaceFixtures.field
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.PassFaceFixtures.qr
import `is`.walt.passes.ui.internal.MAX_BACK_HEIGHT_PX
import `is`.walt.passes.ui.internal.MAX_FACE_HEIGHT_PX
import `is`.walt.passes.ui.internal.PassFaceTags
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * `PassFront` and `PassBack` where a host leaves their height open: each is laid out no taller than its bound,
 * and at the height of what it holds under that. Only the height is held here, not the time or memory a pass costs.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w480dp-h2000dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PassSurfaceHeightTest : PassFaceTestBase() {

    @Test
    fun aFaceWithABackgroundIsLaidOutAtItsTallestAndNoTaller() {
        val ticket = pass(PassType.EventTicket, fields = PassFields(secondary = tallFields(4)), images = BACKGROUND)

        showFace(ticket)

        assertCutAt(MAX_FACE_HEIGHT_PX, boundsOf(FACE).height)
        assertThat(boundsOf(PassFaceTags.BACKGROUND).height).isEqualTo(boundsOf(FACE).height)
    }

    /** Forty such primary fields, a row each, are taller than any size Compose lays out. */
    @Test
    fun aFaceWhoseTextIsTallerThanAnyLayoutIsLaidOutNoTallerThanItsTallest() {
        showFace(pass(fields = PassFields(primary = tallFields(40))))

        assertCutAt(MAX_FACE_HEIGHT_PX, boundsOf(FACE).height)
    }

    /** Each style's own rows, the route, the strip and the thumbnail included, are cut as a plain row is. */
    @Test
    fun everyStyleWithTallTextInEveryFieldIsLaidOutNoTallerThanItsTallest() {
        val fields = PassFields(tallFields(3), tallFields(3), tallFields(4), tallFields(4))
        val images = ImageRole.entries.associateWith { PassFaceFixtures.solidPng(8, 8, Color.Red) }
        for (type in PassType.entries) {
            // With no strip an event ticket draws its background and thumbnail instead.
            for (drawn in listOf(images, images.filterKeys { it.kind != ImageKind.Strip })) {
                showFace(pass(type, logoText = "\n".repeat(256), fields = fields, barcode = qr(), images = drawn))

                assertWithMessage("$type").that(boundsOf(FACE).height).isAtMost(MAX_FACE_HEIGHT_PX.toFloat())
            }
        }
    }

    @Test
    fun aFaceUnderItsTallestIsAsTallAsWhatItHolds() {
        showFace(pass(barcode = null))

        val face = boundsOf(FACE)
        assertThat(face.height).isLessThan(MAX_FACE_HEIGHT_PX.toFloat())
        assertThat(boundsOf(PassFaceTags.FOOT).bottom).isWithin(1f).of(face.bottom)
    }

    @Test
    fun aFaceAtItsTallestStillDrawsTheSignedNameAndTheBadge() {
        showFace(pass(fields = PassFields(secondary = tallFields(4))))

        assertDrawnInsideTheFace(PassFaceTags.NAME)
        assertDrawnInsideTheFace(PassFaceTags.BADGE)
    }

    @Test
    fun aWashedFaceAtItsTallestStillDrawsTheExpiredLabel() {
        val expired = pass(fields = PassFields(secondary = tallFields(4)), expirationDate = PassInstant(EXPIRY))

        showFace(expired, now = EXPIRY + 1)

        assertCutAt(MAX_FACE_HEIGHT_PX, boundsOf(FACE).height)
        assertDrawnInsideTheFace(PassFaceTags.EXPIRED_LABEL)
        assertDrawnInsideTheFace(PassFaceTags.NAME)
    }

    /** A host that sizes a row by what it holds asks the face how tall it would be, without laying it out. */
    @Test
    fun aHostThatAsksTheFaceItsHeightIsToldNoMoreThanItsTallest() {
        for (asked in listOf(IntrinsicSize.Min, IntrinsicSize.Max)) {
            showBesideARuleAsTallAsTheRowIsTold(asked) { modifier ->
                PassFront(
                    pass = pass(fields = PassFields(primary = tallFields(40))),
                    signatureStatus = SignatureStatus.Unsigned,
                    telemetry = telemetry,
                    modifier = modifier.testTag(FACE),
                )
            }

            assertCutAt(MAX_FACE_HEIGHT_PX, boundsOf(RULE).height)
            assertCutAt(MAX_FACE_HEIGHT_PX, boundsOf(FACE).height)
        }
    }

    @Test
    fun aHostThatAsksTheBackItsHeightIsToldNoMoreThanItsTallest() {
        for (asked in listOf(IntrinsicSize.Min, IntrinsicSize.Max)) {
            showBesideARuleAsTallAsTheRowIsTold(asked) { modifier ->
                PassBack(
                    pass = pass().copy(backFields = tallFields(60)),
                    onUrlIntent = {},
                    onPhoneIntent = {},
                    onEmailIntent = {},
                    telemetry = telemetry,
                    modifier = modifier.testTag(BACK),
                )
            }

            assertCutAt(MAX_BACK_HEIGHT_PX, boundsOf(RULE).height)
            assertCutAt(MAX_BACK_HEIGHT_PX, boundsOf(BACK).height)
        }
    }

    @Test
    fun aFaceAtItsTallestHasNoRoomLeftForItsCode() {
        showFace(pass(fields = PassFields(secondary = tallFields(4)), barcode = qr()))

        val panel = boundsOf(PassFaceTags.CODE_PANEL)
        assertThat(panel.height).isLessThan(px(LINE_SLACK))
        assertThat(boundsOf(FACE).holds(panel)).isTrue()
    }

    @Test
    fun aHostsSmallerHeightStands() {
        show(pass(fields = PassFields(secondary = tallFields(4))), height = 300.dp)

        assertThat(boundsOf(FACE).height).isWithin(1f).of(px(300.dp))
    }

    @Test
    fun aBackWhoseTextIsTallerThanAnyLayoutIsLaidOutNoTallerThanItsTallest() {
        showBack(pass().copy(backFields = tallFields(60)))

        assertCutAt(MAX_BACK_HEIGHT_PX, boundsOf(BACK).height)
    }

    @Test
    fun aBackUnderItsTallestIsAsTallAsWhatItHolds() {
        val fields = listOf(field("terms", value = "No refunds."), field("help", value = "Ask us."))

        showBack(pass().copy(backFields = fields))

        val back = boundsOf(BACK)
        assertThat(back.height).isLessThan(MAX_BACK_HEIGHT_PX.toFloat())
        val lastValue = composeRule.onNodeWithText("Ask us.", useUnmergedTree = true).bounds()
        assertThat(back.bottom - lastValue.bottom).isWithin(1f).of(px(BACK_INSET))
    }

    /** No taller than [maxPx], and short of it by less than the line of text that did not fit whole. */
    private fun assertCutAt(maxPx: Int, height: Float) {
        assertThat(height).isAtMost(maxPx.toFloat())
        assertThat(height).isGreaterThan(maxPx - px(LINE_SLACK))
    }

    private fun assertDrawnInsideTheFace(tag: String) {
        val slot = boundsOf(tag)
        assertWithMessage("$tag has a height").that(slot.height).isGreaterThan(0f)
        assertWithMessage("$tag inside the face").that(boundsOf(FACE).holds(slot)).isTrue()
    }

    private fun showFace(pass: Pass, now: Long = 0L) =
        showInAVerticalScroll {
            PassFront(
                pass = pass,
                signatureStatus = SignatureStatus.Unsigned,
                telemetry = telemetry,
                modifier = Modifier.testTag(FACE),
                nowEpochMillis = now,
            )
        }

    private fun showBack(pass: Pass) =
        showInAVerticalScroll {
            PassBack(
                pass = pass,
                onUrlIntent = {},
                onPhoneIntent = {},
                onEmailIntent = {},
                telemetry = telemetry,
                modifier = Modifier.testTag(BACK),
            )
        }

    /** A row as tall as its content says it is, which the rule beside the surface then fills. */
    private fun showBesideARuleAsTallAsTheRowIsTold(asked: IntrinsicSize, surface: @Composable (Modifier) -> Unit) =
        showInAVerticalScroll {
            Row(Modifier.height(asked)) {
                surface(Modifier.weight(1f))
                Box(Modifier.width(1.dp).fillMaxHeight().testTag(RULE))
            }
        }

    private var scrolled by mutableStateOf<@Composable () -> Unit>({})
    private var scrollIsSet = false

    /** A vertical scroll offers its content any height, which is how a host shows a face or a back. */
    private fun showInAVerticalScroll(content: @Composable () -> Unit) {
        scrolled = content
        // A test rule takes content once; what is shown later replaces the first inside it.
        if (!scrollIsSet) {
            scrollIsSet = true
            composeRule.setContent {
                PassFaceHost {
                    Column(Modifier.width(FACE_WIDTH).verticalScroll(rememberScrollState())) { scrolled() }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private companion object {
        const val BACK = "back"
        const val RULE = "rule"
        const val EXPIRY = 1_700_000_000_000L
        val BACK_INSET = 20.dp
        val LINE_SLACK = 48.dp
        val BACKGROUND = mapOf(ImageRole.Background to PassFaceFixtures.solidPng(4, 4, Color.Red))

        /** Fields whose values are the most line feeds a value may hold. */
        fun tallFields(count: Int): List<PassField> = (1..count).map { field("tall$it", value = "\n".repeat(8192)) }
    }
}

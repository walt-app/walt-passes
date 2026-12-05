package `is`.walt.passes.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.core.ImageBytes
import `is`.walt.passes.core.Pass
import `is`.walt.passes.core.SignatureStatus
import `is`.walt.passes.ui.PassFaceFixtures.pass
import `is`.walt.passes.ui.core.isolated
import `is`.walt.passes.ui.internal.PassFaceTags
import `is`.walt.passes.ui.theme.DisplayFace
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit

/** A composed [PassFront], and what the Robolectric tests of the pass face read from it. */
abstract class PassFaceTestBase {

    @get:Rule
    val composeRule = createComposeRule()

    protected val telemetry = RefusalRecorder()
    protected var shown by mutableStateOf(pass())
    protected var status by mutableStateOf<SignatureStatus>(SignatureStatus.Unsigned)

    private var shows by mutableStateOf(0)
    private var content by mutableStateOf<@Composable () -> Unit>({})

    /** The cache a face is shown with unless [show] is given another. */
    protected open val cache: PassImageCache? = null

    /** The host's display face a face is shown in unless [show] is given another: none. */
    protected open val displayFace: DisplayFace? = null

    // Robolectric's native graphics abort the JVM when two threads race to be their first user, as two images of one
    // face decoding at once can be. One decode on the test's thread is that first use.
    @Before
    fun useNativeGraphicsOnceFromThisThread() {
        decodePassImage(PassFaceFixtures.solidPng(1, 1, Color.Black).bytes, ImageRenderBounds.Default)
    }

    /** Shows [pass] in a face composed afresh, so one test may show several. */
    @Suppress("LongParameterList")
    protected fun show(
        pass: Pass,
        userLabel: String? = null,
        cache: PassImageCache? = this.cache,
        width: Dp = FACE_WIDTH,
        fontScale: Float = 1f,
        direction: LayoutDirection = LayoutDirection.Ltr,
        height: Dp = Dp.Unspecified,
        now: Long = 0L,
        showBadge: Boolean = true,
        showExpired: Boolean = true,
        displayFace: DisplayFace? = this.displayFace,
    ) {
        shown = pass
        shows++
        content = {
            CompositionLocalProvider(
                LocalDensity provides Density(LocalDensity.current.density, fontScale),
                LocalLayoutDirection provides direction,
            ) {
                PassFaceHost(displayFace) {
                    // An unspecified height leaves the face as tall as it asks to be.
                    Box(Modifier.width(width).height(height)) {
                        PassFront(
                            pass = shown,
                            signatureStatus = status,
                            telemetry = telemetry,
                            modifier = Modifier.testTag(FACE),
                            userLabel = userLabel,
                            nowEpochMillis = now,
                            showSignatureBadge = showBadge,
                            showExpiredOverlay = showExpired,
                            imageCache = cache,
                        )
                    }
                }
            }
        }
        // A test rule takes content once; later faces replace the first inside it.
        if (shows == 1) composeRule.setContent { key(shows) { content() } }
        composeRule.waitForIdle()
    }

    protected fun awaitDecodeOf(image: ImageBytes, cache: PassImageCache, bounds: ImageRenderBounds) {
        // Idle first: a face just given another pass has not yet composed the image that asks for the decode.
        composeRule.waitForIdle()
        composeRule.waitUntil(WAIT_MS) { cache.lookup(image, bounds).cached() is PassImage.Decoded }
        composeRule.waitForIdle()
    }

    /** Waits until the face has reported [count] refusals, and has settled on them. */
    protected fun awaitRefusals(count: Int) {
        composeRule.waitForIdle()
        composeRule.waitUntil(WAIT_MS) { telemetry.refusals.size == count }
        composeRule.waitForIdle()
    }

    /**
     * Lets every decode asked for so far finish and report. Both decode slots are held at once, which their queue
     * allows only once all that was ahead of them has run; a decode still on its thread would otherwise go unseen.
     */
    protected fun awaitDecodesAskedFor() {
        composeRule.waitForIdle()
        val bothSlots = CyclicBarrier(DECODE_PARALLELISM)
        runBlocking {
            List(DECODE_PARALLELISM) {
                async(passImageDecodeDispatcher) { bothSlots.await(WAIT_MS, TimeUnit.MILLISECONDS) }
            }.awaitAll()
        }
        composeRule.waitForIdle()
    }

    protected fun px(dp: Dp): Float = with(composeRule.density) { dp.toPx() }

    protected fun allNodes(): List<SemanticsNode> {
        fun SemanticsNode.withDescendants(): List<SemanticsNode> =
            listOf(this) + children.flatMap { it.withDescendants() }
        return composeRule.onRoot(useUnmergedTree = true).fetchSemanticsNode().withDescendants()
    }

    protected fun boundsOf(tag: String): Rect = composeRule.onNodeWithTag(tag, useUnmergedTree = true).bounds()

    protected fun boundsOfText(text: String): Rect =
        composeRule.onNodeWithText(isolated(text), useUnmergedTree = true).bounds()

    protected fun layoutOfText(text: String): TextLayoutResult {
        val node = composeRule.onNodeWithText(isolated(text), useUnmergedTree = true).fetchSemanticsNode()
        return checkNotNull(node.textLayout())
    }

    /** How tall the first line of [text] is drawn, which follows the size its type was laid out at. */
    protected fun lineHeightOf(text: String): Float = layoutOfText(text).let { it.getLineBottom(0) - it.getLineTop(0) }

    protected fun isDrawn(tag: String): Boolean = allNodes().any { it.tag() == tag }

    protected fun contentDescriptions(): List<List<String>> =
        allNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.ContentDescription) }

    protected fun assertNoOverlapWithTheKernelsSlots(slot: String) {
        val image = boundsOf(slot)
        val kernelSlots = listOf(PassFaceTags.NAME, PassFaceTags.BADGE, PassFaceTags.CODE_PANEL)
        // The expired label is on a washed face alone.
        for (kernelSlot in kernelSlots + listOf(PassFaceTags.EXPIRED_LABEL).filter(::isDrawn)) {
            assertWithMessage("$slot over $kernelSlot").that(image.overlaps(boundsOf(kernelSlot))).isFalse()
        }
    }

    /** Every text on the face with where it sits, which is what a refused image must not move. */
    protected fun layoutOfTexts(): List<String> = allNodes().filter { it.texts().isNotEmpty() }.map { it.describe() }

    protected fun assertNothingLeavesTheFace() {
        val face = boundsOf(FACE)
        for (node in allNodes()) {
            assertWithMessage("${node.describe()} inside the face").that(face.holds(node.laidOut())).isTrue()
        }
    }

    /** The shown pass draws one face, the badge apart, whichever signature status it is given. */
    protected fun assertOneFaceAtEveryStatus() {
        val faces =
            PassFaceFixtures.STATUSES.map { next ->
                status = next
                composeRule.waitForIdle()
                allNodes().filterNot { it.tag() == PassFaceTags.BADGE }.map { it.describe() }
            }
        assertThat(faces.distinct()).hasSize(1)
        assertThat(faces.first()).isNotEmpty()
    }

    protected companion object {
        const val FACE = "face"
        const val WAIT_MS = 5_000L
        val FACE_WIDTH = 361.dp
    }
}

internal fun SemanticsNodeInteraction.bounds(): Rect = fetchSemanticsNode().laidOut()

/** Where a node is laid out. `boundsInRoot` is cut to the face's clip, so it cannot show a node leaving it. */
internal fun SemanticsNode.laidOut(): Rect =
    layoutInfo.coordinates.let { it.findRootCoordinates().localBoundingBoxOf(it, clipBounds = false) }

internal fun SemanticsNode.texts(): List<String> = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

internal fun SemanticsNode.tag(): String? = config.getOrNull(SemanticsProperties.TestTag)

internal fun SemanticsNode.describe(): String =
    "${tag()} ${texts()} ${config.getOrNull(SemanticsProperties.ContentDescription)} ${laidOut()}"

internal fun SemanticsNode.textLayout(): TextLayoutResult? {
    val results = mutableListOf<TextLayoutResult>()
    config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
    return results.firstOrNull()
}

/** Whether a text is cut. Not `hasVisualOverflow`: for a plain string that compares with the width on offer. */
internal fun TextLayoutResult.isCut(): Boolean = didOverflowHeight || (0 until lineCount).any(::isLineEllipsized)

/** Whether [other] lies inside this rectangle, to within a pixel. */
internal fun Rect.holds(other: Rect): Boolean =
    other.left >= left - 1f && other.top >= top - 1f && other.right <= right + 1f && other.bottom <= bottom + 1f

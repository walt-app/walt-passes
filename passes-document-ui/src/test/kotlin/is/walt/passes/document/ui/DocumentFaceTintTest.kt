package `is`.walt.passes.document.ui

import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import `is`.walt.passes.document.PdfDocument
import `is`.walt.passes.document.PdfDocumentId
import `is`.walt.passes.ui.core.faceIsTinted
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * `DocumentView.faceTint` colours the frame, never the content: the render request stays
 * constant-derived under any tint. The on-device geometry pin is in `DocumentViewInstrumentedTest`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DocumentFaceTintTest {

    @get:Rule
    val composeRule = createComposeRule()

    // One tint of a host palette; nothing here may depend on its value.
    private val denim = Color(0xFFCEE6FF)

    // Closed in @After, not inside the test: the documented pdfFile / imageFile contract
    // is that the fd outlives the composition.
    private val openFds = mutableListOf<ParcelFileDescriptor>()
    private val tempFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        openFds.forEach { it.close() }
        tempFiles.forEach { it.delete() }
    }

    @Test
    fun faceTintLeavesThePageRenderRequestUnchanged() {
        // Every argument the pager hands the isolated renderer — page index, requested
        // pixel size, source rect — has to be identical to the untinted composition's.
        // Both surfaces are composed once, in DELIBERATELY DIFFERENT slot sizes: the
        // request is supposed to be slot-independent, so differing slots turn the equality
        // below into a check on that too, and the one-setContent-per-rule limit means
        // this is the only shot at composing both.
        val untinted = RecordingRenderer(PAGE_COUNT)
        val tinted = RecordingRenderer(PAGE_COUNT)
        var density: Density? = null
        composeRule.setContent {
            density = LocalDensity.current
            ThemedHost {
                Column {
                    Slot(width = SLOT_W, height = SLOT_H) {
                        DocumentView(
                            doc = pdfFixture("untinted", PAGE_COUNT),
                            pdfFile = openPdfFd(),
                            renderer = untinted,
                        )
                    }
                    Slot(width = SLOT_W / 2, height = SLOT_H / 2) {
                        DocumentView(
                            doc = pdfFixture("tinted", PAGE_COUNT),
                            pdfFile = openPdfFd(),
                            renderer = tinted,
                            faceTint = denim,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertWithMessage("the untinted composition must request pages at all")
            .that(untinted.requests())
            .isNotEmpty()
        assertThat(tinted.requests().toSet()).isEqualTo(untinted.requests().toSet())

        // The load-bearing half. While the request is derived from these fixed constants
        // its SIZE cannot vary with a tint by construction, so the equality above only
        // catches a tint that reached the page index or source rect. This is what fails if
        // a future change derives the request from the slot instead (as
        // FullScreenDocumentView already does via BoxWithConstraints) — the point at which
        // a tint could start moving it and the equality above starts carrying weight.
        val d = requireNotNull(density) { "composition never ran" }
        val expectedWidth = with(d) { TARGET_PAGE_WIDTH_DP.dp.toPx().toInt() }
        val expectedHeight = with(d) { TARGET_PAGE_HEIGHT_DP.dp.toPx().toInt() }
        untinted.requests().forEach { request ->
            assertWithMessage("render request %s must be constant-derived, not slot-derived", request)
                .that(request.widthPx to request.heightPx)
                .isEqualTo(expectedWidth to expectedHeight)
        }
    }

    @Test
    fun faceTintStillComposesUnderAnOpaqueDarkTint() {
        // The palette ships light tints, but the parameter accepts any colour and — unlike
        // the scannable card face — this frame derives no ink from it, because no kernel
        // text sits on it. Pinning a dark tint keeps it that way: if a future change starts
        // reading the tint's luminance, it acquires a branch this test already covers.
        val renderer = RecordingRenderer(PAGE_COUNT)
        composeRule.setContent {
            ThemedHost {
                Slot {
                    DocumentView(
                        doc = pdfFixture("dark", PAGE_COUNT),
                        pdfFile = openPdfFd(),
                        renderer = renderer,
                        faceTint = Color(0xFF2A75BA),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertThat(renderer.pages()).contains(0)
    }

    @Test
    fun fullyTransparentTintFallsBackToTheDefaultFrame() {
        // A cleared or not-yet-loaded color must get the documented default frame, not an
        // unpainted one; the gate is pinned by passes-ui-core's FaceTintTest. That the frame
        // routes through it is unpinned on this arm — Robolectric cannot capture pixels here,
        // and there is no on-device counterpart to the scannable arm's face-tint pin
        // (wpass-3qf).
        assertThat(faceIsTinted(Color.Transparent)).isFalse()

        val renderer = RecordingRenderer(PAGE_COUNT)
        composeRule.setContent {
            ThemedHost {
                Slot {
                    DocumentView(
                        doc = pdfFixture("transparent", PAGE_COUNT),
                        pdfFile = openPdfFd(),
                        renderer = renderer,
                        faceTint = Color.Transparent,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertThat(renderer.pages()).contains(0)
    }

    // -- helpers -------------------------------------------------------------------

    /**
     * A fixed slot. `DocumentView` fills the bounds it is given, so without this the
     * surfaces under comparison would size themselves off the root rather than off
     * something the test controls.
     */
    @Composable
    private fun Slot(
        width: Dp = SLOT_W,
        height: Dp = SLOT_H,
        content: @Composable () -> Unit,
    ) {
        Box(modifier = Modifier.size(width, height)) { content() }
    }

    private fun pdfFixture(id: String, pageCount: Int) = PdfDocument(
        id = PdfDocumentId(id),
        displayLabel = "doc.pdf",
        byteCount = 1024L,
        pageCount = pageCount,
        importedAtEpochMs = 0L,
    )

    private fun openPdfFd(): ParcelFileDescriptor = openFd("doc", ".pdf", byteArrayOf(0x25))

    private fun openFd(prefix: String, suffix: String, bytes: ByteArray): ParcelFileDescriptor {
        val backing = File.createTempFile(prefix, suffix).apply { writeBytes(bytes) }
        tempFiles += backing
        return ParcelFileDescriptor.open(backing, ParcelFileDescriptor.MODE_READ_ONLY)
            .also { openFds += it }
    }

    private companion object {
        const val PAGE_COUNT = 3
        val SLOT_W = 320.dp
        val SLOT_H = 400.dp
    }
}

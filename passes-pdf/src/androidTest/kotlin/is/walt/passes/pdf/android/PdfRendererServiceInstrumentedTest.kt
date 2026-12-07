package `is`.walt.passes.pdf.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Stubs for the on-device renderer service checks the unit suite cannot make, @Ignore'd until their
 * fixture PDFs land. [FullPageRasterInstrumentedTest] covers the page fill with a PDF it builds.
 */
@RunWith(AndroidJUnit4::class)
class PdfRendererServiceInstrumentedTest {
    @Test
    @Ignore("Pending fixture set + on-device CI wiring (wpass-5v9 follow-up)")
    fun benignPdfRenderProducesRequestedDimensions() {
        // bind PdfRendererService, send benign 1-page fixture, render(0, 800, 1200),
        // assert SharedMemory size == 800 * 1200 * 4 bytes.
    }

    @Test
    @Ignore("Pending fixture set + on-device CI wiring (wpass-5v9 follow-up)")
    fun jsLadenPdfHasNoObservableSideEffect() {
        // bind, send PDF carrying /OpenAction /JavaScript, render, assert no file write
        // probe fired and no network probe via VPNService stub. Documents the no-JS
        // assumption of Android's PdfRenderer (which delegates to PDFium with JS off).
    }

    @Test
    @Ignore("Pending fixture set + on-device CI wiring (wpass-5v9 follow-up)")
    fun malformedPdfCrashesRendererButMainProcessSurvives() {
        // bind, send PDF crafted to trip a PDFium bug, expect RemoteException; rebind
        // and render a benign PDF to assert recovery.
    }

    @Test
    @Ignore("Pending fixture set + on-device CI wiring (wpass-5v9 follow-up)")
    fun encryptedPdfRejectsAtProbe() {
        // bind, probe encrypted PDF, expect ProbeResult.Rejected(Encrypted).
    }

    @Test
    @Ignore("Pending fixture set + on-device CI wiring (wpass-5v9 follow-up)")
    fun elevenPagePdfRejectsAtProbe() {
        // bind, probe 11-page PDF, expect ProbeResult.Rejected(TooManyPages).
    }
}

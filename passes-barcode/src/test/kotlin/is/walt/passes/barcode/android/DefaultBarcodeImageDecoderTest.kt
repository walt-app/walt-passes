package `is`.walt.passes.barcode.android

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import `is`.walt.passes.core.BarcodeDecodeResult
import `is`.walt.passes.core.DecodeFailureReason
import `is`.walt.passes.core.ScannableFormat
import `is`.walt.passes.isolation.ConnectResult
import `is`.walt.passes.isolation.IsolatedWorkerSession
import `is`.walt.passes.isolation.IsolatedWorkerSessionFactory
import `is`.walt.passes.isolation.WorkerInput
import `is`.walt.passes.isolation.WorkerInputFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Behavioural coverage for [DefaultBarcodeImageDecoder]. Each test pins one rule the decoder
 * promises — mirroring `passes-pdf`'s `PdfImporterTest`, scoped to the smaller decode
 * orchestration:
 *
 *  - An unreadable / disallowed-scheme source short-circuits to `SourceUnreadable` *before*
 *    any bind is attempted.
 *  - A failed bind folds to `DecoderUnavailable`. The shared facade folds a bind that never
 *    completes into the same arm.
 *  - The binder's result rounds back through `decode` unchanged (the wire arms are pinned
 *    separately by [BarcodeDecodeBinderRoundTripTest]).
 *  - The worker is handed the descriptor made in this process, never the source's own.
 *  - The session is unbound and both descriptors are closed on *every* outcome.
 *
 * The bind, the source open and the copy are injected as `Deps` seams, so the orchestration runs
 * without a live isolated process or a real `ContentResolver`. The public surface
 * (`BarcodeImageDecoder.create`) stays untouched.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DefaultBarcodeImageDecoderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val made = TrackingPfd(pipeReadEnd())

    @Test
    fun workerIsHandedTheDescriptorMadeHereNotTheSource() = runTest {
        val opened = TrackingPfd(pipeReadEnd())
        val binder = StaticDecodeBinder(BarcodeDecodeResult.NoBarcodeFound)
        var copied: Pair<ParcelFileDescriptor, Long>? = null
        val decoder =
            decoder(
                sessionFactory = RecordingSessionFactory(binder),
                openPfd = { opened },
                workerInput = { source, maxBytes ->
                    copied = source to maxBytes
                    WorkerInput.Ready(made)
                },
            )

        decoder.decode(fileDescriptorSource())

        assertThat(binder.received).isSameInstanceAs(made)
        assertThat(copied).isEqualTo(opened to BarcodeDecodeConfig.DEFAULT_MAX_BYTES)
        assertThat(opened.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun sourceOverTheByteCapIsImageTooLargeAndNeverBinds() = runTest {
        val opened = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory()
        val decoder = decoder(factory, openPfd = { opened }, workerInput = { _, _ -> WorkerInput.TooLarge })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.ImageTooLarge))
        assertThat(factory.connectCalls).isEqualTo(0)
        assertThat(opened.closed).isTrue()
    }

    @Test
    fun sourceThatCannotBeCopiedIsSourceUnreadableAndNeverBinds() = runTest {
        val opened = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory()
        val decoder = decoder(factory, openPfd = { opened }, workerInput = { _, _ -> WorkerInput.Unreadable })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.SourceUnreadable))
        assertThat(factory.connectCalls).isEqualTo(0)
        assertThat(opened.closed).isTrue()
    }

    @Test
    fun sourceStillBeingReadAtTheDeadlineIsSourceUnreadableAndNeverBinds() = runTest {
        val sourceDelivers = CountDownLatch(1)
        val factory = RecordingSessionFactory()
        val decoder =
            decoder(
                sessionFactory = factory,
                openPfd = { pipeReadEnd() },
                workerInput = { _, _ ->
                    sourceDelivers.await()
                    WorkerInput.Ready(made)
                },
                sourceTimeoutMs = 50L,
            )

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.SourceUnreadable))
        assertThat(factory.connectCalls).isEqualTo(0)
        sourceDelivers.countDown()
    }

    @Test
    fun callerCancelledJustAsTheSourceArrivesLeavesNoDescriptorOpen() = runTest {
        val callerStarted = CountDownLatch(1)
        lateinit var cancelCaller: () -> Unit
        val factory = RecordingSessionFactory()
        val decoder =
            decoder(
                sessionFactory = factory,
                openPfd = { pipeReadEnd() },
                workerInput = { _, _ ->
                    callerStarted.await()
                    cancelCaller()
                    WorkerInput.Ready(made)
                },
            )
        val caller = launch(Dispatchers.Default) { decoder.decode(fileDescriptorSource()) }
        cancelCaller = { caller.cancel() }
        callerStarted.countDown()

        caller.join()

        assertThat(caller.isCancelled).isTrue()
        assertThat(made.closedWithin(WAIT_MS)).isTrue()
        assertThat(factory.connectCalls).isEqualTo(0)
    }

    @Test
    fun unreadableSourceShortCircuitsBeforeBinding() = runTest {
        val factory = RecordingSessionFactory()
        val decoder = decoder(sessionFactory = factory, openPfd = { null })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.SourceUnreadable))
        assertThat(factory.connectCalls).isEqualTo(0)
    }

    @Test
    fun bindFailureFoldsToDecoderUnavailableAndClosesPfd() = runTest {
        val pfd = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory(connectResult = ConnectResult.BindFailed)
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.DecoderUnavailable))
        assertThat(factory.connectCalls).isEqualTo(1)
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun noBarcodeFoundRoundsThroughAndTearsDown() = runTest {
        val pfd = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory(binder = StaticDecodeBinder(BarcodeDecodeResult.NoBarcodeFound))
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.NoBarcodeFound)
        assertThat(factory.lastSession?.closed).isTrue()
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun decodedBarcodeRoundsThroughAndTearsDown() = runTest {
        val decoded = BarcodeDecodeResult.DecodedBarcode(payload = "PASS-123", format = ScannableFormat.Code128)
        val pfd = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory(binder = StaticDecodeBinder(decoded))
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(decoded)
        assertThat(factory.lastSession?.closed).isTrue()
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun sessionIsClosedEvenWhenBinderReportsFailure() = runTest {
        val pfd = TrackingPfd(pipeReadEnd())
        val factory =
            RecordingSessionFactory(
                binder = StaticDecodeBinder(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.ImageTooLarge)),
            )
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource())

        assertThat(result).isEqualTo(BarcodeDecodeResult.DecodeFailed(DecodeFailureReason.ImageTooLarge))
        assertThat(factory.lastSession?.closed).isTrue()
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun defaultOpenerDupsThroughTheDescriptorItself() {
        // A memfd made in this process keeps its type only through its own dup(), and that type is what lets
        // document import skip a second copy.
        val source = BarcodeImageSource.FileDescriptor(SelfDuping(pipeReadEnd()))

        val opened = DefaultBarcodeImageDecoder.defaultOpenPfd(source)

        assertThat(opened).isInstanceOf(SelfDuping::class.java)
        opened?.close()
    }

    @Test
    fun nonContentSchemeUriIsRejectedByDefaultOpener() {
        // file:// is the canonical escape-hatch shape the scheme allowlist closes:
        // openFileDescriptor would otherwise resolve an arbitrary filesystem path.
        val fileUri = Uri.parse("file:///data/data/example/cache/x.png")
        val source = BarcodeImageSource.ContentUri(fileUri, context.contentResolver)
        assertThat(DefaultBarcodeImageDecoder.defaultOpenPfd(source)).isNull()
    }

    // --------------------------------------------------------------------- helpers

    private fun decoder(
        sessionFactory: IsolatedWorkerSessionFactory<BarcodeDecodeBinder>,
        openPfd: (BarcodeImageSource) -> ParcelFileDescriptor?,
        workerInput: WorkerInputFactory = WorkerInputFactory { _, _ -> WorkerInput.Ready(made) },
        sourceTimeoutMs: Long = DefaultBarcodeImageDecoder.SOURCE_TIMEOUT_MS,
    ): DefaultBarcodeImageDecoder =
        DefaultBarcodeImageDecoder(
            appContext = context,
            deps = DefaultBarcodeImageDecoder.Deps(
                sessionFactoryFor = { sessionFactory },
                openPfd = openPfd,
                workerInput = workerInput,
                sourceTimeoutMs = sourceTimeoutMs,
            ),
        )

    private fun fileDescriptorSource(): BarcodeImageSource =
        BarcodeImageSource.FileDescriptor(pipeReadEnd())

    private fun pipeReadEnd(): ParcelFileDescriptor {
        val pipe = ParcelFileDescriptor.createPipe()
        runCatching { pipe[1].close() }
        return pipe[0]
    }

    private class SelfDuping(wrapped: ParcelFileDescriptor) : ParcelFileDescriptor(wrapped) {
        override fun dup(): ParcelFileDescriptor = SelfDuping(super.dup())
    }

    /** Wraps a real PFD to record whether the decoder closed it. */
    private class TrackingPfd(wrapped: ParcelFileDescriptor) : ParcelFileDescriptor(wrapped) {
        private val closing = CountDownLatch(1)
        val closed: Boolean get() = closing.count == 0L

        fun closedWithin(timeoutMs: Long): Boolean = closing.await(timeoutMs, TimeUnit.MILLISECONDS)

        override fun close() {
            closing.countDown()
            super.close()
        }
    }

    private class RecordingSessionFactory(
        private val binder: BarcodeDecodeBinder = StaticDecodeBinder(BarcodeDecodeResult.NoBarcodeFound),
        private val connectResult: ConnectResult<BarcodeDecodeBinder>? = null,
    ) : IsolatedWorkerSessionFactory<BarcodeDecodeBinder> {
        var connectCalls: Int = 0
        var lastSession: RecordingSession? = null

        override suspend fun connect(): ConnectResult<BarcodeDecodeBinder> {
            connectCalls++
            connectResult?.let { return it }
            val s = RecordingSession(binder)
            lastSession = s
            return ConnectResult.Connected(s)
        }
    }

    private class RecordingSession(
        override val client: BarcodeDecodeBinder,
    ) : IsolatedWorkerSession<BarcodeDecodeBinder> {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
        }
    }

    private class StaticDecodeBinder(
        private val result: BarcodeDecodeResult,
    ) : BarcodeDecodeBinder {
        var received: ParcelFileDescriptor? = null
            private set

        override suspend fun decode(image: ParcelFileDescriptor): BarcodeDecodeResult {
            received = image
            return result
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}

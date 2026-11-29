package `is`.walt.passes.image.android

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SharedMemory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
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
 * Behavioural coverage for [DefaultBoundedImageDecoder]. Each test pins one rule the facade
 * promises — mirroring `passes-barcode`'s `DefaultBarcodeImageDecoderTest`, scoped to the image
 * decode orchestration:
 *
 *  - An unreadable / disallowed-scheme source short-circuits to `DecodeFailed` *before* any
 *    bind is attempted.
 *  - A failed bind folds to `DecoderUnavailable`.
 *  - The binder's result rounds back through `decode` unchanged (the wire arms are pinned
 *    separately by [ImageDecodeBinderRoundTripTest]).
 *  - The worker is handed the descriptor made in this process, never the source's own.
 *  - The session is unbound and both descriptors are closed on *every* outcome.
 *
 * The bind, the source open and the copy are injected as `Deps` seams, so the orchestration runs
 * without a live isolated process or a real `ContentResolver`. The public surface
 * (`BoundedImageDecoder.create`) stays untouched.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DefaultBoundedImageDecoderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val made = TrackingPfd(pipeReadEnd())

    @Test
    fun workerIsHandedTheDescriptorMadeHereNotTheSource() = runTest {
        val opened = TrackingPfd(pipeReadEnd())
        val binder = StaticDecodeBinder(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DecodeFailed))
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

        decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(binder.received).isSameInstanceAs(made)
        assertThat(copied).isEqualTo(opened to ImageDecodeConfig.DEFAULT_MAX_BYTES)
        assertThat(opened.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun sourceOverTheByteCapIsOversizedAtImportAndNeverBinds() = runTest {
        val opened = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory()
        val decoder = decoder(factory, openPfd = { opened }, workerInput = { _, _ -> WorkerInput.TooLarge })

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isEqualTo(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.OversizedAtImport))
        assertThat(factory.connectCalls).isEqualTo(0)
        assertThat(opened.closed).isTrue()
    }

    @Test
    fun sourceThatCannotBeCopiedIsDecodeFailedAndNeverBinds() = runTest {
        val opened = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory()
        val decoder = decoder(factory, openPfd = { opened }, workerInput = { _, _ -> WorkerInput.Unreadable })

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isEqualTo(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DecodeFailed))
        assertThat(factory.connectCalls).isEqualTo(0)
        assertThat(opened.closed).isTrue()
    }

    @Test
    fun sourceStillBeingReadAtTheDeadlineIsDecodeFailedAndNeverBinds() = runTest {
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

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isEqualTo(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DecodeFailed))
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
        val caller = launch(Dispatchers.Default) { decoder.decode(fileDescriptorSource(), MAX_W, MAX_H) }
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

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isEqualTo(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DecodeFailed))
        assertThat(factory.connectCalls).isEqualTo(0)
    }

    @Test
    fun bindFailureFoldsToDecoderUnavailableAndClosesPfd() = runTest {
        val pfd = TrackingPfd(pipeReadEnd())
        val factory = RecordingSessionFactory(connectResult = ConnectResult.BindFailed)
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isEqualTo(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DecoderUnavailable))
        assertThat(factory.connectCalls).isEqualTo(1)
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun producedRasterRoundsThroughAndTearsDown() = runTest {
        val pfd = TrackingPfd(pipeReadEnd())
        val sm = SharedMemory.create("walt-test-facade", MAX_W * MAX_H * 4)
        val ok = ImageDecodeResult.Ok(sm, MAX_W, MAX_H, 1f)
        val factory = RecordingSessionFactory(binder = StaticDecodeBinder(ok))
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isSameInstanceAs(ok)
        assertThat(factory.lastSession?.closed).isTrue()
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun sessionIsClosedEvenWhenBinderReportsRejection() = runTest {
        val pfd = TrackingPfd(pipeReadEnd())
        val factory =
            RecordingSessionFactory(
                binder = StaticDecodeBinder(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DimensionsTooLarge)),
            )
        val decoder = decoder(sessionFactory = factory, openPfd = { pfd })

        val result = decoder.decode(fileDescriptorSource(), MAX_W, MAX_H)

        assertThat(result).isEqualTo(ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DimensionsTooLarge))
        assertThat(factory.lastSession?.closed).isTrue()
        assertThat(pfd.closed).isTrue()
        assertThat(made.closed).isTrue()
    }

    @Test
    fun defaultOpenerDupsThroughTheDescriptorItself() {
        // A memfd made in this process keeps its type only through its own dup(), and that type is what lets
        // document import skip a second copy.
        val source = ImageSource.FileDescriptor(SelfDuping(pipeReadEnd()))

        val opened = DefaultBoundedImageDecoder.defaultOpenPfd(source)

        assertThat(opened).isInstanceOf(SelfDuping::class.java)
        opened?.close()
    }

    @Test
    fun nonContentSchemeUriIsRejectedByDefaultOpener() {
        // file:// is the canonical escape-hatch shape the scheme allowlist closes:
        // openFileDescriptor would otherwise resolve an arbitrary filesystem path.
        val fileUri = Uri.parse("file:///data/data/example/cache/x.png")
        val source = ImageSource.ContentUri(fileUri, context.contentResolver)
        assertThat(DefaultBoundedImageDecoder.defaultOpenPfd(source)).isNull()
    }

    // --------------------------------------------------------------------- helpers

    private fun decoder(
        sessionFactory: IsolatedWorkerSessionFactory<ImageDecodeBinder>,
        openPfd: (ImageSource) -> ParcelFileDescriptor?,
        workerInput: WorkerInputFactory = WorkerInputFactory { _, _ -> WorkerInput.Ready(made) },
        sourceTimeoutMs: Long = DefaultBoundedImageDecoder.SOURCE_TIMEOUT_MS,
    ): DefaultBoundedImageDecoder =
        DefaultBoundedImageDecoder(
            appContext = context,
            deps = DefaultBoundedImageDecoder.Deps(
                sessionFactoryFor = { sessionFactory },
                openPfd = openPfd,
                workerInput = workerInput,
                sourceTimeoutMs = sourceTimeoutMs,
            ),
        )

    private fun fileDescriptorSource(): ImageSource =
        ImageSource.FileDescriptor(pipeReadEnd())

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
        private val binder: ImageDecodeBinder = StaticDecodeBinder(
            ImageDecodeResult.Rejected(ImageDecodeRejectedKind.DecodeFailed),
        ),
        private val connectResult: ConnectResult<ImageDecodeBinder>? = null,
    ) : IsolatedWorkerSessionFactory<ImageDecodeBinder> {
        var connectCalls: Int = 0
        var lastSession: RecordingSession? = null

        override suspend fun connect(): ConnectResult<ImageDecodeBinder> {
            connectCalls++
            connectResult?.let { return it }
            val s = RecordingSession(binder)
            lastSession = s
            return ConnectResult.Connected(s)
        }
    }

    private class RecordingSession(
        override val client: ImageDecodeBinder,
    ) : IsolatedWorkerSession<ImageDecodeBinder> {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
        }
    }

    private class StaticDecodeBinder(
        private val result: ImageDecodeResult,
    ) : ImageDecodeBinder {
        var received: ParcelFileDescriptor? = null
            private set

        override suspend fun decode(
            image: ParcelFileDescriptor,
            maxWidthPx: Int,
            maxHeightPx: Int,
        ): ImageDecodeResult {
            received = image
            return result
        }
    }

    private companion object {
        const val MAX_W = 64
        const val WAIT_MS = 10_000L
        const val MAX_H = 64
    }
}

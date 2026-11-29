package `is`.walt.passes.barcode.android

import android.content.ContentResolver
import android.content.Context
import android.os.ParcelFileDescriptor
import `is`.walt.passes.core.BarcodeDecodeResult
import `is`.walt.passes.core.DecodeFailureReason
import `is`.walt.passes.isolation.AndroidIsolatedWorkerSessionFactory
import `is`.walt.passes.isolation.AppMadeWorkerInputFactory
import `is`.walt.passes.isolation.ConnectResult
import `is`.walt.passes.isolation.IsolatedWorkerSessionFactory
import `is`.walt.passes.isolation.WorkerInput
import `is`.walt.passes.isolation.WorkerInputFactory
import `is`.walt.passes.isolation.workerInputWithin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Default [BarcodeImageDecoder]. Reads the source in this process, without decoding it, and hands a worker of its
 * own a descriptor made here ([AppMadeWorkerInputFactory]); the codec and ZXing run only in that worker.
 */
internal class DefaultBarcodeImageDecoder(
    private val appContext: Context,
    private val deps: Deps = Deps(),
) : BarcodeImageDecoder {
    internal data class Deps(
        val sessionFactoryFor: (Context) -> IsolatedWorkerSessionFactory<BarcodeDecodeBinder> = { ctx ->
            AndroidIsolatedWorkerSessionFactory(ctx, BarcodeDecodeService::class.java) { BarcodeDecodeClient(it) }
        },
        val openPfd: (BarcodeImageSource) -> ParcelFileDescriptor? = ::defaultOpenPfd,
        val workerInput: WorkerInputFactory = AppMadeWorkerInputFactory(MEMFD_DEBUG_NAME),
        val readTimeoutMs: Long = BarcodeDecodeConfig.DEFAULT_DECODE_TIMEOUT_MS,
    )

    private val sessionFactory: IsolatedWorkerSessionFactory<BarcodeDecodeBinder> by lazy {
        deps.sessionFactoryFor(appContext)
    }

    override suspend fun decode(source: BarcodeImageSource): BarcodeDecodeResult =
        when (val input = workerInputFor(source)) {
            null -> failed(DecodeFailureReason.DecodeTimedOut)
            WorkerInput.Unreadable -> failed(DecodeFailureReason.SourceUnreadable)
            WorkerInput.TooLarge -> failed(DecodeFailureReason.ImageTooLarge)
            is WorkerInput.Ready ->
                try {
                    decodeInWorker(input.descriptor)
                } finally {
                    runCatching { input.descriptor.close() }
                }
        }

    // Null once a source has not delivered within the budget. NonCancellable: the wait is bounded, and a
    // result dropped on cancel would leak its descriptor.
    private suspend fun workerInputFor(source: BarcodeImageSource): WorkerInput? =
        withContext(Dispatchers.IO + NonCancellable) {
            workerInputWithin(deps.readTimeoutMs) {
                val opened = deps.openPfd(source) ?: return@workerInputWithin WorkerInput.Unreadable
                try {
                    deps.workerInput.from(opened, BarcodeDecodeConfig.DEFAULT_MAX_BYTES)
                } finally {
                    runCatching { opened.close() }
                }
            }
        }

    private suspend fun decodeInWorker(image: ParcelFileDescriptor): BarcodeDecodeResult =
        when (val conn = sessionFactory.connect()) {
            ConnectResult.BindFailed -> failed(DecodeFailureReason.DecoderUnavailable)
            is ConnectResult.Connected -> conn.session.use { it.client.decode(image) }
        }

    private fun failed(reason: DecodeFailureReason): BarcodeDecodeResult = BarcodeDecodeResult.DecodeFailed(reason)

    internal companion object {
        // Cosmetic memfd label, visible in /proc/<pid>/fd.
        const val MEMFD_DEBUG_NAME: String = "walt-barcode-decode"

        /** Only `content://` is opened: `openFileDescriptor` would resolve a `file://` path. Ours to close. */
        internal fun defaultOpenPfd(source: BarcodeImageSource): ParcelFileDescriptor? =
            when (source) {
                is BarcodeImageSource.ContentUri ->
                    if (source.uri.scheme != ContentResolver.SCHEME_CONTENT) {
                        null
                    } else {
                        runCatching { source.resolver.openFileDescriptor(source.uri, "r") }.getOrNull()
                    }
                is BarcodeImageSource.FileDescriptor ->
                    runCatching { source.pfd.dup() }.getOrNull()
            }
    }
}

package `is`.walt.passes.image.android

import android.content.ContentResolver
import android.content.Context
import android.os.ParcelFileDescriptor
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
 * Production [BoundedImageDecoder]. Reads the source in this process, without decoding it, and hands a worker of
 * its own a descriptor made here ([AppMadeWorkerInputFactory]); the codec runs only in that worker.
 */
internal class DefaultBoundedImageDecoder(
    private val appContext: Context,
    private val deps: Deps = Deps(),
) : BoundedImageDecoder {
    internal data class Deps(
        val sessionFactoryFor: (Context) -> IsolatedWorkerSessionFactory<ImageDecodeBinder> = { ctx ->
            AndroidIsolatedWorkerSessionFactory(ctx, ImageDecodeService::class.java) { ImageDecodeClient(it) }
        },
        val openPfd: (ImageSource) -> ParcelFileDescriptor? = ::defaultOpenPfd,
        val workerInput: WorkerInputFactory = AppMadeWorkerInputFactory(MEMFD_DEBUG_NAME),
        val readTimeoutMs: Long = ImageDecodeConfig.DEFAULT_DECODE_TIMEOUT_MS,
    )

    private val sessionFactory: IsolatedWorkerSessionFactory<ImageDecodeBinder> by lazy {
        deps.sessionFactoryFor(appContext)
    }

    override suspend fun decode(
        source: ImageSource,
        maxWidthPx: Int,
        maxHeightPx: Int,
    ): ImageDecodeResult =
        when (val input = workerInputFor(source)) {
            null -> rejected(ImageDecodeRejectedKind.DecoderUnavailable)
            WorkerInput.Unreadable -> rejected(ImageDecodeRejectedKind.DecodeFailed)
            WorkerInput.TooLarge -> rejected(ImageDecodeRejectedKind.OversizedAtImport)
            is WorkerInput.Ready ->
                try {
                    decodeInWorker(input.descriptor, maxWidthPx, maxHeightPx)
                } finally {
                    runCatching { input.descriptor.close() }
                }
        }

    // Null once a source has not delivered within the budget. NonCancellable: the wait is bounded, and a
    // result dropped on cancel would leak its descriptor.
    private suspend fun workerInputFor(source: ImageSource): WorkerInput? =
        withContext(Dispatchers.IO + NonCancellable) {
            workerInputWithin(deps.readTimeoutMs) {
                val opened = deps.openPfd(source) ?: return@workerInputWithin WorkerInput.Unreadable
                try {
                    deps.workerInput.from(opened, ImageDecodeConfig.DEFAULT_MAX_BYTES)
                } finally {
                    runCatching { opened.close() }
                }
            }
        }

    private suspend fun decodeInWorker(
        image: ParcelFileDescriptor,
        maxWidthPx: Int,
        maxHeightPx: Int,
    ): ImageDecodeResult =
        when (val conn = sessionFactory.connect()) {
            ConnectResult.BindFailed -> rejected(ImageDecodeRejectedKind.DecoderUnavailable)
            is ConnectResult.Connected -> conn.session.use { it.client.decode(image, maxWidthPx, maxHeightPx) }
        }

    private fun rejected(kind: ImageDecodeRejectedKind): ImageDecodeResult = ImageDecodeResult.Rejected(kind)

    internal companion object {
        // Cosmetic memfd label, visible in /proc/<pid>/fd.
        const val MEMFD_DEBUG_NAME: String = "walt-image-decode"

        /** Only `content://` is opened: `openFileDescriptor` would resolve a `file://` path. Ours to close. */
        internal fun defaultOpenPfd(source: ImageSource): ParcelFileDescriptor? =
            when (source) {
                is ImageSource.ContentUri ->
                    if (source.uri.scheme != ContentResolver.SCHEME_CONTENT) {
                        null
                    } else {
                        runCatching { source.resolver.openFileDescriptor(source.uri, "r") }.getOrNull()
                    }
                is ImageSource.FileDescriptor ->
                    runCatching { source.pfd.dup() }.getOrNull()
            }
    }
}

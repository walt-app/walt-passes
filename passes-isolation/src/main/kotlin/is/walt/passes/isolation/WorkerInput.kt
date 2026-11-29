package `is`.walt.passes.isolation

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.Closeable
import java.io.FileDescriptor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** A caller's descriptor made ready for a worker, or why it was not. */
public sealed interface WorkerInput {
    /** [descriptor] is what the worker is handed. [close] releases it and stops the pipe feed behind it, if any. */
    public class Ready internal constructor(
        public val descriptor: ParcelFileDescriptor,
        private val feed: Closeable?,
    ) : WorkerInput, Closeable {
        public constructor(descriptor: ParcelFileDescriptor) : this(descriptor, null)

        override fun close() {
            runCatching { descriptor.close() }
            runCatching { feed?.close() }
        }
    }

    /** The source holds more than the caller's byte cap. */
    public data object TooLarge : WorkerInput

    /** The source could not be opened or read, or no descriptor could be made for its bytes. */
    public data object Unreadable : WorkerInput
}

/** Turns a descriptor a caller supplied into one a worker may be handed. Blocks while it reads the source. */
public fun interface WorkerInputFactory {
    public fun from(source: ParcelFileDescriptor, maxBytes: Long): WorkerInput
}

/**
 * Hands on the source itself only when it is a memfd [MemfdPfdFactory] made in this process. Anything else is read
 * here, up to the cap, into a sealed memfd (API 30 and later) or a pipe fed from here.
 */
public class AppMadeWorkerInputFactory internal constructor(
    private val pfdFactory: PfdFactory,
    private val sdkInt: Int,
    private val read: (ParcelFileDescriptor, Long) -> ByteArray?,
    private val pipeFedWith: (ByteArray) -> WorkerInput.Ready,
) : WorkerInputFactory {
    public constructor(memfdDebugName: String) : this(
        pfdFactory = MemfdPfdFactory(memfdDebugName),
        sdkInt = Build.VERSION.SDK_INT,
        read = ::readBoundedBytes,
        pipeFedWith = ::pipeFedWith,
    )

    override fun from(source: ParcelFileDescriptor, maxBytes: Long): WorkerInput =
        runCatching { appMade(source, maxBytes) }.getOrDefault(WorkerInput.Unreadable)

    private fun appMade(source: ParcelFileDescriptor, maxBytes: Long): WorkerInput {
        // Seals alone would not do: a sealed memfd from another app still shares its offset and locks with it.
        if (source is AppSealedMemfd) return WorkerInput.Ready(source.dup())
        val bytes = read(source, maxBytes)
        return when {
            bytes == null -> WorkerInput.TooLarge
            sdkInt >= Build.VERSION_CODES.R -> WorkerInput.Ready(pfdFactory.fromBytes(bytes))
            else -> pipeFedWith(bytes)
        }
    }
}

/**
 * Runs [open] and [WorkerInputFactory.from] on a thread of their own and waits up to [timeoutMs]; past that the
 * source is [WorkerInput.Unreadable] and whatever arrives late is closed. The caller closes a returned `Ready`.
 */
public suspend fun WorkerInputFactory.awaitInput(
    timeoutMs: Long,
    maxBytes: Long,
    open: () -> ParcelFileDescriptor?,
): WorkerInput {
    val delivered = AtomicReference<WorkerInput?>()
    try {
        return runInterruptible(Dispatchers.IO) {
            workerInputWithin(timeoutMs) { openAndCopy(open, maxBytes) }.also(delivered::set)
        } ?: WorkerInput.Unreadable
    } catch (e: CancellationException) {
        // The wait had an input in hand when the caller was cancelled, so nobody else is left to close it.
        delivered.get().closeIfReady()
        throw e
    }
}

private fun WorkerInputFactory.openAndCopy(open: () -> ParcelFileDescriptor?, maxBytes: Long): WorkerInput {
    val opened = open() ?: return WorkerInput.Unreadable
    return try {
        from(opened, maxBytes)
    } finally {
        runCatching { opened.close() }
    }
}

/**
 * The blocking wait behind [awaitInput]: null once [timeoutMs] has passed. An interrupt abandons the source the
 * same way, then rethrows. The thread running [prepare] stays with the source until it returns.
 */
internal fun workerInputWithin(timeoutMs: Long, prepare: () -> WorkerInput): WorkerInput? {
    val slot = AtomicReference<WorkerInput?>()
    val arrived = CountDownLatch(1)
    val abandoned = AtomicBoolean(false)
    thread(isDaemon = true, name = "passes-worker-input") {
        slot.set(runCatching(prepare).getOrDefault(WorkerInput.Unreadable))
        arrived.countDown()
        if (abandoned.get()) slot.getAndSet(null).closeIfReady()
    }
    try {
        if (arrived.await(timeoutMs, TimeUnit.MILLISECONDS)) return slot.getAndSet(null)
    } finally {
        // Flag first, then take: whichever side finds the input in the slot closes it, and only one can.
        abandoned.set(true)
        slot.getAndSet(null).closeIfReady()
    }
    return null
}

private fun WorkerInput?.closeIfReady() {
    if (this is WorkerInput.Ready) close()
}

/**
 * A pipe that a daemon thread writes [bytes] into, a page at a time. Closing the input stops that thread, and it
 * alone closes the write end, so no other thread closes a descriptor number it may be about to write to.
 */
internal fun pipeFedWith(bytes: ByteArray): WorkerInput.Ready = pipeFeed(bytes).first

internal fun pipeFeed(bytes: ByteArray): Pair<WorkerInput.Ready, Thread> {
    val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
    val stopped = AtomicBoolean(false)
    val feeder =
        thread(isDaemon = true, name = "passes-worker-input-feed") {
            runCatching { writeUntilStopped(writeEnd.fileDescriptor, bytes, stopped) }
            runCatching { writeEnd.close() }
        }
    return WorkerInput.Ready(readEnd) { stopped.set(true) } to feeder
}

private fun writeUntilStopped(pipe: FileDescriptor, bytes: ByteArray, stopped: AtomicBoolean) {
    val writable = arrayOf(StructPollfd().apply { fd = pipe; events = OsConstants.POLLOUT.toShort() })
    var offset = 0
    while (offset < bytes.size && !stopped.get()) {
        // A pipe that polls writable takes a page without blocking, so a stop is seen within one poll.
        if (Os.poll(writable, FEED_POLL_MS) > 0) {
            offset += Os.write(pipe, bytes, offset, minOf(FEED_CHUNK_BYTES, bytes.size - offset))
        }
    }
}

private const val FEED_CHUNK_BYTES = 4096
private const val FEED_POLL_MS = 100

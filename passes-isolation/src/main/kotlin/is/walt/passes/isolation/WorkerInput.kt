package `is`.walt.passes.isolation

import android.annotation.TargetApi
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** A caller's descriptor made ready for a worker, or why it was not. */
public sealed interface WorkerInput {
    /** [descriptor] is one this process vouches for. The caller closes it. */
    public class Ready(public val descriptor: ParcelFileDescriptor) : WorkerInput

    /** The source holds more than the caller's byte cap. */
    public data object TooLarge : WorkerInput

    /** The source could not be read, or no descriptor could be made for its bytes. */
    public data object Unreadable : WorkerInput
}

/** Turns a descriptor a caller supplied into one a worker may be handed. Blocks while it reads the source. */
public fun interface WorkerInputFactory {
    public fun from(source: ParcelFileDescriptor, maxBytes: Long): WorkerInput
}

/**
 * Hands on the source itself only when it is a fully sealed memfd. Anything else is read here, up to the cap, into
 * a sealed memfd (API 30 and later) or a pipe fed from here, so no other app chooses what a worker holds.
 */
public class AppMadeWorkerInputFactory internal constructor(
    private val pfdFactory: PfdFactory,
    private val sdkInt: Int,
    private val isSealedMemfd: (ParcelFileDescriptor) -> Boolean,
    private val read: (ParcelFileDescriptor, Long) -> ByteArray?,
    private val pipeFedWith: (ByteArray) -> ParcelFileDescriptor,
) : WorkerInputFactory {
    public constructor(memfdDebugName: String) : this(
        pfdFactory = MemfdPfdFactory(memfdDebugName),
        sdkInt = Build.VERSION.SDK_INT,
        isSealedMemfd = ::hasAllSeals,
        read = ::readBoundedBytes,
        pipeFedWith = ::pipeFedWith,
    )

    override fun from(source: ParcelFileDescriptor, maxBytes: Long): WorkerInput =
        runCatching { vouchedFor(source, maxBytes) }.getOrDefault(WorkerInput.Unreadable)

    private fun vouchedFor(source: ParcelFileDescriptor, maxBytes: Long): WorkerInput {
        val hasMemfd = sdkInt >= Build.VERSION_CODES.R
        if (hasMemfd && isSealedMemfd(source)) return WorkerInput.Ready(source.dup())
        val bytes = read(source, maxBytes)
        return when {
            bytes == null -> WorkerInput.TooLarge
            hasMemfd -> WorkerInput.Ready(pfdFactory.fromBytes(bytes))
            else -> WorkerInput.Ready(pipeFedWith(bytes))
        }
    }
}

/**
 * Waits up to [timeoutMs] for [prepare], which runs on a thread of its own. Null means the wait gave up: that
 * thread stays with the source until [prepare] returns, and a descriptor that arrives late is closed.
 */
public fun workerInputWithin(timeoutMs: Long, prepare: () -> WorkerInput): WorkerInput? {
    val slot = AtomicReference<WorkerInput?>()
    val arrived = CountDownLatch(1)
    val abandoned = AtomicBoolean(false)
    thread(isDaemon = true, name = "passes-worker-input") {
        slot.set(runCatching(prepare).getOrDefault(WorkerInput.Unreadable))
        arrived.countDown()
        if (abandoned.get()) slot.getAndSet(null).closeIfReady()
    }
    if (runCatching { arrived.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)) return slot.getAndSet(null)
    // Flag first, then take: whichever side finds the input in the slot closes it, and only one can.
    abandoned.set(true)
    slot.getAndSet(null).closeIfReady()
    return null
}

private fun WorkerInput?.closeIfReady() {
    if (this is WorkerInput.Ready) runCatching { descriptor.close() }
}

/** True for a memfd nothing can write, resize or unseal: its bytes are fixed whoever made it. */
@TargetApi(Build.VERSION_CODES.R)
internal fun hasAllSeals(pfd: ParcelFileDescriptor): Boolean =
    runCatching { Os.fcntlInt(pfd.fileDescriptor, MemfdSeals.F_GET_SEALS, 0) and MemfdSeals.ALL == MemfdSeals.ALL }
        .getOrDefault(false)

/** The read end of a pipe that a daemon thread writes [bytes] into. The write ends once no reader is left. */
internal fun pipeFedWith(bytes: ByteArray): ParcelFileDescriptor {
    val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe()
    val output = ParcelFileDescriptor.AutoCloseOutputStream(writeEnd)
    thread(isDaemon = true, name = "passes-worker-input") { runCatching { output.use { it.write(bytes) } } }
    return readEnd
}

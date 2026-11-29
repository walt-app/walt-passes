package `is`.walt.passes.isolation

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.concurrent.thread

/** [AppMadeWorkerInputFactory] against real descriptors: what a worker would be handed for each kind of source. */
@RunWith(AndroidJUnit4::class)
class WorkerInputInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val factory = AppMadeWorkerInputFactory("worker-input-test")
    private val opened = mutableListOf<ParcelFileDescriptor>()
    private val bytes = ByteArray(PAYLOAD_BYTES) { (it % 251).toByte() }

    @After
    fun closeAll() {
        opened.forEach { runCatching { it.close() } }
    }

    @Test
    fun fileBecomesASealedMemfdOnApi30AndLater() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)

        val descriptor = ready(factory.from(fileSource(), CAP))

        assertThat(isFullySealed(descriptor)).isTrue()
        assertThat(readBoundedBytes(descriptor, CAP)).isEqualTo(bytes)
    }

    @Test
    fun memfdMadeInThisProcessIsHandedOnWithoutACopy() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val source = MemfdPfdFactory("worker-input-source").fromBytes(bytes).also(opened::add)

        val descriptor = ready(factory.from(source, CAP))

        assertThat(inode(descriptor)).isEqualTo(inode(source))
    }

    @Test
    fun sealedMemfdFromAnotherProcessIsCopied() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val ours = MemfdPfdFactory("worker-input-source").fromBytes(bytes).also(opened::add)
        // What a provider's sealed memfd looks like once it has crossed a binder: sealed, but a plain descriptor.
        val arrived = ParcelFileDescriptor.dup(ours.fileDescriptor).also(opened::add)

        val descriptor = ready(factory.from(arrived, CAP))

        assertThat(inode(descriptor)).isNotEqualTo(inode(arrived))
        assertThat(isFullySealed(descriptor)).isTrue()
        assertThat(readBoundedBytes(descriptor, CAP)).isEqualTo(bytes)
    }

    @Test
    fun socketReachesTheWorkerAsItsBytesNotAsASocket() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val (near, far) = ParcelFileDescriptor.createSocketPair().also { opened += it }
        // Written from another thread: the payload is larger than a socket buffers.
        thread { ParcelFileDescriptor.AutoCloseOutputStream(far).use { it.write(bytes) } }

        val descriptor = ready(factory.from(near, CAP))

        assertThat(OsConstants.S_ISSOCK(Os.fstat(descriptor.fileDescriptor).st_mode)).isFalse()
        assertThat(isFullySealed(descriptor)).isTrue()
        assertThat(readBoundedBytes(descriptor, CAP)).isEqualTo(bytes)
    }

    @Test
    fun belowApi30TheBytesArriveThroughAPipe() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.R)

        val descriptor = ready(factory.from(fileSource(), CAP))

        assertThat(OsConstants.S_ISFIFO(Os.fstat(descriptor.fileDescriptor).st_mode)).isTrue()
        assertThat(readBoundedBytes(descriptor, CAP)).isEqualTo(bytes)
    }

    @Test
    fun pipeFeedDeliversEveryByteOfAPayloadLargerThanThePipeBuffer() {
        val descriptor = ready(pipeFedWith(bytes))

        assertThat(readBoundedBytes(descriptor, CAP)).isEqualTo(bytes)
    }

    @Test
    fun closingTheInputEndsAPipeFeedNobodyReads() {
        val (input, feeder) = pipeFeed(bytes)
        // A worker that keeps its copy of the read end and stops reading: one byte proves the feed is under way.
        val workerCopy = input.descriptor.dup().also(opened::add)
        assertThat(Os.read(workerCopy.fileDescriptor, ByteArray(1), 0, 1)).isEqualTo(1)

        input.close()
        feeder.join(FEED_END_WAIT_MS)

        assertThat(feeder.isAlive).isFalse()
    }

    @Test
    fun sourceOverTheCapIsTooLarge() {
        assertThat(factory.from(fileSource(), PAYLOAD_BYTES - 1L)).isEqualTo(WorkerInput.TooLarge)
    }

    private fun ready(input: WorkerInput): ParcelFileDescriptor =
        (input as WorkerInput.Ready).descriptor.also(opened::add)

    private fun fileSource(): ParcelFileDescriptor {
        val file = File.createTempFile("worker-input", ".bin", context.cacheDir).apply { writeBytes(bytes) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).also {
            opened += it
            file.delete()
        }
    }

    private fun inode(pfd: ParcelFileDescriptor): Long = Os.fstat(pfd.fileDescriptor).st_ino

    private fun isFullySealed(pfd: ParcelFileDescriptor): Boolean =
        Os.fcntlInt(pfd.fileDescriptor, MemfdSeals.F_GET_SEALS, 0) and MemfdSeals.ALL == MemfdSeals.ALL

    private companion object {
        // Past the 64 KiB a pipe buffers, so the feed has to keep writing while the reader drains it.
        const val PAYLOAD_BYTES = 300_000
        const val CAP = 1_000_000L
        const val FEED_END_WAIT_MS = 10_000L
    }
}

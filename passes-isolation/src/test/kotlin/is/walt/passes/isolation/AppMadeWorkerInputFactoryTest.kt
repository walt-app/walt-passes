package `is`.walt.passes.isolation

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.IOException

/** Which descriptor a worker is handed. The memfd and the pipe themselves are covered on a device. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AppMadeWorkerInputFactoryTest {
    private val opened = mutableListOf<ParcelFileDescriptor>()
    private val source = pipeEnd()
    private val memfd = pipeEnd()
    private val pipe = pipeEnd()
    private val copied = mutableListOf<ByteArray>()
    private val piped = mutableListOf<ByteArray>()

    @After
    fun closeAll() {
        opened.forEach { runCatching { it.close() } }
    }

    @Test
    fun fullySealedMemfdIsHandedOnWithoutBeingRead() {
        val input = factory(sealed = true, read = { _, _ -> error("a sealed memfd is not read") }).from(source, CAP)

        val descriptor = (input as WorkerInput.Ready).descriptor.also(opened::add)
        assertThat(descriptor).isNotSameInstanceAs(source)
        assertThat(copied).isEmpty()
        assertThat(piped).isEmpty()
    }

    @Test
    fun anyOtherDescriptorIsReadHereAndCopiedIntoAMemfd() {
        var askedFor: Pair<ParcelFileDescriptor, Long>? = null
        val input =
            factory(read = { pfd, maxBytes ->
                askedFor = pfd to maxBytes
                BYTES
            }).from(source, CAP)

        assertThat((input as WorkerInput.Ready).descriptor).isSameInstanceAs(memfd)
        assertThat(askedFor).isEqualTo(source to CAP)
        assertThat(copied.single()).isSameInstanceAs(BYTES)
        assertThat(piped).isEmpty()
    }

    @Test
    fun belowApi30TheBytesGoIntoAPipeAndNoSealIsLookedUp() {
        val input =
            AppMadeWorkerInputFactory(
                pfdFactory = pfdFactory { error("no memfd below API 30") },
                sdkInt = 29,
                isSealedMemfd = { error("no seal lookup below API 30") },
                read = { _, _ -> BYTES },
                pipeFedWith = ::recordingPipe,
            ).from(source, CAP)

        assertThat((input as WorkerInput.Ready).descriptor).isSameInstanceAs(pipe)
        assertThat(piped.single()).isSameInstanceAs(BYTES)
    }

    @Test
    fun sourceOverTheCapIsTooLarge() {
        assertThat(factory(read = { _, _ -> null }).from(source, CAP)).isEqualTo(WorkerInput.TooLarge)
        assertThat(copied).isEmpty()
    }

    @Test
    fun sourceThatCannotBeReadIsUnreadable() {
        val input = factory(read = { _, _ -> throw IOException("provider went away") }).from(source, CAP)

        assertThat(input).isEqualTo(WorkerInput.Unreadable)
    }

    @Test
    fun memfdThatCannotBeMadeIsUnreadable() {
        val input =
            AppMadeWorkerInputFactory(
                pfdFactory = pfdFactory { error("memfd_create failed") },
                sdkInt = 34,
                isSealedMemfd = { false },
                read = { _, _ -> BYTES },
                pipeFedWith = ::recordingPipe,
            ).from(source, CAP)

        assertThat(input).isEqualTo(WorkerInput.Unreadable)
        assertThat(piped).isEmpty()
    }

    private fun factory(
        sealed: Boolean = false,
        read: (ParcelFileDescriptor, Long) -> ByteArray?,
    ) = AppMadeWorkerInputFactory(
        pfdFactory = pfdFactory { bytes ->
            copied += bytes
            memfd
        },
        sdkInt = 34,
        isSealedMemfd = { sealed },
        read = read,
        pipeFedWith = ::recordingPipe,
    )

    private fun pfdFactory(make: (ByteArray) -> ParcelFileDescriptor) =
        object : PfdFactory {
            override fun fromBytes(bytes: ByteArray): ParcelFileDescriptor = make(bytes)
        }

    private fun recordingPipe(bytes: ByteArray): ParcelFileDescriptor {
        piped += bytes
        return pipe
    }

    private fun pipeEnd(): ParcelFileDescriptor {
        val ends = ParcelFileDescriptor.createPipe()
        opened += ends
        return ends[0]
    }

    private companion object {
        const val CAP = 1024L
        val BYTES = ByteArray(16) { it.toByte() }
    }
}

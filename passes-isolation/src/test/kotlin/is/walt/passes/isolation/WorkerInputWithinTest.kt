package `is`.walt.passes.isolation

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WorkerInputWithinTest {
    private val opened = mutableListOf<ParcelFileDescriptor>()

    @After
    fun closeAll() {
        opened.forEach { runCatching { it.close() } }
    }

    @Test
    fun inputThatArrivesInTimeIsHandedOverOpen() {
        val descriptor = TrackingPfd(pipeEnd())

        val input = workerInputWithin(LONG_MS) { WorkerInput.Ready(descriptor) }

        assertThat((input as WorkerInput.Ready).descriptor).isSameInstanceAs(descriptor)
        assertThat(descriptor.closed.count).isEqualTo(1)
    }

    @Test
    fun waitGivesUpAtTheDeadlineAndClosesTheDescriptorThatArrivesLate() {
        val descriptor = TrackingPfd(pipeEnd())
        val sourceDelivers = CountDownLatch(1)

        val input =
            workerInputWithin(SHORT_MS) {
                sourceDelivers.await()
                WorkerInput.Ready(descriptor)
            }

        assertThat(input).isNull()
        assertThat(descriptor.closed.count).isEqualTo(1)
        sourceDelivers.countDown()
        assertThat(descriptor.closed.await(LONG_MS, TimeUnit.MILLISECONDS)).isTrue()
    }

    @Test
    fun prepareThatThrowsIsUnreadable() {
        assertThat(workerInputWithin(LONG_MS) { error("provider threw") }).isEqualTo(WorkerInput.Unreadable)
    }

    private fun pipeEnd(): ParcelFileDescriptor {
        val ends = ParcelFileDescriptor.createPipe()
        opened += ends
        return ends[0]
    }

    /** [closed] reaches zero when the descriptor is closed. */
    private class TrackingPfd(wrapped: ParcelFileDescriptor) : ParcelFileDescriptor(wrapped) {
        val closed = CountDownLatch(1)

        override fun close() {
            closed.countDown()
            super.close()
        }
    }

    private companion object {
        const val SHORT_MS = 50L
        const val LONG_MS = 10_000L
    }
}

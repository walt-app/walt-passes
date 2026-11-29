package `is`.walt.passes.isolation

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext

/** The wait for a source: [workerInputWithin] and the suspending [awaitInput] over it. */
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
        assertThat(descriptor.isClosed).isFalse()
    }

    @Test
    fun waitGivesUpAtTheDeadlineAndClosesTheInputThatArrivesLate() {
        val descriptor = TrackingPfd(pipeEnd())
        val sourceDelivers = CountDownLatch(1)

        val input =
            workerInputWithin(SHORT_MS) {
                sourceDelivers.await()
                WorkerInput.Ready(descriptor)
            }

        assertThat(input).isNull()
        assertThat(descriptor.isClosed).isFalse()
        sourceDelivers.countDown()
        assertThat(descriptor.closedWithin(LONG_MS)).isTrue()
    }

    @Test
    fun interruptedWaitGivesUpAndClosesTheInputThatArrivesLate() {
        val descriptor = TrackingPfd(pipeEnd())
        val reading = CountDownLatch(1)
        val sourceDelivers = CountDownLatch(1)
        var interrupted = false
        val waiter =
            thread {
                try {
                    workerInputWithin(LONG_MS) {
                        reading.countDown()
                        sourceDelivers.await()
                        WorkerInput.Ready(descriptor)
                    }
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        reading.awaitOrFail()

        waiter.interrupt()
        waiter.join(LONG_MS)
        sourceDelivers.countDown()

        assertThat(interrupted).isTrue()
        assertThat(descriptor.closedWithin(LONG_MS)).isTrue()
    }

    @Test
    fun prepareThatThrowsIsUnreadable() {
        assertThat(workerInputWithin(LONG_MS) { error("provider threw") }).isEqualTo(WorkerInput.Unreadable)
    }

    @Test
    fun sourceIsOpenedCopiedAndClosed() = runBlocking {
        val source = TrackingPfd(pipeEnd())
        val made = WorkerInput.Ready(pipeEnd())
        var copied: Pair<ParcelFileDescriptor, Long>? = null
        val factory =
            WorkerInputFactory { pfd, maxBytes ->
                copied = pfd to maxBytes
                made
            }

        val input = factory.awaitInput(LONG_MS, CAP) { source }

        assertThat(input).isSameInstanceAs(made)
        assertThat(copied).isEqualTo(source to CAP)
        assertThat(source.isClosed).isTrue()
    }

    @Test
    fun sourceThatCannotBeOpenedIsUnreadable() = runBlocking {
        val factory = WorkerInputFactory { _, _ -> error("nothing was opened") }

        assertThat(factory.awaitInput(LONG_MS, CAP) { null }).isEqualTo(WorkerInput.Unreadable)
    }

    @Test
    fun sourceNotReadyInTimeIsUnreadableAndWhatArrivesLateIsClosed() = runBlocking {
        val descriptor = TrackingPfd(pipeEnd())
        val sourceDelivers = CountDownLatch(1)
        val factory =
            WorkerInputFactory { _, _ ->
                sourceDelivers.await()
                WorkerInput.Ready(descriptor)
            }

        val input = factory.awaitInput(SHORT_MS, CAP) { pipeEnd() }

        assertThat(input).isEqualTo(WorkerInput.Unreadable)
        sourceDelivers.countDown()
        assertThat(descriptor.closedWithin(LONG_MS)).isTrue()
    }

    @Test
    fun inputReturnedToACallerCancelledBeforeItResumesIsClosedOnce() = runBlocking {
        val descriptor = TrackingPfd(pipeEnd())
        val callerThread = HoldingDispatcher()
        val factory =
            WorkerInputFactory { _, _ ->
                // Not before the caller has suspended: an input that beats it there is returned without a resumption.
                callerThread.callerSuspended.awaitOrFail()
                WorkerInput.Ready(descriptor)
            }
        val caller = launch(callerThread) { factory.awaitInput(LONG_MS, CAP) { pipeEnd() } }
        // The wait has returned the input, and the caller's resumption is held back.
        callerThread.resumeHeld.awaitOrFail()

        caller.cancel()
        callerThread.letResume.countDown()
        withTimeout(LONG_MS) { caller.join() }

        assertThat(caller.isCancelled).isTrue()
        assertThat(descriptor.closeCount.get()).isEqualTo(1)
    }

    @Test(timeout = LONG_MS)
    fun callerCancelledMidReadGetsOutAtOnceAndTheLateInputIsClosed() = runBlocking {
        val descriptor = TrackingPfd(pipeEnd())
        val reading = CountDownLatch(1)
        val sourceDelivers = CountDownLatch(1)
        val factory =
            WorkerInputFactory { _, _ ->
                reading.countDown()
                sourceDelivers.await()
                WorkerInput.Ready(descriptor)
            }
        val caller = launch(Dispatchers.Default) { factory.awaitInput(FAR_PAST_THE_TEST_MS, CAP) { pipeEnd() } }
        reading.awaitOrFail()

        // Returns although the source has not delivered: the wait is interrupted, not sat out.
        caller.cancelAndJoin()
        sourceDelivers.countDown()

        assertThat(descriptor.closedWithin(LONG_MS)).isTrue()
    }

    @Test
    fun callerCancelledJustAsTheInputArrivesStillHasItClosed() = runBlocking {
        val descriptor = TrackingPfd(pipeEnd())
        val callerStarted = CountDownLatch(1)
        lateinit var cancelCaller: () -> Unit
        val factory =
            WorkerInputFactory { _, _ ->
                callerStarted.await()
                cancelCaller()
                WorkerInput.Ready(descriptor)
            }
        val caller = launch(Dispatchers.Default) { factory.awaitInput(LONG_MS, CAP) { pipeEnd() } }
        cancelCaller = { caller.cancel() }
        callerStarted.countDown()

        withTimeout(LONG_MS) { caller.join() }

        assertThat(caller.isCancelled).isTrue()
        assertThat(descriptor.closedWithin(LONG_MS)).isTrue()
    }

    private fun pipeEnd(): ParcelFileDescriptor {
        val ends = ParcelFileDescriptor.createPipe()
        synchronized(opened) { opened += ends }
        return ends[0]
    }

    private class TrackingPfd(wrapped: ParcelFileDescriptor) : ParcelFileDescriptor(wrapped) {
        private val closing = CountDownLatch(1)
        val closeCount = AtomicInteger()
        val isClosed: Boolean get() = closing.count == 0L

        fun closedWithin(timeoutMs: Long): Boolean = closing.await(timeoutMs, TimeUnit.MILLISECONDS)

        override fun close() {
            closeCount.incrementAndGet()
            closing.countDown()
            super.close()
        }
    }

    /** Runs the coroutine's first dispatch at once and holds every later one, its resumptions, until released. */
    private class HoldingDispatcher : CoroutineDispatcher() {
        private val dispatches = AtomicInteger()
        val callerSuspended = CountDownLatch(1)
        val resumeHeld = CountDownLatch(1)
        val letResume = CountDownLatch(1)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val isResumption = dispatches.getAndIncrement() > 0
            thread {
                if (isResumption) {
                    resumeHeld.countDown()
                    letResume.awaitOrFail()
                }
                block.run()
                // The first dispatch returns when the coroutine suspends.
                callerSuspended.countDown()
            }
        }
    }

    private companion object {
        /** A wait that fails the test where an unbounded one would hang the build. */
        fun CountDownLatch.awaitOrFail() = check(await(LONG_MS, TimeUnit.MILLISECONDS)) { "not reached in time" }

        const val SHORT_MS = 50L
        const val LONG_MS = 10_000L
        const val FAR_PAST_THE_TEST_MS = 600_000L
        const val CAP = 1024L
    }
}

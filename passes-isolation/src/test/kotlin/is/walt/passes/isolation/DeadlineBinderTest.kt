package `is`.walt.passes.isolation

import android.app.Application
import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Binder
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DeadlineBinderTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val binding = WorkerBinding(app, NoOpConnection)
    private val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }

    @After
    fun stopTimer() {
        timer.shutdownNow()
    }

    @Test
    fun callAnsweredInsideTheDeadlinePassesThroughAndKeepsTheBind() {
        val worker = Worker { true }

        assertThat(transact(bounded(worker, LONG_MS))).isTrue()

        assertThat(worker.calls).isEqualTo(1)
        assertThat(binding.isReleased).isFalse()
        assertThat(timer.queue).isEmpty()
    }

    @Test
    fun callStillInFlightAtTheDeadlineReleasesTheBind() {
        // The stand-in for the system: the call ends, as a dead binder, only once the bind is released.
        val worker = Worker {
            awaitRelease()
            throw DeadObjectException()
        }

        assertThrows(DeadObjectException::class.java) { transact(bounded(worker, SHORT_MS)) }

        assertThat(binding.isReleased).isTrue()
        // The timer thread flags the release, then unbinds.
        awaitThat("the unbind is recorded") { shadowOf(app).unboundServiceConnections.isNotEmpty() }
        assertThat(shadowOf(app).unboundServiceConnections).containsExactly(NoOpConnection)
    }

    @Test
    fun replyThatArrivesAfterTheReleaseIsRefused() {
        val worker = Worker {
            awaitRelease()
            true
        }

        assertThrows(DeadObjectException::class.java) { transact(bounded(worker, SHORT_MS)) }
    }

    @Test
    fun callAfterTheReleaseNeverReachesTheWorker() {
        val worker = Worker { true }
        binding.release()

        assertThrows(DeadObjectException::class.java) { transact(bounded(worker, LONG_MS)) }

        assertThat(worker.calls).isEqualTo(0)
    }

    @Test
    fun releaseUnbindsOnlyOnce() {
        binding.release()
        binding.release()

        assertThat(shadowOf(app).unboundServiceConnections).hasSize(1)
    }

    private fun bounded(worker: IBinder, timeoutMs: Long) = DeadlineBinder(worker, timeoutMs, binding, timer)

    private fun awaitRelease() = awaitThat("the bind is released") { binding.isReleased }

    /** Polls with a limit: a condition that never holds fails the test where a bare loop would hang the build. */
    private fun awaitThat(what: String, holds: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(LONG_MS)
        while (!holds()) {
            check(System.nanoTime() < deadline) { "$what: not in time" }
            Thread.sleep(POLL_MS)
        }
    }

    private fun transact(binder: IBinder): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            return binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private class Worker(private val answer: () -> Boolean) : Binder() {
        var calls: Int = 0
            private set

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            calls++
            return answer()
        }
    }

    private object NoOpConnection : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit

        override fun onServiceDisconnected(name: ComponentName?) = Unit
    }

    private companion object {
        const val SHORT_MS = 50L
        const val LONG_MS = 60_000L
        const val POLL_MS = 5L
    }
}

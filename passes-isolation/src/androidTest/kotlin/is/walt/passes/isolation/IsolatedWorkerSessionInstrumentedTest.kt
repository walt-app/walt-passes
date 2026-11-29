package `is`.walt.passes.isolation

import android.app.Service
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** [AndroidIsolatedWorkerSessionFactory] against a real isolated process ([TestWorkerService]). */
@RunWith(AndroidJUnit4::class)
class IsolatedWorkerSessionInstrumentedTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun connectedSessionReachesAnIsolatedWorkerAndCloseEndsIt() {
        val session = connect()
        val gone = deathOf(session.client)

        assertThat(workerPid(session.client)).isNotEqualTo(Process.myPid())
        session.close()

        assertThat(gone.await(DEATH_WAIT_S, TimeUnit.SECONDS)).isTrue()
        assertThrows(DeadObjectException::class.java) { workerPid(session.client) }
    }

    @Test
    fun bindToAnUndeclaredServiceFoldsToBindFailed() {
        val result = runBlocking { factory(UndeclaredService::class.java).connect() }

        assertThat(result).isEqualTo(ConnectResult.BindFailed)
    }

    @Test
    fun twoSessionsGetDifferentWorkerProcesses() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        val first = connect()
        val second = connect()
        try {
            assertThat(workerPid(first.client)).isNotEqualTo(workerPid(second.client))
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun overlappingSessionsShareOneWorkerOnApi28() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
        val first = connect()
        val second = connect()
        try {
            assertThat(workerPid(first.client)).isEqualTo(workerPid(second.client))
        } finally {
            first.close()
            second.close()
        }
    }

    @Test
    fun sessionOpenedAfterACloseGetsANewWorker() {
        val first = connect()
        val firstPid = workerPid(first.client)
        val gone = deathOf(first.client)
        first.close()
        assertThat(gone.await(DEATH_WAIT_S, TimeUnit.SECONDS)).isTrue()

        val second = connect()
        try {
            assertThat(workerPid(second.client)).isNotEqualTo(firstPid)
        } finally {
            second.close()
        }
    }

    @Test
    fun workerThatNeverRepliesIsUnboundAtTheDeadline() {
        val session = connect(transactTimeoutMs = SHORT_DEADLINE_MS)
        val gone = deathOf(session.client)
        val startedAt = SystemClock.elapsedRealtime()

        // The call can return only because the worker died: TestWorkerService never answers CODE_HANG.
        assertThrows(RemoteException::class.java) { transact(session.client, TestWorkerService.CODE_HANG) }
        val elapsedMs = SystemClock.elapsedRealtime() - startedAt

        assertThat(elapsedMs).isAtLeast(SHORT_DEADLINE_MS)
        assertThat(elapsedMs).isLessThan(SHORT_DEADLINE_MS + KILL_MARGIN_MS)
        assertThat(gone.await(DEATH_WAIT_S, TimeUnit.SECONDS)).isTrue()
        assertThrows(DeadObjectException::class.java) { workerPid(session.client) }
        session.close()
    }

    @Test
    fun workerRecreatedWhileBoundLeavesTheHostRunning() {
        val session = connect()
        val gone = deathOf(session.client)

        assertThrows(RemoteException::class.java) { transact(session.client, TestWorkerService.CODE_DIE) }
        assertThat(gone.await(DEATH_WAIT_S, TimeUnit.SECONDS)).isTrue()
        // The system recreates the still-bound worker and calls onServiceConnected again, on the main thread.
        SystemClock.sleep(RECREATE_WAIT_MS)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()

        assertThrows(RemoteException::class.java) { workerPid(session.client) }
        session.close()
        connect().close()
    }

    private fun factory(
        service: Class<out Service>,
        transactTimeoutMs: Long = AndroidIsolatedWorkerSessionFactory.TRANSACT_TIMEOUT_MS,
    ) = AndroidIsolatedWorkerSessionFactory(context, service, transactTimeoutMs, ::bindFreshWorker) { it }

    private fun connect(
        transactTimeoutMs: Long = AndroidIsolatedWorkerSessionFactory.TRANSACT_TIMEOUT_MS,
    ): IsolatedWorkerSession<IBinder> {
        val result = runBlocking { factory(TestWorkerService::class.java, transactTimeoutMs).connect() }
        return (result as ConnectResult.Connected).session
    }

    private fun deathOf(binder: IBinder): CountDownLatch =
        CountDownLatch(1).also { latch -> binder.linkToDeath({ latch.countDown() }, 0) }

    private fun workerPid(binder: IBinder): Int = transact(binder, TestWorkerService.CODE_PID)

    private fun transact(binder: IBinder, code: Int): Int {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            check(binder.transact(code, data, reply, 0)) { "transact not handled" }
            return reply.readInt()
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private companion object {
        const val SHORT_DEADLINE_MS = 2_000L
        const val KILL_MARGIN_MS = 10_000L
        const val DEATH_WAIT_S = 10L
        const val RECREATE_WAIT_MS = 3_000L
    }
}

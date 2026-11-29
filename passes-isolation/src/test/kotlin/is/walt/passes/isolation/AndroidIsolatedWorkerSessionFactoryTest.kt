package `is`.walt.passes.isolation

import android.app.Application
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.DeadObjectException
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Robolectric's `bindService` posts `onServiceConnected` to the paused main looper, so a test
 * that never idles the looper is a bind that was accepted and never completes. It has no shadow
 * for `bindIsolatedService`, so these bind plainly; the device tests cover the production bind.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidIsolatedWorkerSessionFactoryTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val component = ComponentName(app, FakeService::class.java)
    private val binder = CountingBinder()
    private val factory = factory(::plainBind)

    @Test
    fun connectedSessionCarriesTheWrappedBinderAndClosesOnce() = runTest {
        shadowOf(app).setComponentNameAndServiceForBindService(component, binder)
        val pending = async { factory.connect() }
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()

        val result = pending.await()

        assertThat(result).isInstanceOf(ConnectResult.Connected::class.java)
        val session = (result as ConnectResult.Connected<IBinder>).session
        transact(session.client)
        assertThat(binder.calls).isEqualTo(1)
        session.close()
        session.close()
        assertThat(shadowOf(app).unboundServiceConnections).hasSize(1)
    }

    @Test
    fun closedSessionRefusesFurtherCalls() = runTest {
        shadowOf(app).setComponentNameAndServiceForBindService(component, binder)
        val pending = async { factory.connect() }
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        val session = (pending.await() as ConnectResult.Connected<IBinder>).session

        session.close()

        assertThrows(DeadObjectException::class.java) { transact(session.client) }
        assertThat(binder.calls).isEqualTo(0)
    }

    @Test
    fun refusedBindFoldsToBindFailed() = runTest {
        shadowOf(app).declareComponentUnbindable(component)

        assertThat(factory.connect()).isEqualTo(ConnectResult.BindFailed)
    }

    @Test
    fun bindThatThrowsFoldsToBindFailed() = runTest {
        val throwing = factory { _, _, _ -> throw IllegalArgumentException("not an isolated service") }

        assertThat(throwing.connect()).isEqualTo(ConnectResult.BindFailed)
    }

    @Test
    fun instanceNamesAreDistinctAndUseOnlyTheCharactersThePlatformAccepts() {
        val names = List(100) { newInstanceName() }

        assertThat(names.toSet()).hasSize(names.size)
        names.forEach { assertThat(it).matches("[A-Za-z0-9_.]+") }
    }

    @Test
    fun bindThatNeverConnectsFoldsToBindFailedAtTheDeadlineAndUnbinds() = runTest {
        val pending = async { factory.connect() }
        runCurrent()
        assertThat(shadowOf(app).boundServiceConnections).hasSize(1)

        advanceTimeBy(AndroidIsolatedWorkerSessionFactory.BIND_TIMEOUT_MS - 1)
        runCurrent()
        assertThat(pending.isCompleted).isFalse()

        advanceTimeBy(2)
        runCurrent()
        assertThat(pending.await()).isEqualTo(ConnectResult.BindFailed)
        assertThat(shadowOf(app).boundServiceConnections).isEmpty()
        assertThat(shadowOf(app).unboundServiceConnections).hasSize(1)
    }

    @Test
    fun connectionArrivingAfterTheDeadlineIsIgnored() = runTest {
        shadowOf(app).setComponentNameAndServiceForBindService(component, binder)
        val result = factory.connect()
        assertThat(result).isEqualTo(ConnectResult.BindFailed)

        // The queued callback now fires against a released bind; it must neither throw nor rebind.
        shadowOf(Looper.getMainLooper()).idle()

        assertThat(shadowOf(app).boundServiceConnections).isEmpty()
        assertThat(shadowOf(app).unboundServiceConnections).hasSize(1)
    }

    @Test
    fun repeatedOnServiceConnectedAfterConnectDoesNotThrow() = runTest {
        shadowOf(app).setComponentNameAndServiceForBindService(component, binder)
        val pending = async { factory.connect() }
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()
        val session = (pending.await() as ConnectResult.Connected<IBinder>).session

        // BIND_AUTO_CREATE re-fires this when the sandbox is recreated mid-session.
        val recreated = CountingBinder()
        shadowOf(app).boundServiceConnections.single().onServiceConnected(component, recreated)

        transact(session.client)
        assertThat(binder.calls).isEqualTo(1)
        assertThat(recreated.calls).isEqualTo(0)
        session.close()
    }

    @Test
    fun callerCancelledAfterTheBindResumesLeavesNothingBound() = runTest {
        shadowOf(app).setComponentNameAndServiceForBindService(component, binder)
        val pending = async { factory.connect() }
        runCurrent()
        shadowOf(Looper.getMainLooper()).idle()

        pending.cancel()
        runCurrent()

        assertThat(shadowOf(app).boundServiceConnections).isEmpty()
    }

    @Test
    fun sessionArrivingAfterTheDeadlineIsClosedNotStranded() = runTest {
        // NonCancellable lets bind() return after the deadline has already fired.
        val session = RecordingSession()
        val result =
            AndroidIsolatedWorkerSessionFactory.connectWithin(TIMEOUT_MS) {
                withContext(NonCancellable) { delay(TIMEOUT_MS + 1) }
                ConnectResult.Connected(session)
            }

        assertThat(result).isEqualTo(ConnectResult.BindFailed)
        assertThat(session.closeCount).isEqualTo(1)
    }

    @Test
    fun sessionReturnedToACancelledCallerIsClosed() = runTest {
        val session = RecordingSession()
        val caller =
            launch {
                val self = coroutineContext.job
                AndroidIsolatedWorkerSessionFactory.connectWithin(TIMEOUT_MS) {
                    self.cancel()
                    ConnectResult.Connected(session)
                }
            }
        caller.join()

        assertThat(caller.isCancelled).isTrue()
        assertThat(session.closeCount).isEqualTo(1)
    }

    @Test
    fun sessionReturnedInTimeIsHandedOverOpen() = runTest {
        val session = RecordingSession()
        val result = AndroidIsolatedWorkerSessionFactory.connectWithin(TIMEOUT_MS) { ConnectResult.Connected(session) }

        assertThat((result as ConnectResult.Connected).session).isSameInstanceAs(session)
        assertThat(session.closeCount).isEqualTo(0)
    }

    private fun factory(bind: (Context, Intent, ServiceConnection) -> Boolean) =
        AndroidIsolatedWorkerSessionFactory(
            app,
            FakeService::class.java,
            AndroidIsolatedWorkerSessionFactory.TRANSACT_TIMEOUT_MS,
            bind,
        ) { it }

    private fun plainBind(context: Context, intent: Intent, connection: ServiceConnection): Boolean =
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)

    private fun transact(binder: IBinder) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)
        } finally {
            reply.recycle()
            data.recycle()
        }
    }

    private class CountingBinder : Binder() {
        var calls: Int = 0
            private set

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            calls++
            return true
        }
    }

    private class RecordingSession : IsolatedWorkerSession<Unit> {
        override val client: Unit = Unit
        var closeCount: Int = 0
            private set

        override fun close() {
            closeCount++
        }
    }

    private class FakeService : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
    }

    private companion object {
        const val TIMEOUT_MS = 1_000L
    }
}

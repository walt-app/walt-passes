package `is`.walt.passes.isolation

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** One bind to an isolated worker. [close] unbinds once; after it every call on [client] fails. */
public interface IsolatedWorkerSession<out C> : AutoCloseable {
    public val client: C

    override fun close()
}

/** Connects to an isolated worker service, yielding a [ConnectResult]. */
public interface IsolatedWorkerSessionFactory<out C> {
    public suspend fun connect(): ConnectResult<C>
}

/** Outcome of a connect attempt; each consumer folds [BindFailed] into its own rejection type. */
public sealed interface ConnectResult<out C> {
    public data class Connected<C>(public val session: IsolatedWorkerSession<C>) : ConnectResult<C>

    /** The bind was refused, threw, or did not connect within the bind deadline. It is already released. */
    public data object BindFailed : ConnectResult<Nothing>
}

/**
 * Binds [serviceClass] in a worker process of its own (API 29 and later; on API 28 sessions that overlap share
 * one). Every transact on the binder [wrapBinder] receives is bounded by [transactTimeoutMs] ([DeadlineBinder]).
 */
public class AndroidIsolatedWorkerSessionFactory<out C> internal constructor(
    private val context: Context,
    private val serviceClass: Class<out Service>,
    private val transactTimeoutMs: Long,
    private val bindWorker: (Context, Intent, ServiceConnection) -> Boolean,
    private val wrapBinder: (IBinder) -> C,
) : IsolatedWorkerSessionFactory<C> {
    public constructor(
        context: Context,
        serviceClass: Class<out Service>,
        transactTimeoutMs: Long = TRANSACT_TIMEOUT_MS,
        wrapBinder: (IBinder) -> C,
    ) : this(context, serviceClass, transactTimeoutMs, ::bindFreshWorker, wrapBinder)

    /** A bind that never reaches `onServiceConnected` folds to [ConnectResult.BindFailed] at [BIND_TIMEOUT_MS]. */
    override suspend fun connect(): ConnectResult<C> = connectWithin(BIND_TIMEOUT_MS, ::bind)

    private suspend fun bind(): ConnectResult<C> =
        suspendCancellableCoroutine { cont ->
            lateinit var conn: ServiceConnection
            conn =
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder) {
                        // Fires again when a worker that died is recreated while bound. A second resume would
                        // throw on the main thread, and the session's binder is dead either way.
                        if (!cont.isActive) return
                        val binding = WorkerBinding(context, conn)
                        val bounded = DeadlineBinder(binder, transactTimeoutMs, binding, deadlineTimer)
                        cont.resume(ConnectResult.Connected(AndroidSession(binding, wrapBinder(bounded))))
                    }

                    // The bind record outlives the worker; close() releases it.
                    override fun onServiceDisconnected(name: ComponentName?) = Unit
                }
            // A bind that throws (a service that is not isolated, on API 29 and later) is a failed bind.
            val bound = runCatching { bindWorker(context, Intent(context, serviceClass), conn) }.getOrDefault(false)
            if (!bound) {
                runCatching { context.unbindService(conn) }
                cont.resume(ConnectResult.BindFailed)
            }
            // Also runs when a resume is cancelled before dispatch, so a dropped session unbinds.
            cont.invokeOnCancellation {
                runCatching { context.unbindService(conn) }
            }
        }

    public companion object {
        /**
         * Liveness backstop on one transact, not a performance bound: three times the 5 s watchdog each worker
         * runs on itself, so a worker that is only slow is ended by its own watchdog first.
         */
        public const val TRANSACT_TIMEOUT_MS: Long = 15_000L

        /** Liveness backstop on the bind: several times the worst cold start seen on a loaded CI emulator. */
        internal const val BIND_TIMEOUT_MS: Long = 20_000L

        /**
         * Runs [bind] under [timeoutMs], folding expiry to [ConnectResult.BindFailed]. A session
         * the caller never receives, through expiry or cancellation, is closed here.
         */
        internal suspend fun <C> connectWithin(
            timeoutMs: Long,
            bind: suspend () -> ConnectResult<C>,
        ): ConnectResult<C> {
            var arrived: ConnectResult<C>? = null
            val result =
                try {
                    withTimeoutOrNull(timeoutMs) { bind().also { arrived = it } }
                } catch (e: CancellationException) {
                    (arrived as? ConnectResult.Connected)?.session?.close()
                    throw e
                }
            if (result == null) {
                (arrived as? ConnectResult.Connected)?.session?.close()
                return ConnectResult.BindFailed
            }
            return result
        }
    }
}

/** A fresh instance name per bind is what gives each session its own worker process. */
private fun bindFreshWorker(context: Context, intent: Intent, connection: ServiceConnection): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        context.bindIsolatedService(
            intent,
            Context.BIND_AUTO_CREATE,
            newInstanceName(),
            context.mainExecutor,
            connection,
        )
    } else {
        context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
    }

/** The platform accepts only letters, digits, `_` and `.` in an instance name. */
internal fun newInstanceName(): String = "s" + UUID.randomUUID().toString().replace("-", "")

private val deadlineTimer: ScheduledExecutorService by lazy {
    ScheduledThreadPoolExecutor(1) { task -> Thread(task, "passes-worker-deadline").apply { isDaemon = true } }
        .apply { removeOnCancelPolicy = true }
}

/** One bind's release. Idempotent: Android throws on an unbalanced `unbindService`. */
internal class WorkerBinding(
    private val context: Context,
    private val connection: ServiceConnection,
) {
    private val released = AtomicBoolean(false)

    val isReleased: Boolean get() = released.get()

    fun release() {
        if (released.compareAndSet(false, true)) {
            runCatching { context.unbindService(connection) }
        }
    }
}

private class AndroidSession<out C>(
    private val binding: WorkerBinding,
    override val client: C,
) : IsolatedWorkerSession<C> {
    override fun close() = binding.release()
}

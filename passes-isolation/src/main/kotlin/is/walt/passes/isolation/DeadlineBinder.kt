package `is`.walt.passes.isolation

import android.os.DeadObjectException
import android.os.IBinder
import android.os.Parcel
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Bounds each transact from the host side. At [timeoutMs] it releases [binding]; the system kills a worker left
 * with no binding, which ends the blocked call as a dead binder. Once released, every transact is refused.
 */
internal class DeadlineBinder(
    private val delegate: IBinder,
    private val timeoutMs: Long,
    private val binding: WorkerBinding,
    private val timer: ScheduledExecutorService,
) : IBinder by delegate {
    // Never returns while the call is in flight: the caller recycles both parcels as soon as this returns.
    override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        if (binding.isReleased) throw DeadObjectException()
        val expiry = timer.schedule(binding::release, timeoutMs, TimeUnit.MILLISECONDS)
        try {
            val handled = delegate.transact(code, data, reply, flags)
            // A worker that outlives its bind (API 28, shared) could still answer; that reply is refused.
            if (binding.isReleased) throw DeadObjectException()
            return handled
        } finally {
            expiry.cancel(false)
        }
    }
}

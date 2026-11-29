package `is`.walt.passes.isolation

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.Process

/** Test-only isolated worker: reports its pid, never replies, or kills itself. */
class TestWorkerService : Service() {
    override fun onBind(intent: Intent): IBinder = WorkerBinder()

    private class WorkerBinder : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
            when (code) {
                CODE_PID -> {
                    reply?.writeInt(Process.myPid())
                    true
                }
                CODE_HANG -> {
                    Thread.sleep(Long.MAX_VALUE)
                    true
                }
                CODE_DIE -> {
                    Process.killProcess(Process.myPid())
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
    }

    companion object {
        const val CODE_PID: Int = IBinder.FIRST_CALL_TRANSACTION
        const val CODE_HANG: Int = IBinder.FIRST_CALL_TRANSACTION + 1
        const val CODE_DIE: Int = IBinder.FIRST_CALL_TRANSACTION + 2
    }
}

/** Declared in no manifest, so a bind to it is refused. */
class UndeclaredService : Service() {
    override fun onBind(intent: Intent): IBinder? = null
}

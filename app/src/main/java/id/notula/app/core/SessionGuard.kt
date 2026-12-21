package id.notula.app.core

import id.notula.app.stt.FileJob
import java.util.concurrent.atomic.AtomicInteger

/** Apakah ada sesi transkripsi/berkas atau tugas model eksklusif yang berjalan. */
object SessionGuard {
    /** Kunci bersama dengan SessionBus.start/tryStart/stop (anti-TOCTOU). */
    internal val gate = Any()
    private val localTasks = AtomicInteger(0)

    /** Versi murni untuk unit test. */
    fun isBusy(status: CaptureStatus, fileJobActive: Boolean): Boolean =
        status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING ||
            status == CaptureStatus.STOPPING || fileJobActive

    fun isBusy(): Boolean = synchronized(gate) {
        localTasks.get() > 0 || isBusy(SessionBus.status.value, FileJob.state.value.active)
    }

    /** Daftarkan tugas model eksklusif (benchmark/tuner/unduh model). */
    fun tryEnterLocal(): Boolean = synchronized(gate) {
        if (localTasks.get() > 0 || isBusy(SessionBus.status.value, FileJob.state.value.active)) {
            false
        } else {
            localTasks.incrementAndGet()
            true
        }
    }

    fun exitLocal() = synchronized(gate) {
        localTasks.updateAndGet { if (it > 0) it - 1 else 0 }
    }

    internal fun localCount(): Int = localTasks.get()
}

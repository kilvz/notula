package id.notula.app.core

import id.notula.app.stt.FileJob

/** Apakah ada sesi transkripsi/berkas yang sedang berjalan. */
object SessionGuard {
    private val owner = java.util.concurrent.atomic.AtomicReference<String?>(null)
    fun acquire(token: String): Boolean = owner.compareAndSet(null, token)
    fun release(token: String) { owner.compareAndSet(token, null) }
    fun owns(token: String): Boolean = owner.get() == token

    /** Versi murni untuk unit test. */
    fun isBusy(status: CaptureStatus, fileJobActive: Boolean): Boolean =
        status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING ||
            status == CaptureStatus.STOPPING || fileJobActive

    fun isBusy(): Boolean = owner.get() != null || isBusy(SessionBus.status.value, FileJob.state.value.active)
}

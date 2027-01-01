package id.notula.app.core

import id.notula.app.stt.FileJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Apakah ada sesi transkripsi/berkas yang sedang berjalan. */
object SessionGuard {
    private val owner = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private val _owned = MutableStateFlow(false)
    /** Observable ownership, including native cleanup after STOPPING/ERROR. */
    val owned: StateFlow<Boolean> = _owned.asStateFlow()
    fun acquire(token: String): Boolean {
        val ok = owner.compareAndSet(null, token)
        if (ok) _owned.value = true
        return ok
    }
    fun release(token: String) {
        if (owner.compareAndSet(token, null)) _owned.value = false
    }
    fun owns(token: String): Boolean = owner.get() == token

    /** Versi murni untuk unit test. */
    fun isBusy(status: CaptureStatus, fileJobActive: Boolean): Boolean =
        status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING ||
            status == CaptureStatus.STOPPING || fileJobActive

    fun isBusy(): Boolean = owner.get() != null || isBusy(SessionBus.status.value, FileJob.state.value.active)
}

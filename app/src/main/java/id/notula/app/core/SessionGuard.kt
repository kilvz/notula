package id.notula.app.core

import id.notula.app.stt.FileJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Apakah ada sesi transkripsi/berkas yang sedang berjalan. */
object SessionGuard {
    private val lock = Any()
    private var owner: String? = null
    private val _owned = MutableStateFlow(false)
    /** Observable ownership derived from the same synchronized state as acquire/release. */
    val owned: StateFlow<Boolean> = _owned.asStateFlow()

    fun acquire(token: String): Boolean = synchronized(lock) {
        if (owner != null) return false
        owner = token
        _owned.value = true
        true
    }

    fun release(token: String) {
        synchronized(lock) {
            if (owner == token) {
                owner = null
                _owned.value = false
            }
        }
    }

    fun owns(token: String): Boolean = synchronized(lock) { owner == token }

    /** Versi murni untuk unit test. */
    fun isBusy(status: CaptureStatus, fileJobActive: Boolean): Boolean =
        status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING ||
            status == CaptureStatus.STOPPING || fileJobActive

    fun isBusy(): Boolean = synchronized(lock) { owner != null } ||
        isBusy(SessionBus.status.value, FileJob.state.value.active)
}

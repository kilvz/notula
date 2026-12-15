package id.notula.app.core

import id.notula.app.stt.FileJob

/** Apakah ada sesi transkripsi/berkas yang sedang berjalan. */
object SessionGuard {
    /** Versi murni untuk unit test. */
    fun isBusy(status: CaptureStatus, fileJobActive: Boolean): Boolean =
        status == CaptureStatus.RUNNING || status == CaptureStatus.STARTING ||
            status == CaptureStatus.STOPPING || fileJobActive

    fun isBusy(): Boolean = isBusy(SessionBus.status.value, FileJob.state.value.active)
}

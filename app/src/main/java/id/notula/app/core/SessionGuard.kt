package id.notula.app.core

import id.notula.app.stt.FileJob

/** Apakah ada sesi transkripsi/berkas yang sedang berjalan. */
object SessionGuard {
    fun isBusy(): Boolean {
        val st = SessionBus.status.value
        return st == CaptureStatus.RUNNING || st == CaptureStatus.STARTING ||
            FileJob.state.value.active
    }
}

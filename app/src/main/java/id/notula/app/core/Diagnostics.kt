package id.notula.app.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diagnostik ringan: alasan proses sebelumnya berhenti (termasuk crash native
 * atau pembunuhan karena memori) dan log exception terakhir.
 *
 * Tidak mengirim apa pun ke internet — hanya ditampilkan/disalin pengguna.
 */
object Diagnostics {

    data class ExitInfo(
        val at: Long,
        val reason: String,
        val description: String,
        val detail: String = ""
    )

    data class Report(
        val lastExit: ExitInfo?,
        val crashLog: String?
    ) {
        val hasContent: Boolean get() = lastExit != null || !crashLog.isNullOrBlank()

        fun asText(): String = buildString {
            appendLine("Notula diagnostics")
            appendLine("Waktu: ${stamp(System.currentTimeMillis())}")
            appendLine("Perangkat: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine()
            val e = lastExit
            if (e == null) {
                appendLine("Tidak ada catatan proses berhenti.")
            } else {
                appendLine("Proses terakhir berhenti: ${stamp(e.at)}")
                appendLine("Sebab: ${e.reason}")
                appendLine("Keterangan: ${e.description}")
                if (e.detail.isNotBlank()) {
                    appendLine()
                    appendLine(e.detail.take(6000))
                }
            }
            if (!crashLog.isNullOrBlank()) {
                appendLine()
                appendLine("Exception terakhir:")
                appendLine(crashLog.take(6000))
            }
        }
    }

    fun collect(context: Context, ownPid: Int = android.os.Process.myPid()): Report =
        Report(lastExit(context, ownPid), readCrashLog(context))

    private fun lastExit(context: Context, ownPid: Int): ExitInfo? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val infos = am.getHistoricalProcessExitReasons(context.packageName, 0, 8)
            val mine = infos
                .filter { it.processName == context.packageName }
                .filter { it.timestamp > 0 && it.pid != ownPid }
                .maxByOrNull { it.timestamp }
                ?: return@runCatching null
            val detail = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && mine.traceInputStream != null) {
                    mine.traceInputStream?.bufferedReader()?.use { it.readText() } ?: ""
                } else ""
            }.getOrNull().orEmpty()
            ExitInfo(
                at = mine.timestamp,
                reason = reasonText(mine.reason),
                description = mine.description ?: fallbackText(mine.reason, mine.status),
                detail = detail
            )
        }.getOrNull()
    }

    private fun reasonText(reason: Int): String = when (reason) {
        android.app.ApplicationExitInfo.REASON_CRASH -> "Crash (exception Java/Kotlin)"
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crash native (SIGSEGV/abort)"
        android.app.ApplicationExitInfo.REASON_ANR -> "ANR (tidak merespons)"
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "Dibunuh sistem karena memori (LMK)"
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Dibunuh karena pemakaian resource"
        android.app.ApplicationExitInfo.REASON_SIGNALED -> "Dihentikan sinyal sistem"
        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "Dihentikan pengguna"
        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "Keluar sendiri"
        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Gagal inisialisasi"
        android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Izin berubah"
        android.app.ApplicationExitInfo.REASON_USER_STOPPED -> "Dihentikan sistem/pengguna"
        android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "Dependensi berhenti"
        android.app.ApplicationExitInfo.REASON_OTHER -> "Sebab lain"
        android.app.ApplicationExitInfo.REASON_UNKNOWN -> "Tidak diketahui"
        14 -> "Dibekukan sistem (freezer)"
        15 -> "Status paket berubah"
        16 -> "Aplikasi diperbarui/diinstal ulang"
        else -> "Alasan kode $reason"
    }

    private fun fallbackText(reason: Int, status: Int): String =
        if (reason == android.app.ApplicationExitInfo.REASON_SIGNALED) {
            when (status) {
                6 -> "Sinyal SIGABRT"
                9 -> "Sinyal SIGKILL"
                11 -> "Sinyal SIGSEGV"
                15 -> "Sinyal SIGTERM"
                else -> "Sinyal $status"
            }
        } else {
            when (status) {
                0 -> "Tidak diketahui"
                else -> "Status $status"
            }
        }

    fun crashFile(context: Context): File = File(context.filesDir, "last_crash.txt")

    fun writeCrash(context: Context, t: Throwable) {
        runCatching {
            val text = buildString {
                appendLine(stamp(System.currentTimeMillis()))
                appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
                appendLine(t.toString())
                t.stackTraceToString()
            }
            crashFile(context).writeText(text.takeLast(20000))
        }
    }

    private fun readCrashLog(context: Context): String? {
        val f = crashFile(context)
        if (!f.exists()) return null
        val age = System.currentTimeMillis() - f.lastModified()
        // tampilkan hanya jika kejadiannya belum lama (± 7 hari)
        if (age > 7L * 24 * 3600 * 1000) return null
        return runCatching { f.readText() }.getOrNull()
    }

    private fun stamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
}

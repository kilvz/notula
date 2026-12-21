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
            appendLine(UiText.diagTime(stamp(System.currentTimeMillis())))
            appendLine(UiText.diagDevice("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"))
            appendLine()
            val e = lastExit
            if (e == null) {
                appendLine(UiText.diagNoExit)
            } else {
                appendLine(UiText.diagLastExit(stamp(e.at)))
                appendLine(UiText.diagReasonLine(e.reason))
                appendLine(UiText.diagDescLine(e.description))
                if (e.detail.isNotBlank()) {
                    appendLine()
                    appendLine(e.detail.take(6000))
                }
            }
            if (!crashLog.isNullOrBlank()) {
                appendLine()
                appendLine(UiText.diagLastException)
                val shown = if (crashLog.length <= 6000) crashLog
                else crashLog.take(3500) + "\n…[truncated]…\n" + crashLog.takeLast(2400)
                appendLine(shown)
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
            val detail = redactSecrets(
                runCatching {
                    mine.traceInputStream?.bufferedReader()?.use { r ->
                        val buf = CharArray(8192)
                        var total = 0
                        while (total < buf.size) {
                            val n = r.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        if (total > 0) String(buf, 0, total) else ""
                    } ?: ""
                }.getOrNull().orEmpty()
            )
            ExitInfo(
                at = mine.timestamp,
                reason = reasonText(mine.reason),
                description = redactSecrets(
                    mine.description ?: fallbackText(mine.reason, mine.status)
                ),
                detail = detail
            )
        }.getOrNull()
    }

    private fun reasonText(reason: Int): String = UiText.diagReason(reason)

    private fun fallbackText(reason: Int, status: Int): String = UiText.diagFallback(reason, status)

    fun crashFile(context: Context): File = File(context.filesDir, "last_crash.txt")

    private val secretRegexes = listOf(
        Regex("""(?i)((?:Bearer|Token)\s+)[A-Za-z0-9._~+/=-]{8,}"""),
        Regex("""(?i)["']?(?:x-goog-api-key|xi-api-key|api[_-]?key|access[_-]?token|refresh[_-]?token|token|secret|password|authorization)["']?\s*[=:]\s*["']?([^\s&,"'\}]{6,})"""),
        Regex("""\b(sk[-_][A-Za-z0-9_-]{8,}|AIza[0-9A-Za-z_-]{10,}|gsk_[A-Za-z0-9_-]{8,}|xai-[A-Za-z0-9_-]{8,})""")
    )

    internal fun redactSecrets(text: String): String {
        var out = text
        out = secretRegexes[0].replace(out) { "${it.groupValues[1]}[redacted]" }
        out = secretRegexes[1].replace(out) { m ->
            val v = m.groupValues[1]
            val idx = m.value.lastIndexOf(v)
            if (idx >= 0) m.value.substring(0, idx) + "[redacted]" else "[redacted]"
        }
        out = secretRegexes[2].replace(out, "[redacted]")
        return out
    }

    @Synchronized
    fun writeCrash(context: Context, t: Throwable) {
        runCatching {
            val text = buildString {
                appendLine(stamp(System.currentTimeMillis()))
                appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
                appendLine(t.stackTraceToString())
            }
            val safe = redactSecrets(text)
            val clipped = if (safe.length <= 20000) safe
                else safe.take(14000) + "\n…[truncated]…\n" + safe.takeLast(5500)
            val file = crashFile(context)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(clipped)
            if (!tmp.renameTo(file)) {
                runCatching { file.delete() }
                if (!tmp.renameTo(file)) runCatching { tmp.delete() }
            }
        }
    }

    @Synchronized
    private fun readCrashLog(context: Context): String? {
        val f = crashFile(context)
        if (!f.exists()) return null
        val age = System.currentTimeMillis() - f.lastModified()
        // tampilkan hanya jika kejadiannya belum lama (± 7 hari), dan hapus
        // berkas lama agar log exception tidak tersimpan selamanya.
        if (age > 7L * 24 * 3600 * 1000) {
            runCatching { f.delete() }
            return null
        }
        return runCatching {
            val max = 64 * 1024
            val bytes = ByteArray(max)
            val n = java.io.FileInputStream(f).use { it.read(bytes) }
            if (n > 0) String(bytes, 0, n, Charsets.UTF_8) else ""
        }.getOrNull()
    }

    private fun stamp(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
}

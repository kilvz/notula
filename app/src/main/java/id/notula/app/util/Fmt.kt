package id.notula.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    // SimpleDateFormat tidak thread-safe: satu instance per thread, dipakai
    // ulang (bukan dibuat baru di setiap pemanggilan).
    private val timeFmt = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm", Locale.getDefault())
    }
    private val dayFmt = ThreadLocal.withInitial {
        SimpleDateFormat("EEEE, d MMM yyyy", Locale.forLanguageTag("id-ID"))
    }
    private val stampFmt = ThreadLocal.withInitial {
        SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale.forLanguageTag("id-ID"))
    }

    fun clock(ms: Long): String = timeFmt.get()!!.format(Date(ms))

    fun duration(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun dayLabel(ms: Long): String = dayFmt.get()!!.format(Date(ms))

    fun fullStamp(ms: Long): String = stampFmt.get()!!.format(Date(ms))
}

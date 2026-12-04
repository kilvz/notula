package id.notula.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Fmt {
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun clock(ms: Long): String = timeFmt.format(Date(ms))

    fun duration(ms: Long): String {
        val total = ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun dayLabel(ms: Long): String {
        val fmt = SimpleDateFormat("EEEE, d MMM yyyy", Locale("in", "ID"))
        return fmt.format(Date(ms))
    }

    fun fullStamp(ms: Long): String {
        val fmt = SimpleDateFormat("d MMM yyyy · HH:mm:ss", Locale("in", "ID"))
        return fmt.format(Date(ms))
    }
}

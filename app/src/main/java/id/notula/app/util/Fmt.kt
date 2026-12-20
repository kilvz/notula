package id.notula.app.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val idLocale = Locale.forLanguageTag("id-ID")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    private val dayFmt = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", idLocale)
    private val stampFmt = DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm:ss", idLocale)

    private fun zoned(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

    fun clock(ms: Long): String = timeFmt.format(zoned(ms))

    fun duration(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun dayLabel(ms: Long): String = dayFmt.format(zoned(ms))

    fun fullStamp(ms: Long): String = stampFmt.format(zoned(ms))
}

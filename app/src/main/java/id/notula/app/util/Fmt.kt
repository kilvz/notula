package id.notula.app.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Fmt {
    private val idLocale = Locale.forLanguageTag("id-ID")
    private val enLocale = Locale.ENGLISH
    private val timeFmtId = DateTimeFormatter.ofPattern("HH:mm", idLocale)
    private val timeFmtEn = DateTimeFormatter.ofPattern("HH:mm", enLocale)
    private val dayFmtId = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy", idLocale)
    private val dayFmtEn = DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", enLocale)
    private val stampFmtId = DateTimeFormatter.ofPattern("d MMM yyyy · HH:mm:ss", idLocale)
    private val stampFmtEn = DateTimeFormatter.ofPattern("MMM d, yyyy · HH:mm:ss", enLocale)

    private fun zoned(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())

    fun clock(ms: Long): String =
        (if (id.notula.app.core.UiStrings.isEnglish) timeFmtEn else timeFmtId).format(zoned(ms))

    fun duration(ms: Long): String {
        val total = ms.coerceAtLeast(0L) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%02d:%02d", m, s)
    }

    fun dayLabel(ms: Long): String =
        (if (id.notula.app.core.UiStrings.isEnglish) dayFmtEn else dayFmtId).format(zoned(ms))

    fun fullStamp(ms: Long): String =
        (if (id.notula.app.core.UiStrings.isEnglish) stampFmtEn else stampFmtId).format(zoned(ms))
}

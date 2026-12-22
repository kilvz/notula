package id.notula.app.stt

import java.util.Locale

/**
 * Membersihkan keluaran mesin transkripsi dari "halusinasi" khas model
 * (Whisper/Qwen/API) saat audio hanya berisi derau atau keheningan — mis.
 * "system", "Thanks for watching.", "[BLANK_AUDIO]". Kalimat normal yang
 * memuat kata tersebut tidak ikut terhapus, dan ucapan pendek yang sah
 * ("Terima kasih.", "Silakan.", "Bye.") TIDAK disaring: tanpa sinyal
 * energi/confidence, frasa sopan santun tidak bisa dibedakan dari ucapan
 * manusia sungguhan.
 */
object TranscriptCleaner {

    // Hanya frasa halusinasi media yang jelas. Jangan tambahkan ucapan
    // pendek yang sah (terima kasih, silakan, bye, thank you, dst).
    private val EXACT_HALLUCINATIONS = setOf(
        "system", "sistem",
        "thanks for watching", "thank you for watching",
        "please subscribe", "like and subscribe",
        "subtitles by the amara org community",
        "transcribed by", "captioned by", "amara org"
    )

    private val MARKER = Regex(
        "\\[(?:BLANK_AUDIO|silence|music|musik|inaudible|noise|applause|" +
            "hening|sunyi|tepuk tangan|tertawa|tawa|batuk|helaan napas|jeda|laughter|cough)]" +
            "|\\((?:BLANK_AUDIO|silence|music|musik|inaudible|noise|applause|" +
            "hening|sunyi|tepuk tangan|tertawa|tawa|batuk|helaan napas|jeda|laughter|cough)\\)",
        RegexOption.IGNORE_CASE
    )

    private val SPECIAL_TOKEN = Regex("<\\|[\\s\\S]*?\\|>")
    private val WHITESPACE = Regex("\\s+")
    private val MUSIC_SYMBOLS = Regex("[♪♫🎵🎶]")
    private val SPACE_BEFORE_PUNCT = Regex("\\s+([.,!?;:])")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\s]")

    fun clean(raw: String): String {
        var t = raw.trim()
        if (t.isEmpty()) return ""
        // Token khusus template model, marker, dan emoji musik tepi dibuang
        // lebih dulu sebelum pemeriksaan halusinasi.
        t = t.replace(SPECIAL_TOKEN, " ").replace(MARKER, " ")
            .replace(MUSIC_SYMBOLS, " ")
            .replace(WHITESPACE, " ")
            .replace(SPACE_BEFORE_PUNCT, "$1")
            .trim()
        if (t.isEmpty()) return ""

        val norm = normalize(t)
        if (norm.isEmpty() || norm in EXACT_HALLUCINATIONS) return ""
        val words = norm.split(' ')
        if (words.size >= 2 && words.all { it == "system" || it == "sistem" }) return ""
        return t
    }

    private fun normalize(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(NON_WORD, " ")
            .replace(WHITESPACE, " ")
            .trim()
}

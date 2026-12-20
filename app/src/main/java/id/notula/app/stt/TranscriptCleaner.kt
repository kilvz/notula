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
        "\\[(?:BLANK_AUDIO|silence|music|musik|inaudible|noise|applause)]" +
            "|\\((?:BLANK_AUDIO|silence|music|musik|inaudible|noise|applause)\\)",
        RegexOption.IGNORE_CASE
    )

    private val REPEATED_SYSTEM =
        Regex("^(?:(?:system|sistem)[\\s.,!?]*){2,}$", RegexOption.IGNORE_CASE)

    private val SPECIAL_TOKEN = Regex("<\\|[^|]*\\|>")
    private val WHITESPACE = Regex("\\s+")
    private val MUSIC_EDGE = Regex("^[♪♫\\s]+|[♪♫\\s]+$")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}\\s]")

    fun clean(raw: String): String {
        var t = raw.trim()
        if (t.isEmpty()) return ""
        // Token khusus template model (mis. <|im_start|>) dibuang lebih dulu.
        t = t.replace(SPECIAL_TOKEN, " ").replace(MARKER, " ")
            .replace(WHITESPACE, " ").trim()
        if (t.isEmpty()) return ""

        val norm = normalize(t)
        if (norm in EXACT_HALLUCINATIONS || REPEATED_SYSTEM.matches(t)) return ""
        // Buang juga marker/emoji musik di tepi (♪ ... ♪) yang kadang keluar
        // saat model mendengar nada/derau berirama.
        t = t.replace(MUSIC_EDGE, "").trim()
        if (t.isEmpty()) return ""
        if (normalize(t) in EXACT_HALLUCINATIONS) return ""
        return t
    }

    private fun normalize(text: String): String =
        text.lowercase(Locale.ROOT)
            .replace(NON_WORD, " ")
            .replace(WHITESPACE, " ")
            .trim()
}

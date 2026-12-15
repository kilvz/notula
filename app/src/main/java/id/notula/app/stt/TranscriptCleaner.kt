package id.notula.app.stt

/**
 * Membersihkan keluaran mesin transkripsi dari "halusinasi" khas model
 * (Whisper/Qwen/API) saat audio hanya berisi derau atau keheningan — mis.
 * "system", "Thank you.", "[BLANK_AUDIO]". Kalimat normal yang memuat kata
 * tersebut tidak ikut terhapus.
 */
object TranscriptCleaner {

    private val EXACT_HALLUCINATIONS = setOf(
        "system", "sistem",
        "thank you", "thanks", "thanks for watching", "thank you for watching",
        "thank you so much", "please subscribe", "subscribe", "like and subscribe",
        "terima kasih", "terima kasih banyak", "sampai jumpa", "silakan", "anda",
        "you", "bye", "bye bye", "subtitles by the amara org community",
        "transcribed by", "captioned by", "amara org"
    )

    private val MARKER = Regex(
        "\\[(?:BLANK_AUDIO|silence|MUSIC|musik|inaudible|noise|applause)]|\\((?:silence|music|inaudible|noise|applause)\\)",
        RegexOption.IGNORE_CASE
    )

    private val REPEATED_SYSTEM = Regex("^(?:system[\\s.,!?]*){2,}$", RegexOption.IGNORE_CASE)

    fun clean(raw: String): String {
        var t = raw.trim()
        if (t.isEmpty()) return ""
        // Token khusus template model (mis. <|im_start|>) dibuang lebih dulu.
        t = t.replace(Regex("<\\|[^|]*\\|>"), " ").replace(MARKER, " ")
            .replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return ""

        val norm = normalize(t)
        if (norm in EXACT_HALLUCINATIONS || REPEATED_SYSTEM.matches(t)) return ""
        // Buang juga marker/emoji musik di tepi (♪ ... ♪) yang kadang keluar
        // saat model mendengar nada/derau berirama.
        t = t.replace(Regex("^[♪♫\\s]+|[♪♫\\s]+$"), "").trim()
        if (t.isEmpty()) return ""
        if (normalize(t) in EXACT_HALLUCINATIONS) return ""
        return t
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}

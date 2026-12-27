package id.notula.app.stt

/**
 * Remove explicit model/control markers only. Ordinary spoken words are
 * never evidence of hallucination by themselves.
 */
object TranscriptCleaner {

    private val MARKER = Regex(
        "\\[(?:BLANK_AUDIO|silence|MUSIC|musik|inaudible|noise|applause)]|\\((?:silence|music|inaudible|noise|applause)\\)",
        RegexOption.IGNORE_CASE
    )

    fun clean(raw: String): String {
        var t = raw.trim()
        if (t.isEmpty()) return ""
        // Token khusus template model (mis. <|im_start|>) dibuang lebih dulu.
        t = t.replace(Regex("<\\|[^|]*\\|>"), " ").replace(MARKER, " ")
            .replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return ""

        // Buang juga marker/emoji musik di tepi (♪ ... ♪) yang kadang keluar
        // saat model mendengar nada/derau berirama.
        t = t.replace(Regex("^[♪♫\\s]+|[♪♫\\s]+$"), "").trim()
        if (t.isEmpty()) return ""
        return t
    }

}

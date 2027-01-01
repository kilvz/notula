package id.notula.app.core

import java.util.Locale

/**
 * Normalisasi pilihan bahasa aplikasi ke format yang diminta masing-masing
 * mesin:
 * - Whisper (whisper.cpp): kode ISO 639-1 pendek, mis. "id".
 * - Qwen3-ASR (sherpa-onnx): nama bahasa penuh untuk prompt, mis. "Indonesian"
 *   (diteruskan lewat `stream.SetOption("language", ...)`).
 * - API cloud: kode ISO pendek.
 */
object LangCodes {

    private val NAMES = mapOf(
        "id" to "Indonesian",
        "en" to "English",
        "ms" to "Malay",
        "ar" to "Arabic",
        "zh" to "Chinese",
        "ja" to "Japanese",
        "ko" to "Korean",
        "es" to "Spanish",
        "fr" to "French",
        "de" to "German",
        "pt" to "Portuguese",
        "ru" to "Russian",
        "hi" to "Hindi",
        "th" to "Thai",
        "vi" to "Vietnamese",
        "tr" to "Turkish",
        "nl" to "Dutch",
        "it" to "Italian",
        "fil" to "Filipino",
        "jv" to "Javanese",
        "su" to "Sundanese"
    )

    private val BY_NAME = NAMES.entries.associate { (code, name) -> name.lowercase() to code }

    private val ALIASES = mapOf(
        "in" to "id",
        "ind" to "id",
        "eng" to "en",
        "zho" to "zh",
        "chi" to "zh",
        "jpn" to "ja",
        "kor" to "ko",
        "spa" to "es",
        "fra" to "fr",
        "deu" to "de",
        "por" to "pt",
        "rus" to "ru",
        "hin" to "hi",
        "tha" to "th",
        "vie" to "vi",
        "tur" to "tr",
        "nld" to "nl",
        "ita" to "it",
        "msa" to "ms",
        "ara" to "ar"
    )

    /** Kode pendek untuk Whisper/API, atau null bila otomatis. */
    fun whisperCode(raw: String?): String? {
        val v = raw?.trim()?.lowercase() ?: return null
        if (v.isEmpty() || v == "auto" || v == "same") return null
        BY_NAME[v]?.let { return it }
        val base = v.substringBefore('-').substringBefore('_')
        ALIASES[base]?.let { return it }
        return base.takeIf { it.length in 2..3 && it.all { c -> c.isLetter() } }
    }

    /** Nama bahasa penuh untuk prompt Qwen3-ASR, atau null bila otomatis. */
    fun qwenName(raw: String?): String? {
        val code = whisperCode(raw) ?: return null
        return NAMES[code] ?: code
    }

    fun isAuto(raw: String?): Boolean = whisperCode(raw) == null

    /**
     * Kode untuk API cloud (OpenAI/Groq/Deepgram/ElevenLabs): ISO pendek,
     * dengan pemetaan bahasa yang tidak didukung sebagian provider.
     * null = jangan paksa (provider auto-deteksi).
     */
    fun cloudCode(raw: String?): String? {
        val c = whisperCode(raw) ?: return null
        return when (c) {
            "fil" -> "tl"
            "jv", "su" -> null
            else -> c
        }
    }

    /** BCP-47 locale for Android SpeechRecognizer, including Javanese/Sundanese. */
    fun androidLocale(raw: String?): Locale? {
        val c = whisperCode(raw) ?: return null
        val tag = when (c) {
            "id" -> "id-ID"
            "en" -> "en-US"
            "ms" -> "ms-MY"
            "fil" -> "fil-PH"
            "jv" -> "jv-ID"
            "su" -> "su-ID"
            "zh" -> "zh-CN"
            else -> c
        }
        return Locale.forLanguageTag(tag)
    }
}

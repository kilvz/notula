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
        "su" to "Sundanese",
        "he" to "Hebrew"
    )

    private val BY_NAME = NAMES.entries.associate { (code, name) -> name.lowercase(Locale.ROOT) to code }

    private val ANDROID_REGIONS = mapOf(
        "id" to "ID", "en" to "US", "ms" to "MY", "ar" to "SA", "zh" to "CN",
        "ja" to "JP", "ko" to "KR", "es" to "ES", "fr" to "FR", "de" to "DE",
        "pt" to "BR", "ru" to "RU", "hi" to "IN", "th" to "TH", "vi" to "VN",
        "tr" to "TR", "nl" to "NL", "it" to "IT", "fil" to "PH",
        "jv" to "ID", "su" to "ID", "he" to "IL"
    )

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
        "ara" to "ar",
        "tl" to "fil",
        "jw" to "jv",
        "iw" to "he"
    )

    private fun isoCode(raw: String?): String? {
        val v = raw?.trim()?.lowercase(Locale.ROOT) ?: return null
        if (v.isEmpty() || v == "auto" || v == "same") return null
        BY_NAME[v]?.let { return it }
        val base = v.substringBefore('-').substringBefore('_')
        ALIASES[base]?.let { return it }
        // Hanya kode yang benar-benar didukung UI/alias yang dikenali.
        return base.takeIf { it in NAMES }
    }

    /** Kode pendek untuk Whisper/API, atau null bila otomatis. */
    fun whisperCode(raw: String?): String? = when (val c = isoCode(raw)) {
        // whisper.cpp memakai kode lama OpenAI: tl (Tagalog), jw (Javanese).
        "fil" -> "tl"
        "jv" -> "jw"
        else -> c
    }

    /** Nama bahasa penuh untuk prompt Qwen3-ASR, atau null bila otomatis. */
    fun qwenName(raw: String?): String? {
        val code = isoCode(raw) ?: return null
        return NAMES[code] ?: code
    }

    fun isAuto(raw: String?): Boolean = whisperCode(raw) == null

    /**
     * Tag BCP-47 lengkap (bahasa-REGION) untuk Android SpeechRecognizer.
     * Tag pendek seperti "id" sering diabaikan/dianggap tidak didukung oleh
     * recognizer on-device sehingga jatuh ke bahasa perangkat (Inggris).
     * null/auto = locale perangkat saat ini.
     */
    fun androidLocaleTag(raw: String?): String {
        val code = isoCode(raw) ?: return Locale.getDefault().toLanguageTag()
        val region = ANDROID_REGIONS[code] ?: return code
        return "$code-$region"
    }

    /**
     * Kode untuk API cloud (OpenAI/Groq/Deepgram/ElevenLabs): ISO pendek,
     * dengan pemetaan bahasa yang tidak didukung sebagian provider.
     * null = jangan paksa (provider auto-deteksi).
     */
    fun cloudCode(raw: String?): String? {
        val c = isoCode(raw) ?: return null
        return when (c) {
            "fil" -> "tl"
            "jv", "su" -> null
            else -> c
        }
    }
}

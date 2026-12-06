package id.notula.app.core

/** Engine transkripsi yang tersedia. */
enum class Engine(
    val title: String,
    val blurb: String,
    val needsKey: Boolean,
    val supportsDeviceAudio: Boolean,
    val defaultModel: String,
    val keyHint: String = "",
    val docsUrl: String = "",
    val freeTier: String? = null,
    val experimental: Boolean = false,
    val online: Boolean = true,
    val builtIn: Boolean = false
) {
    BUILTIN(
        title = BuiltIn.GROQ_NAME,
        blurb = "model bawaan · whisper-large-v3-turbo · butuh internet",
        needsKey = false,
        supportsDeviceAudio = true,
        defaultModel = BuiltIn.GROQ_MODEL,
        freeTier = "Bawaan",
        builtIn = true
    ),
    LOCAL(
        title = "Lokal · Whisper & Qwen",
        blurb = "Offline, pilih Whisper atau Qwen di dalam kartu",
        needsKey = false,
        supportsDeviceAudio = true,
        defaultModel = "base",
        online = false
    ),
    QWEN(
        title = "Qwen3-ASR",
        blurb = "eksperimental · 30+ bahasa · ±940 MB",
        needsKey = false,
        supportsDeviceAudio = true,
        defaultModel = "qwen3-asr-0.6b",
        experimental = true,
        online = false
    ),
    OPENAI(
        title = "OpenAI",
        blurb = "gpt-transcribe · akurasi tinggi",
        needsKey = true,
        supportsDeviceAudio = true,
        defaultModel = "gpt-transcribe",
        keyHint = "sk-…",
        docsUrl = "https://platform.openai.com/api-keys"
    ),
    GROQ(
        title = "Groq",
        blurb = "whisper-large-v3-turbo · provider API · gratis",
        needsKey = true,
        supportsDeviceAudio = true,
        defaultModel = "whisper-large-v3-turbo",
        keyHint = "gsk_…",
        docsUrl = "https://console.groq.com/keys",
        freeTier = "Gratis"
    ),
    GEMINI(
        title = "Google Gemini",
        blurb = "gemini-3-flash · gratis terbatas, paham konteks",
        needsKey = true,
        supportsDeviceAudio = true,
        defaultModel = "gemini-3-flash-preview",
        keyHint = "AIza…",
        docsUrl = "https://aistudio.google.com/apikey",
        freeTier = "Gratis terbatas"
    ),
    ELEVEN(
        title = "ElevenLabs",
        blurb = "scribe_v3 · akurasi terbaik (Nov 2026)",
        needsKey = true,
        supportsDeviceAudio = true,
        defaultModel = "scribe_v3",
        keyHint = "sk_…",
        docsUrl = "https://elevenlabs.io/app/settings/api-keys"
    ),
    DEEPGRAM(
        title = "Deepgram",
        blurb = "nova-3 · multilingual + diarization",
        needsKey = true,
        supportsDeviceAudio = true,
        defaultModel = "nova-3",
        keyHint = "Token API",
        docsUrl = "https://console.deepgram.com/",
        freeTier = "Kredit $200"
    ),
    CUSTOM(
        title = "Server sendiri",
        blurb = "Endpoint OpenAI-compatible (proxy, Ollama, dll.)",
        needsKey = true,
        supportsDeviceAudio = true,
        defaultModel = "whisper-1"
    ),
    ANDROID(
        title = "Android on-device",
        blurb = "Instan & gratis · khusus mode mikrofon",
        needsKey = false,
        supportsDeviceAudio = false,
        defaultModel = "",
        online = false
    );

    /** Nama model default, bisa ditimpa di pengaturan. */
    val key: String get() = name.lowercase()

    /** Model dengan nama tampilan khusus (mis. Built-in). */
    fun displayModel(model: String): String =
        if (this == BUILTIN) BuiltIn.GROQ_NAME else model
}

enum class CaptureMode(val label: String, val tagline: String) {
    MIC("Mikrofon", "Suara sekitar & panggilan speaker"),
    DEVICE("Suara aplikasi", "Video, voice note, musik"),
    DUAL("Mic + aplikasi", "Keduanya sekaligus")
}

enum class CaptureStatus { IDLE, STARTING, RUNNING, ERROR }

data class Prefs(
    val engine: Engine = if (id.notula.app.BuildConfig.PUBLIC_BUILD &&
        id.notula.app.BuildConfig.GROQ_API_KEY.isNotBlank()
    ) Engine.BUILTIN else Engine.LOCAL,
    val language: String = "auto",
    val outputLanguage: String = "id",
    val translateAlways: Boolean = true,
    val translationEngine: String = "auto", // auto | google | mlkit
    val mode: CaptureMode = CaptureMode.MIC,
    val filterApps: Boolean = false,
    val selectedApps: Set<String> = emptySet(),
    val localModelId: String = "base",
    val autoModel: Boolean = false,
    val bestModelId: String? = null,
    val customModelPath: String? = null,
    val models: Map<String, String> = emptyMap(),
    val keys: Map<String, String> = emptyMap(),
    val customBaseUrl: String = "",
    val fontId: String = "inter",
    val fontSize: Float = 21f,
    val fontWeight: Int = 400,
    val letterSpacing: Float = 0f,
    val lineHeight: Float = 1.35f,
    val keepScreenOn: Boolean = true,
    val autoScroll: Boolean = true,
    val translateTo: String = "",
    val showTimestamps: Boolean = true,
    val overlayEnabled: Boolean = false,
    val overlayFontId: String = "inter",
    val overlayFontSize: Float = 17f,
    val overlayFontWeight: Int = 700,
    val overlayTextColor: Int = 0xFFFFFFFF.toInt(),
    val overlayBgAlpha: Float = 0.78f,
    val overlayBgColor: Int = 0xFF08080E.toInt(),
    val overlayBubbleAlpha: Float = 0.6f,
    val overlayLines: Int = 3,
    val overlayCenter: Boolean = false,
    val overlayShowTime: Boolean = false,
    val overlayX: Int = 0,
    val overlayY: Int = 0,
    val overlayPanelY: Int = 0,
    val overlayWidth: Int = 0,
    val overlayHeight: Int = 0,
    val soundDetection: Boolean = false,
    val speakerId: Boolean = true,
    val diarize: Boolean = true,
    val diarizeThreshold: Float = 0.42f,
    val storageChoice: String = "internal", // internal | external | saf (Play saja)
    val storageTreeUri: String? = null,
    val soundThreshold: Float = 0.35f,
    val autoDownloadLocal: Boolean = true,
    val autoTuneDone: Boolean = false,
    val onboardingDone: Boolean = false,
    val rejectedModels: Set<String> = emptySet(),
    val verifiedModels: Set<String> = emptySet(),
    val corruptModels: Set<String> = emptySet()
) {
    /** Model lokal yang dipakai (nama tampilan). */
    val localModelLabel: String
        get() = LocalModels.byId(localModelId)?.title ?: localModelId
    fun keyOf(engine: Engine): String = keys[engine.name] ?: ""
    fun modelOf(engine: Engine): String = models[engine.name]?.takeIf { it.isNotBlank() } ?: engine.defaultModel

    fun displayModelOf(engine: Engine): String = engine.displayModel(modelOf(engine))
}

data class AppInfoModel(
    val pkg: String,
    val label: String
)

data class SourceApp(val pkg: String, val label: String)

data class TranscriptLine(
    val id: Long,
    val text: String,
    val timeMs: Long,
    val offsetMs: Long,
    val source: SourceApp?,
    val engine: String,
    val isSound: Boolean = false,
    /** Nama pembicara ("Budi", "Suara Wanita", …). */
    val speaker: String? = null,
    val speakerGender: String? = null,
    /** Embedding int8 base64 untuk belajar dari perubahan nama di transkrip. */
    val speakerEmb: String? = null,
    val speakerProfileId: String? = null
)

data class Session(
    val id: String,
    val startedAt: Long,
    val endedAt: Long,
    val lines: List<TranscriptLine>
) {
    val plainText: String
        get() = lines.joinToString("\n") {
            if (it.isSound) "(bunyi: ${it.text})" else it.text
        }
}

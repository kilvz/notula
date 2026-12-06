package id.notula.app.stt

import id.notula.app.core.Engine
import id.notula.app.core.Prefs

interface SttEngine {
    val label: String
    suspend fun transcribe(samples: ShortArray, sampleRate: Int): String
    fun close() {}
    /** true jika engine memakai jaringan */
    val isCloud: Boolean get() = false
}

object EngineFactory {
    fun create(prefs: Prefs, modelPath: String?): SttEngine = when (prefs.engine) {
        Engine.LOCAL -> WhisperLocalEngine(
            modelPath = modelPath ?: throw IllegalStateException("Model lokal belum diunduh"),
            language = prefs.language,
            label = "Whisper lokal"
        )

        Engine.QWEN -> QwenLocalEngine(
            dir = java.io.File(modelPath ?: throw IllegalStateException("Model Qwen belum diunduh")),
            languageName = id.notula.app.core.LangCodes.qwenName(prefs.language)
        )

        Engine.BUILTIN -> if (!id.notula.app.BuildConfig.PUBLIC_BUILD ||
            id.notula.app.BuildConfig.GROQ_API_KEY.isBlank()
        ) {
            throw IllegalStateException("Built-in tidak tersedia di build ini")
        } else OpenAiCompatibleEngine(
            baseUrl = "https://api.groq.com/openai/v1",
            apiKey = id.notula.app.BuildConfig.GROQ_API_KEY,
            model = id.notula.app.core.BuiltIn.GROQ_MODEL,
            language = prefs.language,
            label = id.notula.app.core.BuiltIn.GROQ_NAME
        )

        Engine.OPENAI -> OpenAiCompatibleEngine(
            baseUrl = "https://api.openai.com/v1",
            apiKey = prefs.keyOf(Engine.OPENAI),
            model = prefs.modelOf(Engine.OPENAI),
            language = prefs.language,
            label = "OpenAI"
        )

        Engine.GROQ -> OpenAiCompatibleEngine(
            baseUrl = "https://api.groq.com/openai/v1",
            apiKey = prefs.keyOf(Engine.GROQ),
            model = prefs.modelOf(Engine.GROQ),
            language = prefs.language,
            label = "Groq"
        )

        Engine.CUSTOM -> OpenAiCompatibleEngine(
            baseUrl = prefs.customBaseUrl.trimEnd('/'),
            apiKey = prefs.keyOf(Engine.CUSTOM),
            model = prefs.modelOf(Engine.CUSTOM),
            language = prefs.language,
            label = "Server kustom"
        )

        Engine.GEMINI -> GeminiEngine(
            apiKey = prefs.keyOf(Engine.GEMINI),
            model = prefs.modelOf(Engine.GEMINI),
            language = prefs.language,
            translateTo = prefs.translateTo
        )

        Engine.ELEVEN -> ElevenLabsEngine(
            apiKey = prefs.keyOf(Engine.ELEVEN),
            model = prefs.modelOf(Engine.ELEVEN),
            language = prefs.language
        )

        Engine.DEEPGRAM -> DeepgramEngine(
            apiKey = prefs.keyOf(Engine.DEEPGRAM),
            model = prefs.modelOf(Engine.DEEPGRAM),
            language = prefs.language
        )

        Engine.ANDROID -> throw IllegalStateException("Engine Android memakai jalur khusus mikrofon")
    }
}

package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.core.Engine
import id.notula.app.core.Prefs
import id.notula.app.core.LocalModels

interface SttEngine {
    val label: String
    suspend fun transcribe(samples: ShortArray, sampleRate: Int): String
    /** Muat model lebih awal (opsional) agar ucapan pertama tidak menunggu. */
    suspend fun warmUp() {}
    fun close() {}
    /** Minta inferensi native yang sedang berjalan berhenti lebih awal. */
    fun abort() {}
    /** Tutup dan tunggu pekerjaan native yang sedang berjalan selesai. */
    suspend fun closeAndJoin() { close() }
    /** true jika engine memakai jaringan */
    val isCloud: Boolean get() = false
}

object EngineFactory {
    fun create(prefs: Prefs, modelPath: String?): SttEngine = when (prefs.engine) {
        Engine.LOCAL -> {
            val path = modelPath ?: throw IllegalStateException(UiText.localModelNotDownloaded)
            if (path.startsWith("saf://")) {
                val modelId = path.removePrefix("saf://")
                if (modelId.isBlank()) throw IllegalStateException(UiText.localModelNotDownloaded)
                val handle = id.notula.app.core.ModelPaths.openNativeModel(
                    id.notula.app.core.AppCtx.get(), modelId
                ) ?: throw IllegalStateException(UiText.localModelNotDownloaded)
                try {
                    WhisperLocalEngine(
                        modelPath = handle.path,
                        language = prefs.language,
                        label = UiText.whisperLocalLabel,
                        keepAlive = handle
                    )
                } catch (t: Throwable) {
                    // Konstruktor gagal setelah handle SAF dibuka: jangan bocor FD.
                    runCatching { handle.close() }
                    throw t
                }
            } else {
                val appCtx = id.notula.app.core.AppCtx.get()
                val pathFile = java.io.File(path)
                val catalog = LocalModels.ALL.firstOrNull { m ->
                    val f = LocalModels.fileFor(appCtx, m.id)
                    f != null && runCatching {
                        f.canonicalPath == pathFile.canonicalPath
                    }.getOrDefault(false)
                }
                if (catalog != null) {
                    val handle = id.notula.app.core.ModelPaths.openNativeModel(
                        appCtx, catalog.id
                    ) ?: throw IllegalStateException(UiText.localModelNotDownloaded)
                    try {
                        WhisperLocalEngine(
                            modelPath = handle.path,
                            language = prefs.language,
                            label = UiText.whisperLocalLabel,
                            keepAlive = handle
                        )
                    } catch (t: Throwable) {
                        runCatching { handle.close() }
                        throw t
                    }
                } else {
                    // Model kustom pilihan pengguna: tidak punya hash resmi.
                    // Jalur katalog yang gagal canonicalPath tidak boleh jatuh
                    // ke sini tanpa verifikasi hash.
                    val customSelected = prefs.localModelId == "custom" ||
                        (prefs.autoModel && prefs.bestModelId == "custom")
                    if (!customSelected) throw IllegalStateException(UiText.localModelNotDownloaded)
                    WhisperLocalEngine(
                        modelPath = path,
                        language = prefs.language,
                        label = UiText.whisperLocalLabel
                    )
                }
            }
        }

        Engine.QWEN -> {
            if (modelPath == null) throw IllegalStateException(UiText.qwenModelNotDownloaded)
            // Selalu buka lewat openNative() agar ukuran+SHA-256 setiap komponen
            // diverifikasi, termasuk di penyimpanan non-SAF (publik/kartu SD).
            val opened = QwenManager.openNative(id.notula.app.core.AppCtx.get())
                ?: throw IllegalStateException(UiText.qwenModelNotDownloaded)
            try {
                QwenLocalEngine(
                    dir = java.io.File(""),
                    convPath = opened.conv,
                    encoderPath = opened.encoder,
                    decoderPath = opened.decoder,
                    tokenizerDir = opened.tokenizerDir,
                    keepAlive = opened.keepAlive,
                    languageName = id.notula.app.core.LangCodes.qwenName(prefs.language)
                )
            } catch (t: Throwable) {
                runCatching { opened.keepAlive.close() }
                throw t
            }
        }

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
            baseUrl = prefs.customBaseUrl.trim { it == ' ' }.trimEnd('/'),
            apiKey = prefs.keyOf(Engine.CUSTOM),
            model = prefs.modelOf(Engine.CUSTOM),
            language = prefs.language,
            label = UiText.engineTitle(Engine.CUSTOM)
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

        Engine.ANDROID -> throw IllegalStateException(UiText.androidEngineMicOnly)
    }
}

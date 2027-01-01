package id.notula.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import id.notula.app.stt.QwenManager
import id.notula.app.util.Hash
import androidx.core.content.edit

class PrefsStore(
    context: Context,
    prefsName: String = "notula_prefs"
) {

    private val sp = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    init {
        // migrasi: paksa "selalu terjemahkan" aktif sekali untuk pengguna lama
        if (sp.getInt("prefs_version", 0) < 2) {
            sp.edit {
                putBoolean("translate_always", true)
                putInt("prefs_version", 2)
            }
        }
    }

    init {
        // Require a new, deliberate opt-in for network translation and voice matching.
        if (sp.getInt("privacy_version", 0) < 1) {
            sp.edit {
                putString("translation_engine", "mlkit")
                putBoolean("speaker_id", false)
                putInt("privacy_version", 1)
            }
        }
    }

    private val _state = MutableStateFlow(load()).also {
        UiStrings.syncLanguage(it.value.uiLanguage)
    }
    val state: StateFlow<Prefs> = _state.asStateFlow()

    val prefs: Prefs get() = _state.value

    private fun loadKeys(): Map<String, String> {
        val enc = sp.getString("keys_enc_v2", null)
        val legacy = Engine.entries.associate { it.name to (sp.getString("key_${it.name}", "") ?: "") }
            .filterValues { it.isNotBlank() }
        if (legacy.isEmpty() && enc != null) {
            return KeystoreCrypto.decryptKeys(enc)?.filterValues { it.isNotBlank() }
                ?: emptyMap<String, String>().also { notifyKeyError() }
        }
        if (legacy.isNotEmpty()) {
            val cipherText = KeystoreCrypto.encryptKeys(legacy)
            if (cipherText != null) {
                sp.edit {
                    putString("keys_enc_v2", cipherText)
                    Engine.entries.forEach { remove("key_${it.name}") }
                }
            } else {
                // Never leave migrated secrets in plaintext. Re-entry is required.
                sp.edit { Engine.entries.forEach { remove("key_${it.name}") } }
                notifyKeyError()
                return emptyMap()
            }
        }
        return legacy
    }

    private fun load(): Prefs {
        val keys = loadKeys()
        val models = Engine.entries.associate { it.name to (sp.getString("model_${it.name}", "") ?: "") }
            .filterValues { it.isNotBlank() }
        return Prefs(
            engine = Engine.entries.firstOrNull { it.name == sp.getString("engine", null) }
                ?: Engine.LOCAL,
            language = sp.getString("language", "auto") ?: "auto",
            outputLanguage = sp.getString("output_language", "id") ?: "id",
            uiLanguage = sp.getString("ui_language", "auto") ?: "auto",
            translateAlways = sp.getBoolean("translate_always", true),
            translationEngine = sp.getString("translation_engine", "mlkit") ?: "mlkit",
            mode = CaptureMode.entries.firstOrNull { it.name == sp.getString("mode", null) } ?: CaptureMode.MIC,
            filterApps = sp.getBoolean("filter_apps", false),
            selectedApps = sp.getStringSet("selected_apps", emptySet())?.toSet() ?: emptySet(),
            localModelId = sp.getString("local_model", "base") ?: "base",
            autoModel = sp.getBoolean("auto_model", false),
            bestModelId = sp.getString("best_model_id", null),
            customModelPath = sp.getString("custom_model_path", null),
            models = models,
            keys = keys,
            customBaseUrl = sp.getString("custom_base_url", "") ?: "",
            fontId = sp.getString("font_id", "inter") ?: "inter",
            fontSize = sp.getFloat("font_size", 21f),
            fontWeight = sp.getInt("font_weight", 400),
            letterSpacing = sp.getFloat("letter_spacing", 0f),
            lineHeight = sp.getFloat("line_height", 1.35f),
            keepScreenOn = sp.getBoolean("keep_screen_on", true),
            autoScroll = sp.getBoolean("auto_scroll", true),
            translateTo = sp.getString("translate_to", "") ?: "",
            showTimestamps = sp.getBoolean("show_timestamps", true),
            overlayEnabled = sp.getBoolean("overlay_enabled", false),
            overlayFontId = sp.getString("overlay_font", "inter") ?: "inter",
            overlayFontSize = sp.getFloat("overlay_font_size", 17f),
            overlayFontWeight = sp.getInt("overlay_font_weight", 700),
            overlayTextColor = sp.getInt("overlay_text_color", 0xFFFFFFFF.toInt()),
            overlayBgAlpha = sp.getFloat("overlay_bg_alpha", 0.78f),
            overlayBgColor = sp.getInt("overlay_bg_color", 0xFF08080E.toInt()),
            overlayBubbleAlpha = sp.getFloat("overlay_bubble_alpha", 0.6f),
            overlayLines = sp.getInt("overlay_lines", 3),
            overlayCenter = sp.getBoolean("overlay_center", false),
            overlayShowTime = sp.getBoolean("overlay_show_time", false),
            overlayX = sp.getInt("overlay_x", 0),
            overlayY = sp.getInt("overlay_y", 0),
            overlayPanelY = sp.getInt("overlay_panel_y", 0),
            overlayWidth = sp.getInt("overlay_width", 0),
            overlayHeight = sp.getInt("overlay_height", 0),
            soundDetection = sp.getBoolean("sound_detection", false),
            denoise = sp.getBoolean("denoise", false),
            denoiseModel = sp.getString("denoise_model", "gtcrn") ?: "gtcrn",
            micGain = sp.getFloat("mic_gain", 1f).coerceIn(0.5f, 3f),
            speakerId = sp.getBoolean("speaker_id", false),
            diarize = sp.getBoolean("diarize", true),
            diarizeThreshold = sp.getFloat("diarize_threshold", 0.42f),
            soundThreshold = sp.getFloat("sound_threshold", 0.35f),
            autoDownloadLocal = sp.getBoolean("auto_download_local", true),
            autoTuneDone = sp.getBoolean("auto_tune_done", false),
            // Pengguna lama yang sudah punya preferensi tersimpan tidak perlu
            // wizard lagi; instalasi bersih mulai dari wizard.
            onboardingDone = sp.getBoolean(
                "onboarding_done",
                sp.contains("engine") || sp.contains("language") || sp.contains("keys_enc_v2")
            ),
            rejectedModels = sp.getStringSet("rejected_models", emptySet())?.toSet() ?: emptySet(),
            verifiedModels = sp.getStringSet("verified_models", emptySet())?.toSet() ?: emptySet(),
            corruptModels = sp.getStringSet("corrupt_models", emptySet())?.toSet() ?: emptySet()
        )
    }

    private fun notifyKeyError() {
        val toastContext = runCatching { AppCtx.get() }.getOrNull() ?: return
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(toastContext,
                if (UiStrings.isEnglish) "Secure key storage unavailable. Please re-enter the API key."
                else "Penyimpanan kunci aman tidak tersedia. Masukkan ulang kunci API.",
                android.widget.Toast.LENGTH_LONG).show()
        }
    }

    @Synchronized
    fun update(block: (Prefs) -> Prefs) {
        val next = block(_state.value)
        if (next == _state.value) return
        if (!persist(next)) return
        // Bahasa tampilan dari pengaturan bahasa aplikasi sendiri.
        UiStrings.syncLanguage(next.uiLanguage)
        _state.value = next
    }

    private fun persist(p: Prefs): Boolean {
        val keysChanged = p.keys != _state.value.keys
        val encKeys = if (keysChanged) KeystoreCrypto.encryptKeys(p.keys) else null
        if (keysChanged && encKeys == null) {
            notifyKeyError()
            return false
        }
        sp.edit {
            putString("engine", p.engine.name)
            putString("language", p.language)
            putString("output_language", p.outputLanguage)
            putString("ui_language", p.uiLanguage)
            putBoolean("translate_always", p.translateAlways)
            putString("translation_engine", p.translationEngine)
            putString("mode", p.mode.name)
            putBoolean("filter_apps", p.filterApps)
            putStringSet("selected_apps", p.selectedApps)
            putString("local_model", p.localModelId)
            putBoolean("auto_model", p.autoModel)
            putString("best_model_id", p.bestModelId)
            putString("custom_model_path", p.customModelPath)
            putString("custom_base_url", p.customBaseUrl)
            putString("font_id", p.fontId)
            putFloat("font_size", p.fontSize)
            putInt("font_weight", p.fontWeight)
            putFloat("letter_spacing", p.letterSpacing)
            putFloat("line_height", p.lineHeight)
            putBoolean("keep_screen_on", p.keepScreenOn)
            putBoolean("auto_scroll", p.autoScroll)
            putString("translate_to", p.translateTo)
            putBoolean("show_timestamps", p.showTimestamps)
            putBoolean("overlay_enabled", p.overlayEnabled)
            putString("overlay_font", p.overlayFontId)
            putFloat("overlay_font_size", p.overlayFontSize)
            putInt("overlay_font_weight", p.overlayFontWeight)
            putInt("overlay_text_color", p.overlayTextColor)
            putFloat("overlay_bg_alpha", p.overlayBgAlpha)
            putInt("overlay_bg_color", p.overlayBgColor)
            putFloat("overlay_bubble_alpha", p.overlayBubbleAlpha)
            putInt("overlay_lines", p.overlayLines)
            putBoolean("overlay_center", p.overlayCenter)
            putBoolean("overlay_show_time", p.overlayShowTime)
            putInt("overlay_x", p.overlayX)
            putInt("overlay_y", p.overlayY)
            putInt("overlay_panel_y", p.overlayPanelY)
            putInt("overlay_width", p.overlayWidth)
            putInt("overlay_height", p.overlayHeight)
            putBoolean("sound_detection", p.soundDetection)
            putBoolean("denoise", p.denoise)
            putString("denoise_model", p.denoiseModel)
            putFloat("mic_gain", p.micGain)
            putBoolean("speaker_id", p.speakerId)
            putBoolean("diarize", p.diarize)
            putFloat("diarize_threshold", p.diarizeThreshold)
            putFloat("sound_threshold", p.soundThreshold)
            putBoolean("auto_download_local", p.autoDownloadLocal)
            putBoolean("auto_tune_done", p.autoTuneDone)
            putBoolean("onboarding_done", p.onboardingDone)
            putStringSet("rejected_models", p.rejectedModels)
            putStringSet("verified_models", p.verifiedModels)
            putStringSet("corrupt_models", p.corruptModels)
            Engine.entries.forEach { e ->
                putString("model_${e.name}", p.models[e.name] ?: "")
            }
            if (encKeys != null) {
                putString("keys_enc_v2", encKeys)
                Engine.entries.forEach { e -> remove("key_${e.name}") }
            }
            Engine.entries.forEach { e -> remove("key_${e.name}") }
        }
        return true
    }

    fun setKey(engine: Engine, key: String) = update { it.copy(keys = it.keys + (engine.name to key.trim())) }
    fun setModel(engine: Engine, model: String) = update { it.copy(models = it.models + (engine.name to model.trim())) }

    fun isConfigured(engine: Engine): Boolean = when {
        engine == Engine.LOCAL -> prefs.customModelPath != null || modelPath(engine) != null
        engine == Engine.QWEN -> QwenManager.isInstalled(AppCtx.get())
        engine == Engine.ANDROID -> true
        engine == Engine.CUSTOM -> prefs.customBaseUrl.isNotBlank() && prefs.keyOf(engine).isNotBlank()
        else -> prefs.keyOf(engine).isNotBlank()
    }

    fun modelPath(engine: Engine): String? {
        val ctx = AppCtx.get()
        if (engine == Engine.QWEN) {
            return if (QwenManager.isInstalled(ctx)) QwenManager.dir(ctx).absolutePath else null
        }
        if (engine != Engine.LOCAL) return null
        if (prefs.localModelId == "custom") {
            return prefs.customModelPath?.takeIf { java.io.File(it).exists() }
        }
        val autoId = prefs.bestModelId
        if (prefs.autoModel && autoId != null) {
            val f = LocalModels.fileFor(ctx, autoId)
            if (LocalModels.isComplete(f, autoId)) return f?.absolutePath
        }
        val f = LocalModels.fileFor(ctx, prefs.localModelId)
        return if (LocalModels.isComplete(f, prefs.localModelId)) f?.absolutePath else null
    }
}

/** Konteks aplikasi untuk dipakai di tempat yang tidak punya Context. */
object AppCtx {
    private var appRef: java.lang.ref.WeakReference<Context>? = null
    fun set(c: Context) { appRef = java.lang.ref.WeakReference(c.applicationContext) }
    fun get(): Context = requireNotNull(appRef?.get()) { "AppCtx belum diinisialisasi" }
}

object LocalModels {
    const val BASE_URL = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"

    data class Model(
        val id: String,
        val file: String,
        val sizeMb: Int,
        val title: String,
        val note: String,
        val bytes: Long = 0L,
        val sha256: String = ""
    )

    val ALL = listOf(
        Model("tiny", "ggml-tiny.bin", 75, "Tiny", "Paling ringan, akurasi dasar", 77_691_713L,
            "be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21"),
        Model("base-q5", "ggml-base-q5_1.bin", 60, "Base Q5", "Hemat ruang, hampir seakurat Base", 59_707_625L,
            "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"),
        Model("base", "ggml-base.bin", 142, "Base", "Seimbang, unduhan standar", 147_951_465L,
            "60ed5bc3dd14eea856493d334349b405782ddcaf0028d4b5df4088345fba2efe"),
        Model("small-q5", "ggml-small-q5_1.bin", 190, "Small Q5", "Akurasi tinggi, hemat ruang", 190_085_487L,
            "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
        Model("small", "ggml-small.bin", 466, "Small", "Akurasi tinggi, ukuran penuh", 487_601_967L,
            "1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b"),
        Model("medium-q5", "ggml-medium-q5_0.bin", 539, "Medium Q5", "Lebih akurat, butuh HP kencang", 539_212_467L,
            "19fea4b380c3a618ec4723c3eef2eb785ffba0d0538cf43f8f235e7b3b34220f"),
        Model("turbo-q5", "ggml-large-v3-turbo-q5_0.bin", 574, "Turbo Q5", "Terbaik & hemat: large-v3-turbo", 574_041_195L,
            "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"),
        Model("turbo", "ggml-large-v3-turbo.bin", 1549, "Turbo FP16", "Terbaik tanpa kompresi (besar)", 1_624_555_275L,
            "1fc70f774d38eb169993ac391eea357ef47c88757ef72ee5943879b7e8e2bc69")
    )

    fun byId(id: String): Model? = ALL.firstOrNull { it.id == id }

    /**
     * Model dianggap lengkap bila ukurannya mendekati ukuran resmi.
     * Berkas yang terpotong membuat whisper.cpp abort (aplikasi tertutup),
     * jadi harus ditolak sebelum dimuat.
     */
    fun isComplete(file: java.io.File?, id: String): Boolean {
        if (file == null || !file.exists()) return false
        val model = byId(id) ?: return file.length() > 5_000_000
        if (model.bytes <= 0) return file.length() > 5_000_000
        return file.length() == model.bytes
    }

    /** Model lokal terbaik menurut profil perangkat (SoC, RAM, core, kelas performa). */
    fun recommended(ctx: Context): Model {
        val profile = DeviceDetect.profile(ctx)
        return byId(profile.recommendedModelId) ?: ALL.last()
    }

    /** Uraian singkat perangkat untuk ditampilkan di UI. */
    fun deviceProfile(ctx: Context): String = DeviceDetect.profile(ctx).summary()

    fun fileFor(ctx: Context, id: String): java.io.File? {
        val model = byId(id) ?: return null
        val candidates = ModelPaths.candidates(ctx).map { java.io.File(it, model.file) }
        val complete = candidates.filter { isComplete(it, id) }
        if (complete.size == 1) return complete.single()
        if (complete.size > 1 && model.sha256.isNotBlank()) {
            // Multiple complete-looking copies: verify actual known hashes so a
            // corrupt same-size public file cannot shadow a valid private copy.
            return complete.firstOrNull {
                Hash.sha256(it)?.equals(model.sha256, ignoreCase = true) == true
            } ?: complete.first()
        }
        return complete.firstOrNull()
            ?: candidates.firstOrNull { it.exists() }
            ?: ModelPaths.target(ctx, model.file)
    }
}

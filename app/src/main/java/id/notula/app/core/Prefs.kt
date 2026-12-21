package id.notula.app.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import id.notula.app.stt.QwenManager

class PrefsStore(context: Context) {

    private val sp = context.getSharedPreferences("notula_prefs", Context.MODE_PRIVATE)

    init {
        // migrasi: paksa "selalu terjemahkan" aktif sekali untuk pengguna lama
        val ver = sp.getInt("prefs_version", 0)
        if (ver < 2) {
            sp.edit().putBoolean("translate_always", true).putInt("prefs_version", 2).apply()
        }
        if (ver < 3) {
            // Overlay posisi default lama 0 tidak bisa dibedakan dari tepi
            // layar 0; gunakan sentinel -1 untuk "belum diatur".
            sp.edit().apply {
                if (sp.getInt("overlay_x", -1) == 0) putInt("overlay_x", -1)
                if (sp.getInt("overlay_y", -1) == 0) putInt("overlay_y", -1)
                putInt("prefs_version", 3)
            }.apply()
        }
    }

    private val writeLock = Any()
    /** Ciphertext lama ada tetapi gagal didekripsi saat startup. */
    private var keysLoadFailed = false

    private val _state = MutableStateFlow(load()).also {
        UiStrings.syncLanguage(it.value.uiLanguage)
    }
    val state: StateFlow<Prefs> = _state.asStateFlow()

    val prefs: Prefs get() = _state.value

    private fun loadKeys(): Map<String, String> {
        val enc = sp.getString("keys_enc_v2", null)
        if (enc != null) {
            // Gagal dekripsi permanen (alias hilang/korup/rusak): izinkan
            // setKey berikutnya membuat kunci baru & menimpa ciphertext mati.
            // Gagal sementara (IPC provider): tahan overwrite agar kunci lain
            // tidak hilang sebelum Keystore pulih.
            return when (val r = KeystoreCrypto.decryptKeysResult(enc)) {
                is KeystoreCrypto.DecryptResult.Ok -> {
                    keysLoadFailed = false
                    r.value.filterValues { it.isNotBlank() }
                }
                KeystoreCrypto.DecryptResult.PermanentFailure -> {
                    keysLoadFailed = false
                    emptyMap()
                }
                KeystoreCrypto.DecryptResult.TransientFailure -> {
                    keysLoadFailed = true
                    emptyMap()
                }
            }
        }
        val legacy = Engine.entries.associate { it.name to (sp.getString("key_${it.name}", "") ?: "") }
            .filterValues { it.isNotBlank() }
        if (legacy.isNotEmpty()) {
            // migrasi sekali: enkripsi lalu hapus plaintext lama.
            // Bila enkripsi gagal, JANGAN biarkan kunci tertulis plaintext:
            // hapus entri lama dan minta pengguna memasukkan ulang.
            val cipherText = KeystoreCrypto.encryptKeys(legacy)
            sp.edit().apply {
                if (cipherText != null) putString("keys_enc_v2", cipherText)
                Engine.entries.forEach { remove("key_${it.name}") }
            }.apply()
            return if (cipherText != null) legacy else emptyMap()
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
            // "google" (online Google Translate) atau "mlkit" (on-device).
            // Nilai lama "auto" dinormalisasi ke mlkit (privasi default).
            translationEngine = when (sp.getString("translation_engine", "mlkit")) {
                "google" -> "google"
                else -> "mlkit"
            },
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
            overlayX = sp.getInt("overlay_x", -1),
            overlayY = sp.getInt("overlay_y", -1),
            overlayPanelY = sp.getInt("overlay_panel_y", 0),
            overlayWidth = sp.getInt("overlay_width", 0),
            overlayHeight = sp.getInt("overlay_height", 0),
            soundDetection = sp.getBoolean("sound_detection", false),
            denoise = sp.getBoolean("denoise", false),
            denoiseModel = (sp.getString("denoise_model", "gtcrn") ?: "gtcrn")
                .let { if (it in setOf("gtcrn", "dpdfnet", "voxlock")) it else "gtcrn" },
            micGain = sp.getFloat("mic_gain", 1f).takeIf { it.isFinite() }
                ?.coerceIn(0.5f, 3f) ?: 1f,
            speakerId = sp.getBoolean("speaker_id", true),
            diarize = sp.getBoolean("diarize", true),
            diarizeThreshold = sp.getFloat("diarize_threshold", 0.42f)
                .takeIf { it.isFinite() }?.coerceIn(0.25f, 0.65f) ?: 0.42f,
            storageChoice = sp.getString("storage_choice", "internal") ?: "internal",
            storageTreeUri = sp.getString("storage_tree_uri", null),
            soundThreshold = sp.getFloat("sound_threshold", 0.35f)
                .takeIf { it.isFinite() }?.coerceIn(0.2f, 0.7f) ?: 0.35f,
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

    private fun retryKeysLoadLocked(): Map<String, String>? {
        val enc = sp.getString("keys_enc_v2", null) ?: return emptyMap()
        return when (val r = KeystoreCrypto.decryptKeysResult(enc)) {
            is KeystoreCrypto.DecryptResult.Ok -> {
                keysLoadFailed = false
                r.value.filterValues { it.isNotBlank() }
            }
            KeystoreCrypto.DecryptResult.PermanentFailure -> {
                keysLoadFailed = false
                emptyMap()
            }
            KeystoreCrypto.DecryptResult.TransientFailure -> null
        }
    }

    /**
     * Pulihkan kunci API yang gagal didekripsi sementara saat startup
     * (mis. Keystore IPC sedang sibuk) setelah provider kembali normal.
     */
    fun retryKeysIfNeeded() {
        synchronized(writeLock) {
            if (!keysLoadFailed) return
            val old = retryKeysLoadLocked() ?: return
            val cur = _state.value
            val merged = old + cur.keys
            if (merged != cur.keys) _state.value = cur.copy(keys = merged)
        }
    }

    fun update(block: (Prefs) -> Prefs) {
        applyUpdate(block)
    }

    /** Seperti update(), tetapi true hanya bila semua perubahan tersimpan. */
    fun updateChecked(block: (Prefs) -> Prefs): Boolean {
        var next: Prefs? = null
        var ok = false
        synchronized(writeLock) {
            val prev = _state.value
            val requested = block(prev)
            val keysChanged = requested.keys != prev.keys
            // Bila startup gagal mendekripsi kunci lama, coba lagi SEBELUM
            // menulis kunci baru; gabungkan kunci lama + perubahan agar kunci
            // provider lain tidak terhapus.
            val updated = if (keysChanged && keysLoadFailed) {
                val old = retryKeysLoadLocked()
                if (old != null) {
                    requested.copy(keys = old + requested.keys)
                } else {
                    // Masih gagal: jangan sentuh ciphertext; simpan field non-kunci.
                    val safe = requested.copy(keys = prev.keys)
                    if (safe != prev && persist(safe, keysChanged = false)) {
                        _state.value = safe
                        next = safe
                    }
                    return@synchronized
                }
            } else requested
            val changedNow = updated.keys != prev.keys
            if (updated == prev && !changedNow) {
                next = prev
                ok = true
            } else {
                if (persist(updated, changedNow)) {
                    _state.value = updated
                    next = updated
                    ok = true
                } else if (changedNow) {
                    // Enkripsi kunci gagal: jangan ubah kunci di memori,
                    // simpan bagian non-kunci saja, dan laporkan false.
                    val safe = updated.copy(keys = prev.keys)
                    if (safe != prev && persist(safe, keysChanged = false)) {
                        _state.value = safe
                        next = safe
                    }
                }
            }
        }
        next?.let { UiStrings.syncLanguage(it.uiLanguage) }
        return ok
    }

    private fun applyUpdate(block: (Prefs) -> Prefs) { updateChecked(block) }

    private fun persist(p: Prefs, keysChanged: Boolean = true): Boolean {
        val encKeys = if (keysChanged) KeystoreCrypto.encryptKeys(p.keys) else null
        val clearKeys = keysChanged && p.keys.values.all { it.isBlank() }
        // Jangan pernah menulis state dengan kunci yang gagal dienkripsi.
        if (keysChanged && !clearKeys && encKeys == null) return false
        val editor = sp.edit().apply {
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
            putString("storage_choice", p.storageChoice)
            putString("storage_tree_uri", p.storageTreeUri)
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
            if (keysChanged) {
                if (clearKeys) {
                    remove("keys_enc_v2")
                    Engine.entries.forEach { e -> remove("key_${e.name}") }
                } else if (encKeys != null) {
                    // Enkripsi berhasil: simpan ciphertext dan buang sisa plaintext.
                    putString("keys_enc_v2", encKeys)
                    Engine.entries.forEach { e -> remove("key_${e.name}") }
                }
                // Bila enkripsi gagal: JANGAN pernah menulis kunci API dalam
                // plaintext. Ciphertext lama dipertahankan apa adanya.
            }
        }
        // Perubahan kunci API harus selesai ditulis sebelum melapor sukses.
        if (keysChanged) return editor.commit()
        editor.apply()
        return true
    }

    fun setKey(engine: Engine, key: String): Boolean =
        updateChecked { it.copy(keys = it.keys + (engine.name to key.trim())) }
    fun setModel(engine: Engine, model: String) = update { it.copy(models = it.models + (engine.name to model.trim())) }

    fun isConfigured(engine: Engine): Boolean {
        retryKeysIfNeeded()
        return when {
        engine == Engine.LOCAL -> modelPath(engine) != null
        engine == Engine.QWEN -> QwenManager.isInstalled(AppCtx.get())
        engine == Engine.ANDROID -> EngineResolver.isAndroidOnDeviceAvailable(AppCtx.get())
        engine == Engine.CUSTOM ->
            id.notula.app.stt.Http.isAllowedBaseUrl(prefs.customBaseUrl) &&
                (prefs.keyOf(engine).isNotBlank() ||
                    id.notula.app.stt.Http.isLoopbackBaseUrl(prefs.customBaseUrl))
        else -> prefs.keyOf(engine).isNotBlank()
        }
    }

    fun modelPath(engine: Engine): String? {
        val ctx = AppCtx.get()
        if (engine == Engine.QWEN) {
            if (!QwenManager.isInstalled(ctx)) return null
            return if (ModelPaths.isSafMode()) "saf://qwen" else QwenManager.dir(ctx).absolutePath
        }
        if (engine != Engine.LOCAL) return null
        // Sama dengan pipeline/CaptureService: corruptModels, rejectedModels,
        // kustom kosong/direktori, dan model terpasang lain ikut dihitung.
        return EngineResolver.localPath(ctx, prefs)
    }
}

/** Konteks aplikasi untuk dipakai di tempat yang tidak punya Context. */
object AppCtx {
    private var app: Context? = null
    fun set(c: Context) { app = c.applicationContext }
    fun get(): Context = requireNotNull(app) { "AppCtx belum diinisialisasi" }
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
        if (file == null || !file.isFile || !file.canRead()) return false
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

    /** Terpasang lengkap di lokasi aktif mana pun (termasuk folder SAF). */
    fun isInstalled(ctx: Context, id: String): Boolean {
        val model = byId(id) ?: return false
        if (ModelPaths.isSafMode()) {
            val len = ModelPaths.safLength(ctx, model.file, model.bytes)
            if (model.bytes > 0) {
                if (len > 0) return len == model.bytes
                // Provider SAF yang melaporkan ukuran 0: percayai hasil adopsi
                // terverifikasi lalu verifikasi isi (SHA-256).
                if (History.prefs.prefs.verifiedModels.contains(id)) {
                    return ModelPaths.safValidDocument(
                        ctx, model.file, model.bytes, model.sha256
                    ) != null
                }
                return false
            }
            if (len <= 0) return false
            return len > 5_000_000
        }
        return isComplete(fileFor(ctx, id), id)
    }

    fun fileFor(ctx: Context, id: String): java.io.File? {
        val model = byId(id) ?: return null
        // Baca dari lokasi lama bila ada DAN berukuran tepat; salinan rusak di
        // lokasi lebih awal tidak boleh menutupi salinan utuh di lokasi lain.
        return ModelPaths.findExact(ctx, model.file, model.bytes)
            ?: ModelPaths.target(ctx, model.file)
    }
}

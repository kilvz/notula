package id.notula.app.core

import id.notula.app.BuildConfig

/**
 * Teks UI berparameter / dinamis yang belum tercakup di UiStrings (sNNN).
 * Mengikuti bahasa tampilan yang sama: Inggris default, Indonesia bila
 * bahasa tampilan yang dipilih (atau bahasa perangkat saat "auto") Indonesia.
 */
object UiText {
    private fun t(en: String, id: String): String = if (UiStrings.isEnglish) en else id

    // ------------------------------------------------------------ engine
    fun engineTitle(e: Engine): String = when (e) {
        Engine.LOCAL -> t("Local · Whisper & Qwen", "Lokal · Whisper & Qwen")
        Engine.QWEN -> "Qwen3-ASR"
        Engine.OPENAI -> "OpenAI"
        Engine.GROQ -> "Groq"
        Engine.GEMINI -> "Google Gemini"
        Engine.ELEVEN -> "ElevenLabs"
        Engine.DEEPGRAM -> "Deepgram"
        Engine.CUSTOM -> t("Own server", "Server sendiri")
        Engine.ANDROID -> "Android on-device"
    }

    fun engineBlurb(e: Engine): String = when (e) {
        Engine.LOCAL -> t(
            "Offline, pick Whisper or Qwen inside the card",
            "Offline, pilih Whisper atau Qwen di dalam kartu"
        )
        Engine.QWEN -> t(
            "experimental · 30+ languages · ±940 MB",
            "eksperimental · 30+ bahasa · ±940 MB"
        )
        Engine.OPENAI -> t("gpt-transcribe · high accuracy", "gpt-transcribe · akurasi tinggi")
        Engine.GROQ -> t(
            "whisper-large-v3-turbo · API provider · free",
            "whisper-large-v3-turbo · provider API · gratis"
        )
        Engine.GEMINI -> t(
            "gemini-3-flash · limited free tier, context aware",
            "gemini-3-flash · gratis terbatas, paham konteks"
        )
        Engine.ELEVEN -> t(
            "scribe_v3 · best accuracy (Nov 2026)",
            "scribe_v3 · akurasi terbaik (Nov 2026)"
        )
        Engine.DEEPGRAM -> "nova-3 · multilingual + diarization"
        Engine.CUSTOM -> t(
            "OpenAI-compatible endpoint (proxy, Ollama, etc.)",
            "Endpoint OpenAI-compatible (proxy, Ollama, dll.)"
        )
        Engine.ANDROID -> t(
            "Instant & free · microphone mode only",
            "Instan & gratis · khusus mode mikrofon"
        )
    }

    fun engineFreeTier(e: Engine): String? = when (e) {
        Engine.GROQ -> t("Free", "Gratis")
        Engine.GEMINI -> t("Limited free", "Gratis terbatas")
        Engine.DEEPGRAM -> t("\$200 credit", "Kredit \$200")
        else -> null
    }

    val androidEngineTitle: String = "Android on-device"

    fun engineConfigTitle(engineTitle: String): String =
        t("$engineTitle — configuration", "$engineTitle — konfigurasi")

    fun engineNeedsKey(engineTitle: String): String = t(
        "$engineTitle needs an API key. Open the engine settings to paste it.",
        "$engineTitle butuh kunci API. Buka pengaturan mesin untuk menempelkannya."
    )

    fun getApiKeyAt(engineTitle: String): String =
        t("Get an API key at $engineTitle", "Dapatkan API key di $engineTitle")

    fun fillApiKeyFirst(engineTitle: String): String =
        t("Fill in the $engineTitle API key first", "Isi API key $engineTitle dulu")

    val qwenExperimentalNote: String get() = t(
        "Experimental engine. ~940 MB model, needs lots of RAM. Download it in the Qwen section below.",
        "Mesin eksperimental. Model ±940 MB, butuh RAM besar. Unduh di bagian Qwen di bawah."
    )

    // ------------------------------------------------------------ local models
    fun localModelNote(id: String): String = when (id) {
        "tiny" -> t("Lightest, basic accuracy", "Paling ringan, akurasi dasar")
        "base-q5" -> t("Saves space, nearly as accurate as Base", "Hemat ruang, hampir seakurat Base")
        "base" -> t("Balanced, standard download", "Seimbang, unduhan standar")
        "small-q5" -> t("High accuracy, saves space", "Akurasi tinggi, hemat ruang")
        "small" -> t("High accuracy, full size", "Akurasi tinggi, ukuran penuh")
        "medium-q5" -> t("More accurate, needs a fast phone", "Lebih akurat, butuh HP kencang")
        "turbo-q5" -> t("Best & compact: large-v3-turbo", "Terbaik & hemat: large-v3-turbo")
        "turbo" -> t("Best uncompressed (large)", "Terbaik tanpa kompresi (besar)")
        else -> ""
    }

    fun tierLabel(score: Int): String = when {
        score >= 75 -> t("High", "Tinggi")
        score >= 55 -> t("Medium", "Menengah")
        score >= 40 -> t("Fair", "Cukup")
        else -> t("Low", "Rendah")
    }

    fun deviceSummary(score: Int, tier: String, model: String): String = t(
        "Performance score $score/100 ($tier) · $model",
        "Skor performa $score/100 ($tier) · $model"
    )

    fun ramSummary(availMb: Long, totalMb: Long): String =
        t("RAM available $availMb MB of $totalMb MB", "RAM tersedia $availMb MB dari $totalMb MB")

    fun ramLimitedChoice(name: String, old: String): String =
        t("Limited RAM — using $name (instead of $old).", "RAM terbatas — memakai $name (bukan $old).")

    fun modelUnavailableUsing(name: String): String =
        t("Chosen model is not available — using $name.", "Model pilihan tidak tersedia — memakai $name.")

    val activeModelNotePrefix: String get() = t("Active model", "Model aktif")

    fun activeModelNote(id: String): String = t(
        "Active model: $id. Change it in the local models section below.",
        "Model aktif: $id. Atur di bagian model lokal di bawah."
    )

    fun activeEngineWhisper(modelTitle: String): String =
        t("Active engine: Whisper $modelTitle", "Mesin aktif: Whisper $modelTitle")

    fun recommendedModel(title: String, mb: Int, tier: String): String =
        t("Recommended: $title ($mb MB) · $tier", "Rekomendasi: $title ($mb MB) · $tier")

    val autoDownloadTitle: String get() = t("Auto-download a model for this phone", "Unduh otomatis model sesuai HP")

    fun modelsFoundSkipDownload(count: Int): String = t(
        if (count == 1) "Found 1 model in the folder — no need to download again."
        else "Found $count models in the folder — no need to download again.",
        "Ditemukan $count model di folder — tidak perlu unduh ulang."
    )

    val folderNoModels: String get() = t(
        "Folder selected. No complete model in it yet.",
        "Folder dipilih. Belum ada model lengkap di dalamnya."
    )

    fun modelsFound(count: Int): String = t(
        if (count == 1) "Found 1 model in the folder." else "Found $count models in the folder.",
        "Ditemukan $count model di folder."
    )

    val noModelsInFolder: String get() = t(
        "No complete model in this folder.",
        "Tidak ada model lengkap di folder ini."
    )

    val storageInternal: String get() = t(
        "Internal app storage — lost if the app is uninstalled",
        "Internal aplikasi — hilang jika aplikasi di-uninstall"
    )

    val storageExternal: String get() = t(
        "SD card: Android/data — kept across updates, lost on uninstall",
        "Kartu SD: Android/data — tetap saat update, hilang saat uninstall"
    )

    fun storageSafFolder(name: String): String = t(
        "Chosen folder: $name — kept when you uninstall the app",
        "Folder pilihan: $name — tetap ada saat uninstall"
    )

    val storageExternalRowSubtitle: String get() = t(
        "In this app's Android/data — visible from a PC, kept across updates (lost on uninstall).",
        "Di Android/data aplikasi ini — terlihat dari PC, tetap ada saat update (hilang bila di-uninstall)."
    )

    val storageSafRowTitle: String get() = t("Custom folder on storage", "Folder pilihan di SDcard")

    fun folderSelected(name: String): String = t("Selected folder: $name", "Folder terpilih: $name")

    val storageSafRowSubtitle: String get() = t(
        "Pick your own folder (e.g. Notula) through the system picker.",
        "Pilih folder sendiri (mis. Notula) lewat pemilih sistem."
    )

    val safAccessLost: String get() = t(
        "Folder permission was lost (e.g. after uninstall). Pick the folder again above — " +
            "existing models will be detected right away, no need to download again.",
        "Izin folder hilang (mis. setelah uninstall). Pilih ulang folder di atas — " +
            "model yang sudah ada akan langsung terdeteksi, tanpa unduh ulang."
    )

    val safStagingNote: String get() = t(
        "When downloading and using models from the chosen folder, the app prepares a temporary " +
            "copy in internal storage so the engine can read them. Models already downloaded " +
            "stay readable from their previous location (including the models/ subfolder).",
        "Saat mengunduh dan memakai model dari folder pilihan, aplikasi menyiapkan salinan " +
            "sementara di internal agar mesin dapat membacanya. Model yang sudah terunduh " +
            "tetap terbaca dari lokasi sebelumnya (termasuk di subfolder models/)."
    )

    fun partialDownload(mb: Long): String =
        t("Interrupted: $mb MB — can be resumed", "Terputus: $mb MB — bisa dilanjutkan")

    val qwenModelNote: String get() = t(
        "941 MB · more accurate, needs arm64 & RAM ≥ 5.5 GB",
        "941 MB · lebih akurat, butuh arm64 & RAM ≥ 5.5 GB"
    )

    fun qwenProgress(mb: Long, totalMb: Long, incomplete: Boolean): String {
        val base = t("$mb / $totalMb MB downloaded", "$mb / $totalMb MB terunduh")
        return if (incomplete) base + t(" — incomplete, press Resume", " — belum lengkap, tekan Lanjutkan") else base
    }

    fun activeFile(name: String): String = t("Active: $name", "Aktif: $name")
    val customModelTitle: String get() = t("Custom model", "Model kustom")
    val customFileMissing: String get() = t("File not found", "Berkas tidak ditemukan")
    val importingCustomModel: String get() = t("Importing custom model…", "Mengimpor model kustom…")
    val deleteProfileFailed: String get() = t("Failed to delete profile", "Gagal menghapus profil")

    fun downloadingModel(pct: Int): String = t("Downloading model… $pct%", "Mengunduh model… $pct%")

    fun profilesReady(count: Int): String = t(
        if (count == 1) "1 profile · model ready" else "$count profiles · model ready",
        "$count profil · model siap"
    )

    // ------------------------------------------------------------ wizard
    val audioLangNote: String get() = t(
        "Picking manually is more accurate for short words (e.g. “tolong”). “Automatic” lets the model guess.",
        "Pemilihan manual lebih akurat untuk kata pendek (mis. “tolong”). “Otomatis” membiarkan model menebak sendiri."
    )

    val translationEngineGoogle: String get() = t("Google (online)", "Google (online)")
    val translationEngineLocal: String get() = t("Local model (ML Kit)", "Model lokal (ML Kit)")
    val translationEngineNote: String get() = t(
        "Google (online) sends transcript text (not audio) to Google Translate, then falls back to ML Kit if unavailable. Local model (ML Kit) runs fully on-device after a one-time model download. If Always translate is off, only non-Latin script (Chinese, Arabic, etc.) is converted to Latin letters.",
        "Google (online) mengirim teks transkrip (bukan audio) ke Google Translate, lalu fallback ke ML Kit bila gagal. Model lokal (ML Kit) berjalan sepenuhnya on-device setelah unduh model sekali. Jika Selalu terjemahkan mati, hanya aksara non-Latin (Cina, Arab, dll.) yang diubah ke huruf Latin."
    )
    val modelNameInvalid: String get() = t(
        "Invalid model name — check Settings.", "Nama model tidak valid — periksa Pengaturan."
    )
    fun geminiBlocked(reason: String): String = t(
        "Gemini blocked the request ($reason).", "Gemini memblokir permintaan ($reason)."
    )
    val translationUnavailable: String get() = t(
        "Translation unavailable — showing the original text.",
        "Terjemahan tidak tersedia — menampilkan teks asli."
    )

    val autoAudioWarning: String get() = t(
        "Audio language is still Automatic — the model can misdetect short words. Force the audio language to match the output language:",
        "Bahasa audio masih Otomatis — model bisa salah deteksi pada kata pendek. Paksa bahasa audio sesuai bahasa output:"
    )

    val engineRecommendation: String get() = t(
        "Recommendation: start with Local (full privacy, one-time download). API engines need their own API key in the next step.",
        "Rekomendasi: mulai dengan Lokal (privasi penuh, sekali unduh). Mesin API butuh kunci API sendiri di langkah berikutnya."
    )

    val androidEngineNote: String get() = t(
        "Built-in Android engine: instant and free, no downloads. Uses the device's on-device speech recognizer (Android 12+ with offline recognition available); Microphone mode only. Audio never goes to a cloud recognizer.",
        "Mesin bawaan Android: instan dan gratis, tanpa unduhan. Memakai pengenal suara on-device perangkat (Android 12+ dengan pengenalan offline tersedia); hanya mode Mikrofon. Audio tidak pernah dikirim ke pengenal cloud."
    )

    val apiKeyStorageNote: String get() = t(
        "The key is stored only on your phone and sent only to the API provider. You can leave it empty now and fill it later in the Settings tab.",
        "Kunci disimpan hanya di HP kamu dan hanya dikirim ke penyedia API. Boleh dikosongkan dulu dan diisi nanti di tab Atur."
    )

    val customUrlPlaceholder: String get() = t("https://your-server/v1", "https://server-kamu/v1")

    val filterAppsSubtitle: String get() = t(
        "Only transcribe audio from the selected apps",
        "Hanya transkripsikan audio dari aplikasi yang dipilih"
    )

    val noAppsSelected: String get() = t(
        "No apps selected yet — all apps are transcribed.",
        "Belum ada aplikasi dipilih — semua aplikasi ditranskripsikan."
    )

    fun appsSelected(count: Int, period: Boolean = true): String {
        val suffix = if (period) "." else ""
        return t(
            if (count == 1) "1 app selected$suffix" else "$count apps selected$suffix",
            "$count aplikasi dipilih$suffix"
        )
    }

    val appDetectOn: String get() = t("App detection is on.", "Deteksi aplikasi aktif.")

    val appDetectNeedsUsage: String get() = t(
        "App detection needs Usage Access — optional, you can grant it later.",
        "Deteksi aplikasi butuh Akses Penggunaan (Usage Access) — opsional, bisa diberikan nanti."
    )

    val appDetectNeedsA11y: String get() = t(
        "App detection needs Usage Access — optional, you can grant it later.",
        "Deteksi aplikasi butuh Akses Penggunaan (Usage Access) — opsional, bisa diberikan nanti."
    )

    val microphone: String get() = t("Microphone", "Mikrofon")

    val overlayOptionalNote: String get() = t(
        "Overlay is only needed if you want captions floating over other apps. All permissions can be changed anytime in the Settings tab.",
        "Overlay hanya perlu bila kamu ingin caption mengambang di atas aplikasi lain. Semua izin bisa diubah kapan saja di tab Atur."
    )

    val soundDetectNote: String get() = t(
        "Runs on device (YAMNet): rain, bangs, claps are marked as non-speech sounds.",
        "Berjalan di perangkat (YAMNet): hujan, benturan, tepuk tangan ditandai sebagai bunyi non-ucapan."
    )

    val filterAppsLabel: String get() = t("App filter", "Filter aplikasi")

    val on: String get() = t("On", "Aktif")
    val off: String get() = t("Off", "Nonaktif")

    val onAllApps: String get() = t("On (all apps)", "Aktif (semua aplikasi)")
    fun onApps(count: Int): String = t(
        if (count == 1) "On (1 app)" else "On ($count apps)",
        "Aktif ($count aplikasi)"
    )

    fun stepOf(index: Int, total: Int): String = t("Step $index of $total", "Langkah $index dari $total")

    fun apiKeyMissing(engineTitle: String): String = t(
        "$engineTitle API key is not filled in — you'll be sent to Settings if you try to record.",
        "API key $engineTitle belum diisi — kamu akan diarahkan ke Pengaturan bila mencoba merekam."
    )

    // ------------------------------------------------------------ settings
    val translationEngineNoteLong: String get() = t(
        "Google (online) sends transcript text—not audio—to Google Translate, then falls back to ML Kit if unavailable. " +
            "Local model (ML Kit) runs fully on-device after a one-time model download over an unmetered network (such as Wi-Fi). " +
            "If Always translate is off, only non-Latin script (Chinese, Arabic, etc.) is converted to Latin letters. " +
            "If you pick the Gemini cloud engine, Gemini translates inside that same cloud request instead.",
        "Google (online) mengirim teks transkrip—bukan audio—ke Google Translate, lalu fallback ke ML Kit bila gagal. " +
            "Model lokal (ML Kit) berjalan sepenuhnya on-device setelah unduh model sekali lewat jaringan unmetered/tak terbatas (seperti Wi-Fi). " +
            "Jika Selalu terjemahkan mati, hanya aksara non-Latin (Cina, Arab, dll.) yang diubah ke huruf Latin. " +
            "Jika memilih mesin cloud Gemini, Gemini menerjemahkan di dalam permintaan cloud yang sama."
    )

    val appAudioLimitNote: String get() = t(
        "Android only allows recording media audio (video, music, voice notes) and apps may refuse. Voice calls & DRM audio are usually locked — for calls, use Microphone + speaker mode.",
        "Android hanya mengizinkan rekaman audio media (video, musik, voice note) dan aplikasi bisa menolaknya. " +
            "Panggilan suara & audio ber-DRM umumnya terkunci — untuk panggilan, pakai mode Mikrofon + speaker."
    )

    val soundEventsSubtitle: String get() = t(
        "Show non-speech sounds (rain, bangs, claps) as small text with their timing.",
        "Tampilkan bunyi non-ucapan (hujan, benturan, tepuk tangan) sebagai teks kecil sesuai waktunya."
    )

    val speakerSectionSubtitle: String get() = t(
        "Recognize male/female voices, tell unknown speakers apart, and save voice names (you, friends, meeting mates).",
        "Kenali pria/wanita, bedakan pembicara tak dikenal, dan simpan nama suara (kamu, teman, rekan rapat)."
    )

    val diarizeThresholdHint: String get() = t(
        "Lower it if one person is split into several labels; raise it if different people get merged.",
        "Turunkan kalau satu orang terpecah jadi beberapa label; naikkan kalau orang berbeda malah tergabung."
    )

    val speakerProfileNote: String get() = t(
        "When you rename a speaker in the transcript, that line's voice sample is saved as a profile so it's recognized next time. Embeddings stay on your phone.",
        "Saat kamu mengganti nama pembicara di transkrip, sampel suara baris itu " +
            "disimpan sebagai profil agar dikenali lain kali. Embedding tetap di HP."
    )

    val overlayPermissionNote: String get() = t(
        "Needs the \"display over other apps\" permission.",
        "Butuh izin \"tampil di atas aplikasi lain\"."
    )

    val diagEmptyNote: String get() = t(
        "No records yet. If the app closes by itself, open this screen again and copy the report.",
        "Belum ada catatan. Kalau aplikasi tiba-tiba tertutup, buka layar ini lagi lalu salin laporannya."
    )

    val aboutText: String get() = t(
        "Notula turns speech into text live, including floating captions over movies or videos. " +
            "Choose a local engine (Whisper/Qwen, offline), built-in Android, or a cloud API " +
            "(Groq, Gemini, OpenAI, ElevenLabs, Deepgram, your own server) with your own API key " +
            "for the best accuracy in 99 languages. Includes non-speech sound detection, " +
            "speaker recognition, and a first-run setup wizard — no account, no ads.",
        "Notula mengubah suara menjadi teks secara langsung, termasuk caption mengambang di atas " +
            "film atau video. Pilih mesin lokal (Whisper/Qwen, offline), Android bawaan, atau API cloud " +
            "(Groq, Gemini, OpenAI, ElevenLabs, Deepgram, server sendiri) dengan kunci API milikmu " +
            "untuk akurasi terbaik di 99 bahasa. Termasuk deteksi bunyi non-ucapan, " +
            "pengenalan pembicara, dan wizard pengaturan awal — tanpa akun, tanpa iklan."
    )

    val aboutTextPlay: String get() = t(
        "Notula turns speech into text live, including floating captions over movies or videos. " +
            "Choose a local engine that runs offline on your phone, built-in Android, or a cloud API " +
            "(Groq, Gemini, OpenAI, ElevenLabs, Deepgram, your own server) with your own API key " +
            "for the best accuracy in many languages. Includes non-speech sound detection, " +
            "speaker recognition, and a first-run setup wizard — no account, no ads.",
        "Notula mengubah suara menjadi teks secara langsung, termasuk caption mengambang di atas " +
            "film atau video. Pilih mesin lokal yang berjalan offline di HP, Android bawaan, atau API cloud " +
            "(Groq, Gemini, OpenAI, ElevenLabs, Deepgram, server sendiri) dengan kunci API milikmu " +
            "untuk akurasi terbaik di banyak bahasa. Termasuk deteksi bunyi non-ucapan, " +
            "pengenalan pembicara, dan wizard pengaturan awal — tanpa akun, tanpa iklan."
    )

    val androidLimits: String get() = t(
        "Android system limits:\n• Other apps' audio needs Android 10+ and screen capture permission.\n" +
            "• Apps may refuse to share their audio (WhatsApp voice notes, DRM audio).\n" +
            "• Voice calls cannot be recorded directly; use Mic + speaker mode.\n" +
            "• Local transcription stays on your phone. API mode sends audio chunks to your chosen provider.",
        "Batasan sistem Android:\n• Audio aplikasi lain butuh Android 10+ dan izin tangkapan layar.\n" +
            "• Aplikasi boleh menolak dibagikan audionya (WhatsApp voice note, audio DRM).\n" +
            "• Panggilan suara tidak bisa direkam langsung; gunakan mode Mic + speaker.\n" +
            "• Transkripsi lokal tetap di HP. Mode API mengirim potongan audio ke penyedia pilihanmu."
    )

    val starGithubNote: String get() = if (BuildConfig.PLAY) "" else t(
        "If Notula helps you, star it on GitHub: github.com/kilvz/notula",
        "Jika Notula membantu Anda, beri bintang di GitHub: github.com/kilvz/notula"
    )

    val reportIssueLink: String get() = if (BuildConfig.PLAY) "" else t(
        "Report a bug / request a feature: github.com/kilvz/notula/issues",
        "Lapor bug / minta fitur: github.com/kilvz/notula/issues"
    )

    // ------------------------------------------------------------ live screen / app
    val openSettings: String get() = t("Open settings", "Buka pengaturan")

    fun linesSaved(count: Int): String = t(
        if (count == 1) "1 transcript line saved to History."
        else "$count transcript lines saved to History.",
        "$count baris transkrip tersimpan di Riwayat."
    )

    val loadingApps: String get() = t("Loading apps…", "Memuat aplikasi…")
    val noAppsFound: String get() = t("No apps found.", "Tidak ada aplikasi ditemukan.")

    fun samplesCount(count: Int): String = t(
        if (count == 1) "1 sample" else "$count samples",
        "$count sampel"
    )

    fun overlayLines(count: Int): String = t(
        if (count == 1) "1 line" else "$count lines",
        "$count baris"
    )

    fun sessionCount(count: Int): String = t(
        if (count == 1) "1 session" else "$count sessions",
        "$count sesi"
    )

    fun lineCount(count: Int): String = t(
        if (count == 1) "1 line" else "$count lines",
        "$count baris"
    )

    val stopTranscriptionToRecord: String get() = t(
        "Stop the current transcription before recording.",
        "Hentikan transkripsi yang sedang berjalan sebelum merekam."
    )
    val stopTranscriptionToDeleteHistory: String get() = t(
        "Stop transcription first to delete history.",
        "Hentikan transkripsi dulu untuk menghapus riwayat."
    )
    val permissionOpenSettings: String get() = t(
        "Permission is disabled — enable it in App Settings.",
        "Izin dimatikan — aktifkan di Pengaturan aplikasi."
    )

    val appListEmptyNote: String get() = t(
        "The list is empty, so all apps are transcribed. Pick specific apps to limit it.",
        "Daftar masih kosong, jadi semua aplikasi ikut ditranskrip. Pilih aplikasi tertentu kalau mau dibatasi."
    )

    fun transcribingFile(done: Int, total: Int): String = t(
        "Transcribing file… $done/$total · tap the circle to cancel",
        "Mentranskripsi file… $done/$total · ketuk lingkaran untuk batal"
    )

    fun updateAvailable(version: String): String =
        if (BuildConfig.PLAY) "" else t(
            "Version $version is available — open Settings > About",
            "Versi $version tersedia — buka Atur > Tentang"
        )

    private fun detailOrUnknown(msg: String?): String =
        msg?.trim()?.takeIf { it.isNotBlank() }
            ?: if (UiStrings.isEnglish) "unknown error" else "kesalahan tidak diketahui"

    fun cannotOpenCapturePermission(msg: String?): String {
        val d = detailOrUnknown(msg)
        return t("Can't open screen capture permission: $d", "Tidak bisa membuka izin tangkapan audio: $d")
    }

    fun cannotOpenOverlayPermission(msg: String?): String {
        val d = detailOrUnknown(msg)
        return t("Can't open overlay permission: $d", "Tidak bisa membuka izin overlay: $d")
    }

    val overlayInstructions: String get() = t(
        "Drag the round bubble to move the overlay; tap it to show/hide the caption panel, " +
            "or long-press it to start/stop recording. Drag the bottom-right grip of the panel " +
            "to resize (double-tap the grip to reset). The A− / A+ / Aa buttons on the overlay " +
            "adjust the text size and switch fonts.",
        "Geser gelembung bulat untuk memindahkan overlay; ketuk untuk menampilkan/menyembunyikan " +
            "panel caption, atau tahan lama untuk mulai/berhenti merekam. Tarik grip kanan-bawah " +
            "panel untuk mengubah ukuran (ketuk dua kali grip untuk reset). Tombol A− / A+ / Aa " +
            "di overlay mengatur besar huruf dan mengganti font."
    )

    fun lowRamForEnroll(mb: Long): String = t(
        "Only $mb MB of RAM free. Close other apps first so the process isn't killed.",
        "RAM bebas hanya $mb MB. Tutup aplikasi lain dulu agar proses tidak terhenti."
    )

    fun transcriptSubject(stamp: String): String =
        t("Notula transcript · $stamp", "Transkrip Notula · $stamp")

    // ------------------------------------------------------------ overlay
    val overlayFailed: String get() = t("Failed — open Notula", "Gagal — buka Notula")
    val overlayTapRec: String get() = t("Tap REC to start.", "Ketuk REC untuk mulai.")
    val overlayOpenForAudioPermission: String get() =
        t("Open Notula to grant app-audio permission", "Buka Notula untuk memberi izin audio aplikasi")
    val micPermissionMissing: String get() =
        t("Microphone permission not granted", "Izin mikrofon belum diberikan")

    // ------------------------------------------------------------ session status
    val readyToRecord: String get() = t("Ready to record", "Siap merekam")

    // ------------------------------------------------------------ errors / status
    val localModelNotDownloaded: String get() = t("Local model not downloaded yet", "Model lokal belum diunduh")
    val qwenModelNotDownloaded: String get() = t("Qwen model not downloaded yet", "Model Qwen belum diunduh")

    fun engineNotAvailableLocal(fromTitle: String): String =
        t("$fromTitle is not available — switching to local Whisper.", "$fromTitle tidak tersedia — beralih ke Whisper lokal.")

    fun engineNotAvailableAndroid(fromTitle: String): String =
        t("$fromTitle is not available — using Android speech recognition.", "$fromTitle tidak tersedia — memakai pengenalan suara Android.")

    val noEngineReady: String get() = t(
        "No engine is ready. Connect to the internet or download a local model.",
        "Tidak ada mesin yang siap. Sambungkan internet atau unduh model lokal."
    )

    val appAudioNeedsOnlineOrModel: String get() = t(
        "App audio needs internet or a local model. Download a model in Settings.",
        "Audio aplikasi butuh internet atau model lokal. Unduh model di Pengaturan."
    )

    fun failStartBackground(msg: String?): String {
        val d = detailOrUnknown(msg)
        return t("Can't start background service: $d", "Tidak bisa memulai layanan latar: $d")
    }

    val micPermissionRevoked: String get() = t(
        "Microphone permission was revoked. Open Notula to grant it again.",
        "Izin mikrofon dicabut. Buka Notula untuk memberikannya kembali."
    )

    fun lowRamStop(mb: Long): String =
        t("Low RAM ($mb MB). Session stopped to avoid a crash.", "RAM menipis ($mb MB). Sesi dihentikan agar tidak crash.")

    val appAudioNeedsAndroid10: String get() = t(
        "App audio capture needs Android 10+. Use Microphone mode.",
        "Tangkapan audio aplikasi butuh Android 10+. Gunakan mode Mikrofon."
    )

    val appAudioNeedsAndroid10Short: String get() =
        t("App audio needs Android 10+", "Audio aplikasi butuh Android 10+")

    val appAudioPermissionMissing: String get() =
        t("Screen capture permission not granted", "Izin audio aplikasi belum diberikan")

    val appAudioStartFailed: String get() =
        t("Could not start app audio capture", "Gagal memulai tangkapan audio aplikasi")

    val appAudioStoppedBySystem: String get() =
        t("App audio capture was stopped by the system", "Tangkapan audio dihentikan sistem")

    val androidEngineMicOnly: String get() = t(
        "The Android engine only works with the microphone. Pick Whisper/API for app audio.",
        "Engine Android hanya untuk mikrofon. Pilih Whisper/API untuk suara aplikasi."
    )

    val listeningMic: String get() = t("Listening via mic…", "Mendengarkan lewat mic…")

    fun noLocalModel(summary: String): String = t(
        "No usable local model ($summary). Close other apps or use a smaller model (Base Q5/Tiny).",
        "Tidak ada model lokal yang bisa dipakai ($summary). Tutup aplikasi lain atau pakai model yang lebih kecil (Base Q5/Tiny)."
    )

    val modelIncomplete: String get() = t(
        "Model file is incomplete. Re-download the local model in Settings.",
        "Berkas model tidak lengkap. Unduh ulang model lokal di Pengaturan."
    )

    fun qwenLowRam(availMb: Long): String = t(
        "Not enough RAM for Qwen (free $availMb MB) and no Whisper model fits. Close other apps.",
        "RAM tidak cukup untuk Qwen (bebas $availMb MB) dan tidak ada model Whisper yang muat. Tutup aplikasi lain."
    )

    fun qwenFallbackWhisper(name: String): String =
        t("Not enough RAM for Qwen — using Whisper $name.", "RAM tidak cukup untuk Qwen — memakai Whisper $name.")

    val speakerModelHint: String get() = t(
        "Speaker detection is on. Download the voice recognition model in Settings so speaker names can be recognized.",
        "Penanda pria/wanita aktif. Unduh model pengenal suara di Pengaturan agar nama pembicara bisa dikenali."
    )

    val lowRamStopped: String get() = t(
        "Low RAM — recording stopped so the phone doesn't hang.",
        "RAM menipis — perekaman dihentikan agar HP tidak hang."
    )

    fun transcribing(seconds: String): String = t("Transcribing ${seconds}s…", "Mentranskripsi ${seconds}s…")

    val modelTooBig: String get() = t(
        "Model is too big for RAM. Pick a smaller local model.",
        "Model terlalu besar untuk RAM. Pilih model lokal yang lebih kecil."
    )

    val transcriptionFailed: String get() = t("Transcription failed", "Transkripsi gagal")

    val micOpenFailed: String get() = t(
        "Microphone can't be opened (in use by another app?)",
        "Mic tidak bisa dibuka (dipakai aplikasi lain?)"
    )

    val micFailed: String get() = t("Microphone failed", "Mic gagal")

    val appAudioOpenFailed: String get() = t(
        "App audio can't be captured. Make sure the permission is granted and the source app allows recording.",
        "Audio aplikasi tidak bisa ditangkap. Pastikan izin diberikan dan aplikasi sumber mengizinkan rekaman."
    )

    val appAudioSourceLabel: String get() = t("App audio", "Suara aplikasi")

    val appAudioCaptureFailed: String get() = t("App audio capture failed", "Audio aplikasi gagal ditangkap")
    val sessionFinished: String get() = t("Finished", "Selesai")

    fun recordStartFailed(msg: String?): String {
        val d = detailOrUnknown(msg)
        return t("Could not start recording: $d", "Gagal mulai merekam: $d")
    }

    val processingSegment: String get() = t("Processing segment…", "Memproses segmen…")
    val processing: String get() = t("Processing…", "Memproses…")

    val androidSttUnavailable: String get() = t(
        "Android speech recognizer is not available on this device",
        "Pengenal suara Android tidak tersedia di perangkat ini"
    )

    val micDenied: String get() = t("Microphone permission denied", "Izin mikrofon ditolak")
    val recognizerLost: String get() = t(
        "Speech recognizer disconnected, reconnecting…",
        "Pengenal suara terputus, menyambung ulang…"
    )
    val networkProblem: String get() = t("Network problem, trying again…", "Jaringan bermasalah, mencoba lagi…")
    val busyWaiting: String get() = t("Engine is busy, waiting…", "Mesin sibuk, menunggu…")
    val modelTaskBusy: String get() = t(
        "Wait for the current model task to finish first.",
        "Tunggu tugas model yang sedang berjalan selesai dulu."
    )
    val modelReleasing: String get() = t(
        "Previous model is still being released — try again in a moment.",
        "Model sebelumnya masih dibersihkan — coba lagi sebentar."
    )
    val waitPreviousModel: String get() = t(
        "Finishing the previous session before starting…",
        "Menyelesaikan sesi sebelumnya sebelum mulai…"
    )
    val micInterrupted: String get() = t(
        "Microphone interrupted (for example by a phone call) — recording stopped.",
        "Mikrofon terganggu (misalnya panggilan telepon) — rekaman dihentikan."
    )
    val storageAccessNeeded: String get() = t(
        "Allow All files access so models in /sdcard/Notula/models can be read.",
        "Izinkan Akses semua file agar model di /sdcard/Notula/models bisa dibaca."
    )
    val langUnsupportedFallback: String get() = t(
        "Language not supported by the device, using the device language…",
        "Bahasa tidak didukung perangkat, memakai bahasa perangkat…"
    )
    val langUnsupported: String get() = t("Language not supported by the device", "Bahasa tidak didukung perangkat")
    fun languageModelDownloading(lang: String): String = t(
        "Downloading offline language model for $lang…",
        "Mengunduh model bahasa offline untuk $lang…"
    )
    fun languageModelProgress(lang: String, percent: Int): String = t(
        "Downloading offline language model for $lang… $percent%",
        "Mengunduh model bahasa offline untuk $lang… $percent%"
    )
    fun languageModelScheduled(lang: String): String = t(
        "Offline language model download for $lang is scheduled. Try again after it finishes.",
        "Unduhan model bahasa offline untuk $lang dijadwalkan. Coba lagi setelah selesai."
    )
    fun languageModelUnavailable(lang: String): String = t(
        "Offline language model for $lang could not be downloaded. Check Android speech settings or choose another engine.",
        "Model bahasa offline untuk $lang gagal diunduh. Periksa pengaturan pengenalan suara Android atau pilih mesin lain."
    )
    fun languageUnsupportedFor(lang: String): String = t(
        "$lang is not supported by on-device Android speech on this device. Install the offline language pack or choose another engine.",
        "$lang tidak didukung pengenalan suara Android on-device di perangkat ini. Pasang paket bahasa offline atau pilih mesin lain."
    )
    fun recognizeFailed(code: Int): String = t("Recognition failed (code $code)", "Gagal mengenali (kode $code)")
    val ramNeededStop: String get() = t(
        "The system needs RAM. Session stopped safely.",
        "Sistem membutuhkan RAM. Sesi dihentikan dengan aman."
    )

    val notifListeningTitle: String get() = t("Notula is listening", "Notula sedang mendengarkan")
    val notifListeningText: String get() = t("Tap to open the transcript", "Ketuk untuk membuka transkrip")

    // ------------------------------------------------------------ downloads
    val downloadDone: String get() = t("Done. Model ready to use.", "Selesai. Model siap dipakai.")
    val downloadFailedTap: String get() = t("Download failed. Tap to try again.", "Unduhan gagal. Ketuk untuk mencoba lagi.")
    val downloadNotifTitle: String get() = t("Model download", "Unduhan model")
    val downloadingModelTitle: String get() = t("Downloading model…", "Mengunduh model…")
    val cancel: String get() = t("Cancel", "Batal")
    val downloadChannelDesc: String get() = t(
        "Whisper/Qwen model download progress",
        "Progres unduhan model Whisper/Qwen"
    )

    // ------------------------------------------------------------ files / models
    val noAudioInFile: String get() = t("No audio in this file", "File ini tidak berisi audio")
    val unknownAudioFormat: String get() = t("Unknown audio format", "Format audio tidak dikenal")
    val audioFileUnsupported: String get() = t(
        "Unsupported audio file source", "Sumber berkas audio tidak didukung"
    )
    val noSpeechInFile: String get() = t("No speech detected in this file", "Tidak ada suara yang terdeteksi di file ini")
    val cancelledByUser: String get() = t("Cancelled by user", "Dibatalkan oleh pengguna")
    fun transcribingPart(index: Int, total: Int): String =
        t("Transcribing ${index}/${total}…", "Mentranskripsi ${index}/${total}…")
    fun fileDone(lines: Int): String = t(
        if (lines == 1) "Done · 1 line" else "Done · $lines lines",
        "Selesai · $lines baris"
    )
    fun fileDonePartial(lines: Int, failed: Int): String {
        val lineText = if (lines == 1) "1 line" else "$lines lines"
        val failText = if (failed == 1) "1 segment failed" else "$failed segments failed"
        return t(
            "Partially done · $lineText · $failText",
            "Selesai sebagian · $lines baris · $failed segmen gagal"
        )
    }

    val notEnoughStorage: String get() = t("Not enough storage.", "Penyimpanan tidak cukup.")
    fun stagingSpaceShort(needMb: Long): String = t(
        "Not enough free internal storage to verify this model from shared storage (need $needMb MB). Free up space or move the model to internal storage.",
        "Ruang internal tidak cukup untuk memverifikasi model dari penyimpanan bersama (butuh $needMb MB). Kosongkan ruang atau pindahkan model ke penyimpanan internal."
    )
    fun notEnoughStorageMb(needMb: Long): String =
        t("Not enough storage (need $needMb MB).", "Penyimpanan tidak cukup (butuh $needMb MB).")
    fun httpDownloadFailed(code: Int): String =
        t("Download failed (HTTP $code)", "Unduhan gagal (HTTP $code)")
    val emptyResponse: String get() = t("Empty response", "Respons kosong")
    val audioTooLong: String get() = t(
        "Audio is too long (max 1 hour)", "Audio terlalu panjang (maks 1 jam)"
    )
    val audioDecodeTooSlow: String get() = t(
        "Audio decoding took too long", "Decode audio terlalu lama"
    )
    val audioTooShort: String get() = t("Audio is too short", "Audio terlalu pendek")
    val apiKeyInvalidChars: String get() = t(
        "API key contains invalid characters (spaces/control). Paste it again.",
        "API key berisi karakter tidak valid (spasi/kontrol). Tempel ulang."
    )
    val cloudBadResponse: String get() = t(
        "The provider returned an unexpected response.", "Penyedia mengembalikan respons tak terduga."
    )
    val androidUnavailableTitle: String get() = t(
        "Android speech recognition unavailable", "Pengenalan suara Android tidak tersedia"
    )
    val androidUnavailable: String get() = t(
        "An on-device (offline) Android speech recognizer is not available on this device. Choose another engine.",
        "Pengenal suara Android on-device (offline) tidak tersedia di perangkat ini. Pilih mesin lain."
    )
    val usageAccessRequiredForFilter: String get() = t(
        "Usage Access is required for app audio filtering. Grant it in Settings or turn off filtering.",
        "Akses penggunaan dibutuhkan untuk filter suara aplikasi. Berikan di Pengaturan atau matikan filter."
    )
    fun recordReadFailed(code: Int): String = t(
        "Audio input error ($code).", "Kesalahan input audio ($code)."
    )
    val historySaveFailed: String get() = t(
        "Could not save history. Free up storage and try again.",
        "Gagal menyimpan riwayat. Kosongkan ruang penyimpanan lalu coba lagi."
    )
    val historyDeleteFailed: String get() = t(
        "Could not delete history. Try again.",
        "Gagal menghapus riwayat. Coba lagi."
    )
    val cloudResponseTooLarge: String get() = t(
        "The server response is too large.",
        "Respons server terlalu besar."
    )
    val downloadBusy: String get() = t(
        "Another download is already in progress.",
        "Unduhan lain sedang berjalan."
    )
    val customUrlInvalidTitle: String get() = t(
        "Custom server URL is invalid", "URL server kustom tidak valid"
    )
    val customUrlInvalid: String get() = t(
        "Enter a valid HTTPS Base URL (HTTP only for localhost/127.0.0.1/::1) in Settings.",
        "Isi Base URL HTTPS yang valid (HTTP hanya untuk localhost/127.0.0.1/::1) di Pengaturan."
    )
    val apiKeyShow: String get() = t("Show", "Tampilkan")
    val apiKeyHide: String get() = t("Hide", "Sembunyikan")
    val modelFileIncomplete: String get() = t("Model file is incomplete", "Berkas model tidak lengkap")
    val checksumMismatch: String get() = t(
        "Checksum mismatch — file is corrupt, download again.",
        "Checksum tidak cocok — berkas rusak, unduh ulang."
    )
    val copyToFolderFailed: String get() = t(
        "Could not copy the model to the chosen folder. Check the folder permission again.",
        "Gagal menyalin model ke folder pilihan. Periksa kembali izin foldernya."
    )
    val downloadFailed: String get() = t("Download failed", "Unduhan gagal")
    val noModelsInstalled: String get() = t("No models installed yet.", "Belum ada model terpasang.")
    fun modelsVerified(ok: Int): String = t(
        if (ok == 1) "1 model verified (SHA-256 matches)."
        else "$ok models verified (SHA-256 matches).",
        "$ok model terverifikasi (SHA-256 cocok)."
    )
    fun modelsSomeBad(ok: Int, bad: Int): String = t(
        if (ok == 1) "1 model OK, $bad corrupt. Re-download the corrupt ones."
        else "$ok models OK, $bad corrupt. Re-download the corrupt ones.",
        "$ok model OK, $bad rusak. Unduh ulang model yang rusak."
    )
    fun modelsSomeIo(ok: Int, bad: Int, ioErr: Int): String {
        val partsEn = ArrayList<String>()
        val partsId = ArrayList<String>()
        partsEn += if (ok == 1) "1 model OK" else "$ok models OK"
        partsId += "$ok model OK"
        if (bad > 0) {
            partsEn += "$bad corrupt"
            partsId += "$bad rusak"
        }
        partsEn += "$ioErr could not be read (I/O error)"
        partsId += "$ioErr tidak bisa dibaca (kesalahan I/O)"
        return t(
            partsEn.joinToString(", ") + ". Re-download corrupt models or check storage.",
            partsId.joinToString(", ") + ". Unduh ulang model rusak atau periksa penyimpanan."
        )
    }

    fun qwenCopyFailed(path: String): String = t(
        "Could not copy $path to the chosen folder. Check the folder permission again.",
        "Gagal menyalin $path ke folder pilihan. Periksa kembali izin foldernya."
    )
    fun storageShort(needMb: Long, freeMb: Long): String =
        t("Not enough storage: need $needMb MB, $freeMb MB free.", "Penyimpanan tidak cukup: butuh $needMb MB, tersedia $freeMb MB.")
    fun qwenDownloadFailed(path: String, code: Int): String =
        t("Download of $path failed (HTTP $code)", "Unduhan $path gagal (HTTP $code)")
    fun emptyResponseFor(path: String): String = t("Empty response for $path", "Respons kosong untuk $path")
    fun fileIncompleteFor(path: String): String = t("File $path is incomplete", "Berkas $path tidak lengkap")
    fun checksumMismatchFor(path: String): String =
        t("Checksum for $path doesn't match — download again.", "Checksum $path tidak cocok — unduh ulang.")
    val qwenDownloadFailedShort: String get() = t("Qwen download failed", "Unduhan Qwen gagal")

    fun downloadIncomplete(part: Long, expected: Long): String = t(
        "Incomplete download ($part of $expected bytes). Try again.",
        "Unduhan tidak lengkap ($part dari $expected byte). Coba lagi."
    )
    val speakerChecksumMismatch: String get() = t(
        "Model checksum mismatch — download is corrupt. Try again.",
        "Checksum model tidak cocok — unduhan rusak. Coba lagi."
    )
    val saveModelFailed: String get() = t("Could not save the model", "Gagal menyimpan model")
    val speakerDownloadFailed: String get() = t("Could not download the model", "Gagal mengunduh model")

    val whisperLoadFailed: String get() = t(
        "Whisper model failed to load. Download the model again.",
        "Model Whisper gagal dimuat. Unduh ulang modelnya."
    )

    // ------------------------------------------------------------ auto tuner
    val preparingModelTest: String get() = t("Preparing model test…", "Menyiapkan pengujian model…")
    fun downloadingModelNamed(title: String, mb: Int): String =
        t("Downloading $title ($mb MB)…", "Mengunduh $title ($mb MB)…")
    fun downloadNamedFailed(title: String): String =
        t("Could not download $title. Check your connection.", "Gagal mengunduh $title. Periksa koneksi.")
    fun modelDoesntFit(title: String): String =
        t("$title doesn't fit in RAM, skipped.", "$title tidak muat di RAM, dilewati.")
    fun testingSpeed(title: String): String = t("Testing $title speed…", "Menguji kecepatan $title…")
    fun modelTestFailedSkipped(title: String): String =
        t("$title failed the test, skipped.", "$title gagal diuji, dilewati.")
    fun secondsPerChunk(title: String, seconds: String): String =
        t("$title: $seconds per chunk", "$title: $seconds per potongan")
    fun modelTooSlow(title: String, seconds: String): String = t(
        "$title is too slow ($seconds) — switching to a lighter model…",
        "$title terlalu lambat ($seconds) — beralih ke model lebih ringan…"
    )
    val noUsableModel: String get() = t(
        "No usable model. Try downloading manually.",
        "Tidak ada model yang bisa dipakai. Coba unduh manual."
    )
    fun localModelChosen(title: String, seconds: String): String =
        t("Local model chosen: $title ($seconds per chunk)", "Model lokal terpilih: $title ($seconds per potongan)")
    val modelTestFailed: String get() = t("Model test failed", "Pengujian model gagal")

    // ------------------------------------------------------------ diagnostics
    fun diagTime(stamp: String): String = t("Time: $stamp", "Waktu: $stamp")
    fun diagDevice(line: String): String = t("Device: $line", "Perangkat: $line")
    val diagNoExit: String get() = t("No process exit record.", "Tidak ada catatan proses berhenti.")
    fun diagLastExit(stamp: String): String =
        t("Last process exit: $stamp", "Proses terakhir berhenti: $stamp")
    fun diagReasonLine(reason: String): String = t("Reason: $reason", "Sebab: $reason")
    fun diagDescLine(desc: String): String = t("Description: $desc", "Keterangan: $desc")
    val diagLastException: String get() = t("Last exception:", "Exception terakhir:")
    fun diagReason(reason: Int): String = when (reason) {
        android.app.ApplicationExitInfo.REASON_CRASH -> t("Crash (Java/Kotlin exception)", "Crash (exception Java/Kotlin)")
        android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> t("Native crash (SIGSEGV/abort)", "Crash native (SIGSEGV/abort)")
        android.app.ApplicationExitInfo.REASON_ANR -> t("ANR (not responding)", "ANR (tidak merespons)")
        android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> t("Killed by system for memory (LMK)", "Dibunuh sistem karena memori (LMK)")
        android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
            t("Killed for excessive resource use", "Dibunuh karena pemakaian resource")
        android.app.ApplicationExitInfo.REASON_SIGNALED -> t("Stopped by system signal", "Dihentikan sinyal sistem")
        android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> t("Stopped by user", "Dihentikan pengguna")
        android.app.ApplicationExitInfo.REASON_EXIT_SELF -> t("Exited by itself", "Keluar sendiri")
        android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> t("Initialization failed", "Gagal inisialisasi")
        android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> t("Permission changed", "Izin berubah")
        android.app.ApplicationExitInfo.REASON_USER_STOPPED -> t("Stopped by system/user", "Dihentikan sistem/pengguna")
        android.app.ApplicationExitInfo.REASON_DEPENDENCY_DIED -> t("Dependency died", "Dependensi berhenti")
        android.app.ApplicationExitInfo.REASON_OTHER -> t("Other reason", "Sebab lain")
        android.app.ApplicationExitInfo.REASON_UNKNOWN -> t("Unknown", "Tidak diketahui")
        14 -> t("Frozen by the system (freezer)", "Dibekukan sistem (freezer)")
        15 -> t("Package status changed", "Status paket berubah")
        16 -> t("App updated/reinstalled", "Aplikasi diperbarui/diinstal ulang")
        else -> t("Reason code $reason", "Alasan kode $reason")
    }

    fun diagFallback(reason: Int, status: Int): String =
        if (reason == android.app.ApplicationExitInfo.REASON_SIGNALED) {
            when (status) {
                6 -> "SIGABRT"
                9 -> "SIGKILL"
                11 -> "SIGSEGV"
                15 -> "SIGTERM"
                else -> t("Signal $status", "Sinyal $status")
            }
        } else {
            when (status) {
                0 -> t("Unknown", "Tidak diketahui")
                else -> t("Status $status", "Status $status")
            }
        }

    // ------------------------------------------------------------ update checker
    val updateNoRelease: String
        get() = if (BuildConfig.PLAY) "" else t("No release on GitHub yet.", "Belum ada rilis di GitHub.")
    fun updateAvailableShort(version: String): String =
        if (BuildConfig.PLAY) "" else t("Version $version is available.", "Versi $version tersedia.")
    fun updateUpToDate(version: String): String =
        if (BuildConfig.PLAY) "" else t(
            "Already the latest version ($version).",
            "Sudah versi terbaru ($version)."
        )
    val updateCheckFailed: String
        get() = if (BuildConfig.PLAY) "" else t("Failed to check for updates", "Gagal memeriksa pembaruan")

    // ------------------------------------------------------------ speakers / sounds
    val voiceFemale: String get() = t("Female voice", "Suara Wanita")
    val voiceMale: String get() = t("Male voice", "Suara Pria")

    fun diarizerLabel(gender: String?, number: Int): String = when (gender?.uppercase(java.util.Locale.ROOT)) {
        "M" -> t("Male $number", "Pria $number")
        "W" -> t("Female $number", "Wanita $number")
        else -> t("Person $number", "Orang $number")
    }

    // ------------------------------------------------------------ model catalog notes
    val noteCredit200: String get() = t("\$200 credit for new accounts", "Kredit \$200 untuk akun baru")
    val noteRealtimeAudio: String get() = t("For real-time audio", "Untuk audio realtime")
    val noteRealtimeStream: String get() = t("For real-time streaming", "Untuk aliran realtime")
    val noteLimitedFreeDeprecated: String get() = t("Limited free · being retired", "Gratis terbatas · akan dipensiunkan")
    val noteMatchYourServer: String get() = t("Adjust to your server", "Sesuaikan dengan servermu")
    val noteWithSpeakerSeparation: String get() = t("With speaker separation", "Dengan pemisahan pembicara")
    val noteScribeV3: String get() = t("Released Nov 2026 · 27% fewer errors", "Rilis Nov 2026 · error 27% lebih rendah")
    val notePrevGen: String get() = t("Previous generation", "Generasi sebelumnya")
    val noteLatestPrice: String get() = t("Newest · \$0.0045/min", "Terbaru · \$0,0045/menit")
    val noteGen2025: String get() = t("2025 generation", "Generasi 2025")
    val noteCheaper: String get() = t("Cheaper", "Lebih murah")
    val noteFree20rpm: String get() = t("Free · 20 req/min", "Gratis · 20 req/menit")
    val noteFreeMoreAccurate: String get() = t("Free · slightly more accurate, slower", "Gratis · sedikit lebih akurat, lebih lambat")
    val noteLimitedFreeMultimodal: String get() = t("Limited free · multimodal audio", "Gratis terbatas · audio multimodal")
    val noteCheapestFastest: String get() = t("Cheapest & fastest", "Paling murah & cepat")
    val noteFastEfficient: String get() = t("Fast & efficient", "Cepat & hemat")
    val noteEconomical: String get() = t("Economical", "Ekonomis")
    val noteRealtimeStreamLower: String get() = t("Real-time stream", "Aliran realtime")

    val cancelled: String get() = t("Cancelled", "Dibatalkan")
    val audioFileSourceLabel: String get() = t("Audio file", "Berkas audio")
    val whisperLocalLabel: String get() = t("Local Whisper", "Whisper lokal")
    val qwenEngineLabel: String get() = t("Qwen3-ASR (experimental)", "Qwen3-ASR (eksperimental)")

    val geminiFreeNote: String get() = t("Free (daily quota) · audio input", "Gratis (kuota harian) · input audio")
    val useDeviceRecommendation: String get() = t("Use device recommendation", "Pakai rekomendasi perangkat")
    val unnamed: String get() = t("Unnamed", "Tanpa nama")

    fun apiKeyRejected(code: Int): String =
        t("API key rejected ($code). Check your settings.", "API key ditolak ($code). Periksa pengaturan.")
    fun quotaExhausted(code: Int): String =
        t("Quota/credit used up ($code).", "Kuota/kredit habis ($code).")
    fun tooManyRequests(code: Int): String =
        t("Too many requests ($code). Try again in a moment.", "Terlalu banyak permintaan ($code). Coba lagi sebentar.")
    fun serverProblem(code: Int): String =
        t("Server is having problems ($code).", "Server sedang bermasalah ($code).")

    val unexpectedError: String get() = t("Something went wrong", "Terjadi kesalahan")
    val captureChannelDesc: String get() = t("Shows Notula's recording status", "Menampilkan status perekaman Notula")
    val preparingDownload: String get() = t("Preparing download…", "Menyiapkan unduhan…")
    fun savedProfiles(count: Int): String = t("Saved profiles ($count)", "Profil tersimpan ($count)")
    fun localWhisperWithModel(id: String): String = t("Local Whisper · $id", "Whisper lokal · $id")

    val uiLangTitle: String get() = t("App language", "Bahasa aplikasi")
    val uiLangSubtitle: String get() = t(
        "Language used by the app's menus and labels.",
        "Bahasa untuk menu dan label aplikasi."
    )
    val uiLangSystem: String get() = t("System", "Ikuti sistem")

    /**
     * Bahasa label deteksi bunyi mengikuti Output language transkrip:
     * "id" -> Indonesia; "en"/lainnya -> Inggris; "same" -> ikut bahasa audio
     * (bila "auto", ikut bahasa perangkat).
     */
    fun soundLabelLanguage(prefs: Prefs): String {
        val raw = if (prefs.outputLanguage == "same") prefs.language else prefs.outputLanguage
        val code = raw.trim().lowercase(java.util.Locale.ROOT)
            .substringBefore('-').substringBefore('_')
        return when (code) {
            "id", "in" -> "id"
            "auto", "" -> if (java.util.Locale.getDefault().language in setOf("id", "in")) "id" else "en"
            else -> "en"
        }
    }

    val loadingLocalModel: String get() = t("Loading local model…", "Memuat model lokal…")
    val decodingAudio: String get() = t("Decoding audio…", "Mendekode audio…")
    val settingsOpenFailed: String get() = t(
        "Could not open system settings", "Tidak bisa membuka pengaturan sistem"
    )
    val preparingEngine: String get() = t("Preparing transcription engine…", "Menyiapkan mesin transkripsi…")
    val preparingSession: String get() = t(
        "Starting transcription…",
        "Memulai transkripsi…"
    )

    // ------------------------------------------------------------ noise reduction (experimental)
    val denoiseTitle: String get() = t("Noise reduction", "Kurangi derau")
    val denoiseSubtitle: String get() = t(
        "Clean speech before transcription (experimental). Best for noisy places; may drop very quiet words.",
        "Bersihkan suara sebelum transkripsi (eksperimental). Cocok untuk tempat bising; bisa menghilangkan kata yang sangat pelan."
    )
    val denoiseInfo: String get() = t(
        "Runs on your phone, offline. It filters mic and app audio before transcription; the built-in Android engine cannot use it.",
        "Berjalan di HP, offline. Menyaring mic dan audio aplikasi sebelum transkripsi; engine Android bawaan tidak bisa memakainya."
    )
    fun denoiseModelChip(id: String): String = when (id) {
        "dpdfnet" -> "DPDFNet · 10 MB"
        "voxlock" -> "VoxLock · 74 MB"
        else -> t("GTCRN · 0.5 MB", "GTCRN · 0,5 MB")
    }
    fun denoiseModelDesc(id: String): String = when (id) {
        "dpdfnet" -> t(
            "Higher quality noise reduction; a bit heavier on the CPU.",
            "Pengurang derau kualitas lebih tinggi; sedikit lebih berat di CPU."
        )
        "voxlock" -> t(
            "Voice isolation: keeps the main speaker and removes other voices in the room. Very heavy on CPU and battery.",
            "Isolasi suara: menyimpan suara pembicara utama dan membuang suara orang lain di ruangan. Sangat berat di CPU dan baterai."
        )
        else -> t(
            "Fast noise reduction for fans, traffic and background noise.",
            "Pengurang derau cepat untuk kipas, lalu lintas, dan kebisingan latar."
        )
    }
    fun denoiseDownloadLabel(label: String): String = t("Download $label model", "Unduh model $label")
    fun denoiseModelReady(label: String): String = t("$label · model ready", "$label · model siap")
    val denoiseModelMissing: String get() = t(
        "Noise reduction model not downloaded — using raw audio.",
        "Model pengurang derau belum diunduh — memakai audio asli."
    )
    val denoiseUnavailable: String get() = t(
        "Noise reduction is unavailable — using raw audio.",
        "Pengurang derau tidak tersedia — memakai audio asli."
    )
    val denoiseNotForAndroid: String get() = t(
        "Noise reduction isn't applied with the built-in Android engine.",
        "Pengurang derau tidak dipakai dengan engine Android bawaan."
    )
    val reducingNoise: String get() = t("Reducing noise…", "Mengurangi derau…")

    val denoiseSwitch: String get() = t("Enable noise reduction", "Aktifkan pengurang derau")

    val denoiseArchiveIncomplete: String get() = t(
        "The model archive is incomplete — try downloading again.",
        "Arsip model tidak lengkap — coba unduh lagi."
    )

    val micSensitivityTitle: String get() = t("Microphone sensitivity", "Sensitivitas mikrofon")
    val micSensitivitySubtitle: String get() = t(
        "Boost or cut the mic input before sound detection and transcription. Raise it for quiet voices; lower it if the audio clips. Not applied with the built-in Android engine.",
        "Naikkan atau turunkan input mikrofon sebelum deteksi bunyi dan transkripsi. Naikkan untuk suara pelan; turunkan jika audio pecah. Tidak berlaku untuk engine Android bawaan."
    )
    val micGainNotForAndroid: String get() = t(
        "Microphone sensitivity isn't applied with the built-in Android engine.",
        "Sensitivitas mikrofon tidak dipakai dengan engine Android bawaan."
    )

    val downloadAction: String get() = t("Download", "Unduh")
    val extractingModel: String get() = t("Extracting model…", "Mengekstrak model…")

    val customUrlNeedsHttps: String get() = t(
        "Custom server URL must use https (http is only allowed for localhost).",
        "URL server sendiri wajib memakai https (http hanya diizinkan untuk localhost)."
    )
    fun cloudEngineNotConfigured(engineTitle: String): String = t(
        "$engineTitle isn't ready — check its API key / server URL in Settings.",
        "$engineTitle belum siap — periksa API key / URL server di Pengaturan."
    )

    // ------------------------------------------------------------ shared UI messages
    val permissionRequestFailed: String get() = t(
        "Could not open permission request — try again",
        "Tidak bisa membuka permintaan izin — coba lagi"
    )
    val startFailed: String get() = t(
        "Could not start — try again",
        "Tidak bisa memulai — coba lagi"
    )
    val downloadStartFailed: String get() = t(
        "Could not start background download — try again from the app",
        "Tidak bisa memulai unduhan latar — coba lagi dari aplikasi"
    )
    val fileImportShort: String get() = t("File", "Berkas")
    val overlayShort: String get() = t("Overlay", "Overlay")
    val overlaySizeReset: String get() = t(
        "Overlay size restored to default", "Ukuran overlay dikembalikan ke bawaan"
    )
    val apiKeyLabel: String get() = t("API key", "API key")
    val geminiTruncated: String get() = t(
        "Gemini response was truncated — try again.",
        "Respons Gemini terpotong — coba lagi."
    )
    val downloadTimedOut: String get() = t(
        "Download time limit reached — try again from the app",
        "Batas waktu unduhan tercapai — coba lagi dari aplikasi"
    )
    fun denoiseModelUnknown(id: String): String = t(
        "Unknown noise-reduction model: $id",
        "Model pengurang derau tidak dikenal: $id"
    )
    val speakerEmbedding: String get() = t("Speaker embedding", "Embedding pembicara")
    val waitActiveDownload: String get() = t(
        "Wait for the active download to finish or cancel it first",
        "Tunggu unduhan selesai atau batalkan dulu"
    )
    val deleteCustomModelConfirm: String get() = t(
        "Delete the imported custom model file?",
        "Hapus berkas model kustom yang diimpor?"
    )
    val deleteModelFileFailed: String get() = t(
        "Could not delete the model file",
        "Gagal menghapus berkas model"
    )
    val deleteModelFilesFailed: String get() = t(
        "Could not delete the model files",
        "Gagal menghapus berkas model"
    )
    val lowContrastWarning: String get() = t(
        "Low text/background contrast — choose a darker background or brighter text.",
        "Kontras teks/latar rendah — pilih latar lebih gelap atau teks lebih terang."
    )
    val couldNotStoreApiKey: String get() = t(
        "Could not store API key securely — try again",
        "Gagal menyimpan API key dengan aman — coba lagi"
    )
    val androidSttMicOnly: String get() = t(
        "Android STT only supports Microphone mode; choose another engine for app audio.",
        "Android STT hanya mendukung mode Mikrofon; pilih mesin lain untuk audio aplikasi."
    )
    val reportCopied: String get() = t("Report copied", "Laporan disalin")
    val copyFailed: String get() = t("Copy failed", "Gagal menyalin")
    val appVersionReadFailed: String get() = t(
        "Could not read app version",
        "Tidak bisa membaca versi aplikasi"
    )
    val customUrlHttpsNote: String get() = t(
        "Use an https:// URL (http:// only for localhost / 127.0.0.1 / ::1).",
        "Gunakan URL https:// (http:// hanya untuk localhost / 127.0.0.1 / ::1)."
    )
    val loadAppsFailed: String get() = t(
        "Could not load installed apps",
        "Gagal memuat daftar aplikasi"
    )
    fun filePickerOpenFailed(detail: String?): String = t(
        "Can't open file picker: ${detail ?: "unknown error"}",
        "Tidak bisa membuka pemilih berkas: ${detail ?: "kesalahan tidak diketahui"}"
    )
    val cannotCheckFreeStorage: String get() = t(
        "Cannot check free storage",
        "Tidak bisa memeriksa ruang penyimpanan"
    )
    val notEnoughStorageForModel: String get() = t(
        "Not enough free storage for this model",
        "Ruang penyimpanan tidak cukup untuk model ini"
    )
    val notGgmlModel: String get() = t(
        "Not a GGML/GGUF model file",
        "Bukan berkas model GGML/GGUF"
    )
    val modelTooLargeImport: String get() = t(
        "Model file is too large to import",
        "Berkas model terlalu besar untuk diimpor"
    )
    val stopping: String get() = t("Stopping…", "Menghentikan…")
    val busy: String get() = t("Busy", "Sibuk")
    val copiedTruncated: String get() = t("Copied (truncated)", "Disalin (dipotong)")
    val copied: String get() = t("Copied", "Disalin")
    val sharedTruncated: String get() = t("Shared (truncated)", "Dibagikan (dipotong)")
    val shareFailed: String get() = t("Share failed", "Gagal membagikan")
    val deleteSessionConfirm: String get() = t(
        "This saved session will be permanently deleted.",
        "Sesi tersimpan ini akan dihapus permanen."
    )
    val autoLanguage: String get() = t("Auto", "Otomatis")
    val cancelTranscription: String get() = t(
        "Cancel transcription",
        "Batalkan transkripsi"
    )
    val languageIndonesian: String get() = t("Indonesian", "Indonesia")
    val languageMalay: String get() = t("Malay", "Melayu")
    val languageHebrew: String get() = t("Hebrew", "Ibrani")
    val providerNoModels: String get() = t(
        "Provider returned no models — showing suggested names",
        "Penyedia tidak mengembalikan model — menampilkan nama saran"
    )
    val benchPreparing: String get() = t("Preparing…", "Menyiapkan…")
    val benchNoModel: String get() = t(
        "No local model is downloaded yet.",
        "Belum ada model lokal yang terunduh."
    )
    val benchNoResults: String get() = t(
        "No results. Try downloading the model again.",
        "Tidak ada hasil. Coba unduh ulang modelnya."
    )
    val benchDetectionFailed: String get() = t("Detection failed", "Deteksi gagal")
    val wizardCustomModelMissing: String get() = t(
        "The custom model file was not found — pick it again in the model step.",
        "Berkas model kustom tidak ditemukan — pilih lagi di langkah model."
    )
    val wizardLocalModelNotDownloaded: String get() = t(
        "Local model not downloaded yet, and auto-download is off — download it from Settings when ready.",
        "Model lokal belum terunduh dan unduh otomatis mati — unduh dari Pengaturan bila sudah siap."
    )
    val wizardQwenNotDownloaded: String get() = t(
        "Qwen3-ASR is not downloaded yet — download it in the model step.",
        "Qwen3-ASR belum terunduh — unduh di langkah model."
    )
    val wizardCustomUrlEmpty: String get() = t(
        "The custom server Base URL is still empty.",
        "Base URL server kustom masih kosong."
    )
    val renameLinkedNote: String get() = t(
        "No new voice sample is learned; lines linked to this speaker profile are renamed too.",
        "Tidak ada sampel suara baru yang dipelajari; baris yang tertaut ke profil pembicara ini ikut diganti namanya."
    )
    val renameShortSampleNote: String get() = t(
        "This line's voice sample is too short to identify; only its text name changes.",
        "Sampel suara baris ini terlalu pendek untuk dikenali; hanya nama teksnya yang berubah."
    )
    fun deleteVoiceProfileConfirm(name: String): String = t(
        "Delete saved voice profile \"$name\"?",
        "Hapus profil suara \"$name\"?"
    )
    fun elapsedSeconds(ms: Long): String = t(
        String.format(java.util.Locale.US, "%.1f s", ms / 1000f),
        String.format(java.util.Locale.forLanguageTag("id-ID"), "%.1f dtk", ms / 1000f)
    )
}

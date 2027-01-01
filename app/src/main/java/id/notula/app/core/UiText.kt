package id.notula.app.core

/**
 * Teks UI berparameter / dinamis yang belum tercakup di UiStrings (sNNN).
 * Mengikuti bahasa tampilan yang sama: Inggris default, Indonesia bila
 * bahasa audio yang dipilih (atau bahasa perangkat saat "auto") Indonesia.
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
        Engine.DEEPGRAM -> t("$200 credit", "Kredit \$200")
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

    val qwenExperimentalNote: String = t(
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
        "Found $count models in the folder — no need to download again.",
        "Ditemukan $count model di folder — tidak perlu unduh ulang."
    )

    val folderNoModels: String get() = t(
        "Folder selected. No complete model in it yet.",
        "Folder dipilih. Belum ada model lengkap di dalamnya."
    )

    fun modelsFound(count: Int): String = t(
        "Found $count models in the folder.",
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
        "941 MB · experimental, needs arm64 & RAM ≥ 6 GB",
        "941 MB · eksperimental, butuh arm64 & RAM ≥6 GB"
    )

    fun qwenProgress(mb: Long, totalMb: Long, incomplete: Boolean): String {
        val base = t("$mb / $totalMb MB downloaded", "$mb / $totalMb MB terunduh")
        return if (incomplete) base + t(" — incomplete, press Resume", " — belum lengkap, tekan Lanjutkan") else base
    }

    fun activeFile(name: String): String = t("Active: $name", "Aktif: $name")

    fun downloadingModel(pct: Int): String = t("Downloading model… $pct%", "Mengunduh model… $pct%")

    fun profilesReady(count: Int): String = t("$count profiles · model ready", "$count profil · model siap")

    // ------------------------------------------------------------ wizard
    val audioLangNote: String get() = t(
        "Picking manually is more accurate for short words (e.g. “tolong”). “Automatic” lets the model guess.",
        "Pemilihan manual lebih akurat untuk kata pendek (mis. “tolong”). “Otomatis” membiarkan model menebak sendiri."
    )

    val translationEngineNote: String get() = t(
        "ML Kit is the private default. Selecting Automatic or Google sends transcript text to Google; audio is not sent for translation.",
        "ML Kit adalah pilihan privat default. Memilih Otomatis atau Google mengirim teks transkrip ke Google, bukan audio."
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
        "Android on-device requires a supported offline recognition service (Android 12+), microphone only.",
        "Android on-device memerlukan layanan pengenalan offline yang didukung (Android 12+), hanya mikrofon."
    )

    val apiKeyStorageNote: String get() = t(
        "The key is stored only on your phone and sent only to the API provider. You can leave it empty now and fill it later in the Settings tab.",
        "Kunci disimpan hanya di HP kamu dan hanya dikirim ke penyedia API. Boleh dikosongkan dulu dan diisi nanti di tab Atur."
    )

    val customUrlPlaceholder: String get() = t("https://your-server/v1", "https://server-kamu/v1")

    val filterAppsSubtitle: String get() = t(
        "Capture audio only from selected app UIDs (no Accessibility permission needed). Packages sharing a UID are captured together.",
        "Rekam audio hanya dari UID aplikasi terpilih (tanpa izin Aksesibilitas). Paket yang berbagi UID terekam bersama."
    )

    val appAudioMixedLabel: String get() = t("App audio (mixed / shared UID)", "Suara aplikasi (gabungan / UID bersama)")

    val noAppsSelected: String get() = t(
        "No apps selected — app audio capture is blocked until you choose apps.",
        "Belum ada aplikasi dipilih — perekaman audio aplikasi diblokir hingga dipilih."
    )

    fun appsSelected(count: Int, period: Boolean = true): String {
        val suffix = if (period) "." else ""
        return t("$count apps selected$suffix", "$count aplikasi dipilih$suffix")
    }

    val appDetectOn: String get() = t("App detection is on.", "Deteksi aplikasi aktif.")

    val appDetectNeedsUsage: String get() = t(
        "App detection needs Usage Access — optional, you can grant it later.",
        "Deteksi aplikasi butuh Akses Penggunaan (Usage Access) — opsional, bisa diberikan nanti."
    )

    val appDetectNeedsA11y: String get() = t(
        "App detection needs Notula's accessibility service — optional, you can grant it later.",
        "Deteksi aplikasi butuh layanan aksesibilitas Notula — opsional, bisa diberikan nanti."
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
    fun onApps(count: Int): String = t("On ($count apps)", "Aktif ($count aplikasi)")

    fun stepOf(index: Int, total: Int): String = t("Step $index of $total", "Langkah $index dari $total")

    fun apiKeyMissing(engineTitle: String): String = t(
        "$engineTitle API key is not filled in — you'll be sent to Settings if you try to record.",
        "API key $engineTitle belum diisi — kamu akan diarahkan ke Pengaturan bila mencoba merekam."
    )

    // ------------------------------------------------------------ settings
    val translationEngineNoteLong: String get() = t(
        "ML Kit is the private default. Selecting Automatic or Google sends transcript text to Google. " +
            "Only text is sent, not audio.",
        "ML Kit adalah pilihan privat default. Memilih Otomatis atau Google mengirim teks transkrip ke Google. " +
            "Teks saja yang dikirim, bukan audio."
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
            "Choose a local engine that runs offline on your phone, or a cloud API " +
            "(Gemini, OpenAI, ElevenLabs, Deepgram, your own server) with your own API key " +
            "for the best accuracy in many languages. Includes non-speech sound detection, " +
            "speaker recognition, and a first-run setup wizard — no account, no ads.",
        "Notula mengubah suara menjadi teks secara langsung, termasuk caption mengambang di atas " +
            "film atau video. Pilih mesin lokal yang berjalan offline di HP, atau API cloud " +
            "(Gemini, OpenAI, ElevenLabs, Deepgram, server sendiri) dengan kunci API milikmu " +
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

    val starGithubNote: String get() = t(
        "If Notula helps you, star it on GitHub: github.com/kilvz/notula",
        "Jika Notula membantu Anda, beri bintang di GitHub: github.com/kilvz/notula"
    )

    val reportIssueLink: String get() = t(
        "Report a bug / request a feature: github.com/kilvz/notula/issues",
        "Lapor bug / minta fitur: github.com/kilvz/notula/issues"
    )

    // ------------------------------------------------------------ live screen / app
    val openSettings: String get() = t("Open settings", "Buka pengaturan")

    fun linesSaved(count: Int): String = t(
        "$count transcript lines saved to History.",
        "$count baris transkrip tersimpan di Riwayat."
    )

    val appListEmptyNote: String get() = t(
        "Select apps before recording app audio. Capture is blocked while the list is empty.",
        "Pilih aplikasi sebelum merekam audio aplikasi. Perekaman diblokir saat daftar kosong."
    )

    fun transcribingFile(done: Int, total: Int): String = if (total <= 0) t(
        "Transcribing file… $done segments · tap the circle to cancel",
        "Mentranskripsi file… $done segmen · ketuk lingkaran untuk batal"
    ) else t(
        "Transcribing file… $done/$total · tap the circle to cancel",
        "Mentranskripsi file… $done/$total · ketuk lingkaran untuk batal"
    )

    fun updateAvailable(version: String): String =
        t("Version $version is available — open Settings > About", "Versi $version tersedia — buka Atur > Tentang")

    fun cannotOpenCapturePermission(msg: String?): String =
        t("Can't open screen capture permission: $msg", "Tidak bisa membuka izin tangkapan audio: $msg")

    fun cannotOpenOverlayPermission(msg: String?): String =
        t("Can't open overlay permission: $msg", "Tidak bisa membuka izin overlay: $msg")

    val overlayInstructions: String get() = t(
        "Drag the bottom-right corner of the panel to resize. The A− / A+ / Aa buttons on the overlay " +
            "adjust the text size and switch fonts. The round bubble on screen can be dragged; tap it to hide/show captions. " +
            "Drag the caption panel to move it.",
        "Tarik sudut kanan-bawah panel untuk mengubah ukuran. Tombol A− / A+ / Aa di overlay " +
            "mengatur besar huruf dan mengganti font. Gelembung bulat di layar bisa digeser; ketuk untuk menyembunyikan/munculkan caption. " +
            "Tarik panel caption untuk memindahkannya."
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

    fun failStartBackground(msg: String?): String =
        t("Can't start background service: $msg", "Tidak bisa memulai layanan latar: $msg")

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

    fun recordStartFailed(msg: String?): String =
        t("Could not start recording: $msg", "Gagal mulai merekam: $msg")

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
    val langUnsupportedFallback: String get() = t(
        "Language not supported by the device, using the device language…",
        "Bahasa tidak didukung perangkat, memakai bahasa perangkat…"
    )
    val langUnsupported: String get() = t("Language not supported by the device", "Bahasa tidak didukung perangkat")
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
    val noSpeechInFile: String get() = t("No speech detected in this file", "Tidak ada suara yang terdeteksi di file ini")
    val cancelledByUser: String get() = t("Cancelled by user", "Dibatalkan oleh pengguna")
    fun transcribingPart(index: Int, total: Int): String =
        t("Transcribing ${index}/${total}…", "Mentranskripsi ${index}/${total}…")
    fun fileDone(lines: Int): String = t("Done · $lines lines", "Selesai · $lines baris")

    val notEnoughStorage: String get() = t("Not enough storage.", "Penyimpanan tidak cukup.")
    fun notEnoughStorageMb(needMb: Long): String =
        t("Not enough storage (need $needMb MB).", "Penyimpanan tidak cukup (butuh $needMb MB).")
    fun httpDownloadFailed(code: Int): String =
        t("Download failed (HTTP $code)", "Unduhan gagal (HTTP $code)")
    val emptyResponse: String get() = t("Empty response", "Respons kosong")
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
    fun modelsVerified(ok: Int): String =
        t("$ok models verified (SHA-256 matches).", "$ok model terverifikasi (SHA-256 cocok).")
    fun modelsSomeBad(ok: Int, bad: Int): String = t(
        "$ok models OK, $bad corrupt. Re-download the corrupt ones.",
        "$ok model OK, $bad rusak. Unduh ulang model yang rusak."
    )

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
    val updateNoRelease: String get() = t("No release on GitHub yet.", "Belum ada rilis di GitHub.")
    fun updateAvailableShort(version: String): String =
        t("Version $version is available.", "Versi $version tersedia.")
    fun updateUpToDate(version: String): String =
        t("Already the latest version ($version).", "Sudah versi terbaru ($version).")
    val updateCheckFailed: String get() = t("Failed to check for updates", "Gagal memeriksa pembaruan")

    // ------------------------------------------------------------ speakers / sounds
    val voiceFemale: String get() = t("Female voice", "Suara Wanita")
    val voiceMale: String get() = t("Male voice", "Suara Pria")

    fun diarizerLabel(gender: String?, number: Int): String = when (gender?.uppercase()) {
        "M" -> t("Male $number", "Pria $number")
        "W" -> t("Female $number", "Wanita $number")
        else -> t("Person $number", "Orang $number")
    }

    // ------------------------------------------------------------ model catalog notes
    val noteCredit200: String get() = t("$200 credit for new accounts", "Kredit \$200 untuk akun baru")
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
        val code = if (prefs.outputLanguage == "same") prefs.language else prefs.outputLanguage
        return when (code) {
            "id" -> "id"
            "auto" -> if (java.util.Locale.getDefault().language == "id") "id" else "en"
            else -> "en"
        }
    }

    val loadingLocalModel: String get() = t("Loading local model…", "Memuat model lokal…")
    val preparingEngine: String get() = t("Preparing transcription engine…", "Menyiapkan mesin transkripsi…")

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

    // ------------------------------------------------------------ import / history / cleanup
    val noOutputFromFile: String get() = t(
        "No captions saved — the file contained no recognizable speech or sound events.",
        "Tidak ada caption tersimpan — berkas tidak berisi ucapan atau peristiwa bunyi yang dapat dikenali."
    )
    fun fileDoneSounds(count: Int): String =
        t("Done · $count sound captions saved", "Selesai · $count penanda bunyi tersimpan")
    fun soundLinesSaved(count: Int): String =
        t("$count sound captions saved", "$count penanda bunyi tersimpan")
    val sessionActiveReadOnly: String get() = t(
        "Recording in progress — finish or stop before editing or deleting this session.",
        "Perekaman masih berlangsung — selesaikan atau hentikan sebelum mengubah atau menghapus sesi ini."
    )
    val waitPreviousSession: String get() = t(
        "Finishing the previous session…",
        "Menyelesaikan sesi sebelumnya…"
    )
    val savingTranscript: String get() = t("Saving transcript…", "Menyimpan transkrip…")
    val cancelTranscription: String get() = t("Cancel transcription", "Batalkan transkripsi")
    val legacyHistoryMalformed: String get() = t(
        "Legacy history file could not be read; it was kept intact. New transcripts are still saved.",
        "Berkas riwayat lama tidak dapat dibaca dan tetap disimpan utuh. Transkrip baru tetap tersimpan."
    )
    val legacyHistoryCleanup: String get() = t(
        "Legacy history was imported, but its old file could not be removed. It will not be imported again.",
        "Riwayat lama sudah diimpor, tetapi berkas lamanya tidak dapat dihapus. Berkas itu tidak akan diimpor ulang."
    )
    val legacyHistoryCleanupDiscarded: String get() = t(
        "The old history file was discarded, but could not be removed from storage. It will not be imported again.",
        "Berkas riwayat lama sudah dibuang, tetapi tidak dapat dihapus dari penyimpanan. Berkas itu tidak akan diimpor ulang."
    )
    val historyRecoveryTitle: String get() = t("History recovery", "Pemulihan riwayat")
    val discardLegacyFile: String get() = t("Discard old file", "Hapus berkas lama")
    val discardLegacyTitle: String get() = t("Discard old history file?", "Buang berkas riwayat lama?")
    val discardLegacyConfirm: String get() = t(
        "This permanently deletes the retained old history file and its unmigrated contents. Current SQLite history is not deleted.",
        "Ini menghapus permanen berkas riwayat lama yang tertinggal beserta isinya yang belum dimigrasikan. Riwayat SQLite saat ini tidak dihapus."
    )
    val historyClearBlocked: String get() = t(
        "Stop the active recording/import before deleting history.",
        "Hentikan perekaman/impor yang aktif sebelum menghapus riwayat."
    )
    val legacyDeleteFailed: String get() = t(
        "Could not delete the old history file. Check storage access and try again.",
        "Berkas riwayat lama tidak dapat dihapus. Periksa akses penyimpanan lalu coba lagi."
    )
    val historyClearIncomplete: String get() = t(
        "History was cleared, but the retained legacy history file could not be removed. It will not be imported again; retry from the recovery banner.",
        "Riwayat sudah dihapus, tetapi berkas riwayat lama yang tersimpan tidak dapat dihapus. Berkas itu tidak akan diimpor ulang; coba lagi dari banner pemulihan."
    )
    val androidLanguageUnsupported: String get() = t(
        "Android on-device speech does not support this language. Choose another language or engine in Settings.",
        "Pengenalan ucapan on-device Android tidak mendukung bahasa ini. Pilih bahasa atau mesin lain di Atur."
    )
    val androidLanguageDownloadStarted: String get() = t(
        "The Android speech language pack is not installed yet. Android was asked to download it; wait for the download to finish in Android speech settings, then try again.",
        "Paket bahasa pengenalan ucapan Android belum terpasang. Android diminta mengunduhnya; tunggu unduhan selesai di pengaturan ucapan Android, lalu coba lagi."
    )
    val androidLanguageUnavailable: String get() = t(
        "The Android speech language pack is unavailable. Install it in Android speech settings or choose another engine.",
        "Paket bahasa pengenalan ucapan Android tidak tersedia. Pasang di pengaturan ucapan Android atau pilih mesin lain."
    )
    val androidSpeechTimeout: String get() = t(
        "Android speech recognition stopped responding. Try again or choose another engine.",
        "Pengenalan ucapan Android berhenti merespons. Coba lagi atau pilih mesin lain."
    )
    val androidTranslationTimeoutRaw: String get() = t(
        "Translation timed out; saved the original transcript text.",
        "Terjemahan habis waktu; teks transkrip asli disimpan."
    )
    val downloadStopping: String get() = t(
        "Stopping previous download…",
        "Menghentikan unduhan sebelumnya…"
    )

    // ------------------------------------------------------------ download / voice / overlay a11y
    val downloadTimedOut: String get() = t(
        "Download stopped by Android's background time limit. Tap Resume to continue.",
        "Unduhan dihentikan karena batas waktu latar Android. Ketuk Lanjutkan untuk meneruskan."
    )
    val downloadInterrupted: String get() = t(
        "Download interrupted. Tap Resume to continue.",
        "Unduhan terputus. Ketuk Lanjutkan untuk meneruskan."
    )
    val downloadBusy: String get() = t(
        "Another model download is still running. Wait for it to finish, then try again.",
        "Unduhan model lain masih berjalan. Tunggu hingga selesai, lalu coba lagi."
    )
    val voiceProfileDeleteTitle: String get() = t("Delete voice profile?", "Hapus profil suara?")
    val voiceProfileDeleteFailed: String get() = t(
        "Could not delete the voice profile; it is still stored. Check storage and try again.",
        "Profil suara tidak dapat dihapus dan masih tersimpan. Periksa penyimpanan lalu coba lagi."
    )
    val speakerRenameFailed: String get() = t(
        "Could not save the speaker rename; the transcript was not changed.",
        "Nama pembicara tidak dapat disimpan; transkrip tidak diubah."
    )
    val voiceProfilesRecoveryTitle: String get() = t("Voice profile storage", "Penyimpanan profil suara")
    val voiceProfilesLegacyFailed: String get() = t(
        "Legacy voice profiles could not be encrypted. The old file is still unchanged; retry encryption or explicitly delete the stored profiles.",
        "Profil suara lama tidak dapat dienkripsi. Berkas lama belum diubah; coba enkripsi lagi atau hapus profil tersimpan secara eksplisit."
    )
    val voiceProfilesDecryptFailed: String get() = t(
        "Stored voice profiles could not be decrypted or read (the key may have been reset or the file damaged). Retry or explicitly delete stored profile data.",
        "Profil suara tersimpan tidak dapat didekripsi atau dibaca (kunci mungkin ter-reset atau berkas rusak). Coba lagi atau hapus data profil tersimpan secara eksplisit."
    )
    val voiceProfilesWriteFailed: String get() = t(
        "Could not save voice profile changes. The previous stored state is preserved; check storage and try again.",
        "Perubahan profil suara tidak dapat disimpan. Keadaan tersimpan sebelumnya dipertahankan; periksa penyimpanan lalu coba lagi."
    )
    val voiceProfilesLoading: String get() = t(
        "Loading stored voice profiles…", "Memuat profil suara tersimpan…"
    )
    val voiceProfilesRecoveryBlocked: String get() = t(
        "Voice profile changes are disabled until stored profiles are loaded or explicitly discarded.",
        "Perubahan profil suara dinonaktifkan sampai profil tersimpan berhasil dimuat atau dibuang secara eksplisit."
    )
    val voiceProfilesRetry: String get() = t("Retry", "Coba lagi")
    val voiceProfilesDeleteStored: String get() = t("Delete stored profiles", "Hapus profil tersimpan")
    val voiceProfilesDeleteStoredConfirm: String get() = t(
        "This permanently deletes the stored voice-profile file and all saved voice profiles. Existing speaker labels or encrypted representations in transcripts are not removed.",
        "Ini menghapus permanen berkas profil suara dan semua profil tersimpan. Label pembicara atau representasi terenkripsi yang sudah ada di transkrip tidak dihapus."
    )
    val voiceProfileDeleteExplanation: String get() = t(
        "Deleting this voice profile does not remove existing speaker labels or encrypted voice representations from transcripts. Delete the session in History to remove its saved representations.",
        "Menghapus profil suara ini tidak menghilangkan label pembicara atau representasi suara terenkripsi yang sudah tersimpan di transkrip. Hapus sesi di Riwayat untuk menghapus representasi tersimpan tersebut."
    )
    val overlayFontSmaller: String get() = t("Smaller overlay text", "Perkecil teks overlay")
    val overlayFontBigger: String get() = t("Larger overlay text", "Perbesar teks overlay")
    val overlayNextFont: String get() = t("Next overlay font", "Font overlay berikutnya")
    val overlayStartRecording: String get() = t("Start recording", "Mulai merekam")
    val overlayStopRecording: String get() = t("Stop recording", "Hentikan perekaman")
    val overlayClose: String get() = t("Close overlay", "Tutup overlay")
    val overlayResize: String get() = t("Resize overlay panel", "Ubah ukuran panel overlay")
    val customModelTrustNote: String get() = t(
        "Custom model files are user-supplied (not catalog-verified). Keep an imported copy; only download built-in models from trusted sources.",
        "Berkas model kustom berasal dari pengguna (tidak diverifikasi katalog). Simpan salinan impor; unduh model bawaan hanya dari sumber tepercaya."
    )
    val customModelTooLarge: String get() = t(
        "Custom model file is too large.", "Berkas model kustom terlalu besar."
    )
    val customModelInvalid: String get() = t(
        "File is not a valid Whisper ggml model (unrecognized header).",
        "Berkas bukan model Whisper ggml yang valid (header tidak dikenali)."
    )
    val customModelTooSmall: String get() = t(
        "Custom Whisper model must be larger than 5 MB.",
        "Model Whisper kustom harus lebih besar dari 5 MB."
    )
    val updateSignatureNote: String get() = t(
        "Android only installs updates signed by the same identity. The Play build updates through Play; the GitHub APK updates from GitHub Releases. Switching channels may require a reinstall and does not transfer app data.",
        "Android hanya memasang update bertanda tangan identitas yang sama. Build Play diperbarui lewat Play; APK GitHub lewat GitHub Releases. Berpindah kanal mungkin perlu pasang ulang dan tidak memindahkan data aplikasi."
    )
}

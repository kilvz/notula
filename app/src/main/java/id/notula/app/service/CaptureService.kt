package id.notula.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.app.Service
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import id.notula.app.MainActivity
import id.notula.app.R
import id.notula.app.capture.Tracker
import id.notula.app.core.AppCtx
import id.notula.app.BuildConfig
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.EngineResolver
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.Prefs
import id.notula.app.core.PrefsStore
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.SourceApp
import id.notula.app.stt.EngineFactory
import id.notula.app.stt.SttEngine
import id.notula.app.stt.Translator
import id.notula.app.stt.SoundDetector
import id.notula.app.capture.UsageTracker
import id.notula.app.stt.SessionDiarizer
import id.notula.app.stt.SpeakerIdentifier
import id.notula.app.stt.VoiceStore
import id.notula.app.stt.VadSegmenter
import id.notula.app.util.AudioUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Foreground service yang merekam audio (mic dan/atau audio aplikasi lain)
 * lalu mengalirkannya ke mesin transkripsi.
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "id.notula.app.START"
        const val ACTION_STOP = "id.notula.app.STOP"
        const val EXTRA_CODE = "proj_code"
        const val EXTRA_DATA = "proj_data"
        private const val CHANNEL_ID = "capture"
        private const val NOTIF_ID = 41

        fun start(context: Context, projectionCode: Int = 0, projectionData: Intent? = null) {
            val i = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CODE, projectionCode)
                projectionData?.let { putExtra(EXTRA_DATA, it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(i)
            } else {
                context.startService(i)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaptureService::class.java).apply { action = ACTION_STOP })
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefsStore by lazy { PrefsStore(this) }
    private var prefs: Prefs = Prefs()
    private var engine: SttEngine? = null
    private var speakerRef: SpeakerIdentifier? = null
    private var projection: MediaProjection? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var speech: SpeechRecognizer? = null
    private var mainHandler: Handler? = null
    private var timerJob: Job? = null
    private var memoryJob: Job? = null
    private val records = mutableListOf<AudioRecord>()

    @Volatile private var running = false

    /** Pembongkaran sesi masih berjalan: jangan buka sesi baru di instance ini. */
    @Volatile private var tearingDown = false
    private var startedAt = 0L
    private var saved = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                scope.launch { shutdown("Dihentikan") }
                return START_NOT_STICKY
            }
            else -> startSession(intent)
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- start

    @SuppressLint("MissingPermission")
    private fun startSession(intent: Intent?) {
        // Instance yang sama bisa menerima START sebelum pembongkaran selesai
        // (mis. tombol overlay ditekan cepat). Tolak agar tidak ada dua sesi.
        if (running || tearingDown) return
        prefs = PrefsStore(this).prefs
        val resolved = EngineResolver.resolve(this, prefs)
        val fallbackNote = resolved.message
        if (resolved.engine != prefs.engine) {
            prefs = prefs.copy(engine = resolved.engine)
        }
        startedAt = System.currentTimeMillis()
        saved = false
        running = true

        val needsMic = prefs.mode != CaptureMode.DEVICE
        val needsDevice = prefs.mode != CaptureMode.MIC

        val types = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && needsMic) {
                add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && needsDevice) {
                add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            }
        }.fold(0) { acc, i -> acc or i }

        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), types)
        } catch (t: Throwable) {
            SessionBus.fail("Tidak bisa memulai layanan latar: ${t.message}")
            running = false
            stopSelf()
            return
        }

        SessionBus.start(engineTitle(prefs), fallbackNote)

        if (needsMic && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            SessionBus.fail("Izin mikrofon dicabut. Buka Notula untuk memberikannya kembali.")
            running = false
            stopSelf()
            return
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Notula:capture").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }

        timerJob = scope.launch {
            while (isActive && running) {
                SessionBus.setElapsed(System.currentTimeMillis() - startedAt)
                delay(500)
            }
        }

        // Pantau RAM; hentikan dengan rapi sebelum sistem membunuh aplikasi.
        memoryJob = scope.launch {
            while (isActive && running) {
                delay(4_000)
                val mem = MemoryGuard.info(this@CaptureService)
                if (mem.availMb < 200) {
                    SessionBus.fail("RAM menipis (${mem.availMb} MB). Sesi dihentikan agar tidak crash.")
                    shutdown("RAM menipis")
                    break
                }
            }
        }

        if (needsDevice && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            scope.launch {
                SessionBus.fail("Tangkapan audio aplikasi butuh Android 10+. Gunakan mode Mikrofon.")
                shutdown("Audio aplikasi butuh Android 10+")
            }
            return
        }

        if (needsDevice) {
            val code = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
            val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
            }
            if (data == null) {
                scope.launch { shutdown("Izin audio aplikasi belum diberikan") }
                return
            }
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = runCatching { mgr.getMediaProjection(code, data) }.getOrNull()
            if (projection == null) {
                scope.launch { shutdown("Gagal memulai tangkapan audio aplikasi") }
                return
            }
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    scope.launch { shutdown("Tangkapan audio dihentikan sistem") }
                }
            }, Handler(Looper.getMainLooper()))
        }

        scope.launch {
            try {
                if (prefs.engine == Engine.ANDROID) {
                    if (needsDevice) {
                        throw IllegalStateException(
                            "Engine Android hanya untuk mikrofon. Pilih Whisper/API untuk suara aplikasi."
                        )
                    }
                    SessionBus.running(fallbackNote ?: "Mendengarkan lewat mic…")
                    runAndroidSpeech()
                } else {
                    runPcmPipeline(fallbackNote)
                }
            } catch (t: Throwable) {
                if (running) {
                    SessionBus.fail(t.message ?: "Terjadi kesalahan")
                    shutdown(t.message ?: "Terjadi kesalahan")
                }
            }
        }
    }

    private fun engineTitle(p: Prefs): String = when (p.engine) {
        Engine.LOCAL -> "Whisper lokal · ${p.localModelId}"
        Engine.ANDROID -> "Android on-device"
        Engine.QWEN -> "Qwen3-ASR (eksperimental)"
        else -> "${p.engine.title} · ${p.modelOf(p.engine)}"
    }

    // ---------------------------------------------------------------- PCM

    private data class Segment(val pcm: ShortArray, val source: SourceApp?, val fromDevice: Boolean)

    private suspend fun runPcmPipeline(note: String? = null) {
        // Pilih model lokal yang benar-benar muat di RAM.
        var memoryNote: String? = null
        val modelPath: String?
        if (prefs.engine == Engine.LOCAL) {
            if (prefs.localModelId == "custom" && prefs.customModelPath != null) {
                modelPath = prefs.customModelPath
            } else {
                val choice = MemoryGuard.resolveLocalModel(this, prefs)
                    ?: throw IllegalStateException(
                        "Tidak ada model lokal yang bisa dipakai (${MemoryGuard.summary(this)}). " +
                            "Tutup aplikasi lain atau pakai model yang lebih kecil (Base Q5/Tiny)."
                    )
                if (!LocalModels.isInstalled(this, choice.id)) {
                    throw IllegalStateException("Berkas model tidak lengkap. Unduh ulang model lokal di Pengaturan.")
                }
                modelPath = if (id.notula.app.core.ModelPaths.isSafMode()) {
                    "saf://" + choice.id
                } else {
                    LocalModels.fileFor(this, choice.id)?.absolutePath
                }
                memoryNote = choice.note
                android.util.Log.d(
                    "MemoryGuard",
                    "preferred=${prefs.localModelId} chosen=${choice.id} avail=${MemoryGuard.info(this).availMb}MB"
                )
            }
        } else if (prefs.engine == Engine.QWEN) {
            val mem = MemoryGuard.info(this)
            if (mem.availMb < 2200 || mem.totalMb < 5500) {
                val localPrefs = prefs.copy(engine = Engine.LOCAL)
                val fallback = MemoryGuard.resolveLocalModel(this, localPrefs)
                    ?: throw IllegalStateException(
                        "RAM tidak cukup untuk Qwen (bebas ${mem.availMb} MB) dan tidak ada model Whisper " +
                            "yang muat. Tutup aplikasi lain."
                    )
                prefs = localPrefs
                modelPath = if (id.notula.app.core.ModelPaths.isSafMode()) {
                    "saf://" + fallback.id
                } else {
                    LocalModels.fileFor(this, fallback.id)?.absolutePath
                }
                memoryNote = "RAM tidak cukup untuk Qwen — memakai Whisper " +
                    (LocalModels.byId(fallback.id)?.title ?: fallback.id) + "."
            } else {
                modelPath = prefsStore.modelPath(prefs.engine)
            }
        } else {
            modelPath = prefsStore.modelPath(prefs.engine)
        }

        val local = EngineFactory.create(prefs, modelPath)
        engine = local
        memoryNote?.let { SessionBus.setNote(it) }
        SessionBus.running(
            note ?: memoryNote
            ?: if (prefs.mode == CaptureMode.MIC) "Mendengarkan mic…" else "Menunggu suara…"
        )

        val queue = Channel<Segment>(Channel.UNLIMITED)
        val failures = intArrayOf(0)
        val worker = scope.launch {
            // Pengenal pembicara dimuat di worker agar perekaman bisa mulai duluan.
            val speaker = if (prefs.speakerId) {
                runCatching { SpeakerIdentifier(this@CaptureService) }.getOrNull()?.also {
                    speakerRef = it
                    if (!it.hasModel) {
                        SessionBus.setNote(
                            "Penanda pria/wanita aktif. Unduh model pengenal suara di Pengaturan " +
                                "agar nama pembicara bisa dikenali."
                        )
                    }
                }
            } else null
            val diarizer = if (prefs.diarize) {
                SessionDiarizer(prefs.diarizeThreshold)
            } else null
            val batch = ArrayList<Segment>(4)
            var pending: Segment? = null
            while (true) {
                val first = pending ?: queue.receiveCatching().getOrNull() ?: break
                pending = null
                batch.clear()
                batch.add(first)
                var samples = first.pcm.size
                // Gabungkan potongan pendek (1–2 dtk) menjadi ±4–12 dtk supaya
                // Whisper tidak dipanggil untuk jendela 30 dtk berkali-kali.
                // Jangan campur sumber berbeda (mode Mic+aplikasi): embedding dan
                // label sumbernya harus untuk satu sumber saja.
                while (samples < 4 * 16000) {
                    val next = kotlinx.coroutines.withTimeoutOrNull(700) {
                        queue.receiveCatching().getOrNull()
                    } ?: break
                    if (next.source?.pkg != first.source?.pkg ||
                        next.fromDevice != first.fromDevice
                    ) {
                        pending = next
                        break
                    }
                    batch.add(next)
                    samples += next.pcm.size
                    if (samples >= 12 * 16000) break
                }

                if (MemoryGuard.info(this@CaptureService).availMb < 120) {
                    SessionBus.fail("RAM menipis — perekaman dihentikan agar HP tidak hang.")
                    shutdown("RAM menipis")
                    break
                }

                if (!running) break
                val merged = concat(batch.map { it.pcm }, samples)
                val seconds = "%.1f".format(Locale.US, merged.size / 16000f)
                if (running) SessionBus.status("Mentranskripsi ${seconds}s…")
                try {
                    val guess = speaker?.let {
                        runCatching { it.identify(toFloat(merged)) }.getOrNull()
                    }
                    val turn = guess?.let { g ->
                        diarizer?.let { d -> runCatching { d.assign(g) }.getOrNull() }
                    }
                    val text = local.transcribe(merged, 16000)
                    // Sesi bisa saja sudah dihentikan selagi transkripsi jalan.
                    if (!running) break
                    if (text.isNotBlank()) {
                        val out = Translator.process(text, prefs)
                        SessionBus.addLine(
                            text = out,
                            source = first.source,
                            engine = local.label,
                            speaker = turn?.name ?: guess?.name,
                            speakerGender = turn?.gender ?: guess?.gender,
                            speakerEmb = turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64,
                            speakerProfileId = turn?.profileId ?: guess?.profile?.id
                        )
                        failures[0] = 0
                    }
                } catch (t: Throwable) {
                    failures[0]++
                    val msg = when (t) {
                        is OutOfMemoryError -> {
                            if (prefs.engine == Engine.LOCAL) {
                                History.prefs.update {
                                    it.copy(rejectedModels = it.rejectedModels + prefs.localModelId)
                                }
                            }
                            "Model terlalu besar untuk RAM. Pilih model lokal yang lebih kecil."
                        }
                        else -> t.message ?: "Transkripsi gagal"
                    }
                    SessionBus.status(msg)
                    if (failures[0] >= 2) {
                        SessionBus.fail(msg)
                        shutdown(msg)
                        break
                    }
                    delay(1000)
                }
                if (running && queue.isEmpty) SessionBus.status("Mendengarkan…")
            }
        }

        val jobs = mutableListOf<Job>()
        val needsMic = prefs.mode != CaptureMode.DEVICE
        val needsDevice = prefs.mode != CaptureMode.MIC

        if (needsMic) {
            jobs += scope.launch {
                val detector = if (prefs.soundDetection && MemoryGuard.info(this@CaptureService).availMb > 250)
                    runCatching { SoundDetector(this@CaptureService, prefs.soundThreshold) }.getOrNull()
                else null
                try {
                    val rec = openMic() ?: throw IllegalStateException("Mic tidak bisa dibuka (dipakai aplikasi lain?)")
                    synchronized(records) { records += rec }
                    recordLoop(
                        rec, inputRate = 16000, stereo = false, fromDevice = false,
                        vad = VadSegmenter(16000), sound = detector
                    ) { pcm -> queue.send(Segment(pcm, SourceApp("", "Mikrofon"), false)) }
                } catch (t: Throwable) {
                    if (running) {
                        SessionBus.fail(t.message ?: "Mic gagal")
                        shutdown(t.message ?: "Mic gagal")
                    }
                } finally {
                    detector?.close()
                }
            }
        }

        if (needsDevice) {
            jobs += scope.launch {
                val detector = if (prefs.soundDetection && MemoryGuard.info(this@CaptureService).availMb > 250)
                    runCatching { SoundDetector(this@CaptureService, prefs.soundThreshold) }.getOrNull()
                else null
                try {
                    val opened = openDevice() ?: throw IllegalStateException(
                        "Audio aplikasi tidak bisa ditangkap. Pastikan izin diberikan dan aplikasi sumber mengizinkan rekaman."
                    )
                    val rec = opened.first
                    synchronized(records) { records += rec }
                    recordLoop(
                        rec, inputRate = 48000, stereo = opened.second, fromDevice = true,
                        vad = VadSegmenter(16000), sound = detector
                    ) { pcm ->
                        if (deviceAllowed()) {
                            val src = if (BuildConfig.PLAY) {
                                UsageTracker.currentSource(this@CaptureService)
                                    ?: id.notula.app.core.SourceApp("device", "Suara aplikasi")
                            } else {
                                Tracker.current()
                            }
                            queue.send(Segment(pcm, src, true))
                        }
                    }
                } catch (t: Throwable) {
                    if (running) {
                        SessionBus.fail(t.message ?: "Audio aplikasi gagal ditangkap")
                        shutdown(t.message ?: "Audio aplikasi gagal ditangkap")
                    }
                } finally {
                    detector?.close()
                }
            }
        }

        // Batas waktu: jangan biarkan satu pembaca audio / transkripsi yang
        // macet menahan service selamanya setelah sesi dihentikan.
        kotlinx.coroutines.withTimeoutOrNull(3_000) { jobs.forEach { it.join() } }
        queue.close()
        kotlinx.coroutines.withTimeoutOrNull(20_000) { worker.join() }
        if (running) shutdown("Selesai")
    }

    @SuppressLint("MissingPermission")
    private fun openMic(): AudioRecord? {
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return null
        return runCatching {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(min * 2, rate))
                .build()
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
    }

    @SuppressLint("MissingPermission")
    private fun openDevice(): Pair<AudioRecord, Boolean>? {
        // AudioPlaybackCaptureConfiguration butuh API 29 (Android 10)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val proj = projection ?: return null
        val rate = 48000
        fun build(channels: Int): AudioRecord? = runCatching {
            val cfg = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .build()
            val min = AudioRecord.getMinBufferSize(rate, channels, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) return null
            AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(cfg)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(rate)
                        .setChannelMask(channels)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(min * 2, rate))
                .build()
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }

        return build(AudioFormat.CHANNEL_IN_STEREO)?.let { it to true }
            ?: build(AudioFormat.CHANNEL_IN_MONO)?.let { it to false }
    }

    private fun deviceAllowed(): Boolean {
        if (BuildConfig.PLAY) {
            if (!prefs.filterApps || prefs.selectedApps.isEmpty()) return true
            // Tanpa akses penggunaan, penyaringan tidak bisa dilakukan:
            // jangan blokir audio secara diam-diam, biarkan lewat.
            val pkg = UsageTracker.currentPackage(this) ?: return true
            return prefs.selectedApps.contains(pkg)
        }
        if (!prefs.filterApps || prefs.selectedApps.isEmpty()) return true
        val pkg = Tracker.currentPackage() ?: return false
        return prefs.selectedApps.contains(pkg)
    }

    private suspend fun recordLoop(
        record: AudioRecord,
        inputRate: Int,
        stereo: Boolean,
        fromDevice: Boolean,
        vad: VadSegmenter,
        sound: SoundDetector? = null,
        emit: suspend (ShortArray) -> Unit
    ) = withContext(Dispatchers.Default) {
        val channels = if (stereo) 2 else 1
        val frame = 20 // ms
        val buffer = ShortArray(inputRate / 1000 * frame * channels)
        try {
            record.startRecording()
        } catch (t: Throwable) {
            throw IllegalStateException("Gagal mulai merekam: ${t.message}")
        }
        try {
            while (isActive && running) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) {
                    if (n < 0) delay(30)
                    continue
                }
                val snap = buffer.copyOf(n)
                val pcm16 = when {
                    stereo -> AudioUtil.stereoToMono16k(snap, n, inputRate)
                    inputRate != 16000 -> AudioUtil.monoTo16k(snap, inputRate)
                    else -> snap
                }
                if (pcm16.isEmpty()) continue

                val allowed = !fromDevice || deviceAllowed()
                if (!allowed) {
                    vad.reset()
                    Unit
                    continue
                }
                sound?.let { det ->
                    val offset = (System.currentTimeMillis() - startedAt).coerceAtLeast(0)
                    runCatching {
                        det.feed(pcm16, offset).forEach { (label, at) ->
                            SessionBus.addSound(label, at)
                        }
                    }
                }
                SessionBus.offerAmplitude(vad.level)
                val segment = vad.push(pcm16)
                if (segment != null && segment.size >= 1600) {
                    SessionBus.status("Memproses segmen…")
                    emit(segment)
                }
            }
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
            synchronized(records) { records.remove(record) }
        }
    }

    // ---------------------------------------------------------------- Android STT

    private suspend fun runAndroidSpeech() = withContext(Dispatchers.Main) {
        if (!SpeechRecognizer.isRecognitionAvailable(this@CaptureService)) {
            throw IllegalStateException("Pengenal suara Android tidak tersedia di perangkat ini")
        }
        val handler = Handler(Looper.getMainLooper())
        mainHandler = handler
        // Engine Android yang benar-benar offline bila perangkat punya
        // SpeechRecognizer on-device (Android 12+); selain itu recognizer
        // jaringan sistem. Locale memakai kode yang didukung provider
        // (cloudCode memetakan fil->tl, jv/su -> otomatis).
        val onDevice = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this@CaptureService) }
                .getOrDefault(false)
        val recognizer = if (onDevice) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this@CaptureService)
        } else {
            SpeechRecognizer.createSpeechRecognizer(this@CaptureService)
        }
        speech = recognizer
        android.util.Log.i("CaptureService", "AndroidSTT onDevice=$onDevice")

        var langCode = id.notula.app.core.LangCodes.cloudCode(prefs.language)
        var locale = if (langCode == null) Locale.getDefault() else Locale.forLanguageTag(langCode)
        var retriedWithDefaultLocale = false

        fun listen() {
            if (!running) return
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
            }
            runCatching { recognizer.startListening(i) }
        }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                SessionBus.running("Mendengarkan…")
            }

            override fun onRmsChanged(rmsdB: Float) {
                SessionBus.setAmplitude(((rmsdB + 2f) / 14f).coerceIn(0f, 1f))
            }

            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                SessionBus.status("Memproses…")
            }

            override fun onError(error: Int) {
                if (!running) return
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        // Jangan ulangi tanpa henti: gagalkan sesi dengan bersih.
                        val msg = "Izin mikrofon ditolak"
                        SessionBus.fail(msg)
                        scope.launch { shutdown(msg) }
                        return
                    }
                    SpeechRecognizer.ERROR_CLIENT ->
                        SessionBus.status("Pengenal suara terputus, menyambung ulang…")
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        SessionBus.status("Jaringan bermasalah, mencoba lagi…")
                        if (onDevice) {
                            handler.postDelayed({ listen() }, 1000)
                            return
                        }
                    }
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        SessionBus.running("Mendengarkan…")
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        SessionBus.status("Mesin sibuk, menunggu…")
                        handler.postDelayed({ listen() }, 1200)
                        return
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                        if (!retriedWithDefaultLocale) {
                            retriedWithDefaultLocale = true
                            locale = Locale.getDefault()
                            SessionBus.status("Bahasa tidak didukung perangkat, memakai bahasa perangkat…")
                            handler.postDelayed({ listen() }, 600)
                        } else {
                            SessionBus.status("Bahasa tidak didukung perangkat")
                            handler.postDelayed({ listen() }, 1500)
                        }
                        return
                    }
                    else -> SessionBus.status("Gagal mengenali (kode $error)")
                }
                handler.postDelayed({ listen() }, 450)
            }

            override fun onResults(results: android.os.Bundle?) {
                if (!running) return
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    SessionBus.addLine(text, SourceApp("", "Mikrofon"), "Android STT")
                }
                SessionBus.setInterim("")
                handler.postDelayed({ listen() }, 250)
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (!running) return
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                SessionBus.setInterim(text)
            }

            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })

        listen()

        // tahan coroutine tetap hidup sampai dihentikan
        while (running) delay(500)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!running) return
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            scope.launch {
                SessionBus.fail("Sistem membutuhkan RAM. Sesi dihentikan dengan aman.")
                shutdown("RAM menipis")
            }
        }
    }

    // ---------------------------------------------------------------- stop

    private fun toFloat(pcm: ShortArray): FloatArray {
        val out = FloatArray(pcm.size)
        for (i in pcm.indices) out[i] = pcm[i] / 32768f
        return out
    }

    private fun concat(parts: List<ShortArray>, total: Int): ShortArray {
        val out = ShortArray(total)
        var off = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, off, p.size)
            off += p.size
        }
        return out
    }

    @Synchronized
    private fun claimStop(): Boolean {
        if (!running) return false
        running = false
        return true
    }

    private suspend fun shutdown(reason: String) {
        if (!claimStop()) return
        android.util.Log.i("CaptureService", "berhenti: $reason")
        tearingDown = true
        // UI langsung tahu sesi sedang berhenti, jadi tombol Stop tidak lagi
        // terlihat macet ketika pembongkaran audio/native butuh waktu.
        SessionBus.stopping()

        // Semua langkah pembongkaran dibungkus: satu kegagalan (mis. AudioRecord
        // yang sudah dilepas) tidak boleh membuat UI tertahan di "Menghentikan…".
        runCatching {
            // SpeechRecognizer hanya boleh dipakai dari thread pembuatnya (main).
            // Dulu stopListening()/destroy() dipanggil dari thread Default saat
            // menekan Stop — penyebab utama aplikasi menggantung.
            val speechRef = speech
            speech = null
            mainHandler = null
            if (speechRef != null) {
                Handler(Looper.getMainLooper()).post {
                    runCatching { speechRef.stopListening() }
                    runCatching { speechRef.destroy() }
                }
            }

            val proj = projection
            projection = null
            if (proj != null) {
                Handler(Looper.getMainLooper()).post { runCatching { proj.stop() } }
            }

            // Cukup stop(): read() yang sedang menunggu langsung kembali dan
            // recordLoop yang melepas AudioRecord-nya. Dulu dua thread menutup
            // record yang sama (stop+release di sini DAN di recordLoop) sehingga
            // bisa macet di AudioFlinger.
            val open = synchronized(records) { records.toList() }
            open.forEach { r -> runCatching { r.stop() } }

            timerJob?.cancel()
            memoryJob?.cancel()
            runCatching { speakerRef?.close() }
            speakerRef = null
            // close() engine tidak lagi menunggu transkripsi: sumber daya native
            // dibebaskan oleh transcribe yang sedang jalan (cegah hang/crash).
            runCatching { engine?.close() }
            engine = null
            wakeLock?.let { runCatching { if (it.isHeld) it.release() } }
            wakeLock = null
        }
        runCatching { persistSession() }
        SessionBus.stop(keepError = SessionBus.status.value == CaptureStatus.ERROR)
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        tearingDown = false
        stopSelf()
    }

    private suspend fun persistSession() {        if (saved) return
        val lines = SessionBus.lines.value
        if (lines.isEmpty()) return
        saved = true
        runCatching {
            History.store.save(
                Session(
                    id = UUID.randomUUID().toString(),
                    startedAt = startedAt,
                    endedAt = System.currentTimeMillis(),
                    lines = lines
                )
            )
        }
    }

    override fun onDestroy() {
        running = false
        runCatching { speech?.destroy() }
        // Hanya stop(): pelepasan AudioRecord tetap di recordLoop (finally) agar
        // tidak ada dua thread yang menutup objek yang sama.
        val open = synchronized(records) { records.toList() }
        open.forEach { r -> runCatching { r.stop() } }
        runCatching { projection?.stop() }
        wakeLock?.let { runCatching { if (it.isHeld) it.release() } }
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notif

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.channel_capture),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    setShowBadge(false)
                    description = "Menampilkan status perekaman Notula"
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 2,
            Intent(this, CaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_wave)
            .setContentTitle("Notula sedang mendengarkan")
            .setContentText("Ketuk untuk membuka transkrip")
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Berhenti", stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}

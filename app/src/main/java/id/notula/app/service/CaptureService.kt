package id.notula.app.service

import id.notula.app.stt.SpeechEnhancer
import id.notula.app.stt.DenoiseModel
import kotlinx.coroutines.async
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
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.app.Service
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import id.notula.app.MainActivity
import id.notula.app.NotulaApp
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
import id.notula.app.core.TranscriptLine
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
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

        fun start(context: Context, projectionCode: Int = 0, projectionData: Intent? = null): Result<Unit> {
            // Validasi prasyarat SEBELUM startForegroundService: service yang
            // dimulai sebagai FGS wajib memanggil startForeground sebelum
            // berhenti, jadi kegagalan izin/mode dicegah di pemanggil.
            val snap = runCatching { History.prefs.prefs }.getOrNull()
            if (snap != null) {
                val needsMic = snap.mode != CaptureMode.DEVICE
                val needsDevice = snap.mode != CaptureMode.MIC
                if (needsMic && context.checkSelfPermission(
                        android.Manifest.permission.RECORD_AUDIO
                    ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    return Result.failure(IllegalStateException(UiText.micPermissionRevoked))
                }
                if (needsDevice) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        return Result.failure(IllegalStateException(UiText.appAudioNeedsAndroid10))
                    }
                    if (projectionData == null) {
                        return Result.failure(IllegalStateException(UiText.appAudioPermissionMissing))
                    }
                }
            }
            val i = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CODE, projectionCode)
                projectionData?.let { putExtra(EXTRA_DATA, it) }
            }
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(i)
                } else {
                    context.startService(i)
                }
            }
        }

        fun stop(context: Context) {
            // startService dari latar belakang bisa melempar
            // IllegalStateException (mis. dari overlay saat service mati).
            // Cadangannya stopService: onDestroy melakukan pembersihan penuh.
            val i = Intent(context, CaptureService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(i) }
                .onFailure { runCatching { context.stopService(i) } }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var activeLocalModelId: String? = null
    @Volatile private var prefs: Prefs = Prefs()
    @Volatile private var engine: SttEngine? = null
    @Volatile private var speakerRef: SpeakerIdentifier? = null
    @Volatile private var enhancer: SpeechEnhancer? = null
    @Volatile private var denoiseHandle: DenoiseModel.Opened? = null
    @Volatile private var projection: MediaProjection? = null
    @Volatile private var projectionCallback: MediaProjection.Callback? = null
    @Volatile private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var speech: SpeechRecognizer? = null
    @Volatile private var mainHandler: Handler? = null
    @Volatile private var timerJob: Job? = null
    @Volatile private var memoryJob: Job? = null
    @Volatile private var pipelineJob: Job? = null
    @Volatile private var workerJob: Job? = null
    @Volatile private var warmupJob: Job? = null
    private val records = mutableListOf<AudioRecord>()

    /** State machine sesi: transisi hanya di bawah [stateLock]. */
    private enum class State { IDLE, RUNNING, STOPPING }
    private val stateLock = Any()
    @Volatile private var state = State.IDLE
    @Volatile private var running = false
    /** START yang datang saat STOPPING: dijalankan sesudah pembongkaran. */
    private var pendingStart: Intent? = null
    @Volatile private var startedAt = 0L
    @Volatile private var startedElapsed = 0L
    @Volatile private var activeToken = 0L
    private val saved = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val idle = synchronized(stateLock) { state == State.IDLE }
                if (idle) stopSelf() else scope.launch { shutdown("Dihentikan") }
                return START_NOT_STICKY
            }
            else -> startSession(intent)
        }
        return START_NOT_STICKY
    }

    /** Tipe FGS sesuai mode di prefs saat ini. */
    private fun foregroundTypes(p: Prefs): Int =
        safeForegroundTypes(p, micGranted = true, hasProjection = true)

    /** Hanya sertakan tipe FGS yang izin/konsennya benar-benar tersedia. */
    private fun safeForegroundTypes(
        p: Prefs,
        micGranted: Boolean,
        hasProjection: Boolean
    ): Int {
        val needsMic = p.mode != CaptureMode.DEVICE
        val needsDevice = p.mode != CaptureMode.MIC
        var types = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && needsMic && micGranted) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && needsDevice && hasProjection) {
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        }
        return types
    }

    private fun startForegroundSafe(types: Int) {
        runCatching {
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(), types
            )
        }
    }

    // ---------------------------------------------------------------- start

    @SuppressLint("MissingPermission")
    private fun startSession(intent: Intent?) {
        // Klaim state DULU sebelum menyentuh prefs sesi yang sedang berjalan.
        synchronized(stateLock) {
            when (state) {
                State.RUNNING -> {
                    // START ganda saat sesi jalan: penuhi kontrak FGS tanpa
                    // mengubah prefs sesi aktif atau memicu error.
                    val micOk = checkSelfPermission(
                        android.Manifest.permission.RECORD_AUDIO
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    startForegroundSafe(safeForegroundTypes(prefs, micOk, projection != null))
                    return
                }
                State.STOPPING -> {
                    // Intent START datang lewat startForegroundService(): wajib
                    // memanggil startForeground dalam batas 5 detik walau sesi
                    // lama masih dibongkar. Pakai tipe yang izinnya masih ada.
                    val fresh = History.prefs.prefs
                    val micOk = checkSelfPermission(
                        android.Manifest.permission.RECORD_AUDIO
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    val hasProj = intent?.extras?.containsKey(EXTRA_DATA) == true
                    startForegroundSafe(safeForegroundTypes(fresh, micOk, hasProj))
                    pendingStart = intent
                    return
                }
                State.IDLE -> {
                    state = State.RUNNING
                    running = true
                }
            }
        }
        val nextPrefs = History.prefs.prefs
        val needsMic = nextPrefs.mode != CaptureMode.DEVICE
        val needsDevice = nextPrefs.mode != CaptureMode.MIC
        fun abortBeforeForeground(message: String, hasProjection: Boolean = false) {
            // Kontrak startForegroundService(): wajib panggil startForeground
            // dulu walau sesi langsung dibatalkan, tanpa tipe yang izinnya tidak ada.
            val micOk = checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            startForegroundSafe(safeForegroundTypes(nextPrefs, micOk, hasProjection))
            // Hanya tulis ke SessionBus bila tidak ada sesi lain (FileJob/tugas
            // model); jangan menimpa status sesi yang sedang berjalan.
            if (SessionBus.tryStart(engineTitle(nextPrefs), null)) {
                SessionBus.fail(message)
            }
            synchronized(stateLock) {
                state = State.IDLE
                running = false
            }
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            stopSelf()
        }
        if (needsMic && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            abortBeforeForeground(UiText.micPermissionRevoked)
            return
        }
        var projectionCode = 0
        var projectionData: Intent? = null
        if (needsDevice) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                abortBeforeForeground(UiText.appAudioNeedsAndroid10)
                return
            }
            projectionCode = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
            projectionData = if (Build.VERSION.SDK_INT >= 33) {
                intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
            } else {
                @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
            }
            if (projectionData == null) {
                abortBeforeForeground(UiText.appAudioPermissionMissing)
                return
            }
        }
        try {
            val micOk = checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            ServiceCompat.startForeground(
                this, NOTIF_ID, buildNotification(),
                safeForegroundTypes(nextPrefs, micOk, projectionData != null)
            )
        } catch (t: Throwable) {
            val msg = if (t is SecurityException && needsMic &&
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) UiText.micPermissionRevoked
            else if (t is SecurityException && needsDevice) UiText.appAudioPermissionMissing
            else UiText.failStartBackground(t.message)
            if (SessionBus.tryStart(engineTitle(nextPrefs), null)) SessionBus.fail(msg)
            synchronized(stateLock) {
                state = State.IDLE
                running = false
            }
            stopSelf()
            return
        }
        prefs = nextPrefs
        activeLocalModelId = null
        val resolved = EngineResolver.resolve(this, prefs)
        val fallbackNote = resolved.message
        if (resolved.engine != prefs.engine) {
            prefs = prefs.copy(engine = resolved.engine)
        }
        // Klaim bus secara atomik; jangan pernah menimpa sesi lain yang
        // sedang berjalan (FileJob/benchmark/tuner) atau memulai sesi ganda.
        val sessionToken = SessionBus.tryStartToken(engineTitle(prefs), fallbackNote)
        if (sessionToken == 0L) {
            synchronized(stateLock) {
                state = State.IDLE
                running = false
            }
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            stopSelf()
            return
        }
        startedAt = System.currentTimeMillis()
        startedElapsed = SystemClock.elapsedRealtime()
        activeToken = sessionToken
        saved.set(false)

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Notula:capture").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }

        timerJob = scope.launch {
            while (isActive && running) {
                SessionBus.setElapsed(SystemClock.elapsedRealtime() - startedElapsed, token = sessionToken)
                delay(500)
            }
        }

        // Pantau RAM; hentikan dengan rapi sebelum sistem membunuh aplikasi.
        memoryJob = scope.launch {
            while (isActive && running) {
                delay(4_000)
                val mem = MemoryGuard.info(this@CaptureService)
                if (mem.availMb < 200) {
                    SessionBus.fail(UiText.lowRamStop(mem.availMb), token = sessionToken)
                    shutdown("RAM menipis")
                    break
                }
            }
        }

        if (needsDevice) {
            val data = projectionData ?: return
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = runCatching { mgr.getMediaProjection(projectionCode, data) }.getOrNull()
            if (projection == null) {
                SessionBus.fail(UiText.appAudioStartFailed, token = sessionToken)
                scope.launch { shutdown(UiText.appAudioStartFailed) }
                return
            }
            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (running) {
                        SessionBus.fail(UiText.appAudioStoppedBySystem, token = sessionToken)
                        scope.launch { shutdown(UiText.appAudioStoppedBySystem) }
                    }
                }
            }
            projectionCallback = cb
            projection?.registerCallback(cb, Handler(Looper.getMainLooper()))
        }

        pipelineJob = scope.launch {
            try {
                if (prefs.engine == Engine.ANDROID) {
                    if (needsDevice) {
                        throw IllegalStateException(
                            UiText.androidEngineMicOnly
                        )
                    }
                    if (prefs.denoise) SessionBus.setNote(UiText.denoiseNotForAndroid)
                    if (prefs.micGain != 1f) SessionBus.setNote(UiText.micGainNotForAndroid)
                    SessionBus.running(fallbackNote ?: UiText.listeningMic)
                    runAndroidSpeech(sessionToken)
                } else {
                    runPcmPipeline(fallbackNote, sessionToken)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (running) {
                    SessionBus.fail(t.message ?: UiText.unexpectedError, token = sessionToken)
                    shutdown(t.message ?: UiText.unexpectedError)
                }
            }
        }
    }

    private fun engineTitle(p: Prefs): String = when (p.engine) {
        Engine.LOCAL -> UiText.localWhisperWithModel(p.localModelId)
        Engine.ANDROID -> UiText.androidEngineTitle
        Engine.QWEN -> UiText.qwenEngineLabel
        else -> "${UiText.engineTitle(p.engine)} · ${p.modelOf(p.engine)}"
    }

    // ---------------------------------------------------------------- PCM

    private data class Segment(
        val pcm: ShortArray,
        val source: SourceApp?,
        val fromDevice: Boolean,
        val capturedAtMs: Long = SystemClock.elapsedRealtime()
    )

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun runPcmPipeline(note: String? = null, token: Long) {
        if (prefs.mode != CaptureMode.MIC && prefs.filterApps &&
            prefs.selectedApps.isNotEmpty() && !UsageTracker.hasAccess(this)
        ) {
            throw IllegalStateException(UiText.usageAccessRequiredForFilter)
        }
        // Pilih model lokal yang benar-benar muat di RAM.
        var memoryNote: String? = null
        val modelPath: String?
        if (prefs.engine == Engine.LOCAL) {
            if (prefs.localModelId == "custom" && prefs.customModelPath != null) {
                modelPath = prefs.customModelPath
                activeLocalModelId = "custom"
            } else {
                val choice = MemoryGuard.resolveLocalModel(this, prefs)
                    ?: throw IllegalStateException(
                        UiText.noLocalModel(MemoryGuard.summary(this))
                    )
                activeLocalModelId = choice.id
                SessionBus.setEngineLabel(engineTitle(prefs.copy(localModelId = choice.id)))
                if (!LocalModels.isInstalled(this, choice.id)) {
                    throw IllegalStateException(UiText.modelIncomplete)
                }
                modelPath = if (id.notula.app.core.ModelPaths.isSafMode()) {
                    "saf://" + choice.id
                } else {
                    LocalModels.fileFor(this, choice.id)?.absolutePath
                }
                memoryNote = choice.note
            }
        } else if (prefs.engine == Engine.QWEN) {
            val mem = MemoryGuard.info(this)
            if (!MemoryGuard.canRunQwen(this, prefs)) {
                val localPrefs = prefs.copy(engine = Engine.LOCAL)
                val fallback = MemoryGuard.resolveLocalModel(this, localPrefs)
                    ?.takeIf { LocalModels.isInstalled(this, it.id) }
                    ?: throw IllegalStateException(
                        UiText.qwenLowRam(mem.availMb)
                    )
                prefs = localPrefs
                activeLocalModelId = fallback.id
                SessionBus.setEngineLabel(engineTitle(localPrefs.copy(localModelId = fallback.id)))
                modelPath = if (id.notula.app.core.ModelPaths.isSafMode()) {
                    "saf://" + fallback.id
                } else {
                    LocalModels.fileFor(this, fallback.id)?.absolutePath
                }
                memoryNote = UiText.qwenFallbackWhisper(
                    LocalModels.byId(fallback.id)?.title ?: fallback.id
                )
            } else {
                modelPath = History.prefs.modelPath(prefs.engine)
            }
        } else {
            modelPath = History.prefs.modelPath(prefs.engine)
        }

        val local = EngineFactory.create(prefs, modelPath)
        val engineInstalled = synchronized(stateLock) {
            if (!running) false else { engine = local; true }
        }
        if (!engineInstalled) {
            runCatching { local.close() }
            return
        }
        memoryNote?.let { SessionBus.setNote(it) }
        // Pengurang derau eksperimental (model GTCRN diunduh terpisah).
        if (prefs.denoise) {
            val handle = DenoiseModel.open(this, prefs.denoiseModel)
            if (handle == null) {
                SessionBus.setNote(UiText.denoiseModelMissing)
            } else {
                val enh = runCatching { SpeechEnhancer(prefs.denoiseModel, handle.paths) }.getOrNull()
                if (enh?.available == true) {
                    val enhInstalled = synchronized(stateLock) {
                        if (!running) false else {
                            enhancer = enh
                            denoiseHandle = handle
                            true
                        }
                    }
                    if (!enhInstalled) {
                        runCatching { enh.close() }
                        runCatching { handle.close() }
                        return
                    }
                } else {
                    runCatching { enh?.close() }
                    runCatching { handle.close() }
                    SessionBus.setNote(UiText.denoiseUnavailable)
                }
            }
        }
        val readyStatus = note ?: memoryNote
            ?: if (prefs.mode == CaptureMode.MIC) UiText.listeningMic else UiStrings.s172
        val loadingText = UiText.loadingLocalModel
        // Model lokal dimuat di awal sesi (di latar belakang) supaya tidak
        // diam-diam "tidak merespons" saat pengguna mulai berbicara.
        val needsWarmup = prefs.engine == Engine.LOCAL || prefs.engine == Engine.QWEN
        // Kembalikan pesan error (atau null bila sukses); JANGAN memanggil
        // shutdown() dari dalam Deferred ini agar tidak deadlock dengan
        // worker yang menunggu warmup.await().
        val warmup: Deferred<String?>? = if (needsWarmup) scope.async(start = CoroutineStart.LAZY) {
            runCatching { local.warmUp() }
                .exceptionOrNull()
                ?.let { it.message ?: UiText.whisperLoadFailed }
        } else null
        if (warmup != null) {
            val warmupInstalled = synchronized(stateLock) {
                if (!running) false else { warmupJob = warmup; true }
            }
            if (!warmupInstalled) {
                warmup.cancel()
                return
            }
            warmup.start()
        } else {
            warmupJob = null
        }
        SessionBus.running(if (warmup != null) loadingText else readyStatus)
        if (warmup != null) {
            scope.launch {
                val err = runCatching { warmup.await() }.getOrNull()
                // Token mencegah observer sesi lama mematikan/menimpa sesi baru.
                val current = running && SessionBus.currentEpoch() == token
                if (err != null) {
                    if (current) {
                        SessionBus.fail(err, token)
                        shutdown(err)
                    }
                } else if (current && SessionBus.statusText.value == loadingText) {
                    SessionBus.status(readyStatus, token)
                }
            }
        }

        // Terbatas: transkripsi lebih lambat dari real-time tidak menumpuk
        // PCM tanpa batas sampai OOM. Segmen tertua dibuang; pengirim
        // memberi sinyal ke UI lewat trySend yang gagal (lihat emit di bawah).
        val queue = Channel<Segment>(
            capacity = 16,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
            onUndeliveredElement = { if (running) SessionBus.status(UiText.busyWaiting) }
        )
        val failures = intArrayOf(0)
        val worker = scope.launch(start = CoroutineStart.LAZY) {
            // Tunggu model selesai dimuat sebelum memproses segmen pertama.
            val warmupError = warmup?.let { runCatching { it.await() }.getOrNull() }
            if (warmupError != null) {
                if (running) {
                    SessionBus.fail(warmupError, token = token)
                    shutdown(warmupError)
                }
                return@launch
            }
            if (!running) return@launch
            // Pengenal pembicara dimuat di worker agar perekaman bisa mulai duluan.
            val speaker = if (prefs.speakerId || prefs.diarize) {
                val candidate = runCatching { SpeakerIdentifier(this@CaptureService) }.getOrNull()
                if (candidate != null) {
                    val installed = synchronized(stateLock) {
                        if (!running) false else { speakerRef = candidate; true }
                    }
                    if (!installed) {
                        runCatching { candidate.close() }
                        return@launch
                    }
                    if (!candidate.hasModel) {
                        SessionBus.setNote(UiText.speakerModelHint)
                    }
                }
                candidate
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
                    SessionBus.fail(UiText.lowRamStopped, token = token)
                    shutdown("RAM menipis")
                    break
                }

                if (!running) break
                val merged = concat(batch.map { it.pcm }, samples)
                val seconds = "%.1f".format(Locale.US, merged.size / 16000f)
                if (running) SessionBus.status(UiText.transcribing(seconds))
                try {
                    // Bersihkan derau sebelum pengenal pembicara & transkripsi.
                    if (enhancer != null && running) SessionBus.status(UiText.reducingNoise)
                    val audio = enhancer?.let { e ->
                        runCatching { e.process(merged) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: merged
                    } ?: merged
                    if (enhancer != null && running) SessionBus.status(UiText.transcribing(seconds))
                    val text = local.transcribe(audio, 16000)
                    // Sesi bisa saja sudah dihentikan selagi transkripsi jalan.
                    if (!running) break
                    if (text.isNotBlank()) {
                        val guess = speaker?.let {
                            runCatching {
                                it.identify(toFloat(audio), useRegisteredProfiles = prefs.speakerId)
                            }.getOrNull()
                        }
                        val turn = guess?.let { g ->
                            diarizer?.let { d -> runCatching { d.assign(g) }.getOrNull() }
                        }
                        val out = Translator.process(text, prefs)
                        SessionBus.addLine(
                            text = out,
                            source = first.source,
                            engine = local.label,
                            audioOffsetMs = (first.capturedAtMs - startedElapsed).coerceAtLeast(0),
                            speaker = if (prefs.speakerId) turn?.name ?: guess?.name else turn?.name,
                            speakerGender = if (prefs.speakerId) turn?.gender ?: guess?.gender else turn?.gender,
                            speakerEmb = if (prefs.speakerId || prefs.diarize)
                                turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64 else null,
                            speakerProfileId = when {
                                prefs.speakerId -> turn?.profileId ?: guess?.profile?.id
                                prefs.diarize -> turn?.profileId
                                else -> null
                            },
                            token = token
                        )
                        failures[0] = 0
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    if (!running) break
                    failures[0]++
                    val msg = when (t) {
                        is OutOfMemoryError -> {
                            if (prefs.engine == Engine.LOCAL) {
                                val badId = activeLocalModelId ?: prefs.localModelId
                                History.prefs.update {
                                    it.copy(rejectedModels = it.rejectedModels + badId)
                                }
                            }
                            UiText.modelTooBig
                        }
                        else -> t.message ?: UiText.transcriptionFailed
                    }
                    SessionBus.status(msg)
                    if (failures[0] >= 2) {
                        SessionBus.fail(msg, token = token)
                        shutdown(msg)
                        break
                    }
                    delay(1000)
                }
                if (running && queue.isEmpty) SessionBus.status(UiStrings.s169)
            }
        }

        val workerInstalled = synchronized(stateLock) {
            if (!running) false else { workerJob = worker; true }
        }
        if (!workerInstalled) {
            worker.cancel()
            return
        }
        worker.start()
        val jobs = mutableListOf<Job>()
        val needsMic = prefs.mode != CaptureMode.DEVICE
        val needsDevice = prefs.mode != CaptureMode.MIC

        // Satu SoundDetector bersama (mode DUAL tidak memuat YAMNet dua kali).
        // feed() disinkronkan karena dipanggil dari dua recordLoop.
        val sharedDetector = if (prefs.soundDetection &&
            MemoryGuard.info(this@CaptureService).availMb > 250
        ) runCatching {
            SoundDetector(this@CaptureService, prefs.soundThreshold, UiText.soundLabelLanguage(prefs))
        }.getOrNull() else null
        try {
        val detectorLock = Any()

        fun offer(segment: Segment) {
            queue.trySend(segment)
        }

        if (needsMic) {
            jobs += scope.launch {
                try {
                    val rec = openMic() ?: throw IllegalStateException(UiText.micOpenFailed)
                    synchronized(records) { records += rec }
                    recordLoop(
                        rec, inputRate = 16000, stereo = false, fromDevice = false,
                        vad = VadSegmenter(16000),
                        sound = if (prefs.mode == CaptureMode.DUAL) null else sharedDetector,
                        detectorLock = detectorLock, micGain = prefs.micGain, token = token
                    ) { pcm ->
                        offer(
                            Segment(
                                pcm, SourceApp("", UiText.microphone), false,
                                capturedAtMs = SystemClock.elapsedRealtime() -
                                    pcm.size * 1000L / 16000L
                            )
                        )
                    }
                } catch (t: Throwable) {
                    if (running) {
                        SessionBus.fail(t.message ?: UiText.micFailed, token = token)
                        shutdown(t.message ?: UiText.micFailed)
                    }
                }
            }
        }

        if (needsDevice) {
            jobs += scope.launch {
                try {
                    val opened = openDevice() ?: throw IllegalStateException(
                        UiText.appAudioOpenFailed
                    )
                    val rec = opened.first
                    synchronized(records) { records += rec }
                    recordLoop(
                        rec, inputRate = 48000, stereo = opened.second, fromDevice = true,
                        vad = VadSegmenter(16000), sound = sharedDetector,
                        detectorLock = detectorLock, token = token
                    ) { pcm ->
                        if (deviceAllowed()) {
                            val src = UsageTracker.currentSource(this@CaptureService)
                                ?: SourceApp("device", UiText.appAudioSourceLabel)
                            offer(
                                Segment(
                                    pcm, src, true,
                                    capturedAtMs = SystemClock.elapsedRealtime() -
                                        pcm.size * 1000L / 16000L
                                )
                            )
                        }
                    }
                } catch (t: Throwable) {
                    if (running) {
                        SessionBus.fail(t.message ?: UiText.appAudioCaptureFailed, token = token)
                        shutdown(t.message ?: UiText.appAudioCaptureFailed)
                    }
                }
            }
        }

        // Tunggu pembaca audio selesai (selama sesi berjalan). JANGAN diberi
        // timeout di sini: timeout membuat sesi berhenti sendiri setelah 3 dtk.
            jobs.forEach { it.join() }
            queue.close()
            kotlinx.coroutines.withTimeoutOrNull(20_000) { worker.join() }
            if (running) shutdown(UiText.sessionFinished)
        } finally {
            runCatching { sharedDetector?.close() }
        }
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
        }.getOrNull()?.also {
            if (it.state != AudioRecord.STATE_INITIALIZED) runCatching { it.release() }
        }?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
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
        }.getOrNull()?.also {
            if (it.state != AudioRecord.STATE_INITIALIZED) runCatching { it.release() }
        }?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }

        return build(AudioFormat.CHANNEL_IN_STEREO)?.let { it to true }
            ?: build(AudioFormat.CHANNEL_IN_MONO)?.let { it to false }
    }

    private fun deviceAllowed(): Boolean {
        if (!prefs.filterApps || prefs.selectedApps.isEmpty()) return true
        // Fail-closed: tanpa paket foreground yang terverifikasi (Usage Access
        // dicabut, layar mati, launcher), jangan rekam audio aplikasi yang
        // mungkin tidak ada di allowlist.
        val pkg = UsageTracker.currentPackage(this) ?: return false
        return prefs.selectedApps.contains(pkg)
    }

    private suspend fun recordLoop(
        record: AudioRecord,
        inputRate: Int,
        stereo: Boolean,
        fromDevice: Boolean,
        vad: VadSegmenter,
        sound: SoundDetector? = null,
        detectorLock: Any = Any(),
        micGain: Float = 1f,
        token: Long,
        emit: (ShortArray) -> Unit
    ) = withContext(Dispatchers.IO) {
        val channels = if (stereo) 2 else 1
        val frame = 20 // ms
        val buffer = ShortArray(inputRate / 1000 * frame * channels)
        try {
            if (!running) return@withContext
            try {
                record.startRecording()
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                throw IllegalStateException(UiText.recordStartFailed(t.message), t)
            }
            var consecutiveReadErrors = 0
            while (isActive && running) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) {
                    if (n < 0) {
                        consecutiveReadErrors++
                        if (n == AudioRecord.ERROR_DEAD_OBJECT ||
                            n == AudioRecord.ERROR_INVALID_OPERATION ||
                            consecutiveReadErrors >= 8
                        ) {
                            throw IllegalStateException(UiText.recordReadFailed(n))
                        }
                        delay(30)
                    } else {
                        delay(5)
                    }
                    continue
                }
                consecutiveReadErrors = 0
                val snap = buffer.copyOf(n)
                val pcmRaw = when {
                    stereo -> AudioUtil.stereoToMono16k(snap, n, inputRate)
                    inputRate != 16000 -> AudioUtil.monoTo16k(snap, inputRate)
                    else -> snap
                }
                val pcm16 = if (!fromDevice && micGain != 1f) {
                    AudioUtil.applyGain(pcmRaw, micGain)
                } else pcmRaw
                if (pcm16.isEmpty()) continue

                val allowed = !fromDevice || deviceAllowed()
                if (!allowed) {
                    vad.reset()
                    SessionBus.pushWave(0f)
                    continue
                }
                sound?.let { det ->
                    val offset = (SystemClock.elapsedRealtime() - startedElapsed).coerceAtLeast(0)
                    runCatching {
                        synchronized(detectorLock) { det.feed(pcm16, offset) }
                            .forEach { (label, at) -> SessionBus.addSound(label, at, token) }
                    }
                }
                val segment = vad.push(pcm16)
                SessionBus.offerAmplitude(vad.level)
                SessionBus.pushWave(vad.instantLevel)
                if (segment != null && segment.size >= 1600) {
                    SessionBus.status(UiText.processingSegment)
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

    private suspend fun runAndroidSpeech(token: Long) = withContext(Dispatchers.Main) {
        if (!running) return@withContext
        if (!SpeechRecognizer.isRecognitionAvailable(this@CaptureService)) {
            throw IllegalStateException(UiText.androidUnavailable)
        }
        val handler = Handler(Looper.getMainLooper())
        mainHandler = handler
        // Hanya recognizer on-device (offline). Jangan pernah jatuh ke
        // SpeechRecognizer jaringan yang mengirim audio mikrofon ke cloud.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            !EngineResolver.isAndroidOnDeviceAvailable(this@CaptureService)
        ) {
            throw IllegalStateException(UiText.androidUnavailable)
        }
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this@CaptureService)
        speech = recognizer
        val textChannel = Channel<Pair<String, Long>>(capacity = 32)
        val translateJob = scope.launch(Dispatchers.Default) {
            for ((text, capturedAt) in textChannel) {
                val out = try {
                    Translator.process(text, prefs)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    text
                }
                SessionBus.addLine(
                    out, SourceApp("", UiText.microphone), "Android STT",
                    audioOffsetMs = (capturedAt - startedElapsed).coerceAtLeast(0),
                    token = token
                )
            }
        }
        try {

        val explicitLanguage = !id.notula.app.core.LangCodes.isAuto(prefs.language)
        var localeTag = id.notula.app.core.LangCodes.androidLocaleTag(prefs.language)
        val languageLabel = id.notula.app.core.LangCodes.qwenName(prefs.language)
            ?: prefs.language.uppercase(Locale.US)
        var triedBaseTag = false
        var preflightDone = false
        // Anggaran retry error persisten: tanpa batas, error permanen
        // menguras baterai dan menahan WakeLock berjam-jam.
        var consecutiveErrors = 0
        lateinit var listen: () -> Unit
        lateinit var listenRunnable: Runnable
        fun scheduleListen(delayMs: Long) {
            handler.removeCallbacks(listenRunnable)
            handler.postDelayed(listenRunnable, delayMs)
        }
        fun failLanguage(msg: String) {
            handler.removeCallbacks(listenRunnable)
            SessionBus.fail(msg, token = token)
            scope.launch { shutdown(msg) }
        }
        fun retryOrFail(msg: String, baseDelayMs: Long) {
            consecutiveErrors++
            if (consecutiveErrors > 5) {
                handler.removeCallbacks(listenRunnable)
                SessionBus.fail(msg, token = token)
                scope.launch { shutdown(msg) }
            } else {
                val backoff = minOf(baseDelayMs shl (consecutiveErrors - 1), 5_000L)
                scheduleListen(backoff)
            }
        }
        @Suppress("DEPRECATION")
        fun listenIntent(tag: String): Intent =
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
            }

        listen = listen@{
            if (!running) return@listen
            val i = listenIntent(localeTag)
            runCatching { recognizer.startListening(i) }.onFailure {
                retryOrFail(UiText.recognizerLost, 600)
            }
        }
        listenRunnable = Runnable { listen() }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                SessionBus.running(UiStrings.s169)
            }

            override fun onRmsChanged(rmsdB: Float) {
                val v = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                SessionBus.setAmplitude(v)
                SessionBus.pushWave(v)
            }

            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                SessionBus.status(UiText.processing)
            }

            override fun onError(error: Int) {
                if (!running) return
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        val msg = UiText.micDenied
                        SessionBus.fail(msg, token = token)
                        scope.launch { shutdown(msg) }
                    }
                    // Hening biasa bukan error persisten: dengarkan lagi.
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        SessionBus.running(UiStrings.s169)
                        scheduleListen(450)
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                        if (!triedBaseTag && localeTag.contains('-')) {
                            // Coba tag bahasa dasar ("id") sebelum menyerah.
                            triedBaseTag = true
                            localeTag = localeTag.substringBefore('-')
                            scheduleListen(300)
                        } else {
                            failLanguage(UiText.languageUnsupportedFor(languageLabel))
                        }
                    }
                    SpeechRecognizer.ERROR_CLIENT -> {
                        SessionBus.status(UiText.recognizerLost)
                        retryOrFail(UiText.recognizerLost, 450)
                    }
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        SessionBus.status(UiText.networkProblem)
                        retryOrFail(UiText.networkProblem, 1000)
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        SessionBus.status(UiText.busyWaiting)
                        retryOrFail(UiText.busyWaiting, 1200)
                    }
                    else -> {
                        val msg = UiText.recognizeFailed(error)
                        SessionBus.status(msg)
                        retryOrFail(msg, 450)
                    }
                }
            }

            override fun onResults(results: android.os.Bundle?) {
                if (!running) return
                consecutiveErrors = 0
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    val capturedAt = SystemClock.elapsedRealtime()
                    // Urutan terjaga: satu consumer berurutan untuk semua hasil.
                    // Channel.trySend() TIDAK melempar saat penuh; periksa hasilnya.
                    val queued = textChannel.trySend(text to capturedAt).isSuccess
                    if (!queued && running) SessionBus.status(UiText.busyWaiting)
                }
                SessionBus.setInterim("", token)
                scheduleListen(250)
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (!running) return
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                SessionBus.setInterim(text, token)
            }

            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })

        // API 33+: cek dukungan bahasa on-device dan unduh model bahasa bila
        // tersedia; jangan diam-diam jatuh ke bahasa perangkat (Inggris).
        fun beginListening() {
            if (!running) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && explicitLanguage) {
                val executor = java.util.concurrent.Executor { command -> handler.post(command) }
                val checkIntent = listenIntent(localeTag)
                runCatching {
                    recognizer.checkRecognitionSupport(
                        checkIntent, executor,
                        object : android.speech.RecognitionSupportCallback {
                            override fun onError(error: Int) {
                                if (!running || preflightDone) return
                                preflightDone = true
                                failLanguage(
                                    if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                        error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                                    ) UiText.languageUnsupportedFor(languageLabel)
                                    else UiText.recognizeFailed(error)
                                )
                            }

                            override fun onSupportResult(
                                support: android.speech.RecognitionSupport
                            ) {
                                if (!running || preflightDone) return
                                preflightDone = true
                                fun langBase(tag: String): String =
                                    tag.substringBefore('-').lowercase(Locale.ROOT).let {
                                        when (it) {
                                            "in" -> "id"
                                            "iw" -> "he"
                                            "tl" -> "fil"
                                            else -> it
                                        }
                                    }
                                val wantBase = langBase(localeTag)
                                fun matches(list: List<String>): Boolean =
                                    list.any {
                                        it.equals(localeTag, ignoreCase = true) ||
                                            langBase(it) == wantBase
                                    }
                                val installed = support.installedOnDeviceLanguages.orEmpty()
                                val pending = support.pendingOnDeviceLanguages.orEmpty()
                                val supported = support.supportedOnDeviceLanguages.orEmpty()
                                when {
                                    matches(installed) -> listen()
                                    matches(pending) -> failLanguage(
                                        UiText.languageModelScheduled(languageLabel)
                                    )
                                    matches(supported) -> {
                                        if (Build.VERSION.SDK_INT >=
                                            Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                                        ) {
                                            SessionBus.status(
                                                UiText.languageModelDownloading(languageLabel)
                                            )
                                            runCatching {
                                                recognizer.triggerModelDownload(
                                                    checkIntent, executor,
                                                    object : android.speech.ModelDownloadListener {
                                                        override fun onScheduled() {
                                                            if (!running) return
                                                            failLanguage(
                                                                UiText.languageModelScheduled(
                                                                    languageLabel
                                                                )
                                                            )
                                                        }

                                                        override fun onProgress(percent: Int) {
                                                            if (!running) return
                                                            SessionBus.status(
                                                                UiText.languageModelProgress(
                                                                    languageLabel, percent
                                                                )
                                                            )
                                                        }

                                                        override fun onSuccess() {
                                                            if (!running ||
                                                                speech !== recognizer
                                                            ) return
                                                            consecutiveErrors = 0
                                                            listen()
                                                        }

                                                        override fun onError(error: Int) {
                                                            if (!running) return
                                                            failLanguage(
                                                                UiText.languageModelUnavailable(
                                                                    languageLabel
                                                                )
                                                            )
                                                        }
                                                    }
                                                )
                                            }.onFailure {
                                                failLanguage(
                                                    UiText.languageModelUnavailable(languageLabel)
                                                )
                                            }
                                        } else {
                                            // API 33: triggerModelDownload belum tersedia.
                                            failLanguage(
                                                UiText.languageModelUnavailable(languageLabel)
                                            )
                                        }
                                    }
                                    installed.isEmpty() && supported.isEmpty() &&
                                        pending.isEmpty() -> listen()
                                    else -> failLanguage(
                                        UiText.languageUnsupportedFor(languageLabel)
                                    )
                                }
                            }
                        }
                    )
                }.onFailure {
                    if (running && !preflightDone) {
                        preflightDone = true
                        listen()
                    }
                }
            } else {
                listen()
            }
        }
        beginListening()

        // tahan coroutine tetap hidup sampai dihentikan
        while (running) delay(100)
        } finally {
            runCatching { handler.removeCallbacksAndMessages(null) }
            runCatching { recognizer.stopListening() }
            runCatching { recognizer.destroy() }
            if (speech === recognizer) speech = null
            runCatching { if (mainHandler === handler) mainHandler = null }
            textChannel.close()
            withTimeoutOrNull(5_000) { translateJob.join() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!running) return
        // JANGAN pakai >= TRIM_MEMORY_RUNNING_LOW (10): TRIM_MEMORY_UI_HIDDEN
        // (20, app diminimize) dan level background lain ikut tertangkap dan
        // menghentikan rekaman. Hanya tekanan kritis asli + cek RAM nyata.
        val critical = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        if (critical && MemoryGuard.info(this).availMb < 200) {
            val token = activeToken
            if (token == 0L) return
            scope.launch {
                if (!running || activeToken != token ||
                    SessionBus.currentEpoch() != token
                ) return@launch
                SessionBus.fail(UiText.ramNeededStop, token = token)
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

    /** Klaim transisi RUNNING -> STOPPING secara atomik. */
    private fun claimStop(): Boolean = synchronized(stateLock) {
        if (state != State.RUNNING) false
        else {
            state = State.STOPPING
            running = false
            true
        }
    }

    /** Lepas resource sistem/main-thread (aman dipanggil kapan saja). */
    private fun releaseMainResources() {
        val speechRef = speech
        speech = null
        val h = mainHandler
        mainHandler = null
        h?.removeCallbacksAndMessages(null)
        if (speechRef != null) {
            // SpeechRecognizer hanya boleh dipakai dari thread pembuatnya.
            Handler(Looper.getMainLooper()).post {
                runCatching { speechRef.stopListening() }
                runCatching { speechRef.destroy() }
            }
        }
        val proj = projection
        projection = null
        val cb = projectionCallback
        projectionCallback = null
        if (proj != null) {
            Handler(Looper.getMainLooper()).post {
                if (cb != null) runCatching { proj.unregisterCallback(cb) }
                runCatching { proj.stop() }
            }
        }
        // Cukup stop(): recordLoop yang melepas AudioRecord-nya sendiri.
        val open = synchronized(records) { records.toList() }
        open.forEach { r -> runCatching { r.stop() } }
        timerJob?.cancel()
        memoryJob?.cancel()
        warmupJob?.cancel()
        wakeLock?.let { runCatching { if (it.isHeld) it.release() } }
        wakeLock = null
    }

    /** Ambil alih referensi native agar bisa ditutup aman di luar Main thread. */
    private fun detachNative(): List<() -> Unit> {
        val spk = speakerRef.also { speakerRef = null }
        val enh = enhancer.also { enhancer = null }
        val den = denoiseHandle.also { denoiseHandle = null }
        val eng = engine.also { engine = null }
        return listOfNotNull(
            spk?.let { r -> { runCatching { r.close() } } },
            enh?.let { r -> { runCatching { r.close() } } },
            den?.let { r -> { runCatching { r.close() } } },
            eng?.let { r -> { runCatching { r.close() } } }
        )
    }

    /** Lepas semua resource; penutupan native dijalankan di IO (bukan Main). */
    private fun releaseResources() {
        releaseMainResources()
        val closers = detachNative()
        if (closers.isNotEmpty()) {
            scope.launch(Dispatchers.IO) { closers.forEach { it() } }
        }
    }

    private fun releaseResourcesBlocking() {
        releaseMainResources()
        detachNative().forEach { it() }
    }

    private suspend fun shutdown(reason: String) {
        if (!claimStop()) return
        SessionBus.stopping()
        // Hentikan inferensi native (Whisper) lebih awal agar join tidak
        // menunggu whisper_full selesai penuh (bisa belasan detik).
        runCatching { engine?.abort() }

        // Hentikan perekaman dulu, lalu tunggu worker/pipeline selesai
        // (kecuali bila shutdown dipanggil dari job itu sendiri) SEBELUM
        // menutup enhancer/engine/speaker: mencegah use-after-close native.
        val open = synchronized(records) { records.toList() }
        open.forEach { r -> runCatching { r.stop() } }
        val self = currentCoroutineContext()[Job]
        // Hanya worker/warmup yang memakai engine/enhancer/speaker. Pipeline
        // tidak di-join umum: ia menunggu recordLoop/worker. Khusus Android STT
        // (tanpa workerJob), join pipeline agar textChannel + translateJob
        // selesai dikuras sebelum sesi disimpan.
        val w = workerJob
        val wu = warmupJob
        if (w != null && w !== self) {
            withTimeoutOrNull(12_000) { w.join() }
        }
        if (wu != null && wu !== self) {
            withTimeoutOrNull(12_000) { wu.join() }
        }
        if (prefs.engine == Engine.ANDROID) {
            val p = pipelineJob
            if (p != null && p !== self) withTimeoutOrNull(8_000) { p.join() }
        }
        val stillActive = (w != null && w !== self && w.isActive) ||
            (wu != null && wu !== self && wu.isActive)
        if (stillActive) {
            // Worker/warmup masih di JNI: jangan tutup handle native di bawahnya.
            // Simpan snapshot transkrip sekarang, tetap STOPPING (blokir sesi
            // baru) sampai native benar-benar selesai ditutup.
            val linesSnapshot = SessionBus.lines.value
            val startSnapshot = startedAt
            runCatching { persistSession(linesSnapshot, startSnapshot) }
            releaseMainResources()
            val closers = detachNative()
            NotulaApp.appScope.launch {
                if (w != null) runCatching { withTimeoutOrNull(30_000) { w.join() } }
                if (wu != null) runCatching { withTimeoutOrNull(30_000) { wu.join() } }
                closers.forEach { it() }
                completeStop()
            }
            return
        }
        withContext(Dispatchers.IO) { runCatching { releaseResourcesBlocking() } }
        runCatching { persistSession() }
        completeStop()
    }

    /**
     * Selesaikan STOPPING di main thread: transisi state + SessionBus satu
     * kali, lalu mulai START yang mengantre atau hentikan service. Dipanggil
     * hanya SETELAH resource native/persistensi sesi lama selesai.
     */
    private fun completeStop() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Handler(Looper.getMainLooper()).post { completeStop() }
            return
        }
        val pending: Intent?
        synchronized(stateLock) {
            if (state != State.STOPPING) return
            pending = pendingStart
            pendingStart = null
            state = State.IDLE
            running = false
        }
        SessionBus.stop(
            keepError = SessionBus.status.value == CaptureStatus.ERROR,
            token = activeToken
        )
        if (pending != null) {
            startSession(pending)
        } else {
            runCatching {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            stopSelf()
        }
    }

    private suspend fun persistSession(
        lines: List<TranscriptLine> = SessionBus.lines.value,
        startMs: Long = startedAt
    ): Boolean {
        if (lines.isEmpty()) return true
        if (!saved.compareAndSet(false, true)) return true
        val ok = runCatching {
            History.store.save(
                Session(
                    id = UUID.randomUUID().toString(),
                    startedAt = startMs,
                    endedAt = System.currentTimeMillis(),
                    lines = lines
                )
            )
        }.getOrDefault(false)
        if (!ok) {
            saved.set(false)
            SessionBus.fail(UiText.historySaveFailed, token = activeToken)
        }
        return ok
    }

    override fun onDestroy() {
        // Sistem menghentikan service (atau stopService): bersihkan semua,
        // termasuk persist sesi, TANPA menutup handle native di Main thread.
        // Snapshot transkrip diambil SEBELUM SessionBus.stop agar sesi baru
        // yang langsung mulai tidak menimpa baris yang akan disimpan.
        var linesSnapshot: List<TranscriptLine> = emptyList()
        var startSnapshot = 0L
        var tokenSnapshot = 0L
        val wasActive = synchronized(stateLock) {
            tokenSnapshot = activeToken
            val active = state != State.IDLE
            if (active) {
                linesSnapshot = SessionBus.lines.value
                startSnapshot = startedAt
            }
            state = State.IDLE
            running = false
            pendingStart = null
            active
        }
        releaseMainResources()
        val w = workerJob
        val wu = warmupJob
        val closers = detachNative()
        scope.cancel()
        if (wasActive) {
            SessionBus.stop(
                keepError = SessionBus.status.value == CaptureStatus.ERROR,
                token = tokenSnapshot
            )
        }
        NotulaApp.appScope.launch {
            if (wasActive) runCatching { persistSession(linesSnapshot, startSnapshot) }
            if (w != null) runCatching { withTimeoutOrNull(30_000) { w.join() } }
            if (wu != null) runCatching { withTimeoutOrNull(30_000) { wu.join() } }
            closers.forEach { it() }
        }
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
                    description = UiText.captureChannelDesc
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
            .setContentTitle(UiText.notifListeningTitle)
            .setContentText(UiText.notifListeningText)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, UiStrings.s038, stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }
}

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
import kotlinx.coroutines.NonCancellable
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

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
        private const val TAG = "CaptureService"
        /** Jumlah teardown native (join worker + close handle) yang masih berjalan. */
        private val nativeCleanupCount = AtomicInteger(0)
        fun isNativeCleanupActive(): Boolean = nativeCleanupActive()
        private fun nativeCleanupActive(): Boolean = nativeCleanupCount.get() > 0
        private fun beginNativeCleanup() { nativeCleanupCount.incrementAndGet() }
        private fun endNativeCleanup() { nativeCleanupCount.decrementAndGet() }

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
    @Volatile private var segmentQueue: Channel<Segment>? = null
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
    private val persistMutex = Mutex()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppCtx.set(this)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                var idle = false
                var stopToken = 0L
                synchronized(stateLock) {
                    // STOP yang datang saat STOPPING membatalkan START yang mengantre.
                    pendingStart = null
                    when (state) {
                        State.IDLE -> idle = true
                        State.RUNNING -> stopToken = activeToken
                        // Pembongkaran sesi lama sudah berjalan; jangan mulai
                        // shutdown kedua yang bisa mengenai sesi berikutnya.
                        State.STOPPING -> Unit
                    }
                }
                if (idle) stopSelf()
                else if (stopToken != 0L) scope.launch { shutdown("Dihentikan", stopToken) }
                return START_NOT_STICKY
            }
            ACTION_START -> startSession(intent)
            else -> {
                // Intent null/aksi tak dikenal bukan permintaan mulai sesi.
                stopSelf(startId)
                return START_NOT_STICKY
            }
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

    private fun startForegroundSafe(types: Int): Boolean = runCatching {
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(), types
        )
    }.onFailure {
        android.util.Log.w(TAG, "startForeground gagal (types=$types): ${it.message}")
    }.isSuccess

    // ---------------------------------------------------------------- start

    @SuppressLint("MissingPermission")
    private fun startSession(intent: Intent?) {
        val freshPrefs = History.prefs.prefs
        val micOkNow = checkSelfPermission(
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val projNow = projection
        var fgTypes: Int? = null
        var rejectBusy = false
        // Klaim state DULU; panggilan IPC startForeground dilakukan di luar lock.
        synchronized(stateLock) {
            when (state) {
                State.RUNNING -> {
                    fgTypes = safeForegroundTypes(prefs, micOkNow, projNow != null)
                    rejectBusy = true
                }
                State.STOPPING -> {
                    pendingStart = intent
                    // Pending baru mulai setelah sesi lama shutdown (projection
                    // lama sudah dilepas), jadi hanya projection intent baru yang dihitung.
                    fgTypes = safeForegroundTypes(
                        freshPrefs, micOkNow, projectionExtra(intent) != null
                    )
                    rejectBusy = true
                }
                State.IDLE -> {
                    state = State.RUNNING
                    running = true
                    // Jangan bawa referensi job sesi lama ke sesi baru.
                    workerJob = null
                    warmupJob = null
                    pipelineJob = null
                    timerJob = null
                    memoryJob = null
                    segmentQueue = null
                }
            }
        }
        if (rejectBusy) {
            fgTypes?.takeIf { it != 0 }?.let { startForegroundSafe(it) }
                ?: android.util.Log.w(TAG, "FGS type kosong pada START ganda; dilewati")
            return
        }
        val nextPrefs = freshPrefs
        val needsMic = nextPrefs.mode != CaptureMode.DEVICE
        val needsDevice = nextPrefs.mode != CaptureMode.MIC
        fun abortBeforeForeground(message: String, hasProjection: Boolean = false) {
            // Kontrak startForegroundService(): wajib panggil startForeground
            // dulu walau sesi langsung dibatalkan, tanpa tipe yang izinnya tidak ada.
            val micOk = checkSelfPermission(
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val types = safeForegroundTypes(nextPrefs, micOk, hasProjection)
            if (types != 0) {
                startForegroundSafe(types)
            } else {
                android.util.Log.w(TAG, "FGS dibatalkan tanpa izin/tipe; stopSelf")
            }
            // Hanya tulis ke SessionBus bila tidak ada sesi lain (FileJob/tugas
            // model); jangan menimpa status sesi yang sedang berjalan.
            val token = SessionBus.tryStartToken(engineTitle(nextPrefs), null)
            if (token != 0L) {
                SessionBus.fail(message, token = token)
                SessionBus.stop(keepError = true, token = token)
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
        if (nativeCleanupActive()) {
            // Handle native sesi sebelumnya belum selesai ditutup: jangan
            // memuat model kedua yang bisa OOM/menimpa field sesi.
            abortBeforeForeground(UiText.modelReleasing)
            return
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
            val token = SessionBus.tryStartToken(engineTitle(nextPrefs), null)
            if (token != 0L) {
                SessionBus.fail(msg, token = token)
                SessionBus.stop(keepError = true, token = token)
            }
            synchronized(stateLock) {
                state = State.IDLE
                running = false
            }
            stopSelf()
            return
        }
        prefs = nextPrefs
        val resolved = EngineResolver.resolve(this, prefs)
        val fallbackNote = resolved.message
        if (resolved.engine != prefs.engine) {
            prefs = prefs.copy(engine = resolved.engine)
        }
        // Klaim bus dan pasang token secara atomik di bawah stateLock agar
        // ACTION_STOP yang datang saat startup tidak kehilangan token sesi.
        val sessionToken = synchronized(stateLock) {
            if (state != State.RUNNING) return@synchronized -1L
            val t = SessionBus.tryStartToken(engineTitle(prefs), fallbackNote)
            if (t == 0L) {
                state = State.IDLE
                running = false
                0L
            } else {
                startedAt = System.currentTimeMillis()
                startedElapsed = SystemClock.elapsedRealtime()
                activeToken = t
                saved.set(false)
                t
            }
        }
        if (sessionToken <= 0L) {
            if (sessionToken == 0L) {
                runCatching {
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                }
                stopSelf()
            }
            return
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Notula:capture").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
        val wakeInstalled = synchronized(stateLock) {
            if (state == State.RUNNING && running && activeToken == sessionToken) {
                wakeLock = wl
                true
            } else false
        }
        if (!wakeInstalled) {
            runCatching { if (wl.isHeld) wl.release() }
            return
        }

        val tj = scope.launch(start = CoroutineStart.LAZY) {
            while (isActive && running && activeToken == sessionToken) {
                SessionBus.setElapsed(
                    SystemClock.elapsedRealtime() - startedElapsed,
                    token = sessionToken
                )
                delay(500)
            }
        }
        val timerInstalled = synchronized(stateLock) {
            if (state == State.RUNNING && running && activeToken == sessionToken) {
                timerJob = tj
                true
            } else false
        }
        if (!timerInstalled) {
            tj.cancel()
            return
        }
        tj.start()

        // Pantau RAM; hentikan dengan rapi sebelum sistem membunuh aplikasi.
        val mj = scope.launch(start = CoroutineStart.LAZY) {
            while (isActive && running && activeToken == sessionToken) {
                delay(4_000)
                if (!running || activeToken != sessionToken) break
                val mem = MemoryGuard.info(this@CaptureService)
                if (mem.availMb < 200) {
                    SessionBus.fail(UiText.lowRamStop(mem.availMb), token = sessionToken)
                    shutdown("RAM menipis", sessionToken)
                    break
                }
            }
        }
        val memInstalled = synchronized(stateLock) {
            if (state == State.RUNNING && running && activeToken == sessionToken) {
                memoryJob = mj
                true
            } else false
        }
        if (!memInstalled) {
            mj.cancel()
            return
        }
        mj.start()

        if (needsDevice) {
            val data = projectionData ?: return
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val proj = runCatching { mgr.getMediaProjection(projectionCode, data) }.getOrNull()
            if (proj == null) {
                SessionBus.fail(UiText.appAudioStartFailed, token = sessionToken)
                scope.launch { shutdown(UiText.appAudioStartFailed, sessionToken) }
                return
            }
            val cb = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (running && activeToken == sessionToken) {
                        SessionBus.fail(UiText.appAudioStoppedBySystem, token = sessionToken)
                        scope.launch {
                            shutdown(UiText.appAudioStoppedBySystem, sessionToken)
                        }
                    }
                }
            }
            val projInstalled = synchronized(stateLock) {
                if (state == State.RUNNING && running && activeToken == sessionToken) {
                    projection = proj
                    projectionCallback = cb
                    true
                } else false
            }
            if (!projInstalled) {
                runCatching { proj.stop() }
                return
            }
            runCatching { proj.registerCallback(cb, Handler(Looper.getMainLooper())) }
        }

        val pj = scope.launch(start = CoroutineStart.LAZY) {
            try {
                if (prefs.engine == Engine.ANDROID) {
                    if (needsDevice) {
                        throw IllegalStateException(
                            UiText.androidEngineMicOnly
                        )
                    }
                    if (prefs.denoise) {
                        SessionBus.setNote(UiText.denoiseNotForAndroid, sessionToken)
                    }
                    if (prefs.micGain != 1f) {
                        SessionBus.setNote(UiText.micGainNotForAndroid, sessionToken)
                    }
                    SessionBus.running(fallbackNote ?: UiText.listeningMic, sessionToken)
                    runAndroidSpeech(sessionToken)
                } else {
                    runPcmPipeline(fallbackNote, sessionToken)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                if (running && activeToken == sessionToken) {
                    SessionBus.fail(t.message ?: UiText.unexpectedError, token = sessionToken)
                    shutdown(t.message ?: UiText.unexpectedError, sessionToken)
                }
            }
        }
        val pipelineInstalled = synchronized(stateLock) {
            if (state == State.RUNNING && running && activeToken == sessionToken) {
                pipelineJob = pj
                true
            } else false
        }
        if (!pipelineInstalled) {
            pj.cancel()
            return
        }
        pj.start()
    }

    private fun projectionExtra(intent: Intent?): Intent? = if (intent == null) null else {
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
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
        // Snapshot per sesi: field service bisa saja sudah dipakai sesi baru
        // saat worker lama masih selesai di JNI.
        var sessionPrefs = this@CaptureService.prefs
        val sessionStartedElapsed = this@CaptureService.startedElapsed
        var sessionLocalModelId: String? = null
        fun deviceAllowedForSession(): Boolean {
            if (!sessionPrefs.filterApps || sessionPrefs.selectedApps.isEmpty()) return true
            val pkg = UsageTracker.currentPackage(this@CaptureService) ?: return false
            return sessionPrefs.selectedApps.contains(pkg)
        }
        if (sessionPrefs.mode != CaptureMode.MIC && sessionPrefs.filterApps &&
            sessionPrefs.selectedApps.isNotEmpty() && !UsageTracker.hasAccess(this)
        ) {
            throw IllegalStateException(UiText.usageAccessRequiredForFilter)
        }
        // Pilih model lokal yang benar-benar muat di RAM.
        var memoryNote: String? = null
        val modelPath: String?
        fun localPathFor(choice: id.notula.app.core.MemoryGuard.LocalChoice, p: Prefs): String {
            if (choice.id == "custom") {
                val custom = p.customModelPath?.takeIf { path ->
                    java.io.File(path).let { it.isFile && it.length() > 0L }
                } ?: throw IllegalStateException(UiText.modelIncomplete)
                return custom
            }
            if (choice.id.isBlank() || !LocalModels.isInstalled(this, choice.id)) {
                throw IllegalStateException(UiText.modelIncomplete)
            }
            return if (id.notula.app.core.ModelPaths.isSafMode()) {
                "saf://${choice.id}"
            } else {
                LocalModels.fileFor(this, choice.id)?.absolutePath
                    ?: throw IllegalStateException(UiText.modelIncomplete)
            }
        }
        if (sessionPrefs.engine == Engine.LOCAL) {
            val choice = MemoryGuard.resolveLocalModel(this, sessionPrefs)
                ?: throw IllegalStateException(
                    UiText.noLocalModel(MemoryGuard.summary(this))
                )
            sessionLocalModelId = choice.id
            SessionBus.setEngineLabel(engineTitle(sessionPrefs.copy(localModelId = choice.id)), token)
            modelPath = localPathFor(choice, sessionPrefs)
            memoryNote = choice.note
        } else if (sessionPrefs.engine == Engine.QWEN) {
            val mem = MemoryGuard.info(this)
            if (!MemoryGuard.canRunQwen(this, sessionPrefs)) {
                val localPrefs = sessionPrefs.copy(engine = Engine.LOCAL)
                val fallback = MemoryGuard.resolveLocalModel(this, localPrefs)
                    ?: throw IllegalStateException(
                        UiText.qwenLowRam(mem.availMb)
                    )
                sessionPrefs = localPrefs
                sessionLocalModelId = fallback.id
                SessionBus.setEngineLabel(engineTitle(localPrefs.copy(localModelId = fallback.id)), token)
                modelPath = localPathFor(fallback, localPrefs)
                memoryNote = UiText.qwenFallbackWhisper(
                    if (fallback.id == "custom") UiText.customModelTitle
                    else LocalModels.byId(fallback.id)?.title ?: fallback.id
                )
            } else {
                modelPath = History.prefs.modelPath(sessionPrefs.engine)
            }
        } else {
            modelPath = History.prefs.modelPath(sessionPrefs.engine)
        }

        val local = EngineFactory.create(sessionPrefs, modelPath)
        val engineInstalled = synchronized(stateLock) {
            if (!running || activeToken != token) false else { engine = local; true }
        }
        if (!engineInstalled) {
            runCatching { local.close() }
            return
        }
        memoryNote?.let { SessionBus.setNote(it, token) }
        // Pengurang derau eksperimental (model GTCRN diunduh terpisah).
        if (sessionPrefs.denoise) {
            val handle = DenoiseModel.open(this, sessionPrefs.denoiseModel)
            if (handle == null) {
                SessionBus.setNote(UiText.denoiseModelMissing, token)
            } else {
                val enh = runCatching { SpeechEnhancer(sessionPrefs.denoiseModel, handle.paths) }.getOrNull()
                if (enh?.available == true) {
                    val enhInstalled = synchronized(stateLock) {
                        if (!running || activeToken != token) false else {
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
                    SessionBus.setNote(UiText.denoiseUnavailable, token)
                }
            }
        }
        val readyStatus = note ?: memoryNote
            ?: if (sessionPrefs.mode == CaptureMode.MIC) UiText.listeningMic else UiStrings.s172
        val loadingText = UiText.loadingLocalModel
        // Model lokal dimuat di awal sesi (di latar belakang) supaya tidak
        // diam-diam "tidak merespons" saat pengguna mulai berbicara.
        val needsWarmup = sessionPrefs.engine == Engine.LOCAL || sessionPrefs.engine == Engine.QWEN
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
                if (!running || activeToken != token) false else { warmupJob = warmup; true }
            }
            if (!warmupInstalled) {
                warmup.cancel()
                return
            }
            warmup.start()
        } else {
            warmupJob = null
        }
        SessionBus.running(if (warmup != null) loadingText else readyStatus, token)
        val warmupFailureHandled = java.util.concurrent.atomic.AtomicBoolean(false)
        if (warmup != null) {
            scope.launch {
                val err = runCatching { warmup.await() }.getOrNull()
                // Token mencegah observer sesi lama mematikan/menimpa sesi baru.
                val current = running && activeToken == token &&
                    SessionBus.currentEpoch() == token
                if (err != null) {
                    if (current && warmupFailureHandled.compareAndSet(false, true)) {
                        SessionBus.fail(err, token)
                        shutdown(err, token)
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
            onUndeliveredElement = {
                if (running && activeToken == token) {
                    SessionBus.status(UiText.busyWaiting, token)
                }
            }
        )
        val localEnhancer = enhancer
        val queueInstalled = synchronized(stateLock) {
            if (!running || activeToken != token) false else {
                segmentQueue = queue
                true
            }
        }
        if (!queueInstalled) return
        val failures = intArrayOf(0)
        val worker = scope.launch(start = CoroutineStart.LAZY) {
            // Tunggu model selesai dimuat sebelum memproses segmen pertama.
            val warmupError = warmup?.let { runCatching { it.await() }.getOrNull() }
            if (warmupError != null) {
                if (running && activeToken == token &&
                    warmupFailureHandled.compareAndSet(false, true)
                ) {
                    SessionBus.fail(warmupError, token = token)
                    shutdown(warmupError, token)
                }
                return@launch
            }
            if (!running || activeToken != token) return@launch
            // Pengenal pembicara dimuat di worker agar perekaman bisa mulai duluan.
            val speaker = if (sessionPrefs.speakerId) {
                val candidate = runCatching { SpeakerIdentifier(this@CaptureService) }.getOrNull()
                if (candidate != null) {
                    val installed = synchronized(stateLock) {
                        if (!running || activeToken != token) false else {
                            speakerRef = candidate
                            true
                        }
                    }
                    if (!installed) {
                        runCatching { candidate.close() }
                        return@launch
                    }
                    if (!candidate.hasModel) {
                        SessionBus.setNote(UiText.speakerModelHint, token)
                    }
                }
                candidate
            } else null
            val diarizer = if (sessionPrefs.speakerId && sessionPrefs.diarize) {
                SessionDiarizer(sessionPrefs.diarizeThreshold)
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
                val deadline = SystemClock.elapsedRealtime() + 700L
                while (samples < 4 * 16000) {
                    val next = queue.tryReceive().getOrNull()
                    if (next == null) {
                        if (!running || activeToken != token ||
                            SystemClock.elapsedRealtime() >= deadline
                        ) break
                        delay(40)
                        continue
                    }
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

                if (!running || activeToken != token) break
                if (MemoryGuard.info(this@CaptureService).availMb < 120) {
                    SessionBus.fail(UiText.lowRamStopped, token = token)
                    shutdown("RAM menipis", token)
                    break
                }

                if (!running || activeToken != token) break
                val merged = concat(batch.map { it.pcm }, samples)
                val seconds = "%.1f".format(Locale.US, merged.size / 16000f)
                if (running && activeToken == token) SessionBus.status(UiText.transcribing(seconds), token)
                try {
                    // Bersihkan derau sebelum pengenal pembicara & transkripsi.
                    if (localEnhancer != null && running && activeToken == token) SessionBus.status(UiText.reducingNoise, token)
                    val audio = localEnhancer?.let { e ->
                        runCatching { e.process(merged) }.getOrNull()?.takeIf { it.isNotEmpty() } ?: merged
                    } ?: merged
                    if (localEnhancer != null && running && activeToken == token) SessionBus.status(UiText.transcribing(seconds), token)
                    val text = local.transcribe(audio, 16000)
                    // Sesi bisa saja sudah dihentikan selagi transkripsi jalan.
                    if (!running || activeToken != token) break
                    if (text.isNotBlank()) {
                        val guess = speaker?.let {
                            runCatching {
                                it.identify(toFloat(audio), useRegisteredProfiles = sessionPrefs.speakerId)
                            }.getOrNull()
                        }
                        val turn = guess?.let { g ->
                            diarizer?.let { d -> runCatching { d.assign(g) }.getOrNull() }
                        }
                        val out = Translator.process(text, sessionPrefs)
                        SessionBus.addLine(
                            text = out,
                            source = first.source,
                            engine = local.label,
                            audioOffsetMs = (first.capturedAtMs - sessionStartedElapsed).coerceAtLeast(0),
                            speaker = if (sessionPrefs.speakerId) turn?.name ?: guess?.name else null,
                            speakerGender = if (sessionPrefs.speakerId)
                                turn?.gender ?: guess?.gender else null,
                            speakerEmb = if (sessionPrefs.speakerId)
                                turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64
                            else null,
                            speakerProfileId = if (sessionPrefs.speakerId)
                                turn?.profileId ?: guess?.profile?.id else null,
                            token = token
                        )
                        failures[0] = 0
                    }
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    if (!running || activeToken != token) break
                    failures[0]++
                    val msg = when (t) {
                        is OutOfMemoryError -> {
                            if (sessionPrefs.engine == Engine.LOCAL) {
                                val badId = sessionLocalModelId ?: sessionPrefs.localModelId
                                History.prefs.update {
                                    it.copy(rejectedModels = it.rejectedModels + badId)
                                }
                            }
                            UiText.modelTooBig
                        }
                        else -> t.message ?: UiText.transcriptionFailed
                    }
                    SessionBus.status(msg, token)
                    if (failures[0] >= 2) {
                        SessionBus.fail(msg, token = token)
                        shutdown(msg, token)
                        break
                    }
                    delay(1000)
                }
                if (running && activeToken == token && queue.isEmpty) SessionBus.status(UiStrings.s169, token)
            }
        }

        val workerInstalled = synchronized(stateLock) {
            if (!running || activeToken != token) false else { workerJob = worker; true }
        }
        if (!workerInstalled) {
            worker.cancel()
            synchronized(stateLock) {
                if (segmentQueue === queue) segmentQueue = null
            }
            return
        }
        worker.start()
        val jobs = mutableListOf<Job>()
        val needsMic = sessionPrefs.mode != CaptureMode.DEVICE
        val needsDevice = sessionPrefs.mode != CaptureMode.MIC

        // Satu SoundDetector untuk audio aplikasi (mode DUAL: hanya sisi
        // device yang di-feed; mikrofon tidak membagikan ring YAMNet).
        val sharedDetector = if (sessionPrefs.soundDetection &&
            MemoryGuard.info(this@CaptureService).availMb > 250
        ) runCatching {
            SoundDetector(this@CaptureService, sessionPrefs.soundThreshold, UiText.soundLabelLanguage(sessionPrefs))
        }.getOrNull() else null
        val detectorLock = Any()
        try {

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
                        sound = if (sessionPrefs.mode == CaptureMode.DUAL) null else sharedDetector,
                        detectorLock = detectorLock, micGain = sessionPrefs.micGain, token = token,
                        startedElapsedMs = sessionStartedElapsed,
                        allowed = { deviceAllowedForSession() }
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
                    if (running && activeToken == token) {
                        val msg = t.message ?: UiText.micFailed
                        SessionBus.fail(msg, token = token)
                        // Jangan panggil shutdown() dari job anak pipeline:
                        // pipelineJob menunggu job ini selesai, sedangkan
                        // shutdown() menunggu pipeline -> deadlock/timeout.
                        scope.launch { shutdown(msg, token) }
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
                        detectorLock = detectorLock, token = token,
                        startedElapsedMs = sessionStartedElapsed,
                        allowed = { deviceAllowedForSession() }
                    ) { pcm ->
                        if (deviceAllowedForSession()) {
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
                    if (running && activeToken == token) {
                        val msg = t.message ?: UiText.appAudioCaptureFailed
                        SessionBus.fail(msg, token = token)
                        scope.launch { shutdown(msg, token) }
                    }
                }
            }
        }

        // Tunggu pembaca audio selesai (selama sesi berjalan). JANGAN diberi
        // timeout di sini: timeout membuat sesi berhenti sendiri setelah 3 dtk.
            jobs.forEach { it.join() }
            queue.close()
            kotlinx.coroutines.withTimeoutOrNull(20_000) { worker.join() }
            if (running && activeToken == token) shutdown(UiText.sessionFinished, token)
        } finally {
            synchronized(stateLock) {
                if (segmentQueue === queue) segmentQueue = null
            }
            // Jangan close detector saat recordLoop masih di feed() (native YAMNet).
            withContext(NonCancellable) {
                jobs.forEach { runCatching { it.join() } }
                synchronized(detectorLock) { runCatching { sharedDetector?.close() } }
            }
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
        startedElapsedMs: Long = startedElapsed,
        allowed: () -> Boolean = { true },
        emit: (ShortArray) -> Unit
    ) = withContext(Dispatchers.IO) {
        val channels = if (stereo) 2 else 1
        val frame = 20 // ms
        val buffer = ShortArray(inputRate / 1000 * frame * channels)
        val micSilenced = java.util.concurrent.atomic.AtomicBoolean(false)
        val audioManager = getSystemService(android.media.AudioManager::class.java)
        val recordingCallback: android.media.AudioManager.AudioRecordingCallback? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && audioManager != null) {
                object : android.media.AudioManager.AudioRecordingCallback() {
                    override fun onRecordingConfigChanged(
                        configs: MutableList<android.media.AudioRecordingConfiguration>
                    ) {
                        if (!running || activeToken != token) return
                        val silenced = configs.any {
                            it.clientAudioSessionId == record.audioSessionId &&
                                it.isClientSilenced
                        }
                        if (silenced) {
                            micSilenced.set(true)
                            // Bangunkan read() yang sedang menunggu.
                            runCatching { record.stop() }
                        }
                    }
                }
            } else null
        if (recordingCallback != null) {
            runCatching {
                audioManager?.registerAudioRecordingCallback(
                    recordingCallback, Handler(Looper.getMainLooper())
                )
            }
        }
        try {
            synchronized(stateLock) {
                if (!running || activeToken != token) return@withContext
                try {
                    record.startRecording()
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    throw IllegalStateException(UiText.recordStartFailed(t.message), t)
                }
            }
            var consecutiveReadErrors = 0
            var zeroReadSince = 0L
            while (isActive && running && activeToken == token) {
                if (micSilenced.get()) throw IllegalStateException(UiText.micInterrupted)
                val n = try {
                    record.read(buffer, 0, buffer.size)
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    if (micSilenced.get()) throw IllegalStateException(UiText.micInterrupted)
                    throw t
                }
                if (micSilenced.get()) throw IllegalStateException(UiText.micInterrupted)
                if (n <= 0) {
                    if (n < 0) {
                        consecutiveReadErrors++
                        if (n == AudioRecord.ERROR_DEAD_OBJECT ||
                            n == AudioRecord.ERROR_INVALID_OPERATION ||
                            consecutiveReadErrors >= 8
                        ) {
                            runCatching {
                                android.util.Log.w(TAG, "AudioRecord.read error $n")
                            }
                            throw IllegalStateException(UiText.micInterrupted)
                        }
                        delay(30)
                    } else {
                        // Panggilan telepon/otoritas lain dapat membuat read()
                        // mengembalikan 0 terus-menerus tanpa error.
                        val now = SystemClock.elapsedRealtime()
                        if (zeroReadSince == 0L) zeroReadSince = now
                        else if (now - zeroReadSince >= 1_200L) {
                            throw IllegalStateException(UiText.micInterrupted)
                        }
                        delay(5)
                    }
                    continue
                }
                zeroReadSince = 0L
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

                val allowedNow = !fromDevice || allowed()
                if (!allowedNow) {
                    vad.reset()
                    SessionBus.pushWave(0f, token)
                    continue
                }
                sound?.let { det ->
                    val offset = (SystemClock.elapsedRealtime() - startedElapsedMs).coerceAtLeast(0)
                    runCatching {
                        synchronized(detectorLock) { det.feed(pcm16, offset) }
                            .forEach { (label, at) -> SessionBus.addSound(label, at, token) }
                    }
                }
                val segment = vad.push(pcm16)
                SessionBus.offerAmplitude(vad.level, token)
                SessionBus.pushWave(vad.instantLevel, token)
                if (segment != null && segment.size >= 1600) {
                    SessionBus.status(UiText.processingSegment, token)
                    emit(segment)
                }
            }
            if (activeToken == token) {
                runCatching { vad.flushAll() }.getOrNull()?.forEach { seg ->
                    if (seg.size >= 1600) emit(seg)
                }
            }
        } finally {
            if (recordingCallback != null) {
                runCatching { audioManager?.unregisterAudioRecordingCallback(recordingCallback) }
            }
            runCatching { record.stop() }
            runCatching { record.release() }
            synchronized(records) { records.remove(record) }
        }
    }

    // ---------------------------------------------------------------- Android STT

    private suspend fun runAndroidSpeech(token: Long) = withContext(Dispatchers.Main) {
        // Snapshot per sesi agar translateJob/pipeline lama tidak membaca
        // sessionPrefs atau sessionStartedElapsed milik sesi berikutnya.
        val sessionPrefs = this@CaptureService.prefs
        val sessionStartedElapsed = this@CaptureService.startedElapsed
        if (!running || activeToken != token) return@withContext
        if (!SpeechRecognizer.isRecognitionAvailable(this@CaptureService)) {
            throw IllegalStateException(UiText.androidUnavailable)
        }
        val handler = Handler(Looper.getMainLooper())
        // Hanya recognizer on-device (offline). Jangan pernah jatuh ke
        // SpeechRecognizer jaringan yang mengirim audio mikrofon ke cloud.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            !EngineResolver.isAndroidOnDeviceAvailable(this@CaptureService)
        ) {
            throw IllegalStateException(UiText.androidUnavailable)
        }
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this@CaptureService)
        val speechInstalled = synchronized(stateLock) {
            if (!running || activeToken != token) false else {
                mainHandler = handler
                speech = recognizer
                true
            }
        }
        if (!speechInstalled) {
            runCatching { recognizer.destroy() }
            return@withContext
        }
        val textChannel = Channel<Pair<String, Long>>(capacity = 64)
        // Scope terpisah agar onDestroy() yang membatalkan scope service tetap
        // memberi kesempatan hasil akhir yang sudah antre diterjemahkan.
        val translateScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val translateJob = translateScope.launch {
            for ((text, capturedAt) in textChannel) {
                val out = try {
                    Translator.process(text, sessionPrefs)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    text
                }
                SessionBus.addLine(
                    out, SourceApp("", UiText.microphone), "Android STT",
                    audioOffsetMs = (capturedAt - sessionStartedElapsed).coerceAtLeast(0),
                    token = token
                )
            }
        }
        try {

        val explicitLanguage = !id.notula.app.core.LangCodes.isAuto(sessionPrefs.language)
        var localeTag = id.notula.app.core.LangCodes.androidLocaleTag(sessionPrefs.language)
        val languageLabel = id.notula.app.core.LangCodes.qwenName(sessionPrefs.language)
            ?: sessionPrefs.language.uppercase(Locale.US)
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
        fun isCurrentSpeech(): Boolean =
            running && activeToken == token && speech === recognizer
        fun failLanguage(msg: String) {
            if (!isCurrentSpeech()) return
            handler.removeCallbacks(listenRunnable)
            SessionBus.fail(msg, token = token)
            scope.launch { shutdown(msg, token) }
        }
        fun retryOrFail(msg: String, baseDelayMs: Long) {
            if (!isCurrentSpeech()) return
            consecutiveErrors++
            if (consecutiveErrors > 5) {
                handler.removeCallbacks(listenRunnable)
                SessionBus.fail(msg, token = token)
                scope.launch { shutdown(msg, token) }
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
            if (!isCurrentSpeech()) return@listen
            val i = listenIntent(localeTag)
            runCatching { recognizer.startListening(i) }.onFailure {
                retryOrFail(UiText.recognizerLost, 600)
            }
        }
        listenRunnable = Runnable { listen() }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                if (!isCurrentSpeech()) return
                consecutiveErrors = 0
                SessionBus.running(UiStrings.s169, token)
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isCurrentSpeech()) return
                val v = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                SessionBus.setAmplitude(v, token)
                SessionBus.pushWave(v, token)
            }

            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (!isCurrentSpeech()) return
                SessionBus.status(UiText.processing, token)
            }

            override fun onError(error: Int) {
                if (!isCurrentSpeech()) return
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        val msg = UiText.micDenied
                        SessionBus.fail(msg, token = token)
                        scope.launch { shutdown(msg, token) }
                    }
                    // Hening biasa bukan error persisten: dengarkan lagi.
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        // Hening normal tidak boleh menumpuk hitungan error.
                        consecutiveErrors = 0
                        SessionBus.running(UiStrings.s169, token)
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
                        SessionBus.status(UiText.recognizerLost, token)
                        retryOrFail(UiText.recognizerLost, 450)
                    }
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        SessionBus.status(UiText.networkProblem, token)
                        retryOrFail(UiText.networkProblem, 1000)
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        SessionBus.status(UiText.busyWaiting, token)
                        retryOrFail(UiText.busyWaiting, 1200)
                    }
                    else -> {
                        val msg = UiText.recognizeFailed(error)
                        SessionBus.status(msg, token)
                        retryOrFail(msg, 450)
                    }
                }
            }

            override fun onResults(results: android.os.Bundle?) {
                // Terima hasil final yang sudah jadi saat STOPPING selama token
                // sesi masih valid; jangan buang ucapan terakhir pengguna.
                val canDeliver = activeToken == token && speech === recognizer &&
                    (running || synchronized(stateLock) { state == State.STOPPING })
                if (!canDeliver) return
                consecutiveErrors = 0
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    val capturedAt = SystemClock.elapsedRealtime()
                    // Urutan terjaga: satu consumer berurutan untuk semua hasil.
                    // Channel.trySend() TIDAK melempar saat penuh; periksa hasilnya.
                    val queued = textChannel.trySend(text to capturedAt).isSuccess
                    if (!queued) {
                        // Jangan buang transkrip final saat antrean penuh: tulis
                        // apa adanya tanpa terjemahan daripada hilang.
                        SessionBus.addLine(
                            text, SourceApp("", UiText.microphone), "Android STT",
                            audioOffsetMs = (capturedAt - sessionStartedElapsed).coerceAtLeast(0),
                            token = token
                        )
                        SessionBus.status(UiText.busyWaiting, token)
                    }
                }
                SessionBus.setInterim("", token)
                if (isCurrentSpeech()) scheduleListen(250)
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (!isCurrentSpeech()) return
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
            if (!isCurrentSpeech()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && explicitLanguage) {
                val executor = java.util.concurrent.Executor { command -> handler.post(command) }
                val checkIntent = listenIntent(localeTag)
                runCatching {
                    recognizer.checkRecognitionSupport(
                        checkIntent, executor,
                        object : android.speech.RecognitionSupportCallback {
                            override fun onError(error: Int) {
                                if (!isCurrentSpeech() || preflightDone) return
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
                                if (!isCurrentSpeech() || preflightDone) return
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
                                                UiText.languageModelDownloading(languageLabel),
                                                token
                                            )
                                            runCatching {
                                                recognizer.triggerModelDownload(
                                                    checkIntent, executor,
                                                    object : android.speech.ModelDownloadListener {
                                                        override fun onScheduled() {
                                                            if (!isCurrentSpeech()) return
                                                            failLanguage(
                                                                UiText.languageModelScheduled(
                                                                    languageLabel
                                                                )
                                                            )
                                                        }

                                                        override fun onProgress(percent: Int) {
                                                            if (!isCurrentSpeech()) return
                                                            SessionBus.status(
                                                                UiText.languageModelProgress(
                                                                    languageLabel, percent
                                                                ),
                                                                token
                                                            )
                                                        }

                                                        override fun onSuccess() {
                                                            if (!isCurrentSpeech()) return
                                                            consecutiveErrors = 0
                                                            listen()
                                                        }

                                                        override fun onError(error: Int) {
                                                            if (!isCurrentSpeech()) return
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
                    if (isCurrentSpeech() && !preflightDone) {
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
        while (running && activeToken == token) delay(100)
        } finally {
            runCatching { recognizer.stopListening() }
            // Saat STOPPING beri kesempatan onResults terakhir sebelum destroy.
            if (state == State.STOPPING) {
                withContext(NonCancellable) { delay(300) }
            }
            runCatching { handler.removeCallbacksAndMessages(null) }
            runCatching { recognizer.destroy() }
            if (speech === recognizer) speech = null
            runCatching { if (mainHandler === handler) mainHandler = null }
            textChannel.close()
            withContext(NonCancellable) {
                withTimeoutOrNull(5_000) { translateJob.join() }
            }
            translateScope.cancel()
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
                shutdown("RAM menipis", token)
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
    private fun detachNative(): List<() -> Unit> = synchronized(stateLock) {
        val spk = speakerRef.also { speakerRef = null }
        val enh = enhancer.also { enhancer = null }
        val den = denoiseHandle.also { denoiseHandle = null }
        val eng = engine.also { engine = null }
        listOfNotNull(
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

    private suspend fun shutdown(reason: String, token: Long? = null) {
        var sessionToken = 0L
        val claimed = synchronized(stateLock) {
            if (state != State.RUNNING) false
            else if (token != null && activeToken != token) false
            else {
                state = State.STOPPING
                running = false
                sessionToken = activeToken
                true
            }
        }
        if (!claimed) return
        if (sessionToken != 0L) SessionBus.stopping(token = sessionToken)
        // Hentikan inferensi native (Whisper) lebih awal agar join tidak
        // menunggu whisper_full selesai penuh (bisa belasan detik).
        runCatching { engine?.abort() }

        // Hentikan perekaman dulu, lalu tunggu worker/pipeline selesai
        // (kecuali bila shutdown dipanggil dari job itu sendiri) SEBELUM
        // menutup enhancer/engine/speaker: mencegah use-after-close native.
        val open = synchronized(records) { records.toList() }
        open.forEach { r -> runCatching { r.stop() } }
        // Tutup antrean agar worker tidak menunggu segmen selamanya.
        synchronized(stateLock) { segmentQueue }?.close()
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
        val p = pipelineJob
        val wActive = w != null && w !== self && w.isActive
        val wuActive = wu != null && wu !== self && wu.isActive
        // Untuk sesi PCM, join pipeline hanya setelah worker/warmup selesai
        // (pipeline menunggu keduanya) dan bukan saat shutdown dipanggil dari
        // dalam worker/warmup itu sendiri agar tidak deadlock.
        if (p != null && p !== self && self !== w && self !== wu &&
            (prefs.engine == Engine.ANDROID || (!wActive && !wuActive))
        ) {
            withTimeoutOrNull(8_000) { p.join() }
        }
        val stillActive = wActive || wuActive ||
            (p != null && p !== self && p.isActive)
        if (stillActive) {
            // Worker/warmup/pipeline masih aktif: jangan tutup handle native
            // di bawahnya dan jangan biarkan sesi baru menumpuk model native.
            // State tetap keluar dari STOPPING, tetapi startSession menolak
            // start sampai cleanup latar selesai.
            val linesSnapshot = SessionBus.lines.value
            val startSnapshot = startedAt
            runCatching { persistSession(linesSnapshot, startSnapshot, sessionToken) }
            releaseMainResources()
            val closers = detachNative()
            beginNativeCleanup()
            NotulaApp.appScope.launch {
                try {
                    // Tunggu tanpa batas di latar: handle native hanya ditutup
                    // setelah worker benar-benar keluar dari kode native.
                    if (w != null) runCatching { w.join() }
                    if (wu != null) runCatching { wu.join() }
                    if (p != null) runCatching { p.join() }
                    closers.forEach { it() }
                } finally {
                    endNativeCleanup()
                }
            }
            completeStop()
            return
        }
        withContext(Dispatchers.IO) { runCatching { releaseResourcesBlocking() } }
        runCatching { persistSession(token = sessionToken) }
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
        val stopToken: Long
        synchronized(stateLock) {
            if (state != State.STOPPING) return
            pending = pendingStart
            pendingStart = null
            state = State.IDLE
            running = false
            stopToken = activeToken
            activeToken = 0L
            workerJob = null
            warmupJob = null
            pipelineJob = null
            timerJob = null
            memoryJob = null
            segmentQueue = null
        }
        if (stopToken != 0L) {
            SessionBus.stop(
                keepError = SessionBus.status.value == CaptureStatus.ERROR,
                token = stopToken
            )
        }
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
        startMs: Long = startedAt,
        token: Long = activeToken
    ): Boolean {
        if (lines.isEmpty()) return true
        // Serialisasi: onDestroy yang menunggu save shutdown harus melihat
        // hasil sebenarnya (sukses/gagal) sebelum menghentikan SessionBus.
        return persistMutex.withLock {
            if (saved.get()) return@withLock true
            saved.set(true)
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
                SessionBus.fail(UiText.historySaveFailed, token = token)
            }
            ok
        }
    }

    override fun onDestroy() {
        // Sistem menghentikan service (atau stopService): bersihkan semua,
        // termasuk persist sesi, TANPA menutup handle native di Main thread.
        // Snapshot transkrip diambil SEBELUM SessionBus.stop agar sesi baru
        // yang langsung mulai tidak menimpa baris yang akan disimpan.
        var linesSnapshot: List<TranscriptLine> = emptyList()
        var startSnapshot = 0L
        var tokenSnapshot = 0L
        var keepErrorSnapshot = false
        var w: Job? = null
        var wu: Job? = null
        var p: Job? = null
        val wasActive = synchronized(stateLock) {
            tokenSnapshot = activeToken
            val active = state != State.IDLE
            if (active) {
                linesSnapshot = SessionBus.lines.value
                startSnapshot = startedAt
                keepErrorSnapshot = SessionBus.status.value == CaptureStatus.ERROR
            }
            w = workerJob
            wu = warmupJob
            p = pipelineJob
            state = State.IDLE
            running = false
            pendingStart = null
            activeToken = 0L
            workerJob = null
            warmupJob = null
            pipelineJob = null
            timerJob = null
            memoryJob = null
            segmentQueue = null
            active
        }
        // Hentikan inferensi native lebih awal agar worker cepat selesai.
        runCatching { engine?.abort() }
        releaseMainResources()
        val closers = detachNative()
        scope.cancel()
        if (wasActive && tokenSnapshot != 0L) {
            SessionBus.stopping(token = tokenSnapshot)
        }
        beginNativeCleanup()
        NotulaApp.appScope.launch {
            try {
                if (wasActive) {
                    // Beri kesempatan worker/pipeline (termasuk drain hasil
                    // akhir Android STT) selesai sebelum snapshot final.
                    var wTimedOut = false
                    var wuTimedOut = false
                    if (w != null) {
                        wTimedOut = runCatching { withTimeoutOrNull(4_000) { w.join() } }
                            .getOrNull() == null
                    }
                    if (wu != null) {
                        wuTimedOut = runCatching { withTimeoutOrNull(4_000) { wu.join() } }
                            .getOrNull() == null
                    }
                    if (p != null && !wTimedOut && !wuTimedOut) {
                        runCatching { withTimeoutOrNull(6_000) { p.join() } }
                    }
                    val finalLines = SessionBus.lines.value.ifEmpty { linesSnapshot }
                    val savedOk = runCatching {
                        persistSession(finalLines, startSnapshot, tokenSnapshot)
                    }.getOrDefault(false)
                    if (tokenSnapshot != 0L) {
                        SessionBus.stop(
                            keepError = keepErrorSnapshot || !savedOk,
                            token = tokenSnapshot
                        )
                    }
                }
                if (w != null) runCatching { w.join() }
                if (wu != null) runCatching { wu.join() }
                if (p != null) runCatching { p.join() }
                closers.forEach { it() }
            } finally {
                endNativeCleanup()
            }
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

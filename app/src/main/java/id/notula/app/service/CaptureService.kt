package id.notula.app.service

import id.notula.app.stt.SpeechEnhancer
import id.notula.app.stt.DenoiseModel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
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
import id.notula.app.core.AppCtx
import id.notula.app.core.CaptureMode
import id.notula.app.core.CaptureStatus
import id.notula.app.core.Engine
import id.notula.app.core.EngineResolver
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.Prefs
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.SourceApp
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import id.notula.app.stt.EngineFactory
import id.notula.app.stt.SttEngine
import id.notula.app.stt.Translator
import id.notula.app.stt.SoundDetector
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
import kotlin.coroutines.resume

/**
 * Foreground service yang merekam audio (mic dan/atau audio aplikasi lain)
 * lalu mengalirkannya ke mesin transkripsi.
 */
class CaptureService : Service() {

    companion object {
        private const val ANDROID_TRANSLATION_TIMEOUT_MS = 4_000L
        private const val ANDROID_TRANSLATION_DRAIN_MS = 5_500L
        const val ACTION_START = "id.notula.app.START"
        const val ACTION_STOP = "id.notula.app.STOP"
        const val EXTRA_CODE = "proj_code"
        const val EXTRA_DATA = "proj_data"
        private const val CHANNEL_ID = "capture"
        private const val NOTIF_ID = 41

        fun start(context: Context, projectionCode: Int = 0, projectionData: Intent? = null) {
            if (id.notula.app.core.SessionGuard.isBusy()) return
            val i = Intent(context, CaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_CODE, projectionCode)
                projectionData?.let { putExtra(EXTRA_DATA, it) }
            }
            context.startForegroundService(i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, CaptureService::class.java).apply { action = ACTION_STOP })
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefsStore get() = History.prefs
    private var prefs: Prefs = Prefs()
    private var engine: SttEngine? = null
    private var speakerRef: SpeakerIdentifier? = null
    private var enhancer: SpeechEnhancer? = null
    private var denoiseHandle: DenoiseModel.Opened? = null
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
    private var sessionId = ""
    private val ownerToken = UUID.randomUUID().toString()
    private var pipelineJob: Job? = null
    private var checkpointJob: Job? = null
    @Volatile private var acceptResults = false
    private var startedElapsed = 0L
    private fun audioNow() = (android.os.SystemClock.elapsedRealtime() - startedElapsed).coerceAtLeast(0L)
    private var lastPersisted: List<id.notula.app.core.TranscriptLine> = emptyList()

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
        if (!id.notula.app.core.SessionGuard.acquire(ownerToken)) {
            stopSelf()
            return
        }
        prefs = History.prefs.prefs
        val resolved = EngineResolver.resolve(this, prefs)
        val fallbackNote = resolved.message
        if (resolved.engine != prefs.engine) {
            prefs = prefs.copy(engine = resolved.engine)
        }
        startedAt = System.currentTimeMillis()
        sessionId = UUID.randomUUID().toString()
        History.store.beginSession(sessionId, ownerToken)
        startedElapsed = android.os.SystemClock.elapsedRealtime()
        lastPersisted = emptyList()
        acceptResults = true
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
            SessionBus.fail(UiText.failStartBackground(t.message))
            running = false
            stopSelf()
            return
        }

        SessionBus.start(engineTitle(prefs), fallbackNote)
        SessionBus.setHistorySessionId(sessionId)

        if (needsMic && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            SessionBus.fail(UiText.micPermissionRevoked)
            running = false
            stopSelf()
            return
        }

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Notula:capture").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }

        checkpointJob = scope.launch {
            while (isActive) {
                delay(2_000)
                try { persistSession() } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    SessionBus.setNote(if (UiStrings.isEnglish) "History save failed" else "Gagal menyimpan riwayat")
                }
            }
        }
        timerJob = scope.launch {
            while (isActive && running) {
                SessionBus.setElapsed(audioNow())
                delay(500)
            }
        }

        // Pantau RAM; hentikan dengan rapi sebelum sistem membunuh aplikasi.
        memoryJob = scope.launch {
            while (isActive && running) {
                delay(4_000)
                val mem = MemoryGuard.info(this@CaptureService)
                if (mem.availMb < 200) {
                    SessionBus.fail(UiText.lowRamStop(mem.availMb))
                    scope.launch { shutdown("RAM menipis") }
                    break
                }
            }
        }

        if (needsDevice && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            scope.launch {
                SessionBus.fail(UiText.appAudioNeedsAndroid10)
                shutdown(UiText.appAudioNeedsAndroid10Short)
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
                scope.launch {
                    SessionBus.fail(UiText.appAudioPermissionMissing)
                    shutdown(UiText.appAudioPermissionMissing)
                }
                return
            }
            val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = runCatching { mgr.getMediaProjection(code, data) }.getOrNull()
            if (projection == null) {
                scope.launch {
                    SessionBus.fail(UiText.appAudioStartFailed)
                    shutdown(UiText.appAudioStartFailed)
                }
                return
            }
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    if (!running) return
                    scope.launch {
                        if (!running) return@launch
                        SessionBus.fail(UiText.appAudioStoppedBySystem)
                        shutdown(UiText.appAudioStoppedBySystem)
                    }
                }
            }, Handler(Looper.getMainLooper()))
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
                    runAndroidSpeech()
                } else {
                    runPcmPipeline(fallbackNote)
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                SessionBus.fail(t.message ?: UiText.unexpectedError)
            } finally {
                // Resources created after a cancellation during warm-up must also be closed.
                try { speakerRef?.close() } catch (_: Throwable) {}
                try { enhancer?.close() } catch (_: Throwable) {}
                try { denoiseHandle?.close() } catch (_: Throwable) {}
                try { engine?.close() } catch (_: Throwable) {}
                // Stop is coordinated by a sibling, never by joining this job from itself.
                if (running) scope.launch { shutdown(UiText.sessionFinished) }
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

    private data class Segment(val pcm: ShortArray, val source: SourceApp?, val fromDevice: Boolean, val offsetMs: Long)

    private suspend fun runPcmPipeline(note: String? = null) = coroutineScope {
        // Pilih model lokal yang benar-benar muat di RAM.
        var memoryNote: String? = null
        val modelPath: String?
        if (prefs.engine == Engine.LOCAL) {
            if (prefs.localModelId == "custom" && prefs.customModelPath != null) {
                modelPath = prefs.customModelPath
            } else {
                val choice = MemoryGuard.resolveLocalModel(this@CaptureService, prefs)
                    ?: throw IllegalStateException(
                        UiText.noLocalModel(MemoryGuard.summary(this@CaptureService))
                    )
                val file = LocalModels.fileFor(this@CaptureService, choice.id)
                if (!LocalModels.isComplete(file, choice.id)) {
                    throw IllegalStateException(UiText.modelIncomplete)
                }
                modelPath = file?.absolutePath
                memoryNote = choice.note
                android.util.Log.d(
                    "MemoryGuard",
                    "preferred=${prefs.localModelId} chosen=${choice.id} avail=${MemoryGuard.info(this@CaptureService).availMb}MB"
                )
            }
        } else if (prefs.engine == Engine.QWEN) {
            val mem = MemoryGuard.info(this@CaptureService)
            if (mem.availMb < 2200 || mem.totalMb < 5500) {
                val localPrefs = prefs.copy(engine = Engine.LOCAL)
                val fallback = MemoryGuard.resolveLocalModel(this@CaptureService, localPrefs)
                    ?: throw IllegalStateException(
                        UiText.qwenLowRam(mem.availMb)
                    )
                prefs = localPrefs
                modelPath = LocalModels.fileFor(this@CaptureService, fallback.id)?.absolutePath
                memoryNote = UiText.qwenFallbackWhisper(
                    LocalModels.byId(fallback.id)?.title ?: fallback.id
                )
            } else {
                modelPath = prefsStore.modelPath(prefs.engine)
            }
        } else {
            modelPath = prefsStore.modelPath(prefs.engine)
        }

        var local = EngineFactory.create(prefs, modelPath)
        engine = local
        memoryNote?.let { SessionBus.setNote(it) }
        // Pengurang derau eksperimental (model GTCRN diunduh terpisah).
        if (prefs.denoise) {
            val handle = DenoiseModel.open(this@CaptureService, prefs.denoiseModel)
            if (handle == null) {
                SessionBus.setNote(UiText.denoiseModelMissing)
            } else {
                val enh = runCatching { SpeechEnhancer(prefs.denoiseModel, handle.paths) }.getOrNull()
                if (enh?.available == true) {
                    enhancer = enh
                    denoiseHandle = handle
                } else {
                    try { enh?.close() } catch (_: Throwable) {}
                    try { handle.close() } catch (_: Throwable) {}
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
        if (running) SessionBus.running(if (needsWarmup) loadingText else readyStatus)

        // At most ~12 MB of queued PCM, even if an API stalls. A full queue
        // signals an explicit incomplete session rather than silently dropping audio.
        val queue = Channel<Segment>(24)
        fun enqueue(segment: Segment) {
            if (queue.trySend(segment).isFailure) {
                SessionBus.fail(if (UiStrings.isEnglish) "Audio backlog full; recording stopped. Some audio was not transcribed."
                    else "Antrean audio penuh; perekaman dihentikan. Sebagian audio belum ditranskripsi.")
                scope.launch { shutdown(UiText.sessionFinished) }
                throw CancellationException("Audio backlog full")
            }
        }
        val worker = launch {
            if (needsWarmup) local.warmUp()
            if (running) SessionBus.status(readyStatus)
            // Pengenal pembicara dimuat di worker agar perekaman bisa mulai duluan.
            val speaker = if (prefs.speakerId) {
                runCatching { SpeakerIdentifier(this@CaptureService) }.getOrNull()?.also {
                    speakerRef = it
                    if (!it.hasModel) {
                        SessionBus.setNote(
                            UiText.speakerModelHint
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
                        next.fromDevice != first.fromDevice ||
                        next.offsetMs > batch.last().offsetMs + batch.last().pcm.size / 16L + 800
                    ) {
                        pending = next
                        break
                    }
                    batch.add(next)
                    samples += next.pcm.size
                    if (samples >= 12 * 16000) break
                }

                if (MemoryGuard.info(this@CaptureService).availMb < 120) {
                    SessionBus.fail(UiText.lowRamStopped)
                    throw IllegalStateException(UiText.lowRamStopped)
                }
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
                    val guess = speaker?.let {
                        runCatching { it.identify(toFloat(audio)) }.getOrNull()
                    }
                    val turn = guess?.let { g ->
                        diarizer?.let { d -> runCatching { d.assign(g) }.getOrNull() }
                    }
                    val text = try {
                        local.transcribe(audio, 16000)
                    } catch (failure: Exception) {
                        if (failure is CancellationException || !local.isCloud) throw failure
                        val choice = MemoryGuard.resolveLocalModel(this@CaptureService, prefs)
                            ?: throw failure
                        val path = LocalModels.fileFor(this@CaptureService, choice.id)?.absolutePath
                            ?: throw failure
                        val fallback = EngineFactory.create(prefs.copy(engine = Engine.LOCAL, localModelId = choice.id), path)
                        local.close()
                        local = fallback
                        engine = fallback
                        SessionBus.setNote(UiText.engineNotAvailableLocal(UiText.engineTitle(prefs.engine)))
                        fallback.transcribe(audio, 16000)
                    }
                    currentCoroutineContext().ensureActive()
                    if (!acceptResults) break
                    if (text.isNotBlank()) {
                        val out = Translator.process(text, prefs)
                        currentCoroutineContext().ensureActive()
                        if (!acceptResults) break
                        SessionBus.addLine(
                            text = out,
                            source = first.source,
                            engine = local.label,
                            audioOffsetMs = first.offsetMs,
                            speaker = turn?.name ?: guess?.name,
                            speakerGender = turn?.gender ?: guess?.gender,
                            speakerEmb = turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64,
                            speakerProfileId = turn?.profileId ?: guess?.profile?.id
                        )
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    // Do not report success after an untranscribed segment.
                    throw IllegalStateException(t.message ?: UiText.transcriptionFailed, t)
                }
                if (running) SessionBus.status(UiStrings.s169)
            }
        }

        val jobs = mutableListOf<Job>()
        val needsMic = prefs.mode != CaptureMode.DEVICE
        val needsDevice = prefs.mode != CaptureMode.MIC

        if (needsMic) {
            jobs += launch {
                val detector = if (prefs.soundDetection && MemoryGuard.info(this@CaptureService).availMb > 250)
                    runCatching { SoundDetector(this@CaptureService, prefs.soundThreshold, UiText.soundLabelLanguage(prefs)) }.getOrNull()
                else null
                try {
                    val rec = openMic() ?: throw IllegalStateException(UiText.micOpenFailed)
                    synchronized(records) { records += rec }
                    recordLoop(
                        rec, inputRate = 16000, stereo = false, fromDevice = false,
                        vad = VadSegmenter(16000), sound = detector, micGain = prefs.micGain
                    ) { pcm, offset -> enqueue(Segment(pcm, SourceApp("", UiText.microphone), false, offset)) }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (running) throw t
                } finally {
                    detector?.close()
                }
            }
        }

        if (needsDevice) {
            jobs += launch {
                val detector = if (prefs.soundDetection && MemoryGuard.info(this@CaptureService).availMb > 250)
                    runCatching { SoundDetector(this@CaptureService, prefs.soundThreshold, UiText.soundLabelLanguage(prefs)) }.getOrNull()
                else null
                try {
                    val opened = openDevice() ?: throw IllegalStateException(
                        UiText.appAudioOpenFailed
                    )
                    val rec = opened.first
                    synchronized(records) { records += rec }
                    recordLoop(
                        rec, inputRate = 48000, stereo = opened.second, fromDevice = true,
                        vad = VadSegmenter(16000), sound = detector
                    ) { pcm, offset ->
                        enqueue(Segment(pcm, deviceSource(), true, offset))
                    }
                } catch (t: Throwable) {
                    if (t is CancellationException) throw t
                    if (running) throw t
                } finally {
                    detector?.close()
                }
            }
        }

        try {
            jobs.forEach { it.join() }
            queue.close()
            worker.join()
        } finally {
            queue.cancel()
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
        }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
    }

    @SuppressLint("MissingPermission")
    private fun openDevice(): Pair<AudioRecord, Boolean>? {
        // AudioPlaybackCaptureConfiguration butuh API 29 (Android 10)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val proj = projection ?: return null
        val rate = 48000
        fun build(channels: Int): AudioRecord? = runCatching {
            val builder = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
            if (prefs.filterApps) {
                require(prefs.selectedApps.isNotEmpty()) { "Select an app to capture" }
                val uids = prefs.selectedApps.map { packageManager.getApplicationInfo(it, 0).uid }.toSet()
                require(uids.isNotEmpty())
                uids.forEach { builder.addMatchingUid(it) }
            }
            val cfg = builder.build()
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

    private fun deviceSource(): SourceApp {
        val selected = prefs.selectedApps
        if (prefs.filterApps && selected.size == 1) {
            val pkg = selected.single()
            // A single selected package is only an unambiguous label when its
            // Android UID is not shared with other packages.
            val unique = runCatching {
                val uid = packageManager.getApplicationInfo(pkg, 0).uid
                val owners = packageManager.getPackagesForUid(uid)?.filterNotNull().orEmpty()
                owners.count { it == pkg } == 1 && owners.size == 1
            }.getOrDefault(false)
            if (unique) {
                val label = runCatching {
                    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                return SourceApp(pkg, label)
            }
        }
        return SourceApp("device", UiText.appAudioMixedLabel)
    }

    private suspend fun recordLoop(
        record: AudioRecord,
        inputRate: Int,
        stereo: Boolean,
        fromDevice: Boolean,
        vad: VadSegmenter,
        sound: SoundDetector? = null,
        micGain: Float = 1f,
        emit: suspend (ShortArray, Long) -> Unit
    ) = withContext(Dispatchers.Default) {
        val channels = if (stereo) 2 else 1
        val frame = 20 // ms
        val buffer = ShortArray(inputRate / 1000 * frame * channels)
        val resampler = if (inputRate != 16000) AudioUtil.StreamingResampler(inputRate, 16000) else null
        var endOffset = audioNow()
        suspend fun processPcm(pcmRaw: ShortArray) {
            val pcm16 = if (!fromDevice && micGain != 1f) {
                AudioUtil.applyGain(pcmRaw, micGain)
            } else pcmRaw
            if (pcm16.isEmpty()) return
            endOffset = audioNow()
            sound?.let { det ->
                val offset = endOffset
                try {
                    det.feed(pcm16, offset).forEach { (label, at) ->
                        SessionBus.addSound(label, at)
                    }
                } catch (_: Throwable) {}
            }
            val segment = vad.push(pcm16)
            SessionBus.offerAmplitude(vad.level)
            SessionBus.pushWave(vad.instantLevel)
            if (segment != null && segment.size >= 1600) {
                SessionBus.status(UiText.processingSegment)
                emit(segment, (endOffset - segment.size / 16L).coerceAtLeast(0L))
            }
        }
        try {
            if (!running) return@withContext
            record.startRecording()
            var consecutiveErrors = 0
            while (isActive && running) {
                val n = record.read(buffer, 0, buffer.size)
                if (n <= 0) {
                    if (n < 0 && ++consecutiveErrors >= 3 && running)
                        error(UiText.recordStartFailed("AudioRecord.read: $n"))
                    delay(20)
                    continue
                }
                consecutiveErrors = 0
                val snap = buffer.copyOf(n)
                val mono = if (stereo) AudioUtil.stereoToMono(snap, n / 2) else snap
                processPcm(resampler?.process(mono) ?: mono)
            }
        } finally {
            try {
                if (currentCoroutineContext().isActive) {
                    // Flush the resampler tail through the same gain/sound/VAD path.
                    resampler?.flush()?.takeIf { it.isNotEmpty() }?.let { tail -> processPcm(tail) }
                    vad.flush()?.let { emit(it, (endOffset - it.size / 16L).coerceAtLeast(0L)) }
                }
            } finally {
            try { record.stop() } catch (_: Throwable) {}
            try { record.release() } catch (_: Throwable) {}
            synchronized(records) { records.remove(record) }
            }
        }
    }

    // ---------------------------------------------------------------- Android STT

    private suspend fun runAndroidSpeech() = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !EngineResolver.isOfflineAndroidAvailable(this@CaptureService)) {
            throw IllegalStateException(UiText.androidSttUnavailable)
        }
        val handler = Handler(Looper.getMainLooper())
        mainHandler = handler
        val onDevice = true
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this@CaptureService)
        val finalResult = kotlinx.coroutines.CompletableDeferred<Unit>()
        var utteranceOffset = audioNow()
        speech = recognizer
        android.util.Log.i("CaptureService", "AndroidSTT onDevice=$onDevice")

        var currentLocale = id.notula.app.core.LangCodes.androidLocale(prefs.language) ?: Locale.getDefault()
        var retriedWithDefaultLocale = false
        var consecutiveFailures = 0
        var listeningStarted = false
        var translationPending = false
        var pendingTranslation: Job? = null
        var pendingRawText = ""
        var pendingRawOffset = 0L
        val pendingRawCommitted = java.util.concurrent.atomic.AtomicBoolean(false)
        var currentSignal: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        var attemptToken = 0
        var watchdog: Runnable? = null

        fun recognitionIntent(target: Locale) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, target.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, onDevice)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
        }

        fun failAndStop(message: String) {
            if (!running) {
                finalResult.complete(Unit)
                return
            }
            SessionBus.fail(message)
            handler.removeCallbacksAndMessages(null)
            try { recognizer.stopListening() } catch (_: Throwable) {}
            finalResult.complete(Unit)
            scope.launch { shutdown(message) }
        }

        fun armWatchdog(delayMs: Long = 20_000L) {
            watchdog?.let { handler.removeCallbacks(it) }
            val token = attemptToken
            val task = Runnable {
                if (running && token == attemptToken && (listeningStarted || translationPending)) {
                    failAndStop(UiText.androidSpeechTimeout)
                }
            }
            watchdog = task
            handler.postDelayed(task, delayMs)
        }

        var listenRef: (() -> Unit)? = null
        fun scheduleListen(delayMs: Long = 350L) {
            if (!running) return
            watchdog?.let { handler.removeCallbacks(it) }
            handler.postDelayed({ listenRef?.invoke() }, delayMs)
        }

        fun listen() {
            if (!running) return
            listeningStarted = false
            currentSignal = kotlinx.coroutines.CompletableDeferred()
            attemptToken++
            val started = runCatching { recognizer.startListening(recognitionIntent(currentLocale)) }.isSuccess
            if (!started) {
                consecutiveFailures++
                if (consecutiveFailures >= 5) {
                    failAndStop(UiText.androidSpeechTimeout)
                } else {
                    SessionBus.status(UiText.androidSpeechTimeout)
                    scheduleListen(800L)
                }
                return
            }
            listeningStarted = true
            armWatchdog()
        }
        listenRef = { listen() }

        suspend fun querySupport(target: Locale): android.speech.RecognitionSupport? {
            if (Build.VERSION.SDK_INT < 33) return null
            return withTimeoutOrNull(4_000) {
                kotlinx.coroutines.suspendCancellableCoroutine<android.speech.RecognitionSupport?> { cont ->
                    runCatching {
                        recognizer.checkRecognitionSupport(
                            recognitionIntent(target),
                            androidx.core.content.ContextCompat.getMainExecutor(this@CaptureService),
                            object : android.speech.RecognitionSupportCallback {
                                override fun onError(error: Int) {
                                    if (cont.isActive) cont.resume(null)
                                }

                                override fun onSupportResult(recognitionSupport: android.speech.RecognitionSupport) {
                                    if (cont.isActive) cont.resume(recognitionSupport)
                                }
                            }
                        )
                    }.onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
        }

        @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
        fun statusFor(target: Locale, support: android.speech.RecognitionSupport): id.notula.app.core.AndroidSpeechSupport.Status =
            id.notula.app.core.AndroidSpeechSupport.classify(
                target.toLanguageTag(),
                support.installedOnDeviceLanguages.toList(),
                support.pendingOnDeviceLanguages.toList(),
                support.supportedOnDeviceLanguages.toList()
            )

        // API 33+ can distinguish installed/download-needed/unsupported before
        // recording starts; older APIs rely on the bounded runtime errors below.
        if (Build.VERSION.SDK_INT >= 33) {
            val support = querySupport(currentLocale)
            if (!running) {
                finalResult.complete(Unit)
                return@withContext
            }
            if (support != null) {
                var status = statusFor(currentLocale, support)
                if (status == id.notula.app.core.AndroidSpeechSupport.Status.UNSUPPORTED) {
                    val defaultLocale = Locale.getDefault()
                    if (!retriedWithDefaultLocale &&
                        defaultLocale.toLanguageTag() != currentLocale.toLanguageTag()
                    ) {
                        val defaultSupport = querySupport(defaultLocale)
                        if (!running) {
                            finalResult.complete(Unit)
                            return@withContext
                        }
                        val defaultStatus = defaultSupport?.let { statusFor(defaultLocale, it) }
                            ?: id.notula.app.core.AndroidSpeechSupport.Status.UNKNOWN
                        if (defaultStatus != id.notula.app.core.AndroidSpeechSupport.Status.UNSUPPORTED) {
                            retriedWithDefaultLocale = true
                            currentLocale = defaultLocale
                            SessionBus.status(UiText.langUnsupportedFallback)
                            status = defaultStatus
                        }
                    }
                }
                when (status) {
                    id.notula.app.core.AndroidSpeechSupport.Status.NEEDS_DOWNLOAD -> {
                        val started = runCatching {
                            recognizer.triggerModelDownload(recognitionIntent(currentLocale))
                        }.isSuccess
                        failAndStop(
                            if (started) UiText.androidLanguageDownloadStarted
                            else UiText.androidLanguageUnavailable
                        )
                        return@withContext
                    }
                    id.notula.app.core.AndroidSpeechSupport.Status.UNSUPPORTED -> {
                        failAndStop(UiText.androidLanguageUnsupported)
                        return@withContext
                    }
                    else -> Unit
                }
            }
        }
        if (!running) {
            finalResult.complete(Unit)
            return@withContext
        }

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                if (!running) return
                listeningStarted = true
                SessionBus.running(UiStrings.s169)
                armWatchdog()
            }

            override fun onRmsChanged(rmsdB: Float) {
                val v = ((rmsdB + 2f) / 14f).coerceIn(0f, 1f)
                SessionBus.setAmplitude(v)
                SessionBus.pushWave(v)
            }

            override fun onBeginningOfSpeech() { utteranceOffset = audioNow() }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                SessionBus.status(UiText.processing)
            }

            override fun onError(error: Int) {
                currentSignal?.complete(Unit)
                if (!running || !acceptResults) { finalResult.complete(Unit); return }
                watchdog?.let { handler.removeCallbacks(it) }
                listeningStarted = false
                fun transientFailure(message: String, delayMs: Long) {
                    consecutiveFailures++
                    if (consecutiveFailures >= 5) {
                        failAndStop(message)
                        return
                    }
                    SessionBus.status(message)
                    scheduleListen(delayMs)
                }
                when (error) {
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        failAndStop(UiText.micDenied)
                        return
                    }
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                        SessionBus.running(UiStrings.s169)
                        scheduleListen(450L)
                        return
                    }
                    SpeechRecognizer.ERROR_CLIENT -> {
                        transientFailure(UiText.recognizerLost, 600L)
                        return
                    }
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> {
                        transientFailure(UiText.networkProblem, 1000L)
                        return
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                        transientFailure(UiText.busyWaiting, 1000L)
                        return
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> {
                        val defaultLocale = Locale.getDefault()
                        if (!retriedWithDefaultLocale &&
                            defaultLocale.toLanguageTag() != currentLocale.toLanguageTag()
                        ) {
                            retriedWithDefaultLocale = true
                            currentLocale = defaultLocale
                            SessionBus.status(UiText.langUnsupportedFallback)
                            scheduleListen(600L)
                        } else {
                            failAndStop(UiText.androidLanguageUnsupported)
                        }
                        return
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                        val started = Build.VERSION.SDK_INT >= 33 && runCatching {
                            recognizer.triggerModelDownload(recognitionIntent(currentLocale))
                        }.isSuccess
                        failAndStop(
                            if (started) UiText.androidLanguageDownloadStarted
                            else UiText.androidLanguageUnavailable
                        )
                        return
                    }
                    else -> {
                        transientFailure(UiText.recognizeFailed(error), 1000L)
                        return
                    }
                }
            }

            override fun onResults(results: android.os.Bundle?) {
                if (!acceptResults) {
                    currentSignal?.complete(Unit)
                    finalResult.complete(Unit)
                    return
                }
                if (pendingTranslation?.isActive == true) return
                currentSignal?.complete(Unit)
                watchdog?.let { handler.removeCallbacks(it) }
                listeningStarted = false
                attemptToken++
                consecutiveFailures = 0
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                val offset = utteranceOffset
                SessionBus.setInterim("")
                translationPending = true
                pendingRawText = text
                pendingRawOffset = offset
                pendingRawCommitted.set(false)
                val job = scope.launch {
                    val out = if (text.isNotBlank()) {
                        withTimeoutOrNull(ANDROID_TRANSLATION_TIMEOUT_MS) {
                            runCatching { Translator.process(text, prefs) }.getOrNull()
                        }?.takeIf { it.isNotBlank() } ?: text
                    } else ""
                    if (acceptResults && out.isNotBlank()) {
                        SessionBus.addLine(
                            out, SourceApp("", UiText.microphone), "Android on-device",
                            audioOffsetMs = offset
                        )
                        pendingRawCommitted.set(true)
                    }
                    withContext(Dispatchers.Main) {
                        translationPending = false
                        if (running) scheduleListen(250L) else finalResult.complete(Unit)
                    }
                }
                pendingTranslation = job
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (!running) return
                val text = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                SessionBus.setInterim(text)
                armWatchdog()
            }

            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })

        listen()

        // tahan coroutine tetap hidup sampai dihentikan
        while (running) delay(100)
        handler.removeCallbacksAndMessages(null)
        try { recognizer.stopListening() } catch (_: Throwable) {}
        if (acceptResults) {
            // During normal Stop, a delayed final callback is still owned by
            // this session (acceptResults remains true until pipeline drain).
            val signal = currentSignal
            if (listeningStarted && signal != null) {
                val arrived = withTimeoutOrNull(3_000) { signal.await() } != null
                if (!arrived) {
                    SessionBus.fail(if (UiStrings.isEnglish) "Final Android speech result timed out" else "Hasil ucapan terakhir habis waktu")
                }
            }
            // Drain translation with a bounded budget; fall back to the raw text
            // rather than silently dropping the last utterance.
            val translation = pendingTranslation
            if (translation != null && acceptResults) {
                val finished = withTimeoutOrNull(ANDROID_TRANSLATION_DRAIN_MS) { translation.join() } != null
                if (!finished) {
                    translation.cancel()
                    if (pendingRawCommitted.compareAndSet(false, true) && pendingRawText.isNotBlank()) {
                        SessionBus.addLine(
                            pendingRawText, SourceApp("", UiText.microphone), "Android on-device",
                            audioOffsetMs = pendingRawOffset
                        )
                        SessionBus.setNote(UiText.androidTranslationTimeoutRaw)
                    }
                    finalResult.complete(Unit)
                }
            }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!running) return
        val mem = MemoryGuard.info(this)
        if (mem.availMb < 200) {
            scope.launch {
                SessionBus.fail(UiText.ramNeededStop)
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
        if (!running || tearingDown) return false
        tearingDown = true
        running = false
        return true
    }

    private suspend fun shutdown(reason: String) {
        if (!claimStop()) return
        SessionBus.stopping()
        android.util.Log.i("CaptureService", "Stopping session")
        timerJob?.cancel()
        memoryJob?.cancel()
        synchronized(records) { records.toList() }.forEach { r -> try { r.stop() } catch (_: Throwable) {} }

        val pipeline = pipelineJob
        if (pipeline != null && withTimeoutOrNull(90_000) { pipeline.join() } == null) {
            acceptResults = false
            pipeline.cancel()
            SessionBus.fail(if (UiStrings.isEnglish) "Stopped before all pending audio finished"
                else "Dihentikan sebelum semua audio selesai diproses")
        }
        acceptResults = false
        checkpointJob?.cancel()
        checkpointJob?.join()
        withContext(Dispatchers.Main) {
            mainHandler?.removeCallbacksAndMessages(null)
            try { speech?.destroy() } catch (_: Throwable) {}
            speech = null
            mainHandler = null
            try { projection?.stop() } catch (_: Throwable) {}
            projection = null
        }
        try { speakerRef?.close() } catch (_: Throwable) {}; speakerRef = null
        try { enhancer?.close() } catch (_: Throwable) {}; enhancer = null
        try { denoiseHandle?.close() } catch (_: Throwable) {}; denoiseHandle = null
        try { engine?.close() } catch (_: Throwable) {}; engine = null
        wakeLock?.let { try { if (it.isHeld) it.release() } catch (_: Throwable) {} }
        wakeLock = null
        try { persistSession() } catch (e: Exception) {
            SessionBus.fail(if (UiStrings.isEnglish) "Could not save transcript history" else "Gagal menyimpan riwayat transkrip")
        } finally {
            History.store.endSession(sessionId, ownerToken)
        }
        SessionBus.stop(keepError = SessionBus.status.value == CaptureStatus.ERROR)
        withContext(Dispatchers.Main) {
            ServiceCompat.stopForeground(this@CaptureService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun persistSession() {
        val lines = SessionBus.lines.value
        if (lines.isEmpty() || lines == lastPersisted) return
        History.store.save(Session(sessionId, startedAt, System.currentTimeMillis(), lines), ownerToken)
        lastPersisted = lines
    }

    override fun onDestroy() {
        running = false
        acceptResults = false
        try { speech?.destroy() } catch (_: Throwable) {}
        // Hanya stop(): pelepasan AudioRecord tetap di recordLoop (finally) agar
        // tidak ada dua thread yang menutup objek yang sama.
        val open = synchronized(records) { records.toList() }
        open.forEach { r -> try { r.stop() } catch (_: Throwable) {} }
        try { projection?.stop() } catch (_: Throwable) {}
        wakeLock?.let { try { if (it.isHeld) it.release() } catch (_: Throwable) {} }
        if (id.notula.app.core.SessionGuard.owns(ownerToken)) {
            if (SessionBus.status.value in setOf(CaptureStatus.RUNNING, CaptureStatus.STARTING, CaptureStatus.STOPPING))
                SessionBus.fail(if (UiStrings.isEnglish) "Recording ended unexpectedly; saved checkpoints remain in History" else "Perekaman berhenti; riwayat terakhir tersimpan")
            // Cancellation cannot interrupt an in-flight native inference call. Retain
            // ownership until all children have actually exited, preventing old audio
            // or a checkpoint from leaking into the next recording.
            scope.coroutineContext[Job]?.invokeOnCompletion {
                if (sessionId.isNotBlank()) History.store.endSession(sessionId, ownerToken)
                id.notula.app.core.SessionGuard.release(ownerToken)
            }
        }
        scope.cancel()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notif

    private fun createChannel() {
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

package id.notula.app.stt

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import android.content.Context
import android.net.Uri
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.Prefs
import id.notula.app.core.Session
import id.notula.app.core.SessionBus
import id.notula.app.core.SourceApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Transkripsi file audio yang diimpor pengguna (voice note, rekaman, dsb.). */
object FileJob {

    data class State(
        val active: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val fileName: String = "",
        val finished: Boolean = false,
        val error: String? = null,
        val warning: String? = null,
        /** Jumlah baris ucapan (bukan baris bunyi) yang tersimpan di Riwayat. */
        val savedLines: Int = 0
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Guard start atomik: ketukan ganda tidak meloloskan dua job. */
    private val running = AtomicBoolean(false)

    @Volatile private var cancelled = false
    @Volatile private var job: Job? = null
    @Volatile private var activeEngine: SttEngine? = null
    private val stateLock = Any()
    /** Nomor run aktif; mencegah run lama menimpa handle/state run baru. */
    private var runSeq = 0L

    /** Penanda pembatalan oleh pengguna di tahap pra-pemrosesan mana pun. */
    private class JobCancelled : Exception()

    fun clear() {
        synchronized(stateLock) {
            if (!running.get()) _state.value = State()
        }
    }

    fun cancel() {
        synchronized(stateLock) {
            if (running.get()) {
                cancelled = true
                runCatching { activeEngine?.abort() }
                job?.cancel()
            }
        }
    }

    private fun checkCancelled() {
        if (cancelled) throw JobCancelled()
    }

    fun start(context: Context, uri: Uri, fileName: String) {
        val myRun: Long
        synchronized(stateLock) {
            if (!running.compareAndSet(false, true)) return
            cancelled = false
            runSeq++
            myRun = runSeq
        }
        // Jangan tahan Activity Context di singleton selama pemrosesan panjang.
        val appCtx = context.applicationContext
        // Klaim sesi secara atomik SEBELUM kembali: mencegah balapan dengan
        // live capture yang dimulai tepat setelah impor ditekan.
        val sessionToken = try {
            SessionBus.tryStartToken(UiText.audioFileSourceLabel)
        } catch (t: Throwable) {
            synchronized(stateLock) {
                if (myRun == runSeq) {
                    _state.value = State(
                        active = false, error = t.message ?: UiStrings.s085
                    )
                    running.set(false)
                }
            }
            return
        }
        if (sessionToken == 0L) {
            synchronized(stateLock) {
                if (myRun == runSeq) {
                    _state.value = State(
                        active = false, error = id.notula.app.core.UiStrings.s365
                    )
                    running.set(false)
                }
            }
            return
        }
        _state.value = State(active = true, fileName = fileName)

        val startedJob = scope.launch {
            val started = System.currentTimeMillis()
            var finishedOk = false
            var engineRef: SttEngine? = null
            var speakerRef: SpeakerIdentifier? = null
            var warmup: Deferred<Unit>? = null
            val warmupFailure = AtomicReference<Throwable?>(null)
            var activeModelId: String? = null
            var failedSegments = 0
            var lastError: String? = null
            var producedLines = 0
            try {
                checkCancelled()
                val basePrefs = History.prefs.prefs
                val resolved = id.notula.app.core.EngineResolver.resolve(appCtx, basePrefs)
                var prefs = if (resolved.engine != basePrefs.engine) {
                    basePrefs.copy(engine = resolved.engine)
                } else basePrefs
                if (prefs.engine == id.notula.app.core.Engine.ANDROID) {
                    throw IllegalStateException(UiText.androidEngineMicOnly)
                }
                fun resolveLocal(p: Prefs): Pair<String?, String> {
                    val choice = MemoryGuard.resolveLocalModel(appCtx, p)
                        ?: throw IllegalStateException(
                            UiText.noLocalModel(MemoryGuard.summary(appCtx))
                        )
                    choice.note?.let { SessionBus.setNote(it, sessionToken) }
                    if (choice.id == "custom") {
                        val custom = p.customModelPath?.takeIf { path ->
                            java.io.File(path).let { it.isFile && it.length() > 0L }
                        } ?: throw IllegalStateException(UiText.modelIncomplete)
                        return custom to "custom"
                    }
                    if (choice.id.isBlank() || !LocalModels.isInstalled(appCtx, choice.id)) {
                        throw IllegalStateException(UiText.modelIncomplete)
                    }
                    val path = if (id.notula.app.core.ModelPaths.isSafMode()) {
                        "saf://${choice.id}"
                    } else LocalModels.fileFor(appCtx, choice.id)?.absolutePath
                    return path to choice.id
                }
                val modelPath: String? = when (prefs.engine) {
                    id.notula.app.core.Engine.LOCAL -> {
                        val (path, id) = resolveLocal(prefs)
                        activeModelId = id
                        path
                    }
                    id.notula.app.core.Engine.QWEN -> {
                        activeModelId = "qwen"
                        if (!MemoryGuard.canRunQwen(appCtx, prefs)) {
                            val localPrefs = prefs.copy(engine = id.notula.app.core.Engine.LOCAL)
                            val (path, id) = try {
                                resolveLocal(localPrefs)
                            } catch (_: IllegalStateException) {
                                throw IllegalStateException(
                                    UiText.qwenLowRam(MemoryGuard.info(appCtx).availMb)
                                )
                            }
                            prefs = localPrefs
                            activeModelId = id
                            path
                        } else History.prefs.modelPath(prefs.engine)
                    }
                    else -> History.prefs.modelPath(prefs.engine)
                }
                val engine = EngineFactory.create(prefs, modelPath)
                engineRef = engine
                synchronized(stateLock) {
                    if (cancelled) throw JobCancelled()
                    activeEngine = engine
                }
                checkCancelled()
                SessionBus.setEngineLabel("${engine.label} · file", sessionToken)
                SessionBus.running(UiText.decodingAudio, sessionToken)
                resolved.message?.let { SessionBus.setNote(it, sessionToken) }

                // Decode streaming -> VAD/sound detector: PCM penuh tidak pernah
                // ditampung sebagai satu ShortArray besar (puncak heap turun).
                val rawSegments = withContext(Dispatchers.IO) {
                    decodeAndSegment(appCtx, uri, prefs, sessionToken, warmupFailure)
                }
                if (rawSegments.isEmpty()) error(UiText.noSpeechInFile)
                val segments: ArrayList<Pair<Long, ShortArray>> = rawSegments
                if (prefs.denoise) {
                    val handle = DenoiseModel.open(appCtx, prefs.denoiseModel)
                    if (handle != null) {
                        SessionBus.status(UiText.reducingNoise, sessionToken)
                        var enh: SpeechEnhancer? = null
                        try {
                            enh = runCatching { SpeechEnhancer(prefs.denoiseModel, handle.paths) }.getOrNull()
                            checkCancelled()
                            if (enh?.available == true) {
                                // Ganti per segmen di tempat: segmen lama bisa
                                // dibebaskan GC, bukan membuat salinan penuh.
                                for (i in segments.indices) {
                                    checkCancelled()
                                    warmupFailure.get()?.let { throw it }
                                    if (MemoryGuard.info(appCtx).availMb < 120L) {
                                        error(UiText.lowRamStopped)
                                    }
                                    val offset = segments[i].first
                                    val seg = segments[i].second
                                    val out = runCatching { enh.process(seg) }.getOrNull()
                                    segments[i] = offset to (out?.takeIf { it.isNotEmpty() } ?: seg)
                                }
                            }
                        } finally {
                            runCatching { enh?.close() }
                            runCatching { handle.close() }
                        }
                        if (enh == null || enh.available != true) {
                            SessionBus.setNote(UiText.denoiseUnavailable, sessionToken)
                        }
                    } else {
                        SessionBus.setNote(UiText.denoiseModelMissing, sessionToken)
                    }
                }

                // Muat model STT SETELAH decode/denoise agar puncak memori
                // tidak bertumpuk dengan PCM file + enhancer/denoiser.
                checkCancelled()
                warmup = if (prefs.engine == id.notula.app.core.Engine.LOCAL ||
                    prefs.engine == id.notula.app.core.Engine.QWEN
                ) scope.async {
                    try {
                        engine.warmUp()
                    } catch (t: Throwable) {
                        if (t !is CancellationException) warmupFailure.set(t)
                        throw t
                    }
                } else null
                _state.value = _state.value.copy(total = segments.size)
                checkCancelled()
                warmupFailure.get()?.let { throw it }
                val speaker = if (prefs.speakerId) {
                    runCatching { SpeakerIdentifier(appCtx) }.getOrNull()
                } else null
                speakerRef = speaker
                val diarizer = if (prefs.speakerId && prefs.diarize) {
                    SessionDiarizer(prefs.diarizeThreshold)
                } else null
                val warmupJob = warmup
                if (warmupJob != null) {
                    SessionBus.status(UiText.loadingLocalModel, sessionToken)
                    // Tunggu warmup tapi tetap responsif terhadap cancel;
                    // join penutupnya ada di finally sebelum engine.close().
                    while (withTimeoutOrNull(200L) { warmupJob.await() } == null) {
                        checkCancelled()
                    }
                }
                segments.forEachIndexed { index, (offsetMs, seg) ->
                    checkCancelled()
                    warmupFailure.get()?.let { throw it }
                    if (MemoryGuard.info(appCtx).availMb < 120L) {
                        error(UiText.lowRamStopped)
                    }
                    SessionBus.status(UiText.transcribingPart(index + 1, segments.size), sessionToken)
                    val text = try {
                        engine.transcribe(seg, 16000)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        if (t is OutOfMemoryError) {
                            // Model terlalu besar untuk heap: tolak agar tidak
                            // OOM berulang di setiap segmen berikutnya.
                            val bad = activeModelId
                            if (prefs.engine == id.notula.app.core.Engine.LOCAL &&
                                !bad.isNullOrBlank() && bad != "custom"
                            ) {
                                runCatching {
                                    History.prefs.update {
                                        it.copy(rejectedModels = it.rejectedModels + bad)
                                    }
                                }
                            }
                            throw t
                        }
                        failedSegments++
                        lastError = t.message ?: UiText.transcriptionFailed
                        SessionBus.status(lastError ?: UiText.transcriptionFailed, sessionToken)
                        ""
                    }
                    checkCancelled()
                    if (text.isNotBlank()) {
                        val out = runCatching { Translator.process(text, prefs) }.getOrElse { e ->
                            if (e is CancellationException) throw e
                            text
                        }
                        val guess = speaker?.let {
                            runCatching {
                                it.identify(
                                    FloatArray(seg.size) { i -> seg[i] / 32768f },
                                    useRegisteredProfiles = prefs.speakerId
                                )
                            }.getOrNull()
                        }
                        val turn = guess?.let { g ->
                            diarizer?.let { d -> runCatching { d.assign(g) }.getOrNull() }
                        }
                        val appended = SessionBus.addLine(
                            text = out,
                            source = SourceApp("file", UiText.audioFileSourceLabel),
                            engine = engine.label,
                            // Offset asli segmen di file, termasuk jeda
                            // hening yang dibuang VAD.
                            audioOffsetMs = offsetMs,
                            speaker = if (prefs.speakerId) turn?.name ?: guess?.name else null,
                            speakerGender = if (prefs.speakerId)
                                turn?.gender ?: guess?.gender else null,
                            speakerEmb = if (prefs.speakerId)
                                turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64
                            else null,
                            speakerProfileId = if (prefs.speakerId)
                                turn?.profileId ?: guess?.profile?.id else null,
                            token = sessionToken
                        )
                        if (appended) producedLines++
                    }
                    // Lepaskan PCM segmen yang sudah selesai ditranskripsi.
                    segments[index] = offsetMs to ShortArray(0)
                    _state.value = _state.value.copy(done = index + 1)
                }

                checkCancelled()
                if (producedLines == 0 && failedSegments > 0) {
                    error(lastError ?: UiText.transcriptionFailed)
                }
                val lines = SessionBus.lines.value
                val speechLines = lines.count { !it.isSound }
                SessionBus.setLines(lines, token = sessionToken)
                if (lines.isNotEmpty()) {
                    val savedOk = History.store.save(
                        Session(lines = lines, id = UUID.randomUUID().toString(), startedAt = started, endedAt = System.currentTimeMillis())
                    )
                    if (!savedOk) error(UiText.historySaveFailed)
                }
                finishedOk = true
                if (failedSegments > 0) {
                    val warning = UiText.fileDonePartial(speechLines, failedSegments)
                    SessionBus.status(warning, sessionToken)
                    _state.value = _state.value.copy(
                        finished = true, warning = warning, savedLines = speechLines
                    )
                } else {
                    SessionBus.status(UiText.fileDone(speechLines), sessionToken)
                    _state.value = _state.value.copy(finished = true, savedLines = speechLines)
                }
            } catch (e: JobCancelled) {
                SessionBus.status(UiText.cancelled, sessionToken)
                _state.value = _state.value.copy(error = UiText.cancelledByUser)
            } catch (t: Throwable) {
                if (cancelled) {
                    SessionBus.status(UiText.cancelled, sessionToken)
                    _state.value = _state.value.copy(error = UiText.cancelledByUser)
                } else {
                    val msg = if (t is OutOfMemoryError) UiText.modelTooBig
                    else t.message ?: UiStrings.s085
                    SessionBus.fail(msg, token = sessionToken)
                    _state.value = _state.value.copy(error = msg)
                }
            } finally {
                // Cleanup terpusat & idempoten di sini saja (tidak ada lagi
                // close ganda di cabang cancelled/sukses). Warmup wajib
                // selesai dulu sebelum engine.close(): menutup engine saat
                // warmUp masih memuat model native = use-after-free/leak.
                withContext(NonCancellable) {
                    warmup?.cancel()
                    runCatching { warmup?.join() }
                    runCatching { speakerRef?.close() }
                    val toClose = synchronized(stateLock) {
                        val e = engineRef
                        if (activeEngine === e) activeEngine = null
                        engineRef = null
                        e
                    }
                    runCatching { toClose?.closeAndJoin() }
                }
                SessionBus.stop(
                    keepError = !finishedOk &&
                        SessionBus.status.value == id.notula.app.core.CaptureStatus.ERROR,
                    token = sessionToken
                )
                synchronized(stateLock) {
                    if (myRun == runSeq) {
                        // Update state sebelum running=false agar clear() yang
                        // datang setelahnya melihat kondisi akhir yang benar.
                        _state.value = _state.value.copy(active = false)
                        running.set(false)
                        job = null
                    }
                }
            }
        }
        synchronized(stateLock) {
            if (myRun == runSeq) {
                if (cancelled) startedJob.cancel()
                if (running.get()) job = startedJob
            }
        }
    }

    /**
     * Decode streaming lalu segmentasi on-the-fly: PCM 16 kHz masuk ke
     * SoundDetector + VadSegmenter per potongan 100 ms; tidak ada ShortArray
     * penuh sepanjang file yang ditahan di heap. Bila VAD tidak menghasilkan
     * segmen sama sekali, fallback melakukan decode ulang dan memotong rata
     * 20 detik (tanpa menahan PCM penuh + salinan sekaligus).
     */
    private fun decodeAndSegment(
        context: Context,
        uri: Uri,
        prefs: Prefs,
        token: Long,
        warmupFailure: AtomicReference<Throwable?>
    ): ArrayList<Pair<Long, ShortArray>> {
        val out = ArrayList<Pair<Long, ShortArray>>()
        val vad = VadSegmenter(
            sampleRate = 16000,
            silenceMs = 480,
            minSpeechMs = 180,
            maxSegmentMs = 20000
        )
        val det = if (prefs.soundDetection &&
            MemoryGuard.info(context).availMb > 250L
        ) {
            runCatching {
                SoundDetector(context, prefs.soundThreshold, UiText.soundLabelLanguage(prefs))
            }.getOrNull()
        } else null
        try {
            val pending = ShortArray(1600)
            var pendingCount = 0
            var totalSamples = 0L
            var chunks = 0
            fun handleChunk(chunk: ShortArray, startSample: Long) {
                checkCancelled()
                warmupFailure.get()?.let { throw it }
                chunks++
                if ((chunks and 15) == 0) {
                    if (MemoryGuard.info(context).availMb < 96L) error(UiText.lowRamStopped)
                    val rt = Runtime.getRuntime()
                    val used = rt.totalMemory() - rt.freeMemory()
                    if (rt.maxMemory() - used < 64L * 1024L * 1024L) {
                        error(UiText.lowRamStopped)
                    }
                }
                det?.let { d ->
                    runCatching { d.feed(chunk, startSample * 1000L / 16000) }
                        .getOrNull()
                        ?.forEach { (label, at) -> SessionBus.addSound(label, at, token) }
                }
                vad.push(chunk)?.let { seg ->
                    val endSample = startSample + chunk.size
                    out += ((endSample - seg.size).coerceAtLeast(0L)) * 1000L / 16000 to seg
                }
            }
            AudioFileDecoder.decodeStream(context, uri, { cancelled }) { data, count ->
                checkCancelled()
                var off = 0
                while (off < count) {
                    val take = minOf(1600 - pendingCount, count - off)
                    System.arraycopy(data, off, pending, pendingCount, take)
                    pendingCount += take
                    off += take
                    if (pendingCount == 1600) {
                        val chunk = pending.copyOf(1600)
                        handleChunk(chunk, totalSamples)
                        totalSamples += 1600
                        pendingCount = 0
                    }
                }
            }
            if (pendingCount > 0) {
                val chunk = pending.copyOf(pendingCount)
                handleChunk(chunk, totalSamples)
                totalSamples += pendingCount
            }
            val flushed = vad.flushAll()
            val flushedTotal = flushed.sumOf { it.size.toLong() }
            var flushedPos = (totalSamples - flushedTotal).coerceAtLeast(0L)
            flushed.forEach { seg ->
                out += flushedPos * 1000L / 16000 to seg
                flushedPos += seg.size
            }
        } finally {
            runCatching { det?.close() }
        }
        if (out.isNotEmpty()) return out

        // Fallback: file tanpa jeda yang terdeteksi VAD -> potong rata 20 detik.
        val fallback = ArrayList<Pair<Long, ShortArray>>()
        var cur = ShortArray(0)
        var filled = 0
        var chunkStart = 0L
        var total = 0L
        AudioFileDecoder.decodeStream(context, uri, { cancelled }) { data, count ->
            checkCancelled()
            warmupFailure.get()?.let { throw it }
            var off = 0
            while (off < count) {
                if (filled == 0) {
                    checkCancelled()
                    if (MemoryGuard.info(context).availMb < 96L) {
                        error(UiText.lowRamStopped)
                    }
                    val rt = Runtime.getRuntime()
                    if (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory()) <
                        64L * 1024L * 1024L
                    ) error(UiText.lowRamStopped)
                    cur = ShortArray(320_000)
                    chunkStart = total
                }
                val take = minOf(320_000 - filled, count - off)
                System.arraycopy(data, off, cur, filled, take)
                filled += take
                off += take
                total += take
                if (filled == 320_000) {
                    fallback += chunkStart * 1000L / 16000 to cur
                    filled = 0
                }
            }
        }
        if (filled >= 1600) {
            fallback += chunkStart * 1000L / 16000 to cur.copyOf(filled)
        }
        return fallback
    }
}

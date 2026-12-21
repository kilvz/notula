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

/** Transkripsi file audio yang diimpor pengguna (voice note, rekaman, dsb.). */
object FileJob {

    data class State(
        val active: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val fileName: String = "",
        val finished: Boolean = false,
        val error: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Guard start atomik: ketukan ganda tidak meloloskan dua job. */
    private val running = AtomicBoolean(false)

    @Volatile private var cancelled = false
    @Volatile private var job: Job? = null
    private val stateLock = Any()

    /** Penanda pembatalan oleh pengguna di tahap pra-pemrosesan mana pun. */
    private class JobCancelled : Exception()

    fun clear() {
        if (!running.get()) _state.value = State()
    }

    fun cancel() {
        synchronized(stateLock) {
            if (running.get()) {
                cancelled = true
                job?.cancel()
            }
        }
    }

    private fun checkCancelled() {
        if (cancelled) throw JobCancelled()
    }

    fun start(context: Context, uri: Uri, fileName: String) {
        if (!running.compareAndSet(false, true)) return
        // Jangan tahan Activity Context di singleton selama pemrosesan panjang.
        val appCtx = context.applicationContext
        // Klaim sesi secara atomik SEBELUM kembali: mencegah balapan dengan
        // live capture yang dimulai tepat setelah impor ditekan.
        if (!SessionBus.tryStart(UiText.audioFileSourceLabel)) {
            running.set(false)
            _state.value = State(
                active = false, error = id.notula.app.core.UiStrings.s365
            )
            return
        }
        synchronized(stateLock) { cancelled = false }
        _state.value = State(active = true, fileName = fileName)

        val startedJob = scope.launch {
            val started = System.currentTimeMillis()
            var finishedOk = false
            var engineRef: SttEngine? = null
            var speakerRef: SpeakerIdentifier? = null
            var warmup: Deferred<Unit>? = null
            var failedSegments = 0
            var lastError: String? = null
            var producedLines = 0
            try {
                val basePrefs = History.prefs.prefs
                val resolved = id.notula.app.core.EngineResolver.resolve(appCtx, basePrefs)
                var prefs = if (resolved.engine != basePrefs.engine) {
                    basePrefs.copy(engine = resolved.engine)
                } else basePrefs
                if (prefs.engine == id.notula.app.core.Engine.ANDROID) {
                    throw IllegalStateException(UiText.androidEngineMicOnly)
                }
                val modelPath: String? = when (prefs.engine) {
                    id.notula.app.core.Engine.LOCAL -> {
                        if (prefs.localModelId == "custom" && prefs.customModelPath != null) {
                            prefs.customModelPath
                        } else {
                            val choice = id.notula.app.core.MemoryGuard.resolveLocalModel(appCtx, prefs)
                                ?: throw IllegalStateException(
                                    UiText.noLocalModel(id.notula.app.core.MemoryGuard.summary(appCtx))
                                )
                            if (!LocalModels.isInstalled(appCtx, choice.id)) {
                                throw IllegalStateException(UiText.modelIncomplete)
                            }
                            if (id.notula.app.core.ModelPaths.isSafMode()) "saf://${choice.id}"
                            else LocalModels.fileFor(appCtx, choice.id)?.absolutePath
                        }
                    }
                    id.notula.app.core.Engine.QWEN -> {
                        if (!id.notula.app.core.MemoryGuard.canRunQwen(appCtx, prefs)) {
                            val localPrefs = prefs.copy(engine = id.notula.app.core.Engine.LOCAL)
                            val choice = id.notula.app.core.MemoryGuard.resolveLocalModel(appCtx, localPrefs)
                                ?: throw IllegalStateException(
                                    UiText.qwenLowRam(id.notula.app.core.MemoryGuard.info(appCtx).availMb)
                                )
                            if (!LocalModels.isInstalled(appCtx, choice.id)) {
                                throw IllegalStateException(UiText.modelIncomplete)
                            }
                            prefs = localPrefs
                            if (id.notula.app.core.ModelPaths.isSafMode()) "saf://${choice.id}"
                            else LocalModels.fileFor(appCtx, choice.id)?.absolutePath
                        } else History.prefs.modelPath(prefs.engine)
                    }
                    else -> History.prefs.modelPath(prefs.engine)
                }
                val engine = EngineFactory.create(prefs, modelPath)
                engineRef = engine
                checkCancelled()
                warmup = if (prefs.engine == id.notula.app.core.Engine.LOCAL ||
                    prefs.engine == id.notula.app.core.Engine.QWEN
                ) scope.async { engine.warmUp() } else null
                SessionBus.setEngineLabel("${engine.label} · file")
                SessionBus.running("Mendekode audio…")

                var pcm: ShortArray? = withContext(Dispatchers.IO) {
                    AudioFileDecoder.decode(appCtx, uri) { cancelled }
                }
                if (pcm == null) throw JobCancelled()
                checkCancelled()
                // Deteksi bunyi + split di dalam satu blok agar referensi PCM
                // penuh tidak tertahan di frame coroutine setelah split.
                val rawSegments = withContext(Dispatchers.Default) {
                    val audio = pcm ?: throw JobCancelled()
                    if (prefs.soundDetection) {
                        runCatching {
                            SoundDetector(appCtx, prefs.soundThreshold, UiText.soundLabelLanguage(prefs)).use { det ->
                                var i = 0
                                while (i < audio.size) {
                                    checkCancelled()
                                    val end = minOf(i + 1600, audio.size)
                                    val chunk = audio.copyOfRange(i, end)
                                    det.feed(chunk, i * 1000L / 16000).forEach { (label, at) ->
                                        SessionBus.addSound(label, at)
                                    }
                                    i = end
                                }
                            }
                        }.onFailure { if (it is JobCancelled) throw it }
                    }
                    checkCancelled()
                    split(audio)
                }
                // Lepaskan PCM penuh sebelum denoise/transkripsi agar tidak ada
                // 3 salinan penuh (pcm + hasil denoise + segmen) di heap.
                pcm = null
                if (rawSegments.isEmpty()) error(UiText.noSpeechInFile)
                val segments: List<Pair<Long, ShortArray>> = if (prefs.denoise) {
                    val handle = DenoiseModel.open(appCtx, prefs.denoiseModel)
                    if (handle != null) {
                        SessionBus.status(UiText.reducingNoise)
                        var enh: SpeechEnhancer? = null
                        try {
                            enh = runCatching { SpeechEnhancer(prefs.denoiseModel, handle.paths) }.getOrNull()
                            checkCancelled()
                            if (enh?.available == true) {
                                rawSegments.map { (offset, seg) ->
                                    checkCancelled()
                                    val out = runCatching { enh.process(seg) }.getOrNull()
                                    offset to (out?.takeIf { it.isNotEmpty() } ?: seg)
                                }
                            } else rawSegments
                        } finally {
                            runCatching { enh?.close() }
                            runCatching { handle.close() }
                        }
                    } else {
                        SessionBus.status(UiText.denoiseModelMissing)
                        rawSegments
                    }
                } else rawSegments

                _state.value = _state.value.copy(total = segments.size)
                checkCancelled()
                val speaker = if (prefs.speakerId || prefs.diarize) {
                    runCatching { SpeakerIdentifier(appCtx) }.getOrNull()
                } else null
                speakerRef = speaker
                val diarizer = if (prefs.diarize) {
                    SessionDiarizer(prefs.diarizeThreshold)
                } else null
                val warmupJob = warmup
                if (warmupJob != null) {
                    SessionBus.status(UiText.loadingLocalModel)
                    // Tunggu warmup tapi tetap responsif terhadap cancel;
                    // join penutupnya ada di finally sebelum engine.close().
                    while (withTimeoutOrNull(200L) { warmupJob.await() } == null) {
                        checkCancelled()
                    }
                }
                segments.forEachIndexed { index, (offsetMs, seg) ->
                    checkCancelled()
                    if (id.notula.app.core.MemoryGuard.info(appCtx).availMb < 120) {
                        error(UiText.lowRamStopped)
                    }
                    SessionBus.status(UiText.transcribingPart(index + 1, segments.size))
                    val text = runCatching { engine.transcribe(seg, 16000) }.getOrElse { e ->
                        if (e is CancellationException) throw e
                        failedSegments++
                        lastError = e.message ?: UiText.transcriptionFailed
                        SessionBus.status(lastError ?: UiText.transcriptionFailed)
                        ""
                    }
                    checkCancelled()
                    if (text.isNotBlank()) {
                        val out = runCatching { Translator.process(text, prefs) }.getOrElse { e ->
                            if (e is CancellationException) throw e
                            text
                        }
                        val guess = speaker?.let {
                            runCatching { it.identify(FloatArray(seg.size) { i -> seg[i] / 32768f }) }
                                .getOrNull()
                        }
                        val turn = guess?.let { g ->
                            diarizer?.let { d -> runCatching { d.assign(g) }.getOrNull() }
                        }
                        SessionBus.addLine(
                            text = out,
                            source = SourceApp("file", UiText.audioFileSourceLabel),
                            engine = engine.label,
                            // Offset asli segmen di file, termasuk jeda
                            // hening yang dibuang VAD.
                            audioOffsetMs = offsetMs,
                            speaker = if (prefs.speakerId) turn?.name ?: guess?.name else turn?.name,
                            speakerGender = if (prefs.speakerId) turn?.gender ?: guess?.gender else turn?.gender,
                            speakerEmb = if (prefs.speakerId || prefs.diarize)
                                turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64 else null,
                            speakerProfileId = if (prefs.speakerId)
                                turn?.profileId ?: guess?.profile?.id else null
                        )
                        producedLines++
                    }
                    _state.value = _state.value.copy(done = index + 1)
                }

                checkCancelled()
                if (producedLines == 0 && failedSegments > 0) {
                    error(lastError ?: UiText.transcriptionFailed)
                }
                SessionBus.setLines(SessionBus.lines.value)
                val lines = SessionBus.lines.value
                if (lines.isNotEmpty()) {
                    History.store.save(
                        Session(lines = lines, id = UUID.randomUUID().toString(), startedAt = started, endedAt = System.currentTimeMillis())
                    )
                }
                finishedOk = true
                SessionBus.status(UiText.fileDone(lines.size))
                _state.value = _state.value.copy(active = false, finished = true)
            } catch (e: JobCancelled) {
                SessionBus.status(UiText.cancelled)
                _state.value = _state.value.copy(active = false, error = UiText.cancelledByUser)
            } catch (t: Throwable) {
                if (cancelled) {
                    SessionBus.status(UiText.cancelled)
                    _state.value = _state.value.copy(active = false, error = UiText.cancelledByUser)
                } else {
                    val msg = t.message ?: UiStrings.s085
                    SessionBus.fail(msg)
                    _state.value = _state.value.copy(active = false, error = msg)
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
                    runCatching { engineRef?.closeAndJoin() }
                }
                SessionBus.stop(
                    keepError = !finishedOk &&
                        SessionBus.status.value == id.notula.app.core.CaptureStatus.ERROR
                )
                synchronized(stateLock) {
                    running.set(false)
                    job = null
                }
            }
        }
        synchronized(stateLock) {
            if (cancelled) startedJob.cancel()
            job = startedJob
        }
    }

    /** Proses denoise per 20 detik agar pembatalan terasa tanpa menunggu 1 jam. */
    private suspend fun enhanceChunked(enh: SpeechEnhancer, pcm: ShortArray): ShortArray? {
        val chunkSize = 16000 * 20
        if (pcm.size <= chunkSize) {
            checkCancelled()
            return runCatching { enh.process(pcm) }.getOrNull()
        }
        val parts = ArrayList<ShortArray>()
        var total = 0
        var i = 0
        while (i < pcm.size) {
            checkCancelled()
            val end = minOf(i + chunkSize, pcm.size)
            val part = runCatching { enh.process(pcm.copyOfRange(i, end)) }.getOrNull()
                ?: return null
            if (part.isNotEmpty()) {
                parts += part
                total += part.size
            }
            i = end
        }
        val out = ShortArray(total)
        var off = 0
        for (p in parts) {
            System.arraycopy(p, 0, out, off, p.size)
            off += p.size
        }
        return out
    }

    /**
     * Potong audio mengikuti jeda bicara, maksimal 20 detik per potongan.
     * Mengembalikan pasangan (offsetMs asli di file, sampel segmen).
     *
     * VadSegmenter tidak memberi offset, tetapi segmen yang dikembalikan
     * push()/flush() adalah rentang sampel kontigu yang berakhir tepat di
     * akhir chunk terakhir yang dimasukkan, jadi awal segmen =
     * posisi akhir chunk − panjang segmen. Tidak perlu ubah VadSegmenter.
     */
    private fun split(pcm: ShortArray): List<Pair<Long, ShortArray>> {
        val vad = VadSegmenter(
            sampleRate = 16000,
            silenceMs = 480,
            minSpeechMs = 180,
            maxSegmentMs = 20000
        )
        val out = ArrayList<Pair<Long, ShortArray>>()
        val step = 1600 // 100 ms
        var i = 0
        while (i < pcm.size) {
            checkCancelled()
            val end = minOf(i + step, pcm.size)
            val chunk = pcm.copyOfRange(i, end)
            vad.push(chunk)?.let { seg ->
                out += ((end - seg.size).coerceAtLeast(0)) * 1000L / 16000 to seg
            }
            i = end
        }
        vad.flushAll().forEach { seg ->
            out += ((pcm.size - seg.size).coerceAtLeast(0)) * 1000L / 16000 to seg
        }

        if (out.isEmpty()) {
            // fallback: file tanpa jeda jelas — potong rata 20 detik
            var start = 0
            while (start < pcm.size) {
                checkCancelled()
                val end = minOf(start + 320_000, pcm.size)
                if (end - start >= 1600) {
                    out += start * 1000L / 16000 to pcm.copyOfRange(start, end)
                }
                start = end
            }
        }
        return out
    }
}

package id.notula.app.stt

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import android.content.Context
import android.net.Uri
import id.notula.app.core.History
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Guard start atomik: ketukan ganda tidak meloloskan dua job. */
    private val running = AtomicBoolean(false)

    @Volatile private var cancelled = false

    /** Penanda pembatalan oleh pengguna di tahap pra-pemrosesan mana pun. */
    private class JobCancelled : Exception()

    fun clear() {
        if (!running.get()) _state.value = State()
    }

    fun cancel() {
        if (running.get()) cancelled = true
    }

    private fun checkCancelled() {
        if (cancelled) throw JobCancelled()
    }

    fun start(context: Context, uri: Uri, fileName: String) {
        if (!running.compareAndSet(false, true)) return
        // Jangan tahan Activity Context di singleton selama pemrosesan panjang.
        val appCtx = context.applicationContext
        // Dua engine native sekaligus (rekaman live + impor file) berisiko
        // kehabisan memori/crash. Tolak impor saat sesi live berjalan.
        val liveStatus = id.notula.app.core.SessionBus.status.value
        if (liveStatus == id.notula.app.core.CaptureStatus.RUNNING ||
            liveStatus == id.notula.app.core.CaptureStatus.STARTING ||
            liveStatus == id.notula.app.core.CaptureStatus.STOPPING
        ) {
            running.set(false)
            _state.value = State(
                active = false, error = id.notula.app.core.UiStrings.s365
            )
            return
        }
        cancelled = false
        _state.value = State(active = true, fileName = fileName)

        scope.launch {
            val started = System.currentTimeMillis()
            var finishedOk = false
            var engineRef: SttEngine? = null
            var speakerRef: SpeakerIdentifier? = null
            var warmup: Deferred<Unit>? = null
            try {
                val prefs = History.prefs.prefs
                val engine = EngineFactory.create(prefs, History.prefs.modelPath(prefs.engine))
                engineRef = engine
                checkCancelled()
                warmup = if (prefs.engine == id.notula.app.core.Engine.LOCAL ||
                    prefs.engine == id.notula.app.core.Engine.QWEN
                ) scope.async { runCatching { engine.warmUp() } } else null
                SessionBus.start("${engine.label} · file")
                SessionBus.running("Mendekode audio…")

                val pcm = withContext(Dispatchers.IO) {
                    AudioFileDecoder.decode(appCtx, uri) { cancelled }
                }
                checkCancelled()
                if (prefs.soundDetection) {
                    withContext(Dispatchers.Default) {
                        runCatching {
                            SoundDetector(appCtx, prefs.soundThreshold, UiText.soundLabelLanguage(prefs)).use { det ->
                                var i = 0
                                while (i < pcm.size) {
                                    checkCancelled()
                                    val end = minOf(i + 1600, pcm.size)
                                    val chunk = pcm.copyOfRange(i, end)
                                    det.feed(chunk, i * 1000L / 16000).forEach { (label, at) ->
                                        SessionBus.addSound(label, at)
                                    }
                                    i = end
                                }
                            }
                        }.onFailure { if (it is JobCancelled) throw it }
                    }
                }
                checkCancelled()
                var workPcm = pcm
                if (prefs.denoise) {
                    val handle = DenoiseModel.open(appCtx, prefs.denoiseModel)
                    if (handle != null) {
                        SessionBus.status(UiText.reducingNoise)
                        var enh: SpeechEnhancer? = null
                        try {
                            enh = runCatching { SpeechEnhancer(prefs.denoiseModel, handle.paths) }.getOrNull()
                            checkCancelled()
                            if (enh?.available == true) {
                                runCatching { enh.process(pcm) }.getOrNull()
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let { workPcm = it }
                            }
                        } finally {
                            runCatching { enh?.close() }
                            runCatching { handle.close() }
                        }
                    } else {
                        SessionBus.status(UiText.denoiseModelMissing)
                    }
                }
                checkCancelled()
                val segments = withContext(Dispatchers.Default) { split(workPcm) }
                if (segments.isEmpty()) error(UiText.noSpeechInFile)

                _state.value = _state.value.copy(total = segments.size)
                checkCancelled()
                val speaker = if (prefs.speakerId) {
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
                    SessionBus.status(UiText.transcribingPart(index + 1, segments.size))
                    val text = runCatching { engine.transcribe(seg, 16000) }.getOrElse { e ->
                        SessionBus.status(e.message ?: UiText.transcriptionFailed)
                        ""
                    }
                    checkCancelled()
                    if (text.isNotBlank()) {
                        val out = Translator.process(text, prefs)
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
                            speaker = turn?.name ?: guess?.name,
                            speakerGender = turn?.gender ?: guess?.gender,
                            speakerEmb = turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64,
                            speakerProfileId = turn?.profileId ?: guess?.profile?.id
                        )
                    }
                    _state.value = _state.value.copy(done = index + 1)
                }

                SessionBus.setLines(SessionBus.lines.value)
                finishedOk = true
                val lines = SessionBus.lines.value
                if (lines.isNotEmpty()) {
                    History.store.save(
                        Session(lines = lines, id = UUID.randomUUID().toString(), startedAt = started, endedAt = System.currentTimeMillis())
                    )
                }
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
                }
                runCatching { speakerRef?.close() }
                runCatching { engineRef?.close() }
                SessionBus.stop(
                    keepError = !finishedOk &&
                        SessionBus.status.value == id.notula.app.core.CaptureStatus.ERROR
                )
                running.set(false)
            }
        }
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
                out += (end - seg.size) * 1000L / 16000 to seg
            }
            i = end
        }
        vad.flush()?.let { seg ->
            out += (pcm.size - seg.size) * 1000L / 16000 to seg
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

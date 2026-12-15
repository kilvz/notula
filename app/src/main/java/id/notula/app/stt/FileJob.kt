package id.notula.app.stt

import kotlinx.coroutines.async
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import android.content.Context
import android.net.Uri
import id.notula.app.core.Engine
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

    @Volatile private var cancelled = false

    fun clear() { _state.value = State() }

    fun cancel() { cancelled = true }

    fun start(context: Context, uri: Uri, fileName: String) {
        if (_state.value.active) return
        // Dua engine native sekaligus (rekaman live + impor file) berisiko
        // kehabisan memori/crash. Tolak impor saat sesi live berjalan.
        val liveStatus = id.notula.app.core.SessionBus.status.value
        if (liveStatus == id.notula.app.core.CaptureStatus.RUNNING ||
            liveStatus == id.notula.app.core.CaptureStatus.STARTING ||
            liveStatus == id.notula.app.core.CaptureStatus.STOPPING
        ) {
            _state.value = State(
                active = false, error = id.notula.app.core.UiStrings.s365
            )
            return
        }
        cancelled = false
        _state.value = State(active = true, fileName = fileName)
        val prefs = History.prefs.prefs

        scope.launch {
            val started = System.currentTimeMillis()
            var finishedOk = false
            var engineRef: id.notula.app.stt.SttEngine? = null
            var speakerRef: SpeakerIdentifier? = null
            try {
                val engine = EngineFactory.create(prefs, History.prefs.modelPath(prefs.engine))
                engineRef = engine
                val warmup = if (prefs.engine == id.notula.app.core.Engine.LOCAL ||
                    prefs.engine == id.notula.app.core.Engine.QWEN
                ) scope.async { runCatching { engine.warmUp() } } else null
                SessionBus.start("${engine.label} · file")
                SessionBus.running("Mendekode audio…")

                val pcm = withContext(Dispatchers.IO) {
                    AudioFileDecoder.decode(context, uri)
                }
                if (prefs.soundDetection) {
                    withContext(Dispatchers.Default) {
                        runCatching {
                            SoundDetector(context, prefs.soundThreshold, UiText.soundLabelLanguage(prefs)).use { det ->
                                var i = 0
                                while (i < pcm.size) {
                                    val end = minOf(i + 1600, pcm.size)
                                    val chunk = pcm.copyOfRange(i, end)
                                    det.feed(chunk, i * 1000L / 16000).forEach { (label, at) ->
                                        SessionBus.addSound(label, at)
                                    }
                                    i = end
                                }
                            }
                        }
                    }
                }
                var workPcm = pcm
                if (prefs.denoise) {
                    val handle = DenoiseModel.open(context, prefs.denoiseModel)
                    if (handle != null) {
                        SessionBus.status(UiText.reducingNoise)
                        val enh = runCatching { SpeechEnhancer(prefs.denoiseModel, handle.paths) }.getOrNull()
                        if (enh?.available == true) {
                            runCatching { enh.process(pcm) }.getOrNull()
                                ?.takeIf { it.isNotEmpty() }
                                ?.let { workPcm = it }
                        }
                        runCatching { enh?.close() }
                        runCatching { handle.close() }
                    } else {
                        SessionBus.status(UiText.denoiseModelMissing)
                    }
                }
                val segments = withContext(Dispatchers.Default) { split(workPcm) }
                if (segments.isEmpty()) error(UiText.noSpeechInFile)

                _state.value = _state.value.copy(total = segments.size)
                val speaker = if (prefs.speakerId) {
                    runCatching { SpeakerIdentifier(context) }.getOrNull()
                } else null
                speakerRef = speaker
                val diarizer = if (prefs.diarize) {
                    SessionDiarizer(prefs.diarizeThreshold)
                } else null
                if (warmup != null) {
                    SessionBus.status(UiText.loadingLocalModel)
                    warmup.await()
                }
                var elapsedAudioMs = 0L
                segments.forEachIndexed { index, seg ->
                    if (cancelled) {
                        engine.close()
                        SessionBus.status(UiText.cancelled)
                        runCatching { speaker?.close() }
                        _state.value = _state.value.copy(active = false, error = UiText.cancelledByUser)
                        return@launch
                    }
                    SessionBus.status(UiText.transcribingPart(index + 1, segments.size))
                    val text = runCatching { engine.transcribe(seg, 16000) }.getOrElse { e ->
                        SessionBus.status(e.message ?: UiText.transcriptionFailed)
                        ""
                    }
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
                            audioOffsetMs = elapsedAudioMs,
                            speaker = turn?.name ?: guess?.name,
                            speakerGender = turn?.gender ?: guess?.gender,
                            speakerEmb = turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64,
                            speakerProfileId = turn?.profileId ?: guess?.profile?.id
                        )
                    }
                    elapsedAudioMs += seg.size * 1000L / 16000
                    _state.value = _state.value.copy(done = index + 1)
                }

                runCatching { speaker?.close() }
                engine.close()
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
                SessionBus.stop()
            } catch (t: Throwable) {
                val msg = t.message ?: UiStrings.s085
                SessionBus.fail(msg)
                _state.value = _state.value.copy(active = false, error = msg)
            } finally {
                if (!finishedOk) {
                    runCatching { speakerRef?.close() }
                    runCatching { engineRef?.close() }
                    SessionBus.stop(keepError = SessionBus.status.value == id.notula.app.core.CaptureStatus.ERROR)
                }
            }
        }
    }

    /** Potong audio mengikuti jeda bicara, maksimal 20 detik per potongan. */
    private fun split(pcm: ShortArray): List<ShortArray> {
        val vad = VadSegmenter(
            sampleRate = 16000,
            silenceMs = 480,
            minSpeechMs = 180,
            maxSegmentMs = 20000
        )
        val out = ArrayList<ShortArray>()
        val step = 1600 // 100 ms
        var i = 0
        while (i < pcm.size) {
            val end = minOf(i + step, pcm.size)
            val chunk = pcm.copyOfRange(i, end)
            vad.push(chunk)?.let { out += it }
            i = end
        }
        vad.flush()?.let { out += it }

        if (out.isEmpty()) {
            // fallback: file tanpa jeda jelas — potong rata 20 detik
            var start = 0
            while (start < pcm.size) {
                val end = minOf(start + 320_000, pcm.size)
                if (end - start >= 1600) out += pcm.copyOfRange(start, end)
                start = end
            }
        }
        return out
    }
}

package id.notula.app.stt

import android.content.Context
import android.net.Uri
import id.notula.app.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Backpressured file decoding: retain at most one bounded VAD segment and one codec buffer. */
object FileJob {
    data class State(
        val active: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val fileName: String = "",
        val finished: Boolean = false,
        val soundOnly: Boolean = false,
        val error: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private var job: Job? = null

    fun clear() { if (!_state.value.active) _state.value = State() }
    fun cancel() { job?.cancel() }

    @Synchronized
    fun start(context: Context, uri: Uri, fileName: String) {
        if (SessionGuard.isBusy()) return
        val token = UUID.randomUUID().toString()
        if (!SessionGuard.acquire(token)) return
        val sessionId = UUID.randomUUID().toString()
        History.store.beginSession(sessionId, token)
        val app = context.applicationContext
        _state.value = State(active = true, fileName = fileName)
        val prefs = History.prefs.prefs
        val bodyStarted = AtomicBoolean(false)
        val launched = scope.launch {
            bodyStarted.set(true)
            val started = System.currentTimeMillis()
            var engine: SttEngine? = null
            var speaker: SpeakerIdentifier? = null
            var detector: SoundDetector? = null
            var enhancer: SpeechEnhancer? = null
            var handle: DenoiseModel.Opened? = null
            var failureMessage: String? = null
            var startedBus = false
            var saved: List<TranscriptLine> = emptyList()

            suspend fun checkpoint() {
                val lines = SessionBus.lines.value
                if (!startedBus || lines.isEmpty()) return
                val old = saved
                val common = minOf(lines.size, old.size)
                var samePrefix = 0
                while (samePrefix < common && lines[samePrefix] === old[samePrefix]) samePrefix++
                val appendOnly = samePrefix == old.size && lines.size > old.size
                val changed = appendOnly || lines.size != old.size || samePrefix < common
                if (!changed) return
                if (appendOnly) {
                    // Growing imports persist only the new rows; SQLite remains
                    // the durable incremental store without rescanning history.
                    History.store.appendLines(
                        sessionId, started, System.currentTimeMillis(),
                        lines.subList(old.size, lines.size).toList(), token
                    )
                } else {
                    History.store.save(Session(sessionId, started, System.currentTimeMillis(), lines), token)
                }
                saved = lines
            }

            try {
                val choice = EngineResolver.resolve(app, prefs)
                val selected = prefs.copy(engine = choice.engine)
                require(selected.engine != Engine.ANDROID) { UiText.androidEngineMicOnly }
                val path = if (selected.engine == Engine.LOCAL && selected.localModelId != "custom") {
                    val model = MemoryGuard.resolveLocalModel(app, selected)
                        ?: error(UiText.noLocalModel(MemoryGuard.summary(app)))
                    LocalModels.fileFor(app, model.id)?.absolutePath
                } else History.prefs.modelPath(selected.engine)
                var activeEngine = EngineFactory.create(selected, path)
                engine = activeEngine
                SessionBus.start("${activeEngine.label} · file", choice.message)
                SessionBus.setHistorySessionId(sessionId)
                startedBus = true
                SessionBus.running(UiText.loadingLocalModel)
                activeEngine.warmUp()
                if (prefs.soundDetection) detector = SoundDetector(app, prefs.soundThreshold, UiText.soundLabelLanguage(prefs))
                if (prefs.speakerId) speaker = SpeakerIdentifier(app)
                val diarizer = if (prefs.diarize) SessionDiarizer(prefs.diarizeThreshold) else null
                if (prefs.denoise) {
                    handle = DenoiseModel.open(app, prefs.denoiseModel)
                    enhancer = handle?.let { SpeechEnhancer(prefs.denoiseModel, it.paths) }
                }
                val vad = VadSegmenter(16000, silenceMs = 480, minSpeechMs = 100, maxSegmentMs = 12000)
                var endOffset = 0L
                var count = 0
                var lastCheckpointWall = System.currentTimeMillis()

                suspend fun transcribe(seg: ShortArray, offset: Long) {
                    currentCoroutineContext().ensureActive()
                    val audio = enhancer?.process(seg) ?: seg
                    val text = try {
                        activeEngine.transcribe(audio, 16000)
                    } catch (e: Exception) {
                        if (e is CancellationException || !activeEngine.isCloud) throw e
                        val fallback = MemoryGuard.resolveLocalModel(app, prefs) ?: throw e
                        val local = EngineFactory.create(prefs.copy(engine = Engine.LOCAL, localModelId = fallback.id),
                            LocalModels.fileFor(app, fallback.id)?.absolutePath)
                        activeEngine.close()
                        activeEngine = local
                        engine = local
                        SessionBus.setNote(UiText.engineNotAvailableLocal(UiText.engineTitle(prefs.engine)))
                        local.transcribe(audio, 16000)
                    }
                    currentCoroutineContext().ensureActive()
                    if (text.isNotBlank()) {
                        val out = Translator.process(text, prefs)
                        val guess = speaker?.identify(FloatArray(audio.size) { i -> audio[i] / 32768f })
                        val turn = guess?.let { diarizer?.assign(it) }
                        currentCoroutineContext().ensureActive()
                        SessionBus.addLine(out, SourceApp("file", UiText.audioFileSourceLabel), activeEngine.label,
                            audioOffsetMs = offset, speaker = turn?.name ?: guess?.name,
                            speakerGender = turn?.gender ?: guess?.gender,
                            speakerEmb = turn?.emb?.let { VoiceStore.encodeEmb(it) } ?: guess?.embB64,
                            speakerProfileId = turn?.profileId ?: guess?.profile?.id)
                    }
                    count++
                    _state.value = _state.value.copy(done = count)
                    checkpoint()
                }

                withContext(Dispatchers.IO) {
                    AudioFileDecoder.decode(app, uri) { pcm, presentationMs, discontinuity ->
                        // Keep the decoder's media timeline including silent intervals;
                        // break VAD at the same gap/rate boundaries as the resampler.
                        if (discontinuity) {
                            vad.flush()?.let { transcribe(it, (endOffset - it.size / 16L).coerceAtLeast(0L)) }
                            detector?.reset()
                        }
                        var index = 0
                        while (index < pcm.size) {
                            currentCoroutineContext().ensureActive()
                            val end = minOf(index + 320, pcm.size)
                            val frame = pcm.copyOfRange(index, end)
                            endOffset = presentationMs + index / 16L
                            detector?.feed(frame, endOffset)?.forEach { (label, at) -> SessionBus.addSound(label, at) }
                            endOffset = presentationMs + end / 16L
                            vad.push(frame)?.let { transcribe(it, (endOffset - it.size / 16L).coerceAtLeast(0L)) }
                            index = end
                        }
                        SessionBus.setElapsed(endOffset)
                        // Persist sound-only events even during long silent gaps.
                        val now = System.currentTimeMillis()
                        if (now - lastCheckpointWall >= 2_000) {
                            checkpoint()
                            lastCheckpointWall = now
                        }
                    }
                }
                vad.flush()?.let { transcribe(it, (endOffset - it.size / 16L).coerceAtLeast(0L)) }
                // Completion depends on captions actually saved, not merely on
                // processed segments: blank/marker-only results must not report success.
                if (SessionBus.lines.value.isEmpty()) error(UiText.noOutputFromFile)
            } catch (t: Throwable) {
                failureMessage = if (t is CancellationException) UiText.cancelledByUser else t.message ?: UiText.transcriptionFailed
            } finally {
                withContext(NonCancellable) {
                    try { checkpoint() } catch (e: Exception) { failureMessage = e.message ?: "History save failed" }
                    try { detector?.close() } catch (_: Throwable) {}
                    try { speaker?.close() } catch (_: Throwable) {}
                    try { enhancer?.close() } catch (_: Throwable) {}
                    try { handle?.close() } catch (_: Throwable) {}
                    try { engine?.close() } catch (_: Throwable) {}
                    val finalLines = SessionBus.lines.value
                    val speechCount = finalLines.count { !it.isSound }
                    val soundCount = finalLines.count { it.isSound }
                    val soundOnly = failureMessage == null && speechCount == 0 && soundCount > 0
                    val failure = failureMessage
                    if (failure != null) SessionBus.fail(failure)
                    else SessionBus.status(
                        if (soundOnly) UiText.fileDoneSounds(soundCount)
                        else UiText.fileDone(finalLines.size)
                    )
                    SessionBus.stop(keepError = failureMessage != null)
                    _state.value = _state.value.copy(
                        active = false,
                        finished = failureMessage == null,
                        soundOnly = soundOnly,
                        error = failureMessage
                    )
                    History.store.endSession(sessionId, token)
                    SessionGuard.release(token)
                }
            }
        }
        launched.invokeOnCompletion {
            if (!bodyStarted.get()) {
                _state.value = _state.value.copy(
                    active = false,
                    finished = false,
                    error = UiText.cancelledByUser
                )
                History.store.endSession(sessionId, token)
                SessionGuard.release(token)
            }
        }
        job = launched
    }
}

package id.notula.app.core

import id.notula.app.stt.TranscriptCleaner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * Bus state tunggal antara foreground service (perekam/transkripsi) dan UI Compose.
 * Satu proses, jadi cukup object + StateFlow.
 */
object SessionBus {

    private val ids = AtomicLong(System.currentTimeMillis())

    private val _lines = MutableStateFlow<List<TranscriptLine>>(emptyList())
    val lines: StateFlow<List<TranscriptLine>> = _lines.asStateFlow()

    private val _status = MutableStateFlow(CaptureStatus.IDLE)
    val status: StateFlow<CaptureStatus> = _status.asStateFlow()

    private val _statusText = MutableStateFlow("")
    val statusText: StateFlow<String> = _statusText.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    // Riwayat level audio mentah (per potongan ±20 ms) untuk visualisasi waveform.
    private val waveLock = Any()
    private val waveRing = FloatArray(96)
    private var waveCount = 0L
    @Volatile private var waveLastNs = 0L
    private val waveIntervalNs = 20_000_000L

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    private val _sourceApp = MutableStateFlow<SourceApp?>(null)
    val sourceApp: StateFlow<SourceApp?> = _sourceApp.asStateFlow()

    private val _startedAt = MutableStateFlow<Long?>(null)
    val startedAt: StateFlow<Long?> = _startedAt.asStateFlow()

    /** Session id backing the current/last live or imported transcript. */
    private val _historySessionId = MutableStateFlow<String?>(null)
    val historySessionId: StateFlow<String?> = _historySessionId.asStateFlow()

    private val _interim = MutableStateFlow("")
    val interim: StateFlow<String> = _interim.asStateFlow()

    private val _engineLabel = MutableStateFlow("")
    val engineLabel: StateFlow<String> = _engineLabel.asStateFlow()

    private val _fallbackNote = MutableStateFlow<String?>(null)
    val fallbackNote: StateFlow<String?> = _fallbackNote.asStateFlow()

    @Synchronized
    fun start(engineLabel: String, fallbackNote: String? = null) {
        _fallbackNote.value = fallbackNote
        _lines.value = emptyList()
        _interim.value = ""
        _status.value = CaptureStatus.STARTING
        _statusText.value = UiText.preparingEngine
        _startedAt.value = System.currentTimeMillis()
        _elapsedMs.value = 0
        _engineLabel.value = engineLabel
        _historySessionId.value = null
    }

    fun setHistorySessionId(id: String?) { _historySessionId.value = id }

    @Synchronized
    fun running(status: String = UiStrings.s169) {
        // A late recognizer callback cannot reopen an errored or stopping session.
        if (_status.value != CaptureStatus.STARTING && _status.value != CaptureStatus.RUNNING) return
        _status.value = CaptureStatus.RUNNING
        _statusText.value = status
    }

    @Synchronized
    fun status(text: String) {
        if (_status.value == CaptureStatus.ERROR || _status.value == CaptureStatus.STOPPING) return
        _statusText.value = text
    }

    @Synchronized
    fun fail(message: String) {
        _status.value = CaptureStatus.ERROR
        _statusText.value = message
    }

    /** Sesi sedang dibongkar: UI langsung tahu dan tidak bisa memulai sesi baru. */
    @Synchronized
    fun stopping(text: String = UiStrings.s367) {
        if (_status.value == CaptureStatus.ERROR) return
        _status.value = CaptureStatus.STOPPING
        _statusText.value = text
        _amplitude.value = 0f
        _interim.value = ""
    }

    @Synchronized
    fun stop(keepError: Boolean = false) {
        if (!keepError) {
            _status.value = CaptureStatus.IDLE
            _statusText.value = UiText.readyToRecord
        }
        _amplitude.value = 0f
        _interim.value = ""
        _sourceApp.value = null
        _startedAt.value = null
        _engineLabel.value = ""
        _fallbackNote.value = null
        clearWave()
    }

    fun setNote(text: String?) {
        if (!text.isNullOrBlank()) _fallbackNote.value = text
    }

    private var lastAmpAt = 0L
    private var lastAmpEmitAt = 0L

    fun offerAmplitude(v: Float) {
        val now = android.os.SystemClock.elapsedRealtime()
        val dt = (now - lastAmpAt).coerceIn(1L, 200L)
        lastAmpAt = now
        val decay = (1f - dt / 700f).coerceIn(0.80f, 0.995f)
        val decayed = _amplitude.value * decay
        val next = maxOf(v.coerceIn(0f, 1f), decayed)
        val sinceEmit = now - lastAmpEmitAt
        if (sinceEmit < 50L && kotlin.math.abs(next - _amplitude.value) < 0.02f) return
        lastAmpEmitAt = now
        _amplitude.value = next
    }

    fun setAmplitude(v: Float) { _amplitude.value = v.coerceIn(0f, 1f) }

    /** Simpan satu level audio mentah (0..1) untuk waveform. Dipanggil ~50x/detik. */
    fun pushWave(v: Float) {
        synchronized(waveLock) {
            waveRing[(waveCount % waveRing.size).toInt()] = v.coerceIn(0f, 1f)
            waveCount++
            waveLastNs = System.nanoTime()
        }
    }

    fun clearWave() {
        synchronized(waveLock) {
            waveRing.fill(0f)
            waveCount = 0
        }
    }

    /**
     * Salin [out.size] level terakhir (lama → baru) dengan interpolasi antar
     * sampel supaya bar bergerak halus di 60 fps, bukan melompat tiap potongan.
     */
    fun copyWave(out: FloatArray, nowNs: Long = System.nanoTime()) {
        val n = out.size
        if (n == 0) return
        synchronized(waveLock) {
            if (waveCount == 0L) {
                out.fill(0f)
                return
            }
            val frac = ((nowNs - waveLastNs).coerceAtLeast(0L) / waveIntervalNs.toFloat())
                .coerceIn(0f, 1f)
            val end = waveCount - 1 + frac
            val step = 1.6f
            for (i in 0 until n) {
                val pos = end - (n - 1 - i) * step
                val i0 = kotlin.math.floor(pos.toDouble()).toLong()
                val f = (pos - i0).coerceIn(0f, 1f)
                val a = waveSample(i0)
                val b = waveSample(i0 + 1)
                out[i] = (a + (b - a) * f).coerceIn(0f, 1f)
            }
        }
    }

    private fun waveSample(index: Long): Float {
        if (index < 0) return 0f
        val oldest = waveCount - waveRing.size
        if (index < oldest) return 0f
        return waveRing[(index % waveRing.size).toInt()]
    }
    fun setElapsed(ms: Long) { _elapsedMs.value = ms }
    fun setSource(app: SourceApp?) { _sourceApp.value = app }
    fun setInterim(text: String) { _interim.value = text }

    fun addLine(
        text: String,
        source: SourceApp?,
        engine: String,
        audioOffsetMs: Long? = null,
        speaker: String? = null,
        speakerGender: String? = null,
        speakerEmb: String? = null,
        speakerProfileId: String? = null
    ): Boolean {
        // Saring halusinasi umum model (mis. "system" saat audio hanya derau).
        val clean = TranscriptCleaner.clean(text)
        if (clean.isBlank()) return false
        val start = _startedAt.value ?: System.currentTimeMillis()
        val line = TranscriptLine(
            id = ids.incrementAndGet(),
            text = clean,
            timeMs = System.currentTimeMillis(),
            offsetMs = audioOffsetMs ?: (System.currentTimeMillis() - start).coerceAtLeast(0),
            source = source,
            engine = engine,
            speaker = speaker,
            speakerGender = speakerGender,
            speakerEmb = speakerEmb,
            speakerProfileId = speakerProfileId
        )
        _lines.update { old ->
            if (old.isEmpty() || old.last().offsetMs <= line.offsetMs) old + line
            else (old + line).sortedBy { it.offsetMs }
        }
        _interim.value = ""
        return true
    }

    fun addSound(text: String, offsetMs: Long) {
        val line = TranscriptLine(
            id = ids.incrementAndGet(),
            text = text.trim().lowercase(),
            timeMs = System.currentTimeMillis(),
            offsetMs = offsetMs,
            source = null,
            engine = "bunyi",
            isSound = true
        )
        _lines.update { old ->
            if (old.isEmpty() || old.last().offsetMs <= line.offsetMs) old + line
            else (old + line).sortedBy { it.offsetMs }
        }
    }

    fun updateLines(transform: (List<TranscriptLine>) -> List<TranscriptLine>) {
        _lines.update(transform)
    }

    fun setLines(lines: List<TranscriptLine>) {
        _lines.value = lines.sortedBy { it.offsetMs }
    }

    fun clearLines() {
        _lines.value = emptyList()
        _interim.value = ""
    }

    fun replaceLast(id: Long, text: String) {
        _lines.update { lines -> lines.map { if (it.id == id) it.copy(text = text) else it } }
    }
}

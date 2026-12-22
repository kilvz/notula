package id.notula.app.core

import id.notula.app.stt.TranscriptCleaner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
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

    private val _interim = MutableStateFlow("")
    val interim: StateFlow<String> = _interim.asStateFlow()

    private val _engineLabel = MutableStateFlow("")
    val engineLabel: StateFlow<String> = _engineLabel.asStateFlow()

    private val _fallbackNote = MutableStateFlow<String?>(null)
    val fallbackNote: StateFlow<String?> = _fallbackNote.asStateFlow()

    private val startLock = SessionGuard.gate
    // Generasi sesi: naik saat sesi dimulai/dihentikan; hasil kerja asinkron
    // sesi lama ditolak bila membawa token generasi sebelumnya.
    @Volatile private var sessionEpoch = 1L
    private fun isStaleLocked(token: Long?): Boolean =
        token != null && (token == 0L || token != sessionEpoch)

    private fun startLocked(engineLabel: String, fallbackNote: String?) {
        _fallbackNote.value = fallbackNote
        _lines.update { emptyList() }
        _interim.value = ""
        _amplitude.value = 0f
        clearWave()
        _sourceApp.value = null
        _status.value = CaptureStatus.STARTING
        _statusText.value = UiText.preparingEngine
        _startedAt.value = System.currentTimeMillis()
        _elapsedMs.value = 0
        _engineLabel.value = engineLabel
    }

    fun start(engineLabel: String, fallbackNote: String? = null) {
        tryStart(engineLabel, fallbackNote)
    }

    /** Klaim sesi baru secara atomik; false bila sesi lain sedang berjalan. */
    fun tryStart(engineLabel: String, fallbackNote: String? = null): Boolean =
        tryStartToken(engineLabel, fallbackNote) != 0L

    /**
     * Seperti [tryStart], tetapi mengembalikan token generasi sesi (0 = gagal).
     * Token wajib diteruskan ke addLine/addSound/setInterim agar hasil asinkron
     * sesi lama tidak masuk ke sesi baru.
     */
    fun tryStartToken(engineLabel: String, fallbackNote: String? = null): Long =
        synchronized(startLock) {
            // Cek tugas model/berkas di bawah kunci yang sama dengan
            // SessionGuard.tryEnterLocal agar tidak ada jendela balapan.
            if (SessionGuard.localCount() > 0 || id.notula.app.stt.FileJob.state.value.active) {
                return@synchronized 0L
            }
            val st = _status.value
            if (st == CaptureStatus.RUNNING || st == CaptureStatus.STARTING || st == CaptureStatus.STOPPING) {
                0L
            } else {
                sessionEpoch++
                startLocked(engineLabel, fallbackNote)
                sessionEpoch
            }
        }

    fun setEngineLabel(engineLabel: String, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _engineLabel.value = engineLabel
    }

    fun running(status: String = UiStrings.s169, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _status.value = CaptureStatus.RUNNING
        _statusText.value = status
    }

    fun status(text: String, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _statusText.value = text
    }

    fun fail(message: String, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _status.value = CaptureStatus.ERROR
        _statusText.value = message
    }

    /** Sesi sedang dibongkar: UI langsung tahu dan tidak bisa memulai sesi baru. */
    fun stopping(text: String = UiStrings.s367, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        if (_status.value == CaptureStatus.ERROR) return@synchronized
        _status.value = CaptureStatus.STOPPING
        _statusText.value = text
        _amplitude.value = 0f
        _interim.value = ""
    }

    fun stop(keepError: Boolean = false, token: Long? = null) = synchronized(startLock) {
        // Panggilan usang dari sesi lama tidak boleh menginvalidasi sesi baru.
        if (isStaleLocked(token)) return@synchronized
        // Invalidasi semua hasil asinkron dari sesi yang berakhir.
        sessionEpoch++
        // Bersihkan metadata sesi DULU, baru publikasikan IDLE terakhir,
        // agar tryStart() tidak bisa menimpa sesi baru dengan nilai null.
        _amplitude.value = 0f
        _interim.value = ""
        _sourceApp.value = null
        _startedAt.value = null
        _engineLabel.value = ""
        _fallbackNote.value = null
        clearWave()
        // keepError hanya boleh menahan status ERROR; status lain wajib
        // kembali IDLE agar tryStartToken() tidak macet selamanya.
        if (!keepError || _status.value != CaptureStatus.ERROR) {
            _statusText.value = UiText.readyToRecord
            _status.value = CaptureStatus.IDLE
        }
    }

    fun setNote(text: String?, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        if (_status.value != CaptureStatus.IDLE && !text.isNullOrBlank()) {
            val cur = _fallbackNote.value
            _fallbackNote.value = when {
                cur.isNullOrBlank() -> text
                cur.contains(text) -> cur
                else -> "$cur · $text"
            }
        }
    }

    private var lastAmpAt = 0L
    private var lastAmpEmitAt = 0L
    private val ampLock = Any()

    /**
     * Gabungkan level dari beberapa sumber (mic + audio aplikasi) tanpa saling
     * menimpa. Emisi ke UI dibatasi ~20 fps dan hanya bila nilainya berubah
     * berarti, supaya waveform tidak memicu recomposition 50x per detik.
     */
    fun offerAmplitude(v: Float, token: Long? = null) {
        val safe = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        // startLock diperiksa bersama state: stop()/start baru tidak boleh
        // menyelip di antara cek token dan penulisan sampel sesi lama.
        synchronized(startLock) {
            if (isStaleLocked(token)) return
            synchronized(ampLock) {
                val now = android.os.SystemClock.elapsedRealtime()
                val dt = (now - lastAmpAt).coerceIn(1L, 200L)
                lastAmpAt = now
                val decay = (1f - dt / 700f).coerceIn(0.80f, 0.995f)
                val cur = _amplitude.value
                val next = maxOf(safe, cur * decay)
                val sinceEmit = now - lastAmpEmitAt
                if (sinceEmit < 50L && kotlin.math.abs(next - cur) < 0.02f) return
                lastAmpEmitAt = now
                _amplitude.value = next
            }
        }
    }

    fun setAmplitude(v: Float, token: Long? = null) {
        synchronized(startLock) {
            if (isStaleLocked(token)) return
            _amplitude.value = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        }
    }

    /** Simpan satu level audio mentah (0..1) untuk waveform. Dipanggil ~50x/detik. */
    fun pushWave(v: Float, token: Long? = null) {
        val safe = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        synchronized(startLock) {
            if (isStaleLocked(token)) return
            synchronized(waveLock) {
                waveRing[(waveCount % waveRing.size).toInt()] = safe
                waveCount++
                waveLastNs = System.nanoTime()
            }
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
            val frac = ((nowNs - waveLastNs).coerceAtLeast(0L) / waveIntervalNs.toDouble())
                .coerceIn(0.0, 1.0)
            val end = (waveCount - 1).toDouble() + frac
            val step = 1.6
            for (i in 0 until n) {
                val pos = end - (n - 1 - i) * step
                val i0 = kotlin.math.floor(pos).toLong()
                val f = (pos - i0).coerceIn(0.0, 1.0)
                val a = waveSample(i0)
                val b = waveSample(i0 + 1)
                out[i] = (a + (b - a) * f).toFloat().coerceIn(0f, 1f)
            }
        }
    }

    private fun waveSample(index: Long): Float {
        if (index < 0 || waveCount == 0L) return 0f
        val clamped = index.coerceAtMost(waveCount - 1)
        val oldest = waveCount - waveRing.size
        if (clamped < oldest) return 0f
        return waveRing[(clamped % waveRing.size).toInt()]
    }
    fun setElapsed(ms: Long, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _elapsedMs.value = ms
    }
    fun setSource(app: SourceApp?, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _sourceApp.value = app
    }
    fun setInterim(text: String, token: Long) {
        synchronized(startLock) {
            if (isStaleLocked(token)) return
            _interim.value = text
        }
    }

    fun addLine(
        text: String,
        source: SourceApp?,
        engine: String,
        audioOffsetMs: Long? = null,
        speaker: String? = null,
        speakerGender: String? = null,
        speakerEmb: String? = null,
        speakerProfileId: String? = null,
        token: Long
    ): Boolean {
        // Saring halusinasi umum model (mis. "system" saat audio hanya derau).
        val clean = TranscriptCleaner.clean(text)
        if (clean.isBlank()) return false
        val now = System.currentTimeMillis()
        synchronized(startLock) {
            if (isStaleLocked(token)) return false
            val start = _startedAt.value ?: now
            val line = TranscriptLine(
                id = ids.incrementAndGet(),
                text = clean,
                timeMs = now,
                offsetMs = audioOffsetMs ?: (now - start).coerceAtLeast(0),
                source = source ?: _sourceApp.value,
                engine = engine,
                speaker = speaker,
                speakerGender = speakerGender,
                speakerEmb = speakerEmb,
                speakerProfileId = speakerProfileId
            )
            _lines.update { current ->
                val idx = current.indexOfFirst { it.offsetMs > line.offsetMs }
                if (idx < 0) current + line else current.toMutableList().apply { add(idx, line) }
            }
            _interim.value = ""
        }
        return true
    }

    fun addSound(text: String, offsetMs: Long, token: Long) {
        synchronized(startLock) {
            if (isStaleLocked(token)) return
            val line = TranscriptLine(
                id = ids.incrementAndGet(),
                text = text.trim().lowercase(Locale.ROOT),
                timeMs = System.currentTimeMillis(),
                offsetMs = offsetMs,
                source = null,
                engine = "bunyi",
                isSound = true
            )
            _lines.update { current ->
                val idx = current.indexOfFirst { it.offsetMs > line.offsetMs }
                if (idx < 0) current + line else current.toMutableList().apply { add(idx, line) }
            }
        }
    }

    /** Token generasi sesi aktif untuk operasi UI/async yang harus dibatasi. */
    fun currentEpoch(): Long = synchronized(startLock) { sessionEpoch }

    fun setLines(lines: List<TranscriptLine>, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _lines.update { lines.sortedBy { l -> l.offsetMs } }
    }

    /** Transformasi atomik daftar baris; mengembalikan jumlah perubahan. */
    fun updateLines(
        transform: (List<TranscriptLine>) -> Pair<List<TranscriptLine>, Int>,
        token: Long? = null
    ): Int = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized 0
        var changed = 0
        _lines.update { current ->
            val (next, count) = transform(current)
            changed = count
            next
        }
        changed
    }

    fun clearLines(token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _lines.update { emptyList() }
        _interim.value = ""
    }

    fun replaceLast(id: Long, text: String, token: Long? = null) = synchronized(startLock) {
        if (isStaleLocked(token)) return@synchronized
        _lines.update { list -> list.map { if (it.id == id) it.copy(text = text) else it } }
    }
}

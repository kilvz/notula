package id.notula.app.stt

/** Segmenter berbasis energi (VAD) sederhana namun tahan bising. */
class VadSegmenter(
    private val sampleRate: Int = 16000,
    private val silenceMs: Int = 620,
    private val minSpeechMs: Int = 100,
    private val maxSegmentMs: Int = 15000
) {
    private val capacity = sampleRate * (maxSegmentMs + 1500) / 1000
    private var buf = ShortArray(capacity)
    private var len = 0

    private var noiseFloor = 0.006f
    private var silenceRun = 0
    private var speechMs = 0

    var level: Float = 0f
        private set

    /** Level mentah potongan terakhir (0..1) tanpa penghalusan, untuk waveform. */
    var instantLevel: Float = 0f
        private set

    val isSpeaking: Boolean get() = speechMs > 0

    fun reset() {
        len = 0
        silenceRun = 0
        speechMs = 0
    }

    /** Masukkan potongan PCM 16 kHz (boleh beberapa ms). Kembalikan segmen selesai. */
    fun push(chunk: ShortArray): ShortArray? {
        if (chunk.isEmpty()) return null
        val ms = chunk.size * 1000 / sampleRate
        val rms = id.notula.app.util.AudioUtil.rms(chunk)
        val norm = (rms * 3.4f).coerceIn(0f, 1f)
        instantLevel = norm
        level = (level * 0.72f + norm * 0.28f).coerceIn(0f, 1f)

        if (speechMs == 0) {
            noiseFloor = (noiseFloor * 0.96f + rms * 0.04f).coerceIn(0.0015f, 0.06f)
        }
        val threshold = (noiseFloor * 2.8f).coerceAtLeast(0.009f)
        val voiced = rms > threshold

        if (voiced) {
            if (speechMs == 0) len = 0
            append(chunk)
            silenceRun = 0
            speechMs += ms
        } else if (speechMs > 0) {
            append(chunk)
            silenceRun += ms
            if (silenceRun >= silenceMs) return finish()
        }

        if (len >= capacity - chunk.size) return finish()
        return null
    }

    /** Akhiri segmen yang sedang berjalan (mis. saat akhir file). */
    fun flush(): ShortArray? {
        // A stop/EOF is a real boundary; even a short voiced tail may contain a word.
        val out = if (speechMs > 0 && len > 0) buf.copyOf(len) else null
        reset()
        return out
    }

    private fun append(chunk: ShortArray) {
        if (len + chunk.size > buf.size) {
            buf = buf.copyOf((buf.size * 1.5).toInt().coerceAtLeast(len + chunk.size))
        }
        System.arraycopy(chunk, 0, buf, len, chunk.size)
        len += chunk.size
    }

    private fun finish(): ShortArray? {
        val hadSpeech = speechMs >= minSpeechMs
        val out = if (hadSpeech && len > 0) buf.copyOf(len) else null
        reset()
        return out
    }
}

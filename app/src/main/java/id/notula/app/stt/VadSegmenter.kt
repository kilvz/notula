package id.notula.app.stt

/** Segmenter berbasis energi (VAD) sederhana namun tahan bising. */
class VadSegmenter(
    sampleRate: Int = 16000,
    private val silenceMs: Int = 620,
    private val minSpeechMs: Int = 320,
    maxSegmentMs: Int = 15000
) {
    private val rate = sampleRate.coerceAtLeast(1)

    // Aritmetika Long agar sampleRate/maxSegmentMs besar tidak overflow Int.
    private val capacity: Int =
        (rate.toLong() * (maxSegmentMs.coerceAtLeast(0).toLong() + 1500L) / 1000L)
            .coerceIn(1L, (Int.MAX_VALUE - 8).toLong()).toInt()
    private val silenceSamples = silenceMs.coerceAtLeast(0).toLong() * rate / 1000L
    private val minSpeechSamples = minSpeechMs.coerceAtLeast(0).toLong() * rate / 1000L

    private var buf = ShortArray(capacity)
    private var len = 0

    private var noiseFloor = 0.006f

    // Durasi dihitung dalam sampel, bukan ms terpotong: chunk < 16 sampel
    // pada 16 kHz dulu menghasilkan ms == 0 dan ucapan tidak pernah terhitung.
    private var silenceRunSamples = 0L
    @Volatile private var speechSamples = 0L

    @Volatile
    var level: Float = 0f
        private set

    /** Level mentah potongan terakhir (0..1) tanpa penghalusan, untuk waveform. */
    @Volatile
    var instantLevel: Float = 0f
        private set

    val isSpeaking: Boolean get() = speechSamples > 0

    fun reset() {
        len = 0
        silenceRunSamples = 0
        speechSamples = 0
        // Buffer yang sempat membesar tidak ditahan selamanya.
        if (buf.size > capacity) buf = ShortArray(capacity)
    }

    /** Masukkan potongan PCM 16 kHz (boleh beberapa ms). Kembalikan segmen selesai. */
    fun push(chunk: ShortArray): ShortArray? {
        if (chunk.isEmpty()) return null
        val rms = id.notula.app.util.AudioUtil.rms(chunk)
        val norm = (rms * 3.4f).coerceIn(0f, 1f)
        instantLevel = norm
        level = (level * 0.72f + norm * 0.28f).coerceIn(0f, 1f)

        val threshold = (noiseFloor * 2.8f).coerceAtLeast(0.009f)
        val voiced = rms > threshold

        if (voiced) {
            if (speechSamples == 0L) len = 0
            append(chunk)
            silenceRunSamples = 0
            speechSamples += chunk.size
        } else if (speechSamples > 0) {
            append(chunk)
            silenceRunSamples += chunk.size
            if (silenceRunSamples >= silenceSamples) return finish()
        } else {
            // noiseFloor hanya belajar dari keheningan di luar segmen;
            // awal ucapan keras tidak lagi menaikkan ambang derau.
            noiseFloor = (noiseFloor * 0.96f + rms * 0.04f).coerceIn(0.0015f, 0.06f)
        }

        if (len >= capacity) return finish()
        return null
    }

    /** Akhiri segmen yang sedang berjalan (mis. saat akhir file). */
    fun flush(): ShortArray? {
        if (speechSamples < minSpeechSamples || len == 0) { reset(); return null }
        return finish()
    }

    private fun append(chunk: ShortArray) {
        // Tidak pernah melewati capacity: chunk raksasa dipotong, segmen
        // kemudian diselesaikan oleh pemanggil (len >= capacity).
        val take = minOf(chunk.size, capacity - len).coerceAtLeast(0)
        if (take == 0) return
        if (len + take > buf.size) {
            buf = buf.copyOf(minOf(capacity, maxOf((buf.size * 1.5).toInt(), len + take)))
        }
        System.arraycopy(chunk, 0, buf, len, take)
        len += take
    }

    private fun finish(): ShortArray? {
        val hadSpeech = speechSamples >= minSpeechSamples
        val out = if (hadSpeech && len > 0) buf.copyOf(len) else null
        reset()
        return out
    }
}

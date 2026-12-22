package id.notula.app.stt

import java.util.ArrayDeque
import kotlin.math.exp

/** Segmenter berbasis energi (VAD) sederhana namun tahan bising. */
class VadSegmenter(
    sampleRate: Int = 16000,
    private val silenceMs: Int = 620,
    private val minSpeechMs: Int = 320,
    maxSegmentMs: Int = 15000
) {
    private val rate = sampleRate.coerceAtLeast(1)

    private val capacity: Int =
        (rate.toLong() * (maxSegmentMs.coerceAtLeast(0).toLong() + 1500L) / 1000L)
            .coerceIn(1L, (Int.MAX_VALUE - 8).toLong()).toInt()
    private val silenceSamples = silenceMs.coerceAtLeast(0).toLong() * rate / 1000L
    private val minSpeechSamples = minSpeechMs.coerceAtLeast(0).toLong() * rate / 1000L

    private val buf = ShortArray(capacity)
    private var len = 0
    private val ready = ArrayDeque<ShortArray>()

    // Pre-roll ±160 ms: konsonan lemah sebelum energi melewati ambang ikut
    // disertakan saat onset ucapan terdeteksi.
    private val preRollCapacity = (rate.toLong() * 160L / 1000L)
        .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
    private val preRoll = ShortArray(preRollCapacity)
    private var preRollPos = 0
    private var preRollCount = 0

    private var noiseFloor = 0.006f
    // Rolling minimum RMS (~2.5 dtk) untuk menaikkan noiseFloor saat derau
    // latar berkelanjutan tetap voiced.
    private var noiseWindowMin = Float.MAX_VALUE
    private var noiseWindowSamples = 0L

    private var silenceRunSamples = 0L
    @Volatile private var speechSamples = 0L

    @Volatile
    var level: Float = 0f
        private set

    @Volatile
    var instantLevel: Float = 0f
        private set

    val isSpeaking: Boolean get() = speechSamples > 0

    /** Reset penuh (sesi baru): buffer, meter, dan noiseFloor. */
    fun reset() {
        resetSegment()
        preRollPos = 0
        preRollCount = 0
        noiseFloor = 0.006f
        ready.clear()
    }

    private fun rememberPreRoll(chunk: ShortArray) {
        for (v in chunk) {
            preRoll[preRollPos] = v
            preRollPos = (preRollPos + 1) % preRollCapacity
            if (preRollCount < preRollCapacity) preRollCount++
        }
    }

    private fun appendPreRoll() {
        if (preRollCount <= 0) return
        val start = (preRollPos - preRollCount + preRollCapacity) % preRollCapacity
        val first = minOf(preRollCount, preRollCapacity - start)
        val take = minOf(first + (preRollCount - first), capacity - len)
        var n = minOf(first, take)
        if (n > 0) {
            System.arraycopy(preRoll, start, buf, len, n)
            len += n
        }
        val remain = take - n
        if (remain > 0) {
            System.arraycopy(preRoll, 0, buf, len, remain)
            len += remain
        }
    }

    private fun resetSegment() {
        len = 0
        preRollPos = 0
        preRollCount = 0
        silenceRunSamples = 0
        speechSamples = 0
        level = 0f
        instantLevel = 0f
        noiseWindowMin = Float.MAX_VALUE
        noiseWindowSamples = 0L
    }

    /** Masukkan potongan PCM 16 kHz (boleh beberapa ms). Kembalikan segmen selesai. */
    fun push(chunk: ShortArray): ShortArray? {
        if (chunk.isEmpty()) return null
        var i = 0
        while (i < chunk.size) {
            // Sisakan ruang untuk pre-roll yang akan ditambahkan saat onset,
            // agar potongan besar tidak kehilangan sampel di ekor chunk.
            val reserve = if (speechSamples == 0L && preRollCount > 0) preRollCount else 0
            val remainingCap = capacity - len - reserve
            val take = minOf(chunk.size - i, remainingCap.coerceAtLeast(1))
            val piece = if (i == 0 && take == chunk.size) chunk else chunk.copyOfRange(i, i + take)
            pushPiece(piece)?.let { ready.addLast(it) }
            i += take
            if (len >= capacity) finish(keepMeter = true)?.let { ready.addLast(it) }
        }
        return if (ready.isEmpty()) null else ready.removeFirst()
    }

    private fun pushPiece(chunk: ShortArray): ShortArray? {
        if (chunk.isEmpty()) return null
        val rms = id.notula.app.util.AudioUtil.rms(chunk)
        val norm = (rms * 3.4f).coerceIn(0f, 1f)
        instantLevel = norm
        val dt = (chunk.size.toFloat() / rate).coerceIn(0.005f, 0.25f)
        val alpha = (1f - exp(-dt / 0.05f)).coerceIn(0.02f, 0.6f)
        level = (level * (1f - alpha) + norm * alpha).coerceIn(0f, 1f)

        val threshold = (noiseFloor * 2.8f).coerceAtLeast(0.009f)
        val voiced = rms > threshold

        if (voiced) {
            // Derau latar yang stabil dapat membuat semua frame voiced saat
            // noiseFloor terlalu rendah; rolling minimum perlahan menaikkan
            // noiseFloor agar tidak mengeluarkan segmen derau tanpa henti.
            noiseWindowMin = minOf(noiseWindowMin, rms)
            noiseWindowSamples += chunk.size
            val windowSamples = (rate * 2.5f).toLong().coerceAtLeast(1L)
            if (noiseWindowSamples >= windowSamples) {
                if (noiseWindowMin > noiseFloor) {
                    // Jangan naikkan noiseFloor melewati ambang ucapan pelan:
                    // derau latar yang diklasifikasikan voiced tetap teredam,
                    // tetapi ucapan berkelanjutan tidak terpotong di tengah.
                    noiseFloor = (noiseFloor * 0.75f + noiseWindowMin * 0.25f)
                        .coerceIn(0.0015f, 0.012f)
                }
                noiseWindowMin = Float.MAX_VALUE
                noiseWindowSamples = 0L
            }
            if (speechSamples == 0L) {
                len = 0
                appendPreRoll()
            }
            append(chunk)
            silenceRunSamples = 0
            speechSamples += chunk.size
        } else if (speechSamples > 0) {
            append(chunk)
            silenceRunSamples += chunk.size
            if (silenceRunSamples >= silenceSamples) return finish()
        } else {
            // Adaptasi noiseFloor mengikuti durasi chunk; naik lambat, turun cepat.
            val aNoise = (1f - exp(-dt / 0.12f)).coerceIn(0.01f, 0.35f)
            noiseFloor = if (rms < noiseFloor) {
                (noiseFloor * (1f - aNoise * 2f) + rms * (aNoise * 2f))
            } else {
                (noiseFloor * (1f - aNoise) + rms * aNoise)
            }.coerceIn(0.0015f, 0.05f)
        }

        if (speechSamples == 0L && !voiced) rememberPreRoll(chunk)
        if (len >= capacity) return finish(keepMeter = true)
        return null
    }

    /**
     * Ambil satu segmen yang tertunda / akhiri segmen berjalan.
     * Bila [push] pernah menghasilkan lebih dari satu segmen, pemanggil wajib
     * memanggil berulang sampai null (atau gunakan [flushAll]) agar sisanya
     * tidak tertinggal.
     */
    fun flush(): ShortArray? {
        if (ready.isNotEmpty()) return ready.removeFirst()
        if (speechSamples < minSpeechSamples || len == 0) {
            resetSegment()
            return null
        }
        return finish()
    }

    /** Kuras SEMUA segmen tertunda + segmen terakhir yang masih di buffer. */
    fun flushAll(): List<ShortArray> {
        val out = ArrayList<ShortArray>()
        while (ready.isNotEmpty()) out += ready.removeFirst()
        if (speechSamples >= minSpeechSamples && len > 0) {
            finish()?.let { out += it }
        } else {
            resetSegment()
        }
        return out
    }

    private fun append(chunk: ShortArray) {
        val take = minOf(chunk.size, capacity - len).coerceAtLeast(0)
        if (take == 0) return
        System.arraycopy(chunk, 0, buf, len, take)
        len += take
    }

    private fun finish(keepMeter: Boolean = false): ShortArray? {
        val hadSpeech = speechSamples >= minSpeechSamples
        val out = if (hadSpeech && len > 0) buf.copyOf(len) else null
        val savedLevel = level
        val savedInstant = instantLevel
        resetSegment()
        if (keepMeter) {
            // Pemotongan segmentasi paksa (batas panjang) bukan akhir ucapan:
            // indikator level tidak boleh jatuh ke nol sesaat.
            level = savedLevel
            instantLevel = savedInstant
        }
        return out
    }
}

package id.notula.app.stt

import android.content.Context
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import id.notula.app.core.History
import java.io.Closeable
import kotlin.math.abs
import kotlin.math.sqrt

/** Hasil analisis satu segmen suara. */
data class SpeakerGuess(
    val profile: VoiceProfile?,
    val gender: String?,
    val emb: FloatArray?
) {
    /** Nama yang ditampilkan: nama profil, atau "Suara Wanita/Pria". */
    val name: String?
        get() = profile?.name ?: VoiceStore.label(gender)

    val embB64: String?
        get() = emb?.let { VoiceStore.encodeEmb(it) }
}

/**
 * Pengenal pembicara: gender dari pitch (tanpa model) dan identitas dari
 * embedding sherpa-onnx (bila model sudah diunduh).
 */
class SpeakerIdentifier(context: Context) : Closeable {

    private val appCtx = context.applicationContext

    private val modelHandle: id.notula.app.core.ModelPaths.NativeHandle? = runCatching {
        if (SpeakerModel.file(appCtx) == null && !id.notula.app.core.ModelPaths.isSafMode()) {
            null
        } else {
            id.notula.app.core.ModelPaths.openNative(appCtx, SpeakerModel.REL)
        }
    }.getOrNull()

    private val extractor: SpeakerEmbeddingExtractor? = runCatching {
        val modelPath = modelHandle?.path
            ?: SpeakerModel.file(appCtx)?.absolutePath
            ?: return@runCatching null
        SpeakerEmbeddingExtractor(
            config = SpeakerEmbeddingExtractorConfig(
                model = modelPath,
                numThreads = 1,
                debug = false,
                provider = "cpu"
            )
        )
    }.getOrNull()

    val hasModel: Boolean get() = extractor != null && !closed

    @Volatile private var closed = false
    private var freed = false
    private val lock = java.util.concurrent.locks.ReentrantLock()

    /**
     * Analisis segmen 16 kHz mono. Selalu mencoba gender; identitas hanya
     * bila model tersedia dan audio cukup panjang.
     */
    fun identify(pcm: FloatArray): SpeakerGuess {
        lock.lock()
        try {
            if (closed) return SpeakerGuess(profile = null, gender = null, emb = null)
            return identifyLocked(pcm)
        } finally {
            // Bila sesi dihentikan saat analisis berjalan, bebaskan model di
            // sini (close() tidak boleh menunggu/membebaskan di tengah pakai).
            if (closed) freeLocked()
            lock.unlock()
        }
    }

    private fun identifyLocked(pcm: FloatArray): SpeakerGuess {
        val t0 = System.nanoTime()
        val gender = genderOf(pcm)
        val t1 = System.nanoTime()
        val emb = if (extractor != null && !closed && pcm.size >= 16000) embedding(pcm) else null
        val t2 = System.nanoTime()
        val profile = emb?.let { History.voices.match(it, genderHint = gender) }
        val t3 = System.nanoTime()
        val profileGender = profile?.gender?.uppercase()?.takeIf { it == "M" || it == "W" }
        // bestScore() memindai semua profil; dulu selalu dihitung hanya untuk
        // satu baris log, bahkan di build rilis.
        debugLog("SpeakerId") {
            "identify: ${pcm.size / 16000.0}s gender=$gender emb=${emb?.size} " +
                "best=${emb?.let { "%.2f".format(History.voices.bestScore(it)) } ?: "-"} " +
                "profile=${if (profile != null) "yes" else "no"} " +
                "ms(gender=${(t1 - t0) / 1_000_000}, emb=${(t2 - t1) / 1_000_000}, " +
                "match=${(t3 - t2) / 1_000_000})"
        }
        return SpeakerGuess(profile = profile, gender = profileGender ?: gender, emb = emb)
    }

    private fun embedding(pcm: FloatArray): FloatArray? = runCatching {
        val ext = extractor ?: return@runCatching null
        val stream = ext.createStream()
        try {
            stream.acceptWaveform(pcm, 16000)
            stream.inputFinished()
            if (!ext.isReady(stream)) return@runCatching null
            VoiceStore.normalize(ext.compute(stream))
        } finally {
            stream.release()
        }
    }.getOrNull()

    override fun close() {
        if (closed) return
        closed = true
        // Tidak memblokir penghentian sesi: kalau masih ada segmen yang sedang
        // dianalisis, pembebasan dilakukan oleh identify() yang sedang jalan.
        if (lock.tryLock()) {
            try {
                freeLocked()
            } finally {
                lock.unlock()
            }
        }
    }

    /** Harus dipanggil sambil memegang [lock]; aman dipanggil berulang. */
    private fun freeLocked() {
        if (freed) return
        freed = true
        runCatching { extractor?.release() }
        runCatching { modelHandle?.close() }
    }

    companion object {

        /**
         * Estimasi gender dari frekuensi dasar (F0) memakai autokorelasi.
         * Pria ±85–165 Hz, wanita ±165–255 Hz. Null bila tidak yakin
         * (bisikan, musik, suara anak, audio terlalu pelan).
         */
        fun genderOf(pcm: FloatArray): String? {
            // Turunkan ke 8 kHz agar autokorelasi ringan (tetap cukup untuk F0).
            if (pcm.size < 8000) return null
            val rate = 8000
            val ds = FloatArray(pcm.size / 2)
            for (i in ds.indices) ds[i] = (pcm[i * 2] + pcm[i * 2 + 1]) * 0.5f

            val frame = 256      // 32 ms
            val hop = 160        // 20 ms
            val minLag = 23      // ±348 Hz
            val maxLag = 114     // ±70 Hz

            val f0s = ArrayList<Float>(96)
            var i = 0
            while (i + frame <= ds.size) {
                var energy = 0.0
                var mean = 0.0
                for (j in 0 until frame) {
                    val v = ds[i + j].toDouble()
                    energy += v * v
                    mean += v
                }
                mean /= frame
                val rms = sqrt(energy / frame)
                if (rms > 0.010) {
                    var norm0 = 0.0
                    for (j in 0 until frame) {
                        val v = ds[i + j] - mean
                        norm0 += v * v
                    }
                    if (norm0 > 1e-9) {
                        var bestLag = 0
                        var bestNorm = 0.0
                        for (lag in minLag..maxLag) {
                            var corr = 0.0
                            var normL = 0.0
                            var k = 0
                            while (k + lag < frame) {
                                val a = ds[i + k] - mean
                                val b = ds[i + k + lag] - mean
                                corr += a * b
                                normL += b * b
                                k++
                            }
                            val denom = sqrt(norm0 * normL)
                            if (denom > 1e-9) {
                                val r = corr / denom
                                if (r > bestNorm) {
                                    bestNorm = r
                                    bestLag = lag
                                }
                            }
                        }
                        if (bestNorm >= 0.40 && bestLag > 0) {
                            val f0 = rate.toFloat() / bestLag
                            if (f0 in 70f..350f) f0s += f0
                        }
                    }
                }
                i += hop
            }
            if (f0s.size < 8) return null
            f0s.sort()
            val median = f0s[f0s.size / 2]
            val stable = f0s.filter { abs(it - median) < 40f }
            if (stable.size < 6) return null
            val finalF0 = stable.sorted()[stable.size / 2]
            return when {
                finalF0 < 155f -> "M"
                finalF0 > 185f -> "W"
                else -> {
                    val mean = stable.average().toFloat()
                    if (mean < 170f) "M" else "W"
                }
            }
        }
    }
}

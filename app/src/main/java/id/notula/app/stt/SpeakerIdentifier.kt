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

    // FloatArray di data class: equals/hashCode struktural eksplisit.
    override fun equals(other: Any?): Boolean =
        other is SpeakerGuess && profile == other.profile && gender == other.gender &&
            ((emb == null && other.emb == null) ||
                (emb != null && other.emb != null && emb.contentEquals(other.emb)))

    override fun hashCode(): Int {
        var h = profile?.hashCode() ?: 0
        h = h * 31 + (gender?.hashCode() ?: 0)
        h = h * 31 + (emb?.contentHashCode() ?: 0)
        return h
    }
}

/**
 * Pengenal pembicara: gender dari pitch (tanpa model) dan identitas dari
 * embedding sherpa-onnx (bila model sudah diunduh).
 */
class SpeakerIdentifier(context: Context) : Closeable {

    private val appCtx = context.applicationContext

    @Volatile private var modelHandle: id.notula.app.core.ModelPaths.NativeHandle? = null
    @Volatile private var extractor: SpeakerEmbeddingExtractor? = null

    init {
        if (SpeakerModel.installed(appCtx)) {
            var opened: id.notula.app.core.ModelPaths.NativeHandle? = null
            try {
                opened = id.notula.app.core.ModelPaths.openNative(
                    appCtx, SpeakerModel.REL,
                    expectedSha256 = SpeakerModel.SHA256,
                    expectedSize = SpeakerModel.SIZE
                )
                modelHandle = opened
                val modelPath = opened?.path
                if (modelPath != null) {
                    extractor = SpeakerEmbeddingExtractor(
                        config = SpeakerEmbeddingExtractorConfig(
                            model = modelPath,
                            numThreads = 1,
                            debug = false,
                            provider = "cpu"
                        )
                    )
                }
            } catch (t: Throwable) {
                debugLog("SpeakerId") { "buka/buat model gagal: ${t.message}" }
                runCatching { extractor?.release() }
                runCatching { opened?.close() }
                extractor = null
                modelHandle = null
            }
        }
    }

    val hasModel: Boolean get() = extractor != null && !closed

    @Volatile private var closed = false
    private var freed = false
    private val lock = java.util.concurrent.locks.ReentrantLock()

    /**
     * Analisis segmen 16 kHz mono. Selalu mencoba gender; identitas hanya
     * bila model tersedia dan audio cukup panjang.
     */
    fun identify(pcm: FloatArray, useRegisteredProfiles: Boolean = true): SpeakerGuess {
        lock.lock()
        try {
            return if (closed) SpeakerGuess(profile = null, gender = null, emb = null)
            else identifyLocked(pcm, useRegisteredProfiles)
        } finally {
            lock.unlock()
            // Bila sesi dihentikan saat analisis berjalan (termasuk saat
            // exception/OOM), bebaskan model di sini juga.
            if (closed && lock.tryLock()) {
                try {
                    freeLocked()
                } finally {
                    lock.unlock()
                }
            }
        }
    }

    private fun identifyLocked(pcm: FloatArray, useRegisteredProfiles: Boolean): SpeakerGuess {
        val t0 = System.nanoTime()
        val gender = genderOf(pcm)
        val t1 = System.nanoTime()
        val emb = if (extractor != null && !closed && pcm.size >= 16000) {
            embedding(pcm)?.takeIf { v -> v.isNotEmpty() && v.any { it != 0f } }
        } else null
        val t2 = System.nanoTime()
        if (closed) return SpeakerGuess(profile = null, gender = gender, emb = null)
        val profile = if (useRegisteredProfiles) {
            emb?.let { History.voices.match(it, genderHint = gender) }
        } else null
        val t3 = System.nanoTime()
        val profileGender = VoiceStore.normalizeGender(profile?.gender)
        // bestScore() memindai semua profil; dulu selalu dihitung hanya untuk
        // satu baris log, bahkan di build rilis.
        debugLog("SpeakerId") {
            "identify: ${pcm.size / 16000.0}s gender=$gender emb=${emb?.size} " +
                "best=${if (useRegisteredProfiles) emb?.let { "%.2f".format(java.util.Locale.US, History.voices.bestScore(it)) } ?: "-" else "off"} " +
                "profile=${if (profile != null) "yes" else "no"} " +
                "ms(gender=${(t1 - t0) / 1_000_000}, emb=${(t2 - t1) / 1_000_000}, " +
                "match=${(t3 - t2) / 1_000_000})"
        }
        return SpeakerGuess(profile = profile, gender = profileGender ?: gender, emb = emb)
    }

    private fun embedding(pcm: FloatArray): FloatArray? = try {
        val ext = extractor
        if (ext == null) null else {
            val stream = ext.createStream()
            try {
                stream.acceptWaveform(pcm, 16000)
                stream.inputFinished()
                if (!ext.isReady(stream)) null
                else VoiceStore.normalize(ext.compute(stream))
            } finally {
                stream.release()
            }
        }
    } catch (t: Throwable) {
        if (t is kotlinx.coroutines.CancellationException) throw t
        debugLog("SpeakerId") { "embedding gagal: ${t.message}" }
        null
    }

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
        val ext = extractor
        val handle = modelHandle
        extractor = null
        modelHandle = null
        try { ext?.release() } catch (t: Throwable) { /* abaikan */ }
        try { handle?.close() } catch (t: Throwable) { /* abaikan */ }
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
                    var energy0 = 0.0
                    for (j in 0 until frame) {
                        val v = ds[i + j] - mean
                        energy0 += v * v
                    }
                    if (energy0 > 1e-9) {
                        var bestLag = 0
                        var bestNorm = 0.0
                        val rs = DoubleArray(maxLag - minLag + 1)
                        for (lag in minLag..maxLag) {
                            var corr = 0.0
                            var normA = 0.0
                            var normL = 0.0
                            var k = 0
                            while (k + lag < frame) {
                                val a = ds[i + k] - mean
                                val b = ds[i + k + lag] - mean
                                corr += a * b
                                normA += a * a
                                normL += b * b
                                k++
                            }
                            val denom = sqrt(normA * normL)
                            val r = if (denom > 1e-9) corr / denom else 0.0
                            rs[lag - minLag] = r
                            if (r > bestNorm) {
                                bestNorm = r
                                bestLag = lag
                            }
                        }
                        if (bestNorm >= 0.40 && bestLag > 0) {
                            // Pilih puncak lokal pertama yang >= 90% puncak
                            // global untuk mencegah octave-halving (2T).
                            var chosen = bestLag
                            val floor = maxOf(0.40, bestNorm * 0.9)
                            for (idx in rs.indices) {
                                val r = rs[idx]
                                val prev = if (idx > 0) rs[idx - 1] else -1.0
                                val next = if (idx + 1 < rs.size) rs[idx + 1] else -1.0
                                if (r >= floor && r >= prev && r >= next) {
                                    chosen = minLag + idx
                                    break
                                }
                            }
                            val f0 = rate.toFloat() / chosen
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
                else -> null
            }
        }
    }
}

package id.notula.app.stt

import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserDpdfNetModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserVoxLockModelConfig
import java.io.Closeable
import java.util.concurrent.locks.ReentrantLock

/**
 * Pengurang derau / voice isolation (eksperimental) di atas sherpa-onnx.
 * Mendukung GTCRN, DPDFNet, dan VoxLock. Semua pemanggilan native dibungkus
 * agar kegagalan tidak pernah menghentikan sesi (kembali memakai audio asli).
 */
class SpeechEnhancer(modelId: String, paths: List<String>) : Closeable {

    private val lock = ReentrantLock()
    @Volatile private var closed = false
    private var freed = false
    private var denoiser: OfflineSpeechDenoiser? = try {
        fun valid(p: String?): Boolean = p != null && p.isNotBlank() &&
            java.io.File(p).let { it.isFile && it.length() > 0L }
        val modelConfig = when (modelId) {
            "dpdfnet" -> {
                require(valid(paths.getOrNull(0))) { "model dpdfnet tidak ada" }
                OfflineSpeechDenoiserModelConfig(
                    dpdfnet = OfflineSpeechDenoiserDpdfNetModelConfig(model = paths[0]),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            }
            "voxlock" -> {
                require(valid(paths.getOrNull(0)) && valid(paths.getOrNull(1))) { "model voxlock tidak lengkap" }
                OfflineSpeechDenoiserModelConfig(
                    voxlock = OfflineSpeechDenoiserVoxLockModelConfig(
                        enrollModel = paths[0],
                        chunkModel = paths[1]
                    ),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            }
            else -> {
                require(modelId == "gtcrn") { "model denoise tidak dikenal: $modelId" }
                require(valid(paths.getOrNull(0))) { "model gtcrn tidak ada" }
                OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = paths[0]),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            }
        }
        OfflineSpeechDenoiser(config = OfflineSpeechDenoiserConfig(model = modelConfig))
    } catch (t: Throwable) {
        debugLog("SpeechEnhancer") { "init $modelId gagal: ${t.message}" }
        null
    }

    val available: Boolean get() = denoiser != null && !closed

    /**
     * Bersihkan PCM 16 kHz mono. Mengembalikan audio asli bila gagal/kosong,
     * jadi pemanggil selalu mendapat audio yang bisa ditranskripsi.
     */
    fun process(pcm16: ShortArray): ShortArray {
        if (pcm16.isEmpty()) return pcm16
        lock.lock()
        var result: ShortArray = pcm16
        try {
            if (!closed) {
                val d = denoiser
                if (d != null) {
                    val t0 = System.nanoTime()
                    val floats = FloatArray(pcm16.size) { pcm16[it] / 32768f }
                    val denoised = try {
                        d.run(floats, 16000)
                    } catch (t: Throwable) {
                        debugLog("SpeechEnhancer") { "run gagal: ${t.message}" }
                        null
                    }
                    val out = denoised?.samples
                    if (out != null && out.isNotEmpty()) {
                        val converted = try {
                            val raw = ShortArray(out.size) { i ->
                                val x = if (out[i].isFinite()) out[i] else 0f
                                (x.coerceIn(-1f, 1f) * 32767f).toInt()
                                    .coerceIn(-32768, 32767).toShort()
                            }
                            // Model bisa mengembalikan sample rate selain 16 kHz.
                            val outRate = denoised.sampleRate
                            if (outRate > 0 && outRate != 16000) {
                                id.notula.app.util.AudioUtil.resample(raw, outRate, 16000)
                            } else raw
                        } catch (t: Throwable) {
                            debugLog("SpeechEnhancer") { "konversi/resample gagal: ${t.message}" }
                            null
                        }
                        if (converted != null && converted.isNotEmpty()) {
                            debugLog("SpeechEnhancer") {
                                val ms = (System.nanoTime() - t0) / 1_000_000
                                val rtf = ms / (pcm16.size / 16f)
                                "enhance ${pcm16.size / 16}ms -> ${converted.size / 16}ms " +
                                    "in ${ms}ms (RTF %.2f)".format(java.util.Locale.US, rtf)
                            }
                            result = converted
                        }
                    }
                }
            }
        } finally {
            lock.unlock()
            // Pemeriksaan closed SETELAH unlock: termasuk saat exception/OOM.
            if (closed && lock.tryLock()) {
                try {
                    freeLocked()
                } finally {
                    lock.unlock()
                }
            }
        }
        return result
    }

    override fun close() {
        if (closed) return
        closed = true
        // Tidak memblokir Stop: kalau sedang memproses, pembebasan dilakukan
        // oleh process() yang sedang berjalan (pola sama dengan engine).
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
        try { denoiser?.release() } catch (e: Throwable) { /* abaikan */ }
        denoiser = null
    }
}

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
        val common = { m: OfflineSpeechDenoiserModelConfig -> m }
        val modelConfig = when (modelId) {
            "dpdfnet" -> common(
                OfflineSpeechDenoiserModelConfig(
                    dpdfnet = OfflineSpeechDenoiserDpdfNetModelConfig(model = paths.firstOrNull().orEmpty()),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            )
            "voxlock" -> common(
                OfflineSpeechDenoiserModelConfig(
                    voxlock = OfflineSpeechDenoiserVoxLockModelConfig(
                        enrollModel = paths.getOrNull(0).orEmpty(),
                        chunkModel = paths.getOrNull(1).orEmpty()
                    ),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            )
            else -> common(
                OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = paths.firstOrNull().orEmpty()),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            )
        }
        OfflineSpeechDenoiser(config = OfflineSpeechDenoiserConfig(model = modelConfig))
    } catch (e: Exception) {
        // Kegagalan muat (voxlock/dpdfnet/gtcrn) harus terlihat di log,
        // bukan ditelan diam-diam; Error (mis. OOM) tetap naik.
        debugLog("SpeechEnhancer") { "init $modelId gagal: ${e.message}" }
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
        val result = try {
            if (closed) pcm16 else {
                val d = denoiser
                if (d == null) pcm16 else {
                    val t0 = System.nanoTime()
                    val floats = FloatArray(pcm16.size) { pcm16[it] / 32768f }
                    val out = try {
                        d.run(floats, 16000).samples
                    } catch (e: Exception) {
                        debugLog("SpeechEnhancer") { "run gagal: ${e.message}" }
                        null
                    }
                    if (out == null || out.isEmpty()) pcm16 else {
                        val res = ShortArray(out.size) { i ->
                            val x = if (out[i].isFinite()) out[i] else 0f
                            (x.coerceIn(-1f, 1f) * 32767f).toInt()
                                .coerceIn(-32768, 32767).toShort()
                        }
                        debugLog("SpeechEnhancer") {
                            val ms = (System.nanoTime() - t0) / 1_000_000
                            val rtf = ms / (pcm16.size / 16f)
                            "enhance ${pcm16.size / 16}ms -> ${res.size / 16}ms " +
                                "in ${ms}ms (RTF %.2f)".format(java.util.Locale.US, rtf)
                        }
                        res
                    }
                }
            }
        } finally {
            lock.unlock()
        }
        // Pemeriksaan closed SETELAH unlock menutup race dengan close():
        // close() yang gagal tryLock pasti terlihat di sini, dan close()
        // yang menulis closed setelah pemeriksaan ini pasti dapat tryLock.
        // freeLocked() dengan demikian selalu jalan tepat sekali.
        if (closed && lock.tryLock()) {
            try {
                freeLocked()
            } finally {
                lock.unlock()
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
        try { denoiser?.release() } catch (e: Exception) { /* abaikan */ }
        denoiser = null
    }
}

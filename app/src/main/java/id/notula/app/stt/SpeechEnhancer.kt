package id.notula.app.stt

import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import java.io.Closeable
import java.util.concurrent.locks.ReentrantLock

/**
 * Pengurang derau ucapan (GTCRN, 16 kHz) di atas sherpa-onnx.
 * Dipakai untuk membersihkan audio sebelum pengenalan pembicara dan transkripsi.
 * Eksperimental: semua pemanggilan native dibungkus agar kegagalan tidak
 * pernah menghentikan sesi (kembali memakai audio asli).
 */
class SpeechEnhancer(modelPath: String) : Closeable {

    private val lock = ReentrantLock()
    @Volatile private var closed = false
    private var freed = false
    private var denoiser: OfflineSpeechDenoiser? = runCatching {
        OfflineSpeechDenoiser(
            config = OfflineSpeechDenoiserConfig(
                model = OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = modelPath),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            )
        )
    }.getOrNull()

    val available: Boolean get() = denoiser != null && !closed

    /**
     * Bersihkan PCM 16 kHz mono. Mengembalikan audio asli bila gagal/kosong,
     * jadi pemanggil selalu mendapat audio yang bisa ditranskripsi.
     */
    fun process(pcm16: ShortArray): ShortArray {
        if (pcm16.isEmpty()) return pcm16
        lock.lock()
        try {
            if (closed) return pcm16
            val d = denoiser ?: return pcm16
            val t0 = System.nanoTime()
            val floats = FloatArray(pcm16.size) { pcm16[it] / 32768f }
            val out = runCatching { d.run(floats, 16000).samples }.getOrNull()
            if (out == null || out.isEmpty()) return pcm16
            val res = ShortArray(out.size) { i ->
                (out[i].coerceIn(-1f, 1f) * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }
            debugLog("SpeechEnhancer") {
                val ms = (System.nanoTime() - t0) / 1_000_000
                val rtf = ms / (pcm16.size / 16f)
                "enhance ${pcm16.size / 16}ms -> ${res.size / 16}ms in ${ms}ms (RTF %.2f)".format(rtf)
            }
            return res
        } finally {
            if (closed) freeLocked()
            lock.unlock()
        }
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
        runCatching { denoiser?.release() }
        denoiser = null
    }
}

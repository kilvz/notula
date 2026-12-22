package id.notula.app.stt

import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserDpdfNetModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserVoxLockModelConfig
import java.io.Closeable
import java.io.File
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
    private val modelId = modelId
    private val paths = paths.toList()
    private var initFailed = false
    private var denoiser: OfflineSpeechDenoiser? = null

    // VoxLock: kumpulkan sampel suara awal (s.d. 15 dtk) agar denoiser
    // mengetahui satu pembicara utama untuk seluruh sesi, bukan per segmen.
    private var sampleBuf = ShortArray(0)
    private var sampleCount = 0
    private var sampleFile: File? = null

    init {
        cleanupStaleSamples()
        if (!validPaths()) {
            initFailed = true
        } else if (modelId != "voxlock") {
            if (buildDenoiser(null) == null) initFailed = true
        }
        // VoxLock sengaja lazy: denoiser dibuat setelah 3 dtk sampel terkumpul.
    }

    /** Hapus WAV sampel enroll VoxLock yatim dari sesi yang crash sebelumnya. */
    private fun cleanupStaleSamples() {
        if (modelId != "voxlock") return
        runCatching { id.notula.app.core.AppCtx.get().cacheDir }.getOrNull()?.let { dir ->
            runCatching {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith("voxlock-sample-") &&
                        f.name.endsWith(".wav")
                    ) runCatching { f.delete() }
                }
            }
        }
    }

    private fun validPaths(): Boolean {
        fun valid(p: String?): Boolean = p != null && p.isNotBlank() &&
            File(p).let { it.isFile && it.length() > 0L }
        return when (modelId) {
            "dpdfnet", "gtcrn" -> valid(paths.getOrNull(0))
            "voxlock" -> valid(paths.getOrNull(0)) && valid(paths.getOrNull(1))
            else -> false
        }
    }

    private fun buildDenoiser(voiceSamplePath: String?): OfflineSpeechDenoiser? = try {
        if (!validPaths()) {
            initFailed = true
            return null
        }
        val modelConfig = when (modelId) {
            "dpdfnet" -> OfflineSpeechDenoiserModelConfig(
                dpdfnet = OfflineSpeechDenoiserDpdfNetModelConfig(model = paths[0]),
                numThreads = 1,
                debug = false,
                provider = "cpu"
            )
            "voxlock" -> OfflineSpeechDenoiserModelConfig(
                voxlock = OfflineSpeechDenoiserVoxLockModelConfig(
                    enrollModel = paths[0],
                    chunkModel = paths[1],
                    voiceSample = voiceSamplePath.orEmpty()
                ),
                numThreads = 1,
                debug = false,
                provider = "cpu"
            )
            else -> {
                require(modelId == "gtcrn") { "model denoise tidak dikenal: $modelId" }
                OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = paths[0]),
                    numThreads = 1,
                    debug = false,
                    provider = "cpu"
                )
            }
        }
        val d = OfflineSpeechDenoiser(config = OfflineSpeechDenoiserConfig(model = modelConfig))
        denoiser = d
        d
    } catch (t: Throwable) {
        debugLog("SpeechEnhancer") { "init $modelId gagal: ${t.message}" }
        initFailed = true
        null
    }

    val available: Boolean get() = !closed && !initFailed &&
        (denoiser != null || modelId == "voxlock")

    /** Kumpulkan sampel awal VoxLock; true bila denoiser siap dipakai. */
    private fun ensureDenoiserLocked(pcm16: ShortArray): OfflineSpeechDenoiser? {
        denoiser?.let { return it }
        if (modelId != "voxlock" || initFailed) return null
        // Kumpulkan maksimal 15 detik (240.000 sampel) dari awal sesi.
        val maxSamples = 240_000
        val want = minOf(pcm16.size, maxSamples - sampleCount)
        if (want > 0) {
            val grown = ShortArray(sampleCount + want)
            System.arraycopy(sampleBuf, 0, grown, 0, sampleCount)
            System.arraycopy(pcm16, 0, grown, sampleCount, want)
            sampleBuf = grown
            sampleCount += want
        }
        // Minimal 3 detik sebelum VoxLock punya jendela enroll yang sah.
        if (sampleCount < 48_000) return null
        val appCtx = runCatching { id.notula.app.core.AppCtx.get() }.getOrNull()
            ?: run {
                // Tanpa Context aplikasi, jangan ulangi tulis/hapus WAV tiap segmen.
                initFailed = true
                return null
            }
        val file = runCatching {
            val f = File(appCtx.cacheDir, "voxlock-sample-${System.nanoTime()}.wav")
            f.writeBytes(id.notula.app.util.AudioUtil.encodeWav(sampleBuf, 16000))
            f
        }.getOrNull() ?: run {
            initFailed = true
            return null
        }
        sampleFile = file
        val d = buildDenoiser(file.absolutePath)
        if (d == null) {
            runCatching { file.delete() }
            sampleFile = null
        } else {
            // Sampel enroll sudah tersimpan di WAV untuk denoiser; buffer memori
            // tidak diperlukan lagi.
            sampleBuf = ShortArray(0)
            sampleCount = 0
        }
        return d
    }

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
                val d = ensureDenoiserLocked(pcm16)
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
        sampleFile?.let { runCatching { it.delete() } }
        sampleFile = null
        sampleBuf = ShortArray(0)
        sampleCount = 0
    }
}

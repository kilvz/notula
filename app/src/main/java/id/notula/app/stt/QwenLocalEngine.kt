package id.notula.app.stt

import id.notula.app.core.UiText
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Qwen3-ASR 0.6B lewat sherpa-onnx. **Eksperimental**:
 * akurasi bahasa Indonesia lebih tinggi dari Whisper, tetapi modelnya ~940 MB
 * dan butuh RAM besar.
 */
class QwenLocalEngine(
    private val dir: File,
    override val label: String = UiText.qwenEngineLabel,
    private val convPath: String? = null,
    private val encoderPath: String? = null,
    private val decoderPath: String? = null,
    private val tokenizerDir: String? = null,
    private val keepAlive: java.io.Closeable? = null,
    private val languageName: String? = null
) : SttEngine {

    private var recognizer: OfflineRecognizer? = null
    private val mutex = Mutex()

    @Volatile private var closed = false
    private var freed = false

    /** Muat model di awal sesi supaya ucapan pertama tidak menunggu loading. */
    override suspend fun warmUp() = withContext(Dispatchers.Default) {
        try {
            mutex.withLock {
                if (closed) return@withLock
                if (recognizer == null) build()
            }
        } finally {
            if (closed) mutex.withLock { freeLocked() }
        }
    }

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.Default) {
            try {
            mutex.withLock {
                if (closed) return@withLock ""
                val rec = recognizer ?: build()
                val floats = FloatArray(samples.size) { samples[it] / 32768f }
                val stream = rec.createStream()
                try {
                    // Paksa bahasa transkripsi bila pengguna memilihnya
                    // (sherpa-onnx membaca opsi stream "language" untuk Qwen3-ASR;
                    // versi lama mengabaikannya dengan aman).
                    if (!languageName.isNullOrBlank()) {
                        val res = runCatching { stream.setOption("language", languageName) }
                        res.onFailure { t ->
                            android.util.Log.w("QwenLocalEngine", "setOption language=$languageName gagal: ${t.message}")
                        }.onSuccess {
                            android.util.Log.d("QwenLocalEngine", "language option applied: $languageName")
                        }
                    }
                    stream.acceptWaveform(floats, sampleRate)
                    rec.decode(stream)
                    cleanResult(rec.getResult(stream).text)
                } finally {
                    stream.release()
                }
            }
            } finally {
                if (closed) mutex.withLock { freeLocked() }
            }
        }

    private fun build(): OfflineRecognizer {
        require(convPath != null || dir.isDirectory) { UiText.qwenModelNotDownloaded }
        if (convPath == null) require(QwenManager.FILES.all { entry ->
            val file = File(dir, entry.path)
            file.length() == entry.bytes &&
                id.notula.app.util.Hash.sha256(file).equals(entry.sha256, ignoreCase = true)
        }) { UiText.checksumMismatch }
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = convPath ?: File(dir, "conv_frontend.onnx").absolutePath,
                    encoder = encoderPath ?: File(dir, "encoder.int8.onnx").absolutePath,
                    decoder = decoderPath ?: File(dir, "decoder.int8.onnx").absolutePath,
                    tokenizer = tokenizerDir ?: File(dir, "tokenizer").absolutePath,
                    maxTotalLen = 512,
                    maxNewTokens = 128,
                    temperature = 1e-6f,
                    topP = 0.8f,
                    seed = 42
                ),
                numThreads = 2,
                provider = "cpu",
                debug = false
            ),
            decodingMethod = "greedy_search"
        )
        return OfflineRecognizer(config = config).also { recognizer = it }
    }

    private fun cleanResult(raw: String): String {
        var t = raw.trim()
        // Model Qwen kadang mengawali hasil dengan "language <Bahasa><asr_text>"
        t = t.replace(Regex("(?i)^language\\s+[a-z ]+?<asr_text>\\s*"), "")
        if (t.startsWith("<asr_text>")) t = t.removePrefix("<asr_text>").trim()
        // Qwen3-ASR kadang mengeluarkan token template ("system") pada audio
        // yang hanya berisi derau/hening; saring lewat cleaner bersama.
        return TranscriptCleaner.clean(t)
    }

    override fun close() {
        if (closed) return
        closed = true
        if (mutex.tryLock()) {
            try {
                freeLocked()
            } finally {
                mutex.unlock()
            }
        }
    }

    /** Harus dipanggil sambil memegang [mutex]; aman dipanggil berulang. */
    private fun freeLocked() {
        if (freed) return
        freed = true
        try { recognizer?.release() } catch (_: Throwable) {}
        recognizer = null
        try { keepAlive?.close() } catch (_: Throwable) {}
    }
}

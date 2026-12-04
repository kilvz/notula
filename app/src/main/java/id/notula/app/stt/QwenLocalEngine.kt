package id.notula.app.stt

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
    override val label: String = "Qwen3-ASR (eksperimental)"
) : SttEngine {

    private var recognizer: OfflineRecognizer? = null
    private val mutex = Mutex()

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.Default) {
            mutex.withLock {
                val rec = recognizer ?: build()
                val floats = FloatArray(samples.size) { samples[it] / 32768f }
                val stream = rec.createStream()
                try {
                    stream.acceptWaveform(floats, sampleRate)
                    rec.decode(stream)
                    rec.getResult(stream).text.trim()
                } finally {
                    stream.release()
                }
            }
        }

    private fun build(): OfflineRecognizer {
        require(dir.isDirectory) { "Model Qwen belum diunduh" }
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
            modelConfig = OfflineModelConfig(
                qwen3Asr = OfflineQwen3AsrModelConfig(
                    convFrontend = File(dir, "conv_frontend.onnx").absolutePath,
                    encoder = File(dir, "encoder.int8.onnx").absolutePath,
                    decoder = File(dir, "decoder.int8.onnx").absolutePath,
                    tokenizer = File(dir, "tokenizer").absolutePath,
                    maxTotalLen = 512,
                    maxNewTokens = 128,
                    temperature = 1e-6f,
                    topP = 0.8f,
                    seed = 42
                ),
                numThreads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
                provider = "cpu",
                debug = false
            ),
            decodingMethod = "greedy_search"
        )
        return OfflineRecognizer(config = config).also { recognizer = it }
    }

    override fun close() {
        runCatching { recognizer?.release() }
        recognizer = null
    }
}

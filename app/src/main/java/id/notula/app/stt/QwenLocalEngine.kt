package id.notula.app.stt

import id.notula.app.core.UiText
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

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

    @Volatile
    private var recognizer: OfflineRecognizer? = null
    private val mutex = Mutex()

    @Volatile private var closed = false
    @Volatile private var abortRequested = false
    private var freed = false

    // Buffer float dipakai ulang antar-transcribe; hanya disentuh sambil
    // memegang mutex, dan ukurannya selalu persis samples.size.
    private var floatBuf = FloatArray(0)

    /** Muat model di awal sesi supaya ucapan pertama tidak menunggu loading. */
    override suspend fun warmUp() = withContext(Dispatchers.IO) {
        try {
            mutex.withLock {
                if (closed || abortRequested) return@withLock
                if (recognizer == null) build()
            }
        } finally {
            // close() saat warmUp memegang mutex gagal tryLock; bebaskan di
            // sini agar model ±940 MB + keepAlive tidak bocor.
            freeIfClosed()
        }
    }

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String {
        if (samples.isEmpty() || sampleRate <= 0) return ""
        // Muat model ~987 MB di Dispatchers.IO, bukan di CPU-pool Default.
        if (recognizer == null && !closed && !abortRequested) {
            withContext(Dispatchers.IO) {
                try {
                    mutex.withLock {
                        if (!closed && !abortRequested && recognizer == null) build()
                    }
                } finally {
                    freeIfClosed()
                }
            }
        }
        return withContext(Dispatchers.Default) {
            try {
                mutex.withLock {
                    if (closed || abortRequested) return@withContext ""
                    val rec = recognizer ?: build()
                    if (closed || abortRequested) return@withLock ""
                    if (floatBuf.size != samples.size) floatBuf = FloatArray(samples.size)
                    val floats = floatBuf
                    for (i in samples.indices) floats[i] = samples[i] / 32768f
                    val stream = rec.createStream()
                    try {
                        // Paksa bahasa transkripsi bila pengguna memilihnya
                        // (sherpa-onnx membaca opsi stream "language" untuk Qwen3-ASR;
                        // versi lama mengabaikannya dengan aman).
                        if (!languageName.isNullOrBlank()) {
                            val res = runCatching { stream.setOption("language", languageName) }
                            res.onFailure { t ->
                                debugLog("QwenLocalEngine") { "setOption language=$languageName gagal: ${t.message}" }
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
                freeIfClosed()
            }
        }
    }

    /**
     * Bebaskan native bila close() sudah dipanggil. NonCancellable wajib:
     * mutex.withLock biasa di finally coroutine yang dibatalkan langsung
     * melempar CancellationException sebelum freeLocked() sempat jalan.
     */
    private suspend fun freeIfClosed() {
        if (!closed) return
        withContext(NonCancellable) {
            mutex.withLock { freeLocked() }
        }
    }

    private fun build(): OfflineRecognizer {
        // Engine yang gagal bangun sudah membebaskan keepAlive; jangan bangun
        // lagi (freeLocked berikutnya akan no-op dan recognizer bocor).
        if (freed) throw IOException(UiText.qwenModelNotDownloaded)
        if (closed || abortRequested) throw IOException(UiText.transcriptionFailed)
        try {
            val conv = convPath ?: File(dir, "conv_frontend.onnx").absolutePath
            val encoder = encoderPath ?: File(dir, "encoder.int8.onnx").absolutePath
            val decoder = decoderPath ?: File(dir, "decoder.int8.onnx").absolutePath
            val tokenizer = tokenizerDir ?: File(dir, "tokenizer").absolutePath
            // Validasi semua komponen wajib sebelum masuk native, agar berkas
            // yang hilang memberi error jelas, bukan crash/gagal muat samar.
            for (path in listOf(conv, encoder, decoder)) {
                val f = File(path)
                require(f.isFile && f.length() > 0L) { UiText.qwenModelNotDownloaded }
            }
            require(File(tokenizer).isDirectory) { UiText.qwenModelNotDownloaded }
            val cores = Runtime.getRuntime().availableProcessors()
            val config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    qwen3Asr = OfflineQwen3AsrModelConfig(
                        convFrontend = conv,
                        encoder = encoder,
                        decoder = decoder,
                        tokenizer = tokenizer,
                        maxTotalLen = 768,
                        maxNewTokens = 256,
                        temperature = 1e-6f,
                        topP = 0.8f,
                        seed = 42
                    ),
                    numThreads = (cores / 2).coerceIn(2, 4),
                    provider = "cpu",
                    debug = false
                ),
                decodingMethod = "greedy_search"
            )
            val built = OfflineRecognizer(config = config)
            recognizer = built
            return built
        } catch (t: Throwable) {
            // Gagal bangun (validasi/native): tutup keepAlive sekarang.
            freeLocked()
            throw t
        }
    }

    private fun cleanResult(raw: String): String {
        var t = raw.trim()
        // Model Qwen kadang mengawali hasil dengan "language <Bahasa><asr_text>";
        // nama bahasa bisa memuat -, _, atau non-ASCII, jadi terima apa pun
        // selain '<' sebelum tag.
        t = t.replace(LANG_PREFIX, "")
        // Tag template tidak boleh bocor ke transkrip di posisi mana pun,
        // dan pencocokannya case-insensitive.
        t = t.replace(ASR_TAG, "").trim()
        // Qwen3-ASR kadang mengeluarkan token template ("system") pada audio
        // yang hanya berisi derau/hening; saring lewat cleaner bersama.
        return TranscriptCleaner.clean(t)
    }

    override fun abort() {
        // sherpa-onnx OfflineRecognizer tidak punya API cancel native; minimal
        // batalkan decode yang belum mulai dan biarkan close()/closeAndJoin()
        // membebaskan handle setelah pemanggilan native kembali.
        abortRequested = true
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        if (mutex.tryLock()) {
            try {
                freeLocked()
            } finally {
                mutex.unlock()
            }
        }
    }

    /** Tutup dan tunggu inferensi/pemuatan yang sedang berjalan selesai. */
    override suspend fun closeAndJoin() {
        synchronized(this) { closed = true }
        withContext(NonCancellable) { mutex.withLock { freeLocked() } }
    }

    /** Harus dipanggil sambil memegang [mutex]; aman dipanggil berulang. */
    private fun freeLocked() {
        if (freed) return
        freed = true
        runCatching { recognizer?.release() }
        recognizer = null
        floatBuf = FloatArray(0)
        runCatching { keepAlive?.close() }
    }

    companion object {
        private val LANG_PREFIX = Regex("(?i)^language\\s+[^<]*<asr_text>\\s*")
        private val ASR_TAG = Regex("(?i)<asr_text>")
    }
}

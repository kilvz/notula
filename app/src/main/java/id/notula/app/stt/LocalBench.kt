package id.notula.app.stt

import android.content.Context
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.SessionGuard
import id.notula.app.core.UiStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class BenchResult(
    val modelId: String,
    val title: String,
    val ms: Long,
    val wer: Float,
    val text: String,
    /** Durasi sampel uji sebenarnya (pcm.size / 16000), bukan konstanta. */
    val sampleSeconds: Float = 0f
) {
    val accuracy: Int get() = ((1f - wer) * 100).toInt().coerceIn(0, 100)
    val realtime: Float
        get() = if (ms <= 0 || sampleSeconds <= 0f) 0f else (sampleSeconds * 1000f) / ms
}

data class BenchState(
    val running: Boolean = false,
    val current: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val results: List<BenchResult> = emptyList(),
    val error: String? = null
)

/**
 * Menguji setiap model lokal yang sudah terunduh menggunakan contoh suara
 * yang dibundel, lalu memilih akurasi terbaik (dengan waktu sebagai penentu).
 */
object LocalBench {

    private const val REFERENCE =
        "halo ini uji coba transkripsi suara dalam bahasa indonesia aplikasi notula " +
            "mengubah suara menjadi teks secara langsung"

    private val NON_WORD = Regex("[^a-z0-9\\s]")
    private val WHITESPACE = Regex("\\s+")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(BenchState())
    val state: StateFlow<BenchState> = _state.asStateFlow()

    /** Guard atomik check-then-act: hanya satu benchmark yang boleh jalan. */
    private val active = AtomicBoolean(false)
    @Volatile private var job: Job? = null
    @Volatile private var cancelled = false
    @Volatile private var activeEngine: SttEngine? = null
    private val stateLock = Any()

    fun isRunning(): Boolean = active.get()

    fun cancel() {
        synchronized(stateLock) {
            cancelled = true
            runCatching { activeEngine?.abort() }
            job?.cancel()
        }
    }

    fun run(context: Context) {
        val appCtx = context.applicationContext
        synchronized(stateLock) {
            if (!active.compareAndSet(false, true)) return
            cancelled = false
        }
        if (!SessionGuard.tryEnterLocal()) {
            synchronized(stateLock) {
                active.set(false)
                cancelled = false
            }
            _state.value = BenchState(error = id.notula.app.core.UiText.busyWaiting)
            return
        }
        // Benchmark memakai ModelPaths.openNativeModel() yang mendukung SAF.
        _state.value = BenchState(
            running = true,
            current = if (UiStrings.isEnglish) "Preparing…" else "Menyiapkan…"
        )
        job = scope.launch {
            try {
                currentCoroutineContext().ensureActive()
                if (cancelled) throw CancellationException("cancelled")
                val installed = withContext(Dispatchers.IO) {
                    LocalModels.ALL.filter { ModelManager.isInstalled(appCtx, it.id) }
                }
                if (installed.isEmpty()) {
                    _state.value = BenchState(
                        error = if (UiStrings.isEnglish)
                            "No local model is downloaded yet."
                        else "Belum ada model lokal yang terunduh."
                    )
                    return@launch
                }
                _state.value = BenchState(
                    running = true, total = installed.size,
                    current = if (UiStrings.isEnglish) "Preparing…" else "Menyiapkan…"
                )
                val pcm = withContext(Dispatchers.IO) { sample(appCtx) }
                val sampleSeconds = pcm.size / 16000f
                val results = ArrayList<BenchResult>()
                installed.forEachIndexed { index, model ->
                    currentCoroutineContext().ensureActive()
                    if (cancelled) throw CancellationException("cancelled")
                    _state.value = _state.value.copy(
                        running = true,
                        current = "${model.title} (${index + 1}/${installed.size})",
                        done = index,
                        results = results.toList()
                    )
                    if (History.prefs.prefs.rejectedModels.contains(model.id) ||
                        !MemoryGuard.canLoad(appCtx, model.id)
                    ) {
                        _state.value = _state.value.copy(done = index + 1)
                        return@forEachIndexed
                    }
                    val handle = withContext(Dispatchers.IO) {
                        id.notula.app.core.ModelPaths.openNativeModel(appCtx, model.id)
                    }
                    if (handle != null) {
                        val engine = try {
                            WhisperLocalEngine(
                                handle.path, language = "id", label = model.title,
                                keepAlive = handle
                            )
                        } catch (t: Throwable) {
                            runCatching { handle.close() }
                            throw t
                        }
                        synchronized(stateLock) {
                            if (cancelled) {
                                engine.close()
                                throw CancellationException("cancelled")
                            }
                            activeEngine = engine
                        }
                        try {
                            // Pemanasan dulu: muat model/nativeInit tidak
                            // boleh ikut terukur sebagai waktu inferensi.
                            var warmupOom = false
                            try {
                                engine.transcribe(pcm, 16000)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                if (e is OutOfMemoryError) {
                                    warmupOom = true
                                    runCatching {
                                        History.prefs.update {
                                            it.copy(rejectedModels = it.rejectedModels + model.id)
                                        }
                                    }
                                }
                                // hasil pemanasan biasa diabaikan; OOM membatalkan
                                // pengukuran model ini agar tidak OOM dua kali.
                            }
                            if (!warmupOom) {
                                currentCoroutineContext().ensureActive()
                                if (cancelled) throw CancellationException("cancelled")
                                val started = System.nanoTime()
                                val text = try {
                                    engine.transcribe(pcm, 16000)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    if (e is OutOfMemoryError) {
                                        runCatching {
                                            History.prefs.update {
                                                it.copy(rejectedModels = it.rejectedModels + model.id)
                                            }
                                        }
                                    }
                                    ""
                                }
                                currentCoroutineContext().ensureActive()
                                val elapsed = (System.nanoTime() - started) / 1_000_000
                                if (text.isNotBlank()) {
                                    results += BenchResult(
                                        modelId = model.id,
                                        title = model.title,
                                        ms = elapsed,
                                        wer = wordErrorRate(REFERENCE, text),
                                        text = text,
                                        sampleSeconds = sampleSeconds
                                    )
                                }
                            }
                        } finally {
                            synchronized(stateLock) {
                                if (activeEngine === engine) activeEngine = null
                            }
                            withContext(NonCancellable) {
                                runCatching { engine.closeAndJoin() }
                            }
                        }
                    }
                    _state.value = _state.value.copy(done = index + 1, results = results.toList())
                }

                if (results.isEmpty()) {
                    _state.value = BenchState(
                        error = if (UiStrings.isEnglish)
                            "No results. Try downloading the model again."
                        else "Tidak ada hasil. Coba unduh ulang modelnya."
                    )
                    return@launch
                }

                val best = results.minWithOrNull(
                    compareBy<BenchResult> { it.wer }.thenBy { it.ms }
                )?.modelId
                currentCoroutineContext().ensureActive()
                if (cancelled) throw CancellationException("cancelled")
                if (best != null) {
                    withContext(Dispatchers.IO) {
                        History.prefs.update { it.copy(autoModel = true, bestModelId = best) }
                    }
                }
                _state.value = _state.value.copy(
                    running = false,
                    current = "",
                    // Semua model terpasang sudah dicoba, termasuk yang gagal.
                    done = installed.size,
                    results = results.sortedWith(compareBy<BenchResult> { it.wer }.thenBy { it.ms })
                )
            } catch (e: CancellationException) {
                _state.value = BenchState()
                throw e
            } catch (t: Throwable) {
                _state.value = BenchState(
                    error = t.message ?: if (t is OutOfMemoryError) {
                        id.notula.app.core.UiText.modelTooBig
                    } else if (UiStrings.isEnglish) "Detection failed" else "Deteksi gagal"
                )
            } finally {
                // Lepas token dulu sebelum active=false (hindari false-busy).
                SessionGuard.exitLocal()
                active.set(false)
                synchronized(stateLock) { job = null }
            }
        }
    }

    fun clear() {
        if (!active.get()) _state.value = BenchState()
    }

    fun wordErrorRate(reference: String, hypothesis: String): Float {
        val ref = tokens(reference)
        val hyp = tokens(hypothesis)
        if (ref.isEmpty()) return 0f
        val d = IntArray(hyp.size + 1) { it }
        for (i in 1..ref.size) {
            var prev = d[0]
            d[0] = i
            for (j in 1..hyp.size) {
                val tmp = d[j]
                d[j] = minOf(
                    d[j] + 1,
                    d[j - 1] + 1,
                    prev + if (ref[i - 1] == hyp[j - 1]) 0 else 1
                )
                prev = tmp
            }
        }
        // WER boleh > 1 (halusinasi panjang); memotongnya ke 1f menyetarakan
        // kesalahan moderat dengan keluaran yang sepenuhnya salah saat ranking.
        // Pemotongan hanya untuk tampilan akurasi (BenchResult.accuracy).
        return (d[hyp.size].toFloat() / ref.size).coerceAtLeast(0f)
    }

    private fun tokens(s: String): List<String> =
        s.lowercase(Locale.ROOT)
            .replace(NON_WORD, " ")
            .split(WHITESPACE)
            .filter { it.isNotBlank() }

    fun sample(context: Context): ShortArray {
        context.applicationContext.assets.open("bench_id.wav").use { return readWav(it) }
    }

    private fun readWav(input: InputStream): ShortArray {
        val bytes = input.readBytes()
        require(bytes.size >= 12) { "WAV tidak valid" }
        require(String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF") { "WAV tidak valid" }
        require(String(bytes, 8, 4, Charsets.US_ASCII) == "WAVE") { "WAV tidak valid" }

        var pos = 12L
        var dataOffset = -1
        var dataLength = 0
        var fmtOk = false
        while (pos + 8 <= bytes.size) {
            val p = pos.toInt()
            val id = String(bytes, p, 4, Charsets.US_ASCII)
            // Ukuran chunk unsigned 32-bit dalam Long: nilai negatif/overflow
            // tidak lagi membuat pos mundur (infinite loop) atau crash.
            val size = le32u(bytes, p + 4)
            val chunkStart = pos + 8
            require(chunkStart + size <= bytes.size) { "WAV tidak valid: chunk $id terpotong" }
            when (id) {
                "fmt " -> {
                    require(size >= 16) { "WAV tidak valid: fmt pendek" }
                    val audioFormat = le16(bytes, p + 8)
                    val channels = le16(bytes, p + 10)
                    val sampleRate = le32u(bytes, p + 12)
                    val bitsPerSample = le16(bytes, p + 22)
                    require(audioFormat == 1 && channels == 1 &&
                        sampleRate == 16000L && bitsPerSample == 16) {
                        "WAV harus PCM 16-bit mono 16 kHz"
                    }
                    fmtOk = true
                    if (dataOffset >= 0) break
                }
                "data" -> {
                    dataOffset = chunkStart.toInt()
                    dataLength = size.toInt()
                    if (fmtOk) break
                }
            }
            // Chunk RIFF selalu genap (padding 1 byte bila ganjil).
            pos = chunkStart + size + (size % 2)
        }
        require(fmtOk && dataOffset >= 0) { "WAV tidak valid" }
        val count = dataLength / 2
        val out = ShortArray(count)
        for (i in 0 until count) {
            val lo = bytes[dataOffset + i * 2].toInt() and 0xFF
            val hi = bytes[dataOffset + i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    private fun le16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun le32u(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)
}

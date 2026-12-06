package id.notula.app.stt

import android.content.Context
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.InputStream

private const val SAMPLE_SECONDS = 6.4f

data class BenchResult(
    val modelId: String,
    val title: String,
    val ms: Long,
    val wer: Float,
    val text: String
) {
    val accuracy: Int get() = ((1f - wer) * 100).toInt().coerceIn(0, 100)
    val realtime: Float get() = if (ms <= 0) 0f else (SAMPLE_SECONDS * 1000f) / ms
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(BenchState())
    val state: StateFlow<BenchState> = _state.asStateFlow()

    fun isRunning(): Boolean = _state.value.running

    fun run(context: Context) {
        if (id.notula.app.core.ModelPaths.isSafMode()) {
            _state.value = BenchState(error = "Benchmark tidak tersedia untuk folder pilihan (SAF).")
            return
        }
        if (_state.value.running) return
        val installed = LocalModels.ALL.filter { ModelManager.isInstalled(context, it.id) }
        if (installed.isEmpty()) {
            _state.value = BenchState(error = "Belum ada model lokal yang terunduh.")
            return
        }
        _state.value = BenchState(running = true, total = installed.size, current = "Menyiapkan…")

        scope.launch {
            var running = BenchState(running = true, total = installed.size)
            try {
                val pcm = sample(context)
                val results = ArrayList<BenchResult>()
                installed.forEachIndexed { index, model ->
                    _state.value = running.copy(
                        current = "${model.title} (${index + 1}/${installed.size})",
                        done = index,
                        results = results.toList()
                    )
                    val path = LocalModels.fileFor(context, model.id)?.absolutePath
                    if (path != null) {
                        val engine = WhisperLocalEngine(path, language = "id", label = model.title)
                        val started = System.currentTimeMillis()
                        val text = runCatching { engine.transcribe(pcm, 16000) }.getOrElse { "" }
                        val elapsed = System.currentTimeMillis() - started
                        engine.close()
                        if (text.isNotBlank()) {
                            results += BenchResult(
                                modelId = model.id,
                                title = model.title,
                                ms = elapsed,
                                wer = wordErrorRate(REFERENCE, text),
                                text = text
                            )
                        }
                    }
                    running = running.copy(done = index + 1, results = results.toList())
                    _state.value = running
                }

                if (results.isEmpty()) {
                    _state.value = BenchState(error = "Tidak ada hasil. Coba unduh ulang modelnya.")
                    return@launch
                }

                val best = results.minWithOrNull(
                    compareBy<BenchResult> { it.wer }.thenBy { it.ms }
                )?.modelId
                if (best != null) {
                    History.prefs.update { it.copy(autoModel = true, bestModelId = best) }
                }
                _state.value = running.copy(
                    running = false,
                    current = "",
                    done = results.size,
                    results = results.sortedWith(compareBy<BenchResult> { it.wer }.thenBy { it.ms })
                )
            } catch (t: Throwable) {
                _state.value = BenchState(error = t.message ?: "Deteksi gagal")
            }
        }
    }

    fun clear() {
        if (!_state.value.running) _state.value = BenchState()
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
        return (d[hyp.size].toFloat() / ref.size).coerceIn(0f, 1f)
    }

    private fun tokens(s: String): List<String> =
        s.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

    fun sample(context: Context): ShortArray {
        context.assets.open("bench_id.wav").use { return readWav(it) }
    }

    private fun readWav(input: InputStream): ShortArray {
        val bytes = input.readBytes()
        var pos = 12
        var dataOffset = -1
        var dataLength = 0
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = le32(bytes, pos + 4)
            if (id == "data") {
                dataOffset = pos + 8
                dataLength = minOf(size, bytes.size - dataOffset)
                break
            }
            pos += 8 + size + (size % 2)
        }
        require(dataOffset >= 0) { "WAV tidak valid" }
        val count = dataLength / 2
        val out = ShortArray(count)
        for (i in 0 until count) {
            val lo = bytes[dataOffset + i * 2].toInt() and 0xFF
            val hi = bytes[dataOffset + i * 2 + 1].toInt()
            out[i] = ((hi shl 8) or lo).toShort()
        }
        return out
    }

    private fun le32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)
}

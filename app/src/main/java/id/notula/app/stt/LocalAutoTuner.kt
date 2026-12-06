package id.notula.app.stt

import android.content.Context
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Setelah model terbaik diunduh, uji kecepatannya. Kalau terlalu lambat untuk
 * transkripsi langsung, turun ke model di bawahnya (lebih kecil/cepat) dan uji lagi.
 */
object LocalAutoTuner {

    /** Target: satu potongan (±6 detik) selesai di bawah 7 detik. */
    private const val TARGET_MS = 7_000L

    data class State(
        val running: Boolean = false,
        val message: String = "",
        val modelId: String? = null,
        val testedMs: Long = 0,
        val done: Boolean = false,
        val chosenId: String? = null,
        val chosenMs: Long = 0,
        val error: String? = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var cancelled = false

    /** Urutan kualitas: terbaik → paling ringan. */
    private val ORDER = listOf(
        "turbo-q5", "medium-q5", "small-q5", "base-q5", "tiny"
    )

    fun cancel() {
        cancelled = true
    }

    fun reset() {
        _state.value = State()
    }

    fun start(context: Context) {
        if (_state.value.running) return
        cancelled = false
        _state.value = State(running = true, message = "Menyiapkan pengujian model…")
        scope.launch { run(context) }
    }

    private suspend fun run(context: Context) {
        // Benchmark memakai path berkas langsung; lewati bila model ada di folder SAF.
        if (id.notula.app.core.ModelPaths.isSafMode()) return
        val prefs = History.prefs.prefs
        val preExisting = LocalModels.ALL.filter { ModelManager.isInstalled(context, it.id) }
            .map { it.id }
            .toSet()

        val startId = LocalModels.recommended(context).id
        val startIndex = ORDER.indexOf(startId).coerceAtLeast(0)
        val candidates = ORDER.drop(startIndex)

        val sample = LocalBench.sample(context)
        var chosenId: String? = null
        var chosenMs = Long.MAX_VALUE
        var chosenWasAuto = false

        try {
            for (id in candidates) {
                if (cancelled) break
                val model = LocalModels.byId(id) ?: continue

                if (!ModelManager.isInstalled(context, id)) {
                    _state.value = _state.value.copy(
                        message = "Mengunduh ${model.title} (${model.sizeMb} MB)…",
                        modelId = id
                    )
                    if (!ModelManager.downloadNow(context, id)) {
                        _state.value = _state.value.copy(
                            error = "Gagal mengunduh ${model.title}. Periksa koneksi."
                        )
                        continue
                    }
                }

                if (!MemoryGuard.canLoad(context, id)) {
                    _state.value = _state.value.copy(
                        message = "${model.title} tidak muat di RAM, dilewati."
                    )
                    if (id !in preExisting) ModelManager.delete(context, id)
                    continue
                }
                _state.value = _state.value.copy(
                    message = "Menguji kecepatan ${model.title}…",
                    modelId = id
                )
                val ms = measure(context, id, sample)
                if (ms == null) {
                    _state.value = _state.value.copy(message = "${model.title} gagal diuji, dilewati.")
                    if (id !in preExisting) ModelManager.delete(context, id)
                    continue
                }

                // simpan kandidat tercepat; buang kandidat sebelumnya bila bukan milik pengguna
                if (chosenId != null && chosenWasAuto && chosenId != id) {
                    ModelManager.delete(context, chosenId)
                }
                chosenId = id
                chosenMs = ms
                chosenWasAuto = id !in preExisting

                _state.value = _state.value.copy(
                    message = "${model.title}: ${seconds(ms)} per potongan",
                    modelId = id,
                    testedMs = ms
                )

                if (ms <= TARGET_MS) break
                _state.value = _state.value.copy(
                    message = "${model.title} terlalu lambat (${seconds(ms)}) — beralih ke model lebih ringan…",
                    modelId = id
                )
            }

            val chosen = chosenId
            if (chosen == null) {
                _state.value = State(error = "Tidak ada model yang bisa dipakai. Coba unduh manual.")
                return
            }

            // rapikan: hanya sisakan model terpilih
            LocalModels.ALL.forEach { m ->
                if (m.id != chosen && m.id !in preExisting) {
                    ModelManager.delete(context, m.id)
                }
            }

            val chosenTitle = LocalModels.byId(chosen)?.title ?: chosen
            History.prefs.update {
                it.copy(
                    localModelId = chosen,
                    autoModel = true,
                    bestModelId = chosen,
                    autoTuneDone = true
                )
            }
            _state.value = State(
                running = false,
                done = true,
                chosenId = chosen,
                chosenMs = chosenMs,
                modelId = chosen,
                message = "Model lokal terpilih: $chosenTitle (${seconds(chosenMs)} per potongan)"
            )
        } catch (t: Throwable) {
            _state.value = State(error = t.message ?: "Pengujian model gagal")
        }
    }

    /** Ukur satu inferensi (setelah pemanasan) memakai sampel uji bawaan. */
    private suspend fun measure(context: Context, id: String, sample: ShortArray): Long? =
        withContext(Dispatchers.Default) {
            val path = LocalModels.fileFor(context, id)?.absolutePath ?: return@withContext null
            val engine = WhisperLocalEngine(path, language = "id", label = id)
            return@withContext try {
                engine.transcribe(sample, 16000) // pemanasan + muat model
                val t0 = System.currentTimeMillis()
                val text = engine.transcribe(sample, 16000)
                val elapsed = System.currentTimeMillis() - t0
                if (text.isBlank()) null else elapsed
            } catch (t: Throwable) {
                null
            } finally {
                engine.close()
            }
        }

    private fun seconds(ms: Long): String =
        String.format(Locale.US, "%.1f dtk", ms / 1000f)
}

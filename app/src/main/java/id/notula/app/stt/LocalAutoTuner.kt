package id.notula.app.stt

import id.notula.app.core.UiText
import android.content.Context
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.MemoryGuard
import id.notula.app.core.ModelPaths
import id.notula.app.core.SessionGuard
import id.notula.app.core.UiStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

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
    @Volatile private var job: Job? = null
    @Volatile private var restartCtx: android.content.Context? = null
    @Volatile private var activeEngine: SttEngine? = null
    private val lock = Any()

    /** Guard atomik check-then-act: hanya satu tuning yang boleh jalan. */
    private val active = AtomicBoolean(false)

    /**
     * Urutan kualitas: terbaik → paling ringan. Selaras dengan
     * MemoryGuard.ORDER (8 model) agar rekomendasi "turbo"/"small"/"base"
     * tidak melompat naik ke turbo-q5.
     */
    private val ORDER = listOf(
        "turbo-q5", "turbo", "medium-q5", "small-q5", "small", "base-q5", "base", "tiny"
    )

    fun cancel() {
        synchronized(lock) {
            cancelled = true
            restartCtx = null
            runCatching { activeEngine?.abort() }
            if (active.get()) ModelManager.cancel()
            job?.cancel()
            if (_state.value.running) {
                _state.value = _state.value.copy(
                    running = false,
                    message = UiText.cancelled,
                    error = null
                )
            }
        }
    }

    fun reset() {
        synchronized(lock) {
            if (active.get()) {
                cancelled = true
                runCatching { activeEngine?.abort() }
                ModelManager.cancel()
                job?.cancel()
            }
            restartCtx = null
            _state.value = State()
        }
    }

    fun start(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            if (active.get()) {
                // Tuning lama sudah dibatalkan/reset tapi native transcribe
                // masih selesai: antre satu restart setelah selesai.
                if (_state.value.running) return
                cancelled = true
                restartCtx = appCtx
                return
            }
            active.set(true)
            if (!SessionGuard.tryEnterLocal()) {
                active.set(false)
                _state.value = State(error = UiText.busyWaiting)
                return
            }
            // Benchmark membuka model via ModelPaths.openNativeModel() yang
            // mendukung staging SAF, jadi tidak perlu menolak mode SAF.
            cancelled = false
            _state.value = State(running = true, message = UiText.preparingModelTest)
            job = scope.launch { run(appCtx) }
        }
    }

    private suspend fun checkCancelled() {
        if (cancelled) throw CancellationException("LocalAutoTuner dibatalkan")
        currentCoroutineContext().ensureActive()
    }

    private suspend fun run(context: Context) {
        val downloadedByTuner = HashSet<String>()
        var succeeded = false
        try {
            val startId = LocalModels.recommended(context).id
            val startIndex = ORDER.indexOf(startId)
            val candidates = if (startIndex >= 0) ORDER.drop(startIndex) else ORDER

            val sample = LocalBench.sample(context)
            var chosenId: String? = null
            var chosenMs = Long.MAX_VALUE
            var chosenWasAuto = false
            // Bila varian -q5 sudah diukur lebih lambat dari target, varian
            // full (lebih besar & lebih lambat) tidak perlu diunduh/diuji.
            val slowIds = HashSet<String>()
            val fullToQ5 = mapOf(
                "turbo" to "turbo-q5", "small" to "small-q5", "base" to "base-q5"
            )

            for (id in candidates) {
                checkCancelled()
                val model = LocalModels.byId(id) ?: continue
                val slowSibling = fullToQ5[id]
                if (slowSibling != null && slowSibling in slowIds) continue

                // Model yang ditolak pengguna tidak diunduh ulang, dan RAM
                // dicek SEBELUM mengunduh ratusan MB yang tidak akan muat.
                if (History.prefs.prefs.rejectedModels.contains(id)) continue
                if (!MemoryGuard.canLoad(context, id)) {
                    _state.value = _state.value.copy(
                        message = UiText.modelDoesntFit(model.title),
                        modelId = id,
                        error = null
                    )
                    continue
                }

                if (!ModelManager.isInstalled(context, id)) {
                    _state.value = _state.value.copy(
                        message = UiText.downloadingModelNamed(model.title, model.sizeMb),
                        modelId = id,
                        error = null
                    )
                    if (!ModelManager.downloadNow(context, id, alreadyGuarded = true)) {
                        checkCancelled()
                        _state.value = _state.value.copy(
                            error = UiText.downloadNamedFailed(model.title)
                        )
                        continue
                    }
                    downloadedByTuner += id
                }
                checkCancelled()

                _state.value = _state.value.copy(
                    message = UiText.testingSpeed(model.title),
                    modelId = id,
                    error = null
                )
                val ms = measure(context, id, sample)
                checkCancelled()
                if (ms == null) {
                    _state.value = _state.value.copy(
                        message = UiText.modelTestFailedSkipped(model.title),
                        error = null
                    )
                    if (id in downloadedByTuner) {
                        ModelManager.delete(context, id, alreadyGuarded = true)
                        downloadedByTuner.remove(id)
                    }
                    continue
                }

                // Simpan kandidat TERCEPAT: kandidat baru yang lebih lambat
                // (mis. CPU throttling) tidak menimpa yang sudah lebih cepat.
                if (chosenId == null || ms < chosenMs) {
                    if (chosenId != null && chosenWasAuto && chosenId != id) {
                        ModelManager.delete(context, chosenId, alreadyGuarded = true)
                        downloadedByTuner.remove(chosenId)
                    }
                    chosenId = id
                    chosenMs = ms
                    chosenWasAuto = id in downloadedByTuner
                } else if (id in downloadedByTuner) {
                    // Kandidat baru lebih lambat (mis. throttling): hapus segera.
                    ModelManager.delete(context, id, alreadyGuarded = true)
                    downloadedByTuner.remove(id)
                }

                _state.value = _state.value.copy(
                    message = UiText.secondsPerChunk(model.title, seconds(ms)),
                    modelId = id,
                    testedMs = ms,
                    error = null
                )

                if (ms <= TARGET_MS) break
                slowIds += id
                _state.value = _state.value.copy(
                    message = UiText.modelTooSlow(model.title, seconds(ms)),
                    modelId = id,
                    error = null
                )
            }

            // Pembatalan tidak boleh menimpa prefs, menghapus model, atau
            // menandai selesai — berhenti bersih di sini.
            checkCancelled()

            val chosen = chosenId
            if (chosen == null) {
                _state.value = State(error = UiText.noUsableModel)
                return
            }

            // rapikan: hanya sisakan model terpilih dari unduhan tuner ini
            for (m in LocalModels.ALL) {
                if (m.id != chosen && m.id in downloadedByTuner) {
                    checkCancelled()
                    ModelManager.delete(context, m.id, alreadyGuarded = true)
                    downloadedByTuner.remove(m.id)
                }
            }
            // Pembatalan terlambat tidak boleh menandai auto-tune selesai.
            checkCancelled()
            succeeded = true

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
                message = UiText.localModelChosen(chosenTitle, seconds(chosenMs))
            )
        } catch (e: CancellationException) {
            _state.value = State()
            throw e
        } catch (t: Throwable) {
            _state.value = if (cancelled) State()
            else State(error = t.message ?: if (t is OutOfMemoryError) UiText.modelTooBig else UiText.modelTestFailed)
        } finally {
            if (!succeeded && downloadedByTuner.isNotEmpty()) {
                withContext(NonCancellable) {
                    downloadedByTuner.toList().forEach { id ->
                        runCatching { ModelManager.delete(context, id, alreadyGuarded = true) }
                    }
                }
            }
            // Lepas token SessionGuard DULU, baru active=false agar start()
            // baru tidak lolos active lalu gagal tryEnterLocal secara palsu.
            SessionGuard.exitLocal()
            val restart = synchronized(lock) {
                active.set(false)
                job = null
                val ctx = restartCtx
                restartCtx = null
                ctx
            }
            if (restart != null) start(restart)
        }
    }

    /** Ukur satu inferensi (setelah pemanasan) memakai sampel uji bawaan. */
    private suspend fun measure(context: Context, id: String, sample: ShortArray): Long? =
        withContext(Dispatchers.Default) {
            val handle = ModelPaths.openNativeModel(context, id)
                ?: return@withContext null
            val engine = try {
                WhisperLocalEngine(
                    handle.path, language = "id", label = id, keepAlive = handle
                )
            } catch (t: Throwable) {
                runCatching { handle.close() }
                throw t
            }
            synchronized(lock) {
                if (cancelled) {
                    runCatching { engine.close() }
                    throw CancellationException("LocalAutoTuner dibatalkan")
                }
                activeEngine = engine
            }
            try {
                engine.transcribe(sample, 16000) // pemanasan + muat model
                checkCancelled()
                val t0 = System.nanoTime()
                val text = engine.transcribe(sample, 16000)
                val elapsed = (System.nanoTime() - t0) / 1_000_000
                if (text.isBlank()) null else elapsed
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                if (t is OutOfMemoryError) {
                    runCatching {
                        History.prefs.update { it.copy(rejectedModels = it.rejectedModels + id) }
                    }
                }
                null
            } finally {
                synchronized(lock) {
                    if (activeEngine === engine) activeEngine = null
                }
                withContext(NonCancellable) { runCatching { engine.closeAndJoin() } }
            }
        }

    private fun seconds(ms: Long): String =
        if (UiStrings.isEnglish) String.format(Locale.US, "%.1f s", ms / 1000f)
        else String.format(Locale.US, "%.1f dtk", ms / 1000f)
}

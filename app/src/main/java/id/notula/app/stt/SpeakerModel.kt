package id.notula.app.stt

import android.content.Context
import id.notula.app.core.ModelHttpException
import id.notula.app.core.ModelPaths
import id.notula.app.core.SessionGuard
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import id.notula.app.core.downloadModelPart
import id.notula.app.service.DownloadService
import id.notula.app.core.replaceModelFile
import id.notula.app.util.Hash
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient

/**
 * Model speaker embedding (3D-Speaker CAM++ 16k) untuk mengenali suara siapa.
 * ±30 MB, diunduh sekali ke folder model Notula lalu dipakai offline.
 */
object SpeakerModel {

    const val REL = "speaker/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
    const val URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/" +
            "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
    internal const val SIZE = 29_596_979L
    internal const val SHA256 =
        "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"
    private const val EXPECTED_SIZE = SIZE
    private const val EXPECTED_SHA256 = SHA256

    data class Progress(
        val active: Boolean = false,
        val downloaded: Long = 0,
        val total: Long = 0,
        val done: Boolean = false,
        val error: String? = null
    ) {
        val fraction: Float
            get() = if (total <= 0) 0f else (downloaded.toFloat() / total).coerceIn(0f, 1f)
    }

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    @Volatile private var job: Job? = null
    /** Naik setiap download/cancel; run lama tidak boleh menimpa progres baru. */
    private val generation = AtomicInteger(0)
    private val activeCall = AtomicReference<Call?>(null)
    private val lock = Any()

    private val client = Http.client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun file(ctx: Context): File? =
        ModelPaths.findExact(ctx, REL, EXPECTED_SIZE)

    fun installed(ctx: Context): Boolean =
        if (ModelPaths.isSafMode()) {
            ModelPaths.safLength(ctx, REL, EXPECTED_SIZE) == EXPECTED_SIZE
        } else {
            file(ctx) != null
        }

    fun sizeMb(ctx: Context): Long =
        if (ModelPaths.isSafMode()) {
            ModelPaths.safLength(ctx, REL, EXPECTED_SIZE).coerceAtLeast(0L) / (1024 * 1024)
        } else {
            (file(ctx)?.length() ?: 0L) / (1024 * 1024)
        }

    /** Event sesaat saat permintaan ditolak karena unduhan lain aktif. */
    val busyEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    fun notifyBusy() {
        busyEvents.tryEmit(UiText.downloadBusy)
    }

    fun reportStartFailure() {
        synchronized(lock) {
            if (_progress.value.active) return
            _progress.value = Progress(
                active = false,
                error = UiText.downloadStartFailed
            )
        }
    }

    fun download(ctx: Context) {
        if (!DownloadService.startSpeaker(ctx)) {
            reportStartFailure()
        }
    }

    /** Dijalankan DownloadService (foreground dataSync) agar tahan latar. */
    suspend fun downloadNow(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        val appCtx = ctx.applicationContext
        val prev: Job?
        val gen: Int
        synchronized(lock) {
            prev = job
            if (prev?.isActive == true && _progress.value.active) return@withContext false
            if (SessionGuard.isBusy() && (prev == null || prev.isCompleted)) {
                _progress.value = Progress(
                    active = false, error = UiStrings.s366
                )
                return@withContext false
            }
            gen = generation.incrementAndGet()
            _progress.value = Progress(active = true, total = EXPECTED_SIZE)
        }
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        var childRef: Job? = null
        try {
            coroutineScope {
                val child = launch {
                    try {
                        if (prev != null && prev.isActive && prev !==
                            currentCoroutineContext()[Job]
                        ) {
                            runCatching { prev.join() }
                        }
                        if (gen != generation.get()) return@launch
                        if (!SessionGuard.tryEnterLocal()) {
                            emit(gen, Progress(active = false, error = UiStrings.s366))
                            return@launch
                        }
                        try {
                            done.set(run(appCtx, gen))
                        } finally {
                            SessionGuard.exitLocal()
                        }
                    } finally {
                        synchronized(lock) {
                            if (job === childRef) job = null
                        }
                    }
                }
                childRef = child
                synchronized(lock) { job = child }
                child.join()
            }
        } finally {
            synchronized(lock) {
                if (job === childRef) job = null
            }
        }
        done.get()
    }

    fun cancel() {
        synchronized(lock) {
            generation.incrementAndGet()
            runCatching { activeCall.get()?.cancel() }
            job?.cancel()
            if (_progress.value.active) {
                _progress.value = Progress()
            }
        }
    }

    private fun emit(gen: Int, progress: Progress) {
        synchronized(lock) {
            if (gen == generation.get()) _progress.value = progress
        }
    }

    private fun run(ctx: Context, gen: Int): Boolean {
        fun cancelled() = gen != generation.get()
        val target = ModelPaths.target(ctx, REL)
        val part = File(target.absolutePath + ".part")
        return try {
            val dir = target.parentFile ?: ctx.filesDir
            if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
                error(UiText.saveModelFailed)
            }
            // Sudah utuh? Verifikasi hash, bukan hanya ukuran. Di mode SAF
            // berkas lokal yang utuh tetap harus disalin ke folder pilihan.
            val localValid = target.isFile && target.length() == EXPECTED_SIZE &&
                ModelPaths.fileMatchesSha(target, EXPECTED_SHA256)
            if (localValid) {
                if (ModelPaths.isSafMode()) {
                    val safOk = ModelPaths.safValidDocument(
                        ctx, REL, EXPECTED_SIZE, EXPECTED_SHA256
                    ) != null
                    if (!safOk) {
                        if (cancelled()) throw CancellationException("cancelled")
                        if (!ModelPaths.copyToSaf(ctx, REL, target)) {
                            error(UiText.copyToFolderFailed)
                        }
                    }
                    // Staging lokal dipertahankan (sama seperti ModelManager)
                    // agar tidak menyalin ulang 30 MB dari SAF tiap sesi.
                }
                if (cancelled()) throw CancellationException("cancelled")
                emit(
                    gen,
                    Progress(
                        active = false,
                        downloaded = EXPECTED_SIZE, total = EXPECTED_SIZE,
                        done = true
                    )
                )
                return true
            }
            if (ModelPaths.isSafMode() &&
                ModelPaths.safValidDocument(ctx, REL, EXPECTED_SIZE, EXPECTED_SHA256) != null
            ) {
                if (cancelled()) throw CancellationException("cancelled")
                emit(
                    gen,
                    Progress(
                        active = false,
                        downloaded = EXPECTED_SIZE, total = EXPECTED_SIZE,
                        done = true
                    )
                )
                return true
            }
            // Cek ruang di volume tujuan nyata (staging target).
            val have = if (part.isFile) part.length().coerceAtMost(EXPECTED_SIZE) else 0L
            val need = EXPECTED_SIZE - have
            if (need > 0 && dir.usableSpace < need) {
                val mb = ((need + 1024L * 1024L - 1L) / (1024L * 1024L)).coerceAtLeast(1L)
                error(UiText.notEnoughStorageMb(mb))
            }
            emit(gen, Progress(active = true, downloaded = have, total = EXPECTED_SIZE))
            try {
                downloadModelPart(
                    client, URL, part, EXPECTED_SIZE,
                    isCancelled = { cancelled() },
                    activeCall = activeCall
                ) { downloadedInFile ->
                    emit(
                        gen,
                        Progress(
                            active = true,
                            downloaded = downloadedInFile, total = EXPECTED_SIZE
                        )
                    )
                }
            } catch (e: ModelHttpException) {
                error(UiText.httpDownloadFailed(e.code))
            }
            if (cancelled()) throw CancellationException("cancelled")
            val got = if (part.isFile) part.length() else 0L
            if (got != EXPECTED_SIZE) {
                if (got > EXPECTED_SIZE) runCatching { part.delete() }
                // got < expected: .part dipertahankan untuk resume. Ukuran
                // dibaca SEBELUM berkas apa pun dihapus.
                error(UiText.downloadIncomplete(got, EXPECTED_SIZE))
            }
            if (cancelled()) throw CancellationException("cancelled")
            val hash = Hash.sha256(part)
            if (hash == null) error(UiText.speakerDownloadFailed)
            if (!hash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                runCatching { part.delete() }
                error(UiText.speakerChecksumMismatch)
            }
            if (cancelled()) throw CancellationException("cancelled")
            if (!replaceModelFile(part, target)) error(UiText.saveModelFailed)
            ModelPaths.rememberVerified(target, EXPECTED_SHA256)
            if (ModelPaths.isSafMode()) {
                if (cancelled()) throw CancellationException("cancelled")
                if (!ModelPaths.copyToSaf(ctx, REL, target)) {
                    error(UiText.copyToFolderFailed)
                }
                // Pertahankan salinan staging internal untuk sesi berikutnya.
            }
            // Ukuran akhir dari konstanta resmi, bukan target.length()
            // setelah staging dihapus di mode SAF (dulu menghasilkan 0/0).
            emit(
                gen,
                Progress(
                    active = false,
                    downloaded = EXPECTED_SIZE, total = EXPECTED_SIZE,
                    done = true
                )
            )
            true
        } catch (t: CancellationException) {
            emit(gen, Progress())
            false
        } catch (t: Throwable) {
            if (cancelled()) {
                emit(gen, Progress())
            } else {
                emit(
                    gen,
                    Progress(
                        active = false, total = EXPECTED_SIZE,
                        error = t.message ?: UiText.speakerDownloadFailed
                    )
                )
            }
            false
        }
    }
}

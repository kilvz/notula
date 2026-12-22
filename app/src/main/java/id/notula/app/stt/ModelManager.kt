package id.notula.app.stt

import android.content.Context
import id.notula.app.core.History
import id.notula.app.core.LocalModels
import id.notula.app.core.ModelHttpException
import id.notula.app.core.ModelPaths
import id.notula.app.core.SessionGuard
import id.notula.app.core.UiStrings
import id.notula.app.core.UiText
import id.notula.app.core.downloadModelPart
import id.notula.app.core.replaceModelFile
import id.notula.app.service.DownloadService
import id.notula.app.util.Hash
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient

/** Unduh model Whisper (ggml) untuk pemakaian offline. */
object ModelManager {

    data class Progress(
        val active: Boolean = false,
        val modelId: String = "",
        val downloaded: Long = 0,
        val total: Long = 0,
        val done: Boolean = false,
        val error: String? = null,
        val manual: Boolean = false
    ) {
        val fraction: Float
            get() = if (total <= 0) 0f else (downloaded.toFloat() / total).coerceIn(0f, 1f)
    }

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    /** Serialisasi unduh/verifikasi/hapus agar tidak saling menimpa berkas. */
    private val lock = Mutex()
    /** Serialisasi baca/tulis _progress, termasuk terhadap cancel(). */
    private val progressLock = Any()
    /** Naik setiap cancel(); unduhan yang menangkap epoch lama wajib berhenti. */
    private val cancelEpoch = AtomicInteger(0)
    /** Epoch hapus per model agar unduhan yang sedang antre lock tidak menghidupkan ulang berkas. */
    private val deleteEpochs = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
    private fun deleteEpoch(id: String): AtomicInteger =
        deleteEpochs.getOrPut(id) { AtomicInteger(0) }
    private val activeCall = AtomicReference<Call?>(null)
    /** Hanya untuk penghapusan tertunda setelah unduhan aktif dibatalkan. */

    private val client = Http.client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * Terpasang = ukuran persis ukuran resmi (tidak ada toleransi 98%).
     * Hash penuh tidak dihitung di sini karena dipanggil dari komposisi UI;
     * verifikasi SHA-256 dilakukan di downloadNow()/verify()/openNative().
     */
    fun isInstalled(ctx: Context, id: String, ignoreCorrupt: Boolean = false): Boolean {
        val model = LocalModels.byId(id) ?: return false
        if (model.sha256.isBlank()) return false
        if (!ignoreCorrupt && History.prefs.prefs.corruptModels.contains(id)) return false
        if (ModelPaths.isSafMode()) {
            val len = ModelPaths.safLength(ctx, model.file, model.bytes)
            if (model.bytes > 0) {
                if (len > 0) return len == model.bytes
                // Provider SAF bisa melaporkan ukuran 0; andalkan hasil adopsi
                // terverifikasi yang dicek SHA-256 (sama seperti LocalModels).
                if (History.prefs.prefs.verifiedModels.contains(id)) {
                    return ModelPaths.safValidDocumentCached(
                        ctx, model.file, model.bytes, model.sha256
                    )
                }
                return false
            }
            return len > 5_000_000
        }
        val file = LocalModels.fileFor(ctx, id) ?: return false
        if (!file.isFile || !file.canRead()) return false
        return if (model.bytes > 0) file.length() == model.bytes
        else file.length() > 5_000_000
    }

    fun sizeOnDisk(ctx: Context, id: String): Long {
        val model = LocalModels.byId(id) ?: return 0L
        if (ModelPaths.isSafMode()) {
            return ModelPaths.safLength(ctx, model.file, model.bytes).coerceAtLeast(0L)
        }
        return LocalModels.fileFor(ctx, id)?.takeIf { it.isFile && it.canRead() }?.length() ?: 0L
    }

    /** Event sesaat saat permintaan unduhan ditolak karena unduhan lain aktif
     *  (jangan menimpa progres unduhan yang sedang berjalan). */
    /** Waktu monoton hingga auto-download harus menunggu unduhan manual. */
    @Volatile var manualStartGuardUntil = 0L

    val busyEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    fun notifyBusy() {
        busyEvents.tryEmit(UiText.downloadBusy)
    }

    /** Laporkan kegagalan start FGS unduhan agar UI tidak menunggu selamanya. */
    fun reportStartFailure(id: String? = null) {
        synchronized(progressLock) {
            if (_progress.value.active) return
            _progress.value = Progress(
                active = false, modelId = id.orEmpty(),
                error = UiText.downloadStartFailed
            )
        }
    }

    fun download(ctx: Context, id: String, manual: Boolean = false) {
        if (manual) manualStartGuardUntil = android.os.SystemClock.elapsedRealtime() + 5_000L
        if (!DownloadService.startWhisper(ctx, id, manual)) {
            synchronized(progressLock) {
                if (!_progress.value.active) {
                    _progress.value = Progress(
                        active = false, modelId = id, manual = manual,
                        error = UiText.downloadStartFailed
                    )
                }
            }
        }
    }

    private enum class Check { OK, BAD, IO_ERROR, MISSING }

    /** Periksa model terpasang: ukuran persis + SHA-256. IO_ERROR != korup. */
    private fun checkInstalled(ctx: Context, model: LocalModels.Model): Check {
        if (model.sha256.isBlank()) return Check.BAD
        if (ModelPaths.isSafMode()) {
            val docs = ModelPaths.safDocuments(ctx, model.file)
            if (docs.isEmpty()) return Check.MISSING
            val sized = if (model.bytes > 0) docs.filter { doc ->
                val len = ModelPaths.documentSize(ctx, doc)
                len <= 0L || len == model.bytes
            } else docs
            if (sized.isEmpty()) return Check.BAD
            var ioError = false
            for (doc in sized) {
                val hash = ModelPaths.safSha256(ctx, doc)
                if (hash == null) {
                    ioError = true
                    continue
                }
                if (hash.equals(model.sha256, ignoreCase = true)) return Check.OK
            }
            return if (ioError) Check.IO_ERROR else Check.BAD
        }
        val file = LocalModels.fileFor(ctx, model.id) ?: return Check.MISSING
        if (!file.isFile || !file.canRead()) return Check.MISSING
        if (model.bytes > 0 && file.length() != model.bytes) return Check.BAD
        val hash = Hash.sha256(file) ?: return Check.IO_ERROR
        return if (hash.equals(model.sha256, ignoreCase = true)) Check.OK else Check.BAD
    }

    /** Unduh dan tunggu sampai selesai (dipakai auto-tuner). */
    suspend fun downloadNow(
        ctx: Context,
        id: String,
        manual: Boolean = false,
        alreadyGuarded: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        // Epoch ditangkap SEBELUM menunggu lock: cancel() yang datang saat
        // unduhan ini antre tidak boleh tertimpa reset di dalam lock.
        val epoch = cancelEpoch.get()
        val delEpoch = deleteEpoch(id).get()
        if (!alreadyGuarded && !SessionGuard.tryEnterLocal()) {
            synchronized(progressLock) {
                if (!_progress.value.active) {
                    _progress.value = Progress(
                        active = false, modelId = id, manual = manual,
                        error = UiStrings.s366
                    )
                }
            }
            return@withContext false
        }
        try {
            lock.withLock { downloadLocked(ctx, id, manual, epoch, delEpoch) }
        } finally {
            if (!alreadyGuarded) SessionGuard.exitLocal()
        }
    }

    private suspend fun downloadLocked(
        ctx: Context,
        id: String,
        manual: Boolean,
        epoch: Int,
        delEpoch: Int
    ): Boolean {
        fun cancelled() = cancelEpoch.get() != epoch ||
            deleteEpoch(id).get() != delEpoch
        val model = LocalModels.byId(id) ?: return false
        synchronized(progressLock) {
            if (cancelled()) {
                _progress.value = Progress(active = false, modelId = id, error = UiText.cancelled)
                return false
            }
            if (model.sha256.isBlank()) {
                _progress.value = Progress(active = false, modelId = id, error = UiText.downloadFailed)
                return false
            }
        }
        val target = LocalModels.fileFor(ctx, id) ?: return false
        target.parentFile?.mkdirs()
        val part = File(target.absolutePath + ".part")
        val total = if (model.bytes > 0) model.bytes else model.sizeMb.toLong() * 1024 * 1024
        synchronized(progressLock) {
            if (cancelled()) {
                _progress.value = Progress(active = false, modelId = id, error = UiText.cancelled)
                return false
            }
            _progress.value = Progress(active = true, modelId = id, total = total, manual = manual)
        }
        fun finishSuccess() {
            synchronized(progressLock) {
                if (cancelled()) throw CancellationException("cancelled")
                _progress.value = Progress(
                    active = false, modelId = id,
                    downloaded = total, total = total,
                    done = true, manual = manual
                )
            }
        }
        return try {
            var corrupt = History.prefs.prefs.corruptModels.contains(id)
            if (!corrupt && isInstalled(ctx, id)) {
                // Sudah ada dengan ukuran persis: tetap verifikasi SHA-256
                // sebelum dinyatakan selesai (berkas SAF/publik bisa diubah
                // aplikasi lain). Hash cocok = selesai; tidak cocok = unduh
                // ulang; error I/O = berhenti tanpa menandai korup.
                when (checkInstalled(ctx, model)) {
                    Check.OK -> {
                        finishSuccess()
                        History.prefs.update {
                            it.copy(
                                verifiedModels = it.verifiedModels + id,
                                corruptModels = it.corruptModels - id
                            )
                        }
                        return true
                    }
                    Check.IO_ERROR -> error(UiText.downloadFailed)
                    Check.BAD -> {
                        corrupt = true
                        History.prefs.update {
                            it.copy(
                                corruptModels = it.corruptModels + id,
                                verifiedModels = it.verifiedModels - id
                            )
                        }
                    }
                    Check.MISSING -> Unit // lanjut unduh di bawah
                }
            }
            if (corrupt) {
                // Bersihkan hanya berkas yang benar-benar rusak; staging lokal
                // yang sudah cocok ukuran+SHA-256 dipertahankan agar retry
                // setelah gagal copyToSaf tidak mengunduh ulang ratusan MB.
                if (ModelPaths.isSafMode()) {
                    when (checkInstalled(ctx, model)) {
                        Check.OK, Check.MISSING -> Unit
                        // Error I/O sementara bukan bukti korup: jangan hapus SAF.
                        Check.IO_ERROR -> error(UiText.downloadFailed)
                        Check.BAD -> {
                            if (!ModelPaths.deleteSaf(ctx, model.file)) {
                                error(UiText.copyToFolderFailed)
                            }
                        }
                    }
                }
                val localOk = target.isFile && target.length() == model.bytes &&
                    ModelPaths.fileMatchesSha(target, model.sha256)
                if (!localOk) {
                    if (target.exists() && !runCatching { target.delete() }.getOrDefault(false)) {
                        error(UiText.saveModelFailed)
                    }
                }
                runCatching { part.delete() }
            }
            if (cancelled()) throw CancellationException("cancelled")
            if (ModelPaths.isSafMode() && target.isFile && target.length() == model.bytes &&
                model.sha256.isNotBlank() && ModelPaths.fileMatchesSha(target, model.sha256)
            ) {
                // Salinan staging lokal sudah terverifikasi: jangan unduh ulang
                // hanya karena salin ke SAF sebelumnya gagal.
                if (cancelled()) throw CancellationException("cancelled")
                if (ModelPaths.copyToSaf(ctx, model.file, target)) {
                    finishSuccess()
                    History.prefs.update {
                        it.copy(
                            verifiedModels = it.verifiedModels + id,
                            corruptModels = it.corruptModels - id
                        )
                    }
                    return true
                }
                error(UiText.copyToFolderFailed)
            }
            if (cancelled()) throw CancellationException("cancelled")
            // Cek ruang di volume tujuan nyata: saat SAF, unduhan men-staging
            // di target internal/kartu SD dulu, jadi volume target yang
            // relevan di semua mode.
            val have = if (part.isFile) part.length().coerceAtMost(total) else 0L
            val need = total - have
            val spaceBase = target.parentFile ?: ctx.filesDir
            val free = spaceBase.usableSpace
            if (need > 0 && spaceBase.exists() && free < need) {
                val mb = ((need + 1024L * 1024L - 1L) / (1024L * 1024L)).coerceAtLeast(1L)
                error(UiText.notEnoughStorageMb(mb))
            }
            try {
                downloadModelPart(
                    client, LocalModels.BASE_URL + model.file, part, model.bytes,
                    isCancelled = { cancelled() },
                    activeCall = activeCall
                ) { downloadedInFile ->
                    synchronized(progressLock) {
                        if (!cancelled()) _progress.value = _progress.value.copy(
                            active = true, modelId = id, error = null,
                            downloaded = downloadedInFile,
                            total = total
                        )
                    }
                }
            } catch (e: ModelHttpException) {
                error(UiText.httpDownloadFailed(e.code))
            }
            if (cancelled()) throw CancellationException("cancelled")
            val got = if (part.isFile) part.length() else 0L
            if (model.bytes > 0 && got != model.bytes) {
                if (got > model.bytes) runCatching { part.delete() }
                // got < bytes: .part dipertahankan untuk resume.
                error(UiText.modelFileIncomplete)
            }
            if (!LocalModels.isComplete(part, id)) error(UiText.modelFileIncomplete)
            if (cancelled()) throw CancellationException("cancelled")
            val hash = Hash.sha256(part)
            if (cancelled()) throw CancellationException("cancelled")
            if (model.sha256.isNotBlank()) {
                if (hash == null) error(UiText.downloadFailed)
                if (!hash.equals(model.sha256, ignoreCase = true)) {
                    runCatching { part.delete() }
                    // Hanya tandai korup bila berkas target memang ada; hasil
                    // unduhan baru yang gagal checksum tidak perlu memblokir
                    // penempatan manual model yang valid.
                    if (target.isFile) {
                        History.prefs.update {
                            it.copy(
                                corruptModels = it.corruptModels + id,
                                verifiedModels = it.verifiedModels - id
                            )
                        }
                    }
                    error(UiText.checksumMismatch)
                }
            }
            if (cancelled()) throw CancellationException("cancelled")
            if (!replaceModelFile(part, target)) error(UiText.saveModelFailed)
            if (model.sha256.isNotBlank()) ModelPaths.rememberVerified(target, model.sha256)
            if (ModelPaths.isSafMode()) {
                // Salin ke folder pilihan, tetapi PERTAHANKAN salinan staging
                // internal: engine native membaca path nyata dari staging
                // (lihat ModelPaths.stagedCopy), menghapusnya memaksa salin
                // ulang ratusan MB pada sesi berikutnya.
                if (cancelled()) throw CancellationException("cancelled")
                if (!ModelPaths.copyToSaf(ctx, model.file, target)) {
                    error(UiText.copyToFolderFailed)
                }
                if (cancelled()) throw CancellationException("cancelled")
            }
            finishSuccess()
            History.prefs.update {
                it.copy(
                    verifiedModels = it.verifiedModels + id,
                    corruptModels = it.corruptModels - id
                )
            }
            true
        } catch (t: CancellationException) {
            synchronized(progressLock) {
                _progress.value = Progress(
                    active = false, modelId = id, error = UiText.cancelled, manual = manual
                )
            }
            if (!currentCoroutineContext().isActive) throw t
            false
        } catch (t: Throwable) {
            synchronized(progressLock) {
                _progress.value = Progress(
                    active = false, modelId = id,
                    error = if (cancelled()) UiText.cancelled
                    else t.message ?: UiText.downloadFailed,
                    manual = manual
                )
            }
            false
        }
    }

    /**
     * true bila ada unduhan terputus yang bisa dilanjutkan.
     * Murni read-only: tidak menghapus berkas / mengubah prefs (dipanggil
     * dari komposisi Compose). Pembersihan model korup ada di downloadNow().
     */
    fun hasPartial(ctx: Context, id: String): Boolean {
        if (History.prefs.prefs.corruptModels.contains(id)) return false
        val target = LocalModels.fileFor(ctx, id) ?: return false
        val part = File(target.absolutePath + ".part")
        return part.isFile && part.length() > 0 && !isInstalled(ctx, id)
    }

    fun partialBytes(ctx: Context, id: String): Long {
        val target = LocalModels.fileFor(ctx, id) ?: return 0
        return File(target.absolutePath + ".part").takeIf { it.isFile }?.length() ?: 0L
    }

    /**
     * Hitung ulang SHA-256 model terpasang dan simpan hasilnya.
     * Error I/O (stream null / provider gagal) tidak menandai model korup;
     * hash resmi kosong tidak dianggap valid.
     */
    suspend fun verify(ctx: Context, id: String): Boolean =
        verify(ctx, id, alreadyGuarded = false)

    private suspend fun verify(
        ctx: Context,
        id: String,
        alreadyGuarded: Boolean
    ): Boolean = verifyInternal(ctx, id, alreadyGuarded) == Check.OK

    /** Seperti verify(), tetapi mengembalikan status rinci agar IO error Tidak
     *  dihitung sebagai berkas korup. */
    private suspend fun verifyInternal(
        ctx: Context,
        id: String,
        alreadyGuarded: Boolean
    ): Check = withContext(Dispatchers.IO) {
        val model = LocalModels.byId(id) ?: return@withContext Check.MISSING
        if (!alreadyGuarded && !SessionGuard.tryEnterLocal()) return@withContext Check.IO_ERROR
        try {
            lock.withLock {
                when (val check = checkInstalled(ctx, model)) {
                    Check.OK -> {
                        History.prefs.update {
                            it.copy(
                                verifiedModels = it.verifiedModels + id,
                                corruptModels = it.corruptModels - id
                            )
                        }
                        check
                    }
                    Check.BAD -> {
                        History.prefs.update {
                            it.copy(
                                corruptModels = it.corruptModels + id,
                                verifiedModels = it.verifiedModels - id
                            )
                        }
                        check
                    }
                    Check.MISSING -> {
                        History.prefs.update {
                            it.copy(verifiedModels = it.verifiedModels - id)
                        }
                        check
                    }
                    Check.IO_ERROR -> check
                }
            }
        } finally {
            if (!alreadyGuarded) SessionGuard.exitLocal()
        }
    }

    /** Periksa semua model Whisper yang terpasang. */
    suspend fun verifyInstalled(ctx: Context): String {
        if (!SessionGuard.tryEnterLocal()) return UiText.busyWaiting
        try {
            // Ikut sertakan model yang ditandai korup agar bisa dipulihkan bila
            // berkasnya sudah diperbaiki/diganti pengguna.
            val installed = LocalModels.ALL.filter {
                isInstalled(ctx, it.id, ignoreCorrupt = true)
            }
            if (installed.isEmpty()) return UiText.noModelsInstalled
            var ok = 0
            var bad = 0
            var ioErr = 0
            for (m in installed) {
                when (verifyInternal(ctx, m.id, alreadyGuarded = true)) {
                    Check.OK -> ok++
                    Check.IO_ERROR -> ioErr++
                    Check.BAD -> bad++
                    Check.MISSING -> Unit // hilang bersamaan; bukan korup
                }
            }
            return when {
                ok == 0 && bad == 0 && ioErr == 0 -> UiText.noModelsInstalled
                bad == 0 && ioErr == 0 -> UiText.modelsVerified(ok)
                ioErr > 0 -> UiText.modelsSomeIo(ok, bad, ioErr)
                else -> UiText.modelsSomeBad(ok, bad)
            }
        } finally {
            SessionGuard.exitLocal()
        }
    }

    fun cancel() {
        var callToCancel: Call? = null
        synchronized(progressLock) {
            cancelEpoch.incrementAndGet()
            // Jangan tampilkan error "Dibatalkan" palsu saat tidak ada unduhan.
            if (_progress.value.active) {
                _progress.value = _progress.value.copy(active = false, error = UiText.cancelled)
                callToCancel = activeCall.get()
            }
        }
        runCatching { callToCancel?.cancel() }
    }

    suspend fun delete(ctx: Context, id: String, alreadyGuarded: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            if (LocalModels.byId(id) == null) return@withContext false
            // Jangan hapus berkas model saat sesi memakainya (crash native).
            if (!alreadyGuarded && !SessionGuard.tryEnterLocal()) return@withContext false
            try {
                val appCtx = ctx.applicationContext
                // Naikkan epoch hapus model ini SEBELUM lock: unduhan yang
                // menunggu lock dengan epoch lama harus ikut batal, bukan
                // mengunduh ulang berkas yang baru saja dihapus.
                deleteEpoch(id).incrementAndGet()
                // Hanya batalkan unduhan bila yang aktif adalah model ini,
                // dicek+diubah atomik terhadap selesai/mulainya unduhan lain.
                var callToCancel: Call? = null
                synchronized(progressLock) {
                    val p = _progress.value
                    if (p.active && p.modelId == id) {
                        cancelEpoch.incrementAndGet()
                        _progress.value = p.copy(active = false, error = UiText.cancelled)
                        callToCancel = activeCall.get()
                    }
                }
                runCatching { callToCancel?.cancel() }
                lock.withLock { deleteLocked(appCtx, id) }
            } finally {
                if (!alreadyGuarded) SessionGuard.exitLocal()
            }
        }

    private fun deleteLocked(ctx: Context, id: String): Boolean {
        val model = LocalModels.byId(id) ?: return false
        val safOk = if (ModelPaths.isSafMode()) {
            ModelPaths.deleteSaf(ctx, model.file)
        } else true
        var localOk = true
        ModelPaths.candidates(ctx).forEach { root ->
            for (rel in listOf(model.file, model.file + ".part")) {
                val f = File(root, rel)
                if (f.exists()) {
                    val deleted = runCatching { f.delete() }.getOrDefault(false)
                    if (!deleted && f.exists()) localOk = false
                }
            }
        }
        val ok = safOk && localOk
        if (ok) ModelPaths.clearSafValidCache()
        // Status hanya dibersihkan bila semua berkas benar-benar terhapus;
        // bila gagal, berkas yatim tidak disembunyikan dari status UI.
        if (ok) {
            History.prefs.update {
                it.copy(
                    verifiedModels = it.verifiedModels - id,
                    corruptModels = it.corruptModels - id
                )
            }
            synchronized(progressLock) {
                if (_progress.value.modelId == id) _progress.value = Progress()
            }
        } else synchronized(progressLock) {
            if (_progress.value.modelId == id) {
                _progress.value = _progress.value.copy(
                    active = false, error = UiText.saveModelFailed
                )
            }
        }
        return ok
    }

    fun clearMessage() {
        synchronized(progressLock) {
            if (_progress.value.active) return
            _progress.value = _progress.value.copy(done = false, error = null)
        }
    }
}

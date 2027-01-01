package id.notula.app.stt

import id.notula.app.core.UiText
import android.content.Context
import id.notula.app.core.LocalModels
import id.notula.app.core.ModelPaths
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.withContext
import id.notula.app.core.History
import id.notula.app.util.Hash
import id.notula.app.util.StorageSpace
import id.notula.app.service.DownloadService
import java.util.concurrent.TimeUnit
import id.notula.app.core.SessionGuard
import id.notula.app.core.UiStrings

/** Unduh model Whisper (ggml) untuk pemakaian offline. */
object ModelManager {

    data class Progress(
        val active: Boolean = false,
        val modelId: String = "",
        val downloaded: Long = 0,
        val total: Long = 0,
        val done: Boolean = false,
        val error: String? = null,
        val manual: Boolean = false,
        val cleaningUp: Boolean = false
    ) {
        val fraction: Float
            get() = if (total <= 0) 0f else (downloaded.toFloat() / total).coerceIn(0f, 1f)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    private var job: Job? = null
    private val lock = Mutex()
    private val activeCall = AtomicReference<Call?>(null)
    @Volatile private var cancelReason: String? = null
    @Volatile private var writerActive = false

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun isInstalled(ctx: Context, id: String): Boolean =
        LocalModels.isComplete(LocalModels.fileFor(ctx, id), id)

    fun sizeOnDisk(ctx: Context, id: String): Long =
        LocalModels.fileFor(ctx, id)?.takeIf { it.exists() }?.length() ?: 0L

    /** Unduh di latar (untuk tombol manual). */
    @Volatile private var cancelled = false

    fun download(ctx: Context, id: String) {
        DownloadService.startWhisper(ctx, id)
    }

    /** Unduh dan tunggu sampai selesai (dipakai auto-tuner). */
    suspend fun downloadNow(
        ctx: Context,
        id: String,
        manual: Boolean = false,
        isCancelled: () -> Boolean = { false }
    ): Boolean = lock.withLock {
        cancelled = false
        cancelReason = null
        if (isCancelled()) {
            _progress.value = Progress(active = false, modelId = id, error = cancelReason ?: UiText.cancelled)
            return false
        }
        val model = LocalModels.byId(id) ?: return false
        if (isInstalled(ctx, id) && verifyLocked(ctx, id)) return true
        if (SessionGuard.isBusy()) {
            _progress.value = Progress(active = false, modelId = id, error = UiStrings.s366)
            return false
        }
        val target = LocalModels.fileFor(ctx, id) ?: return false
        if (History.prefs.prefs.corruptModels.contains(id)) {
            target.delete()
            File(target.absolutePath + ".part").delete()
            History.prefs.update { it.copy(corruptModels = it.corruptModels - id) }
        }
        val part = File(target.absolutePath + ".part")
        val total = if (model.bytes > 0) model.bytes else model.sizeMb.toLong() * 1024 * 1024
        writerActive = true
        _progress.value = Progress(active = true, modelId = id, total = total, manual = manual)
        return try {
            fun checkCancelled() {
                if (cancelled || isCancelled()) error(cancelReason ?: UiText.cancelled)
            }
            var have = if (part.isFile) part.length() else 0L
            if (part.exists() && !part.isFile) {
                part.deleteRecursively()
                have = 0L
            }
            if (have > total) {
                part.delete()
                have = 0L
            }
            if (have == total && total > 0) {
                checkCancelled()
                val h = Hash.sha256(part)
                if (model.sha256.isNotBlank() && h?.equals(model.sha256, ignoreCase = true) == true) {
                    checkCancelled()
                    check(DownloadFiles.atomicFinalize(part, target)) { UiText.saveModelFailed }
                    History.prefs.update {
                        it.copy(verifiedModels = it.verifiedModels + id, corruptModels = it.corruptModels - id)
                    }
                    _progress.value = Progress(active = false, modelId = id, done = true, manual = manual)
                    return@withLock true
                }
                part.delete()
                have = 0L
            }
            val need = total - have
            if (need > 0) {
                val spaceBase = target.parentFile ?: ctx.filesDir
                val free = StorageSpace.ensureAllocatable(ctx, spaceBase, need)
                if (free < need) error(UiText.notEnoughStorageMb(need / 1024 / 1024))
            }
            checkCancelled()
            var finalizedInLoop = false
            var retriedWithoutRange = false
            while (true) {
                checkCancelled()
                have = if (part.isFile) part.length() else 0L
                if (have > total) {
                    part.delete()
                    have = 0L
                }
                if (have == total && total > 0) {
                    val h = Hash.sha256(part)
                    if (model.sha256.isNotBlank() && h?.equals(model.sha256, ignoreCase = true) == true) {
                        check(DownloadFiles.atomicFinalize(part, target)) { UiText.saveModelFailed }
                        finalizedInLoop = true
                        break
                    }
                    part.delete()
                    have = 0L
                }
                val builder = Request.Builder().url(LocalModels.BASE_URL + model.file)
                if (have > 0) builder.header("Range", "bytes=$have-")
                var retry = false
                val call = client.newCall(builder.build())
                activeCall.set(call)
                try {
                    checkCancelled()
                    call.execute().use { res ->
                        if (res.code == 416 && have > 0 && !retriedWithoutRange) {
                            retriedWithoutRange = true
                            part.delete()
                            retry = true
                        } else {
                            if (!res.isSuccessful) error(UiText.httpDownloadFailed(res.code))
                            val body = res.body
                            val append = have > 0 && res.code == 206
                            val start = if (append) have else 0L
                            if (append && !DownloadFiles.validContentRange(res.header("Content-Range"), have, total)) {
                                error(UiText.httpDownloadFailed(res.code))
                            }
                            val length = body.contentLength()
                            if (length >= 0 && start + length > total) error(UiText.modelFileIncomplete)
                            if (!append && part.exists()) part.delete()
                            java.io.FileOutputStream(part, append).use { out ->
                                body.byteStream().use { input ->
                                    val buf = ByteArray(256 * 1024)
                                    var read: Int
                                    var sum = 0L
                                    while (input.read(buf).also { read = it } > 0) {
                                        checkCancelled()
                                        sum += read
                                        if (start + sum > total) error(UiText.modelFileIncomplete)
                                        out.write(buf, 0, read)
                                        _progress.value = _progress.value.copy(
                                            downloaded = start + sum,
                                            total = total
                                        )
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    activeCall.compareAndSet(call, null)
                }
                if (retry) continue
                break
            }
            if (!finalizedInLoop) {
                checkCancelled()
                if (part.length() != total) error(UiText.modelFileIncomplete)
                val hash = Hash.sha256(part)
                val corrupt = model.sha256.isNotBlank() && hash?.equals(model.sha256, ignoreCase = true) != true
                if (corrupt) {
                    part.delete()
                    History.prefs.update {
                        it.copy(corruptModels = it.corruptModels + id, verifiedModels = it.verifiedModels - id)
                    }
                    error(UiText.checksumMismatch)
                }
                checkCancelled()
                check(DownloadFiles.atomicFinalize(part, target)) { UiText.saveModelFailed }
            }
            History.prefs.update {
                it.copy(verifiedModels = it.verifiedModels + id, corruptModels = it.corruptModels - id)
            }
            _progress.value = Progress(active = false, modelId = id, done = true, manual = manual)
            true
        } catch (t: Throwable) {
            val reason = if (cancelled || isCancelled()) cancelReason ?: UiText.cancelled
            else t.message ?: UiText.downloadFailed
            _progress.value = Progress(active = false, modelId = id, error = reason, cleaningUp = false)
            false
        } finally {
            activeCall.set(null)
            writerActive = false
            if (_progress.value.cleaningUp) {
                _progress.value = _progress.value.copy(cleaningUp = false)
            }
        }
    }

    /** Pure read-only query: true bila ada unduhan terputus yang bisa dilanjutkan. */
    fun hasPartial(ctx: Context, id: String): Boolean {
        val model = LocalModels.byId(id) ?: return false
        return ModelPaths.candidates(ctx).any { root ->
            val part = File(root, model.file + ".part")
            part.isFile && part.length() > 0
        } && !isInstalled(ctx, id)
    }

    fun partialBytes(ctx: Context, id: String): Long {
        val target = LocalModels.fileFor(ctx, id) ?: return 0
        return File(target.absolutePath + ".part").takeIf { it.exists() }?.length() ?: 0L
    }

    /** Hitung ulang SHA-256 model terpasang dan simpan hasilnya. */
    suspend fun verify(ctx: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        lock.withLock { verifyLocked(ctx, id) }
    }

    private fun verifyLocked(ctx: Context, id: String): Boolean {
        val model = LocalModels.byId(id) ?: return false
        val file = LocalModels.fileFor(ctx, id) ?: return false
        if (!file.exists()) return false
        val hash = Hash.sha256(file)
        val ok = hash != null && (model.sha256.isBlank() || hash.equals(model.sha256, ignoreCase = true))
        History.prefs.update {
            if (ok) it.copy(verifiedModels = it.verifiedModels + id, corruptModels = it.corruptModels - id)
            else it.copy(corruptModels = it.corruptModels + id, verifiedModels = it.verifiedModels - id)
        }
        return ok
    }

    /** Periksa semua model Whisper yang terpasang. */
    suspend fun verifyInstalled(ctx: Context): String {
        val installed = LocalModels.ALL.filter { isInstalled(ctx, it.id) }
        if (installed.isEmpty()) return UiText.noModelsInstalled
        var ok = 0
        var bad = 0
        for (m in installed) {
            if (verify(ctx, m.id)) ok++ else bad++
        }
        return if (bad == 0) UiText.modelsVerified(ok)
        else UiText.modelsSomeBad(ok, bad)
    }

    fun cancel(error: String = UiText.cancelled) {
        val wasActive = writerActive || _progress.value.active || _progress.value.cleaningUp
        if (!wasActive) return
        cancelled = true
        cancelReason = error
        activeCall.getAndSet(null)?.cancel()
        _progress.value = _progress.value.copy(
            active = false,
            error = error,
            cleaningUp = true
        )
        job?.cancel()
    }

    fun delete(ctx: Context, id: String) {
        if (SessionGuard.isBusy()) return
        if (_progress.value.active || _progress.value.cleaningUp) return
        val model = LocalModels.byId(id) ?: return
        ModelPaths.candidates(ctx).forEach { root ->
            try { File(root, model.file).delete() } catch (_: Throwable) {}
            try { File(root, model.file + ".part").delete() } catch (_: Throwable) {}
        }
        History.prefs.update {
            it.copy(verifiedModels = it.verifiedModels - id, corruptModels = it.corruptModels - id)
        }
    }

    fun clearMessage() {
        _progress.value = _progress.value.copy(done = false, error = null)
    }
}

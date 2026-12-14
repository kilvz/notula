package id.notula.app.stt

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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import kotlinx.coroutines.withContext
import id.notula.app.core.History
import id.notula.app.util.Hash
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
        val manual: Boolean = false
    ) {
        val fraction: Float
            get() = if (total <= 0) 0f else (downloaded.toFloat() / total).coerceIn(0f, 1f)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    private var job: Job? = null
    private val lock = Mutex()

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun isInstalled(ctx: Context, id: String): Boolean =
        LocalModels.isInstalled(ctx, id)

    fun sizeOnDisk(ctx: Context, id: String): Long {
        val model = LocalModels.byId(id) ?: return 0L
        if (ModelPaths.isSafMode()) {
            return ModelPaths.safLength(ctx, model.file).coerceAtLeast(0L)
        }
        return LocalModels.fileFor(ctx, id)?.takeIf { it.exists() }?.length() ?: 0L
    }

    /** Unduh di latar (untuk tombol manual). */
    @Volatile private var cancelled = false

    fun download(ctx: Context, id: String) {
        DownloadService.startWhisper(ctx, id)
    }

    /** Unduh dan tunggu sampai selesai (dipakai auto-tuner). */
    suspend fun downloadNow(ctx: Context, id: String, manual: Boolean = false): Boolean = lock.withLock {
        cancelled = false
        val model = LocalModels.byId(id) ?: return false
        if (isInstalled(ctx, id)) return true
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
        _progress.value = Progress(active = true, modelId = id, total = total, manual = manual)
        return try {
            val have = if (part.exists()) part.length() else 0L
            val need = total - have
            // Cek ruang di volume tujuan nyata: saat SAF, unduhan tetap
            // men-staging di internal dulu, jadi filesDir yang relevan;
            // selain itu periksa volume target (internal/kartu SD).
            val spaceBase = if (ModelPaths.isSafMode()) ctx.filesDir
                else (target.parentFile ?: ctx.filesDir)
            if (need > 0 && spaceBase.usableSpace < need) {
                error("Penyimpanan tidak cukup (butuh ${need / 1024 / 1024} MB).")
            }
            if (cancelled) error("Dibatalkan")
            val builder = Request.Builder().url(LocalModels.BASE_URL + model.file)
            if (have > 0) builder.header("Range", "bytes=$have-")
            client.newCall(builder.build()).execute().use { res ->
                if (!res.isSuccessful) error("Unduhan gagal (HTTP ${res.code})")
                val body = res.body ?: error("Respons kosong")
                val append = have > 0 && res.code == 206
                val start = if (append) have else 0L
                if (!append && part.exists()) part.delete()
                java.io.FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(256 * 1024)
                        var read: Int
                        var sum = 0L
                        while (input.read(buf).also { read = it } > 0) {
                            if (cancelled) error("Dibatalkan")
                            out.write(buf, 0, read)
                            sum += read
                            _progress.value = _progress.value.copy(
                                downloaded = start + sum,
                                total = if (res.body?.contentLength() ?: -1 > 0)
                                    start + (res.body?.contentLength() ?: 0L) else total
                            )
                        }
                    }
                }
            }
            if (!LocalModels.isComplete(part, id)) error("Berkas model tidak lengkap")
            val hash = Hash.sha256(part)
            val corrupt = model.sha256.isNotBlank() && hash?.equals(model.sha256, ignoreCase = true) != true
            if (corrupt) {
                part.delete()
                History.prefs.update {
                    it.copy(corruptModels = it.corruptModels + id, verifiedModels = it.verifiedModels - id)
                }
                error("Checksum tidak cocok — berkas rusak, unduh ulang.")
            }
            if (target.exists()) target.delete()
            part.renameTo(target)
            if (ModelPaths.isSafMode()) {
                // Unduhan selesai di staging internal; pindahkan ke folder pilihan.
                if (!ModelPaths.copyToSaf(ctx, model.file, target)) {
                    error("Gagal menyalin model ke folder pilihan. Periksa kembali izin foldernya.")
                }
                target.delete()
            }
            History.prefs.update {
                it.copy(verifiedModels = it.verifiedModels + id, corruptModels = it.corruptModels - id)
            }
            _progress.value = Progress(active = false, modelId = id, done = true, manual = manual)
            true
        } catch (t: Throwable) {
            _progress.value = Progress(active = false, modelId = id, error = t.message ?: "Unduhan gagal")
            false
        }
    }

    /** true bila ada unduhan terputus yang bisa dilanjutkan. */
    fun hasPartial(ctx: Context, id: String): Boolean {
        val target = LocalModels.fileFor(ctx, id) ?: return false
        if (History.prefs.prefs.corruptModels.contains(id)) {
            target.delete()
            File(target.absolutePath + ".part").delete()
            History.prefs.update { it.copy(corruptModels = it.corruptModels - id) }
        }
        val part = File(target.absolutePath + ".part")
        return part.exists() && part.length() > 0 && !isInstalled(ctx, id)
    }

    fun partialBytes(ctx: Context, id: String): Long {
        val target = LocalModels.fileFor(ctx, id) ?: return 0
        return File(target.absolutePath + ".part").takeIf { it.exists() }?.length() ?: 0L
    }

    /** Hitung ulang SHA-256 model terpasang dan simpan hasilnya. */
    suspend fun verify(ctx: Context, id: String): Boolean = withContext(Dispatchers.IO) {
        val model = LocalModels.byId(id) ?: return@withContext false
        if (ModelPaths.isSafMode()) {
            val doc = ModelPaths.safDocument(ctx, model.file) ?: return@withContext false
            val hash = runCatching {
                ctx.contentResolver.openInputStream(doc.uri)?.use { Hash.sha256(it) }
            }.getOrNull()
            val okSaf = hash != null &&
                (model.sha256.isBlank() || hash.equals(model.sha256, ignoreCase = true))
            History.prefs.update {
                if (okSaf) it.copy(verifiedModels = it.verifiedModels + id, corruptModels = it.corruptModels - id)
                else it.copy(corruptModels = it.corruptModels + id, verifiedModels = it.verifiedModels - id)
            }
            return@withContext okSaf
        }
        val file = LocalModels.fileFor(ctx, id) ?: return@withContext false
        if (!file.exists()) return@withContext false
        val hash = Hash.sha256(file)
        val ok = hash != null && (model.sha256.isBlank() || hash.equals(model.sha256, ignoreCase = true))
        History.prefs.update {
            if (ok) it.copy(verifiedModels = it.verifiedModels + id, corruptModels = it.corruptModels - id)
            else it.copy(corruptModels = it.corruptModels + id, verifiedModels = it.verifiedModels - id)
        }
        ok
    }

    /** Periksa semua model Whisper yang terpasang. */
    suspend fun verifyInstalled(ctx: Context): String {
        val installed = LocalModels.ALL.filter { isInstalled(ctx, it.id) }
        if (installed.isEmpty()) return "Belum ada model terpasang."
        var ok = 0
        var bad = 0
        for (m in installed) {
            if (verify(ctx, m.id)) ok++ else bad++
        }
        return if (bad == 0) "$ok model terverifikasi (SHA-256 cocok)."
        else "$ok model OK, $bad rusak. Unduh ulang model yang rusak."
    }

    fun cancel() {
        cancelled = true
        job?.cancel()
        _progress.value = _progress.value.copy(active = false, error = "Dibatalkan")
    }

    fun delete(ctx: Context, id: String) {
        // Jangan hapus berkas model saat sesi memakainya (crash native).
        if (SessionGuard.isBusy()) return
        val model = LocalModels.byId(id) ?: return
        if (ModelPaths.isSafMode()) {
            ModelPaths.deleteSaf(ctx, model.file)
        }
        ModelPaths.candidates(ctx).forEach { root ->
            runCatching { File(root, model.file).delete() }
            runCatching { File(root, model.file + ".part").delete() }
        }
        History.prefs.update {
            it.copy(verifiedModels = it.verifiedModels - id, corruptModels = it.corruptModels - id)
        }
    }

    fun clearMessage() {
        _progress.value = _progress.value.copy(done = false, error = null)
    }
}

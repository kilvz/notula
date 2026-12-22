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
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException

/**
 * Model pengurang derau (eksperimental) di atas sherpa-onnx:
 *  - GTCRN  : 0,5 MB, 16 kHz, cepat — untuk kebisingan latar (kipas, jalan, keramaian)
 *  - DPDFNet: 10 MB, 16 kHz, kualitas lebih tinggi
 *  - VoxLock: 74 MB, voice isolation — menyimpan suara pembicara utama & membuang suara lain
 * Semua model opsional; diunduh sekali ke folder model Notula lalu dipakai offline.
 */
object DenoiseModel {

    data class FileSpec(
        val rel: String,
        val url: String,
        val size: Long,
        val sha256: String
    )

    data class ArchiveEntry(
        /** Nama berkas di dalam arsip tar. */
        val sourceName: String,
        val rel: String,
        val size: Long,
        val sha256: String
    )

    data class ArchiveSpec(
        val url: String,
        val size: Long,
        val sha256: String,
        val entries: List<ArchiveEntry>
    )

    data class Spec(
        val id: String,
        val label: String,
        val sizeMb: Int,
        val files: List<FileSpec> = emptyList(),
        val archive: ArchiveSpec? = null
    ) {
        val totalBytes: Long
            get() = archive?.size ?: files.sumOf { it.size }
    }

    val GTCRN = Spec(
        id = "gtcrn", label = "GTCRN", sizeMb = 1, files = listOf(
            FileSpec(
                rel = "enhance/gtcrn_simple.onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx",
                size = 535_638L,
                sha256 = "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534"
            )
        )
    )

    val DPDFNET = Spec(
        id = "dpdfnet", label = "DPDFNet", sizeMb = 10, files = listOf(
            FileSpec(
                rel = "enhance/dpdfnet2.onnx",
                url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/dpdfnet2.onnx",
                size = 10_249_356L,
                sha256 = "ce35d6025fc71df0ef10d1540e1b7916837bbfe5f6896deb744508d2cad487a9"
            )
        )
    )

    val VOXLOCK = Spec(
        id = "voxlock", label = "VoxLock", sizeMb = 74, archive = ArchiveSpec(
            url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/sherpa-onnx-voxlock-int8.tar.bz2",
            size = 72_508_647L,
            sha256 = "bcb947f9e8676d3e963f6048b0088505c84f0843bfdc88cb26dde3264d81570b",
            entries = listOf(
                ArchiveEntry(
                    sourceName = "sherpa-onnx-voxlock-int8/enroll.onnx",
                    rel = "enhance/voxlock_enroll.onnx",
                    size = 12_476_014L,
                    sha256 = "5d06048c156bb8cd422d29848e6d38fb26a7b39f6f7fd92eccf2a6ed1ce003c6"
                ),
                ArchiveEntry(
                    sourceName = "sherpa-onnx-voxlock-int8/chunk_int8.onnx",
                    rel = "enhance/voxlock_chunk_int8.onnx",
                    size = 66_608_910L,
                    sha256 = "df61a9d0062b0adbcf1182302b1eb8b815f15ac47ea4923e8e164c1aff64121d"
                )
            )
        )
    )

    val ALL = listOf(GTCRN, DPDFNET, VOXLOCK)

    fun spec(id: String?): Spec {
        val key = id?.trim()?.lowercase(java.util.Locale.ROOT)
        if (key.isNullOrEmpty()) return GTCRN
        return ALL.firstOrNull { it.id == key }
            ?: throw IllegalArgumentException("Model denoise tidak dikenal: $id")
    }

    /** Semua berkas akhir (rel) yang dibutuhkan sebuah model. */
    fun rels(sp: Spec): List<String> =
        sp.archive?.entries?.map { it.rel } ?: sp.files.map { it.rel }

    data class Progress(
        val active: Boolean = false,
        val modelId: String = "",
        val downloaded: Long = 0,
        val total: Long = 0,
        val done: Boolean = false,
        val extracting: Boolean = false,
        val error: String? = null
    ) {
        val fraction: Float
            get() = if (total <= 0) 0f else (downloaded.toFloat() / total).coerceIn(0f, 1f)
    }

    /** Model yang siap dibaca mesin native; tutup setelah selesai. */
    class Opened(val paths: List<String>, private val handles: List<Closeable>) : Closeable {
        override fun close() {
            handles.forEach { runCatching { it.close() } }
        }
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
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    fun file(ctx: Context, rel: String, expected: Long): File? =
        ModelPaths.findExact(ctx, rel, expected)

    private fun expectedSize(sp: Spec, rel: String): Long? {
        sp.files.firstOrNull { it.rel == rel }?.let { return it.size }
        sp.archive?.entries?.firstOrNull { it.rel == rel }?.let { return it.size }
        return null
    }

    private fun expectedSha(sp: Spec, rel: String): String? {
        sp.files.firstOrNull { it.rel == rel }?.let { return it.sha256 }
        sp.archive?.entries?.firstOrNull { it.rel == rel }?.let { return it.sha256 }
        return null
    }

    fun installed(ctx: Context, modelId: String? = null): Boolean {
        val sp = spec(modelId)
        return rels(sp).all { rel ->
            val size = expectedSize(sp, rel) ?: return@all false
            if (ModelPaths.isSafMode()) {
                ModelPaths.safLength(ctx, rel, size) == size
            } else {
                file(ctx, rel, size) != null
            }
        }
    }

    /** Buka semua berkas model untuk mesin native. Pemanggil wajib menutupnya. */
    fun open(ctx: Context, modelId: String? = null): Opened? {
        val sp = spec(modelId)
        if (!installed(ctx, sp.id)) return null
        val handles = ArrayList<Closeable>()
        val paths = ArrayList<String>()
        for (rel in rels(sp)) {
            val h = runCatching {
                ModelPaths.openNative(
                    ctx, rel,
                    expectedSha256 = expectedSha(sp, rel),
                    expectedSize = expectedSize(sp, rel) ?: -1L
                )
            }.getOrNull()
            if (h == null) {
                handles.forEach { runCatching { it.close() } }
                return null
            }
            handles += h
            paths += h.path
        }
        return Opened(paths, handles)
    }


    /** Event sesaat saat permintaan ditolak karena unduhan lain aktif. */
    val busyEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    fun notifyBusy() {
        busyEvents.tryEmit(UiText.downloadBusy)
    }

    fun reportStartFailure(modelId: String? = null) {
        val sp = runCatching { spec(modelId) }.getOrNull()
        synchronized(lock) {
            if (_progress.value.active) return
            _progress.value = Progress(
                active = false,
                modelId = sp?.id.orEmpty(),
                total = sp?.totalBytes ?: 0L,
                error = UiText.downloadStartFailed
            )
        }
    }

    fun download(ctx: Context, modelId: String? = null) {
        val sp = spec(modelId)
        if (!DownloadService.startDenoise(ctx, sp.id)) {
            reportStartFailure(sp.id)
        }
    }

    /** Dijalankan DownloadService (foreground dataSync) agar tahan latar. */
    suspend fun downloadNow(ctx: Context, modelId: String? = null): Boolean =
        withContext(Dispatchers.IO) {
            val sp = try {
                spec(modelId)
            } catch (t: Throwable) {
                synchronized(lock) {
                    if (!_progress.value.active) {
                        _progress.value = Progress(
                            active = false, modelId = modelId.orEmpty(),
                            error = UiText.denoiseModelUnknown(modelId.orEmpty())
                        )
                    }
                }
                return@withContext false
            }
            val appCtx = ctx.applicationContext
            val prev: Job?
            val gen: Int
            synchronized(lock) {
                prev = job
                if (prev?.isActive == true && _progress.value.active) return@withContext false
                if (SessionGuard.isBusy() && (prev == null || prev.isCompleted)) {
                    _progress.value = Progress(
                        active = false, modelId = sp.id,
                        total = sp.totalBytes, error = UiStrings.s366
                    )
                    return@withContext false
                }
                gen = generation.incrementAndGet()
                _progress.value = Progress(
                    active = true, modelId = sp.id, total = sp.totalBytes
                )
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
                                done.set(run(appCtx, sp, gen))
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
            // job TIDAK dikosongkan di sini: referensinya dipakai download()
            // berikutnya untuk menunggu run lama benar-benar berhenti.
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

    private fun checkCancelled(gen: Int) {
        if (gen != generation.get()) throw CancellationException("cancelled")
    }

    /** Cek ruang di volume folder tujuan nyata sebelum mengunduh/mengekstrak. */
    private fun requireSpace(dir: File, need: Long) {
        if (need <= 0) return
        if (!dir.exists() && !dir.mkdirs() && !dir.exists()) {
            error(UiText.saveModelFailed)
        }
        val free = dir.usableSpace
        if (free < need) {
            val mb = ((need + 1024L * 1024L - 1L) / (1024L * 1024L)).coerceAtLeast(1L)
            error(UiText.notEnoughStorageMb(mb))
        }
    }

    /** true bila berkas di SAF sudah ukuran persis + SHA-256 cocok. */
    private fun safValid(ctx: Context, rel: String, size: Long, sha256: String): Boolean =
        ModelPaths.safValidDocument(ctx, rel, size, sha256) != null

    private fun run(ctx: Context, sp: Spec, gen: Int): Boolean {
        val total = sp.totalBytes
        return try {
            emit(gen, Progress(active = true, modelId = sp.id, downloaded = 0, total = total))
            val archive = sp.archive
            if (archive != null) {
                runArchive(ctx, sp, archive, gen)
            } else {
                runFiles(ctx, sp, gen)
            }
            checkCancelled(gen)
            emit(
                gen,
                Progress(
                    active = false, modelId = sp.id,
                    downloaded = total, total = total, done = true
                )
            )
            true
        } catch (t: CancellationException) {
            emit(gen, Progress())
            false
        } catch (t: Throwable) {
            if (gen != generation.get()) {
                emit(gen, Progress())
            } else {
                emit(
                    gen,
                    Progress(
                        active = false, modelId = sp.id, total = total,
                        error = t.message ?: UiText.downloadFailed
                    )
                )
            }
            false
        }
    }

    private fun runArchive(ctx: Context, sp: Spec, archive: ArchiveSpec, gen: Int) {
        val total = sp.totalBytes
        // Sudah terpasang utuh (SAF atau lokal, termasuk salin ke SAF)? Jangan unduh lagi.
        if (ModelPaths.isSafMode() &&
            archive.entries.all { safValid(ctx, it.rel, it.size, it.sha256) }
        ) {
            checkCancelled(gen)
            return
        }
        var allLocalReady = true
        for (e in archive.entries) {
            val target = ModelPaths.target(ctx, e.rel)
            if (target.isFile && target.length() == e.size &&
                ModelPaths.fileMatchesSha(target, e.sha256)
            ) {
                if (ModelPaths.isSafMode() && !safValid(ctx, e.rel, e.size, e.sha256)) {
                    checkCancelled(gen)
                    if (!ModelPaths.copyToSaf(ctx, e.rel, target)) {
                        error(UiText.copyToFolderFailed)
                    }
                    // Staging lokal dipertahankan agar sesi berikutnya tidak
                    // menyalin ulang arsip puluhan MB dari SAF.
                }
            } else {
                allLocalReady = false
                break
            }
        }
        if (allLocalReady) {
            checkCancelled(gen)
            return
        }
        val part = File(ModelPaths.target(ctx, "enhance/.${sp.id}.tar.bz2.part").absolutePath)
        part.parentFile?.mkdirs()
        if (part.isFile && part.length() == archive.size) {
            // Arsip sudah lengkap (mis. unduhan dibatalkan saat mengekstrak):
            // langsung verifikasi & ekstrak.
            checkCancelled(gen)
            val hash0 = Hash.sha256(part)
            if (hash0 != null && hash0.equals(archive.sha256, ignoreCase = true)) {
                checkCancelled(gen)
                requireSpace(
                    part.parentFile ?: ctx.filesDir,
                    archive.entries.sumOf { it.size }
                )
                emit(
                    gen,
                    Progress(
                        active = true, modelId = sp.id,
                        downloaded = total, total = total, extracting = true
                    )
                )
                extractArchive(ctx, part, archive, gen)
                runCatching { part.delete() }
                return
            }
            runCatching { part.delete() }
        }
        // Ruang puncak: sisa unduhan arsip + hasil ekstraksi di volume sama.
        val have = if (part.isFile) part.length().coerceAtMost(archive.size) else 0L
        requireSpace(
            part.parentFile ?: ctx.filesDir,
            (archive.size - have) + archive.entries.sumOf { it.size }
        )
        try {
            downloadModelPart(
                client, archive.url, part, archive.size,
                isCancelled = { gen != generation.get() },
                activeCall = activeCall
            ) { downloadedInFile ->
                emit(
                    gen,
                    Progress(
                        active = true, modelId = sp.id,
                        downloaded = downloadedInFile, total = total
                    )
                )
            }
        } catch (e: ModelHttpException) {
            error(UiText.httpDownloadFailed(e.code))
        }
        checkCancelled(gen)
        val got = if (part.isFile) part.length() else 0L
        if (got != archive.size) {
            if (got > archive.size) runCatching { part.delete() }
            // got < size: .part dipertahankan untuk resume. Ukuran dibaca
            // SEBELUM berkas apa pun dihapus (dulu selalu melaporkan 0).
            error(UiText.downloadIncomplete(got, archive.size))
        }
        val hash = Hash.sha256(part)
        if (hash == null) error(UiText.downloadFailed)
        if (!hash.equals(archive.sha256, ignoreCase = true)) {
            runCatching { part.delete() }
            error(UiText.checksumMismatch)
        }
        checkCancelled(gen)
        emit(
            gen,
            Progress(
                active = true, modelId = sp.id,
                downloaded = total, total = total, extracting = true
            )
        )
        extractArchive(ctx, part, archive, gen)
        runCatching { part.delete() }
    }

    private fun runFiles(ctx: Context, sp: Spec, gen: Int) {
        val total = sp.totalBytes
        var doneBytes = 0L
        for (f in sp.files) {
            checkCancelled(gen)
            val target = ModelPaths.target(ctx, f.rel)
            target.parentFile?.mkdirs()
            // Berkas lokal utuh (ukuran persis + hash) tidak diunduh ulang —
            // tetapi di mode SAF tetap wajib disalin ke folder pilihan bila
            // belum ada di sana (dulu langsung dilewati sehingga model
            // dianggap selesai padahal belum terpasang di SAF).
            if (target.isFile && target.length() == f.size &&
                ModelPaths.fileMatchesSha(target, f.sha256)
            ) {
                if (ModelPaths.isSafMode() && !safValid(ctx, f.rel, f.size, f.sha256)) {
                    checkCancelled(gen)
                    if (!ModelPaths.copyToSaf(ctx, f.rel, target)) {
                        error(UiText.copyToFolderFailed)
                    }
                    // Pertahankan salinan staging internal (hindari salin ulang).
                }
                doneBytes += f.size
                emit(
                    gen,
                    Progress(
                        active = true, modelId = sp.id,
                        downloaded = doneBytes, total = total
                    )
                )
                continue
            }
            if (ModelPaths.isSafMode() && safValid(ctx, f.rel, f.size, f.sha256)) {
                doneBytes += f.size
                emit(
                    gen,
                    Progress(
                        active = true, modelId = sp.id,
                        downloaded = doneBytes, total = total
                    )
                )
                continue
            }
            val part = File(target.absolutePath + ".part")
            val have = if (part.isFile) part.length().coerceAtMost(f.size) else 0L
            requireSpace(target.parentFile ?: ctx.filesDir, f.size - have)
            val base = doneBytes
            try {
                downloadModelPart(
                    client, f.url, part, f.size,
                    isCancelled = { gen != generation.get() },
                    activeCall = activeCall
                ) { downloadedInFile ->
                    emit(
                        gen,
                        Progress(
                            active = true, modelId = sp.id,
                            downloaded = base + downloadedInFile, total = total
                        )
                    )
                }
            } catch (e: ModelHttpException) {
                error(UiText.httpDownloadFailed(e.code))
            }
            checkCancelled(gen)
            val got = if (part.isFile) part.length() else 0L
            if (got != f.size) {
                if (got > f.size) runCatching { part.delete() }
                error(UiText.downloadIncomplete(got, f.size))
            }
            val hash = Hash.sha256(part)
            if (hash == null) error(UiText.downloadFailed)
            if (!hash.equals(f.sha256, ignoreCase = true)) {
                runCatching { part.delete() }
                error(UiText.checksumMismatch)
            }
            checkCancelled(gen)
            installFile(ctx, f.rel, part, f.sha256)
            doneBytes += f.size
        }
    }

    /**
     * Pindahkan berkas .part ke lokasi akhirnya (dan salin ke SAF bila
     * perlu). Target lama tidak dihapus sebelum pengganti terpasang;
     * hasil rename selalu dicek.
     */
    private fun installFile(ctx: Context, rel: String, part: File, sha256: String) {
        val target = ModelPaths.target(ctx, rel)
        target.parentFile?.mkdirs()
        val actual = if (part.absolutePath == target.absolutePath) {
            target
        } else {
            if (!replaceModelFile(part, target)) error(UiText.saveModelFailed)
            target
        }
        ModelPaths.rememberVerified(actual, sha256)
        if (ModelPaths.isSafMode()) {
            if (!ModelPaths.copyToSaf(ctx, rel, actual)) error(UiText.copyToFolderFailed)
            // Salinan staging internal dipertahankan (sama seperti ModelManager).
        }
    }

    /** Ekstrak dua berkas model VoxLock dari arsip tar.bz2 resmi sherpa-onnx. */
    private fun extractArchive(
        ctx: Context,
        archiveFile: File,
        archive: ArchiveSpec,
        gen: Int
    ) {
        val wanted = archive.entries.associateBy { it.sourceName }
        val found = HashMap<String, ArchiveEntry>()
        archiveFile.inputStream().buffered().use { raw ->
        BZip2CompressorInputStream(raw).use { bz2 ->
        TarArchiveInputStream(bz2).use { tar ->
            while (true) {
                checkCancelled(gen)
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory) continue
                val want = wanted[entry.name] ?: continue
                val rel = want.rel
                val target = ModelPaths.target(ctx, rel)
                target.parentFile?.mkdirs()
                requireSpace(target.parentFile ?: ctx.filesDir, want.size)
                val part = File(target.absolutePath + ".part")
                var installedEntry = false
                try {
                    // Loop manual agar ekstraksi bisa diinterupsi cancel()
                    // per chunk dan tidak menulis melebihi ukuran resmi.
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(128 * 1024)
                        var read: Int
                        var sum = 0L
                        while (tar.read(buf).also { read = it } != -1) {
                            if (read <= 0) continue
                            checkCancelled(gen)
                            if (sum + read > want.size) {
                                error(UiText.downloadIncomplete(sum + read, want.size))
                            }
                            out.write(buf, 0, read)
                            sum += read
                        }
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                    checkCancelled(gen)
                    val got = if (part.isFile) part.length() else 0L
                    if (got != want.size) {
                        error(UiText.downloadIncomplete(got, want.size))
                    }
                    val hash = Hash.sha256(part)
                    if (hash == null) error(UiText.downloadFailed)
                    if (!hash.equals(want.sha256, ignoreCase = true)) {
                        error(UiText.checksumMismatch)
                    }
                    checkCancelled(gen)
                    installFile(ctx, rel, part, want.sha256)
                    installedEntry = true
                } finally {
                    // Ekstraksi gagal/dibatalkan tidak meninggalkan .part.
                    if (!installedEntry) runCatching { part.delete() }
                }
                found[entry.name] = want
            }
        }
        }
        }
        if (found.size != archive.entries.size) error(UiText.denoiseArchiveIncomplete)
    }
}

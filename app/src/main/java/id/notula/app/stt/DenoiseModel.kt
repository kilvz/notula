package id.notula.app.stt

import android.content.Context
import id.notula.app.core.ModelPaths
import id.notula.app.core.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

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

    fun spec(id: String?): Spec = ALL.firstOrNull { it.id == id } ?: GTCRN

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    private var job: Job? = null
    @Volatile private var cancelled = false
    @Volatile private var currentCall: okhttp3.Call? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    fun file(ctx: Context, rel: String, expected: Long): File? =
        ModelPaths.find(ctx, rel)?.takeIf { it.length() == expected }

    private fun expectedSize(sp: Spec, rel: String): Long? {
        sp.files.firstOrNull { it.rel == rel }?.let { return it.size }
        sp.archive?.entries?.firstOrNull { it.rel == rel }?.let { return it.size }
        return null
    }

    fun installed(ctx: Context, modelId: String? = null): Boolean {
        val sp = spec(modelId)
        return rels(sp).all { rel ->
            val size = expectedSize(sp, rel) ?: return@all false
            if (ModelPaths.isSafMode()) {
                ModelPaths.safLength(ctx, rel) == size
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
            val h = runCatching { ModelPaths.openNative(ctx, rel) }.getOrNull()
            if (h == null) {
                handles.forEach { runCatching { it.close() } }
                return null
            }
            handles += h
            paths += h.path
        }
        return Opened(paths, handles)
    }

    fun download(ctx: Context, modelId: String? = null) {
        if (job?.isActive == true) return
        if (id.notula.app.core.SessionGuard.isBusy()) {
            _progress.value = Progress(active = false, error = id.notula.app.core.UiStrings.s366)
            return
        }
        val sp = spec(modelId)
        cancelled = false
        job = scope.launch { run(ctx.applicationContext, sp) }
    }

    fun cancel() {
        cancelled = true
        runCatching { currentCall?.cancel() }
        currentCall = null
        job?.cancel()
        job = null
        _progress.value = Progress()
    }

    private fun checkCancelled() {
        if (cancelled) throw kotlinx.coroutines.CancellationException("cancelled")
    }

    private fun run(ctx: Context, sp: Spec) {
        val total = sp.totalBytes
        runCatching {
            _progress.value = Progress(active = true, modelId = sp.id, downloaded = 0, total = total)
            val archive = sp.archive
            if (archive != null) {
                val part = File(ModelPaths.target(ctx, "enhance/.voxlock.tar.bz2.part").absolutePath)
                part.parentFile?.mkdirs()
                if (part.exists() && part.length() == archive.size) {
                    // Arsip sudah lengkap (mis. unduhan dibatalkan saat mengekstrak):
                    // langsung verifikasi & ekstrak.
                    val hash0 = id.notula.app.util.Hash.sha256(part)
                    if (hash0.equals(archive.sha256, ignoreCase = true)) {
                        _progress.value = Progress(
                            active = true, modelId = sp.id, downloaded = total, total = total, extracting = true
                        )
                        extractArchive(ctx, part, archive)
                        part.delete()
                        _progress.value = Progress(
                            active = false, modelId = sp.id, downloaded = total, total = total, done = true
                        )
                        return@runCatching
                    } else {
                        part.delete()
                    }
                }
                val have = if (part.exists()) part.length() else 0L
                val req = Request.Builder().url(archive.url)
                    .apply { if (have > 0) header("Range", "bytes=$have-") }
                    .build()
                val call = client.newCall(req)
                currentCall = call
                try {
                    call.execute().use { res ->
                        checkCancelled()
                        if (!res.isSuccessful) error(UiText.httpDownloadFailed(res.code))
                        val body = res.body ?: error(UiText.emptyResponse)
                        val append = have > 0 && res.code == 206
                        val start = if (append) have else 0L
                        if (!append && part.exists()) part.delete()
                        FileOutputStream(part, append).use { out ->
                            body.byteStream().use { input ->
                                val buf = ByteArray(128 * 1024)
                                var read: Int
                                var sum = 0L
                                while (input.read(buf).also { read = it } > 0) {
                                    checkCancelled()
                                    out.write(buf, 0, read)
                                    sum += read
                                    _progress.value = Progress(
                                        active = true, modelId = sp.id,
                                        downloaded = start + sum, total = total
                                    )
                                }
                            }
                        }
                    }
                } finally {
                    if (currentCall === call) currentCall = null
                }
                if (part.length() != archive.size) {
                    part.delete()
                    error(UiText.downloadIncomplete(part.length(), archive.size))
                }
                val hash = id.notula.app.util.Hash.sha256(part)
                if (!hash.equals(archive.sha256, ignoreCase = true)) {
                    part.delete()
                    error(UiText.speakerChecksumMismatch)
                }
                _progress.value = Progress(
                    active = true, modelId = sp.id, downloaded = total, total = total, extracting = true
                )
                extractArchive(ctx, part, archive)
                part.delete()
            } else {
                var doneBytes = 0L
                for (f in sp.files) {
                    val target = ModelPaths.target(ctx, f.rel)
                    target.parentFile?.mkdirs()
                    if (target.exists() && target.length() == f.size) {
                        doneBytes += f.size
                        _progress.value = Progress(active = true, modelId = sp.id, downloaded = doneBytes, total = total)
                        continue
                    }
                    val part = File(target.absolutePath + ".part")
                    val have = if (part.exists()) part.length() else 0L
                    val req = Request.Builder().url(f.url)
                        .apply { if (have > 0) header("Range", "bytes=$have-") }
                        .build()
                    val call = client.newCall(req)
                    currentCall = call
                    try {
                        call.execute().use { res ->
                            checkCancelled()
                            if (!res.isSuccessful) error(UiText.httpDownloadFailed(res.code))
                            val body = res.body ?: error(UiText.emptyResponse)
                            val append = have > 0 && res.code == 206
                            val start = if (append) have else 0L
                            if (!append && part.exists()) part.delete()
                            FileOutputStream(part, append).use { out ->
                                body.byteStream().use { input ->
                                    val buf = ByteArray(128 * 1024)
                                    var read: Int
                                    var sum = 0L
                                    while (input.read(buf).also { read = it } > 0) {
                                        checkCancelled()
                                        out.write(buf, 0, read)
                                        sum += read
                                        _progress.value = Progress(
                                            active = true, modelId = sp.id,
                                            downloaded = doneBytes + start + sum, total = total
                                        )
                                    }
                                }
                            }
                        }
                    } finally {
                        if (currentCall === call) currentCall = null
                    }
                    checkCancelled()
                    if (part.length() != f.size) {
                        part.delete()
                        error(UiText.downloadIncomplete(part.length(), f.size))
                    }
                    val hash = id.notula.app.util.Hash.sha256(part)
                    if (!hash.equals(f.sha256, ignoreCase = true)) {
                        part.delete()
                        error(UiText.speakerChecksumMismatch)
                    }
                    installFile(ctx, f.rel, part)
                    doneBytes += f.size
                }
            }
            _progress.value = Progress(
                active = false, modelId = sp.id, downloaded = total, total = total, done = true
            )
        }.onFailure { t ->
            if (cancelled || t is kotlinx.coroutines.CancellationException) {
                _progress.value = Progress()
            } else {
                _progress.value = Progress(
                    active = false, modelId = sp.id,
                    error = t.message ?: UiText.speakerDownloadFailed
                )
            }
        }
    }

    /** Pindahkan berkas .part ke lokasi akhirnya (dan salin ke SAF bila perlu). */
    private fun installFile(ctx: Context, rel: String, part: File) {
        val target = ModelPaths.target(ctx, rel)
        target.parentFile?.mkdirs()
        if (target.exists()) target.delete()
        val staged = if (part.absolutePath == target.absolutePath) {
            // sudah di lokasi akhir
            null
        } else {
            if (!part.renameTo(target)) error(UiText.saveModelFailed)
            target
        }
        val actual = staged ?: target
        if (ModelPaths.isSafMode()) {
            if (!ModelPaths.copyToSaf(ctx, rel, actual)) error(UiText.copyToFolderFailed)
            actual.delete()
        }
    }

    /** Ekstrak dua berkas model VoxLock dari arsip tar.bz2 resmi sherpa-onnx. */
    private fun extractArchive(ctx: Context, archiveFile: File, archive: ArchiveSpec) {
        val wanted = archive.entries.associateBy { it.sourceName }
        val found = HashMap<String, ArchiveEntry>()
        TarArchiveInputStream(BZip2CompressorInputStream(archiveFile.inputStream().buffered())).use { tar ->
            while (true) {
                checkCancelled()
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory) continue
                val want = wanted[entry.name] ?: continue
                val rel = want.rel
                val target = ModelPaths.target(ctx, rel)
                target.parentFile?.mkdirs()
                val part = File(target.absolutePath + ".part")
                FileOutputStream(part).use { out -> tar.copyTo(out, 128 * 1024) }
                if (part.length() != want.size) {
                    part.delete()
                    error(UiText.downloadIncomplete(part.length(), want.size))
                }
                val hash = id.notula.app.util.Hash.sha256(part)
                if (!hash.equals(want.sha256, ignoreCase = true)) {
                    part.delete()
                    error(UiText.speakerChecksumMismatch)
                }
                installFile(ctx, rel, part)
                found[entry.name] = want
            }
        }
        if (found.size != archive.entries.size) error(UiText.denoiseArchiveIncomplete)
    }
}

package id.notula.app.stt

import id.notula.app.core.UiText
import android.app.ActivityManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import id.notula.app.core.History
import id.notula.app.core.ModelPaths
import id.notula.app.util.Hash
import id.notula.app.util.StorageSpace
import id.notula.app.service.DownloadService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import id.notula.app.core.SessionGuard

/**
 * Unduh model Qwen3-ASR 0.6B (int8) untuk sherpa-onnx.
 *
 * Model ini besar (±940 MB) dan hanya tersedia untuk arm64.
 * Ditandai eksperimental: lebih berat dan lebih lambat daripada Whisper kecil.
 */
object QwenManager {

    /** Pin a revision so checksummed files cannot move under resolve/main. */
    const val REVISION = "68818b2313fe77bd06f6a7c5068ff3ef59d02b8a"
    const val REPO = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/$REVISION"

    data class Remote(val path: String, val bytes: Long, val sha256: String)

    val FILES = listOf(
        Remote("conv_frontend.onnx", 44_148_281,
            "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e"),
        Remote("encoder.int8.onnx", 182_491_662,
            "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9"),
        Remote("decoder.int8.onnx", 755_914_231,
            "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"),
        Remote("tokenizer/vocab.json", 2_776_833,
            "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        Remote("tokenizer/merges.txt", 1_671_853,
            "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
        Remote("tokenizer/tokenizer_config.json", 12_487,
            "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c")
    )

    val totalBytes: Long = FILES.sumOf { it.bytes }

    data class Progress(
        val active: Boolean = false,
        val downloaded: Long = 0,
        val total: Long = totalBytes,
        val currentFile: String = "",
        val done: Boolean = false,
        val error: String? = null,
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
    private val nextGeneration = AtomicLong(0)
    @Volatile private var currentGeneration = 0L
    private val activeCall = AtomicReference<Call?>(null)
    private val cancelledGeneration = AtomicLong(-1)
    @Volatile private var cancelReason: String? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun isArm64(): Boolean =
        Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("arm64") == true

    fun ramGb(context: Context): Double = runCatching {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem / (1024.0 * 1024.0 * 1024.0)
    }.getOrDefault(0.0)

    /** Paling tidak 6 GB agar decoder 0,6B tidak membuat sistem membunuh aplikasi. */
    fun isSupported(context: Context): Boolean = isArm64() && ramGb(context) >= 5.5

    private fun completeRoot(root: File): Boolean = FILES.all { f ->
        val file = File(root, f.path)
        file.isFile && file.length() == f.bytes
    }

    private fun presentBytes(root: File): Long = FILES.sumOf { f ->
        val target = File(root, f.path)
        val part = File(target.absolutePath + ".part")
        val targetBytes = if (target.isFile) target.length().coerceIn(0L, f.bytes) else 0L
        val partBytes = if (targetBytes < f.bytes && part.isFile)
            part.length().coerceIn(0L, f.bytes - targetBytes) else 0L
        targetBytes + partBytes
    }

    private fun markerFingerprint(root: File): String =
        FILES.joinToString("\n") { f ->
            val file = File(root, f.path)
            "${f.path}|${file.length()}|${file.lastModified()}"
        }

    private fun markerMatches(root: File): Boolean {
        val marker = File(root, ".verified")
        return marker.isFile && runCatching { marker.readText().trim() == markerFingerprint(root) }
            .getOrDefault(false)
    }

    private fun writeVerifiedMarker(root: File) {
        try { File(root, ".verified").writeText(markerFingerprint(root)) } catch (_: Throwable) {}
    }

    private fun hasValidKnownHashes(root: File): Boolean = FILES.all { f ->
        val file = File(root, f.path)
        file.isFile && file.length() == f.bytes &&
            Hash.sha256(file)?.equals(f.sha256, ignoreCase = true) == true
    }

    fun dir(context: Context): File {
        val roots = ModelPaths.candidates(context)
            .map { File(it, "qwen3-asr") }
            .distinctBy { it.absolutePath }
        val complete = roots.filter { completeRoot(it) }
        if (complete.size == 1) return complete.single().apply { mkdirs() }
        if (complete.size > 1) {
            complete.firstOrNull { markerMatches(it) }?.let { return it.apply { mkdirs() } }
            // Multiple complete-looking copies are rare; verify actual hashes to
            // avoid a corrupt same-size shadow winning over a valid private copy.
            complete.firstOrNull { hasValidKnownHashes(it) }?.let { valid ->
                writeVerifiedMarker(valid)
                return valid.apply { mkdirs() }
            }
            return complete.first().apply { mkdirs() }
        }
        roots.filter { it.isDirectory }.maxByOrNull { presentBytes(it) }
            ?.let { return it.apply { mkdirs() } }
        return ModelPaths.target(context, "qwen3-asr").apply { mkdirs() }
    }

    fun legacyDirs(context: Context): List<File> = listOf(
        ModelPaths.internalRoot(context).resolve("qwen3-asr"),
        ModelPaths.publicRoot().resolve("qwen3-asr")
    ).distinctBy { it.absolutePath }

    data class FileState(val path: String, val have: Long, val need: Long)

    fun files(context: Context): List<FileState> {
        val root = dir(context)
        return FILES.map { f ->
            val target = File(root, f.path)
            val part = File(target.absolutePath + ".part")
            val targetBytes = if (target.isFile) target.length().coerceAtMost(f.bytes) else 0L
            val partBytes = if (targetBytes < f.bytes && part.isFile)
                part.length().coerceIn(0L, f.bytes - targetBytes) else 0L
            FileState(f.path, targetBytes + partBytes, f.bytes)
        }
    }

    fun isPartial(context: Context): Boolean = files(context).any {
        it.have > 0 && it.have < it.need
    }

    /** Testable required-bytes calculation for the chosen destination. */
    internal fun requiredBytes(prepared: List<Prepared>): Long =
        prepared.filterNot { it.complete }.sumOf { it.remote.bytes - it.resumeFrom }

    fun isVerified(context: Context): Boolean {
        val root = dir(context)
        return File(root, ".verified").isFile
    }

    suspend fun verify(context: Context): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        lock.withLock {
            val root = dir(context)
            var ok = true
            for (f in FILES) {
                val file = File(root, f.path)
                if (!file.isFile || file.length() != f.bytes) {
                    ok = false
                    break
                }
                val hash = Hash.sha256(file)
                if (hash?.equals(f.sha256, ignoreCase = true) != true) {
                    ok = false
                    break
                }
            }
            if (ok) {
                writeVerifiedMarker(root)
                History.prefs.update {
                    it.copy(verifiedModels = it.verifiedModels + "qwen", corruptModels = it.corruptModels - "qwen")
                }
            } else {
                try { File(root, ".verified").delete() } catch (_: Throwable) {}
                History.prefs.update {
                    it.copy(corruptModels = it.corruptModels + "qwen", verifiedModels = it.verifiedModels - "qwen")
                }
            }
            ok
        }
    }

    fun isInstalled(context: Context): Boolean {
        val root = dir(context)
        return FILES.all { f ->
            val file = File(root, f.path)
            file.isFile && file.length() == f.bytes
        }
    }

    /** Bytes already present (complete files plus bounded partials) for UI progress. */
    fun installedBytes(context: Context): Long = files(context).sumOf { it.have }

    /** Pure preparation step for resume/preflight; testable without network. */
    internal data class Prepared(
        val remote: Remote,
        val target: File,
        val part: File,
        val complete: Boolean,
        val resumeFrom: Long
    )

    internal fun prepareFiles(
        root: File,
        remotes: List<Remote> = FILES,
        hash: (File) -> String? = { Hash.sha256(it) },
        finalize: (File, File) -> Boolean = ::atomicFinalize
    ): List<Prepared> {
        root.mkdirs()
        val result = ArrayList<Prepared>(remotes.size)
        for (f in remotes) {
            val target = File(root, f.path)
            val part = File(target.absolutePath + ".part")
            target.parentFile?.mkdirs()
            if (target.exists()) {
                val valid = target.isFile && target.length() == f.bytes &&
                    hash(target)?.equals(f.sha256, ignoreCase = true) == true
                if (valid) {
                    // A verified target needs no partial; remove stale leftovers.
                    if (part.exists()) try { part.deleteRecursively() } catch (_: Throwable) {}
                    result += Prepared(f, target, part, complete = true, resumeFrom = 0L)
                    continue
                }
                // Wrong-size/invalid old target occupies space; reclaim it.
                try { target.deleteRecursively() } catch (_: Throwable) {}
            }
            if (part.exists() && !part.isFile) try { part.deleteRecursively() } catch (_: Throwable) {}
            var have = if (part.isFile) part.length() else 0L
            if (have > f.bytes) {
                part.delete()
                have = 0L
            }
            if (have == f.bytes && have > 0) {
                // Complete-sized partial: verify locally before any Range request
                // (avoids a repeated HTTP 416 on a full invalid .part).
                if (hash(part)?.equals(f.sha256, ignoreCase = true) == true) {
                    check(finalize(part, target)) { UiText.saveModelFailed }
                    result += Prepared(f, target, part, complete = true, resumeFrom = 0L)
                    continue
                }
                part.delete()
                have = 0L
            }
            result += Prepared(f, target, part, complete = false, resumeFrom = have)
        }
        return result
    }

    private fun atomicFinalize(part: File, target: File): Boolean =
        DownloadFiles.atomicFinalize(part, target)

    fun download(context: Context) {
        DownloadService.startQwen(context)
    }

    private fun checkCancelled(gen: Long, isCancelled: () -> Boolean) {
        if (cancelledGeneration.get() == gen || isCancelled()) error(cancelReason ?: UiText.cancelled)
    }

    /** Dijalankan oleh DownloadService (foreground) agar tetap hidup di latar. */
    suspend fun downloadNow(
        context: Context,
        isCancelled: () -> Boolean = { false }
    ): Boolean {
        if (id.notula.app.core.SessionGuard.isBusy()) {
            _progress.value = Progress(active = false, error = id.notula.app.core.UiStrings.s366)
            return false
        }
        return lock.withLock {
            if (isCancelled()) {
                _progress.value = Progress(active = false, error = cancelReason ?: UiText.cancelled)
                return@withLock false
            }
            val gen = nextGeneration.incrementAndGet()
            currentGeneration = gen
            cancelReason = null
            val root = dir(context)
            _progress.value = Progress(active = true)
            try {
                if (History.prefs.prefs.corruptModels.contains("qwen")) {
                    root.deleteRecursively()
                    root.mkdirs()
                    History.prefs.update { it.copy(corruptModels = it.corruptModels - "qwen") }
                }
                checkCancelled(gen, isCancelled)
                val prepared = prepareFiles(root, FILES)
                checkCancelled(gen, isCancelled)
                val need = requiredBytes(prepared)
                val free = if (need > 0) StorageSpace.ensureAllocatable(context, root, need) else 0L
                if (need > 0 && free < need) {
                    _progress.value = Progress(
                        active = false,
                        downloaded = installedBytes(context),
                        error = UiText.storageShort(need / 1024 / 1024, free / 1024 / 1024)
                    )
                    return@withLock false
                }
                var completedBytes = prepared.filter { it.complete }.sumOf { it.remote.bytes }
                _progress.value = _progress.value.copy(
                    downloaded = prepared.sumOf { if (it.complete) it.remote.bytes else it.resumeFrom }
                )
                for (p in prepared) {
                    checkCancelled(gen, isCancelled)
                    if (p.complete) continue
                    val f = p.remote
                    val target = p.target
                    val part = p.part
                    _progress.value = _progress.value.copy(currentFile = f.path, downloaded = completedBytes + p.resumeFrom)

                    // Retry once from zero if a stale partial triggers HTTP 416.
                    var retriedWithoutRange = false
                    var finalizedInLoop = false
                    while (true) {
                        checkCancelled(gen, isCancelled)
                        var have = if (part.isFile) part.length() else 0L
                        if (have > f.bytes || have == f.bytes) {
                            if (have == f.bytes &&
                                Hash.sha256(part)?.equals(f.sha256, ignoreCase = true) == true
                            ) {
                                checkCancelled(gen, isCancelled)
                                if (!atomicFinalize(part, target)) error(UiText.saveModelFailed)
                                finalizedInLoop = true
                                break
                            }
                            part.delete()
                            have = 0L
                        }
                        val builder = Request.Builder().url("$REPO/${f.path}")
                        if (have > 0) builder.header("Range", "bytes=$have-")
                        var retry = false
                        val call = client.newCall(builder.build())
                        activeCall.set(call)
                        try {
                            // Close the check→register race: cancel either happened
                            // before the call was published (caught here) or will
                            // cancel this now-visible Call before/while execute.
                            checkCancelled(gen, isCancelled)
                            call.execute().use { res ->
                                if (res.code == 416 && have > 0 && !retriedWithoutRange) {
                                    retriedWithoutRange = true
                                    part.delete()
                                    retry = true
                                } else {
                                    if (!res.isSuccessful) error(UiText.qwenDownloadFailed(f.path, res.code))
                                    val body = res.body
                                    val append = have > 0 && res.code == 206
                                    val start = if (append) have else 0L
                                    if (append && !validContentRange(res.header("Content-Range"), have, f.bytes)) {
                                        error(UiText.qwenDownloadFailed(f.path, res.code))
                                    }
                                    val length = body.contentLength()
                                    if (length >= 0 && start + length > f.bytes) error(UiText.fileIncompleteFor(f.path))
                                    if (!append && part.exists()) part.delete()
                                    java.io.FileOutputStream(part, append).use { out ->
                                        body.byteStream().use { input ->
                                            val buf = ByteArray(512 * 1024)
                                            var read: Int
                                            var sum = 0L
                                            while (input.read(buf).also { read = it } > 0) {
                                                checkCancelled(gen, isCancelled)
                                                sum += read
                                                if (start + sum > f.bytes) error(UiText.fileIncompleteFor(f.path))
                                                out.write(buf, 0, read)
                                                if (currentGeneration == gen) {
                                                    val cur = _progress.value
                                                    _progress.value = cur.copy(
                                                        downloaded = completedBytes + start + sum
                                                    )
                                                }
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
                        checkCancelled(gen, isCancelled)
                        if (part.length() != f.bytes) error(UiText.fileIncompleteFor(f.path))
                        val hash = Hash.sha256(part)
                        if (hash?.equals(f.sha256, ignoreCase = true) != true) {
                            part.delete()
                            error(UiText.checksumMismatchFor(f.path))
                        }
                        checkCancelled(gen, isCancelled)
                        if (!atomicFinalize(part, target)) error(UiText.saveModelFailed)
                    }
                    completedBytes += target.length()
                    if (currentGeneration == gen) {
                        _progress.value = _progress.value.copy(downloaded = completedBytes)
                    }
                }
                writeVerifiedMarker(root)
                History.prefs.update {
                    it.copy(verifiedModels = it.verifiedModels + "qwen", corruptModels = it.corruptModels - "qwen")
                }
                _progress.value = Progress(active = false, done = true, downloaded = totalBytes)
                true
            } catch (t: Throwable) {
                val reason = if (cancelledGeneration.get() == gen || isCancelled()) cancelReason ?: UiText.cancelled
                else t.message ?: UiText.qwenDownloadFailedShort
                if (currentGeneration == gen) {
                    _progress.value = Progress(
                        active = false,
                        downloaded = installedBytes(context),
                        error = reason,
                        cleaningUp = false
                    )
                }
                false
            } finally {
                if (currentGeneration == gen) {
                    currentGeneration = 0L
                    if (_progress.value.cleaningUp) {
                        _progress.value = _progress.value.copy(cleaningUp = false)
                    }
                }
                activeCall.set(null)
            }
        }
    }

    internal fun validContentRange(header: String?, have: Long, total: Long): Boolean =
        DownloadFiles.validContentRange(header, have, total)

    fun cancel(error: String = UiText.cancelled) {
        val gen = currentGeneration
        val wasActive = _progress.value.active || _progress.value.cleaningUp || activeCall.get() != null
        if (gen != 0L && wasActive) {
            cancelReason = error
            cancelledGeneration.set(gen)
            activeCall.getAndSet(null)?.cancel()
            if (currentGeneration == gen) {
                _progress.value = _progress.value.copy(
                    active = false,
                    error = error,
                    cleaningUp = true
                )
            }
        }
        job?.cancel()
    }

    fun delete(context: Context) {
        if (SessionGuard.isBusy()) return
        if (_progress.value.active || _progress.value.cleaningUp || currentGeneration != 0L) return
        dir(context).deleteRecursively()
        legacyDirs(context).forEach { try { it.deleteRecursively() } catch (_: Throwable) {} }
        History.prefs.update {
            it.copy(verifiedModels = it.verifiedModels - "qwen", corruptModels = it.corruptModels - "qwen")
        }
        _progress.value = Progress()
    }

    fun clearMessage() {
        _progress.value = _progress.value.copy(done = false, error = null)
    }
}

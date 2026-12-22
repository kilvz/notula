package id.notula.app.stt

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import id.notula.app.core.History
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
import java.io.FileOutputStream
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

/**
 * Unduh model Qwen3-ASR 0.6B (int8) untuk sherpa-onnx.
 *
 * Model ini besar (±940 MB) dan hanya tersedia untuk arm64.
 * Ditandai eksperimental: lebih akurat untuk bahasa Indonesia, tetapi butuh
 * RAM besar dan waktu inferensi lebih lama daripada Whisper kecil.
 */
object QwenManager {

    const val REPO = "https://huggingface.co/csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25/resolve/main"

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
        val error: String? = null
    ) {
        val fraction: Float
            get() = if (total <= 0) 0f else (downloaded.toFloat() / total).coerceIn(0f, 1f)
    }

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    /** Serialisasi unduh/verifikasi/hapus agar tidak saling menimpa berkas. */
    private val downloadMutex = Mutex()
    /** Naik setiap cancel(); unduhan yang menangkap epoch lama wajib berhenti. */
    private val cancelEpoch = AtomicInteger(0)
    /** Mengunci epoch batal dan penulisan progres agar callback tidak menimpa status batal. */
    private val stateLock = Any()
    /** Epoch hapus: unduhan yang antre sebelum delete tidak boleh menghidupkan ulang berkas. */
    private val deleteEpoch = AtomicInteger(0)
    private val activeCall = AtomicReference<Call?>(null)
    /** Hanya untuk penghapusan tertunda setelah unduhan aktif dibatalkan. */

    private val client = Http.client.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun isArm64(): Boolean =
        Build.SUPPORTED_64_BIT_ABIS.any { it.startsWith("arm64") }

    fun ramGb(context: Context): Double = runCatching {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        info.totalMem / (1024.0 * 1024.0 * 1024.0)
    }.getOrDefault(0.0)

    /** Paling tidak 5,5 GB (perangkat 6 GB biasanya terbaca ~5,6–5,8 GB). */
    fun isSupported(context: Context): Boolean = isArm64() && ramGb(context) >= 5.5

    fun dir(context: Context): File {
        if (!ModelPaths.isSafMode()) {
            val complete = ModelPaths.candidates(context).asSequence()
                .map { File(it, "qwen3-asr") }
                .firstOrNull { root ->
                    FILES.all { f ->
                        val file = File(root, f.path)
                        file.isFile && file.length() == f.bytes
                    }
                }
            if (complete != null) return complete
        }
        return ModelPaths.target(context, "qwen3-asr")
    }

    fun legacyDirs(context: Context): List<File> = (
        ModelPaths.candidates(context).map { File(it, "qwen3-asr") } + listOf(
            ModelPaths.internalRoot(context).resolve("qwen3-asr"),
            ModelPaths.publicRoot().resolve("qwen3-asr")
        )
    ).distinctBy { it.absolutePath }

    data class FileState(val path: String, val have: Long, val need: Long)

    fun files(context: Context): List<FileState> {
        val root = dir(context)
        return FILES.map { f ->
            val target = File(root, f.path)
            val part = File(target.absolutePath + ".part")
            val local = maxOf(
                if (target.isFile && target.canRead()) target.length() else 0L,
                if (part.isFile && part.canRead()) part.length() else 0L
            )
            val have = if (ModelPaths.isSafMode()) {
                maxOf(
                    ModelPaths.safLength(context, "qwen3-asr/${f.path}", f.bytes),
                    local
                )
            } else {
                local
            }
            FileState(f.path, have.coerceIn(0L, f.bytes), f.bytes)
        }
    }

    fun isPartial(context: Context): Boolean {
        val sum = files(context).sumOf { it.have }
        return sum > 0L && sum < totalBytes
    }

    fun isVerified(context: Context): Boolean {
        if (History.prefs.prefs.corruptModels.contains("qwen")) return false
        // Marker yang gagal dihapus tidak boleh tetap dianggap terverifikasi.
        if (!History.prefs.prefs.verifiedModels.contains("qwen")) return false
        return if (ModelPaths.isSafMode()) {
            ModelPaths.safDocument(context, "qwen3-asr/.verified") != null
        } else {
            File(dir(context), ".verified").exists()
        }
    }

    private enum class Check { OK, BAD, IO_ERROR, MISSING }

    /** Periksa satu berkas Qwen di lokasi aktif: ukuran persis + SHA-256. */
    private fun checkFile(context: Context, root: File, f: Remote): Check {
        if (ModelPaths.isSafMode()) {
            val docs = ModelPaths.safDocuments(context, "qwen3-asr/${f.path}")
            if (docs.isEmpty()) return Check.MISSING
            val sized = docs.filter { doc ->
                val len = ModelPaths.documentSize(context, doc)
                len <= 0L || len == f.bytes
            }
            if (sized.isEmpty()) return Check.BAD
            var ioError = false
            for (doc in sized) {
                val hash = ModelPaths.safSha256(context, doc)
                if (hash == null) {
                    ioError = true
                    continue
                }
                if (hash.equals(f.sha256, ignoreCase = true)) return Check.OK
            }
            return if (ioError) Check.IO_ERROR else Check.BAD
        }
        val file = File(root, f.path)
        if (!file.exists()) return Check.MISSING
        if (!file.isFile || file.length() != f.bytes) return Check.BAD
        val hash = Hash.sha256(file) ?: return Check.IO_ERROR
        return if (hash.equals(f.sha256, ignoreCase = true)) Check.OK else Check.BAD
    }

    suspend fun verify(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!SessionGuard.tryEnterLocal()) return@withContext false
        try {
        downloadMutex.withLock {
            val root = dir(context)
            var result = Check.OK
            for (f in FILES) {
                val check = checkFile(context, root, f)
                if (check != Check.OK) {
                    result = check
                    break
                }
            }
            when (result) {
                Check.OK -> {
                    // Penanda .verified ditulis atomik; di mode SAF penanda
                    // disalin ke folder pilihan dan kegagalan salin berarti
                    // belum terverifikasi.
                    val markerOk = if (ModelPaths.isSafMode()) {
                        val tmp = File(
                            ModelPaths.internalRoot(context),
                            "qwen3-asr-verified.tmp-" + System.nanoTime()
                        )
                        val wrote = runCatching {
                            tmp.parentFile?.mkdirs()
                            FileOutputStream(tmp).use { out ->
                                out.write("ok".toByteArray())
                                out.flush()
                                out.fd.sync()
                            }
                            true
                        }.getOrDefault(false)
                        val copied = wrote &&
                            ModelPaths.copyToSaf(context, "qwen3-asr/.verified", tmp)
                        runCatching { tmp.delete() }
                        copied
                    } else {
                        writeMarker(root)
                    }
                    if (!markerOk) return@withLock false
                    History.prefs.update {
                        it.copy(
                            verifiedModels = it.verifiedModels + "qwen",
                            corruptModels = it.corruptModels - "qwen"
                        )
                    }
                    true
                }
                Check.BAD -> {
                    if (ModelPaths.isSafMode()) {
                        if (ModelPaths.safDocuments(context, "qwen3-asr/.verified").isNotEmpty()) {
                            ModelPaths.deleteSaf(context, "qwen3-asr/.verified")
                        }
                    } else {
                        val m = File(root, ".verified")
                        if (m.exists()) runCatching { m.delete() }
                    }
                    History.prefs.update {
                        it.copy(
                            corruptModels = it.corruptModels + "qwen",
                            verifiedModels = it.verifiedModels - "qwen"
                        )
                    }
                    // Model dinyatakan korup: verify HARUS false, bukan hasil hapus marker.
                    false
                }
                Check.MISSING -> {
                    if (ModelPaths.isSafMode()) {
                        ModelPaths.deleteSaf(context, "qwen3-asr/.verified")
                    } else {
                        runCatching { File(root, ".verified").delete() }
                    }
                    History.prefs.update {
                        it.copy(verifiedModels = it.verifiedModels - "qwen")
                    }
                    false
                }
                // Error I/O sementara (provider/izin) bukan bukti korup:
                // jangan ubah status apa pun.
                Check.IO_ERROR -> false
            }
        }
        } finally {
            SessionGuard.exitLocal()
        }
    }

    private fun writeMarker(root: File): Boolean {
        val marker = File(root, ".verified")
        val tmp = File(root, ".verified.tmp-" + System.nanoTime())
        val wrote = runCatching {
            root.mkdirs()
            FileOutputStream(tmp).use { out ->
                out.write("ok".toByteArray())
                out.flush()
                out.fd.sync()
            }
            true
        }.getOrDefault(false)
        if (!wrote || !replaceModelFile(tmp, marker)) {
            runCatching { tmp.delete() }
            return false
        }
        return true
    }

    fun isInstalled(context: Context, ignoreCorrupt: Boolean = false): Boolean {
        if (!ignoreCorrupt && History.prefs.prefs.corruptModels.contains("qwen")) return false
        if (ModelPaths.isSafMode()) {
            val verified = History.prefs.prefs.verifiedModels.contains("qwen")
            return FILES.all { f ->
                val len = ModelPaths.safLength(context, "qwen3-asr/${f.path}", f.bytes)
                if (len > 0L) len == f.bytes
                else verified && ModelPaths.safValidDocumentCached(
                    context, "qwen3-asr/${f.path}", f.bytes, f.sha256
                )
            }
        }
        val root = dir(context)
        return FILES.all { f ->
            val file = File(root, f.path)
            file.isFile && file.canRead() && file.length() == f.bytes
        }
    }

    fun installedBytes(context: Context): Long {
        if (ModelPaths.isSafMode()) {
            return FILES.sumOf { f ->
                ModelPaths.safLength(context, "qwen3-asr/${f.path}", f.bytes).coerceAtLeast(0L)
            }
        }
        val root = dir(context)
        return FILES.sumOf { f ->
            File(root, f.path).takeIf { it.isFile && it.canRead() }?.length() ?: 0L
        }
    }

    data class OpenNative(
        val conv: String,
        val encoder: String,
        val decoder: String,
        val tokenizerDir: String,
        val keepAlive: java.io.Closeable
    )

    /**
     * Salin berkas tokenizer kecil dari SAF ke staging internal. Setiap
     * berkas wajib ukuran persis + SHA-256 cocok; stream null atau ukuran
     * provider 0 tidak lagi dianggap sukses. Penulisan lewat berkas
     * sementara + rename yang dicek, staging lama tidak hilang bila gagal.
     */
    private fun prepareTokenizerFile(
        context: Context,
        staged: File,
        spec: Remote
    ): Boolean {
        val name = spec.path.removePrefix("tokenizer/")
        val out = File(staged, name)
        val safDocs = ModelPaths.safDocuments(context, "qwen3-asr/${spec.path}")
        val safPresent = safDocs.any { doc ->
            val len = ModelPaths.documentSize(context, doc)
            len <= 0L || len == spec.bytes
        }
        if (safPresent && out.isFile && out.length() == spec.bytes &&
            ModelPaths.fileMatchesSha(out, spec.sha256)
        ) {
            return true
        }
        val doc = ModelPaths.safValidDocument(
            context, "qwen3-asr/${spec.path}", spec.bytes, spec.sha256
        ) ?: return false
        staged.mkdirs()
        val tmp = File(out.absolutePath + ".tmp-" + System.nanoTime())
        val copied = runCatching {
            val input = context.contentResolver.openInputStream(doc.uri)
                ?: return@runCatching null
            input.use { inp ->
                FileOutputStream(tmp).use { o ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    var sum = 0L
                    var zeroReads = 0
                    while (inp.read(buf).also { read = it } != -1) {
                        if (read <= 0) {
                            if (++zeroReads >= 100) return@runCatching null
                            continue
                        }
                        zeroReads = 0
                        if (sum + read > spec.bytes) return@runCatching null
                        o.write(buf, 0, read)
                        sum += read
                    }
                    o.flush()
                    o.fd.sync()
                    sum
                }
            }
        }.getOrNull()
        val ok = copied == spec.bytes && ModelPaths.fileMatchesSha(tmp, spec.sha256)
        if (!ok || !replaceModelFile(tmp, out)) {
            runCatching { tmp.delete() }
            return false
        }
        ModelPaths.rememberVerified(out, spec.sha256)
        return true
    }

    private fun prepareTokenizer(context: Context): File? {
        val staged = File(ModelPaths.internalRoot(context), "qwen3-asr/tokenizer")
        val specs = FILES.filter { it.path.startsWith("tokenizer/") }
        for (spec in specs) {
            val ok = synchronized(ModelPaths.lockFor("qwen3-asr/${spec.path}")) {
                prepareTokenizerFile(context, staged, spec)
            }
            if (!ok) return null
        }
        return staged
    }

    /** Buka file-file besar Qwen dari folder SAF lewat staging terverifikasi hash. */
    fun openNative(context: Context): OpenNative? {
        val handles = mutableListOf<ModelPaths.NativeHandle>()
        try {
            fun open(rel: String): String? {
                val spec = FILES.firstOrNull { it.path == rel } ?: return null
                val h = ModelPaths.openNative(
                    context, "qwen3-asr/$rel",
                    expectedSha256 = spec.sha256, expectedSize = spec.bytes
                ) ?: return null
                handles += h
                return h.path
            }
            val conv = open("conv_frontend.onnx")
            val enc = open("encoder.int8.onnx")
            val dec = open("decoder.int8.onnx")
            val tok = if (conv != null && enc != null && dec != null) {
                if (ModelPaths.isSafMode()) {
                    prepareTokenizer(context)
                } else {
                    // Tokenizer juga diverifikasi + di-staging lewat openNative
                    // agar tidak memakai cache hash di penyimpanan bersama dan
                    // direktorinya selalu berasal dari salinan terverifikasi.
                    var tokDir: File? = null
                    var tokOk = true
                    for (spec in FILES.filter { it.path.startsWith("tokenizer/") }) {
                        val h = ModelPaths.openNative(
                            context, "qwen3-asr/${spec.path}",
                            expectedSha256 = spec.sha256, expectedSize = spec.bytes
                        )
                        if (h == null) {
                            tokOk = false
                            break
                        }
                        handles += h
                        val parent = File(h.path).parentFile
                        if (parent == null ||
                            (tokDir != null && parent.absolutePath != tokDir.absolutePath)
                        ) {
                            tokOk = false
                            break
                        }
                        tokDir = parent
                    }
                    if (tokOk && tokDir != null && tokDir.isDirectory) tokDir else null
                }
            } else {
                null
            }
            if (conv == null || enc == null || dec == null || tok == null) {
                handles.forEach { runCatching { it.close() } }
                return null
            }
            val keepAlive = java.io.Closeable { handles.forEach { runCatching { it.close() } } }
            return OpenNative(conv, enc, dec, tok.absolutePath, keepAlive)
        } catch (t: Throwable) {
            handles.forEach { runCatching { it.close() } }
            throw t
        }
    }

    /** Event sesaat saat permintaan ditolak karena unduhan lain aktif. */
    val busyEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    fun notifyBusy() {
        busyEvents.tryEmit(UiText.downloadBusy)
    }

    fun reportStartFailure() {
        synchronized(stateLock) {
            if (_progress.value.active) return
            _progress.value = Progress(
                active = false,
                error = UiText.downloadStartFailed
            )
        }
    }

    fun download(context: Context) {
        if (!DownloadService.startQwen(context)) {
            synchronized(stateLock) {
                if (!_progress.value.active) {
                    _progress.value = Progress(
                        active = false,
                        error = UiText.downloadStartFailed
                    )
                }
            }
        }
    }

    /** Dijalankan oleh DownloadService (foreground) agar tetap hidup di latar. */
    suspend fun downloadNow(context: Context): Boolean = withContext(Dispatchers.IO) {
        // Epoch ditangkap SEBELUM menunggu mutex: cancel() yang datang saat
        // unduhan ini antre tidak boleh tertimpa reset di dalam lock.
        val epoch = cancelEpoch.get()
        val delEpoch = deleteEpoch.get()
        if (!SessionGuard.tryEnterLocal()) {
            synchronized(stateLock) {
                if (!_progress.value.active) {
                    _progress.value = Progress(active = false, error = UiStrings.s366)
                }
            }
            return@withContext false
        }
        try {
            downloadMutex.withLock { downloadLocked(context, epoch, delEpoch) }
        } finally {
            SessionGuard.exitLocal()
        }
    }

    private suspend fun downloadLocked(context: Context, epoch: Int, delEpoch: Int): Boolean {
        fun cancelled() = cancelEpoch.get() != epoch || deleteEpoch.get() != delEpoch
        fun updateProgress(block: (Progress) -> Progress) {
            synchronized(stateLock) {
                if (cancelled()) throw CancellationException("cancelled")
                _progress.value = block(_progress.value)
            }
        }
        fun failNow(message: String): Boolean {
            val have = files(context).sumOf { it.have }
            synchronized(stateLock) {
                _progress.value = Progress(
                    active = false,
                    downloaded = have,
                    error = if (cancelled()) UiText.cancelled else message
                )
            }
            return false
        }
        synchronized(stateLock) {
            if (cancelled()) {
                _progress.value = Progress(active = false, error = UiText.cancelled)
                return false
            }
            _progress.value = Progress(active = true)
        }
        return try {
            val corrupt = History.prefs.prefs.corruptModels.contains("qwen")
            val root = ModelPaths.target(context, "qwen3-asr")
            val recoveredSafValid = mutableSetOf<String>()
            if (corrupt) {
                // Hapus hanya salinan yang tidak cocok ukuran+SHA-256; staging
                // lokal/SAF yang sudah terverifikasi dipertahankan untuk retry copyToSaf.
                if (ModelPaths.isSafMode()) {
                    for (f in FILES) {
                        if (cancelled()) throw CancellationException("cancelled")
                        when (checkFile(context, root, f)) {
                            Check.OK -> recoveredSafValid += f.path
                            Check.BAD -> {
                                if (!ModelPaths.deleteSaf(context, "qwen3-asr/${f.path}")) {
                                    return failNow(UiText.copyToFolderFailed)
                                }
                            }
                            Check.MISSING -> Unit
                            Check.IO_ERROR -> {
                                // Gangguan baca sementara: jangan hapus berkas SAF.
                                return failNow(UiText.qwenDownloadFailedShort)
                            }
                        }
                    }
                    if (!ModelPaths.deleteSaf(context, "qwen3-asr/.verified")) {
                        return failNow(UiText.copyToFolderFailed)
                    }
                }
                // Jangan deleteRecursively root internal: bisa berisi tokenizer
                // staging terverifikasi. Hapus per berkas hanya yang tidak cocok
                // ukuran + SHA-256.
                legacyDirs(context).filter { it.absolutePath != root.absolutePath }.forEach { d ->
                    var complete = true
                    for (f in FILES) {
                        if (cancelled()) throw CancellationException("cancelled")
                        val local = File(d, f.path)
                        val ok = local.isFile && local.length() == f.bytes &&
                            ModelPaths.fileMatchesSha(local, f.sha256)
                        if (!ok) {
                            complete = false
                            if (local.exists() && !runCatching { local.delete() }.getOrDefault(false) &&
                                local.exists()
                            ) error(UiText.saveModelFailed)
                            runCatching { File(local.absolutePath + ".part").delete() }
                        }
                    }
                    if (!complete) runCatching { File(d, ".verified").delete() }
                }
                for (f in FILES) {
                    if (cancelled()) throw CancellationException("cancelled")
                    val local = File(root, f.path)
                    if (!(local.isFile && local.length() == f.bytes &&
                            ModelPaths.fileMatchesSha(local, f.sha256))
                    ) {
                        if (local.exists() && !runCatching { local.delete() }.getOrDefault(false) &&
                            local.exists()
                        ) error(UiText.saveModelFailed)
                        runCatching { File(local.absolutePath + ".part").delete() }
                    }
                }
                runCatching { File(root, ".verified").delete() }
            }
            root.mkdirs()
            val safMode = ModelPaths.isSafMode()
            // Berkas yang sudah utuh+terverifikasi di SAF atau lokal tidak diunduh ulang.
            val safValid = recoveredSafValid
            val localValid = mutableSetOf<String>()
            for (f in FILES) {
                if (cancelled()) throw CancellationException("cancelled")
                val target = File(root, f.path)
                if (safMode && f.path !in safValid) {
                    when (checkFile(context, root, f)) {
                        Check.OK -> {
                            safValid += f.path
                            continue
                        }
                        Check.IO_ERROR -> {
                            return failNow(UiText.qwenDownloadFailedShort)
                        }
                        Check.MISSING, Check.BAD -> Unit
                    }
                }
                if (target.isFile && target.length() == f.bytes &&
                    ModelPaths.fileMatchesSha(target, f.sha256)
                ) {
                    localValid += f.path
                }
            }
            // Cek ruang di volume tujuan nyata (root staging: internal,
            // kartu SD, atau folder publik) — bukan selalu filesDir.
            // Berkas target yang belum terverifikasi tidak dikreditkan:
            // unduhan baru ditulis di sampingnya sebagai .part.
            var need = 0L
            for (f in FILES) {
                if (f.path in safValid || f.path in localValid) continue
                val target = File(root, f.path)
                val part = File(target.absolutePath + ".part")
                val have = (if (part.isFile) part.length() else 0L).coerceAtMost(f.bytes)
                need += f.bytes - have
            }
            val free = root.usableSpace
            if (need > 0 && root.exists() && free < need) {
                val needMb = (need + 1024L * 1024L - 1L) / (1024L * 1024L)
                return failNow(UiText.storageShort(needMb, free / 1024 / 1024))
            }
            var already = 0L
            for (f in FILES) {
                if (cancelled()) throw CancellationException("cancelled")
                if (f.path in safValid) {
                    already += f.bytes
                    updateProgress { it.copy(downloaded = already) }
                    continue
                }
                val target = File(root, f.path)
                target.parentFile?.mkdirs()
                if (f.path in localValid) {
                    already += f.bytes
                    updateProgress { it.copy(downloaded = already) }
                    continue
                }
                updateProgress { it.copy(currentFile = f.path, downloaded = already) }
                val part = File(target.absolutePath + ".part")
                try {
                    downloadModelPart(
                        client, "$REPO/${f.path}", part, f.bytes,
                        isCancelled = { cancelled() },
                        activeCall = activeCall
                    ) { downloadedInFile ->
                        synchronized(stateLock) {
                            if (!cancelled()) {
                                _progress.value = _progress.value.copy(
                                    active = true, error = null,
                                    downloaded = already + downloadedInFile,
                                    currentFile = f.path
                                )
                            }
                        }
                    }
                } catch (e: ModelHttpException) {
                    error(UiText.qwenDownloadFailed(f.path, e.code))
                }
                if (cancelled()) throw CancellationException("cancelled")
                val got = if (part.isFile) part.length() else 0L
                if (got != f.bytes) {
                    if (got > f.bytes) runCatching { part.delete() }
                    // got < bytes: .part dipertahankan untuk resume.
                    error(UiText.fileIncompleteFor(f.path))
                }
                if (cancelled()) throw CancellationException("cancelled")
                val hash = Hash.sha256(part)
                if (cancelled()) throw CancellationException("cancelled")
                if (hash == null) error(UiText.qwenDownloadFailedShort)
                if (!hash.equals(f.sha256, ignoreCase = true)) {
                    runCatching { part.delete() }
                    if (target.isFile) {
                        History.prefs.update {
                            it.copy(
                                corruptModels = it.corruptModels + "qwen",
                                verifiedModels = it.verifiedModels - "qwen"
                            )
                        }
                        if (ModelPaths.isSafMode()) {
                            ModelPaths.deleteSaf(context, "qwen3-asr/.verified")
                        }
                        runCatching { File(root, ".verified").delete() }
                    }
                    error(UiText.checksumMismatchFor(f.path))
                }
                if (cancelled()) throw CancellationException("cancelled")
                if (!replaceModelFile(part, target)) error(UiText.saveModelFailed)
                ModelPaths.rememberVerified(target, f.sha256)
                already += f.bytes
                synchronized(stateLock) {
                    if (cancelled()) throw CancellationException("cancelled")
                    _progress.value = _progress.value.copy(downloaded = already)
                }
            }
            if (cancelled()) throw CancellationException("cancelled")
            if (safMode) {
                // Hapus penanda .verified SAF lama sebelum memperbarui isi
                // folder: bila penyalinan sebagian gagal, marker tidak boleh
                // membuat campuran berkas lama/baru tampak terverifikasi.
                if (ModelPaths.safDocument(context, "qwen3-asr/.verified") != null &&
                    !ModelPaths.deleteSaf(context, "qwen3-asr/.verified")
                ) {
                    error(UiText.copyToFolderFailed)
                }
                runCatching { File(root, ".verified").delete() }
                // Salin hasil unduhan ke folder pilihan SEBELUM ditandai
                // terverifikasi/selesai; staging dibiarkan agar engine native
                // tidak menyalin ulang ~940 MB dari SAF pada sesi berikutnya.
                for (f in FILES) {
                    if (f.path in safValid) continue
                    if (cancelled()) throw CancellationException("cancelled")
                    val stagedFile = File(root, f.path)
                    if (!ModelPaths.copyToSaf(context, "qwen3-asr/${f.path}", stagedFile)) {
                        error(UiText.qwenCopyFailed(f.path))
                    }
                }
                if (cancelled()) throw CancellationException("cancelled")
                // Marker .verified SAF dibuat dari file sementara, BUKAN dari
                // root lokal yang mungkin tidak lengkap (mencegah isVerified()
                // lokal palsu saat SAF dimatikan).
                val markerTmp = File(
                    ModelPaths.internalRoot(context),
                    "qwen3-asr-verified.tmp-" + System.nanoTime()
                )
                val wrote = runCatching {
                    markerTmp.parentFile?.mkdirs()
                    FileOutputStream(markerTmp).use { out ->
                        out.write("ok".toByteArray())
                        out.flush()
                        out.fd.sync()
                    }
                    true
                }.getOrDefault(false)
                val copiedOk = wrote && ModelPaths.copyToSaf(
                    context, "qwen3-asr/.verified", markerTmp
                )
                runCatching { markerTmp.delete() }
                if (!copiedOk) error(UiText.copyToFolderFailed)
                runCatching { File(root, ".verified").delete() }
            } else {
                if (!writeMarker(root)) error(UiText.saveModelFailed)
            }
            synchronized(stateLock) {
                if (cancelled()) throw CancellationException("cancelled")
                History.prefs.update {
                    it.copy(
                        verifiedModels = it.verifiedModels + "qwen",
                        corruptModels = it.corruptModels - "qwen"
                    )
                }
                _progress.value = Progress(
                    active = false, done = true, downloaded = totalBytes
                )
            }
            true
        } catch (t: CancellationException) {
            val have = files(context).sumOf { it.have }
            synchronized(stateLock) {
                _progress.value = Progress(
                    active = false,
                    downloaded = have,
                    error = UiText.cancelled
                )
            }
            // Lempar ulang hanya bila coroutine pemanggil memang dibatalkan;
            // cancel() lewat epoch saja cukup dilaporkan sebagai false.
            if (!currentCoroutineContext().isActive) throw t
            false
        } catch (t: Throwable) {
            val have = files(context).sumOf { it.have }
            synchronized(stateLock) {
                if (cancelled()) {
                    _progress.value = Progress(
                        active = false,
                        downloaded = have,
                        error = UiText.cancelled
                    )
                } else {
                    _progress.value = Progress(
                        active = false,
                        downloaded = have,
                        error = t.message ?: UiText.qwenDownloadFailedShort
                    )
                }
            }
            false
        }
    }

    fun cancel() {
        var callToCancel: Call? = null
        synchronized(stateLock) {
            cancelEpoch.incrementAndGet()
            // Jangan timpa status selesai/idle dengan error "Dibatalkan" palsu.
            if (_progress.value.active) {
                _progress.value = _progress.value.copy(active = false, error = UiText.cancelled)
                callToCancel = activeCall.get()
            }
        }
        runCatching { callToCancel?.cancel() }
    }

    suspend fun delete(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!SessionGuard.tryEnterLocal()) return@withContext false
        try {
            val appCtx = context.applicationContext
            // Naikkan epoch hapus SEBELUM menunggu mutex: unduhan yang antre
            // dengan epoch lama ikut batal dan tidak mengunduh ulang.
            var callToCancel: Call? = null
            synchronized(stateLock) {
                deleteEpoch.incrementAndGet()
                if (_progress.value.active) {
                    cancelEpoch.incrementAndGet()
                    _progress.value = _progress.value.copy(
                        active = false, error = UiText.cancelled
                    )
                    callToCancel = activeCall.get()
                }
            }
            runCatching { callToCancel?.cancel() }
            downloadMutex.withLock { deleteLocked(appCtx) }
        } finally {
            SessionGuard.exitLocal()
        }
    }

    private fun deleteLocked(context: Context): Boolean {
        var safOk = true
        if (ModelPaths.isSafMode()) {
            FILES.forEach {
                if (ModelPaths.safDocuments(context, "qwen3-asr/${it.path}").isNotEmpty() &&
                    !ModelPaths.deleteSaf(context, "qwen3-asr/${it.path}")
                ) safOk = false
            }
            if (ModelPaths.safDocuments(context, "qwen3-asr/.verified").isNotEmpty() &&
                !ModelPaths.deleteSaf(context, "qwen3-asr/.verified")
            ) safOk = false
        }
        // Hapus dari SEMUA root kandidat (internal, folder publik, kartu SD)
        // agar tidak ada salinan 940 MB yatim di SD.
        var localOk = true
        (ModelPaths.candidates(context).map { File(it, "qwen3-asr") } + legacyDirs(context))
            .distinctBy { it.absolutePath }
            .forEach { dir ->
                if (dir.exists()) {
                    val deleted = runCatching { dir.deleteRecursively() }.getOrDefault(false)
                    if (!deleted && dir.exists()) localOk = false
                }
            }
        val ok = safOk && localOk
        if (ok) ModelPaths.clearSafValidCache()
        // Status hanya dibersihkan bila semua berkas benar-benar terhapus.
        if (ok) {
            History.prefs.update {
                it.copy(
                    verifiedModels = it.verifiedModels - "qwen",
                    corruptModels = it.corruptModels - "qwen"
                )
            }
            synchronized(stateLock) { _progress.value = Progress() }
        } else {
            synchronized(stateLock) {
                _progress.value = _progress.value.copy(
                    active = false, error = UiText.qwenDownloadFailedShort
                )
            }
        }
        return ok
    }

    fun clearMessage() {
        synchronized(stateLock) {
            if (_progress.value.active) return
            _progress.value = _progress.value.copy(done = false, error = null)
        }
    }
}

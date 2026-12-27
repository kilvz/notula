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
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import id.notula.app.core.History
import id.notula.app.core.ModelPaths
import id.notula.app.util.Hash
import id.notula.app.service.DownloadService
import java.util.concurrent.TimeUnit
import id.notula.app.core.SessionGuard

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    private var job: Job? = null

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

    fun dir(context: Context): File =
        (ModelPaths.find(context, "qwen3-asr") ?: ModelPaths.target(context, "qwen3-asr"))
            .apply { mkdirs() }

    fun legacyDirs(context: Context): List<File> = listOf(
        ModelPaths.internalRoot(context).resolve("qwen3-asr"),
        ModelPaths.publicRoot().resolve("qwen3-asr")
    ).distinctBy { it.absolutePath }

    data class FileState(val path: String, val have: Long, val need: Long)

    fun files(context: Context): List<FileState> {
        val root = dir(context)
        return FILES.map { f ->
            val file = File(root, f.path)
            FileState(f.path, if (file.exists()) file.length() else 0L, f.bytes)
        }
    }

    fun isPartial(context: Context): Boolean {
        val states = files(context)
        return states.any { it.have > 0 && it.have < (it.need * 0.95).toLong() }
    }

    fun isVerified(context: Context): Boolean = File(dir(context), ".verified").exists()

    suspend fun verify(context: Context): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val root = dir(context)
        var ok = true
        for (f in FILES) {
            val file = File(root, f.path)
            if (!file.exists() || file.length() < (f.bytes * 0.98).toLong()) {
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
            File(root, ".verified").writeText("ok")
            History.prefs.update {
                it.copy(verifiedModels = it.verifiedModels + "qwen", corruptModels = it.corruptModels - "qwen")
            }
        } else {
            runCatching { File(root, ".verified").delete() }
            History.prefs.update {
                it.copy(corruptModels = it.corruptModels + "qwen", verifiedModels = it.verifiedModels - "qwen")
            }
        }
        ok
    }

    fun isInstalled(context: Context): Boolean {
        val root = dir(context)
        return FILES.all { f ->
            val file = File(root, f.path)
            file.isFile && file.length() == f.bytes
        }
    }

    fun installedBytes(context: Context): Long {
        val root = dir(context)
        return FILES.sumOf { f -> File(root, f.path).takeIf { it.exists() }?.length() ?: 0L }
    }

    @Volatile private var cancelled = false

    fun download(context: Context) {
        DownloadService.startQwen(context)
    }

    /** Dijalankan oleh DownloadService (foreground) agar tetap hidup di latar. */
    suspend fun downloadNow(context: Context): Boolean {
        if (id.notula.app.core.SessionGuard.isBusy()) {
            _progress.value = Progress(active = false, error = id.notula.app.core.UiStrings.s366)
            return false
        }
        cancelled = false
        val root = dir(context)
        var already = 0L
        _progress.value = Progress(active = true)
        return try {
            if (History.prefs.prefs.corruptModels.contains("qwen")) {
                dir(context).deleteRecursively()
                dir(context).mkdirs()
                History.prefs.update { it.copy(corruptModels = it.corruptModels - "qwen") }
            }
            val free = context.filesDir.usableSpace
            val need = totalBytes - installedBytes(context)
            if (free < need) {
                _progress.value = Progress(
                    active = false,
                    error = UiText.storageShort(need / 1024 / 1024, free / 1024 / 1024)
                )
                return false
            }
            for (f in FILES) {
                if (cancelled) {
                    _progress.value = Progress(active = false, downloaded = installedBytes(context), error = UiText.cancelled)
                    return false
                }
                val target = File(root, f.path)
                target.parentFile?.mkdirs()
                if (target.isFile && target.length() == f.bytes && Hash.sha256(target).equals(f.sha256, ignoreCase = true)) {
                    already += target.length()
                    _progress.value = _progress.value.copy(downloaded = already)
                    continue
                }
                _progress.value = _progress.value.copy(currentFile = f.path, downloaded = already)
                val part = File(target.absolutePath + ".part")
                val have = if (part.exists()) part.length() else 0L
                val builder = Request.Builder().url("$REPO/${f.path}")
                if (have > 0) builder.header("Range", "bytes=$have-")
                client.newCall(builder.build()).execute().use { res ->
                    if (!res.isSuccessful) error(UiText.qwenDownloadFailed(f.path, res.code))
                    val body = res.body ?: error(UiText.emptyResponseFor(f.path))
                    val append = have > 0 && res.code == 206
                    val start = if (append) have else 0L
                    if (!append && part.exists()) part.delete()
                    java.io.FileOutputStream(part, append).use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(512 * 1024)
                            var read: Int
                            var sum = 0L
                            while (input.read(buf).also { read = it } > 0) {
                                if (cancelled) error(UiText.cancelled)
                                out.write(buf, 0, read)
                                sum += read
                                _progress.value = _progress.value.copy(downloaded = already + start + sum)
                            }
                        }
                    }
                }
                if (part.length() != f.bytes) error(UiText.fileIncompleteFor(f.path))
                val hash = Hash.sha256(part)
                if (hash?.equals(f.sha256, ignoreCase = true) != true) {
                    part.delete()
                    error(UiText.checksumMismatchFor(f.path))
                }
                if (target.exists()) target.delete()
                check(part.renameTo(target)) { UiText.saveModelFailed }
                already += target.length()
            }
            File(root, ".verified").writeText("ok")
            History.prefs.update {
                it.copy(verifiedModels = it.verifiedModels + "qwen", corruptModels = it.corruptModels - "qwen")
            }
            _progress.value = Progress(active = false, done = true, downloaded = totalBytes)
            true
        } catch (t: Throwable) {
            _progress.value = Progress(
                active = false,
                downloaded = installedBytes(context),
                error = t.message ?: UiText.qwenDownloadFailedShort
            )
            false
        }
    }

    fun cancel() {
        cancelled = true
        job?.cancel()
        _progress.value = _progress.value.copy(active = false, error = UiText.cancelled)
    }

    fun delete(context: Context) {
        if (SessionGuard.isBusy()) return
        dir(context).deleteRecursively()
        legacyDirs(context).forEach { runCatching { it.deleteRecursively() } }
        History.prefs.update {
            it.copy(verifiedModels = it.verifiedModels - "qwen", corruptModels = it.corruptModels - "qwen")
        }
        _progress.value = Progress()
    }

    fun clearMessage() {
        _progress.value = _progress.value.copy(done = false, error = null)
    }
}

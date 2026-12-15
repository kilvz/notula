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
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Model pengurang derau GTCRN (sherpa-onnx, 16 kHz, ±0,5 MB).
 * Diunduh sekali ke folder model Notula lalu dipakai offline.
 */
object DenoiseModel {

    const val REL = "enhance/gtcrn_simple.onnx"
    const val URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/" +
            "gtcrn_simple.onnx"
    const val EXPECTED_SIZE = 535_638L
    const val EXPECTED_SHA256 =
        "e77603ac0c23dac3227dd2d7135b3a585cbee2679048aecfa886657d3ae1b534"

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()
    private var job: Job? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun file(ctx: Context): File? =
        ModelPaths.find(ctx, REL)?.takeIf { it.length() == EXPECTED_SIZE }

    fun installed(ctx: Context): Boolean =
        if (ModelPaths.isSafMode()) {
            ModelPaths.safLength(ctx, REL) == EXPECTED_SIZE
        } else {
            file(ctx) != null
        }

    /** Model yang siap dibaca mesin native; tutup setelah selesai. */
    class Opened(val path: String, private val handle: ModelPaths.NativeHandle?) : java.io.Closeable {
        override fun close() {
            runCatching { handle?.close() }
        }
    }

    /** Buka berkas model untuk mesin native (internal maupun SAF). Pemanggil wajib menutupnya. */
    fun open(ctx: Context): Opened? {
        if (!installed(ctx)) return null
        val h = runCatching { ModelPaths.openNative(ctx, REL) }.getOrNull() ?: return null
        return Opened(h.path, h)
    }

    fun download(ctx: Context) {
        if (job?.isActive == true) return
        if (id.notula.app.core.SessionGuard.isBusy()) {
            _progress.value = Progress(active = false, error = id.notula.app.core.UiStrings.s366)
            return
        }
        job = scope.launch { run(ctx.applicationContext) }
    }

    fun cancel() {
        job?.cancel()
        _progress.value = Progress()
    }

    private fun run(ctx: Context) {
        val target = ModelPaths.target(ctx, REL)
        val part = File(target.absolutePath + ".part")
        runCatching {
            target.parentFile?.mkdirs()
            val have = if (part.exists()) part.length() else 0L
            _progress.value = Progress(active = true, downloaded = have, total = EXPECTED_SIZE)
            val req = Request.Builder().url(URL)
                .apply { if (have > 0) header("Range", "bytes=$have-") }
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error(UiText.httpDownloadFailed(res.code))
                val body = res.body ?: error(UiText.emptyResponse)
                val append = have > 0 && res.code == 206
                val start = if (append) have else 0L
                if (!append && part.exists()) part.delete()
                java.io.FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var read: Int
                        var sum = 0L
                        while (input.read(buf).also { read = it } > 0) {
                            out.write(buf, 0, read)
                            sum += read
                            _progress.value = Progress(
                                active = true, downloaded = start + sum, total = EXPECTED_SIZE
                            )
                        }
                    }
                }
            }
            if (part.length() != EXPECTED_SIZE) {
                part.delete()
                error(UiText.downloadIncomplete(part.length(), EXPECTED_SIZE))
            }
            val hash = id.notula.app.util.Hash.sha256(part)
            if (!hash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                part.delete()
                error(UiText.speakerChecksumMismatch)
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) error(UiText.saveModelFailed)
            if (ModelPaths.isSafMode()) {
                if (!ModelPaths.copyToSaf(ctx, REL, target)) {
                    error(UiText.copyToFolderFailed)
                }
                target.delete()
            }
            _progress.value = Progress(
                active = false, downloaded = EXPECTED_SIZE, total = EXPECTED_SIZE, done = true
            )
        }.onFailure { t ->
            if (t is kotlinx.coroutines.CancellationException) {
                _progress.value = Progress()
            } else {
                _progress.value = Progress(active = false, error = t.message ?: UiText.speakerDownloadFailed)
            }
        }
    }
}

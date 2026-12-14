package id.notula.app.stt

import android.content.Context
import id.notula.app.core.ModelPaths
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
 * Model speaker embedding (3D-Speaker CAM++ 16k) untuk mengenali suara siapa.
 * ±30 MB, diunduh sekali ke folder model Notula lalu dipakai offline.
 */
object SpeakerModel {

    const val REL = "speaker/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
    const val URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/" +
            "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"
    private const val EXPECTED_SIZE = 29_596_979L
    private const val EXPECTED_SHA256 =
        "98daf9bcf1c8abf3db374fec4c27a5eda7c58705bb3f180d057b085a72a88bb5"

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

    fun sizeMb(ctx: Context): Long =
        if (ModelPaths.isSafMode()) {
            ModelPaths.safLength(ctx, REL).coerceAtLeast(0L) / (1024 * 1024)
        } else {
            (ModelPaths.find(ctx, REL)?.length() ?: 0L) / (1024 * 1024)
        }

    fun download(ctx: Context) {
        if (job?.isActive == true) return
        if (id.notula.app.core.SessionGuard.isBusy()) {
            _progress.value = Progress(active = false, error = "Hentikan transkripsi dulu untuk mengunduh model.")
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
            _progress.value = Progress(active = true, downloaded = have, total = 0)
            val req = Request.Builder().url(URL)
                .apply { if (have > 0) header("Range", "bytes=$have-") }
                .build()
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) error("Unduhan gagal (HTTP ${res.code})")
                val body = res.body ?: error("Respons kosong")
                val append = have > 0 && res.code == 206
                val start = if (append) have else 0L
                if (!append && part.exists()) part.delete()
                val total = if (body.contentLength() > 0) start + body.contentLength() else 0L
                java.io.FileOutputStream(part, append).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(256 * 1024)
                        var read: Int
                        var sum = 0L
                        while (input.read(buf).also { read = it } > 0) {
                            out.write(buf, 0, read)
                            sum += read
                            _progress.value = Progress(
                                active = true, downloaded = start + sum, total = total
                            )
                        }
                    }
                }
            }
            if (part.length() != EXPECTED_SIZE) {
                part.delete()
                error("Unduhan tidak lengkap (${part.length()} dari $EXPECTED_SIZE byte). Coba lagi.")
            }
            val hash = id.notula.app.util.Hash.sha256(part)
            if (!hash.equals(EXPECTED_SHA256, ignoreCase = true)) {
                part.delete()
                error("Checksum model tidak cocok — unduhan rusak. Coba lagi.")
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) error("Gagal menyimpan model")
            if (ModelPaths.isSafMode()) {
                if (!ModelPaths.copyToSaf(ctx, REL, target)) {
                    error("Gagal menyalin model ke folder pilihan. Periksa kembali izin foldernya.")
                }
                target.delete()
            }
            _progress.value = Progress(
                active = false, downloaded = target.length(), total = target.length(), done = true
            )
        }.onFailure { t ->
            _progress.value = Progress(active = false, error = t.message ?: "Gagal mengunduh model")
        }
    }
}

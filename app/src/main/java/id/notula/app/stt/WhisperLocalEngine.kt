package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.core.LangCodes
import id.notula.app.util.AudioUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException

/** JNI bridge ke whisper.cpp. */
object WhisperLib {
    init {
        System.loadLibrary("notula_whisper")
    }

    external fun nativeInit(modelPath: String): Long
    external fun nativeTranscribe(ctx: Long, samples: FloatArray, threads: Int, language: String): String
    external fun nativeFree(ctx: Long)
}

class WhisperLocalEngine(
    private val modelPath: String,
    private val language: String,
    override val label: String = UiText.whisperLocalLabel,
    private val keepAlive: Closeable? = null
) : SttEngine {

    @Volatile private var ctx: Long = 0L
    private val mutex = Mutex()

    /** Dihentikan: transcribe yang sedang jalan membebaskan native sendiri. */
    @Volatile private var closed = false
    private var freed = false
    private val threads: Int = run {
        val cores = Runtime.getRuntime().availableProcessors()
        val totalMb = runCatching {
            val am = id.notula.app.core.AppCtx.get().getSystemService(android.app.ActivityManager::class.java)
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.totalMem / (1024 * 1024)
        }.getOrDefault(4096L)
        if (totalMb >= 6000) cores.coerceIn(2, 3) else 2
    }

    /** Muat model di awal sesi supaya ucapan pertama tidak menunggu loading. */
    override suspend fun warmUp() = withContext(Dispatchers.Default) {
        val oldPriority = android.os.Process.getThreadPriority(android.os.Process.myTid())
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        } catch (_: Throwable) {}
        try {
            mutex.withLock {
                if (closed) return@withLock
                if (ctx == 0L) {
                    ctx = openVerifiedModel()
                    if (ctx == 0L) throw IOException(UiText.whisperLoadFailed)
                }
            }
        } finally {
            try { android.os.Process.setThreadPriority(oldPriority) } catch (_: Throwable) {}
            if (closed) mutex.withLock { freeLocked() }
        }
    }

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.Default) {
            val oldPriority = android.os.Process.getThreadPriority(android.os.Process.myTid())
            // Jangan rebut CPU dengan UI; HP tetap responsif.
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            } catch (_: Throwable) {}
            try {
            mutex.withLock {
                if (closed) return@withLock ""
                if (ctx == 0L) {
                    ctx = openVerifiedModel()
                    if (ctx == 0L) throw IOException(UiText.whisperLoadFailed)
                }
                val pcm = if (sampleRate == 16000) samples else AudioUtil.resample(samples, sampleRate, 16000)
                val lang = LangCodes.whisperCode(language) ?: "auto"
                val text = WhisperLib.nativeTranscribe(ctx, AudioUtil.toFloat(pcm), threads, lang)
                clean(text)
            }
            } finally {
                try { android.os.Process.setThreadPriority(oldPriority) } catch (_: Throwable) {}
                // Sesi dihentikan saat transkripsi berjalan: model dibebaskan
                // di sini supaya close() tidak membebaskan native di tengah
                // pemakaian (dulu penyebab aplikasi hang saat menekan Stop).
                if (closed) mutex.withLock { freeLocked() }
            }
        }

    private fun openVerifiedModel(): Long {
        val file = java.io.File(modelPath)
        val known = id.notula.app.core.LocalModels.ALL.firstOrNull { it.file == file.name }
        // Custom models are explicitly imported; catalog models must match pinned hashes.
        if (known != null) {
            require(file.length() == known.bytes &&
                id.notula.app.util.Hash.sha256(file).equals(known.sha256, ignoreCase = true)) {
                UiText.checksumMismatch
            }
        } else require(file.isFile && file.length() > 5_000_000) { UiText.modelIncomplete }
        return WhisperLib.nativeInit(modelPath)
    }

    private fun clean(raw: String): String = TranscriptCleaner.clean(raw)

    override fun close() {
        if (closed) return
        closed = true
        // Tidak memblokir penghentian sesi: bila transkripsi masih berjalan,
        // pembebasan diserahkan ke transcribe (lihat finally di atas).
        if (mutex.tryLock()) {
            try {
                freeLocked()
            } finally {
                mutex.unlock()
            }
        }
    }

    /** Harus dipanggil sambil memegang [mutex]; aman dipanggil berulang. */
    private fun freeLocked() {
        if (freed) return
        freed = true
        if (ctx != 0L) {
            try { WhisperLib.nativeFree(ctx) } catch (_: Throwable) {}
            ctx = 0L
        }
        try { keepAlive?.close() } catch (_: Throwable) {}
    }
}

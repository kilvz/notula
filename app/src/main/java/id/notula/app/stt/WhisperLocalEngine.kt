package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.core.LangCodes
import id.notula.app.util.AudioUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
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

    // Path diterima sebagai byte UTF-8 standar agar path dengan karakter
    // Unicode 4-byte (di luar BMP) tidak rusak oleh Modified UTF-8 JNI.
    external fun nativeInit(modelPathUtf8: ByteArray): Long

    // Byte UTF-8 mentah, bukan String: NewStringUTF di native akan abort
    // pada byte tidak valid / karakter 4-byte dari output Whisper.
    external fun nativeTranscribe(ctx: Long, samples: FloatArray, threads: Int, language: String): ByteArray?
    external fun nativeAbort(ctx: Long)
    external fun nativeFree(ctx: Long)
}

class WhisperLocalEngine(
    private val modelPath: String,
    private val language: String,
    override val label: String = UiText.whisperLocalLabel,
    private val keepAlive: Closeable? = null
) : SttEngine {

    @Volatile private var ctx: Long = 0L
    private val ctxLock = Any()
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
        if (totalMb >= 6000) cores.coerceIn(1, 3) else cores.coerceIn(1, 2)
    }

    /**
     * Muat model di awal sesi supaya ucapan pertama tidak menunggu loading.
     * Pemuatan berkas model di Dispatchers.IO; tanpa setThreadPriority di
     * pool bersama (prioritas akan bocor ke thread pool lain saat suspend).
     */
    override suspend fun warmUp() = withContext(Dispatchers.IO) {
        try {
            mutex.withLock {
                if (closed) return@withLock
                ensureCtxLocked()
            }
        } finally {
            freeIfClosed()
        }
    }

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String {
        if (samples.isEmpty() || sampleRate <= 0) return ""
        return withContext(Dispatchers.Default) {
            try {
                if (ctx == 0L) {
                    // Pemuatan model adalah I/O berat: jangan di Default.
                    withContext(Dispatchers.IO) {
                        mutex.withLock {
                            if (closed) return@withContext
                            ensureCtxLocked()
                        }
                    }
                }
                mutex.withLock {
                    if (closed) return@withLock ""
                    ensureCtxLocked()
                    // close() bisa datang selama nativeInit(); jangan mulai
                    // inferensi baru setelah engine ditutup.
                    if (closed) return@withLock ""
                    val pcm = if (sampleRate == 16000) samples else AudioUtil.resample(samples, sampleRate, 16000)
                    val lang = LangCodes.whisperCode(language) ?: "auto"
                    val bytes = WhisperLib.nativeTranscribe(ctx, AudioUtil.toFloat(pcm), threads, lang)
                        ?: throw IOException(UiText.transcriptionFailed)
                    // Decode UTF-8 aman: byte tidak valid menjadi U+FFFD.
                    clean(String(bytes, Charsets.UTF_8))
                }
            } finally {
                // Sesi dihentikan saat transkripsi berjalan: model dibebaskan
                // di sini supaya close() tidak membebaskan native di tengah
                // pemakaian (dulu penyebab aplikasi hang saat menekan Stop).
                freeIfClosed()
            }
        }
    }

    /** Harus dipanggil sambil memegang [mutex]. */
    private fun ensureCtxLocked() {
        if (ctx != 0L) return
        // Engine yang gagal muat sudah membebaskan keepAlive; jangan coba lagi
        // dengan handle SAF yang sudah ditutup.
        if (freed) throw IOException(UiText.whisperLoadFailed)
        val modelFile = java.io.File(modelPath)
        if (modelPath.isBlank() || !modelFile.isFile || modelFile.length() <= 0L) {
            freeLocked()
            throw IOException(UiText.whisperLoadFailed)
        }
        val loaded = try {
            WhisperLib.nativeInit(modelPath.toByteArray(Charsets.UTF_8))
        } catch (t: Throwable) {
            freeLocked()
            throw t
        }
        if (loaded == 0L) {
            // Gagal muat: tutup keepAlive sekarang, jangan bocor sampai close().
            freeLocked()
            throw IOException(UiText.whisperLoadFailed)
        }
        synchronized(ctxLock) { ctx = loaded }
    }

    /**
     * Bebaskan native bila close() sudah dipanggil. NonCancellable wajib:
     * bila coroutine dibatalkan, mutex.withLock biasa di finally langsung
     * melempar CancellationException dan konteks native bocor ratusan MB.
     */
    private suspend fun freeIfClosed() {
        if (!closed) return
        withContext(NonCancellable) {
            mutex.withLock { freeLocked() }
        }
    }

    private fun clean(raw: String): String = TranscriptCleaner.clean(raw)

    override fun abort() {
        synchronized(ctxLock) {
            val current = ctx
            if (current != 0L) runCatching { WhisperLib.nativeAbort(current) }
        }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        // Minta whisper_full yang sedang berjalan berhenti lebih awal walau
        // mutex sedang dipegang transcribe() (tryLock akan gagal); pembebasan
        // native tetap dilakukan transcribe/finally setelah lock dilepas.
        abort()
        if (mutex.tryLock()) {
            try {
                freeLocked()
            } finally {
                mutex.unlock()
            }
        }
    }

    override suspend fun closeAndJoin() {
        synchronized(this) { closed = true }
        abort()
        withContext(NonCancellable) { mutex.withLock { freeLocked() } }
    }

    /** Harus dipanggil sambil memegang [mutex]; aman dipanggil berulang. */
    private fun freeLocked() {
        if (freed) return
        freed = true
        val current = synchronized(ctxLock) {
            val c = ctx
            ctx = 0L
            c
        }
        if (current != 0L) runCatching { WhisperLib.nativeFree(current) }
        runCatching { keepAlive?.close() }
    }
}

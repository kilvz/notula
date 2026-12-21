package id.notula.app.stt

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import id.notula.app.core.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Terjemahan 100% on-device via ML Kit. Jalur online (yang mengirim teks
 * transkrip lewat query GET ke layanan pihak ketiga) dihapus demi privasi;
 * teks transkrip tidak pernah meninggalkan perangkat untuk diterjemahkan.
 */
object Translator {

    private val languageId = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder()
            .setConfidenceThreshold(0.35f)
            .build()
    )

    private class CachedTranslator(val client: com.google.mlkit.nl.translate.Translator) {
        var activeCalls = 0
        var pendingClose = false
        var evicted = false
    }

    // true = accessOrder LRU.
    private val cache = LinkedHashMap<String, CachedTranslator>(16, 0.75f, true)
    private const val CACHE_LIMIT = 6

    private val NON_LATIN = Regex(
        "[\\u0400-\\u04FF\\u4E00-\\u9FFF\\u3400-\\u4DBF\\u3040-\\u30FF\\uAC00-\\uD7AF" +
            "\\u0600-\\u06FF\\u0E00-\\u0E7F\\u0900-\\u097F\\u0590-\\u05FF" +
            "\\u0370-\\u03FF\\u0980-\\u09FF\\u0B80-\\u0BFF\\u1000-\\u109F" +
            "\\u1780-\\u17FF\\u0E80-\\u0EFF\\u10A0-\\u10FF\\u0530-\\u058F]"
    )

    fun targetLabel(code: String): String = when (code) {
        "id" -> "Indonesia"
        "en" -> "English"
        "ms" -> "Melayu"
        else -> runCatching {
            java.util.Locale.forLanguageTag(code).getDisplayLanguage(java.util.Locale.ENGLISH)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: code
    }

    /** Tutup semua client ML Kit yang di-cache (mis. saat aplikasi keluar). */
    fun close() {
        synchronized(cache) {
            for (h in cache.values) {
                h.evicted = true
                if (h.activeCalls <= 0) {
                    h.pendingClose = false
                    runCatching { h.client.close() }
                } else {
                    h.pendingClose = true
                }
            }
            cache.clear()
        }
    }

    private fun acquireTranslator(key: String, source: String, target: String): CachedTranslator =
        synchronized(cache) {
            var h = cache[key]
            if (h == null) {
                h = CachedTranslator(
                    Translation.getClient(
                        TranslatorOptions.Builder()
                            .setSourceLanguage(source)
                            .setTargetLanguage(target)
                            .build()
                    )
                )
                cache[key] = h
                // Evict least-recently-used entries di atas batas.
                while (cache.size > CACHE_LIMIT) {
                    val it = cache.entries.iterator()
                    if (!it.hasNext()) break
                    val oldest = it.next()
                    if (oldest.key == key) break
                    it.remove()
                    val old = oldest.value
                    old.evicted = true
                    if (old.activeCalls <= 0) {
                        runCatching { old.client.close() }
                    } else {
                        old.pendingClose = true
                    }
                }
            }
            h.activeCalls++
            h
        }

    private fun releaseTranslator(h: CachedTranslator) {
        synchronized(cache) {
            h.activeCalls = (h.activeCalls - 1).coerceAtLeast(0)
            if (h.activeCalls == 0 && (h.pendingClose || h.evicted)) {
                h.pendingClose = false
                runCatching { h.client.close() }
            }
        }
    }

    fun needsTranslation(text: String, prefs: Prefs): Boolean {
        if (prefs.outputLanguage == "same") return false
        if (text.isBlank()) return false
        if (prefs.translateAlways) return true
        return NON_LATIN.containsMatchIn(text)
    }

    /** Kembalikan terjemahan on-device, atau teks asli bila gagal/tidak perlu. */
    suspend fun process(text: String, prefs: Prefs): String {
        if (!needsTranslation(text, prefs)) return text
        val target = prefs.outputLanguage
        return withContext(Dispatchers.Default) {
            try {
                withTimeoutOrNull(20_000) { translateOnDevice(text, target) }
                    ?.takeIf { it.isNotBlank() } ?: text
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                text
            }
        }
    }

    private suspend fun translateOnDevice(text: String, targetCode: String): String? {
        val target = TranslateLanguage.fromLanguageTag(targetCode) ?: return null
        // Prioritaskan aksara yang khas (kana/hangul/thai/ibrani); untuk
        // aksara bersama (Cyrillic/Arabic/Devanagari/Han) pakai ML Kit ID,
        // dengan heuristik aksara hanya sebagai cadangan bila ML Kit gagal.
        val scriptTag = guessScriptLanguage(text)
        // Jalankan ML Kit Language ID hanya bila aksara khas belum menentukan
        // bahasa; error/timeout Language ID jangan menggagalkan terjemahan.
        val detected = if (scriptTag != null) null else try {
            detectLanguage(text)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            debugLog("Translator") { "detectLanguage gagal: ${t.message}" }
            null
        }
        val sourceTag = scriptTag ?: detected ?: fallbackScriptLanguage(text) ?: return null
        val source = TranslateLanguage.fromLanguageTag(sourceTag) ?: return null
        if (source == target) return text

        val key = "$source>$target"
        // Cek ketersediaan model dulu: jangan menunggu 20 dtk per ucapan
        // pada jaringan seluler saat model belum terunduh.
        val remote = RemoteModelManager.getInstance()
        val targetDownloaded = runCatching {
            remote.isModelDownloaded(TranslateRemoteModel.Builder(target).build()).await()
        }.getOrNull() == true
        val sourceDownloaded = runCatching {
            remote.isModelDownloaded(TranslateRemoteModel.Builder(source).build()).await()
        }.getOrNull() == true
        // Unduhan model sumber maupun tujuan tidak boleh terjadi di jaringan
        // berbayar (metered) walau model tujuan sudah ada.
        if ((!targetDownloaded || !sourceDownloaded) && !hasUnmeteredNetwork()) return null

        val holder = acquireTranslator(key, source, target)
        val released = AtomicBoolean(false)
        fun releaseOnce() {
            if (released.compareAndSet(false, true)) releaseTranslator(holder)
        }
        var pendingTask: com.google.android.gms.tasks.Task<*>? = null
        try {
            // Unduh model sekali saja (hanya bila jaringan unmetered atau
            // sudah terunduh); setelah itu berjalan offline.
            val conditions = DownloadConditions.Builder().build()
            val downloadTask = holder.client.downloadModelIfNeeded(conditions)
            pendingTask = downloadTask
            downloadTask.await()
            val translateTask = holder.client.translate(text)
            pendingTask = translateTask
            val result = translateTask.await()
            pendingTask = null
            releaseOnce()
            return result.trim()
        } catch (e: CancellationException) {
            // Timeout/batal tidak membatalkan Task Play Services; lepas
            // referensi client setelah Task benar-benar selesai agar tidak
            // menutup native client yang masih dipakai.
            val pending = pendingTask
            if (pending != null && !pending.isComplete) {
                pending.addOnCompleteListener { releaseOnce() }
            } else {
                releaseOnce()
            }
            throw e
        } catch (t: Throwable) {
            releaseOnce()
            throw t
        }
    }

    private fun hasUnmeteredNetwork(): Boolean = runCatching {
        val ctx = id.notula.app.core.AppCtx.get()
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrDefault(false)

    private fun guessScriptLanguage(text: String): String? {
        var hasHiraganaKatakana = false
        var hasHangul = false
        var hasThai = false
        var hasHebrew = false
        for (ch in text) {
            val c = ch.code
            when (c) {
                in 0x3040..0x30FF -> hasHiraganaKatakana = true
                in 0xAC00..0xD7AF -> hasHangul = true
                in 0x0E00..0x0E7F -> hasThai = true
                in 0x0590..0x05FF -> hasHebrew = true
            }
        }
        // Kanji + kana = Jepang; jangan menunggu pemeriksaan karakter pertama.
        if (hasHiraganaKatakana) return "ja"
        if (hasHangul) return "ko"
        if (hasThai) return "th"
        if (hasHebrew) return "he"
        // Aksara Han saja, atau aksara bersama lain: biarkan ML Kit mendeteksi.
        return null
    }

    private fun fallbackScriptLanguage(text: String): String? {
        var cyrillic = false
        var arabic = false
        var devanagari = false
        var han = false
        for (ch in text) {
            when (ch.code) {
                in 0x0400..0x04FF -> cyrillic = true
                in 0x0600..0x06FF -> arabic = true
                in 0x0900..0x097F -> devanagari = true
                in 0x4E00..0x9FFF, in 0x3400..0x4DBF -> han = true
            }
        }
        return when {
            cyrillic -> "ru"
            arabic -> "ar"
            devanagari -> "hi"
            han -> "zh"
            else -> null
        }
    }

    private suspend fun detectLanguage(text: String): String? {
        val detected = languageId.identifyPossibleLanguages(text).await()
        return detected.firstOrNull { it.confidence >= 0.35f }?.languageTag
    }

    /** Bridge Task<T> Google Play Services ke coroutine. */
    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { value -> if (cont.isActive) cont.resume(value) }
            addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
            addOnCanceledListener { if (cont.isActive) cont.cancel() }
        }
}

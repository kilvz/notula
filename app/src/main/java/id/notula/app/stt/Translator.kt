package id.notula.app.stt

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import id.notula.app.core.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Terjemahan: Google Translate online (tanpa API key) bila engine
 * auto/google, lalu fallback ke ML Kit on-device (offline) sesuai pilihan.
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

    private val http = Http.client.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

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

    /** Kembalikan terjemahan, atau teks asli bila gagal/tidak perlu. */
    suspend fun process(text: String, prefs: Prefs): String {
        if (!needsTranslation(text, prefs)) return text
        val target = prefs.outputLanguage

        if (prefs.translationEngine != "mlkit") {
            googleTranslate(text, target)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (prefs.translationEngine == "google") return text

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

    /** Pecah teks panjang untuk GET di batas kata/kalimat, aman surrogate pair. */
    private fun splitForGet(text: String): List<String> {
        if (text.length <= 200) return listOf(text)
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + 200, text.length)
            if (end < text.length) {
                // Jangan memotong di tengah pasangan surrogate.
                if (end > start + 1 && Character.isHighSurrogate(text[end - 1]) &&
                    Character.isLowSurrogate(text[end])
                ) {
                    end--
                }
                // Utamakan batas kalimat lalu spasi sebelum batas 200.
                var cut = -1
                for (i in end - 1 downTo start + 1) {
                    val c = text[i]
                    if (c == '.' || c == '!' || c == '?' || c == '\n' ||
                        c == '。' || c == '！' || c == '？'
                    ) {
                        cut = i + 1
                        break
                    }
                }
                if (cut < 0) {
                    for (i in end - 1 downTo start + 1) {
                        if (text[i].isWhitespace()) {
                            cut = i + 1
                            break
                        }
                    }
                }
                if (cut > start) end = cut
            }
            if (end <= start) end = minOf(start + 1, text.length)
            out += text.substring(start, end)
            start = end
        }
        return out
    }

    /** Google Translate gratis (tanpa API key); butuh internet. */
    private suspend fun googleTranslate(text: String, targetCode: String): String? =
        withContext(Dispatchers.IO) {
            val chunks = splitForGet(text)
            if (chunks.size == 1) return@withContext googleTranslateChunk(text, targetCode)
            val out = ArrayList<String>(chunks.size)
            for (c in chunks) {
                val part = googleTranslateChunk(c, targetCode) ?: return@withContext null
                out += part
            }
            out.joinToString(" ").trim().takeIf { it.isNotBlank() }
        }

    private suspend fun googleTranslateChunk(text: String, targetCode: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val tl = URLEncoder.encode(targetCode.trim(), "UTF-8")
                val url = "https://translate.googleapis.com/translate_a/single" +
                    "?client=gtx&sl=auto&tl=$tl&dt=t&q=" + URLEncoder.encode(text, "UTF-8")
                val req = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Android) Notula")
                    .build()
                http.newCall(req).await().use { res ->
                    if (!res.isSuccessful) {
                        debugLog("Translator") { "google translate HTTP ${res.code}" }
                        return@use null
                    }
                    val body = res.body?.string().orEmpty()
                    val root = JSONArray(body)
                    val segs = root.optJSONArray(0) ?: return@use null
                    val sb = StringBuilder()
                    for (i in 0 until segs.length()) {
                        val seg = segs.optJSONArray(i) ?: continue
                        if (seg.isNull(0)) continue
                        val part = seg.optString(0)
                        if (part.isNotEmpty() && part != "null") sb.append(part)
                    }
                    sb.toString().trim().takeIf { it.isNotBlank() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                debugLog("Translator") { "google translate gagal: ${t.message}" }
                null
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
        val holder = acquireTranslator(key, source, target)
        try {
            // Unduh model sekali saja; setelah itu berjalan offline.
            val conditions = com.google.mlkit.common.model.DownloadConditions.Builder().build()
            holder.client.downloadModelIfNeeded(conditions).await()
            val result = holder.client.translate(text).await()
            return result.trim()
        } finally {
            releaseTranslator(holder)
        }
    }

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

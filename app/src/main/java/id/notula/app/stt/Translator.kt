package id.notula.app.stt

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import id.notula.app.core.Prefs
import com.google.mlkit.nl.translate.TranslateLanguage as MLTranslateLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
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

    private val cache = LinkedHashMap<String, com.google.mlkit.nl.translate.Translator>()
    private const val CACHE_LIMIT = 6

    private val http = OkHttpClient.Builder()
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
            cache.values.forEach { runCatching { it.close() } }
            cache.clear()
        }
    }

    private fun cachedTranslator(
        key: String,
        source: String,
        target: String
    ): com.google.mlkit.nl.translate.Translator = synchronized(cache) {
        cache[key]?.let { return it }
        if (cache.size >= CACHE_LIMIT) {
            val oldest = cache.entries.iterator()
            if (oldest.hasNext()) {
                val e = oldest.next()
                oldest.remove()
                runCatching { e.value.close() }
            }
        }
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(source)
                .setTargetLanguage(target)
                .build()
        ).also { cache[key] = it }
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

    /** Pecah teks panjang untuk GET agar tidak kena HTTP 414 URI Too Long. */
    private fun splitForGet(text: String): List<String> {
        if (text.length <= 200) return listOf(text)
        val out = ArrayList<String>()
        val sb = StringBuilder()
        fun flush() {
            if (sb.isNotEmpty()) {
                out += sb.toString()
                sb.clear()
            }
        }
        for (ch in text) {
            if (sb.length >= 200) flush()
            sb.append(ch)
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n' || ch == '。' || ch == '！' || ch == '？') {
                flush()
            }
        }
        flush()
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
                        val part = seg.optString(0)
                        if (part.isNotEmpty()) sb.append(part)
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
        val detected = detectLanguage(text)
        val sourceTag = scriptTag ?: detected ?: fallbackScriptLanguage(text) ?: return null
        val source = TranslateLanguage.fromLanguageTag(sourceTag) ?: return null
        if (source == target) return text

        val key = "$source>$target"
        val translator = cachedTranslator(key, source, target)
        // Unduh model sekali saja; setelah itu berjalan offline.
        val conditions = com.google.mlkit.common.model.DownloadConditions.Builder().build()
        translator.downloadModelIfNeeded(conditions).await()
        val result = translator.translate(text).await()
        return result.trim()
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

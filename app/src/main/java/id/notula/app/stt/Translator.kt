package id.notula.app.stt

import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import id.notula.app.core.Prefs
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.TimeUnit
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Terjemahan on-device memakai Google ML Kit:
 * gratis, tanpa API key, dan offline setelah model bahasa diunduh sekali (±30 MB).
 */
object Translator {

    private val languageId = LanguageIdentification.getClient(
        LanguageIdentificationOptions.Builder()
            .setConfidenceThreshold(0.35f)
            .build()
    )

    private val cache = java.util.concurrent.ConcurrentHashMap<String, com.google.mlkit.nl.translate.Translator>()

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    private val NON_LATIN = Regex(
        "[\\u0400-\\u04FF\\u4E00-\\u9FFF\\u3040-\\u30FF\\uAC00-\\uD7AF" +
            "\\u0600-\\u06FF\\u0E00-\\u0E7F\\u0900-\\u097F\\u0590-\\u05FF]"
    )

    fun targetLabel(code: String): String = when (code) {
        "id" -> "Indonesia"
        "en" -> "English"
        "ms" -> "Melayu"
        else -> "Indonesia"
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

        if (id.notula.app.core.LangCodes.cloudCode(prefs.language) == target) return text
        if (prefs.translationEngine == "google" || prefs.translationEngine == "auto") {
            googleTranslate(text, target)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        if (prefs.translationEngine == "google") return text

        return withContext(Dispatchers.Default) {
            runCatching {
                withTimeoutOrNull(20_000) { translateOnDevice(text, target) }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrNull()?.takeIf { it.isNotBlank() } ?: text
        }
    }

    /** Google Translate gratis (tanpa API key); butuh internet. */
    private suspend fun googleTranslate(text: String, targetCode: String): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "https://translate.googleapis.com/translate_a/single" +
                    "?client=gtx&sl=auto&tl=$targetCode&dt=t&q=" + URLEncoder.encode(text, "UTF-8")
                val req = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Android) Notula")
                    .build()
                http.newCall(req).awaitResponse().use { res ->
                    if (!res.isSuccessful) return@use null
                    val body = res.body?.string().orEmpty()
                    val root = JSONArray(body)
                    val segs = root.optJSONArray(0) ?: return@use null
                    val sb = StringBuilder()
                    for (i in 0 until segs.length()) {
                        val seg = segs.optJSONArray(i) ?: continue
                        val part = seg.optString(0)
                        if (part.isNotBlank()) sb.append(part)
                    }
                    sb.toString().trim().takeIf { it.isNotBlank() }
                }
            }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }.getOrNull()
        }

    private suspend fun translateOnDevice(text: String, targetCode: String): String? {
        val target = TranslateLanguage.fromLanguageTag(targetCode) ?: return null
        // Prioritaskan aksara: teks pendek sering salah dideteksi sebagai "id/en".
        val scriptTag = guessScriptLanguage(text)
        val sourceTag = scriptTag ?: detectLanguage(text) ?: return null
        val source = TranslateLanguage.fromLanguageTag(sourceTag) ?: return null
        if (source == target) return text

        val key = "$source>$target"
        val translator = cache.getOrPut(key) {
            Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
            )
        }
        // Unduh model sekali saja; setelah itu berjalan offline.
        translator.downloadModelIfNeeded().await()
        val result = translator.translate(text).await()
        return result.trim()
    }

    private fun guessScriptLanguage(text: String): String? {
        for (ch in text) {
            val c = ch.code
            return when (c) {
                in 0x4E00..0x9FFF -> "zh"
                in 0x3040..0x30FF -> "ja"
                in 0xAC00..0xD7AF -> "ko"
                in 0x0400..0x04FF -> "ru"
                in 0x0600..0x06FF -> "ar"
                in 0x0E00..0x0E7F -> "th"
                in 0x0900..0x097F -> "hi"
                in 0x0590..0x05FF -> "he"
                else -> continue
            }
        }
        return null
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

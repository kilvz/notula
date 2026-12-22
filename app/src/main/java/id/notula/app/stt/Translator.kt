package id.notula.app.stt

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import id.notula.app.core.Engine
import id.notula.app.core.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Terjemahan transkrip:
 * - "mlkit": 100% on-device via ML Kit.
 * - "google": Google Translate online (hanya teks yang dikirim, bukan audio),
 *   lalu fallback ke ML Kit on-device bila gagal/tidak tersedia.
 * Saat "Selalu terjemahkan" mati, hanya teks beraksara non-Latin (Cina, Arab,
 * dsb.) yang dikonversi ke bahasa output berhuruf Latin.
 */
object Translator {

    private val languageId by lazy {
        LanguageIdentification.getClient(
            LanguageIdentificationOptions.Builder()
                .setConfidenceThreshold(0.35f)
                .build()
        )
    }

    private class CachedTranslator(val client: com.google.mlkit.nl.translate.Translator) {
        var activeCalls = 0
        var pendingClose = false
        var evicted = false
    }

    // true = accessOrder LRU.
    private val cache = LinkedHashMap<String, CachedTranslator>(16, 0.75f, true)
    private const val CACHE_LIMIT = 6

    /** Klien khusus Google Translate online; timeout singkat agar UI tidak tertahan. */
    private val googleHttp = Http.apiClient.newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    /** Bahasa target beraksara non-Latin: jangan "konversi" teks aslinya. */
    private val NON_LATIN_TARGET_LANGS = setOf(
        "ar", "zh", "ja", "ko", "ru", "hi", "th", "he", "iw", "uk", "el", "bg",
        "sr", "fa", "ur", "bn", "ta", "te", "ml", "kn", "gu", "pa", "mr", "ne",
        "si", "my", "km", "lo", "ka", "hy", "am", "ti", "mn", "bo", "dz", "dv",
        "ps", "yi", "ji", "ug", "ks", "sd", "or", "as", "mai", "sat"
    )

    private fun isLatinScriptTarget(code: String?): Boolean {
        val base = code?.trim()?.lowercase(Locale.ROOT)
            ?.substringBefore('-')?.substringBefore('_') ?: return false
        return base !in NON_LATIN_TARGET_LANGS
    }

    private fun mlkitTag(tag: String): String {
        val v = tag.trim().lowercase(Locale.ROOT)
            .substringBefore('-').substringBefore('_')
        return when (v) {
            "fil", "tl" -> "tl"
            "in", "ind" -> "id"
            "iw" -> "he"
            "jw", "jv" -> "jv"
            else -> v
        }
    }

    private val NON_LATIN = Regex(
        "[\\u0400-\\u04FF\\u4E00-\\u9FFF\\u3400-\\u4DBF\\u3040-\\u30FF\\uAC00-\\uD7AF" +
            "\\u0600-\\u06FF\\u0E00-\\u0E7F\\u0900-\\u097F\\u0590-\\u05FF" +
            "\\u0370-\\u03FF\\u0980-\\u09FF\\u0B80-\\u0BFF\\u1000-\\u109F" +
            "\\u1780-\\u17FF\\u0E80-\\u0EFF\\u10A0-\\u10FF\\u0530-\\u058F" +
            "\\u0A00-\\u0A7F\\u0A80-\\u0AFF\\u0B00-\\u0B7F\\u0C00-\\u0C7F" +
            "\\u0C80-\\u0CFF\\u0D00-\\u0D7F\\u0D80-\\u0DFF\\u0780-\\u07BF" +
            "\\u0F00-\\u0FFF\\u1200-\\u137F]"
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

    /** Kode target efektif; "same" memakai bahasa audio eksplisit (mis. id). */
    fun targetFor(prefs: Prefs): String? = when {
        prefs.outputLanguage.trim().equals("same", ignoreCase = true) -> {
            val audio = prefs.language.trim()
            audio.takeIf { it.isNotBlank() && !it.equals("auto", true) }
        }
        else -> {
            val out = prefs.outputLanguage.trim()
            out.takeIf {
                it.isNotBlank() && !it.equals("auto", ignoreCase = true) &&
                    !it.equals("none", ignoreCase = true)
            }
        }
    }

    fun needsTranslation(text: String, prefs: Prefs): Boolean {
        if (text.isBlank()) return false
        // Mesin Gemini sudah menerjemahkan di dalam request cloud yang sama
        // saat translateTo aktif; jangan terjemahkan ulang hasilnya.
        if (prefs.engine == Engine.GEMINI &&
            prefs.translateTo.trim().let {
                it.isNotBlank() && !it.equals("none", ignoreCase = true) &&
                    !it.equals("auto", ignoreCase = true) && !it.equals("same", ignoreCase = true)
            }
        ) return false
        val nonLatin = NON_LATIN.containsMatchIn(text)
        val target = targetFor(prefs)
        // Konversi otomatis ke huruf Latin hanya bila target beraksara Latin.
        val convertNonLatin = nonLatin && isLatinScriptTarget(target)
        if (prefs.outputLanguage.trim().equals("same", ignoreCase = true)) {
            // "Sama" tetap mengubah salah deteksi non-Latin hanya bila bahasa
            // audio eksplisit memakai aksara Latin (mis. Indonesia/English).
            return convertNonLatin
        }
        if (prefs.translateAlways) return target != null
        return convertNonLatin
    }

    /** Kembalikan terjemahan, atau teks asli bila gagal/tidak perlu. */
    suspend fun process(text: String, prefs: Prefs): String {
        if (!needsTranslation(text, prefs)) return text
        val target = targetFor(prefs) ?: return text
        return withContext(Dispatchers.Default) {
            var result: String? = null
            val explicitSource = prefs.language.takeIf {
                it != "auto" && it.isNotBlank()
            }
            var detectedSource: String? = null
            if (prefs.translationEngine == "google") {
                val source = explicitSource ?: try {
                    detectLanguage(text)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    null
                }.also { detectedSource = it }
                if (source != null &&
                    mlkitTag(source) == mlkitTag(target) &&
                    !(NON_LATIN.containsMatchIn(text) && isLatinScriptTarget(target))
                ) return@withContext text
                result = try {
                    withTimeoutOrNull(20_000) {
                        googleTranslate(text, target, source)
                    }?.takeIf { it.isNotBlank() }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    null
                }
            }
            if (result == null) {
                result = try {
                    withTimeoutOrNull(20_000) {
                        translateOnDevice(text, target, explicitSource ?: detectedSource)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    null
                }
            }
            result?.takeIf { it.isNotBlank() } ?: text
        }
    }

    /** Pecah teks panjang untuk GET di batas kata/kalimat, aman surrogate pair. */
    private fun splitForGet(text: String): List<String> {
        val limit = 2000
        if (text.length <= limit) return listOf(text)
        val out = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + limit, text.length)
            if (end < text.length) {
                if (end > start + 1 && Character.isHighSurrogate(text[end - 1]) &&
                    Character.isLowSurrogate(text[end])
                ) {
                    end--
                }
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

    /** Google Translate online (tanpa API key); hanya teks yang dikirim. */
    private suspend fun googleTranslate(
        text: String,
        targetCode: String,
        sourceHint: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val chunks = splitForGet(text)
        if (chunks.size == 1) {
            return@withContext googleTranslateChunk(text, targetCode, sourceHint)
        }
        val out = ArrayList<String>(chunks.size)
        for (c in chunks) {
            val part = googleTranslateChunk(c, targetCode, sourceHint)
                ?: return@withContext null
            out += part
        }
        out.joinToString(" ").trim().takeIf { it.isNotBlank() }
    }

    private suspend fun googleTranslateChunk(
        text: String,
        targetCode: String,
        sourceHint: String? = null
    ): String? = withContext(Dispatchers.IO) {
            try {
                val sl = sourceHint?.let {
                    id.notula.app.core.LangCodes.cloudCode(it)
                } ?: "auto"
                val url = "https://translate.googleapis.com/translate_a/single"
                    .toHttpUrlOrNull()!!.newBuilder()
                    .addQueryParameter("client", "gtx")
                    .addQueryParameter("sl", sl)
                    .addQueryParameter("tl", mlkitTag(targetCode))
                    .addQueryParameter("dt", "t")
                    .build()
                // Teks transkrip dikirim lewat POST body (bukan query URL)
                // agar tidak tercatat di log proxy/server perantara.
                val form = FormBody.Builder().add("q", text).build()
                val req = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Android) Notula")
                    .post(form)
                    .build()
                googleHttp.newCall(req).await().use { res ->
                    if (!res.isSuccessful) {
                        debugLog("Translator") { "google translate HTTP ${res.code}" }
                        return@use null
                    }
                    val body = res.readBodyBounded(1024 * 1024)
                    val root = JSONArray(body)
                    val segs = root.optJSONArray(0) ?: return@use null
                    val sb = StringBuilder()
                    for (i in 0 until segs.length()) {
                        val seg = segs.optJSONArray(i) ?: continue
                        if (seg.isNull(0)) continue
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

    private suspend fun translateOnDevice(
        text: String,
        targetCode: String,
        sourceHint: String? = null
    ): String? {
        val target = TranslateLanguage.fromLanguageTag(mlkitTag(targetCode)) ?: return null
        // Bahasa audio yang dipilih eksplisit mengalahkan deteksi otomatis
        // (ucapan 1–3 kata sering salah terdeteksi sebagai "und").
        val scriptTag = if (sourceHint.isNullOrBlank()) guessScriptLanguage(text) else null
        val detected = if (!sourceHint.isNullOrBlank() || scriptTag != null) null else try {
            detectLanguage(text)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            debugLog("Translator") { "detectLanguage gagal: ${t.message}" }
            null
        }
        val sourceTag = sourceHint?.takeIf { it.isNotBlank() } ?: scriptTag ?: detected
            ?: fallbackScriptLanguage(text) ?: return null
        val source = TranslateLanguage.fromLanguageTag(mlkitTag(sourceTag)) ?: return null
        if (source == target) return text

        val key = "$source>$target"
        // Cek ketersediaan model dulu: jangan menunggu 20 dtk per ucapan
        // pada jaringan seluler saat model belum terunduh.
        val remote = RemoteModelManager.getInstance()
        suspend fun isModelDownloaded(lang: String): Boolean = try {
            remote.isModelDownloaded(TranslateRemoteModel.Builder(lang).build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        val targetDownloaded = isModelDownloaded(target)
        val sourceDownloaded = isModelDownloaded(source)
        // Snapshot sekali agar status jaringan tidak berubah di antara cek
        // unmetered dan pemasangan requireWifi().
        val netState = currentNetworkState()
        // Unduhan model sumber maupun tujuan tidak boleh terjadi di jaringan
        // berbayar (metered) walau model tujuan sudah ada.
        if ((!targetDownloaded || !sourceDownloaded) && netState == NetState.NONE) {
            return null
        }

        val holder = acquireTranslator(key, source, target)
        val released = AtomicBoolean(false)
        fun releaseOnce() {
            if (released.compareAndSet(false, true)) releaseTranslator(holder)
        }
        var pendingTask: com.google.android.gms.tasks.Task<*>? = null
        try {
            // Unduh model sekali saja (hanya bila jaringan unmetered atau
            // sudah terunduh); setelah itu berjalan offline.
            // ML Kit DownloadConditions hanya menyediakan requireWifi() (tidak
            // ada requireUnmetered): pada snapshot Wi-Fi batasan tetap berlaku
            // selama unduhan; pada snapshot unmetered non-Wi-Fi
            // (Ethernet/seluler unmetered), cek jaringan di atas pre-flight.
            val conditionsBuilder = DownloadConditions.Builder()
            if (netState == NetState.WIFI) conditionsBuilder.requireWifi()
            val downloadTask = holder.client.downloadModelIfNeeded(conditionsBuilder.build())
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

    private enum class NetState { NONE, WIFI, UNMETERED_NON_WIFI }

    private fun currentNetworkState(): NetState = runCatching {
        val ctx = id.notula.app.core.AppCtx.get()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
            ?: return NetState.NONE
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            ?: return NetState.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        ) return NetState.NONE
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            NetState.WIFI
        } else {
            NetState.UNMETERED_NON_WIFI
        }
    }.getOrDefault(NetState.NONE)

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
        return detected.firstOrNull {
            it.confidence >= 0.35f &&
                it.languageTag != LanguageIdentifier.UNDETERMINED_LANGUAGE_TAG
        }?.languageTag
    }

    /** Bridge Task<T> Google Play Services ke coroutine. */
    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { value -> if (cont.isActive) cont.resume(value) }
            addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
            addOnCanceledListener { if (cont.isActive) cont.cancel() }
        }
}

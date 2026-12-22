package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.util.AudioUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import android.util.Base64

internal fun JSONObject.optText(name: String): String =
    if (isNull(name)) "" else optString(name, "")

internal fun JSONArray.optText(index: Int): String =
    if (isNull(index)) "" else optString(index, "")

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            if (!cont.isActive) {
                response.close()
                return
            }
            cont.resume(response) { response.close() }
        }
    })
}

internal object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
            // Izinkan HTTPS->HTTPS (CDN/model), tolak downgrade HTTPS->HTTP.
            .followSslRedirects(false)
            .build()
    }

    /**
     * Klien untuk API (bukan unduhan model): redirect dimatikan agar header
     * kredensial kustom (x-goog-api-key, xi-api-key, Authorization) tidak
     * pernah diteruskan ke host lain. Model download tetap memakai [client].
     */
    val apiClient: OkHttpClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    /**
     * Endpoint kustom wajib HTTPS. Cleartext HTTP hanya diizinkan untuk
     * loopback (localhost/127.0.0.1) yang memang dikecualikan di
     * network_security_config.xml.
     */
    /** True bila URL valid dan menunjuk loopback perangkat (server lokal). */
    fun isLoopbackBaseUrl(baseUrl: String): Boolean {
        if (!isAllowedBaseUrl(baseUrl)) return false
        val host = baseUrl.trim { it == ' ' }.toHttpUrlOrNull()?.host ?: return false
        return host == "localhost" || host == "127.0.0.1" || host == "::1"
    }

    fun isAllowedBaseUrl(baseUrl: String): Boolean {
        // Trim HANYA spasi ASCII: karakter kontrol harus ditolak, bukan dibuang.
        val trimmed = baseUrl.trim { it == ' ' }
        if (trimmed.isEmpty()) return false
        if (trimmed.any { it.code < 0x20 || it.code == 0x7F }) return false
        val url = trimmed.toHttpUrlOrNull() ?: return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        if (url.scheme == "https") return true
        return url.scheme == "http" &&
            (url.host == "localhost" || url.host == "127.0.0.1" || url.host == "::1")
    }

    /** Header API key aman: tanpa newline/kontrol; karakter non-ASCII ditolak jelas. */
    fun apiKeyHeader(raw: String): String {
        val v = raw.trim { it == ' ' }
        if (v.isEmpty()) return ""
        if (v.any { it.code !in 0x21..0x7E }) throw IOException(UiText.apiKeyInvalidChars)
        return v
    }

    fun parseJsonObject(text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: Exception) {
        throw IOException(UiText.cloudBadResponse)
    }

    fun parseJsonArray(text: String): JSONArray = try {
        JSONArray(text)
    } catch (e: Exception) {
        throw IOException(UiText.cloudBadResponse)
    }

    fun requireModel(raw: String): String {
        val m = raw.trim { it == ' ' }
        if (m.isEmpty() || m.length > 160 ||
            m.any { it.code !in 0x21..0x7E }
        ) {
            throw IOException(UiText.modelNameInvalid)
        }
        return m
    }

    fun errorBody(code: Int, body: String): String {
        val cleaned = body.replace(Regex("[\u0000-\u001F\u007F]+"), " ")
        val snippet = id.notula.app.core.Diagnostics.redactSecrets(cleaned).take(220)
        return when (code) {
            401, 403 -> UiText.apiKeyRejected(code)
            402 -> UiText.quotaExhausted(code)
            429 -> UiText.tooManyRequests(code)
            in 500..599 -> UiText.serverProblem(code)
            else -> "HTTP $code · $snippet"
        }
    }
}

/** Baca body respons dengan batas byte agar respons raksasa tidak OOM. */
internal fun Response.readBodyBounded(maxBytes: Int = 4 * 1024 * 1024): String {
    val b = body ?: return ""
    val source = b.source()
    val buf = okio.Buffer()
    val limit = maxBytes.toLong()
    while (buf.size <= limit) {
        if (source.read(buf, 64L * 1024L) == -1L) break
    }
    if (buf.size > limit) throw IOException(UiText.cloudResponseTooLarge)
    return buf.readString(Charsets.UTF_8)
}

/** OpenAI, Groq, dan endpoint apa pun yang kompatibel dengan /audio/transcriptions. */
class OpenAiCompatibleEngine(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val language: String,
    override val label: String
) : SttEngine {

    override val isCloud = true

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.IO) {
            val trimmedBase = baseUrl.trim { it == ' ' }.trimEnd('/')
            val key = Http.apiKeyHeader(apiKey)
            val mdl = Http.requireModel(model)
            if (!Http.isAllowedBaseUrl(trimmedBase)) throw IOException(UiText.customUrlNeedsHttps)
            if (key.isEmpty() && !Http.isLoopbackBaseUrl(trimmedBase)) {
                throw IOException(UiText.fillApiKeyFirst(label))
            }
            val base = trimmedBase.toHttpUrlOrNull()
                ?: throw IOException(UiText.customUrlNeedsHttps)
            val endpoint = base.newBuilder().apply {
                val segs = base.pathSegments
                if (!(segs.size >= 2 && segs[segs.size - 2] == "audio" &&
                        segs[segs.size - 1] == "transcriptions")
                ) {
                    addPathSegment("audio")
                    addPathSegment("transcriptions")
                }
            }.build()
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", "chunk.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .addFormDataPart("model", mdl)
                .addFormDataPart("response_format", "json")
                .apply {
                    id.notula.app.core.LangCodes.cloudCode(language)?.let {
                        addFormDataPart("language", it)
                    }
                }
                .build()

            val req = Request.Builder()
                .url(endpoint)
                .apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }
                .post(body)
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                Http.parseJsonObject(text).optText("text").trim()
            }
        }
}

/** Model chat Gemini untuk transkripsi audio (+ terjemahan opsional). */
class GeminiEngine(
    private val apiKey: String,
    private val model: String,
    private val language: String,
    private val translateTo: String
) : SttEngine {

    override val label = "Gemini"
    override val isCloud = true

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.IO) {
            val key = Http.apiKeyHeader(apiKey)
            if (key.isEmpty()) throw IOException(UiText.fillApiKeyFirst("Gemini"))
            val mdl = Http.requireModel(model)
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val b64 = Base64.encodeToString(wav, Base64.NO_WRAP)

            val safeTranslate = translateTo.trim()
                .replace(Regex("[\r\n\u0000-\u001F]+"), " ").take(40)
            val translateKey = safeTranslate.lowercase(java.util.Locale.ROOT)
            val wantsTranslation = safeTranslate.isNotBlank() &&
                translateKey !in setOf("none", "auto", "same")
            val languageKey = language.trim().lowercase(java.util.Locale.ROOT)
            val safeLang = if (languageKey.isNotBlank() &&
                languageKey !in setOf("auto", "same")
            ) {
                (id.notula.app.core.LangCodes.qwenName(language) ?: language.trim())
                    .replace(Regex("[\r\n\u0000-\u001F]+"), " ").take(40)
            } else null
            val instruction = buildString {
                append("Transcribe the speech in this audio word for word. ")
                append("Return ONLY the transcript text, without explanation, without quotes, without speaker labels. ")
                append("If there is no clear speech, return an empty string.")
                if (!wantsTranslation) append(" Keep the original language.")
                if (safeLang != null) append(" The audio is likely in this language: $safeLang.")
                if (wantsTranslation) {
                    append(" After transcribing, translate the result into: $safeTranslate.")
                }
            }

            val payload = JSONObject().apply {
                // Instruksi sistem di systemInstruction, terpisah dari audio
                // pengguna yang tidak dipercaya (mitigasi prompt injection).
                put("systemInstruction", JSONObject().put(
                    "parts", JSONArray().put(JSONObject().put("text", instruction))
                ))
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("inline_data", JSONObject().apply {
                        put("mime_type", "audio/wav")
                        put("data", b64)
                    })))
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.0)
                    // Model thinking memakai sebagian kuota output untuk token
                    // pemikiran; beri ruang cukup agar transkrip tidak terpotong.
                    put("maxOutputTokens", 8192)
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/".toHttpUrlOrNull()!!
                .newBuilder()
                .addPathSegment("$mdl:generateContent")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", key)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                val root = Http.parseJsonObject(text)
                val blocked = root.optJSONObject("promptFeedback")
                    ?.optText("blockReason")?.takeIf { it.isNotBlank() }
                if (blocked != null) throw IOException(UiText.geminiBlocked(blocked))
                val candidates = root.optJSONArray("candidates") ?: return@use ""
                if (candidates.length() == 0) return@use ""
                val candidate = candidates.optJSONObject(0)
                val finish = candidate?.optText("finishReason").orEmpty()
                if (finish.isNotBlank() && finish != "STOP") {
                    debugLog("GeminiEngine") { "finishReason=$finish" }
                    if (finish in setOf("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT")) {
                        throw IOException(UiText.geminiBlocked(finish))
                    }
                }
                val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
                    ?: return@use ""
                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    sb.append(part.optText("text"))
                }
                val out = sb.toString().trim()
                if (finish == "MAX_TOKENS") {
                    throw IOException(UiText.geminiTruncated)
                }
                out
            }
        }
}

class ElevenLabsEngine(
    private val apiKey: String,
    private val model: String,
    private val language: String
) : SttEngine {

    override val label = "ElevenLabs Scribe"
    override val isCloud = true

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.IO) {
            val key = Http.apiKeyHeader(apiKey)
            if (key.isEmpty()) throw IOException(UiText.fillApiKeyFirst(label))
            val mdl = Http.requireModel(model)
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", "chunk.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .addFormDataPart("model_id", mdl)
                .apply {
                    id.notula.app.core.LangCodes.cloudCode(language)?.let {
                        addFormDataPart("language_code", it)
                    }
                }
                .build()

            val req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/speech-to-text")
                .header("xi-api-key", key)
                .post(body)
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                Http.parseJsonObject(text).optText("text").trim()
            }
        }
}

class DeepgramEngine(
    private val apiKey: String,
    private val model: String,
    private val language: String
) : SttEngine {

    override val label = "Deepgram Nova"
    override val isCloud = true

    override suspend fun transcribe(samples: ShortArray, sampleRate: Int): String =
        withContext(Dispatchers.IO) {
            val key = Http.apiKeyHeader(apiKey)
            if (key.isEmpty()) throw IOException(UiText.fillApiKeyFirst(label))
            val mdl = Http.requireModel(model)
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val lang = id.notula.app.core.LangCodes.cloudCode(language) ?: "multi"
            val url = "https://api.deepgram.com/v1/listen".toHttpUrlOrNull()!!
                .newBuilder()
                .addQueryParameter("model", mdl)
                .addQueryParameter("smart_format", "true")
                .addQueryParameter("punctuate", "true")
                .apply {
                    // Model enhanced menolak language=multi; biarkan auto-deteksi.
                    if (!(lang == "multi" && mdl.equals("enhanced", ignoreCase = true))) {
                        addQueryParameter("language", lang)
                    }
                }
                .build()

            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Token $key")
                .post(wav.toRequestBody("audio/wav".toMediaType()))
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                val root = Http.parseJsonObject(text)
                val channel = root.optJSONObject("results")?.optJSONArray("channels")?.optJSONObject(0)
                    ?: return@use ""
                val alt = channel.optJSONArray("alternatives")?.optJSONObject(0) ?: return@use ""
                alt.optText("transcript").trim()
            }
        }
}

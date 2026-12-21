package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.core.SessionBus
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

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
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
    fun isAllowedBaseUrl(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return false
        val url = trimmed.toHttpUrlOrNull() ?: return false
        if (url.scheme == "https") return true
        return url.scheme == "http" &&
            (url.host == "localhost" || url.host == "127.0.0.1" || url.host == "::1")
    }

    /** Header API key aman: tanpa newline/kontrol; karakter non-ASCII ditolak jelas. */
    fun apiKeyHeader(raw: String): String {
        val v = raw.trim()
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

    fun errorBody(code: Int, body: String): String {
        val snippet = body.take(220).replace("\n", " ")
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
            val trimmedBase = baseUrl.trim().trimEnd('/')
            val key = Http.apiKeyHeader(apiKey)
            val mdl = model.trim()
            if (!Http.isAllowedBaseUrl(trimmedBase)) throw IOException(UiText.customUrlNeedsHttps)
            val endpoint = trimmedBase.toHttpUrlOrNull()?.newBuilder()
                ?.addPathSegment("audio")?.addPathSegment("transcriptions")?.build()
                ?: throw IOException(UiText.customUrlNeedsHttps)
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
                .header("Authorization", "Bearer $key")
                .post(body)
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                Http.parseJsonObject(text).optString("text").trim()
            }
        }
}

/** Endpoint native /audio/transcriptions milik OpenAI memakai model chat untuk transkripsi. */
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
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val b64 = Base64.encodeToString(wav, Base64.NO_WRAP)

            val wantsTranslation = translateTo.isNotBlank() && translateTo != "none"
            val instruction = buildString {
                append("Transcribe the speech in this audio word for word. ")
                append("Return ONLY the transcript text, without explanation, without quotes, without speaker labels. ")
                if (!wantsTranslation) {
                    append("Keep the original language. If there is no clear speech, return an empty string.")
                } else {
                    append("If there is no clear speech, return an empty string.")
                }
                if (language != "auto") append(" Audio kemungkinan dalam bahasa: ${id.notula.app.core.LangCodes.qwenName(language) ?: language}.")
                if (wantsTranslation) {
                    append(" Setelah ditranskrip, terjemahkan hasilnya ke bahasa: ${translateTo.trim()}.")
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
                    put("maxOutputTokens", 2048)
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/".toHttpUrlOrNull()!!
                .newBuilder()
                .addPathSegment("${model.trim()}:generateContent")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", Http.apiKeyHeader(apiKey))
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                val root = Http.parseJsonObject(text)
                val candidates = root.optJSONArray("candidates") ?: return@use ""
                if (candidates.length() == 0) return@use ""
                val parts = candidates.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
                    ?: return@use ""
                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    sb.append(part.optString("text"))
                }
                sb.toString().trim()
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
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", "chunk.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .addFormDataPart("model_id", model.trim())
                .apply {
                    id.notula.app.core.LangCodes.cloudCode(language)?.let {
                        addFormDataPart("language_code", it)
                    }
                }
                .build()

            val req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/speech-to-text")
                .header("xi-api-key", Http.apiKeyHeader(apiKey))
                .post(body)
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                Http.parseJsonObject(text).optString("text").trim()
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
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val lang = id.notula.app.core.LangCodes.cloudCode(language) ?: "multi"
            val url = "https://api.deepgram.com/v1/listen".toHttpUrlOrNull()!!
                .newBuilder()
                .addQueryParameter("model", model.trim())
                .addQueryParameter("smart_format", "true")
                .addQueryParameter("punctuate", "true")
                .addQueryParameter("language", lang)
                .build()

            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Token ${Http.apiKeyHeader(apiKey)}")
                .post(wav.toRequestBody("audio/wav".toMediaType()))
                .build()

            Http.apiClient.newCall(req).await().use { res ->
                val text = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                val root = Http.parseJsonObject(text)
                val channel = root.optJSONObject("results")?.optJSONArray("channels")?.optJSONObject(0)
                    ?: return@use ""
                val alt = channel.optJSONArray("alternatives")?.optJSONObject(0) ?: return@use ""
                alt.optString("transcript").trim()
            }
        }
}

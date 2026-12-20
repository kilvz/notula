package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.core.SessionBus
import id.notula.app.util.AudioUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

internal object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(90, TimeUnit.SECONDS)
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
        return url.scheme == "http" && (url.host == "localhost" || url.host == "127.0.0.1")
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
            if (!Http.isAllowedBaseUrl(baseUrl)) throw IOException(UiText.customUrlNeedsHttps)
            val wav = AudioUtil.encodeWav(samples, sampleRate)
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("file", "chunk.wav", wav.toRequestBody("audio/wav".toMediaType()))
                .addFormDataPart("model", model)
                .addFormDataPart("response_format", "json")
                .apply {
                    id.notula.app.core.LangCodes.cloudCode(language)?.let {
                        addFormDataPart("language", it)
                    }
                }
                .build()

            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/audio/transcriptions")
                .header("Authorization", "Bearer $apiKey")
                .post(body)
                .build()

            Http.client.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                JSONObject(text).optString("text").trim()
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

            val instruction = buildString {
                append("Transcribe the speech in this audio word for word. ")
                append("Return ONLY the transcript text, without explanation, without quotes, without speaker labels. ")
                append("Keep the original language. If there is no clear speech, return an empty string.")
                if (language != "auto") append(" Audio kemungkinan dalam bahasa: ${id.notula.app.core.LangCodes.qwenName(language) ?: language}.")
                if (translateTo.isNotBlank() && translateTo != "none") {
                    append(" Setelah ditranskrip, terjemahkan hasilnya ke bahasa: $translateTo.")
                }
            }

            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().apply {
                        put(JSONObject().put("text", instruction))
                        put(JSONObject().put("inline_data", JSONObject().apply {
                            put("mime_type", "audio/wav")
                            put("data", b64)
                        }))
                    })
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.0)
                    put("maxOutputTokens", 2048)
                })
            }

            val req = Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()

            Http.client.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                val root = JSONObject(text)
                val candidates = root.optJSONArray("candidates") ?: return@use ""
                if (candidates.length() == 0) return@use ""
                val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
                    ?: return@use ""
                val sb = StringBuilder()
                for (i in 0 until parts.length()) {
                    sb.append(parts.getJSONObject(i).optString("text"))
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
                .addFormDataPart("model_id", model)
                .apply {
                    id.notula.app.core.LangCodes.cloudCode(language)?.let {
                        addFormDataPart("language_code", it)
                    }
                }
                .build()

            val req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/speech-to-text")
                .header("xi-api-key", apiKey)
                .post(body)
                .build()

            Http.client.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                JSONObject(text).optString("text").trim()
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
            val url = "https://api.deepgram.com/v1/listen" +
                "?model=$model&smart_format=true&punctuate=true&language=$lang"

            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Token $apiKey")
                .post(wav.toRequestBody("audio/wav".toMediaType()))
                .build()

            Http.client.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, text))
                val root = JSONObject(text)
                val channel = root.optJSONObject("results")?.optJSONArray("channels")?.optJSONObject(0)
                    ?: return@use ""
                val alt = channel.optJSONArray("alternatives")?.optJSONObject(0) ?: return@use ""
                alt.optString("transcript").trim()
            }
        }
}

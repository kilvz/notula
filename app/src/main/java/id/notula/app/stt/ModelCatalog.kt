package id.notula.app.stt

import id.notula.app.core.UiText
import id.notula.app.core.Engine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ApiModel(
    val id: String,
    val free: Boolean = false,
    val recommended: Boolean = false,
    val note: String = ""
)

/**
 * Mengambil daftar model langsung dari penyedia (bukan menebak), dengan daftar
 * cadangan yang selalu diperbarui bila permintaan gagal.
 */
object ModelCatalog {

    private val client = Http.apiClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(engine: Engine, key: String, baseUrl: String): Result<List<ApiModel>> =
        withContext(Dispatchers.IO) {
            try {
                val k = Http.apiKeyHeader(key)
                if ((engine == Engine.OPENAI || engine == Engine.GROQ) && k.isEmpty()) {
                    throw IOException(UiText.fillApiKeyFirst(UiText.engineTitle(engine)))
                }
                if (engine == Engine.CUSTOM && k.isEmpty() &&
                    !Http.isLoopbackBaseUrl(baseUrl)
                ) {
                    throw IOException(UiText.fillApiKeyFirst(UiText.engineTitle(engine)))
                }
                val list = when (engine) {
                    Engine.OPENAI -> fetchOpenAiCompatible("https://api.openai.com/v1", k)
                    Engine.GROQ -> fetchOpenAiCompatible("https://api.groq.com/openai/v1", k)
                    Engine.CUSTOM -> fetchOpenAiCompatible(
                        baseUrl.trim { it == ' ' }.trimEnd('/'), k, filterStt = false
                    )
                    Engine.GEMINI -> fetchGemini(k)
                    Engine.DEEPGRAM -> fetchDeepgram(k)
                    Engine.ELEVEN -> elevenModels()
                    else -> emptyList()
                }
                Result.success(list)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result.failure(t)
            }
        }

    private suspend fun fetchOpenAiCompatible(
        baseUrl: String,
        key: String,
        filterStt: Boolean = true
    ): List<ApiModel> {
        val trimmed = baseUrl.trim { it == ' ' }.trimEnd('/')
        if (!Http.isAllowedBaseUrl(trimmed)) throw IOException(UiText.customUrlNeedsHttps)
        val base = trimmed.toHttpUrlOrNull() ?: throw IOException(UiText.customUrlNeedsHttps)
        val url = base.newBuilder().apply {
            if (base.pathSegments.lastOrNull() != "models") addPathSegment("models")
        }.build()
        val keyHeader = Http.apiKeyHeader(key)
        val reqBuilder = Request.Builder().url(url)
        if (keyHeader.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $keyHeader")
        val req = reqBuilder.get().build()
        client.newCall(req).await().use { res ->
            val body = res.readBodyBounded()
            if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, body))
            val data = Http.parseJsonObject(body).optJSONArray("data") ?: return emptyList()
            val ids = LinkedHashSet<String>()
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optText("id").orEmpty()
                if (id.isBlank()) continue
                val lower = id.lowercase(Locale.ROOT)
                if (!filterStt || lower.contains("transcribe") || lower.contains("whisper") ||
                    lower.contains("asr") || lower.contains("speech") ||
                    lower.contains("sensevoice") || lower.contains("parakeet")
                ) ids += id
            }
            return ids.map { it.toApiModel() }
                .sortedWith(compareByDescending<ApiModel> { it.recommended }.thenByDescending { it.id })
        }
    }

    private suspend fun fetchGemini(key: String): List<ApiModel> {
        val out = ArrayList<ApiModel>()
        val keyHeader = Http.apiKeyHeader(key)
        if (keyHeader.isEmpty()) throw IOException(UiText.fillApiKeyFirst("Gemini"))
        var pageToken: String? = null
        var page = 0
        do {
            val url = "https://generativelanguage.googleapis.com/v1beta/models".toHttpUrlOrNull()!!
                .newBuilder()
                .addQueryParameter("pageSize", "100")
                .apply { pageToken?.let { addQueryParameter("pageToken", it) } }
                .build()
            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", keyHeader)
                .get()
                .build()
            val next: String?
            client.newCall(req).await().use { res ->
                val body = res.readBodyBounded()
                if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, body))
                val root = Http.parseJsonObject(body)
                val arr = root.optJSONArray("models") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val m = arr.optJSONObject(i) ?: continue
                    val name = m.optText("name").removePrefix("models/")
                    val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                    val canGenerate = (0 until methods.length()).any {
                        methods.optText(it).equals("generateContent", true)
                    }
                    if (!canGenerate) continue
                    // Hanya model audio-capable Gemini; gemma/embedding/imagen/tts
                    // menolak inline_data audio dan merusak transkripsi.
                    if (!name.startsWith("gemini")) continue
                    val lower = name.lowercase(Locale.ROOT)
                    if (lower.contains("embedding") || lower.contains("imagen") ||
                        lower.contains("veo") || lower.contains("tts") ||
                        lower.contains("aqa") || lower.contains("image") ||
                        lower.contains("live") || lower.contains("robotics") ||
                        lower.contains("computer-use") || lower.contains("deep-research")
                    ) continue
                    out += ApiModel(
                        id = name,
                        free = false,
                        recommended = name == "gemini-3-flash-preview" ||
                            name == "gemini-3-flash" ||
                            name == "gemini-3.5-flash-lite",
                        note = ""
                    )
                }
                next = root.optText("nextPageToken").takeIf { it.isNotBlank() }
            }
            pageToken = next
            page++
        } while (pageToken != null && page < 5)
        // yang paling baru & cepat di atas
        return out.distinctBy { it.id }
            .sortedWith(compareByDescending<ApiModel> { it.recommended }.thenByDescending { it.id })
    }

    private suspend fun fetchDeepgram(key: String): List<ApiModel> {
        val keyHeader = Http.apiKeyHeader(key)
        if (keyHeader.isEmpty()) throw IOException(UiText.fillApiKeyFirst("Deepgram"))
        val req = Request.Builder()
            .url("https://api.deepgram.com/v1/models")
            .header("Authorization", "Token $keyHeader")
            .get()
            .build()
        client.newCall(req).await().use { res ->
            val body = res.readBodyBounded()
            if (!res.isSuccessful) throw IOException(Http.errorBody(res.code, body))
            val root = Http.parseJsonObject(body)
            val list = root.optJSONArray("stt") ?: root.optJSONArray("models") ?: return emptyList()
            val out = ArrayList<ApiModel>()
            for (i in 0 until list.length()) {
                val obj = list.optJSONObject(i) ?: continue
                val name = obj.optText("name")
                if (name.isBlank()) continue
                out += ApiModel(
                    id = name,
                    recommended = name.startsWith("nova-3"),
                    note = UiText.noteCredit200
                )
            }
            return out.distinctBy { it.id }
                .sortedWith(compareByDescending<ApiModel> { it.recommended }.thenBy { it.id })
        }
    }

    private fun elevenModels(): List<ApiModel> = listOf(
        ApiModel("scribe_v3", recommended = true, note = UiText.noteScribeV3),
        ApiModel("scribe_v2", note = UiText.notePrevGen)
    )

    fun fallback(engine: Engine): List<ApiModel> = when (engine) {
        Engine.OPENAI -> listOf(
            ApiModel("gpt-transcribe", recommended = true, note = UiText.noteLatestPrice),
            ApiModel("gpt-4o-transcribe", note = UiText.noteGen2025),
            ApiModel("gpt-4o-mini-transcribe", note = UiText.noteCheaper)
        )
        Engine.GROQ -> listOf(
            ApiModel("whisper-large-v3-turbo", free = true, recommended = true, note = UiText.noteFree20rpm),
            ApiModel("whisper-large-v3", free = true, note = UiText.noteFreeMoreAccurate)
        )
        Engine.GEMINI -> listOf(
            ApiModel("gemini-3-flash-preview", free = true, recommended = true, note = UiText.noteLimitedFreeMultimodal),
            ApiModel("gemini-3.5-flash-lite", free = true, note = UiText.noteCheapestFastest)
        )
        Engine.ELEVEN -> elevenModels()
        Engine.DEEPGRAM -> listOf(
            ApiModel("nova-3", recommended = true, note = UiText.noteCredit200),
            ApiModel("nova-2", note = UiText.notePrevGen),
            ApiModel("enhanced")
        )
        Engine.CUSTOM -> listOf(ApiModel("whisper-1", note = UiText.noteMatchYourServer))
        else -> emptyList()
    }

    private fun String.toApiModel(): ApiModel {
        val lower = lowercase(Locale.ROOT)
        val note = when {
            lower.contains("turbo") -> UiText.noteFastEfficient
            lower.contains("mini") -> UiText.noteEconomical
            lower.contains("live") -> UiText.noteRealtimeStreamLower
            lower.contains("diarize") -> UiText.noteWithSpeakerSeparation
            else -> ""
        }
        val recommended = lower == "whisper-large-v3-turbo" ||
            lower == "gpt-transcribe" ||
            (lower.startsWith("gpt-transcribe") && !lower.contains("live"))
        return ApiModel(id = this, recommended = recommended, note = note)
    }

    @Suppress("unused")
    private fun jsonIds(arr: JSONArray): List<String> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optText("id") }
}

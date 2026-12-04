package id.notula.app.stt

import id.notula.app.core.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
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

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun fetch(engine: Engine, key: String, baseUrl: String): Result<List<ApiModel>> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (engine) {
                    Engine.OPENAI -> fetchOpenAiCompatible("https://api.openai.com/v1", key)
                    Engine.GROQ -> fetchOpenAiCompatible("https://api.groq.com/openai/v1", key)
                    Engine.CUSTOM -> fetchOpenAiCompatible(baseUrl.trimEnd('/'), key)
                    Engine.GEMINI -> fetchGemini(key)
                    Engine.DEEPGRAM -> fetchDeepgram(key)
                    Engine.ELEVEN -> elevenModels()
                    else -> emptyList()
                }.ifEmpty { fallback(engine) }
            }
        }

    private fun fetchOpenAiCompatible(baseUrl: String, key: String): List<ApiModel> {
        val req = Request.Builder()
            .url("$baseUrl/models")
            .header("Authorization", "Bearer $key")
            .get()
            .build()
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("HTTP ${res.code}: ${body.take(120)}")
            val data = JSONObject(body).optJSONArray("data") ?: return emptyList()
            val ids = ArrayList<String>()
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id").orEmpty()
                if (id.isBlank()) continue
                val lower = id.lowercase()
                if (lower.contains("transcribe") || lower.contains("whisper")) ids += id
            }
            return ids.map { it.toApiModel() }
                .sortedWith(compareByDescending<ApiModel> { it.recommended }.thenByDescending { it.id })
        }
    }

    private fun fetchGemini(key: String): List<ApiModel> {
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?key=$key&pageSize=100")
            .get()
            .build()
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("HTTP ${res.code}: ${body.take(120)}")
            val arr = JSONObject(body).optJSONArray("models") ?: return emptyList()
            val out = ArrayList<ApiModel>()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val name = m.optString("name").removePrefix("models/")
                val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                val canGenerate = (0 until methods.length()).any {
                    methods.optString(it).equals("generateContent", true)
                }
                if (!canGenerate) continue
                if (!(name.startsWith("gemini") || name.startsWith("gemma"))) continue
                out += ApiModel(
                    id = name,
                    free = true,
                    recommended = name == "gemini-3-flash-preview" ||
                        (name.contains("flash") && name.contains("3")),
                    note = "Gratis (kuota harian) · input audio"
                )
            }
            // yang paling baru & cepat di atas
            return out.sortedWith(compareByDescending<ApiModel> { it.recommended }.thenByDescending { it.id })
        }
    }

    private fun fetchDeepgram(key: String): List<ApiModel> {
        val req = Request.Builder()
            .url("https://api.deepgram.com/v1/models")
            .header("Authorization", "Token $key")
            .get()
            .build()
        client.newCall(req).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) error("HTTP ${res.code}: ${body.take(120)}")
            val root = JSONObject(body)
            val list = root.optJSONArray("stt") ?: root.optJSONArray("models") ?: return emptyList()
            val out = ArrayList<ApiModel>()
            for (i in 0 until list.length()) {
                val obj = list.optJSONObject(i) ?: continue
                val name = obj.optString("name")
                if (name.isBlank()) continue
                out += ApiModel(
                    id = name,
                    recommended = name.startsWith("nova-3"),
                    note = "Kredit $200 untuk akun baru"
                )
            }
            return out.sortedWith(compareByDescending<ApiModel> { it.recommended }.thenBy { it.id })
        }
    }

    private fun elevenModels(): List<ApiModel> = listOf(
        ApiModel("scribe_v3", recommended = true, note = "Rilis Nov 2026 · error 27% lebih rendah"),
        ApiModel("scribe_v3_live", note = "Untuk audio realtime"),
        ApiModel("scribe_v2", note = "Generasi sebelumnya")
    )

    fun fallback(engine: Engine): List<ApiModel> = when (engine) {
        Engine.OPENAI -> listOf(
            ApiModel("gpt-transcribe", recommended = true, note = "Terbaru · $0,0045/menit"),
            ApiModel("gpt-live-transcribe", note = "Untuk aliran realtime"),
            ApiModel("gpt-4o-transcribe", note = "Generasi 2025"),
            ApiModel("gpt-4o-mini-transcribe", note = "Lebih murah")
        )
        Engine.GROQ -> listOf(
            ApiModel("whisper-large-v3-turbo", free = true, recommended = true, note = "Gratis · 20 req/menit"),
            ApiModel("whisper-large-v3", free = true, note = "Gratis · sedikit lebih akurat, lebih lambat")
        )
        Engine.GEMINI -> listOf(
            ApiModel("gemini-3-flash-preview", free = true, recommended = true, note = "Gratis terbatas · audio multimodal"),
            ApiModel("gemini-2.5-flash", free = true, note = "Gratis terbatas · akan dipensiunkan"),
            ApiModel("gemini-2.5-flash-lite", free = true, note = "Paling murah & cepat")
        )
        Engine.ELEVEN -> elevenModels()
        Engine.DEEPGRAM -> listOf(
            ApiModel("nova-3", recommended = true, note = "Kredit $200 untuk akun baru"),
            ApiModel("nova-2", note = "Generasi sebelumnya"),
            ApiModel("enhanced")
        )
        Engine.CUSTOM -> listOf(ApiModel("whisper-1", note = "Sesuaikan dengan servermu"))
        else -> emptyList()
    }

    private fun String.toApiModel(): ApiModel {
        val lower = lowercase()
        val note = when {
            lower.contains("turbo") -> "Cepat & hemat"
            lower.contains("mini") -> "Ekonomis"
            lower.contains("live") -> "Aliran realtime"
            lower.contains("diarize") -> "Dengan pemisahan pembicara"
            else -> ""
        }
        val recommended = lower == "whisper-large-v3-turbo" ||
            lower == "gpt-transcribe" ||
            (lower.startsWith("gpt-transcribe") && !lower.contains("live"))
        return ApiModel(id = this, recommended = recommended, note = note)
    }

    @Suppress("unused")
    private fun jsonIds(arr: JSONArray): List<String> =
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id") }
}

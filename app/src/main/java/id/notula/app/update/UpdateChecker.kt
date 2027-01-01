package id.notula.app.update

import id.notula.app.core.UiText
import id.notula.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val version: String,
    val notes: String,
    val apkUrl: String?,
    val pageUrl: String?
)

object UpdateState {
    val available = MutableStateFlow<UpdateInfo?>(null)
    val checking = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
}

/** Cek rilis terbaru dari GitHub Releases. */
object UpdateChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun check(currentVersion: String): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        if (BuildConfig.PLAY_BUILD) return@withContext Result.success(null)
        runCatching {
            UpdateState.checking.value = true
            UpdateState.message.value = null
            val url = "https://api.github.com/repos/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Notula")
                .build()
            client.newCall(req).execute().use { res ->
                if (res.code == 404) {
                    UpdateState.message.value = UiText.updateNoRelease
                    return@use null
                }
                if (!res.isSuccessful) error("GitHub HTTP ${res.code}")
                val root = JSONObject(res.body?.string().orEmpty())
                val tag = root.optString("tag_name").removePrefix("v").removePrefix("V")
                val notes = root.optString("body").take(700)
                val page = root.optString("html_url")
                var apk: String? = null
                val assets = root.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk", true)) {
                            apk = a.optString("browser_download_url")
                            break
                        }
                    }
                }
                val newer = isNewer(tag, currentVersion)
                if (newer) {
                    val info = UpdateInfo(tag, notes, apk, page)
                    UpdateState.available.value = info
                    UpdateState.message.value = UiText.updateAvailableShort(tag)
                    info
                } else {
                    UpdateState.available.value = null
                    UpdateState.message.value = UiText.updateUpToDate(currentVersion)
                    null
                }
            }
        }.onFailure {
            UpdateState.message.value = it.message ?: UiText.updateCheckFailed
        }.also {
            UpdateState.checking.value = false
        }
    }

    fun isNewer(latest: String, current: String): Boolean {
        val cleanLatest = latest.trim().removePrefix("v").removePrefix("V")
        val cleanCurrent = current.trim().removePrefix("v").removePrefix("V")
        if (cleanLatest.isBlank()) return false
        // Only canonical numeric dotted release tags participate in update prompts.
        val numeric = Regex("^(?:0|[1-9]\\d*)(?:\\.(?:0|[1-9]\\d*))*$")
        if (!numeric.matches(cleanLatest) || !numeric.matches(cleanCurrent)) return false
        val a = cleanLatest.split('.').mapNotNull { it.toLongOrNull() }
        val b = cleanCurrent.split('.').mapNotNull { it.toLongOrNull() }
        if (a.isEmpty() || b.isEmpty() || a.size != cleanLatest.split('.').size || b.size != cleanCurrent.split('.').size) return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }
}

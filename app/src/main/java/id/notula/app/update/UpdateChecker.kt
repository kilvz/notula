package id.notula.app.update

import id.notula.app.core.UiText
import id.notula.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class UpdateInfo(
    val version: String,
    val notes: String,
    val apkUrl: String?,
    val pageUrl: String?,
    /** sha256 heksadesimal dari asset APK (bila disediakan GitHub API). */
    val apkSha256: String? = null
)

object UpdateState {
    val available = MutableStateFlow<UpdateInfo?>(null)
    val checking = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
}

/** Cek rilis terbaru dari GitHub Releases. */
object UpdateChecker {

    private val ALLOWED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "github-releases.githubusercontent.com",
        "raw.githubusercontent.com"
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Hanya izinkan URL https ke host GitHub resmi. */
    fun isSafeUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty().toHttpUrlOrNull() ?: return false
        if (u.scheme != "https") return false
        return ALLOWED_HOSTS.contains(u.host.lowercase())
    }

    private fun parseSha256(digest: String?): String? {
        val d = digest?.trim().orEmpty()
        if (!d.startsWith("sha256:", ignoreCase = true)) return null
        val hex = d.substringAfter(':').trim().lowercase()
        return hex.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }
    }

    suspend fun check(currentVersion: String): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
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
                val rawPage = root.optString("html_url")
                val page = rawPage.takeIf { isSafeUrl(it) }
                var apk: String? = null
                var sha: String? = null
                val assets = root.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        if (a.optString("name").endsWith(".apk", true)) {
                            val candidate = a.optString("browser_download_url")
                            if (isSafeUrl(candidate)) {
                                apk = candidate
                                sha = parseSha256(a.optString("digest"))
                            }
                            break
                        }
                    }
                }
                val newer = isNewer(tag, currentVersion)
                if (newer) {
                    val info = UpdateInfo(tag, notes, apk, page, sha)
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
        if (latest.isBlank()) return false
        val a = parseVersion(latest)
        val b = parseVersion(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** "1.58-beta1" / "v1.58.2+abc" -> [1, 58] / [1, 58, 2]. */
    private fun parseVersion(v: String): List<Int> {
        val core = v.trim()
            .removePrefix("v").removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        return core.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
    }
}

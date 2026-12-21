package id.notula.app.update

import id.notula.app.BuildConfig
import id.notula.app.core.UiText
import id.notula.app.stt.readBodyBounded
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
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

    private val repoPath = "/" +
        BuildConfig.GITHUB_OWNER.lowercase(Locale.ROOT) + "/" +
        BuildConfig.GITHUB_REPO.lowercase(Locale.ROOT) + "/"

    /** Hanya izinkan URL https ke host GitHub resmi (dan repo resmi di github.com/raw). */
    fun isSafeUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty().toHttpUrlOrNull() ?: return false
        if (u.scheme != "https") return false
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return false
        val host = u.host.lowercase(Locale.ROOT)
        if (!ALLOWED_HOSTS.contains(host)) return false
        if (host == "github.com" || host == "raw.githubusercontent.com") {
            return u.encodedPath.lowercase(Locale.ROOT).startsWith(repoPath)
        }
        return true
    }

    private fun parseSha256(digest: String?): String? {
        val d = digest?.trim().orEmpty()
        if (!d.startsWith("sha256:", ignoreCase = true)) return null
        val hex = d.substringAfter(':').trim().lowercase(Locale.ROOT)
        return hex.takeIf { it.length == 64 && it.all { c -> c in "0123456789abcdef" } }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: java.io.IOException) {
                if (!cont.isCancelled) cont.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                if (!cont.isActive) { response.close(); return }
                cont.resume(response) { response.close() }
            }
        })
    }

    suspend fun check(currentVersion: String): Result<UpdateInfo?> = withContext(Dispatchers.IO) {
        try {
            runCatching {
                checkInner(currentVersion)
            }.onFailure { e ->
                if (e is CancellationException) throw e
                UpdateState.message.value = e.message ?: UiText.updateCheckFailed
            }.also {
                UpdateState.checking.value = false
            }
        } catch (e: CancellationException) {
            UpdateState.checking.value = false
            throw e
        }
    }

    private suspend fun checkInner(currentVersion: String): UpdateInfo? {
            UpdateState.checking.value = true
            UpdateState.message.value = null
            val url = "https://api.github.com/repos/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases/latest"
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Notula")
                .build()
            return client.newCall(req).await().use { res ->
                if (res.code == 404) {
                    UpdateState.message.value = UiText.updateNoRelease
                    return@use null
                }
                if (!res.isSuccessful) error("GitHub HTTP ${res.code}")
                val body = res.readBodyBounded(512 * 1024)
                val root = JSONObject(body)
                val tag = root.optString("tag_name").removePrefix("v").removePrefix("V")
                val notes = root.optString("body").take(700)
                val rawPage = root.optString("html_url")
                val page = rawPage.takeIf { isSafeUrl(it) }
                var apk: String? = null
                var sha: String? = null
                var bestScore = 0 // 0 = tidak kompatibel / tidak dipilih
                val assets = root.optJSONArray("assets")
                if (assets != null) {
                    val supportedAbis = android.os.Build.SUPPORTED_ABIS
                        .filter { it.isNotBlank() }
                        .map { it.lowercase(Locale.ROOT) }
                    val abiRegex = Regex("""(^|[-_.])(arm64-v8a|armeabi-v7a|x86_64|x86)([-_.]|\.apk$)""")
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name")
                        if (!name.endsWith(".apk", true)) continue
                        val candidate = a.optString("browser_download_url")
                        if (!isSafeUrl(candidate)) continue
                        val lower = name.lowercase(Locale.ROOT)
                        // Cocokkan token ABI berbatas delimiter (x86 tidak
                        // boleh cocok dengan x86_64). ABI yang tidak didukung
                        // mendapat skor 0 dan tidak pernah dipilih.
                        val assetAbi = abiRegex.find(lower)?.groupValues?.get(2)
                        val score = if (assetAbi != null) {
                            val idx = supportedAbis.indexOf(assetAbi)
                            if (idx >= 0) 1000 - idx else 0
                        } else {
                            500 // universal / tanpa tag ABI
                        }
                        if (score > bestScore) {
                            bestScore = score
                            apk = candidate
                            sha = parseSha256(a.optString("digest"))
                        }
                    }
                }
                val comparable = currentVersion.isNotBlank() && currentVersion.any { it.isDigit() } &&
                    currentVersion != "—"
                val newer = comparable && isNewer(tag, currentVersion)
                if (newer) {
                    val info = UpdateInfo(tag, notes, apk, page, sha)
                    UpdateState.available.value = info
                    UpdateState.message.value = UiText.updateAvailableShort(tag)
                    info
                } else {
                    UpdateState.available.value = null
                    UpdateState.message.value = if (!comparable) UiText.updateUpToDate("?")
                    else UiText.updateUpToDate(currentVersion)
                    null
                }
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
        // Versi inti sama: rilis stabil lebih baru daripada pre-release.
        return !isPrerelease(latest) && isPrerelease(current)
    }

    private fun isPrerelease(v: String): Boolean =
        v.trim().substringBefore('+').contains('-')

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

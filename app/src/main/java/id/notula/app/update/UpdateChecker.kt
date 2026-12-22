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
import java.util.concurrent.atomic.AtomicBoolean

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
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val repoPath = "/" +
        BuildConfig.GITHUB_OWNER.lowercase(Locale.ROOT) + "/" +
        BuildConfig.GITHUB_REPO.lowercase(Locale.ROOT) + "/"
    private val checkGuard = AtomicBoolean(false)

    /** Hanya izinkan URL https port 443 ke host GitHub resmi (dan repo resmi di github.com/raw). */
    fun isSafeUrl(url: String?): Boolean {
        val raw = url?.trim { it == ' ' } ?: return false
        if (raw.isEmpty() || raw.any { it.code < 0x20 || it.code == 0x7F }) return false
        val rawLower = raw.lowercase(Locale.ROOT)
        if ("%2e" in rawLower || "%2f" in rawLower || "%5c" in rawLower ||
            ".." in rawLower || "\\" in raw
        ) return false
        val u = raw.toHttpUrlOrNull() ?: return false
        if (u.scheme != "https" || u.port != 443) return false
        if (u.username.isNotEmpty() || u.password.isNotEmpty()) return false
        val host = u.host.lowercase(Locale.ROOT)
        if (!ALLOWED_HOSTS.contains(host)) return false
        val enc = u.encodedPath.lowercase(Locale.ROOT)
        if ("%2e" in enc || "%2f" in enc || "%5c" in enc || "\\" in enc || ".." in enc) {
            return false
        }
        if (host == "github.com") {
            val rest = enc.removePrefix(repoPath)
            return enc.startsWith(repoPath) && rest.startsWith("releases/")
        }
        if (host == "raw.githubusercontent.com") {
            return enc.startsWith(repoPath)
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
        // Hanya satu pengecekan berjalan; panggilan kedua memakai hasil yang ada.
        if (!checkGuard.compareAndSet(false, true)) {
            return@withContext Result.success(UpdateState.available.value)
        }
        UpdateState.checking.value = true
        UpdateState.message.value = null
        try {
            Result.success(checkInner(currentVersion))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            UpdateState.message.value = t.message ?: UiText.updateCheckFailed
            Result.failure(t)
        } finally {
            UpdateState.checking.value = false
            checkGuard.set(false)
        }
    }

    private suspend fun checkInner(currentVersion: String): UpdateInfo? {
            val url = "https://api.github.com".toHttpUrlOrNull()!!.newBuilder()
                .addPathSegment("repos")
                .addPathSegment(BuildConfig.GITHUB_OWNER)
                .addPathSegment(BuildConfig.GITHUB_REPO)
                .addPathSegment("releases")
                .addPathSegment("latest")
                .build()
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Notula")
                .build()
            return client.newCall(req).await().use { res ->
                if (res.code == 404) {
                    UpdateState.available.value = null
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
                        // Lewati artefak non-rilis / varian yang salah.
                        if (Regex("""(^|[-_.])play([-_.]|$)""").containsMatchIn(lower) ||
                            Regex("""(^|[-_.])debug([-_.]|$)""").containsMatchIn(lower) ||
                            Regex("""(^|[-_.])unsigned([-_.]|$)""").containsMatchIn(lower)
                        ) continue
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

    private data class Ver(val core: List<Long>, val pre: List<String>?)

    fun isNewer(latest: String, current: String): Boolean {
        if (latest.isBlank()) return false
        val a = parseVer(latest)
        val b = parseVer(current)
        for (i in 0 until maxOf(a.core.size, b.core.size)) {
            val x = a.core.getOrElse(i) { 0L }
            val y = b.core.getOrElse(i) { 0L }
            if (x != y) return x > y
        }
        val ap = a.pre
        val bp = b.pre
        // Versi inti sama: stabil > pre-release; pre-release dibanding semver.
        if (ap == null && bp == null) return false
        if (ap == null) return true
        if (bp == null) return false
        return comparePre(ap, bp) > 0
    }

    private fun parseVer(v: String): Ver {
        val s = v.trim().removePrefix("v").removePrefix("V")
        // Wajib diawali angka versi; tag tanggal acak (mis. release-2026-12-21)
        // tidak boleh dianggap versi lebih baru dari 1.60.
        val m = Regex("""^(\d+(?:\.\d+)*)(.*)$""").matchEntire(s)
            ?: return Ver(listOf(0L), null)
        val core = m.groupValues[1].split('.').map { it.toLongOrNull() ?: Long.MAX_VALUE }
        val rest = m.groupValues[2]
        // Suffix tak dikenal (mis. "1.60abc") bukan versi semver yang sah.
        if (rest.isNotEmpty() && !rest.startsWith("-") && !rest.startsWith("+")) {
            return Ver(listOf(0L), null)
        }
        val withoutBuild = rest.substringBefore('+')
        if (withoutBuild.startsWith("-") && withoutBuild.drop(1).isBlank()) {
            return Ver(listOf(0L), null)
        }
        val preRaw = withoutBuild
            .takeIf { it.startsWith("-") }?.drop(1)?.takeIf { it.isNotBlank() }
        val pre = preRaw?.split('.', '-')?.map { it.lowercase(Locale.ROOT) }
        return Ver(core, pre)
    }

    private fun comparePre(a: List<String>, b: List<String>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrNull(i) ?: return -1
            val y = b.getOrNull(i) ?: return 1
            val c = comparePreToken(x, y)
            if (c != 0) return c
        }
        return 0
    }

    /** Bandingkan token prerelease: angka vs angka numerik (beta10 > beta2). */
    private fun comparePreToken(a: String, b: String): Int {
        val xa = Regex("""\d+|\D+""").findAll(a).map { it.value }.toList()
        val xb = Regex("""\d+|\D+""").findAll(b).map { it.value }.toList()
        for (i in 0 until maxOf(xa.size, xb.size)) {
            val x = xa.getOrNull(i) ?: return -1
            val y = xb.getOrNull(i) ?: return 1
            val xn = x.toLongOrNull()
            val yn = y.toLongOrNull()
            if (xn != null && yn != null) {
                if (xn != yn) return if (xn > yn) 1 else -1
            } else if (xn != null) return -1
            else if (yn != null) return 1
            else if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }
}

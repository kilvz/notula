package id.notula.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import id.notula.app.BuildConfig
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesDelimitedVersionsAndPrereleaseOrdering() {
        assertTrue(UpdateChecker.isNewer("1.58", "1.57"))
        assertTrue(UpdateChecker.isNewer("1.58.1", "1.58"))
        assertTrue(UpdateChecker.isNewer("1.10", "1.9"))
        assertFalse(UpdateChecker.isNewer("1.9", "1.10"))
        assertFalse(UpdateChecker.isNewer("1.57", "1.57"))
        assertFalse(UpdateChecker.isNewer("1.58-beta1", "1.58"))
        assertTrue(UpdateChecker.isNewer("1.58", "1.58-beta1"))
        assertTrue(UpdateChecker.isNewer("1.60", "1.60-beta1"))
        assertFalse(UpdateChecker.isNewer("1.60-beta1", "1.60"))
        assertTrue(UpdateChecker.isNewer("v1.60", "1.58"))
        assertTrue(UpdateChecker.isNewer("1.60-beta2", "1.60-beta1"))
        assertFalse(UpdateChecker.isNewer("release-1.61", "1.60"))
        assertFalse(UpdateChecker.isNewer("release-2026-12-21", "1.60"))
        assertFalse(UpdateChecker.isNewer("1.60-beta1", "1.60-beta2"))
        assertTrue(UpdateChecker.isNewer("1.58-rc1", "1.58-beta1"))
        assertTrue(UpdateChecker.isNewer("1.58-beta10", "1.58-beta2"))
        assertFalse(UpdateChecker.isNewer("1.58.0", "1.58"))
        assertFalse(UpdateChecker.isNewer("1.58+build2", "1.58+build1"))
        assertFalse(UpdateChecker.isNewer("", "1.0"))
        assertFalse(UpdateChecker.isNewer("v1.60", "v1.60"))
        assertFalse(UpdateChecker.isNewer("1.60abc", "1.60"))
        assertFalse(UpdateChecker.isNewer("1.58-", "1.58-beta1"))
    }

    @Test
    fun onlyAllowsHttpsGithubHosts() {
        val owner = BuildConfig.GITHUB_OWNER
        val repo = BuildConfig.GITHUB_REPO
        assertTrue(UpdateChecker.isSafeUrl("https://github.com/$owner/$repo/releases/download/v1/a.apk"))
        assertTrue(UpdateChecker.isSafeUrl("https://objects.githubusercontent.com/foo"))
        assertTrue(UpdateChecker.isSafeUrl("HTTPS://GITHUB.COM/$owner/$repo/releases/download/v1/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("http://github.com/$owner/$repo/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://evil.example.com/notula.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com.evil.example/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com@evil.example/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://user:pass@github.com/$owner/$repo/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/attacker/repo/releases/download/v1/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://raw.githubusercontent.com/attacker/repo/main/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl(null))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com:8443/$owner/$repo/releases/a.apk"))
        assertTrue(UpdateChecker.isSafeUrl("https://raw.githubusercontent.com/$owner/$repo/main/a.apk"))
        assertTrue(UpdateChecker.isSafeUrl("https://github-releases.githubusercontent.com/abc/def"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/$owner/$repo/releases/%2e%2e/issues/1"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/$owner/$repo/releases/../../other/repo/releases/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://objects.githubusercontent.com/%2E%2E/foo"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/$owner/$repo-evil/releases/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/$owner/$repo/issues/1"))
        assertFalse(UpdateChecker.isSafeUrl("https://user%40evil.com@github.com/$owner/$repo/a.apk"))
    }
}

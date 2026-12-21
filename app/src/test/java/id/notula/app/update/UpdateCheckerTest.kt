package id.notula.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
        assertTrue(UpdateChecker.isNewer("release-1.61", "1.60"))
        assertFalse(UpdateChecker.isNewer("1.60-beta1", "1.60-beta2"))
        assertTrue(UpdateChecker.isNewer("1.58-rc1", "1.58-beta1"))
        assertTrue(UpdateChecker.isNewer("1.58-beta10", "1.58-beta2"))
        assertFalse(UpdateChecker.isNewer("1.58.0", "1.58"))
        assertFalse(UpdateChecker.isNewer("1.58+build2", "1.58+build1"))
        assertFalse(UpdateChecker.isNewer("", "1.0"))
        assertFalse(UpdateChecker.isNewer("v1.60", "v1.60"))
    }

    @Test
    fun onlyAllowsHttpsGithubHosts() {
        assertTrue(UpdateChecker.isSafeUrl("https://github.com/kilvz/notula/releases/download/v1/a.apk"))
        assertTrue(UpdateChecker.isSafeUrl("https://objects.githubusercontent.com/foo"))
        assertTrue(UpdateChecker.isSafeUrl("HTTPS://GITHUB.COM/kilvz/notula/releases/download/v1/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("http://github.com/kilvz/notula/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://evil.example.com/notula.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com.evil.example/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com@evil.example/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://user:pass@github.com/kilvz/notula/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/attacker/repo/releases/download/v1/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://raw.githubusercontent.com/attacker/repo/main/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl(null))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com:8443/kilvz/notula/releases/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/kilvz/notula/%2e%2e/evil/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/kilvz/notula-evil/releases/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com/kilvz/notula/issues/1"))
        assertFalse(UpdateChecker.isSafeUrl("https://user%40evil.com@github.com/kilvz/notula/a.apk"))
    }
}

package id.notula.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesDelimitedVersionsAndIgnoresPrereleaseSuffix() {
        assertTrue(UpdateChecker.isNewer("1.58", "1.57"))
        assertTrue(UpdateChecker.isNewer("1.58.1", "1.58"))
        assertFalse(UpdateChecker.isNewer("1.57", "1.57"))
        assertFalse(UpdateChecker.isNewer("1.58-beta1", "1.58"))
        assertTrue(UpdateChecker.isNewer("v1.60", "1.58"))
    }

    @Test
    fun onlyAllowsHttpsGithubHosts() {
        assertTrue(UpdateChecker.isSafeUrl("https://github.com/kilvz/notula/releases/download/v1/a.apk"))
        assertTrue(UpdateChecker.isSafeUrl("https://objects.githubusercontent.com/foo"))
        assertFalse(UpdateChecker.isSafeUrl("http://github.com/kilvz/notula/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://evil.example.com/notula.apk"))
        assertFalse(UpdateChecker.isSafeUrl("https://github.com.evil.example/a.apk"))
        assertFalse(UpdateChecker.isSafeUrl(null))
    }
}

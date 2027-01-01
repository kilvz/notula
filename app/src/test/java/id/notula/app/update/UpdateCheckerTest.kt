package id.notula.app.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test fun numericVersionComparison() {
        assertTrue(UpdateChecker.isNewer("1.58", "1.40"))
        assertTrue(UpdateChecker.isNewer("v1.58", "1.57"))
        assertFalse(UpdateChecker.isNewer("1.57", "1.57"))
        assertFalse(UpdateChecker.isNewer("1.40", "1.58"))
        assertFalse(UpdateChecker.isNewer("1.58.0", "1.58"))
    }

    @Test fun nonNumericOrNonCanonicalReleaseTagsDoNotPrompt() {
        assertFalse(UpdateChecker.isNewer("1.58-hardening", "1.40"))
        assertFalse(UpdateChecker.isNewer("v1.58-hardening", "1.40"))
        assertFalse(UpdateChecker.isNewer("release", "1.40"))
        assertFalse(UpdateChecker.isNewer("01.58", "1.40"))
        assertFalse(UpdateChecker.isNewer("1.058", "1.40"))
        assertFalse(UpdateChecker.isNewer("1.999999999999999999999999", "1.40"))
    }
}

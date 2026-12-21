package id.notula.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogTest {
    @Test fun versionsDescending() {
        val vs = Changelog.entries.map { it.version }
        assertTrue(vs.isNotEmpty())
        for (i in 0 until vs.size - 1) {
            assertTrue(
                "versions not descending at $i: ${vs[i]} -> ${vs[i + 1]}",
                id.notula.app.update.UpdateChecker.isNewer(vs[i], vs[i + 1])
            )
        }
    }
    @Test fun noPersonalBuildMentions() {
        val all = Changelog.entries.flatMap { it.notes }.joinToString("\n").lowercase()
        assertFalse(all.contains("mocay"))
        assertFalse(all.contains("mocyn"))
    }
}

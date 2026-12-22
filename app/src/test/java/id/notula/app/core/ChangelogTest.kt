package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogTest {
    @Test fun versionsDescending() {
        val vs = Changelog.entries.map { it.version }
        assertTrue(vs.isNotEmpty())
        assertEquals(id.notula.app.BuildConfig.VERSION_NAME, vs.first())
        assertEquals("each version must appear once", vs.size, vs.toSet().size)
        for (v in listOf("1.60", "1.59", "1.58", "1.57", "1.50", "1.49", "1.48", "1.47")) {
            assertTrue("missing changelog entry $v", vs.contains(v))
        }
        for (i in 0 until vs.size - 1) {
            assertTrue(
                "versions not descending at $i: ${vs[i]} -> ${vs[i + 1]}",
                id.notula.app.update.UpdateChecker.isNewer(vs[i], vs[i + 1])
            )
        }
    }
}

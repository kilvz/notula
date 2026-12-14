package id.notula.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChangelogTest {
    @Test fun versionsDescending() {
        val vs = Changelog.entries.map { it.version }
        val parsed = vs.map { v -> v.split('.').map { it.toInt() } }
        for (i in 0 until parsed.size - 1) {
            val a = parsed[i]; val b = parsed[i + 1]
            val cmp = compareValuesBy(a, b, { it[0] }, { it[1] })
            assertTrue("versions not descending at $i: ${vs[i]} -> ${vs[i + 1]}", cmp > 0)
        }
        assertTrue(vs.isNotEmpty())
    }
    @Test fun noPersonalBuildMentions() {
        val all = Changelog.entries.flatMap { it.notes }.joinToString("\n").lowercase()
        assertFalse(all.contains("mocay"))
        assertFalse(all.contains("mocyn"))
    }
}

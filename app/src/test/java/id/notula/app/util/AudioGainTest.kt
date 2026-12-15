package id.notula.app.util

import id.notula.app.core.Prefs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AudioGainTest {
    @Test
    fun gainBoostsCutsAndClipsSafely() {
        val src = shortArrayOf(100, -100, 20_000, -20_000)
        val boosted = AudioUtil.applyGain(src, 2f)
        assertEquals(200, boosted[0].toInt())
        assertEquals(-200, boosted[1].toInt())
        assertEquals(32767, boosted[2].toInt())
        assertEquals(-32768, boosted[3].toInt())
        assertArrayEquals(src, AudioUtil.applyGain(src, 1f))
        val cut = AudioUtil.applyGain(shortArrayOf(1000), 0.5f)
        assertEquals(500, cut[0].toInt())
    }

    @Test
    fun micGainDefaultsToUnity() {
        assertEquals(1f, Prefs().micGain, 0f)
    }
}

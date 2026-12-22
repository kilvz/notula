package id.notula.app.util

import id.notula.app.core.Prefs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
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
        // Nilai non-finite diperlakukan unity tanpa mengembalikan array sumber.
        val nan = AudioUtil.applyGain(src, Float.NaN)
        assertArrayEquals(src, nan)
        assertNotSame(src, nan)
        assertArrayEquals(src, AudioUtil.applyGain(src, Float.POSITIVE_INFINITY))
        assertArrayEquals(src, AudioUtil.applyGain(src, Float.NEGATIVE_INFINITY))
        // Clamp ke 0.1..4 dan pemotongan aman.
        assertArrayEquals(shortArrayOf(100, 100), AudioUtil.applyGain(shortArrayOf(1000, 1000), 0.01f))
        assertArrayEquals(shortArrayOf(4000, 4000), AudioUtil.applyGain(shortArrayOf(1000, 1000), 100f))
        assertEquals(32767, AudioUtil.applyGain(shortArrayOf(20000), 4f)[0].toInt())
    }

    @Test
    fun micGainDefaultsToUnity() {
        assertEquals(1f, Prefs().micGain, 0f)
    }
}

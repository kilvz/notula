package id.notula.app.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBusWaveTest {
    @After fun cleanup() = SessionBus.clearWave()

    @Test
    fun waveBufferTracksLatestLevel() {
        SessionBus.clearWave()
        val out = FloatArray(8)
        SessionBus.copyWave(out, System.nanoTime())
        assertTrue(out.all { it == 0f })

        SessionBus.pushWave(2f) // clamp ke 1f
        val now = System.nanoTime()
        SessionBus.copyWave(out, now)
        assertEquals(1f, out.last(), 0.0001f)
        assertEquals(0f, out.first(), 0.0001f)
        SessionBus.pushWave(Float.NaN)
        SessionBus.copyWave(out, now + 500_000_000L)
        assertEquals(0f, out.last(), 0.0001f)
        SessionBus.pushWave(0.8f)
        SessionBus.copyWave(out, now + 500_000_000L)
        assertEquals(0.8f, out.last(), 0.0001f)
        SessionBus.pushWave(-1f)
        SessionBus.copyWave(out, now + 1_000_000_000L)
        assertEquals(0f, out.last(), 0.0001f)
        assertTrue(out.all { it.isFinite() && it in 0f..1f })

        SessionBus.clearWave()
        SessionBus.copyWave(out, System.nanoTime())
        assertTrue(out.all { it == 0f })
    }
}

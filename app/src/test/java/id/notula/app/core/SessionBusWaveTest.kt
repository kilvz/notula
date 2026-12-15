package id.notula.app.core

import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBusWaveTest {
    @Test
    fun waveBufferTracksLatestLevel() {
        SessionBus.clearWave()
        val out = FloatArray(8)
        SessionBus.copyWave(out, System.nanoTime())
        assertTrue(out.all { it == 0f })

        SessionBus.pushWave(1f)
        SessionBus.copyWave(out, System.nanoTime())
        assertTrue("newest bar should reflect the sound: ${out.last()}", out.last() > 0.5f)

        SessionBus.clearWave()
        SessionBus.copyWave(out, System.nanoTime())
        assertTrue(out.all { it == 0f })
    }
}

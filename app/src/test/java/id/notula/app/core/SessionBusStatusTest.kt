package id.notula.app.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Status sesi saat dihentikan: UI harus langsung tahu dan tidak kembali ke ERROR. */
class SessionBusStatusTest {

    @Before
    fun reset() = SessionBus.stop()

    @After
    fun tearDown() = SessionBus.stop()

    @Test
    fun stoppingIsVisibleToUi() {
        SessionBus.stop()
        SessionBus.stopping("Menghentikan…")
        assertEquals(CaptureStatus.STOPPING, SessionBus.status.value)
        assertEquals("Menghentikan…", SessionBus.statusText.value)
        assertEquals(0f, SessionBus.amplitude.value, 0f)
    }

    @Test
    fun stoppingDoesNotHideError() {
        SessionBus.fail("Model gagal dimuat")
        SessionBus.stopping("Menghentikan…")
        assertEquals(CaptureStatus.ERROR, SessionBus.status.value)
        assertEquals("Model gagal dimuat", SessionBus.statusText.value)
    }

    @Test
    fun stopAfterStoppingReturnsToIdle() {
        SessionBus.stopping("Menghentikan…")
        assertEquals(CaptureStatus.STOPPING, SessionBus.status.value)
        SessionBus.stop()
        assertEquals(CaptureStatus.IDLE, SessionBus.status.value)
        assertEquals(UiText.readyToRecord, SessionBus.statusText.value)
    }

    @Test
    fun stopWithKeepErrorDoesNotKeepStopping() {
        SessionBus.stopping("Menghentikan…")
        SessionBus.stop(keepError = true)
        assertEquals(CaptureStatus.IDLE, SessionBus.status.value)
    }

    @Test
    fun stopWithKeepErrorKeepsActualError() {
        SessionBus.fail("Model gagal dimuat")
        SessionBus.stop(keepError = true)
        assertEquals(CaptureStatus.ERROR, SessionBus.status.value)
        assertEquals("Model gagal dimuat", SessionBus.statusText.value)
        SessionBus.stop()
    }

    @Test
    fun zeroTokenIsRejectedForAsyncUpdates() {
        SessionBus.stop()
        val beforeLabel = SessionBus.engineLabel.value
        val beforeElapsed = SessionBus.elapsedMs.value
        val beforeStatusText = SessionBus.statusText.value
        SessionBus.setEngineLabel("palsu", 0L)
        SessionBus.status("palsu", 0L)
        SessionBus.setElapsed(9_999L, 0L)
        SessionBus.clearWave()
        SessionBus.pushWave(1f, 0L)
        val wave = FloatArray(4)
        SessionBus.copyWave(wave, System.nanoTime())
        assertTrue(wave.all { it == 0f })
        SessionBus.offerAmplitude(1f, 0L)
        SessionBus.setAmplitude(1f, 0L)
        assertEquals(beforeLabel, SessionBus.engineLabel.value)
        assertEquals(beforeElapsed, SessionBus.elapsedMs.value)
        assertEquals(beforeStatusText, SessionBus.statusText.value)
        assertEquals(0f, SessionBus.amplitude.value, 0f)
    }

    @Test
    fun staleStopTokenCannotInvalidateNewerSession() {
        SessionBus.stop()
        val oldToken = SessionBus.tryStartToken("lama")
        assertTrue(oldToken > 0L)
        SessionBus.stop(token = oldToken)
        val newToken = SessionBus.tryStartToken("baru")
        assertTrue(newToken > oldToken)
        // Panggilan stop usang dari sesi lama harus diabaikan.
        SessionBus.stop(token = oldToken)
        assertEquals(CaptureStatus.STARTING, SessionBus.status.value)
        SessionBus.stop()
    }

    @Test
    fun addLineReportsWhetherLineWasAppended() {
        SessionBus.stop()
        val token = SessionBus.tryStartToken("uji")
        assertTrue(token > 0L)
        SessionBus.setInterim("draf", token)
        assertFalse(SessionBus.addLine("   ", null, "uji", token = token))
        assertEquals("draf", SessionBus.interim.value)
        assertFalse(SessionBus.addLine("Halo", null, "uji", token = 0L))
        assertTrue(SessionBus.addLine("Halo dunia", null, "uji", token = token))
        assertFalse(SessionBus.addLine("system", null, "uji", token = token))
        assertFalse(SessionBus.addLine("Halo", null, "uji", token = token + 1))
        assertEquals("", SessionBus.interim.value)
        assertTrue(SessionBus.addLine("Kedua", null, "uji", audioOffsetMs = 500, token = token))
        assertTrue(SessionBus.addLine("Ketiga", null, "uji", audioOffsetMs = 100, token = token))
        assertEquals(listOf("Halo dunia", "Ketiga", "Kedua"), SessionBus.lines.value.map { it.text })
        SessionBus.stop()
        val newToken = SessionBus.tryStartToken("baru")
        assertTrue(newToken > token)
        assertFalse(SessionBus.addLine("Sesi lama", null, "uji", token = token))
        assertEquals(0, SessionBus.lines.value.size)
        SessionBus.stop()
    }
}

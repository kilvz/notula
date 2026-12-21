package id.notula.app.core

import org.junit.After
import org.junit.Assert.assertEquals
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
}

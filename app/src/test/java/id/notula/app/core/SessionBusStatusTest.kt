package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

/** Status sesi saat dihentikan: UI harus langsung tahu dan tidak kembali ke ERROR. */
class SessionBusStatusTest {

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
    fun lateCallbacksCannotOverwriteRecordingError() {
        SessionBus.start("test")
        SessionBus.running("Listening")
        SessionBus.fail("Queue full")
        SessionBus.status("Processing")
        SessionBus.running("Listening")
        assertEquals(CaptureStatus.ERROR, SessionBus.status.value)
        assertEquals("Queue full", SessionBus.statusText.value)
        SessionBus.stop()
    }

    @Test
    fun lateCallbacksCannotReopenStoppingSession() {
        SessionBus.start("test")
        SessionBus.running("Listening")
        SessionBus.stopping("Draining")
        SessionBus.status("Transcribing")
        SessionBus.running("Listening")
        assertEquals(CaptureStatus.STOPPING, SessionBus.status.value)
        assertEquals("Draining", SessionBus.statusText.value)
        SessionBus.stop()
    }

    @Test
    fun stopAfterStoppingReturnsToIdle() {
        SessionBus.stopping("Menghentikan…")
        SessionBus.stop()
        assertEquals(CaptureStatus.IDLE, SessionBus.status.value)
        assertEquals(UiText.readyToRecord, SessionBus.statusText.value)
    }
}

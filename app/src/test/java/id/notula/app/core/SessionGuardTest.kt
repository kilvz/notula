package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionGuardTest {
    @Test fun idleIsNotBusy() {
        assertFalse(SessionGuard.isBusy(CaptureStatus.IDLE, false))
    }
    @Test fun runningAndStartingAreBusy() {
        assertTrue(SessionGuard.isBusy(CaptureStatus.RUNNING, false))
        assertTrue(SessionGuard.isBusy(CaptureStatus.STARTING, false))
    }
    /** Saat Stop ditekan, sesi masih dibongkar: jangan izinkan aksi yang
     *  mengubah model/berkas sampai benar-benar selesai. */
    @Test fun stoppingIsStillBusy() {
        assertTrue(SessionGuard.isBusy(CaptureStatus.STOPPING, false))
    }
    @Test fun fileJobActiveIsBusy() {
        assertTrue(SessionGuard.isBusy(CaptureStatus.IDLE, true))
        assertFalse(SessionGuard.isBusy(CaptureStatus.ERROR, false))
    }

    @Test fun localTaskGateAcquiresAndReleases() {
        SessionBus.stop()
        try {
            assertFalse(SessionGuard.isBusy())
            assertTrue(SessionGuard.tryEnterLocal())
            assertTrue(SessionGuard.isBusy())
            assertEquals(1, SessionGuard.localCountFlow.value)
            // Tidak boleh masuk dua kali selama tugas aktif.
            assertFalse(SessionGuard.tryEnterLocal())
            assertEquals(1, SessionGuard.localCount())
            SessionGuard.exitLocal()
            assertFalse(SessionGuard.isBusy())
            assertEquals(0, SessionGuard.localCountFlow.value)
            // Exit berlebih tidak membuat hitungan negatif.
            SessionGuard.exitLocal()
            assertEquals(0, SessionGuard.localCount())
            assertFalse(SessionGuard.isBusy())
        } finally {
            SessionGuard.exitLocal()
            SessionBus.stop()
        }
    }

    @Test fun tryStartTokenRejectedWhileLocalTaskActive() {
        SessionBus.stop()
        try {
            assertTrue(SessionGuard.tryEnterLocal())
            val token = SessionBus.tryStartToken("mesin")
            assertEquals(0L, token)
            assertNotEquals(CaptureStatus.STARTING, SessionBus.status.value)
        } finally {
            SessionGuard.exitLocal()
            SessionBus.stop()
        }
    }
}

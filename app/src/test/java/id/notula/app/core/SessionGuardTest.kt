package id.notula.app.core

import org.junit.Assert.assertFalse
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
}

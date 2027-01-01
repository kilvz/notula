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

    @Test fun ownershipAndObservableStayConsistentAcrossRapidHandoff() {
        repeat(200) { i ->
            val a = "handoff-a-$i"
            val b = "handoff-b-$i"
            assertTrue(SessionGuard.acquire(a))
            assertTrue(SessionGuard.owned.value)
            assertTrue(SessionGuard.owns(a))
            assertFalse(SessionGuard.acquire(b))
            SessionGuard.release(a)
            assertFalse(SessionGuard.owned.value)
            assertFalse(SessionGuard.owns(a))
            assertTrue(SessionGuard.acquire(b))
            assertTrue(SessionGuard.owned.value)
            SessionGuard.release(b)
            assertFalse(SessionGuard.owned.value)
        }
    }

    @Test fun concurrentAcquireAllowsOnlyOneOwner() {
        val active = java.util.concurrent.atomic.AtomicInteger(0)
        val violations = java.util.concurrent.atomic.AtomicInteger(0)
        val threads = List(8) { t ->
            Thread {
                repeat(100) { i ->
                    val token = "t$t-$i"
                    if (SessionGuard.acquire(token)) {
                        if (active.incrementAndGet() != 1) violations.incrementAndGet()
                        if (!SessionGuard.owned.value) violations.incrementAndGet()
                        Thread.yield()
                        active.decrementAndGet()
                        SessionGuard.release(token)
                    }
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue(violations.get() == 0)
        assertFalse(SessionGuard.owned.value)
        assertTrue(SessionGuard.acquire("final"))
        SessionGuard.release("final")
    }
}

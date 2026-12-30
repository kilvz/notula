package id.notula.app.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.concurrent.thread

class SessionConcurrencyTest {
    @Test fun competingSoundAndTranscriptEventsAreNotLost() {
        SessionBus.clearLines()
        val words = thread {
            repeat(100) { SessionBus.addLine("word $it", null, "test", audioOffsetMs = it.toLong()) }
        }
        val sounds = thread {
            repeat(100) { SessionBus.addSound("bell $it", it.toLong()) }
        }
        words.join()
        sounds.join()
        assertEquals(200, SessionBus.lines.value.size)
        assertTrue(SessionBus.lines.value.zipWithNext().all { (a,b) -> a.offsetMs <= b.offsetMs })
        SessionBus.clearLines()
    }

    @Test fun onlyOneSessionOwnerAtATime() {
        val token = "test-live"
        assertTrue(SessionGuard.acquire(token))
        try {
            assertFalse(SessionGuard.acquire("test-file"))
        } finally {
            SessionGuard.release(token)
        }
        assertTrue(SessionGuard.acquire("test-file"))
        SessionGuard.release("test-file")
    }
}

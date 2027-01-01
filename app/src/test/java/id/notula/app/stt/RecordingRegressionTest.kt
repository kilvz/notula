package id.notula.app.stt

import id.notula.app.core.Prefs
import org.junit.Assert.*
import org.junit.Test

class RecordingRegressionTest {
    @Test fun shortFinalWordIsFlushed() {
        val vad = VadSegmenter()
        val speech = ShortArray(320) { 16000 }
        assertNull(vad.push(speech))
        assertArrayEquals(speech, vad.flush())
        assertNull(vad.flush())
    }

    @Test fun ordinaryIndonesianSpeechSurvives() {
        for (phrase in listOf("Silakan.", "Sampai jumpa.", "Terima kasih.", "Thank you.", "System.")) {
            assertEquals(phrase, TranscriptCleaner.clean(phrase))
        }
    }

    @Test fun privateDefaults() {
        assertEquals("mlkit", Prefs().translationEngine)
        assertFalse(Prefs().speakerId)
    }

    @Test fun insecureEndpointsRejected() {
        assertTrue(Http.secureUrl("https://example.org/v1").isHttps)
        assertTrue(runCatching { Http.secureUrl("http://example.org/v1") }.isFailure)
        assertTrue(runCatching { Http.secureUrl("https://user:password@example.org/v1") }.isFailure)
    }

    @Test fun markerOnlyAndBlankLinesAreNotSaved() {
        id.notula.app.core.SessionBus.clearLines()
        assertFalse(id.notula.app.core.SessionBus.addLine("[BLANK_AUDIO]", null, "test"))
        assertFalse(id.notula.app.core.SessionBus.addLine("   ", null, "test"))
        assertTrue(id.notula.app.core.SessionBus.lines.value.isEmpty())
        assertTrue(id.notula.app.core.SessionBus.addLine("Terima kasih.", null, "test"))
        assertEquals(1, id.notula.app.core.SessionBus.lines.value.size)
        id.notula.app.core.SessionBus.clearLines()
    }
}

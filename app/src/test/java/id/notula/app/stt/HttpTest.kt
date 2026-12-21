package id.notula.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpTest {
    @Test
    fun allowsCleartextOnlyForLoopback() {
        assertTrue(Http.isAllowedBaseUrl("https://api.example.com/v1"))
        assertTrue(Http.isAllowedBaseUrl("http://localhost:11434/v1"))
        assertTrue(Http.isAllowedBaseUrl("http://127.0.0.1:11434/v1"))
        assertTrue(Http.isAllowedBaseUrl("http://[::1]:11434/v1"))
        assertFalse(Http.isAllowedBaseUrl("http://192.168.1.5:11434/v1"))
        assertFalse(Http.isAllowedBaseUrl("http://example.com"))
        assertFalse(Http.isAllowedBaseUrl(""))
    }

    @Test
    fun apiKeyHeaderRejectsControlAndNonAscii() {
        assertEquals("sk-abc", Http.apiKeyHeader("  sk-abc  "))
        assertFalse(runCatching { Http.apiKeyHeader("sk\nabc") }.isSuccess)
        assertFalse(runCatching { Http.apiKeyHeader("sk-é") }.isSuccess)
    }
}

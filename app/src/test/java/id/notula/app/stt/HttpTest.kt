package id.notula.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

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
        assertFalse(Http.isAllowedBaseUrl("http://localhost.evil.com:11434"))
        assertFalse(Http.isAllowedBaseUrl("http://localhost@evil.com"))
        assertFalse(Http.isAllowedBaseUrl("http://0.0.0.0:11434"))
        // IPv4-mapped loopback dinormalisasi OkHttp ke 127.0.0.1 (tetap loopback aman).
        assertTrue(Http.isAllowedBaseUrl("http://[::ffff:127.0.0.1]:11434"))
        assertFalse(Http.isAllowedBaseUrl("file:///etc/passwd"))
        assertFalse(Http.isAllowedBaseUrl("ftp://localhost/x"))
        assertFalse(Http.isAllowedBaseUrl("http://localhost\r\n/x"))
        assertFalse(Http.isAllowedBaseUrl("http://localhost:11434/\u0000"))
        assertFalse(Http.isAllowedBaseUrl("http://localhost:11434/\r\n"))
        assertFalse(Http.isAllowedBaseUrl(" https://api.example.com/v1\n"))
        assertFalse(Http.isAllowedBaseUrl("https://user:pass@api.example.com/v1"))
    }

    @Test
    fun apiKeyHeaderRejectsControlAndNonAscii() {
        assertEquals("sk-abc", Http.apiKeyHeader("  sk-abc  "))
        assertTrue(runCatching { Http.apiKeyHeader("sk\nabc") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Http.apiKeyHeader("sk-é") }.exceptionOrNull() is IOException)
        assertEquals("", Http.apiKeyHeader("   "))
        assertTrue(runCatching { Http.apiKeyHeader("sk\t\u0000") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Http.apiKeyHeader("sk-abc\r\n") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Http.requireModel(" ") }.exceptionOrNull() is IOException)
        assertEquals("whisper-large-v3", Http.requireModel(" whisper-large-v3 "))
        assertTrue(runCatching { Http.requireModel("bad model") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Http.requireModel("model\r\n") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { Http.requireModel("model\u007F") }.exceptionOrNull() is IOException)
    }
}

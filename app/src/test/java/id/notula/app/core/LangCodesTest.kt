package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LangCodesTest {
    @Test fun whisper_basic() {
        assertEquals("id", LangCodes.whisperCode("id"))
        assertEquals("en", LangCodes.whisperCode("en"))
    }
    @Test fun whisper_autoAndSameAreNull() {
        assertNull(LangCodes.whisperCode("auto"))
        assertNull(LangCodes.whisperCode("same"))
        assertNull(LangCodes.whisperCode(""))
        assertNull(LangCodes.whisperCode(null))
    }
    @Test fun whisper_regionalAndAliases() {
        assertEquals("id", LangCodes.whisperCode("id-ID"))
        assertEquals("id", LangCodes.whisperCode("ind"))
        assertEquals("id", LangCodes.whisperCode("in"))
        assertEquals("en", LangCodes.whisperCode("eng"))
        assertEquals("en", LangCodes.whisperCode("en_US"))
    }
    @Test fun whisper_fullNames() {
        assertEquals("id", LangCodes.whisperCode("Indonesian"))
        assertEquals("su", LangCodes.whisperCode("Sundanese"))
    }
    @Test fun whisper_rejectsGarbage() {
        assertNull(LangCodes.whisperCode("12345"))
        assertNull(LangCodes.whisperCode("x"))
    }
    @Test fun qwen_names() {
        assertEquals("Indonesian", LangCodes.qwenName("id"))
        assertEquals("English", LangCodes.qwenName("en"))
        assertEquals("Javanese", LangCodes.qwenName("jv"))
        assertNull(LangCodes.qwenName("auto"))
    }
    @Test fun cloud_mapping() {
        assertEquals("tl", LangCodes.cloudCode("fil"))
        assertNull(LangCodes.cloudCode("jv"))
        assertNull(LangCodes.cloudCode("su"))
        assertEquals("id", LangCodes.cloudCode("id-ID"))
        assertNull(LangCodes.cloudCode("auto"))
    }
    @Test fun isAuto() {
        assertTrue(LangCodes.isAuto("auto"))
        assertFalse(LangCodes.isAuto("id"))
    }
    @Test fun android_locale_tags_are_full_bcp47() {
        assertEquals("id-ID", LangCodes.androidLocaleTag("id"))
        assertEquals("id-ID", LangCodes.androidLocaleTag("id-ID"))
        assertEquals("en-US", LangCodes.androidLocaleTag("en"))
        assertEquals("ms-MY", LangCodes.androidLocaleTag("ms"))
        assertEquals("jv-ID", LangCodes.androidLocaleTag("Javanese"))
        assertEquals("fil-PH", LangCodes.androidLocaleTag("fil"))
        assertEquals("zh-CN", LangCodes.androidLocaleTag("zh"))
        assertEquals("ar-SA", LangCodes.androidLocaleTag("ar"))
        assertEquals("ja-JP", LangCodes.androidLocaleTag("ja"))
        assertEquals("ko-KR", LangCodes.androidLocaleTag("ko"))
        assertEquals("su-ID", LangCodes.androidLocaleTag("su"))
        assertEquals("id-ID", LangCodes.androidLocaleTag("in"))
        assertEquals("id-ID", LangCodes.androidLocaleTag("ind"))
        assertEquals("en-US", LangCodes.androidLocaleTag("en_US"))
        val prev = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ja-JP"))
            assertEquals("ja-JP", LangCodes.androidLocaleTag("same"))
            assertEquals("ja-JP", LangCodes.androidLocaleTag("auto"))
        } finally {
            java.util.Locale.setDefault(prev)
        }
    }
    @Test fun extra_edge_cases() {
        assertNull(LangCodes.qwenName(""))
        assertNull(LangCodes.qwenName(null))
        assertEquals("Malay", LangCodes.qwenName("ms"))
        assertEquals("Sundanese", LangCodes.qwenName("su"))
        assertEquals("Filipino", LangCodes.qwenName("fil"))
        assertNull(LangCodes.cloudCode("same"))
        assertNull(LangCodes.cloudCode(""))
        assertNull(LangCodes.cloudCode(null))
        assertEquals("id", LangCodes.cloudCode("in"))
        assertEquals("en", LangCodes.cloudCode("en_US"))
        assertNull(LangCodes.cloudCode("not a language"))
        assertTrue(LangCodes.isAuto(null))
        assertTrue(LangCodes.isAuto(""))
        assertTrue(LangCodes.isAuto(" auto "))
        assertTrue(LangCodes.isAuto("same"))
        assertFalse(LangCodes.isAuto("ID"))
        assertNull(LangCodes.whisperCode("zz"))
        assertNull(LangCodes.qwenName("αβ"))
        assertEquals("Hebrew", LangCodes.qwenName("he"))
    }
}

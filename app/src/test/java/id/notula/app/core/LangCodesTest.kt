package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    @Test fun androidLocale_coversJavaneseSundaneseAndRegionalDefaults() {
        assertEquals("jv-ID", LangCodes.androidLocale("jv")?.toLanguageTag())
        assertEquals("su-ID", LangCodes.androidLocale("su")?.toLanguageTag())
        assertEquals("id-ID", LangCodes.androidLocale("id")?.toLanguageTag())
        assertEquals("en-US", LangCodes.androidLocale("en")?.toLanguageTag())
        assertEquals("fil-PH", LangCodes.androidLocale("fil")?.toLanguageTag())
        assertNull(LangCodes.androidLocale("auto"))
    }

    @Test fun isAuto() {
        org.junit.Assert.assertTrue(LangCodes.isAuto("auto"))
        org.junit.Assert.assertFalse(LangCodes.isAuto("id"))
    }
}

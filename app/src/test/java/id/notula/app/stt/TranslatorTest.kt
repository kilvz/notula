package id.notula.app.stt

import id.notula.app.core.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslatorTest {
    @Test fun alwaysOnTranslatesLatin() {
        val p = Prefs(outputLanguage = "id", translateAlways = true)
        assertTrue(Translator.needsTranslation("halo dunia", p))
    }

    @Test fun alwaysOffOnlyTranslatesNonLatin() {
        val p = Prefs(outputLanguage = "id", translateAlways = false)
        assertFalse(Translator.needsTranslation("halo dunia", p))
        assertTrue(Translator.needsTranslation("你好世界", p))
        assertTrue(Translator.needsTranslation("مرحبا", p))
    }

    @Test fun sameTargetConvertsNonLatinUsingAudioLanguage() {
        val p = Prefs(outputLanguage = "same", language = "id", translateAlways = false)
        assertEquals("id", Translator.targetFor(p))
        assertFalse(Translator.needsTranslation("halo dunia", p))
        assertTrue(Translator.needsTranslation("你好世界", p))
        assertTrue(Translator.needsTranslation("你好世界", p.copy(translateAlways = true)))
        assertNull(Translator.targetFor(p.copy(language = "auto")))
    }

    @Test fun targetForOutputLanguage() {
        val p = Prefs(outputLanguage = "en", language = "auto")
        assertEquals("en", Translator.targetFor(p))
        assertTrue(Translator.needsTranslation("你好", p.copy(translateAlways = false)))
    }
}

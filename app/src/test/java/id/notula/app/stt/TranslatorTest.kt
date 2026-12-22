package id.notula.app.stt

import id.notula.app.core.Engine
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

    @Test fun sameModeDoesNotTranslateNonLatinTargetLanguage() {
        val arabic = Prefs(outputLanguage = "same", language = "ar", translateAlways = false)
        assertFalse(Translator.needsTranslation("مرحبا بكم", arabic))
        assertFalse(Translator.needsTranslation("你好世界", arabic.copy(translateAlways = true)))
        val japanese = Prefs(outputLanguage = "same", language = "ja", translateAlways = false)
        assertFalse(Translator.needsTranslation("こんにちは", japanese))
    }

    @Test fun latinOutputStillTranslatesNonLatinEvenWhenAlwaysOff() {
        val p = Prefs(outputLanguage = "en", language = "auto", translateAlways = false)
        assertTrue(Translator.needsTranslation("你好世界", p))
    }

    @Test fun nonLatinTargetDoesNotGetLatinConversionImplicitly() {
        val arabic = Prefs(outputLanguage = "ar", language = "auto", translateAlways = false)
        assertFalse(Translator.needsTranslation("你好世界", arabic))
        assertTrue(Translator.needsTranslation("你好世界", arabic.copy(translateAlways = true)))
        val underscored = Prefs(outputLanguage = "same", language = "ar_SA", translateAlways = false)
        assertFalse(Translator.needsTranslation("مرحبا", underscored))
        assertFalse(Translator.needsTranslation("你好世界", underscored.copy(translateAlways = true)))
    }

    @Test fun targetForOutputLanguage() {
        val p = Prefs(outputLanguage = "en", language = "auto")
        assertEquals("en", Translator.targetFor(p))
        assertTrue(Translator.needsTranslation("你好", p.copy(translateAlways = false)))
        assertFalse(Translator.needsTranslation("café déjà vu", p.copy(translateAlways = false)))
        assertFalse(Translator.needsTranslation("   ", p))
        assertNull(Translator.targetFor(Prefs(outputLanguage = "")))
        assertNull(Translator.targetFor(Prefs(outputLanguage = "auto")))
        assertFalse(Translator.needsTranslation("你好", Prefs(outputLanguage = "", translateAlways = false)))
        val sameUpper = Prefs(outputLanguage = " SAME ", language = "ar", translateAlways = true)
        assertFalse(Translator.needsTranslation("你好", sameUpper))
        assertFalse(Translator.needsTranslation("مرحبا", sameUpper))
        val sameUpperLatin = sameUpper.copy(language = "en")
        assertTrue(Translator.needsTranslation("你好", sameUpperLatin))
    }

    @Test fun geminiCloudTranslationIsNotRepeatedLocally() {
        val p = Prefs(
            engine = Engine.GEMINI,
            outputLanguage = "id",
            translateTo = "Indonesia",
            translateAlways = true
        )
        assertFalse(Translator.needsTranslation("你好世界", p))
        assertFalse(Translator.needsTranslation("halo dunia", p))
        // Tanpa translateTo aktif, pembersihan non-Latin tetap berjalan.
        assertTrue(Translator.needsTranslation("你好世界", p.copy(translateTo = "")))
    }

    @Test fun crossScriptLanguagesDetectedWhenAlwaysOff() {
        val p = Prefs(outputLanguage = "id", translateAlways = false)
        assertTrue(Translator.needsTranslation("Привет мир", p))
        assertTrue(Translator.needsTranslation("สวัสดี", p))
        assertTrue(Translator.needsTranslation("こんにちは", p))
        assertTrue(Translator.needsTranslation("안녕하세요", p))
        // Output "same" tanpa bahasa audio eksplisit tidak menerjemahkan.
        val sameAuto = Prefs(outputLanguage = "same", language = "auto", translateAlways = true)
        assertFalse(Translator.needsTranslation("你好世界", sameAuto))
        assertTrue(Translator.needsTranslation("你好世界", sameAuto.copy(language = "en")))
    }
}

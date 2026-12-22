package id.notula.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Bahasa tampilan mengikuti pengaturan "App language" (prefs.uiLanguage). */
class UiLanguageTest {

    @Test
    fun uiFollowsUiLanguageSetting() {
        try {
            UiStrings.syncLanguage("id")
            assertFalse(UiStrings.isEnglish)
            assertEquals("Atur", UiStrings.s014)

            UiStrings.syncLanguage("en")
            assertTrue(UiStrings.isEnglish)
            assertEquals("Settings", UiStrings.s014)

            // Bahasa audio lain (mis. Arab) -> UI Inggris.
            UiStrings.syncLanguage("ar")
            assertTrue(UiStrings.isEnglish)

            // Normalisasi huruf besar, spasi, dan subtag region.
            UiStrings.syncLanguage(" ID ")
            assertFalse(UiStrings.isEnglish)
            UiStrings.syncLanguage("id-ID")
            assertFalse(UiStrings.isEnglish)
            UiStrings.syncLanguage("in_ID")
            assertFalse(UiStrings.isEnglish)
            UiStrings.syncLanguage("EN-us")
            assertTrue(UiStrings.isEnglish)
        } finally {
            UiStrings.syncLanguage("auto")
            UiStrings.refreshLocale()
        }
    }

    @Test
    fun soundLabelsFollowOutputLanguage() {
        assertEquals("id", UiText.soundLabelLanguage(Prefs(outputLanguage = "id")))
        assertEquals("en", UiText.soundLabelLanguage(Prefs(outputLanguage = "en")))
        assertEquals("en", UiText.soundLabelLanguage(Prefs(outputLanguage = "ms")))
        // "same" -> ikut bahasa audio
        assertEquals("id", UiText.soundLabelLanguage(Prefs(outputLanguage = "same", language = "id")))
        assertEquals("en", UiText.soundLabelLanguage(Prefs(outputLanguage = "same", language = "en")))
    }

    @Test
    fun soundLabelLanguageUsesRootLocale() {
        val prev = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals("id", UiText.soundLabelLanguage(Prefs(outputLanguage = "ID")))
            assertEquals("id", UiText.soundLabelLanguage(Prefs(outputLanguage = "in_ID")))
            assertEquals("en", UiText.soundLabelLanguage(Prefs(outputLanguage = "same", language = "auto")))
        } finally {
            java.util.Locale.setDefault(prev)
        }
    }

    @Test
    fun autoFallsBackToDeviceLocale() {
        val prev = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("id-ID"))
            UiStrings.syncLanguage("auto")
            UiStrings.refreshLocale()
            assertFalse(UiStrings.isEnglish)

            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("en-US"))
            UiStrings.refreshLocale() // dipanggil MainActivity.onResume saat locale berubah
            assertTrue(UiStrings.isEnglish)
        } finally {
            java.util.Locale.setDefault(prev)
            UiStrings.syncLanguage("auto")
            UiStrings.refreshLocale()
        }
    }
}

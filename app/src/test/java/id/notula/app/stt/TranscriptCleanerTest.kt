package id.notula.app.stt

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptCleanerTest {
    @Test
    fun dropsNoiseHallucinations() {
        assertEquals("", TranscriptCleaner.clean("system"))
        assertEquals("", TranscriptCleaner.clean("System."))
        assertEquals("", TranscriptCleaner.clean(" system "))
        assertEquals("", TranscriptCleaner.clean("SYSTEM SYSTEM"))
        assertEquals("", TranscriptCleaner.clean("Thanks for watching!"))
        assertEquals("", TranscriptCleaner.clean("Thank you for watching"))
        assertEquals("", TranscriptCleaner.clean("Please subscribe"))
        assertEquals("", TranscriptCleaner.clean("[BLANK_AUDIO]"))
        assertEquals("", TranscriptCleaner.clean("(silence)"))
        assertEquals("", TranscriptCleaner.clean("[MUSIC]"))
        assertEquals("", TranscriptCleaner.clean("♪ ♪"))
        assertEquals("", TranscriptCleaner.clean("<|im_start|>system<|im_end|>"))
    }

    @Test
    fun keepsRealSpeechAndPolitePhrases() {
        assertEquals("Pak, kak kamu bisa mendengar saya.", TranscriptCleaner.clean("Pak, kak kamu bisa mendengar saya."))
        assertEquals("the system works", TranscriptCleaner.clean("the system works"))
        assertEquals("Hei, apa kabar?", TranscriptCleaner.clean("Hei, apa kabar?"))
        // Sapaan pendek yang sah tidak boleh dibuang tanpa sinyal energi/confidence.
        assertEquals("Thank you.", TranscriptCleaner.clean("Thank you."))
        assertEquals("Terima kasih.", TranscriptCleaner.clean("Terima kasih."))
        // marker di tengah kalimat dibuang, sisa teks dipertahankan
        assertEquals("halo semua", TranscriptCleaner.clean("halo [MUSIC] semua"))
    }
    @Test
    fun stripsMultilineTokensAndKeepsPunctuationClean() {
        assertEquals("", TranscriptCleaner.clean("<|im_start|>\nsystem<|im_end|>"))
        assertEquals("halo semua.", TranscriptCleaner.clean("halo [MUSIC] semua."))
        assertEquals("halo.", TranscriptCleaner.clean("halo [MUSIC] ."))
        assertEquals("halo", TranscriptCleaner.clean("♪ halo 🎵"))
    }

}

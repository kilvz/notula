package id.notula.app.stt

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptCleanerTest {
    @Test
    fun dropsNoiseHallucinations() {
        assertEquals("system", TranscriptCleaner.clean("system"))
        assertEquals("System.", TranscriptCleaner.clean("System."))
        assertEquals("system", TranscriptCleaner.clean(" system "))
        assertEquals("SYSTEM SYSTEM", TranscriptCleaner.clean("SYSTEM SYSTEM"))
        assertEquals("Thank you.", TranscriptCleaner.clean("Thank you."))
        assertEquals("Thanks for watching!", TranscriptCleaner.clean("Thanks for watching!"))
        assertEquals("Terima kasih.", TranscriptCleaner.clean("Terima kasih."))
        assertEquals("", TranscriptCleaner.clean("[BLANK_AUDIO]"))
        assertEquals("", TranscriptCleaner.clean("(silence)"))
        assertEquals("", TranscriptCleaner.clean("[MUSIC]"))
        assertEquals("", TranscriptCleaner.clean("♪ ♪"))
        assertEquals("system", TranscriptCleaner.clean("<|im_start|>system<|im_end|>"))
    }

    @Test
    fun keepsRealSpeechMentions() {
        assertEquals("Pak, kak kamu bisa mendengar saya.", TranscriptCleaner.clean("Pak, kak kamu bisa mendengar saya."))
        assertEquals("the system works", TranscriptCleaner.clean("the system works"))
        assertEquals("Hei, apa kabar?", TranscriptCleaner.clean("Hei, apa kabar?"))
        // marker di tengah kalimat dibuang, sisa teks dipertahankan
        assertEquals("halo semua", TranscriptCleaner.clean("halo [MUSIC] semua"))
    }
}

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
        assertEquals("", TranscriptCleaner.clean("Thank you."))
        assertEquals("", TranscriptCleaner.clean("Thanks for watching!"))
        assertEquals("", TranscriptCleaner.clean("Terima kasih."))
        assertEquals("", TranscriptCleaner.clean("[BLANK_AUDIO]"))
        assertEquals("", TranscriptCleaner.clean("(silence)"))
        assertEquals("", TranscriptCleaner.clean("[MUSIC]"))
        assertEquals("", TranscriptCleaner.clean("♪ ♪"))
        assertEquals("", TranscriptCleaner.clean("<|im_start|>system<|im_end|>"))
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

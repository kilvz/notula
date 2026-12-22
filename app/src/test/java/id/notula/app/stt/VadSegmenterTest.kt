package id.notula.app.stt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VadSegmenterTest {

    @Test
    fun weakOnsetIsRetainedWithPreRoll() {
        val vad = VadSegmenter(
            sampleRate = 16000, silenceMs = 620, minSpeechMs = 320, maxSegmentMs = 15000
        )
        val weak = ShortArray(160) { 500.toShort() } // 10 ms, below speech threshold
        val speech = ShortArray(160) { 8000.toShort() }
        val silence = ShortArray(160)

        // 160 ms of quiet consonant before the energy crosses the threshold.
        repeat(16) { assertNull(vad.push(weak)) }
        // 400 ms voiced + 620 ms trailing silence to close the segment.
        repeat(40) { assertNull(vad.push(speech)) }
        var out: ShortArray? = null
        repeat(62) {
            val segment = vad.push(silence)
            if (segment != null) out = segment
        }

        assertNotNull(out)
        val segment = out!!
        assertEquals(2560 + 6400 + 9920, segment.size)
        assertEquals(500.toShort(), segment[0])
        assertEquals(8000.toShort(), segment[2560])
    }

    @Test
    fun forcedSegmentCutKeepsLevelMeterNonZero() {
        val vad = VadSegmenter(
            sampleRate = 16000, silenceMs = 620, minSpeechMs = 320, maxSegmentMs = 1000
        )
        val speech = ShortArray(160) { 8000.toShort() }

        // Capacity is maxSegmentMs + 1500 ms tail = 40000 samples = 250 chunks.
        repeat(249) { assertNull(vad.push(speech)) }
        val out = vad.push(speech)

        assertNotNull(out)
        assertEquals(40000, out!!.size)
        assertTrue("level must not drop to zero on a forced cut", vad.level > 0.1f)
        assertTrue("instant level must not drop to zero on a forced cut", vad.instantLevel > 0.1f)
    }
    @Test
    fun largeOnsetChunkDoesNotDropSpeechTail() {
        val vad = VadSegmenter(
            sampleRate = 16000, silenceMs = 620, minSpeechMs = 320, maxSegmentMs = 1000
        )
        // Pre-roll 160 ms + chunk 2.5 s penuh (kapasitas 2.5 s) harus memicu
        // pemotongan pada batas kapasitas tanpa membuang sampel ucapan di ekor.
        val weak = ShortArray(2560) { 500.toShort() }
        val speech = ShortArray(40000) { 8000.toShort() }
        assertNull(vad.push(weak))
        val out = vad.push(speech)
        assertNotNull(out)
        val segment = out!!
        // Seluruh kapasitas terisi (pre-roll + potongan awal chunk), bukan
        // pre-roll + chunk terpotong diam-diam.
        assertEquals(40000, segment.size)
        assertEquals(500.toShort(), segment[0])
        assertEquals(8000.toShort(), segment[2560])
        // Sisa 2.560 sampel ucapan tidak boleh hilang; teruskan ucapan agar
        // memenuhi minSpeech lalu flush dan verifikasi ekornya.
        assertNull(vad.push(ShortArray(2560) { 9000.toShort() }))
        val tail = vad.flush()
        assertNotNull(tail)
        assertEquals(5120, tail!!.size)
        assertEquals(8000.toShort(), tail[0])
        assertEquals(9000.toShort(), tail[2560])
    }

    @Test
    fun continuousSpeechIsNotCutByNoiseFloorAdaptation() {
        val vad = VadSegmenter(
            sampleRate = 16000, silenceMs = 620, minSpeechMs = 320, maxSegmentMs = 15000
        )
        val speech = ShortArray(160) { 3000.toShort() } // rms ~0.0915, ucapan pelan-sedang
        // 10 detik ucapan kontinu (lebih lama dari jendela adaptasi 2.5 dtk)
        // tidak boleh terpotong sebelum hening.
        repeat(1000) { assertNull(vad.push(speech)) }
        assertTrue(vad.isSpeaking)
        var out: ShortArray? = null
        val silence = ShortArray(160)
        repeat(70) { val seg = vad.push(silence); if (seg != null) out = seg }
        assertNotNull(out)
        assertTrue(out!!.size >= 1000 * 160)
    }

}

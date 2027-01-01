package id.notula.app.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class AudioResamplerTest {
    private fun sine(rate: Int, freq: Double, samples: Int, amp: Double = 0.8): ShortArray =
        ShortArray(samples) { i ->
            (sin(2.0 * PI * freq * i / rate) * amp * 32768.0)
                .toInt().coerceIn(-32768, 32767).toShort()
        }

    private fun rms(samples: ShortArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in from until to) {
            val v = samples[i] / 32768.0
            sum += v * v
        }
        return sqrt(sum / (to - from).coerceAtLeast(1))
    }

    @Test fun passbandPreservedAnd12kAliasSuppressed() {
        val pass = AudioUtil.resample(sine(48000, 2000.0, 4800), 48000, 16000)
        assertTrue(pass.size == 1600)
        assertEquals(0.8 / sqrt(2.0), rms(pass, 40, pass.size - 40), 0.08)

        val alias = AudioUtil.resample(sine(48000, 12000.0, 4800), 48000, 16000)
        assertTrue(alias.size == 1600)
        // Without anti-alias filtering a 12 kHz tone folds to 4 kHz at full amplitude.
        assertTrue("alias RMS=${rms(alias, 40, alias.size - 40)}", rms(alias, 40, alias.size - 40) < 0.02)
    }

    @Test fun chunkPartitionInvarianceAndFractionalPhase() {
        val input = sine(44100, 1000.0, 44100)
        val whole = AudioUtil.resample(input, 44100, 16000)
        assertEquals(16000, whole.size)

        val streaming = AudioUtil.StreamingResampler(44100, 16000)
        val out = ArrayList<Short>()
        var index = 0
        var chunk = 1024
        while (index < input.size) {
            val end = minOf(index + chunk, input.size)
            streaming.process(input.copyOfRange(index, end)).forEach { out.add(it) }
            index = end
            chunk = if (chunk == 1024) 777 else 1024
        }
        streaming.flush().forEach { out.add(it) }
        assertArrayEquals(whole, out.toShortArray())
    }

    @Test fun shortBufferCarriesFractionalRemainder() {
        val input = sine(44100, 1000.0, 1024)
        val streaming = AudioUtil.StreamingResampler(44100, 16000)
        val out = ArrayList<Short>()
        streaming.process(input.copyOfRange(0, 512)).forEach { out.add(it) }
        streaming.process(input.copyOfRange(512, 1024)).forEach { out.add(it) }
        streaming.flush().forEach { out.add(it) }
        val whole = AudioUtil.resample(input, 44100, 16000)
        assertEquals(371, whole.size)
        assertArrayEquals(whole, out.toShortArray())
    }
}

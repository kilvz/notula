package id.notula.app.stt

import id.notula.app.util.AudioUtil
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.roundToLong
import kotlin.math.sin

class TimelineResamplerTest {
    private fun sine(rate: Int, freq: Double, samples: Int): ShortArray =
        ShortArray(samples) { i ->
            (sin(2.0 * PI * freq * i / rate) * 0.8 * 32768.0)
                .toInt().coerceIn(-32768, 32767).toShort()
        }

    @Test fun continuousChunksMatchOneShotAndKeepTimelineOffsets() {
        val input = sine(44100, 1000.0, 4410)
        val timeline = TimelineResampler(16000)
        val samples = ArrayList<Short>()
        var index = 0
        var chunk = 1024
        var emitted = 0L
        while (index < input.size) {
            val end = minOf(index + chunk, input.size)
            val pts = (index * 1000.0 / 44100.0).roundToLong()
            for (part in timeline.feed(input.copyOfRange(index, end), 44100, pts)) {
                assertEquals((emitted * 1000.0 / 16000.0).roundToLong(), part.offsetMs)
                emitted += part.samples.size
                part.samples.forEach { samples.add(it) }
            }
            index = end
            chunk = if (chunk == 1024) 777 else 1024
        }
        for (part in timeline.flush()) {
            assertEquals((emitted * 1000.0 / 16000.0).roundToLong(), part.offsetMs)
            emitted += part.samples.size
            part.samples.forEach { samples.add(it) }
        }
        assertArrayEquals(AudioUtil.resample(input, 44100, 16000), samples.toShortArray())
        assertEquals(1600L, emitted)
    }

    @Test fun discontinuityFlushesTailBeforeNewTimeline() {
        val timeline = TimelineResampler(16000)
        val first = timeline.feed(sine(44100, 1000.0, 1024), 44100, 0)
        val second = timeline.feed(sine(44100, 1000.0, 1024), 44100, 5000)
        val all = first + second + timeline.flush()
        assertTrue(first.isNotEmpty())
        assertTrue(second.isNotEmpty())
        // A new timeline chunk starts exactly at the new presentation timestamp.
        assertTrue(second.any { it.offsetMs == 5000L })
        assertTrue(all.all { it.offsetMs >= 0 })
    }

    @Test fun rateChangeFlushesPreviousResamplerAndDirect16kKeepsPts() {
        val timeline = TimelineResampler(16000)
        timeline.feed(sine(44100, 1000.0, 1024), 44100, 0)
        val direct = timeline.feed(sine(16000, 500.0, 320), 16000, 300)
        val directChunk = direct.last()
        assertEquals(300L, directChunk.offsetMs)
        assertEquals(320, directChunk.samples.size)
        if (direct.size > 1) assertTrue(direct.first().offsetMs < 300L)
        val tail = timeline.flush()
        assertTrue(tail.isEmpty())
    }
}

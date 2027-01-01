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
            val pts = index * 1000.0 / 44100.0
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
        val first = timeline.feed(sine(44100, 1000.0, 1024), 44100, 0L)
        val second = timeline.feed(sine(44100, 1000.0, 1024), 44100, 5000L)
        val all = first + second + timeline.flush()
        assertTrue(first.isNotEmpty())
        assertTrue(second.isNotEmpty())
        // A new timeline chunk starts exactly at the new presentation timestamp.
        val resumed = second.first { it.offsetMs == 5000L }
        assertTrue(resumed.discontinuity)
        assertTrue(all.all { it.offsetMs >= 0 })
    }

    @Test fun allDocumentedGapSizesBreakVadBoundaryConsistently() {
        for (gapMs in listOf(249L, 251L, 275L, 301L)) {
            val timeline = TimelineResampler(16000)
            timeline.feed(sine(44100, 1000.0, 1024), 44100, 0L)
            val nextPts = 1024.0 * 1000.0 / 44100.0 + gapMs
            val next = timeline.feed(sine(44100, 1000.0, 1024), 44100, nextPts)
            assertTrue("gap $gapMs", next.any { it.discontinuity && it.offsetMs == nextPts.roundToLong() })
            timeline.flush()
        }
    }

    @Test fun smallPtsDriftIsFollowedWithoutAccumulating() {
        val chunk = sine(44100, 1000.0, 1024)
        val step = 1024.0 * 1000.0 / 44100.0
        fun secondFeed(shiftMs: Double): List<TimelineResampler.Chunk> {
            val timeline = TimelineResampler(16000)
            timeline.feed(chunk, 44100, 0.0)
            return timeline.feed(chunk, 44100, step + shiftMs)
        }
        val baseline = secondFeed(0.0)
        // 3 ms shift is below the 10 ms split threshold but should move output offsets.
        val shifted = secondFeed(3.0)
        assertTrue(shifted.isNotEmpty())
        assertTrue(shifted.none { it.discontinuity })
        assertTrue(kotlin.math.abs((shifted.first().offsetMs - baseline.first().offsetMs) - 3L) <= 1L)
    }

    @Test fun rateChangeFlushesPreviousResamplerAndDirect16kKeepsPts() {
        val timeline = TimelineResampler(16000)
        timeline.feed(sine(44100, 1000.0, 1024), 44100, 0L)
        val direct = timeline.feed(sine(16000, 500.0, 320), 16000, 300L)
        val directChunk = direct.last()
        assertEquals(300L, directChunk.offsetMs)
        assertEquals(320, directChunk.samples.size)
        assertTrue(directChunk.discontinuity)
        if (direct.size > 1) assertTrue(direct.first().offsetMs < 300L)
        val tail = timeline.flush()
        assertTrue(tail.isEmpty())
    }
}

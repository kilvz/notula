package id.notula.app.stt

import id.notula.app.util.AudioUtil
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Converts decoded PCM chunks to 16 kHz while preserving a continuous timeline:
 * the filter tail is carried across buffers, flushed at a timeline gap or
 * sample-rate change, and emitted chunks are labelled with their own start time.
 * The first chunk after a gap/rate change carries `discontinuity = true` so
 * downstream VAD/sound segmentation can break at the same boundary.
 */
internal class TimelineResampler(
    private val toRate: Int = 16000,
    private val maxGapMs: Double = 10.0
) {
    data class Chunk(
        val samples: ShortArray,
        val offsetMs: Long,
        val discontinuity: Boolean = false
    )

    private var resampler: AudioUtil.StreamingResampler? = null
    private var activeRate = 0
    private var pendingOffsetExact = 0.0
    private var lastInputEndExact = 0.0
    private var hasInput = false
    private var pendingDiscontinuity = false

    fun feed(mono: ShortArray, sampleRate: Int, ptsMs: Long): List<Chunk> =
        feed(mono, sampleRate, ptsMs.toDouble())

    fun feed(mono: ShortArray, sampleRate: Int, ptsMs: Double): List<Chunk> {
        val out = ArrayList<Chunk>(2)
        if (sampleRate <= 0 || mono.isEmpty()) return out
        val durationMs = mono.size * 1000.0 / sampleRate
        val gap = hasInput && abs(ptsMs - lastInputEndExact) > maxGapMs
        val rateChange = hasInput && sampleRate != activeRate
        val boundary = hasInput && (gap || rateChange)

        if (sampleRate == toRate) {
            val hadResampler = resampler != null
            if (hadResampler) flushInternal(out)
            val discontinuity = boundary || hadResampler || pendingDiscontinuity
            out += Chunk(mono, ptsMs.roundToLong(), discontinuity)
            pendingDiscontinuity = false
            lastInputEndExact = ptsMs + durationMs
            activeRate = toRate
            hasInput = true
            return out
        }

        if (boundary) {
            if (resampler != null) flushInternal(out)
            pendingDiscontinuity = true
        }
        if (resampler == null) {
            resampler = AudioUtil.StreamingResampler(sampleRate, toRate)
            activeRate = sampleRate
            pendingOffsetExact = ptsMs
        } else if (!boundary && hasInput) {
            // Track small PTS drift below the discontinuity threshold instead
            // of letting output offsets accumulate away from the media timeline.
            val delta = ptsMs - lastInputEndExact
            if (abs(delta) > 0.05) pendingOffsetExact += delta
        }
        val produced = resampler!!.process(mono)
        if (produced.isNotEmpty()) {
            val discontinuity = pendingDiscontinuity
            out += Chunk(produced, pendingOffsetExact.roundToLong(), discontinuity)
            pendingDiscontinuity = false
            pendingOffsetExact += produced.size * 1000.0 / toRate
        }
        lastInputEndExact = ptsMs + durationMs
        hasInput = true
        return out
    }

    fun flush(): List<Chunk> {
        val out = ArrayList<Chunk>(1)
        flushInternal(out)
        return out
    }

    private fun flushInternal(out: MutableList<Chunk>) {
        val current = resampler ?: return
        val tail = current.flush()
        if (tail.isNotEmpty()) {
            out += Chunk(tail, pendingOffsetExact.roundToLong(), discontinuity = false)
            pendingOffsetExact += tail.size * 1000.0 / toRate
        }
        resampler = null
        activeRate = 0
        hasInput = false
    }
}

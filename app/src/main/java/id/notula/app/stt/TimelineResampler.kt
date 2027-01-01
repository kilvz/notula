package id.notula.app.stt

import id.notula.app.util.AudioUtil
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Converts decoded PCM chunks to 16 kHz while preserving a continuous timeline:
 * the filter tail is carried across buffers, but flushed at a timeline gap or
 * sample-rate change, and emitted chunks are labelled with their own start time.
 */
internal class TimelineResampler(
    private val toRate: Int = 16000,
    private val maxGapMs: Long = 250
) {
    data class Chunk(val samples: ShortArray, val offsetMs: Long)

    private var resampler: AudioUtil.StreamingResampler? = null
    private var activeRate = 0
    private var pendingOffsetExact = 0.0
    private var lastInputEndExact = 0.0
    private var hasInput = false

    fun feed(mono: ShortArray, sampleRate: Int, ptsMs: Long): List<Chunk> {
        val out = ArrayList<Chunk>(2)
        if (sampleRate <= 0 || mono.isEmpty()) return out
        if (sampleRate == toRate) {
            if (resampler != null) flushInternal(out)
            out += Chunk(mono, ptsMs)
            lastInputEndExact = ptsMs.toDouble() + mono.size * 1000.0 / sampleRate
            hasInput = true
            return out
        }
        val discontinuity = hasInput && (
            sampleRate != activeRate ||
                abs(ptsMs - lastInputEndExact) > maxGapMs
            )
        if (resampler != null && discontinuity) flushInternal(out)
        if (resampler == null) {
            resampler = AudioUtil.StreamingResampler(sampleRate, toRate)
            activeRate = sampleRate
            pendingOffsetExact = ptsMs.toDouble()
        }
        val produced = resampler!!.process(mono)
        if (produced.isNotEmpty()) {
            out += Chunk(produced, pendingOffsetExact.roundToLong())
            pendingOffsetExact += produced.size * 1000.0 / toRate
        }
        lastInputEndExact = ptsMs.toDouble() + mono.size * 1000.0 / sampleRate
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
            out += Chunk(tail, pendingOffsetExact.roundToLong())
            pendingOffsetExact += tail.size * 1000.0 / toRate
        }
        resampler = null
        activeRate = 0
        hasInput = false
    }
}
